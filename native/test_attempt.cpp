#include "attempt.hpp"
#include <cassert>
#include <stdexcept>

int main() {
    std::vector<float> frames(16000, .25f);
    int attempts = 0;
    auto decode = [&](const float *pcm, int n) {
        ++attempts;
        if (attempts == 1) {
            assert(pcm == frames.data() && n == 16000);
            return std::vector<int>{};
        }
        assert(n == 28800 && attempts == 2);
        for (int i = 0; i < n; ++i)
            assert(pcm[i] == (i >= 6400 && i < 22400 ? .25f : 0.f));
        return std::vector<int>{42};
    };
    const auto out = decode_piece(frames.data(), 16000, -1, true, decode);
    assert(out == std::vector<int>{42} && attempts == 2);
    attempts = 0;
    assert(decode_piece(frames.data(), 16000, -1, false, decode).empty() && attempts == 1);
    attempts = 0;
    assert(decode_piece(frames.data(), 16000, 0, true, decode).empty() && attempts == 1);
    attempts = 0;
    const auto successful = decode_piece(frames.data(), 16000, -1, true, [&](const float *, int){
        ++attempts;
        return std::vector<int>{99};
    });
    assert(attempts == 1 && successful.front() == 99);
    attempts = 0;
    const auto empty = decode_piece(frames.data(), 16000, -1, true, [&](const float *, int){
        ++attempts;
        return std::vector<int>{};
    });
    assert(empty.empty() && attempts == 2);
    attempts = 0;
    try {
        decode_piece(frames.data(), 16000, -1, true, [&](const float *, int) -> std::vector<int>{
            ++attempts;
            throw std::runtime_error("model error");
        });
        return 1;
    } catch (const std::runtime_error &) {
        assert(attempts == 1);
    }
}
