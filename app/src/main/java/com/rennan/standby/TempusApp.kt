package com.rennan.standby

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Guarda o erro quando o app fecha sozinho, para mostrar o relatório depois. */
class TempusApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Registro.init(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { Crash.save(this, t, e) } catch (x: Throwable) { Registro.w("TempusApp:19", x) }
            previous?.uncaughtException(t, e)
        }
        removeAuraLeftovers()
        // Os avisos do topo nunca ficam desligados sem a Mesa na tela: confere agora e
        // de novo quando o Shizuku conectar (ele pode demorar a ficar pronto).
        HeadsUp.restoreIfMesaHidden(this)
        try {
            rikka.shizuku.Shizuku.addBinderReceivedListenerSticky { HeadsUp.restoreIfMesaHidden(this) }
        } catch (e: Throwable) { Registro.w("TempusApp:28", e) }
    }

    /** A Aura saiu do Tempus (3.9): apaga a chave, a voz baixada e os dados dos aparelhos. */
    private fun removeAuraLeftovers() {
        val sp = getSharedPreferences("standby", MODE_PRIVATE)
        if (sp.getBoolean("auraRemoved", false)) return
        Thread {
            try {
                val e = sp.edit()
                for (k in listOf("pageAura", "auraKey", "auraModel", "auraVoice", "wakeWord", "wakeDayOnly", "wakeWords", "auraImage",
                    "carMode", "carBtAddress", "carBtName", "carWake", "carBubble", "carNoMesa", "carNav", "carShort")) e.remove(k)
                e.putBoolean("auraRemoved", true).apply()
                getSharedPreferences("casa", MODE_PRIVATE).edit().clear().apply()
                File(filesDir, "vosk-pt").deleteRecursively()
                File(filesDir, "adbkey").delete(); File(filesDir, "adbkey.pub").delete()
                cacheDir.listFiles()?.filter { it.name.startsWith("voz_") }?.forEach { it.delete() }
                File(filesDir.parentFile, "shared_prefs/casa.xml").delete()
            } catch (x: Throwable) { Registro.w("TempusApp:46", x) }
        }.start()
    }
}

object Crash {
    private fun file(ctx: Context) = File(ctx.filesDir, "ultimo-erro.txt")

    fun save(ctx: Context, t: Thread, e: Throwable) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (x: Exception) { "?" }
        val text = buildString {
            append("Tempus ").append(v).append('\n')
            append("Quando: ").append(SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("pt", "BR")).format(Date())).append('\n')
            append("Aparelho: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Thread: ").append(t.name).append("\n\n")
            append(sw.toString().take(12000))
            val recent = Registro.recent(30)
            if (recent.isNotEmpty()) append("\n\nÚltimos avisos antes do erro:\n").append(recent)
        }
        file(ctx).writeText(text)
    }

    fun read(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    fun clear(ctx: Context) { file(ctx).delete() }
}
