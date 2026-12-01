package com.aipocket.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.util.Locale

/** Импорт вложений из SAF (фото и файлы) и подготовка их к отправке. */
object Attach {

    private val textExt = setOf(
        "txt", "md", "markdown", "json", "jsonl", "yaml", "yml", "toml", "ini", "cfg", "conf", "env",
        "xml", "html", "htm", "css", "scss", "less", "js", "mjs", "ts", "jsx", "tsx", "vue", "svelte",
        "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cc", "cpp", "hpp", "cs", "swift", "m",
        "php", "pl", "lua", "r", "dart", "sql", "sh", "bash", "zsh", "fish", "ps1", "gradle", "properties",
        "csv", "tsv", "log", "gitignore", "dockerfile", "makefile", "cmake", "tex", "srt", "vtt", "svg"
    )

    private const val MAX_IMAGE_SIDE = 1160
    private const val MAX_TEXT_CHARS = 90_000
    private const val MAX_BYTES = 40L * 1024 * 1024

    fun isTextish(name: String, mime: String): Boolean {
        if (mime.startsWith("text/")) return true
        if (mime.contains("json") || mime.contains("xml") || mime.contains("yaml") ||
            mime.contains("javascript") || mime.contains("typescript") || mime.contains("csv")
        ) return true
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return textExt.contains(ext) || ext.isEmpty() && mime.isBlank()
    }

    fun langOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "kt", "kts" -> "kotlin"
            "java" -> "java"
            "py" -> "python"
            "js", "mjs" -> "javascript"
            "ts", "tsx" -> "typescript"
            "jsx" -> "javascript"
            "vue", "svelte" -> "html"
            "html", "htm" -> "html"
            "css", "scss", "less" -> "css"
            "json", "jsonl" -> "json"
            "yaml", "yml" -> "yaml"
            "xml" -> "xml"
            "md", "markdown" -> "markdown"
            "go" -> "go"
            "rs" -> "rust"
            "c", "h" -> "c"
            "cc", "cpp", "hpp" -> "cpp"
            "cs" -> "csharp"
            "swift" -> "swift"
            "rb" -> "ruby"
            "php" -> "php"
            "sh", "bash", "zsh", "fish" -> "bash"
            "ps1" -> "powershell"
            "sql" -> "sql"
            "dart" -> "dart"
            "lua" -> "lua"
            "toml", "ini", "cfg", "conf", "properties" -> "ini"
            "gradle" -> "groovy"
            else -> "text"
        }
    }

    fun queryName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) {
                        val v = c.getString(idx)
                        if (v.isNotBlank()) return v
                    }
                }
            }
        } catch (e: Exception) {
            /* ignore */
        }
        val last = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val cleaned = last.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        return if (cleaned.isBlank()) "file" else cleaned.take(80)
    }

    fun querySize(ctx: Context, uri: Uri): Long {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        } catch (e: Exception) {
            /* ignore */
        }
        return 0L
    }

    fun import(ctx: Context, uri: Uri): Att {
        val name = queryName(ctx, uri)
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val declared = querySize(ctx, uri)
        if (declared > MAX_BYTES) {
            throw IllegalArgumentException("Файл «$name» слишком большой (${declared / 1024 / 1024} МБ, максимум 40 МБ)")
        }
        val bytes = try {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } ?: throw IllegalArgumentException("Не удалось прочитать «$name»")

        if (bytes.size.toLong() > MAX_BYTES) {
            throw IllegalArgumentException("Файл «$name» слишком большой (максимум 40 МБ)")
        }

        val looksImage = mime.startsWith("image/") || name.lowercase(Locale.US).let { n ->
            n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp") ||
                n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".heic")
        }

        if (looksImage && !name.lowercase(Locale.US).endsWith(".gif")) {
            val dir = Att.attDir(ctx)
            val id = ChatStore.newId()
            val out = File(dir, "img_$id.jpg")
            val written = writeScaledJpeg(bytes, out)
            if (written) {
                return Att(name, "image/jpeg", true, out.length(), out.name, null)
            }
            // не сумели перекодировать — сохраняем как есть и пробуем отправить исходником
            val raw = File(dir, "img_$id.bin")
            raw.writeBytes(bytes)
            return Att(name, mime.ifBlank { "image/jpeg" }, true, bytes.size.toLong(), raw.name, null)
        }

        if (isTextish(name, mime)) {
            val text = String(bytes, Charsets.UTF_8)
                .replace("\u0000", "")
                .replace("\r\n", "\n")
            val clipped = if (text.length > MAX_TEXT_CHARS) text.substring(0, MAX_TEXT_CHARS) + "\n…(обрезано)" else text
            return Att(name, mime.ifBlank { "text/plain" }, false, bytes.size.toLong(), null, clipped)
        }

        val dir = Att.attDir(ctx)
        val f = File(dir, "f_${ChatStore.newId()}_${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        f.writeBytes(bytes)
        return Att(name, mime.ifBlank { "application/octet-stream" }, false, bytes.size.toLong(), f.name, null)
    }

    fun isArchive(name: String, mime: String): Boolean =
        mime == "application/zip" || mime == "application/x-zip-compressed" ||
            name.lowercase(Locale.US).endsWith(".zip")

    fun isDocx(name: String): Boolean {
        val n = name.lowercase(Locale.US)
        return n.endsWith(".docx") || n.endsWith(".xlsx") || n.endsWith(".pptx") || n.endsWith(".epub")
    }

    /** Архив распаковывается целиком в filesDir/zips/<имя>/ — оттуда его читает агент. */
    fun unpackZip(ctx: Context, uri: Uri, name: String): Pair<File, Int> {
        val safe = name.removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "archive" }
        val dest = File(ctx.filesDir, "zips").apply { if (!exists()) mkdirs() }
        val dir = File(dest, safe.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        try {
            if (dir.exists()) dir.deleteRecursively()
        } catch (e: Exception) {
            /* ignore */
        }
        if (!dir.mkdirs()) throw IllegalArgumentException("Не удалось создать папку для архива")
        val input: InputStream = ctx.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Не удалось прочитать архив")
        val n = input.use { Workspace(ctx).unzip(it, dir, 80_000_000L) }
        if (n == 0) {
            try {
                dir.deleteRecursively()
            } catch (e: Exception) {
                /* ignore */
            }
            throw IllegalArgumentException("Архив пустой или это не zip")
        }
        return dir to n
    }

    private fun writeScaledJpeg(bytes: ByteArray, out: File): Boolean {
        return try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0) return false
            var sample = 1
            val maxSide = maxOf(w, h)
            while (maxSide / sample > MAX_IMAGE_SIDE * 2) sample *= 2
            val dec = BitmapFactory.Options()
            dec.inSampleSize = sample
            dec.inPreferredConfig = Bitmap.Config.ARGB_8888
            val bmp0 = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dec) ?: return false
            val side = maxOf(bmp0.width, bmp0.height)
            val bmp = if (side > MAX_IMAGE_SIDE) {
                val scale = MAX_IMAGE_SIDE.toFloat() / side.toFloat()
                val resized = Bitmap.createScaledBitmap(
                    bmp0,
                    (bmp0.width * scale).toInt().coerceAtLeast(1),
                    (bmp0.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (resized !== bmp0) bmp0.recycle()
                resized
            } else {
                bmp0
            }
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            bmp.recycle()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Уменьшенное превью для показа в пузыре сообщения. */
    fun thumbnail(ctx: Context, a: Att, maxPx: Int): Bitmap? {
        val f = a.localFile(ctx) ?: return null
        return try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.absolutePath, opts)
            var sample = 1
            while (maxOf(opts.outWidth, opts.outHeight) / sample > maxPx * 2) sample *= 2
            val dec = BitmapFactory.Options()
            dec.inSampleSize = sample
            BitmapFactory.decodeFile(f.absolutePath, dec)
        } catch (e: Exception) {
            null
        }
    }
}
