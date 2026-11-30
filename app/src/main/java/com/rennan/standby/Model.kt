package com.rennan.standby

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface

/** Configurações salvas no celular. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("standby", Context.MODE_PRIVATE)

    var style: Int
        get() = sp.getInt("style", 0)
        set(v) { sp.edit().putInt("style", v).apply() }
    var color: Int
        get() = sp.getInt("color", 0)
        set(v) { sp.edit().putInt("color", v).apply() }
    var customColor: Int
        get() = sp.getInt("customColor", Color.WHITE)
        set(v) { sp.edit().putInt("customColor", v).apply() }
    /** 20 a 100 (%) */
    var opacity: Int
        get() = sp.getInt("opacity", 100)
        set(v) { sp.edit().putInt("opacity", v).apply() }
    var showSeconds: Boolean
        get() = sp.getBoolean("showSeconds", false)
        set(v) { sp.edit().putBoolean("showSeconds", v).apply() }
    var showDate: Boolean
        get() = sp.getBoolean("showDate", true)
        set(v) { sp.edit().putBoolean("showDate", v).apply() }
    var overlap: Boolean
        get() = sp.getBoolean("overlap", true)
        set(v) { sp.edit().putBoolean("overlap", v).apply() }
    var nightRed: Boolean
        get() = sp.getBoolean("nightRed", false)
        set(v) { sp.edit().putBoolean("nightRed", v).apply() }
}

enum class Kind { SOLID, TRANSLUCENT, GLASS }

data class ClockStyle(
    val name: String,
    val font: String,
    val variation: String?,
    val kind: Kind,
    val stretchY: Float = 1f,
    val tracking: Float = 0f,
    val overlapCapable: Boolean = false,
    val roundStroke: Boolean = false,
    val twoTone: Boolean = true
)

object Styles {
    val all = listOf(
        ClockStyle("Arredondada", "roboto.ttf", "'wght' 900", Kind.SOLID,
            overlapCapable = true, roundStroke = true),
        ClockStyle("Fina", "inter_thin.otf", null, Kind.SOLID, tracking = 0.02f, twoTone = false),
        ClockStyle("Condensada", "anton.ttf", null, Kind.SOLID, tracking = 0.04f),
        ClockStyle("Clássica", "lora.ttf", "'wght' 700", Kind.SOLID, twoTone = false),
        ClockStyle("Geométrica", "montserrat.ttf", "'wght' 600", Kind.SOLID),
        ClockStyle("Pesada", "archivo_black.ttf", null, Kind.SOLID,
            overlapCapable = true, roundStroke = true),
        ClockStyle("Vidro", "inter_display_xb.otf", null, Kind.GLASS,
            stretchY = 1.9f, tracking = -0.04f, twoTone = false),
        ClockStyle("Translúcida", "poppins_medium.ttf", null, Kind.TRANSLUCENT,
            stretchY = 1.3f, tracking = -0.03f, twoTone = false)
    )

    fun get(i: Int): ClockStyle = all[i.coerceIn(0, all.size - 1)]
}

object Fonts {
    private val cache = HashMap<String, Typeface>()

    fun get(ctx: Context, st: ClockStyle): Typeface {
        val key = st.font + (st.variation ?: "")
        cache[key]?.let { return it }
        val tf: Typeface = try {
            val b = Typeface.Builder(ctx.assets, "fonts/" + st.font)
            if (st.variation != null) b.setFontVariationSettings(st.variation)
            b.build() ?: Typeface.DEFAULT_BOLD
        } catch (e: Exception) {
            Typeface.DEFAULT_BOLD
        }
        cache[key] = tf
        return tf
    }
}

object Palette {
    val COLORS = intArrayOf(
        0xFFA24FD0.toInt(), // roxo
        0xFFD8343A.toInt(), // vermelho
        0xFF2F86F0.toInt(), // azul
        0xFF2FC57C.toInt(), // verde
        0xFFF08A2F.toInt(), // laranja
        0xFFFFD36B.toInt(), // amarelo
        0xFF21C7A8.toInt(), // turquesa
        0xFFFF5FA2.toInt(), // rosa
        0xFFF4EEFA.toInt(), // branco
        0xFFD9B46A.toInt()  // dourado
    )
    val GRADIENT = COLORS.size       // 10
    val CUSTOM = COLORS.size + 1     // 11
    val COUNT = COLORS.size + 2
    val GRADIENT_COLORS = intArrayOf(0xFFFF5FA2.toInt(), 0xFF7F5CFF.toInt(), 0xFF2FC7FF.toInt())
    val NIGHT_RED = 0xFFD8343A.toInt()

    fun colorOf(p: Prefs): Int = when (p.color) {
        CUSTOM -> p.customColor
        GRADIENT -> GRADIENT_COLORS[1]
        else -> COLORS[p.color.coerceIn(0, COLORS.size - 1)]
    }

    fun darken(c: Int, f: Float): Int =
        Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())

    fun lighten(c: Int, f: Float): Int {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return Color.rgb((r + (255 - r) * f).toInt(), (g + (255 - g) * f).toInt(), (b + (255 - b) * f).toInt())
    }

    fun withAlpha(c: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    fun hueShift(c: Int, deg: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[0] = ((hsv[0] + deg) % 360f + 360f) % 360f
        if (hsv[1] < 0.25f) hsv[1] = 0.45f // branco/cinza: dá um pouco de cor ao fundo do vidro
        return Color.HSVToColor(hsv)
    }
}
