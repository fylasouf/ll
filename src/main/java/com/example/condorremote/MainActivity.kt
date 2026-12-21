package com.example.condorremote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {

    private var ir: ConsumerIrManager? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var addressInput: EditText
    private lateinit var status: TextView
    private lateinit var codeText: TextView
    private lateinit var scanBtn: Button
    private val keyButtons = LinkedHashMap<String, Button>()
    private var scanning = false
    private var current = 0

    private val colorBg = Color.parseColor("#121212")
    private val colorKey = Color.parseColor("#2C2C32")
    private val colorAccent = Color.parseColor("#2979FF")
    private val colorPower = Color.parseColor("#E53935")
    private val colorMuted = Color.parseColor("#9E9E9E")

    // Default NEC commands (placeholders). Long-press any key to set its real code,
    // or use the scan tools below to find it. Everything you set is saved automatically.
    private val defaults = linkedMapOf(
        "Power" to 0x12, "Source" to 0x11, "Mute" to 0x10,
        "Vol +" to 0x1A, "Home" to 0x14, "Ch +" to 0x1B,
        "Vol -" to 0x1E, "Menu" to 0x13, "Ch -" to 0x1F,
        "Up" to 0x40, "Left" to 0x42, "OK" to 0x44,
        "Right" to 0x43, "Back" to 0x45, "Down" to 0x41
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        window.statusBarColor = colorBg
        window.navigationBarColor = colorBg

        prefs = getSharedPreferences("ir_prefs", Context.MODE_PRIVATE)
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
            fitsSystemWindows = true
        }

        // Header
        root.addView(label("Condor Remote", 26f, Color.WHITE, true))
        val hasIr = ir?.hasIrEmitter() == true
        status = label(
            if (hasIr) "IR emitter ready ✓" else "No IR emitter on this phone ✗",
            14f, if (hasIr) Color.parseColor("#66BB6A") else colorPower, false
        )
        root.addView(status)

        // Address row
        val addrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(8))
        }
        addrRow.addView(
            label("Address (hex)", 15f, Color.WHITE, false),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        addressInput = EditText(this).apply {
            setText(prefs.getString("address", "00"))
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(2))
            background = rounded(colorKey, 12)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    prefs.edit().putString("address", s?.toString() ?: "00").apply()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        addrRow.addView(addressInput, LinearLayout.LayoutParams(dp(80), dp(48)))
        root.addView(addrRow)

        // Remote keys
        root.addView(keyRow("Power", "Source", "Mute"))
        root.addView(keyRow("Vol +", "Home", "Ch +"))
        root.addView(keyRow("Vol -", "Menu", "Ch -"))
        root.addView(spacer(dp(12)))
        root.addView(keyRow(null, "Up", null))
        root.addView(keyRow("Left", "OK", "Right"))
        root.addView(keyRow("Back", "Down", null))
        root.addView(label("Long-press a key to set its code by hand.", 12f, colorMuted, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        })

        // Code finder
        root.addView(label("Find your codes", 18f, Color.WHITE, true))
        val stepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        stepRow.addView(styled("−", colorKey) { stopScan(); setCurrent(current - 1) },
            LinearLayout.LayoutParams(dp(64), dp(52)))
        codeText = label("0x00", 28f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        stepRow.addView(codeText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stepRow.addView(styled("+", colorKey) { stopScan(); setCurrent(current + 1) },
            LinearLayout.LayoutParams(dp(64), dp(52)))
        root.addView(stepRow)

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sendBtn = styled("Send this code", colorKey) { send(current) }
        scanBtn = styled("Start scan", colorAccent) { if (scanning) stopScan() else startScan() }
        val lp = { LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) } }
        actionRow.addView(sendBtn, lp())
        actionRow.addView(scanBtn, lp())
        root.addView(actionRow)

        root.addView(styled("Save this code to a key…", colorAccent) { saveToKeyDialog() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        root.addView(label(
            "Tip: scan, and when the TV reacts press Stop. Use − / + to step back a few codes " +
                "and press “Send this code” until you find the exact one.",
            12f, colorMuted, false
        ).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) })

        root.addView(styled("Reset all codes", Color.TRANSPARENT) { resetDialog() }.apply {
            setTextColor(colorMuted)
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(colorBg)
            isFillViewport = true
            addView(root)
        })
        setCurrent(0)
    }

    override fun onPause() {
        stopScan()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- UI helpers ----------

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

    private fun spacer(h: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, h)
    }

    private fun styled(caption: String, bg: Int, onClick: () -> Unit): Button = Button(this).apply {
        text = caption
        setTextColor(Color.WHITE)
        textSize = 15f
        transformationMethod = null
        stateListAnimator = null
        background = rounded(bg, 14)
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    private fun keyRow(vararg names: String?): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (n in names) {
            val v: View = if (n == null) View(this) else makeKey(n)
            row.addView(v, LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        return row
    }

    private fun makeKey(name: String): Button {
        val b = styled(name, if (name == "Power") colorPower else colorKey) { send(cmdOf(name)) }
        b.textSize = 13f
        b.setPadding(0, 0, 0, 0)
        b.setOnLongClickListener { askCode(name); true }
        keyButtons[name] = b
        refreshLabel(name)
        return b
    }

    private fun refreshLabel(name: String) {
        keyButtons[name]?.text = "$name\n0x%02X".format(cmdOf(name))
    }

    // ---------- Saved codes ----------

    private fun cmdOf(name: String): Int = prefs.getInt("cmd_$name", defaults[name] ?: 0)

    private fun saveCmd(name: String, value: Int) {
        prefs.edit().putInt("cmd_$name", value and 0xFF).apply()
        refreshLabel(name)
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
        val names = defaults.keys.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Save 0x%02X to…".format(current))
            .setItems(names) { _, i ->
                saveCmd(names[i], current)
                Toast.makeText(this, "Saved to ${names[i]}", Toast.LENGTH_SHORT).show()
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
                defaults.keys.forEach { e.remove("cmd_$it") }
                e.apply()
                defaults.keys.forEach { refreshLabel(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Scanning ----------

    private fun setCurrent(v: Int) {
        current = ((v % 256) + 256) % 256
        codeText.text = "0x%02X".format(current)
    }

    private fun startScan() {
        if (ir?.hasIrEmitter() != true) {
            Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        if (current >= 255) setCurrent(0)
        scanning = true
        scanBtn.text = "Stop"
        scanStep()
    }

    private fun stopScan() {
        scanning = false
        handler.removeCallbacksAndMessages(null)
        if (::scanBtn.isInitialized) scanBtn.text = "Start scan"
    }

    private fun scanStep() {
        if (!scanning) return
        send(current)
        if (current >= 255) {
            stopScan()
            status.text = "Scan finished"
            return
        }
        handler.postDelayed({
            if (scanning) {
                setCurrent(current + 1)
                scanStep()
            }
        }, 500)
    }

    // ---------- IR sending ----------

    private fun currentAddress(): Int =
        (addressInput.text.toString().trim().toIntOrNull(16) ?: 0) and 0xFF

    private fun send(command: Int) {
        val manager = ir
        if (manager == null || !manager.hasIrEmitter()) {
            Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            manager.transmit(38000, nec(currentAddress(), command))
            status.text = "Sent 0x%02X (address 0x%02X)".format(command and 0xFF, currentAddress())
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
