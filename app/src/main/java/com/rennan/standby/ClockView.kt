package com.rennan.standby

import android.app.AlarmManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Random
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Desenha o relógio grande em qualquer um dos estilos. */
class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Na tela de configurações: sem movimento anti-marca e sem modo noturno. */
    var preview = false
    /** Versão menor, ao lado de um cartão: sem data e sem alarme. */
    var compact = false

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
    private val alarmFmt = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
    private val alarmDayFmt = SimpleDateFormat("EEE HH:mm", Locale("pt", "BR"))

    // animação da troca de números
    private var shownText = ""
    private var prevText = ""
    private var animStart = 0L
    private var animP = 1f

    // foto de fundo do estilo Vidro
    private var photoKey = ""
    private var photo: Bitmap? = null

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
        val night = !preview && isNightNow(prefs)
        val gradient = !night && prefs.color == Palette.GRADIENT
        val base = if (night) Palette.NIGHT_RED else Palette.colorOf(prefs)
        val op = (prefs.opacity.coerceIn(20, 100) / 100f) * (if (night) 0.6f else 1f)

        // Move o relógio um pouquinho a cada minuto para não marcar a tela
        if (!preview && minute != lastMinute) {
            lastMinute = minute
            shiftX = (rnd.nextFloat() * 2f - 1f) * w * 0.012f
            shiftY = (rnd.nextFloat() * 2f - 1f) * h * 0.015f
        }

        canvas.drawColor(Color.BLACK)
        if (st.kind == Kind.GLASS) {
            if (night) canvas.drawColor(Color.BLACK) else drawWallpaper(canvas, w, h, base)
        }

        val showDate = prefs.showDate && !compact
        val alarm = if (!compact && prefs.showAlarm) nextAlarm() else null
        val extraLines = (if (showDate) 1 else 0) + (if (alarm != null) 1 else 0)

        if (st.kind == Kind.ANALOG) {
            drawAnalog(canvas, w, h, base, gradient, op, cal, extraLines)
            drawFooter(canvas, w, h, h * 0.5f + min(w, h * (if (extraLines > 0) 0.72f else 0.88f)) / 2f,
                st, base, gradient, op, cal, showDate, alarm)
            return
        }

        val hDisp = if (prefs.use12h) (if (hour % 12 == 0) 12 else hour % 12) else hour
        val text = if (prefs.showSeconds)
            String.format(Locale.US, "%02d:%02d:%02d", hDisp, minute, second)
        else
            String.format(Locale.US, "%02d:%02d", hDisp, minute)

        // animação: guarda o texto anterior quando muda
        if (text != shownText) {
            prevText = shownText
            shownText = text
            animStart = System.currentTimeMillis()
        }
        animP = if (!prefs.animate || prevText.length != text.length) 1f
        else ((System.currentTimeMillis() - animStart) / 450f).coerceIn(0f, 1f)
        if (animP < 1f) postInvalidateOnAnimation()

        if (st.kind == Kind.FLIP) {
            val bottomY = drawFlip(canvas, w, h, base, night, op, extraLines, if (prefs.use12h) (if (hour < 12) "AM" else "PM") else null)
            drawFooter(canvas, w, h, bottomY, st, base, gradient, op, cal, showDate, alarm)
            return
        }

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

        val maxW = w * 0.92f
        val hShare = when (extraLines) { 0 -> 0.84f; 1 -> 0.68f; else -> 0.60f }
        val maxH = h * hShare / st.stretchY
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
        val cy = when (extraLines) { 0 -> h * 0.5f; 1 -> h * 0.43f; else -> h * 0.39f } + shiftY

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(1f, st.stretchY)
        when (st.kind) {
            Kind.SOLID -> drawSolid(canvas, st, text, steps, total, baseline, base, gradient, op, overlapOn, size, dH, null)
            Kind.RAINBOW -> drawSolid(canvas, st, text, steps, total, baseline, base, false, op, overlapOn, size, dH,
                if (night) null else Palette.RAINBOWS[prefs.rainbowPalette.coerceIn(0, Palette.RAINBOWS.size - 1)])
            Kind.FLIP -> {}
            Kind.TRANSLUCENT -> drawTranslucent(canvas, text, steps, total, baseline, base, gradient, op, size, top, bottom, dH)
            Kind.GLASS -> drawGlass(canvas, text, steps, total, baseline, op, size, top, bottom, dH)
            Kind.ANALOG -> {}
        }
        canvas.restore()

        drawFooter(canvas, w, h, cy + dH * st.stretchY / 2f, st, base, gradient, op, cal, showDate, alarm)
    }

    /** Data e próximo alarme embaixo do relógio. */
    private fun drawFooter(
        canvas: Canvas, w: Float, h: Float, clockBottom: Float, st: ClockStyle,
        base: Int, gradient: Boolean, op: Float, cal: Calendar, showDate: Boolean, alarm: String?
    ) {
        if (!showDate && alarm == null) return
        datePaint.typeface = Fonts.get(context, Styles.get(7))
        datePaint.textSize = h * 0.062f
        datePaint.color = when {
            st.kind == Kind.GLASS || gradient -> Color.WHITE
            else -> Palette.lighten(base, 0.25f)
        }
        datePaint.alpha = (255 * 0.8f * max(op, 0.5f)).toInt()
        var y = clockBottom + h * 0.12f
        if (showDate) {
            val label = dateFmt.format(cal.time).replaceFirstChar { it.uppercase() }
            canvas.drawText(label, w / 2f + shiftX, min(y, h * 0.93f), datePaint)
            y += h * 0.085f
        }
        if (alarm != null) {
            datePaint.textSize = h * 0.052f
            datePaint.alpha = (255 * 0.65f * max(op, 0.5f)).toInt()
            canvas.drawText("⏰ $alarm", w / 2f + shiftX, min(y, h * 0.96f), datePaint)
        }
    }

    /** Próximo alarme do relógio do celular (não precisa de permissão). */
    private fun nextAlarm(): String? {
        return try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val info = am.nextAlarmClock ?: return null
            val t = info.triggerTime
            val diff = t - System.currentTimeMillis()
            if (diff < 0 || diff > 7L * 24 * 3600 * 1000) return null
            val today = Calendar.getInstance()
            val at = Calendar.getInstance().apply { timeInMillis = t }
            val sameDayOrTomorrowMorning = diff < 20L * 3600 * 1000
            if (sameDayOrTomorrowMorning || at.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR))
                "Alarme " + alarmFmt.format(at.time)
            else
                "Alarme " + alarmDayFmt.format(at.time)
        } catch (e: Exception) {
            null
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

    /** Desenha um caractere; se ele acabou de mudar, faz o número antigo subir e o novo entrar. */
    private fun drawAnimated(c: Canvas, i: Int, dH: Float, draw: (String) -> Unit) {
        val now = shownText.getOrNull(i) ?: return
        val old = prevText.getOrNull(i)
        if (animP >= 1f || old == null || old == now) {
            draw(now.toString())
            return
        }
        val e = 1f - (1f - animP) * (1f - animP) // desacelera no fim
        c.saveLayerAlpha(null, ((1f - e) * 255).toInt())
        c.translate(0f, -e * dH * 0.55f)
        draw(old.toString())
        c.restore()
        c.saveLayerAlpha(null, (e * 255).toInt())
        c.translate(0f, (1f - e) * dH * 0.55f)
        draw(now.toString())
        c.restore()
    }

    /** Estilos 1 a 6: cor sólida, com dois tons e números sobrepostos opcionais. */
    private fun drawSolid(
        c: Canvas, st: ClockStyle, text: String, steps: List<Float>, total: Float, baseline: Float,
        base: Int, gradient: Boolean, op: Float, overlap: Boolean, size: Float, dH: Float, rainbow: IntArray?
    ) {
        val dark = Palette.darken(base, 0.78f)
        val colon = rainbow?.get(4) ?: Palette.lighten(base, 0.45f)
        val shader: Shader? = if (gradient)
            LinearGradient(-total / 2f, 0f, total / 2f, 0f, Palette.GRADIENT_COLORS, null, Shader.TileMode.CLAMP)
        else null
        edge.strokeWidth = size * 0.075f
        val pos = xs(steps, total)
        var digitIdx = 0
        for (i in text.indices) {
            val ch = text[i]
            val isColon = ch == ':'
            val col = when {
                isColon -> colon
                rainbow != null -> rainbow[digitIdx % 4]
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
            val x = pos[i]
            drawAnimated(c, i, dH) { s ->
                if (st.roundStroke && !isColon) c.drawText(s, x, baseline, edge)
                c.drawText(s, x, baseline, fill)
            }
            if (layered) c.restore()
        }
        fill.shader = null
        edge.shader = null
    }

    /** Estilo 8: igual ao relógio da TV, meio translúcido com borda clara. */
    private fun drawTranslucent(
        c: Canvas, text: String, steps: List<Float>, total: Float, baseline: Float,
        base: Int, gradient: Boolean, op: Float, size: Float, top: Float, bottom: Float, dH: Float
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
            val x = pos[i]
            drawAnimated(c, i, dH) { s ->
                c.drawText(s, x, baseline, fill)
                c.drawText(s, x, baseline, edge)
            }
        }
        fill.clearShadowLayer()
        fill.shader = null
        edge.shader = null
    }

    /** Estilo 7: vidro fosco do iOS 26, sobre um fundo colorido ou foto. */
    private fun drawGlass(
        c: Canvas, text: String, steps: List<Float>, total: Float, baseline: Float,
        op: Float, size: Float, top: Float, bottom: Float, dH: Float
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
                Palette.withAlpha(Color.WHITE, 0.95f * g),
                Palette.withAlpha(Color.WHITE, 0.15f * g),
                Palette.withAlpha(Color.WHITE, 0.05f * g),
                Palette.withAlpha(Color.WHITE, 0.60f * g)
            ),
            floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP)

        val pos = xs(steps, total)
        for (i in text.indices) {
            val x = pos[i]
            drawAnimated(c, i, dH) { s ->
                c.drawText(s, x, baseline, fill)
                c.drawText(s, x, baseline, edge)
            }
        }
        fill.clearShadowLayer()
        fill.shader = null
        edge.shader = null
    }

    /** Estilo 10: placas que viram, como nos relógios de aeroporto. Retorna a base das placas. */
    private fun drawFlip(c: Canvas, w: Float, h: Float, base: Int, night: Boolean, op: Float, extraLines: Int, ampm: String?): Float {
        val now = shownText.filter { it != ':' }
        val old = prevText.filter { it != ':' }
        val n = now.length
        if (n == 0) return h / 2f
        val groups = (n + 1) / 2
        val hShare = when (extraLines) { 0 -> 0.80f; 1 -> 0.64f; else -> 0.56f }
        // largura: n placas + espaços pequenos dentro do par e maiores entre pares
        val unitW = (w * 0.9f) / (n + (n - 1) * 0.1f + (groups - 1) * 0.25f)
        val cardW = min(unitW, h * hShare / 1.5f)
        val cardH = cardW * 1.5f
        val gapIn = cardW * 0.1f
        val gapOut = cardW * 0.35f
        val total = n * cardW + (n - 1) * gapIn + (groups - 1) * (gapOut - gapIn)
        val cy = (when (extraLines) { 0 -> h * 0.5f; 1 -> h * 0.44f; else -> h * 0.40f }) + shiftY
        var x = (w - total) / 2f + shiftX
        val top = cy - cardH / 2f
        val r = cardW * 0.09f
        val hinge = cardH * 0.018f
        val a = (255 * op).toInt()
        val cardTop = Color.argb(a, 43, 43, 46)
        val cardBot = Color.argb(a, 38, 38, 41)
        val digit = if (night) Palette.withAlpha(Palette.NIGHT_RED, op) else Palette.withAlpha(Palette.lighten(base, 0.8f), op)

        fill.shader = null
        fill.clearShadowLayer()
        fill.typeface = Fonts.get(context, Styles.get(9))
        fill.textAlign = Paint.Align.CENTER
        fill.textSize = cardH * 0.74f
        fill.getTextBounds("0", 0, 1, bounds)
        val baseOff = -(bounds.top + bounds.bottom) / 2f
        val e = if (animP >= 1f) 1f else 1f - (1f - animP) * (1f - animP)

        fun half(left: Float, ch: Char, topHalf: Boolean, scaleY: Float) {
            val mid = top + cardH / 2f
            c.save()
            if (topHalf) c.clipRect(left, top, left + cardW, mid - hinge / 2f)
            else c.clipRect(left, mid + hinge / 2f, left + cardW, top + cardH)
            c.scale(1f, scaleY, left + cardW / 2f, mid)
            bgPaint.shader = null
            bgPaint.style = Paint.Style.FILL
            bgPaint.color = if (topHalf) cardTop else cardBot
            c.drawRoundRect(RectF(left, top, left + cardW, top + cardH), r, r, bgPaint)
            fill.color = digit
            c.drawText(ch.toString(), left + cardW / 2f, mid + baseOff, fill)
            c.restore()
        }

        for (i in 0 until n) {
            val ch = now[i]
            val prev = old.getOrNull(i)
            val flipping = e < 1f && prev != null && prev != ch && old.length == now.length
            // metade de cima: número novo; metade de baixo: antigo até a placa terminar de cair
            half(x, ch, true, 1f)
            half(x, if (flipping) prev!! else ch, false, 1f)
            if (flipping) {
                if (e < 0.5f) half(x, prev!!, true, 1f - e * 2f)
                else half(x, ch, false, (e - 0.5f) * 2f)
            }
            if (i == 0 && ampm != null) {
                datePaint.typeface = Typeface.DEFAULT_BOLD
                datePaint.textAlign = Paint.Align.LEFT
                datePaint.textSize = cardH * 0.08f
                datePaint.color = Color.argb((a * 0.85f).toInt(), 220, 220, 220)
                c.drawText(ampm, x + cardW * 0.08f, top + cardH - cardH * 0.06f, datePaint)
                datePaint.textAlign = Paint.Align.CENTER
            }
            x += cardW + (if (i % 2 == 1) gapOut else gapIn)
        }
        return top + cardH
    }

    /** Estilo 9: relógio de ponteiros. */
    private fun drawAnalog(
        c: Canvas, w: Float, h: Float, base: Int, gradient: Boolean, op: Float, cal: Calendar, extraLines: Int
    ) {
        val d = min(w * 0.9f, h * (if (extraLines > 0) 0.72f else 0.88f))
        val r = d / 2f
        val cx = w / 2f + shiftX
        val cy = (if (extraLines > 0) h * 0.42f else h * 0.5f) + shiftY
        val accent = if (gradient) Palette.GRADIENT_COLORS[0] else base
        val handCol = if (isNightNow(prefs) && !preview) Palette.NIGHT_RED else Color.WHITE
        val a = (255 * op).toInt()

        // mostrador
        bgPaint.shader = null
        bgPaint.style = Paint.Style.FILL
        bgPaint.color = Color.rgb(17, 17, 19)
        c.drawCircle(cx, cy, r, bgPaint)
        edge.shader = null
        edge.color = Palette.withAlpha(accent, 0.6f * op)
        edge.strokeWidth = r * 0.02f
        c.drawCircle(cx, cy, r, edge)

        // marcas das horas
        edge.color = Palette.withAlpha(handCol, 0.55f * op)
        for (i in 0 until 60) {
            val ang = Math.toRadians(i * 6.0)
            val long = i % 5 == 0
            if (!long) continue
            val r1 = r * 0.86f
            val r2 = r * 0.93f
            edge.strokeWidth = r * 0.025f
            c.drawLine(cx + (sin(ang) * r1).toFloat(), cy - (cos(ang) * r1).toFloat(),
                cx + (sin(ang) * r2).toFloat(), cy - (cos(ang) * r2).toFloat(), edge)
        }
        // números 12, 3, 6, 9
        fill.shader = null
        fill.clearShadowLayer()
        fill.typeface = Fonts.get(context, Styles.get(4))
        fill.textAlign = Paint.Align.CENTER
        fill.textSize = r * 0.2f
        fill.color = handCol
        fill.alpha = (a * 0.9f).toInt()
        val nums = listOf(12 to 0.0, 3 to 90.0, 6 to 180.0, 9 to 270.0)
        for ((n, deg) in nums) {
            val ang = Math.toRadians(deg)
            val rr = r * 0.70f
            c.drawText(n.toString(), cx + (sin(ang) * rr).toFloat(),
                cy - (cos(ang) * rr).toFloat() + fill.textSize * 0.36f, fill)
        }

        val hh = cal.get(Calendar.HOUR) + cal.get(Calendar.MINUTE) / 60f
        val mm = cal.get(Calendar.MINUTE) + cal.get(Calendar.SECOND) / 60f
        fun hand(deg: Float, len: Float, width: Float, col: Int) {
            val ang = Math.toRadians(deg.toDouble())
            edge.color = col
            edge.strokeWidth = width
            c.drawLine(cx, cy, cx + (sin(ang) * len).toFloat(), cy - (cos(ang) * len).toFloat(), edge)
        }
        hand(hh * 30f, r * 0.5f, r * 0.075f, Palette.withAlpha(handCol, op))
        hand(mm * 6f, r * 0.75f, r * 0.05f, Palette.withAlpha(handCol, op))
        if (prefs.showSeconds) {
            hand(cal.get(Calendar.SECOND) * 6f, r * 0.82f, r * 0.018f, Palette.withAlpha(accent, op))
        }
        bgPaint.color = Palette.withAlpha(accent, op)
        c.drawCircle(cx, cy, r * 0.045f, bgPaint)
    }

    /** Fundo do estilo Vidro: foto escolhida ou degradê a partir da cor. */
    private fun drawWallpaper(c: Canvas, w: Float, h: Float, base: Int) {
        val bmp = loadPhoto(w.toInt(), h.toInt())
        if (bmp != null) {
            val s = max(w / bmp.width, h / bmp.height)
            val dw = bmp.width * s
            val dh = bmp.height * s
            c.drawBitmap(bmp, null, RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f), null)
            c.drawColor(Color.argb(60, 0, 0, 0))
            return
        }
        c.drawColor(Palette.darken(base, 0.22f))
        val blobs = listOf(
            Triple(floatArrayOf(0.18f, 0.25f, 0.60f), Palette.hueShift(base, 35f), 0.95f),
            Triple(floatArrayOf(0.85f, 0.85f, 0.65f), base, 0.95f),
            Triple(floatArrayOf(0.56f, 0.05f, 0.38f), Palette.hueShift(base, -40f), 0.85f)
        )
        val m = max(w, h)
        bgPaint.style = Paint.Style.FILL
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

    private fun loadPhoto(w: Int, h: Int): Bitmap? {
        val uri = prefs.glassPhoto
        if (uri.isEmpty()) return null
        val key = "$uri@${w}x$h"
        if (key == photoKey) return photo
        photoKey = key
        photo = Photos.decode(context, Uri.parse(uri), w, h)
        return photo
    }
}

/** Abre fotos já reduzidas para o tamanho da tela, para não gastar memória. */
object Photos {
    fun decode(ctx: Context, uri: Uri, w: Int, h: Int): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            // a câmera grava o giro da foto à parte (EXIF): aplica para a foto em retrato ficar em pé
            val rot = try {
                ctx.contentResolver.openInputStream(uri)?.use {
                    when (android.media.ExifInterface(it).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                        android.media.ExifInterface.ORIENTATION_ROTATE_90, android.media.ExifInterface.ORIENTATION_TRANSPOSE -> 90
                        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        android.media.ExifInterface.ORIENTATION_ROTATE_270, android.media.ExifInterface.ORIENTATION_TRANSVERSE -> 270
                        else -> 0
                    }
                } ?: 0
            } catch (e: Exception) { 0 }
            val (tw, th) = if (rot == 90 || rot == 270) h to w else w to h
            var sample = 1
            while (o.outWidth / (sample * 2) >= tw && o.outHeight / (sample * 2) >= th) sample *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
            if (rot == 0) bmp else {
                val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { if (it !== bmp) bmp.recycle() }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Versão bem desfocada e escura da foto, para preencher as laterais. */
    fun blurred(src: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(src, (src.width / 24).coerceAtLeast(2), (src.height / 24).coerceAtLeast(2), true)
        val mid = Bitmap.createScaledBitmap(small, small.width * 4, small.height * 4, true)
        if (small !== mid) small.recycle()
        return mid
    }
}
