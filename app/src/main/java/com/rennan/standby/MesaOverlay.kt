package com.rennan.standby

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Camada por cima das telas da Mesa:
 * controles ao tocar, avisos de notificação, timer e botões grandes do alarme.
 */
class MesaOverlay(private val act: Activity, private val pager: Pager, root: FrameLayout) : NotiBus.Listener {

    private val ctx = act
    private val prefs = Prefs(act)
    private val handler = Handler(Looper.getMainLooper())

    private val controls = FrameLayout(ctx)
    private val chips = LinearLayout(ctx)
    private val banner = LinearLayout(ctx)
    private val bannerIcon = ImageView(ctx)
    private val bannerTitle = TextView(ctx)
    private val bannerText = TextView(ctx)
    private val timerPill = TextView(ctx)
    private val alarmView = FrameLayout(ctx)
    private val alarmTime = TextView(ctx)
    private val alarmTitle = TextView(ctx)
    private var alarm: AlarmInfo? = null

    private val hideControls = Runnable { fade(controls, false) }
    private val hideBanner = Runnable { fade(banner, false) }
    private val tick = object : Runnable {
        override fun run() { updateTimer(); handler.postDelayed(this, 500L) }
    }

    /** Toque simples em qualquer lugar mostra os controles. */
    val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (alarmView.visibility == View.VISIBLE) return false
            if (controls.visibility == View.VISIBLE) fade(controls, false) else showControls()
            return false
        }
    })

    private fun dp(v: Int): Int = dp(ctx, v)

    init {
        // ---------- controles ----------
        controls.visibility = View.GONE
        controls.setBackgroundColor(Color.argb(70, 0, 0, 0))
        val left = circleButton("‹") { pager.goTo(pager.index - 1); showControls() }
        val right = circleButton("›") { pager.goTo(pager.index + 1); showControls() }
        controls.addView(left, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(16) })
        controls.addView(right, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(16) })
        val top = LinearLayout(ctx)
        top.addView(pill("⚙ Ajustes", false) { act.startActivity(Intent(act, MainActivity::class.java)) })
        top.addView(pill("✕ Sair", false) { act.finish() })
        controls.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply {
            topMargin = dp(14); marginEnd = dp(14)
        })
        val sc = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
        controls.addView(sc, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(18)
        })
        root.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        pager.onPageChanged = { buildChips() }

        // ---------- aviso de notificação ----------
        banner.visibility = View.GONE
        banner.gravity = Gravity.CENTER_VERTICAL
        banner.setPadding(dp(12), dp(9), dp(16), dp(9))
        banner.background = GradientDrawable().apply {
            setColor(Color.argb(235, 40, 40, 46)); cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.argb(40, 255, 255, 255))
        }
        banner.addView(bannerIcon, LinearLayout.LayoutParams(dp(32), dp(32)))
        val bcol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        bannerTitle.setTextColor(Color.WHITE); bannerTitle.textSize = 14f; bannerTitle.typeface = Typeface.DEFAULT_BOLD
        bannerTitle.maxLines = 1
        bannerText.setTextColor(Color.rgb(205, 205, 205)); bannerText.textSize = 13f; bannerText.maxLines = 2
        bcol.addView(bannerTitle); bcol.addView(bannerText)
        banner.addView(bcol)
        banner.setOnClickListener { fade(banner, false) }
        root.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(14)
        })

        // ---------- timer ----------
        timerPill.visibility = View.GONE
        timerPill.setTextColor(Color.rgb(255, 176, 102))
        timerPill.textSize = 24f
        timerPill.typeface = Typeface.DEFAULT_BOLD
        timerPill.setPadding(dp(18), dp(6), dp(18), dp(6))
        timerPill.background = GradientDrawable().apply {
            setColor(Color.argb(46, 240, 138, 47)); cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.argb(110, 240, 138, 47))
        }
        root.addView(timerPill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(26)
        })

        // ---------- alarme ----------
        alarmView.visibility = View.GONE
        alarmView.setBackgroundColor(Color.rgb(11, 11, 16))
        alarmView.isClickable = true
        val acol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        alarmTime.setTextColor(Color.WHITE); alarmTime.textSize = 64f; alarmTime.typeface = Typeface.DEFAULT_BOLD
        alarmTitle.setTextColor(Color.rgb(190, 190, 190)); alarmTitle.textSize = 18f
        acol.addView(alarmTime); acol.addView(alarmTitle)
        alarmView.addView(acol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(24)
        })
        val btns = LinearLayout(ctx)
        val snooze = bigButton("💤 Soneca", Color.rgb(58, 58, 68)) { send(alarm?.snooze) }
        val stop = bigButton("Parar", Color.rgb(127, 92, 255)) { send(alarm?.dismiss) }
        btns.addView(snooze, LinearLayout.LayoutParams(0, dp(84), 1f).apply { marginEnd = dp(14) })
        btns.addView(stop, LinearLayout.LayoutParams(0, dp(84), 1f))
        alarmView.addView(btns, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(28), 0, dp(28), dp(26))
        })
        root.addView(alarmView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun start() {
        NotiBus.listeners.add(this)
        onTimer(NotiBus.timer)
        onAlarm(NotiBus.alarm)
        handler.post(tick)
    }

    fun stop() {
        NotiBus.listeners.remove(this)
        handler.removeCallbacksAndMessages(null)
    }

    // ---------- controles ----------

    private fun showControls() {
        buildChips()
        fade(controls, true)
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 4000L)
    }

    private fun buildChips() {
        chips.removeAllViews()
        pager.names.forEachIndexed { i, name ->
            chips.addView(pill(name, i == pager.index) { pager.goTo(i); showControls() })
        }
    }

    // ---------- avisos ----------

    override fun onNoti(n: NotiInfo) {
        if (!prefs.showNotifs || alarmView.visibility == View.VISIBLE) return
        bannerIcon.setImageDrawable(n.icon)
        bannerTitle.text = if (n.title.isNotBlank()) "${n.title} · ${n.app}" else n.app
        bannerText.text = n.text
        banner.alpha = if (isNightNow(prefs)) 0.45f else 1f
        fade(banner, true, if (isNightNow(prefs)) 0.45f else 1f)
        handler.removeCallbacks(hideBanner)
        handler.postDelayed(hideBanner, 6000L)
    }

    override fun onTimer(t: TimerInfo?) { updateTimer() }

    private fun updateTimer() {
        val t = NotiBus.timer
        if (t == null || !prefs.showTimer) { timerPill.visibility = View.GONE; return }
        val now = System.currentTimeMillis()
        val ms = if (t.countDown) (t.base - now).coerceAtLeast(0L) else (now - t.base).coerceAtLeast(0L)
        val s = ms / 1000
        val txt = if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
        else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
        timerPill.text = "⏱ $txt"
        timerPill.alpha = if (isNightNow(prefs)) 0.6f else 1f
        timerPill.visibility = View.VISIBLE
    }

    override fun onAlarm(a: AlarmInfo?) {
        alarm = a
        if (a == null || !prefs.alarmButtons) {
            alarmView.visibility = View.GONE
            return
        }
        alarmTime.text = SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Calendar.getInstance().time)
        alarmTitle.text = "⏰ ${a.title}"
        fade(controls, false)
        alarmView.alpha = 1f
        alarmView.visibility = View.VISIBLE
    }

    private fun send(pi: android.app.PendingIntent?) {
        try { pi?.send() } catch (e: Exception) { }
        alarmView.visibility = View.GONE
        NotiBus.alarm = null
    }

    // ---------- ajudantes ----------

    private fun fade(v: View, show: Boolean, to: Float = 1f) {
        v.animate().cancel()
        if (show) {
            if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.visibility = View.VISIBLE }
            v.animate().alpha(to).setDuration(180).start()
        } else if (v.visibility == View.VISIBLE) {
            v.animate().alpha(0f).setDuration(220).withEndAction { v.visibility = View.GONE }.start()
        }
    }

    private fun circleButton(label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        textSize = 26f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(46, 255, 255, 255)) }
        setOnClickListener { onClick() }
    }

    private fun pill(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        textSize = 14f
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            setColor(if (selected) Color.rgb(127, 92, 255) else Color.argb(46, 255, 255, 255))
            cornerRadius = dp(18).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(8)
        }
        setOnClickListener { onClick() }
    }

    private fun bigButton(label: String, color: Int, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        textSize = 24f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(24).toFloat() }
        setOnClickListener { onClick() }
    }
}
