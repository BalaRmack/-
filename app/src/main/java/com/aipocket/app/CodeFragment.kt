package com.aipocket.app

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Режим кода: сверху — чат-агент, снизу — редактор файла. Агент читает файл (и выделение),
 * отвечает правкой и под каждым своим сообщением с котом даёт кнопку «Применить».
 */
class CodeFragment : Fragment() {

    private lateinit var editor: CodeEditText
    private lateinit var editorBox: View
    private lateinit var agentBox: View
    private lateinit var agentList: RecyclerView
    private lateinit var agentEmpty: TextView
    private lateinit var agentTitle: TextView
    private lateinit var editorTitle: TextView
    private lateinit var editorInfo: TextView
    private lateinit var fileRow: LinearLayout
    private lateinit var quickRow: LinearLayout
    private lateinit var aiPrompt: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var emptyView: View

    private lateinit var adapter: AgentAdapter
    private val agentMsgs = ArrayList<Msg>()
    private val undo = ArrayList<String>()

    private var current = ""
    private var dirty = false
    private var loading = true
    private var aiCall: Api.Cancel? = null
    private var focus = FOCUS_SPLIT
    private var pickImport: ActivityResultLauncher<Array<String>>? = null
    private var saveTo: ActivityResultLauncher<String>? = null

    private val quickActions = listOf(
        "Объяснить" to "Объясни по-русски, что делает этот код: сначала 2–3 строками, затем по ключевым блокам и функциям.",
        "Найти баг" to "Найди баги, краевые случаи и места, где код упадёт. По каждому пункту: что не так и как исправить. В конце верни исправленный код одним блоком ```.",
        "Рефактор" to "Отрефактори код: читаемость, имена, структуры — без изменения поведения. Верни полный изменённый файл одним блоком ```.",
        "Тесты" to "Напиши тесты для этого кода на стандартном фреймворке языка файла. Верни код тестов одним блоком ```.",
        "Комментарии" to "Добавь полезные комментарии на русском туда, где логика не очевидна. Верни полный код одним блоком ```.",
        "Оптимизировать" to "Найди узкие места производительности и оптимизируй их. Кратко объясни эффект и верни код одним блоком ```.",
        "Документация" to "Добавь docstring/JSDoc/TSDoc ко всем публичным функциям и классам. Верни полный код одним блоком ```.",
        "Проект целиком" to "Посмотри на файл и предложи, какие ещё файлы нужны этому проекту (тесты, конфиг, точка входа). Дай код самых важных из них одним блоком ```."
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View =
        inflater.inflate(R.layout.fragment_code, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        editor = view.findViewById(R.id.editor)
        editorBox = view.findViewById(R.id.editor_box)
        agentBox = view.findViewById(R.id.agent_box)
        agentList = view.findViewById(R.id.agent_list)
        agentEmpty = view.findViewById(R.id.agent_empty)
        agentTitle = view.findViewById(R.id.agent_title)
        editorTitle = view.findViewById(R.id.editor_title)
        editorInfo = view.findViewById(R.id.editor_info)
        fileRow = view.findViewById(R.id.file_row)
        quickRow = view.findViewById(R.id.quick_row)
        aiPrompt = view.findViewById(R.id.ai_prompt)
        emptyView = view.findViewById(R.id.empty_code)
        btnSend = view.findViewById(R.id.btn_ai_send)

        adapter = AgentAdapter(
            agentMsgs,
            onApplySel = { pos -> applyCode(pos, true) },
            onApplyFile = { pos -> applyCode(pos, false) },
            onCopy = { pos -> agentMsgs.getOrNull(pos)?.let { requireContext().copyToClipboard("AI Pocket", it.text) } },
            onLong = { pos, m -> agentMenu(pos, m) }
        )
        val lm = LinearLayoutManager(requireContext())
        agentList.layoutManager = lm
        agentList.adapter = adapter
        agentList.setHasFixedSize(false)

        editor.applyStyle(Settings.codeFont(requireContext()), Settings.lineNumbers(requireContext()))

        buildQuickActions()

        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, a: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (loading) return
                dirty = true
                updateInfo()
                editor.removeCallbacks(rehighlight)
                editor.postDelayed(rehighlight, 400)
            }
        })
        editor.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_UP) updateInfo()
            false
        }

        view.findViewById<View>(R.id.btn_save).setOnClickListener { save(true) }
        view.findViewById<View>(R.id.btn_indent).setOnClickListener { indent(true) }
        view.findViewById<View>(R.id.btn_outdent).setOnClickListener { indent(false) }
        view.findViewById<View>(R.id.btn_file_add).setOnClickListener { newFileDialog() }
        view.findViewById<View>(R.id.btn_file_more).setOnClickListener { filesMenu() }
        view.findViewById<View>(R.id.btn_ai_undo).setOnClickListener { undoApply() }
        view.findViewById<View>(R.id.btn_ai_clear).setOnClickListener { clearAgent() }
        view.findViewById<View>(R.id.btn_expand_agent).setOnClickListener {
            focus = if (focus == FOCUS_AGENT) FOCUS_SPLIT else FOCUS_AGENT
            applyFocus()
        }
        view.findViewById<View>(R.id.btn_expand_editor).setOnClickListener {
            focus = if (focus == FOCUS_EDITOR) FOCUS_SPLIT else FOCUS_EDITOR
            applyFocus()
        }
        btnSend.setOnClickListener { if (aiCall == null) ask(aiPrompt.text.toString()) else stopAi() }

        pickImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFile(uri)
        }
        saveTo = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) exportFile(uri)
        }

        focus = Settings.codeFocus(requireContext())
        applyFocus()

        updateAgentTitle()
        runCatching { openFirstOrSample() }.onFailure { t ->
            if (isAdded) {
                agentMsgs.add(Msg("assistant", "⚠️ Не удалось открыть файлы: " + (t.message ?: "?"), failed = true))
                adapter.notifyDataSetChanged()
            }
        }
    }

    private val rehighlight = Runnable {
        val ctx = context
        val editable = editor.text
        if (ctx != null && editable != null && !loading) {
            runCatching { SyntaxHighlighter.highlight(ctx, editable, Attach.langOf(current)) }
        }
    }

    override fun onResume() {
        super.onResume()
        editor.applyStyle(Settings.codeFont(requireContext()), Settings.lineNumbers(requireContext()))
        editor.refreshColors(requireContext())
        agentTitle.text = "Агент · " + Settings.model(requireContext())
        updateInfo()
    }

    override fun onPause() {
        super.onPause()
        if (dirty) save(false)
    }

    private fun applyFocus() {
        Settings.setCodeFocus(requireContext(), focus)
        agentBox.visibility = if (focus == FOCUS_EDITOR) View.GONE else View.VISIBLE
        editorBox.visibility = if (focus == FOCUS_AGENT) View.GONE else View.VISIBLE
        updateAgentTitle()
    }

    private fun posOf(m: Msg): Int = agentMsgs.indexOf(m)

    // ---------------- файлы проекта ----------------

    private fun openFirstOrSample() {
        val ctx = requireContext()
        val files = CodeStore.list(ctx)
        rebuildFileRow(files)
        if (files.isEmpty()) {
            if (Settings.lastCodeFile(ctx).isBlank()) createSample() else openFile(Settings.lastCodeFile(ctx))
        } else {
            val last = Settings.lastCodeFile(ctx)
            openFile(if (last.isNotEmpty() && files.contains(last)) last else files[0])
        }
    }

    private fun createSample() {
        val ctx = requireContext()
        val code = """
            # Демо-файл AI Pocket. Кнопки снизу отправляют задачу агенту:
            # «Объяснить», «Найти баг», «Рефактор» — правка появится кнопкой «Применить».
            import json
            from dataclasses import dataclass


            @dataclass
            class Task:
                title: str
                done: bool = False


            def load_tasks(raw: str):
                data = json.loads(raw)
                return [Task(t["title"], t.get("done", False)) for t in data]


            def summary(tasks):
                done = sum(1 for t in tasks if t.done)
                return f"{done}/{len(tasks)} выполнено"


            if __name__ == "__main__":
                demo = '[{"title": "собрать APK"}, {"title": "ключ TokenRouter", "done": true}]'
                print(summary(load_tasks(demo)))
        """.trimIndent() + "\n"
        CodeStore.write(ctx, "demo.py", code)
        openFile("demo.py")
    }

    private fun rebuildFileRow(files: List<String>) {
        val ctx = requireContext()
        fileRow.removeAllViews()
        for (name in files) {
            val tv = TextView(ctx)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dp(30))
            lp.marginEnd = ctx.dp(6)
            tv.layoutParams = lp
            val active = name == current
            tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill_soft)
            tv.setPadding(ctx.dp(11), 0, ctx.dp(11), 0)
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.isSingleLine = true
            tv.textSize = 12f
            tv.text = name.substringAfterLast('/')
            tv.contentDescription = name
            tv.setTextColor(ContextCompat.getColor(ctx, if (active) R.color.brand else R.color.text_secondary))
            tv.setTypeface(if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
            tv.setOnClickListener { if (name != current) openFile(name) }
            tv.setOnLongClickListener {
                fileActions(name)
                true
            }
            fileRow.addView(tv)
        }
        emptyView.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openFile(rel: String) {
        val ctx = requireContext()
        if (dirty) save(false)
        val name = CodeStore.normalize(rel)
        current = name
        Settings.setLastCodeFile(ctx, name)
        loading = true
        editor.setText(CodeStore.read(ctx, name))
        editor.setSelection(0)
        loading = false
        dirty = false
        undo.clear()
        runCatching { agentList.scrollToPosition(0) }
        rebuildFileRow(CodeStore.list(ctx))
        updateInfo()
        runCatching { rehighlight.run() }
    }

    private fun save(showToast: Boolean) {
        if (current.isEmpty()) return
        val ok = CodeStore.write(requireContext(), current, editor.text?.toString().orEmpty())
        if (ok) {
            dirty = false
            updateInfo()
            if (showToast) requireContext().toast(getString(R.string.saved))
        } else if (showToast) {
            requireContext().toast("Не удалось сохранить")
        }
    }

    private fun newFileDialog() {
        val ctx = requireContext()
        val edit = EditText(ctx)
        edit.setText("main." + if (current.isNotEmpty()) current.substringAfterLast('.', "txt") else "py")
        edit.setSingleLine()
        edit.setSelection(edit.text.length)
        AlertDialog.Builder(ctx)
            .setTitle(R.string.new_file)
            .setView(pad(ctx, edit))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.create) { _, _ ->
                val name = CodeStore.normalize(edit.text.toString())
                if (!CodeStore.exists(ctx, name)) CodeStore.write(ctx, name, "")
                openFile(name)
            }
            .show()
    }

    private fun renameDialog(name: String) {
        val ctx = requireContext()
        val edit = EditText(ctx)
        edit.setText(name)
        edit.setSingleLine()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.rename_file)
            .setView(pad(ctx, edit))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val to = CodeStore.normalize(edit.text.toString())
                val res = CodeStore.rename(ctx, name, to)
                when {
                    res == null -> ctx.toast("Не получилось переименовать")
                    name == current -> openFile(res)
                    else -> rebuildFileRow(CodeStore.list(ctx))
                }
            }
            .show()
    }

    private fun filesMenu() {
        val ctx = requireContext()
        val items = arrayOf(
            "➕ " + getString(R.string.new_file),
            "📥 " + getString(R.string.import_file),
            "📤 " + getString(R.string.export_file),
            "🔢 Номера строк: " + if (Settings.lineNumbers(ctx)) "вкл" else "выкл",
            "🔠 Шрифт кода: " + Settings.codeFont(ctx).toInt().toString() + "sp",
            "🗑 Очистить все файлы"
        )
        AlertDialog.Builder(ctx)
            .setTitle(R.string.files)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> newFileDialog()
                    1 -> pickImport?.launch(arrayOf("*/*"))
                    2 -> exportDialog()
                    3 -> {
                        Settings.setLineNumbers(ctx, !Settings.lineNumbers(ctx))
                        editor.applyStyle(Settings.codeFont(ctx), Settings.lineNumbers(ctx))
                    }
                    4 -> {
                        val next = if (Settings.codeFont(ctx) >= 19f) 11f else Settings.codeFont(ctx) + 1f
                        Settings.setCodeFont(ctx, next)
                        editor.applyStyle(next, Settings.lineNumbers(ctx))
                    }
                    5 -> AlertDialog.Builder(ctx)
                        .setMessage("Удалить все файлы проекта?")
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.del) { _, _ ->
                            CodeStore.wipe(ctx)
                            current = ""
                            loading = true
                            editor.setText("")
                            loading = false
                            openFirstOrSample()
                        }
                        .show()
                }
            }
            .show()
    }

    private fun fileActions(name: String) {
        val ctx = requireContext()
        val items = arrayOf(
            getString(R.string.rename_file),
            getString(R.string.export_file),
            getString(R.string.delete_file)
        )
        AlertDialog.Builder(ctx)
            .setTitle(name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> renameDialog(name)
                    1 -> saveTo?.launch(name.substringAfterLast('/'))
                    2 -> {
                        CodeStore.delete(ctx, name)
                        if (name == current) openFirstOrSample() else rebuildFileRow(CodeStore.list(ctx))
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun importFile(uri: Uri) {
        val ctx = requireContext().applicationContext
        Bg.run {
            var message = ""
            var opened = ""
            try {
                val name = Attach.queryName(ctx, uri)
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("Пустой поток")
                if (bytes.size > 4_000_000) {
                    message = "Файл больше 4 МБ — в редакторе ему не место"
                } else {
                    val text = String(bytes, Charsets.UTF_8).replace("\r\n", "\n")
                    if (text.contains('\u0000')) {
                        message = "«$name» — бинарный файл, текст не читается"
                    } else {
                        val rel = "imported/" + name
                        CodeStore.write(ctx, rel, if (text.endsWith("\n")) text else text + "\n")
                        opened = rel
                    }
                }
            } catch (t: Throwable) {
                message = t.message ?: "Не удалось импортировать"
            }
            Bg.ui {
                val c = context ?: return@ui
                if (opened.isNotEmpty()) {
                    openFile(opened)
                    c.toast("Импортировано: $opened")
                } else {
                    c.toast(message.ifBlank { "Импорт не удался" })
                }
            }
        }
    }

    private fun exportDialog() {
        if (current.isEmpty()) {
            requireContext().toast("Нет открытого файла")
            return
        }
        save(false)
        saveTo?.launch(current.substringAfterLast('/'))
    }

    private fun exportFile(uri: Uri) {
        val ctx = requireContext().applicationContext
        val content = if (current.isNotEmpty()) CodeStore.read(ctx, current) else editor.text?.toString().orEmpty()
        Bg.run {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                Bg.ui { context?.toast("Файл выгружен") }
            } catch (t: Throwable) {
                Bg.ui { context?.toast("Экспорт не удался: ${t.message}") }
            }
        }
    }

    // ---------------- редактор ----------------

    private fun indent(plus: Boolean) {
        val e: Editable = editor.text ?: return
        val str = e.toString()
        val start = editor.selectionStart
        val end = editor.selectionEnd
        val anchor = if (start == end) (start - 1).coerceAtLeast(0) else start
        val from = str.lastIndexOf('\n', anchor) + 1
        var to = if (start == end) str.indexOf('\n', end).let { if (it < 0) str.length else it } else end
        if (to < from) to = from
        if (to > str.length) to = str.length
        val lines = str.substring(from, to).split("\n")
        val sb = StringBuilder()
        for ((i, line) in lines.withIndex()) {
            if (i > 0) sb.append('\n')
            sb.append(
                if (plus) {
                    if (line.isBlank()) line else "    $line"
                } else {
                    when {
                        line.startsWith("    ") -> line.substring(4)
                        line.startsWith("\t") -> line.substring(1)
                        else -> line
                    }
                }
            )
        }
        loading = true
        e.replace(from, to, sb.toString())
        loading = false
        editor.setSelection((from + sb.length).coerceAtMost(e.length))
        dirty = true
        updateInfo()
        editor.removeCallbacks(rehighlight)
        editor.postDelayed(rehighlight, 60)
    }

    private fun updateInfo() {
        val text = editor.text?.toString().orEmpty()
        val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
        val pos = editor.selectionStart.coerceIn(0, text.length)
        val before = text.substring(0, pos)
        val line = before.count { it == '\n' } + 1
        val col = pos - (before.lastIndexOf('\n') + 1) + 1
        editorTitle.text = if (current.isEmpty()) getString(R.string.editor) else current
        editorInfo.text = lines.toString() + " строк · " + line + ":" + col + " · " + text.length + " симв. · " +
            if (dirty) "не сохранено" else "сохранено"
        val has = editor.selectionEnd > editor.selectionStart
        if (has != adapter.hasSelection) {
            adapter.hasSelection = has
            adapter.notifyDataSetChanged()
        }
    }

    private fun buildQuickActions() {
        val ctx = requireContext()
        quickRow.removeAllViews()
        for ((label, instruction) in quickActions) {
            val tv = TextView(ctx)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dp(32))
            lp.marginEnd = ctx.dp(6)
            tv.layoutParams = lp
            tv.setBackgroundResource(R.drawable.bg_pill_soft)
            tv.setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.isSingleLine = true
            tv.textSize = 12f
            tv.text = label
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.brand))
            tv.setOnClickListener {
                aiPrompt.setText(instruction)
                ask(instruction)
            }
            quickRow.addView(tv)
        }
    }

    // ---------------- агент ----------------

    private fun updateAgentTitle() {
        agentTitle.text = when {
            aiCall != null -> "Агент · генерирует…"
            agentMsgs.isEmpty() -> "Агент · " + Settings.model(requireContext())
            else -> "Агент · " + agentMsgs.size + " реплик"
        }
        agentEmpty.visibility = if (agentMsgs.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun stopAi() {
        aiCall?.cancel()
        aiCall = null
        adapter.streamingIndex = -1
        adapter.notifyDataSetChanged()
        setSendIcon(false)
        updateAgentTitle()
    }

    private fun clearAgent() {
        if (agentMsgs.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.clear_agent)
            .setMessage("Очистить переписку с агентом? Файлы не тронем.")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                stopAi()
                agentMsgs.clear()
                adapter.notifyDataSetChanged()
                updateAgentTitle()
            }
            .show()
    }

    private fun agentMenu(pos: Int, m: Msg) {
        val ctx = requireContext()
        if (pos !in agentMsgs.indices) return
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (m.text.isNotBlank()) opts.add("Скопировать" to { ctx.copyToClipboard("AI Pocket", m.text) })
        if (m.code.isNotBlank()) opts.add("Применить в файл" to { applyCode(pos, false) })
        if (m.code.isNotBlank()) opts.add("Скопировать только код" to { ctx.copyToClipboard("AI Pocket", m.code) })
        opts.add("Удалить реплику" to {
            agentMsgs.removeAt(pos)
            adapter.notifyItemRemoved(pos)
            adapter.notifyDataSetChanged()
            updateAgentTitle()
        })
        AlertDialog.Builder(ctx)
            .setTitle(if (m.isUser) "ты · " + formatTime(m.ts) else "агент · " + formatTime(m.ts))
            .setItems(opts.map { it.first }.toTypedArray()) { _, which -> opts[which].second() }
            .show()
    }

    private fun setSendIcon(busy: Boolean) {
        btnSend.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send)
        btnSend.alpha = if (busy) 0.75f else 1f
        updateAgentTitle()
    }

    private fun ask(instructionRaw: String) {
        val ctx = requireContext()
        val instruction = instructionRaw.trim()
        when {
            current.isEmpty() -> {
                ctx.toast("Сначала открой или создай файл")
                return
            }
            instruction.isEmpty() -> {
                ctx.toast("Напиши, что сделать с кодом")
                return
            }
            aiCall != null -> {
                ctx.toast("Дождись ответа или нажми «стоп»")
                return
            }
        }
        if (Settings.baseUrl(ctx).isBlank() || (Settings.keyRequired(ctx) && Settings.apiKey(ctx).isBlank()) ||
            Settings.model(ctx).isBlank()
        ) {
            agentMsgs.add(Msg("assistant", "Нужна настройка: ⚙ → провайдер TokenRouter, API-ключ и модель.", failed = true))
            adapter.notifyItemInserted(agentMsgs.size - 1)
            updateAgentTitle()
            return
        }
        if (dirty) save(false)
        if (focus == FOCUS_EDITOR) {
            focus = FOCUS_SPLIT
            applyFocus()
        }

        val content = editor.text?.toString().orEmpty()
        val lang = Attach.langOf(current)
        val prompt = buildString {
            append("Файл «").append(current).append("» (язык: ").append(lang).append(")\n")
            append("```").append(lang).append('\n').append(trimForPrompt(content)).append("\n```\n")
            val s = editor.selectionStart
            val e = editor.selectionEnd
            if (e > s) {
                val sel = content.substring(s, e)
                val fromLine = content.substring(0, s).count { it == '\n' } + 1
                val toLine = content.substring(0, e).count { it == '\n' } + 1
                append("Выделенный фрагмент, строки ").append(fromLine).append('-').append(toLine).append(":\n")
                append("```").append(lang).append('\n').append(sel).append("\n```\n")
            }
            append("\nЗадача: ").append(instruction)
        }

        val history = ArrayList<Pair<String, String>>()
        var added = 0
        for (old in agentMsgs.asReversed()) {
            if (added >= 10) break
            if (old.text.isBlank()) continue
            val text = if (old.isUser) old.apiText.ifBlank { old.text } else old.text
            history.add(0, (if (old.isUser) "user" else "assistant") to text)
            added++
        }
        val ordered = JSONArray()
        ordered.put(msgJson("system", Settings.codeSystem(ctx)))
        for ((role, text) in history) ordered.put(msgJson(role, text))
        ordered.put(msgJson("user", prompt))

        val userMsg = Msg("user", instruction, System.currentTimeMillis(), apiText = prompt)
        val aiMsg = Msg("assistant", "", System.currentTimeMillis())
        agentMsgs.add(userMsg)
        agentMsgs.add(aiMsg)
        val pos = agentMsgs.size - 1
        adapter.notifyItemRangeInserted(pos - 1, 2)
        adapter.streamingIndex = pos
        aiPrompt.setText("")
        setSendIcon(true)
        updateInfo()

        val opts = Api.Options(
            Settings.baseUrl(ctx),
            Settings.apiKey(ctx),
            Settings.model(ctx),
            Settings.temperature(ctx),
            Settings.maxTokens(ctx),
            Settings.stream(ctx)
        )
        aiCall = Api().send(opts, ordered, object : Api.Callback {
            override fun onDelta(delta: String) {
                if (!isAdded) return
                aiMsg.text += delta
                val at = posOf(aiMsg)
                if (at < 0) return
                adapter.streamingIndex = at
                adapter.notifyItemChanged(at)
                agentList.scrollToPosition(at)
            }

            override fun onDone(fullText: String) {
                if (!isAdded) return
                aiCall = null
                adapter.streamingIndex = -1
                aiMsg.text = fullText.ifBlank { "(пустой ответ — попробуй другую модель)" }
                aiMsg.code = extractCode(fullText)
                aiMsg.failed = fullText.isBlank()
                setSendIcon(false)
                val at = posOf(aiMsg)
                if (at >= 0) adapter.notifyItemChanged(at)
                updateAgentTitle()
                if (aiMsg.code.isNotBlank()) ctx.toast("Есть правка — жми «Применить»")
            }

            override fun onError(message: String, partialText: String) {
                if (!isAdded) return
                aiCall = null
                adapter.streamingIndex = -1
                aiMsg.text = (if (partialText.isBlank()) "" else partialText + "\n\n") + "⚠️ " + message
                aiMsg.code = extractCode(partialText)
                aiMsg.failed = true
                setSendIcon(false)
                val at = posOf(aiMsg)
                if (at >= 0) adapter.notifyItemChanged(at)
                updateAgentTitle()
            }
        })
    }

    private fun msgJson(role: String, content: String): JSONObject {
        val o = JSONObject()
        o.put("role", role)
        o.put("content", content)
        return o
    }

    private fun trimForPrompt(content: String): String {
        val cap = 46_000
        if (content.length <= cap) return content
        val head = content.substring(0, (cap * 0.65).toInt())
        val tail = content.substring(content.length - (cap * 0.3).toInt())
        return head + "\n\n…(середина файла пропущена, " + (content.length - head.length - tail.length) +
            " символов)…\n\n" + tail
    }

    private fun extractCode(raw: String): String {
        if (raw.isBlank()) return ""
        val blocks = ArrayList<String>()
        var i = 0
        while (true) {
            val f = raw.indexOf("```", i)
            if (f < 0) break
            val nl = raw.indexOf('\n', f)
            if (nl < 0) break
            val close = raw.indexOf("```", nl + 1)
            if (close < 0) break
            blocks.add(raw.substring(nl + 1, close).trim('\n'))
            i = close + 3
        }
        if (blocks.isNotEmpty()) return (blocks.maxByOrNull { it.length } ?: "").trimEnd()
        val plain = raw.trim()
        val looksCode = plain.lines().size > 2 && !plain.contains("```") &&
            (Regex("[=;{}()]").containsMatchIn(plain) || plain.startsWith("#!"))
        return if (looksCode) plain else ""
    }

    private fun applyCode(pos: Int, toSelection: Boolean) {
        val ctx = requireContext()
        if (pos !in agentMsgs.indices) return
        val m = agentMsgs[pos]
        val code = m.code
        if (code.isBlank()) {
            ctx.toast("В этом ответе нет блока с кодом")
            return
        }
        val e: Editable = editor.text ?: return
        val before = e.toString()
        val selFrom = editor.selectionStart
        val selTo = editor.selectionEnd
        if (toSelection && selTo > selFrom) {
            undo.add(before)
            loading = true
            e.replace(selFrom, selTo, code)
            loading = false
            editor.setSelection((selFrom + code.length).coerceAtMost(e.length))
            m.applied = true
            adapter.notifyItemChanged(pos)
            afterApply("Код вставлен в выделение")
        } else {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.apply_file)
                .setMessage(
                    "Заменить весь файл?\nСтрок: " + before.lines().size + " → " + code.lines().size +
                        "\nОткат — кнопка ↶ в шапке агента."
                )
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.apply) { _, _ ->
                    undo.add(before)
                    loading = true
                    editor.setText(code + "\n")
                    editor.setSelection(0)
                    loading = false
                    m.applied = true
                    adapter.notifyItemChanged(pos)
                    afterApply("Файл обновлён")
                }
                .show()
        }
    }

    private fun afterApply(msg: String) {
        dirty = true
        save(true)
        requireContext().toast(msg)
        editor.removeCallbacks(rehighlight)
        editor.postDelayed(rehighlight, 40)
        updateInfo()
        if (focus == FOCUS_AGENT) {
            focus = FOCUS_SPLIT
            applyFocus()
        }
    }

    private fun undoApply() {
        if (undo.isEmpty()) {
            requireContext().toast("Отменять нечего")
            return
        }
        val prev = undo.removeAt(undo.size - 1)
        loading = true
        editor.setText(prev)
        loading = false
        dirty = true
        save(true)
        for (m in agentMsgs) m.applied = false
        adapter.notifyDataSetChanged()
        requireContext().toast("Вернул предыдущую версию")
        editor.removeCallbacks(rehighlight)
        editor.postDelayed(rehighlight, 40)
        updateInfo()
    }

    private fun pad(ctx: Context, v: View): View {
        val wrap = LinearLayout(ctx)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(ctx.dp(18), ctx.dp(8), ctx.dp(18), 0)
        wrap.addView(v, LinearLayout.LayoutParams(-1, -2))
        return wrap
    }

    companion object {
        private const val FOCUS_SPLIT = 0
        private const val FOCUS_EDITOR = 1
        private const val FOCUS_AGENT = 2
    }
}
