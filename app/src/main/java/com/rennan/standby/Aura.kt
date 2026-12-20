package com.rennan.standby

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Conversa por voz com a Aura usando a Gemini Live (áudio nos dois sentidos).
 * Microfone 16 kHz → Gemini; resposta em áudio 24 kHz → alto-falante.
 */
class AuraSession(private val ctx: Context, private val ui: Listener) {

    interface Listener {
        fun onState(state: Int)       // 0 parada, 1 conectando, 2 ouvindo, 3 falando, 4 erro
        fun onLevel(level: Float)     // volume de 0 a 1, para animar
        fun onText(text: String)      // transcrição da fala dela
        fun onError(msg: String)
        fun onDevice(card: String) {}  // cartão do aparelho que ela acabou de controlar
    }

    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var ws: WebSocket? = null
    private var recorder: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var track: AudioTrack? = null
    @Volatile private var running = false
    @Volatile private var speakingUntil = 0L
    private var transcript = StringBuilder()
    private var lastActivity = 0L
    @Volatile private var endAfterTurn = false

    val active get() = running
    /** No carro: respostas bem curtas, ele está dirigindo. */
    var carMode = false

    fun start() {
        if (running) return
        endAfterTurn = false
        val key = prefs.auraKey.trim()
        if (key.isEmpty()) { ui.onError("Coloque a sua chave do Google AI Studio nos ajustes da Mesa"); return }
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ui.onError("Permita o microfone para o Tempus nos ajustes da Mesa"); return
        }
        running = true
        lastActivity = System.currentTimeMillis()
        ui.onState(1)
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$key"
        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setupMessage().toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = handle(bytes.utf8())

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = when (response?.code) {
                    400 -> "A chave ou o modelo da Aura estão errados"
                    403 -> "A chave do Google AI Studio foi recusada"
                    429 -> "A cota grátis da Gemini acabou por agora"
                    else -> "Sem conexão com a Aura (${t.message ?: "erro"})"
                }
                main.post { ui.onError(msg) }
                stop()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (running && code != 1000) main.post { ui.onError("A Aura desconectou: $reason") }
                stop()
            }
        })
    }

    fun stop() {
        running = false
        try { ws?.close(1000, "fim") } catch (e: Exception) { }
        ws = null
        try { recorder?.stop() } catch (e: Exception) { }
        try { recorder?.release() } catch (e: Exception) { }
        recorder = null
        try { aec?.release() } catch (e: Exception) { }
        aec = null
        try { track?.stop(); track?.release() } catch (e: Exception) { }
        track = null
        main.post { ui.onState(0); ui.onLevel(0f) }
    }

    private fun setupMessage(): JSONObject {
        val now = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy, HH:mm", Locale("pt", "BR")).format(Calendar.getInstance().time)
        val system = "Você é a Aura, assistente pessoal por voz. Fale sempre em português do Brasil, " +
            "com frases curtas e naturais, porque a conversa é por voz. " +
            (if (carMode) "Você está no carro: o usuário está dirigindo, então responda em no máximo duas frases curtas, " +
                "sem listas, e quando ele pedir para ir a um lugar use a ferramenta navegar. "
            else "Você está na tela de mesa do celular (enquanto ele carrega). ") +
            "Agora é $now, em Macapá (AP). Para qualquer informação atual (previsão do tempo, se um lugar está aberto, " +
            "horários, endereços, telefones, notícias, resultados), use a pesquisa do Google antes de responder, " +
            "e lembre do endereço do lugar caso ele peça para ir até lá." +
            CasaTools.summary(ctx)
        val decl = try { CasaTools.declarations(ctx) } catch (e: Exception) { JSONArray() }
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/" + prefs.auraModel.trim().removePrefix("models/"))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.auraVoice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("outputAudioTranscription", JSONObject())
            .put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject()))
                .apply { if (decl.length() > 0) put(JSONObject().put("functionDeclarations", decl)) }))
    }

    /** A Aura pediu para usar uma ferramenta (aparelhos da casa): executa e devolve o resultado. */
    private fun runTools(calls: JSONArray) {
        lastActivity = System.currentTimeMillis()
        Thread {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val fc = calls.optJSONObject(i) ?: continue
                val name = fc.optString("name")
                val r = CasaTools.run(ctx, name, fc.optJSONObject("args") ?: JSONObject())
                r.card?.let { card -> main.post { ui.onDevice(card) } }
                if (r.endSession) endAfterTurn = true
                responses.put(JSONObject().put("id", fc.optString("id")).put("name", name).put("response", r.response))
            }
            lastActivity = System.currentTimeMillis()
            if (running) ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString())
        }.start()
    }

    private fun handle(text: String) {
        if (!running) return
        try {
            val j = JSONObject(text)
            if (j.has("setupComplete")) {
                startAudio()
                main.post { ui.onState(2) }
                return
            }
            j.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { runTools(it); return }
            val sc = j.optJSONObject("serverContent") ?: return
            lastActivity = System.currentTimeMillis()
            if (sc.optBoolean("interrupted")) {
                try { track?.pause(); track?.flush(); track?.play() } catch (e: Exception) { }
                speakingUntil = 0L
            }
            sc.optJSONObject("outputTranscription")?.optString("text")?.let { t ->
                if (t.isNotEmpty()) {
                    transcript.append(t)
                    val shown = transcript.toString().takeLast(160)
                    main.post { ui.onText(shown) }
                }
            }
            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val data = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data") ?: continue
                    val pcm = Base64.decode(data, Base64.DEFAULT)
                    play(pcm)
                }
            }
            if (sc.optBoolean("turnComplete")) {
                transcript = StringBuilder()
                if (endAfterTurn) {
                    // espera ela terminar de falar e encerra (para não ouvir a música)
                    endAfterTurn = false
                    val wait = maxOf(0L, speakingUntil - System.currentTimeMillis()) + 600L
                    main.postDelayed({ if (running) stop() }, wait)
                }
            }
        } catch (e: Exception) { }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        // saída: 24 kHz, 16 bits, mono
        val outMin = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(outMin * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track?.play()

        // entrada: 16 kHz, 16 bits, mono, com cancelamento de eco
        val inMin = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(inMin, 3200) * 2)
        recorder = rec
        if (AcousticEchoCanceler.isAvailable()) {
            try { aec = AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true } } catch (e: Exception) { }
        }
        rec.startRecording()
        Thread {
            val buf = ByteArray(3200) // 100 ms
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                var k = 0
                while (k + 1 < n) {
                    val s = (buf[k].toInt() and 0xff) or (buf[k + 1].toInt() shl 8)
                    peak = maxOf(peak, abs(s.toShort().toInt()))
                    k += 2
                }
                val talking = System.currentTimeMillis() < speakingUntil
                if (!talking) main.post { ui.onLevel(min(1f, peak / 12000f)) }
                val msg = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
                    .put("data", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP))
                    .put("mimeType", "audio/pcm;rate=16000")))
                // enquanto ela fala, o microfone não envia (evita ela "ouvir" a própria voz)
                if (!talking) ws?.send(msg.toString())
                // encerra sozinha depois de 40 s sem conversa
                if (System.currentTimeMillis() - lastActivity > 40000L && !talking) {
                    main.post { stop() }
                    break
                }
            }
        }.start()
    }

    private fun play(pcm: ByteArray) {
        val t = track ?: return
        val ms = pcm.size / 48L // 24 kHz * 2 bytes = 48 bytes por ms
        val now = System.currentTimeMillis()
        speakingUntil = maxOf(speakingUntil, now) + ms
        main.post { ui.onState(3) }
        var peak = 0
        var k = 0
        while (k + 1 < pcm.size) {
            val s = (pcm[k].toInt() and 0xff) or (pcm[k + 1].toInt() shl 8)
            peak = maxOf(peak, abs(s.toShort().toInt()))
            k += 64
        }
        main.post { ui.onLevel(min(1f, peak / 14000f)) }
        t.write(pcm, 0, pcm.size)
        main.postDelayed({ if (running && System.currentTimeMillis() >= speakingUntil) ui.onState(2) }, ms + 150)
    }
}

/** Círculo da Aura: foto escolhida (ou esfera de luz) que pulsa com a voz. */
class AuraOrb(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bmp: Bitmap? = null
    var level = 0f
        set(v) { field = field * 0.6f + v * 0.4f; invalidate() }
    var state = 0
        set(v) { field = v; invalidate() }
    private val start = System.currentTimeMillis()

    fun setImage(b: Bitmap?) { bmp = b; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val base = min(w, h) * 0.34f
        val t = (System.currentTimeMillis() - start) / 1000f
        val breathe = if (state == 0) 0.02f * sin(t * 1.6f) else 0f
        val r = base * (1f + breathe + level * 0.16f)
        val night = isNightNow(Prefs(context))
        val glow = if (night) Color.rgb(160, 20, 30) else Color.rgb(127, 92, 255)

        p.shader = RadialGradient(cx, cy, r * 1.7f,
            intArrayOf(Palette.withAlpha(glow, 0.55f + level * 0.3f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.7f, p)
        p.shader = null

        val img = bmp
        if (img != null) {
            canvas.save()
            val path = android.graphics.Path().apply { addCircle(cx, cy, r, android.graphics.Path.Direction.CW) }
            canvas.clipPath(path)
            val s = maxOf(2 * r / img.width, 2 * r / img.height)
            val dw = img.width * s
            val dh = img.height * s
            canvas.drawBitmap(img, null, android.graphics.RectF(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2), p)
            canvas.restore()
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.04f
            p.color = Palette.withAlpha(Color.WHITE, 0.5f)
            canvas.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.FILL
        } else {
            p.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.4f,
                intArrayOf(if (night) Color.rgb(255, 120, 120) else Color.rgb(201, 167, 255), glow, Color.rgb(25, 10, 50)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, p)
            p.shader = null
        }
        if (state != 0) postInvalidateOnAnimation() else postInvalidateDelayed(50)
    }
}

/**
 * Bola de energia da Aura (vídeo em loop, sem fundo).
 * Parada: mais lenta e apagada. Ouvindo/falando: mais rápida, brilhante e pulsando com a voz.
 */
class AuraVideo(context: Context) : FrameLayout(context), android.view.TextureView.SurfaceTextureListener {
    private val tv = android.view.TextureView(context)
    private var player: android.media.MediaPlayer? = null
    var level = 0f
        set(v) {
            field = field * 0.6f + v * 0.4f
            val s = 1f + field * 0.10f
            tv.scaleX = s; tv.scaleY = s
        }
    var state = 0
        set(v) { field = v; apply() }

    init {
        setBackgroundColor(Color.BLACK)
        tv.surfaceTextureListener = this
        tv.setOpaque(false)
        addView(tv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // vídeo quadrado, centralizado
        val w = r - l
        val h = b - t
        val size = min(w, h)
        val x = (w - size) / 2
        val y = (h - size) / 2
        tv.layout(x, y, x + size, y + size)
    }

    private fun apply() {
        val night = isNightNow(Prefs(context))
        tv.alpha = when {
            night -> if (state == 0) 0.25f else 0.5f
            state == 0 -> 0.7f
            else -> 1f
        }
        try {
            player?.let { mp ->
                if (android.os.Build.VERSION.SDK_INT >= 23 && mp.isPlaying) {
                    mp.playbackParams = mp.playbackParams.setSpeed(if (state == 0) 0.75f else 1.25f)
                }
            }
        } catch (e: Exception) { }
    }

    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
        try {
            val mp = android.media.MediaPlayer()
            val afd = context.resources.openRawResourceFd(R.raw.aura_orb)
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setSurface(android.view.Surface(st))
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener { it.start(); apply() }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) { }
    }

    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
        try { player?.release() } catch (e: Exception) { }
        player = null
        return true
    }
}

/** Cartão da Aura na Mesa: toque para falar, toque de novo para encerrar. */
class AuraCard(context: Context) : FrameLayout(context), AuraSession.Listener {
    private val useImage = Prefs(context).auraImage.isNotEmpty()
    private val orb = AuraOrb(context)
    private val video = AuraVideo(context)
    private val status = TextView(context)
    private val said = TextView(context)
    private val session = AuraSession(context, this)
    private val device = TextView(context)
    private val hideDevice = Runnable { device.animate().alpha(0f).setDuration(400).start() }
    /** antes de abrir o microfone (a Mesa solta o "ouvir o nome") */
    var beforeStart: (() -> Unit)? = null
    /** quando a conversa termina (a Mesa volta a ouvir o nome) */
    var onIdle: (() -> Unit)? = null
    private var fromWake = false

    /** Chamado quando você fala "Aura": começa a conversa e dá um bipe quando ela estiver ouvindo. */
    fun startFromWake() {
        if (session.active) return
        fromWake = true
        said.text = ""
        session.start()
    }

    init {
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(if (useImage) Color.rgb(14, 10, 24) else Color.BLACK); cornerRadius = dp(context, 26).toFloat()
        }
        clipToOutline = true
        if (useImage) addView(orb, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        else addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            bottomMargin = dp(context, 40)
        })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        said.setTextColor(Color.argb(230, 255, 255, 255))
        said.textSize = 18f
        said.gravity = Gravity.CENTER
        said.maxLines = 3
        status.setTextColor(if (useImage) Color.argb(200, 201, 167, 255) else Color.argb(220, 255, 190, 110))
        status.textSize = 15f
        status.gravity = Gravity.CENTER
        col.addView(said)
        col.addView(status)
        addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(context, 14), 0, dp(context, 14), dp(context, 14))
        })
        device.setTextColor(Color.WHITE)
        device.textSize = 15f
        device.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        device.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(150, 30, 30, 36)); cornerRadius = dp(context, 20).toFloat()
            setStroke(dp(context, 1), Color.argb(60, 255, 255, 255))
        }
        device.alpha = 0f
        addView(device, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(context, 14)
        })
        status.text = if (Prefs(context).wakeWord) "Fale \"Aura\" ou toque para falar" else "Toque para falar com a Aura"
        setOnClickListener { if (session.active) session.stop() else { beforeStart?.invoke(); said.text = ""; session.start() } }
        val img = Prefs(context).auraImage
        if (img.isNotEmpty()) Thread {
            val b = Photos.decode(context, Uri.parse(img), 600, 600)
            post { orb.setImage(b) }
        }.start()
    }

    override fun onDetachedFromWindow() {
        session.stop()
        super.onDetachedFromWindow()
    }

    override fun onState(state: Int) {
        orb.state = state
        video.state = state
        status.text = when (state) {
            1 -> "Conectando…"
            2 -> "Ouvindo… (toque para encerrar)"
            3 -> "Aura falando…"
            else -> if (Prefs(context).wakeWord) "Fale \"Aura\" ou toque para falar" else "Toque para falar com a Aura"
        }
        if (state == 2 && fromWake) {
            fromWake = false
            try {
                android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70)
                    .startTone(android.media.ToneGenerator.TONE_PROP_ACK, 150)
            } catch (e: Exception) { }
        }
        if (state == 0) onIdle?.invoke()
    }

    override fun onLevel(level: Float) { orb.level = level; video.level = level }
    override fun onText(text: String) { said.text = text }
    override fun onDevice(card: String) {
        device.text = card
        device.animate().alpha(1f).setDuration(250).start()
        removeCallbacks(hideDevice)
        postDelayed(hideDevice, 6000)
    }
    override fun onError(msg: String) {
        fromWake = false
        if (!session.active) post { onIdle?.invoke() }
        status.text = msg
        orb.state = 0
        video.state = 0
    }
}
