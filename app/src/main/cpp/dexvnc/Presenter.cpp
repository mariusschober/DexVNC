#include "Presenter.h"

#include <pthread.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstring>

#include "Framebuffer.h"
#include "Log.h"

namespace dexvnc {

Presenter::Presenter(Stats& stats) : stats_(stats) {
    thread_ = std::thread([this] { run(); });
}

Presenter::~Presenter() {
    {
        std::lock_guard<std::mutex> l(mx_);
        quit_ = true;
    }
    cv_.notify_all();
    if (thread_.joinable()) thread_.join();
    if (window_) ANativeWindow_release(window_);
}

void Presenter::waitIdleLocked(std::unique_lock<std::mutex>& l) {
    // Bounded: a present takes one buffer dequeue + memcpy (< 1 vsync normally).
    cv_.wait_for(l, std::chrono::milliseconds(250), [&] { return !busy_; });
}

void Presenter::setWindow(ANativeWindow* window) {
    ANativeWindow* old;
    {
        std::unique_lock<std::mutex> l(mx_);
        old = window_;
        window_ = window;
        ++windowSerial_;
        needFull_ = true;
        waitIdleLocked(l);
    }
    cv_.notify_all();
    if (old) ANativeWindow_release(old);
}

void Presenter::setFramebuffer(Framebuffer* fb) {
    {
        std::unique_lock<std::mutex> l(mx_);
        if (fb_ == fb) return;
        fb_ = fb;
        needFull_ = true;
        // The old framebuffer may be deleted right after we return.
        cv_.wait(l, [&] { return !busy_; });
    }
    cv_.notify_all();
}

void Presenter::kick() {
    cv_.notify_all();
}

void Presenter::run() {
    pthread_setname_np(pthread_self(), "dexvnc-present");
    // THREAD_PRIORITY_URGENT_DISPLAY; best effort (may be refused).
    setpriority(PRIO_PROCESS, 0, -8);

    for (;;) {
        ANativeWindow* win;
        Framebuffer* fb;
        bool full;
        uint64_t serial;
        {
            std::unique_lock<std::mutex> l(mx_);
            cv_.wait(l, [&] {
                return quit_ || (window_ && fb_ && (needFull_ || fb_->hasReady()));
            });
            if (quit_) return;
            win = window_;
            ANativeWindow_acquire(win);
            fb = fb_;
            full = needFull_;
            needFull_ = false;
            serial = windowSerial_;
            busy_ = true;
        }

        bool ok = presentOnce(win, fb, full, serial);
        ANativeWindow_release(win);

        {
            std::lock_guard<std::mutex> l(mx_);
            busy_ = false;
            if (!ok) needFull_ = true;
        }
        cv_.notify_all();
        if (!ok) usleep(8000);  // window not ready (e.g. being torn down); retry gently
    }
}

bool Presenter::presentOnce(ANativeWindow* win, Framebuffer* fb, bool full, uint64_t serial) {
    uint32_t gen;
    int fw, fh;
    fb->lockExclusive();
    gen = fb->generation();
    fw = fb->width();
    fh = fb->height();
    fb->unlockExclusive();
    if (fw <= 0 || fh <= 0) return true;

    if (serial != configuredSerial_ || gen != configuredGen_ || fw != configuredW_ || fh != configuredH_) {
        int rc = ANativeWindow_setBuffersGeometry(win, fw, fh, WINDOW_FORMAT_RGBX_8888);
        if (rc != 0) {
            DLOGW("Present", "setBuffersGeometry(%dx%d) failed: %d", fw, fh, rc);
            return false;
        }
        configuredSerial_ = serial;
        configuredGen_ = gen;
        configuredW_ = fw;
        configuredH_ = fh;
        full = true;
        DLOGI("Present", "window geometry %dx%d RGBX_8888", fw, fh);
    }

    core::Rect want = full ? core::Rect(0, 0, fw, fh) : fb->readyBounds();
    if (want.is_empty()) return true;

    ARect dirty{want.tl.x, want.tl.y, want.br.x, want.br.y};
    ANativeWindow_Buffer out{};
    if (ANativeWindow_lock(win, &out, &dirty) != 0) return false;
    const int64_t tLocked = nowNs();

    fb->lockExclusive();
    const bool geometryOk = fb->generation() == gen && out.width == fb->width() && out.height == fb->height();
    // The window may hand back a larger dirty area than requested (no copy-back
    // possible); we must fill all of it.
    core::Rect r(dirty.left, dirty.top, dirty.right, dirty.bottom);
    r = r.intersect(core::Rect(0, 0, std::min(out.width, fb->width()), std::min(out.height, fb->height())));
    if (!r.is_empty()) {
        const uint8_t* src = fb->pixels() + size_t(r.tl.y) * fb->strideBytes() + size_t(r.tl.x) * 4;
        uint8_t* dst = static_cast<uint8_t*>(out.bits) + (size_t(r.tl.y) * out.stride + r.tl.x) * 4;
        const size_t rowBytes = size_t(r.width()) * 4;
        const size_t srcStride = size_t(fb->strideBytes());
        const size_t dstStride = size_t(out.stride) * 4;
        for (int y = r.tl.y; y < r.br.y; ++y) {
            std::memcpy(dst, src, rowBytes);
            src += srcStride;
            dst += dstStride;
        }
    }
    if (geometryOk) fb->consumeReady(r);
    fb->unlockExclusive();

    ANativeWindow_unlockAndPost(win);
    const int64_t tPosted = nowNs();

    stats_.framesPresented.fetch_add(1, std::memory_order_relaxed);
    stats_.presentMs.add(float(tPosted - tLocked) / 1e6f);
    if (int64_t probe = probeNs_.exchange(0)) {
        if (Samples* s = latencySink.load()) s->add(float(tPosted - probe) / 1e6f);
    }
    if (!geometryOk) {
        std::lock_guard<std::mutex> l(mx_);
        needFull_ = true;
    }
    return true;
}

}  // namespace dexvnc
