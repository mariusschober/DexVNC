// The client framebuffer: one RGBX_8888 buffer that TigerVNC's decoder threads
// write into and the presenter copies from (docs/ARCHITECTURE.md §4).
//
// Concurrency model
//  * Decoder threads bracket every write with getBufferRW()/commitBufferRW()
//    (TigerVNC never nests them). They hold the buffer lock in SHARED mode, so
//    several decoders write disjoint rects at once.
//  * The presenter and resize() take the lock EXCLUSIVELY, only around memcpy.
//    No lock is ever held while waiting on I/O or vsync (hard rule §1.2).
//  * Damage: commits add to `pending`; at the end of each FramebufferUpdate the
//    protocol thread promotes pending -> `ready`. The presenter shows `ready`
//    only, so a frame never shows half of an update (TigerVNC behaviour).
#pragma once

#include <cstdint>
#include <mutex>
#include <shared_mutex>

#include <core/Region.h>
#include <rfb/PixelBuffer.h>

namespace dexvnc {

class Framebuffer : public rfb::FullFramePixelBuffer {
public:
    // Memory bytes R,G,B,X == AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM / WINDOW_FORMAT_RGBX_8888.
    static rfb::PixelFormat nativeFormat();

    Framebuffer(int width, int height);
    ~Framebuffer() override;

    // rfb::ModifiablePixelBuffer (decoder threads)
    uint8_t* getBufferRW(const core::Rect& r, int* stride) override;
    void commitBufferRW(const core::Rect& r) override;

    // Protocol thread: change the size in place (content kept, new area black).
    void resize(int width, int height);
    // Protocol thread: end of an update, publish its damage to the presenter.
    void promotePending();
    // Mark everything as needing a redraw (new surface etc.).
    void markAllReady();

    // Presenter side.
    bool hasReady();
    core::Rect readyBounds();
    void lockExclusive() { rw_.lock(); }
    void unlockExclusive() { rw_.unlock(); }
    // Valid only between lockExclusive()/unlockExclusive().
    const uint8_t* pixels() const { return data_; }
    int strideBytes() const { return stridePx_ * 4; }
    // Removes `r` from the ready damage (call while holding the exclusive lock).
    void consumeReady(const core::Rect& r);
    // Bumped by resize(); lets the presenter detect geometry changes.
    uint32_t generation() const { return generation_; }

private:
    std::shared_mutex rw_;
    std::mutex damageMx_;
    core::Region pending_;
    core::Region ready_;
    uint8_t* data_ = nullptr;
    int stridePx_ = 0;
    uint32_t generation_ = 0;
};

}  // namespace dexvnc
