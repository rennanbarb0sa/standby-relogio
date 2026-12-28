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
    private var lastNotiPkg = ""
    private var notiCount = 0
    private val callView = FrameLayout(ctx)
    private val callBg = ImageView(ctx)
    private val callPhoto = ImageView(ctx)
    private val callInitial = TextView(ctx)
    private val callName = TextView(ctx)
    private val callDetail = TextView(ctx)
    private var call: CallInfo? = null

    private val hideControls = Runnable { fade(controls, false) }
    private val hideBanner = Runnable { fade(banner, false) }
    private val tick = object : Runnable {
        override fun run() { updateTimer(); handler.postDelayed(this, 500L) }
    }

    /** Toque simples em qualquer lugar mostra os controles. */
    val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (alarmView.visibility == View.VISIBLE) return false
            if (Touch.claimed) return false
            if (controls.visibility == View.VISIBLE) fade(controls, false) else showControls()
            return false
        }
    })

    private fun dp(v: Int): Int = dp(ctx, v)

    init {
        // ---------- controles ----------
        controls.visibility = View.GONE
        controls.setBackgroundColor(Color.argb(70, 0, 0, 0))
        val left = circleButton("‹") { pager.goTo(pager.index - 1); showControls() }.apply { contentDescription = "Tela anterior" }
        val right = circleButton("›") { pager.goTo(pager.index + 1); showControls() }.apply { contentDescription = "Próxima tela" }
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
        // canto superior esquerdo, pequena, sem cobrir o relógio
        root.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(12); marginStart = dp(16)
        })
        bcol.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bannerTitle.maxWidth = dp(240); bannerText.maxWidth = dp(240)
        bannerText.maxLines = 1; bannerText.ellipsize = android.text.TextUtils.TruncateAt.END
        bannerTitle.ellipsize = android.text.TextUtils.TruncateAt.END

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
        buildCallView(root)
    }

    /** Tela de chamada: painel de vidro, foto grande, nome ao lado. */
    private fun buildCallView(root: FrameLayout) {
        callView.visibility = View.GONE
        callView.isClickable = true
        callView.setBackgroundColor(Color.rgb(10, 14, 26))
        callBg.scaleType = ImageView.ScaleType.CENTER_CROP
        callBg.alpha = 0.55f
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            callBg.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(90f, 90f, android.graphics.Shader.TileMode.CLAMP))
        }
        callView.addView(callBg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val panel = FrameLayout(ctx)
        panel.background = GradientDrawable().apply {
            setColor(Color.argb(46, 255, 255, 255))
            cornerRadius = dp(34).toFloat()
            setStroke(dp(1), Color.argb(70, 255, 255, 255))
        }
        callView.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(dp(26), dp(22), dp(26), dp(22))
        })

        // foto redonda com borda de vidro
        val ring = FrameLayout(ctx)
        ring.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(40, 255, 255, 255))
            setStroke(dp(3), Color.argb(110, 200, 220, 230))
        }
        ring.setPadding(dp(9), dp(9), dp(9), dp(9))
        val photoBox = FrameLayout(ctx)
        photoBox.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(127, 92, 255)) }
        photoBox.clipToOutline = true
        callPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
        photoBox.addView(callPhoto, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        callInitial.setTextColor(Color.WHITE)
        callInitial.textSize = 64f
        callInitial.typeface = Typeface.DEFAULT_BOLD
        callInitial.gravity = Gravity.CENTER
        photoBox.addView(callInitial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ring.addView(photoBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        panel.addView(ring, FrameLayout.LayoutParams(dp(210), dp(210), Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(46)
        })

        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(ctx).apply {
            text = "Chamada recebida"; textSize = 20f; setTextColor(Color.argb(200, 230, 230, 235))
        })
        callName.setTextColor(Color.WHITE); callName.textSize = 54f; callName.typeface = Typeface.DEFAULT_BOLD
        callName.maxLines = 1; callName.ellipsize = android.text.TextUtils.TruncateAt.END
        texts.addView(callName)
        callDetail.setTextColor(Color.argb(190, 230, 230, 235)); callDetail.textSize = 20f
        texts.addView(callDetail)
        panel.addView(texts, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            marginStart = dp(290); marginEnd = dp(24); topMargin = dp(64)
        })

        val btns = LinearLayout(ctx)
        btns.addView(CallButton(ctx, false).apply { contentDescription = "Recusar chamada"; setOnClickListener { decline() } }, LinearLayout.LayoutParams(dp(84), dp(84)).apply { marginEnd = dp(26) })
        btns.addView(CallButton(ctx, true).apply { contentDescription = "Atender chamada"; setOnClickListener { answer() } }, LinearLayout.LayoutParams(dp(84), dp(84)))
        panel.addView(btns, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.BOTTOM).apply {
            marginEnd = dp(34); bottomMargin = dp(30)
        })
        root.addView(callView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun onCall(c: CallInfo?) {
        call = c
        if (c == null || !prefs.showCalls) {
            callView.visibility = View.GONE
            return
        }
        callName.text = c.name
        callDetail.text = c.detail
        if (c.photo != null) {
            callPhoto.setImageBitmap(c.photo)
            callBg.setImageBitmap(c.photo)
            callInitial.text = ""
        } else {
            callPhoto.setImageDrawable(null)
            callBg.setImageDrawable(null)
            callInitial.text = c.name.trim().take(1).uppercase()
        }
        fade(controls, false)
        callView.alpha = 1f
        callView.visibility = View.VISIBLE
    }

    private fun answer() {
        val c = call ?: return
        var ok = false
        try { c.answer?.send(); ok = c.answer != null } catch (e: Exception) { Registro.w("MesaOverlay:248", e) }
        if (!ok && android.os.Build.VERSION.SDK_INT >= 26 &&
            act.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { (act.getSystemService(android.content.Context.TELECOM_SERVICE) as android.telecom.TelecomManager).acceptRingingCall() } catch (e: Exception) { Registro.w("MesaOverlay:251", e) }
        }
        callView.visibility = View.GONE
        NotiBus.call = null
    }

    private fun decline() {
        val c = call ?: return
        var ok = false
        try { c.decline?.send(); ok = c.decline != null } catch (e: Exception) { Registro.w("MesaOverlay:260", e) }
        if (!ok && android.os.Build.VERSION.SDK_INT >= 28 &&
            act.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { (act.getSystemService(android.content.Context.TELECOM_SERVICE) as android.telecom.TelecomManager).endCall() } catch (e: Exception) { Registro.w("MesaOverlay:263", e) }
        }
        callView.visibility = View.GONE
        NotiBus.call = null
    }

    fun start() {
        NotiBus.listeners.add(this)
        onTimer(NotiBus.timer)
        onAlarm(NotiBus.alarm)
        onCall(NotiBus.call)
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
        if (!prefs.showNotifs || alarmView.visibility == View.VISIBLE || callView.visibility == View.VISIBLE) return
        val visible = banner.visibility == View.VISIBLE
        notiCount = if (prefs.notifGroup && visible && n.pkg == lastNotiPkg) notiCount + 1 else 1
        lastNotiPkg = n.pkg
        bannerIcon.setImageDrawable(n.icon)
        when (n.mode) {
            0 -> {
                bannerTitle.text = if (notiCount > 1) "$notiCount" else ""
                bannerTitle.visibility = if (notiCount > 1) View.VISIBLE else View.GONE
                bannerText.visibility = View.GONE
            }
            1 -> {
                bannerTitle.visibility = View.VISIBLE
                bannerTitle.text = if (notiCount > 1) "${n.app} · $notiCount mensagens" else n.app
                bannerText.visibility = if (n.title.isNotBlank() && notiCount == 1) View.VISIBLE else View.GONE
                bannerText.text = n.title
            }
            else -> {
                bannerTitle.visibility = View.VISIBLE
                bannerText.visibility = View.VISIBLE
                bannerTitle.text = (if (n.title.isNotBlank()) "${n.title} · ${n.app}" else n.app) +
                    (if (notiCount > 1) "  (+${notiCount - 1})" else "")
                bannerText.text = n.text
            }
        }
        val a = if (isNightNow(prefs)) 0.45f else 1f
        fade(banner, true, a)
        handler.removeCallbacks(hideBanner)
        handler.postDelayed(hideBanner, if (n.mode == 0) 4000L else 6000L)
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
        try { pi?.send() } catch (e: Exception) { Registro.w("MesaOverlay:361", e) }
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

/** Botão redondo de atender (verde) ou recusar (vermelho), com o telefone desenhado. */
class CallButton(context: android.content.Context, private val accept: Boolean) : View(context) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: android.graphics.Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = minOf(w, h) / 2f
        p.style = android.graphics.Paint.Style.FILL
        p.color = if (accept) Color.rgb(52, 199, 89) else Color.rgb(239, 68, 58)
        canvas.drawCircle(w / 2f, h / 2f, r, p)
        p.color = Color.argb(60, 255, 255, 255)
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = r * 0.05f
        canvas.drawCircle(w / 2f, h / 2f, r * 0.97f, p)
        // fone (desenho do telefone); desligar = fone deitado de cabeça para baixo
        p.style = android.graphics.Paint.Style.FILL
        p.color = Color.WHITE
        val path = android.graphics.Path().apply {
            moveTo(6.6f, 10.8f); rCubicTo(1.4f, 2.8f, 3.8f, 5.1f, 6.6f, 6.6f); rLineTo(2.2f, -2.2f)
            rCubicTo(.3f, -.3f, .7f, -.4f, 1f, -.2f); rCubicTo(1.1f, .4f, 2.3f, .6f, 3.6f, .6f)
            rCubicTo(.6f, 0f, 1f, .4f, 1f, 1f); lineTo(21f, 20f); rCubicTo(0f, .6f, -.4f, 1f, -1f, 1f)
            cubicTo(10.6f, 21f, 3f, 13.4f, 3f, 4f); rCubicTo(0f, -.6f, .4f, -1f, 1f, -1f); rLineTo(3.5f, 0f)
            rCubicTo(.6f, 0f, 1f, .4f, 1f, 1f); rCubicTo(0f, 1.3f, .2f, 2.5f, .6f, 3.6f)
            rCubicTo(.1f, .3f, 0f, .7f, -.2f, 1f); close()
        }
        val size = r * 1.0f
        val m = android.graphics.Matrix()
        m.setScale(size / 24f, size / 24f)
        m.postTranslate(w / 2f - size / 2f, h / 2f - size / 2f)
        if (!accept) m.postRotate(135f, w / 2f, h / 2f)
        path.transform(m)
        canvas.drawPath(path, p)
    }
}
