// JNI-Brücke zwischen Kotlin (app.rucksack.ai.LlamaNative) und der Engine.
// Texte werden als UTF-8-Bytes übergeben, damit auch Emojis korrekt ankommen.
#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>

#include "engine.h"
#include "llama.h"

#define TAG "rucksack-ai"

static rk::Engine g_engine;

static std::string bytes_to_string(JNIEnv * env, jbyteArray arr) {
    if (!arr) return {};
    const jsize n = env->GetArrayLength(arr);
    std::string s((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

static jbyteArray string_to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray arr = env->NewByteArray((jsize) s.size());
    if (!s.empty()) env->SetByteArrayRegion(arr, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return arr;
}

static void log_cb(ggml_log_level level, const char * text, void *) {
    int prio = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) prio = ANDROID_LOG_INFO;
    if (prio >= ANDROID_LOG_INFO) __android_log_write(prio, TAG, text);
}

extern "C" {

JNIEXPORT void JNICALL
Java_app_rucksack_ai_LlamaNative_init(JNIEnv * env, jobject, jstring jdir) {
    llama_log_set(log_cb, nullptr);
    const char * dir = env->GetStringUTFChars(jdir, nullptr);
    rk::Engine::backend_init(dir);
    env->ReleaseStringUTFChars(jdir, dir);
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_load(JNIEnv * env, jobject, jbyteArray jpath, jint n_ctx, jint n_threads) {
    return g_engine.load(bytes_to_string(env, jpath), n_ctx, n_threads);
}

JNIEXPORT void JNICALL
Java_app_rucksack_ai_LlamaNative_unload(JNIEnv *, jobject) {
    g_engine.unload();
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_startTurn(JNIEnv * env, jobject, jobjectArray roles, jobjectArray contents, jint max_tokens) {
    const jsize n = env->GetArrayLength(roles);
    std::vector<rk::Msg> msgs;
    msgs.reserve(n);
    for (jsize i = 0; i < n; i++) {
        auto r = (jbyteArray) env->GetObjectArrayElement(roles, i);
        auto c = (jbyteArray) env->GetObjectArrayElement(contents, i);
        msgs.push_back({ bytes_to_string(env, r), bytes_to_string(env, c) });
        env->DeleteLocalRef(r);
        env->DeleteLocalRef(c);
    }
    return g_engine.start_turn(msgs, max_tokens);
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_loadVision(JNIEnv * env, jobject, jbyteArray jpath, jint n_threads) {
    return g_engine.load_vision(bytes_to_string(env, jpath), n_threads);
}

JNIEXPORT jboolean JNICALL
Java_app_rucksack_ai_LlamaNative_hasVision(JNIEnv *, jobject) {
    return g_engine.has_vision() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_startTurnImage(JNIEnv * env, jobject, jobjectArray roles, jobjectArray contents,
                                                jbyteArray jimage, jint image_msg, jint max_tokens) {
    const jsize n = env->GetArrayLength(roles);
    std::vector<rk::Msg> msgs;
    msgs.reserve(n);
    for (jsize i = 0; i < n; i++) {
        auto r = (jbyteArray) env->GetObjectArrayElement(roles, i);
        auto c = (jbyteArray) env->GetObjectArrayElement(contents, i);
        msgs.push_back({ bytes_to_string(env, r), bytes_to_string(env, c) });
        env->DeleteLocalRef(r);
        env->DeleteLocalRef(c);
    }
    return g_engine.start_turn_image(msgs, bytes_to_string(env, jimage), image_msg, max_tokens);
}

JNIEXPORT jbyteArray JNICALL
Java_app_rucksack_ai_LlamaNative_nextPiece(JNIEnv * env, jobject) {
    std::string piece;
    if (!g_engine.next(piece)) return nullptr;
    return string_to_bytes(env, piece);
}

JNIEXPORT void JNICALL
Java_app_rucksack_ai_LlamaNative_abort(JNIEnv *, jobject) {
    g_engine.request_abort();
}

JNIEXPORT jstring JNICALL
Java_app_rucksack_ai_LlamaNative_info(JNIEnv * env, jobject) {
    std::string s = g_engine.info();
    // nur ASCII sicher übergeben
    for (auto & ch : s) if ((unsigned char) ch > 127) ch = '?';
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_promptTokens(JNIEnv *, jobject) {
    return g_engine.prompt_tokens();
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_reusedTokens(JNIEnv *, jobject) {
    return g_engine.reused_tokens();
}

JNIEXPORT jint JNICALL
Java_app_rucksack_ai_LlamaNative_contextSize(JNIEnv *, jobject) {
    return g_engine.n_ctx();
}

} // extern "C"
