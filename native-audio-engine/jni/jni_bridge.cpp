#include "echovault/audio_pipeline.hpp"

#include <android/log.h>
#include <jni.h>

#include <cstdint>
#include <memory>
#include <span>
#include <string>

namespace echovault::jni {
bool pin_calling_thread_to_little_cores() noexcept;
}

namespace {

constexpr const char* kLogTag = "EchoVaultJni";

std::string jstring_to_std(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char* utf = env->GetStringUTFChars(value, nullptr);
    if (utf == nullptr) {
        return {};
    }
    std::string out(utf);
    env->ReleaseStringUTFChars(value, utf);
    return out;
}

echovault::AudioPipeline* from_handle(jlong handle) noexcept {
    return reinterpret_cast<echovault::AudioPipeline*>(static_cast<uintptr_t>(handle));
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeCreate(
    JNIEnv* env,
    jobject /* thiz */,
    jint sample_rate_hz,
    jint channels,
    jint bitrate_bps,
    jfloat hpf_cutoff_hz,
    jfloat energy_threshold_dbfs,
    jint pre_roll_seconds,
    jstring output_dir,
    jstring source_tag) {

    echovault::PipelineConfig config{};
    config.sample_rate_hz = static_cast<int>(sample_rate_hz);
    config.channels = static_cast<int>(channels);
    config.bitrate_bps = static_cast<int>(bitrate_bps);
    config.hpf_cutoff_hz = static_cast<float>(hpf_cutoff_hz);
    config.energy_threshold_dbfs = static_cast<float>(energy_threshold_dbfs);
    config.pre_roll_seconds = static_cast<int>(pre_roll_seconds);
    config.output_dir = jstring_to_std(env, output_dir);
    config.source_tag = jstring_to_std(env, source_tag);

    auto pipeline = std::make_unique<echovault::AudioPipeline>();
    if (!pipeline->init(config)) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "AudioPipeline init failed");
        return 0L;
    }

    return static_cast<jlong>(reinterpret_cast<uintptr_t>(pipeline.release()));
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeProcessPcmDirect(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jobject pcm_buffer,
    jint byte_length,
    jlong timestamp_ms) {

    auto* pipeline = from_handle(handle);
    if (pipeline == nullptr || pcm_buffer == nullptr || byte_length < 0) {
        return -1;
    }

    void* raw_addr = env->GetDirectBufferAddress(pcm_buffer);
    const jlong cap = env->GetDirectBufferCapacity(pcm_buffer);
    if (raw_addr == nullptr || cap < byte_length || (byte_length % 2) != 0) {
        return -2;
    }

    const auto* samples = static_cast<const int16_t*>(raw_addr);
    const std::size_t sample_count = static_cast<std::size_t>(byte_length) / sizeof(int16_t);
    return pipeline->process_pcm(std::span<const int16_t>(samples, sample_count), timestamp_ms);
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeFlushSegment(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle) {
    auto* pipeline = from_handle(handle);
    return (pipeline != nullptr) ? pipeline->flush_segment() : -1;
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeSetMode(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jstring source_tag,
    jint bitrate_bps) {
    auto* pipeline = from_handle(handle);
    if (pipeline == nullptr) {
        return -1;
    }
    return pipeline->update_mode(jstring_to_std(env, source_tag), static_cast<int>(bitrate_bps));
}

JNIEXPORT jboolean JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePinToLittleCores(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    return echovault::jni::pin_calling_thread_to_little_cores() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeDestroy(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle) {
    auto* pipeline = from_handle(handle);
    if (pipeline != nullptr) {
        pipeline->flush_segment();
        delete pipeline;
    }
}

}  // extern "C"
