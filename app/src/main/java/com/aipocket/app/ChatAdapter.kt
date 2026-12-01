package com.aipocket.app

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class ChatAdapter(
    private val onCopy: (Int) -> Unit,
    private val onRetry: (Int) -> Unit,
    private val onLong: (Int, Msg) -> Unit,
    private val onOpenImage: (Att) -> Unit
) : RecyclerView.Adapter<ChatAdapter.VH>() {

    val items = ArrayList<Msg>()
    var streamingIndex = -1
    var modelLabel: String = ""

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val bubble: LinearLayout = root.findViewById(R.id.bubble)
        val toolLog: TextView = root.findViewById(R.id.tool_log)
        val text: TextView = root.findViewById(R.id.msg_text)
        val attRow: LinearLayout = root.findViewById(R.id.att_row)
        val meta: TextView = root.findViewById(R.id.meta)
        val copy: View = root.findViewById(R.id.btn_copy)
        val retry: View = root.findViewById(R.id.btn_retry)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_msg, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ctx = holder.itemView.context
        val m = items[position]
        val isUser = m.isUser
        val gravity = if (isUser) Gravity.END else Gravity.START

        (holder.bubble.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.gravity = gravity
            holder.bubble.layoutParams = it
        }
        (holder.itemView.findViewById<View>(R.id.footer).layoutParams as? LinearLayout.LayoutParams)?.let {
            it.gravity = gravity
            it.rightMargin = ctx.dp(2)
            holder.itemView.findViewById<View>(R.id.footer).layoutParams = it
        }


        holder.text.setTextColor(
            ContextCompat.getColor(
                ctx,
                when {
                    m.failed -> R.color.white
                    isUser -> R.color.bubble_user_text
                    else -> R.color.text_primary
                }
            )
        )
        val ratio = if (isUser) 0.80f else 0.94f
        holder.text.maxWidth = (ctx.resources.displayMetrics.widthPixels * ratio).toInt()
        val pad = ctx.dp(13)
        val tiny = ctx.dp(2)
        when {
            m.failed -> {
                holder.bubble.setBackgroundResource(R.drawable.bg_error_card)
                holder.bubble.setPadding(pad, pad, pad, pad)
            }
            isUser -> {
                holder.bubble.setBackgroundResource(R.drawable.bg_bubble_user)
                holder.bubble.setPadding(pad, pad - 2, pad, pad)
            }
            else -> {
                holder.bubble.background = null
                holder.bubble.setPadding(tiny, tiny, tiny, tiny)
            }
        }

        val body = if (position == streamingIndex && m.text.isNotEmpty()) m.text + " ▌" else m.text
        if (body.isEmpty()) {
            holder.text.text = if (position == streamingIndex) "думаю…" else ""
            holder.text.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
        } else {
            holder.text.text = MarkdownLite.render(ctx, body)
        }

        val metaSb = StringBuilder(formatTime(m.ts))
        if (!isUser && !m.failed && modelLabel.isNotBlank()) metaSb.append(" · ").append(modelLabel)
        if (m.failed) metaSb.append(" · сбой запроса")
        holder.meta.text = metaSb.toString()
        holder.meta.setTextColor(ContextCompat.getColor(ctx, if (m.failed) R.color.error else R.color.text_secondary))

        if (m.toolLog.isBlank()) {
            holder.toolLog.visibility = View.GONE
        } else {
            holder.toolLog.visibility = View.VISIBLE
            holder.toolLog.text = m.toolLog
        }

        bindAttachments(holder, m)

        holder.copy.visibility = if (m.text.isNotBlank()) View.VISIBLE else View.GONE
        holder.copy.setOnClickListener { onCopy(position) }
        holder.retry.visibility = if (m.failed || (!isUser && position == items.size - 1)) View.VISIBLE else View.GONE
        holder.retry.setOnClickListener { onRetry(position) }
        holder.itemView.setOnLongClickListener {
            onLong(position, m)
            true
        }
    }

    private fun bindAttachments(holder: VH, m: Msg) {
        val ctx = holder.itemView.context
        holder.attRow.removeAllViews()
        if (m.atts.isEmpty()) {
            holder.attRow.visibility = View.GONE
            return
        }
        holder.attRow.visibility = View.VISIBLE
        val box = ctx.dp(92)
        for (a in m.atts) {
            if (a.image) {
                val iv = ImageView(ctx)
                val lp = LinearLayout.LayoutParams(box, box)
                lp.marginEnd = ctx.dp(6)
                lp.bottomMargin = ctx.dp(6)
                iv.layoutParams = lp
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.setBackgroundResource(R.drawable.bg_field)
                iv.setContentDescription(a.name)
                val key = a.file
                iv.tag = key
                Bg.run {
                    val bmp = Attach.thumbnail(ctx, a, box)
                    Bg.ui {
                        if (iv.tag == key && bmp != null) iv.setImageBitmap(bmp)
                    }
                }
                iv.setOnClickListener { onOpenImage(a) }
                holder.attRow.addView(iv)
            } else {
                val tv = TextView(ctx)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, box / 2)
                lp.marginEnd = ctx.dp(6)
                lp.bottomMargin = ctx.dp(6)
                tv.layoutParams = lp
                tv.setBackgroundResource(R.drawable.bg_field)
                tv.setPadding(ctx.dp(10), 0, ctx.dp(10), 0)
                tv.gravity = Gravity.CENTER_VERTICAL
                tv.maxWidth = ctx.dp(220)
                tv.textSize = 12f
                tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                val sizePart = humanSize(a.size)
                tv.text = "📄 " + a.name + if (sizePart.isEmpty()) "" else " · " + sizePart
                holder.attRow.addView(tv)
            }
        }
    }

    private fun humanSize(size: Long): String = when {
        size <= 0 -> ""
        size < 1024 -> "$size Б"
        size < 1024 * 1024 -> "${size / 1024} КБ"
        else -> String.format("%.1f МБ", size / 1024.0 / 1024.0)
    }
}
