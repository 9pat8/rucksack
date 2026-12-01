// Rucksack – lokale KI-Engine auf Basis von llama.cpp
// Unabhängig von JNI, damit sie auch auf dem PC getestet werden kann.
#pragma once

#include <atomic>
#include <string>
#include <vector>

struct llama_model;
struct llama_context;
struct mtmd_context;
struct common_sampler;
struct common_chat_templates;

namespace rk {

struct Msg {
    std::string role;     // "system", "user", "assistant"
    std::string content;
};

enum Result : int {
    OK           = 0,
    NOT_LOADED   = 1,
    DECODE_ERROR = 2,
    TOO_LONG     = 3,
    ABORTED      = 4,
    TEMPLATE_ERR = 5,
};

class Engine {
public:
    // Lädt die CPU-Backends (aus dem Verzeichnis der nativen Bibliotheken) und initialisiert llama.cpp.
    static void backend_init(const char * lib_dir);

    // Modell laden; gibt 0 bei Erfolg zurück.
    int  load(const std::string & path, int n_ctx, int n_threads);
    void unload();
    bool loaded() const { return model_ != nullptr && ctx_ != nullptr; }

    // Formatiert den ganzen Chat mit der Vorlage des Modells, verarbeitet den Prompt
    // (mit Präfix-Cache, wenn möglich) und bereitet die Antwort vor.
    int start_turn(const std::vector<Msg> & msgs, int max_new_tokens);

    // Bildverarbeitung (Vision-Projektor, "mmproj"-Datei) zum geladenen Modell laden.
    int  load_vision(const std::string & mmproj_path, int n_threads);
    bool has_vision() const { return mtmd_ != nullptr; }

    // Wie start_turn, aber mit einem Bild (JPEG/PNG-Bytes) in der Nachricht msgs[image_msg].
    int start_turn_image(const std::vector<Msg> & msgs, const std::string & image, int image_msg, int max_new_tokens);

    // Erzeugt das nächste Stück Text. Gibt false zurück, wenn die Antwort fertig ist.
    bool next(std::string & out);

    // Zufälligkeit der Antworten einstellen (nach load aufrufen).
    void set_sampling(float temp, int top_k, float top_p, float min_p, float repeat_penalty, float dry = 0.8f);

    // Bricht laufende Berechnungen ab (thread-sicher).
    void request_abort() { abort_.store(true); }

    int  prompt_tokens() const { return last_prompt_tokens_; }
    int  reused_tokens() const { return last_reused_tokens_; }
    int  n_ctx() const { return n_ctx_; }
    std::string info() const;

private:
    int decode_range(const std::vector<int> & toks, int from, bool logits_last);
    std::string format_chat(const std::vector<Msg> & msgs) const;
    void begin_generation(int max_new_tokens);
    void reset_cache();

    static bool abort_cb(void * data);

    llama_model *             model_     = nullptr;
    llama_context *           ctx_       = nullptr;
    common_sampler *          sampler_   = nullptr;
    common_chat_templates *   templates_ = nullptr;

    mtmd_context *            mtmd_      = nullptr;

    std::vector<int> cache_;          // Token, die aktuell im KV-Speicher liegen (Position = Index)
    bool cache_valid_ = true;         // nach einem Bild stimmt cache_ nicht mehr mit dem Speicher überein
    int  n_past_      = 0;            // belegte Positionen im KV-Speicher
    std::string      pending_utf8_;   // unvollständige UTF-8-Zeichen
    int  n_ctx_            = 0;
    int  n_batch_          = 512;
    int  max_new_          = 0;
    int  generated_        = 0;
    bool done_             = true;
    int  last_prompt_tokens_ = 0;
    int  last_reused_tokens_ = 0;
    std::atomic<bool> abort_{false};
};

} // namespace rk
