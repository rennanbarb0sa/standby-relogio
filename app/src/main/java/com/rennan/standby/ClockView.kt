package com.rennan.standby

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Random
import kotlin.math.max
import kotlin.math.min

/** Desenha o relógio grande em qualquer um dos 8 estilos. */
class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Na tela de configurações: sem movimento anti-marca e sem vermelho noturno. */
    var preview = false

    private val prefs = Prefs(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = Rect()
    private val rnd = Random()
    private var shiftX = 0f
    private var shiftY = 0f
    private var lastMinute = -1
    private val dateFmt = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR"))

    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 10L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val st = Styles.get(prefs.style)
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)
        val night = !preview && prefs.nightRed && (hour >= 22 || hour < 6)
        val gradient = !night && prefs.color == Palette.GRADIENT
        val base = if (night) Palette.NIGHT_RED else Palette.colorOf(prefs)
        val op = prefs.opacity.coerceIn(20, 100) / 100f

        // Move o relógio um pouquinho a cada minuto para não marcar a tela
        if (!preview && minute != lastMinute) {
            lastMinute = minute
            shiftX = (rnd.nextFloat() * 2f - 1f) * w * 0.012f
            shiftY = (rnd.nextFloat() * 2f - 1f) * h * 0.015f
        }

        canvas.drawColor(Color.BLACK)
        if (st.kind == Kind.GLASS) drawWallpaper(canvas, w, h, base)

        val text = if (prefs.showSeconds)
            String.format(Locale.US, "%02d:%02d:%02d", hour, minute, second)
        else
            String.format(Locale.US, "%02d:%02d", hour, minute)

        // Medidas com tamanho de referência 100
        val tf = Fonts.get(context, st)
        fill.typeface = tf
        edge.typeface = tf
        fill.textAlign = Paint.Align.CENTER
        edge.textAlign = Paint.Align.CENTER
        fill.shader = null
        edge.shader = null
        fill.clearShadowLayer()
        fill.textSize = 100f
        var digitW = 0f
        for (d in '0'..'9') digitW = max(digitW, fill.measureText(d.toString()))
        val colonW = fill.measureText(":")
        fill.getTextBounds("0", 0, 1, bounds)
        val digitH = max(1f, bounds.height().toFloat())

        val overlapOn = st.overlapCapable && prefs.overlap
        val digitStep = digitW * (if (overlapOn) 0.80f else 1f + st.tracking)
        val colonStep = colonW * (if (overlapOn) 1.25f else 1.1f)
        val steps100 = text.map { if (it == ':') colonStep else digitStep }
        val total100 = steps100.sum()

        val showDate = prefs.showDate
        val maxW = w * 0.92f
        val maxH = h * (if (showDate) 0.68f else 0.84f) / st.stretchY
        val scale = min(maxW / total100, maxH / digitH)
        val size = 100f * scale
        fill.textSize = size
        edge.textSize = size
        val steps = steps100.map { it * scale }
        val total = total100 * scale
        fill.getTextBounds("0", 0, 1, bounds)
        val baseline = -(bounds.top + bounds.bottom) / 2f
        val dH = bounds.height().toFloat()
        val top = -dH / 2f
        val bottom = dH / 2f

        val cx = w / 2f + shiftX
        val cy = (if (showDate) h * 0.43f else h * 0.5f) + shiftY

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(1f, st.stretchY)
        when (st.kind) {
            Kind.SOLID -> drawSolid(canvas, st, text, steps, total, baseline, base, gradient, op, overlapOn, size)
            Kind.TRANSLUCENT -> drawTranslucent(canvas, text, steps, total, baseline, base, gradient, op, size, top, bottom)
            Kind.GLASS -> drawGlass(canvas, text, steps, total, baseline, op, size, top, bottom)
        }
        canvas.restore()

        if (showDate) {
            datePaint.typeface = Fonts.get(context, Styles.get(7))
            datePaint.textSize = h * 0.065f
            datePaint.color = when {
                st.kind == Kind.GLASS || gradient -> Color.WHITE
                else -> Palette.lighten(base, 0.25f)
            }
            datePaint.alpha = (255 * 0.8f * max(op, 0.5f)).toInt()
            val label = dateFmt.format(cal.time).replaceFirstChar { it.uppercase() }
            val y = cy + dH * st.stretchY / 2f + h * 0.13f
            canvas.drawText(label, w / 2f + shiftX, min(y, h * 0.95f), datePaint)
        }
    }

    private fun xs(steps: List<Float>, total: Float): FloatArray {
        val out = FloatArray(steps.size)
        var x = -total / 2f
        for (i in steps.indices) {
            out[i] = x + steps[i] / 2f
            x += steps[i]
        }
        return out
    }

    /** Estilos 1 a 6: cor sólida, com dois tons e números sobrepostos opcionais. */
    private fun drawSolid(
        c: Canvas, st: ClockStyle, text: String, steps: List<Float>, total: Float, baseline: Float,
        base: Int, gradient: Boolean, op: Float, overlap: Boolean, size: Float
    ) {
        val dark = Palette.darken(base, 0.78f)
        val colon = Palette.lighten(base, 0.45f)
        val shader: Shader? = if (gradient)
            LinearGradient(-total / 2f, 0f, total / 2f, 0f, Palette.GRADIENT_COLORS, null, Shader.TileMode.CLAMP)
        else null
        edge.strokeWidth = size * 0.075f
        val pos = xs(steps, total)
        var digitIdx = 0
        for (i in text.indices) {
            val ch = text[i]
            val s = ch.toString()
            val isColon = ch == ':'
            val col = when {
                isColon -> colon
                st.twoTone && !gradient && digitIdx % 2 == 0 -> dark
                else -> base
            }
            if (!isColon) digitIdx++
            fill.color = col
            edge.color = col
            fill.shader = if (isColon) null else shader
            edge.shader = fill.shader
            val layered = !isColon && (overlap || (st.roundStroke && op < 0.999f))
            if (layered) {
                val a = if (overlap) 0.82f * op else op
                c.saveLayerAlpha(null, (255 * a).toInt())
            } else {
                fill.alpha = (255 * op).toInt()
                edge.alpha = fill.alpha
            }
            if (st.roundStroke && !isColon) c.drawText(s, pos[i], baseline, edge)
            c.drawText(s, pos[i], baseline, fill)
            if (layered) c.restore()
        }
        fill.shader = null
        edge.shader = null
    }

    /** Estilo 8: igual ao relógio da TV, meio translúcido com borda clara. */
    private fun drawTranslucent(
        c: Canvas, text: String, steps: List<Float>, total: Float, baseline: Float,
        base: Int, gradient: Boolean, op: Float, size: Float, top: Float, bottom: Float
    ) {
        fill.color = Color.WHITE
        if (gradient) {
            fill.shader = LinearGradient(-total / 2f, 0f, total / 2f, 0f, Palette.GRADIENT_COLORS, null, Shader.TileMode.CLAMP)
            fill.alpha = (255 * 0.75f * op).toInt()
        } else {
            fill.shader = LinearGradient(0f, top, 0f, bottom,
                Palette.withAlpha(base, 0.90f * op), Palette.withAlpha(base, 0.50f * op), Shader.TileMode.CLAMP)
        }
        val glow = if (gradient) Palette.GRADIENT_COLORS[1] else base
        fill.setShadowLayer(size * 0.05f, 0f, 0f, Palette.withAlpha(glow, 0.35f * op))

        edge.strokeWidth = max(1.5f, size * 0.008f)
        edge.color = Color.WHITE
        edge.shader = LinearGradient(0f, top, 0f, bottom,
            intArrayOf(
                Palette.withAlpha(Color.WHITE, 0.90f * op),
                Palette.withAlpha(Color.WHITE, 0.15f * op),
                Palette.withAlpha(Color.WHITE, 0.35f * op)
            ),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

        val pos = xs(steps, total)
        for (i in text.indices) {
            val s = text[i].toString()
            c.drawText(s, pos[i], baseline, fill)
            c.drawText(s, pos[i], baseline, edge)
        }
        fill.clearShadowLayer()
        fill.shader = null
        edge.shader = null
    }

    /** Estilo 7: vidro fosco do iOS 26, sobre um fundo colorido. */
    private fun drawGlass(
        c: Canvas, text: String, steps: List<Float>, total: Float, baseline: Float,
        op: Float, size: Float, top: Float, bottom: Float
    ) {
        val g = 0.4f + 0.6f * op // força do vidro
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, top, 0f, bottom,
            Palette.withAlpha(Color.WHITE, 0.45f * g), Palette.withAlpha(Color.WHITE, 0.14f * g), Shader.TileMode.CLAMP)
        fill.setShadowLayer(size * 0.06f, 0f, size * 0.03f, Color.argb(100, 0, 0, 0))

        edge.strokeWidth = max(2f, size * 0.012f)
        edge.color = Color.WHITE
        edge.shader = LinearGradient(0f, top, 0f, bottom,
            intArrayOf(
                Palette.withAlpha(Color.WHITE, 0.95f),
                Palette.withAlpha(Color.WHITE, 0.15f),
                Palette.withAlpha(Color.WHITE, 0.05f),
                Palette.withAlpha(Color.WHITE, 0.60f)
            ),
            floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP)

        val pos = xs(steps, total)
        for (i in text.indices) {
            val s = text[i].toString()
            c.drawText(s, pos[i], baseline, fill)
            c.drawText(s, pos[i], baseline, edge)
        }
        fill.clearShadowLayer()
        fill.shader = null
        edge.shader = null
    }

    /** Fundo em degradê suave para o estilo Vidro, a partir da cor escolhida. */
    private fun drawWallpaper(c: Canvas, w: Float, h: Float, base: Int) {
        c.drawColor(Palette.darken(base, 0.22f))
        val blobs = listOf(
            Triple(floatArrayOf(0.18f, 0.25f, 0.60f), Palette.hueShift(base, 35f), 0.95f),
            Triple(floatArrayOf(0.85f, 0.85f, 0.65f), base, 0.95f),
            Triple(floatArrayOf(0.56f, 0.05f, 0.38f), Palette.hueShift(base, -40f), 0.85f)
        )
        val m = max(w, h)
        for ((p, col, a) in blobs) {
            val x = p[0] * w
            val y = p[1] * h
            val r = p[2] * m
            bgPaint.shader = RadialGradient(x, y, r,
                intArrayOf(Palette.withAlpha(col, a), Palette.withAlpha(col, 0f)), null, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, bgPaint)
        }
        bgPaint.shader = null
    }
}
