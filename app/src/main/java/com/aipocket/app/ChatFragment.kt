package com.aipocket.app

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
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class ChatFragment : Fragment() {

    private lateinit var list: RecyclerView
    private lateinit var emptyView: View
    private lateinit var input: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var attachRow: LinearLayout
    private lateinit var attachScroll: View
    private lateinit var status: TextView
    private lateinit var threadTitle: TextView

    private lateinit var adapter: ChatAdapter
    private val msgs = ArrayList<Msg>()
    private val pending = ArrayList<Att>()
    private var threadId = ""
    private var call: Api.Cancel? = null
    private var pickFiles: ActivityResultLauncher<Array<String>>? = null
    private var importing = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View =
        inflater.inflate(R.layout.fragment_chat, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        list = view.findViewById(R.id.list)
        emptyView = view.findViewById(R.id.empty_box)
        input = view.findViewById(R.id.input)
        btnSend = view.findViewById(R.id.btn_send)
        attachRow = view.findViewById(R.id.attach_row)
        attachScroll = view.findViewById(R.id.attach_scroll)
        status = view.findViewById(R.id.status)
        threadTitle = view.findViewById(R.id.thread_title)

        adapter = ChatAdapter(
            onCopy = { pos ->
                msgs.getOrNull(pos)?.let { requireContext().copyToClipboard("AI Pocket", it.text) }
            },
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

        view.findViewById<View>(R.id.btn_attach).setOnClickListener {
            if (call == null) pickFiles?.launch(arrayOf("*/*"))
            else requireContext().toast("Дождись окончания ответа")
        }
        btnSend.setOnClickListener { if (call == null) send() else stop() }
        view.findViewById<View>(R.id.btn_new).setOnClickListener { newThread() }
        view.findViewById<View>(R.id.btn_history).setOnClickListener { showHistory() }
        view.findViewById<View>(R.id.btn_clear).setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.clear_chat)
                .setMessage("Удалить текущий диалог целиком?")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.del) { _, _ ->
                    ChatStore.delete(requireContext(), threadId)
                    newThread()
                }
                .show()
        }

        val saved = Settings.lastChat(requireContext())
        threadId = if (saved.isNotBlank() && java.io.File(ChatStore.dir(requireContext()), "$saved.json").exists()) {
            saved
        } else {
            ChatStore.newId()
        }
        Settings.setLastChat(requireContext(), threadId)
        reload()
    }

    override fun onResume() {
        super.onResume()
        adapter.modelLabel = Settings.model(requireContext())
        adapter.notifyDataSetChanged()
    }

    override fun onPause() {
        super.onPause()
        ChatStore.save(requireContext(), threadId, msgs)
    }

    // ---------------- диалоги ----------------

    private fun reload() {
        msgs.clear()
        msgs.addAll(ChatStore.load(requireContext(), threadId))
        adapter.items.clear()
        adapter.items.addAll(msgs)
        adapter.notifyDataSetChanged()
        updateEmpty()
        updateTitle()
        list.post { if (msgs.isNotEmpty()) list.scrollToPosition(msgs.size - 1) }
    }

    private fun updateTitle() {
        val first = msgs.firstOrNull { it.isUser }?.text?.preview(34)
        threadTitle.text = first?.takeIf { it.isNotBlank() } ?: "Новый диалог"
    }

    private fun updateEmpty() {
        emptyView.visibility = if (msgs.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun newThread() {
        ChatStore.save(requireContext(), threadId, msgs)
        threadId = ChatStore.newId()
        Settings.setLastChat(requireContext(), threadId)
        stop()
        reload()
    }

    private fun showHistory() {
        val threads = ChatStore.list(requireContext())
        if (threads.isEmpty()) {
            requireContext().toast("История пуста")
            return
        }
        val labels = threads.map { t ->
            "${t.title}\n${formatDay(t.time)} · сообщений: ${t.count}"
        }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.chat_history)
            .setItems(labels) { _, which ->
                val picked = threads[which]
                ChatStore.save(requireContext(), threadId, msgs)
                threadId = picked.id
                Settings.setLastChat(requireContext(), threadId)
                stop()
                reload()
            }
            .setNeutralButton(R.string.del) { _, _ -> deleteThreadDialog(threads) }
            .setPositiveButton(R.string.new_chat) { _, _ -> newThread() }
            .show()
    }

    private fun deleteThreadDialog(threads: List<ThreadInfo>) {
        val labels = threads.map { "🗑 ${it.title}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Удалить диалог")
            .setItems(labels) { _, which ->
                val t = threads[which]
                ChatStore.delete(requireContext(), t.id)
                if (t.id == threadId) newThread() else reload()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun messageMenu(pos: Int, m: Msg) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (m.text.isNotBlank()) {
            opts.add("Скопировать текст" to { requireContext().copyToClipboard("AI Pocket", m.text) })
        }
        opts.add("Повторить запрос с этого места" to { retryFrom(pos) })
        opts.add("Скопировать весь диалог" to {
            val all = msgs.joinToString("\n\n") { (if (it.isUser) "👤 " else "🤖 ") + it.text }
            requireContext().copyToClipboard("AI Pocket", all)
        })
        opts.add("Удалить это сообщение" to {
            if (pos in msgs.indices) {
                msgs.removeAt(pos)
                syncAndSave()
            }
        })
        AlertDialog.Builder(requireContext())
            .setTitle(m.role + " · " + formatTime(m.ts))
            .setItems(opts.map { it.first }.toTypedArray()) { d, which ->
                opts[which].second()
            }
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

    // ---------------- вложения ----------------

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
                    added.add(Attach.import(appCtx, u))
                } catch (t: Throwable) {
                    errors.add(t.message ?: "не удалось прочитать файл")
                }
            }
            Bg.ui {
                importing = false
                pending.addAll(added)
                rebuildAttachRow()
                setStatus(
                    if (errors.isEmpty()) null else "Часть файлов не добавилась: " + errors.joinToString("; ").take(160),
                    false
                )
                updateSendEnabled()
            }
        }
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

    // ---------------- отправка ----------------

    private fun stop() {
        call?.cancel()
        call = null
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
                "Нужен API-ключ ${Settings.provider(ctx).name}",
                "Открой TokenRouter → Console → API Keys, создай ключ и вставь его в настройки AI Pocket."
            )
            return false
        }
        if (Settings.model(ctx).isBlank()) {
            needSettings("Не выбрана модель", "Загрузи список моделей или впиши id модели вручную.")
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

        requestAssistant(msgs.size - 1)
    }

    private fun retryFrom(pos: Int) {
        if (call != null) {
            requireContext().toast("Сейчас идёт генерация")
            return
        }
        // удаляем ответ (или всё, что пошло с этого сообщения) и запрашиваем заново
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
        requestAssistant(from = msgs.size)
    }

    private fun requestAssistant(from: Int) {
        val ctx = requireContext()
        val system = Settings.chatSystem(ctx)
        val payload = ChatStore.toApiMessages(ctx, msgs, system, 110_000)
        val opts = Api.Options(
            Settings.baseUrl(ctx),
            Settings.apiKey(ctx),
            Settings.model(ctx),
            Settings.temperature(ctx),
            Settings.maxTokens(ctx),
            Settings.stream(ctx)
        )
        msgs.add(Msg("assistant", "", System.currentTimeMillis()))
        syncAndSave()

        val api = Api()
        setStatus("Соединение с ${Settings.provider(ctx).name}…", true)
        call = api.send(opts, payload, object : Api.Callback {
            override fun onDelta(delta: String) {
                if (!isAdded) return
                val idx = msgs.size - 1
                if (idx < 0) return
                msgs[idx].text += delta
                adapter.streamingIndex = idx
                if (adapter.items.size == msgs.size) {
                    adapter.items[idx].text = msgs[idx].text
                    adapter.notifyItemChanged(idx)
                }
                if (nearBottom()) list.scrollToPosition(msgs.size - 1)
            }

            override fun onDone(fullText: String) {
                if (!isAdded) return
                call = null
                adapter.streamingIndex = -1
                val idx = msgs.size - 1
                if (idx >= 0 && idx < msgs.size) {
                    val txt = fullText.ifBlank { msgs[idx].text }
                    if (txt.isBlank()) {
                        msgs[idx].text = "(пустой ответ — модель вернула ничего. Попробуй другую модель.)"
                        msgs[idx].failed = true
                    } else {
                        msgs[idx].text = txt
                    }
                }
                setStatus(null, false)
                updateSendEnabled()
                syncAndSave()
            }

            override fun onError(message: String, partialText: String) {
                if (!isAdded) return
                call = null
                adapter.streamingIndex = -1
                val idx = msgs.size - 1
                if (idx >= 0 && idx < msgs.size) {
                    msgs[idx].text = if (partialText.isNotBlank()) partialText + "\n\n⚠️ " + message else "⚠️ " + message
                    msgs[idx].failed = true
                }
                setStatus("Ошибка: " + message.take(180), false)
                updateSendEnabled()
                syncAndSave()
            }
        })
        updateSendEnabled()
    }

    private fun nearBottom(): Boolean {
        val lm = list.layoutManager as? LinearLayoutManager ?: return true
        val last = lm.findLastVisibleItemPosition()
        return last >= msgs.size - 2
    }

    private fun syncAndSave() {
        adapter.items.clear()
        adapter.items.addAll(msgs)
        adapter.notifyDataSetChanged()
        ChatStore.save(requireContext(), threadId, msgs)
        updateEmpty()
        updateTitle()
        if (msgs.isNotEmpty()) list.scrollToPosition(msgs.size - 1)
    }
}
