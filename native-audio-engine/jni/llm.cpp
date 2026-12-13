#include <jni.h>
#include <llama.h>
#include <memory>
#include <string>
#include <vector>

namespace {
std::string generate(const char* path, const std::string& prompt) {
    static const bool initialized = [] {
        llama_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
        llama_backend_init();
        return true;
    }();
    (void)initialized;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
        llama_model_load_from_file(path, llama_model_default_params()), llama_model_free);
    if (!model) return {};
    auto params = llama_context_default_params();
    params.n_ctx = 2048;
    params.n_batch = 1536;
    params.n_threads = params.n_threads_batch = 2;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model.get(), params), llama_free);
    if (!ctx) return {};
    const auto* vocab = llama_model_get_vocab(model.get());
    std::vector<llama_token> tokens(1536);
    int count = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), tokens.size(), false, true);
    if (count <= 0 || llama_decode(ctx.get(), llama_batch_get_one(tokens.data(), count))) return {};
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_init_greedy(), llama_sampler_free);
    if (!sampler) return {};
    std::string out;
    for (int i = 0; i < 512; ++i) {
        auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return out;
        char piece[256];
        int n = llama_token_to_piece(vocab, token, piece, sizeof piece, 0, false);
        if (n < 0 || out.size() + n > 16384) return {};
        out.append(piece, n);
        if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1))) return {};
    }
    return {};
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_melonhu_echovault_core_ai_LocalLlmEngine_generateBytes(
    JNIEnv* env, jobject, jstring file, jbyteArray input) {
    if (!file || !input) return nullptr;
    try {
        const auto size = env->GetArrayLength(input);
        if (env->ExceptionCheck() || size <= 0 || size > 8192) return nullptr;
        std::string prompt(size, ' ');
        env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(prompt.data()));
        if (env->ExceptionCheck()) return nullptr;
        auto release = [=](const char* p) { env->ReleaseStringUTFChars(file, p); };
        std::unique_ptr<const char, decltype(release)> path(env->GetStringUTFChars(file, nullptr), release);
        if (!path || env->ExceptionCheck()) return nullptr;
        const auto out = generate(path.get(), prompt);
        auto result = env->NewByteArray(out.size());
        if (!result || env->ExceptionCheck()) return nullptr;
        env->SetByteArrayRegion(result, 0, out.size(), reinterpret_cast<const jbyte*>(out.data()));
        return env->ExceptionCheck() ? nullptr : result;
    } catch (...) {
        return nullptr;
    }
}
