package io.github.mariusschober.dexvnc.input

/** Receives translated key events. Implemented by the viewer, backed by NativeSession.sendKey. */
fun interface KeySink {
    fun sendKey(systemKeyId: Int, qnum: Int, keysym: Int, down: Boolean)
}

/** Receives translated pointer events. Coordinates are framebuffer pixels. */
interface PointerSink {
    fun sendPointer(x: Int, y: Int, buttonMask: Int)
    /** Used for mouse back/forward buttons (XF86Back/XF86Forward), which Xvnc 1.13 can't take as buttons. */
    fun sendKeysym(keysym: Int, down: Boolean)
}
