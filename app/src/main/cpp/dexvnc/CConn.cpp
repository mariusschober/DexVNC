#include "CConn.h"

#include <algorithm>
#include <cstring>
#include <vector>

#include <rdr/FdInStream.h>
#include <rfb/CMsgWriter.h>
#include <rfb/Cursor.h>
#include <rfb/Exception.h>
#include <rfb/ScreenSet.h>
#include <rfb/encodings.h>
#include <rfb/fenceTypes.h>
#include <rfb/ledStates.h>
#include <rfb/screenTypes.h>

#include "Framebuffer.h"
#include "Log.h"
#include "Session.h"

namespace dexvnc {

namespace {
// RTT probe payload: magic + CLOCK_MONOTONIC ns.
constexpr uint8_t kProbeMagic[4] = {'D', 'X', 'R', 'T'};
constexpr unsigned kProbeLen = 12;
// Weight window for the bandwidth estimate (vncviewer: bpsEstimateWindow).
constexpr uint64_t kBpsWindowMs = 1000;
}  // namespace

CConn::CConn(Session& session, const ConnectParams& params, rdr::FdInStream* in)
    : s_(session), in_(in), password_(params.password),
      autoSelect_(params.autoSelect), fixedQuality_(params.quality) {
    setShared(params.shared);
    supportsLocalCursor = true;      // CursorWithAlpha -> PointerIcon (no cursor in the frame)
    supportsCursorPosition = false;  // Android cannot warp the system pointer
    supportsDesktopResize = true;
    supportsLEDState = true;
    setPreferredEncoding(rfb::encodingTight);
    setCompressLevel(params.compress);
    setQualityLevel(autoSelect_ ? 8 : fixedQuality_);
}

CConn::~CConn() {
    // The presenter must let go of the framebuffer before the base class deletes it.
    s_.presenter().setFramebuffer(nullptr);
    std::fill(password_.begin(), password_.end(), '\0');
}

void CConn::getUserPasswd(bool /*secure*/, std::string* user, std::string* password) {
    if (user) {
        // Username schemes (Plain) are disabled in SecurityTypes; never send a password in clear.
        throw rfb::auth_cancelled();
    }
    if (password) *password = password_;
    // Single use: one failed auth must never be retried automatically (hard rule).
    std::fill(password_.begin(), password_.end(), '\0');
    password_.clear();
}

bool CConn::showMsgBox(rfb::MsgBoxFlags /*flags*/, const char* title, const char* text) {
    DLOGW("CConn", "server message: %s: %s", title ? title : "", text ? text : "");
    return true;
}

void CConn::initDone() {
    fb_ = new Framebuffer(server.width(), server.height());
    setFramebuffer(fb_);
    s_.presenter().setFramebuffer(fb_);
    // The server converts to our layout; the client never converts pixels.
    setPF(Framebuffer::nativeFormat());
    s_.stats().fbW = server.width();
    s_.stats().fbH = server.height();
    s_.stats().quality = getQualityLevel();
    DLOGI("CConn", "connected: \"%s\" %dx%d, RFB %d.%d", server.name(), server.width(), server.height(),
          server.majorVersion, server.minorVersion);
    s_.callbacks().onDesktopSize(server.width(), server.height());
    s_.onConnected();
}

void CConn::resizeFramebuffer() {
    fb_->resize(server.width(), server.height());
    s_.stats().fbW = server.width();
    s_.stats().fbH = server.height();
    s_.presenter().kick();
    s_.callbacks().onDesktopSize(server.width(), server.height());
}

void CConn::setExtendedDesktopSize(unsigned reason, unsigned result, int w, int h,
                                   const rfb::ScreenSet& layout) {
    CConnection::setExtendedDesktopSize(reason, result, w, h, layout);
    if (reason == rfb::reasonClient)
        s_.onServerResizeResult(true, result == rfb::resultSuccess);
    else
        s_.onServerResizeResult(false, true);
}

void CConn::setCursor(int width, int height, const core::Point& hotspot, const uint8_t* data) {
    CConnection::setCursor(width, height, hotspot, data);
    const int n = width * height;
    bool visible = false;
    for (int i = 0; i < n && !visible; ++i) visible = data[i * 4 + 3] != 0;
    if (!visible || width <= 0 || height <= 0) {
        s_.callbacks().onCursor(nullptr, 0, 0, 0, 0);
        return;
    }
    // RGBA (non-premultiplied, Xvnc un-premultiplies) -> ARGB_8888 ints.
    std::vector<uint32_t> argb(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) {
        const uint8_t* p = data + i * 4;
        argb[size_t(i)] = (uint32_t(p[3]) << 24) | (uint32_t(p[0]) << 16) | (uint32_t(p[1]) << 8) | p[2];
    }
    s_.callbacks().onCursor(argb.data(), width, height, hotspot.x, hotspot.y);
}

void CConn::setCursorPos(const core::Point& /*pos*/) {}

void CConn::setName(const char* name) {
    CConnection::setName(name);
}

void CConn::framebufferUpdateStart() {
    CConnection::framebufferUpdateStart();
    inUpdate_ = true;
    updateStartNs_ = nowNs();
    updateStartPos_ = in_->pos();
    if (s_.latencyProbeNs() != 0) probeUpdate_ = true;
}

void CConn::framebufferUpdateEnd() {
    CConnection::framebufferUpdateEnd();  // waits for the decoder threads
    inUpdate_ = false;
    fb_->promotePending();
    if (probeUpdate_) {
        probeUpdate_ = false;
        if (int64_t sent = s_.latencyProbeNs()) {
            s_.presenter().armLatencyProbe(sent);
            s_.clearLatencyProbe();
        }
    }
    s_.presenter().kick();

    const int64_t now = nowNs();
    const uint64_t bytes = in_->pos() - updateStartPos_;
    Stats& st = s_.stats();
    st.updates.fetch_add(1, std::memory_order_relaxed);
    st.bytesIn.fetch_add(bytes, std::memory_order_relaxed);
    st.decodeMs.add(float(now - updateStartNs_) / 1e6f);

    // AutoSelect bandwidth estimate (vncviewer CConn::framebufferUpdateEnd).
    uint64_t elapsedUs = uint64_t(std::max<int64_t>(1, (now - updateStartNs_) / 1000));
    uint64_t bps = bytes * 8 * 1000000 / elapsedUs;
    uint64_t weight = std::min<uint64_t>(elapsedUs * 1000 / kBpsWindowMs, 200000);
    bpsEstimate_ = (bpsEstimate_ * (1000000 - weight) + bps * weight) / 1000000;
    st.bpsEstimate = bpsEstimate_;
    if (autoSelect_) updateQuality();
}

void CConn::updateQuality() {
    // Above 16 Mbit/s JPEG q8 is perceptually lossless; below that use q6.
    const int q = bpsEstimate_ > 16000000 ? 8 : 6;
    if (q != getQualityLevel()) {
        DLOGI("CConn", "throughput %d kbit/s -> quality %d", int(bpsEstimate_ / 1000), q);
        setQualityLevel(q);
        s_.stats().quality = q;
    }
}

bool CConn::dataRect(const core::Rect& r, int encoding) {
    if (encoding != rfb::encodingCopyRect && encoding != lastEncoding_) {
        lastEncoding_ = encoding;
        s_.stats().encoding = encoding;
    }
    s_.stats().rects.fetch_add(1, std::memory_order_relaxed);
    return CConnection::dataRect(r, encoding);
}

void CConn::bell() {
    s_.callbacks().onBell();
}

void CConn::setLEDState(unsigned int state) {
    CConnection::setLEDState(state);
    s_.callbacks().onLed(state & rfb::ledCapsLock, state & rfb::ledNumLock, state & rfb::ledScrollLock);
}

void CConn::fence(uint32_t flags, unsigned len, const uint8_t data[]) {
    if (!(flags & rfb::fenceFlagRequest) && len == kProbeLen && std::memcmp(data, kProbeMagic, 4) == 0) {
        int64_t sent;
        std::memcpy(&sent, data + 4, sizeof(sent));
        s_.stats().rttMs = float(nowNs() - sent) / 1e6f;
        return;
    }
    CConnection::fence(flags, len, data);
}

void CConn::sendRttProbe() {
    if (!server.supportsFence || !normal()) return;
    uint8_t payload[kProbeLen];
    std::memcpy(payload, kProbeMagic, 4);
    int64_t t = nowNs();
    std::memcpy(payload + 4, &t, sizeof(t));
    writer()->writeFence(rfb::fenceFlagRequest, kProbeLen, payload);
}

bool CConn::requestResize(int w, int h) {
    if (!server.supportsSetDesktopSize || w <= 0 || h <= 0) return false;
    if (w == server.width() && h == server.height()) return false;
    // Port of DesktopWindow::remoteResize (windowed case): one screen covering
    // the whole framebuffer, keeping the server's id for it.
    rfb::ScreenSet layout = server.screenLayout();
    if (layout.num_screens() == 0) {
        layout.add_screen(rfb::Screen());
    } else {
        while (layout.num_screens() > 1) {
            auto it = layout.begin();
            ++it;
            layout.remove_screen(it->id);
        }
    }
    layout.begin()->dimensions = core::Rect(0, 0, w, h);
    if (!layout.validate(w, h)) {
        DLOGE("CConn", "invalid layout for %dx%d", w, h);
        return false;
    }
    DLOGI("CConn", "requesting desktop size %dx%d (was %dx%d)", w, h, server.width(), server.height());
    writer()->writeSetDesktopSize(w, h, layout);
    return true;
}

void CConn::setUpdatesEnabled(bool enabled) {
    if (!normal() || !server.supportsContinuousUpdates) return;
    if (enabled) {
        writer()->writeEnableContinuousUpdates(true, 0, 0, server.width(), server.height());
        refreshFramebuffer();
    } else {
        writer()->writeEnableContinuousUpdates(false, 0, 0, 0, 0);
    }
}

void CConn::setLocalClipboard(const std::string& utf8) {
    localClipboard_ = utf8;
    if (normal()) announceClipboard(true);
}

void CConn::handleClipboardRequest() {
    sendClipboardData(localClipboard_.c_str());
}

void CConn::handleClipboardAnnounce(bool available) {
    if (available) requestClipboard();
}

void CConn::handleClipboardData(const char* data) {
    if (data) s_.callbacks().onClipboard(data);
}

void CConn::promotePartialUpdate() {
    if (fb_) {
        fb_->promotePending();
        s_.presenter().kick();
    }
}

}  // namespace dexvnc
