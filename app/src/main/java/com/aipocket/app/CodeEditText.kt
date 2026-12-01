package com.aipocket.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.content.ContextCompat

/**
 * Поле для кода: моноширинный шрифт, мягкий перенос выключен (скролл по горизонтали),
 * номера строк рисуются внутри поля.
 *
 * Важно: ширина номера-полосы зависит ТОЛЬКО от числа логических строк в тексте.
 * Если привязать её к layout.lineCount (это строки с учётом переноса), получается
 * цикл: padding → ширина → lineCount → padding → … и приложение падает/виснет
 * ровно в момент открытия вкладки «Код».
 */
class CodeEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatEditText(context, attrs) {

    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private val curPaint = Paint()

    private var gutterW = 0f
    private var gutterDigits = 2
    private var numColor = 0
    private var drawing = false

    var showLineNumbers = true
        set(value) {
            field = value
            syncPadding()
        }

    init {
        typeface = Typeface.MONOSPACE
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        includeFontPadding = true
        setLineSpacing(context.dp(3f), 1.0f)
        numPaint.typeface = Typeface.MONOSPACE
        bgPaint.color = ContextColors.editorGutter(context)
        curPaint.color = ContextColors.brand(context)
        numColor = ContextColors.gutterText(context)
        // без мягкого переноса: одна логическая строка = одна строка в layout
        setHorizontallyScrolling(true)
        syncPadding()
    }

    fun applyStyle(sizeSp: Float, lineNumbers: Boolean) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        showLineNumbers = lineNumbers
        syncPadding()
        invalidate()
    }

    fun refreshColors(context: Context) {
        bgPaint.color = ContextColors.editorGutter(context)
        curPaint.color = ContextColors.brand(context)
        numColor = ContextColors.gutterText(context)
        invalidate()
    }

    private fun letterWidth(): Float {
        numPaint.textSize = textSize * 0.82f
        return numPaint.measureText("0")
    }

    private fun logicalLineCount(): Int {
        val t = text ?: return 1
        var n = 1
        for (i in 0 until t.length) if (t[i] == '\n') n++
        return n
    }

    /** Пересчитывает полосу номеров; вызывается только при смене текста/стиля. */
    private fun syncPadding() {
        val digits = logicalLineCount().toString().length.coerceIn(2, 6)
        val width = if (showLineNumbers) digits * letterWidth() + context.dp(16f) else 0f
        val pad = if (showLineNumbers) width.toInt() else context.dp(12)
        gutterDigits = digits
        gutterW = width
        if (paddingLeft != pad) setPadding(pad, paddingTop, context.dp(12), paddingBottom)
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        // полосу пересчитываем только когда реально появилась/исчезла строка —
        // иначе на большом файле каждое нажатие клавиши ходит по всему тексту
        var broke = false
        if (text != null) {
            var i = start
            val stop = (start + lengthAfter).coerceAtMost(text.length)
            while (i < stop) {
                if (text[i] == '\n') { broke = true; break }
                i++
            }
        }
        if (!broke && lengthAfter == 0) broke = lengthBefore > 0
        if (!broke) return
        val lines = logicalLineCount()
        val digits = lines.toString().length.coerceIn(2, 6)
        if (digits != gutterDigits) post { syncPadding() }
    }

    override fun onDraw(canvas: Canvas) {
        if (showLineNumbers && !drawing) {
            drawing = true
            try {
                drawGutter(canvas)
            } catch (t: Throwable) {
                /* полоса номеров — только косметика, ронять редактор она не вправе */
            } finally {
                drawing = false
            }
        }
        super.onDraw(canvas)
    }

    private fun drawGutter(canvas: Canvas) {
        val layout = layout ?: return
        val body = text
        val len = if (body == null) 0 else body.length
        canvas.save()
        canvas.translate(scrollX.toFloat(), 0f)
        canvas.drawRect(0f, 0f, gutterW, height.toFloat(), bgPaint)
        if (len > 400_000) {
            canvas.restore()
            return
        }
        numPaint.color = numColor
        numPaint.textSize = textSize * 0.82f
        val right = gutterW - context.dp(9f)
        // моноширинный: ширина всех номеров одинакова, считаем один раз
        val labelW = numPaint.measureText("0") * gutterDigits
        val t = body!!
        var lineStart = 0
        var number = 1
        while (lineStart <= len && number <= 4000) {
            var nl = lineStart
            while (nl < len && t[nl] != '\n') nl++
            val visual = layout.getLineForOffset(if (lineStart > len) len else lineStart)
            if (visual >= 0 && visual < layout.lineCount) {
                val baseline = layout.getLineBaseline(visual).toFloat()
                canvas.drawText(number.toString(), right - labelW, baseline, numPaint)
            }
            if (nl >= len) break
            lineStart = nl + 1
            number++
        }
        curPaint.alpha = 20
        val currentLine = layout.getLineForOffset(selectionStart.coerceIn(0, len))
        if (currentLine >= 0 && currentLine < layout.lineCount) {
            canvas.drawRect(
                0f,
                layout.getLineTop(currentLine).toFloat(),
                width.toFloat(),
                layout.getLineBottom(currentLine).toFloat(),
                curPaint
            )
        }
        canvas.restore()
    }
}

object ContextColors {
    fun editorBg(ctx: Context): Int = color(ctx, R.color.editor_bg)
    fun editorGutter(ctx: Context): Int = color(ctx, R.color.editor_gutter)
    fun gutterText(ctx: Context): Int = color(ctx, R.color.editor_gutter_text)
    fun brand(ctx: Context): Int = color(ctx, R.color.brand)
    fun textPrimary(ctx: Context): Int = color(ctx, R.color.text_primary)
    fun textDim(ctx: Context): Int = color(ctx, R.color.text_secondary)

    private fun color(ctx: Context, res: Int): Int = ContextCompat.getColor(ctx, res)
}
