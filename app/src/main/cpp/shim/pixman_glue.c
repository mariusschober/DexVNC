/* DexVNC: the one pixman-utils.c symbol the region code needs, routed to logcat. */
#include <android/log.h>

void _pixman_log_error(const char *function, const char *message)
{
    __android_log_print(ANDROID_LOG_ERROR, "DexVNC/pixman", "%s: %s", function, message);
}
