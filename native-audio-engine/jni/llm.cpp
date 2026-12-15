#include <android/log.h>
#include <jni.h>
#include <llama.h>
#include <sys/stat.h>
#include <algorithm>
#include <climits>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

namespace {
constexpr const char* kLogTag = "EchoVaultLLM";
std::mutex g_model_mutex;
std::string g_model_path;
int64_t g_model_size = -1;
int64_t g_model_mtime = -1;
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
    g_model_size = -1;
    g_model_mtime = -1;
}

llama_model* acquire_model_locked(const char* path) {
    init_backend_once();
    struct stat st{};
    if (stat(path, &st) != 0) {
        release_cached_model_locked();
        return nullptr;
    }
    const int64_t fsize = static_cast<int64_t>(st.st_size);
    const int64_t fmtime = static_cast<int64_t>(st.st_mtime);
    if (g_model && g_model_path == path && g_model_size == fsize && g_model_mtime == fmtime) return g_model;
    release_cached_model_locked();
    g_model = llama_model_load_from_file(path, llama_model_default_params());
    if (g_model) {
        g_model_path = path;
        g_model_size = fsize;
        g_model_mtime = fmtime;
    }
    return g_model;
}

bool append_tokens(const llama_vocab* vocab, std::string_view text, bool parse_special,
                   std::vector<llama_token>& out) {
    if (text.empty()) return true;
    const int32_t raw = llama_tokenize(vocab, text.data(), static_cast<int32_t>(text.size()),
                                       nullptr, 0, false, parse_special);
    if (raw == INT32_MIN) return false;
    const int64_t needed = -static_cast<int64_t>(raw);
    if (needed <= 0 || out.size() + static_cast<size_t>(needed) > 1536) return false;
    const size_t base = out.size();
    out.resize(base + static_cast<size_t>(needed));
    const int count = llama_tokenize(vocab, text.data(), static_cast<int32_t>(text.size()),
                                     out.data() + base, static_cast<int32_t>(needed), false, parse_special);
    if (count <= 0) return false;
    out.resize(base + static_cast<size_t>(count));
    return true;
}

// Parse ONLY structural chat markers as special tokens; keep content parse_special=false.
bool tokenize_prompt(const llama_vocab* vocab, std::string_view prompt, std::vector<llama_token>& out) {
    constexpr std::string_view kStart = "<|im_start|>";
    constexpr std::string_view kEnd = "<|im_end|>";
    size_t pos = 0;
    while (pos < prompt.size()) {
        const size_t next_start = prompt.find(kStart, pos);
        const size_t next_end = prompt.find(kEnd, pos);
        const size_t marker_pos = (next_start < next_end) ? next_start : next_end;
        if (marker_pos == std::string_view::npos) {
            return append_tokens(vocab, prompt.substr(pos), false, out);
        }
        if (marker_pos > pos && !append_tokens(vocab, prompt.substr(pos, marker_pos - pos), false, out)) {
            return false;
        }
        const std::string_view marker = (marker_pos == next_start) ? kStart : kEnd;
        if (!append_tokens(vocab, marker, true, out)) return false;
        pos = marker_pos + marker.size();
    }
    return !out.empty();
}

size_t utf8_safe_len(std::string_view text, size_t max_bytes) {
    if (text.size() <= max_bytes) return text.size();
    size_t end = max_bytes;
    while (end > 0 && (static_cast<unsigned char>(text[end]) & 0xC0) == 0x80) --end;
    return end;
}

std::optional<std::string> generate(const char* path, const std::string& prompt) {
    std::lock_guard<std::mutex> guard(g_model_mutex);
    llama_model* model = acquire_model_locked(path);
    if (!model) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "llama_model_load_from_file failed");
        return std::nullopt;
    }
    const unsigned hw = std::thread::hardware_concurrency();
    const int n_threads = (hw >= 8) ? 4 : (hw >= 4 ? 3 : 2);
    auto params = llama_context_default_params();
    params.n_ctx = 2048;
    params.n_batch = 1536;
    params.n_ubatch = 512;
    params.n_threads = n_threads;
    params.n_threads_batch = n_threads;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model, params), llama_free);
    if (!ctx) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "llama_init_from_model failed");
        return std::nullopt;
    }
    const auto* vocab = llama_model_get_vocab(model);
    std::vector<llama_token> tokens;
    if (!tokenize_prompt(vocab, prompt, tokens) || tokens.empty() || tokens.size() > 1536) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "tokenize_prompt failed: tokens=%zu", tokens.size());
        return std::nullopt;
    }
    if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size())))) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "prompt llama_decode failed: tokens=%zu", tokens.size());
        return std::nullopt;
    }

    auto chain_params = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(chain_params), llama_sampler_free);
    if (!sampler) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "llama_sampler_chain_init failed");
        return std::nullopt;
    }
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    std::string out;
    std::vector<char> piece(256);
    for (int i = 0; i < 320; ++i) {
        auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return out;
        int n = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
        if (n < 0) {
            if (n == INT32_MIN) break;
            const int64_t need = -static_cast<int64_t>(n);
            if (need <= 0 || need > 4096) break;
            piece.resize(static_cast<size_t>(need));
            n = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
            if (n < 0) break;
        }
        if (out.size() + static_cast<size_t>(n) > 16384) {
            const size_t safe = utf8_safe_len(std::string_view(piece.data(), static_cast<size_t>(n)),
                                              16384 - out.size());
            out.append(piece.data(), safe);
            break;
        }
        out.append(piece.data(), static_cast<size_t>(n));
        if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1))) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag, "step llama_decode stopped at token=%d", i);
            break;
        }
    }
    return out;
}
} // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_melonhu_echovault_core_ai_LocalLlmEngine_generateBytes(
    JNIEnv* env, jobject, jstring file, jbyteArray input) {
    if (!file || !input || env->ExceptionCheck()) return nullptr;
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
        if (!out) return nullptr;
        auto result = env->NewByteArray(static_cast<jsize>(out->size()));
        if (!result || env->ExceptionCheck()) return nullptr;
        if (!out->empty()) {
            env->SetByteArrayRegion(result, 0, static_cast<jsize>(out->size()),
                                    reinterpret_cast<const jbyte*>(out->data()));
        }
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
