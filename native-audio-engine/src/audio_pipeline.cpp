#include "echovault/audio_pipeline.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <filesystem>
#include <string_view>
#include <utility>

namespace echovault {
namespace {

bool valid_source_tag(std::string_view tag) noexcept {
    return tag.size() < CompletedSegmentMeta{}.source_tag.size() &&
           tag.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789_") == std::string_view::npos;
}

int format_segment_path(std::span<char> path, const char* directory, const char* source,
                        int64_t epoch_ms, uint32_t sequence) noexcept {
    using namespace std::chrono;
    const sys_time<milliseconds> start{milliseconds{epoch_ms}};
    const auto day = floor<days>(start);
    const year_month_day date{day};
    const hh_mm_ss time{start - day};
    return std::snprintf(
        path.data(), path.size(), "%s/%04d%02u%02u_%02d%02d%02d_%03d_%s_%04u.opus",
        directory, static_cast<int>(date.year()), static_cast<unsigned>(date.month()),
        static_cast<unsigned>(date.day()), static_cast<int>(time.hours().count()),
        static_cast<int>(time.minutes().count()), static_cast<int>(time.seconds().count()),
        static_cast<int>(time.subseconds().count()), *source ? source : "amb", sequence);
}

}  // namespace

AudioPipeline::~AudioPipeline() {
    flush_segment();
}

bool AudioPipeline::init(const PipelineConfig& config,
                         std::unique_ptr<IVadDetector> vad,
                         std::unique_ptr<IOpusEncoder> encoder) {
    if (config.sample_rate_hz <= 0 || (config.channels != 1 && config.channels != 2) ||
        config.frame_ms <= 0 || config.frame_ms > 120 || config.max_segment_seconds <= 0 ||
        config.pre_roll_seconds < 0 || config.pre_roll_seconds > 5 || !valid_source_tag(config.source_tag) ||
        (config.ram_flashback_only &&
         (config.flashback_max_bytes < RamFlashbackRing::kMaxPacketBytes ||
          config.flashback_duration_ms < static_cast<uint32_t>(config.frame_ms)))) {
        return false;
    }
    const auto samples_ms = static_cast<int64_t>(config.sample_rate_hz) * config.frame_ms;
    if (samples_ms % 1000 != 0 || samples_ms < 1000) {
        return false;
    }

    flush_segment();
    initialized_ = false;
    config_ = config;
    base_flashback_duration_ms_ = config.flashback_duration_ms;
    if (config_.source_tag == "sos") {
        config_.flashback_duration_ms = std::min(base_flashback_duration_ms_, 120000U);
    }
    frame_sample_count_ = static_cast<std::size_t>(samples_ms / 1000) * config_.channels;
    hpf_.configure(config_.sample_rate_hz, config_.hpf_cutoff_hz);
    energy_gate_.configure(config_.energy_threshold_dbfs, config_.frame_ms, config_.hangover_ms,
                           config_.sample_rate_hz, config_.channels, config_.zcr_bounds);

    agc_.reset();
    if (!web_rtc_.init(config_.enable_fvad && config_.sample_rate_hz == 16000 &&
                       config_.channels == 1 && config_.frame_ms == 20)) return false;
    vad_ = std::move(vad);
    encoder_ = encoder ? std::move(encoder) : create_opus_encoder();
    if (!encoder_->init(config_.sample_rate_hz, config_.channels, config_.bitrate_bps) ||
        (config_.ram_flashback_only && encoder_->is_stub())) {
        return false;
    }

    const auto pre_roll_frames = static_cast<std::size_t>(config_.pre_roll_seconds * 1000 / config_.frame_ms);
    const std::size_t pre_roll_samples = pre_roll_frames * frame_sample_count_;
    ring_buffer_.reserve(pre_roll_samples);
    flashback_ring_ = RamFlashbackRing{};
    if (config_.ram_flashback_only) {
        flashback_ring_.reserve(config_.flashback_max_bytes,
                                config_.flashback_duration_ms / config_.frame_ms,
                                config_.flashback_duration_ms);
    }

    frame_scratch_.assign(frame_sample_count_, 0);
    pre_roll_scratch_.assign(pre_roll_samples, 0);
    opus_packet_scratch_.assign(RamFlashbackRing::kMaxPacketBytes, 0);
    last_segment_path_.reserve(512);
    last_segment_path_.clear();
    leftover_samples_ = 0;
    const int safe_onset_ms = std::max(config_.onset_confirm_ms, 0);
    onset_frames_required_ = safe_onset_ms / config_.frame_ms + (safe_onset_ms % config_.frame_ms != 0);
    consecutive_candidate_frames_ = 0;
    const int safe_reset_ms = std::max(config_.vad_reset_after_ms, 0);
    vad_reset_after_frames_ = safe_reset_ms / config_.frame_ms + (safe_reset_ms % config_.frame_ms != 0);
    vad_silence_frames_ = 0;
    segment_seq_ = 0;
    completed_head_ = 0;
    completed_count_ = 0;
    stats_ = PipelineStats{};
    initialized_ = true;
    return true;
}

int AudioPipeline::process_pcm(std::span<const int16_t> pcm_interleaved, int64_t timestamp_ms) noexcept {
    if (!initialized_ || pcm_interleaved.size() % config_.channels != 0) {
        return -1;
    }

    const auto samples_per_second = static_cast<int64_t>(config_.sample_rate_hz) * config_.channels;
    std::size_t offset = 0;
    bool ok = true;
    while (offset < pcm_interleaved.size()) {
        if (leftover_samples_ == 0) {
            leftover_epoch_ms_ = timestamp_ms + static_cast<int64_t>(offset) * 1000 / samples_per_second;
        }
        const auto take = std::min(frame_sample_count_ - leftover_samples_, pcm_interleaved.size() - offset);
        std::copy_n(pcm_interleaved.data() + offset, take, frame_scratch_.data() + leftover_samples_);
        leftover_samples_ += take;
        offset += take;
        if (leftover_samples_ == frame_sample_count_) {
            ok = process_single_frame(frame_scratch_, leftover_epoch_ms_) && ok;
            leftover_samples_ = 0;
        }
    }
    return ok ? 0 : -2;
}

bool AudioPipeline::process_single_frame(std::span<int16_t> frame_pcm,
                                         int64_t frame_epoch_ms) noexcept {
    ++stats_.frames_processed;
    hpf_.process_in_place(frame_pcm, config_.channels);
    if (config_.ram_flashback_only) {
        return encode_and_mux_frame(frame_pcm, frame_epoch_ms);
    }

    const bool ambient = config_.source_tag.empty() || config_.source_tag == "amb" || config_.source_tag == "bt";
    const bool voiced = !ambient || web_rtc_.accepts(frame_pcm);
    const EnergyMetrics metrics = energy_gate_.evaluate(frame_pcm, voiced, /*apply_hangover=*/false);
    const bool candidate = metrics.speech_candidate &&
                           (!vad_ || vad_->is_speech(frame_pcm, config_.sample_rate_hz));
    const bool recording = stats_.recording_active;
    bool gate_open = candidate;
    if (candidate) {
        energy_gate_.trigger_hangover();
        vad_silence_frames_ = 0;
        if (!recording) ++consecutive_candidate_frames_;
    } else if (recording) {
        gate_open = energy_gate_.tick_hangover();
        vad_silence_frames_ = 0;
    } else {
        consecutive_candidate_frames_ = 0;
        if (!metrics.speech_candidate && vad_) {
            // Preserve stateful VAD LSTM context across brief energy dips (< vad_reset_after_ms).
            ++vad_silence_frames_;
            if (vad_reset_after_frames_ == 0 || vad_silence_frames_ >= vad_reset_after_frames_) {
                vad_->reset();
                vad_silence_frames_ = 0;
            }
        } else {
            vad_silence_frames_ = 0;
        }
    }
    const int required_onset = ambient ? onset_frames_required_ : 0;
    const bool onset_confirmed = recording || (candidate && consecutive_candidate_frames_ >= std::max(1, required_onset));
    if (!onset_confirmed || (!candidate && !(recording && gate_open))) {
        const bool closed = close_active_segment();
        ring_buffer_.push(frame_pcm);
        ++stats_.frames_gated_out;
        return closed;
    }
    const bool apply_agc = ambient && config_.channels == 1 && (config_.enable_agc || config_.bitrate_bps == 32000);
    bool ok = true;
    if (!recording) {
        consecutive_candidate_frames_ = 0;
        const auto preroll = ring_buffer_.read_chronological(pre_roll_scratch_);
        const auto frames = static_cast<int64_t>(preroll / frame_sample_count_);
        auto epoch_ms = std::max<int64_t>(0, frame_epoch_ms - frames * config_.frame_ms);
        for (std::size_t pos = 0; pos < preroll; pos += frame_sample_count_) {
            const auto pre_frame = std::span<int16_t>(pre_roll_scratch_).subspan(pos, frame_sample_count_);
            if (apply_agc) {
                agc_.process(pre_frame);
            }
            if (!encode_and_mux_frame(pre_frame, epoch_ms)) {
                ok = false;
                break;
            }
            epoch_ms += config_.frame_ms;
        }
        ring_buffer_.clear();
        if (!ok) {
            return false;
        }
    }
    if (apply_agc) {
        agc_.process(frame_pcm);
    }
    return encode_and_mux_frame(frame_pcm, frame_epoch_ms);
}

bool AudioPipeline::encode_and_mux_frame(std::span<const int16_t> pcm_frame,
                                         int64_t frame_epoch_ms) noexcept {
    bool ok = true;
    if (!config_.ram_flashback_only) {
        const auto max_duration = static_cast<int64_t>(config_.max_segment_seconds) * 1000;
        if (stats_.active_segment_duration_ms > 0 &&
            stats_.active_segment_duration_ms + config_.frame_ms > max_duration) {
            ok = close_active_segment();
        }
        if (!stats_.recording_active && !open_next_segment(frame_epoch_ms)) {
            return false;
        }
    }

    const int encoded = encoder_->encode_frame(pcm_frame, opus_packet_scratch_);
    if (encoded <= 0 || static_cast<std::size_t>(encoded) > opus_packet_scratch_.size()) {
        return false;
    }

    const auto packet = std::span<const uint8_t>(opus_packet_scratch_).first(static_cast<std::size_t>(encoded));
    if (config_.ram_flashback_only) {
        if (!flashback_ring_.push(packet, config_.frame_ms)) {
            return false;
        }
        stats_.recording_active = true;
    } else if (muxer_.is_open() && !muxer_.write_audio_packet(packet, config_.frame_ms * 48)) {
        muxer_.close();
        std::remove(last_segment_path_.c_str());
        stats_.recording_active = false;
        stats_.active_segment_start_ms = 0;
        stats_.active_segment_duration_ms = 0;
        return false;
    }

    ++stats_.frames_encoded;
    stats_.bytes_encoded += static_cast<uint64_t>(encoded);
    if (!config_.ram_flashback_only) {
        stats_.active_segment_duration_ms += config_.frame_ms;
    }
    return ok;
}

bool AudioPipeline::open_next_segment(int64_t start_epoch_ms) noexcept {
    if (!config_.output_dir.empty() && !encoder_->is_stub()) {
        if (completed_count_ == completed_.size()) {
            return false;
        }
        std::array<char, 512> path{};
        const int written = format_segment_path(path, config_.output_dir.c_str(), config_.source_tag.c_str(),
                                                start_epoch_ms, ++segment_seq_);
        if (written <= 0 || static_cast<std::size_t>(written) >= path.size()) {
            return false;
        }

        last_segment_path_.assign(path.data(), static_cast<std::size_t>(written));
        if (!muxer_.open(last_segment_path_, config_.sample_rate_hz, config_.channels,
                         pre_skip_48k(), 0x45560000U + segment_seq_)) {
            return false;
        }
    }
    stats_.recording_active = true;
    stats_.active_segment_start_ms = start_epoch_ms;
    return true;
}

uint16_t AudioPipeline::pre_skip_48k() const noexcept {
    const auto lookahead = static_cast<int64_t>(std::max(encoder_->lookahead_samples(), 0));
    return static_cast<uint16_t>(std::min<int64_t>(lookahead * 48000 / config_.sample_rate_hz, UINT16_MAX));
}

bool AudioPipeline::close_active_segment() noexcept {
    if (stats_.recording_active) {
        if (vad_) vad_->reset();
        consecutive_candidate_frames_ = 0;
        vad_silence_frames_ = 0;
    }
    const auto start_ms = stats_.active_segment_start_ms;
    const auto duration_ms = stats_.active_segment_duration_ms;
    stats_.recording_active = false;
    stats_.active_segment_start_ms = 0;
    stats_.active_segment_duration_ms = 0;
    if (!muxer_.is_open()) {
        return true;
    }
    if (muxer_.granule_position_48k() == 0 || !muxer_.close()) {
        muxer_.close();
        std::remove(last_segment_path_.c_str());
        return false;
    }
    store_completion(last_segment_path_, start_ms, duration_ms, muxer_.bytes_written(), 0);
    return true;
}

int AudioPipeline::shred_recent_and_reset() noexcept {
    if (!initialized_) return -1;
    const bool open = muxer_.is_open();
    const bool wiped = muxer_.abort_and_wipe();
    bool removed = !open || std::remove(last_segment_path_.c_str()) == 0;
    // Also remove and wipe any completed-but-unpolled segments still sitting in the capture FIFO.
    while (completed_count_ != 0) {
        auto& event = completed_[completed_head_];
        if (event.file_path[0] != '\0') {
            if (!SegmentFile::wipe_and_remove(event.file_path.data())) removed = false;
        }
        for (volatile char& ch : event.file_path) ch = '\0';
        for (volatile char& ch : event.source_tag) ch = '\0';
        event.start_epoch_ms = 0;
        event.duration_ms = 0;
        event.size_bytes = 0;
        event.sample_rate_hz = 0;
        event.channels = 0;
        event.flags = 0;
        completed_head_ = (completed_head_ + 1) % completed_.size();
        --completed_count_;
    }
    completed_head_ = 0;
    last_segment_path_.clear();
    ring_buffer_.shred();
    flashback_ring_.shred();
    encoder_->reset_history();
    for (volatile auto& value : frame_scratch_) value = 0;
    for (volatile auto& value : pre_roll_scratch_) value = 0;
    for (volatile auto& value : opus_packet_scratch_) value = 0;
    const bool reset = flush_segment() == 0;
    return wiped && removed && reset ? 0 : -2;
}

int AudioPipeline::flush_segment() noexcept {
    if (!initialized_) {
        return -1;
    }
    const bool closed = close_active_segment();
    leftover_samples_ = 0;
    consecutive_candidate_frames_ = 0;
    vad_silence_frames_ = 0;
    ring_buffer_.clear();
    energy_gate_.reset();
    agc_.reset();
    web_rtc_.reset();
    hpf_.reset();
    if (vad_) {
        vad_->reset();
    }
    return closed ? 0 : -2;
}

int AudioPipeline::update_mode(std::string source_tag, int bitrate_bps) {
    if (!initialized_ || !valid_source_tag(source_tag)) {
        return -1;
    }
    if (config_.source_tag != source_tag && flush_segment() != 0) {
        return -2;
    }
    if (!encoder_->set_bitrate(bitrate_bps)) {
        return -2;
    }
    config_.flashback_duration_ms = source_tag == "sos"
        ? std::min(base_flashback_duration_ms_, 120000U)
        : base_flashback_duration_ms_;
    config_.source_tag = std::move(source_tag);
    if (config_.bitrate_bps != bitrate_bps) agc_.reset();
    config_.bitrate_bps = bitrate_bps;
    return 0;
}

int AudioPipeline::set_energy_threshold(float threshold_dbfs) noexcept {
    if (!initialized_) {
        return -1;
    }
    config_.energy_threshold_dbfs = threshold_dbfs;
    energy_gate_.set_threshold_dbfs(threshold_dbfs);
    return 0;
}

int AudioPipeline::set_ram_flashback_mode(bool enabled, std::size_t max_ram_bytes) {
    if (!initialized_ || (enabled && (encoder_->is_stub() || max_ram_bytes < RamFlashbackRing::kMaxPacketBytes))) {
        return -1;
    }
    if (enabled == config_.ram_flashback_only && (!enabled || max_ram_bytes == config_.flashback_max_bytes)) {
        return 0;
    }
    RamFlashbackRing ring;
    if (enabled) {
        ring.reserve(max_ram_bytes, config_.flashback_duration_ms / config_.frame_ms,
                     config_.flashback_duration_ms);
    }
    if (flush_segment() != 0) {
        return -2;
    }
    flashback_ring_ = std::move(ring);
    config_.ram_flashback_only = enabled;
    config_.flashback_max_bytes = max_ram_bytes;
    return 0;
}

bool AudioPipeline::freeze_flashback(const std::string& output_path) const {
    return initialized_ && config_.ram_flashback_only &&
           flashback_ring_.freeze_to_ogg_opus(output_path, config_.sample_rate_hz,
                                             config_.channels, pre_skip_48k());
}

bool AudioPipeline::freeze_flashback_to_dir(const std::string& output_dir, int64_t timestamp_ms,
                                            std::string& output_path) {
    const auto duration_ms = static_cast<int64_t>(flashback_ring_.duration_ms());
    if (output_dir.empty() || completed_count_ == completed_.size() || duration_ms == 0 ||
        timestamp_ms < duration_ms) {
        return false;
    }

    const auto start_ms = timestamp_ms - duration_ms;
    std::array<char, 512> path{};
    const int written = format_segment_path(path, output_dir.c_str(), config_.source_tag.c_str(),
                                            start_ms, ++segment_seq_);
    if (written <= 0 || static_cast<std::size_t>(written) >= path.size()) {
        return false;
    }
    output_path.assign(path.data(), static_cast<std::size_t>(written));
    if (!freeze_flashback(output_path)) {
        return false;
    }

    std::error_code error;
    const auto bytes = std::filesystem::file_size(output_path, error);
    if (error) {
        std::remove(output_path.c_str());
        return false;
    }
    constexpr int kFlashbackFlag = 8;
    store_completion(output_path, start_ms, duration_ms, bytes, kFlashbackFlag);
    return true;
}

const CompletedSegmentMeta* AudioPipeline::peek_completed_segment() const noexcept {
    return completed_count_ == 0 ? nullptr : &completed_[completed_head_];
}

void AudioPipeline::pop_completed_segment() noexcept {
    if (completed_count_ != 0) {
        completed_head_ = (completed_head_ + 1) % completed_.size();
        --completed_count_;
    }
}

void AudioPipeline::store_completion(const std::string& path, int64_t start_ms, int64_t duration_ms,
                                     uint64_t size_bytes, int flags) noexcept {
    auto& event = completed_[(completed_head_ + completed_count_) % completed_.size()];
    std::copy_n(path.c_str(), path.size() + 1, event.file_path.data());
    const std::string_view tag = config_.source_tag.empty()
        ? std::string_view{"amb"} : std::string_view{config_.source_tag};
    std::copy(tag.begin(), tag.end(), event.source_tag.begin());
    event.source_tag[tag.size()] = '\0';
    event.start_epoch_ms = start_ms;
    event.duration_ms = duration_ms;
    event.size_bytes = size_bytes;
    event.sample_rate_hz = config_.sample_rate_hz;
    event.channels = config_.channels;
    event.flags = flags;
    ++completed_count_;
    ++stats_.segments_written;
}

}  // namespace echovault
