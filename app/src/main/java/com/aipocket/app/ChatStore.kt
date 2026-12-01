package com.aipocket.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Одно сообщение в диалоге. */
data class Msg(
    val role: String,
    var text: String,
    val ts: Long = System.currentTimeMillis(),
    val atts: List<Att> = emptyList(),
    var failed: Boolean = false,
    /** код, извлечённый из ответа (для кнопки «Применить») */
    var code: String = "",
    /** правка уже внесена в файл */
    var applied: Boolean = false,
    /** полный промпт, который реально уходил в API (для повторов и истории) */
    var apiText: String = "",
    /** журнал действий агента: по строке на вызов инструмента */
    var toolLog: String = ""
) {
    val isUser: Boolean get() = role == "user"
    val isAi: Boolean get() = role == "assistant"
}

/**
 * Вложение: фото (сжимаем и храним файл) или текстовый файл (храним как текст).
 * file — имя файла в filesDir/attachments, null — если текст лежит прямо в text.
 */
data class Att(
    val name: String,
    val mime: String,
    val image: Boolean,
    val size: Long,
    val file: String?,
    val text: String?
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("name", name)
        o.put("mime", mime)
        o.put("image", image)
        o.put("size", size)
        if (file != null) o.put("file", file)
        if (text != null) o.put("text", text)
        return o
    }

    fun localFile(ctx: Context): File? = file?.let { File(attDir(ctx), it) }?.takeIf { it.exists() }

    /** Превращает вложение в текст/картинку для запроса. */
    fun asPrompt(): String = when {
        image -> ""
        text != null && text.isNotBlank() -> "\n\n--- файл $name ---\n$text\n--- конец файла ---"
        else -> "\n\n(приложен файл $name, ${size} байт — бинарный, содержимое не показано)"
    }

    fun dataUrl(ctx: Context): String? {
        if (!image) return null
        val f = localFile(ctx) ?: return null
        return try {
            val bytes = f.readBytes()
            val mimeOf = if (f.name.endsWith(".png")) "image/png" else "image/jpeg"
            "data:$mimeOf;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        fun attDir(ctx: Context): File = File(ctx.filesDir, "attachments").apply { if (!exists()) mkdirs() }

        fun fromJson(o: JSONObject): Att = Att(
            o.optString("name", "file"),
            o.optString("mime", "application/octet-stream"),
            o.optBoolean("image", false),
            o.optLong("size", 0L),
            if (o.has("file")) o.optString("file") else null,
            if (o.has("text")) o.optString("text") else null
        )
    }
}

/** Информация о диалоге в списке истории. */
data class ThreadInfo(val id: String, val title: String, val count: Int, val time: Long)

/**
 * Хранилище диалогов: каждый диалог — отдельный json-файл в filesDir/chats.
 * Никаких Room/БД — меньше движка в сборке, данные всегда можно прочитать руками.
 */
object ChatStore {

    fun dir(ctx: Context, ns: String = "chats"): File =
        File(ctx.filesDir, ns).apply { if (!exists()) mkdirs() }

    fun newId(): String = "c" + System.currentTimeMillis().toString(36) +
        (100 + Math.round(Math.random() * 800)).toString()

    fun list(ctx: Context, ns: String = "chats"): List<ThreadInfo> {
        val files = dir(ctx, ns).listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                val arr = o.optJSONArray("messages") ?: JSONArray()
                var title = o.optString("title", "")
                if (title.isBlank()) {
                    title = (0 until arr.length())
                        .mapNotNull { arr.optJSONObject(it) }
                        .firstOrNull { it.optString("role") == "user" }
                        ?.optString("text", "")?.preview(48).orEmpty()
                }
                ThreadInfo(f.name.removeSuffix(".json"), title.ifBlank { "Без названия" }, arr.length(), f.lastModified())
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.time }
    }

    fun load(ctx: Context, id: String, ns: String = "chats"): MutableList<Msg> {
        val out = ArrayList<Msg>()
        val f = File(dir(ctx, ns), id + ".json")
        if (!f.exists()) return out
        try {
            val arr = JSONObject(f.readText()).optJSONArray("messages") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val atts = ArrayList<Att>()
                val a = o.optJSONArray("atts")
                if (a != null) {
                    for (j in 0 until a.length()) {
                        val ao = a.optJSONObject(j) ?: continue
                        atts.add(Att.fromJson(ao))
                    }
                }
                out.add(
                    Msg(
                        o.optString("role", "user"),
                        o.optString("text", ""),
                        o.optLong("ts", System.currentTimeMillis()),
                        atts,
                        o.optBoolean("failed", false),
                        toolLog = o.optString("toolLog", "")
                    )
                )
            }
        } catch (e: Exception) {
            /* повреждённый файл — начинаем чистый диалог */
        }
        return out
    }

    fun save(ctx: Context, id: String, msgs: List<Msg>, ns: String = "chats") {
        val arr = JSONArray()
        var title = ""
        for (m in msgs) {
            val o = JSONObject()
            o.put("role", m.role)
            o.put("text", m.text)
            o.put("ts", m.ts)
            o.put("failed", m.failed)
            if (m.toolLog.isNotEmpty()) o.put("toolLog", m.toolLog)
            if (m.atts.isNotEmpty()) {
                val a = JSONArray()
                m.atts.forEach { a.put(it.toJson()) }
                o.put("atts", a)
            }
            arr.put(o)
            if (title.isEmpty() && m.isUser) title = m.text.preview(48)
        }
        val root = JSONObject()
        root.put("id", id)
        root.put("title", title)
        root.put("updatedAt", System.currentTimeMillis())
        root.put("messages", arr)
        try {
            File(dir(ctx, ns), id + ".json").writeText(root.toString())
        } catch (e: Exception) {
            /* ignore */
        }
    }

    fun delete(ctx: Context, id: String, ns: String = "chats") {
        try {
            File(dir(ctx, ns), id + ".json").delete()
        } catch (e: Exception) {
            /* ignore */
        }
    }

    fun wipeAll(ctx: Context) {
        try {
            dir(ctx, "chats").deleteRecursively()
            dir(ctx, "code").deleteRecursively()
            File(ctx.filesDir, "zips").deleteRecursively()
            Att.attDir(ctx).deleteRecursively()
        } catch (e: Exception) {
            /* ignore */
        }
    }

    /** Собираем messages для API из истории, обрезая по объёму символов. */
    fun toApiMessages(ctx: Context, msgs: List<Msg>, system: String, maxChars: Int): JSONArray {
        val out = JSONArray()
        if (system.isNotBlank()) {
            val o = JSONObject()
            o.put("role", "system")
            o.put("content", system)
            out.put(o)
        }
        var budget = maxChars
        val keep = ArrayList<Msg>()
        for (i in msgs.indices.reversed()) {
            val m = msgs[i]
            if (m.text.isBlank() && m.atts.isEmpty()) continue
            val cost = m.text.length + m.atts.sumOf { it.text?.length ?: 0 } + 40
            if (budget - cost < 0 && keep.isNotEmpty()) break
            budget -= cost
            keep.add(0, m)
        }
        for (m in keep) {
            val o = JSONObject()
            o.put("role", if (m.failed) "assistant" else m.role)
            val body = m.text + m.atts.joinToString("") { it.asPrompt() }
            val images = m.atts.filter { it.image }.mapNotNull { it.dataUrl(ctx) }
            if (images.isNotEmpty() && Settings.vision(ctx)) {
                val parts = JSONArray()
                parts.put(Api.textPart(if (body.isBlank()) "Посмотри, пожалуйста, на изображение." else body))
                images.forEach { parts.put(Api.imagePart(it)) }
                o.put("content", parts)
            } else {
                o.put("content", body.ifBlank { "Посмотри приложенные файлы." })
            }
            out.put(o)
        }
        return out
    }
}
