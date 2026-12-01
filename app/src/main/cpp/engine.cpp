// Rucksack – lokale KI-Engine auf Basis von llama.cpp (MIT-lizenziert).
// Aufbau angelehnt an das offizielle Beispiel examples/llama.android von llama.cpp.
#include "engine.h"

#include <algorithm>
#include <cstdio>
#include <sstream>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "sampling.h"
#include "ggml-backend.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace rk {

static bool is_valid_utf8(const std::string & s) {
    const auto * b = (const unsigned char *) s.data();
    size_t i = 0, n = s.size();
    while (i < n) {
        int len;
        if ((b[i] & 0x80) == 0x00)      len = 1;
        else if ((b[i] & 0xE0) == 0xC0) len = 2;
        else if ((b[i] & 0xF0) == 0xE0) len = 3;
        else if ((b[i] & 0xF8) == 0xF0) len = 4;
        else return false;
        if (i + len > n) return false;
        for (int k = 1; k < len; k++) {
            if ((b[i + k] & 0xC0) != 0x80) return false;
        }
        i += len;
    }
    return true;
}

void Engine::backend_init(const char * lib_dir) {
    if (lib_dir && lib_dir[0]) {
        ggml_backend_load_all_from_path(lib_dir);
    } else {
        ggml_backend_load_all();
    }
    llama_backend_init();
}

bool Engine::abort_cb(void * data) {
    auto * self = static_cast<Engine *>(data);
    return self->abort_.load();
}

int Engine::load(const std::string & path, int n_ctx, int n_threads) {
    unload();

    llama_model_params mparams = llama_model_default_params();
    model_ = llama_model_load_from_file(path.c_str(), mparams);
    if (!model_) {
        return NOT_LOADED;
    }

    const int n_train = llama_model_n_ctx_train(model_);
    if (n_train > 0 && n_ctx > n_train) n_ctx = n_train;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = n_ctx;
    cparams.n_batch         = n_batch_;
    cparams.n_ubatch        = n_batch_;
    cparams.n_threads       = n_threads;
    cparams.n_threads_batch = n_threads;
    cparams.abort_callback      = &Engine::abort_cb;
    cparams.abort_callback_data = this;

    ctx_ = llama_init_from_model(model_, cparams);
    if (!ctx_) {
        llama_model_free(model_);
        model_ = nullptr;
        return NOT_LOADED;
    }
    n_ctx_ = (int) llama_n_ctx(ctx_);

    templates_ = common_chat_templates_init(model_, "").release();

    set_sampling(0.5f, 20, 0.8f, 0.05f, 1.0f, 0.8f);

    cache_.clear();
    done_ = true;
    return OK;
}

void Engine::set_sampling(float temp, int top_k, float top_p, float min_p, float repeat_penalty, float dry) {
    if (!model_) return;
    if (sampler_) { common_sampler_free(sampler_); sampler_ = nullptr; }
    common_params_sampling sp;
    sp.temp           = temp;
    sp.top_k          = top_k;
    sp.top_p          = top_p;
    sp.min_p          = min_p;
    sp.penalty_last_n = 64;
    sp.penalty_repeat = repeat_penalty;
    // DRY bremst wiederholte Satzstücke, ohne häufige Wörter wie "der" oder "und" zu bestrafen
    sp.dry_multiplier = dry;
    sp.dry_penalty_last_n = 256;
    sampler_ = common_sampler_init(model_, sp);
}

void Engine::unload() {
    if (mtmd_)      { mtmd_free(mtmd_); mtmd_ = nullptr; }
    if (sampler_)   { common_sampler_free(sampler_); sampler_ = nullptr; }
    if (templates_) { common_chat_templates_free(templates_); templates_ = nullptr; }
    if (ctx_)       { llama_free(ctx_); ctx_ = nullptr; }
    if (model_)     { llama_model_free(model_); model_ = nullptr; }
    cache_.clear();
    cache_valid_ = true;
    n_past_ = 0;
    pending_utf8_.clear();
    done_ = true;
}

void Engine::reset_cache() {
    if (ctx_) llama_memory_clear(llama_get_memory(ctx_), true);
    cache_.clear();
    cache_valid_ = true;
    n_past_ = 0;
}

// Verarbeitet toks[from..] und hängt sie an den Cache an.
int Engine::decode_range(const std::vector<int> & toks, int from, bool logits_last) {
    common_batch batch(ctx_);
    const int n = (int) toks.size();
    for (int i = from; i < n; i += n_batch_) {
        const int end = std::min(n, i + n_batch_);
        batch.clear();
        for (int j = i; j < end; j++) {
            batch.add(toks[j], (llama_pos) j, 0, logits_last && j == n - 1);
        }
        const int rc = llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (rc != 0) {
            // Zustand ist danach unklar -> Cache verwerfen
            reset_cache();
            return abort_.load() ? ABORTED : DECODE_ERROR;
        }
        for (int j = i; j < end; j++) cache_.push_back(toks[j]);
        n_past_ = (int) cache_.size();
    }
    return OK;
}

std::string Engine::format_chat(const std::vector<Msg> & msgs) const {
    // Chat mit der Vorlage des Modells formatieren (Jinja), "Denken" ausschalten
    try {
        common_chat_templates_inputs in;
        for (const auto & m : msgs) {
            common_chat_msg cm;
            cm.role    = m.role;
            cm.content = m.content;
            in.messages.push_back(cm);
        }
        in.add_generation_prompt = true;
        in.use_jinja             = true;
        in.enable_thinking       = false;
        in.chat_template_kwargs["enable_thinking"] = "false";
        return common_chat_templates_apply(templates_, in).prompt.str();
    } catch (const std::exception & e) {
        // Fallback: einfache Darstellung
        std::ostringstream ss;
        for (const auto & m : msgs) ss << m.role << ": " << m.content << "\n";
        ss << "assistant: ";
        return ss.str();
    }
}

void Engine::begin_generation(int max_new_tokens) {
    pending_utf8_.clear();
    generated_ = 0;
    max_new_   = max_new_tokens;
    done_      = false;
    common_sampler_reset(sampler_);
}

int Engine::start_turn(const std::vector<Msg> & msgs, int max_new_tokens) {
    if (!loaded()) return NOT_LOADED;
    abort_.store(false);
    done_ = true;

    const std::string prompt = format_chat(msgs);

    // Tokenisieren
    std::vector<int> toks;
    {
        auto t = common_tokenize(ctx_, prompt, /*add_special*/ true, /*parse_special*/ true);
        toks.assign(t.begin(), t.end());
    }
    last_prompt_tokens_ = (int) toks.size();
    if ((int) toks.size() + std::min(max_new_tokens, 256) >= n_ctx_) {
        return TOO_LONG;
    }

    // Gemeinsamen Anfang mit dem Cache suchen
    if (!cache_valid_) reset_cache();
    size_t keep = 0;
    while (keep < cache_.size() && keep < toks.size() && cache_[keep] == toks[keep]) keep++;
    if (keep >= toks.size()) keep = toks.size() - 1; // letztes Token neu berechnen (für die Logits)

    if (keep < cache_.size()) {
        if (keep == 0 || !llama_memory_seq_rm(llama_get_memory(ctx_), 0, (llama_pos) keep, -1)) {
            // Manche Modelle (z.B. hybride) können nicht teilweise zurückspulen
            reset_cache();
            keep = 0;
        } else {
            cache_.resize(keep);
            n_past_ = (int) keep;
        }
    }
    last_reused_tokens_ = (int) keep;

    const int rc = decode_range(toks, (int) keep, true);
    if (rc != OK) return rc;

    begin_generation(max_new_tokens);
    return OK;
}

int Engine::load_vision(const std::string & mmproj_path, int n_threads) {
    if (!loaded()) return NOT_LOADED;
    if (mtmd_) { mtmd_free(mtmd_); mtmd_ = nullptr; }
    mtmd_context_params p = mtmd_context_params_default();
    p.use_gpu       = false;
    p.print_timings = false;
    p.n_threads     = n_threads;
    p.warmup        = false;
    mtmd_ = mtmd_init_from_file(mmproj_path.c_str(), model_, p);
    if (!mtmd_) return NOT_LOADED;
    if (!mtmd_support_vision(mtmd_)) {
        mtmd_free(mtmd_);
        mtmd_ = nullptr;
        return NOT_LOADED;
    }
    return OK;
}

int Engine::start_turn_image(const std::vector<Msg> & msgs_in, const std::string & image, int image_msg, int max_new_tokens) {
    if (!loaded() || !mtmd_) return NOT_LOADED;
    abort_.store(false);
    done_ = true;

    // Platzhalter für das Bild in die betreffende Nachricht setzen
    std::vector<Msg> msgs = msgs_in;
    if (image_msg < 0 || image_msg >= (int) msgs.size()) image_msg = (int) msgs.size() - 1;
    msgs[image_msg].content = std::string(mtmd_default_marker()) + "\n" + msgs[image_msg].content;
    const std::string prompt = format_chat(msgs);

    mtmd_helper_bitmap_wrapper bw = mtmd_helper_bitmap_init_from_buf(
        mtmd_, (const unsigned char *) image.data(), image.size(), false, mtmd_helper_init_opt_default());
    if (!bw.bitmap) return TEMPLATE_ERR;

    mtmd_input_text text;
    text.text          = prompt.c_str();
    text.text_len      = prompt.size();
    text.add_special   = true;
    text.parse_special = true;

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bitmaps[] = { bw.bitmap };
    int rc = mtmd_tokenize(mtmd_, chunks, &text, bitmaps, 1);
    mtmd_bitmap_free(bw.bitmap);
    if (rc != 0) {
        mtmd_input_chunks_free(chunks);
        return TEMPLATE_ERR;
    }

    const int n_tokens = (int) mtmd_helper_get_n_tokens(chunks);
    last_prompt_tokens_ = n_tokens;
    last_reused_tokens_ = 0;
    if (n_tokens + std::min(max_new_tokens, 256) >= n_ctx_) {
        mtmd_input_chunks_free(chunks);
        return TOO_LONG;
    }

    // Mit Bild immer von vorne rechnen
    reset_cache();
    llama_pos new_n_past = 0;
    rc = mtmd_helper_eval_chunks(mtmd_, ctx_, chunks, 0, 0, n_batch_, true, &new_n_past);
    mtmd_input_chunks_free(chunks);
    if (rc != 0) {
        reset_cache();
        return abort_.load() ? ABORTED : DECODE_ERROR;
    }
    n_past_ = (int) new_n_past;
    cache_valid_ = false; // Bild-Token stehen nicht in cache_

    begin_generation(max_new_tokens);
    return OK;
}

bool Engine::next(std::string & out) {
    out.clear();
    if (done_ || !loaded()) return false;
    if (abort_.load() || generated_ >= max_new_ || n_past_ >= n_ctx_ - 2) {
        done_ = true;
        return false;
    }

    const llama_token tok = common_sampler_sample(sampler_, ctx_, -1);
    common_sampler_accept(sampler_, tok, true);

    if (llama_vocab_is_eog(llama_model_get_vocab(model_), tok)) {
        done_ = true;
        return false;
    }

    // Token in den Speicher legen, damit das nächste berechnet werden kann
    common_batch batch(ctx_);
    batch.add(tok, (llama_pos) n_past_, 0, true);
    if (llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
        reset_cache();
        done_ = true;
        return false;
    }
    if (cache_valid_) cache_.push_back(tok);
    n_past_++;
    generated_++;

    pending_utf8_ += common_token_to_piece(ctx_, tok, false);
    if (is_valid_utf8(pending_utf8_)) {
        out.swap(pending_utf8_);
        pending_utf8_.clear();
    } else if (pending_utf8_.size() > 16) {
        pending_utf8_.clear(); // kaputte Bytes verwerfen
    }
    return true;
}

std::string Engine::info() const {
    std::ostringstream ss;
    if (model_) {
        char desc[256];
        llama_model_desc(model_, desc, sizeof(desc));
        ss << desc << " | " << (llama_model_size(model_) / (1024 * 1024)) << " MB | ctx " << n_ctx_ << "\n";
    }
    ss << llama_print_system_info();
    return ss.str();
}

} // namespace rk
