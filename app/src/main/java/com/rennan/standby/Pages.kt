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
        val names = mutableListOf<String>()
        var auraCard: AuraCard? = null
        var auraIndex = -1

        val main = ClockView(ctx)
        clockGestures(main)
        pages.add(main); names.add("🕘 Relógio")

        if (p.pageWeather) { pages.add(split(ctx, smallClock(ctx, clockGestures), WeatherCard(ctx), clockFirst = true)); names.add("🌤 Clima") }
        if (p.pageAgenda) { pages.add(pad(ctx, AgendaCard(ctx))); names.add("📅 Agenda") }
        if (p.pageMusic) { pages.add(pad(ctx, MusicCard(ctx))); names.add("🎵 Música") }
        if (MesaWidgets.ids(p).isNotEmpty()) {
            pages.add(split(ctx, smallClock(ctx, clockGestures), WidgetStack(ctx), clockFirst = true)); names.add("🧩 Widgets")
        }
        if (p.pageAura) {
            val aura = AuraCard(ctx)
            auraCard = aura; auraIndex = pages.size
            pages.add(pad(ctx, AuraTab(ctx, aura))); names.add("✨ Aura")
        }
        // bateria ao lado do relógio; fotos numa tela só delas
        if (p.pageBattery) {
            pages.add(split(ctx, smallClock(ctx, clockGestures), BatteryCard(ctx), clockFirst = true, cardWeight = 0.62f))
            names.add("🔋 Bateria")
        }
        if (p.pagePhotos) {
            pages.add(pad(ctx, PhotoCard(ctx)))
            names.add("🖼 Fotos")
        }

        val pager = Pager(ctx)
        pager.setPages(pages, names)
        pager.aura = auraCard; pager.auraIndex = auraIndex
        return pager
    }

    private fun smallClock(ctx: Context, g: (ClockView) -> Unit): ClockView =
        ClockView(ctx).also { it.compact = true; g(it) }

    private fun split(ctx: Context, clock: View, card: View, clockFirst: Boolean, cardWeight: Float = 1f): View {
        val row = LinearLayout(ctx)
        val cl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.35f)
        val cd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, cardWeight)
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

    /** Nomes das telas, para os botões de troca. */
    var names: List<String> = emptyList()
        private set
    /** Avisado quando a tela muda. */
    var onPageChanged: ((Int) -> Unit)? = null
    /** Cartão da Aura (para acordar pelo nome) e a posição da tela dela */
    var aura: AuraCard? = null
    var auraIndex = -1

    fun setPages(list: List<View>, pageNames: List<String> = emptyList()) {
        names = pageNames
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

    /** Vai para uma tela com animação (usado pelas setas e botões). */
    fun goTo(target: Int) {
        if (pages.size < 2) return
        val t = wrap(target)
        if (t == index) return
        val w = width.toFloat()
        val dir = if (t == wrap(index + 1)) -1f else 1f
        val cur = pages[index]
        val n = pages[t]
        n.animate().cancel()
        n.translationX = -dir * w
        n.visibility = View.VISIBLE
        cur.animate().translationX(dir * w).setDuration(240).withEndAction {
            cur.visibility = View.INVISIBLE
            cur.translationX = 0f
        }.start()
        n.animate().translationX(0f).setDuration(240).start()
        index = t
        onPageChanged?.invoke(index)
        invalidate()
    }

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
            onPageChanged?.invoke(index)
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
//  Agenda completa: mês inteiro + eventos do dia (todas as contas)
// =====================================================================

class CalEvent(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val color: Int, val calName: String, val day: Int)

/** Grade do mês com bolinhas nos dias que têm compromisso. */
class MonthView(context: Context) : View(context) {
    var year = 0
    var month = 0
    var selected = 0
    var marks: Map<Int, Int> = emptyMap()
    var onSelect: ((Int) -> Unit)? = null
    var onMonth: ((Int) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val monthFmt = SimpleDateFormat("MMMM yyyy", Locale("pt", "BR"))

    private fun headerH() = height * 0.16f
    private fun cellW() = width / 7f
    private fun cellH() = (height - headerH() - height * 0.09f) / 6f

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        p.style = Paint.Style.FILL
        val night = isNightNow(Prefs(context))
        val accent = if (night) Palette.NIGHT_RED else Color.rgb(127, 92, 255)
        val cal = Calendar.getInstance().apply { set(year, month, 1) }
        val title = monthFmt.format(cal.time).replaceFirstChar { it.uppercase() }
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.color = Color.WHITE
        p.textSize = headerH() * 0.45f
        canvas.drawText("‹   $title   ›", w / 2f, headerH() * 0.66f, p)

        // dias da semana
        val wk = listOf("D", "S", "T", "Q", "Q", "S", "S")
        p.typeface = Typeface.DEFAULT
        p.color = Color.GRAY
        p.textSize = height * 0.05f
        val dayRowY = headerH() + height * 0.06f
        wk.forEachIndexed { i, d -> canvas.drawText(d, cellW() * i + cellW() / 2f, dayRowY, p) }

        val first = cal.get(Calendar.DAY_OF_WEEK) - 1
        val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val today = Calendar.getInstance()
        val isThisMonth = today.get(Calendar.YEAR) == year && today.get(Calendar.MONTH) == month
        val gridTop = headerH() + height * 0.09f
        p.textSize = min(cellW(), cellH()) * 0.40f
        for (d in 1..days) {
            val idx = first + d - 1
            val cx = cellW() * (idx % 7) + cellW() / 2f
            val cy = gridTop + cellH() * (idx / 7) + cellH() / 2f
            val r = min(cellW(), cellH()) * 0.42f
            if (d == selected) {
                p.color = accent
                canvas.drawCircle(cx, cy, r, p)
            } else if (isThisMonth && d == today.get(Calendar.DAY_OF_MONTH)) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = r * 0.1f
                p.color = accent
                canvas.drawCircle(cx, cy, r, p)
                p.style = Paint.Style.FILL
            }
            p.color = Color.WHITE
            canvas.drawText(d.toString(), cx, cy + p.textSize * 0.30f, p)
            marks[d]?.let { col ->
                p.color = if (d == selected) Color.WHITE else (if (night) Palette.NIGHT_RED else col)
                canvas.drawCircle(cx, cy + r * 0.72f, r * 0.11f, p)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) return true
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        if (e.y < headerH()) {
            onMonth?.invoke(if (e.x < width / 3f) -1 else if (e.x > width * 2f / 3f) 1 else 0)
            return true
        }
        val gridTop = headerH() + height * 0.09f
        val col = (e.x / cellW()).toInt().coerceIn(0, 6)
        val row = ((e.y - gridTop) / cellH()).toInt()
        if (row < 0) return true
        val first = Calendar.getInstance().apply { set(year, month, 1) }.get(Calendar.DAY_OF_WEEK) - 1
        val d = row * 7 + col - first + 1
        val max = Calendar.getInstance().apply { set(year, month, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
        if (d in 1..max) onSelect?.invoke(d)
        return true
    }
}

class AgendaCard(context: Context) : LinearLayout(context) {
    private val prefs = Prefs(context)
    private val month = MonthView(context)
    private val dayTitle = label(context, 13f, Color.rgb(255, 90, 79), bold = true)
    private val list = LinearLayout(context)
    private var events: List<CalEvent> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { load(); handler.postDelayed(this, 5 * 60 * 1000L) }
    }

    init {
        orientation = HORIZONTAL
        val now = Calendar.getInstance()
        month.year = now.get(Calendar.YEAR)
        month.month = now.get(Calendar.MONTH)
        month.selected = now.get(Calendar.DAY_OF_MONTH)
        month.background = card(context)
        month.setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
        month.onSelect = { d -> month.selected = d; month.invalidate(); showDay() }
        month.onMonth = { dir ->
            if (dir != 0) {
                val c = Calendar.getInstance().apply { set(month.year, month.month, 1); add(Calendar.MONTH, dir) }
                month.year = c.get(Calendar.YEAR)
                month.month = c.get(Calendar.MONTH)
                month.selected = 1
                load()
            }
        }
        addView(month, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        val right = LinearLayout(context).apply {
            orientation = VERTICAL
            background = card(context)
            val m = dp(context, 16)
            setPadding(m, m, m, m)
        }
        right.addView(dayTitle)
        list.orientation = VERTICAL
        right.addView(android.widget.ScrollView(context).apply { addView(list) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val rlp = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.1f)
        rlp.marginStart = dp(context, 12)
        addView(right, rlp)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); handler.post(refresh) }
    override fun onDetachedFromWindow() { handler.removeCallbacks(refresh); super.onDetachedFromWindow() }

    private fun load() {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            events = emptyList()
            month.marks = emptyMap()
            month.invalidate()
            dayTitle.text = "AGENDA"
            list.removeAllViews()
            list.addView(label(context, 14f, Color.GRAY).apply { text = "Permita o acesso à agenda nas configurações da Mesa" })
            return
        }
        val y = month.year
        val mo = month.month
        Thread {
            val evs = Calendars.monthEvents(context, y, mo, prefs.hiddenCalendars)
            handler.post {
                if (y != month.year || mo != month.month) return@post
                events = evs
                val marks = HashMap<Int, Int>()
                for (e in evs) if (!marks.containsKey(e.day)) marks[e.day] = e.color
                month.marks = marks
                month.invalidate()
                showDay()
            }
        }.start()
    }

    private fun showDay() {
        val c = Calendar.getInstance().apply { set(month.year, month.month, month.selected) }
        dayTitle.text = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR")).format(c.time).uppercase(Locale("pt", "BR"))
        list.removeAllViews()
        val fmt = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val day = events.filter { it.day == month.selected }
        if (day.isEmpty()) {
            list.addView(label(context, 15f, Color.GRAY).apply {
                text = "Nada na agenda neste dia"
                setPadding(0, dp(context, 10), 0, 0)
            })
            return
        }
        val night = isNightNow(prefs)
        for (e in day) {
            val row = LinearLayout(context)
            row.addView(View(context).apply { setBackgroundColor(if (night) Palette.NIGHT_RED else e.color) },
                LayoutParams(dp(context, 4), LayoutParams.MATCH_PARENT))
            val col = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(context, 9), 0, 0, 0) }
            col.addView(label(context, 15f).apply { text = e.title; maxLines = 1 })
            val time = if (e.allDay) "Dia todo" else fmt.format(e.begin) + " – " + fmt.format(e.end)
            col.addView(label(context, 12.5f, Color.GRAY).apply { text = "$time · ${e.calName}"; maxLines = 1 })
            row.addView(col)
            val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(context, 10)
            list.addView(row, lp)
        }
    }
}

/** Leitura das agendas sincronizadas no celular (Google, Samsung, Outlook...). */
object Calendars {
    class Cal(val id: Long, val name: String, val account: String, val color: Int)

    fun list(ctx: Context): List<Cal> {
        val out = mutableListOf<Cal>()
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return out
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_COLOR
        )
        try {
            ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    out.add(Cal(c.getLong(0), c.getString(1) ?: "Agenda", c.getString(2) ?: "", c.getInt(3) or 0xFF000000.toInt()))
                }
            }
        } catch (e: Exception) { }
        return out
    }

    fun monthEvents(ctx: Context, year: Int, month: Int, hidden: String): List<CalEvent> {
        val out = mutableListOf<CalEvent>()
        val hiddenIds = hidden.split(",").mapNotNull { it.trim().toLongOrNull() }.toSet()
        val start = Calendar.getInstance().apply {
            clear(); set(year, month, 1, 0, 0, 0)
        }
        val end = (start.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, start.timeInMillis)
        ContentUris.appendId(b, end.timeInMillis)
        val proj = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME
        )
        try {
            ctx.contentResolver.query(b.build(), proj, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext()) {
                    if (c.getLong(5) in hiddenIds) continue
                    val begin = c.getLong(1)
                    val allDay = c.getInt(3) == 1
                    // eventos de dia todo vêm em UTC: usa o dia em UTC para não cair no dia anterior
                    val dc = if (allDay) Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")) else Calendar.getInstance()
                    dc.timeInMillis = begin
                    if (dc.get(Calendar.MONTH) != month) continue
                    val color = c.getInt(4).let { if (it == 0) Color.rgb(127, 92, 255) else it or 0xFF000000.toInt() }
                    out.add(CalEvent(c.getString(0) ?: "(sem título)", begin, c.getLong(2), allDay, color,
                        c.getString(6) ?: "", dc.get(Calendar.DAY_OF_MONTH)))
                }
            }
        } catch (e: Exception) { }
        // o mesmo evento em várias contas (feriados, convites) aparece uma vez só
        return out.distinctBy { Triple(it.title.trim().lowercase(), it.begin, it.allDay) }
    }
}

// =====================================================================
//  Música tocando agora: player com as cores da capa
// =====================================================================

/** Botão redondo desenhado (tocar, pausar, anterior, próxima). */
class IconButton(context: Context, var kind: Int, private val big: Boolean) : View(context) {
    companion object { const val PREV = 0; const val PLAY = 1; const val PAUSE = 2; const val NEXT = 3 }
    var dark = Color.rgb(34, 34, 40)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f
        val ink: Int
        if (big) {
            p.color = Color.WHITE
            canvas.drawCircle(cx, cy, r, p)
            ink = dark
        } else ink = Color.WHITE
        p.color = ink
        val s = r * (if (big) 0.42f else 0.55f)
        val path = android.graphics.Path()
        when (kind) {
            PLAY -> {
                path.moveTo(cx - s * 0.6f, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx - s * 0.6f, cy + s); path.close()
                canvas.drawPath(path, p)
            }
            PAUSE -> {
                canvas.drawRoundRect(RectF(cx - s * 0.75f, cy - s, cx - s * 0.2f, cy + s), s * 0.12f, s * 0.12f, p)
                canvas.drawRoundRect(RectF(cx + s * 0.2f, cy - s, cx + s * 0.75f, cy + s), s * 0.12f, s * 0.12f, p)
            }
            NEXT, PREV -> {
                val d = if (kind == NEXT) 1f else -1f
                path.moveTo(cx - d * s, cy - s * 0.8f); path.lineTo(cx, cy); path.lineTo(cx - d * s, cy + s * 0.8f); path.close()
                path.moveTo(cx, cy - s * 0.8f); path.lineTo(cx + d * s, cy); path.lineTo(cx, cy + s * 0.8f); path.close()
                canvas.drawPath(path, p)
                val bx = cx + d * s
                canvas.drawRect(RectF(minOf(bx, bx + d * s * 0.18f), cy - s * 0.8f, maxOf(bx, bx + d * s * 0.18f), cy + s * 0.8f), p)
            }
        }
    }
}

class MusicCard(context: Context) : FrameLayout(context) {
    private val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(58, 29, 92), Color.rgb(18, 48, 74)))
    private val art = ImageView(context)
    private val app = label(context, 13f, Color.argb(220, 255, 255, 255))
    private val title = label(context, 26f, bold = true)
    private val artist = label(context, 16f, Color.argb(220, 255, 255, 255))
    private val seek = android.widget.SeekBar(context)
    private val elapsed = label(context, 12f, Color.argb(210, 255, 255, 255))
    private val remain = label(context, 12f, Color.argb(210, 255, 255, 255))
    private val play = IconButton(context, IconButton.PAUSE, true)
    private val volume = android.widget.SeekBar(context)
    private var controller: MediaController? = null
    private var dragging = false
    private val handler = Handler(Looper.getMainLooper())
    private val component = ComponentName(context, MediaListener::class.java)
    private val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private var artKey: Any? = null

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
        bg.cornerRadius = dp(context, 26).toFloat()
        background = bg
        clipToOutline = true
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val m = dp(context, 20)
        row.setPadding(m, m, m, m)

        art.scaleType = ImageView.ScaleType.CENTER_CROP
        art.background = card(context, Color.argb(60, 255, 255, 255))
        art.clipToOutline = true
        art.elevation = dp(context, 10).toFloat()
        row.addView(art, LinearLayout.LayoutParams(dp(context, 180), dp(context, 180)))

        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(context, 22), 0, 0, 0) }
        col.addView(app)
        col.addView(title)
        col.addView(artist)

        styleSeek(seek)
        seek.max = 1000
        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = duration()
                    if (dur > 0) elapsed.text = fmt(dur * progress / 1000)
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                dragging = false
                val dur = duration()
                if (dur > 0) controller?.transportControls?.seekTo(dur * seek.progress / 1000)
            }
        })
        col.addView(seek, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, 14)
        })
        val times = FrameLayout(context)
        times.addView(elapsed, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START))
        times.addView(remain, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END))
        times.setPadding(dp(context, 14), 0, dp(context, 14), 0)
        col.addView(times)

        val btns = LinearLayout(context).apply { gravity = Gravity.CENTER }
        val prev = IconButton(context, IconButton.PREV, false)
        val next = IconButton(context, IconButton.NEXT, false)
        prev.contentDescription = "Música anterior"
        next.contentDescription = "Próxima música"
        play.contentDescription = "Tocar ou pausar"
        prev.setOnClickListener { controller?.transportControls?.skipToPrevious() }
        next.setOnClickListener { controller?.transportControls?.skipToNext() }
        play.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
            else c.transportControls.play()
        }
        btns.addView(prev, LinearLayout.LayoutParams(dp(context, 44), dp(context, 44)))
        btns.addView(play, LinearLayout.LayoutParams(dp(context, 64), dp(context, 64)).apply {
            marginStart = dp(context, 30); marginEnd = dp(context, 30)
        })
        btns.addView(next, LinearLayout.LayoutParams(dp(context, 44), dp(context, 44)))
        col.addView(btns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, 4)
        })

        val vol = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        vol.addView(label(context, 13f).apply { text = "🔈" })
        styleSeek(volume)
        volume.max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        volume.progress = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        volume.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) try { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, progress, 0) } catch (e: Exception) { }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        vol.addView(volume, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        vol.addView(label(context, 13f).apply { text = "🔊" })
        col.addView(vol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, 6)
        })

        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        title.text = "Nada tocando"
    }

    private fun styleSeek(sb: android.widget.SeekBar) {
        val white = android.content.res.ColorStateList.valueOf(Color.WHITE)
        sb.progressTintList = white
        sb.thumbTintList = white
        sb.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, component)
            attach(msm.getActiveSessions(component).firstOrNull())
        } catch (e: SecurityException) {
            title.text = "Permita o acesso"
            artist.text = "Ative \"Tempus - notificações\" no acesso às notificações (nas configurações da Mesa)"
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

    private fun duration(): Long = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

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
        app.text = "● " + appName(c.packageName)
        title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "—"
        val ar = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val al = md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        artist.text = listOf(ar, al).filter { it.isNotBlank() }.joinToString(" · ")
        val bmp: Bitmap? = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (bmp !== artKey) {
            artKey = bmp
            art.setImageBitmap(bmp)
            applyArtColors(bmp)
        }
        play.kind = if (c.playbackState?.state == PlaybackState.STATE_PLAYING) IconButton.PAUSE else IconButton.PLAY
        play.invalidate()
        updateProgress()
    }

    /** Pinta o fundo com as cores da capa do álbum. */
    private fun applyArtColors(bmp: Bitmap?) {
        val night = isNightNow(Prefs(context))
        if (bmp == null || night) {
            val a = if (night) Color.rgb(40, 6, 8) else Color.rgb(58, 29, 92)
            val b = if (night) Color.rgb(15, 2, 3) else Color.rgb(18, 48, 74)
            bg.colors = intArrayOf(a, b)
            play.dark = a
            return
        }
        try {
            val soft = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
            val small = Bitmap.createScaledBitmap(soft, 2, 2, true)
            val a = Palette.darken(small.getPixel(0, 0), 0.55f)
            val b = Palette.darken(small.getPixel(1, 1), 0.35f)
            bg.colors = intArrayOf(a, b)
            play.dark = Palette.darken(small.getPixel(0, 0), 0.4f)
        } catch (e: Exception) { }
    }

    private fun updateProgress() {
        if (dragging) return
        if (controller != null) {
            val v = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            if (volume.progress != v) volume.progress = v
        }
        val c = controller ?: run { seek.progress = 0; elapsed.text = ""; remain.text = ""; return }
        val dur = duration()
        val st = c.playbackState
        if (dur <= 0L || st == null) { seek.progress = 0; elapsed.text = ""; remain.text = ""; return }
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            pos += ((android.os.SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        pos = pos.coerceIn(0L, dur)
        seek.progress = (pos * 1000 / dur).toInt()
        elapsed.text = fmt(pos)
        remain.text = "-" + fmt(dur - pos)
    }
}

// =====================================================================
//  Porta-retrato com as fotos escolhidas
// =====================================================================

/** Uma camada do porta-retrato: foto deitada preenche; foto em pé fica inteira com o fundo desfocado. */
private class PhotoLayer(context: Context) : FrameLayout(context) {
    val back = ImageView(context)
    val front = ImageView(context)
    init {
        back.scaleType = ImageView.ScaleType.CENTER_CROP
        back.setColorFilter(Color.argb(120, 0, 0, 0))
        addView(back, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(front, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
    fun set(bmp: Bitmap?, blur: Bitmap?, frameLandscape: Boolean) {
        val portrait = bmp != null && bmp.height > bmp.width
        val fit = portrait == frameLandscape
        front.scaleType = if (fit) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        front.setImageBitmap(bmp)
        back.setImageBitmap(if (fit) blur else null)
    }
}

class PhotoCard(context: Context) : FrameLayout(context) {
    private val prefs = Prefs(context)
    private val a = PhotoLayer(context)
    private val b = PhotoLayer(context)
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
        for (layer in listOf(a, b)) addView(layer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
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
        val frameLandscape = w >= h
        Thread {
            val bmp = Photos.decode(context, uri, w, h)
            val blur = bmp?.let { if ((it.height > it.width) == frameLandscape) Photos.blurred(it) else null }
            handler.post {
                val (show, hide) = if (showingA) b to a else a to b
                show.set(bmp, blur, frameLandscape)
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
