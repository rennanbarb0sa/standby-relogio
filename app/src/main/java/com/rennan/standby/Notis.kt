package com.rennan.standby

import android.app.Notification
import android.app.PendingIntent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

/** Uma notificação comum para mostrar por cima do relógio. mode: 0 ícone, 1 nome, 2 completo */
class NotiInfo(val pkg: String, val app: String, val title: String, val text: String, val icon: Drawable?, val mode: Int)

/** Ligação chegando, com os botões do próprio app de telefone. */
class CallInfo(val key: String, val name: String, val detail: String, val photo: android.graphics.Bitmap?,
               val answer: PendingIntent?, val decline: PendingIntent?)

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
        fun onCall(c: CallInfo?)
    }

    val listeners = CopyOnWriteArrayList<Listener>()
    @Volatile var timer: TimerInfo? = null
    @Volatile var alarm: AlarmInfo? = null
    @Volatile var call: CallInfo? = null
    private val main = Handler(Looper.getMainLooper())

    fun post(n: NotiInfo) = main.post { listeners.forEach { it.onNoti(n) } }
    fun publishTimer(t: TimerInfo?) { timer = t; main.post { listeners.forEach { it.onTimer(t) } } }
    fun publishAlarm(a: AlarmInfo?) { alarm = a; main.post { listeners.forEach { it.onAlarm(a) } } }
    fun publishCall(c: CallInfo?) { call = c; main.post { listeners.forEach { it.onCall(c) } } }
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
        try { activeNotifications?.forEach { handle(it, posted = true, quiet = true) } } catch (e: Exception) { Registro.w("Notis:60", e) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { handle(sbn, posted = true, quiet = false) } catch (e: Exception) { Registro.w("Notis:64", e) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        try { handle(sbn, posted = false, quiet = true) } catch (e: Exception) { Registro.w("Notis:68", e) }
    }

    private fun handle(sbn: StatusBarNotification, posted: Boolean, quiet: Boolean) {
        val n = sbn.notification ?: return
        val pkg = sbn.packageName
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        // ---------- ligação chegando ----------
        if (n.category == Notification.CATEGORY_CALL) {
            if (!posted) {
                if (NotiBus.call?.key == sbn.key) NotiBus.publishCall(null)
                return
            }
            val acts = n.actions ?: emptyArray()
            // só a tela de "tocando" tem 2 ou mais botões (atender/recusar); durante a chamada some
            val answer = acts.firstOrNull { a ->
                val t = a.title?.toString()?.lowercase() ?: ""
                listOf("atender", "answer", "aceitar").any { t.contains(it) }
            }
            val decline = acts.firstOrNull { a ->
                val t = a.title?.toString()?.lowercase() ?: ""
                listOf("recusar", "rejeitar", "decline", "reject", "desligar").any { t.contains(it) }
            }
            if (answer == null) {
                if (NotiBus.call?.key == sbn.key) NotiBus.publishCall(null)
                return
            }
            val photo = try {
                n.getLargeIcon()?.loadDrawable(this)?.let { d ->
                    val bmp = android.graphics.Bitmap.createBitmap(
                        d.intrinsicWidth.coerceAtLeast(1).coerceAtMost(512),
                        d.intrinsicHeight.coerceAtLeast(1).coerceAtMost(512),
                        android.graphics.Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(bmp)
                    d.setBounds(0, 0, c.width, c.height)
                    d.draw(c)
                    bmp
                }
            } catch (e: Exception) { null }
            NotiBus.publishCall(CallInfo(sbn.key, title.ifBlank { text.ifBlank { "Chamada" } },
                if (title.isNotBlank() && text.isNotBlank()) text else "Celular", photo, answer.actionIntent, decline?.actionIntent))
            return
        }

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
        val prefs = Prefs(this)
        if (!prefs.showNotifs) return
        rememberApp(prefs, pkg)
        val mode = prefs.appNotifMode(pkg)
        if (mode < 0) return
        if (prefs.notifQuietNight) {
            val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            if (h >= 22 || h < 6) return
        }
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg }
        val icon = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
        NotiBus.post(NotiInfo(pkg, app, title, text, icon, mode))
    }

    /** Guarda os últimos apps que mandaram notificação, para aparecerem nos ajustes. */
    private fun rememberApp(p: Prefs, pkg: String) {
        val list = p.notifSeen.split(",").filter { it.isNotBlank() }.toMutableList()
        if (list.firstOrNull() == pkg) return
        list.remove(pkg)
        list.add(0, pkg)
        p.notifSeen = list.take(40).joinToString(",")
    }
}
