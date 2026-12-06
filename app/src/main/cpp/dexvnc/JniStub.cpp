// Temporary JNI stubs so the skeleton links. Replaced by Jni.cpp in M1.
#include <jni.h>

#define FN(name) Java_io_github_mariusschober_dexvnc_session_NativeSession_##name

extern "C" {
JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv*, jobject) { return 1; }
JNIEXPORT void JNICALL FN(nativeDestroy)(JNIEnv*, jobject, jlong) {}
JNIEXPORT void JNICALL FN(nativeConnect)(JNIEnv*, jobject, jlong, jstring, jint, jstring, jbyteArray,
                                          jboolean, jboolean, jint, jint, jboolean) {}
JNIEXPORT void JNICALL FN(nativeDisconnect)(JNIEnv*, jobject, jlong) {}
JNIEXPORT void JNICALL FN(nativeSetSurface)(JNIEnv*, jobject, jlong, jobject) {}
JNIEXPORT void JNICALL FN(nativeSendPointer)(JNIEnv*, jobject, jlong, jint, jint, jint) {}
JNIEXPORT void JNICALL FN(nativeSendKey)(JNIEnv*, jobject, jlong, jint, jint, jint, jboolean) {}
JNIEXPORT void JNICALL FN(nativeReleaseAllKeys)(JNIEnv*, jobject, jlong) {}
JNIEXPORT void JNICALL FN(nativeRequestDesktopSize)(JNIEnv*, jobject, jlong, jint, jint) {}
JNIEXPORT void JNICALL FN(nativeSendClipboard)(JNIEnv*, jobject, jlong, jstring) {}
JNIEXPORT void JNICALL FN(nativeSetUpdatesEnabled)(JNIEnv*, jobject, jlong, jboolean) {}
JNIEXPORT void JNICALL FN(nativeRefresh)(JNIEnv*, jobject, jlong) {}
JNIEXPORT void JNICALL FN(nativeLatencyTest)(JNIEnv*, jobject, jlong) {}
JNIEXPORT void JNICALL FN(nativePollStats)(JNIEnv*, jobject, jlong, jfloatArray) {}
}
