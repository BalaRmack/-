package com.aipocket.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Веб-поиск и чтение страниц — без ключей, на голых HTTP-эндпоинтах. */
object Web {

    class Hit(val title: String, val url: String, val snippet: String)

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private fun fetch(url: String, timeoutMs: Int = 20000): String {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15000
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "ru,en;q=0.8")
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            if (stream == null) return ""
            val out = ByteArrayOutputStream()
            stream.use { it.copyTo(out, 16 * 1024) }
            return out.toString("UTF-8")
        } catch (e: Exception) {
            return ""
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                /* ignore */
            }
        }
    }

    private fun stripTags(html: String): String = html
        .replace(Regex("(?is)<script.*?</script>"), " ")
        .replace(Regex("(?is)<style.*?</style>"), " ")
        .replace(Regex("(?is)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun decodeUrl(raw: String): String {
        var u = raw
        if (u.startsWith("//")) u = "https:" + u
        // ddg редиректит через /l/?uddg=<encoded>
        val m = Regex("uddg=([^&]+)").find(u)
        if (m != null) {
            try {
                u = java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
            } catch (e: Exception) {
                /* ignore */
            }
        }
        return u
    }

    fun search(query: String, limit: Int = 8): List<Hit> {
        val q = URLEncoder.encode(query, "UTF-8")
        val engines = listOf(
            "https://html.duckduckgo.com/html/?q=$q" to "ddg",
            "https://lite.duckduckgo.com/lite/?q=$q" to "lite",
            "https://www.mojeek.com/search?q=$q" to "mojeek"
        )
        for ((url, kind) in engines) {
            val html = fetch(url)
            if (html.isBlank()) continue
            val hits = parse(html, kind, limit)
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    private fun parse(html: String, kind: String, limit: Int): List<Hit> {
        val out = ArrayList<Hit>()
        val seen = HashSet<String>()
        if (kind == "ddg") {
            val linkRe = Regex("(?is)<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")
            val snipRe = Regex("(?is)<a[^>]*class=\"result__snippet\"[^>]*>(.*?)</a>")
            val snippets = snipRe.findAll(html).map { stripTags(it.groupValues[1]) }.toList()
            var i = 0
            for (m in linkRe.findAll(html)) {
                val u = decodeUrl(m.groupValues[1])
                val t = stripTags(m.groupValues[2])
                if (u.isBlank() || !u.startsWith("http") || t.isBlank()) continue
                if (!seen.add(u)) continue
                out.add(Hit(t, u, snippets.getOrElse(i) { "" }.take(400)))
                i++
                if (out.size >= limit) break
            }
        } else {
            val linkRe = Regex("(?is)<a[^>]*href=\"(http[^\"]+)\"[^>]*>(.*?)</a>")
            val text = stripTags(html)
            for (m in linkRe.findAll(html)) {
                val u = decodeUrl(m.groupValues[1])
                val t = stripTags(m.groupValues[2])
                if (t.isBlank() || t.length < 4) continue
                if (u.contains("duckduckgo.com") || u.contains("mojeek.com") || u.contains("/settings")) continue
                if (!seen.add(u)) continue
                val where = text.indexOf(t)
                val snip = if (where >= 0) text.substring(where + t.length, (where + t.length + 320).coerceAtMost(text.length)).trim() else ""
                out.add(Hit(t, u, snip))
                if (out.size >= limit) break
            }
        }
        return out
    }

    /** Текст страницы: сначала r.jina.ai (чистый markdown), при неудаче — свой рендер HTML. */
    fun readPage(url: String, maxChars: Int = 14000): String {
        val viaReader = fetch("https://r.jina.ai/" + url, 25000)
        if (viaReader.length > 400 && !viaReader.contains("Not Found", true)) {
            return viaReader.take(maxChars)
        }
        val html = fetch(url)
        if (html.isBlank()) return ""
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.let { stripTags(it) }.orEmpty()
        val body = Regex("(?is)<body[^>]*>(.*?)</body>").find(html)?.groupValues?.get(1) ?: html
        val text = body
            .replace(Regex("(?is)<br\\s*/?>"), "\n")
            .replace(Regex("(?is)</(p|div|li|h[1-6]|tr|pre)>"), "\n")
            .let { stripTags(it) }
        val cleaned = text.lines().map { it.trim() }.filter { it.length > 2 }.joinToString("\n")
        return (("Заголовок: " + title + "\n\n") + cleaned).take(maxChars)
    }

    fun httpJson(url: String, body: JSONObject?, headers: Map<String, String>): String {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = if (body == null) "GET" else "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "application/json")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream ?: return "HTTP $code"
            val out = ByteArrayOutputStream()
            stream.use { it.copyTo(out, 16 * 1024) }
            if (code !in 200..399) return "HTTP $code: " + out.toString("UTF-8").take(400)
            return out.toString("UTF-8")
        } catch (e: Exception) {
            return "ошибка сети: " + (e.message ?: "?")
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                /* ignore */
            }
        }
    }

    fun b64(data: ByteArray): String = Base64.encodeToString(data, Base64.NO_WRAP)

    fun hitsToJson(hits: List<Hit>): JSONArray {
        val arr = JSONArray()
        for (h in hits) {
            val o = JSONObject()
            o.put("title", h.title)
            o.put("url", h.url)
            o.put("snippet", h.snippet)
            arr.put(o)
        }
        return arr
    }
}
