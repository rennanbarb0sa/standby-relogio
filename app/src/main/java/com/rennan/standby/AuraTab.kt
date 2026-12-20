package com.rennan.standby

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// =====================================================================
//  Tela da Aura na Mesa: ela no centro; o diagnóstico do celular abre
//  à direita e ela desliza para a esquerda.
// =====================================================================

/** Ponte entre as ferramentas da Aura e a tela (abrir/fechar o diagnóstico por voz). */
object AuraUi {
    var diag: ((Boolean) -> Unit)? = null
}

/** Números reais do celular. */
object Diag {
    class Snap(
        val ramUsed: Long, val ramTotal: Long,
        val stoUsed: Long, val stoTotal: Long,
        val battery: Int, val charging: Boolean, val tempC: Float,
        val thermal: Int,
    )

    fun snap(ctx: Context): Snap {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val st = StatFs(Environment.getDataDirectory().path)
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0
        val temp = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val thermal = if (Build.VERSION.SDK_INT >= 29)
            ctx.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0 else 0
        return Snap(
            mi.totalMem - mi.availMem, mi.totalMem,
            st.totalBytes - st.availableBytes, st.totalBytes,
            if (scale > 0) level * 100 / scale else 0,
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            temp, thermal,
        )
    }

    fun gb(b: Long) = String.format(Locale("pt", "BR"), "%.1f GB", b / 1_073_741_824.0)
    fun gbInt(b: Long) = String.format(Locale("pt", "BR"), "%.0f GB", Math.ceil(b / 1_000_000_000.0))

    fun thermalName(t: Int) = when (t) {
        0 -> "Normal" to "sem limitar"
        1 -> "Leve" to "sem limitar"
        2 -> "Moderado" to "pode limitar"
        3 -> "Alto" to "limitando"
        4 -> "Grave" to "limitando"
        else -> "Crítico" to "esfrie o celular"
    }

    fun tempName(c: Float) = when {
        c < 38f -> "normal"
        c < 42f -> "morno"
        else -> "quente"
    }

    fun json(ctx: Context): JSONObject {
        val s = snap(ctx)
        return JSONObject()
            .put("ram_em_uso", gb(s.ramUsed)).put("ram_total", gbInt(s.ramTotal))
            .put("armazenamento_usado", gb(s.stoUsed)).put("armazenamento_total", gbInt(s.stoTotal))
            .put("armazenamento_livre_pct", 100 - (s.stoUsed * 100 / s.stoTotal.coerceAtLeast(1)))
            .put("bateria_pct", s.battery).put("carregando", s.charging)
            .put("temperatura_bateria_c", s.tempC).put("aquecimento", thermalName(s.thermal).first)
    }
}

/** Ícones desenhados (bateria, termômetro, chama). */
private class StatIcon(context: Context, private val kind: Int) : View(context) {
    var level = 0f          // bateria 0..1
    var charging = false
    var color = Color.rgb(242, 166, 90)
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val sw = h * 0.09f
        p.color = color; p.strokeWidth = sw; p.strokeCap = android.graphics.Paint.Cap.ROUND
        when (kind) {
            0 -> { // bateria
                val bw = w * 0.84f; val bh = h * 0.62f; val top = (h - bh) / 2
                p.style = android.graphics.Paint.Style.STROKE
                c.drawRoundRect(sw, top, bw, top + bh, bh * 0.25f, bh * 0.25f, p)
                p.style = android.graphics.Paint.Style.FILL
                c.drawRoundRect(bw + sw * 0.6f, top + bh * 0.3f, w - sw * 0.2f, top + bh * 0.7f, sw, sw, p)
                val inner = bw - sw * 3
                c.drawRoundRect(sw * 2.2f, top + sw * 1.2f, sw * 2.2f + inner * level.coerceIn(0.05f, 1f), top + bh - sw * 1.2f, sw, sw, p)
                if (charging) {
                    p.color = Color.rgb(29, 32, 38)
                    val cx = (sw + bw) / 2; val cy = h / 2; val s = bh * 0.38f
                    val path = android.graphics.Path().apply {
                        moveTo(cx + s * 0.25f, cy - s); lineTo(cx - s * 0.45f, cy + s * 0.12f); lineTo(cx, cy + s * 0.12f)
                        lineTo(cx - s * 0.25f, cy + s); lineTo(cx + s * 0.45f, cy - s * 0.12f); lineTo(cx, cy - s * 0.12f); close()
                    }
                    c.drawPath(path, p)
                }
            }
            1 -> { // termômetro
                val cx = w / 2; val r = h * 0.2f
                p.style = android.graphics.Paint.Style.STROKE
                c.drawRoundRect(cx - r * 0.6f, sw, cx + r * 0.6f, h - r * 2, r * 0.6f, r * 0.6f, p)
                p.style = android.graphics.Paint.Style.FILL
                c.drawCircle(cx, h - r * 1.1f, r, p)
                c.drawRect(cx - sw * 0.6f, h * 0.38f, cx + sw * 0.6f, h - r * 1.5f, p)
            }
            else -> { // chama
                p.style = android.graphics.Paint.Style.STROKE
                val path = android.graphics.Path().apply {
                    moveTo(w * 0.5f, h * 0.05f)
                    cubicTo(w * 0.58f, h * 0.3f, w * 0.88f, h * 0.42f, w * 0.85f, h * 0.66f)
                    cubicTo(w * 0.82f, h * 0.9f, w * 0.62f, h * 0.97f, w * 0.5f, h * 0.97f)
                    cubicTo(w * 0.3f, h * 0.97f, w * 0.14f, h * 0.84f, w * 0.15f, h * 0.64f)
                    cubicTo(w * 0.16f, h * 0.48f, w * 0.28f, h * 0.38f, w * 0.33f, h * 0.32f)
                    cubicTo(w * 0.35f, h * 0.44f, w * 0.4f, h * 0.5f, w * 0.47f, h * 0.52f)
                    cubicTo(w * 0.45f, h * 0.35f, w * 0.44f, h * 0.2f, w * 0.5f, h * 0.05f)
                    close()
                }
                c.drawPath(path, p)
            }
        }
    }
}

/** Painel "Diagnóstico do celular": duas fileiras de três quadros + sugestões. */
class DiagPanel(context: Context, private val onClose: () -> Unit) : LinearLayout(context) {
    private val orange = Color.rgb(242, 166, 90)
    private val green = Color.rgb(123, 224, 142)
    private val yellow = Color.rgb(240, 200, 90)
    private val red = Color.rgb(255, 110, 100)
    private val muted = Color.rgb(160, 166, 175)
    private val handler = Handler(Looper.getMainLooper())

    private inner class Tile(label: String, icon: StatIcon?, withBar: Boolean) {
        val value = TextView(context)
        val info = TextView(context)
        val bar = Bar(context)
        val view: LinearLayout = box().apply {
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(small(label), LayoutParams(0, -2, 1f))
            if (icon != null) top.addView(icon, LayoutParams(d(if (icon === batIcon) 22 else 14), d(16)))
            addView(top)
            value.textSize = 17f; value.setTextColor(Color.WHITE); value.maxLines = 1
            value.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            value.includeFontPadding = false; value.setPadding(0, d(3), 0, d(2))
            info.textSize = 10.5f; info.setTextColor(muted); info.maxLines = 1
            info.ellipsize = android.text.TextUtils.TruncateAt.END
            addView(value); addView(info)
            if (withBar) addView(bar, LayoutParams(-1, d(4)).apply { topMargin = d(5) })
        }
    }

    private class Bar(context: Context) : View(context) {
        var pct = 0f
        var c1 = Color.rgb(242, 166, 90)
        var c2 = Color.rgb(242, 166, 90)
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            val r = height / 2f
            p.shader = null
            p.color = Color.rgb(48, 51, 59); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            val end = width * pct.coerceIn(0f, 1f)
            if (end <= 0f) return
            p.shader = android.graphics.LinearGradient(0f, 0f, end, 0f, c1, c2, android.graphics.Shader.TileMode.CLAMP)
            c.drawRoundRect(0f, 0f, end, height.toFloat(), r, r, p)
        }
    }

    private val batIcon = StatIcon(context, 0)
    private val thermIcon = StatIcon(context, 1)
    private val flameIcon = StatIcon(context, 2)
    private val ram = Tile("RAM", null, true)
    private val sto = Tile("Armazenamento", null, true)
    private val bat = Tile("Bateria", batIcon, true)
    private val tmp = Tile("Temperatura", thermIcon, true)
    private val thr = Tile("Aquecimento", flameIcon, false)
    private val upd = Tile("Atualizado", null, false)
    private val pill = TextView(context)
    private val cacheTitle = TextView(context)
    private val cacheInfo = TextView(context)
    private val cacheBar = Bar(context)
    private lateinit var cacheCard: LinearLayout
    @Volatile private var cleaning = false
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 3000) }
    }

    private fun d(v: Int) = dp(context, v)

    private fun box(): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(d(10), d(7), d(10), d(8))
        background = GradientDrawable().apply {
            setColor(Color.rgb(29, 32, 38)); cornerRadius = d(12).toFloat(); setStroke(d(1), Color.rgb(48, 51, 59))
        }
    }

    private fun small(t: String) = TextView(context).apply { text = t; textSize = 10.5f; setTextColor(muted); maxLines = 1 }

    private fun row(vararg tiles: Tile) = LinearLayout(context).apply {
        tiles.forEachIndexed { i, t ->
            addView(t.view, LayoutParams(0, -1, 1f).apply { if (i < tiles.size - 1) marginEnd = d(8) })
        }
    }

    private fun suggestion(title: TextView, action: String, onClick: () -> Unit): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(d(12), d(8), d(12), d(8))
        background = GradientDrawable().apply {
            setColor(Color.rgb(29, 32, 38)); cornerRadius = d(12).toFloat(); setStroke(d(1), Color.rgb(48, 51, 59))
        }
        title.textSize = 13f; title.setTextColor(Color.WHITE); title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        addView(title)
        addView(TextView(context).apply { text = action; textSize = 10.5f; setTextColor(orange); maxLines = 1 })
        setOnClickListener { onClick() }
    }

    init {
        orientation = VERTICAL
        setPadding(d(14), d(11), d(14), d(12))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(27, 29, 34), Color.rgb(17, 19, 23))).apply {
            cornerRadius = d(22).toFloat(); setStroke(d(1), Color.rgb(44, 47, 54))
        }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(context).apply {
            text = "DIAGNÓSTICO DO CELULAR"; textSize = 15f; setTextColor(orange); typeface = Typeface.DEFAULT_BOLD; maxLines = 1
        }, LayoutParams(0, -2, 1f))
        pill.textSize = 11f; pill.setTextColor(Color.rgb(204, 204, 204))
        pill.setPadding(d(10), d(4), d(10), d(4))
        pill.background = GradientDrawable().apply { cornerRadius = d(12).toFloat(); setStroke(d(1), Color.rgb(58, 61, 69)) }
        pill.contentDescription = "Fechar o diagnóstico"
        pill.setOnClickListener { onClose() }
        head.addView(pill)
        addView(head)
        addView(View(context).apply { setBackgroundColor(orange) }, LayoutParams(d(70), d(2)).apply { topMargin = d(5); bottomMargin = d(9) })

        addView(row(ram, sto, bat))
        addView(row(tmp, thr, upd), LayoutParams(-1, -2).apply { topMargin = d(8) })

        addView(TextView(context).apply {
            text = "SUGESTÕES DA AURA"; textSize = 11f; setTextColor(orange); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, d(9), 0, d(5))
        })
        val r3 = LinearLayout(context)
        r3.addView(suggestion(TextView(context).apply { text = "Desativar apps sem uso" }, "Abrir Otimizar ›") {
            try {
                context.startActivity(Intent(context, OptimizeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }, LayoutParams(0, -1, 1f).apply { marginEnd = d(8) })
        cacheTitle.text = "Liberar cache dos apps"
        cacheCard = suggestion(cacheTitle, "", { clearCache() })
        cacheInfo.textSize = 10.5f; cacheInfo.setTextColor(orange); cacheInfo.maxLines = 1
        cacheInfo.ellipsize = android.text.TextUtils.TruncateAt.END
        cacheInfo.text = "Com Shizuku ›"
        cacheCard.removeViewAt(1)
        cacheCard.addView(cacheInfo)
        cacheBar.visibility = View.GONE
        cacheCard.addView(cacheBar, LayoutParams(-1, d(4)).apply { topMargin = d(5) })
        r3.addView(cacheCard, LayoutParams(0, -1, 1f))
        addView(r3)
    }

    /** Se faltar altura na tela, o painel diminui até caber. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val avail = (parent as? View)?.height ?: 0
        if (avail > 0 && measuredHeight > avail) {
            val s = avail.toFloat() / measuredHeight
            scaleX = s; scaleY = s; pivotX = measuredWidth.toFloat(); pivotY = measuredHeight / 2f
        } else { scaleX = 1f; scaleY = 1f }
    }

    /** Limpa o cache app por app, mostrando o progresso. */
    private fun clearCache() {
        if (cleaning) return
        if (!Shz.granted()) { cacheInfo.text = "Abra o Shizuku e permita o Tempus"; return }
        cleaning = true
        cacheCard.background = GradientDrawable().apply {
            setColor(Color.rgb(29, 32, 38)); cornerRadius = d(12).toFloat(); setStroke(d(1), orange)
        }
        cacheBar.visibility = View.VISIBLE; cacheBar.pct = 0f
        cacheInfo.text = "Preparando…"
        Thread {
            val pm = context.packageManager
            val start = Diag.snap(context).stoUsed
            val list = Shz.exec("pm list packages").second.lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }
            var done = 0
            // um só processo para todos os apps; cada linha "P pacote" avisa qual está sendo limpo
            val script = list.joinToString("; ") { "echo P $it; pm clear --cache-only $it >/dev/null 2>&1" }
            var lastUi = 0L
            Shz.stream(script) { line ->
                if (!line.startsWith("P ")) return@stream
                done++
                val pkg = line.removePrefix("P ")
                val now = System.currentTimeMillis()
                if (now - lastUi < 120 && done < list.size) return@stream
                lastUi = now
                val name = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
                val freed = (start - Diag.snap(context).stoUsed).coerceAtLeast(0)
                handler.post {
                    cacheTitle.text = "Limpando: $name"
                    cacheInfo.text = "$done de ${list.size} apps · ${mb(freed)} liberados"
                    cacheBar.pct = done.toFloat() / list.size.coerceAtLeast(1); cacheBar.invalidate()
                    refresh()
                }
            }
            // complemento: pede ao sistema para liberar o que sobrou de cache
            try { Shz.exec("pm trim-caches 999G") } catch (e: Exception) { }
            val freed = (start - Diag.snap(context).stoUsed).coerceAtLeast(0)
            handler.post {
                cleaning = false
                cacheTitle.text = "Cache liberado ✓"
                cacheInfo.text = "${mb(freed)} liberados · toque para limpar de novo"
                cacheBar.pct = 1f; cacheBar.invalidate()
                cacheCard.background = GradientDrawable().apply {
                    setColor(Color.rgb(29, 32, 38)); cornerRadius = d(12).toFloat(); setStroke(d(1), Color.rgb(48, 51, 59))
                }
                refresh()
            }
        }.start()
    }

    private fun mb(b: Long) = if (b >= 1_000_000_000) Diag.gb(b) else "${b / 1_000_000} MB"

    fun refresh() {
        val s = Diag.snap(context)
        val ramPct = (s.ramUsed * 100 / s.ramTotal.coerceAtLeast(1)).toInt()
        ram.value.text = Diag.gb(s.ramUsed)
        ram.info.text = "de ${Diag.gbInt(s.ramTotal)} · $ramPct%"
        ram.bar.pct = ramPct / 100f; ram.bar.invalidate()
        val free = 100 - (s.stoUsed * 100 / s.stoTotal.coerceAtLeast(1)).toInt()
        sto.value.text = Diag.gb(s.stoUsed)
        sto.info.text = "de ${Diag.gbInt(s.stoTotal)} · $free% livre" + if (cleaning) " ↓" else ""
        sto.bar.pct = 1f - free / 100f; sto.bar.invalidate()
        bat.value.text = "${s.battery}%"
        bat.info.text = if (s.charging) "carregando" else "na bateria"
        bat.bar.pct = s.battery / 100f; bat.bar.invalidate()
        batIcon.level = s.battery / 100f; batIcon.charging = s.charging
        batIcon.color = if (s.battery <= 15 && !s.charging) red else orange; batIcon.invalidate()
        tmp.value.text = String.format(Locale("pt", "BR"), "%.0f°C", s.tempC)
        tmp.info.text = Diag.tempName(s.tempC)
        val tf = ((s.tempC - 25f) / 20f).coerceIn(0.05f, 1f)
        tmp.bar.pct = tf; tmp.bar.c1 = green; tmp.bar.c2 = if (s.tempC >= 42) red else orange; tmp.bar.invalidate()
        thermIcon.color = if (s.tempC >= 42) red else if (s.tempC >= 38) yellow else orange; thermIcon.invalidate()
        val (tn, ts) = Diag.thermalName(s.thermal)
        val tc = when { s.thermal <= 1 -> green; s.thermal == 2 -> yellow; else -> red }
        thr.value.text = tn; thr.value.setTextColor(tc); thr.info.text = ts
        flameIcon.color = tc; flameIcon.invalidate()
        upd.value.text = "agora"; upd.info.text = "a cada 3 s"
        pill.text = (if (Prefs(context).auraKey.isNotBlank()) "● Online" else "● sem chave") + "   ✕"
    }

    fun startUpdates() { handler.removeCallbacks(tick); handler.post(tick) }
    fun stopUpdates() { handler.removeCallbacks(tick) }
    override fun onDetachedFromWindow() { stopUpdates(); super.onDetachedFromWindow() }
}

/** A tela inteira da Aura na Mesa. */
class AuraTab(context: Context, val aura: AuraCard) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val panel = DiagPanel(context) { show(false) }
    private val scroll = FrameLayout(context).apply {
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
    }
    private val button = TextView(context)
    private var open = false
    private val autoClose = Runnable { show(false) }

    init {
        setBackgroundColor(Color.BLACK)
        addView(aura, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        scroll.visibility = View.GONE
        addView(scroll, LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.END))
        button.text = "📊 Diagnóstico"
        button.textSize = 14f
        button.setTextColor(Color.rgb(221, 221, 221))
        button.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
        button.background = GradientDrawable().apply {
            cornerRadius = dp(context, 18).toFloat(); setStroke(dp(context, 1), Color.rgb(58, 61, 69))
        }
        button.setOnClickListener { show(true) }
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(context, 10); bottomMargin = dp(context, 6)
        })
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        scroll.layoutParams = (scroll.layoutParams as LayoutParams).apply { width = (w * 0.6f).toInt() }
        if (open) aura.translationX = -w * 0.29f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AuraUi.diag = { o -> handler.post { show(o) } }
    }

    override fun onDetachedFromWindow() {
        if (AuraUi.diag != null) AuraUi.diag = null
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    /** Toques no painel adiam o fechamento automático. */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            // toque no botão ou no painel não abre os controles da Mesa
            val x = ev.x.toInt(); val y = ev.y.toInt()
            fun hit(v: View) = v.visibility == View.VISIBLE && x >= v.left + v.translationX && x <= v.right + v.translationX && y >= v.top && y <= v.bottom
            if (hit(button) || hit(scroll)) Touch.claim()
        }
        if (open && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            handler.removeCallbacks(autoClose); handler.postDelayed(autoClose, 60_000)
        }
        return super.onInterceptTouchEvent(ev)
    }

    fun show(o: Boolean) {
        if (o == open) { if (o) { handler.removeCallbacks(autoClose); handler.postDelayed(autoClose, 60_000) }; return }
        open = o
        val w = width.toFloat().takeIf { it > 0 } ?: 2000f
        handler.removeCallbacks(autoClose)
        if (o) {
            panel.refresh()
            panel.startUpdates()
            scroll.visibility = View.VISIBLE
            scroll.translationX = w * 0.6f
            scroll.alpha = 0f
            scroll.animate().translationX(0f).alpha(1f).setDuration(320).start()
            aura.animate().translationX(-w * 0.29f).setDuration(320).start()
            button.animate().alpha(0f).setDuration(150).withEndAction { button.visibility = View.GONE }.start()
            handler.postDelayed(autoClose, 60_000)
        } else {
            panel.stopUpdates()
            scroll.animate().translationX(w * 0.6f).alpha(0f).setDuration(280).withEndAction { scroll.visibility = View.GONE }.start()
            aura.animate().translationX(0f).setDuration(300).start()
            button.visibility = View.VISIBLE
            button.animate().alpha(1f).setDuration(200).start()
        }
    }
}

// =====================================================================
//  Amostra das vozes: uma saudação curta gerada uma vez e guardada
// =====================================================================

object VoiceSample {
    private var track: AudioTrack? = null
    @Volatile private var busy = false

    private val TEXT = "Fale em português do Brasil, num tom simpático e natural: " +
        "Oi, Rennan! Eu sou a Aura. Quer que eu ajude em alguma coisa?"

    /** Toca a saudação na voz escolhida. onDone(erro ou null) chega na thread principal. */
    fun play(ctx: Context, voice: String, onDone: (String?) -> Unit) {
        if (busy) return
        busy = true
        val main = Handler(Looper.getMainLooper())
        Thread {
            var err: String? = null
            try {
                val f = File(ctx.cacheDir, "voz_$voice.pcm")
                if (!f.exists() || f.length() < 1000) f.writeBytes(fetch(Prefs(ctx).auraKey.trim(), voice))
                val pcm = f.readBytes()
                main.post { playPcm(pcm) }
                Thread.sleep(pcm.size / 48L) // 24 kHz, 16 bits → 48 bytes por ms
            } catch (e: Exception) {
                err = e.message ?: "não deu para gerar a amostra"
            }
            busy = false
            main.post { onDone(err) }
        }.start()
    }

    private fun fetch(key: String, voice: String): ByteArray {
        if (key.isEmpty()) throw IllegalStateException("Salve a chave da Aura primeiro")
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", TEXT)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent?key=$key")
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 10000
        c.readTimeout = 40000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        if (code >= 400) {
            val msg = try { JSONObject(text).getJSONObject("error").optString("message") } catch (e: Exception) { "" }
            throw IllegalStateException(if (code == 429) "Limite do plano grátis atingido; tente mais tarde" else "Erro $code ${msg.take(80)}")
        }
        val data = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
            .getJSONObject("inlineData").getString("data")
        return Base64.decode(data, Base64.DEFAULT)
    }

    private fun playPcm(pcm: ByteArray) {
        try { track?.release() } catch (e: Exception) { }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size)
            .build()
        t.write(pcm, 0, pcm.size)
        t.play()
        track = t
    }
}
