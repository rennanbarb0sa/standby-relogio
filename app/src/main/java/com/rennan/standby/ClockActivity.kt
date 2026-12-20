package com.rennan.standby

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.abs

/** Observa o sensor de luz para o modo noturno automático. */
class LightWatcher(private val ctx: Context, private val onChange: (Boolean) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun start() {
        if (Prefs(ctx).nightMode != 2) return
        val s = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val lux = event.values[0]
        val was = LightState.dark
        // escurece abaixo de 3 lux e volta acima de 12 (evita ficar piscando)
        val now = if (was) lux < 12f else lux < 3f
        if (now != was) {
            LightState.dark = now
            onChange(now)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/** Relógio em tela cheia, aberto pelo botão do app ou ao conectar o carregador. */
class ClockActivity : Activity() {

    private lateinit var pager: Pager
    private lateinit var overlay: MesaOverlay
    private lateinit var light: LightWatcher
    private val clocks = mutableListOf<ClockView>()
    private var closeRegistered = false
    private var fromCharger = false

    // Fecha o relógio quando o carregador é desconectado
    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (fromCharger) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        fromCharger = intent?.getBooleanExtra(EXTRA_FROM_CHARGER, false) ?: false
        applyLockScreen()

        val prefs = Prefs(this)
        pager = StandbyScreens.build(this) { clock ->
            clocks.add(clock)
            val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    prefs.color = (prefs.color + 1) % Palette.COUNT
                    clocks.forEach { it.invalidate() }
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    finish()
                }
            })
            clock.setOnTouchListener { _, ev -> detector.onTouchEvent(ev) }
        }
        pager.onSwipeUp = { unlock() }
        val root = android.widget.FrameLayout(this)
        root.addView(pager, android.widget.FrameLayout.LayoutParams(-1, -1))
        overlay = MesaOverlay(this, pager, root)
        setContentView(root)
        hideBars()
        preferLowRefreshRate()

        light = LightWatcher(this) { applyNight() }

        val f = IntentFilter(ChargeService.ACTION_CLOSE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(closeReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(closeReceiver, f)
        }
        closeRegistered = true
        Toast.makeText(this, "Toque: controles · Deslize para cima: desbloquear · Para o lado: telas", Toast.LENGTH_SHORT).show()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        overlay.detector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private var resumed = false
    private val wake by lazy { WakeWord(this) { onWakeWord() } }

    /** Falou "Aura": vai para a tela dela e começa a conversa. */
    private fun onWakeWord() {
        val i = pager.auraIndex
        if (i >= 0 && pager.index != i) pager.goTo(i)
        pager.aura?.startFromWake()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        pager.aura?.beforeStart = { wake.stop() }
        pager.aura?.onIdle = { if (resumed) wake.start() }
        wake.start()
        HeadsUp.pause(this)
        overlay.start()
        light.start()
        applyNight()
    }

    override fun onPause() {
        resumed = false
        wake.stop()
        HeadsUp.restore(this)
        overlay.stop()
        light.stop()
        super.onPause()
    }

    /** No modo noturno o brilho da tela vai para o mínimo. */
    private fun applyNight() {
        val night = isNightNow(Prefs(this))
        window.attributes = window.attributes.apply {
            screenBrightness = if (night) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        clocks.forEach { it.invalidate() }
        pager.invalidate()
    }

    /** Deslizou para cima: fecha o relógio e abre o desbloqueio do celular. */
    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= 26 && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { finish() }
                override fun onDismissCancelled() { recreate() }
                override fun onDismissError() { finish() }
            })
        } else {
            finish()
        }
    }

    /** Pede para a tela rodar a 60 Hz enquanto o relógio está aberto (gasta menos bateria). */
    @Suppress("DEPRECATION")
    private fun preferLowRefreshRate() {
        try {
            val d = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
            if (d == null) return
            val cur = d.mode
            val best = d.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .minByOrNull { abs(it.refreshRate - 60f) } ?: return
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = best.modeId
                preferredRefreshRate = best.refreshRate
            }
        } catch (e: Exception) { }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FROM_CHARGER, false)) fromCharger = true
        applyLockScreen()
    }

    override fun onDestroy() {
        if (closeRegistered) {
            try { unregisterReceiver(closeReceiver) } catch (e: Exception) { }
            closeRegistered = false
        }
        super.onDestroy()
    }

    /** Liga a tela e mostra por cima do bloqueio, se essa opção estiver ativa. */
    @Suppress("DEPRECATION")
    private fun applyLockScreen() {
        val locked = Prefs(this).showLocked
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(locked)
            setTurnScreenOn(fromCharger && (intent?.getBooleanExtra(EXTRA_WAKE, true) ?: true))
        } else {
            if (locked) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    companion object {
        const val EXTRA_FROM_CHARGER = "from_charger"
        const val EXTRA_WAKE = "wake"
    }
}
