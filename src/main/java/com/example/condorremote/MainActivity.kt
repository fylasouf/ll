package com.example.condorremote

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class MainActivity : Activity() {

    private var ir: ConsumerIrManager? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private var sc = 1f // screen scale factor

    private var mode = MODE_IDLE
    private var repeater: Runnable? = null
    private var lastToastAt = 0L

    private var scanTitle: TextView? = null
    private var scanIcon: RemoteKey? = null
    private var panel: View? = null
    private var panelText: TextView? = null
    private var panelBar: ProgressBar? = null
    private var primaryBtn: Button? = null
    private var secondaryBtn: Button? = null

    // search state
    private var addrList = intArrayOf(0)
    private var addrIdx = 0
    private var cmdCur = 0
    private var skip: Set<Int> = emptySet()
    private val history = ArrayList<Pair<Int, Int>>()
    private var candidates: List<Pair<Int, Int>> = emptyList()
    private var confirmIdx = 0

    private companion object {
        const val MODE_IDLE = 0
        const val MODE_SCANNING = 1
        const val MODE_CONFIRM = 2
        const val SCAN_DELAY = 130L     // ms between two codes while scanning
        const val CONFIRM_DELAY = 1300L // ms between two codes while confirming
        // Addresses tried automatically (the saved one goes first).
        val COMMON_ADDRESSES = intArrayOf(
            0x00, 0x04, 0x01, 0x02, 0x08, 0x10, 0x20, 0x40,
            0x80, 0x18, 0x14, 0x07, 0x0C, 0x1C, 0x30, 0x50
        )
        val SWATCHES = listOf(
            "#000000", "#0A0F25", "#101634", "#1E2233", "#FFFFFF", "#F2F2F2", "#2979FF", "#3D5AFE",
            "#7C4DFF", "#E91E63", "#FF4A3F", "#FF9800", "#FFC928", "#2FE35B", "#00BFA5", "#00B8D4"
        )
    }

    private lateinit var pal: Palette
    private val colorGreen = Color.parseColor("#2FE35B")
    private val colorRed = Color.parseColor("#FF4A3F")
    private val colorBgTop: Int get() = pal.bg
    private val colorBgBottom: Int get() = pal.bg2
    private val colorCard: Int get() = withAlpha(pal.card, pal.alpha)
    private val colorBlue: Int get() = pal.accent
    private val colorKeyTop: Int get() = withAlpha(lighten(pal.key, 0.12f), pal.alpha)
    private val colorKeyBottom: Int get() = withAlpha(darken(pal.key, 0.28f), pal.alpha)
    private val colorSoft: Int get() = mix(pal.icon, pal.bg, 0.30f)
    private val keyStroke: Int get() = withAlpha(lighten(pal.key, 0.25f), pal.alpha)

    // Placeholder NEC codes. Find the real ones with the scan card and save them to keys.
    private val defaults = linkedMapOf(
        "Power" to 0x12, "Home" to 0x14, "Mute" to 0x10,
        "Vol +" to 0x1A, "Vol -" to 0x1E, "Ch +" to 0x1B, "Ch -" to 0x1F,
        "Up" to 0x40, "Down" to 0x41, "Left" to 0x42, "Right" to 0x43, "OK" to 0x44,
        "Menu" to 0x13, "Back" to 0x45, "Exit" to 0x46,
        "Red" to 0x50, "Green" to 0x51, "Yellow" to 0x52, "Blue" to 0x53
    )
    private val names = defaults.keys.toList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()

        prefs = getSharedPreferences("ir_prefs", Context.MODE_PRIVATE)
        pal = loadPalette()
        applySystemBars()
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        val dm = resources.displayMetrics
        sc = (dm.widthPixels / dm.density / 360f).coerceIn(0.85f, 1.2f)

        setContentView(buildScreen())
    }

    override fun onPause() {
        cancelSearch()
        pressEnd()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ================= Screen =================

    private fun buildScreen(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            clipChildren = false
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(18), 0, sdp(18), 0)
            clipChildren = false
            clipToPadding = false
        }
        content.addView(buildHeader())
        content.addView(buildStatusCard())
        content.addView(gap(14))
        content.addView(buildTopRow())
        content.addView(gap(12))
        content.addView(buildMiddleRow())
        content.addView(gap(14))
        content.addView(buildMenuRow())
        content.addView(gap(14))
        content.addView(buildColorRow())
        content.addView(gap(12))
        content.addView(buildScanCard())
        content.addView(buildSearchPanel())
        content.addView(buildInfoCard())
        page.addView(content)
        page.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        page.addView(FooterView(this, pal), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, sdp(76)
        ).apply { topMargin = sdp(8) })

        return ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(colorBgTop, colorBgBottom)
            )
            isFillViewport = true
            addView(page)
        }
    }

    private fun buildHeader(): View {
        val f = FrameLayout(this).apply { clipChildren = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(TextView(this).apply {
            text = "Condor"
            textSize = 46f
            setTextColor(pal.icon)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.03f
        })
        col.addView(TextView(this).apply {
            text = "Bienvenue chez vous"
            textSize = 14f
            setTextColor(pal.icon)
            setTypeface(null, Typeface.ITALIC)
            gravity = Gravity.CENTER
        })
        f.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = sdp(8) })
        val dots = RemoteKey(this, "dots", pal.icon)
        dots.setOnClickListener { showMenu(it) }
        f.addView(dots, FrameLayout.LayoutParams(
            sdp(44), sdp(44), Gravity.END or Gravity.TOP
        ).apply { topMargin = sdp(22) })
        return f
    }

    private fun buildStatusCard(): View {
        val ok = ir?.hasIrEmitter() == true
        val accent = if (ok) colorGreen else colorRed
        val card = cardBox(colorCard, colorBlue, 18).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = RemoteKey(this, if (ok) "check" else "cross", Color.parseColor("#0B0F26"), 0f, 1f, 3.4f)
        badge.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
        card.addView(badge, LinearLayout.LayoutParams(sdp(54), sdp(54)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sdp(14), 0, sdp(8), 0)
        }
        texts.addView(label(
            if (ok) "مرسل الأشعة تحت الحمراء متوفر" else "مرسل الأشعة تحت الحمراء غير متوفر",
            17f, accent, true
        ))
        texts.addView(label(
            if (ok) "IR Blaster : Found" else "IR Blaster : Not found",
            14f, colorSoft, false
        ))
        card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(RemoteKey(this, "signal", pal.accent, 0f, 1.9f, 2.6f),
            LinearLayout.LayoutParams(sdp(46), sdp(46)))
        return card
    }

    private fun buildTopRow(): View {
        val row = hRow()
        val power = RemoteKey(this, "power", pal.icon, 0f, 1.25f, 3.2f).apply {
            background = keyBg(withAlpha(lighten(pal.power, 0.12f), pal.alpha), withAlpha(darken(pal.power, 0.25f), pal.alpha), true, 0, withAlpha(lighten(pal.power, 0.35f), pal.alpha))
            elevation = dp(6).toFloat()
        }
        attachPress(power, "Power", false)
        val home = RemoteKey(this, "home", pal.icon, 0f, 1.6f).apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 30)
            elevation = dp(6).toFloat()
        }
        attachPress(home, "Home", false)
        val mute = RemoteKey(this, "mute", pal.icon, 0f, 1.2f, 3f).apply {
            background = keyBg(colorKeyTop, colorKeyBottom, true)
            elevation = dp(6).toFloat()
        }
        attachPress(mute, "Mute", false)
        row.addView(power, LinearLayout.LayoutParams(sdp(64), sdp(64)))
        row.addView(spacer())
        row.addView(home, LinearLayout.LayoutParams(sdp(100), sdp(44)))
        row.addView(spacer())
        row.addView(mute, LinearLayout.LayoutParams(sdp(64), sdp(64)))
        return row
    }

    private fun buildMiddleRow(): View {
        val row = hRow()
        val vol = RockerView(this, "VOL", pal).apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 32)
            elevation = dp(6).toFloat()
            onDown = { plus -> pressStart(if (plus) "Vol +" else "Vol -", true) }
            onUp = { pressEnd() }
        }
        val ch = RockerView(this, "CH", pal).apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 32)
            elevation = dp(6).toFloat()
            onDown = { plus -> pressStart(if (plus) "Ch +" else "Ch -", true) }
            onUp = { pressEnd() }
        }
        val pad = DPadView(this, pal).apply {
            onDown = { zone -> pressStart(zone, zone != "OK") }
            onUp = { pressEnd() }
        }
        row.addView(vol, LinearLayout.LayoutParams(sdp(62), sdp(156)))
        row.addView(spacer())
        row.addView(pad, LinearLayout.LayoutParams(sdp(160), sdp(160)))
        row.addView(spacer())
        row.addView(ch, LinearLayout.LayoutParams(sdp(62), sdp(156)))
        return row
    }

    private fun buildMenuRow(): View {
        val row = hRow()
        val items = listOf(
            Triple("t:MENU", "Menu", 17f),
            Triple("backtext", "Back", 16f),
            Triple("t:EXIT", "Exit", 17f)
        )
        items.forEachIndexed { i, (kind, name, size) ->
            val k = RemoteKey(this, kind, pal.icon, size).apply {
                background = keyBg(colorKeyTop, colorKeyBottom, false, 30)
                elevation = dp(5).toFloat()
            }
            attachPress(k, name, false)
            if (i > 0) row.addView(spacer())
            row.addView(k, LinearLayout.LayoutParams(sdp(96), sdp(42)))
        }
        return row
    }

    private fun buildColorRow(): View {
        val row = hRow()
        val colors = listOf(
            Triple("Red", "#FF4A3F", "#C4160C"),
            Triple("Green", "#4CD34F", "#1B8E2B"),
            Triple("Yellow", "#FFC928", "#E59A00"),
            Triple("Blue", "#3A78FF", "#1736C9")
        )
        colors.forEachIndexed { i, (name, top, bottom) ->
            val v = View(this).apply {
                background = keyBg(withAlpha(Color.parseColor(top), pal.alpha), withAlpha(Color.parseColor(bottom), pal.alpha), false, 15, withAlpha(Color.parseColor(bottom), pal.alpha))
                elevation = dp(5).toFloat()
            }
            attachPress(v, name, false)
            if (i > 0) row.addView(spacer())
            row.addView(v, LinearLayout.LayoutParams(sdp(68), sdp(30)))
        }
        return row
    }

    private fun buildScanCard(): View {
        val card = cardBox(colorCard, colorBlue, 18).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { toggleSearch() }
        }
        card.addView(RemoteKey(this, "search", pal.icon, 0f, 1.3f, 3f),
            LinearLayout.LayoutParams(sdp(40), sdp(40)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(sdp(8), 0, sdp(8), 0)
        }
        val title = label("بدء البحث عن الأكواد", 20f, lighten(pal.accent, 0.25f), true).apply {
            gravity = Gravity.CENTER
        }
        scanTitle = title
        texts.addView(title)
        texts.addView(label(
            "وجّه الهاتف نحو التلفاز وسيبحث تلقائياً عن العنوان والكود.\nاضغط «استجاب التلفاز» لحظة تتفاعل الشاشة",
            13f, colorSoft, false
        ).apply { gravity = Gravity.CENTER })
        card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val play = RemoteKey(this, "play", pal.icon, 0f, 1.3f).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(lighten(pal.accent, 0.12f), darken(pal.accent, 0.25f))
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(4).toFloat()
        }
        scanIcon = play
        card.addView(play, LinearLayout.LayoutParams(sdp(58), sdp(58)))
        return card
    }

    private fun buildSearchPanel(): View {
        val card = cardBox(colorCard, withAlpha(pal.accent, 120), 18).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val text = label("", 15f, pal.icon, true).apply { gravity = Gravity.CENTER }
        panelText = text
        card.addView(text)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 256
            progressTintList = ColorStateList.valueOf(colorBlue)
        }
        panelBar = bar
        card.addView(bar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, sdp(10), 0, sdp(10)) })
        val primary = colorBtn("استجاب التلفاز!", "#3BD35A", "#1E9B3B") {
            if (mode == MODE_SCANNING) onResponded() else if (mode == MODE_CONFIRM) onConfirmed()
        }
        primaryBtn = primary
        card.addView(primary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sdp(52)))
        val secondary = darkBtn("إيقاف") {
            if (mode == MODE_SCANNING) cancelSearch() else if (mode == MODE_CONFIRM) resumeScan()
        }
        secondaryBtn = secondary
        card.addView(secondary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sdp(46))
            .apply { topMargin = sdp(8) })
        panel = card
        return card
    }

    private fun buildInfoCard(): View {
        val card = cardBox(colorCard, withAlpha(pal.accent, 80), 18).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { askAddress() }
        }
        card.addView(RemoteKey(this, "info", mix(pal.icon, pal.bg, 0.45f), 0f, 1.2f).apply { holeColor = pal.card },
            LinearLayout.LayoutParams(sdp(40), sdp(40)))
        card.addView(label(
            "إذا لم يستجب التلفاز، جرّب تغيير حقل Address\nأو قد يستخدم بروتوكولاً غير NEC",
            13.5f, colorSoft, false
        ).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    // ================= Menu & dialogs =================

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "العنوان (Address)")
        pm.menu.add(0, 2, 1, "تعديل الأكواد")
        pm.menu.add(0, 3, 2, "المظهر والألوان")
        pm.menu.add(0, 4, 3, "إعادة ضبط الأكواد")
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> askAddress()
                2 -> showCodesList()
                3 -> showThemeDialog()
                4 -> resetDialog()
            }
            true
        }
        pm.show()
    }

    private fun hexInput(initial: String): EditText = EditText(this).apply {
        setText(initial)
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        filters = arrayOf(InputFilter.LengthFilter(2))
        selectAll()
    }

    private fun wrapInput(input: EditText): View = FrameLayout(this).apply {
        setPadding(dp(24), dp(8), dp(24), 0)
        addView(input)
    }

    private fun askAddress() {
        val saved = currentAddress()
        val locked = prefs.getBoolean("addr_locked", false)
        val values = ArrayList<Int>()
        for (a in COMMON_ADDRESSES) values.add(a)
        if (!values.contains(saved)) values.add(0, saved)
        val items = ArrayList<String>()
        items.add("تلقائي — البحث في كل العناوين")
        for (a in values) items.add("0x%02X".format(a))
        val checked = if (!locked) 0 else values.indexOf(saved) + 1
        AlertDialog.Builder(this)
            .setTitle("العنوان Address")
            .setSingleChoiceItems(items.toTypedArray(), checked) { dialog, which ->
                if (which == 0) {
                    prefs.edit().putBoolean("addr_locked", false).apply()
                    toast("سيبحث التطبيق في كل العناوين")
                } else {
                    val a = values[which - 1]
                    prefs.edit()
                        .putString("address", "%02X".format(a))
                        .putBoolean("addr_locked", true)
                        .apply()
                    toast("العنوان 0x%02X".format(a))
                }
                dialog.dismiss()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ================= Theme =================

    private fun loadPalette(): Palette {
        val d = Presets.dark()
        return Palette(
            bg = prefs.getInt("t_bg", d.bg),
            bg2 = prefs.getInt("t_bg2", d.bg2),
            key = prefs.getInt("t_key", d.key),
            power = prefs.getInt("t_power", d.power),
            icon = prefs.getInt("t_icon", d.icon),
            accent = prefs.getInt("t_accent", d.accent),
            card = prefs.getInt("t_card", d.card),
            alpha = prefs.getInt("t_alpha", d.alpha)
        )
    }

    private fun storePalette(p: Palette) {
        prefs.edit()
            .putInt("t_bg", p.bg).putInt("t_bg2", p.bg2).putInt("t_key", p.key)
            .putInt("t_power", p.power).putInt("t_icon", p.icon).putInt("t_accent", p.accent)
            .putInt("t_card", p.card).putInt("t_alpha", p.alpha)
            .apply()
    }

    private fun applySystemBars() {
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg2
        if (Build.VERSION.SDK_INT >= 23) {
            val light = luminance(pal.bg) > 0.6f
            var flags = window.decorView.systemUiVisibility
            flags = if (light) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            if (Build.VERSION.SDK_INT >= 26) {
                flags = if (light) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            window.decorView.systemUiVisibility = flags
        }
    }

    private fun applyTheme(p: Palette) {
        pal = p
        storePalette(p)
        cancelSearch()
        applySystemBars()
        setContentView(buildScreen())
    }

    private fun chip(caption: String, onClick: () -> Unit): Button = Button(this).apply {
        text = caption
        setTextColor(Color.WHITE)
        textSize = 13f
        transformationMethod = null
        stateListAnimator = null
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#2E3246"))
            cornerRadius = dp(20).toFloat()
        }
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { onClick() }
    }

    private fun showThemeDialog() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val rad = dp(24).toFloat()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#20232F"))
                cornerRadii = floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f)
            }
        }
        box.addView(label("المظهر والألوان", 18f, Color.WHITE, true))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        list.addView(label("ألوان جاهزة", 13f, Color.parseColor("#9EA3B8"), false)
            .apply { setPadding(0, dp(10), 0, dp(6)) })
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((pname, preset) in Presets.all()) {
            presetRow.addView(chip(pname) {
                dlg.dismiss()
                applyTheme(preset)
                showThemeDialog()
            }, LinearLayout.LayoutParams(wrap, dp(40)).apply { setMargins(0, 0, dp(8), 0) })
        }
        list.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(presetRow)
        })

        val rows = listOf<Triple<String, (Palette) -> Int, (Palette, Int) -> Palette>>(
            Triple("الخلفية (أعلى)", { p -> p.bg }, { p, c -> p.copy(bg = c) }),
            Triple("الخلفية (أسفل)", { p -> p.bg2 }, { p, c -> p.copy(bg2 = c) }),
            Triple("لون الأزرار", { p -> p.key }, { p, c -> p.copy(key = c) }),
            Triple("زر الطاقة", { p -> p.power }, { p, c -> p.copy(power = c) }),
            Triple("الأيقونات والنص", { p -> p.icon }, { p, c -> p.copy(icon = c) }),
            Triple("اللون المميز (الإطارات)", { p -> p.accent }, { p, c -> p.copy(accent = c) }),
            Triple("لون البطاقات", { p -> p.card }, { p, c -> p.copy(card = c) })
        )
        for ((rtitle, read, write) in rows) {
            val row = hRow().apply { setPadding(0, dp(10), 0, dp(10)) }
            row.addView(label(rtitle, 15f, Color.WHITE, false), LinearLayout.LayoutParams(0, wrap, 1f))
            val sw = View(this)
            fun paint() {
                sw.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(read(pal))
                    setStroke(dp(2), Color.WHITE)
                }
            }
            paint()
            row.addView(sw, LinearLayout.LayoutParams(dp(34), dp(34)))
            row.setOnClickListener {
                pickColor(rtitle, read(pal)) { c ->
                    applyTheme(write(pal, c))
                    paint()
                }
            }
            list.addView(row)
        }

        val pct = pal.alpha * 100 / 255
        val opLabel = label("ظهور الأزرار والبطاقات: $pct%", 15f, Color.WHITE, false)
            .apply { setPadding(0, dp(12), 0, 0) }
        list.addView(opLabel)
        val seek = SeekBar(this).apply {
            max = 80
            progress = (pct - 20).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    opLabel.text = "ظهور الأزرار والبطاقات: ${p + 20}%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val v = (s?.progress ?: 80) + 20
                    applyTheme(pal.copy(alpha = v * 255 / 100))
                }
            })
        }
        list.addView(seek)
        list.addView(label("اسحب لليسار لزيادة الشفافية", 12f, Color.parseColor("#9EA3B8"), false))

        box.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(match, (resources.displayMetrics.heightPixels * 0.42f).toInt()))

        val bottom = hRow().apply { setPadding(0, dp(10), 0, 0) }
        bottom.addView(chip("إعادة المظهر الافتراضي") {
            dlg.dismiss()
            applyTheme(Presets.dark())
            showThemeDialog()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(0, 0, dp(8), 0) })
        bottom.addView(chip("تم") { dlg.dismiss() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        box.addView(bottom)

        dlg.setContentView(box)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(match, wrap)
            setDimAmount(0f)
        }
        dlg.show()
    }

    private fun pickColor(title: String, initial: Int, onPicked: (Int) -> Unit) {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        var cur = initial or 0xFF000000.toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val preview = View(this)
        fun showPreview() {
            preview.background = GradientDrawable().apply {
                setColor(cur)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.GRAY)
            }
        }
        showPreview()
        box.addView(preview, LinearLayout.LayoutParams(match, dp(48)))

        val bars = arrayOfNulls<SeekBar>(3)
        val letters = arrayOf("R", "G", "B")
        val start = intArrayOf(Color.red(cur), Color.green(cur), Color.blue(cur))
        for (i in 0..2) {
            val row = hRow()
            row.addView(TextView(this).apply { text = letters[i]; textSize = 14f },
                LinearLayout.LayoutParams(dp(24), wrap))
            val sb = SeekBar(this).apply {
                max = 255
                progress = start[i]
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val r = bars[0]?.progress ?: 0
                        val g = bars[1]?.progress ?: 0
                        val b = bars[2]?.progress ?: 0
                        cur = Color.rgb(r, g, b)
                        showPreview()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            bars[i] = sb
            row.addView(sb, LinearLayout.LayoutParams(0, wrap, 1f))
            box.addView(row)
        }

        val grid = GridLayout(this).apply {
            columnCount = 8
            setPadding(0, dp(12), 0, 0)
        }
        for (hex in SWATCHES) {
            val c = Color.parseColor(hex)
            val v = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(1), Color.parseColor("#80808080"))
                }
                setOnClickListener {
                    bars[0]?.progress = Color.red(c)
                    bars[1]?.progress = Color.green(c)
                    bars[2]?.progress = Color.blue(c)
                }
            }
            grid.addView(v, GridLayout.LayoutParams().apply {
                width = dp(28)
                height = dp(28)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        box.addView(grid)

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("تم") { _, _ -> onPicked(cur) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun askCode(name: String, onDone: (() -> Unit)? = null) {
        val input = hexInput("%02X".format(cmdOf(name)))
        AlertDialog.Builder(this)
            .setTitle("كود $name (hex)")
            .setView(wrapInput(input))
            .setPositiveButton("حفظ") { _, _ ->
                val v = input.text.toString().trim().toIntOrNull(16)
                if (v == null) toast("قيمة غير صحيحة") else saveCmd(name, v)
                onDone?.invoke()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showCodesList() {
        val items = names.map { "$it   —   0x%02X".format(cmdOf(it)) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("تعديل الأكواد")
            .setItems(items) { _, i -> askCode(names[i]) { showCodesList() } }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun resetDialog() {
        AlertDialog.Builder(this)
            .setTitle("إعادة ضبط الأكواد؟")
            .setMessage("ستعود كل الأزرار إلى أكوادها الافتراضية.")
            .setPositiveButton("إعادة") { _, _ ->
                val e = prefs.edit()
                names.forEach { e.remove("cmd_$it"); e.remove("found_$it") }
                e.remove("addr_locked")
                e.apply()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ================= UI helpers =================

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sdp(v: Int) = (v * sc * resources.displayMetrics.density).toInt()

    private fun gap(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, sdp(h)) }

    private fun spacer() = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

    private fun hRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean) = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun keyBg(
        top: Int, bottom: Int, oval: Boolean, radius: Int = 0,
        stroke: Int = keyStroke
    ) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
        if (oval) shape = GradientDrawable.OVAL else cornerRadius = sdp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun cardBox(fill: Int, stroke: Int, radius: Int) = LinearLayout(this).apply {
        background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = sdp(radius).toFloat()
            setStroke(dp(2), stroke)
        }
        setPadding(sdp(14), sdp(12), sdp(14), sdp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, sdp(6), 0, sdp(6)) }
    }

    private fun darkBtn(caption: String, onClick: () -> Unit): Button = Button(this).apply {
        text = caption
        setTextColor(pal.icon)
        textSize = 16f
        setTypeface(null, Typeface.BOLD)
        transformationMethod = null
        stateListAnimator = null
        background = keyBg(colorKeyTop, colorKeyBottom, false, 22)
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    private fun colorBtn(caption: String, top: String, bottom: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = caption
            setTextColor(pal.icon)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            transformationMethod = null
            stateListAnimator = null
            background = keyBg(Color.parseColor(top), Color.parseColor(bottom), false, 24, Color.parseColor(bottom))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

    @Suppress("ClickableViewAccessibility")
    private fun attachPress(v: View, name: String, repeat: Boolean) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.alpha = 0.65f
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    pressStart(name, repeat)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    pressEnd()
                    true
                }
                else -> true
            }
        }
    }

    private fun pressStart(name: String, repeat: Boolean) {
        pressEnd()
        send(cmdOf(name))
        if (repeat) {
            val r = object : Runnable {
                override fun run() {
                    send(cmdOf(name))
                    handler.postDelayed(this, 180)
                }
            }
            repeater = r
            handler.postDelayed(r, 450)
        }
    }

    private fun pressEnd() {
        repeater?.let { handler.removeCallbacks(it) }
        repeater = null
    }

    // ================= Saved codes =================

    private fun cmdOf(name: String): Int = prefs.getInt("cmd_$name", defaults[name] ?: 0)

    private fun saveCmd(name: String, value: Int) {
        prefs.edit().putInt("cmd_$name", value and 0xFF).putBoolean("found_$name", true).apply()
    }

    // ================= Smart search =================
    // 1) Scan fast: every address x every code, one code each SCAN_DELAY ms.
    // 2) When the TV reacts, the last 12 codes are replayed slowly so you can tell which one it was.
    // 3) The found address is saved and locked, so the next searches only scan the codes (about 35 s).

    private fun toggleSearch() {
        if (mode == MODE_IDLE) startSearch() else cancelSearch()
    }

    private fun startSearch() {
        if (ir?.hasIrEmitter() != true) {
            toast("لا يوجد مرسل أشعة تحت الحمراء")
            return
        }
        val locked = prefs.getBoolean("addr_locked", false)
        val saved = currentAddress()
        val list = ArrayList<Int>()
        list.add(saved)
        if (!locked) {
            for (a in COMMON_ADDRESSES) {
                if (a != saved) list.add(a)
            }
        }
        addrList = list.toIntArray()
        skip = if (locked) learnedCodes() else emptySet()
        addrIdx = 0
        cmdCur = nextCmd(0)
        history.clear()
        panelBar?.max = addrList.size * 256
        panelBar?.progress = 0
        setMode(MODE_SCANNING)
        scanTick()
    }

    private fun setMode(m: Int) {
        mode = m
        when (m) {
            MODE_IDLE -> {
                panel?.visibility = View.GONE
                scanTitle?.text = "بدء البحث عن الأكواد"
                scanIcon?.kind = "play"
            }
            MODE_SCANNING -> {
                panel?.visibility = View.VISIBLE
                scanTitle?.text = "جارٍ البحث…"
                scanIcon?.kind = "stop"
                primaryBtn?.text = "استجاب التلفاز!"
                secondaryBtn?.text = "إيقاف"
            }
            MODE_CONFIRM -> {
                panel?.visibility = View.VISIBLE
                scanTitle?.text = "تأكيد الكود"
                scanIcon?.kind = "stop"
                primaryBtn?.text = "هذا هو!"
                secondaryBtn?.text = "متابعة البحث"
            }
        }
    }

    private fun scanTick() {
        if (mode != MODE_SCANNING) return
        val addr = addrList[addrIdx]
        val cmd = cmdCur
        send(cmd, addr)
        history.add(addr to cmd)
        if (history.size > 24) history.removeAt(0)
        panelText?.text = "العنوان 0x%02X (%d/%d)  •  الكود 0x%02X".format(addr, addrIdx + 1, addrList.size, cmd)
        panelBar?.progress = addrIdx * 256 + cmd
        cmdCur = nextCmd(cmd + 1)
        if (cmdCur > 255) {
            addrIdx++
            if (addrIdx >= addrList.size) {
                finishNotFound()
                return
            }
            cmdCur = nextCmd(0)
        }
        handler.postDelayed({ scanTick() }, SCAN_DELAY)
    }

    private fun onResponded() {
        handler.removeCallbacksAndMessages(null)
        candidates = history.takeLast(12)
        confirmIdx = 0
        setMode(MODE_CONFIRM)
        confirmTick()
    }

    private fun confirmTick() {
        if (mode != MODE_CONFIRM || candidates.isEmpty()) return
        val n = candidates.size
        val pos = confirmIdx % n
        val (addr, cmd) = candidates[pos]
        send(cmd, addr)
        panelText?.text = "إعادة تجربة (%d/%d)\nالعنوان 0x%02X  •  الكود 0x%02X".format(pos + 1, n, addr, cmd)
        confirmIdx++
        handler.postDelayed({ confirmTick() }, CONFIRM_DELAY)
    }

    private fun onConfirmed() {
        if (candidates.isEmpty() || confirmIdx < 1) return
        val (addr, cmd) = candidates[(confirmIdx - 1) % candidates.size]
        handler.removeCallbacksAndMessages(null)
        setMode(MODE_IDLE)
        showFoundDialog(addr, cmd)
    }

    private fun resumeScan() {
        handler.removeCallbacksAndMessages(null)
        setMode(MODE_SCANNING)
        scanTick()
    }

    private fun cancelSearch() {
        handler.removeCallbacksAndMessages(null)
        setMode(MODE_IDLE)
    }

    private fun finishNotFound() {
        setMode(MODE_IDLE)
        AlertDialog.Builder(this)
            .setTitle("انتهى البحث")
            .setMessage("لم يستجب التلفاز. قرّب الهاتف من مستقبل الأشعة في التلفاز ووجّهه نحوه، أو قد يستخدم التلفاز بروتوكولاً غير NEC.")
            .setPositiveButton("حسناً", null)
            .show()
    }

    private fun showFoundDialog(addr: Int, cmd: Int) {
        val items = names.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("الكود 0x%02X (العنوان 0x%02X) — لأي زر؟".format(cmd, addr))
            .setItems(items) { _, i ->
                prefs.edit()
                    .putString("address", "%02X".format(addr))
                    .putBoolean("addr_locked", true)
                    .apply()
                saveCmd(items[i], cmd)
                toast("تم الحفظ في ${items[i]}")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun learnedCodes(): Set<Int> =
        names.filter { prefs.getBoolean("found_$it", false) }.map { cmdOf(it) }.toSet()

    private fun nextCmd(from: Int): Int {
        var c = from
        while (c <= 255 && skip.contains(c)) c++
        return c
    }

    // ================= IR sending =================

    private fun currentAddress(): Int =
        (prefs.getString("address", "00")?.trim()?.toIntOrNull(16) ?: 0) and 0xFF

    private fun send(command: Int, address: Int = currentAddress()) {
        val manager = ir
        if (manager == null || !manager.hasIrEmitter()) {
            val now = System.currentTimeMillis()
            if (now - lastToastAt > 2000) {
                lastToastAt = now
                toast("لا يوجد مرسل أشعة تحت الحمراء")
            }
            return
        }
        try {
            manager.transmit(38000, nec(address, command))
        } catch (e: Exception) {
            toast("فشل الإرسال: ${e.message}")
        }
    }

    // NEC protocol encoder, durations in microseconds
    private fun nec(address: Int, command: Int): IntArray {
        val p = ArrayList<Int>()
        p.add(9000); p.add(4500) // header
        val bytes = intArrayOf(
            address and 0xFF, address.inv() and 0xFF,
            command and 0xFF, command.inv() and 0xFF
        )
        for (b in bytes) for (i in 0..7) {
            val bit = (b shr i) and 1
            p.add(560)
            p.add(if (bit == 1) 1690 else 560)
        }
        p.add(560) // stop bit
        return p.toIntArray()
    }
}

/** Colours the user can customise (see the theme dialog). */
data class Palette(
    val bg: Int,      // background, top
    val bg2: Int,     // background, bottom
    val key: Int,     // buttons
    val power: Int,   // power button
    val icon: Int,    // icons and text
    val accent: Int,  // rings, borders, progress
    val card: Int,    // cards
    val alpha: Int    // button and card opacity, 0..255
)

object Presets {
    private fun c(s: String) = Color.parseColor(s)
    fun dark() = Palette(c("#0A0F25"), c("#101634"), c("#232840"), c("#FF4A3F"), c("#FFFFFF"), c("#3D5AFE"), c("#0E1431"), 255)
    fun black() = Palette(c("#000000"), c("#0A0A0A"), c("#1C1C1E"), c("#FF3B30"), c("#FFFFFF"), c("#0A84FF"), c("#111111"), 255)
    fun light() = Palette(c("#F6F6F6"), c("#E9EAF0"), c("#FFFFFF"), c("#FF5A5F"), c("#3A3A3C"), c("#2979FF"), c("#FFFFFF"), 255)
    fun purple() = Palette(c("#140A2A"), c("#1E0F3D"), c("#2A1B4D"), c("#FF4A8A"), c("#FFFFFF"), c("#8B5CF6"), c("#1A0F36"), 255)
    fun green() = Palette(c("#04130C"), c("#082016"), c("#12301F"), c("#FF4A3F"), c("#EAFBF1"), c("#22C55E"), c("#071A10"), 255)
    fun all(): List<Pair<String, Palette>> = listOf(
        "داكن" to dark(), "أسود" to black(), "فاتح" to light(), "بنفسجي" to purple(), "أخضر" to green()
    )
}

fun withAlpha(c: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

fun lighten(c: Int, f: Float): Int = Color.argb(
    Color.alpha(c),
    (Color.red(c) + (255 - Color.red(c)) * f).toInt(),
    (Color.green(c) + (255 - Color.green(c)) * f).toInt(),
    (Color.blue(c) + (255 - Color.blue(c)) * f).toInt()
)

fun darken(c: Int, f: Float): Int = Color.argb(
    Color.alpha(c),
    (Color.red(c) * (1f - f)).toInt(),
    (Color.green(c) * (1f - f)).toInt(),
    (Color.blue(c) * (1f - f)).toInt()
)

/** Mix of a and b; t = 0 gives a, t = 1 gives b. */
fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
)

fun luminance(c: Int): Float = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

/** A hand-drawn icon (or short text) used on the remote keys. */
class RemoteKey(
    context: Context,
    kind0: String,
    private val tint: Int,
    private val textSp: Float = 0f,
    private val iconScale: Float = 1f,
    private val strokeDp: Float = 2.4f
) : View(context) {

    var holeColor: Int = Color.parseColor("#0C1129")

    var kind: String = kind0
        set(value) {
            field = value
            invalidate()
        }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.2f * iconScale

        stroke.strokeWidth = strokeDp * d
        stroke.color = tint
        fill.color = tint
        textPaint.color = tint

        if (kind.startsWith("t:")) {
            textPaint.textSize = (if (textSp > 0f) textSp else 16f) * d
            val y = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(kind.substring(2), cx, y, textPaint)
            return
        }

        when (kind) {
            "check" -> {
                val p = Path()
                p.moveTo(cx - r * 0.9f, cy + r * 0.05f)
                p.lineTo(cx - r * 0.25f, cy + r * 0.7f)
                p.lineTo(cx + r * 0.95f, cy - r * 0.6f)
                canvas.drawPath(p, stroke)
            }
            "cross" -> {
                canvas.drawLine(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f, stroke)
                canvas.drawLine(cx - r * 0.7f, cy + r * 0.7f, cx + r * 0.7f, cy - r * 0.7f, stroke)
            }
            "signal" -> {
                canvas.drawCircle(cx, cy, r * 0.25f, fill)
                for (k in floatArrayOf(0.62f, 1.0f)) {
                    val rad = r * k
                    val rect = RectF(cx - rad, cy - rad, cx + rad, cy + rad)
                    canvas.drawArc(rect, -45f, 90f, false, stroke)
                    canvas.drawArc(rect, 135f, 90f, false, stroke)
                }
            }
            "power" -> {
                val rad = r * 0.95f
                canvas.drawArc(RectF(cx - rad, cy - rad, cx + rad, cy + rad), -60f, 300f, false, stroke)
                canvas.drawLine(cx, cy - r * 1.05f, cx, cy - r * 0.1f, stroke)
            }
            "mute" -> {
                val p = Path()
                p.moveTo(cx - r * 1.15f, cy - r * 0.4f)
                p.lineTo(cx - r * 0.6f, cy - r * 0.4f)
                p.lineTo(cx + r * 0.05f, cy - r * 0.95f)
                p.lineTo(cx + r * 0.05f, cy + r * 0.95f)
                p.lineTo(cx - r * 0.6f, cy + r * 0.4f)
                p.lineTo(cx - r * 1.15f, cy + r * 0.4f)
                p.close()
                canvas.drawPath(p, fill)
                val x0 = cx + r * 0.75f
                val s = r * 0.3f
                canvas.drawLine(x0 - s, cy - s, x0 + s, cy + s, stroke)
                canvas.drawLine(x0 - s, cy + s, x0 + s, cy - s, stroke)
            }
            "home" -> {
                val p = Path()
                p.fillType = Path.FillType.EVEN_ODD
                p.moveTo(cx, cy - r * 0.95f)
                p.lineTo(cx + r * 1.0f, cy - r * 0.05f)
                p.lineTo(cx + r * 0.7f, cy - r * 0.05f)
                p.lineTo(cx + r * 0.7f, cy + r * 0.9f)
                p.lineTo(cx - r * 0.7f, cy + r * 0.9f)
                p.lineTo(cx - r * 0.7f, cy - r * 0.05f)
                p.lineTo(cx - r * 1.0f, cy - r * 0.05f)
                p.close()
                p.addRect(cx - r * 0.22f, cy + r * 0.3f, cx + r * 0.22f, cy + r * 0.9f, Path.Direction.CW)
                canvas.drawPath(p, fill)
            }
            "backtext" -> {
                textPaint.textSize = (if (textSp > 0f) textSp else 15f) * d
                val label = "BACK"
                val tw = textPaint.measureText(label)
                val rr = h * 0.27f
                val gap = 8f * d
                val total = rr * 2f + gap + tw
                val sx = cx - total / 2f
                drawBack(canvas, sx + rr, cy, rr)
                val ty = cy - (textPaint.descent() + textPaint.ascent()) / 2f
                textPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(label, sx + rr * 2f + gap, ty, textPaint)
                textPaint.textAlign = Paint.Align.CENTER
            }
            "dots" -> {
                for (i in -1..1) canvas.drawCircle(cx, cy + i * r * 1.05f, r * 0.3f, fill)
            }
            "search" -> {
                canvas.drawCircle(cx - r * 0.2f, cy - r * 0.2f, r * 0.75f, stroke)
                canvas.drawLine(cx + r * 0.35f, cy + r * 0.35f, cx + r * 1.0f, cy + r * 1.0f, stroke)
            }
            "play" -> {
                val p = Path()
                p.moveTo(cx - r * 0.45f, cy - r * 0.85f)
                p.lineTo(cx - r * 0.45f, cy + r * 0.85f)
                p.lineTo(cx + r * 0.85f, cy)
                p.close()
                canvas.drawPath(p, fill)
            }
            "stop" -> {
                canvas.drawRoundRect(
                    RectF(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f),
                    r * 0.15f, r * 0.15f, fill
                )
            }
            "info" -> {
                canvas.drawCircle(cx, cy, r * 1.0f, fill)
                fill.color = holeColor
                canvas.drawCircle(cx, cy - r * 0.45f, r * 0.13f, fill)
                stroke.color = holeColor
                canvas.drawLine(cx, cy - r * 0.1f, cx, cy + r * 0.55f, stroke)
            }
        }
    }

    private fun drawBack(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val head = Path()
        head.moveTo(cx - r * 0.55f, cy - r * 0.85f)
        head.lineTo(cx - r * 1.0f, cy - r * 0.35f)
        head.lineTo(cx - r * 0.55f, cy + r * 0.15f)
        canvas.drawPath(head, stroke)
        val q = Path()
        q.moveTo(cx - r * 1.0f, cy - r * 0.35f)
        q.lineTo(cx + r * 0.2f, cy - r * 0.35f)
        q.arcTo(RectF(cx - r * 0.4f, cy - r * 0.35f, cx + r * 0.8f, cy + r * 0.85f), -90f, 180f)
        q.lineTo(cx - r * 0.3f, cy + r * 0.85f)
        canvas.drawPath(q, stroke)
    }
}

/** Round D-pad with four chevron zones and a centre OK button. */
class DPadView(context: Context, private val pal: Palette) : View(context) {

    var onDown: ((String) -> Unit)? = null
    var onUp: (() -> Unit)? = null
    private var pressedZone: String? = null

    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val rOut = minOf(width, height) / 2f - 3f * d
        val rIn = rOut * 0.42f

        fillP.shader = LinearGradient(
            cx, cy - rOut, cx, cy + rOut,
            withAlpha(lighten(pal.key, 0.18f), pal.alpha),
            withAlpha(darken(pal.key, 0.40f), pal.alpha),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rOut, fillP)
        fillP.shader = null

        val z = pressedZone
        if (z != null && z != "OK") {
            fillP.color = withAlpha(pal.accent, 90)
            val start = when (z) {
                "Up" -> 225f
                "Right" -> 315f
                "Down" -> 45f
                else -> 135f
            }
            canvas.drawArc(RectF(cx - rOut, cy - rOut, cx + rOut, cy + rOut), start, 90f, true, fillP)
        }

        strokeP.strokeWidth = 3f * d
        strokeP.color = pal.bg
        for (a in floatArrayOf(45f, 135f, 225f, 315f)) {
            val rad = Math.toRadians(a.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            canvas.drawLine(cx + c * rIn, cy + s * rIn, cx + c * rOut, cy + s * rOut, strokeP)
        }

        strokeP.strokeWidth = 2f * d
        strokeP.color = pal.accent
        canvas.drawCircle(cx, cy, rOut, strokeP)

        strokeP.strokeWidth = 3f * d
        strokeP.color = pal.icon
        val k = rOut * 0.1f
        val dist = rOut * 0.71f
        chevron(canvas, cx, cy - dist, k, 0f)
        chevron(canvas, cx + dist, cy, k, 90f)
        chevron(canvas, cx, cy + dist, k, 180f)
        chevron(canvas, cx - dist, cy, k, 270f)

        val innerTop = if (z == "OK") 0.30f else 0.14f
        fillP.shader = LinearGradient(
            cx, cy - rIn, cx, cy + rIn,
            withAlpha(lighten(pal.key, innerTop), pal.alpha),
            withAlpha(darken(pal.key, 0.45f), pal.alpha),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rIn, fillP)
        fillP.shader = null
        strokeP.strokeWidth = 2f * d
        strokeP.color = pal.bg
        canvas.drawCircle(cx, cy, rIn, strokeP)
        textP.color = pal.icon
        textP.textSize = rIn * 0.75f
        canvas.drawText("OK", cx, cy - (textP.descent() + textP.ascent()) / 2f, textP)
    }

    private fun chevron(canvas: Canvas, x: Float, y: Float, k: Float, rot: Float) {
        canvas.save()
        canvas.rotate(rot, x, y)
        val p = Path()
        p.moveTo(x - k * 1.1f, y + k * 0.5f)
        p.lineTo(x, y - k * 0.5f)
        p.lineTo(x + k * 1.1f, y + k * 0.5f)
        canvas.drawPath(p, strokeP)
        canvas.restore()
    }

    private fun zoneAt(x: Float, y: Float): String? {
        val cx = width / 2f
        val cy = height / 2f
        val rOut = minOf(width, height) / 2f
        val dx = x - cx
        val dy = y - cy
        val dist = hypot(dx, dy)
        if (dist > rOut) return null
        if (dist < rOut * 0.42f) return "OK"
        return if (abs(dx) > abs(dy)) {
            if (dx > 0) "Right" else "Left"
        } else {
            if (dy > 0) "Down" else "Up"
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val zone = zoneAt(e.x, e.y)
                if (zone != null) {
                    pressedZone = zone
                    invalidate()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onDown?.invoke(zone)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pressedZone != null) {
                    pressedZone = null
                    invalidate()
                    onUp?.invoke()
                }
            }
        }
        return true
    }
}

/** Vertical rocker pill: "+" on top, a label in the middle and "-" at the bottom. */
class RockerView(context: Context, private val title: String, private val pal: Palette) : View(context) {

    var onDown: ((Boolean) -> Unit)? = null
    var onUp: (() -> Unit)? = null
    private var pressedPlus: Boolean? = null

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val r = width * 0.17f
        val topY = height * 0.2f
        val botY = height * 0.8f
        val active = lighten(pal.accent, 0.3f)
        stroke.strokeWidth = 3f * d

        stroke.color = if (pressedPlus == true) active else pal.icon
        canvas.drawLine(cx - r, topY, cx + r, topY, stroke)
        canvas.drawLine(cx, topY - r, cx, topY + r, stroke)

        stroke.color = if (pressedPlus == false) active else pal.icon
        canvas.drawLine(cx - r, botY, cx + r, botY, stroke)

        textP.color = pal.icon
        textP.textSize = 20f * d
        canvas.drawText(title, cx, height / 2f - (textP.descent() + textP.ascent()) / 2f, textP)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val plus = when {
                    e.y < height * 0.4f -> true
                    e.y > height * 0.6f -> false
                    else -> null
                }
                if (plus != null) {
                    pressedPlus = plus
                    invalidate()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onDown?.invoke(plus)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pressedPlus != null) {
                    pressedPlus = null
                    invalidate()
                    onUp?.invoke()
                }
            }
        }
        return true
    }
}

/** Wave footer with the app tagline. */
class FooterView(context: Context, private val pal: Palette) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()

        p.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(pal.accent, darken(pal.accent, 0.30f), pal.accent),
            null, Shader.TileMode.CLAMP
        )
        val path = Path()
        path.moveTo(0f, h * 0.30f)
        path.cubicTo(w * 0.14f, -h * 0.05f, w * 0.30f, h * 0.30f, w * 0.50f, h * 0.55f)
        path.cubicTo(w * 0.70f, h * 0.30f, w * 0.86f, -h * 0.05f, w, h * 0.30f)
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        canvas.drawPath(path, p)

        p.shader = null
        p.color = withAlpha(pal.bg, 150)
        canvas.drawRect(0f, h * 0.62f, w, h, p)

        t.color = withAlpha(pal.icon, 220)
        t.textSize = 13f * d
        canvas.drawText("Condor Remote  •  Control Your TV", w / 2f, h * 0.80f, t)
    }
}
