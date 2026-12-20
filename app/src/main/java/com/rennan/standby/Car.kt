package com.rennan.standby

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

// =====================================================================
//  Modo Carro: a Aura no celular, por voz, enquanto ele está no carro
// =====================================================================

/** Bluetooth do carro conectou/desconectou: liga ou desliga o Modo Carro. */
class CarBtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val p = Prefs(ctx)
        if (!p.carMode || p.carBtAddress.isEmpty()) return
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        if (dev?.address != p.carBtAddress) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> CarService.launch(ctx)
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> CarService.stop(ctx)
        }
    }
}

/**
 * Tela invisível que só liga o serviço do carro. O Android só deixa usar o microfone em segundo plano
 * se o serviço começar com o app "na frente", por isso ela abre e fecha num instante.
 */
class CarStartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
    }

    override fun onResume() {
        super.onResume()
        val i = Intent(this, CarService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) { }
        Handler(Looper.getMainLooper()).postDelayed({ finish(); overridePendingTransition(0, 0) }, 400)
    }
}

class CarService : Service(), AuraSession.Listener {
    companion object {
        @Volatile var running = false
        private const val CHANNEL = "carro"
        private const val ID = 4711
        private const val ACTION_STOP = "com.rennan.standby.CAR_STOP"

        /** Liga o Modo Carro (pelo atalho invisível, para poder usar o microfone). */
        fun launch(ctx: Context) {
            if (running) return
            val i = Intent(ctx, CarStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            try { ctx.startActivity(i) } catch (e: Exception) { }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, CarService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var session: AuraSession
    private val wake by lazy { WakeWord(this, car = true) { onWake() } }
    private var bubble: FrameLayout? = null
    private var orb: AuraVideo? = null
    private var tip: TextView? = null
    private var fromWake = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        running = true
        val p = Prefs(this)
        session = AuraSession(this, this).apply { carMode = p.carShort }
        if (p.carNoMesa) ChargeService.closeClock(this)
        if (p.carBubble) showBubble()
        wake.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { session.stop() } catch (e: Exception) { }
        wake.stop()
        removeBubble()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Modo Carro", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, CarService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle("🚗 Modo Carro ativo")
            .setContentText("Fale \"Aura\" quando quiser · toque para desligar")
            .setContentIntent(stop)
            .addAction(Notification.Action.Builder(null, "Desligar", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            val type = if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            try { startForeground(ID, n, type) } catch (e: Exception) { startForeground(ID, n) }
        } else startForeground(ID, n)
    }

    // ---------- conversa ----------

    private fun onWake() {
        if (session.active) return
        fromWake = true
        session.start()
    }

    private fun toggleTalk() {
        if (session.active) session.stop() else { wake.stop(); fromWake = false; session.start() }
    }

    override fun onState(state: Int) {
        orb?.state = state
        if (state == 2 && fromWake) {
            fromWake = false
            try {
                android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70)
                    .startTone(android.media.ToneGenerator.TONE_PROP_ACK, 150)
            } catch (e: Exception) { }
        }
        val glow = when (state) { 2 -> 0.75f; 3 -> 1f; 1 -> 0.5f; else -> 0.25f }
        (bubble?.background as? GradientDrawable)?.setStroke(dp(this, 2), Color.argb((glow * 255).toInt(), 242, 166, 90))
        bubble?.elevation = dp(this, 6) + glow * dp(this, 10)
        if (state == 0) handler.post { if (running) wake.start() }
    }

    override fun onLevel(level: Float) { orb?.level = level }
    override fun onText(text: String) { }
    override fun onError(msg: String) {
        fromWake = false
        showTip(msg)
        if (!session.active) handler.post { if (running) wake.start() }
    }
    override fun onDevice(card: String) { showTip(card.replace("\n", " · ")) }

    // ---------- bolinha flutuante ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java)
        val size = dp(this, 72)
        val b = FrameLayout(this)
        b.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(Color.BLACK); setStroke(dp(this@CarService, 2), Color.argb(90, 242, 166, 90))
        }
        b.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
        }
        b.clipToOutline = true
        b.elevation = dp(this, 8).toFloat()
        b.contentDescription = "Aura no carro: toque para falar"
        val v = AuraVideo(this)
        b.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        orb = v
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - size - dp(this@CarService, 12)
            y = resources.displayMetrics.heightPixels / 3
        }
        // arrastar para mudar de lugar; toque rápido liga/desliga a conversa
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        b.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (Math.abs(dx) + Math.abs(dy) > dp(this, 8)) moved = true
                    if (moved) { lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt(); try { wm.updateViewLayout(b, lp) } catch (x: Exception) { } }
                }
                MotionEvent.ACTION_UP -> if (!moved) toggleTalk()
            }
            true
        }
        try { wm.addView(b, lp) } catch (e: Exception) { return }
        bubble = b
        showTip("Aura · Modo Carro: fale \"Aura\" quando quiser")
    }

    private fun showTip(text: String) {
        if (bubble == null || !Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java)
        tip?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        val t = TextView(this).apply {
            this.text = text; textSize = 13f; setTextColor(Color.WHITE); maxWidth = dp(this@CarService, 220)
            setPadding(dp(this@CarService, 12), dp(this@CarService, 8), dp(this@CarService, 12), dp(this@CarService, 8))
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 20, 20, 24)); cornerRadius = dp(this@CarService, 14).toFloat()
                setStroke(dp(this@CarService, 1), Color.argb(60, 255, 255, 255))
            }
        }
        val blp = bubble!!.layoutParams as WindowManager.LayoutParams
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END
            x = resources.displayMetrics.widthPixels - blp.x + dp(this@CarService, 8)
            y = blp.y + dp(this@CarService, 14)
        }
        try { wm.addView(t, lp); tip = t } catch (e: Exception) { return }
        handler.postDelayed({ if (tip === t) { try { wm.removeView(t) } catch (e: Exception) { }; tip = null } }, 5000)
    }

    private fun removeBubble() {
        val wm = getSystemService(WindowManager::class.java)
        tip?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        bubble?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        tip = null; bubble = null; orb = null
    }
}
