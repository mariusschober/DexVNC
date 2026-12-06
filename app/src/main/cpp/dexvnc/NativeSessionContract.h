// Mirrors the constants of session/NativeSession.kt. Change both together.
#pragma once

namespace dexvnc {

enum StatIndex {
    kStatFps = 0,
    kStatUps = 1,
    kStatKbps = 2,  // kbit/s
    kStatRects = 3,
    kStatDecodeP50 = 4,
    kStatDecodeP95 = 5,
    kStatPresentP50 = 6,
    kStatPresentP95 = 7,
    kStatInputUs = 8,
    kStatRttMs = 9,
    kStatQuality = 10,
    kStatEncoding = 11,
    kStatFbW = 12,
    kStatFbH = 13,
    kStatBwMbps = 14,
    kStatLatencyP50 = 15,
    kStatLatencyP95 = 16,
    kStatCount = 17,
};

}  // namespace dexvnc
