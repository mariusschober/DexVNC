// JNI exports for session/NativeSession.kt. Entry points only enqueue work
// (hard rule §1.5) and never let a C++ exception cross into the JVM.
#include <android/native_window_jni.h>
#include <jni.h>
#include <unistd.h>

#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <core/Configuration.h>
#include <rfb/SecurityClient.h>
#include <rfb/obfuscate.h>

#include "Log.h"
#include "NativeSessionContract.h"
#include "Session.h"

#define FN(name) Java_io_github_mariusschober_dexvnc_session_NativeSession_##name

using dexvnc::Session;

namespace {

JavaVM* gVm = nullptr;

// ---- strings: real UTF-8 <-> UTF-16 (JNI's "modified UTF-8" breaks emoji) ----

std::string toUtf8(JNIEnv* env, jstring s) {
    std::string out;
    if (!s) return out;
    const jsize n = env->GetStringLength(s);
    const jchar* c = env->GetStringChars(s, nullptr);
    if (!c) return out;
    out.reserve(size_t(n));
    for (jsize i = 0; i < n; ++i) {
        uint32_t cp = c[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < n && c[i + 1] >= 0xDC00 && c[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (c[i + 1] - 0xDC00);
            ++i;
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) {
            out += char(cp);
        } else if (cp < 0x800) {
            out += char(0xC0 | (cp >> 6));
            out += char(0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            out += char(0xE0 | (cp >> 12));
            out += char(0x80 | ((cp >> 6) & 0x3F));
            out += char(0x80 | (cp & 0x3F));
        } else {
            out += char(0xF0 | (cp >> 18));
            out += char(0x80 | ((cp >> 12) & 0x3F));
            out += char(0x80 | ((cp >> 6) & 0x3F));
            out += char(0x80 | (cp & 0x3F));
        }
    }
    env->ReleaseStringChars(s, c);
    return out;
}

jstring fromUtf8(JNIEnv* env, const char* s) {
    std::vector<jchar> u;
    const auto* p = reinterpret_cast<const unsigned char*>(s);
    const size_t len = std::strlen(s);
    u.reserve(len);
    for (size_t i = 0; i < len;) {
        uint32_t cp = 0xFFFD;
        unsigned char b = p[i];
        size_t need = b < 0x80 ? 0 : (b >> 5) == 0x6 ? 1 : (b >> 4) == 0xE ? 2 : (b >> 3) == 0x1E ? 3 : 99;
        if (need == 0) {
            cp = b;
            i += 1;
        } else if (need != 99 && i + need < len + 1) {
            uint32_t v = b & (0x3F >> need);
            bool ok = true;
            for (size_t k = 1; k <= need; ++k) {
                if (i + k >= len || (p[i + k] & 0xC0) != 0x80) {
                    ok = false;
                    break;
                }
                v = (v << 6) | (p[i + k] & 0x3F);
            }
            const uint32_t minByLen[4] = {0, 0x80, 0x800, 0x10000};
            if (ok && v >= minByLen[need] && v <= 0x10FFFF && !(v >= 0xD800 && v <= 0xDFFF)) {
                cp = v;
                i += need + 1;
            } else {
                i += 1;
            }
        } else {
            i += 1;
        }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            u.push_back(jchar(0xD800 + (cp >> 10)));
            u.push_back(jchar(0xDC00 + (cp & 0x3FF)));
        } else {
            u.push_back(jchar(cp));
        }
    }
    return env->NewString(u.data(), jsize(u.size()));
}

void clearException(JNIEnv* env) {
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
}

// ---- callbacks into NativeSession (protocol thread) ----

class JniCallbacks : public dexvnc::Callbacks {
public:
    JniCallbacks(JNIEnv* env, jobject obj) {
        obj_ = env->NewGlobalRef(obj);
        jclass cls = env->GetObjectClass(obj);
        state_ = env->GetMethodID(cls, "onNativeState", "(ILjava/lang/String;)V");
        size_ = env->GetMethodID(cls, "onNativeDesktopSize", "(II)V");
        cursor_ = env->GetMethodID(cls, "onNativeCursor", "([IIIII)V");
        clip_ = env->GetMethodID(cls, "onNativeClipboard", "(Ljava/lang/String;)V");
        bell_ = env->GetMethodID(cls, "onNativeBell", "()V");
        led_ = env->GetMethodID(cls, "onNativeLed", "(ZZZ)V");
        env->DeleteLocalRef(cls);
        clearException(env);
    }

    // UI thread (nativeDestroy): no more callbacks after this returns.
    void release(JNIEnv* env) {
        std::lock_guard<std::mutex> l(mx_);
        if (obj_) env->DeleteGlobalRef(obj_);
        obj_ = nullptr;
    }

    void onState(int state, const char* message) override {
        call([&](JNIEnv* e) {
            jstring m = message ? fromUtf8(e, message) : nullptr;
            e->CallVoidMethod(obj_, state_, jint(state), m);
            if (m) e->DeleteLocalRef(m);
        });
    }
    void onDesktopSize(int w, int h) override {
        call([&](JNIEnv* e) { e->CallVoidMethod(obj_, size_, jint(w), jint(h)); });
    }
    void onCursor(const uint32_t* argb, int w, int h, int hx, int hy) override {
        call([&](JNIEnv* e) {
            jintArray arr = nullptr;
            if (argb && w > 0 && h > 0) {
                arr = e->NewIntArray(w * h);
                if (!arr) return;
                e->SetIntArrayRegion(arr, 0, w * h, reinterpret_cast<const jint*>(argb));
            }
            e->CallVoidMethod(obj_, cursor_, arr, jint(w), jint(h), jint(hx), jint(hy));
            if (arr) e->DeleteLocalRef(arr);
        });
    }
    void onClipboard(const char* utf8) override {
        call([&](JNIEnv* e) {
            jstring s = fromUtf8(e, utf8);
            e->CallVoidMethod(obj_, clip_, s);
            e->DeleteLocalRef(s);
        });
    }
    void onBell() override {
        call([&](JNIEnv* e) { e->CallVoidMethod(obj_, bell_); });
    }
    void onLed(bool caps, bool num, bool scroll) override {
        call([&](JNIEnv* e) { e->CallVoidMethod(obj_, led_, jboolean(caps), jboolean(num), jboolean(scroll)); });
    }
    void onThreadExit() override {
        if (env_) {
            gVm->DetachCurrentThread();
            env_ = nullptr;
        }
    }

private:
    template <typename F>
    void call(F&& f) {
        std::lock_guard<std::mutex> l(mx_);
        if (!obj_) return;
        if (!env_) {
            JavaVMAttachArgs args{JNI_VERSION_1_6, "dexvnc-proto", nullptr};
            if (gVm->AttachCurrentThread(&env_, &args) != JNI_OK) {
                env_ = nullptr;
                return;
            }
        }
        f(env_);
        clearException(env_);
    }

    std::mutex mx_;
    jobject obj_ = nullptr;
    JNIEnv* env_ = nullptr;  // protocol thread only
    jmethodID state_, size_, cursor_, clip_, bell_, led_;
};

struct Handle {
    std::shared_ptr<Session> session;
    JniCallbacks* callbacks;  // owned by session
};

Handle* H(jlong h) { return reinterpret_cast<Handle*>(h); }

// Post a state to Java from the UI thread (before a protocol thread exists).
void postStateFromUi(JNIEnv* env, jobject thiz, int state, const char* message) {
    jclass cls = env->GetObjectClass(thiz);
    jmethodID m = env->GetMethodID(cls, "onNativeState", "(ILjava/lang/String;)V");
    jstring s = message ? fromUtf8(env, message) : nullptr;
    if (m) env->CallVoidMethod(thiz, m, jint(state), s);
    if (s) env->DeleteLocalRef(s);
    env->DeleteLocalRef(cls);
    clearException(env);
}

template <typename F>
void guarded(const char* what, F&& f) {
    try {
        f();
    } catch (std::exception& e) {
        DLOGE("Jni", "%s: %s", what, e.what());
    } catch (...) {
        DLOGE("Jni", "%s: unknown exception", what);
    }
}

}  // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    gVm = vm;
    dexvnc::initLogging(false);
    // Never offer Plain (cleartext username/password); VNC auth or none only.
    rfb::SecurityClient::secTypes.setParam("VncAuth,None");
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv* env, jobject thiz) {
    try {
        auto* cb = new JniCallbacks(env, thiz);
        auto* h = new Handle{std::make_shared<Session>(std::unique_ptr<dexvnc::Callbacks>(cb)), cb};
        return reinterpret_cast<jlong>(h);
    } catch (std::exception& e) {
        DLOGE("Jni", "nativeCreate: %s", e.what());
        return 0;
    }
}

JNIEXPORT void JNICALL FN(nativeDestroy)(JNIEnv* env, jobject, jlong h) {
    if (!h) return;
    guarded("destroy", [&] {
        Handle* hd = H(h);
        hd->callbacks->release(env);
        hd->session->disconnect();
        hd->session->setWindow(nullptr);
        delete hd;  // a running protocol thread keeps the Session alive until it exits
    });
}

JNIEXPORT void JNICALL FN(nativeConnect)(JNIEnv* env, jobject thiz, jlong h, jstring host, jint port,
                                         jstring password, jbyteArray obfuscated, jboolean viewOnly,
                                         jboolean autoSelect, jint quality, jint compress, jboolean shared,
                                         jint fd) {
    if (!h) {
        if (fd >= 0) close(fd);
        return;
    }
    guarded("connect", [&] {
        dexvnc::ConnectParams p;
        p.host = toUtf8(env, host);
        p.port = port;
        if (obfuscated) {
            const jsize n = env->GetArrayLength(obfuscated);
            std::vector<uint8_t> buf(static_cast<size_t>(n));
            env->GetByteArrayRegion(obfuscated, 0, n, reinterpret_cast<jbyte*>(buf.data()));
            try {
                p.password = rfb::deobfuscate(buf.data(), buf.size());
            } catch (std::exception& e) {
                std::fill(buf.begin(), buf.end(), 0);
                // Refuse rather than try a wrong password (blacklist risk).
                postStateFromUi(env, thiz, dexvnc::kError, "Invalid stored password");
                return;
            }
            std::fill(buf.begin(), buf.end(), 0);
        } else if (password) {
            p.password = toUtf8(env, password);
        }
        p.viewOnly = viewOnly;
        p.autoSelect = autoSelect;
        p.quality = quality;
        p.compress = compress;
        p.shared = shared;
        p.fd = fd;
        H(h)->session->connect(std::move(p));
    });
}

JNIEXPORT void JNICALL FN(nativeDisconnect)(JNIEnv*, jobject, jlong h) {
    if (h) guarded("disconnect", [&] { H(h)->session->disconnect(); });
}

JNIEXPORT void JNICALL FN(nativeSetSurface)(JNIEnv* env, jobject, jlong h, jobject surface) {
    if (!h) return;
    guarded("setSurface", [&] {
        ANativeWindow* w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
        H(h)->session->setWindow(w);
    });
}

JNIEXPORT void JNICALL FN(nativeSendPointer)(JNIEnv*, jobject, jlong h, jint x, jint y, jint mask) {
    if (h) guarded("pointer", [&] { H(h)->session->sendPointer(x, y, mask); });
}

JNIEXPORT void JNICALL FN(nativeSendKey)(JNIEnv*, jobject, jlong h, jint id, jint qnum, jint keysym,
                                         jboolean down) {
    if (h) guarded("key", [&] { H(h)->session->sendKey(id, qnum, keysym, down); });
}

JNIEXPORT void JNICALL FN(nativeReleaseAllKeys)(JNIEnv*, jobject, jlong h) {
    if (h) guarded("releaseAll", [&] { H(h)->session->releaseAllKeys(); });
}

JNIEXPORT void JNICALL FN(nativeRequestDesktopSize)(JNIEnv*, jobject, jlong h, jint w, jint hh) {
    if (h) guarded("desktopSize", [&] { H(h)->session->requestDesktopSize(w, hh); });
}

JNIEXPORT void JNICALL FN(nativeSendClipboard)(JNIEnv* env, jobject, jlong h, jstring text) {
    if (h && text) guarded("clipboard", [&] { H(h)->session->sendClipboard(toUtf8(env, text)); });
}

JNIEXPORT void JNICALL FN(nativeSetUpdatesEnabled)(JNIEnv*, jobject, jlong h, jboolean enabled) {
    if (h) guarded("updates", [&] { H(h)->session->setUpdatesEnabled(enabled); });
}

JNIEXPORT void JNICALL FN(nativeRefresh)(JNIEnv*, jobject, jlong h) {
    if (h) guarded("refresh", [&] { H(h)->session->refresh(); });
}

JNIEXPORT void JNICALL FN(nativeLatencyTest)(JNIEnv*, jobject, jlong h) {
    if (h) guarded("latency", [&] { H(h)->session->startLatencyTest(); });
}

JNIEXPORT void JNICALL FN(nativePollStats)(JNIEnv* env, jobject, jlong h, jfloatArray out) {
    if (!h || !out) return;
    guarded("stats", [&] {
        float v[dexvnc::kStatCount];
        H(h)->session->pollStats(v, dexvnc::kStatCount);
        const jsize n = std::min<jsize>(env->GetArrayLength(out), dexvnc::kStatCount);
        env->SetFloatArrayRegion(out, 0, n, v);
    });
}

}  // extern "C"
