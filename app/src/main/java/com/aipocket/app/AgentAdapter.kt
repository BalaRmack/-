package com.aipocket.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

/** Лента диалога агента в режиме кода: у каждого ответа с кодом — свои кнопки «Применить». */
class AgentAdapter(
    val items: ArrayList<Msg>,
    private val onApplySel: (Int) -> Unit,
    private val onApplyFile: (Int) -> Unit,
    private val onCopy: (Int) -> Unit,
    private val onLong: (Int, Msg) -> Unit
) : RecyclerView.Adapter<AgentAdapter.VH>() {

    var streamingIndex = -1
    var hasSelection = false

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val role: TextView = root.findViewById(R.id.role_label)
        val bubble: LinearLayout = root.findViewById(R.id.bubble)
        val text: TextView = root.findViewById(R.id.msg_text)
        val actions: View = root.findViewById(R.id.action_row)
        val applySel: View = root.findViewById(R.id.btn_apply_sel)
        val applyFile: View = root.findViewById(R.id.btn_apply_file)
        val applied: TextView = root.findViewById(R.id.applied_flag)
        val copy: ImageButton = root.findViewById(R.id.btn_copy_msg)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_agent_msg, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ctx = holder.itemView.context
        val m = items.getOrNull(position) ?: return
        val isUser = m.isUser

        holder.role.text = if (isUser) "ты" else (if (m.failed) "ошибка" else "агент")
        holder.role.setTextColor(
            ContextCompat.getColor(
                ctx,
                when {
                    m.failed -> R.color.error
                    isUser -> R.color.text_secondary
                    else -> R.color.brand
                }
            )
        )
        holder.bubble.setBackgroundResource(if (isUser) R.drawable.bg_agent_user else R.drawable.bg_card)
        holder.text.setTextColor(
            ContextCompat.getColor(ctx, if (isUser) R.color.bubble_user_text else R.color.text_primary)
        )

        val body = if (position == streamingIndex && m.text.isNotEmpty()) m.text + " ▌" else m.text
        holder.text.text = if (body.isBlank()) (if (position == streamingIndex) "думаю…" else "")
            else MarkdownLite.render(ctx, body)

        val showActions = !isUser && m.code.isNotBlank()
        holder.actions.visibility = if (showActions || m.applied) View.VISIBLE else View.GONE
        holder.applySel.visibility = if (showActions) View.VISIBLE else View.GONE
        holder.applyFile.visibility = if (showActions) View.VISIBLE else View.GONE
        holder.applied.visibility = if (m.applied) View.VISIBLE else View.GONE
        if (showActions) {
            holder.applySel.alpha = if (hasSelection) 1f else 0.4f
            holder.applySel.isEnabled = hasSelection
            holder.applyFile.isEnabled = true
            holder.applyFile.alpha = 1f
        }
        holder.copy.visibility = if (m.text.isBlank()) View.GONE else View.VISIBLE

        holder.applySel.setOnClickListener { onApplySel(holder.bindingAdapterPosition) }
        holder.applyFile.setOnClickListener { onApplyFile(holder.bindingAdapterPosition) }
        holder.copy.setOnClickListener { onCopy(holder.bindingAdapterPosition) }
        holder.itemView.setOnLongClickListener {
            onLong(holder.bindingAdapterPosition, m)
            true
        }
    }
}
