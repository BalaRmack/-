package com.aipocket.app

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.core.content.ContextCompat

/**
 * Лёгкая подсветка синтаксиса регэкспами — без внешних либ и без дерева разбора.
 * Перекраска только вне строк и комментариев, поэтому на телефонах не тормозит.
 */
object SyntaxHighlighter {

    private val COMMON = listOf(
        "if", "else", "for", "while", "do", "return", "break", "continue", "switch", "case", "default",
        "try", "catch", "finally", "throw", "new", "delete", "typeof", "instanceof", "in", "of", "and",
        "or", "not", "null", "nil", "none", "true", "false", "this", "super", "import", "from", "export",
        "as", "async", "await", "yield", "with", "pass", "elif", "lambda", "is", "class", "struct", "enum",
        "interface", "type", "extends", "implements", "fun", "func", "function", "def", "var", "let",
        "const", "val", "static", "public", "private", "protected", "internal", "open", "override",
        "final", "abstract", "sealed", "data", "object", "when", "match", "yield", "go", "defer",
        "package", "require", "module", "namespace", "using", "operator", "implicit", "companion",
        "init", "secondary", "suspend", "inline", "out", "ref", "params", "where", "is", "by", "throw"
    ).distinct()

    fun highlight(ctx: Context, e: Editable, lang: String) {
        val text = e.toString()
        clear(e)
        if (text.isEmpty() || text.length > 250_000) return
        val covered = BooleanArray(text.length)

        val comment = ContextCompat.getColor(ctx, R.color.syn_comment)
        val string = ContextCompat.getColor(ctx, R.color.syn_string)
        val number = ContextCompat.getColor(ctx, R.color.syn_number)
        val keyword = ContextCompat.getColor(ctx, R.color.syn_keyword)
        val func = ContextCompat.getColor(ctx, R.color.syn_func)
        val type = ContextCompat.getColor(ctx, R.color.syn_type)

        // сначала комментарии и строки — их не трогаем другими правилами
        for (re in commentRegexes(lang)) collect(text, re) { s, en -> put(e, text, s, en, ForegroundColorSpan(comment), true); mark(covered, s, en) }
        for (rng in stringRanges(text)) {
            val ok = coveredOk(covered, rng.first, rng.second)
            mark(covered, rng.first, rng.second)
            put(e, text, rng.first, rng.second, ForegroundColorSpan(string), ok)
        }
        // числа / ключевые слова / функции / типы
        for ((re, color) in listOf(
                Regex("\\b\\d[\\d_]*\\.?[\\d_]*([eE][-+]?\\d+)?\\b") to number,
                Regex("\\b(" + COMMON.joinToString("|") { Regex.escape(it) } + ")\\b") to keyword,
                Regex("\\b[A-Za-z_][A-Za-z0-9_]*(?=\\s*\\()") to func,
                Regex("\\b[A-Z][A-Za-z0-9_]{1,}\\b") to type
            )
        ) {
            for (m in re.findAll(text)) {
                val s = m.range.first
                val en = m.range.last + 1
                if (!coveredOk(covered, s, en)) continue
                put(e, text, s, en, ForegroundColorSpan(color), true)
                if (color == keyword) e.setSpan(StyleSpan(Typeface.BOLD), s, en, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                mark(covered, s, en)
            }
        }
    }

    private fun clear(e: Editable) {
        for (sp in e.getSpans(0, e.length, ForegroundColorSpan::class.java)) e.removeSpan(sp)
        for (sp in e.getSpans(0, e.length, StyleSpan::class.java)) e.removeSpan(sp)
    }

    private fun coveredOk(covered: BooleanArray, s: Int, en: Int): Boolean {
        if (covered.size == 0) return true
        var i = s
        while (i < en && i < covered.size) {
            if (covered[i]) return false
            i++
        }
        return true
    }

    private fun mark(covered: BooleanArray, s: Int, en: Int) {
        var i = s
        while (i < en && i < covered.size) {
            covered[i] = true
            i++
        }
    }

    private fun put(
        e: Editable,
        text: String,
        s: Int,
        en: Int,
        span: Any,
        ok: Boolean
    ) {
        if (!ok || s < 0 || en > text.length || s >= en) return
        try {
            e.setSpan(span, s, en, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        } catch (ignored: Exception) {
        }
    }

    private fun collect(text: String, re: Regex, on: (Int, Int) -> Unit) {
        for (m in re.findAll(text)) on(m.range.first, m.range.last + 1)
    }

    private fun commentRegexes(lang: String): List<Regex> = when (lang) {
        "python", "bash", "powershell", "yaml", "ini", "ruby", "r", "toml", "shell" ->
            listOf(Regex("#[^\\n]*"))
        "html", "xml", "markdown", "css" ->
            listOf(Regex("<!--(?:(?!-->)[\\s\\S])*-->"), Regex("/\\*(?:(?!\\*/)[\\s\\S])*\\*/"))
        else -> listOf(
            Regex("//[^\\n]*"),
            Regex("/\\*(?:(?!\\*/)[\\s\\S])*\\*/")
        )
    }

    /** Сканируем строки вручную: тройные кавычки, одинарные/двойные/backtick, экранирование. */
    private fun stringRanges(text: String): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"' || c == '\'' || c == '`') {
                val triple = text.startsWith("$c$c$c", i)
                val delim = if (triple) "$c$c$c" else c.toString()
                var j = i + delim.length
                var closed = false
                while (j < text.length) {
                    if (text[j] == '\\') {
                        j += 2
                        continue
                    }
                    if (!triple && text[j] == '\n') break
                    if (text.startsWith(delim, j)) {
                        j += delim.length
                        closed = true
                        break
                    }
                    j++
                }
                if (closed) {
                    out.add(i to j)
                    i = j
                    continue
                }
            }
            i++
        }
        return out
    }
}
