package com.rennan.standby

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de erros do Tempus, guardado só no celular (últimos 200 eventos).
 * Falhas que o app contorna sozinho ficam anotadas aqui, em vez de sumirem sem rastro.
 * Aparece em Sobre → "Ver registro de erros" e junto do relatório quando o app fecha.
 */
object Registro {
    private const val MAX = 200
    private var file: File? = null
    private val lines = ArrayDeque<String>()
    private var last = ""
    private var repeats = 0
    private var lastWrite = 0L
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR"))

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "registro.txt")
        synchronized(this) {
            file = f
            if (lines.isEmpty() && f.exists()) try { f.readLines().takeLast(MAX).forEach { lines.addLast(it) } } catch (e: Exception) { }
        }
    }

    /** Uma falha contornada: onde aconteceu e o motivo. */
    fun w(onde: String, e: Throwable) {
        val motivo = (e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")).replace('\n', ' ').take(240)
        add("$onde · $motivo")
    }

    fun i(onde: String, msg: String) = add("$onde · ${msg.replace('\n', ' ').take(240)}")

    private fun add(text: String) = synchronized(this) {
        // a mesma falha repetida vira uma linha só, com a contagem
        if (text == last && lines.isNotEmpty()) {
            repeats++
            lines.removeLast()
            lines.addLast("${fmt.format(Date())} $text (×${repeats + 1})")
            // repetição: grava no máximo a cada 10 s, para não gastar o armazenamento
            if (System.currentTimeMillis() - lastWrite < 10_000) return@synchronized
        } else {
            last = text; repeats = 0
            lines.addLast("${fmt.format(Date())} $text")
            while (lines.size > MAX) lines.removeFirst()
        }
        lastWrite = System.currentTimeMillis()
        try { file?.writeText(lines.joinToString("\n")) } catch (e: Exception) { }
    }

    /** O registro inteiro, do mais novo para o mais antigo, com o cabeçalho do aparelho. */
    fun text(ctx: Context): String = synchronized(this) {
        val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" }
        "Tempus $v · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n\n" +
            (if (lines.isEmpty()) "Nenhum erro anotado." else lines.reversed().joinToString("\n"))
    }

    fun recent(n: Int): String = synchronized(this) { lines.toList().takeLast(n).joinToString("\n") }

    val count: Int get() = synchronized(this) { lines.size }

    fun clear() = synchronized(this) {
        lines.clear(); last = ""; repeats = 0
        try { file?.delete() } catch (e: Exception) { }
    }
}
