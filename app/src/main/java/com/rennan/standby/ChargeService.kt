package com.rennan.standby

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import java.util.Calendar
import kotlin.math.abs

/**
 * Fica rodando em segundo plano (com uma notificação discreta) e abre o
 * relógio quando o carregador é conectado, seguindo as regras escolhidas.
 * Fecha o relógio quando o carregador é desconectado.
 */
class ChargeService : Service(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())
    private var registered = false
    private var watching = false
    private var landscapeSince = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> onPlugged()
                Intent.ACTION_POWER_DISCONNECTED -> onUnplugged()
                Intent.ACTION_SCREEN_ON -> onScreenOn()
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(receiver, f)
        }
        registered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Prefs(this).autoOpen) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopWatching()
        if (registered) {
            try { unregisterReceiver(receiver) } catch (e: Exception) { Registro.w("ChargeService:80", e) }
            registered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------- carregador ----------

    private fun onPlugged() {
        Backup.autoIfDue(this)
        val p = Prefs(this)
        if (!p.autoOpen) return
        // A informação de "sem fio" demora um instante para atualizar;
        // sem essa regra, abre na hora.
        val delay = if (p.ruleWireless) 1500L else 0L
        handler.postDelayed({
            if (!passesFixedRules(p)) return@postDelayed
            if (p.ruleLandscape) startWatching() else tryOpen()
        }, delay)
    }

    /**
     * Celular bloqueado no carregador: deixa a Mesa pronta por trás do bloqueio
     * (sem acender a tela), para ela aparecer assim que a tela ligar.
     */
    private fun onScreenOff() {
        val p = Prefs(this)
        if (!p.autoOpen || !p.returnOnLock) return
        if (!isCharging(this)) return
        if (!passesFixedRules(p)) return
        openClock(this, wake = false)
    }

    /** Botão lateral apertado: se estiver carregando, mostra o relógio na hora. */
    private fun onScreenOn() {
        val p = Prefs(this)
        if (!p.autoOpen || !p.showOnPower) return
        if (!isCharging(this)) return
        if (!passesFixedRules(p)) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return // já desbloqueado: não atrapalha
        openClock(this)
    }

    private fun onUnplugged() {
        stopWatching()
        closeClock(this)
        HeadsUp.restore(this) // tirou do carregador: os avisos do topo voltam sempre
    }

    /** Regras que não mudam enquanto o celular está no carregador. */
    private fun passesFixedRules(p: Prefs): Boolean {
        if (p.ruleWireless && !isWireless(this)) return false
        if (p.ruleNight) {
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (h in 8..19) return false // só das 20h às 8h
        }
        return true
    }

    private fun tryOpen(): Boolean {
        val p = Prefs(this)
        if (p.ruleNotInUse && inUse()) return false
        openClock(this)
        return true
    }

    /** Tela ligada e desbloqueada = a pessoa está usando o celular. */
    private fun inUse(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return pm.isInteractive && !km.isKeyguardLocked
    }

    // ---------- celular deitado na horizontal ----------

    private fun startWatching() {
        if (watching) return
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (acc == null) { tryOpen(); return }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tempus:horizontal").apply {
            setReferenceCounted(false)
            acquire(8 * 60 * 60 * 1000L)
        }
        landscapeSince = 0L
        sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL)
        watching = true
    }

    private fun stopWatching() {
        if (watching) {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            sm.unregisterListener(this)
            watching = false
        }
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (e: Exception) { Registro.w("ChargeService:179", e) }
        wakeLock = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!watching) return
        val x = event.values[0]
        val y = event.values[1]
        val landscape = abs(x) > 5.5f && abs(x) > abs(y) * 1.5f
        val now = System.currentTimeMillis()
        if (!landscape) { landscapeSince = 0L; return }
        if (landscapeSince == 0L) { landscapeSince = now; return }
        if (now - landscapeSince > 1200L) {
            landscapeSince = 0L
            if (tryOpen()) stopWatching()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------- notificação fixa ----------

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Tempus ativo", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Necessária para abrir o relógio ao conectar o carregador"
                setShowBadge(false)
            }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle("Tempus ativo")
            .setContentText("O relógio abre quando o carregador for conectado")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    companion object {
        private const val CHANNEL = "standby_ativo"
        private const val NOTIF_ID = 7
        const val ACTION_CLOSE = "com.rennan.standby.FECHAR_RELOGIO"

        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, ChargeService::class.java)) } catch (e: Exception) { Registro.w("ChargeService:233", e) }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ChargeService::class.java))
        }

        fun canOpen(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        fun isCharging(ctx: Context): Boolean {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            return (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        }

        fun isWireless(ctx: Context): Boolean {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            return i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_WIRELESS
        }

        fun openClock(ctx: Context, wake: Boolean = true) {
            val p = Prefs(ctx)
            if (!p.autoOpen || !canOpen(ctx)) return
            val i = Intent(ctx, ClockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ClockActivity.EXTRA_FROM_CHARGER, true)
                .putExtra(ClockActivity.EXTRA_WAKE, wake)
            try { ctx.startActivity(i) } catch (e: Exception) { Registro.w("ChargeService:259", e) }
        }

        fun closeClock(ctx: Context) {
            ctx.sendBroadcast(Intent(ACTION_CLOSE).setPackage(ctx.packageName))
        }
    }
}

/** Liga o serviço de novo depois que o celular reinicia. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        HeadsUp.restoreIfMesaHidden(context)
        if (Prefs(context).autoOpen) ChargeService.start(context)
    }
}
