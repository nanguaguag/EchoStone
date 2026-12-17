#include "echovault/audio_pipeline.hpp"

#include "echovault/silero_vad.hpp"
#include <jni.h>

#include <array>
#include <cstdint>
#include <memory>
#include <span>
#include <string>
#include <utility>

namespace echovault::jni {
bool pin_calling_thread_to_little_cores() noexcept;
}

namespace {

bool read_string(JNIEnv* env, jstring value, std::string& out) {
    if (value == nullptr || env->ExceptionCheck()) {
        return false;
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return false;
    }
    try {
        out.assign(chars);
    } catch (...) {
        env->ReleaseStringUTFChars(value, chars);
        throw;
    }
    env->ReleaseStringUTFChars(value, chars);
    return !env->ExceptionCheck();
}

echovault::AudioPipeline* from_handle(jlong handle) noexcept {
    return reinterpret_cast<echovault::AudioPipeline*>(static_cast<uintptr_t>(handle));
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeCreate(
    JNIEnv* env, jobject, jint sample_rate_hz, jint channels, jint bitrate_bps,
    jfloat hpf_cutoff_hz, jfloat energy_threshold_dbfs, jint pre_roll_seconds,
    jstring output_dir, jstring source_tag) {
    try {
        echovault::PipelineConfig config;
        config.enable_fvad = true;
        config.sample_rate_hz = sample_rate_hz;
        config.channels = channels;
        config.bitrate_bps = bitrate_bps;
        config.hpf_cutoff_hz = hpf_cutoff_hz;
        config.energy_threshold_dbfs = energy_threshold_dbfs;
        config.pre_roll_seconds = pre_roll_seconds;
        if (!read_string(env, output_dir, config.output_dir) ||
            !read_string(env, source_tag, config.source_tag)) {
            return 0;
        }
        auto pipeline = std::make_unique<echovault::AudioPipeline>();
        return pipeline->init(config)
            ? static_cast<jlong>(reinterpret_cast<uintptr_t>(pipeline.release())) : 0;
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeInstallSilero(
    JNIEnv* env, jobject, jlong handle, jbyteArray model) {
    auto* pipeline = from_handle(handle);
    if (!pipeline || !model || env->ExceptionCheck() || pipeline->config().channels != 1 ||
        pipeline->config().sample_rate_hz != 16000) return JNI_FALSE;
    const auto size = env->GetArrayLength(model);
    if (env->ExceptionCheck() || size != echovault::SileroVadDetector::model_size) return JNI_FALSE;
    try {
        std::vector<uint8_t> bytes(size);
        env->GetByteArrayRegion(model, 0, size, reinterpret_cast<jbyte*>(bytes.data()));
        if (env->ExceptionCheck()) return JNI_FALSE;
        pipeline->install_vad(std::make_unique<echovault::SileroVadDetector>(bytes));
        return JNI_TRUE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeProcessPcmDirect(
    JNIEnv* env, jobject, jlong handle, jobject pcm_buffer, jint byte_length, jlong timestamp_ms) {
    auto* pipeline = from_handle(handle);
    if (!pipeline || !pcm_buffer || byte_length < 0 || timestamp_ms < 0 || env->ExceptionCheck()) {
        return -1;
    }

    void* address = env->GetDirectBufferAddress(pcm_buffer);
    if (env->ExceptionCheck()) {
        return -2;
    }
    const jlong capacity = env->GetDirectBufferCapacity(pcm_buffer);
    const auto frame_stride = sizeof(int16_t) * pipeline->config().channels;
    if (env->ExceptionCheck() || !address || capacity < byte_length ||
        byte_length % frame_stride != 0 || reinterpret_cast<uintptr_t>(address) % alignof(int16_t) != 0) {
        return -2;
    }
    return pipeline->process_pcm(
        std::span(static_cast<const int16_t*>(address), byte_length / sizeof(int16_t)), timestamp_ms);
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeShredRecent(
    JNIEnv*, jobject, jlong handle) {
    auto* pipeline = from_handle(handle);
    return pipeline ? pipeline->shred_recent_and_reset() : -1;
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeFlushSegment(
    JNIEnv*, jobject, jlong handle) {
    auto* pipeline = from_handle(handle);
    return pipeline ? pipeline->flush_segment() : -1;
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeSetMode(
    JNIEnv* env, jobject, jlong handle, jstring source_tag, jint bitrate_bps) {
    auto* pipeline = from_handle(handle);
    try {
        std::string tag;
        return pipeline && read_string(env, source_tag, tag)
            ? pipeline->update_mode(std::move(tag), bitrate_bps) : -1;
    } catch (...) {
        return -2;
    }
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeSetEnergyThreshold(
    JNIEnv*, jobject, jlong handle, jfloat energy_threshold_dbfs) {
    auto* pipeline = from_handle(handle);
    return pipeline ? pipeline->set_energy_threshold(energy_threshold_dbfs) : -1;
}

JNIEXPORT jobject JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePollCompletedSegment(
    JNIEnv* env, jobject, jlong handle) {
    auto* pipeline = from_handle(handle);
    const auto* event = pipeline ? pipeline->peek_completed_segment() : nullptr;
    if (!event || env->ExceptionCheck()) {
        return nullptr;
    }
    const auto klass = env->FindClass("com/melonhu/echovault/audio/nativeengine/NativeCompletedSegment");
    if (!klass || env->ExceptionCheck()) {
        return nullptr;
    }
    const auto constructor = env->GetMethodID(klass, "<init>", "(Ljava/lang/String;Ljava/lang/String;JJJIII)V");
    if (!constructor || env->ExceptionCheck()) {
        return nullptr;
    }
    const auto path = env->NewStringUTF(event->file_path.data());
    if (!path || env->ExceptionCheck()) {
        return nullptr;
    }
    const auto source = env->NewStringUTF(event->source_tag.data());
    if (!source || env->ExceptionCheck()) {
        return nullptr;
    }
    const auto result = env->NewObject(
        klass, constructor, path, source, static_cast<jlong>(event->start_epoch_ms),
        static_cast<jlong>(event->duration_ms), static_cast<jlong>(event->size_bytes),
        static_cast<jint>(event->sample_rate_hz), static_cast<jint>(event->channels),
        static_cast<jint>(event->flags));
    if (result && !env->ExceptionCheck()) {
        pipeline->pop_completed_segment();
        return result;
    }
    return nullptr;
}

JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeSetRamFlashbackMode(
    JNIEnv*, jobject, jlong handle, jboolean enabled, jint max_ram_bytes) {
    auto* pipeline = from_handle(handle);
    if (!pipeline || max_ram_bytes < 0) {
        return -1;
    }
    try {
        return pipeline->set_ram_flashback_mode(enabled == JNI_TRUE, static_cast<std::size_t>(max_ram_bytes));
    } catch (...) {
        return -2;
    }
}

JNIEXPORT jstring JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeFreezeRamFlashback(
    JNIEnv* env, jobject, jlong handle, jstring output_dir, jlong timestamp_ms) {
    auto* pipeline = from_handle(handle);
    try {
        std::string directory;
        std::string path;
        if (!pipeline || !read_string(env, output_dir, directory) ||
            !pipeline->freeze_flashback_to_dir(directory, timestamp_ms, path)) {
            return nullptr;
        }
        const auto result = env->NewStringUTF(path.c_str());
        return env->ExceptionCheck() ? nullptr : result;
    } catch (...) {
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeGetStats(
    JNIEnv* env, jobject, jlong handle) {
    auto* pipeline = from_handle(handle);
    if (env->ExceptionCheck()) {
        return nullptr;
    }
    const auto stats = pipeline ? pipeline->stats() : echovault::PipelineStats{};
    const std::array<jlong, 5> values{
        static_cast<jlong>(stats.frames_processed), static_cast<jlong>(stats.frames_gated_out),
        static_cast<jlong>(stats.frames_encoded), static_cast<jlong>(stats.bytes_encoded),
        static_cast<jlong>(stats.segments_written)
    };
    const auto result = env->NewLongArray(values.size());
    if (!result || env->ExceptionCheck()) {
        return nullptr;
    }
    env->SetLongArrayRegion(result, 0, values.size(), values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jboolean JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePinToLittleCores(
    JNIEnv*, jobject) {
    return echovault::jni::pin_calling_thread_to_little_cores() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeDestroy(
    JNIEnv*, jobject, jlong handle) {
    delete from_handle(handle);
}

}  // extern "C"

#include <opus.h>

extern "C" JNIEXPORT jlong JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeDecoderCreate(
    JNIEnv*, jobject, jint channels) {
    if (channels != 1 && channels != 2) return 0;
    int error = OPUS_OK;
    auto* decoder = opus_decoder_create(16000, channels, &error);
    return error == OPUS_OK ? reinterpret_cast<jlong>(decoder) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeDecodePacket(
    JNIEnv* env, jobject, jlong handle, jbyteArray packet, jint count, jfloatArray pcm) {
    if (!packet || !pcm || !handle || count < 1 || count > 4000 || env->ExceptionCheck()) return -1;
    const auto size = env->GetArrayLength(packet);
    if (env->ExceptionCheck() || size < count) return -1;
    const auto capacity = env->GetArrayLength(pcm);
    if (env->ExceptionCheck() || capacity < 640) return -1;
    std::array<unsigned char, 4000> input;
    std::array<float, 640> output{};
    env->GetByteArrayRegion(packet, 0, count, reinterpret_cast<jbyte*>(input.data()));
    if (env->ExceptionCheck()) return -1;
    const auto frames = opus_decode_float(reinterpret_cast<OpusDecoder*>(handle), input.data(),
                                          count, output.data(), 320, 0);
    if (frames != 320) return -1;
    env->SetFloatArrayRegion(pcm, 0, 640, output.data());
    return env->ExceptionCheck() ? -1 : frames;
}

extern "C" JNIEXPORT void JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativeDecoderDestroy(
    JNIEnv*, jobject, jlong handle) {
    if (handle) opus_decoder_destroy(reinterpret_cast<OpusDecoder*>(handle));
}

namespace {
struct PrivacyEncoder {
    std::unique_ptr<echovault::IOpusEncoder> encoder = echovault::create_opus_encoder();
    std::vector<uint8_t> output;
    echovault::OggOpusMuxer muxer;
    ~PrivacyEncoder() {
        muxer.abort_and_wipe();
        for (volatile auto& value : output) value = 0;
    }
};
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePrivacyCreate(JNIEnv*, jobject) {
    try {
        auto state = std::make_unique<PrivacyEncoder>();
        state->output.resize(4 * 1024 * 1024);
        if (!state->encoder || state->encoder->is_stub() || !state->encoder->init(16000, 1, 32000)) return 0;
        const auto skip = static_cast<uint16_t>(
            std::min<int64_t>(std::max(state->encoder->lookahead_samples(), 0) * 3LL, UINT16_MAX));
        if (!state->muxer.open_memory(state->output, skip)) return 0;
        return reinterpret_cast<jlong>(state.release());
    } catch (...) {
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePrivacyFrame(
    JNIEnv* env, jobject, jlong handle, jshortArray input) {
    auto* state = reinterpret_cast<PrivacyEncoder*>(handle);
    if (!state || !input || env->ExceptionCheck()) return JNI_FALSE;
    const auto size = env->GetArrayLength(input);
    if (env->ExceptionCheck() || size != 320) return JNI_FALSE;
    std::array<int16_t, 320> frame{};
    std::array<uint8_t, 4000> packet{};
    env->GetShortArrayRegion(input, 0, size, frame.data());
    if (env->ExceptionCheck()) return JNI_FALSE;
    const int n = state->encoder->encode_frame(frame, packet);
    return n > 0 && static_cast<std::size_t>(n) <= packet.size() &&
           state->muxer.write_audio_packet(std::span(packet).first(static_cast<std::size_t>(n)), 960);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePrivacyFinish(
    JNIEnv* env, jobject, jlong handle) {
    auto* state = reinterpret_cast<PrivacyEncoder*>(handle);
    if (!state || env->ExceptionCheck() || !state->muxer.close()) return nullptr;
    const auto size = static_cast<jsize>(state->muxer.bytes_written());
    auto result = env->NewByteArray(size);
    if (!result || env->ExceptionCheck()) return nullptr;
    env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte*>(state->output.data()));
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_melonhu_echovault_audio_nativeengine_NativeAudioEngine_nativePrivacyDestroy(
    JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<PrivacyEncoder*>(handle);
}
