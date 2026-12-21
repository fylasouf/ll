<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.TRANSMIT_IR" />
    <uses-feature android:name="android.hardware.consumerir" android:required="false" />

    <application
        android:label="Condor Remote"
        android:theme="@android:style/Theme.Material.Light.DarkActionBar">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>

package com.example.condorremote

import android.app.Activity
import android.content.Context
import android.hardware.ConsumerIrManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {

    private var ir: ConsumerIrManager? = null
    private val handler = Handler(Looper.getMainLooper())
    private var scanning = false
    private lateinit var addressInput: EditText
    private lateinit var status: TextView
    private lateinit var scanBtn: Button

    // NEC commands (placeholder values for testing).
    // Replace them with the correct codes for your TV after using Scan mode.
    private val commands = linkedMapOf(
        "Power" to 0x12, "Mute" to 0x10,
        "Vol +" to 0x1A, "Vol -" to 0x1E,
        "Ch +" to 0x1B, "Ch -" to 0x1F,
        "Up" to 0x40, "Down" to 0x41,
        "Left" to 0x42, "Right" to 0x43,
        "OK" to 0x44, "Back" to 0x45
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ir = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            fitsSystemWindows = true // keeps content out of the status bar area
        }

        status = TextView(this).apply {
            text = if (ir?.hasIrEmitter() == true) "IR emitter detected ✓"
            else "This phone has no IR emitter ✗"
            gravity = Gravity.CENTER
            textSize = 16f
        }
        root.addView(status)

        addressInput = EditText(this).apply {
            hint = "Address (hex), e.g. 00"
            setText("00")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(addressInput)

        val grid = GridLayout(this).apply { columnCount = 2 }
        commands.forEach { (name, cmd) ->
            val b = Button(this).apply {
                text = name
                setOnClickListener { send(cmd) }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            }
            grid.addView(b, lp)
        }
        root.addView(grid)

        // Scan mode: sends commands 0..255 one by one until the TV reacts
        scanBtn = Button(this).apply {
            text = SCAN_START
            setOnClickListener {
                if (scanning) stopScan() else startScan()
            }
        }
        root.addView(scanBtn)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onPause() {
        stopScan()
        super.onPause()
    }

    private fun startScan() {
        if (ir?.hasIrEmitter() != true) {
            Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        scanning = true
        scanBtn.text = SCAN_STOP
        scan(0)
    }

    private fun stopScan() {
        scanning = false
        handler.removeCallbacksAndMessages(null)
        if (::scanBtn.isInitialized) scanBtn.text = SCAN_START
    }

    private fun scan(cmd: Int) {
        if (!scanning) return
        if (cmd > 255) {
            stopScan()
            status.text = "Scan finished"
            return
        }
        send(cmd)
        status.text = "Last command sent: 0x%02X".format(cmd)
        handler.postDelayed({ scan(cmd + 1) }, 400)
    }

    private fun send(command: Int) {
        val manager = ir
        if (manager == null || !manager.hasIrEmitter()) {
            Toast.makeText(this, "No IR emitter on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        val address = addressInput.text.toString().trim().toIntOrNull(16) ?: 0
        try {
            manager.transmit(38000, nec(address, command))
        } catch (e: Exception) {
            Toast.makeText(this, "Send failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // NEC protocol encoder (most common IR protocol), durations in microseconds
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

    companion object {
        private const val SCAN_START = "Start code scan"
        private const val SCAN_STOP = "Stop (when the TV reacts)"
    }
}

plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "1.9.24"
}

android {
    namespace = "com.example.condorremote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.condorremote"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

org.gradle.jvmargs=-Xmx2g
android.useAndroidX=false

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "CondorRemote"

name: Build APK
on:
  push:
  workflow_dispatch:
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17
      - uses: gradle/actions/setup-gradle@v3
        with:
          gradle-version: 8.7
      - run: gradle assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: CondorRemote-apk
          path: build/outputs/apk/debug/*.apk
