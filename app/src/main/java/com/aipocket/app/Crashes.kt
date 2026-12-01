package com.aipocket.app

import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * Глобальный перехват падений:_STACK_TRACE сохраняется в файл и показывается
 * при следующем запуске — так можно разобраться с багом, даже если приложение
 * упало сразу на старте.
 */
object Crashes {

    private const val FILE = "crash.txt"
    private const val MAX = 60_000

    fun install(app: android.app.Application) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sb = StringBuilder()
                sb.append("AI Pocket 1.0.0\n")
                sb.append("устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                sb.append(" · Android ").append(Build.VERSION.RELEASE)
                sb.append(" (api ").append(Build.VERSION.SDK_INT).append(")\n")
                sb.append("время: ").append(DateFormat.getDateTimeInstance().format(Date())).append('\n')
                sb.append("поток: ").append(thread.name).append("\n\n")
                sb.append(dump(error))
                File(app.filesDir, FILE).writeText(sb.take(MAX).toString())
            } catch (ignored: Throwable) {
                /* хуже не делаем */
            }
            try {
                prev?.uncaughtException(thread, error)
            } catch (ignored: Throwable) {
            }
        }
    }

    fun dump(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    /** Есть ли свежий отчёт — забирает и удаляет файл. */
    fun take(ctx: Context): String? {
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return null
        return try {
            val text = f.readText()
            f.delete()
            if (text.isBlank()) null else text
        } catch (e: Exception) {
            null
        }
    }

    /** Показывает отчёт с кнопкой «скопировать» — чтобы можно было прислать лог. */
    fun showDialog(ctx: Context, trace: String) {
        val short = if (trace.length > 4000) trace.substring(0, 4000) + "\n…" else trace
        val view = android.widget.ScrollView(ctx)
        val tv = android.widget.TextView(ctx)
        tv.textSize = 11f
        tv.setTypeface(android.graphics.Typeface.MONOSPACE)
        tv.setTextIsSelectable(true)
        val pad = (16 * ctx.resources.displayMetrics.density).toInt()
        tv.setPadding(pad, pad, pad, pad)
        tv.text = short
        view.addView(tv)
        AlertDialog.Builder(ctx)
            .setTitle("Приложение упало — есть отчёт")
            .setView(view)
            .setPositiveButton("Скопировать") { _, _ -> ctx.copyToClipboard("AI Pocket crash", trace) }
            .setNeutralButton("Ещё раз скопировать", null)
            .setNegativeButton("Закрыть", null)
            .show()
    }
}
