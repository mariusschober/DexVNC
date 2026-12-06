// DexVNC native logging helpers (logcat tags "DexVNC/<area>").
#pragma once

#include <android/log.h>

#define DLOGD(area, ...) __android_log_print(ANDROID_LOG_DEBUG, "DexVNC/" area, __VA_ARGS__)
#define DLOGI(area, ...) __android_log_print(ANDROID_LOG_INFO, "DexVNC/" area, __VA_ARGS__)
#define DLOGW(area, ...) __android_log_print(ANDROID_LOG_WARN, "DexVNC/" area, __VA_ARGS__)
#define DLOGE(area, ...) __android_log_print(ANDROID_LOG_ERROR, "DexVNC/" area, __VA_ARGS__)

namespace dexvnc {
// Routes TigerVNC's core::LogWriter output to logcat. Idempotent.
void initLogging(bool verbose);
}
