package com.rennan.standby

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.service.notification.NotificationListenerService
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

// =====================================================================
//  Monta as telas do StandBy (relógio + telas extras ligadas nas opções)
// =====================================================================

object StandbyScreens {
    fun build(ctx: Context, clockGestures: (ClockView) -> Unit): Pager {
        val p = Prefs(ctx)
        val pages = mutableListOf<View>()

        val main = ClockView(ctx)
        clockGestures(main)
        pages.add(main)

        if (p.pageWeather) pages.add(split(ctx, smallClock(ctx, clockGestures), WeatherCard(ctx), clockFirst = true))
        if (p.pageAgenda) pages.add(split(ctx, smallClock(ctx, clockGestures), AgendaCard(ctx), clockFirst = false))
        if (p.pageMusic) pages.add(pad(ctx, MusicCard(ctx)))
        if (p.pagePhotos || p.pageBattery) {
            val row = LinearLayout(ctx)
            if (p.pagePhotos) row.addView(PhotoCard(ctx), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2f))
            else row.addView(smallClock(ctx, clockGestures), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2f))
            if (p.pageBattery) {
                val b = BatteryCard(ctx)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                lp.marginStart = dp(ctx, 14)
                row.addView(b, lp)
            }
            pages.add(pad(ctx, row))
        }

        val pager = Pager(ctx)
        pager.setPages(pages)
        return pager
    }

    private fun smallClock(ctx: Context, g: (ClockView) -> Unit): ClockView =
        ClockView(ctx).also { it.compact = true; g(it) }

    private fun split(ctx: Context, clock: View, card: View, clockFirst: Boolean): View {
        val row = LinearLayout(ctx)
        val cl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.35f)
        val cd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        if (clockFirst) {
            cd.marginStart = dp(ctx, 14)
            row.addView(clock, cl); row.addView(card, cd)
        } else {
            cl.marginStart = dp(ctx, 14)
            row.addView(card, cd); row.addView(clock, cl)
        }
        return pad(ctx, row)
    }

    private fun pad(ctx: Context, v: View): View {
        val f = FrameLayout(ctx)
        f.setBackgroundColor(Color.BLACK)
        val m = dp(ctx, 18)
        f.setPadding(m, m, m, dp(ctx, 30))
        f.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return f
    }
}

fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

private fun card(ctx: Context, color: Int = Color.rgb(28, 28, 31)): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = dp(ctx, 26).toFloat() }

private fun label(ctx: Context, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
    TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

// =====================================================================
//  Pager: troca de tela deslizando para o lado, com bolinhas embaixo
// =====================================================================

class Pager(context: Context) : FrameLayout(context) {
    private val pages = mutableListOf<View>()
    var index = 0
        private set
    /** Chamado quando a pessoa desliza para cima (desbloquear). */
    var onSwipeUp: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private var mode = 0 // 0 = nada, 1 = arrastando para o lado, 2 = deslizando para cima
    private var neighbor = -1
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        setBackgroundColor(Color.BLACK)
    }

    fun setPages(list: List<View>) {
        removeAllViews()
        pages.clear()
        for (v in list) {
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            pages.add(v)
        }
        index = 0
        layoutPages()
    }

    private fun layoutPages() {
        pages.forEachIndexed { j, v ->
            v.animate().cancel()
            v.translationX = 0f
            v.translationY = 0f
            v.alpha = 1f
            v.visibility = if (j == index) View.VISIBLE else View.INVISIBLE
        }
        invalidate()
    }

    private fun wrap(i: Int) = (i + pages.size) % pages.size

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; mode = 0 }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > slop * 1.5f && abs(dx) > abs(dy) && pages.size > 1) { mode = 1; return true }
                if (-dy > slop * 2 && abs(dy) > abs(dx) * 1.3f && onSwipeUp != null) { mode = 2; return true }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; mode = 0 }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (mode == 0) {
                    if (abs(dx) > slop && abs(dx) > abs(dy) && pages.size > 1) mode = 1
                    else if (-dy > slop * 2 && onSwipeUp != null) mode = 2
                }
                if (mode == 1) drag(dx)
                if (mode == 2) {
                    // o relógio sobe junto com o dedo
                    val cur = pages[index]
                    cur.translationY = dy.coerceAtMost(0f)
                    cur.alpha = 1f + (dy.coerceAtMost(0f) / height)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (mode == 1) settle(dx)
                if (mode == 2) {
                    val cur = pages[index]
                    if (-dy > height * 0.18f && e.actionMasked == MotionEvent.ACTION_UP) {
                        cur.animate().translationY(-height.toFloat()).alpha(0f).setDuration(180)
                            .withEndAction { onSwipeUp?.invoke() }.start()
                    } else {
                        cur.animate().translationY(0f).alpha(1f).setDuration(180).start()
                    }
                }
                mode = 0
            }
        }
        return true
    }

    /** A tela atual e a vizinha acompanham o dedo. */
    private fun drag(dx: Float) {
        val w = width.toFloat()
        val want = if (dx < 0) wrap(index + 1) else wrap(index - 1)
        if (want != neighbor) {
            if (neighbor >= 0 && neighbor != index) pages[neighbor].visibility = View.INVISIBLE
            neighbor = want
        }
        val cur = pages[index]
        cur.translationX = dx
        if (neighbor != index) {
            val n = pages[neighbor]
            n.visibility = View.VISIBLE
            n.translationX = dx + (if (dx < 0) w else -w)
        }
        invalidate()
    }

    /** Ao soltar: troca de tela se arrastou o suficiente, senão volta. */
    private fun settle(dx: Float) {
        val w = width.toFloat()
        val cur = pages[index]
        if (neighbor < 0 || neighbor == index) { cur.animate().translationX(0f).setDuration(200).start(); return }
        val n = pages[neighbor]
        if (abs(dx) > w * 0.18f) {
            val dir = if (dx < 0) -1f else 1f
            cur.animate().translationX(dir * w).setDuration(220).start()
            n.animate().translationX(0f).setDuration(220).withEndAction {
                cur.visibility = View.INVISIBLE
                cur.translationX = 0f
            }.start()
            index = neighbor
        } else {
            cur.animate().translationX(0f).setDuration(200).start()
            val back = if (dx < 0) w else -w
            n.animate().translationX(back).setDuration(200).withEndAction { n.visibility = View.INVISIBLE }.start()
        }
        neighbor = -1
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (pages.size < 2) return
        val r = dp(context, 3).toFloat()
        val gap = dp(context, 14).toFloat()
        val y = height - dp(context, 12).toFloat()
        var x = width / 2f - gap * (pages.size - 1) / 2f
        for (i in pages.indices) {
            dot.color = if (i == index) Color.argb(200, 255, 255, 255) else Color.argb(70, 255, 255, 255)
            canvas.drawCircle(x, y, r, dot)
            x += gap
        }
    }
}

// =====================================================================
//  Clima de Macapá (Open-Meteo, gratuito e sem cadastro)
// =====================================================================

class WeatherCard(context: Context) : LinearLayout(context) {
    private val prefs = Prefs(context)
    private val city = label(context, 16f, bold = true)
    private val temp = label(context, 58f)
    private val desc = label(context, 20f)
    private val minmax = label(context, 14f, Color.argb(220, 255, 255, 255))
    private val hours = LinearLayout(context)
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { load(); handler.postDelayed(this, 15 * 60 * 1000L) }
    }

    init {
        orientation = VERTICAL
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(31, 111, 214), Color.rgb(12, 60, 134))).apply { cornerRadius = dp(context, 26).toFloat() }
        val m = dp(context, 18)
        setPadding(m, m, m, m)
        city.text = "Macapá"
        temp.text = "--°"
        temp.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        desc.text = "Carregando clima…"
        addView(city); addView(temp); addView(desc); addView(minmax)
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(context, 10)
        addView(hours, lp)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.post(refresh) }
    override fun onDetachedFromWindow() { handler.removeCallbacks(refresh); super.onDetachedFromWindow() }

    private fun load() {
        val cached = prefs.weatherCache
        if (cached.isNotEmpty()) show(cached)
        if (System.currentTimeMillis() - prefs.weatherTime < 30 * 60 * 1000L && cached.isNotEmpty()) return
        Thread {
            try {
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=0.0349&longitude=-51.0694" +
                    "&current=temperature_2m,weather_code&hourly=temperature_2m,weather_code" +
                    "&daily=temperature_2m_max,temperature_2m_min&timezone=America%2FBelem&forecast_days=2")
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 10000
                val body = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                prefs.weatherCache = body
                prefs.weatherTime = System.currentTimeMillis()
                handler.post { show(body) }
            } catch (e: Exception) {
                if (cached.isEmpty()) handler.post { desc.text = "Sem internet para o clima" }
            }
        }.start()
    }

    private fun show(body: String) {
        try {
            val j = JSONObject(body)
            val cur = j.getJSONObject("current")
            temp.text = "${Math.round(cur.getDouble("temperature_2m"))}°"
            val (icon, text) = weather(cur.getInt("weather_code"))
            desc.text = "$icon $text"
            val d = j.getJSONObject("daily")
            minmax.text = "Máx. ${Math.round(d.getJSONArray("temperature_2m_max").getDouble(0))}°  " +
                "Mín. ${Math.round(d.getJSONArray("temperature_2m_min").getDouble(0))}°"
            val hr = j.getJSONObject("hourly")
            val times = hr.getJSONArray("time")
            val temps = hr.getJSONArray("temperature_2m")
            val codes = hr.getJSONArray("weather_code")
            val nowKey = SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).format(Calendar.getInstance().time)
            var start = 0
            for (i in 0 until times.length()) if (times.getString(i) == nowKey) { start = i + 1; break }
            hours.removeAllViews()
            for (k in 0 until 4) {
                val i = start + k
                if (i >= times.length()) break
                val h = times.getString(i).substring(11, 13)
                val t = label(context, 13f, Color.argb(230, 255, 255, 255))
                t.gravity = Gravity.CENTER
                t.text = "${h}h\n${weather(codes.getInt(i)).first} ${Math.round(temps.getDouble(i))}°"
                hours.addView(t, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
        } catch (e: Exception) { }
    }

    private fun weather(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "Céu limpo"
        1 -> "🌤" to "Predominantemente limpo"
        2 -> "⛅" to "Parcialmente nublado"
        3 -> "☁️" to "Nublado"
        45, 48 -> "🌫" to "Neblina"
        51, 53, 55, 56, 57 -> "🌦" to "Garoa"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧" to "Chuva"
        95, 96, 99 -> "⛈" to "Tempestade"
        else -> "🌡" to "Tempo"
    }
}

// =====================================================================
//  Agenda do dia (calendário do celular)
// =====================================================================

class AgendaCard(context: Context) : LinearLayout(context) {
    private val day = label(context, 15f, Color.rgb(255, 90, 79), bold = true)
    private val num = label(context, 50f)
    private val list = LinearLayout(context)
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { load(); handler.postDelayed(this, 5 * 60 * 1000L) }
    }

    init {
        orientation = VERTICAL
        background = card(context)
        val m = dp(context, 18)
        setPadding(m, m, m, m)
        num.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        list.orientation = VERTICAL
        addView(day); addView(num)
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(context, 8)
        addView(list, lp)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.post(refresh) }
    override fun onDetachedFromWindow() { handler.removeCallbacks(refresh); super.onDetachedFromWindow() }

    private fun load() {
        val cal = Calendar.getInstance()
        day.text = SimpleDateFormat("EEEE", Locale("pt", "BR")).format(cal.time).uppercase(Locale("pt", "BR"))
        num.text = cal.get(Calendar.DAY_OF_MONTH).toString()
        list.removeAllViews()
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            list.addView(label(context, 14f, Color.GRAY).apply { text = "Permita o acesso à agenda nas configurações do app" })
            return
        }
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val end = start + 24 * 3600 * 1000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, start)
        ContentUris.appendId(builder, end)
        val proj = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR
        )
        val fmt = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        var count = 0
        try {
            context.contentResolver.query(builder.build(), proj, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext() && count < 3) {
                    val endT = c.getLong(2)
                    if (endT < System.currentTimeMillis()) continue
                    val title = c.getString(0) ?: "(sem título)"
                    val allDay = c.getInt(3) == 1
                    val color = c.getInt(4)
                    val when_ = if (allDay) "Dia todo" else fmt.format(c.getLong(1)) + " – " + fmt.format(endT)
                    list.addView(eventView(title, when_, if (color == 0) Color.rgb(127, 92, 255) else color or 0xFF000000.toInt()))
                    count++
                }
            }
        } catch (e: Exception) { }
        if (count == 0) list.addView(label(context, 15f, Color.GRAY).apply { text = "Nada mais na agenda hoje" })
    }

    private fun eventView(title: String, time: String, color: Int): View {
        val row = LinearLayout(context)
        val bar = View(context).apply { setBackgroundColor(color) }
        row.addView(bar, LayoutParams(dp(context, 4), LayoutParams.MATCH_PARENT))
        val col = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(context, 8), 0, 0, 0) }
        col.addView(label(context, 15f).apply { text = title; maxLines = 1 })
        col.addView(label(context, 13f, Color.GRAY).apply { text = time })
        row.addView(col)
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(context, 8)
        row.layoutParams = lp
        return row
    }
}

// =====================================================================
//  Música tocando agora (Spotify, YouTube Music...)
// =====================================================================

/** Serviço vazio: só existe para o Android liberar a leitura do que está tocando. */
class MediaListener : NotificationListenerService()

class MusicCard(context: Context) : LinearLayout(context) {
    private val art = ImageView(context)
    private val app = label(context, 14f, Color.LTGRAY)
    private val title = label(context, 26f, bold = true)
    private val artist = label(context, 18f, Color.LTGRAY)
    private val progress = ProgressBarView(context)
    private val playBtn = button("⏸")
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())
    private val component = ComponentName(context, MediaListener::class.java)
    private val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attach(list?.firstOrNull())
    }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { update() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { update() }
    }
    private val ticker = object : Runnable {
        override fun run() { updateProgress(); handler.postDelayed(this, 1000L) }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(58, 29, 92), Color.rgb(18, 48, 74))).apply { cornerRadius = dp(context, 26).toFloat() }
        val m = dp(context, 22)
        setPadding(m, m, m, m)
        art.scaleType = ImageView.ScaleType.CENTER_CROP
        art.background = card(context, Color.rgb(60, 60, 70))
        art.clipToOutline = true
        addView(art, LayoutParams(dp(context, 170), dp(context, 170)))

        val col = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(context, 22), 0, 0, 0) }
        col.addView(app); col.addView(title); col.addView(artist)
        val plp = LayoutParams(LayoutParams.MATCH_PARENT, dp(context, 6))
        plp.topMargin = dp(context, 16)
        col.addView(progress, plp)
        val btns = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val prev = button("⏮")
        val next = button("⏭")
        prev.setOnClickListener { controller?.transportControls?.skipToPrevious() }
        next.setOnClickListener { controller?.transportControls?.skipToNext() }
        playBtn.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
            else c.transportControls.play()
        }
        btns.addView(prev); btns.addView(playBtn); btns.addView(next)
        val blp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        blp.topMargin = dp(context, 10)
        col.addView(btns, blp)
        addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        title.text = "Nada tocando"
    }

    private fun button(t: String): TextView = label(context, 34f).apply {
        text = t
        setPadding(dp(context, 14), dp(context, 4), dp(context, 14), dp(context, 4))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component)
            attach(msm.getActiveSessions(component).firstOrNull())
        } catch (e: SecurityException) {
            title.text = "Permita o acesso"
            artist.text = "Ative \"StandBy - música\" no acesso às notificações (nas configurações do app)"
        }
        handler.post(ticker)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(ticker)
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) { }
        controller?.unregisterCallback(callback)
        super.onDetachedFromWindow()
    }

    private fun attach(c: MediaController?) {
        controller?.unregisterCallback(callback)
        controller = c
        c?.registerCallback(callback, handler)
        update()
    }

    private fun appName(pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    private fun update() {
        val c = controller
        if (c == null) {
            app.text = ""
            title.text = "Nada tocando"
            artist.text = "Abra o Spotify ou o YouTube Music"
            art.setImageDrawable(null)
            return
        }
        val md = c.metadata
        app.text = appName(c.packageName) + " · tocando agora"
        title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "—"
        artist.text = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val bmp: Bitmap? = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        art.setImageBitmap(bmp)
        playBtn.text = if (c.playbackState?.state == PlaybackState.STATE_PLAYING) "⏸" else "▶"
        updateProgress()
    }

    private fun updateProgress() {
        val c = controller ?: run { progress.value = 0f; return }
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val st = c.playbackState
        if (dur <= 0L || st == null) { progress.value = 0f; return }
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            pos += ((android.os.SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        progress.value = (pos.toFloat() / dur).coerceIn(0f, 1f)
    }
}

class ProgressBarView(context: Context) : View(context) {
    var value = 0f
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        p.color = Color.argb(60, 255, 255, 255)
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
        p.color = Color.WHITE
        canvas.drawRoundRect(RectF(0f, 0f, width * value, height.toFloat()), r, r, p)
    }
}

// =====================================================================
//  Porta-retrato com as fotos escolhidas
// =====================================================================

class PhotoCard(context: Context) : FrameLayout(context) {
    private val prefs = Prefs(context)
    private val a = ImageView(context)
    private val b = ImageView(context)
    private val time = label(context, 34f, bold = true)
    private val hint = label(context, 15f)
    private var showingA = true
    private var idx = 0
    private val handler = Handler(Looper.getMainLooper())
    private val next = object : Runnable {
        override fun run() { nextPhoto(); handler.postDelayed(this, 60 * 1000L) }
    }
    private val clock = object : Runnable {
        override fun run() {
            time.text = SimpleDateFormat("HH:mm", Locale.US).format(Calendar.getInstance().time)
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        background = card(context)
        clipToOutline = true
        for (iv in listOf(a, b)) {
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            addView(iv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        b.alpha = 0f
        time.setShadowLayer(12f, 0f, 2f, Color.argb(160, 0, 0, 0))
        addView(time, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(context, 10); marginEnd = dp(context, 16)
        })
        hint.gravity = Gravity.CENTER
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.post(next); handler.post(clock) }
    override fun onDetachedFromWindow() { handler.removeCallbacksAndMessages(null); super.onDetachedFromWindow() }

    private fun nextPhoto() {
        val list = prefs.photos.split("\n").filter { it.isNotBlank() }
        if (list.isEmpty()) {
            hint.text = "Escolha suas fotos nas configurações do app"
            return
        }
        hint.text = ""
        val uri = Uri.parse(list[idx % list.size])
        idx++
        val w = if (width > 0) width else 1200
        val h = if (height > 0) height else 800
        Thread {
            val bmp = Photos.decode(context, uri, w, h)
            handler.post {
                val (show, hide) = if (showingA) b to a else a to b
                show.setImageBitmap(bmp)
                show.animate().alpha(1f).setDuration(900).start()
                hide.animate().alpha(0f).setDuration(900).start()
                showingA = !showingA
            }
        }.start()
    }
}

// =====================================================================
//  Bateria
// =====================================================================

class BatteryCard(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { invalidate(); handler.postDelayed(this, 30 * 1000L) }
    }

    init { background = card(context) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.post(tick) }
    override fun onDetachedFromWindow() { handler.removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (scale > 0) level * 100 / scale else 0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val w = width.toFloat()
        val h = height.toFloat()
        val r = min(w, h) * 0.30f
        val cx = w / 2f
        val cy = h * 0.42f
        val night = isNightNow(Prefs(context))
        val green = if (night) Palette.NIGHT_RED else Color.rgb(47, 197, 124)

        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = r * 0.22f
        p.color = Color.rgb(55, 55, 60)
        canvas.drawCircle(cx, cy, r, p)
        p.color = if (pct <= 20 && !charging) Color.rgb(255, 69, 58) else green
        canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * pct / 100f, false, p)

        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.color = Color.WHITE
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = r * 0.55f
        canvas.drawText("$pct%", cx, cy + p.textSize * 0.35f, p)

        p.typeface = Typeface.DEFAULT
        p.textSize = min(w, h) * 0.075f
        canvas.drawText(if (charging) "⚡ Carregando" else "Bateria", cx, cy + r + p.textSize * 2.0f, p)
        if (charging && pct < 100) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val ms = if (android.os.Build.VERSION.SDK_INT >= 28) bm.computeChargeTimeRemaining() else -1L
            if (ms > 0) {
                val mins = ms / 60000
                val txt = if (mins >= 60) "cheia em ${mins / 60}h ${mins % 60}min" else "cheia em $mins min"
                p.color = Color.GRAY
                p.textSize = min(w, h) * 0.06f
                canvas.drawText(txt, cx, cy + r + p.textSize * 4.2f, p)
            }
        }
    }
}
