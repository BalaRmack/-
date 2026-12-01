package com.aipocket.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.content.ContextCompat

/**
 * Поле для кода: моноширинный шрифт, без мягкого переноса (горизонтальный скролл),
 * номера строк рисуются внутри самого поля и не «уезжают» при скролле.
 */
class CodeEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatEditText(context, attrs) {

    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private val curPaint = Paint()

    var showLineNumbers = true
        set(value) {
            field = value
            updatePadding()
        }

    private var gutterW = 0f

    init {
        typeface = Typeface.MONOSPACE
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setHorizontallyScrolling(true)
        isSingleLine = false
        setLineSpacing(context.dp(3f), 1f)
        numPaint.typeface = Typeface.MONOSPACE
        bgPaint.color = ContextColors.editorGutter(context)
        curPaint.color = ContextColors.brand(context)
        updatePadding()
    }

    fun applyStyle(sizeSp: Float, lineNumbers: Boolean) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        showLineNumbers = lineNumbers
        post {
            updatePadding()
            invalidate()
        }
    }

    private fun letterWidth(): Float = numPaint.measureText("0")

    private fun computeGutter(): Float {
        val l = layout
        val lines = if (l != null) l.lineCount else 1
        val digits = lines.coerceAtLeast(1).toString().length.coerceAtLeast(2)
        numPaint.textSize = textSize * 0.82f
        return digits * letterWidth() + context.dp(16f)
    }

    private fun updatePadding() {
        gutterW = computeGutter()
        val pad = if (showLineNumbers) gutterW.toInt() else context.dp(10)
        if (paddingLeft != pad) setPadding(pad, paddingTop, context.dp(10), paddingBottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updatePadding()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        val needPad = if (text == null) 0 else {
            val lines = text.count { it == '\n' } + 1
            val digits = lines.toString().length.coerceAtLeast(2)
            val guess = digits * letterWidth() + context.dp(16f)
            if (Math.abs(guess - gutterW) > 0.5f) 1 else 0
        }
        if (needPad == 1) post { updatePadding() }
    }

    override fun onDraw(canvas: Canvas) {
        if (showLineNumbers) {
            val layout = layout
            val scrollX = if (layout != null) scrollX.toFloat() else 0f
            canvas.save()
            canvas.translate(scrollX, 0f)
            canvas.drawRect(0f, 0f, gutterW, height.toFloat(), bgPaint)
            if (layout != null) {
                numPaint.color = ContextColors.gutterText(context)
                numPaint.textSize = textSize * 0.82f
                val count = layout.lineCount
                if (count <= 4000) {
                    for (i in 0 until count) {
                        val baseline = layout.getLineBaseline(i).toFloat()
                        val label = (i + 1).toString()
                        val x = gutterW - context.dp(8f) - numPaint.measureText(label)
                        canvas.drawText(label, x, baseline, numPaint)
                    }
                    curPaint.alpha = 22
                    val curLine = layout.getLineForOffset(selectionStart.coerceIn(0, text?.length ?: 0))
                    canvas.drawRect(
                        0f,
                        layout.getLineTop(curLine).toFloat(),
                        width.toFloat(),
                        layout.getLineBottom(curLine).toFloat(),
                        curPaint
                    )
                }
            }
            canvas.restore()
        }
        super.onDraw(canvas)
    }
}

object ContextColors {
    fun editorBg(ctx: Context): Int = color(ctx, R.color.editor_bg)
    fun editorGutter(ctx: Context): Int = color(ctx, R.color.editor_gutter)
    fun gutterText(ctx: Context): Int = color(ctx, R.color.editor_gutter_text)
    fun brand(ctx: Context): Int = color(ctx, R.color.brand)

    private fun color(ctx: Context, res: Int): Int = ContextCompat.getColor(ctx, res)
}
