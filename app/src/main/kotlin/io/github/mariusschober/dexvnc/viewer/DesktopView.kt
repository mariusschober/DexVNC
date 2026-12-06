package io.github.mariusschober.dexvnc.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import io.github.mariusschober.dexvnc.input.PointerTranslator
import kotlin.math.roundToInt

/**
 * The remote desktop surface. The native presenter renders straight into this
 * SurfaceView's buffer queue (ANativeWindow, RGBX_8888, buffer size = remote
 * framebuffer size). This view only owns the Surface and forwards mouse input;
 * it never draws anything itself. See docs/ARCHITECTURE.md §4–§5.
 */
@SuppressLint("ViewConstructor")
class DesktopView(context: Context, private val pointer: PointerTranslator) :
    SurfaceView(context), SurfaceHolder.Callback {

    /** Receives the Surface (or null when it goes away). Must not block. */
    var surfaceSink: ((android.view.Surface?) -> Unit)? = null

    private var fbWidth = 0
    private var fbHeight = 0
    private var remoteCursor: PointerIcon? = null

    init {
        holder.addCallback(this)
        holder.setFormat(PixelFormat.RGBX_8888)
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        // No soft keyboard: a plain View is not a text editor (onCheckIsTextEditor() == false).
    }

    fun setFramebufferSize(width: Int, height: Int) {
        fbWidth = width
        fbHeight = height
        pointer.setGeometry(this.width, this.height, fbWidth, fbHeight)
    }

    fun setRemoteCursor(icon: PointerIcon) {
        remoteCursor = icon
        pointerIcon = icon
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? =
        remoteCursor ?: super.onResolvePointerIcon(event, pointerIndex)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pointer.setGeometry(w, h, fbWidth, fbHeight)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Hover moves are otherwise batched to vsync; we want every sample now.
        requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
    }

    // Mouse input: hover/scroll/buttons arrive as generic motion, drags as touch events.
    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        pointer.onMotionEvent(event) || super.onGenericMotionEvent(event)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean =
        pointer.onMotionEvent(event) || super.onTouchEvent(event)

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceSink?.invoke(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Native side guarantees it stops touching the surface before this returns.
        surfaceSink?.invoke(null)
    }
}

/**
 * Hosts the [DesktopView] (aspect-fit, centred) plus overlays, and reports the
 * space available for the remote desktop (window minus caption bar and other
 * insets) so the remote side can be resized to exactly that many pixels.
 */
class DesktopFrame(context: Context) : FrameLayout(context) {
    var desktop: View? = null
    /** Called with the available content size in physical pixels whenever it changes. */
    var onAvailableSize: ((Int, Int) -> Unit)? = null

    private var fbWidth = 0
    private var fbHeight = 0
    private var lastAvailW = -1
    private var lastAvailH = -1

    init {
        setBackgroundColor(0xFF000000.toInt())
        // targetSdk 36 is edge-to-edge: keep the desktop out from under the DeX caption bar.
        setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
    }

    fun setFramebufferSize(width: Int, height: Int) {
        if (width == fbWidth && height == fbHeight) return
        fbWidth = width
        fbHeight = height
        requestLayout()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val availW = (right - left) - paddingLeft - paddingRight
        val availH = (bottom - top) - paddingTop - paddingBottom
        if (availW != lastAvailW || availH != lastAvailH) {
            lastAvailW = availW
            lastAvailH = availH
            if (availW > 0 && availH > 0) onAvailableSize?.invoke(availW, availH)
        }
        val d = desktop ?: return
        var w = availW
        var h = availH
        if (fbWidth > 0 && fbHeight > 0 && (fbWidth != availW || fbHeight != availH)) {
            val scale = minOf(availW.toFloat() / fbWidth, availH.toFloat() / fbHeight)
            w = (fbWidth * scale).roundToInt().coerceAtMost(availW)
            h = (fbHeight * scale).roundToInt().coerceAtMost(availH)
        }
        val x = paddingLeft + (availW - w) / 2
        val y = paddingTop + (availH - h) / 2
        if (d.width != w || d.height != h) {
            d.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
        d.layout(x, y, x + w, y + h)
    }
}
