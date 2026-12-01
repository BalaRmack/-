package com.aipocket.app

import android.content.Context
import java.io.File

/** Файлы «проекта» лежат в filesDir/code — их видно в любом файловом менеджере и легко бэкапить. */
object CodeStore {

    fun root(ctx: Context): File = File(ctx.filesDir, "code").apply { if (!exists()) mkdirs() }

    fun normalize(rel: String): String {
        var s = rel.trim().replace('\\', '/').trimStart('/')
        val parts = ArrayList<String>()
        for (part in s.split('/')) {
            if (part.isEmpty() || part == ".") continue
            if (part == "..") {
                if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                continue
            }
            parts.add(part.replace(Regex("[^A-Za-z0-9._ +@#-]"), "_"))
        }
        s = parts.joinToString("/")
        return if (s.isBlank()) "untitled.txt" else s
    }

    fun file(ctx: Context, rel: String): File {
        val clean = normalize(rel)
        val dir = root(ctx)
        val out = File(dir, clean)
        val canon = out.canonicalPath
        if (!canon.startsWith(dir.canonicalPath + File.separator) && canon != dir.canonicalPath) {
            throw IllegalArgumentException("Некорректное имя файла")
        }
        return out
    }

    fun list(ctx: Context): List<String> {
        val dir = root(ctx)
        val out = ArrayList<String>()
        fun walk(d: File, prefix: String) {
            val children = d.listFiles()?.sortedBy { it.name.lowercase() } ?: return
            for (c in children) {
                if (c.isDirectory) walk(c, "$prefix${c.name}/")
                else if (c.isFile) out.add(prefix + c.name)
            }
        }
        walk(dir, "")
        return out.sortedWith(compareBy({ it.count { ch -> ch == '/' } }, { it.lowercase() }))
    }

    fun read(ctx: Context, rel: String): String = try {
        val f = file(ctx, rel)
        if (f.exists()) f.readText(Charsets.UTF_8) else ""
    } catch (e: Exception) {
        ""
    }

    fun write(ctx: Context, rel: String, content: String): Boolean = try {
        val f = file(ctx, rel)
        f.parentFile?.mkdirs()
        f.writeText(content, Charsets.UTF_8)
        true
    } catch (e: Exception) {
        false
    }

    fun exists(ctx: Context, rel: String): Boolean = try {
        file(ctx, rel).exists()
    } catch (e: Exception) {
        false
    }

    fun size(ctx: Context, rel: String): Long = try {
        file(ctx, rel).length()
    } catch (e: Exception) {
        0L
    }

    fun delete(ctx: Context, rel: String) {
        try {
            file(ctx, rel).delete()
        } catch (e: Exception) {
            /* ignore */
        }
    }

    fun rename(ctx: Context, from: String, to: String): String? {
        return try {
            val src = file(ctx, from)
            if (!src.exists()) return null
            val dst = file(ctx, to)
            dst.parentFile?.mkdirs()
            if (dst.exists()) dst.delete()
            if (src.renameTo(dst)) normalize(to) else null
        } catch (e: Exception) {
            null
        }
    }

    fun wipe(ctx: Context) {
        try {
            root(ctx).deleteRecursively()
        } catch (e: Exception) {
            /* ignore */
        }
    }
}
