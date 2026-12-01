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
                "minimax-3",
                "quimera-3-free",
                "glm-5.3",
                "deepseek-v4-pro",
                "deepseek-v4-flash",
                "openai/gpt-5.4-mini",
                "anthropic/claude-sonnet-4.5"
            ),
            "Один ключ и один OpenAI-совместимый эндпоинт на 50+ моделей (текст, код, изображения). " +
                "Ключ: tokenrouter.com → Console → API Keys. Бесплатные модели: minimax-3 / quimera-3-free."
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
        return m.ifEmpty { provider(ctx).models.firstOrNull() ?: "" }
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
}
