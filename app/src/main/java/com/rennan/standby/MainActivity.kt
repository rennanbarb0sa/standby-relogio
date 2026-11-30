package com.rennan.standby

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Tela de configurações: estilo, cor, transparência e opções. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var clockPreview: ClockView
    private lateinit var styleRow: LinearLayout
    private lateinit var colorRow: LinearLayout

    private val bg = Color.parseColor("#0E0E10")
    private val chip = Color.parseColor("#26262B")
    private val accent = Color.parseColor("#7F5CFF")
    private val muted = Color.parseColor("#9A9AA2")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(36))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        }
        setContentView(scroll)

        root.addView(text("StandBy", 30f, Color.WHITE))
        root.addView(text("Relógio grande para quando o celular estiver carregando.", 15f, muted))

        clockPreview = ClockView(this)
        clockPreview.preview = true
        val card = FrameLayout(this).apply {
            background = rounded(Color.BLACK, dp(22).toFloat())
            clipToOutline = true
            addView(clockPreview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)))
        }
        root.addView(card, lp(dp(18)))

        root.addView(section("Estilo"))
        styleRow = LinearLayout(this)
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(styleRow)
        })

        root.addView(section("Cor"))
        colorRow = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(colorRow)
        })

        root.addView(section("Cor personalizada"))
        val hsv = FloatArray(3)
        Color.colorToHSV(prefs.customColor, hsv)
        root.addView(slider(360, hsv[0].toInt()) { p ->
            prefs.customColor = Color.HSVToColor(floatArrayOf(p.toFloat(), 0.55f, 1f))
            prefs.color = Palette.CUSTOM
            buildColors()
            refresh()
        })

        root.addView(section("Intensidade (transparência)"))
        root.addView(slider(80, prefs.opacity - 20) { p ->
            prefs.opacity = p + 20
            refresh()
        })

        root.addView(section("Opções"))
        root.addView(toggle("Mostrar segundos", prefs.showSeconds) { prefs.showSeconds = it })
        root.addView(toggle("Mostrar data", prefs.showDate) { prefs.showDate = it })
        root.addView(toggle("Números sobrepostos (estilos 1 e 6)", prefs.overlap) { prefs.overlap = it })
        root.addView(toggle("Vermelho automático à noite (22h às 6h)", prefs.nightRed) { prefs.nightRed = it })

        root.addView(button("Abrir relógio agora", true) {
            startActivity(Intent(this, ClockActivity::class.java))
        }, lp(dp(22)))
        root.addView(button("Abrir sozinho ao carregar", false) {
            try {
                startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            }
        }, lp(dp(10)))
        root.addView(text(
            "Para abrir sozinho: toque em \"Abrir sozinho ao carregar\", escolha StandBy " +
                "em Protetor de tela e marque para mostrar durante o carregamento. " +
                "Deixe a rotação automática ligada e o celular deitado.",
            14f, muted
        ), lp(dp(12)))

        buildStyles()
        buildColors()
    }

    override fun onResume() {
        super.onResume()
        if (::styleRow.isInitialized) {
            buildStyles()
            buildColors()
            refresh()
        }
    }

    private fun refresh() {
        clockPreview.invalidate()
    }

    private fun buildStyles() {
        styleRow.removeAllViews()
        Styles.all.forEachIndexed { i, st ->
            val t = TextView(this)
            t.text = "${i + 1} · ${st.name}"
            t.setTextColor(Color.WHITE)
            t.textSize = 16f
            t.typeface = Fonts.get(this, st)
            t.setPadding(dp(16), dp(10), dp(16), dp(10))
            t.background = rounded(if (i == prefs.style) accent else chip, dp(22).toFloat())
            t.setOnClickListener {
                prefs.style = i
                buildStyles()
                refresh()
            }
            val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            p.marginEnd = dp(8)
            styleRow.addView(t, p)
        }
    }

    private fun buildColors() {
        colorRow.removeAllViews()
        for (i in 0 until Palette.COUNT) {
            val d = GradientDrawable()
            d.shape = GradientDrawable.OVAL
            when (i) {
                Palette.GRADIENT -> {
                    d.orientation = GradientDrawable.Orientation.TL_BR
                    d.colors = Palette.GRADIENT_COLORS
                }
                Palette.CUSTOM -> d.setColor(prefs.customColor)
                else -> d.setColor(Palette.COLORS[i])
            }
            if (i == prefs.color) d.setStroke(dp(3), Color.WHITE)
            val v = View(this)
            v.background = d
            v.setOnClickListener {
                prefs.color = i
                buildColors()
                refresh()
            }
            val p = LinearLayout.LayoutParams(dp(40), dp(40))
            p.marginEnd = dp(10)
            colorRow.addView(v, p)
        }
    }

    // ---------- pequenos ajudantes de layout ----------

    private fun lp(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.topMargin = top
        return p
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = radius
        return d
    }

    private fun text(s: String, size: Float, color: Int): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(color)
        return t
    }

    private fun section(s: String): TextView {
        val t = text(s, 17f, Color.WHITE)
        t.setPadding(0, dp(22), 0, dp(8))
        return t
    }

    private fun slider(max: Int, value: Int, onChange: (Int) -> Unit): SeekBar {
        val sb = SeekBar(this)
        sb.max = max
        sb.progress = value.coerceIn(0, max)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        return sb
    }

    private fun toggle(label: String, initial: Boolean, onChange: (Boolean) -> Unit): Switch {
        val s = Switch(this)
        s.text = label
        s.textSize = 16f
        s.setTextColor(Color.WHITE)
        s.isChecked = initial
        s.setPadding(0, dp(10), 0, dp(10))
        s.setOnCheckedChangeListener { _, checked ->
            onChange(checked)
            refresh()
        }
        return s
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val t = text(label, 17f, Color.WHITE)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(16), dp(15), dp(16), dp(15))
        t.background = rounded(if (primary) accent else chip, dp(16).toFloat())
        t.setOnClickListener { onClick() }
        return t
    }
}
