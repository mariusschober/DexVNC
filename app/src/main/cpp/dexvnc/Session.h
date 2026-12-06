// One VNC session: the protocol thread, its command queue and the presenter.
// Every public method is non-blocking and safe to call from the UI thread
// (hard rule §1.5); only the protocol thread touches CConn and the socket (§1.1).
#pragma once

#include <android/native_window.h>

#include <atomic>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "Presenter.h"
#include "Stats.h"

namespace dexvnc {

class CConn;

// Connection states, mirrored in NativeSession.kt.
enum State {
    kConnecting = 1,
    kAuthenticating = 2,
    kConnected = 3,
    kDisconnected = 4,
    kAuthFailed = 5,
    kError = 6,
};

// Implemented by the JNI layer. Called on the protocol thread only.
class Callbacks {
public:
    virtual ~Callbacks() = default;
    virtual void onState(int state, const char* message) = 0;
    virtual void onDesktopSize(int w, int h) = 0;
    // argb: non-premultiplied ARGB_8888, or nullptr for a hidden cursor.
    virtual void onCursor(const uint32_t* argb, int w, int h, int hotX, int hotY) = 0;
    virtual void onClipboard(const char* utf8) = 0;
    virtual void onBell() = 0;
    virtual void onLed(bool caps, bool num, bool scroll) = 0;
    // Called once when the protocol thread is about to exit (detach JNI etc.).
    virtual void onThreadExit() = 0;
};

struct ConnectParams {
    std::string host;
    int port = 5900;
    std::string password;  // already de-obfuscated; wiped after use
    bool viewOnly = false;
    bool autoSelect = true;
    int quality = 8;
    int compress = 2;
    bool shared = true;
    // A connected stream socket handed over by the app (the SSH tunnel's end of an
    // AF_UNIX socketpair). >= 0: used instead of connecting to host:port, which is then
    // only the server name. The session owns it from connect() on.
    int fd = -1;
};

class Session : public std::enable_shared_from_this<Session> {
public:
    explicit Session(std::unique_ptr<Callbacks> callbacks);
    ~Session();

    void connect(ConnectParams params);
    void disconnect();
    void setWindow(ANativeWindow* window) { presenter_.setWindow(window); }
    void sendPointer(int x, int y, int mask);
    void sendKey(int systemKeyId, int qnum, int keysym, bool down);
    void releaseAllKeys();
    void requestDesktopSize(int w, int h);
    void sendClipboard(std::string utf8);
    void setUpdatesEnabled(bool enabled);
    void refresh();
    void startLatencyTest();
    void pollStats(float* out, int n);

    // ---- protocol thread only (used by CConn) ----
    Callbacks& callbacks() { return *callbacks_; }
    Presenter& presenter() { return presenter_; }
    Stats& stats() { return stats_; }
    int64_t latencyProbeNs() const { return latencyProbeNs_; }
    void clearLatencyProbe() { latencyProbeNs_ = 0; }
    void onServerResizeResult(bool clientRequest, bool success);
    void onConnected();

private:
    enum class Cmd : uint8_t { Pointer, Key, ReleaseAll, DesktopSize, Clipboard, Updates, Refresh, LatencyTest };
    struct Command {
        Cmd type;
        int a = 0, b = 0, c = 0, d = 0;
        std::string text;
        int64_t enqueuedNs = 0;
    };

    void post(Command cmd);
    void protocolMain(ConnectParams params);
    int adoptSocket(int fd);
    int connectSocket(const std::string& host, int port, int timeoutMs);
    void drainCommands();
    void handle(const Command& c);
    void sendPointerNow(int x, int y, int mask);
    void flushDeferredPointer();
    void tryRemoteResize();
    void runTimers();
    int nextTimeoutMs();
    void latencyStep();

    std::unique_ptr<Callbacks> callbacks_;
    Stats stats_;
    Presenter presenter_;

    int wakeFd_ = -1;
    std::mutex qMx_;
    std::deque<Command> queue_;
    std::atomic<bool> pending_{false};
    std::atomic<bool> quit_{false};
    std::atomic<bool> running_{false};

    // ---- protocol thread state ----
    CConn* cc_ = nullptr;
    bool viewOnly_ = false;
    bool connected_ = false;
    // pointer
    int lastX_ = -1, lastY_ = -1, lastMask_ = 0;
    int64_t lastPointerNs_ = 0;
    bool deferred_ = false;
    int defX_ = 0, defY_ = 0, defMask_ = 0;
    // remote resize
    int desiredW_ = 0, desiredH_ = 0;
    bool resizePending_ = false;
    int64_t lastResizeMs_ = 0;
    int failedW_ = 0, failedH_ = 0;
    // timers
    int64_t nextFenceMs_ = 0;
    // updates paused while the activity is stopped
    bool updatesEnabled_ = true;
    // latency test
    int latencyStepIdx_ = -1;
    int64_t latencyNextMs_ = 0;
    int64_t latencyProbeNs_ = 0;
    Samples latencySamples_;
    std::string localClipboard_;

    // ---- stats poller (UI thread only) ----
    int64_t lastPollNs_ = 0;
    uint64_t lastFrames_ = 0, lastUpdates_ = 0, lastRects_ = 0, lastBytes_ = 0;
};

}  // namespace dexvnc
