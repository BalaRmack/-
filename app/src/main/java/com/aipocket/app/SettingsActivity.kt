package com.aipocket.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.InputType
import android.util.TypedValue
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import java.util.Locale

class SettingsActivity : AppCompatActivity() {

    private lateinit var providerSpin: Spinner
    private lateinit var providerNote: TextView
    private lateinit var keyField: EditText
    private lateinit var urlField: EditText
    private lateinit var modelField: AutoCompleteTextView
    private lateinit var maxTokensField: EditText
    private lateinit var chatSystemField: EditText
    private lateinit var codeSystemField: EditText
    private lateinit var tempSeek: SeekBar
    private lateinit var tempVal: TextView
    private lateinit var fontSeek: SeekBar
    private lateinit var fontVal: TextView
    private lateinit var streamSwitch: androidx.appcompat.widget.SwitchCompat
    private lateinit var modelsNote: TextView
    private lateinit var agentWriteSwitch: androidx.appcompat.widget.SwitchCompat
    private lateinit var agentSystemField: EditText
    private lateinit var stepsSeek: SeekBar
    private lateinit var stepsVal: TextView
    private lateinit var foldersNote: TextView
    private var pickTree: ActivityResultLauncher<Uri?>? = null
    private var keyVisible = false
    private var suppress = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(R.style.Theme_AIPocket_Settings)
        setContentView(R.layout.activity_settings)

        providerSpin = findViewById(R.id.provider_spin)
        providerNote = findViewById(R.id.provider_note)
        keyField = findViewById(R.id.api_key)
        urlField = findViewById(R.id.base_url)
        modelField = findViewById(R.id.model)
        maxTokensField = findViewById(R.id.max_tokens)
        chatSystemField = findViewById(R.id.chat_system)
        codeSystemField = findViewById(R.id.code_system)
        tempSeek = findViewById(R.id.temp_seek)
        tempVal = findViewById(R.id.temp_val)
        fontSeek = findViewById(R.id.font_seek)
        fontVal = findViewById(R.id.font_val)
        streamSwitch = findViewById(R.id.stream_switch)
        modelsNote = findViewById(R.id.models_note)
        agentWriteSwitch = findViewById(R.id.agent_write_switch)
        agentSystemField = findViewById(R.id.agent_system)
        stepsSeek = findViewById(R.id.steps_seek)
        stepsVal = findViewById(R.id.steps_val)
        foldersNote = findViewById(R.id.agent_folders_note)

        stepsSeek.max = 19
        stepsSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                stepsVal.text = (value + 1).toString()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                Settings.setAgentMaxSteps(this@SettingsActivity, stepsSeek.progress + 1)
            }
        })
        agentWriteSwitch.setOnCheckedChangeListener { _, checked -> Settings.setAgentWrite(this, checked) }
        findViewById<android.view.View>(R.id.btn_reset_agent_prompt).setOnClickListener {
            agentSystemField.setText(Settings.defaultAgentPrompt)
            Settings.setAgentSystem(this, Settings.defaultAgentPrompt)
            toast("Промпт агента сброшен")
        }
        findViewById<android.view.View>(R.id.btn_add_folder).setOnClickListener {
            try {
                pickTree?.launch(null)
            } catch (t: Throwable) {
                toast("Не удалось открыть выбор папки: " + (t.message ?: "?"))
            }
        }
        findViewById<android.view.View>(R.id.btn_reset_folders).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.agent_folders_reset)
                .setMessage("Агент перестанет видеть выбранные папки телефона. Файлы на телефоне не пострадают.")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.del) { _, _ ->
                    for (t in Settings.trees(this)) {
                        try {
                            contentResolver.releasePersistableUriPermission(
                                Uri.parse(t.uri),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            )
                        } catch (e: Exception) {
                            /* ignore */
                        }
                    }
                    Settings.clearTrees(this)
                    Settings.setAgentRoot(this, "")
                    showFolders()
                    toast("доступы отозваны")
                }
                .show()
        }
        pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) grantFolder(uri)
        }

        findViewById<TextView>(R.id.settings_title).text =
            getString(R.string.settings) + " · v" + appVersion()

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btn_eye).setOnClickListener {
            keyVisible = !keyVisible
            keyField.inputType = if (keyVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            keyField.setSelection(keyField.text.length)
            findViewById<ImageButton>(R.id.btn_eye).alpha = if (keyVisible) 1f else 0.45f
        }

        val names = Settings.PROVIDERS.map { it.name }
        providerSpin.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_item, names).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }

        providerSpin.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long
            ) {
                if (suppress) return
                val p = Settings.PROVIDERS[position]
                Settings.setProvider(this@SettingsActivity, p.id)
                if (p.baseUrl.isNotBlank()) urlField.setText(p.baseUrl)
                fillModelField()
                showNote(p)
                toast("Провайдер: " + p.name)
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        modelField.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) (v as AutoCompleteTextView).showDropDown()
        }

        findViewById<android.view.View>(R.id.btn_models).setOnClickListener { loadModels() }
        findViewById<android.view.View>(R.id.btn_test).setOnClickListener { testConnection() }

        tempSeek.max = 200
        tempSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                tempVal.text = String.format(Locale.US, "%.2f", value / 100.0)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                Settings.setTemperature(this@SettingsActivity, tempSeek.progress / 100.0)
            }
        })

        fontSeek.max = 12
        fontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                fontVal.text = (10 + value).toString()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                Settings.setCodeFont(this@SettingsActivity, (10 + fontSeek.progress).toFloat())
            }
        })

        streamSwitch.setOnCheckedChangeListener { _, checked ->
            Settings.setStream(this, checked)
        }

        findViewById<android.view.View>(R.id.btn_wipe).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.wipe)
                .setMessage("Будут удалены все диалоги, прикреплённые фото/файлы и файлы проекта. API-ключ и настройки останутся.")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.del) { _, _ ->
                    ChatStore.wipeAll(this)
                    CodeStore.wipe(this)
                    Settings.setLastChat(this, "")
                    Settings.setLastCodeFile(this, "")
                    toast("Данные удалены")
                }
                .show()
        }

        fillFromPrefs()
        suppress = false
    }

    private fun fillFromPrefs() {
        val idx = Settings.PROVIDERS.indexOfFirst { it.id == Settings.providerId(this) }.coerceAtLeast(0)
        providerSpin.setSelection(idx)
        showNote(Settings.PROVIDERS[idx])
        keyField.setText(Settings.apiKey(this))
        urlField.setText(Settings.baseUrl(this))
        fillModelField()
        maxTokensField.setText(Settings.maxTokens(this).toString())
        chatSystemField.setText(Settings.chatSystem(this))
        codeSystemField.setText(Settings.codeSystem(this))
        tempSeek.progress = (Settings.temperature(this) * 100).toInt()
        tempVal.text = String.format(Locale.US, "%.2f", Settings.temperature(this))
        fontSeek.progress = (Settings.codeFont(this) - 10f).toInt().coerceIn(0, 12)
        fontVal.text = Settings.codeFont(this).toInt().toString()
        streamSwitch.isChecked = Settings.stream(this)
        agentWriteSwitch.isChecked = Settings.agentWrite(this)
        agentSystemField.setText(Settings.agentSystem(this))
        stepsSeek.progress = (Settings.agentMaxSteps(this) - 1).coerceIn(0, 19)
        stepsVal.text = Settings.agentMaxSteps(this).toString()
        findViewById<RadioGroup>(R.id.reasoning_group).check(
            when (Settings.reasoning(this)) {
                "none" -> R.id.reasoning_none
                "medium" -> R.id.reasoning_medium
                "high" -> R.id.reasoning_high
                else -> R.id.reasoning_low
            }
        )
        findViewById<RadioGroup>(R.id.reasoning_group).setOnCheckedChangeListener { _, checkedId ->
            Settings.setReasoning(
                this,
                when (checkedId) {
                    R.id.reasoning_none -> "none"
                    R.id.reasoning_medium -> "medium"
                    R.id.reasoning_high -> "high"
                    else -> "low"
                }
            )
        }
        showFolders()
        findViewById<RadioGroup>(R.id.theme_group).check(
            when (Settings.theme(this)) {
                1 -> R.id.theme_light
                2 -> R.id.theme_dark
                else -> R.id.theme_system
            }
        )
        findViewById<RadioGroup>(R.id.theme_group).setOnCheckedChangeListener { _, checkedId ->
            Settings.setTheme(
                this,
                when (checkedId) {
                    R.id.theme_light -> 1
                    R.id.theme_dark -> 2
                    else -> 0
                }
            )
        }
        findViewById<RadioGroup>(R.id.start_tab_group).check(
            if (Settings.startTab(this) == 1) R.id.tab_code else R.id.tab_chat
        )
        findViewById<RadioGroup>(R.id.start_tab_group).setOnCheckedChangeListener { _, checkedId ->
            Settings.setStartTab(this, if (checkedId == R.id.tab_code) 1 else 0)
        }
        val cached = Settings.cachedModels(this, Settings.providerId(this))
        modelsNote.text = if (cached.isEmpty()) {
            "Список моделей ещё не загружался — нажми «Загрузить модели» (нужен ключ)."
        } else {
            "Загружено моделей: " + cached.size + " · обновлено недавно"
        }
    }

    private fun showNote(p: Settings.Provider) {
        providerNote.autoLinkMask = android.text.util.Linkify.WEB_URLS
        providerNote.text = when {
            p.note.isNotBlank() -> p.name + " · " + p.baseUrl + "\n" + p.note
            else -> p.name + " · " + p.baseUrl
        }
        providerNote.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        providerNote.movementMethod = android.text.method.LinkMovementMethod.getInstance()
    }

    private fun fillModelField() {
        val options = Settings.modelOptions(this)
        modelField.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, ArrayList(options))
        )
        modelField.setText(Settings.model(this), false)
        if (options.isEmpty()) {
            modelsNote.text = "Список моделей пуст: нажми «Загрузить модели» или впиши id вручную."
        }
    }

    private fun persistFields() {
        Settings.setApiKey(this, keyField.text.toString())
        Settings.setBaseUrl(this, urlField.text.toString())
        Settings.setModel(this, modelField.text.toString())
        Settings.setMaxTokens(this, maxTokensField.text.toString().toIntOr(2048))
        Settings.setChatSystem(this, chatSystemField.text.toString().trim())
        Settings.setCodeSystem(this, codeSystemField.text.toString().trim())
        val agent = agentSystemField.text.toString().trim()
        Settings.setAgentSystem(this, if (agent.isEmpty()) Settings.defaultAgentPrompt else agent)
        Settings.setAgentMaxSteps(this, stepsSeek.progress + 1)
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun showFolders() {
        val app = applicationContext
        Bg.run {
            val trees = Settings.trees(app)
            val roots = try {
                Workspace(app).roots().map { it.label }
            } catch (e: Exception) {
                listOf(Workspace.PROJECT)
            }
            val head = "Сейчас агент видит " + roots.size + " корней: " + roots.joinToString(", ")
            val tail = if (trees.isEmpty()) {
                "Папок телефона ещё не выбрано — добавь, чтобы агент работал с проектами в Загрузках или Documents."
            } else {
                "Папок телефона подключено: " + trees.size + " · рабочая по умолчанию: " +
                    Settings.agentRoot(app).ifBlank { Workspace.PROJECT }
            }
            val text = head + "\n" + tail
            Bg.ui { if (!isFinishing) foldersNote.text = text }
        }
    }

    private fun grantFolder(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            toast("Не удалось закрепить доступ: " + (e.message ?: "?"))
        }
        var label = treeName(uri)
        var attempt = 1
        while (Settings.trees(this).any { it.label == label }) {
            label = treeName(uri) + "-" + attempt
            attempt++
            if (attempt > 9) break
        }
        if (Settings.addTree(this, label, uri.toString(), 0)) {
            if (Settings.agentRoot(this).isBlank()) Settings.setAgentRoot(this, label)
            showFolders()
            toast("агенту доступна папка «" + label + "»")
        } else {
            toast("не удалось добавить папку")
        }
    }

    private fun treeName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) {
                        val v = c.getString(idx)
                        if (v.isNotBlank()) return sanitizeLabel(v)
                    }
                }
            }
        } catch (e: Exception) {
            /* ignore */
        }
        val docId = try {
            DocumentsContract.getTreeDocumentId(uri)
        } catch (e: Exception) {
            ""
        }
        val tail = docId.substringAfterLast(':', docId).substringAfterLast('/')
        return sanitizeLabel(tail.ifBlank { "папка" })
    }

    private fun sanitizeLabel(name: String): String = name.trim()
        .replace(Regex("[^A-Za-z0-9А-Яа-яЁё._ -]"), "_")
        .replace(' ', '-')
        .trim('-')
        .take(24)
        .ifBlank { "папка" }

    override fun onPause() {
        persistFields()
        super.onPause()
    }

    private fun loadModels() {
        persistFields()
        val base = Settings.baseUrl(this)
        if (base.isBlank()) {
            toast("Сначала заполни Base URL")
            return
        }
        modelsNote.text = "Загружаю список моделей…"
        Api().loadModels(
            base,
            Settings.apiKey(this),
            { ids ->
                val merged = (ids + Settings.provider(this).models).distinct()
                Settings.saveModels(this, Settings.providerId(this), merged)
                fillModelField()
                if (Settings.model(this).isBlank() && merged.isNotEmpty()) {
                    modelField.setText(merged[0])
                }
                modelsNote.text = "Доступно моделей: " + ids.size +
                    (if (Settings.apiKey(this).isBlank()) " (без ключа сервис мог отдать не всё)" else "")
                toast("Загружено моделей: " + ids.size)
            },
            { err ->
                modelsNote.text = "Не вышло: " + err
                toast("Не удалось загрузить модели")
            }
        )
    }

    private fun testConnection() {
        persistFields()
        val model = Settings.model(this)
        if (model.isBlank()) {
            toast("Укажи модель")
            return
        }
        modelsNote.text = "Проверяю связь…"
        val messages = JSONArray()
        val m = org.json.JSONObject()
        m.put("role", "user")
        m.put("content", "Скажи одно слово: ок")
        messages.put(m)
        val opts = Api.Options(
            Settings.baseUrl(this),
            Settings.apiKey(this),
            model,
            0.0,
            24,
            false
        )
        Api().send(opts, messages, object : Api.Callback {
            override fun onDone(fullText: String) {
                modelsNote.text = "Связь есть ✓ " + fullText.preview(70)
                toast("Работает: " + Settings.provider(this@SettingsActivity).name)
            }

            override fun onError(message: String, partialText: String) {
                modelsNote.text = "Ошибка: " + message
                toast("Ошибка связи")
            }
        })
    }
}
