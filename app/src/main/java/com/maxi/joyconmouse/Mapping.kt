package com.maxi.joyconmouse

import android.content.Context

/** Everything a Joy-Con button can be told to do. */
enum class PadAction(val id: String, val label: String) {
    NONE("none", "Nothing"),
    CLICK("click", "Click / drag (hold)"),
    DOUBLE_CLICK("double", "Double click"),
    LONG_PRESS("long", "Long press"),
    BACK("back", "Back"),
    HOME("home", "Home"),
    RECENTS("recents", "Recent apps"),
    NOTIFICATIONS("notifications", "Notifications"),
    QUICK_SETTINGS("quick", "Quick settings"),
    SCREENSHOT("screenshot", "Screenshot"),
    SCROLL_UP("scroll_up", "Scroll up (hold)"),
    SCROLL_DOWN("scroll_down", "Scroll down (hold)"),
    PRECISION("precision", "Precision mode (hold)"),
    TOGGLE_CURSOR("toggle", "Cursor on/off"),
    CYCLE_CURSOR("cycle", "Next cursor theme");

    companion object {
        fun fromId(id: String?): PadAction? = values().firstOrNull { it.id == id }
    }
}

/** A physical button: its bit in the report's button word and its default action. */
class JoyButton(val id: String, val label: String, val mask: Int, val default: PadAction)

object Mapping {
    private val ZL_MASK = 0x80000000.toInt()

    // Bit layout of the uint32 at report offset 0x03 (community reverse-engineering).
    val buttons: List<JoyButton> = listOf(
        JoyButton("A", "A", 0x00000800, PadAction.NONE),
        JoyButton("B", "B", 0x00000400, PadAction.NONE),
        JoyButton("X", "X", 0x00000200, PadAction.NONE),
        JoyButton("Y", "Y", 0x00000100, PadAction.NONE),
        JoyButton("R", "R (shoulder)", 0x00004000, PadAction.CLICK),
        JoyButton("ZR", "ZR (trigger)", 0x00008000, PadAction.BACK),
        JoyButton("L", "L (shoulder)", 0x40000000, PadAction.CLICK),
        JoyButton("ZL", "ZL (trigger)", ZL_MASK, PadAction.BACK),
        JoyButton("PLUS", "+", 0x00020000, PadAction.NONE),
        JoyButton("MINUS", "−", 0x00010000, PadAction.NONE),
        JoyButton("HOME", "Home", 0x00100000, PadAction.HOME),
        JoyButton("CAPTURE", "Capture", 0x00200000, PadAction.NONE),
        JoyButton("C", "C (chat)", 0x00400000, PadAction.TOGGLE_CURSOR),
        JoyButton("RS", "Right stick click", 0x00040000, PadAction.NONE),
        JoyButton("LS", "Left stick click", 0x00080000, PadAction.NONE),
        JoyButton("SL_R", "SL (right Joy-Con rail)", 0x00002000, PadAction.NONE),
        JoyButton("SR_R", "SR (right Joy-Con rail)", 0x00001000, PadAction.NONE),
        JoyButton("SL_L", "SL (left Joy-Con rail)", 0x20000000, PadAction.NONE),
        JoyButton("SR_L", "SR (left Joy-Con rail)", 0x10000000, PadAction.NONE),
        JoyButton("UP", "D-pad up (left Joy-Con)", 0x02000000, PadAction.NONE),
        JoyButton("DOWN", "D-pad down (left Joy-Con)", 0x01000000, PadAction.NONE),
        JoyButton("LEFT", "D-pad left (left Joy-Con)", 0x08000000, PadAction.NONE),
        JoyButton("RIGHT", "D-pad right (left Joy-Con)", 0x04000000, PadAction.NONE),
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(CursorService.PREFS, Context.MODE_PRIVATE)
    private fun key(b: JoyButton) = "map_" + b.id

    fun get(ctx: Context, b: JoyButton): PadAction =
        PadAction.fromId(prefs(ctx).getString(key(b), null)) ?: b.default

    fun set(ctx: Context, b: JoyButton, a: PadAction) {
        prefs(ctx).edit().putString(key(b), a.id).apply()
    }

    /** Actions in the same order as [buttons]. */
    fun load(ctx: Context): Array<PadAction> {
        val p = prefs(ctx)
        return Array(buttons.size) { i ->
            PadAction.fromId(p.getString(key(buttons[i]), null)) ?: buttons[i].default
        }
    }

    fun reset(ctx: Context) {
        val e = prefs(ctx).edit()
        buttons.forEach { e.remove(key(it)) }
        e.apply()
    }
}
