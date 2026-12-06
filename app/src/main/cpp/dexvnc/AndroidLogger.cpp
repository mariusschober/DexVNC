// Bridges TigerVNC's logging (core::Logger) to logcat.
#include "Log.h"

#include <mutex>

#include <core/LogWriter.h>
#include <core/Logger.h>

namespace dexvnc {
namespace {

class AndroidLogger : public core::Logger {
public:
    AndroidLogger() : core::Logger("android") {}

    void write(int level, const char* logname, const char* text) override {
        // TigerVNC levels: 0 error, 10 status, 30 info, 100 debug.
        int prio = ANDROID_LOG_DEBUG;
        if (level <= 0) prio = ANDROID_LOG_ERROR;
        else if (level <= 10) prio = ANDROID_LOG_WARN;
        else if (level <= 30) prio = ANDROID_LOG_INFO;
        __android_log_print(prio, "DexVNC/tiger", "%s: %s", logname, text);
    }
};

}  // namespace

void initLogging(bool verbose) {
    static std::once_flag once;
    std::call_once(once, [] {
        static AndroidLogger logger;
        logger.registerLogger();
    });
    core::LogWriter::setLogParams(verbose ? "*:android:100" : "*:android:30");
}

}  // namespace dexvnc
