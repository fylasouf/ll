package com.example.condorremote

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*

class MainActivity : Activity() {

    private var ir: ConsumerIrManager? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var container: FrameLayout

    private var page = 0 // 0 = remote, 1 = setup
    private var scanning = false
    private var current = 0
    private var repeater: Runnable? = null
    private var lastToastAt = 0L

    private var statusView: TextView? = null
    private var codeText: TextView? = null
    private var scanBtn: Button? = null
    private val codeViews = HashMap<String, TextView>()

    private val colorBg = Color.parseColor("#F6F6F6")
    private val textDark = Color.parseColor("#1C1C1E")
    private val iconGray = Color.parseColor("#5F5F5F")
    private val colorMuted = Color.parseColor("#8E8E93")
    private val colorAccent = Color.parseColor("#2979FF")
    private val colorPower = Color.parseColor("#FF5A5F")
    private val colorNeutral = Color.parseColor("#ECECF0")

    // Placeholder NEC codes. Use the Setup page (ⓘ icon) to find and save the real ones.
    private val defaults = linkedMapOf(
        "Power" to 0x12, "Source" to 0x11, "Mute" to 0x10,
        "Menu" to 0x13, "Home" to 0x14, "Back" to 0x45,
        "Up" to 0x40, "Down" to 0x41, "Left" to 0x42, "Right" to 0x43, "OK" to 0x44,
        "Vol +" to 0x1A, "Vol -" to 0x1E, "Ch +" to 0x1B, "Ch -" to 0x1F,
        "1" to 0x01, "2" to 0x02, "3" to 0x03, "4" to 0x04, "5" to 0x05,
        "6" to 0x06, "7" to 0x07, "8" to 0x08, "9" to 0x09, "0" to 0x00
    )
    private val names = defaults.keys.toList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        window.statusBarColor = colorBg
        window.navigationBarColor = colorBg
        if (Build.VERSION.SDK_INT >= 23) {
            var flags = window.decorView.systemUiVisibility
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = flags
        }

        prefs = getSharedPreferences("ir_prefs", Context.MODE_PRIVATE)
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        container = FrameLayout(this).apply { setBackgroundColor(colorBg) }
        setContentView(container)
        showControl()
    }

    override fun onPause() {
        stopScan()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page == 1) showControl() else super.onBackPressed()
    }

    // ================= Pages =================

    private fun showControl() {
        stopScan()
        page = 0
        container.removeAllViews()
        container.addView(buildControl())
    }

    private fun showSetup() {
        page = 1
        container.removeAllViews()
        container.addView(buildSetup())
    }

    // ---------------- Remote page ----------------

    private fun buildControl(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
            fitsSystemWindows = true
            clipChildren = false
            clipToPadding = false
        }
        root.addView(header("Condor TV", { finish() }, { showSetup() }))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(24), 0, 0)
        }

        body.addView(row(
            circleKey("source", Color.parseColor("#B5B5B5"), "Source"),
            circleKey("power", colorPower, "Power"),
            circleKey("mute", iconGray, "Mute")
        ))
        body.addView(row(
            circleKey("menu", iconGray, "Menu"),
            circleKey("home", iconGray, "Home"),
            circleKey("back", iconGray, "Back")
        ))

        // D-pad
        val pad = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            elevation = dp(5).toFloat()
        }
        fun chevron(kind: String, name: String, g: Int, l: Int, t: Int, r: Int, b: Int) {
            val k = RemoteKey(this, kind, iconGray)
            attachPress(k, name, true)
            pad.addView(k, FrameLayout.LayoutParams(dp(56), dp(56), g).apply { setMargins(l, t, r, b) })
        }
        chevron("up", "Up", Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(6), 0, 0)
        chevron("down", "Down", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 0, 0, dp(6))
        chevron("left", "Left", Gravity.LEFT or Gravity.CENTER_VERTICAL, dp(6), 0, 0, 0)
        chevron("right", "Right", Gravity.RIGHT or Gravity.CENTER_VERTICAL, 0, 0, dp(6), 0)
        val ok = circleKey("t:OK", iconGray, "OK", Color.parseColor("#EEEEEE"), 0)
        pad.addView(ok, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        body.addView(pad, LinearLayout.LayoutParams(dp(160), dp(160)).apply {
            setMargins(0, dp(16), 0, dp(16))
        })

        // 123 + volume
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        val numKey = circleKey("t:123", iconGray, null)
        numKey.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            showNumpad()
        }
        bottom.addView(numKey, LinearLayout.LayoutParams(dp(70), dp(70)).apply {
            setMargins(dp(12), dp(11), dp(12), dp(11))
        })
        bottom.addView(volPill(), LinearLayout.LayoutParams(dp(164), dp(70)).apply {
            setMargins(dp(12), dp(11), dp(12), dp(11))
        })
        body.addView(bottom)

        if (ir?.hasIrEmitter() != true) {
            body.addView(label("No IR emitter on this phone", 13f, colorMuted, false).apply {
                setPadding(0, dp(24), 0, 0)
            })
        }

        root.addView(body)
        return root
    }

    private fun volPill(): LinearLayout {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(35).toFloat()
            }
            elevation = dp(5).toFloat()
        }
        val minus = RemoteKey(this, "minus", iconGray)
        val plus = RemoteKey(this, "plus", iconGray)
        val title = RemoteKey(this, "t:VOL", iconGray)
        attachPress(minus, "Vol -", true)
        attachPress(plus, "Vol +", true)
        pill.addView(minus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        pill.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f))
        pill.addView(plus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        return pill
    }

    private fun showNumpad() {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val rad = dp(24).toFloat()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(20), dp(8), dp(28))
            clipChildren = false
            clipToPadding = false
            background = GradientDrawable().apply {
                setColor(colorBg)
                cornerRadii = floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f)
            }
        }
        fun key(text: String, name: String) = circleKey("t:$text", textDark, name)
        box.addView(row(key("1", "1"), key("2", "2"), key("3", "3")))
        box.addView(row(key("4", "4"), key("5", "5"), key("6", "6")))
        box.addView(row(key("7", "7"), key("8", "8"), key("9", "9")))
        box.addView(row(key("CH−", "Ch -"), key("0", "0"), key("CH+", "Ch +")))
        dlg.setContentView(box)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
    }

    // ---------------- Setup page ----------------

    private fun buildSetup(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
            fitsSystemWindows = true
        }
        root.addView(header("Setup", { showControl() }, null))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }

        val hasIr = ir?.hasIrEmitter() == true
        val st = label(
            if (hasIr) "IR emitter ready ✓" else "No IR emitter on this phone ✗",
            14f, if (hasIr) Color.parseColor("#2E7D32") else colorPower, false
        ).apply { setPadding(dp(4), 0, dp(4), dp(12)) }
        statusView = st
        content.addView(st)

        // Address
        val addrCard = card()
        addrCard.addView(label("Address (hex)", 16f, textDark, true))
        addrCard.addView(label("Two hex digits, for example 00 or 04. Saved automatically.", 12f, colorMuted, false)
            .apply { setPadding(0, dp(2), 0, dp(8)) })
        val addr = EditText(this).apply {
            setText(prefs.getString("address", "00"))
            setTextColor(textDark)
            textSize = 18f
            gravity = Gravity.CENTER
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(2))
            background = rounded(Color.parseColor("#F0F0F3"), 12)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    prefs.edit().putString("address", s?.toString() ?: "00").apply()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        addrCard.addView(addr, LinearLayout.LayoutParams(dp(96), dp(48)))
        content.addView(addrCard)

        // Code finder
        val finder = card()
        finder.addView(label("Find the codes", 16f, textDark, true))
        finder.addView(label(
            "Point the phone at the TV and press Start scan. When the TV reacts press Stop, " +
                "step back with − / + and press Send until you find the exact code, then save it to a key.",
            12f, colorMuted, false
        ).apply { setPadding(0, dp(2), 0, dp(8)) })

        val stepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stepRow.addView(styled("−", colorNeutral, textDark) { stopScan(); setCurrent(current - 1) },
            LinearLayout.LayoutParams(dp(64), dp(48)))
        val ct = label("0x00", 28f, textDark, true).apply { gravity = Gravity.CENTER }
        codeText = ct
        stepRow.addView(ct, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stepRow.addView(styled("+", colorNeutral, textDark) { stopScan(); setCurrent(current + 1) },
            LinearLayout.LayoutParams(dp(64), dp(48)))
        finder.addView(stepRow)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sendBtn = styled("Send", colorNeutral, textDark) { send(current) }
        val sb = styled("Start scan", colorAccent, Color.WHITE) {
            if (scanning) stopScan() else startScan()
        }
        scanBtn = sb
        val lp = { LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), dp(8), dp(4), dp(4)) } }
        actions.addView(sendBtn, lp())
        actions.addView(sb, lp())
        finder.addView(actions)

        finder.addView(styled("Save this code to a key…", colorAccent, Color.WHITE) { saveToKeyDialog() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                setMargins(dp(4), dp(4), dp(4), 0)
            })
        content.addView(finder)

        // Saved codes
        val saved = card()
        saved.addView(label("Saved codes", 16f, textDark, true))
        saved.addView(label("Tap a row to type its code by hand.", 12f, colorMuted, false)
            .apply { setPadding(0, dp(2), 0, dp(4)) })
        codeViews.clear()
        for (name in names) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { askCode(name) }
            }
            r.addView(label(name, 15f, textDark, false),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val cv = label("0x%02X".format(cmdOf(name)), 15f, colorAccent, true)
            codeViews[name] = cv
            r.addView(cv)
            saved.addView(r)
        }
        content.addView(saved)

        content.addView(styled("Reset all codes", Color.TRANSPARENT, colorMuted) { resetDialog() })

        root.addView(ScrollView(this).apply { addView(content) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setCurrent(current)
        return root
    }

    // ================= UI helpers =================

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean) = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Color.WHITE, 16)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(12)) }
    }

    private fun styled(caption: String, bg: Int, fg: Int, onClick: () -> Unit): Button = Button(this).apply {
        text = caption
        setTextColor(fg)
        textSize = 15f
        transformationMethod = null
        stateListAnimator = null
        background = rounded(bg, 14)
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    private fun header(title: String, onBack: () -> Unit, onAction: (() -> Unit)?): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val back = RemoteKey(this, "arrowleft", textDark)
        back.setOnClickListener { onBack() }
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        bar.addView(label(title, 20f, textDark, true).apply { setPadding(dp(12), 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (onAction != null) {
            val info = RemoteKey(this, "info", textDark)
            info.setOnClickListener { onAction() }
            bar.addView(info, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        return bar
    }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        for (v in views) {
            r.addView(v, LinearLayout.LayoutParams(dp(70), dp(70)).apply {
                setMargins(dp(12), dp(11), dp(12), dp(11))
            })
        }
        return r
    }

    private fun circleKey(
        kind: String, tint: Int, name: String?,
        bg: Int = Color.WHITE, elev: Int = 5
    ): RemoteKey {
        val k = RemoteKey(this, kind, tint)
        k.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg) }
        if (elev > 0) k.elevation = dp(elev).toFloat()
        if (name != null) attachPress(k, name, false)
        return k
    }

    @Suppress("ClickableViewAccessibility")
    private fun attachPress(v: View, name: String, repeat: Boolean) {
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.alpha = 0.6f
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    repeater?.let { handler.removeCallbacks(it) }
                    repeater = null
                    true
                }
                else -> true
            }
        }
    }

    // ================= Saved codes =================

    private fun cmdOf(name: String): Int = prefs.getInt("cmd_$name", defaults[name] ?: 0)

    private fun saveCmd(name: String, value: Int) {
        prefs.edit().putInt("cmd_$name", value and 0xFF).apply()
        codeViews[name]?.text = "0x%02X".format(cmdOf(name))
    }

    private fun askCode(name: String) {
        val input = EditText(this).apply {
            setText("%02X".format(cmdOf(name)))
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(2))
            selectAll()
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Code for $name (hex)")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val v = input.text.toString().trim().toIntOrNull(16)
                if (v == null) Toast.makeText(this, "Invalid hex value", Toast.LENGTH_SHORT).show()
                else saveCmd(name, v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveToKeyDialog() {
        val items = names.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Save 0x%02X to…".format(current))
            .setItems(items) { _, i ->
                saveCmd(items[i], current)
                Toast.makeText(this, "Saved to ${items[i]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resetDialog() {
        AlertDialog.Builder(this)
            .setTitle("Reset all codes?")
            .setMessage("Every key goes back to its default code.")
            .setPositiveButton("Reset") { _, _ ->
                val e = prefs.edit()
                names.forEach { e.remove("cmd_$it") }
                e.apply()
                names.forEach { codeViews[it]?.text = "0x%02X".format(cmdOf(it)) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ================= Scanning =================

    private fun setCurrent(v: Int) {
        current = ((v % 256) + 256) % 256
        codeText?.text = "0x%02X".format(current)
    }

    private fun startScan() {
        if (ir?.hasIrEmitter() != true) {
            Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        if (current >= 255) setCurrent(0)
        scanning = true
        scanBtn?.text = "Stop"
        scanStep()
    }

    private fun stopScan() {
        scanning = false
        handler.removeCallbacksAndMessages(null)
        scanBtn?.text = "Start scan"
    }

    private fun scanStep() {
        if (!scanning) return
        send(current)
        if (current >= 255) {
            stopScan()
            statusView?.text = "Scan finished"
            return
        }
        handler.postDelayed({
            if (scanning) {
                setCurrent(current + 1)
                scanStep()
            }
        }, 500)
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
                Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            }
            return
        }
        try {
            manager.transmit(38000, nec(currentAddress(), command))
            statusView?.text = "Sent 0x%02X (address 0x%02X)".format(command and 0xFF, currentAddress())
        } catch (e: Exception) {
            Toast.makeText(this, "Send failed: ${e.message}", Toast.LENGTH_SHORT).show()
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

/** A flat, hand-drawn icon (or short text) used for every remote key. */
class RemoteKey(context: Context, private val kind: String, private val tint: Int) : View(context) {

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val big = kind == "up" || kind == "down" || kind == "left" || kind == "right" ||
            kind == "arrowleft" || kind == "info"
        val r = minOf(w, h) * 0.2f * (if (big) 1.25f else 1f)

        stroke.strokeWidth = 2.2f * d
        stroke.color = tint
        fill.color = tint
        textPaint.color = tint

        if (kind.startsWith("t:")) {
            val text = kind.substring(2)
            textPaint.textSize = (if (text.length <= 2) 20f else if (text == "VOL") 17f else 14f) * d
            val y = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(text, cx, y, textPaint)
            return
        }

        when (kind) {
            "source" -> {
                canvas.drawCircle(cx, cy, r * 0.28f, fill)
                for (k in floatArrayOf(0.7f, 1.1f)) {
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
                p.moveTo(cx - r * 1.0f, cy - r * 0.35f)
                p.lineTo(cx - r * 0.45f, cy - r * 0.35f)
                p.lineTo(cx + r * 0.15f, cy - r * 0.85f)
                p.lineTo(cx + r * 0.15f, cy + r * 0.85f)
                p.lineTo(cx - r * 0.45f, cy + r * 0.35f)
                p.lineTo(cx - r * 1.0f, cy + r * 0.35f)
                p.close()
                canvas.drawPath(p, stroke)
                canvas.drawLine(cx - r * 0.9f, cy - r * 1.0f, cx + r * 1.0f, cy + r * 1.0f, stroke)
            }
            "menu" -> {
                for (i in -1..1) {
                    canvas.drawLine(cx - r * 0.9f, cy + i * r * 0.6f, cx + r * 0.9f, cy + i * r * 0.6f, stroke)
                }
            }
            "home" -> {
                val roof = Path()
                roof.moveTo(cx - r * 0.95f, cy - r * 0.05f)
                roof.lineTo(cx, cy - r * 0.9f)
                roof.lineTo(cx + r * 0.95f, cy - r * 0.05f)
                canvas.drawPath(roof, stroke)
                val body = Path()
                body.moveTo(cx - r * 0.7f, cy - r * 0.25f)
                body.lineTo(cx - r * 0.7f, cy + r * 0.9f)
                body.lineTo(cx + r * 0.7f, cy + r * 0.9f)
                body.lineTo(cx + r * 0.7f, cy - r * 0.25f)
                canvas.drawPath(body, stroke)
                val door = Path()
                door.moveTo(cx - r * 0.25f, cy + r * 0.9f)
                door.lineTo(cx - r * 0.25f, cy + r * 0.3f)
                door.lineTo(cx + r * 0.25f, cy + r * 0.3f)
                door.lineTo(cx + r * 0.25f, cy + r * 0.9f)
                canvas.drawPath(door, stroke)
            }
            "back" -> {
                val head = Path()
                head.moveTo(cx - r * 0.55f, cy - r * 0.85f)
                head.lineTo(cx - r * 1.0f, cy - r * 0.35f)
                head.lineTo(cx - r * 0.55f, cy + r * 0.15f)
                canvas.drawPath(head, stroke)
                val q = Path()
                q.moveTo(cx - r * 1.0f, cy - r * 0.35f)
                q.lineTo(cx + r * 0.2f, cy - r * 0.35f)
                q.arcTo(
                    RectF(cx - r * 0.4f, cy - r * 0.35f, cx + r * 0.8f, cy + r * 0.85f),
                    -90f, 180f
                )
                q.lineTo(cx - r * 0.3f, cy + r * 0.85f)
                canvas.drawPath(q, stroke)
            }
            "up", "down", "left", "right" -> {
                val angle = when (kind) {
                    "up" -> 0f
                    "right" -> 90f
                    "down" -> 180f
                    else -> 270f
                }
                canvas.save()
                canvas.rotate(angle, cx, cy)
                val p = Path()
                p.moveTo(cx - r * 0.7f, cy + r * 0.35f)
                p.lineTo(cx, cy - r * 0.35f)
                p.lineTo(cx + r * 0.7f, cy + r * 0.35f)
                canvas.drawPath(p, stroke)
                canvas.restore()
            }
            "minus" -> canvas.drawLine(cx - r * 1.0f, cy, cx + r * 1.0f, cy, stroke)
            "plus" -> {
                canvas.drawLine(cx - r * 1.0f, cy, cx + r * 1.0f, cy, stroke)
                canvas.drawLine(cx, cy - r * 1.0f, cx, cy + r * 1.0f, stroke)
            }
            "arrowleft" -> {
                canvas.drawLine(cx - r * 1.1f, cy, cx + r * 1.1f, cy, stroke)
                val p = Path()
                p.moveTo(cx - r * 0.4f, cy - r * 0.7f)
                p.lineTo(cx - r * 1.1f, cy)
                p.lineTo(cx - r * 0.4f, cy + r * 0.7f)
                canvas.drawPath(p, stroke)
            }
            "info" -> {
                canvas.drawCircle(cx, cy, r * 1.15f, stroke)
                canvas.drawCircle(cx, cy - r * 0.5f, stroke.strokeWidth * 0.6f, fill)
                canvas.drawLine(cx, cy - r * 0.1f, cx, cy + r * 0.6f, stroke)
            }
        }
    }
}
