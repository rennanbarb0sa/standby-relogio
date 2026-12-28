package com.rennan.standby

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Guarda e mostra widgets de qualquer app (Samsung, Google, Spotify...) na Mesa. */
object MesaWidgets {
    const val HOST_ID = 4242

    fun host(ctx: Context) = AppWidgetHost(ctx.applicationContext, HOST_ID)

    fun ids(p: Prefs): List<Int> = p.widgetIds.split(",").mapNotNull { it.trim().toIntOrNull() }

    fun add(p: Prefs, id: Int) {
        val list = ids(p).toMutableList()
        if (id !in list) list.add(id)
        p.widgetIds = list.joinToString(",")
    }

    fun remove(ctx: Context, p: Prefs, id: Int) {
        p.widgetIds = ids(p).filter { it != id }.joinToString(",")
        try { host(ctx).deleteAppWidgetId(id) } catch (e: Exception) { Registro.w("MesaWidgets:32", e) }
    }

    fun info(ctx: Context, id: Int): AppWidgetProviderInfo? =
        try { AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) } catch (e: Exception) { null }

    fun label(ctx: Context, info: AppWidgetProviderInfo?): String {
        if (info == null) return "Widget removido"
        val app = try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
        } catch (e: Exception) { info.provider.packageName }
        val name = try { info.loadLabel(ctx.packageManager) } catch (e: Exception) { "" }
        return if (name.isNullOrBlank() || name == app) app else "$app · $name"
    }
}

/**
 * Pilha de widgets ao lado do relógio: mostra um por vez.
 * Os botões ⌃ ⌄ na borda trocam de widget.
 */
class WidgetStack(context: Context) : FrameLayout(context) {
    private val prefs = Prefs(context)
    private val host = MesaWidgets.host(context)
    private val views = mutableListOf<View>()
    private var index = 0
    private val dots = LinearLayout(context)

    init {
        background = GradientDrawable().apply { setColor(Color.rgb(28, 28, 31)); cornerRadius = dp(context, 26).toFloat() }
        clipToOutline = true
        val mgr = AppWidgetManager.getInstance(context)
        for (id in MesaWidgets.ids(prefs)) {
            val info = mgr.getAppWidgetInfo(id) ?: continue
            try {
                val v = host.createView(context.applicationContext, id, info)
                v.setAppWidget(id, info)
                views.add(v)
                addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                    setMargins(dp(context, 8), dp(context, 8), dp(context, 28), dp(context, 8))
                })
            } catch (e: Exception) { Registro.w("MesaWidgets:73", e) }
        }
        if (views.isEmpty()) {
            addView(TextView(context).apply {
                text = "Escolha widgets nos ajustes da Mesa"
                setTextColor(Color.GRAY)
                textSize = 15f
                gravity = Gravity.CENTER
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        if (views.size > 1) {
            dots.orientation = LinearLayout.VERTICAL
            dots.gravity = Gravity.CENTER
            val up = arrow("⌃") { show(index - 1) }
            val down = arrow("⌄") { show(index + 1) }
            dots.addView(up)
            dots.addView(down)
            addView(dots, LayoutParams(dp(context, 26), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        }
        show(0)
    }

    private fun arrow(t: String, onClick: () -> Unit) = TextView(context).apply {
        text = t
        textSize = 20f
        setTextColor(Color.argb(200, 255, 255, 255))
        gravity = Gravity.CENTER
        setPadding(0, dp(context, 10), 0, dp(context, 10))
        setOnClickListener { onClick() }
    }

    private fun show(i: Int) {
        if (views.isEmpty()) return
        index = (i + views.size) % views.size
        views.forEachIndexed { j, v ->
            if (j == index) {
                v.visibility = View.VISIBLE
                v.alpha = 0f
                v.animate().alpha(1f).setDuration(220).start()
            } else v.visibility = View.GONE
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { host.startListening() } catch (e: Exception) { Registro.w("MesaWidgets:118", e) }
    }

    override fun onDetachedFromWindow() {
        try { host.stopListening() } catch (e: Exception) { Registro.w("MesaWidgets:122", e) }
        super.onDetachedFromWindow()
    }
}
