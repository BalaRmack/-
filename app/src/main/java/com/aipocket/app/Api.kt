package com.aipocket.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Минимальный клиент OpenAI-совместимого API на HttpURLConnection.
 * Никаких сторонних зависимостей — меньше шансов, что сборка или работа «поедут».
 */
class Api {

    class Cancel {
        @Volatile
        var cancelled = false
        @Volatile
        var conn: HttpURLConnection? = null

        fun cancel() {
            cancelled = true
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                /* ignore */
            }
        }
    }

    class Options(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val temperature: Double,
        val maxTokens: Int,
        val stream: Boolean,
        /** "low"|"medium"|"high" — поле reasoning_effort; пусто — не отправлять. */
        val reasoning: String = ""
    )

    /** Вызов инструмента, который модель попросила выполнить. */
    class ToolCall(val id: String, val name: String, val args: String)

    interface Callback {
        fun onStart() {}
        fun onDelta(delta: String) {}
        fun onDone(fullText: String) {}
        fun onError(message: String, partialText: String) {}
    }

    companion object {

        fun chatUrl(base: String): String {
            val b = base.trim().trimEnd('/')
            if (b.isEmpty()) return ""
            return when {
                b.endsWith("/chat/completions") -> b
                b.endsWith("/responses") -> b
                b.matches(Regex(".*/v\\d+")) -> "$b/chat/completions"
                else -> "$b/v1/chat/completions"
            }
        }

        fun modelsUrl(base: String): String {
            val chat = chatUrl(base)
            if (chat.isEmpty()) return ""
            val b = if (chat.endsWith("/chat/completions")) chat.removeSuffix("/chat/completions") else chat.substringBeforeLast('/')
            return "$b/models"
        }

        private fun readAll(stream: java.io.InputStream?): String {
            if (stream == null) return ""
            return try {
                stream.readBytes().toString(StandardCharsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
        }

        private fun humanError(raw: String, code: Int): String {
            val msg = try {
                val o = JSONObject(raw)
                o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: o.optString("message").takeIf { it.isNotBlank() }
                    ?: o.optString("error").takeIf { it.isNotBlank() }
                    ?: raw
            } catch (e: Exception) {
                raw
            }
            val clean = msg.replace('\n', ' ').trim()
            val short = if (clean.length > 480) clean.substring(0, 480) + "…" else clean
            return when {
                code == 401 || code == 403 -> "Ключ не подошёл (HTTP $code). Проверь API-ключ в настройках. $short"
                code == 404 -> "Не нашёл эндпоинт (HTTP 404). Проверь Base URL. $short"
                code == 429 -> "Лимит/закончился баланс (HTTP 429). $short"
                code in 500..599 -> "Проблема на стороне сервиса (HTTP $code). $short"
                short.isEmpty() -> "HTTP $code"
                else -> short
            }
        }

        /** content может быть строкой или массивом частей (мультимодальный ответ). */
        fun textOf(obj: JSONObject): String {
            val choices = obj.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val c0 = choices.optJSONObject(0)
                if (c0 != null) {
                    val msg = c0.optJSONObject("message")
                    if (msg != null) {
                        val s = contentToString(msg.opt("content"))
                        if (s.isNotEmpty()) return s
                    }
                    val t = c0.optString("text", "")
                    if (t.isNotEmpty()) return t
                    val delta = c0.optJSONObject("delta")
                    if (delta != null) {
                        val ds = contentToString(delta.opt("content"))
                        if (ds.isNotEmpty()) return ds
                    }
                }
            }
            val top = contentToString(obj.opt("content"))
            if (top.isNotEmpty()) return top
            return obj.optString("text", "")
        }

        private fun contentToString(node: Any?): String = when (node) {
            is String -> node
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until node.length()) {
                    val part = node.optJSONObject(i) ?: continue
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append(t)
                    }
                }
                sb.toString()
            }
            else -> ""
        }

        fun imagePart(dataUrl: String): JSONObject {
            val url = JSONObject()
            url.put("url", dataUrl)
            val part = JSONObject()
            part.put("type", "image_url")
            part.put("image_url", url)
            return part
        }

        fun textPart(text: String): JSONObject {
            val part = JSONObject()
            part.put("type", "text")
            part.put("text", text)
            return part
        }
    }

    fun send(opts: Options, messages: JSONArray, cb: Callback): Cancel {
        val cancel = Cancel()
        Bg.run {
            val full = StringBuilder()
            var conn: HttpURLConnection? = null
            try {
                val url = chatUrl(opts.baseUrl)
                if (url.isEmpty()) throw ApiException("Не задан Base URL провайдера")
                Bg.ui { cb.onStart() }
                conn = open(url, opts.apiKey, "POST")
                conn.doOutput = true
                cancel.conn = conn

                val body = JSONObject()
                body.put("model", opts.model)
                body.put("messages", messages)
                if (opts.temperature >= 0) body.put("temperature", opts.temperature)
                if (opts.maxTokens > 0) body.put("max_tokens", opts.maxTokens)
                if (opts.stream) body.put("stream", true)

                conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }

                val code = conn.responseCode
                if (code !in 200..299) {
                    throw ApiException(humanError(readAll(conn.errorStream), code))
                }
                val ctype = conn.contentType.orEmpty().lowercase()
                val streaming = opts.stream && ctype.contains("event-stream")
                conn.inputStream.use { input ->
                    val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))
                    if (streaming) {
                        while (true) {
                            if (cancel.cancelled) break
                            val line = reader.readLine() ?: break
                            val l = line.trim()
                            if (!l.startsWith("data:")) continue
                            val payload = l.removePrefix("data:").trim()
                            if (payload.isEmpty() || payload == "[DONE]") {
                                if (payload == "[DONE]") break
                                continue
                            }
                            val obj: JSONObject? = try {
                                JSONObject(payload)
                            } catch (e: Exception) {
                                null
                            }
                            if (obj == null) continue

                            val delta = textOf(obj)
                            if (delta.isNotEmpty()) {
                                full.append(delta)
                                Bg.ui { cb.onDelta(delta) }
                            }
                        }
                    } else {
                        val raw = readAll(input)
                        val obj = try {
                            JSONObject(raw)
                        } catch (e: Exception) {
                            throw ApiException("Сервис вернул не JSON: ${raw.take(200)}")
                        }
                        val text = textOf(obj)
                        full.append(text)
                        Bg.ui { cb.onDelta(text) }
                    }
                }
                Bg.ui { cb.onDone(full.toString()) }
            } catch (t: Throwable) {
                if (cancel.cancelled) {
                    Bg.ui { cb.onDone(full.toString()) }
                } else {
                    val msg = when (t) {
                        is ApiException -> t.message ?: "Ошибка запроса"
                        is java.net.SocketTimeoutException -> "Таймаут: сервис не ответил вовремя"
                        is java.net.UnknownHostException -> "Нет интернета или домен не находится"
                        is java.io.IOException -> "Сеть недоступна: ${t.message}"
                        else -> t.message ?: t.javaClass.simpleName
                    }
                    Bg.ui { cb.onError(msg, full.toString()) }
                }
            } finally {
                try {
                    conn?.disconnect()
                } catch (e: Exception) {
                    /* ignore */
                }
                cancel.conn = null
            }
        }
        return cancel
    }


    interface AgentCallback {
        fun onStart() {}
        fun onDelta(delta: String) {}
        fun onDone(text: String, calls: List<ToolCall>)
        fun onError(message: String, partialText: String)
    }

    /**
     * Запрос с инструментами (OpenAI-совместимые tools/tool_calls).
     * Если провайдер их не переваривает — автоматически повторяем без tools,
     * и тогда агентские действия разбираются из текста ответа (фолбэк-протокол).
     */
    fun sendAgent(opts: Options, messages: JSONArray, tools: JSONArray?, cb: AgentCallback): Cancel {
        val cancel = Cancel()
        Bg.run {
            var useTools = tools != null && tools.length() > 0
            var useReasoning = opts.reasoning.isNotBlank() && !opts.reasoning.equals("none", true)
            var attempt = 0
            while (true) {
                attempt++
                val text = StringBuilder()
                val calls = ArrayList<ToolCall>()
                var conn: HttpURLConnection? = null
                try {
                    val url = chatUrl(opts.baseUrl)
                    if (url.isEmpty()) throw ApiException("Не задан Base URL провайдера")
                    if (attempt == 1) Bg.ui { cb.onStart() }
                    conn = open(url, opts.apiKey, "POST")
                    conn.doOutput = true
                    cancel.conn = conn

                    val body = JSONObject()
                    body.put("model", opts.model)
                    body.put("messages", messages)
                    if (opts.temperature >= 0) body.put("temperature", opts.temperature)
                    if (opts.maxTokens > 0) body.put("max_tokens", opts.maxTokens)
                    if (opts.stream) body.put("stream", true)
                    if (useTools && tools != null) {
                        body.put("tools", tools)
                        body.put("tool_choice", "auto")
                    }
                    if (useReasoning) body.put("reasoning_effort", opts.reasoning)

                    conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }

                    val code = conn.responseCode
                    if (code !in 200..299) throw ApiException(humanError(readAll(conn.errorStream), code))

                    val ctype = conn.contentType.orEmpty().lowercase()
                    val streaming = opts.stream && ctype.contains("event-stream")
                    val accums = LinkedHashMap<Int, ToolAccum>()
                    conn.inputStream.use { input ->
                        val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))
                        if (streaming) {
                            while (true) {
                                if (cancel.cancelled) break
                                val line = reader.readLine() ?: break
                                val l = line.trim()
                                if (!l.startsWith("data:")) continue
                                val payload = l.removePrefix("data:").trim()
                                if (payload.isEmpty() || payload == "[DONE]") {
                                    if (payload == "[DONE]") break
                                    continue
                                }
                                val obj = try {
                                    JSONObject(payload)
                                } catch (e: Exception) {
                                    null
                                } ?: continue
                                val choices = obj.optJSONArray("choices")
                                val c0 = if (choices != null && choices.length() > 0) choices.optJSONObject(0) else null
                                val delta = c0?.optJSONObject("delta")
                                if (delta != null) {
                                    val piece = contentToString(delta.opt("content"))
                                    if (piece.isNotEmpty()) {
                                        text.append(piece)
                                        Bg.ui { if (!cancel.cancelled) cb.onDelta(piece) }
                                    }
                                    val tcs = delta.optJSONArray("tool_calls")
                                    if (tcs != null) {
                                        for (i in 0 until tcs.length()) {
                                            val t = tcs.optJSONObject(i) ?: continue
                                            val idx = t.optInt("index", accums.size)
                                            val acc = accums.getOrPut(idx) { ToolAccum() }
                                            val id = t.optString("id", "")
                                            if (id.isNotBlank() && id != "null") acc.id = id
                                            val fn = t.optJSONObject("function")
                                            if (fn != null) {
                                                val nm = fn.optString("name", "")
                                                if (nm.isNotBlank() && nm != "null") acc.name += nm
                                                val ar = fn.optString("arguments", "")
                                                if (ar.isNotEmpty()) acc.args.append(ar)
                                            }
                                        }
                                    }
                                } else {
                                    val alt = textOf(obj)
                                    if (alt.isNotEmpty() && alt != text.toString()) {
                                        text.append(alt)
                                        Bg.ui { if (!cancel.cancelled) cb.onDelta(alt) }
                                    }
                                }
                            }
                        } else {
                            val raw = readAll(input)
                            val obj = try {
                                JSONObject(raw)
                            } catch (e: Exception) {
                                throw ApiException("Сервис вернул не JSON: " + raw.take(200))
                            }
                            val t = textOf(obj)
                            if (t.isNotEmpty()) {
                                text.append(t)
                                Bg.ui { cb.onDelta(t) }
                            }
                            val msg = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                            val tcs = msg?.optJSONArray("tool_calls")
                            if (tcs != null) {
                                for (i in 0 until tcs.length()) {
                                    val c = tcs.optJSONObject(i) ?: continue
                                    val fn = c.optJSONObject("function") ?: continue
                                    calls.add(
                                        ToolCall(
                                            c.optString("id", "call_" + i),
                                            fn.optString("name", ""),
                                            fn.optString("arguments", "{}")
                                        )
                                    )
                                }
                            }
                        }
                    }
                    for (e in accums.entries) {
                        val v = e.value
                        if (v.name.isBlank()) continue
                        calls.add(
                            ToolCall(
                                if (v.id.isBlank()) "call_" + e.key else v.id,
                                v.name.trim(),
                                v.args.toString().ifBlank { "{}" }
                            )
                        )
                    }
                    if (text.isEmpty() && calls.isEmpty() && !cancel.cancelled) {
                        throw ApiException("Модель вернула пустой ответ. Попробуй другую модель или отключи reasoning.")
                    }
                    Bg.ui { cb.onDone(text.toString(), calls) }
                    break
                } catch (t: Throwable) {
                    if (cancel.cancelled) {
                        Bg.ui { cb.onDone(text.toString(), calls) }
                        break
                    }
                    val msg = when (t) {
                        is ApiException -> t.message ?: "Ошибка запроса"
                        is java.net.SocketTimeoutException -> "Таймаут: сервис не ответил вовремя"
                        is java.net.UnknownHostException -> "Нет интернета или домен не находится"
                        is java.io.IOException -> "Сеть недоступна: " + (t.message ?: "")
                        else -> t.message ?: t.javaClass.simpleName
                    }
                    val fresh = text.isEmpty() && calls.isEmpty() && attempt < 4
                    if (fresh && useReasoning) {
                        // ступенька 1: сервис мог не принять reasoning_effort — пробуем без него
                        useReasoning = false
                        continue
                    }
                    if (fresh && useTools) {
                        // ступенька 2: сервис мог не принять tools — тогда агент работает текстовым протоколом
                        useTools = false
                        continue
                    }
                    Bg.ui { cb.onError(msg, text.toString()) }
                    break
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (e: Exception) {
                        /* ignore */
                    }
                    cancel.conn = null
                }
            }
        }
        return cancel
    }

    fun loadModels(baseUrl: String, apiKey: String, onResult: (List<String>) -> Unit, onError: (String) -> Unit) {
        Bg.run {
            var conn: HttpURLConnection? = null
            try {
                val url = modelsUrl(baseUrl)
                if (url.isEmpty()) {
                    Bg.ui { onError("Не задан Base URL") }
                    return@run
                }
                conn = open(url, apiKey, "GET")
                val code = conn.responseCode
                if (code !in 200..299) {
                    Bg.ui { onError(humanError(readAll(conn.errorStream), code)) }
                    return@run
                }
                val raw = readAll(conn.inputStream)
                val arr = JSONObject(raw).optJSONArray("data") ?: JSONArray()
                val ids = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", o.optString("model", ""))
                    if (id.isNotBlank() && !ids.contains(id)) ids.add(id)
                }
                ids.sortBy { it.lowercase() }
                Bg.ui { onResult(ids) }
            } catch (t: Throwable) {
                Bg.ui { onError(t.message ?: "Не удалось получить список моделей") }
            } finally {
                try {
                    conn?.disconnect()
                } catch (e: Exception) {
                    /* ignore */
                }
            }
        }
    }

    private fun open(url: String, apiKey: String, method: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 25000
        conn.readTimeout = 180000
        conn.useCaches = false
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("User-Agent", "AI-Pocket/1.0 (Android)")
        if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
        if (url.contains("openrouter")) {
            conn.setRequestProperty("HTTP-Referer", "https://github.com/BalaRmack/-")
            conn.setRequestProperty("X-Title", "AI Pocket")
        }
        conn.doInput = true
        return conn
    }

    fun base64(data: ByteArray): String = Base64.encodeToString(data, Base64.NO_WRAP)
}

private class ApiException(message: String) : RuntimeException(message)

private class ToolAccum {
    var id: String = ""
    var name: String = ""
    val args: StringBuilder = StringBuilder()
}
