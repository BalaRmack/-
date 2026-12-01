package com.aipocket.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Фоновый пул потоков (никаких корутин — сборка должна быть максимально «тупой» и надёжной). */
object Bg {
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "aipocket-bg").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    fun run(task: () -> Unit) {
        pool.execute {
            try {
                task()
            } catch (t: Throwable) {
                Log.e("AI Pocket", "bg task failed", t)
            }
        }
    }

    fun ui(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }
}

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.toast(msg: String) {
    Bg.ui { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
}

fun Context.copyToClipboard(label: String, text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    toast("Скопировано")
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
private val dayFmt = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())

fun formatTime(ts: Long): String = try {
    timeFmt.format(Date(ts))
} catch (e: Exception) {
    ""
}

fun formatDay(ts: Long): String = try {
    dayFmt.format(Date(ts))
} catch (e: Exception) {
    ""
}

fun String.preview(max: Int): String {
    val one = replace('\n', ' ').trim()
    return if (one.length <= max) one else one.substring(0, max) + "…"
}

/** Безопасный парсинг числа из EditText. */
fun String.toIntOr(default: Int): Int = this.trim().toIntOrNull() ?: default
fun String.toDoubleOr(default: Double): Double = this.trim().toDoubleOrNull() ?: default
