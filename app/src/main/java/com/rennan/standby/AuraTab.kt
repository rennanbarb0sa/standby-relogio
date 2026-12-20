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

/** Painel "Diagnóstico do celular". */
class DiagPanel(context: Context, private val onClose: () -> Unit) : LinearLayout(context) {
    private val orange = Color.rgb(242, 166, 90)
    private val muted = Color.rgb(160, 166, 175)
    private val handler = Handler(Looper.getMainLooper())
    private val ramV = TextView(context); private val ramS = TextView(context); private val ramBar = Bar(context)
    private val stoV = TextView(context); private val stoS = TextView(context); private val stoBar = Bar(context)
    private val batV = TextView(context); private val batS = TextView(context)
    private val tmpV = TextView(context); private val tmpS = TextView(context)
    private val thrV = TextView(context); private val thrS = TextView(context)
    private val pill = TextView(context)
    private val cacheInfo = TextView(context)
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 3000) }
    }

    private fun d(v: Int) = dp(context, v)

    private class Bar(context: Context) : View(context) {
        var pct = 0f
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            val r = height / 2f
            p.color = Color.rgb(48, 51, 59); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            p.color = Color.rgb(242, 166, 90); c.drawRoundRect(0f, 0f, width * pct.coerceIn(0f, 1f), height.toFloat(), r, r, p)
        }
    }

    private fun box(): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(d(10), d(7), d(10), d(8))
        background = GradientDrawable().apply {
            setColor(Color.rgb(29, 32, 38)); cornerRadius = d(14).toFloat(); setStroke(d(1), Color.rgb(48, 51, 59))
        }
    }

    private fun small(t: String) = TextView(context).apply { text = t; textSize = 11f; setTextColor(muted) }
    private fun sec(t: String) = TextView(context).apply {
        text = t; textSize = 13f; setTextColor(orange); typeface = Typeface.DEFAULT_BOLD
        setPadding(0, d(8), 0, d(5))
    }

    private fun stat(label: String, v: TextView, s: TextView, bar: View? = null): LinearLayout {
        val b = box()
        b.addView(small(label))
        v.textSize = 19f; v.setTextColor(Color.WHITE); v.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        v.maxLines = 1; v.includeFontPadding = false; v.setPadding(0, d(3), 0, d(2))
        s.textSize = 11f; s.setTextColor(muted); s.maxLines = 1; s.ellipsize = android.text.TextUtils.TruncateAt.END
        b.addView(v); b.addView(s)
        if (bar != null) b.addView(bar, LayoutParams(-1, d(4)).apply { topMargin = d(5) })
        return b
    }

    private fun suggestion(text: String, action: String, onClick: () -> Unit): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = VERTICAL
        setPadding(d(12), d(8), d(12), d(8))
        background = GradientDrawable().apply {
            setColor(Color.rgb(29, 32, 38)); cornerRadius = d(12).toFloat(); setStroke(d(1), Color.rgb(48, 51, 59))
        }
        addView(TextView(context).apply { this.text = text; textSize = 13f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        addView(TextView(context).apply { this.text = action; textSize = 11f; setTextColor(orange) })
        setOnClickListener { onClick() }
    }

    init {
        orientation = VERTICAL
        setPadding(d(16), d(12), d(16), d(12))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(27, 29, 34), Color.rgb(17, 19, 23))).apply {
            cornerRadius = d(24).toFloat(); setStroke(d(1), Color.rgb(44, 47, 54))
        }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(context).apply {
            text = "DIAGNÓSTICO DO CELULAR"; textSize = 16f; maxLines = 1; setTextColor(orange); typeface = Typeface.DEFAULT_BOLD
        }, LayoutParams(0, -2, 1f))
        pill.textSize = 12f; pill.setTextColor(Color.rgb(204, 204, 204))
        pill.setPadding(d(10), d(5), d(10), d(5))
        pill.background = GradientDrawable().apply { cornerRadius = d(14).toFloat(); setStroke(d(1), Color.rgb(58, 61, 69)) }
        pill.contentDescription = "Fechar o diagnóstico"
        pill.setOnClickListener { onClose() }
        head.addView(pill)
        addView(head)
        addView(View(context).apply { setBackgroundColor(orange) }, LayoutParams(d(80), d(2)).apply { topMargin = d(6) })

        addView(sec("MEMÓRIA"))
        val r1 = LinearLayout(context)
        r1.addView(stat("RAM", ramV, ramS, ramBar), LayoutParams(0, -2, 1f).apply { marginEnd = d(8) })
        r1.addView(stat("Armazenamento", stoV, stoS, stoBar), LayoutParams(0, -2, 1f))
        addView(r1)

        addView(sec("BATERIA & TEMPERATURA"))
        val r2 = LinearLayout(context)
        r2.addView(stat("Bateria", batV, batS), LayoutParams(0, -2, 1f).apply { marginEnd = d(8) })
        r2.addView(stat("Temperatura", tmpV, tmpS), LayoutParams(0, -2, 1f).apply { marginEnd = d(8) })
        r2.addView(stat("Aquecimento", thrV, thrS), LayoutParams(0, -2, 1f))
        addView(r2)

        addView(sec("SUGESTÕES DA AURA"))
        val r3 = LinearLayout(context)
        r3.addView(suggestion("Desativar apps sem uso", "Abrir Otimizar ›") {
            try {
                context.startActivity(Intent(context, OptimizeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }, LayoutParams(0, -2, 1f).apply { marginEnd = d(8) })
        r3.addView(suggestion("Liberar cache dos apps", "Com Shizuku ›") { clearCache() }, LayoutParams(0, -2, 1f))
        addView(r3)
        cacheInfo.textSize = 12f; cacheInfo.setTextColor(muted); cacheInfo.setPadding(d(4), d(4), 0, 0)
        addView(cacheInfo)
    }

    private fun clearCache() {
        if (!Shz.granted()) { cacheInfo.text = "Abra o Shizuku e permita o Tempus para liberar o cache."; return }
        cacheInfo.text = "Liberando…"
        Thread {
            val before = Diag.snap(context).stoUsed
            try { Shz.exec("pm trim-caches 999G") } catch (e: Exception) { }
            val freed = (before - Diag.snap(context).stoUsed).coerceAtLeast(0)
            handler.post { cacheInfo.text = "Liberado: ${Diag.gb(freed)}"; refresh() }
        }.start()
    }

    fun refresh() {
        val s = Diag.snap(context)
        ramV.text = Diag.gb(s.ramUsed)
        ramS.text = "/ ${Diag.gbInt(s.ramTotal)} · ${s.ramUsed * 100 / s.ramTotal.coerceAtLeast(1)}% em uso"
        ramBar.pct = s.ramUsed.toFloat() / s.ramTotal.coerceAtLeast(1); ramBar.invalidate()
        stoV.text = Diag.gb(s.stoUsed).replace(",0 ", " ")
        stoS.text = "/ ${Diag.gbInt(s.stoTotal)} · ${100 - s.stoUsed * 100 / s.stoTotal.coerceAtLeast(1)}% livre"
        stoBar.pct = s.stoUsed.toFloat() / s.stoTotal.coerceAtLeast(1); stoBar.invalidate()
        batV.text = "${s.battery}%"; batS.text = if (s.charging) "· carregando" else ""
        tmpV.text = String.format(Locale("pt", "BR"), "%.0f°C", s.tempC); tmpS.text = "(${Diag.tempName(s.tempC)})"
        val (tn, ts) = Diag.thermalName(s.thermal); thrV.text = tn; thrS.text = "· $ts"
        pill.text = (if (Prefs(context).auraKey.isNotBlank()) "● Aura · Online" else "● Aura · sem chave") + "   ✕"
    }

    fun startUpdates() { handler.removeCallbacks(tick); handler.post(tick) }
    fun stopUpdates() { handler.removeCallbacks(tick) }
    override fun onDetachedFromWindow() { stopUpdates(); super.onDetachedFromWindow() }
}

/** A tela inteira da Aura na Mesa. */
class AuraTab(context: Context, val aura: AuraCard) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val panel = DiagPanel(context) { show(false) }
    private val scroll = android.widget.ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(panel)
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
