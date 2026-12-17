#include "echovault/audio_pipeline.hpp"
#include "echovault/biquad_hpf.hpp"
#include "echovault/energy_gate.hpp"
#include "echovault/ogg_opus_muxer.hpp"
#include "echovault/ring_buffer.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <new>
#include <numbers>
#include <vector>

#if ECHOVAULT_HAS_OPUS
#include <opus.h>
#endif

namespace {
thread_local bool watch_allocations = false;
thread_local std::size_t allocation_count = 0;
}

[[gnu::noinline]] void* operator new(std::size_t size) {
    allocation_count += watch_allocations;
    if (void* ptr = std::malloc(std::max<std::size_t>(size, 1))) {
        return ptr;
    }
    throw std::bad_alloc{};
}

[[gnu::noinline]] void operator delete(void* ptr) noexcept { std::free(ptr); }
[[gnu::noinline]] void operator delete(void* ptr, std::size_t) noexcept { std::free(ptr); }

namespace {

int g_failures = 0;

#define EV_CHECK(cond, msg)                                                      \
    do {                                                                         \
        if (!(cond)) {                                                           \
            std::fprintf(stderr, "[FAIL] %s:%d: %s\n", __FILE__, __LINE__, msg); \
            ++g_failures;                                                        \
        }                                                                        \
    } while (0)

double measure_rms(const std::vector<int16_t>& buf) {
    if (buf.empty()) return 0.0;
    double sum_sq = 0.0;
    for (int16_t s : buf) {
        const double x = static_cast<double>(s);
        sum_sq += x * x;
    }
    return std::sqrt(sum_sq / static_cast<double>(buf.size()));
}

std::vector<int16_t> generate_sine(double freq_hz, int sample_rate_hz, int duration_ms, double amp) {
    const std::size_t n = static_cast<std::size_t>((sample_rate_hz / 1000) * duration_ms);
    std::vector<int16_t> out(n, 0);
    for (std::size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(sample_rate_hz);
        out[i] = static_cast<int16_t>(
            std::lround(amp * std::sin(2.0 * std::numbers::pi * freq_hz * t)));
    }
    return out;
}

uint32_t read_le32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8U) |
           (static_cast<uint32_t>(p[2]) << 16U) |
           (static_cast<uint32_t>(p[3]) << 24U);
}

uint64_t read_le64(const uint8_t* p) {
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) {
        v |= (static_cast<uint64_t>(p[i]) << (i * 8));
    }
    return v;
}

void test_biquad_hpf_attenuates_pocket_rumble() {
    echovault::BiquadHpf hpf;
    hpf.configure(16000, 120.0f);

    auto low_rumble = generate_sine(30.0, 16000, 500, 12000.0);
    const double raw_low_rms = measure_rms(low_rumble);
    hpf.process_in_place(low_rumble, 1);
    const double filtered_low_rms = measure_rms(low_rumble);

    const double low_atten_db = 20.0 * std::log10(raw_low_rms / std::max(filtered_low_rms, 1.0));
    EV_CHECK(low_atten_db > 15.0, "30Hz pocket rumble must attenuate by >15 dB");

    hpf.reset();
    auto speech_band = generate_sine(1000.0, 16000, 500, 12000.0);
    const double raw_hi_rms = measure_rms(speech_band);
    hpf.process_in_place(speech_band, 1);
    const double filtered_hi_rms = measure_rms(speech_band);
    const double pass_loss_db = 20.0 * std::log10(raw_hi_rms / std::max(filtered_hi_rms, 1.0));
    EV_CHECK(pass_loss_db < 1.0, "1kHz voice band must pass with <1 dB loss");
}

double filter_loss_db(echovault::BiquadHpf& filter, double frequency_hz) {
    auto pcm = generate_sine(frequency_hz, 16000, 1000, 12000.0);
    const double input_rms = measure_rms(pcm);
    filter.reset();
    filter.process_in_place(pcm);
    // Skip the initial step response before measuring the steady-state transfer function.
    pcm.erase(pcm.begin(), pcm.begin() + 8000);
    return 20.0 * std::log10(input_rms / measure_rms(pcm));
}

void test_biquad_hpf_sweep_and_stereo() {
    echovault::BiquadHpf filter;
    EV_CHECK(filter_loss_db(filter, 20.0) > 28.0, "20Hz rumble attenuates by over 28dB");
    EV_CHECK(filter_loss_db(filter, 40.0) > 15.0, "40Hz rumble attenuates by over 15dB");
    const double loss_80_hz = filter_loss_db(filter, 80.0);
    EV_CHECK(loss_80_hz > 7.0 && loss_80_hz < 9.0, "80Hz follows the Butterworth transition");
    for (double frequency_hz : {300.0, 1000.0, 4000.0}) {
        EV_CHECK(std::abs(filter_loss_db(filter, frequency_hz)) < 1.5, "Passband loss stays below 1.5dB");
    }

    filter.set_cutoff(240.0f);
    EV_CHECK(filter.cutoff_hz() == 240.0f && filter.sample_rate_hz() == 16000,
             "Reconfiguration retains the sampling rate");
    EV_CHECK(filter_loss_db(filter, 40.0) > 28.0, "Higher cutoff further attenuates rumble");
    filter.set_cutoff(120.0f);

    auto rumble = generate_sine(30.0, 16000, 500, 12000.0);
    auto speech = generate_sine(1000.0, 16000, 500, 12000.0);
    std::vector<int16_t> stereo(rumble.size() * 2);
    for (std::size_t i = 0; i < rumble.size(); ++i) {
        stereo[i * 2] = rumble[i];
        stereo[i * 2 + 1] = speech[i];
    }
    filter.process_in_place(stereo, 2);
    echovault::BiquadHpf mono;
    mono.process_in_place(rumble);
    mono.reset();
    mono.process_in_place(speech);
    for (std::size_t i = 0; i < rumble.size(); ++i) {
        EV_CHECK(stereo[i * 2] == rumble[i] && stereo[i * 2 + 1] == speech[i],
                 "Stereo output equals two independently filtered mono tracks");
    }
}

void test_energy_gate_and_hangover() {
    echovault::EnergyGate gate;
    gate.configure(-40.0f, 20, 60);  // 3 frames hangover

    std::vector<int16_t> silence(320, 0);
    EV_CHECK(!gate.evaluate(silence).gate_open, "Initial silence keeps gate closed");

    auto tone = generate_sine(1000.0, 16000, 20, 8000.0);
    EV_CHECK(gate.evaluate(tone).gate_open, "Loud frame opens gate");

    EV_CHECK(gate.evaluate(silence).gate_open, "Hangover frame 1 stays open");
    EV_CHECK(gate.evaluate(silence).gate_open, "Hangover frame 2 stays open");
    EV_CHECK(gate.evaluate(silence).gate_open, "Hangover frame 3 stays open");
    EV_CHECK(!gate.evaluate(silence).gate_open, "Gate closes after hangover expires");
}

void test_zcr_bounds_and_stereo_detection() {
    const std::vector<int16_t> dc(320, 8000);
    const auto hiss = generate_sine(6000.0, 16000, 20, 8000.0);
    const auto speech = generate_sine(1000.0, 16000, 20, 8000.0);
    echovault::EnergyZcrVad detector;
    EV_CHECK(!detector.is_speech(dc, 16000), "Lower crossing bound rejects loud DC");
    EV_CHECK(!detector.is_speech(hiss, 16000), "Upper crossing bound rejects high-frequency hiss");
    EV_CHECK(detector.is_speech(speech, 16000), "RMS and crossing bounds admit speech-band frames");
    echovault::EnergyZcrVad energy_only(-42.0f, 1, {.enabled = false});
    EV_CHECK(energy_only.is_speech(dc, 16000), "Crossing bounds may be disabled");

    echovault::EnergyGate stereo_gate;
    stereo_gate.configure(-42.0f, 20, 0, 16000, 2);
    std::array<int16_t, 640> stereo{};
    for (std::size_t i = 0; i < dc.size(); ++i) {
        stereo[i * 2] = dc[i];
        stereo[i * 2 + 1] = -dc[i];
    }
    EV_CHECK(!stereo_gate.evaluate(stereo).gate_open, "Opposite DC tracks have no within-channel crossings");
    for (std::size_t i = 0; i < dc.size(); ++i) {
        stereo[i * 2 + 1] = speech[i] / 10;
    }
    EV_CHECK(stereo_gate.evaluate(stereo).speech_candidate, "Quieter speech survives louder DC on the other track");
}

void test_pipeline_rejects_pocket_noise() {
    auto pocket = generate_sine(40.0, 16000, 1000, 12000.0);
    const auto rub = generate_sine(25.0, 16000, 200, 9500.0);
    for (std::size_t i = 0; i < rub.size(); ++i) {
        const double fade = std::sin(std::numbers::pi * i / rub.size());
        pocket[4000 + i] += static_cast<int16_t>(rub[i] * fade * fade);
    }

    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init({}), "Pocket pipeline initializes");
    EV_CHECK(pipeline.process_pcm(pocket, 1000) == 0, "Synthetic pocket burst processes cleanly");
    EV_CHECK(pipeline.stats().frames_gated_out == 50 && pipeline.stats().frames_encoded == 0,
             "Rumble plus a cloth-rub burst stays below the combined speech gate");
    const auto speech = generate_sine(800.0, 16000, 200, 9000.0);
    EV_CHECK(pipeline.process_pcm(speech, 2000) == 0 && pipeline.stats().recording_active,
             "Speech following the pocket burst triggers recording");
    EV_CHECK(pipeline.stats().frames_encoded == 60, "Speech encodes with all 50 preceding pre-roll frames");
}

void test_ring_buffer_chronological_wrap() {
    echovault::PcmRingBuffer rb(5);
    const int16_t chunk1[] = {1, 2, 3};
    const int16_t chunk2[] = {4, 5, 6, 7};
    rb.push(chunk1);
    rb.push(chunk2);

    EV_CHECK(rb.size() == 5, "RingBuffer retains capacity count after wrap");
    int16_t out[5]{};
    const std::size_t n = rb.read_chronological(out);
    EV_CHECK(n == 5, "read_chronological returns 5 samples");
    EV_CHECK(out[0] == 3 && out[1] == 4 && out[2] == 5 && out[3] == 6 && out[4] == 7,
             "RingBuffer preserves chronological order after overwrite");
}

void test_stateful_vad() {
    struct WindowVad final : echovault::IVadDetector {
        std::size_t pending = 0;
        int windows = 0;
        bool is_speech(std::span<const int16_t> pcm, int) noexcept override {
            pending += pcm.size();
            if (pending >= 512) {
                pending -= 512;
                ++windows;
            }
            return windows > 0;
        }
        void reset() noexcept override { pending = 0; windows = 0; }
    };
    echovault::AudioPipeline pipeline;
    auto detector = std::make_unique<WindowVad>();
    auto* state = detector.get();
    EV_CHECK(pipeline.init({}, std::move(detector)), "Stateful detector initializes");
    const auto samples = generate_sine(800.0, 16000, 60, 9000.0);
    watch_allocations = true;
    const auto result = pipeline.process_pcm(samples, 1000);
    watch_allocations = false;
    EV_CHECK(result == 0 && state->windows == 1 && state->pending == 448, "Carry across 20 ms frames");
    EV_CHECK(allocation_count == 0, "Stateful VAD allocates nothing");
    EV_CHECK(pipeline.flush_segment() == 0 && !state->windows && !state->pending, "Flush clears VAD");
}

void test_three_second_ring_and_pipeline_preroll() {
    constexpr std::size_t kCapacity = 48000;
    std::vector<int16_t> input(kCapacity + 320);
    for (std::size_t i = 0; i < input.size(); ++i) {
        input[i] = static_cast<int16_t>(i % 30000);
    }
    echovault::PcmRingBuffer ring(kCapacity);
    std::vector<int16_t> output(kCapacity);
    watch_allocations = true;
    ring.push(std::span(input).first(16000));
    ring.push(std::span(input).subspan(16000));
    const auto drained = ring.read_chronological(output);
    watch_allocations = false;
    EV_CHECK(drained == kCapacity && std::equal(output.begin(), output.end(), input.begin() + 320),
             "Three seconds of PCM drain in exact chronological order after wrap");

    echovault::PipelineConfig immediate_cfg{};
    immediate_cfg.onset_confirm_ms = 0;
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(immediate_cfg), "Three-second pre-roll pipeline initializes");
    std::vector<int16_t> silence(4 * 16000);
    const auto speech = generate_sine(800.0, 16000, 20, 9000.0);
    watch_allocations = true;
    const auto idle = pipeline.process_pcm(silence, 1000);
    const auto part = pipeline.process_pcm(std::span(speech).first(160), 5000);
    const auto onset = pipeline.process_pcm(std::span(speech).subspan(160), 5010);
    watch_allocations = false;
    const auto stats = pipeline.stats();
    EV_CHECK(idle == 0 && part == 0 && onset == 0, "Split PCM frame processes successfully");
    EV_CHECK(stats.frames_encoded == 151 && stats.active_segment_duration_ms == 3020,
             "Exactly 150 pre-roll frames plus the onset are encoded");
    EV_CHECK(stats.active_segment_start_ms == 2000, "Segment starts three seconds before the partial-frame onset");
    EV_CHECK(allocation_count == 0, "Pre-roll, split frames and encoding make no C++ heap allocations");

    echovault::AudioPipeline epoch_zero_pipeline;
    EV_CHECK(epoch_zero_pipeline.init(immediate_cfg), "Epoch-zero pipeline initializes");
    std::vector<int16_t> short_silence(16000);
    EV_CHECK(epoch_zero_pipeline.process_pcm(short_silence, 0) == 0, "Epoch-zero silence processes");
    EV_CHECK(epoch_zero_pipeline.process_pcm(speech, 1000) == 0, "Epoch-zero onset processes");
    EV_CHECK(epoch_zero_pipeline.stats().active_segment_start_ms == 0,
             "Pre-roll epoch clamps at zero near Unix epoch start");
}

void test_pipeline_burst_and_preroll_encoding() {
    echovault::PipelineConfig cfg{};
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.frame_ms = 20;
    cfg.bitrate_bps = 24000;
    cfg.pre_roll_seconds = 1;  // 50 frames pre-roll
    cfg.hangover_ms = 200;

    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(cfg), "AudioPipeline::init succeeds");

    // Feed 500ms silence burst (25 frames) -> gated out into ring buffer
    std::vector<int16_t> silence_burst(8000, 0);
    EV_CHECK(pipeline.process_pcm(silence_burst, 1000) == 0, "Silence burst processes cleanly");

    auto stats_after_silence = pipeline.stats();
    EV_CHECK(stats_after_silence.frames_processed == 25, "25 frames processed in 500ms burst");
    EV_CHECK(stats_after_silence.frames_gated_out == 25, "All silence frames gated out");
    EV_CHECK(stats_after_silence.frames_encoded == 0, "Zero frames encoded on silence");

    // Feed 500ms speech tone (25 frames) -> flushes 25 pre-roll + 25 active = 50 encoded frames
    auto speech_burst = generate_sine(800.0, 16000, 500, 9000.0);
    EV_CHECK(pipeline.process_pcm(speech_burst, 1500) == 0, "Speech burst processes cleanly");

    auto stats_after_speech = pipeline.stats();
    EV_CHECK(stats_after_speech.recording_active, "Pipeline enters recording_active on speech");
    EV_CHECK(stats_after_speech.frames_encoded == 50,
             "Encoded frames include 25 pre-roll frames + 25 active speech frames");
    EV_CHECK(stats_after_speech.bytes_encoded > 0, "Opus encoder produced non-zero payload");
    EV_CHECK(pipeline.flush_segment() == 0, "flush_segment succeeds");
}

#if ECHOVAULT_HAS_OPUS
std::vector<std::vector<uint8_t>> read_audio_packets(const std::filesystem::path& path,
                                                      uint64_t expected_granule) {
    std::ifstream in(path, std::ios::binary);
    const std::vector<uint8_t> bytes((std::istreambuf_iterator<char>(in)), {});
    std::vector<std::vector<uint8_t>> packets;
    std::size_t pos = 0;
    int page = 0;
    bool eos = false;
    while (pos + 27 <= bytes.size()) {
        const auto count = bytes[pos + 26];
        const std::size_t body = pos + 27 + count;
        if (body > bytes.size()) {
            break;
        }
        std::size_t end = body;
        for (std::size_t i = pos + 27; i < body; ++i) {
            end += bytes[i];
        }
        if (end > bytes.size()) {
            break;
        }
        EV_CHECK(std::memcmp(bytes.data() + pos, "OggS", 4) == 0, "Ogg page marker valid");
        if (page < 2) {
            const char* header = page == 0 ? "OpusHead" : "OpusTags";
            EV_CHECK(end - body >= 8 && std::memcmp(bytes.data() + body, header, 8) == 0,
                     "Opus identification and comment headers are present");
        } else {
            std::size_t begin_packet = body;
            std::size_t end_packet = body;
            for (std::size_t lace = pos + 27; lace < body; ++lace) {
                end_packet += bytes[lace];
                if (bytes[lace] < 255) {
                    packets.emplace_back(bytes.begin() + begin_packet, bytes.begin() + end_packet);
                    begin_packet = end_packet;
                }
            }
        }
        if ((bytes[pos + 5] & 4) != 0) {
            eos = read_le64(bytes.data() + pos + 6) == expected_granule && end == bytes.size();
        }
        pos = end;
        ++page;
    }
    EV_CHECK(eos && pos == bytes.size(), "Complete stream ends with the expected EOS granule");
    return packets;
}

void check_packets_decode(const std::vector<std::vector<uint8_t>>& packets) {
    int error = OPUS_OK;
    OpusDecoder* decoder = opus_decoder_create(16000, 1, &error);
    EV_CHECK(error == OPUS_OK && decoder != nullptr, "Opus decoder creates successfully");
    if (!decoder) {
        return;
    }
    std::array<int16_t, 320> decoded{};
    for (const auto& packet : packets) {
        const int samples = opus_decode(decoder, packet.data(), static_cast<opus_int32>(packet.size()),
                                        decoded.data(), decoded.size(), 0);
        EV_CHECK(samples == 320, "Each Opus packet decodes to one full frame");
    }
    opus_decoder_destroy(decoder);
}

void test_segment_rotation_and_flashback() {
    const auto dir = std::filesystem::temp_directory_path() / "echovault_rotation_test";
    std::filesystem::remove_all(dir);
    std::filesystem::create_directories(dir);

    echovault::PipelineConfig config;
    config.output_dir = dir.string();
    {
        echovault::AudioPipeline discard;
        EV_CHECK(discard.init(config), "Shred pipeline initializes");
        const auto tone = generate_sine(800, 16000, 800, 9000);
        EV_CHECK(discard.process_pcm(tone, 5000) == 0 && discard.stats().recording_active, "Open pending audio");
        EV_CHECK(discard.shred_recent_and_reset() == 0 && !discard.peek_completed_segment() &&
                 std::filesystem::is_empty(dir), "No completion or file after shredding");
        EV_CHECK(discard.set_ram_flashback_mode(true, 65536) == 0, "RAM shred mode");
        EV_CHECK(discard.process_pcm(tone, 6000) == 0 && discard.shred_recent_and_reset() == 0 &&
                 !discard.freeze_flashback((dir / "empty.opus").string()), "RAM packets wiped");
    }
    {
        echovault::AudioPipeline sos;
        auto settings = config;
        settings.source_tag = "sos";
        EV_CHECK(sos.init(settings) && sos.config().flashback_duration_ms == 120000, "SOS retains at most two minutes");
        echovault::RamFlashbackRing recent;
        recent.reserve(65536, 6000, sos.config().flashback_duration_ms);
        constexpr uint8_t packet[] = {1, 2, 3};
        for (int i = 0; i < 6100; ++i) recent.push(packet, 20);
        EV_CHECK(recent.duration_ms() == 120000 && recent.packet_count() == 6000, "SOS pre-roll wraps");
    }
    config.max_segment_seconds = 1;
    const auto speech = generate_sine(800.0, 16000, 2340, 10000.0);
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(config), "Rotation pipeline initializes");
    watch_allocations = true;
    const int result = pipeline.process_pcm(speech, 10000);
    watch_allocations = false;
    const auto active = pipeline.stats();
    EV_CHECK(result == 0 && active.active_segment_start_ms == 12000 && active.active_segment_duration_ms == 340,
             "Rollover retains the frame timeline");
    EV_CHECK(active.segments_written == 2 && active.frames_encoded == 117, "No frame lost on rotation");
    EV_CHECK(pipeline.flush_segment() == 0 && pipeline.stats().segments_written == 3,
             "Flushing writes the final partial segment");
    EV_CHECK(allocation_count == 0, "Opening, rolling and writing full segments allocate no C++ heap");

    const std::array<std::size_t, 3> frame_counts{50, 50, 17};
    for (std::size_t i = 0; i < frame_counts.size(); ++i) {
        std::array<char, 64> name{};
        std::snprintf(name.data(), name.size(), "19700101_0000%02zu_000_amb_%04zu.opus", i + 10, i + 1);
        const auto packets = read_audio_packets(dir / name.data(), frame_counts[i] * 960);
        EV_CHECK(packets.size() == frame_counts[i], "Each rotated segment has the exact frame count");
        check_packets_decode(packets);
        const auto* event = pipeline.peek_completed_segment();
        EV_CHECK(event != nullptr, "Each finalized file emits a completion event");
        if (event) {
            const auto path = dir / name.data();
            EV_CHECK(path == event->file_path.data() && std::string_view(event->source_tag.data()) == "amb" &&
                     event->start_epoch_ms == 10000 + static_cast<int64_t>(i) * 1000 &&
                     event->duration_ms == static_cast<int64_t>(frame_counts[i]) * 20 &&
                     event->size_bytes == std::filesystem::file_size(path) && event->channels == 1 &&
                     event->sample_rate_hz == 16000 && event->flags == 0, "Complete event matches its file");
            pipeline.pop_completed_segment();
        }
    }
    EV_CHECK(!pipeline.peek_completed_segment(), "Exhausted queue is empty");

    const auto ram_dir = dir / "flashback";
    std::filesystem::create_directory(ram_dir);
    config.output_dir = ram_dir.string();
    config.flashback_duration_ms = 60;
    EV_CHECK(pipeline.init(config), "Flashback pipeline initializes");
    EV_CHECK(pipeline.set_ram_flashback_mode(true, 16000) == 0, "Flashback mode changes at runtime");
    watch_allocations = true;
    const int buffered = pipeline.process_pcm(speech, 20000);
    watch_allocations = false;
    EV_CHECK(buffered == 0 && std::filesystem::is_empty(ram_dir), "Flashback ingest writes no files");
    EV_CHECK(allocation_count == 0, "Flashback packet pushes allocate no C++ heap");
    std::string frozen;
    EV_CHECK(pipeline.freeze_flashback_to_dir(ram_dir.string(), 22340, frozen),
             "Explicit freeze persists the recent audio");
    const auto packets = read_audio_packets(frozen, 2880);
    EV_CHECK(packets.size() == 3, "Time bound retains exactly three recent frames");
    check_packets_decode(packets);
    const auto* flashback = pipeline.peek_completed_segment();
    EV_CHECK(flashback && flashback->flags == 8 && flashback->start_epoch_ms == 22280 &&
             flashback->duration_ms == 60, "Flashback freeze exposes its completion metadata");
    EV_CHECK(pipeline.set_ram_flashback_mode(false, 0) == 0, "Disk mode can resume without recreating handle");

    auto encoder = echovault::create_opus_encoder();
    EV_CHECK(encoder->init(16000, 1, 24000), "Flashback fixture encoder initializes");
    std::vector<std::vector<uint8_t>> encoded;
    std::array<uint8_t, 4000> scratch{};
    for (std::size_t i = 0; i < 8; ++i) {
        const auto frame = std::span(speech).subspan(i * 320, 320);
        int length = encoder->encode_frame(frame, scratch);
        EV_CHECK(length > 0, "Generated a flashback packet");
        if (length <= 0) {
            return;
        }
        encoded.emplace_back(scratch.begin(), scratch.begin() + length);
    }
    echovault::RamFlashbackRing ring;
    ring.reserve(encoded[6].size() + encoded[7].size(), 8, 160);
    for (const auto& packet : encoded) {
        if (packet.size() <= encoded[6].size() + encoded[7].size()) {
            EV_CHECK(ring.push(packet, 20), "Packet accepted by the byte ring");
        }
    }
    const auto wrapped = ram_dir / "wrapped.opus";
    EV_CHECK(ring.freeze_to_ogg_opus(wrapped.string(), 16000, 1, 0), "Wrapped bytes export as Opus");
    const auto retained = read_audio_packets(wrapped, 1920);
    EV_CHECK(retained == std::vector<std::vector<uint8_t>>(encoded.end() - 2, encoded.end()),
             "Byte cap evicts oldest whole packets and preserves chronological order");
    check_packets_decode(retained);
    std::filesystem::remove_all(dir);
}
#endif

void test_ogg_opus_muxer_1s_roundtrip() {
#if ECHOVAULT_HAS_OPUS
    const std::filesystem::path temp_dir =
        std::filesystem::temp_directory_path() / "echovault_ogg_opus_test";
    std::filesystem::remove_all(temp_dir);
    std::filesystem::create_directories(temp_dir);

    echovault::PipelineConfig cfg{};
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.frame_ms = 20;
    cfg.bitrate_bps = 24000;
    cfg.pre_roll_seconds = 0;  // Exact 1s = 50 frames for granule math check
    cfg.onset_confirm_ms = 0;
    cfg.hangover_ms = 200;
    cfg.output_dir = temp_dir.string();
    cfg.source_tag = "amb";

    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(cfg), "AudioPipeline::init with output_dir succeeds");

    auto speech_1s = generate_sine(1000.0, 16000, 1000, 10000.0);
    EV_CHECK(pipeline.process_pcm(speech_1s, 1797123456123LL) == 0, "1s speech processes cleanly");
    EV_CHECK(pipeline.flush_segment() == 0, "flush_segment seals OggOpus file");

    const auto stats = pipeline.stats();
    EV_CHECK(stats.segments_written == 1, "Exactly 1 .opus segment written");
    EV_CHECK(!pipeline.last_segment_path().empty(), "last_segment_path populated");

    std::ifstream in(pipeline.last_segment_path(), std::ios::binary);
    EV_CHECK(in.good(), "Generated .opus file is readable");
    std::vector<uint8_t> bytes((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
    EV_CHECK(bytes.size() > 100, "Generated .opus file contains valid audio payload");

    // Demux all Ogg pages and verify CRC-32, OpusHead, OpusTags, EOS, and libopus decode
    std::size_t pos = 0;
    int page_index = 0;
    bool saw_eos = false;
    uint64_t final_granule = 0;
    std::vector<std::vector<uint8_t>> opus_packets;

    while (pos + 27 <= bytes.size()) {
        EV_CHECK(std::memcmp(bytes.data() + pos, "OggS", 4) == 0, "OggS page magic present");
        const uint8_t flags = bytes[pos + 5];
        const uint64_t granule = read_le64(bytes.data() + pos + 6);
        const uint32_t expected_crc = read_le32(bytes.data() + pos + 22);
        const uint8_t seg_count = bytes[pos + 26];
        EV_CHECK(pos + 27 + seg_count <= bytes.size(), "Page lacing table within bounds");

        std::size_t body_len = 0;
        for (uint8_t s = 0; s < seg_count; ++s) {
            body_len += bytes[pos + 27 + s];
        }
        const std::size_t page_len = 27 + seg_count + body_len;
        EV_CHECK(pos + page_len <= bytes.size(), "Page payload within bounds");

        // Verify RFC 3533 CRC-32 with CRC bytes zeroed
        std::vector<uint8_t> page_copy(bytes.begin() + static_cast<std::ptrdiff_t>(pos),
                                       bytes.begin() + static_cast<std::ptrdiff_t>(pos + page_len));
        if (page_copy.size() < 26) {
            EV_CHECK(false, "Ogg page shorter than header");
            break;
        }
        std::fill_n(page_copy.begin() + 22, 4, uint8_t{0});
        const uint32_t actual_crc = echovault::OggOpusMuxer::compute_ogg_crc32(page_copy);
        EV_CHECK(actual_crc == expected_crc, "Ogg page CRC-32 matches RFC 3533");

        const uint8_t* body = bytes.data() + pos + 27 + seg_count;
        if (page_index == 0) {
            EV_CHECK((flags & 0x02U) != 0, "Page 0 has BOS flag");
            EV_CHECK(body_len == 19 && std::memcmp(body, "OpusHead", 8) == 0, "OpusHead magic valid");
            EV_CHECK(body[8] == 1 && body[9] == 1, "OpusHead version=1 channels=1");
            EV_CHECK(read_le32(body + 12) == 16000U, "OpusHead input sample rate=16000");
        } else if (page_index == 1) {
            EV_CHECK(body_len >= 16 && std::memcmp(body, "OpusTags", 8) == 0, "OpusTags magic valid");
        } else {
            // Reassemble packet boundaries from Ogg lacing table
            std::size_t pkt_off = 0;
            std::vector<uint8_t> current_pkt;
            for (uint8_t s = 0; s < seg_count; ++s) {
                const uint8_t lace = bytes[pos + 27 + s];
                current_pkt.insert(current_pkt.end(), body + pkt_off, body + pkt_off + lace);
                pkt_off += lace;
                if (lace < 255) {
                    opus_packets.push_back(std::move(current_pkt));
                    current_pkt.clear();
                }
            }
        }

        if ((flags & 0x04U) != 0) {
            saw_eos = true;
            final_granule = granule;
        }
        pos += page_len;
        ++page_index;
    }

    EV_CHECK(pos == bytes.size(), "Consumed exact byte length of .opus file");
    EV_CHECK(saw_eos, "Final Ogg page carries EOS flag");
    EV_CHECK(final_granule == 48000ULL, "1s of 16kHz frames maps to 48000 granule samples at 48kHz");
    EV_CHECK(opus_packets.size() == 50, "Extracted 50 Opus audio packets for 1s audio");

    int dec_err = OPUS_OK;
    OpusDecoder* decoder = opus_decoder_create(16000, 1, &dec_err);
    EV_CHECK(dec_err == OPUS_OK && decoder != nullptr, "OpusDecoder created");

    std::vector<int16_t> decoded_pcm;
    std::vector<int16_t> frame_out(320, 0);
    for (const auto& pkt : opus_packets) {
        const int decoded_samples = opus_decode(
            decoder,
            pkt.data(),
            static_cast<opus_int32>(pkt.size()),
            frame_out.data(),
            320,
            0);
        EV_CHECK(decoded_samples == 320, "Every Opus packet decodes cleanly to 320 samples");
        decoded_pcm.insert(decoded_pcm.end(), frame_out.begin(), frame_out.begin() + decoded_samples);
    }
    opus_decoder_destroy(decoder);

    const double decoded_rms = measure_rms(decoded_pcm);
    EV_CHECK(decoded_rms > 3000.0, "Decoded round-trip PCM preserves 1kHz signal energy");
    std::filesystem::remove_all(temp_dir);
#else
    EV_CHECK(false, "ECHOVAULT_HAS_OPUS must be 1 for V1-01 round-trip test");
#endif
}

}  // namespace

void test_dsp_v4_enhancements() {
    echovault::SoftAgc gain;
    auto quiet = generate_sine(440, 16000, 20, 261);
    auto frame = quiet;
    for (int i = 0; i < 80; ++i) {
        frame = quiet;
        gain.process(frame);
    }
    EV_CHECK(*std::max_element(frame.begin(), frame.end()) > 1200, "Boost -45 dBFS input");
    frame[0] = 32767;
    frame[1] = -32768;
    gain.process(frame);
    EV_CHECK(frame[0] > 0 && frame[0] < 32767 && frame[1] < 0 && frame[1] > -32768, "Soft limit both peaks");

    echovault::WebRtcVad detector;
    EV_CHECK(detector.init(true), "Initialize WebRTC");
    auto fan = generate_sine(60, 16000, 2000, 400);
    int noise = 0;
    for (int i = 0; i < 100; ++i) noise += detector.accepts(std::span(fan).subspan(i * 320, 320));
#if ECHOVAULT_ENABLE_FVAD
    EV_CHECK(noise < 20, "Reject stationary fan after warm-up");
    detector.reset();
    std::ifstream wav(FVAD_SAMPLE, std::ios::binary);
    char chunk[4]{};
    uint32_t size = 0;
    wav.seekg(12);
    while (wav.read(chunk, 4) && wav.read(reinterpret_cast<char*>(&size), 4)) {
        if (std::memcmp(chunk, "data", 4) == 0) break;
        wav.seekg(size + (size & 1), std::ios::cur);
    }
    int voiced = 0;
    while (wav.read(reinterpret_cast<char*>(frame.data()), 640)) voiced += detector.accepts(frame);
    EV_CHECK(voiced > 100, "Pass upstream 16 kHz speech");
#else
    EV_CHECK(noise == 100, "Disabled WebRTC passes through");
#endif
    echovault::PipelineConfig config;
    config.enable_fvad = true;
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(config) && pipeline.update_mode("amb", 32000) == 0, "Classroom enabled");
    watch_allocations = true;
    const auto result = pipeline.process_pcm(fan, 1000);
    watch_allocations = false;
    EV_CHECK(result == 0 && allocation_count == 0, "No heap allocation for AGC and WebRTC frames");
}

void test_memory_muxer() {
    std::array<uint8_t, 4096> buffer{};
    echovault::OggOpusMuxer mux;
    EV_CHECK(!mux.open_memory(std::span(buffer).first(4), 0), "Reject small destination");
    EV_CHECK(mux.open_memory(buffer, 312), "Open memory Ogg");
    const std::array<uint8_t, 3> silence{0xf8, 0xff, 0xfe};
    EV_CHECK(mux.write_audio_packet(silence, 960) && mux.close(), "Seal Ogg in memory");
    EV_CHECK(mux.bytes_written() > 100 && !std::memcmp(buffer.data(), "OggS", 4), "Ogg header");
    EV_CHECK(mux.granule_position_48k() == 960, "Memory granule position");

    // Overflowing memory muxer must fail close() instead of emitting a bogus EOS page.
    std::array<uint8_t, 256> tiny{};
    echovault::OggOpusMuxer overflow;
    EV_CHECK(overflow.open_memory(tiny, 312), "Open tiny memory mux");
    std::array<uint8_t, 180> big{};
    big.fill(0x55);
    EV_CHECK(overflow.write_audio_packet(big, 960), "Queue oversized packet");
    EV_CHECK(!overflow.close(), "Overflow close must return false");
}

void test_rejected_vad_does_not_open_hangover() {
    struct AlwaysRejectVad final : echovault::IVadDetector {
        bool is_speech(std::span<const int16_t>, int) noexcept override { return false; }
        void reset() noexcept override { resets++; }
        int resets = 0;
    };
    echovault::PipelineConfig cfg;
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.pre_roll_seconds = 0;
    cfg.hangover_ms = 1200;
    auto vad = std::make_unique<AlwaysRejectVad>();
    auto* raw_vad = vad.get();
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(cfg, std::move(vad)), "Init pipeline with rejecting VAD");
    std::vector<int16_t> tone(16000);
    for (std::size_t i = 0; i < tone.size(); ++i) {
        tone[i] = static_cast<int16_t>(9000.0 * std::sin(2.0 * 3.141592653589793 * 800.0 * i / 16000.0));
    }
    EV_CHECK(pipeline.process_pcm(tone, 1000) == 0, "Process loud tone rejected by VAD");
    EV_CHECK(pipeline.stats().frames_encoded == 0, "Rejecting VAD encodes zero frames");
    std::vector<int16_t> brief_silence(640, 0);  // 40 ms dip < 500 ms reset threshold
    EV_CHECK(pipeline.process_pcm(brief_silence, 2000) == 0, "Process brief energy dip");
    EV_CHECK(raw_vad->resets == 0, "Brief energy dip preserves stateful VAD LSTM state");
    std::vector<int16_t> long_silence(8000, 0);  // 500 ms sustained silence
    EV_CHECK(pipeline.process_pcm(long_silence, 2040) == 0, "Process sustained silence");
    EV_CHECK(raw_vad->resets > 0, "Sustained silence gap resets stateful VAD");
}

void test_ambient_onset_confirmation_and_call_bypass() {
    echovault::PipelineConfig cfg{};
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.pre_roll_seconds = 1;
    cfg.onset_confirm_ms = 200;
    cfg.source_tag = "amb";
    echovault::AudioPipeline amb;
    EV_CHECK(amb.init(cfg), "Init ambient onset pipeline");
    const auto blip = generate_sine(800.0, 16000, 120, 9000.0);  // 6 frames < 10
    const auto gap = std::vector<int16_t>(320, 0);
    EV_CHECK(amb.process_pcm(blip, 1000) == 0 && !amb.stats().recording_active && amb.stats().frames_encoded == 0,
             "120 ms ambient blip stays gated out");
    EV_CHECK(amb.process_pcm(gap, 1120) == 0, "Reset onset counter after blip");
    const auto speech = generate_sine(800.0, 16000, 200, 9000.0);  // 10 frames
    EV_CHECK(amb.process_pcm(speech, 1140) == 0 && amb.stats().recording_active,
             "200 ms sustained speech confirms onset");
    // 6 blip + 1 gap + 9 onset pre-roll + 10th live frame = 17 frames (no duplicate onset frames).
    EV_CHECK(amb.stats().frames_encoded == 17, "Confirmed onset flushes ring without duplicating onset frames");

    cfg.source_tag = "call";
    echovault::AudioPipeline call;
    EV_CHECK(call.init(cfg), "Init call pipeline");
    const auto short_call = generate_sine(800.0, 16000, 40, 9000.0);
    EV_CHECK(call.process_pcm(short_call, 1000) == 0 && call.stats().recording_active,
             "Cellular call bypasses ambient onset delay");
}

void test_shred_clears_completed_queue() {
#if ECHOVAULT_HAS_OPUS
    const auto dir = std::filesystem::temp_directory_path() / "echovault_shred_fifo_test";
    std::filesystem::remove_all(dir);
    std::filesystem::create_directories(dir);
    echovault::PipelineConfig cfg;
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.pre_roll_seconds = 0;
    cfg.output_dir = dir.string();
    cfg.source_tag = "amb";
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(cfg), "Init pipeline for shred FIFO test");
    std::vector<int16_t> tone(16000);
    for (std::size_t i = 0; i < tone.size(); ++i) {
        tone[i] = static_cast<int16_t>(9000.0 * std::sin(2.0 * 3.141592653589793 * 800.0 * i / 16000.0));
    }
    EV_CHECK(pipeline.process_pcm(tone, 1000) == 0, "Process tone");
    EV_CHECK(pipeline.flush_segment() == 0, "Flush tone into completed FIFO");
    const auto* pending = pipeline.peek_completed_segment();
    EV_CHECK(pending != nullptr, "Completed segment waiting in FIFO");
    const std::string path = pending ? pending->file_path.data() : "";
    EV_CHECK(!path.empty() && std::filesystem::exists(path), "Completed file exists before shred");
    EV_CHECK(pipeline.shred_recent_and_reset() == 0, "Shred succeeds with queued segment");
    EV_CHECK(pipeline.peek_completed_segment() == nullptr, "Shred clears completed FIFO");
    EV_CHECK(!std::filesystem::exists(path), "Shred removes unpolled completed file");
    std::filesystem::remove_all(dir);
#endif
}

void test_batch6_flashback_restore_and_runtime_sleep_gate() {
    echovault::PipelineConfig cfg{};
    cfg.sample_rate_hz = 16000;
    cfg.channels = 1;
    cfg.pre_roll_seconds = 1;
    cfg.energy_threshold_dbfs = -42.0f;
    cfg.flashback_duration_ms = 1800000;
    cfg.source_tag = "amb";
    echovault::AudioPipeline pipeline;
    EV_CHECK(pipeline.init(cfg), "Init pipeline with 30m flashback duration");
    EV_CHECK(pipeline.update_mode("sos", 24000) == 0 &&
             pipeline.config().flashback_duration_ms == 120000U,
             "SOS mode temporarily caps flashback window to 120s");
    EV_CHECK(pipeline.update_mode("amb", 32000) == 0 &&
             pipeline.config().flashback_duration_ms == 1800000U,
             "Leaving SOS restores base 30m flashback duration");

    // -45 dBFS sine (~260 peak amplitude -> ~184 RMS): gated out at -42 dBFS, accepted at -48 dBFS.
    const auto soft_tone = generate_sine(800.0, 16000, 260, 260.0);
    EV_CHECK(pipeline.process_pcm(soft_tone, 1000) == 0 &&
             !pipeline.stats().recording_active && pipeline.stats().frames_encoded == 0,
             "-45 dBFS signal stays gated out at -42 dBFS");
    EV_CHECK(pipeline.set_energy_threshold(-48.0f) == 0, "Runtime threshold update succeeds");
    EV_CHECK(pipeline.process_pcm(soft_tone, 2000) == 0 &&
             pipeline.stats().recording_active && pipeline.stats().frames_encoded > 0,
             "Runtime -48 dBFS sleep threshold admits -45 dBFS signal");

    // Wipe_and_remove handles non-existent and real files safely.
    const auto wipe_dir = std::filesystem::temp_directory_path() / "echovault_wipe_test";
    std::filesystem::remove_all(wipe_dir);
    std::filesystem::create_directories(wipe_dir);
    const auto wipe_file = wipe_dir / "secret.bin";
    {
        echovault::SegmentFile file;
        EV_CHECK(file.open(wipe_file.string().c_str()), "Open temp file for wipe");
        const std::array<uint8_t, 64> secret{'S', 'E', 'C', 'R', 'E', 'T'};
        EV_CHECK(file.write(secret) && file.close(), "Write temp secret");
    }
    EV_CHECK(echovault::SegmentFile::wipe_and_remove(wipe_file.string().c_str()) &&
             !std::filesystem::exists(wipe_file),
             "wipe_and_remove overwrites and removes unpolled file");
    std::filesystem::remove_all(wipe_dir);
}

int main() {
    test_rejected_vad_does_not_open_hangover();
    test_ambient_onset_confirmation_and_call_bypass();
    test_shred_clears_completed_queue();
    test_batch6_flashback_restore_and_runtime_sleep_gate();
    test_memory_muxer();
    test_dsp_v4_enhancements();
    test_stateful_vad();
    test_biquad_hpf_attenuates_pocket_rumble();
    test_biquad_hpf_sweep_and_stereo();
    test_energy_gate_and_hangover();
    test_zcr_bounds_and_stereo_detection();
    test_pipeline_rejects_pocket_noise();
    test_ring_buffer_chronological_wrap();
    test_three_second_ring_and_pipeline_preroll();
#if ECHOVAULT_HAS_OPUS
    test_segment_rotation_and_flashback();
#endif
    test_pipeline_burst_and_preroll_encoding();
    test_ogg_opus_muxer_1s_roundtrip();

    if (g_failures > 0) {
        std::fprintf(stderr, "EchoVault host DSP tests FAILED (%d failures)\n", g_failures);
        return 1;
    }
    std::printf("EchoVault host DSP tests PASSED (ECHOVAULT_HAS_OPUS=%d)\n", ECHOVAULT_HAS_OPUS);
    return 0;
}
