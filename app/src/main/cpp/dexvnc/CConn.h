// rfb::CConnection subclass: the glue between TigerVNC's protocol engine and
// DexVNC (framebuffer, presenter, callbacks). Port of the relevant parts of
// TigerVNC vncviewer/CConn.cxx, including AutoSelect (docs/ARCHITECTURE.md §7).
// Lives on, and is only touched by, the protocol thread.
#pragma once

#include <cstdint>
#include <string>

#include <rfb/CConnection.h>

namespace rdr {
class FdInStream;
}

namespace dexvnc {

class Framebuffer;
class Session;
struct ConnectParams;

class CConn : public rfb::CConnection {
public:
    CConn(Session& session, const ConnectParams& params, rdr::FdInStream* in);
    ~CConn() override;

    // rfb::CConnection
    void getUserPasswd(bool secure, std::string* user, std::string* password) override;
    bool showMsgBox(rfb::MsgBoxFlags flags, const char* title, const char* text) override;

    // ---- used by Session ----
    bool normal() { return state() == RFBSTATE_NORMAL; }
    bool supportsRemoteResize() const { return server.supportsSetDesktopSize; }
    int serverWidth() const { return server.width(); }
    int serverHeight() const { return server.height(); }
    // Sends SetDesktopSize for a single screen covering w×h. False if not possible.
    bool requestResize(int w, int h);
    void sendRttProbe();
    void setUpdatesEnabled(bool enabled);
    void setLocalClipboard(const std::string& utf8);
    bool inUpdate() const { return inUpdate_; }
    int64_t updateStartNs() const { return updateStartNs_; }
    // Publish what has been decoded of a slow update so far.
    void promotePartialUpdate();

protected:
    void initDone() override;
    void resizeFramebuffer() override;
    void setExtendedDesktopSize(unsigned reason, unsigned result, int w, int h,
                                const rfb::ScreenSet& layout) override;
    void setCursor(int width, int height, const core::Point& hotspot, const uint8_t* data) override;
    void setCursorPos(const core::Point& pos) override;
    void setName(const char* name) override;
    void framebufferUpdateStart() override;
    void framebufferUpdateEnd() override;
    bool dataRect(const core::Rect& r, int encoding) override;
    void bell() override;
    void setLEDState(unsigned int state) override;
    void fence(uint32_t flags, unsigned len, const uint8_t data[]) override;
    void handleClipboardRequest() override;
    void handleClipboardAnnounce(bool available) override;
    void handleClipboardData(const char* data) override;

private:
    void updateQuality();

    Session& s_;
    rdr::FdInStream* in_;
    Framebuffer* fb_ = nullptr;  // owned by rfb::CConnection once set
    std::string password_;
    bool autoSelect_;
    int fixedQuality_;
    // AutoSelect bandwidth estimate (bits/s), as in vncviewer.
    uint64_t bpsEstimate_ = 20000000;
    bool inUpdate_ = false;
    int64_t updateStartNs_ = 0;
    size_t updateStartPos_ = 0;
    bool probeUpdate_ = false;
    int lastEncoding_ = -1;
    std::string localClipboard_;
};

}  // namespace dexvnc
