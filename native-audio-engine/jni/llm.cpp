#include <jni.h>
#include <llama.h>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex g_model_mutex;
std::string g_model_path;
llama_model* g_model = nullptr;

void init_backend_once() {
    static const bool initialized = [] {
        llama_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
        llama_backend_init();
        return true;
    }();
    (void)initialized;
}

void release_cached_model_locked() {
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_model_path.clear();
}

llama_model* acquire_model_locked(const char* path) {
    init_backend_once();
    if (g_model && g_model_path == path) return g_model;
    release_cached_model_locked();
    g_model = llama_model_load_from_file(path, llama_model_default_params());
    if (g_model) g_model_path = path;
    return g_model;
}

std::string generate(const char* path, const std::string& prompt) {
    std::lock_guard<std::mutex> guard(g_model_mutex);
    llama_model* model = acquire_model_locked(path);
    if (!model) return {};
    auto params = llama_context_default_params();
    params.n_ctx = 2048;
    params.n_batch = 1536;
    params.n_threads = params.n_threads_batch = 2;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model, params), llama_free);
    if (!ctx) return {};
    const auto* vocab = llama_model_get_vocab(model);
    int needed = -llama_tokenize(vocab, prompt.data(), prompt.size(), nullptr, 0, false, true);
    if (needed <= 0) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    int count = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), tokens.size(), false, true);
    if (count <= 0) return {};
    if (count > 1536) count = 1536;
    if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data(), count))) return {};

    auto chain_params = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(chain_params), llama_sampler_free);
    if (!sampler) return {};
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    std::string out;
    for (int i = 0; i < 512; ++i) {
        auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return out;
        char piece[256];
        int n = llama_token_to_piece(vocab, token, piece, sizeof piece, 0, false);
        if (n < 0) break;
        if (out.size() + static_cast<size_t>(n) > 16384) break;
        out.append(piece, static_cast<size_t>(n));
        if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1))) break;
    }
    return out;
}
} // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_melonhu_echovault_core_ai_LocalLlmEngine_generateBytes(
    JNIEnv* env, jobject, jstring file, jbyteArray input) {
    if (!file || !input) return nullptr;
    try {
        const auto size = env->GetArrayLength(input);
        if (env->ExceptionCheck() || size <= 0 || size > 8192) return nullptr;
        std::string prompt(static_cast<size_t>(size), ' ');
        env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(prompt.data()));
        if (env->ExceptionCheck()) return nullptr;
        auto release = [=](const char* p) { env->ReleaseStringUTFChars(file, p); };
        std::unique_ptr<const char, decltype(release)> path(env->GetStringUTFChars(file, nullptr), release);
        if (!path || env->ExceptionCheck()) return nullptr;
        const auto out = generate(path.get(), prompt);
        auto result = env->NewByteArray(static_cast<jsize>(out.size()));
        if (!result || env->ExceptionCheck()) return nullptr;
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
        return env->ExceptionCheck() ? nullptr : result;
    } catch (...) {
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_melonhu_echovault_core_ai_LocalLlmEngine_releaseModel(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> guard(g_model_mutex);
    release_cached_model_locked();
}
