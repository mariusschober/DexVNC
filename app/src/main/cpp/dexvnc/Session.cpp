#include "Session.h"

#include <arpa/inet.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <sys/eventfd.h>
#include <sys/resource.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstring>
#include <stdexcept>
#include <thread>

#include <network/TcpSocket.h>
#include <network/UnixSocket.h>
#include <rdr/FdInStream.h>
#include <rdr/FdOutStream.h>
#include <rfb/CMsgWriter.h>
#include <rfb/Exception.h>

#include "CConn.h"
#include "Log.h"
#include "NativeSessionContract.h"

namespace dexvnc {

namespace {
// Pointer motion is rate limited (TigerVNC PointerEventInterval); the first
// move after a pause and every button change go out immediately.
constexpr int64_t kPointerIntervalNs = 8 * 1000000LL;
constexpr int kConnectTimeoutMs = 8000;
constexpr int kResizeMinGapMs = 100;
constexpr int64_t kSlowUpdateNs = 200 * 1000000LL;
constexpr int kLatencySteps = 40;  // 20 × ('x', BackSpace)
constexpr int kLatencyKeyId = 0x7f000001;

void wake(int fd) {
    uint64_t one = 1;
    ssize_t n = write(fd, &one, sizeof(one));
    (void)n;
}
}  // namespace

Session::Session(std::unique_ptr<Callbacks> callbacks)
    : callbacks_(std::move(callbacks)), presenter_(stats_) {
    wakeFd_ = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    presenter_.latencySink = &latencySamples_;
}

Session::~Session() {
    quit_ = true;
    presenter_.latencySink = nullptr;
    if (wakeFd_ >= 0) close(wakeFd_);
}

// ------------------------------------------------------------------ UI thread API

void Session::connect(ConnectParams params) {
    bool expected = false;
    if (!running_.compare_exchange_strong(expected, true)) {
        DLOGW("Session", "connect ignored: session already running");
        if (params.fd >= 0) close(params.fd);
        return;
    }
    quit_ = false;
    auto self = shared_from_this();
    std::thread([self, p = std::move(params)]() mutable {
        self->protocolMain(std::move(p));
        self->running_ = false;
    }).detach();
}

void Session::disconnect() {
    quit_ = true;
    wake(wakeFd_);
}

void Session::post(Command cmd) {
    cmd.enqueuedNs = nowNs();
    {
        std::lock_guard<std::mutex> l(qMx_);
        // Coalesce pure motion: replace a queued move with the same buttons.
        if (cmd.type == Cmd::Pointer && !queue_.empty() && queue_.back().type == Cmd::Pointer &&
            queue_.back().c == cmd.c) {
            queue_.back().a = cmd.a;
            queue_.back().b = cmd.b;
        } else {
            queue_.push_back(std::move(cmd));
        }
    }
    pending_.store(true, std::memory_order_release);
    wake(wakeFd_);
}

void Session::sendPointer(int x, int y, int mask) { post({Cmd::Pointer, x, y, mask}); }
void Session::sendKey(int id, int qnum, int keysym, bool down) { post({Cmd::Key, id, qnum, keysym, down ? 1 : 0}); }
void Session::releaseAllKeys() { post({Cmd::ReleaseAll}); }
void Session::requestDesktopSize(int w, int h) { post({Cmd::DesktopSize, w, h}); }
void Session::setUpdatesEnabled(bool enabled) { post({Cmd::Updates, enabled ? 1 : 0}); }
void Session::refresh() { post({Cmd::Refresh}); }
void Session::startLatencyTest() { post({Cmd::LatencyTest}); }

void Session::sendClipboard(std::string utf8) {
    Command c{Cmd::Clipboard};
    c.text = std::move(utf8);
    post(std::move(c));
}

void Session::pollStats(float* out, int n) {
    float v[kStatCount];
    std::fill(v, v + kStatCount, 0.f);
    const int64_t now = nowNs();
    const double dt = lastPollNs_ ? std::max(0.001, double(now - lastPollNs_) / 1e9) : 1.0;
    lastPollNs_ = now;

    const uint64_t frames = stats_.framesPresented.load(), updates = stats_.updates.load();
    const uint64_t rects = stats_.rects.load(), bytes = stats_.bytesIn.load();
    v[kStatFps] = float(double(frames - lastFrames_) / dt);
    v[kStatUps] = float(double(updates - lastUpdates_) / dt);
    v[kStatKbps] = float(double(bytes - lastBytes_) * 8.0 / 1000.0 / dt);
    v[kStatRects] = float(double(rects - lastRects_) / dt);
    lastFrames_ = frames;
    lastUpdates_ = updates;
    lastRects_ = rects;
    lastBytes_ = bytes;

    auto dec = stats_.decodeMs.drainPercentiles();
    auto pre = stats_.presentMs.drainPercentiles();
    v[kStatDecodeP50] = dec.first;
    v[kStatDecodeP95] = dec.second;
    v[kStatPresentP50] = pre.first;
    v[kStatPresentP95] = pre.second;
    const uint64_t cnt = stats_.inputCount.exchange(0), sum = stats_.inputSumUs.exchange(0);
    v[kStatInputUs] = cnt ? float(double(sum) / double(cnt)) : -1.f;
    v[kStatRttMs] = stats_.rttMs.load();
    v[kStatQuality] = float(stats_.quality.load());
    v[kStatEncoding] = float(stats_.encoding.load());
    v[kStatFbW] = float(stats_.fbW.load());
    v[kStatFbH] = float(stats_.fbH.load());
    v[kStatBwMbps] = float(double(stats_.bpsEstimate.load()) / 1e6);
    v[kStatLatencyP50] = stats_.latencyP50.load();
    v[kStatLatencyP95] = stats_.latencyP95.load();
    std::copy(v, v + std::min(n, int(kStatCount)), out);

    if (running_.load()) {
        DLOGI("Stats",
              "{\"fps\":%.1f,\"ups\":%.1f,\"kbps\":%.0f,\"rects\":%.0f,\"decodeMs\":[%.2f,%.2f],"
              "\"presentMs\":[%.2f,%.2f],\"inputUs\":%.0f,\"rttMs\":%.1f,\"quality\":%.0f,\"encoding\":%.0f,"
              "\"fb\":[%.0f,%.0f],\"bwMbps\":%.1f,\"latencyMs\":[%.1f,%.1f]}",
              v[kStatFps], v[kStatUps], v[kStatKbps], v[kStatRects], v[kStatDecodeP50], v[kStatDecodeP95],
              v[kStatPresentP50], v[kStatPresentP95], v[kStatInputUs], v[kStatRttMs], v[kStatQuality],
              v[kStatEncoding], v[kStatFbW], v[kStatFbH], v[kStatBwMbps], v[kStatLatencyP50],
              v[kStatLatencyP95]);
    }
}

// ------------------------------------------------------------------ protocol thread

int Session::connectSocket(const std::string& host, int port, int timeoutMs) {
    addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    addrinfo* res = nullptr;
    const std::string portStr = std::to_string(port);
    int gai = getaddrinfo(host.c_str(), portStr.c_str(), &hints, &res);
    if (gai != 0) throw std::runtime_error("Cannot resolve " + host + ": " + gai_strerror(gai));

    const int64_t deadline = nowMs() + timeoutMs;
    int lastErr = ECONNREFUSED;
    for (addrinfo* ai = res; ai; ai = ai->ai_next) {
        int fd = socket(ai->ai_family, ai->ai_socktype | SOCK_NONBLOCK | SOCK_CLOEXEC, ai->ai_protocol);
        if (fd < 0) {
            lastErr = errno;
            continue;
        }
        int rc = ::connect(fd, ai->ai_addr, ai->ai_addrlen);
        if (rc != 0 && errno != EINPROGRESS) {
            lastErr = errno;
            close(fd);
            continue;
        }
        if (rc != 0) {
            bool writable = false;
            while (!writable) {
                const int64_t left = deadline - nowMs();
                if (left <= 0) break;
                pollfd pf[2] = {{fd, POLLOUT, 0}, {wakeFd_, POLLIN, 0}};
                int n = poll(pf, 2, int(left));
                if (n < 0 && errno != EINTR) break;
                if (quit_) {
                    close(fd);
                    freeaddrinfo(res);
                    return -1;
                }
                if (pf[1].revents & POLLIN) {
                    uint64_t v;
                    ssize_t r = read(wakeFd_, &v, sizeof(v));
                    (void)r;
                }
                writable = (pf[0].revents & (POLLOUT | POLLERR | POLLHUP)) != 0;
            }
            int err = writable ? 0 : ETIMEDOUT;
            if (writable) {
                socklen_t len = sizeof(err);
                getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len);
            }
            if (err != 0) {
                lastErr = err;
                close(fd);
                continue;
            }
        }
        // Connected. TigerVNC's streams expect a blocking socket (they poll
        // readiness themselves and send with MSG_DONTWAIT).
        fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) & ~O_NONBLOCK);
        // FdInStream/FdOutStream use select(): keep the descriptor < FD_SETSIZE.
        if (fd >= FD_SETSIZE) {
            int low = fcntl(fd, F_DUPFD_CLOEXEC, 3);
            close(fd);
            fd = low;
            if (fd < 0 || fd >= FD_SETSIZE) {
                if (fd >= 0) close(fd);
                freeaddrinfo(res);
                throw std::runtime_error("No socket descriptor below FD_SETSIZE available");
            }
        }
        int one = 1, idle = 20, intvl = 5, cnt = 4;
        setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
        setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idle, sizeof(idle));
        setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &intvl, sizeof(intvl));
        setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &cnt, sizeof(cnt));
        int tos = IPTOS_LOWDELAY;
        if (ai->ai_family == AF_INET)
            setsockopt(fd, IPPROTO_IP, IP_TOS, &tos, sizeof(tos));
        else if (ai->ai_family == AF_INET6)
            setsockopt(fd, IPPROTO_IPV6, IPV6_TCLASS, &tos, sizeof(tos));
        freeaddrinfo(res);
        return fd;
    }
    freeaddrinfo(res);
    throw std::runtime_error("Cannot connect to " + host + ":" + portStr + ": " + std::strerror(lastErr));
}

// Prepares a socket handed over by the app the way connectSocket() prepares its own:
// blocking, close-on-exec and below FD_SETSIZE (FdInStream/FdOutStream use select()).
int Session::adoptSocket(int fd) {
    fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) & ~O_NONBLOCK);
    fcntl(fd, F_SETFD, FD_CLOEXEC);
    if (fd >= FD_SETSIZE) {
        int low = fcntl(fd, F_DUPFD_CLOEXEC, 3);
        close(fd);
        if (low < 0 || low >= FD_SETSIZE) {
            if (low >= 0) close(low);
            throw std::runtime_error("No socket descriptor below FD_SETSIZE available");
        }
        fd = low;
    }
    return fd;
}

void Session::protocolMain(ConnectParams p) {
    pthread_setname_np(pthread_self(), "dexvnc-proto");
    setpriority(PRIO_PROCESS, 0, -8);  // THREAD_PRIORITY_URGENT_DISPLAY, best effort
    viewOnly_ = p.viewOnly;
    connected_ = false;
    callbacks_->onState(kConnecting, nullptr);

    int finalState = kDisconnected;
    std::string message;
    std::unique_ptr<network::Socket> sock;
    std::unique_ptr<CConn> cc;
    try {
        const bool tunnelled = p.fd >= 0;
        int fd = tunnelled ? adoptSocket(p.fd) : connectSocket(p.host, p.port, kConnectTimeoutMs);
        p.fd = -1;
        if (fd >= 0) {
            if (tunnelled) {
                sock.reset(new network::UnixSocket(fd));
                DLOGI("Session", "using the SSH tunnel to %s:%d", p.host.c_str(), p.port);
            } else {
                sock.reset(new network::TcpSocket(fd));
                DLOGI("Session", "TCP connected to %s:%d", p.host.c_str(), p.port);
            }
            cc.reset(new CConn(*this, p, &sock->inStream()));
            std::fill(p.password.begin(), p.password.end(), '\0');
            p.password.clear();
            cc_ = cc.get();
            cc->setServerName(p.host.c_str());
            cc->setStreams(&sock->inStream(), &sock->outStream());
            cc->initialiseProtocol();
            nextFenceMs_ = nowMs() + 1000;
            bool authReported = false;
            drainCommands();

            while (!quit_) {
                pollfd pf[2] = {
                    {sock->getFd(), short(POLLIN | (sock->outStream().hasBufferedData() ? POLLOUT : 0)), 0},
                    {wakeFd_, POLLIN, 0},
                };
                int n = poll(pf, 2, nextTimeoutMs());
                if (n < 0) {
                    if (errno == EINTR) continue;
                    throw std::runtime_error(std::string("poll: ") + std::strerror(errno));
                }
                if (pf[1].revents & POLLIN) {
                    uint64_t v;
                    ssize_t r = read(wakeFd_, &v, sizeof(v));
                    (void)r;
                }
                drainCommands();
                if (pf[0].revents & (POLLIN | POLLHUP | POLLERR)) {
                    // processMsg() handles one message (or one rect) and returns
                    // false once it needs more bytes. Input is interleaved so a
                    // big update never delays a key press.
                    while (!quit_ && cc->processMsg()) {
                        if (pending_.load(std::memory_order_acquire)) drainCommands();
                    }
                }
                if (!authReported && cc->state() >= rfb::CConnection::RFBSTATE_SECURITY &&
                    cc->state() < rfb::CConnection::RFBSTATE_INITIALISATION) {
                    authReported = true;
                    callbacks_->onState(kAuthenticating, nullptr);
                }
                if (pf[0].revents & POLLOUT) sock->outStream().flush();
                runTimers();
            }
        }
    } catch (rfb::auth_error& e) {
        finalState = kAuthFailed;
        message = e.what();
    } catch (rfb::auth_cancelled& e) {
        finalState = kAuthFailed;
        message = e.what();
    } catch (rdr::end_of_stream&) {
        finalState = connected_ ? kDisconnected : kError;
        message = connected_ ? "The server closed the connection"
                             : "The server closed the connection before the session started";
    } catch (std::exception& e) {
        finalState = kError;
        message = e.what();
    }
    if (quit_ && finalState == kError) finalState = kDisconnected;
    if (finalState != kDisconnected) DLOGW("Session", "session ended (%d): %s", finalState, message.c_str());

    cc_ = nullptr;
    try {
        cc.reset();
    } catch (std::exception& e) {
        DLOGE("Session", "teardown: %s", e.what());
    }
    if (sock) {
        sock->shutdown();
        sock.reset();
    }
    connected_ = false;
    latencyStepIdx_ = -1;
    latencyProbeNs_ = 0;
    callbacks_->onState(finalState, message.empty() ? nullptr : message.c_str());
    callbacks_->onThreadExit();
}

void Session::onConnected() {
    connected_ = true;
    callbacks_->onState(kConnected, nullptr);
    if (!localClipboard_.empty()) cc_->setLocalClipboard(localClipboard_);
    tryRemoteResize();
}

void Session::drainCommands() {
    std::deque<Command> local;
    {
        std::lock_guard<std::mutex> l(qMx_);
        local.swap(queue_);
        pending_.store(false, std::memory_order_relaxed);
    }
    for (const Command& c : local) handle(c);
}

void Session::handle(const Command& c) {
    const bool live = cc_ && cc_->normal();
    auto recordInput = [&] {
        stats_.inputSumUs.fetch_add(uint64_t(std::max<int64_t>(0, nowNs() - c.enqueuedNs) / 1000));
        stats_.inputCount.fetch_add(1);
    };
    switch (c.type) {
    case Cmd::Pointer:
        if (!live || viewOnly_) break;
        if (c.c != lastMask_ || nowNs() - lastPointerNs_ >= kPointerIntervalNs) {
            sendPointerNow(c.a, c.b, c.c);
            recordInput();
        } else {
            deferred_ = true;
            defX_ = c.a;
            defY_ = c.b;
            defMask_ = c.c;
        }
        break;
    case Cmd::Key:
        if (!live || viewOnly_) break;
        flushDeferredPointer();
        if (c.d)
            cc_->sendKeyPress(c.a, uint32_t(c.b), uint32_t(c.c));
        else
            cc_->sendKeyRelease(c.a);
        recordInput();
        break;
    case Cmd::ReleaseAll:
        if (!live) break;
        cc_->releaseAllKeys();
        flushDeferredPointer();
        if (lastMask_ != 0 && !viewOnly_) sendPointerNow(lastX_, lastY_, 0);
        break;
    case Cmd::DesktopSize:
        desiredW_ = c.a;
        desiredH_ = c.b;
        tryRemoteResize();
        break;
    case Cmd::Clipboard:
        localClipboard_ = c.text;
        if (live && !viewOnly_) cc_->setLocalClipboard(localClipboard_);
        break;
    case Cmd::Updates:
        if (updatesEnabled_ == (c.a != 0)) break;
        updatesEnabled_ = c.a != 0;
        if (live) cc_->setUpdatesEnabled(updatesEnabled_);
        break;
    case Cmd::Refresh:
        if (live) cc_->refreshFramebuffer();
        break;
    case Cmd::LatencyTest:
        if (live && !viewOnly_ && latencyStepIdx_ < 0) {
            latencySamples_.drainPercentiles();
            latencyStepIdx_ = 0;
            latencyNextMs_ = nowMs();
            DLOGI("Session", "latency test started");
        }
        break;
    }
}

void Session::sendPointerNow(int x, int y, int mask) {
    cc_->writer()->writePointerEvent(core::Point(x, y), uint16_t(mask));
    lastX_ = x;
    lastY_ = y;
    lastMask_ = mask;
    lastPointerNs_ = nowNs();
    deferred_ = false;
}

void Session::flushDeferredPointer() {
    if (deferred_ && cc_ && cc_->normal()) sendPointerNow(defX_, defY_, defMask_);
    deferred_ = false;
}

void Session::tryRemoteResize() {
    if (!cc_ || !cc_->normal() || viewOnly_ || desiredW_ <= 0 || desiredH_ <= 0) return;
    if (!cc_->supportsRemoteResize() || resizePending_) return;
    if (desiredW_ == cc_->serverWidth() && desiredH_ == cc_->serverHeight()) return;
    if (desiredW_ == failedW_ && desiredH_ == failedH_) return;
    if (nowMs() - lastResizeMs_ < kResizeMinGapMs) return;  // runTimers() retries
    if (cc_->requestResize(desiredW_, desiredH_)) {
        resizePending_ = true;
        lastResizeMs_ = nowMs();
    }
}

void Session::onServerResizeResult(bool clientRequest, bool success) {
    if (clientRequest) {
        resizePending_ = false;
        if (!success) {
            failedW_ = desiredW_;
            failedH_ = desiredH_;
            DLOGW("Session", "server refused desktop size %dx%d", desiredW_, desiredH_);
        }
    }
    tryRemoteResize();
}

int Session::nextTimeoutMs() {
    const int64_t now = nowMs();
    int64_t t = 1000;
    if (deferred_) t = std::min<int64_t>(t, (lastPointerNs_ + kPointerIntervalNs - nowNs()) / 1000000 + 1);
    if (cc_ && cc_->normal()) {
        t = std::min(t, nextFenceMs_ - now);
        if (cc_->inUpdate()) t = std::min<int64_t>(t, 50);
        if (latencyStepIdx_ >= 0) t = std::min(t, latencyNextMs_ - now);
        if (!resizePending_ && desiredW_ > 0 &&
            (desiredW_ != cc_->serverWidth() || desiredH_ != cc_->serverHeight()))
            t = std::min(t, lastResizeMs_ + kResizeMinGapMs - now);
    }
    return int(std::max<int64_t>(0, t));
}

void Session::runTimers() {
    const int64_t nowN = nowNs();
    const int64_t now = nowN / 1000000;
    if (deferred_ && nowN - lastPointerNs_ >= kPointerIntervalNs) flushDeferredPointer();
    if (!cc_ || !cc_->normal()) return;
    if (now >= nextFenceMs_) {
        cc_->sendRttProbe();
        nextFenceMs_ = now + 1000;
    }
    if (cc_->inUpdate() && nowN - cc_->updateStartNs() > kSlowUpdateNs) cc_->promotePartialUpdate();
    if (latencyStepIdx_ >= 0 && now >= latencyNextMs_) latencyStep();
    tryRemoteResize();
}

void Session::latencyStep() {
    if (latencyStepIdx_ >= kLatencySteps) {
        auto pct = latencySamples_.drainPercentiles();
        stats_.latencyP50 = pct.first;
        stats_.latencyP95 = pct.second;
        DLOGI("Session", "latency test: p50 %.1f ms, p95 %.1f ms", pct.first, pct.second);
        latencyStepIdx_ = -1;
        latencyProbeNs_ = 0;
        return;
    }
    const bool typeX = (latencyStepIdx_ % 2) == 0;
    const uint32_t keysym = typeX ? 0x0078 /* x */ : 0xff08 /* BackSpace */;
    const uint32_t qnum = typeX ? 0x2d : 0x0e;
    latencyProbeNs_ = nowNs();  // an unanswered older probe is simply dropped
    cc_->sendKeyPress(kLatencyKeyId, qnum, keysym);
    cc_->sendKeyRelease(kLatencyKeyId);
    ++latencyStepIdx_;
    latencyNextMs_ = nowMs() + 300;
}

}  // namespace dexvnc
