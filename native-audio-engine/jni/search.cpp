#include <jni.h>
#include <dlfcn.h>
#include <onnxruntime_c_api.h>
#include <array>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

#include <string_view>

extern "C" float echo_cosine(const float*, const float*, size_t);
namespace {
constexpr int dims = 512;

// Process-lifetime handle for libonnxruntime.so; never dlclose() on bionic.
const OrtApi* load_ort_api() {
    static std::mutex lock;
    static const OrtApi* cached = nullptr;
    std::lock_guard<std::mutex> guard(lock);
    if (cached) return cached;
    void* handle = dlopen("libonnxruntime.so", RTLD_NOW | RTLD_LOCAL | RTLD_NODELETE);
    if (!handle) handle = dlopen("libonnxruntime.so", RTLD_NOW | RTLD_LOCAL);
    if (!handle) return nullptr;
    auto get_api = reinterpret_cast<decltype(&OrtGetApiBase)>(dlsym(handle, "OrtGetApiBase"));
    if (!get_api) return nullptr;
    const OrtApiBase* base = get_api();
    if (!base) return nullptr;
    cached = base->GetApi(ORT_API_VERSION);
    return cached;
}

struct Session {
    const OrtApi* api = nullptr;
    OrtEnv* env = nullptr;
    OrtSessionOptions* opts = nullptr;
    OrtSession* model = nullptr;
    OrtMemoryInfo* memory = nullptr;
    OrtAllocator* allocator = nullptr;
    char* output = nullptr;
    std::array<char*, 3> inputs{};
    size_t count = 0;

    ~Session() {
        if (allocator) {
            for (auto* name : inputs) if (name) allocator->Free(allocator, name);
            if (output) allocator->Free(allocator, output);
        }
        if (memory) api->ReleaseMemoryInfo(memory);
        if (model) api->ReleaseSession(model);
        if (opts) api->ReleaseSessionOptions(opts);
        if (env) api->ReleaseEnv(env);
    }

    void check(OrtStatus* status) {
        if (status) {
            api->ReleaseStatus(status);
            throw 1;
        }
    }

    void open(const char* path) {
        api = load_ort_api();
        if (!api) throw 1;
        check(api->CreateEnv(ORT_LOGGING_LEVEL_FATAL, "embedding", &env));
        check(api->CreateSessionOptions(&opts));
        check(api->SetIntraOpNumThreads(opts, 2));
        check(api->CreateSession(env, path, opts, &model));
        check(api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &memory));
        check(api->GetAllocatorWithDefaultOptions(&allocator));
        check(api->SessionGetInputCount(model, &count));
        if (count < 2 || count > inputs.size()) throw 1;
        for (size_t i = 0; i < count; ++i) check(api->SessionGetInputName(model, i, allocator, &inputs[i]));
        check(api->SessionGetOutputName(model, 0, allocator, &output));
    }
};

struct Run {
    Session* session;
    std::array<OrtValue*, 3> tensors{};
    OrtValue* result = nullptr;
    OrtTensorTypeAndShapeInfo* shape = nullptr;
    ~Run() {
        if (shape) session->api->ReleaseTensorTypeAndShapeInfo(shape);
        if (result) session->api->ReleaseValue(result);
        for (auto* tensor : tensors) if (tensor) session->api->ReleaseValue(tensor);
    }
};
} // namespace

#define BRIDGE(method) Java_com_melonhu_echovault_core_ai_SearchNative_##method
extern "C" JNIEXPORT jlong JNICALL BRIDGE(create)(JNIEnv* env, jobject, jstring path) {
    if (!path || env->ExceptionCheck()) return 0;
    const auto* text = env->GetStringUTFChars(path, nullptr);
    if (!text) return 0;
    jlong handle = 0;
    try {
        auto session = std::make_unique<Session>();
        session->open(text);
        handle = reinterpret_cast<jlong>(session.release());
    } catch (...) {}
    env->ReleaseStringUTFChars(path, text);
    return handle;
}

extern "C" JNIEXPORT void JNICALL BRIDGE(destroy)(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Session*>(handle);
}

extern "C" JNIEXPORT jfloatArray JNICALL BRIDGE(embed)(JNIEnv* env, jobject, jlong handle, jlongArray ids) {
    auto* s = reinterpret_cast<Session*>(handle);
    if (!s || !ids || env->ExceptionCheck()) return nullptr;
    const auto n = env->GetArrayLength(ids);
    if (env->ExceptionCheck() || n < 2 || n > 512) return nullptr;
    std::array<jlong, 512> tokens{}, mask{}, types{};
    env->GetLongArrayRegion(ids, 0, n, tokens.data());
    if (env->ExceptionCheck()) return nullptr;
    mask.fill(1);
    try {
        Run run{s};
        const int64_t shape[] = {1, n};
        for (size_t i = 0; i < s->count; ++i) {
            if (!s->inputs[i]) return nullptr;
            const std::string_view name(s->inputs[i]);
            jlong* data = name == "input_ids" ? tokens.data()
                : name == "attention_mask" ? mask.data()
                : name == "token_type_ids" ? types.data() : nullptr;
            if (!data) return nullptr;
            s->check(s->api->CreateTensorWithDataAsOrtValue(s->memory, data, n * sizeof(jlong), shape, 2,
                ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &run.tensors[i]));
        }
        s->check(s->api->Run(s->model, nullptr, s->inputs.data(), run.tensors.data(), s->count,
                            &s->output, 1, &run.result));
        s->check(s->api->GetTensorTypeAndShape(run.result, &run.shape));
        size_t rank = 0;
        size_t length = 0;
        ONNXTensorElementDataType type;
        s->check(s->api->GetTensorElementType(run.shape, &type));
        s->check(s->api->GetDimensionsCount(run.shape, &rank));
        s->check(s->api->GetTensorShapeElementCount(run.shape, &length));
        if (type != ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT || (rank != 2 && rank != 3) ||
            (length != size_t(n * dims) && length != dims)) return nullptr;
        void* values = nullptr;
        s->check(s->api->GetTensorMutableData(run.result, &values));
        auto result = env->NewFloatArray(dims);
        if (!result || env->ExceptionCheck() || !values) return nullptr;
        env->SetFloatArrayRegion(result, 0, dims, static_cast<float*>(values));
        return env->ExceptionCheck() ? nullptr : result;
    } catch (...) {
        return nullptr;
    }
}

extern "C" JNIEXPORT jfloat JNICALL BRIDGE(distance)(JNIEnv* env, jobject, jfloatArray a, jfloatArray b) {
    if (env->ExceptionCheck() || !a || !b) return 2;
    const auto len_a = env->GetArrayLength(a);
    if (env->ExceptionCheck() || len_a != dims) return 2;
    const auto len_b = env->GetArrayLength(b);
    if (env->ExceptionCheck() || len_b != dims) return 2;
    std::array<float, dims> left{}, right{};
    env->GetFloatArrayRegion(a, 0, dims, left.data());
    if (env->ExceptionCheck()) return 2;
    env->GetFloatArrayRegion(b, 0, dims, right.data());
    if (env->ExceptionCheck()) return 2;
    return echo_cosine(left.data(), right.data(), dims);
}
