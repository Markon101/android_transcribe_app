#pragma once

#include <algorithm>
#include <vector>

// Only for untimed dictation. The caller handles true backend failures,
// cancellation and all-zero input separately. Never replace a usable result.
template<class Decode>
auto decode_piece(const float *pcm, int n, double offset, bool retry, Decode decode) {
    auto segments = decode(pcm, n);
    if (!segments.empty() || !retry || offset >= 0 || n > 30 * 16000) return segments;
    constexpr int pad = 6400;
    std::vector<float> padded(n + 2 * pad, 0);
    std::copy_n(pcm, n, padded.begin() + pad);
    return decode(padded.data(), static_cast<int>(padded.size()));
}
