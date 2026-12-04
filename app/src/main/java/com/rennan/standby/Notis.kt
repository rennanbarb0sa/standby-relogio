package com.rennan.standby

import android.app.Notification
import android.app.PendingIntent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

/** Uma notificação comum para mostrar por cima do relógio. */
class NotiInfo(val pkg: String, val app: String, val title: String, val text: String, val icon: Drawable?)

/** Timer ou cronômetro rodando no app Relógio. */
class TimerInfo(val key: String, val base: Long, val countDown: Boolean, val label: String)

/** Alarme tocando, com os botões do próprio app Relógio. */
class AlarmInfo(val key: String, val title: String, val snooze: PendingIntent?, val dismiss: PendingIntent?)

/** Leva os avisos do serviço de notificações até a tela da Mesa. */
object NotiBus {
    interface Listener {
        fun onNoti(n: NotiInfo)
        fun onTimer(t: TimerInfo?)
        fun onAlarm(a: AlarmInfo?)
    }

    val listeners = CopyOnWriteArrayList<Listener>()
    @Volatile var timer: TimerInfo? = null
    @Volatile var alarm: AlarmInfo? = null
    private val main = Handler(Looper.getMainLooper())

    fun post(n: NotiInfo) = main.post { listeners.forEach { it.onNoti(n) } }
    fun publishTimer(t: TimerInfo?) { timer = t; main.post { listeners.forEach { it.onTimer(t) } } }
    fun publishAlarm(a: AlarmInfo?) { alarm = a; main.post { listeners.forEach { it.onAlarm(a) } } }
}

/**
 * Serviço de notificações: libera a tela de música e lê avisos,
 * timers e alarmes para mostrar na Mesa.
 */
class MediaListener : NotificationListenerService() {

    private val clockApps = setOf(
        "com.sec.android.app.clockpackage",
        "com.google.android.deskclock",
        "com.android.deskclock"
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        try { activeNotifications?.forEach { handle(it, posted = true, quiet = true) } } catch (e: Exception) { }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { handle(sbn, posted = true, quiet = false) } catch (e: Exception) { }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        try { handle(sbn, posted = false, quiet = true) } catch (e: Exception) { }
    }

    private fun handle(sbn: StatusBarNotification, posted: Boolean, quiet: Boolean) {
        val n = sbn.notification ?: return
        val pkg = sbn.packageName
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        if (pkg in clockApps) {
            val isAlarm = n.category == Notification.CATEGORY_ALARM && (n.actions?.size ?: 0) >= 1
            if (isAlarm) {
                if (!posted) {
                    if (NotiBus.alarm?.key == sbn.key) NotiBus.publishAlarm(null)
                    return
                }
                val acts = n.actions ?: emptyArray()
                fun find(words: List<String>) = acts.firstOrNull { a ->
                    val t = a.title?.toString()?.lowercase() ?: ""
                    words.any { t.contains(it) }
                }
                val snooze = find(listOf("soneca", "adiar", "snooze"))
                val dismiss = find(listOf("dispensar", "parar", "descartar", "desligar", "dismiss", "stop"))
                    ?: acts.lastOrNull { it != snooze }
                NotiBus.publishAlarm(AlarmInfo(sbn.key, title.ifBlank { "Alarme" }, snooze?.actionIntent, dismiss?.actionIntent))
                return
            }
            val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
            if (chrono) {
                if (posted) {
                    val down = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
                    NotiBus.publishTimer(TimerInfo(sbn.key, n.`when`, down, title))
                } else if (NotiBus.timer?.key == sbn.key) {
                    NotiBus.publishTimer(null)
                }
            } else if (!posted && NotiBus.timer?.key == sbn.key) {
                NotiBus.publishTimer(null)
            }
            return
        }

        if (!posted || quiet) return
        if (pkg == packageName) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS ||
            n.category == Notification.CATEGORY_SERVICE || n.category == Notification.CATEGORY_SYSTEM) return
        if (title.isBlank() && text.isBlank()) return
        if (!Prefs(this).showNotifs) return
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg }
        val icon = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
        NotiBus.post(NotiInfo(pkg, app, title, text, icon))
    }
}
