#pragma once

#include "echovault/soft_agc.hpp"

#include "echovault/biquad_hpf.hpp"
#include "echovault/energy_gate.hpp"
#include "echovault/ogg_opus_muxer.hpp"
#include "echovault/opus_encoder.hpp"
#include "echovault/ram_flashback_ring.hpp"
#include "echovault/ring_buffer.hpp"
#include "echovault/segment_file.hpp"
#include "echovault/vad_interface.hpp"

#include <array>
#include <cstdint>
#include <memory>
#include <span>
#include <string>
#include <utility>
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
    int onset_confirm_ms = 200;
    int vad_reset_after_ms = 500;
    int max_segment_seconds = 300;
    ZcrBounds zcr_bounds{};
    bool enable_fvad = false;
    bool enable_agc = false;
    bool ram_flashback_only = false;
    std::size_t flashback_max_bytes = RamFlashbackRing::kDefaultBytes;
    uint32_t flashback_duration_ms = RamFlashbackRing::kDefaultDurationMs;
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
    int64_t active_segment_start_ms = 0;
    int64_t active_segment_duration_ms = 0;
};

struct CompletedSegmentMeta {
    std::array<char, 512> file_path{};
    std::array<char, 32> source_tag{};
    int64_t start_epoch_ms = 0;
    int64_t duration_ms = 0;
    uint64_t size_bytes = 0;
    int sample_rate_hz = 0;
    int channels = 0;
    int flags = 0;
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

    // Installation is serialized by the owner before the first PCM burst.
    void install_vad(std::unique_ptr<IVadDetector> detector) noexcept { vad_ = std::move(detector); }
    int process_pcm(std::span<const int16_t> pcm_interleaved, int64_t timestamp_ms) noexcept;
    int shred_recent_and_reset() noexcept;
    int flush_segment() noexcept;
    int update_mode(std::string source_tag, int bitrate_bps);
    int set_energy_threshold(float threshold_dbfs) noexcept;
    int set_ram_flashback_mode(bool enabled, std::size_t max_ram_bytes);
    // Runs on the pipeline owner, outside PCM ingestion.
    bool freeze_flashback(const std::string& output_path) const;
    bool freeze_flashback_to_dir(const std::string& output_dir, int64_t timestamp_ms,
                                 std::string& output_path);

    // Poll from the same owner as ingestion. Consume only after delivery succeeds.
    [[nodiscard]] const CompletedSegmentMeta* peek_completed_segment() const noexcept;
    void pop_completed_segment() noexcept;

    [[nodiscard]] PipelineStats stats() const noexcept { return stats_; }
    [[nodiscard]] const PipelineConfig& config() const noexcept { return config_; }
    [[nodiscard]] const std::string& last_segment_path() const noexcept {
        return last_segment_path_;
    }

private:
    bool process_single_frame(std::span<int16_t> frame_pcm, int64_t frame_epoch_ms) noexcept;
    bool open_next_segment(int64_t start_epoch_ms) noexcept;
    bool close_active_segment() noexcept;
    bool encode_and_mux_frame(std::span<const int16_t> pcm_frame, int64_t frame_epoch_ms) noexcept;
    [[nodiscard]] uint16_t pre_skip_48k() const noexcept;
    void store_completion(const std::string& path, int64_t start_ms, int64_t duration_ms,
                          uint64_t size_bytes, int flags) noexcept;

    static constexpr std::size_t kCompletedCapacity = 64;

    PipelineConfig config_;
    BiquadHpf hpf_;
    EnergyGate energy_gate_;
    WebRtcVad web_rtc_;
    SoftAgc agc_;
    PcmRingBuffer ring_buffer_;
    RamFlashbackRing flashback_ring_;
    OggOpusMuxer muxer_;
    std::unique_ptr<IVadDetector> vad_;
    std::unique_ptr<IOpusEncoder> encoder_;

    std::vector<int16_t> frame_scratch_;
    std::vector<int16_t> pre_roll_scratch_;
    std::vector<uint8_t> opus_packet_scratch_;
    std::string last_segment_path_;
    std::size_t frame_sample_count_ = 0;
    std::size_t leftover_samples_ = 0;
    int64_t leftover_epoch_ms_ = 0;
    int onset_frames_required_ = 10;
    int consecutive_candidate_frames_ = 0;
    int vad_reset_after_frames_ = 25;
    int vad_silence_frames_ = 0;
    uint32_t segment_seq_ = 0;
    std::array<CompletedSegmentMeta, kCompletedCapacity> completed_{};
    std::size_t completed_head_ = 0;
    std::size_t completed_count_ = 0;

    PipelineStats stats_{};
    uint32_t base_flashback_duration_ms_ = RamFlashbackRing::kDefaultDurationMs;
    bool initialized_ = false;
};

}  // namespace echovault
