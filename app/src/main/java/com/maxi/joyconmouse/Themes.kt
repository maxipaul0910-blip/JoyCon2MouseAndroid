package com.maxi.joyconmouse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.cos
import kotlin.math.sin

enum class CursorShape {
    ARROW, TRIANGLE, DOT, RING, CROSS, CIRCLE, SQUARE, DIAMOND, STAR, HEART, TARGET, BEAM, LASER
}

/** What the cursor is doing right now; drives the shape changes. */
enum class VisualState { IDLE, PRESSED, DRAG, PRECISION, LIFTED }

/** A cursor look: shape plus fill and outline colours. */
class CursorTheme(
    val id: String,
    val label: String,
    val shape: CursorShape,
    val fill: Int,
    val edge: Int,
)

/** Colours for the app's own screen. */
class AppTheme(
    val id: String,
    val label: String,
    val bg: Int,
    val surface: Int,
    val text: Int,
    val sub: Int,
    val accent: Int,
    val onAccent: Int,
    val lightBars: Boolean,
)

object Themes {
    const val KEY_APP_THEME = "app_theme"
    const val KEY_CURSOR_THEME = "cursor_theme"
    const val KEY_CURSOR_SIZE = "cursor_size"
    const val KEY_SHAPE_FX = "shape_fx"
    const val MIN_SIZE = 0.6f
    const val MAX_SIZE = 2.5f

    private fun c(hex: String) = Color.parseColor(hex)

    val cursors: List<CursorTheme> = listOf(
        // Minimal "phone as touchpad" look: a translucent Breeze-blue circle with a ring.
        CursorTheme("kde", "KDE Circle", CursorShape.CIRCLE, c("#663DAEE9"), c("#3DAEE9")),
        CursorTheme("classic", "Classic", CursorShape.ARROW, c("#FFFFFF"), c("#000000")),
        CursorTheme("dark", "Dark", CursorShape.ARROW, c("#111111"), c("#FFFFFF")),
        CursorTheme("neon", "Neon", CursorShape.ARROW, c("#00E5FF"), c("#0B1B3A")),
        CursorTheme("fire", "Fire", CursorShape.ARROW, c("#FF5A1F"), c("#FFFFFF")),
        CursorTheme("lime", "Lime", CursorShape.ARROW, c("#B6FF3B"), c("#1B2A00")),
        CursorTheme("pointer", "Pointer", CursorShape.TRIANGLE, c("#FF4081"), c("#FFFFFF")),
        CursorTheme("dot", "Dot", CursorShape.DOT, c("#FFFFFF"), c("#000000")),
        CursorTheme("ring", "Ring", CursorShape.RING, c("#FFEB3B"), c("#000000")),
        CursorTheme("cross", "Crosshair", CursorShape.CROSS, c("#00E676"), c("#000000")),
        CursorTheme("square", "Square", CursorShape.SQUARE, c("#40C4FF"), c("#002B3D")),
        CursorTheme("diamond", "Diamond", CursorShape.DIAMOND, c("#B388FF"), c("#1A0033")),
        CursorTheme("star", "Star", CursorShape.STAR, c("#FFD740"), c("#3E2723")),
        CursorTheme("heart", "Heart", CursorShape.HEART, c("#FF4D6D"), c("#FFFFFF")),
        CursorTheme("target", "Target", CursorShape.TARGET, c("#FF5252"), c("#FFFFFF")),
        CursorTheme("beam", "Text beam", CursorShape.BEAM, c("#FFFFFF"), c("#000000")),
        CursorTheme("laser", "Laser", CursorShape.LASER, c("#FF1744"), c("#FFFFFF")),
    )

    val apps: List<AppTheme> = listOf(
        AppTheme("light", "Light", c("#F4F5F7"), c("#FFFFFF"), c("#14161A"), c("#5F6672"), c("#3F51B5"), c("#FFFFFF"), true),
        AppTheme("dark", "Dark", c("#121316"), c("#1E2026"), c("#ECEEF2"), c("#9AA1AD"), c("#8AB4F8"), c("#0B1220"), false),
        AppTheme("amoled", "AMOLED", c("#000000"), c("#101010"), c("#FFFFFF"), c("#9A9A9A"), c("#00E5FF"), c("#00131A"), false),
        AppTheme("neonred", "Neon Red", c("#17090A"), c("#26110F"), c("#FFECE8"), c("#C99A93"), c("#FF3C28"), c("#FFFFFF"), false),
        AppTheme("neonblue", "Neon Blue", c("#07101C"), c("#0F1B2D"), c("#E8F3FF"), c("#93A9C4"), c("#00B7FF"), c("#00121F"), false),
        AppTheme("forest", "Forest", c("#0E1812"), c("#16251C"), c("#E6F2EA"), c("#8FA89A"), c("#4CD08A"), c("#06150D"), false),
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(CursorService.PREFS, Context.MODE_PRIVATE)

    fun cursorTheme(ctx: Context): CursorTheme {
        val id = prefs(ctx).getString(KEY_CURSOR_THEME, null)
        return cursors.firstOrNull { it.id == id } ?: cursors[0]
    }

    fun appTheme(ctx: Context): AppTheme {
        val id = prefs(ctx).getString(KEY_APP_THEME, null)
        return apps.firstOrNull { it.id == id } ?: apps[0]
    }

    fun cursorSize(ctx: Context): Float =
        prefs(ctx).getFloat(KEY_CURSOR_SIZE, 1f).coerceIn(MIN_SIZE, MAX_SIZE)

    /** Whether the cursor changes shape with press / drag / lift / precision. */
    fun shapeFx(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHAPE_FX, true)
}

/**
 * Draws a cursor theme. Arrow and pointer: the tip is the hotspot at (x, y).
 * Every other shape: the centre is the hotspot.
 */
class CursorPainter(private val density: Float) {

    private val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(0f, 24f); lineTo(6f, 19f); lineTo(10f, 28f)
        lineTo(14f, 26f); lineTo(10f, 17.5f); lineTo(18f, 17.5f); close()
    }
    private val pointer = Path().apply {
        moveTo(0f, 0f); lineTo(2f, 22f); lineTo(16f, 15f); close()
    }
    private val diamond = Path().apply {
        moveTo(0f, -10f); lineTo(9f, 0f); lineTo(0f, 10f); lineTo(-9f, 0f); close()
    }
    private val star = Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 11f else 4.6f
            val ang = Math.toRadians(-90.0 + i * 36.0)
            val px = (r * cos(ang)).toFloat()
            val py = (r * sin(ang)).toFloat()
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }
    private val heart = Path().apply {
        moveTo(0f, 9f)
        cubicTo(-14f, -1f, -8f, -11f, 0f, -4f)
        cubicTo(8f, -11f, 14f, -1f, 0f, 9f)
        close()
    }

    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val opaque = 0xFF000000.toInt()

    fun scaleFor(size: Float) = density * 1.2f * size

    private fun withAlpha(color: Int, f: Float): Int = Color.argb(
        (Color.alpha(color) * f).toInt().coerceIn(0, 255),
        Color.red(color), Color.green(color), Color.blue(color),
    )

    /** [shape] and [alpha] let the caller morph the theme (pressed, dragging, lifted...). */
    fun draw(
        canvas: Canvas,
        x: Float,
        y: Float,
        t: CursorTheme,
        size: Float,
        shape: CursorShape = t.shape,
        alpha: Float = 1f,
    ) {
        val s = scaleFor(size)
        val fill = withAlpha(t.fill, alpha)
        val edge = withAlpha(t.edge, alpha)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(s, s)
        when (shape) {
            CursorShape.ARROW -> solid(canvas, arrow, fill, edge)
            CursorShape.TRIANGLE -> solid(canvas, pointer, fill, edge)
            CursorShape.DIAMOND -> solid(canvas, diamond, fill, edge)
            CursorShape.STAR -> solid(canvas, star, fill, edge)
            CursorShape.HEART -> solid(canvas, heart, fill, edge)
            CursorShape.SQUARE -> {
                fillP.color = fill
                canvas.drawRoundRect(-7f, -7f, 7f, 7f, 2f, 2f, fillP)
                lineP.color = edge
                lineP.strokeWidth = 1.5f
                canvas.drawRoundRect(-7f, -7f, 7f, 7f, 2f, 2f, lineP)
            }
            CursorShape.DOT -> {
                fillP.color = fill
                canvas.drawCircle(0f, 0f, 6f, fillP)
                lineP.color = edge
                lineP.strokeWidth = 1.5f
                canvas.drawCircle(0f, 0f, 6f, lineP)
            }
            CursorShape.CIRCLE -> {
                fillP.color = fill
                canvas.drawCircle(0f, 0f, 11f, fillP)
                lineP.color = edge
                lineP.strokeWidth = 1.6f
                canvas.drawCircle(0f, 0f, 11f, lineP)
            }
            CursorShape.RING -> {
                ringAt(canvas, 10f, fill, edge)
                fillP.color = edge
                canvas.drawCircle(0f, 0f, 1.8f, fillP)
            }
            CursorShape.TARGET -> {
                ringAt(canvas, 11f, fill, edge)
                ringAt(canvas, 5.5f, fill, edge)
                fillP.color = fill
                canvas.drawCircle(0f, 0f, 1.6f, fillP)
            }
            CursorShape.CROSS -> {
                lineP.color = edge
                lineP.strokeWidth = 5f
                arms(canvas)
                lineP.color = fill
                lineP.strokeWidth = 2.4f
                arms(canvas)
            }
            CursorShape.BEAM -> {
                lineP.color = edge
                lineP.strokeWidth = 5f
                beam(canvas)
                lineP.color = fill
                lineP.strokeWidth = 2.4f
                beam(canvas)
            }
            CursorShape.LASER -> {
                fillP.color = withAlpha(t.fill, alpha * 0.18f)
                canvas.drawCircle(0f, 0f, 13f, fillP)
                fillP.color = withAlpha(t.fill, alpha * 0.38f)
                canvas.drawCircle(0f, 0f, 8.5f, fillP)
                fillP.color = fill
                canvas.drawCircle(0f, 0f, 4.8f, fillP)
                fillP.color = edge
                canvas.drawCircle(0f, 0f, 1.8f, fillP)
            }
        }
        canvas.restore()
    }

    /** Expanding ring shown for a moment when a click, double click or long press fires. */
    fun ripple(canvas: Canvas, x: Float, y: Float, frac: Float, t: CursorTheme, size: Float) {
        val s = scaleFor(size)
        val k = 1f - frac
        val radius = 6f + 24f * frac
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(s, s)
        lineP.strokeWidth = 4f
        lineP.color = withAlpha(t.edge, k * 0.9f)
        canvas.drawCircle(0f, 0f, radius, lineP)
        lineP.strokeWidth = 2f
        lineP.color = withAlpha(t.fill or opaque, k)
        canvas.drawCircle(0f, 0f, radius, lineP)
        canvas.restore()
    }

    private fun solid(canvas: Canvas, path: Path, fill: Int, edge: Int) {
        fillP.color = fill
        canvas.drawPath(path, fillP)
        lineP.color = edge
        lineP.strokeWidth = 1.5f
        canvas.drawPath(path, lineP)
    }

    private fun ringAt(canvas: Canvas, r: Float, fill: Int, edge: Int) {
        lineP.color = edge
        lineP.strokeWidth = 4.6f
        canvas.drawCircle(0f, 0f, r, lineP)
        lineP.color = fill
        lineP.strokeWidth = 2.2f
        canvas.drawCircle(0f, 0f, r, lineP)
    }

    private fun arms(canvas: Canvas) {
        canvas.drawLine(-14f, 0f, -4f, 0f, lineP)
        canvas.drawLine(4f, 0f, 14f, 0f, lineP)
        canvas.drawLine(0f, -14f, 0f, -4f, lineP)
        canvas.drawLine(0f, 4f, 0f, 14f, lineP)
    }

    private fun beam(canvas: Canvas) {
        canvas.drawLine(0f, -10f, 0f, 10f, lineP)
        canvas.drawLine(-3.5f, -10f, 3.5f, -10f, lineP)
        canvas.drawLine(-3.5f, 10f, 3.5f, 10f, lineP)
    }
}
