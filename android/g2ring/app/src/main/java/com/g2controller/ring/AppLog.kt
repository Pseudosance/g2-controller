package com.g2controller.ring

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** In-app log shown on screen (and in logcat under "G2Ring"). */
object AppLog {
    private val lines = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    var listener: ((String) -> Unit)? = null

    @Synchronized fun add(msg: String) {
        Log.i("G2Ring", msg)
        lines.addLast("${fmt.format(Date())} $msg")
        while (lines.size > 200) lines.removeFirst()
        val text = lines.reversed().joinToString("\n")
        main.post { listener?.invoke(text) }
    }

    @Synchronized fun text() = lines.reversed().joinToString("\n")
}
