package com.aipocket.app

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import org.json.JSONArray

/**
 * Хранилище настроек + список провайдеров.
 *
 * Все провайдеры говорят с приложением по OpenAI-совместимому протоколу:
 * POST {baseUrl}/chat/completions, Authorization: Bearer <ключ>, GET {baseUrl}/models.
 */
object Settings {

    private const val FILE = "ai_pocket_settings"

    data class Provider(
        val id: String,
        val name: String,
        val baseUrl: String,
        val models: List<String>,
        val note: String = ""
    )

    val PROVIDERS: List<Provider> = listOf(
        Provider(
            "tokenrouter", "TokenRouter", "https://api.tokenrouter.com/v1",
            listOf(
                "deepseek-v4.1-flash",
                "deepseek-v4.1-flash-thinking",
                "deepseek-v4-flash",
                "deepseek-v4-pro",
                "minimax-3",
                "quimera-3-free",
                "glm-5.3",
                "openai/gpt-5.4-mini",
                "anthropic/claude-sonnet-4.5"
            ),
            "Один ключ и один OpenAI-совместимый эндпоинт на 50+ моделей (текст, код, изображения). " +
                "Ключ: tokenrouter.com → Console → API Keys. У deepseek-v4.1-flash есть уровни размышления " +
                "(нет/низкий/средний/высокий) и распознавание фото. Если id модели отличается — нажми " +
                "«Загрузить модели» или впиши руками."
        ),
        Provider(
            "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
            listOf("openrouter/auto", "anthropic/claude-sonnet-4.5", "deepseek/deepseek-chat"),
            "Агрегатор моделей, есть бесплатные варианты с суффиксом :free"
        ),
        Provider("openai", "OpenAI", "https://api.openai.com/v1", listOf("gpt-4o-mini", "gpt-4o")),
        Provider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner")),
        Provider("groq", "Groq", "https://api.groq.com/openai/v1", listOf("llama-3.3-70b-versatile")),
        Provider("mistral", "Mistral", "https://api.mistral.ai/v1", listOf("mistral-small-latest", "mistral-large-latest")),
        Provider(
            "ollama", "Ollama / LM Studio (свой сервер)", "http://192.168.1.10:11434/v1",
            listOf("qwen2.5-coder:7b", "llama3.1:8b"),
            "Локальный сервер в Wi-Fi сети, http разрешён"
        ),
        Provider("custom", "Другой (OpenAI-совместимый)", "", emptyList(), "Впиши Base URL вручную")
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun providerId(ctx: Context) = sp(ctx).getString("provider", "tokenrouter") ?: "tokenrouter"

    fun provider(ctx: Context): Provider =
        PROVIDERS.firstOrNull { it.id == providerId(ctx) } ?: PROVIDERS[0]

    fun setProvider(ctx: Context, id: String) {
        val p = PROVIDERS.firstOrNull { it.id == id } ?: return
        val e = sp(ctx).edit()
        e.putString("provider", id)
        e.putString("base_url", p.baseUrl)
        if (p.models.isNotEmpty()) {
            val known = cachedModels(ctx, p.id)
            if (known.isEmpty()) e.putString("model", p.models[0])
            if (!known.contains(model(ctx))) e.putString("model", p.models[0])
        }
        e.apply()
    }

    fun baseUrl(ctx: Context): String {
        val stored = sp(ctx).getString("base_url", "")?.trim().orEmpty()
        return stored.ifEmpty { provider(ctx).baseUrl }
    }

    fun setBaseUrl(ctx: Context, v: String) = sp(ctx).edit().putString("base_url", v.trim()).apply()

    fun apiKey(ctx: Context): String = sp(ctx).getString("api_key", "")?.trim().orEmpty()
    fun setApiKey(ctx: Context, v: String) = sp(ctx).edit().putString("api_key", v.trim()).apply()

    fun model(ctx: Context): String {
        val m = sp(ctx).getString("model", "")?.trim().orEmpty()
        val p = provider(ctx)
        if (m.isNotEmpty()) return m
        if (p.id == "tokenrouter") {
            val opts = modelOptions(ctx)
            opts.firstOrNull { it.contains("deepseek-v4.1-flash", true) }?.let { return it }
        }
        return p.models.firstOrNull() ?: ""
    }

    fun setModel(ctx: Context, v: String) = sp(ctx).edit().putString("model", v.trim()).apply()

    fun temperature(ctx: Context) = sp(ctx).getFloat("temperature", 0.7f).toDouble()
    fun setTemperature(ctx: Context, v: Double) = sp(ctx).edit().putFloat("temperature", v.toFloat()).apply()

    fun maxTokens(ctx: Context) = sp(ctx).getInt("max_tokens", 2048)
    fun setMaxTokens(ctx: Context, v: Int) = sp(ctx).edit().putInt("max_tokens", v).apply()

    fun stream(ctx: Context) = sp(ctx).getBoolean("stream", true)
    fun setStream(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("stream", v).apply()

    fun vision(ctx: Context) = sp(ctx).getBoolean("vision", true)

    val defaultChatPrompt =
        "Ты — AI Pocket, дружелюбный ИИ-ассистент в телефоне. Отвечай на языке пользователя " +
            "(обычно русский), по делу, без воды. Оформляй ответ markdown'ом: заголовки, списки, " +
            "код в блоках ```язык```. Если пользователь прислал фото или файл — внимательно их разбирай."

    val defaultCodePrompt =
        "Ты — старший разработчик в мобильной IDE. Пользователь присылает файл проекта, " +
            "иногда выделенный фрагмент, и задачу. Правила: 1) Кратко объясни, что делаешь (2–4 строки). " +
            "2) Любой код, который нужно вставить, возвращай ровно в ОДНОМ блоке ``` с полным заменяемым " +
            "фрагментом, без многоточий и «...остальное без изменений». 3) Не меняй то, о чём не просили. " +
            "4) Учитывай язык файла и его импорты. Отвечай по-русски."

    fun chatSystem(ctx: Context): String =
        sp(ctx).getString("chat_system", defaultChatPrompt) ?: defaultChatPrompt

    fun setChatSystem(ctx: Context, v: String) = sp(ctx).edit().putString("chat_system", v).apply()

    fun codeSystem(ctx: Context): String =
        sp(ctx).getString("code_system", defaultCodePrompt) ?: defaultCodePrompt

    fun setCodeSystem(ctx: Context, v: String) = sp(ctx).edit().putString("code_system", v).apply()

    /** 0 = системная, 1 = светлая, 2 = тёмная */
    fun theme(ctx: Context) = sp(ctx).getInt("theme", 0)
    fun setTheme(ctx: Context, v: Int) {
        sp(ctx).edit().putInt("theme", v).apply()
        AppCompatDelegate.setDefaultNightMode(nightMode(ctx))
    }

    fun nightMode(ctx: Context): Int = when (theme(ctx)) {
        1 -> AppCompatDelegate.MODE_NIGHT_NO
        2 -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    fun codeFont(ctx: Context) = sp(ctx).getFloat("code_font", 13f)
    fun setCodeFont(ctx: Context, v: Float) = sp(ctx).edit().putFloat("code_font", v).apply()

    fun startTab(ctx: Context) = sp(ctx).getInt("start_tab", 0)
    fun setStartTab(ctx: Context, v: Int) = sp(ctx).edit().putInt("start_tab", v).apply()

    fun lastChat(ctx: Context) = sp(ctx).getString("last_chat", "") ?: ""
    fun setLastChat(ctx: Context, v: String) = sp(ctx).edit().putString("last_chat", v).apply()

    fun lastCodeFile(ctx: Context) = sp(ctx).getString("last_code_file", "") ?: ""
    fun setLastCodeFile(ctx: Context, v: String) = sp(ctx).edit().putString("last_code_file", v).apply()

    /** 0 = обе панели, 1 = только редактор, 2 = только агент */
    fun codeFocus(ctx: Context) = sp(ctx).getInt("code_focus", 0)
    fun setCodeFocus(ctx: Context, v: Int) = sp(ctx).edit().putInt("code_focus", v).apply()

    fun lineNumbers(ctx: Context) = sp(ctx).getBoolean("line_numbers", true)
    fun setLineNumbers(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("line_numbers", v).apply()

    fun cachedModels(ctx: Context, providerId: String): List<String> {
        val raw = sp(ctx).getString("models_$providerId", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveModels(ctx: Context, providerId: String, models: List<String>) {
        val arr = JSONArray()
        models.forEach { arr.put(it) }
        sp(ctx).edit().putString("models_$providerId", arr.toString()).apply()
    }

    /** Список моделей, доступный в UI: кэш + встроенные подсказки. */
    fun modelOptions(ctx: Context): List<String> {
        val p = provider(ctx)
        val cached = cachedModels(ctx, p.id)
        return (cached + p.models).distinct()
    }

    fun keyRequired(ctx: Context): Boolean = provider(ctx).id != "ollama"

    // ---------------- уровни размышления ----------------

    val REASONING = listOf("none", "low", "medium", "high")
    val REASONING_LABELS = listOf("не думать", "низкий", "средний", "высокий")

    /** "" = не отправлять ничего, иначе "low"|"medium"|"high". */
    fun reasoning(ctx: Context): String = sp(ctx).getString("reasoning", "low") ?: "low"

    fun setReasoning(ctx: Context, v: String) =
        sp(ctx).edit().putString("reasoning", if (REASONING.contains(v)) v else "").apply()

    fun reasoningLabel(ctx: Context): String {
        val idx = REASONING.indexOf(reasoning(ctx))
        return if (idx < 0) "не думать" else REASONING_LABELS[idx]
    }

    // ---------------- папки телефона (SAF) ----------------

    data class Tree(val label: String, val uri: String, val flags: Int)

    fun trees(ctx: Context): List<Tree> {
        val raw = sp(ctx).getString("trees", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri", "")
                if (uri.isBlank()) return@mapNotNull null
                Tree(o.optString("label", "папка"), uri, o.optInt("mode", 1))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeTrees(ctx: Context, list: List<Tree>) {
        val arr = JSONArray()
        for (t in list) {
            val o = org.json.JSONObject()
            o.put("label", t.label)
            o.put("uri", t.uri)
            o.put("mode", t.flags)
            arr.put(o)
        }
        sp(ctx).edit().putString("trees", arr.toString()).apply()
    }

    fun addTree(ctx: Context, label: String, uri: String, modeFlags: Int): Boolean {
        val clean = label.trim().ifBlank { "папка" }
        if (clean.contains('/')) return false
        val list = trees(ctx).toMutableList()
        if (list.any { it.uri == uri }) return false
        if (list.any { it.label.equals(clean, true) }) return false
        if (list.size >= 8) return false
        list.add(Tree(clean, uri, modeFlags))
        writeTrees(ctx, list)
        return true
    }

    fun removeTree(ctx: Context, label: String) {
        writeTrees(ctx, trees(ctx).filterNot { it.label == label })
    }

    fun clearTrees(ctx: Context) = writeTrees(ctx, emptyList())

    // ---------------- агент ----------------

    val defaultAgentPrompt =
        "Ты — AI Pocket, ИИ-агент разработки прямо в телефоне пользователя. У тебя есть доступ к папкам " +
            "телефона и ты умеешь выполнять действия с файлами через инструменты. Правила: " +
            "1) Не выдумывай содержимое файлов — сначала прочитай их инструментом. " +
            "2) Пути указывай в формате метка/относительный/путь (например проект/app/src/Main.kt или Загрузки/notes.txt); " +
            "если метки нет — считается папкой проекта. " +
            "3) Большие задачи делай пошагово: посмотри структуру → прочитай нужное → измени → проверь. " +
            "4) После правок кратко говори, что и в каком файле изменил. " +
            "5) Если не хватает доступа к папке — скажи, как его выдать (⚙ → «Папки для агента»). " +
            "6) Отвечай на языке пользователя (обычно русский), код оформляй блоками ```язык```. " +
            "7) Новые проекты начинай со scaffold_project, а потом наполняй файлами. " +
            "8) Для поиска фактов, версий библиотек и документации используй web_search и web_fetch — не угадывай."

    fun agentSystem(ctx: Context): String =
        sp(ctx).getString("agent_system", defaultAgentPrompt) ?: defaultAgentPrompt

    fun setAgentSystem(ctx: Context, v: String) = sp(ctx).edit().putString("agent_system", v).apply()

    fun agentMaxSteps(ctx: Context): Int = sp(ctx).getInt("agent_steps", 8)
    fun setAgentMaxSteps(ctx: Context, v: Int) = sp(ctx).edit().putInt("agent_steps", v.coerceIn(1, 20)).apply()

    /** Агент может создавать/править/удалять файлы. Выключено = только чтение. */
    fun agentWrite(ctx: Context): Boolean = sp(ctx).getBoolean("agent_write", true)
    fun setAgentWrite(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("agent_write", v).apply()

    fun lastCodeChat(ctx: Context): String = sp(ctx).getString("last_code_chat", "") ?: ""
    fun setLastCodeChat(ctx: Context, v: String) = sp(ctx).edit().putString("last_code_chat", v).apply()

    /** Корень по умолчанию, если модель не указала метку. "" = «проект». */
    fun agentRoot(ctx: Context): String = sp(ctx).getString("agent_root", "") ?: ""
    fun setAgentRoot(ctx: Context, v: String) = sp(ctx).edit().putString("agent_root", v.trim()).apply()
}
