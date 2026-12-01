package com.aipocket.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import androidx.core.content.ContextCompat
import android.text.style.URLSpan

/**
 * Очень компактный рендер markdown в Spannable: код-блоки, `inline code`, **жирный**,
 * *курсив*, заголовки, списки, цитаты, ссылки. Без внешних библиотек.
 */
object MarkdownLite {

    fun render(ctx: Context, src: String): CharSequence {
        if (src.isEmpty()) return ""
        val codeBg = ContextCompat.getColor(ctx, R.color.code_block_bg)
        val text2 = ContextCompat.getColor(ctx, R.color.text_secondary)
        val link = ContextCompat.getColor(ctx, R.color.brand)
        val sb = SpannableStringBuilder()
        val norm = src.replace("\r\n", "\n").replace("\r", "\n")

        var i = 0
        while (i < norm.length) {
            val fence = norm.indexOf("```", i)
            if (fence < 0) {
                appendText(ctx, sb, norm.substring(i), text2, link)
                break
            }
            if (fence > i) appendText(ctx, sb, norm.substring(i, fence), text2, link)
            val headerEnd = norm.indexOf('\n', fence)
            if (headerEnd < 0) {
                appendText(ctx, sb, norm.substring(fence), text2, link)
                break
            }
            val lang = norm.substring(fence + 3, headerEnd).trim()
            val close = norm.indexOf("```", headerEnd + 1)
            val body = if (close < 0) norm.substring(headerEnd + 1) else norm.substring(headerEnd + 1, close)
            val start = sb.length
            if (lang.isNotEmpty()) sb.append(lang).append('\n')
            sb.append(body.trimEnd('\n'))
            sb.append("\n\n")
            val end = sb.length
            sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(BackgroundColorSpan(codeBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.9f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (lang.isNotEmpty()) {
                sb.setSpan(StyleSpan(Typeface.BOLD), start, start + lang.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(text2), start, start + lang.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            i = if (close < 0) norm.length else close + 3
        }
        // убираем лишние пустые строки в конце
        var len = sb.length
        while (len > 0 && sb[len - 1] == '\n') len--
        return if (len == sb.length) sb else sb.delete(len, sb.length)
    }

    private fun appendText(ctx: Context, sb: SpannableStringBuilder, block: String, dim: Int, link: Int) {
        val lines = block.split("\n")
        for ((idx, raw) in lines.withIndex()) {
            val line = raw.trimEnd()
            if (line.isBlank()) {
                sb.append("\n")
                continue
            }
            val heading = Regex("^(#{1,6})\\s*(.*)$").find(line)
            if (heading != null && heading.groupValues[2].isNotBlank()) {
                val level = heading.groupValues[1].length
                val start = sb.length
                sb.append(heading.groupValues[2])
                inline(ctx, sb, start, sb.length, dim, link, boldAll = true)
                sb.setSpan(RelativeSizeSpan(if (level <= 2) 1.18f else 1.08f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("\n")
                continue
            }
            val bullet = Regex("^\\s*[-*•]\\s+(.*)$").find(line)
            val numbered = Regex("^\\s*(\\d+)[.)]\\s+(.*)$").find(line)
            val quote = Regex("^>\\s?(.*)$").find(line)
            when {
                bullet != null -> {
                    val start = sb.length
                    sb.append("  • ").append(bullet.groupValues[1])
                    inline(ctx, sb, start + 4, sb.length, dim, link, false)
                    sb.append("\n")
                }
                numbered != null -> {
                    val start = sb.length
                    sb.append("  ").append(numbered.groupValues[1]).append(". ").append(numbered.groupValues[2])
                    inline(ctx, sb, start, sb.length, dim, link, false)
                    sb.append("\n")
                }
                quote != null -> {
                    val start = sb.length
                    sb.append(quote.groupValues[1])
                    inline(ctx, sb, start, sb.length, dim, link, false)
                    sb.setSpan(ForegroundColorSpan(dim), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.append("\n")
                }
                else -> {
                    if (line.startsWith("---") || line.startsWith("***")) {
                        val start = sb.length
                        sb.append("──────────────\n")
                        sb.setSpan(ForegroundColorSpan(dim), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else {
                        val start = sb.length
                        sb.append(line)
                        inline(ctx, sb, start, sb.length, dim, link, false)
                        sb.append("\n")
                    }
                }
            }
        }
    }

    /** Разбираем строчные конструкции: **bold**, *italic*, `code`, ~~strike~~, [текст](url). */
    private fun inline(
        ctx: Context,
        sb: SpannableStringBuilder,
        start: Int,
        end: Int,
        dim: Int,
        link: Int,
        boldAll: Boolean
    ) {
        val src = sb.substring(start, end)
        if (src.isEmpty()) return
        val out = SpannableStringBuilder()
        var i = 0
        val plain = StringBuilder()
        fun flush(to: Int) {
            if (plain.isNotEmpty()) {
                out.append(plain.toString())
                plain.setLength(0)
            }
        }
        while (i < src.length) {
            val c = src[i]
            if (c == '`') {
                val j = src.indexOf('`', i + 1)
                if (j > i + 1) {
                    flush(i)
                    val s = out.length
                    out.append(src.substring(i + 1, j))
                    out.setSpan(TypefaceSpan("monospace"), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(BackgroundColorSpan(ContextCompat.getColor(ctx, R.color.code_block_bg)), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j + 1
                    continue
                }
            }
            if (c == '*' && src.startsWith("**", i)) {
                val j = src.indexOf("**", i + 2)
                if (j > i + 2) {
                    flush(i)
                    val s = out.length
                    out.append(src.substring(i + 2, j))
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j + 2
                    continue
                }
            }
            if (c == '~' && src.startsWith("~~", i)) {
                val j = src.indexOf("~~", i + 2)
                if (j > i + 2) {
                    flush(i)
                    val s = out.length
                    out.append(src.substring(i + 2, j))
                    out.setSpan(StrikethroughSpan(), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j + 2
                    continue
                }
            }
            if (c == '*' && !src.startsWith("**", i)) {
                val j = src.indexOf('*', i + 1)
                if (j > i + 1) {
                    flush(i)
                    val s = out.length
                    out.append(src.substring(i + 1, j))
                    out.setSpan(StyleSpan(Typeface.ITALIC), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j + 1
                    continue
                }
            }
            if (c == '[') {
                val close = src.indexOf(']', i)
                val open = if (close > i) src.indexOf('(', close) else -1
                val end2 = if (open > close) src.indexOf(')', open) else -1
                if (end2 > open && open > close) {
                    flush(i)
                    val s = out.length
                    out.append(src.substring(i + 1, close))
                    out.setSpan(URLSpan(src.substring(open + 1, end2)), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(UnderlineSpan(), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(link), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end2 + 1
                    continue
                }
            }
            plain.append(c)
            i++
        }
        flush(src.length)
        if (boldAll) out.setSpan(StyleSpan(Typeface.BOLD), 0, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.replace(start, end, out)
    }

    /** Только текст, без разметки — для заголовков диалогов и превью. */
    fun plain(src: String): String = src
        .replace(Regex("```[a-zA-Z0-9+#._-]*"), "")
        .replace(Regex("`"), "")
        .replace(Regex("\\*\\*|\\*|~~|^#{1,6}\\s*|\\[(.*?)]\\((.*?)\\)", RegexOption.MULTILINE), "$1")
        .trim()
}
