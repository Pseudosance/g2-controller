package com.g2controller.ring

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var ringMac: EditText
    private lateinit var phoneMac: EditText
    private lateinit var ringStatus: TextView
    private lateinit var startStop: Button
    private lateinit var log: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.POST_NOTIFICATIONS)
        if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(perms, 1)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }

        // ---- Part 1: re-introduce a ring (the Flipper) ----
        col.addView(heading("Fix the ring"))
        col.addView(note("Re-introduces the ring to your glasses, alongside the Even app. Use it when the ring stops connecting. The \"Fix ring\" Quick Settings tile does the same."))
        ringMac = field("Ring address, e.g. 80:E1:26:22:2F:F6 (shown on the Flipper)", Prefs.ringMacText(this))
        col.addView(ringMac)
        col.addView(row(
            button("Introduce ring") { introduce(ringMac, true) },
            button("Forget ring") { introduce(ringMac, false) },
        ))
        col.addView(button("Ring hold = menu") {
            Glasses.setShortcut(this, 2) { r -> toast(r.error ?: "Shortcut set (the Even app resets it when it reconnects)") }
        })

        // ---- Part 2: the phone is the ring ----
        col.addView(heading("Phone as ring (experimental)"))
        col.addView(note("Find this phone's address in Settings → About phone → Bluetooth address. Start the ring, then introduce this phone."))
        phoneMac = field("This phone's Bluetooth address", Prefs.phoneMacText(this))
        col.addView(phoneMac)
        startStop = button("Start ring") { toggleRing() }
        col.addView(row(startStop, button("Introduce this phone") { introduce(phoneMac, true) }))
        ringStatus = note("Ring: ${Ring.status}")
        col.addView(ringStatus)
        col.addView(row(button("▲ Scroll up") { Ring.gesture(Proto.GESTURE_SCROLL_UP) },
            button("▼ Scroll down") { Ring.gesture(Proto.GESTURE_SCROLL_DOWN) }))
        col.addView(row(button("Tap") { Ring.gesture(Proto.GESTURE_TAP) },
            button("Back") { Ring.gesture(Proto.GESTURE_DOUBLE_TAP) },
            button("Menu") { Ring.menu() }))
        col.addView(note("Volume keys scroll while this screen is open."))

        col.addView(heading("Log"))
        log = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; text = AppLog.text() }
        col.addView(log)

        setContentView(ScrollView(this).apply { addView(col) })
        AppLog.listener = { log.text = it }
        Ring.onStatus = { showRing() }
        showRing()
    }

    override fun onDestroy() {
        AppLog.listener = null
        Ring.onStatus = null
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (Ring.running) when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { Ring.gesture(Proto.GESTURE_SCROLL_UP); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { Ring.gesture(Proto.GESTURE_SCROLL_DOWN); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun introduce(field: EditText, connect: Boolean) {
        val mac = Proto.parseMac(field.text.toString()) ?: return toast("Enter an address like 80:E1:26:22:2F:F6")
        if (field === ringMac) Prefs.setRingMac(this, field.text.toString()) else Prefs.setPhoneMac(this, field.text.toString())
        toast("Sending to the left arm…")
        Glasses.introduce(this, mac, connect) { r ->
            toast(when {
                r.error != null -> r.error
                !connect -> "Ring forgotten"
                r.ringConnected == true -> "Ring connected"
                else -> "Glasses accepted it; waiting for the ring to connect"
            })
        }
    }

    private fun toggleRing() {
        if (Ring.running) RingService.stop(this) else {
            Prefs.setPhoneMac(this, phoneMac.text.toString())
            RingService.start(this)
        }
        startStop.postDelayed({ showRing() }, 300)
    }

    private fun showRing() {
        ringStatus.text = "Ring: ${Ring.status}"
        startStop.text = if (Ring.running) "Stop ring" else "Start ring"
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()
    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 20f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(16), 0, dp(4))
    }
    private fun note(s: String) = TextView(this).apply { text = s; textSize = 14f; setPadding(0, dp(4), 0, dp(4)) }
    private fun field(hint: String, value: String) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }
    }
    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }
}
