package com.maxi.joyconmouse

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var t: AppTheme
    private lateinit var status: TextView
    private lateinit var sensLabel: TextView
    private lateinit var sizeLabel: TextView
    private lateinit var cursorSwitch: Switch
    private lateinit var preview: CursorPreview
    private var updatingSwitch = false

    private val prefs get() = getSharedPreferences(CursorService.PREFS, MODE_PRIVATE)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, radiusDp: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun setSwitchSilently(on: Boolean) {
        updatingSwitch = true
        cursorSwitch.isChecked = on
        updatingSwitch = false
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    @Suppress("DEPRECATION")
    private fun applyBars() {
        window.setBackgroundDrawable(ColorDrawable(t.bg))
        window.statusBarColor = t.bg
        window.navigationBarColor = t.bg
        window.decorView.systemUiVisibility = if (t.lightBars) {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else 0
    }

    private fun styleSwitch(sw: Switch) {
        sw.setTextColor(t.text)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(t.accent, t.sub))
        sw.trackTintList = ColorStateList(
            states,
            intArrayOf((t.accent and 0xFFFFFF) or 0x66000000, (t.sub and 0xFFFFFF) or 0x44000000),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        t = Themes.appTheme(this)
        applyBars()

        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        val match = LinearLayout.LayoutParams.MATCH_PARENT

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }

        fun section(label: String) = TextView(this).apply {
            text = label.uppercase()
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(t.accent)
            setPadding(0, dp(24), 0, dp(8))
        }.also { root.addView(it) }

        fun button(label: String, onClick: () -> Unit) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(t.onAccent)
                background = round(t.accent)
                stateListAnimator = null
                setOnClickListener { onClick() }
            }
            root.addView(b, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })
        }

        fun tint(seek: SeekBar) {
            seek.progressTintList = ColorStateList.valueOf(t.accent)
            seek.thumbTintList = ColorStateList.valueOf(t.accent)
            seek.progressBackgroundTintList = ColorStateList.valueOf(t.sub)
        }

        // Row of selectable chips; the picked one is filled with the accent colour.
        fun chipRow(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
            var sel = selected
            val chips = ArrayList<TextView>()
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun restyle() {
                chips.forEachIndexed { i, chip ->
                    val on = i == sel
                    chip.background = round(if (on) t.accent else t.surface, 20)
                    chip.setTextColor(if (on) t.onAccent else t.text)
                }
            }
            labels.forEachIndexed { i, label ->
                val chip = TextView(this).apply {
                    text = label
                    textSize = 14f
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    setOnClickListener { sel = i; restyle(); onPick(i) }
                }
                chips.add(chip)
                row.addView(chip, LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(8) })
            }
            restyle()
            return HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }
        }

        // ---- Header + status ----------------------------------------------
        root.addView(TextView(this).apply {
            text = "JoyCon Mouse"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(t.text)
        })
        root.addView(TextView(this).apply {
            text = "Use a Joy-Con 2's optical sensor as a mouse cursor on Android."
            setTextColor(t.sub)
            setPadding(0, dp(4), 0, dp(16))
        })

        status = TextView(this).apply {
            text = CursorService.lastStatus
            textSize = 16f
            setTextColor(t.text)
            background = round(t.surface)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        root.addView(status)

        // ---- On / off switch ----------------------------------------------
        cursorSwitch = Switch(this).apply {
            text = "Cursor on"
            textSize = 18f
            styleSwitch(this)
            isChecked = CursorService.instance?.isCursorEnabled()
                ?: prefs.getBoolean(CursorService.KEY_ENABLED, true)
            setOnCheckedChangeListener { _, on ->
                if (updatingSwitch) return@setOnCheckedChangeListener
                val s = CursorService.instance
                if (s == null) {
                    toast("Enable the accessibility service first (step 2)")
                    setSwitchSilently(!on)
                } else {
                    s.setCursorEnabled(on)
                }
            }
        }
        root.addView(cursorSwitch, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14) })

        // ---- Setup buttons --------------------------------------------------
        button("1. Grant Bluetooth permission") { requestBlePermissions() }
        button("2. Enable the accessibility service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Find “JoyCon Mouse” and turn it on")
        }
        button("3. Scan for Joy-Con (hold SYNC first)") {
            val s = CursorService.instance
            if (s == null) toast("Enable the accessibility service first (step 2)") else s.startScan()
        }
        button("Disconnect") { CursorService.instance?.disconnect() }

        // ---- Cursor theme ---------------------------------------------------
        section("Cursor theme")
        preview = CursorPreview(this)
        val curIdx = Themes.cursors.indexOfFirst { it.id == Themes.cursorTheme(this).id }.coerceAtLeast(0)
        root.addView(
            chipRow(Themes.cursors.map { it.label }, curIdx) { i ->
                prefs.edit().putString(Themes.KEY_CURSOR_THEME, Themes.cursors[i].id).apply()
                preview.theme = Themes.cursors[i]
                preview.invalidate()
                CursorService.instance?.reloadPrefs()
            }
        )
        root.addView(preview, LinearLayout.LayoutParams(match, dp(96)).apply { topMargin = dp(12) })

        sizeLabel = TextView(this).apply {
            setTextColor(t.text)
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(sizeLabel)
        val sizeRange = Themes.MAX_SIZE - Themes.MIN_SIZE
        val sizeBar = SeekBar(this).apply {
            max = 100
            progress = (((Themes.cursorSize(this@MainActivity) - Themes.MIN_SIZE) / sizeRange) * 100f).toInt()
            tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = Themes.MIN_SIZE + sizeRange * p / 100f
                    sizeLabel.text = "Cursor size: %.1fx".format(v)
                    if (fromUser) {
                        prefs.edit().putFloat(Themes.KEY_CURSOR_SIZE, v).apply()
                        preview.size = v
                        preview.invalidate()
                        CursorService.instance?.reloadPrefs()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        sizeLabel.text = "Cursor size: %.1fx".format(Themes.MIN_SIZE + sizeRange * sizeBar.progress / 100f)
        root.addView(sizeBar)

        val fxSwitch = Switch(this).apply {
            text = "Cursor changes shape with state"
            textSize = 15f
            styleSwitch(this)
            isChecked = Themes.shapeFx(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(Themes.KEY_SHAPE_FX, on).apply()
                CursorService.instance?.reloadPrefs()
            }
        }
        root.addView(fxSwitch, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14) })
        root.addView(TextView(this).apply {
            setTextColor(t.sub)
            textSize = 13f
            text = "Squeezes while pressed, turns into a dot while dragging, becomes a crosshair in precision mode, fades when the Joy-Con is lifted, and ripples on click."
            setPadding(0, dp(2), 0, 0)
        })

        // ---- App theme ------------------------------------------------------
        section("App theme")
        val appIdx = Themes.apps.indexOfFirst { it.id == t.id }.coerceAtLeast(0)
        root.addView(
            chipRow(Themes.apps.map { it.label }, appIdx) { i ->
                prefs.edit().putString(Themes.KEY_APP_THEME, Themes.apps[i].id).apply()
                recreate()
            }
        )

        // ---- Button mapping -------------------------------------------------
        section("Button mapping")
        root.addView(TextView(this).apply {
            setTextColor(t.sub)
            textSize = 13f
            text = "Tap a button to choose what it does. Rail buttons (SL / SR) are the ones on the side of the Joy-Con."
            setPadding(0, 0, 0, dp(8))
        })
        val allActions = PadAction.values()
        Mapping.buttons.forEach { btn ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val name = TextView(this).apply {
                text = btn.label
                textSize = 15f
                setTextColor(t.text)
            }
            val value = TextView(this).apply {
                textSize = 14f
                setTextColor(t.accent)
                background = round(t.surface, 10)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            fun refresh() { value.text = Mapping.get(this@MainActivity, btn).label }
            refresh()
            value.setOnClickListener {
                val current = Mapping.get(this@MainActivity, btn).ordinal
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(btn.label)
                    .setSingleChoiceItems(allActions.map { it.label }.toTypedArray(), current) { d, which ->
                        Mapping.set(this@MainActivity, btn, allActions[which])
                        refresh()
                        CursorService.instance?.reloadPrefs()
                        d.dismiss()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            row.addView(name, LinearLayout.LayoutParams(0, wrap, 1f))
            row.addView(value, LinearLayout.LayoutParams(wrap, wrap))
            root.addView(row)
        }
        button("Reset mapping to defaults") {
            Mapping.reset(this)
            CursorService.instance?.reloadPrefs()
            recreate()
        }

        // ---- Sensitivity ----------------------------------------------------
        section("Sensitivity")
        sensLabel = TextView(this).apply { setTextColor(t.text) }
        root.addView(sensLabel)
        val sensBar = SeekBar(this).apply {
            max = 140 // 0.10 .. 1.50 px per sensor count
            val saved = prefs.getFloat(CursorService.KEY_SENS, CursorService.DEFAULT_SENS)
            progress = ((saved - 0.10f) * 100f).toInt().coerceIn(0, 140)
            tint(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = 0.10f + p / 100f
                    sensLabel.text = "%.2f px per sensor count".format(v)
                    if (fromUser) {
                        prefs.edit().putFloat(CursorService.KEY_SENS, v).apply()
                        CursorService.instance?.reloadPrefs()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        sensLabel.text = "%.2f px per sensor count".format(0.10f + sensBar.progress / 100f)
        root.addView(sensBar)

        // ---- Help -----------------------------------------------------------
        section("Controls")
        root.addView(TextView(this).apply {
            setTextColor(t.sub)
            text = """
                • Slide the Joy-Con on its rail on a flat surface to move the cursor (lift it to reposition)
                • Stick: scroll
                • Everything else is set in Button mapping above. Defaults: R / L click, ZR / ZL back, Home home, C cursor on/off.
                • Click: tap, hold for long-press, hold and move to drag/swipe (fires on release)

                Press SYNC on the Joy-Con every time you connect (Android can't reconnect it from a button press).
            """.trimIndent()
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(t.bg)
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        status.text = CursorService.lastStatus
        CursorService.statusListener = { text -> runOnUiThread { status.text = text } }
        CursorService.instance?.let { setSwitchSilently(it.isCursorEnabled()) }
        // Keeps the switch in sync when the Joy-Con's C button toggles the cursor.
        CursorService.enabledListener = { on -> runOnUiThread { setSwitchSilently(on) } }
        // A mapped "next cursor theme" button may have changed the theme meanwhile.
        preview.theme = Themes.cursorTheme(this)
        preview.invalidate()
    }

    override fun onPause() {
        CursorService.statusListener = null
        CursorService.enabledListener = null
        super.onPause()
    }

    private fun requestBlePermissions() {
        val perms = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        requestPermissions(perms, 1)
    }

    /** Shows the selected cursor on a light and a dark patch, so you see both. */
    private class CursorPreview(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val painter = CursorPainter(density)
        private val bgP = Paint()
        private val clip = Path()
        var theme: CursorTheme = Themes.cursorTheme(context)
        var size: Float = Themes.cursorSize(context)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            clip.reset()
            clip.addRoundRect(RectF(0f, 0f, w, h), 12f * density, 12f * density, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            bgP.color = 0xFFF2F2F2.toInt()
            canvas.drawRect(0f, 0f, w / 2f, h, bgP)
            bgP.color = 0xFF1A1A1A.toInt()
            canvas.drawRect(w / 2f, 0f, w, h, bgP)
            canvas.restore()

            // Arrow and pointer hotspots are their tip, so nudge them to look centred.
            val s = painter.scaleFor(size)
            val tip = theme.shape == CursorShape.ARROW || theme.shape == CursorShape.TRIANGLE
            val ox = if (tip) -8f * s else 0f
            val oy = if (tip) -12f * s else 0f
            painter.draw(canvas, w * 0.25f + ox, h / 2f + oy, theme, size)
            painter.draw(canvas, w * 0.75f + ox, h / 2f + oy, theme, size)
        }
    }
}
