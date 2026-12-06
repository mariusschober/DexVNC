// Lock-light performance counters shared by the protocol, decoder and presenter
// threads, sampled ~1 Hz by NativeSession (docs/ARCHITECTURE.md §9).
#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <ctime>
#include <mutex>
#include <vector>

namespace dexvnc {

inline int64_t nowNs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return int64_t(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

inline int64_t nowMs() { return nowNs() / 1000000LL; }

// Bounded sample set; drained by the stats poller.
class Samples {
public:
    void add(float v) {
        std::lock_guard<std::mutex> l(mx_);
        if (v_.size() < kMax) v_.push_back(v);
    }
    // Returns {p50, p95}; {-1,-1} when empty. Clears the set.
    std::pair<float, float> drainPercentiles() {
        std::vector<float> v;
        {
            std::lock_guard<std::mutex> l(mx_);
            v.swap(v_);
        }
        return percentiles(v);
    }
    static std::pair<float, float> percentiles(std::vector<float>& v) {
        if (v.empty()) return {-1.f, -1.f};
        std::sort(v.begin(), v.end());
        auto at = [&](double q) { return v[std::min(v.size() - 1, size_t(q * double(v.size() - 1) + 0.5))]; };
        return {at(0.50), at(0.95)};
    }

private:
    static constexpr size_t kMax = 4096;
    std::mutex mx_;
    std::vector<float> v_;
};

struct Stats {
    std::atomic<uint64_t> framesPresented{0};
    std::atomic<uint64_t> updates{0};
    std::atomic<uint64_t> rects{0};
    std::atomic<uint64_t> bytesIn{0};
    std::atomic<uint64_t> inputSumUs{0};
    std::atomic<uint64_t> inputCount{0};
    std::atomic<float> rttMs{-1.f};
    std::atomic<int> quality{-1};
    std::atomic<int> encoding{7};
    std::atomic<int> fbW{0};
    std::atomic<int> fbH{0};
    std::atomic<uint64_t> bpsEstimate{0};
    std::atomic<float> latencyP50{-1.f};
    std::atomic<float> latencyP95{-1.f};
    Samples decodeMs;
    Samples presentMs;
};

}  // namespace dexvnc
