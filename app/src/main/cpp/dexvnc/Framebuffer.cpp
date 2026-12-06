#include "Framebuffer.h"

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <new>

namespace dexvnc {

namespace {
// 64-byte aligned rows: friendlier to NEON memcpy and to the decoders.
int alignedStride(int width) { return (width + 15) & ~15; }

uint8_t* allocPixels(int stridePx, int height) {
    size_t bytes = size_t(stridePx) * 4 * size_t(std::max(height, 1));
    void* p = nullptr;
    if (posix_memalign(&p, 64, bytes) != 0) throw std::bad_alloc();
    std::memset(p, 0, bytes);  // black, X = 0 (ignored by RGBX)
    return static_cast<uint8_t*>(p);
}
}  // namespace

rfb::PixelFormat Framebuffer::nativeFormat() {
    // bpp 32, depth 24, little endian, true colour, 8 bits each, R at byte 0.
    return rfb::PixelFormat(32, 24, false, true, 255, 255, 255, 0, 8, 16);
}

Framebuffer::Framebuffer(int width, int height) : FullFramePixelBuffer() {
    format = nativeFormat();
    stridePx_ = alignedStride(width);
    data_ = allocPixels(stridePx_, height);
    setBuffer(width, height, data_, stridePx_);
    std::lock_guard<std::mutex> l(damageMx_);
    ready_.reset(getRect());
}

Framebuffer::~Framebuffer() {
    std::free(data_);
}

uint8_t* Framebuffer::getBufferRW(const core::Rect& r, int* stride) {
    rw_.lock_shared();
    try {
        return FullFramePixelBuffer::getBufferRW(r, stride);
    } catch (...) {
        rw_.unlock_shared();  // a bad rect from the server must not deadlock the presenter
        throw;
    }
}

void Framebuffer::commitBufferRW(const core::Rect& r) {
    FullFramePixelBuffer::commitBufferRW(r);
    rw_.unlock_shared();
    std::lock_guard<std::mutex> l(damageMx_);
    pending_.assign_union(core::Region(r));
}

void Framebuffer::resize(int width, int height) {
    if (width == this->width() && height == this->height()) return;
    const int newStride = alignedStride(width);
    uint8_t* fresh = allocPixels(newStride, height);
    {
        std::unique_lock<std::shared_mutex> l(rw_);
        const int copyW = std::min(width, this->width());
        const int copyH = std::min(height, this->height());
        for (int y = 0; y < copyH; ++y)
            std::memcpy(fresh + size_t(y) * newStride * 4, data_ + size_t(y) * stridePx_ * 4, size_t(copyW) * 4);
        std::free(data_);
        data_ = fresh;
        stridePx_ = newStride;
        setBuffer(width, height, data_, stridePx_);
        ++generation_;
    }
    std::lock_guard<std::mutex> l(damageMx_);
    pending_.clear();
    ready_.reset(getRect());
}

void Framebuffer::promotePending() {
    std::lock_guard<std::mutex> l(damageMx_);
    if (pending_.is_empty()) return;
    ready_.assign_union(pending_);
    pending_.clear();
}

void Framebuffer::markAllReady() {
    std::lock_guard<std::mutex> l(damageMx_);
    ready_.reset(getRect());
}

bool Framebuffer::hasReady() {
    std::lock_guard<std::mutex> l(damageMx_);
    return !ready_.is_empty();
}

core::Rect Framebuffer::readyBounds() {
    std::lock_guard<std::mutex> l(damageMx_);
    return ready_.get_bounding_rect().intersect(getRect());
}

void Framebuffer::consumeReady(const core::Rect& r) {
    std::lock_guard<std::mutex> l(damageMx_);
    ready_.assign_subtract(core::Region(r));
}

}  // namespace dexvnc
