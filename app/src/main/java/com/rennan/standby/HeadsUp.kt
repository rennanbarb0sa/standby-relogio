package com.rennan.standby

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.concurrent.Executors

/**
 * Com a Mesa aberta, pausa os avisos do Android que "caem" do topo (ligação do WhatsApp etc.),
 * para não cobrirem a tela de chamada. Precisa do Shizuku.
 *
 * Volta ao normal ao sair da Mesa e também, por segurança, quando o app inicia, quando o celular
 * reinicia, quando o Shizuku conecta e quando o carregador é tirado. Enquanto estiver pausado,
 * uma notificação avisa e tem o botão "Reativar agora".
 */
object HeadsUp {
    private const val KEY = "headsUpSaved"
    private const val CHANNEL = "avisos"
    private const val NOTIF_ID = 5150
    const val ACTION_RESTORE = "com.rennan.standby.HEADSUP_RESTORE"
    private val queue = Executors.newSingleThreadExecutor()
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("standby", Context.MODE_PRIVATE)

    /** Há uma pausa pendente (os avisos estão desligados pelo Tempus). */
    fun isPaused(ctx: Context) = !sp(ctx).getString(KEY, "").isNullOrEmpty()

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
                val (code, _) = Shz.exec("settings put global heads_up_notifications_enabled 0")
                if (code == 0) showNotice(app)
            } catch (e: Throwable) { Registro.w("HeadsUp:44", e) }
        }
    }

    fun restore(ctx: Context) {
        val app = ctx.applicationContext
        queue.execute {
            try {
                val saved = sp(app).getString(KEY, "") ?: ""
                if (saved.isEmpty()) { hideNotice(app); return@execute }
                if (!Shz.granted()) return@execute
                val (code, _) = Shz.exec("settings put global heads_up_notifications_enabled $saved")
                if (code == 0) {
                    sp(app).edit().remove(KEY).commit()
                    hideNotice(app)
                }
            } catch (e: Throwable) { Registro.w("HeadsUp:60", e) }
        }
    }

    /** Restaura só se a Mesa não estiver na tela (usado na inicialização, no boot e no Shizuku). */
    fun restoreIfMesaHidden(ctx: Context) {
        if (!ClockActivity.visible && isPaused(ctx)) restore(ctx)
    }

    private fun showNotice(ctx: Context) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Avisos do sistema pausados", NotificationManager.IMPORTANCE_LOW))
            }
            val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ACTION_RESTORE).setPackage(ctx.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(ctx))
                .setSmallIcon(R.mipmap.ic_launcher_monochrome)
                .setContentTitle("Avisos do topo pausados")
                .setContentText("O Tempus pausou os avisos que caem do topo enquanto a Mesa está aberta.")
                .addAction(Notification.Action.Builder(null, "Reativar agora", pi).build())
                .setOngoing(true)
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (e: Throwable) { Registro.w("HeadsUp:85", e) }
    }

    private fun hideNotice(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID) } catch (e: Throwable) { Registro.w("HeadsUp:89", e) }
    }
}

/** Botão "Reativar agora" da notificação. */
class HeadsUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == HeadsUp.ACTION_RESTORE) HeadsUp.restore(context)
    }
}

/** Toques que já foram usados por um botão da tela (não abrem os controles da Mesa). */
object Touch {
    @Volatile var claimUntil = 0L
    fun claim() { claimUntil = System.currentTimeMillis() + 1000 }
    val claimed get() = System.currentTimeMillis() < claimUntil
}
