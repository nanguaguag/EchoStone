#pragma once

#include "echovault/biquad_hpf.hpp"
#include "echovault/energy_gate.hpp"
#include "echovault/ogg_opus_muxer.hpp"
#include "echovault/opus_encoder.hpp"
#include "echovault/ring_buffer.hpp"
#include "echovault/vad_interface.hpp"

#include <cstdint>
#include <memory>
#include <span>
#include <string>
#include <vector>

namespace echovault {

struct PipelineConfig {
    int sample_rate_hz = 16000;
    int channels = 1;
    int frame_ms = 20;
    int bitrate_bps = 24000;
    float hpf_cutoff_hz = 120.0f;
    float energy_threshold_dbfs = -42.0f;
    int pre_roll_seconds = 3;
    int hangover_ms = 1200;
    ZcrBounds zcr_bounds{};
    std::string output_dir;
    std::string source_tag = "amb";
};

struct PipelineStats {
    uint64_t frames_processed = 0;
    uint64_t frames_gated_out = 0;
    uint64_t frames_encoded = 0;
    uint64_t bytes_encoded = 0;
    uint64_t segments_written = 0;
    bool recording_active = false;
};

/**
 * Pure C++20 real-time acoustic pipeline:
 * 500ms ingress chunks -> 20ms frames -> L1 HPF -> L2 EnergyGate -> L3 VAD + RingBuffer -> OggOpus.
 * Pre-allocates working buffers in init() to guarantee zero hot-path allocations.
 */
class AudioPipeline final {
public:
    AudioPipeline() = default;
    ~AudioPipeline();

    AudioPipeline(const AudioPipeline&) = delete;
    AudioPipeline& operator=(const AudioPipeline&) = delete;

    bool init(const PipelineConfig& config,
              std::unique_ptr<IVadDetector> vad = nullptr,
              std::unique_ptr<IOpusEncoder> encoder = nullptr);

    int process_pcm(std::span<const int16_t> pcm_interleaved, int64_t timestamp_ms) noexcept;
    int flush_segment() noexcept;
    int update_mode(std::string source_tag, int bitrate_bps);

    [[nodiscard]] PipelineStats stats() const noexcept { return stats_; }
    [[nodiscard]] const PipelineConfig& config() const noexcept { return config_; }
    [[nodiscard]] const std::string& last_segment_path() const noexcept {
        return last_segment_path_;
    }

private:
    static constexpr std::size_t kMaxOpusPacketBytes = 4000;

    void process_single_frame(std::span<int16_t> frame_pcm, int64_t frame_epoch_ms) noexcept;
    bool open_next_segment(int64_t start_epoch_ms) noexcept;
    void close_active_segment() noexcept;
    void encode_and_mux_frame(std::span<const int16_t> pcm_frame) noexcept;

    PipelineConfig config_;
    BiquadHpf hpf_;
    EnergyGate energy_gate_;
    PcmRingBuffer ring_buffer_;
    OggOpusMuxer muxer_;
    std::unique_ptr<IVadDetector> vad_;
    std::unique_ptr<IOpusEncoder> encoder_;

    std::vector<int16_t> frame_scratch_;
    std::vector<int16_t> pre_roll_scratch_;
    std::vector<uint8_t> opus_packet_scratch_;
    std::string last_segment_path_;
    std::size_t frame_sample_count_ = 0;
    std::size_t leftover_samples_ = 0;
    uint32_t segment_seq_ = 0;

    PipelineStats stats_{};
    bool initialized_ = false;
};

}  // namespace echovault
