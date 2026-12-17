package com.maxi.joyconmouse

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Owns the Joy-Con connection, draws the cursor overlay and injects
 * taps/swipes with dispatchGesture. Runs as an accessibility service so it
 * works over every app without root or Shizuku.
 */
@SuppressLint("MissingPermission")
class CursorService : AccessibilityService(), JoyConBle.Listener {

    companion object {
        @Volatile var instance: CursorService? = null
        @Volatile var lastStatus: String = "Service not enabled"
        var statusListener: ((String) -> Unit)? = null
        var enabledListener: ((Boolean) -> Unit)? = null

        const val PREFS = "joycon_mouse"
        const val KEY_SENS = "sens"
        const val KEY_ENABLED = "enabled"
        const val DEFAULT_SENS = 0.35f // screen px per sensor count (~610 counts/cm)

        private const val TOUCH_SEG_MS = 16L // length of each chained touch segment
        private const val PRECISION_FACTOR = 0.3f // cursor speed while a Precision button is held
        private const val LIFTED_DISTANCE = 1000 // ~150 on a surface, ~3100 lifted
        private const val SCROLL_DEADZONE = 0.35f
        private const val SCROLL_INTERVAL_MS = 160L
        private const val SCROLL_PIXELS = 380f
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var overlay: CursorView? = null
    private var ble: JoyConBle? = null

    private var screenW = 1080
    private var screenH = 1920
    private var curX = 540f
    private var curY = 960f
    private var sens = DEFAULT_SENS

    private var havePrev = false
    private var prevMx = 0
    private var prevMy = 0

    private var enabled = true
    private var actions: Array<PadAction> = emptyArray() // same order as Mapping.buttons
    private var prevButtons = 0
    private var clickDown = false
    private var downX = 0f
    private var downY = 0f
    private var lastScrollAt = 0L
    private var gestureBusy = false

    // Live touch: finger goes down on press, follows the cursor, lifts on release.
    private var touchActive = false
    private var touchInFlight = false
    private var touchEnding = false
    private var touchFinalSent = false
    private var touchRestart = false
    private var touchStroke: GestureDescription.StrokeDescription? = null
    private var touchX = 0f
    private var touchY = 0f

    // ---- Lifecycle ------------------------------------------------------

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        updateScreenSize()
        curX = screenW / 2f
        curY = screenH / 2f
        reloadPrefs()
        enabled = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, true)
        addOverlay()
        overlay?.visibleCursor = enabled
        publish(
            if (enabled) "Ready. Tap Scan, then hold SYNC on the Joy-Con."
            else "Cursor is switched off. Turn it on in the app."
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateScreenSize()
        curX = curX.coerceIn(0f, screenW - 1f)
        curY = curY.coerceIn(0f, screenH - 1f)
        overlay?.moveTo(curX, curY)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        ble?.disconnect()
        ble = null
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        instance = null
        lastStatus = "Service not enabled"
        statusListener?.invoke(lastStatus)
        enabledListener = null
        return super.onUnbind(intent)
    }

    // ---- API used by MainActivity ---------------------------------------

    fun reloadPrefs() {
        sens = getSharedPreferences(PREFS, MODE_PRIVATE).getFloat(KEY_SENS, DEFAULT_SENS)
        actions = Mapping.load(this)
        overlay?.reloadStyle()
    }

    fun isCursorEnabled(): Boolean = enabled

    /** Master on/off: hides the cursor and stops all injected taps/gestures/buttons. */
    fun setCursorEnabled(on: Boolean) {
        if (enabled == on) return
        enabled = on
        overlay?.visibleCursor = on
        clickDown = false
        endTouch()
        havePrev = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        publish(if (on) "Cursor on" else "Cursor off")
        main.post { enabledListener?.invoke(on) }
    }

    fun startScan() {
        if (!hasBlePermission()) {
            publish("Bluetooth permission missing. Open the app and tap “Grant Bluetooth permission”.")
            return
        }
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            publish("Turn Bluetooth on first.")
            return
        }
        ble?.disconnect()
        ble = JoyConBle(this, adapter, this).also { it.startScan() }
    }

    fun disconnect() {
        ble?.disconnect()
        ble = null
        publish("Disconnected.")
    }

    private fun hasBlePermission(): Boolean {
        fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return if (Build.VERSION.SDK_INT >= 31) {
            granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            granted(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    // ---- JoyConBle.Listener ---------------------------------------------

    override fun onStatus(text: String) = publish(text)

    override fun onDisconnected() {
        havePrev = false
        clickDown = false
        endTouch()
        prevButtons = 0
        overlay?.setState(VisualState.IDLE)
        publish("Joy-Con disconnected. Hold SYNC and tap Scan to reconnect.")
    }

    override fun onPacket(p: JoyConBle.Packet) {
        // Called on a Binder thread; do everything on main.
        main.post { handle(p) }
    }

    private fun publish(text: String) {
        lastStatus = text
        main.post { statusListener?.invoke(text) }
    }

    // ---- Input handling -------------------------------------------------

    private fun handle(p: JoyConBle.Packet) {
        val b = p.buttons

        // Run the user's button mapping. Hold-type actions are collected;
        // everything else fires once on the press edge.
        var wantClick = false
        var precision = false
        var scrollBtn = 0f
        for (i in Mapping.buttons.indices) {
            if (i >= actions.size) break
            val mask = Mapping.buttons[i].mask
            val pressed = b and mask != 0
            when (val a = actions[i]) {
                PadAction.NONE -> {}
                PadAction.CLICK -> if (pressed) wantClick = true
                PadAction.PRECISION -> if (pressed) precision = true
                PadAction.SCROLL_UP -> if (pressed) scrollBtn = 1f
                PadAction.SCROLL_DOWN -> if (pressed) scrollBtn = -1f
                else -> if (pressed && prevButtons and mask == 0) fire(a)
            }
        }
        prevButtons = b
        if (!enabled) return

        // Mouse movement: counters are int16 and wrap, so use wrapped deltas.
        // While lifted, X/Y freeze and distance jumps, so ignore and re-sync.
        val lifted = p.distance > LIFTED_DISTANCE
        if (lifted) {
            havePrev = false
        } else {
            if (havePrev) {
                val k = sens * (if (precision) PRECISION_FACTOR else 1f)
                val dx = (p.mouseX - prevMx).toShort().toInt()
                val dy = (p.mouseY - prevMy).toShort().toInt()
                curX = (curX + dx * k).coerceIn(0f, screenW - 1f)
                curY = (curY + dy * k).coerceIn(0f, screenH - 1f)
                overlay?.moveTo(curX, curY)
            }
            prevMx = p.mouseX
            prevMy = p.mouseY
            havePrev = true
        }

        // Click / drag.
        if (wantClick && !clickDown) {
            clickDown = true
            downX = curX
            downY = curY
            overlay?.ripple()
            beginTouch()          // finger down right now, no waiting for release
        } else if (!wantClick && clickDown) {
            clickDown = false
            endTouch()            // finger up
        }

        // Cursor shape follows what is happening.
        val dragging = clickDown && hypot(curX - downX, curY - downY) > 24f
        overlay?.setState(
            when {
                dragging -> VisualState.DRAG
                clickDown -> VisualState.PRESSED
                precision -> VisualState.PRECISION
                lifted -> VisualState.LIFTED
                else -> VisualState.IDLE
            }
        )

        // Scroll: a mapped scroll button wins over the stick.
        if (scrollBtn != 0f) scroll(0f, scrollBtn) else scroll(p.stickX, p.stickY)
    }

    /** One-shot actions (the press edge of a mapped button). */
    private fun fire(a: PadAction) {
        if (!enabled && a != PadAction.TOGGLE_CURSOR && a != PadAction.CYCLE_CURSOR) return
        if (touchActive && (a == PadAction.DOUBLE_CLICK || a == PadAction.LONG_PRESS)) return
        when (a) {
            PadAction.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            PadAction.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            PadAction.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            PadAction.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            PadAction.QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            PadAction.SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            }
            PadAction.TOGGLE_CURSOR -> setCursorEnabled(!enabled)
            PadAction.CYCLE_CURSOR -> cycleCursorTheme()
            PadAction.DOUBLE_CLICK -> {
                overlay?.ripple()
                val g = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(curX, curY) }, 0L, 40L))
                    .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(curX, curY) }, 140L, 40L))
                    .build()
                send(g)
            }
            PadAction.LONG_PRESS -> {
                overlay?.ripple()
                dispatch(Path().apply { moveTo(curX, curY) }, 700L)
            }
            else -> {}
        }
    }

    private fun cycleCursorTheme() {
        val list = Themes.cursors
        val cur = Themes.cursorTheme(this)
        val next = list[(list.indexOfFirst { it.id == cur.id } + 1) % list.size]
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(Themes.KEY_CURSOR_THEME, next.id).apply()
        overlay?.reloadStyle()
        publish("Cursor theme: ${next.label}")
    }

    // ---- Live touch -----------------------------------------------------
    // Android only lets an accessibility service inject whole gestures, so a held
    // finger is a chain of short "continued" strokes: down, then one segment after
    // another to wherever the cursor is now, and a final non-continued segment on
    // release. Press = down immediately, move = drag, release = up.

    private fun beginTouch() {
        if (touchActive) {
            if (touchFinalSent) touchRestart = true // previous touch is still lifting
            return
        }
        touchActive = true
        touchEnding = false
        touchFinalSent = false
        touchX = curX.coerceIn(0f, screenW - 1f)
        touchY = curY.coerceIn(0f, screenH - 1f)
        val stroke = GestureDescription.StrokeDescription(
            Path().apply { moveTo(touchX, touchY) }, 0L, TOUCH_SEG_MS, true,
        )
        touchStroke = stroke
        dispatchTouch(stroke)
    }

    private fun endTouch() {
        if (!touchActive) return
        touchRestart = false
        touchEnding = true
        if (!touchInFlight && !touchFinalSent) pumpTouch()
    }

    private fun pumpTouch() {
        val prev = touchStroke
        if (prev == null) { resetTouch(); return }
        val x = curX.coerceIn(0f, screenW - 1f)
        val y = curY.coerceIn(0f, screenH - 1f)
        val path = Path().apply {
            moveTo(touchX, touchY)
            if (x != touchX || y != touchY) lineTo(x, y)
        }
        val ending = touchEnding
        val next = try {
            prev.continueStroke(path, 0L, TOUCH_SEG_MS, !ending)
        } catch (e: Exception) {
            resetTouch()
            return
        }
        touchX = x
        touchY = y
        touchStroke = next
        touchFinalSent = ending
        dispatchTouch(next)
    }

    private fun dispatchTouch(stroke: GestureDescription.StrokeDescription) {
        touchInFlight = true
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    touchInFlight = false
                    if (touchFinalSent) resetTouch() else if (touchActive) pumpTouch()
                }
                override fun onCancelled(g: GestureDescription?) {
                    touchInFlight = false
                    resetTouch()
                }
            },
            null,
        )
        if (!ok) {
            touchInFlight = false
            resetTouch()
        }
    }

    private fun resetTouch() {
        touchActive = false
        touchInFlight = false
        touchEnding = false
        touchFinalSent = false
        touchStroke = null
        if (touchRestart) {
            touchRestart = false
            if (clickDown && enabled) beginTouch()
        }
    }

    private fun scroll(sx: Float, sy: Float) {
        val now = SystemClock.uptimeMillis()
        if (touchActive || gestureBusy || now - lastScrollAt < SCROLL_INTERVAL_MS) return
        val vertical = abs(sy) >= abs(sx)
        val mag = if (vertical) abs(sy) else abs(sx)
        if (mag < SCROLL_DEADZONE) return
        lastScrollAt = now

        // Stick up = content up = finger swipes down. Stick right = finger swipes left.
        val dist = SCROLL_PIXELS * mag
        var ex = curX
        var ey = curY
        if (vertical) ey = curY + sy * dist else ex = curX - sx * dist
        ex = ex.coerceIn(1f, screenW - 2f)
        ey = ey.coerceIn(1f, screenH - 2f)
        if (hypot(ex - curX, ey - curY) < 30f) return

        val path = Path().apply { moveTo(curX, curY); lineTo(ex, ey) }
        dispatch(path, 120L)
    }

    private fun dispatch(path: Path, durationMs: Long) {
        send(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1L)))
                .build()
        )
    }

    private fun send(gesture: GestureDescription) {
        gestureBusy = true
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { gestureBusy = false }
            override fun onCancelled(g: GestureDescription?) { gestureBusy = false }
        }, null)
        if (!ok) gestureBusy = false
    }

    // ---- Overlay --------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun updateScreenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            screenW = b.width()
            screenH = b.height()
        } else {
            val dm = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(dm)
            screenW = dm.widthPixels
            screenH = dm.heightPixels
        }
    }

    private fun addOverlay() {
        val view = CursorView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        // Draw from the very top-left of the screen, under the status bar and camera cutout.
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(view, lp)
        view.moveTo(curX, curY)
        overlay = view
    }

    /** Full-screen, touch-transparent view that draws the themed cursor at (x, y). */
    private class CursorView(context: Context) : View(context) {
        var visibleCursor = true
            set(v) { field = v; postInvalidateOnAnimation() }
        private var cx = 0f
        private var cy = 0f

        private val painter = CursorPainter(context.resources.displayMetrics.density)
        private var theme = Themes.cursorTheme(context)
        private var size = Themes.cursorSize(context)
        private var shapeFx = Themes.shapeFx(context)
        private var state = VisualState.IDLE
        private var rippleAt = 0L
        private val loc = IntArray(2)

        /** Re-reads the saved cursor theme, size and shape-effects setting. */
        fun reloadStyle() {
            theme = Themes.cursorTheme(context)
            size = Themes.cursorSize(context)
            shapeFx = Themes.shapeFx(context)
            postInvalidateOnAnimation()
        }

        fun setState(s: VisualState) {
            if (s != state) { state = s; postInvalidateOnAnimation() }
        }

        fun ripple() { rippleAt = SystemClock.uptimeMillis(); postInvalidateOnAnimation() }

        fun moveTo(x: Float, y: Float) { cx = x; cy = y; postInvalidateOnAnimation() }

        override fun onDraw(canvas: Canvas) {
            if (!visibleCursor) return
            var shape = theme.shape
            var scale = size
            var alpha = 1f
            if (shapeFx) {
                when (state) {
                    VisualState.PRESSED -> scale *= 0.8f          // squeezes while pressed
                    VisualState.DRAG -> shape = CursorShape.DOT   // turns into a grab dot while dragging
                    VisualState.PRECISION -> shape = CursorShape.CROSS
                    VisualState.LIFTED -> alpha = 0.55f           // fades while off the surface
                    VisualState.IDLE -> {}
                }
            }
            // cx/cy are screen coordinates (where touches land). The overlay window may
            // not start at screen (0, 0), so shift by wherever it really sits.
            getLocationOnScreen(loc)
            val x = cx - loc[0]
            val y = cy - loc[1]
            painter.draw(canvas, x, y, theme, scale, shape, alpha)

            val age = SystemClock.uptimeMillis() - rippleAt
            if (shapeFx && age < 350L) {
                painter.ripple(canvas, x, y, age / 350f, theme, size)
                postInvalidateOnAnimation()
            }
        }
    }
}
