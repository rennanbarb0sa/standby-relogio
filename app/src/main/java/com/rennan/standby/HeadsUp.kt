package com.rennan.standby

import android.content.Context
import java.util.concurrent.Executors

/**
 * Com a Mesa aberta, pausa os avisos do Android que "caem" do topo (ligação do WhatsApp etc.),
 * para não cobrirem a tela de chamada. Precisa do Shizuku. Volta ao normal ao sair da Mesa.
 */
object HeadsUp {
    private const val KEY = "headsUpSaved"
    private val queue = Executors.newSingleThreadExecutor()
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("standby", Context.MODE_PRIVATE)

    fun pause(ctx: Context) {
        if (!Prefs(ctx).pauseHeadsUp) return
        val app = ctx.applicationContext
        queue.execute {
            try {
                if (!Shz.granted()) return@execute
                if (sp(app).getString(KEY, "").isNullOrEmpty()) {
                    val cur = Shz.exec("settings get global heads_up_notifications_enabled").second.trim()
                    sp(app).edit().putString(KEY, if (cur == "0") "0" else "1").commit()
                }
                Shz.exec("settings put global heads_up_notifications_enabled 0")
            } catch (e: Throwable) { }
        }
    }

    fun restore(ctx: Context) {
        val app = ctx.applicationContext
        queue.execute {
            try {
                val saved = sp(app).getString(KEY, "") ?: ""
                if (saved.isEmpty() || !Shz.granted()) return@execute
                Shz.exec("settings put global heads_up_notifications_enabled $saved")
                sp(app).edit().remove(KEY).commit()
            } catch (e: Throwable) { }
        }
    }
}

/** Toques que já foram usados por um botão da tela (não abrem os controles da Mesa). */
object Touch {
    @Volatile var claimUntil = 0L
    fun claim() { claimUntil = System.currentTimeMillis() + 1000 }
    val claimed get() = System.currentTimeMillis() < claimUntil
}
