package com.rennan.standby

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.zip.ZipInputStream

/**
 * Acorda a Aura pelo nome. O reconhecimento roda no próprio celular (Vosk):
 * nada sai do aparelho até ela acordar. Só funciona com a Mesa aberta.
 */
class WakeWord(private val ctx: Context, private val car: Boolean = false, private val onWake: () -> Unit) {

    companion object {
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-pt-0.3.zip"
        // palavras parecidas: entram na lista para o reconhecedor não confundir com "aura"
        private val DISTRACTORS = listOf("agora", "hora", "outra", "aula", "aurora", "ora", "ouro", "aura")
        @Volatile private var model: Model? = null

        fun modelDir(ctx: Context) = File(ctx.filesDir, "vosk-pt")
        fun ready(ctx: Context) = File(modelDir(ctx), "ok").exists()

        /** Baixa e descompacta o pacote de voz em português (uma vez, ~40 MB). */
        fun download(ctx: Context, progress: (String) -> Unit) {
            val dir = modelDir(ctx)
            dir.deleteRecursively()
            dir.mkdirs()
            val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            val total = conn.contentLengthLong
            var read = 0L
            var lastPct = -1
            val counting = object : java.io.FilterInputStream(conn.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n > 0) {
                        read += n
                        val pct = if (total > 0) (read * 100 / total).toInt() else -1
                        if (pct != lastPct) { lastPct = pct; progress(if (pct >= 0) "Baixando voz em português… $pct%" else "Baixando… ${read / 1_000_000} MB") }
                    }
                    return n
                }
            }
            ZipInputStream(counting.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    // tira a pasta de cima do zip (vosk-model-small-pt-0.3/...)
                    val rel = e.name.substringAfter('/', "")
                    if (rel.isEmpty() || rel.contains("..")) continue
                    val out = File(dir, rel)
                    if (e.isDirectory) out.mkdirs()
                    else { out.parentFile?.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                }
            }
            File(dir, "ok").writeText("1")
            model = null
            progress("Pronto")
        }
    }

    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var thread: Thread? = null

    private fun words(): List<String> = prefs.wakeWords.split(",")
        .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.ifEmpty { listOf("aura") }

    private fun nightBlocked(): Boolean {
        if (car || !prefs.wakeDayOnly) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 22 || h < 6
    }

    val canRun get() = (if (car) prefs.carWake else prefs.wakeWord && prefs.pageAura) && ready(ctx) &&
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running || !canRun || nightBlocked()) return
        running = true
        thread = Thread {
            var rec: AudioRecord? = null
            var recog: Recognizer? = null
            var woke = false
            try {
                val m = model ?: synchronized(WakeWord) {
                    model ?: run { LibVosk.setLogLevel(LogLevel.WARNINGS); Model(modelDir(ctx).absolutePath).also { model = it } }
                }
                val targets = words()
                val vocab = (DISTRACTORS + targets.flatMap { it.split(" ") }).distinct()
                val grammar = JSONArray().apply {
                    vocab.forEach { put(it) }
                    targets.filter { it.contains(" ") }.forEach { put(it) }
                    put("[unk]")
                }.toString()
                recog = Recognizer(m, 16000f, grammar)
                val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 6400) * 2)
                rec.startRecording()
                val buf = ByteArray(3200)
                var checks = 0
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val final = recog.acceptWaveForm(buf, n)
                    val json = JSONObject(if (final) recog.result else recog.partialResult)
                    val text = (json.optString("text").ifEmpty { json.optString("partial") }).lowercase()
                    if (text.isNotEmpty() && matches(text, targets)) { woke = true; break }
                    if (++checks % 600 == 0 && nightBlocked()) break // confere o horário a cada minuto
                }
            } catch (e: Throwable) {
                // sem modelo ou sem microfone: só não acorda pelo nome
            } finally {
                try { rec?.stop() } catch (e: Exception) { }
                try { rec?.release() } catch (e: Exception) { }
                try { recog?.close() } catch (e: Exception) { }
                running = false
            }
            if (woke) main.post { onWake() }
        }.apply { isDaemon = true; start() }
    }

    private fun matches(text: String, targets: List<String>): Boolean {
        val tokens = text.split(" ")
        return targets.any { t -> if (t.contains(" ")) text.contains(t) else tokens.contains(t) }
    }

    /** Para e espera soltar o microfone (antes da conversa abrir o dela). */
    fun stop() {
        running = false
        try { thread?.join(600) } catch (e: Exception) { }
        thread = null
    }
}
