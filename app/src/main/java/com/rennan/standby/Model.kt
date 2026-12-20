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
    /** Abrir o relógio sozinho ao conectar o carregador */
    var autoOpen: Boolean
        get() = sp.getBoolean("autoOpen", false)
        set(v) { sp.edit().putBoolean("autoOpen", v).apply() }
    /** Mostrar o relógio por cima da tela bloqueada */
    var showLocked: Boolean
        get() = sp.getBoolean("showLocked", true)
        set(v) { sp.edit().putBoolean("showLocked", v).apply() }

    /** Mostrar o relógio ao apertar o botão lateral enquanto carrega */
    var showOnPower: Boolean
        get() = sp.getBoolean("showOnPower", true)
        set(v) { sp.edit().putBoolean("showOnPower", v).apply() }

    /** Reabrir a Mesa quando o celular é bloqueado no carregador */
    var returnOnLock: Boolean
        get() = sp.getBoolean("returnOnLock", true)
        set(v) { sp.edit().putBoolean("returnOnLock", v).apply() }
    var showNotifs: Boolean
        get() = sp.getBoolean("showNotifs", true)
        set(v) { sp.edit().putBoolean("showNotifs", v).apply() }
    var showTimer: Boolean
        get() = sp.getBoolean("showTimer", true)
        set(v) { sp.edit().putBoolean("showTimer", v).apply() }
    var alarmButtons: Boolean
        get() = sp.getBoolean("alarmButtons", true)
        set(v) { sp.edit().putBoolean("alarmButtons", v).apply() }
    var use12h: Boolean
        get() = sp.getBoolean("use12h", false)
        set(v) { sp.edit().putBoolean("use12h", v).apply() }
    var rainbowPalette: Int
        get() = sp.getInt("rainbowPalette", 0)
        set(v) { sp.edit().putInt("rainbowPalette", v).apply() }
    /** Agendas escondidas (ids separados por vírgula) */
    var hiddenCalendars: String
        get() = sp.getString("hiddenCalendars", "") ?: ""
        set(v) { sp.edit().putString("hiddenCalendars", v).apply() }
    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) { sp.edit().putBoolean("setupDone", v).apply() }

    // ---- notificações na Mesa ----
    /** Modo geral: 0 = só ícone, 1 = nome, 2 = completo */
    var notifMode: Int
        get() = sp.getInt("notifMode", 2)
        set(v) { sp.edit().putInt("notifMode", v).apply() }
    var notifQuietNight: Boolean
        get() = sp.getBoolean("notifQuietNight", true)
        set(v) { sp.edit().putBoolean("notifQuietNight", v).apply() }
    var notifGroup: Boolean
        get() = sp.getBoolean("notifGroup", true)
        set(v) { sp.edit().putBoolean("notifGroup", v).apply() }
    /** Modo por app: "pacote=modo;..." (-1 = não mostra) */
    var notifApps: String
        get() = sp.getString("notifApps", "com.whatsapp=0;com.whatsapp.w4b=0") ?: ""
        set(v) { sp.edit().putString("notifApps", v).apply() }
    /** Apps que já mandaram notificação (para listar nos ajustes) */
    var notifSeen: String
        get() = sp.getString("notifSeen", "") ?: ""
        set(v) { sp.edit().putString("notifSeen", v).apply() }

    fun appNotifMode(pkg: String): Int {
        for (part in notifApps.split(";")) {
            val kv = part.split("=")
            if (kv.size == 2 && kv[0] == pkg) return kv[1].toIntOrNull() ?: notifMode
        }
        return notifMode
    }

    fun setAppNotifMode(pkg: String, mode: Int?) {
        val m = LinkedHashMap<String, String>()
        for (part in notifApps.split(";")) {
            val kv = part.split("=")
            if (kv.size == 2) m[kv[0]] = kv[1]
        }
        if (mode == null) m.remove(pkg) else m[pkg] = mode.toString()
        notifApps = m.entries.joinToString(";") { it.key + "=" + it.value }
    }

    // ---- chamadas ----
    var showCalls: Boolean
        get() = sp.getBoolean("showCalls", true)
        set(v) { sp.edit().putBoolean("showCalls", v).apply() }

    // ---- widgets na Mesa ----
    /** Ids dos widgets escolhidos, separados por vírgula */
    var widgetIds: String
        get() = sp.getString("widgetIds", "") ?: ""
        set(v) { sp.edit().putString("widgetIds", v).apply() }

    // ---- Aura ----
    var pageAura: Boolean
        get() = sp.getBoolean("pageAura", false)
        set(v) { sp.edit().putBoolean("pageAura", v).apply() }
    /** Chave da Gemini: guardada criptografada (Android Keystore) */
    var auraKey: String
        get() {
            val raw = sp.getString("auraKey", "") ?: ""
            if (raw.isNotEmpty() && !raw.startsWith("v1:")) {
                // migra a chave antiga (sem criptografia)
                try { sp.edit().putString("auraKey", Secure.encrypt(raw)).apply() } catch (e: Exception) { }
                return raw
            }
            return Secure.decrypt(raw)
        }
        set(v) { sp.edit().putString("auraKey", try { Secure.encrypt(v) } catch (e: Exception) { v }).apply() }
    var lastNewsVersion: Long
        get() = sp.getLong("lastNewsVersion", 0L)
        set(v) { sp.edit().putLong("lastNewsVersion", v).apply() }
    var autoBackup: Boolean
        get() = sp.getBoolean("autoBackup", false)
        set(v) { sp.edit().putBoolean("autoBackup", v).apply() }
    var backupFolder: String
        get() = sp.getString("backupFolder", "") ?: ""
        set(v) { sp.edit().putString("backupFolder", v).apply() }
    var lastBackup: Long
        get() = sp.getLong("lastBackup", 0L)
        set(v) { sp.edit().putLong("lastBackup", v).apply() }
    var auraModel: String
        get() = sp.getString("auraModel", "gemini-2.5-flash-native-audio-latest") ?: ""
        set(v) { sp.edit().putString("auraModel", v).apply() }
    var auraVoice: String
        get() = sp.getString("auraVoice", "Kore") ?: "Kore"
        set(v) { sp.edit().putString("auraVoice", v).apply() }
    // ---- Modo Carro ----
    var carMode: Boolean
        get() = sp.getBoolean("carMode", false)
        set(v) { sp.edit().putBoolean("carMode", v).apply() }
    var carBtAddress: String
        get() = sp.getString("carBtAddress", "") ?: ""
        set(v) { sp.edit().putString("carBtAddress", v).apply() }
    var carBtName: String
        get() = sp.getString("carBtName", "") ?: ""
        set(v) { sp.edit().putString("carBtName", v).apply() }
    var carWake: Boolean
        get() = sp.getBoolean("carWake", true)
        set(v) { sp.edit().putBoolean("carWake", v).apply() }
    var carBubble: Boolean
        get() = sp.getBoolean("carBubble", true)
        set(v) { sp.edit().putBoolean("carBubble", v).apply() }
    var carNoMesa: Boolean
        get() = sp.getBoolean("carNoMesa", true)
        set(v) { sp.edit().putBoolean("carNoMesa", v).apply() }
    var carNav: String
        get() = sp.getString("carNav", "waze") ?: "waze"
        set(v) { sp.edit().putString("carNav", v).apply() }
    var carShort: Boolean
        get() = sp.getBoolean("carShort", true)
        set(v) { sp.edit().putBoolean("carShort", v).apply() }
    var pauseHeadsUp: Boolean
        get() = sp.getBoolean("pauseHeadsUp", true)
        set(v) { sp.edit().putBoolean("pauseHeadsUp", v).apply() }
    var wakeWord: Boolean
        get() = sp.getBoolean("wakeWord", false)
        set(v) { sp.edit().putBoolean("wakeWord", v).apply() }
    var wakeDayOnly: Boolean
        get() = sp.getBoolean("wakeDayOnly", false)
        set(v) { sp.edit().putBoolean("wakeDayOnly", v).apply() }
    var wakeWords: String
        get() = sp.getString("wakeWords", "aura") ?: "aura"
        set(v) { sp.edit().putString("wakeWords", v).apply() }
    var auraImage: String
        get() = sp.getString("auraImage", "") ?: ""
        set(v) { sp.edit().putString("auraImage", v).apply() }

    // ---- relógio ----
    var animate: Boolean
        get() = sp.getBoolean("animate", true)
        set(v) { sp.edit().putBoolean("animate", v).apply() }
    var showAlarm: Boolean
        get() = sp.getBoolean("showAlarm", true)
        set(v) { sp.edit().putBoolean("showAlarm", v).apply() }
    /** 0 = desligado, 1 = por horário (22h às 6h), 2 = pelo sensor de luz */
    var nightMode: Int
        get() = sp.getInt("nightMode", if (sp.getBoolean("nightRed", false)) 1 else 0)
        set(v) { sp.edit().putInt("nightMode", v).apply() }
    var glassPhoto: String
        get() = sp.getString("glassPhoto", "") ?: ""
        set(v) { sp.edit().putString("glassPhoto", v).apply() }
    /** Temas salvos: "estilo,cor,corPersonalizada,intensidade" separados por ";" */
    var themes: String
        get() = sp.getString("themes", "") ?: ""
        set(v) { sp.edit().putString("themes", v).apply() }

    // ---- telas extras ----
    var pageWeather: Boolean
        get() = sp.getBoolean("pageWeather", false)
        set(v) { sp.edit().putBoolean("pageWeather", v).apply() }
    var pageAgenda: Boolean
        get() = sp.getBoolean("pageAgenda", false)
        set(v) { sp.edit().putBoolean("pageAgenda", v).apply() }
    var pageMusic: Boolean
        get() = sp.getBoolean("pageMusic", false)
        set(v) { sp.edit().putBoolean("pageMusic", v).apply() }
    var pagePhotos: Boolean
        get() = sp.getBoolean("pagePhotos", false)
        set(v) { sp.edit().putBoolean("pagePhotos", v).apply() }
    var pageBattery: Boolean
        get() = sp.getBoolean("pageBattery", true)
        set(v) { sp.edit().putBoolean("pageBattery", v).apply() }
    /** Fotos do porta-retrato (uma por linha) */
    var photos: String
        get() = sp.getString("photos", "") ?: ""
        set(v) { sp.edit().putString("photos", v).apply() }
    var weatherCache: String
        get() = sp.getString("weatherCache", "") ?: ""
        set(v) { sp.edit().putString("weatherCache", v).apply() }
    var weatherTime: Long
        get() = sp.getLong("weatherTime", 0L)
        set(v) { sp.edit().putLong("weatherTime", v).apply() }

    // ---- regras para abrir sozinho ----
    var ruleLandscape: Boolean
        get() = sp.getBoolean("ruleLandscape", false)
        set(v) { sp.edit().putBoolean("ruleLandscape", v).apply() }
    var ruleNight: Boolean
        get() = sp.getBoolean("ruleNight", false)
        set(v) { sp.edit().putBoolean("ruleNight", v).apply() }
    var ruleWireless: Boolean
        get() = sp.getBoolean("ruleWireless", false)
        set(v) { sp.edit().putBoolean("ruleWireless", v).apply() }
    var ruleNotInUse: Boolean
        get() = sp.getBoolean("ruleNotInUse", false)
        set(v) { sp.edit().putBoolean("ruleNotInUse", v).apply() }
}


enum class Kind { SOLID, TRANSLUCENT, GLASS, ANALOG, FLIP, RAINBOW }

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
            stretchY = 1.3f, tracking = -0.03f, twoTone = false),
        ClockStyle("Ponteiros", "inter_display_xb.otf", null, Kind.ANALOG, twoTone = false),
        ClockStyle("Flip", "archivo_black.ttf", null, Kind.FLIP, twoTone = false),
        ClockStyle("Arco-íris", "roboto.ttf", "'wght' 900", Kind.RAINBOW,
            tracking = -0.12f, overlapCapable = true, roundStroke = true, twoTone = false)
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

    /** Paletas do estilo Arco-íris: 4 números + dois pontos */
    val RAINBOW_NAMES = listOf("Pôr do sol", "Oceano", "Neon", "Pastel")
    val RAINBOWS = listOf(
        intArrayOf(0xFFE0464F.toInt(), 0xFFE8803A.toInt(), 0xFFD8C45A.toInt(), 0xFFB9D4A0.toInt(), 0xFFF2C94C.toInt()),
        intArrayOf(0xFF1F6FD6.toInt(), 0xFF21A5C7.toInt(), 0xFF21C7A8.toInt(), 0xFF7FE0D0.toInt(), 0xFF9FD0FF.toInt()),
        intArrayOf(0xFFFF2E9A.toInt(), 0xFFA43BFF.toInt(), 0xFF2FC7FF.toInt(), 0xFF39FF88.toInt(), 0xFFFFFFFF.toInt()),
        intArrayOf(0xFFF7B2C4.toInt(), 0xFFC9B6F2.toInt(), 0xFFA8D8F0.toInt(), 0xFFBFE8C4.toInt(), 0xFFFFF3B0.toInt())
    )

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

/** Estado do sensor de luz, compartilhado entre o relógio e a tela cheia. */
object LightState {
    @Volatile var dark = false
}

/** Diz se o modo noturno deve estar ativo agora. */
fun isNightNow(p: Prefs): Boolean {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when (p.nightMode) {
        1 -> h >= 22 || h < 6
        2 -> LightState.dark
        else -> false
    }
}
