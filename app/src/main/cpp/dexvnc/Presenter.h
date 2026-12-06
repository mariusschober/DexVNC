// Presenter: copies "ready" framebuffer damage into the SurfaceView's
// ANativeWindow on its own thread (docs/ARCHITECTURE.md §4).
//
// ANativeWindow_lock() blocks for a free buffer, which paces us to the display
// (vsync back-pressure); several updates that arrive meanwhile are merged into
// one copy. Only the damaged bounding box is copied; SurfaceFlinger keeps the
// rest of the previous buffer (copy-back), so a cursor-sized change costs
// microseconds.
#pragma once

#include <android/native_window.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <thread>

#include "Stats.h"

namespace dexvnc {

class Framebuffer;

class Presenter {
public:
    explicit Presenter(Stats& stats);
    ~Presenter();

    // UI thread (SurfaceHolder callbacks). Takes ownership of one reference of
    // `window` (may be null). When this returns with null, the presenter no
    // longer touches the previous window (SurfaceView contract).
    void setWindow(ANativeWindow* window);
    // Protocol thread. The framebuffer must stay alive until setFramebuffer(nullptr) returns.
    void setFramebuffer(Framebuffer* fb);
    // Protocol thread: new ready damage is available.
    void kick();
    // Latency probe: the next presented frame completes a probe started at `sentNs`.
    void armLatencyProbe(int64_t sentNs) { probeNs_.store(sentNs); }

    std::atomic<Samples*> latencySink{nullptr};

private:
    void run();
    bool presentOnce(ANativeWindow* win, Framebuffer* fb, bool full, uint64_t serial);
    void waitIdleLocked(std::unique_lock<std::mutex>& l);

    Stats& stats_;
    std::mutex mx_;
    std::condition_variable cv_;
    ANativeWindow* window_ = nullptr;
    uint64_t windowSerial_ = 0;
    Framebuffer* fb_ = nullptr;
    bool needFull_ = true;
    bool busy_ = false;
    bool quit_ = false;
    // Geometry the current window was configured with (presenter thread only).
    uint64_t configuredSerial_ = UINT64_MAX;
    uint32_t configuredGen_ = UINT32_MAX;
    int configuredW_ = 0;
    int configuredH_ = 0;
    std::atomic<int64_t> probeNs_{0};
    std::thread thread_;
};

}  // namespace dexvnc
