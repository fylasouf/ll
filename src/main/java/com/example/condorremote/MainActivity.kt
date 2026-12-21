package com.example.condorremote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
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

    private var scanning = false
    private var current = 0
    private var repeater: Runnable? = null
    private var lastToastAt = 0L

    private var scanTitle: TextView? = null
    private var scanIcon: RemoteKey? = null
    private var toolsCard: View? = null
    private var codeText: TextView? = null

    private val colorBgTop = Color.parseColor("#0A0F25")
    private val colorBgBottom = Color.parseColor("#101634")
    private val colorCard = Color.parseColor("#0E1431")
    private val colorBlue = Color.parseColor("#3D5AFE")
    private val colorGreen = Color.parseColor("#2FE35B")
    private val colorRed = Color.parseColor("#FF4A3F")
    private val colorKeyTop = Color.parseColor("#2B3046")
    private val colorKeyBottom = Color.parseColor("#171A2C")
    private val colorSoft = Color.parseColor("#C7CBE0")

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
        window.statusBarColor = colorBgTop
        window.navigationBarColor = colorBgBottom

        prefs = getSharedPreferences("ir_prefs", Context.MODE_PRIVATE)
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        val dm = resources.displayMetrics
        sc = (dm.widthPixels / dm.density / 360f).coerceIn(0.85f, 1.2f)

        setContentView(buildScreen())
        setCurrent(0)
    }

    override fun onPause() {
        stopScan()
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
        content.addView(buildToolsCard())
        content.addView(buildInfoCard())
        page.addView(content)
        page.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        page.addView(FooterView(this), LinearLayout.LayoutParams(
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
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.03f
        })
        col.addView(TextView(this).apply {
            text = "Bienvenue chez vous"
            textSize = 14f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.ITALIC)
            gravity = Gravity.CENTER
        })
        f.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = sdp(8) })
        val dots = RemoteKey(this, "dots", Color.WHITE)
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
        card.addView(RemoteKey(this, "signal", Color.parseColor("#6C63FF"), 0f, 1.9f, 2.6f),
            LinearLayout.LayoutParams(sdp(46), sdp(46)))
        return card
    }

    private fun buildTopRow(): View {
        val row = hRow()
        val power = RemoteKey(this, "power", Color.WHITE, 0f, 1.25f, 3.2f).apply {
            background = keyBg(Color.parseColor("#FF5247"), Color.parseColor("#C40012"), true, 0, Color.parseColor("#FF8A80"))
            elevation = dp(6).toFloat()
        }
        attachPress(power, "Power", false)
        val home = RemoteKey(this, "home", Color.WHITE, 0f, 1.6f).apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 30)
            elevation = dp(6).toFloat()
        }
        attachPress(home, "Home", false)
        val mute = RemoteKey(this, "mute", Color.WHITE, 0f, 1.2f, 3f).apply {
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
        val vol = RockerView(this, "VOL").apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 32)
            elevation = dp(6).toFloat()
            onDown = { plus -> pressStart(if (plus) "Vol +" else "Vol -", true) }
            onUp = { pressEnd() }
        }
        val ch = RockerView(this, "CH").apply {
            background = keyBg(colorKeyTop, colorKeyBottom, false, 32)
            elevation = dp(6).toFloat()
            onDown = { plus -> pressStart(if (plus) "Ch +" else "Ch -", true) }
            onUp = { pressEnd() }
        }
        val pad = DPadView(this).apply {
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
            val k = RemoteKey(this, kind, Color.WHITE, size).apply {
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
                background = keyBg(Color.parseColor(top), Color.parseColor(bottom), false, 15, Color.parseColor(bottom))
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
            setOnClickListener { toggleScan() }
        }
        card.addView(RemoteKey(this, "search", Color.WHITE, 0f, 1.3f, 3f),
            LinearLayout.LayoutParams(sdp(40), sdp(40)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(sdp(8), 0, sdp(8), 0)
        }
        val title = label("بدء البحث عن الأكواد", 20f, Color.parseColor("#3D8BFF"), true).apply {
            gravity = Gravity.CENTER
        }
        scanTitle = title
        texts.addView(title)
        texts.addView(label(
            "وجّه الهاتف نحو التلفاز، وسيتم تجربة الأكواد\nمن 0 إلى 255 كل 0.4 ثانية",
            13f, colorSoft, false
        ).apply { gravity = Gravity.CENTER })
        card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val play = RemoteKey(this, "play", Color.WHITE, 0f, 1.3f).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#3A5BFF"), Color.parseColor("#2238D8"))
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(4).toFloat()
        }
        scanIcon = play
        card.addView(play, LinearLayout.LayoutParams(sdp(58), sdp(58)))
        return card
    }

    private fun buildToolsCard(): View {
        val card = cardBox(colorCard, Color.parseColor("#2A3160"), 18).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val stepRow = hRow()
        stepRow.addView(darkBtn("−") { stopScan(); setCurrent(current - 1) },
            LinearLayout.LayoutParams(sdp(60), sdp(44)))
        val ct = label("0x00", 26f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        codeText = ct
        stepRow.addView(ct, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stepRow.addView(darkBtn("+") { stopScan(); setCurrent(current + 1) },
            LinearLayout.LayoutParams(sdp(60), sdp(44)))
        card.addView(stepRow)
        val acts = hRow()
        acts.addView(darkBtn("إرسال") { send(current) },
            LinearLayout.LayoutParams(0, sdp(44), 1f).apply { setMargins(0, sdp(10), sdp(6), 0) })
        acts.addView(darkBtn("حفظ في زر…") { saveToKeyDialog() },
            LinearLayout.LayoutParams(0, sdp(44), 1f).apply { setMargins(sdp(6), sdp(10), 0, 0) })
        card.addView(acts)
        toolsCard = card
        return card
    }

    private fun buildInfoCard(): View {
        val card = cardBox(Color.parseColor("#0C1129"), Color.parseColor("#252B4D"), 18).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { askAddress() }
        }
        card.addView(RemoteKey(this, "info", Color.parseColor("#8E94B8"), 0f, 1.2f),
            LinearLayout.LayoutParams(sdp(40), sdp(40)))
        card.addView(label(
            "إذا لم يستجب التلفاز، جرّب تغيير حقل Address\nأو قد يستخدم بروتوكولاً غير NEC",
            13.5f, Color.parseColor("#D5D8EA"), false
        ).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    // ================= Menu & dialogs =================

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "العنوان (Address)")
        pm.menu.add(0, 2, 1, "تعديل الأكواد")
        pm.menu.add(0, 3, 2, "إعادة ضبط الأكواد")
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> askAddress()
                2 -> showCodesList()
                3 -> resetDialog()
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
        val input = hexInput("%02X".format(currentAddress()))
        AlertDialog.Builder(this)
            .setTitle("العنوان Address (hex)")
            .setView(wrapInput(input))
            .setPositiveButton("حفظ") { _, _ ->
                val v = input.text.toString().trim().toIntOrNull(16)
                if (v == null) toast("قيمة غير صحيحة")
                else prefs.edit().putString("address", "%02X".format(v and 0xFF)).apply()
            }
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

    private fun saveToKeyDialog() {
        val items = names.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("حفظ 0x%02X في…".format(current))
            .setItems(items) { _, i ->
                saveCmd(items[i], current)
                toast("تم الحفظ في ${items[i]}")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun resetDialog() {
        AlertDialog.Builder(this)
            .setTitle("إعادة ضبط الأكواد؟")
            .setMessage("ستعود كل الأزرار إلى أكوادها الافتراضية.")
            .setPositiveButton("إعادة") { _, _ ->
                val e = prefs.edit()
                names.forEach { e.remove("cmd_$it") }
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
        stroke: Int = Color.parseColor("#3A4062")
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
        setTextColor(Color.WHITE)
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
        prefs.edit().putInt("cmd_$name", value and 0xFF).apply()
    }

    // ================= Scanning =================

    private fun setCurrent(v: Int) {
        current = ((v % 256) + 256) % 256
        codeText?.text = "0x%02X".format(current)
    }

    private fun toggleScan() {
        if (scanning) stopScan() else startScan()
    }

    private fun startScan() {
        if (ir?.hasIrEmitter() != true) {
            toast("لا يوجد مرسل أشعة تحت الحمراء")
            return
        }
        if (current >= 255) setCurrent(0)
        scanning = true
        toolsCard?.visibility = View.VISIBLE
        scanTitle?.text = "جارٍ البحث… اضغط للإيقاف"
        scanIcon?.kind = "stop"
        scanStep()
    }

    private fun stopScan() {
        scanning = false
        handler.removeCallbacksAndMessages(null)
        scanTitle?.text = "بدء البحث عن الأكواد"
        scanIcon?.kind = "play"
    }

    private fun scanStep() {
        if (!scanning) return
        send(current)
        if (current >= 255) {
            stopScan()
            return
        }
        handler.postDelayed({
            if (scanning) {
                setCurrent(current + 1)
                scanStep()
            }
        }, 400)
    }

    // ================= IR sending =================

    private fun currentAddress(): Int =
        (prefs.getString("address", "00")?.trim()?.toIntOrNull(16) ?: 0) and 0xFF

    private fun send(command: Int) {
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
            manager.transmit(38000, nec(currentAddress(), command))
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

/** A hand-drawn icon (or short text) used on the remote keys. */
class RemoteKey(
    context: Context,
    kind0: String,
    private val tint: Int,
    private val textSp: Float = 0f,
    private val iconScale: Float = 1f,
    private val strokeDp: Float = 2.4f
) : View(context) {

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
                fill.color = Color.parseColor("#0C1129")
                canvas.drawCircle(cx, cy - r * 0.45f, r * 0.13f, fill)
                stroke.color = Color.parseColor("#0C1129")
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
class DPadView(context: Context) : View(context) {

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
        color = Color.WHITE
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val rOut = minOf(width, height) / 2f - 3f * d
        val rIn = rOut * 0.42f

        fillP.shader = LinearGradient(
            cx, cy - rOut, cx, cy + rOut,
            Color.parseColor("#262B42"), Color.parseColor("#12152A"), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rOut, fillP)
        fillP.shader = null

        val z = pressedZone
        if (z != null && z != "OK") {
            fillP.color = Color.parseColor("#553D5AFE")
            val start = when (z) {
                "Up" -> 225f
                "Right" -> 315f
                "Down" -> 45f
                else -> 135f
            }
            canvas.drawArc(RectF(cx - rOut, cy - rOut, cx + rOut, cy + rOut), start, 90f, true, fillP)
        }

        strokeP.strokeWidth = 3f * d
        strokeP.color = Color.parseColor("#0B0F26")
        for (a in floatArrayOf(45f, 135f, 225f, 315f)) {
            val rad = Math.toRadians(a.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            canvas.drawLine(cx + c * rIn, cy + s * rIn, cx + c * rOut, cy + s * rOut, strokeP)
        }

        strokeP.strokeWidth = 2f * d
        strokeP.color = Color.parseColor("#3D5AFE")
        canvas.drawCircle(cx, cy, rOut, strokeP)

        strokeP.strokeWidth = 3f * d
        strokeP.color = Color.WHITE
        val k = rOut * 0.1f
        val dist = rOut * 0.71f
        chevron(canvas, cx, cy - dist, k, 0f)
        chevron(canvas, cx + dist, cy, k, 90f)
        chevron(canvas, cx, cy + dist, k, 180f)
        chevron(canvas, cx - dist, cy, k, 270f)

        fillP.shader = LinearGradient(
            cx, cy - rIn, cx, cy + rIn,
            Color.parseColor(if (z == "OK") "#3A4166" else "#2B3048"),
            Color.parseColor("#151829"), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rIn, fillP)
        fillP.shader = null
        strokeP.strokeWidth = 2f * d
        strokeP.color = Color.parseColor("#0B0F26")
        canvas.drawCircle(cx, cy, rIn, strokeP)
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

/** Vertical rocker pill: "+" on top, a label in the middle and "−" at the bottom. */
class RockerView(context: Context, private val title: String) : View(context) {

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
        color = Color.WHITE
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val r = width * 0.17f
        val topY = height * 0.2f
        val botY = height * 0.8f
        val active = Color.parseColor("#6C8CFF")
        stroke.strokeWidth = 3f * d

        stroke.color = if (pressedPlus == true) active else Color.WHITE
        canvas.drawLine(cx - r, topY, cx + r, topY, stroke)
        canvas.drawLine(cx, topY - r, cx, topY + r, stroke)

        stroke.color = if (pressedPlus == false) active else Color.WHITE
        canvas.drawLine(cx - r, botY, cx + r, botY, stroke)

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

/** Blue wave footer with the app tagline. */
class FooterView(context: Context) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.parseColor("#DADDFF")
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()

        p.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(Color.parseColor("#4B2FE0"), Color.parseColor("#2B3FD0"), Color.parseColor("#4B2FE0")),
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
        p.color = Color.parseColor("#66080B22")
        canvas.drawRect(0f, h * 0.62f, w, h, p)

        t.textSize = 13f * d
        canvas.drawText("Condor Remote  •  Control Your TV", w / 2f, h * 0.80f, t)
    }
}
