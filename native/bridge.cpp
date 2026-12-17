#include "backend.hpp"
#include "ggml-cpu.h"
#include "moss_transcribe_capi.h"
#include "transcript_parser.hpp"
#include <android/log.h>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstdio>
#include <memory>
#include <string>

// One Rust lock covers all calls, including overlap during model reload.
// Strings are valid until the next call on this context. No C++ object or
// allocation is freed by a different library.
struct Session {
    moss_transcribe_ctx *model = nullptr;
    std::string result;
    int threads;
    ~Session() { moss_transcribe_capi_free(model); }
};

extern "C" Session *astra_open(const char *path, int threads) noexcept {
    try {
        auto s = std::make_unique<Session>();
        s->threads = threads;
        setenv("MTD_DEVICE", ASTRA_HTP ? "HTP0" : "cpu", 1);
        setenv("MTD_THREADS", std::to_string(threads).c_str(), 1);
        if (ASTRA_HTP) {
            setenv("GGML_HEXAGON_HOSTBUF", "0", 1);
            setenv("GGML_HEXAGON_NHVX", "4", 1);
            setenv("GGML_HEXAGON_OPPOLL", "1", 1);
            setenv("MTD_HTP_ENCODER", "htp", 1);
            setenv("MTD_HTP_TILE", "768", 1);
            setenv("MTD_HTP_CONV_TILE", "512", 1);
            setenv("MTD_MEL_THREADS", "4", 1);
            for (const char *name : {"MTD_HTP_FAST_GELU", "MTD_ENCODER_FLASH_ATTN",
                    "MTD_HTP_FLASH_ATTN", "MTD_FLASH_ATTN", "MTD_HTP_PACKED_PROJECTIONS",
                    "MTD_HTP_FUSED_SWIGLU", "MTD_HTP_HOST_GATHER", "MTD_HTP_HOST_ARGMAX"})
                setenv(name, "1", 1);
        }
        if (!mt::backend() || mt::htp_enabled() != bool(ASTRA_HTP)) return nullptr;
        s->model = moss_transcribe_capi_load(path);
        return s->model ? s.release() : nullptr;
    } catch (...) { return nullptr; }
}

extern "C" void astra_close(Session *s) noexcept { delete s; }

// offset < 0 requests plain text (IME, recognizer, subtitles). Files
// preserve the recording timeline and expose chunk-local speaker IDs.
extern "C" const char *astra_run_v2(Session *s, const float *pcm, int n, double offset,
                                    uint64_t *counts) noexcept {
    try {
        if (!counts || !s || !pcm || n <= 0 || n > 60 * 16000) return nullptr;
        if (!ASTRA_HTP) ggml_backend_cpu_set_n_threads(mt::backend(), s->threads);
        mt::GraphTiming timing(true);
        using Buffer = std::unique_ptr<char, decltype(&moss_transcribe_capi_free_string)>;
        Buffer raw(moss_transcribe_capi_transcribe_pcm(s->model, pcm, n, 16000, 640),
                   moss_transcribe_capi_free_string);
        if (!raw || (ASTRA_HTP && !timing.htp_ops)) return nullptr;
        __android_log_print(ANDROID_LOG_INFO, "AstraVoice",
                            "MOSS graphs=%zu htp_ops=%zu cpu_nodes=%zu",
                            timing.graphs, timing.htp_ops, timing.cpu_ops);
        counts[0] = timing.graphs;
        counts[1] = timing.htp_ops;
        counts[2] = timing.cpu_ops;
        s->result.clear();
        for (auto &seg : mt::parse_transcript(raw.get())) {
            if (!std::isfinite(seg.start) || !std::isfinite(seg.end) || seg.end < seg.start)
                return nullptr;
            if (!s->result.empty()) s->result += offset < 0 ? " " : "\n";
            if (offset >= 0) {
                char time[96];
                int len = std::snprintf(time, sizeof(time), "[%.2f–%.2f] ",
                                        offset + seg.start, offset + seg.end);
                if (len < 0 || size_t(len) >= sizeof(time)) return nullptr;
                s->result += time;
                s->result += seg.speaker + ": ";
            }
            s->result += seg.text;
        }
        return s->result.empty() ? nullptr : s->result.c_str();
    } catch (...) { return nullptr; }
}
