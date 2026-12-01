package com.aipocket.app

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
import java.io.File

/**
 * Режим кода: тот же чат, что и на вкладке «Чат», но с инструментами —
 * файлы телефона (SAF, без root), создание файлов и проектов, архивы, поиск в интернете.
 */
class CodeAgentFragment : Fragment() {

    private lateinit var list: RecyclerView
    private lateinit var emptyView: View
    private lateinit var input: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var attachRow: LinearLayout
    private lateinit var attachScroll: View
    private lateinit var quickRow: LinearLayout
    private lateinit var status: TextView
    private lateinit var threadTitle: TextView
    private lateinit var chipModel: TextView
    private lateinit var chipReason: TextView
    private lateinit var chipWrite: TextView
    private lateinit var chipRoot: TextView
    private lateinit var changesRow: View
    private lateinit var changesText: TextView

    private lateinit var adapter: ChatAdapter
    private val msgs = ArrayList<Msg>()
    private val pending = ArrayList<Att>()
    private var threadId = ""
    private var call: Api.Cancel? = null
    private var step = 0
    private var cancelled = false
    private var importing = false
    private var lastChange = ""
    private val turnLog = StringBuilder()

    private var pickFiles: ActivityResultLauncher<Array<String>>? = null
    private var pickTree: ActivityResultLauncher<Uri?>? = null
    private var pendingTreeName = ""

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View =
        inflater.inflate(R.layout.fragment_code_agent, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        list = view.findViewById(R.id.list)
        emptyView = view.findViewById(R.id.empty_box)
        input = view.findViewById(R.id.input)
        btnSend = view.findViewById(R.id.btn_send)
        attachRow = view.findViewById(R.id.attach_row)
        attachScroll = view.findViewById(R.id.attach_scroll)
        quickRow = view.findViewById(R.id.quick_row)
        status = view.findViewById(R.id.status)
        threadTitle = view.findViewById(R.id.thread_title)
        chipModel = view.findViewById(R.id.chip_model)
        chipReason = view.findViewById(R.id.chip_reason)
        chipWrite = view.findViewById(R.id.chip_write)
        chipRoot = view.findViewById(R.id.chip_root)
        changesRow = view.findViewById(R.id.changes_row)
        changesText = view.findViewById(R.id.changes_text)

        adapter = ChatAdapter(
            onCopy = { pos -> msgs.getOrNull(pos)?.let { requireContext().copyToClipboard("AI Pocket", it.text) } },
            onRetry = { pos -> retryFrom(pos) },
            onLong = { pos, m -> messageMenu(pos, m) },
            onOpenImage = { a -> showImage(a) }
        )
        val lm = LinearLayoutManager(requireContext())
        lm.stackFromEnd = true
        list.layoutManager = lm
        list.adapter = adapter
        list.setHasFixedSize(false)

        pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris != null && uris.isNotEmpty()) importFiles(uris.toTypedArray())
        }
        pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) persistTree(uri) else pendingTreeName = ""
        }

        view.findViewById<View>(R.id.btn_attach).setOnClickListener {
            if (call == null) pickFiles?.launch(arrayOf("*/*"))
            else requireContext().toast("Дождись окончания работы агента")
        }
        btnSend.setOnClickListener { if (call == null) send() else stop() }
        view.findViewById<View>(R.id.btn_new).setOnClickListener { newThread() }
        view.findViewById<View>(R.id.btn_history).setOnClickListener { showHistory() }
        view.findViewById<View>(R.id.btn_files).setOnClickListener { showFiles() }
        view.findViewById<View>(R.id.btn_clear).setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.clear_chat)
                .setMessage("Удалить этот диалог агента? Файлы останутся на месте.")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.del) { _, _ ->
                    ChatStore.delete(requireContext(), threadId, NS)
                    newThread()
                }
                .show()
        }
        chipModel.setOnClickListener { pickModel() }
        chipReason.setOnClickListener { pickReasoning() }
        chipWrite.setOnClickListener {
            val now = !Settings.agentWrite(requireContext())
            Settings.setAgentWrite(requireContext(), now)
            refreshChips()
            requireContext().toast(if (now) "агенту разрешена запись файлов" else "агент в режиме «только чтение»")
        }
        chipRoot.setOnClickListener { manageFolders() }
        view.findViewById<View>(R.id.btn_open_file).setOnClickListener { openChanges() }

        buildQuickRow()

        val saved = Settings.lastCodeChat(requireContext())
        threadId = if (saved.isNotBlank() && File(ChatStore.dir(requireContext(), NS), "$saved.json").exists()) {
            saved
        } else {
            ChatStore.newId()
        }
        Settings.setLastCodeChat(requireContext(), threadId)
        reload()
        refreshChips()
    }

    override fun onResume() {
        super.onResume()
        refreshChips()
    }

    override fun onPause() {
        super.onPause()
        ChatStore.save(requireContext(), threadId, msgs, NS)
    }

    // ---------------- шапка / чипы ----------------

    private fun refreshChips() {
        if (!isAdded) return
        val ctx = requireContext()
        val model = Settings.model(ctx)
        chipModel.text = "🧩 " + model.ifBlank { "модель не выбрана" }
        chipReason.text = "🧠 " + Settings.reasoningLabel(ctx)
        chipWrite.text = if (Settings.agentWrite(ctx)) "✏️ пишет" else "👁 только читает"
        val count = try {
            Workspace(ctx).roots().size
        } catch (e: Exception) {
            1
        }
        val def = Settings.agentRoot(ctx).ifBlank { Workspace.PROJECT }
        chipRoot.text = "📂 " + def + " · " + count + " " + pluralFolders(count)
        adapter.modelLabel = model
        adapter.notifyDataSetChanged()
    }

    private fun pluralFolders(n: Int): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> "папка"
            mod10 in 2..4 && (mod100 < 12 || mod100 > 14) -> "папки"
            else -> "папок"
        }
    }

    private fun pluralActions(n: Int): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> "действие"
            mod10 in 2..4 && (mod100 < 12 || mod100 > 14) -> "действия"
            else -> "действий"
        }
    }

    private fun buildQuickRow() {
        val ctx = requireContext()
        quickRow.removeAllViews()
        val items = listOf(
            "🏗 android-проект" to
                "Создай новый проект scaffold_project (kind=android-app, name=myapp), а потом кратко расскажи, " +
                    "что где лежит и как это собрать.",
            "📂 разбор проекта" to
                "Посмотри структуру папки проекта и объясни, что это за проект и из чего он состоит.",
            "🔎 найти и починить" to
                "Найди в проекте подозрительные места (grep TODO/FIXME/panic), прочитай найденное и поправь edit_file.",
            "🌐 поиск в сети" to
                "Найди в интернете актуальную стабильную версию kotlinx-coroutines и коротко резюмируй со ссылками.",
            "🗜 собрать zip" to
                "Упакуй всю папку проекта в zip (pack_zip) и скажи, где лежит архив.",
            "🖼 код с фото" to
                "Сейчас я приложу скриншот кода: разбери его, сохрани код в файл проекта и объясни, что он делает."
        )
        for (pair in items) {
            val tv = TextView(ctx)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dp(28))
            lp.marginEnd = ctx.dp(6)
            tv.layoutParams = lp
            tv.setBackgroundResource(R.drawable.bg_pill_soft)
            tv.setPadding(ctx.dp(10), 0, ctx.dp(10), 0)
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.textSize = 12f
            tv.maxLines = 1
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            tv.text = pair.first
            tv.setOnClickListener {
                input.setText(pair.second)
                input.setSelection(input.text.length)
                input.requestFocus()
            }
            quickRow.addView(tv)
        }
    }

    // ---------------- история диалога ----------------

    private fun reload() {
        msgs.clear()
        msgs.addAll(ChatStore.load(requireContext(), threadId, NS))
        adapter.items.clear()
        adapter.items.addAll(msgs)
        adapter.notifyDataSetChanged()
        updateEmpty()
        updateTitle()
        list.post { if (msgs.isNotEmpty()) list.scrollToPosition(msgs.size - 1) }
    }

    private fun updateEmpty() {
        emptyView.visibility = if (msgs.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateTitle() {
        val first = msgs.firstOrNull { it.isUser }?.text?.preview(34)
        threadTitle.text = first?.takeIf { it.isNotBlank() } ?: getString(R.string.agent_tab_title)
    }

    private fun newThread() {
        ChatStore.save(requireContext(), threadId, msgs, NS)
        threadId = ChatStore.newId()
        Settings.setLastCodeChat(requireContext(), threadId)
        stop()
        reload()
    }

    private fun showHistory() {
        val threads = ChatStore.list(requireContext(), NS)
        if (threads.isEmpty()) {
            requireContext().toast("История пуста")
            return
        }
        val labels = threads.map { t -> "${t.title}\n${formatDay(t.time)} · сообщений: ${t.count}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.chat_history)
            .setItems(labels) { _, which ->
                ChatStore.save(requireContext(), threadId, msgs, NS)
                threadId = threads[which].id
                Settings.setLastCodeChat(requireContext(), threadId)
                stop()
                reload()
            }
            .setPositiveButton(R.string.new_chat) { _, _ -> newThread() }
            .setNeutralButton(R.string.del) { _, _ ->
                AlertDialog.Builder(requireContext())
                    .setTitle("Удалить диалог")
                    .setItems(threads.map { t -> "🗑 " + t.title }.toTypedArray()) { _, w2 ->
                        val t = threads[w2]
                        ChatStore.delete(requireContext(), t.id, NS)
                        if (t.id == threadId) newThread() else reload()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .show()
    }

    private fun messageMenu(pos: Int, m: Msg) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (m.text.isNotBlank()) opts.add("Скопировать текст" to { requireContext().copyToClipboard("AI Pocket", m.text) })
        if (m.toolLog.isNotBlank()) opts.add(
            "Скопировать журнал действий" to { requireContext().copyToClipboard("AI Pocket", m.toolLog) }
        )
        opts.add("Повторить с этого места" to { retryFrom(pos) })
        opts.add("Удалить это сообщение" to {
            if (pos in msgs.indices) {
                msgs.removeAt(pos)
                syncAndSave()
            }
        })
        AlertDialog.Builder(requireContext())
            .setTitle(m.role + " · " + formatTime(m.ts))
            .setItems(opts.map { it.first }.toTypedArray()) { _, which -> opts[which].second() }
            .show()
    }

    private fun showImage(a: Att) {
        val f = a.localFile(requireContext()) ?: run {
            requireContext().toast("Файл картинки уже удалён")
            return
        }
        val frame = FrameLayout(requireContext())
        val iv = ImageView(requireContext())
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.setPadding(12, 24, 12, 12)
        try {
            iv.setImageURI(Uri.fromFile(f))
        } catch (e: Exception) {
            iv.setContentDescription(a.name)
        }
        frame.addView(iv, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        AlertDialog.Builder(requireContext())
            .setTitle(a.name)
            .setView(frame)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    // ---------------- вложения: фото, файлы, архивы ----------------

    private fun importFiles(uris: Array<Uri>) {
        if (importing) return
        importing = true
        setStatus("Читаю файлы…", true)
        val appCtx = requireContext().applicationContext
        Bg.run {
            val added = ArrayList<Att>()
            val errors = ArrayList<String>()
            for (u in uris) {
                try {
                    val name = Attach.queryName(appCtx, u)
                    val mime = appCtx.contentResolver.getType(u) ?: ""
                    if (Attach.isArchive(name, mime)) {
                        added.add(importArchive(appCtx, u, name))
                    } else {
                        added.add(Attach.import(appCtx, u))
                    }
                } catch (t: Throwable) {
                    errors.add(t.message ?: "не удалось прочитать файл")
                }
            }
            Bg.ui {
                importing = false
                pending.addAll(added)
                rebuildAttachRow()
                setStatus(
                    if (errors.isEmpty()) null else "Часть файлов не добавилась: " + errors.joinToString("; ").take(180),
                    false
                )
                updateSendEnabled()
                refreshChips()
            }
        }
    }

    /** Архив → filesDir/zips/<имя>/, а в чат попадает список файлов. */
    private fun importArchive(ctx: Context, uri: Uri, name: String): Att {
        val dir = Attach.unpackZip(ctx, uri, name)
        val ws = Workspace(ctx)
        val label = Workspace.ZIP_PREFIX + dir.first.name
        val root = ws.find(label)
        val listing = if (root == null) "" else ws.treeListing(root, "", 3, 220).first.joinToString("\n")
        val text = "Пользователь прислал архив «" + name + "». Он распакован в корень «" + label +
            "», файлов: " + dir.second + ". Пути для инструментов начинай с «" + label + "/».\n\n" +
            "Структура:\n" + listing
        return Att(name + " · " + dir.second + " файлов", "text/plain", false, 0L, null, text)
    }

    private fun rebuildAttachRow() {
        val ctx = requireContext()
        attachRow.removeAllViews()
        val h = ctx.dp(40)
        for ((idx, a) in pending.withIndex()) {
            val tv = TextView(ctx)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h)
            lp.marginEnd = ctx.dp(6)
            tv.layoutParams = lp
            tv.setBackgroundResource(R.drawable.bg_file_chip)
            tv.setPadding(ctx.dp(10), 0, ctx.dp(6), 0)
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.maxLines = 1
            tv.textSize = 12f
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            tv.text = (if (a.image) "🖼 " else "📄 ") + a.name.preview(24) + "  ✕"
            tv.setOnClickListener {
                if (idx < pending.size) {
                    pending.removeAt(idx)
                    rebuildAttachRow()
                }
            }
            attachRow.addView(tv)
        }
        attachScroll.visibility = if (pending.isEmpty()) View.GONE else View.VISIBLE
    }

    // ---------------- модель, reasoning, папки ----------------

    private fun pickModel() {
        val ctx = requireContext()
        val options = Settings.modelOptions(ctx)
        val labels = ArrayList(options)
        labels.add("⬇ загрузить список с сервера")
        labels.add("✎ вписать id вручную")
        AlertDialog.Builder(ctx)
            .setTitle(getString(R.string.model) + " · " + Settings.provider(ctx).name)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < options.size) {
                    Settings.setModel(ctx, options[which])
                    refreshChips()
                    requireContext().toast("Модель: " + options[which])
                } else if (which == options.size) {
                    loadModelsInto()
                } else {
                    promptText(getString(R.string.model), Settings.model(ctx)) { value ->
                        if (value.isNotBlank()) {
                            Settings.setModel(ctx, value)
                            refreshChips()
                        }
                    }
                }
            }
            .show()
    }

    private fun loadModelsInto() {
        val ctx = requireContext()
        if (Settings.baseUrl(ctx).isBlank()) {
            requireContext().toast("Не задан Base URL")
            return
        }
        setStatus("Загружаю список моделей…", true)
        val appCtx = ctx.applicationContext
        Api().loadModels(
            Settings.baseUrl(ctx),
            Settings.apiKey(ctx),
            { ids ->
                val merged = (ids + Settings.provider(appCtx).models).distinct()
                Settings.saveModels(appCtx, Settings.providerId(appCtx), merged)
                setStatus(null, false)
                refreshChips()
                requireContext().toast(if (ids.isEmpty()) "Сервис не вернул моделей" else "Доступно моделей: " + ids.size)
            },
            { err ->
                setStatus("Не удалось загрузить модели: " + err.take(160), false)
            }
        )
    }

    private fun pickReasoning() {
        val ctx = requireContext()
        val levels = Settings.REASONING
        val labels = levels.mapIndexed { i, _ -> Settings.REASONING_LABELS[i] }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.reasoning)
            .setSingleChoiceItems(labels, levels.indexOf(Settings.reasoning(ctx)).coerceAtLeast(0)) { d, which ->
                Settings.setReasoning(ctx, levels[which])
                refreshChips()
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun manageFolders() {
        val ctx = requireContext()
        val trees = Settings.trees(ctx)
        val labels = ArrayList<String>()
        labels.add("➕ выбрать папку на телефоне")
        for (t in trees) labels.add("📂 " + t.label)
        labels.add("🧹 сделать рабочей папкой «" + Workspace.PROJECT + "»")
        AlertDialog.Builder(ctx)
            .setTitle(R.string.agent_folders)
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which == 0 -> askFolderName()
                    which <= trees.size -> treeMenu(trees[which - 1])
                    else -> {
                        Settings.setAgentRoot(ctx, "")
                        refreshChips()
                    }
                }
            }
            .show()
    }

    private fun treeMenu(tree: Settings.Tree) {
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setTitle(tree.label)
            .setItems(arrayOf("🎯 сделать рабочей папкой", "🔌 отозвать доступ")) { d, which ->
                when (which) {
                    0 -> {
                        Settings.setAgentRoot(ctx, tree.label)
                        refreshChips()
                        requireContext().toast("рабочая папка: " + tree.label)
                    }
                    1 -> {
                        try {
                            ctx.contentResolver.releasePersistableUriPermission(
                                Uri.parse(tree.uri),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            )
                        } catch (e: Exception) {
                            /* ignore */
                        }
                        Settings.removeTree(ctx, tree.label)
                        if (Settings.agentRoot(ctx) == tree.label) Settings.setAgentRoot(ctx, "")
                        refreshChips()
                        requireContext().toast("доступ отозван")
                    }
                }
                d.dismiss()
            }
            .show()
    }

    private fun askFolderName() {
        val suggested = "папка" + (Settings.trees(requireContext()).size + 1)
        promptText(getString(R.string.agent_folders), suggested) { name ->
            if (name.isBlank()) {
                pendingTreeName = ""
                requireContext().toast("папка будет названа «" + Workspace.PROJECT + "»-подобным именем")
            } else {
                pendingTreeName = name
            }
            try {
                pickTree?.launch(null)
            } catch (e: Exception) {
                requireContext().toast("не удалось открыть выбор папки: " + (e.message ?: ""))
            }
        }
    }

    private fun persistTree(uri: Uri) {
        val ctx = requireContext()
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            requireContext().toast("не удалось запомнить доступ: " + (e.message ?: ""))
        }
        val label = sanitizeLabel(pendingTreeName.ifBlank { "папка" + (Settings.trees(ctx).size + 1) })
        if (Settings.addTree(ctx, label, uri.toString(), 0)) {
            if (Settings.agentRoot(ctx).isBlank()) Settings.setAgentRoot(ctx, label)
            refreshChips()
            requireContext().toast("папка «" + label + "» доступна агенту")
        } else {
            requireContext().toast("не удалось добавить папку — такое имя уже занято")
        }
        pendingTreeName = ""
    }

    private fun sanitizeLabel(name: String): String = name.trim()
        .replace(Regex("[^A-Za-z0-9А-Яа-яЁё._ -]"), "_")
        .replace(' ', '-')
        .trim('-')
        .take(24)
        .ifBlank { "папка" }

    private fun promptText(title: String, initial: String = "", onDone: (String) -> Unit) {
        val ctx = requireContext()
        val field = EditText(ctx)
        field.setText(initial)
        field.hint = title
        val pad = ctx.dp(16)
        val wrap = FrameLayout(ctx)
        val lp = FrameLayout.LayoutParams(-1, -2)
        lp.setMargins(pad, pad / 2, pad, 0)
        field.layoutParams = lp
        wrap.addView(field)
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(wrap)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> onDone(field.text.toString().trim()) }
            .show()
    }

    // ---------------- файлы проекта ----------------

    private fun showFiles() {
        val ctx = requireContext()
        val files = CodeStore.list(ctx)
        val labels = ArrayList<String>()
        labels.add("➕ новый файл")
        labels.add("📁 новая папка")
        labels.add("📥 приложить файл (вложения/фото)")
        labels.add("🗜 упаковать проект в zip")
        for (f in files) {
            val size = CodeStore.size(ctx, f)
            labels.add("📄 " + f + "  · " + (size / 1024) + " КБ")
        }
        val actions = 4
        AlertDialog.Builder(ctx)
            .setTitle(R.string.agent_files)
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> promptText(getString(R.string.new_file), "main.kt") { name ->
                        if (name.isNotBlank()) {
                            if (CodeStore.write(ctx, name, "")) {
                                requireContext().toast("создан " + CodeStore.normalize(name))
                                refreshChips()
                            } else {
                                requireContext().toast("не удалось создать файл")
                            }
                        }
                    }
                    1 -> promptText("Имя новой папки", "src") { name ->
                        if (name.isNotBlank()) {
                            CodeStore.write(ctx, name.trim('/') + "/.keep", "")
                            refreshChips()
                        }
                    }
                    2 -> pickFiles?.launch(arrayOf("*/*"))
                    3 -> zipProject()
                    else -> {
                        val idx = which - actions
                        if (idx in files.indices) showFile(files[idx])
                    }
                }
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun zipProject() {
        val ctx = requireContext().applicationContext
        setStatus("Упаковываю проект…", true)
        Bg.run {
            val ws = Workspace(ctx)
            val out = File(ctx.filesDir, "project-" + System.currentTimeMillis() / 1000 + ".zip")
            val n = ws.zipDir(ws.projectDir(), out)
            Bg.ui {
                if (!isAdded) return@Bg.ui
                setStatus(null, false)
                requireContext().toast("архив: " + out.absolutePath + " · файлов: " + n)
                if (n > 0) showFile(out.absolutePath)
            }
        }
    }

    private fun showFile(rel: String) {
        val ctx = requireContext().applicationContext
        Bg.run {
            val text = try {
                if (rel.startsWith("/")) File(rel).readText(Charsets.UTF_8) else CodeStore.read(ctx, rel)
            } catch (e: Exception) {
                ""
            }
            Bg.ui {
                if (!isAdded) return@Bg.ui
                val tv = TextView(ctx)
                tv.typeface = Typeface.MONOSPACE
                tv.textSize = 12f
                tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                val pad = ctx.dp(12)
                tv.setPadding(pad, pad, pad, pad)
                tv.setTextIsSelectable(true)
                tv.text = text.ifBlank { "(пусто)" }.take(150_000)
                val scroll = ScrollView(ctx)
                scroll.addView(tv)
                val shown = rel.preview(60)
                AlertDialog.Builder(ctx)
                    .setTitle(shown)
                    .setView(scroll)
                    .setPositiveButton(R.string.copy) { _, _ -> ctx.copyToClipboard("AI Pocket", tv.text.toString()) }
                    .setNeutralButton("В сообщение") { _, _ ->
                        val name = rel.substringAfterLast('/')
                        pending.add(Att(name, "text/plain", false, 0L, null, text.take(60_000)))
                        rebuildAttachRow()
                        requireContext().toast("файл прикреплён к сообщению")
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }
    }

    private fun openChanges() {
        if (lastChange.isNotBlank()) showFile(lastChange)
    }

    // ---------------- статус ----------------

    private fun setStatus(text: String?, busy: Boolean) {
        if (text == null) {
            status.visibility = View.GONE
        } else {
            status.visibility = View.VISIBLE
            status.text = text
            status.setTypeface(if (busy) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
        }
    }

    private fun updateSendEnabled() {
        btnSend.alpha = if (call == null) 1f else 0.6f
        btnSend.setImageResource(if (call == null) R.drawable.ic_send else R.drawable.ic_stop)
    }

    // ---------------- цикл агента ----------------

    private fun stop() {
        cancelled = true
        call?.cancel()
        call = null
        step = 0
        adapter.streamingIndex = -1
        updateSendEnabled()
        setStatus(null, false)
        adapter.notifyDataSetChanged()
    }

    private fun ensureConfigured(): Boolean {
        val ctx = requireContext()
        if (Settings.baseUrl(ctx).isBlank()) {
            needSettings("Не задан Base URL провайдера", "Заполни адрес сервера в настройках.")
            return false
        }
        if (Settings.keyRequired(ctx) && Settings.apiKey(ctx).isBlank()) {
            needSettings(
                "Нужен API-ключ " + Settings.provider(ctx).name,
                "TokenRouter → Console → API Keys, создай ключ и вставь в настройки. " +
                    "Список моделей можно подгрузить кнопкой «Загрузить модели»."
            )
            return false
        }
        if (Settings.model(ctx).isBlank()) {
            needSettings("Не выбрана модель", "Нажми на чип с моделью и выбери deepseek-v4.1-flash (или загрузи список).")
            return false
        }
        return true
    }

    private fun needSettings(title: String, msg: String) {
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.settings) { _, _ ->
                startActivity(Intent(requireContext(), SettingsActivity::class.java))
            }
            .show()
    }

    private fun send() {
        val ctx = requireContext()
        val text = input.text.toString().trim()
        if (text.isEmpty() && pending.isEmpty()) return
        if (call != null) return
        if (!ensureConfigured()) return

        input.setText("")
        msgs.add(Msg("user", text, System.currentTimeMillis(), pending.toList()))
        pending.clear()
        rebuildAttachRow()
        syncAndSave()
        startTurn()
    }

    private fun retryFrom(pos: Int) {
        if (call != null) {
            requireContext().toast("Сейчас идёт работа агента")
            return
        }
        if (pos in msgs.indices) {
            val from = if (msgs[pos].isAi) pos else {
                var k = pos + 1
                while (k < msgs.size && msgs[k].isAi) k++
                k
            }
            while (msgs.size > from) msgs.removeAt(msgs.size - 1)
            syncAndSave()
        }
        if (!ensureConfigured()) return
        startTurn()
    }

    private fun startTurn() {
        val ctx = requireContext()
        cancelled = false
        step = 0
        turnLog.setLength(0)
        val history = ChatStore.toApiMessages(ctx, msgs, buildSystemPrompt(ctx), 120_000)
        runStep(history)
    }

    private fun buildSystemPrompt(ctx: Context): String {
        val ws = Workspace(ctx)
        val brief = try {
            ws.rootsBrief()
        } catch (e: Exception) {
            ""
        }
        val sb = StringBuilder(Settings.agentSystem(ctx))
        sb.append("\n\nДОСТУПНЫЕ ПАПКИ:\n").append(brief)
        val tools = try {
            ws.roots().joinToString(", ") { it.label }
        } catch (e: Exception) {
            Workspace.PROJECT
        }
        sb.append("\nМетки корней: ").append(tools)
        if (!Settings.agentWrite(ctx)) {
            sb.append("\nСейчас режим «только чтение»: не пытайся писать файлы — давай готовые блоки кода.")
        }
        sb.append("\n\nЕсли провайдер не поддерживает tools, верни действия ОДНИМ JSON-блоком: ")
            .append("```actions {\"actions\":[{\"tool\":\"read_file\",\"args\":{\"path\":\"проект/main.py\"}}]}``` ")
            .append("и дождись результатов — не выдумывай их.")
        val reasoning = Settings.reasoning(ctx)
        if (reasoning.isNotEmpty() && reasoning != "none") {
            sb.append("\nУровень размышления: ").append(reasoning).append(" — сначала обдумай, потом действуй.")
        }
        return sb.toString()
    }

    private fun runStep(history: JSONArray) {
        if (!isAdded || cancelled) return
        val ctx = requireContext()
        val maxSteps = Settings.agentMaxSteps(ctx)
        msgs.add(Msg("assistant", "", System.currentTimeMillis()))
        val liveIndex = msgs.size - 1
        syncAndSave()
        val opts = Api.Options(
            Settings.baseUrl(ctx),
            Settings.apiKey(ctx),
            Settings.model(ctx),
            Settings.temperature(ctx),
            Settings.maxTokens(ctx),
            Settings.stream(ctx),
            Settings.reasoning(ctx)
        )
        setStatus("шаг " + (step + 1) + "/" + maxSteps + " · " + Settings.model(ctx), true)
        call = Api().sendAgent(
            opts,
            history,
            FileTools.definitions(),
            object : Api.AgentCallback {
                override fun onDelta(delta: String) {
                    if (!isAdded || cancelled) return
                    val live = msgs.getOrNull(liveIndex) ?: return
                    live.text += delta
                    adapter.streamingIndex = liveIndex
                    if (adapter.items.size == msgs.size) {
                        adapter.items[liveIndex].text = live.text
                        adapter.notifyItemChanged(liveIndex)
                    }
                    if (nearBottom()) list.scrollToPosition(msgs.size - 1)
                }

                override fun onDone(text: String, calls: List<Api.ToolCall>) {
                    if (!isAdded) return
                    val actions = if (calls.isEmpty()) FileTools.parseActions(text) else calls
                    if (actions.isEmpty()) {
                        finishTurn(text, liveIndex)
                        return
                    }
                    if (step + 1 >= maxSteps) {
                        finishTurn(
                            text + "\n\n⚠️ остановлен на лимите шагов (" + maxSteps +
                                "). Подними «Максимум шагов за задачу» в настройках и повтори запрос.",
                            liveIndex
                        )
                        return
                    }
                    execute(actions, calls.isNotEmpty(), history, text, liveIndex)
                }

                override fun onError(message: String, partialText: String) {
                    if (!isAdded) return
                    call = null
                    step = 0
                    adapter.streamingIndex = -1
                    val live = msgs.getOrNull(liveIndex)
                    if (live != null) {
                        live.text = (if (partialText.isNotBlank()) partialText + "\n\n" else "") + "⚠️ " + message
                        live.toolLog = (live.toolLog + "\n⚠️ " + message).trim()
                        live.failed = true
                    }
                    setStatus("Ошибка: " + message.take(200), false)
                    updateSendEnabled()
                    syncAndSave()
                }
            }
        )
        updateSendEnabled()
    }

    private fun execute(
        actions: List<Api.ToolCall>,
        fromTools: Boolean,
        history: JSONArray,
        modelText: String,
        liveIndex: Int
    ) {
        val appCtx = requireContext().applicationContext
        if (fromTools) history.put(assistantWithCalls(modelText.ifBlank { "" }, actions, step))
        val ws = Workspace(appCtx)
        val rootsHint = try {
            ws.rootsBrief()
        } catch (e: Exception) {
            ""
        }
        val c = FileTools.Ctx(appCtx, ws, Settings.agentWrite(appCtx))
        val reports = ArrayList<String>()
        Bg.run {
            for ((i, a) in actions.withIndex()) {
                val label = FileTools.describe(a)
                val result = try {
                    FileTools.run(c, a, rootsHint)
                } catch (t: Throwable) {
                    "ошибка: " + (t.message ?: t.javaClass.simpleName)
                }
                val clipped = result.take(TOOL_RESULT_LIMIT)
                reports.add((i + 1) + ") " + label + "\n" + clipped)
                turnLog.append(label).append('\n')
                turnLog.append("   ↳ ").append(clipped.replace("\n", "\n   ").preview(500)).append('\n')
                if (fromTools) history.put(toolResult(a, clipped))
                rememberChange(a, clipped, ws)
                Bg.ui {
                    if (!isAdded) return@Bg.ui
                    msgs.getOrNull(liveIndex)?.let { live ->
                        live.toolLog = turnLog.toString().trimEnd()
                        if (adapter.items.size == msgs.size) adapter.notifyItemChanged(liveIndex)
                    }
                    setStatus(
                        "шаг " + (step + 1) + " · " + (i + 1) + "/" + actions.size + " " + pluralActions(actions.size),
                        true
                    )
                }
            }
            if (!fromTools) {
                history.put(
                    userMessage(
                        "Результаты инструментов (в том же порядке, что и вызовы):\n\n" +
                            reports.joinToString("\n\n") +
                            "\n\nПродолжай: либо выполни следующие действия, либо дай финальный ответ."
                    )
                )
            }
            Bg.ui {
                if (!isAdded) {
                    call = null
                    return@Bg.ui
                }
                ChatStore.save(appCtx, threadId, msgs, NS)
                refreshChanges()
                step++
                runStep(history)
            }
        }
    }

    private fun assistantWithCalls(text: String, calls: List<Api.ToolCall>, round: Int): JSONObject {
        val o = JSONObject()
        o.put("role", "assistant")
        if (text.isBlank()) o.put("content", JSONObject.NULL) else o.put("content", text)
        val arr = JSONArray()
        for ((i, c) in calls.withIndex()) {
            val fn = JSONObject()
            fn.put("name", c.name)
            fn.put("arguments", c.args.ifBlank { "{}" })
            val t = JSONObject()
            t.put("id", if (c.id.isBlank()) "call_" + round + "_" + i else c.id)
            t.put("type", "function")
            t.put("function", fn)
            arr.put(t)
        }
        o.put("tool_calls", arr)
        return o
    }

    private fun toolResult(call: Api.ToolCall, result: String): JSONObject {
        val o = JSONObject()
        o.put("role", "tool")
        o.put("tool_call_id", if (call.id.isBlank()) call.name else call.id)
        o.put("name", call.name)
        o.put("content", result)
        return o
    }

    private fun userMessage(text: String): JSONObject {
        val o = JSONObject()
        o.put("role", "user")
        o.put("content", text)
        return o
    }

    private fun rememberChange(a: Api.ToolCall, result: String, ws: Workspace) {
        if (result.startsWith("ошибка")) return
        if (a.name != "write_file" && a.name != "edit_file" && a.name != "scaffold_project") return
        try {
            val o = JSONObject(a.args.ifBlank { "{}" })
            val path = o.optString("path", "").trim()
            if (path.isEmpty()) return
            val pair = ws.resolve(path)
            val f = pair.first.child(pair.second)
            if (f != null && f.isFile) {
                lastChange = f.absolutePath
                Settings.setLastCodeFile(requireContext(), pair.second)
            }
        } catch (e: Exception) {
            /* ignore */
        }
    }

    private fun refreshChanges() {
        val f = File(lastChange)
        if (lastChange.isBlank() || !f.exists()) {
            changesRow.visibility = View.GONE
            return
        }
        changesRow.visibility = View.VISIBLE
        changesText.text = "📄 изменён: " + f.name + " · " + (f.length() / 1024) + " КБ"
    }

    private fun finishTurn(text: String, liveIndex: Int) {
        call = null
        step = 0
        adapter.streamingIndex = -1
        val live = msgs.getOrNull(liveIndex)
        if (live != null) {
            val finalText = text.ifBlank { live.text }
            if (finalText.isBlank() && live.toolLog.isBlank()) {
                msgs.removeAt(liveIndex)
            } else {
                live.text = finalText.ifBlank { "Готово — действия выполнены, текст ответа модель не прислала." }
            }
        }
        setStatus(null, false)
        updateSendEnabled()
        refreshChips()
        syncAndSave()
    }

    private fun nearBottom(): Boolean {
        val lm = list.layoutManager as? LinearLayoutManager ?: return true
        return lm.findLastVisibleItemPosition() >= msgs.size - 2
    }

    private fun syncAndSave() {
        adapter.items.clear()
        adapter.items.addAll(msgs)
        adapter.notifyDataSetChanged()
        ChatStore.save(requireContext(), threadId, msgs, NS)
        updateEmpty()
        updateTitle()
        refreshChanges()
        if (msgs.isNotEmpty()) list.scrollToPosition(msgs.size - 1)
    }

    companion object {
        private const val NS = "code"
        private const val TOOL_RESULT_LIMIT = 7000
    }
}
