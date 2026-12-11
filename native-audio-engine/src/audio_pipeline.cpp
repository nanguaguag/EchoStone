#include "echovault/audio_pipeline.hpp"

#include <algorithm>
#include <array>
#include <cstdio>
#include <ctime>
#include <utility>

namespace echovault {

AudioPipeline::~AudioPipeline() {
    flush_segment();
}

bool AudioPipeline::init(const PipelineConfig& config,
                         std::unique_ptr<IVadDetector> vad,
                         std::unique_ptr<IOpusEncoder> encoder) {
    if (config.sample_rate_hz <= 0 || (config.channels != 1 && config.channels != 2) ||
        config.frame_ms <= 0) {
        return false;
    }

    flush_segment();
    config_ = config;
    frame_sample_count_ = static_cast<std::size_t>(
        (config_.sample_rate_hz / 1000) * config_.frame_ms * config_.channels);
    if (frame_sample_count_ == 0) {
        return false;
    }

    hpf_.configure(config_.sample_rate_hz, config_.hpf_cutoff_hz);
    energy_gate_.configure(config_.energy_threshold_dbfs, config_.frame_ms, config_.hangover_ms,
                           config_.sample_rate_hz, config_.channels, config_.zcr_bounds);

    const std::size_t pre_roll_samples = static_cast<std::size_t>(
        std::max(config_.pre_roll_seconds, 0) * config_.sample_rate_hz * config_.channels);
    ring_buffer_.reserve(pre_roll_samples);

    vad_ = std::move(vad);
    encoder_ = encoder ? std::move(encoder) : create_opus_encoder();
    if (!encoder_->init(config_.sample_rate_hz, config_.channels, config_.bitrate_bps)) {
        return false;
    }

    frame_scratch_.assign(frame_sample_count_, 0);
    pre_roll_scratch_.assign(pre_roll_samples, 0);
    opus_packet_scratch_.assign(kMaxOpusPacketBytes, 0);
    last_segment_path_.reserve(512);
    last_segment_path_.clear();
    leftover_samples_ = 0;
    segment_seq_ = 0;
    stats_ = PipelineStats{};
    initialized_ = true;
    return true;
}

int AudioPipeline::process_pcm(std::span<const int16_t> pcm_interleaved, int64_t timestamp_ms) noexcept {
    if (!initialized_) {
        return -1;
    }
    if (pcm_interleaved.empty()) {
        return 0;
    }

    std::size_t offset = 0;
    const std::size_t total = pcm_interleaved.size();
    int64_t frame_epoch_ms = timestamp_ms;

    if (leftover_samples_ > 0) {
        const std::size_t needed = frame_sample_count_ - leftover_samples_;
        const std::size_t take = std::min(needed, total);
        std::copy_n(pcm_interleaved.data(), take, frame_scratch_.data() + leftover_samples_);
        leftover_samples_ += take;
        offset += take;

        if (leftover_samples_ == frame_sample_count_) {
            process_single_frame(frame_scratch_, frame_epoch_ms);
            frame_epoch_ms += config_.frame_ms;
            leftover_samples_ = 0;
        }
    }

    while (offset + frame_sample_count_ <= total) {
        std::copy_n(pcm_interleaved.data() + offset, frame_sample_count_, frame_scratch_.data());
        process_single_frame(frame_scratch_, frame_epoch_ms);
        frame_epoch_ms += config_.frame_ms;
        offset += frame_sample_count_;
    }

    const std::size_t trailing = total - offset;
    if (trailing > 0) {
        std::copy_n(pcm_interleaved.data() + offset, trailing, frame_scratch_.data());
        leftover_samples_ = trailing;
    }

    return 0;
}

void AudioPipeline::process_single_frame(std::span<int16_t> frame_pcm,
                                         int64_t frame_epoch_ms) noexcept {
    ++stats_.frames_processed;

    hpf_.process_in_place(frame_pcm, config_.channels);
    const EnergyMetrics metrics = energy_gate_.evaluate(frame_pcm);
    const bool speech = metrics.gate_open && (vad_
        ? vad_->is_speech(frame_pcm, config_.sample_rate_hz)
        : stats_.recording_active || metrics.speech_candidate);

    if (!speech) {
        if (stats_.recording_active) {
            close_active_segment();
        }
        ring_buffer_.push(frame_pcm);
        ++stats_.frames_gated_out;
        stats_.recording_active = false;
        return;
    }

    if (!stats_.recording_active) {
        open_next_segment(frame_epoch_ms);
        if (!pre_roll_scratch_.empty()) {
            const std::size_t pre_samples = ring_buffer_.read_chronological(pre_roll_scratch_);
            for (std::size_t pos = 0; pos + frame_sample_count_ <= pre_samples;
                 pos += frame_sample_count_) {
                const auto pre_frame =
                    std::span<const int16_t>(pre_roll_scratch_).subspan(pos, frame_sample_count_);
                encode_and_mux_frame(pre_frame);
            }
            ring_buffer_.clear();
        }
    }

    stats_.recording_active = true;
    encode_and_mux_frame(frame_pcm);
}

void AudioPipeline::encode_and_mux_frame(std::span<const int16_t> pcm_frame) noexcept {
    const int encoded = encoder_->encode_frame(pcm_frame, opus_packet_scratch_);
    if (encoded <= 0) {
        return;
    }

    ++stats_.frames_encoded;
    stats_.bytes_encoded += static_cast<uint64_t>(encoded);

    if (muxer_.is_open()) {
        const uint32_t granule_inc_48k = static_cast<uint32_t>(config_.frame_ms * 48);
        muxer_.write_audio_packet(
            std::span<const uint8_t>(opus_packet_scratch_).subspan(0, static_cast<std::size_t>(encoded)),
            granule_inc_48k);
    }
}

bool AudioPipeline::open_next_segment(int64_t start_epoch_ms) noexcept {
    if (config_.output_dir.empty() || encoder_->is_stub()) {
        return false;
    }

    const std::time_t secs = static_cast<std::time_t>(start_epoch_ms / 1000);
    const int millis = static_cast<int>(std::max<int64_t>(start_epoch_ms % 1000, 0));
    std::tm tm_utc{};
#if defined(_WIN32)
    gmtime_s(&tm_utc, &secs);
#else
    gmtime_r(&secs, &tm_utc);
#endif

    ++segment_seq_;
    std::array<char, 512> path_buf{};
    const int written = std::snprintf(
        path_buf.data(),
        path_buf.size(),
        "%s/%04d%02d%02d_%02d%02d%02d_%03d_%s_%04u.opus",
        config_.output_dir.c_str(),
        tm_utc.tm_year + 1900,
        tm_utc.tm_mon + 1,
        tm_utc.tm_mday,
        tm_utc.tm_hour,
        tm_utc.tm_min,
        tm_utc.tm_sec,
        millis,
        config_.source_tag.empty() ? "amb" : config_.source_tag.c_str(),
        segment_seq_);
    if (written <= 0 || static_cast<std::size_t>(written) >= path_buf.size()) {
        return false;
    }

    last_segment_path_.assign(path_buf.data(), static_cast<std::size_t>(written));
    const int rate_scale = std::max(48000 / config_.sample_rate_hz, 1);
    const uint16_t pre_skip_48k = static_cast<uint16_t>(
        std::max(encoder_->lookahead_samples(), 0) * rate_scale);

    return muxer_.open(
        last_segment_path_,
        config_.sample_rate_hz,
        config_.channels,
        pre_skip_48k,
        0x45560000U + segment_seq_);
}

void AudioPipeline::close_active_segment() noexcept {
    if (muxer_.is_open()) {
        if (muxer_.close()) {
            ++stats_.segments_written;
        }
    }
}

int AudioPipeline::flush_segment() noexcept {
    if (!initialized_) {
        return -1;
    }
    close_active_segment();
    stats_.recording_active = false;
    leftover_samples_ = 0;
    ring_buffer_.clear();
    energy_gate_.reset();
    if (vad_) {
        vad_->reset();
    }
    return 0;
}

int AudioPipeline::update_mode(std::string source_tag, int bitrate_bps) {
    if (!initialized_) {
        return -1;
    }
    config_.source_tag = std::move(source_tag);
    config_.bitrate_bps = bitrate_bps;
    return encoder_->set_bitrate(bitrate_bps) ? 0 : -2;
}

}  // namespace echovault
