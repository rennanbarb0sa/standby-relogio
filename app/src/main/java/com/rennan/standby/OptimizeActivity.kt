package com.rennan.standby

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

// =====================================================================
//  Shizuku: dá ao Tempus a mesma permissão do ADB, sem root
// =====================================================================

object Shz {
    const val REQ = 77
    const val PKG = "moe.shizuku.privileged.api"

    fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(PKG, 0); true
    } catch (e: Exception) { false }

    fun running(): Boolean = try { Shizuku.pingBinder() } catch (e: Throwable) { false }

    fun granted(): Boolean = running() && try {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) { false }

    fun request() {
        try { Shizuku.requestPermission(REQ) } catch (e: Throwable) { Registro.w("OptimizeActivity:49", e) }
    }

    /** Roda um comando mandando um arquivo pela entrada (usado para instalar a atualização). */
    fun execWithInput(cmd: String, input: java.io.File): Pair<Int, String> {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            p.outputStream.use { os -> input.inputStream().use { it.copyTo(os) } }
            val out = p.inputStream.bufferedReader().readText()
            val err = p.errorStream.bufferedReader().readText()
            val code = p.waitFor()
            code to (out + err).trim()
        } catch (e: Throwable) {
            -1 to (e.message ?: e.toString())
        }
    }

    /** Roda um comando e entrega cada linha da saída assim que ela sai (para mostrar o progresso). */
    fun stream(cmd: String, onLine: (String) -> Unit): Int {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            p.inputStream.bufferedReader().forEachLine { onLine(it) }
            p.waitFor()
        } catch (e: Throwable) { -1 }
    }

    /** Roda um comando com a permissão do ADB. Retorna (código de saída, texto). */
    fun exec(cmd: String): Pair<Int, String> {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val out = p.inputStream.bufferedReader().readText()
            val err = p.errorStream.bufferedReader().readText()
            val code = p.waitFor()
            code to (out + err).trim()
        } catch (e: Throwable) {
            -1 to (e.message ?: e.toString())
        }
    }
}

// =====================================================================
//  Etiquetas de segurança (lista conservadora: o resto fica travado)
// =====================================================================

enum class Level { SAFE, CAUTION, LOCKED }

class Rule(val level: Level, val note: String)

object AppRules {
    val map: Map<String, Rule> = mapOf(
        // Seguros: só param de funcionar eles mesmos
        "com.samsung.android.bixby.agent" to Rule(Level.SAFE, "Assistente de voz Bixby"),
        "com.samsung.android.app.spage" to Rule(Level.SAFE, "Tela de notícias à esquerda (Samsung Free)"),
        "com.samsung.android.tvplus" to Rule(Level.SAFE, "Canais de TV da Samsung"),
        "com.samsung.android.app.tips" to Rule(Level.SAFE, "Dicas da Samsung"),
        "com.samsung.android.arzone" to Rule(Level.SAFE, "Efeitos de realidade aumentada"),
        "com.samsung.android.kidsinstaller" to Rule(Level.SAFE, "Samsung Kids"),
        "com.samsung.android.voc" to Rule(Level.SAFE, "Samsung Members (suporte)"),
        "com.samsung.android.game.gamehome" to Rule(Level.SAFE, "Game Launcher"),
        "com.facebook.appmanager" to Rule(Level.SAFE, "Serviço pré-instalado do Facebook"),
        "com.facebook.services" to Rule(Level.SAFE, "Serviço pré-instalado do Facebook"),
        "com.facebook.system" to Rule(Level.SAFE, "Serviço pré-instalado do Facebook"),
        "com.microsoft.skydrive" to Rule(Level.SAFE, "OneDrive"),
        "com.linkedin.android" to Rule(Level.SAFE, "LinkedIn pré-instalado"),
        "com.netflix.partner.activation" to Rule(Level.SAFE, "Ativação do Netflix pré-instalado"),
        "com.google.android.videos" to Rule(Level.SAFE, "Google TV (filmes)"),
        "com.google.android.apps.tachyon" to Rule(Level.SAFE, "Google Meet pré-instalado"),
        // Cuidado: desativar tira alguma função
        "com.sec.android.app.sbrowser" to Rule(Level.CAUTION, "Navegador Samsung: use outro navegador antes"),
        "com.samsung.android.aremoji" to Rule(Level.CAUTION, "Some o AR Emoji da câmera"),
        "com.samsung.android.scloud" to Rule(Level.CAUTION, "Para o backup na nuvem da Samsung"),
        "com.samsung.android.spay" to Rule(Level.CAUTION, "Para o Samsung Wallet (pagamentos)"),
        "com.sec.android.app.samsungapps" to Rule(Level.CAUTION, "Para de atualizar apps da Samsung (Galaxy Store)"),
        "com.samsung.android.app.routines" to Rule(Level.CAUTION, "Para os Modos e Rotinas"),
        "com.samsung.android.forest" to Rule(Level.CAUTION, "Para o Bem-estar digital"),
        "com.samsung.android.app.notes" to Rule(Level.CAUTION, "Some o Samsung Notes (e as notas da S Pen)"),
        "com.samsung.android.shealth" to Rule(Level.CAUTION, "Para o Samsung Health"),
        "com.samsung.android.app.watchmanager" to Rule(Level.CAUTION, "Necessário para o Galaxy Watch"),
        "com.google.android.apps.youtube.music" to Rule(Level.CAUTION, "YouTube Music"),
        "com.google.android.apps.photos" to Rule(Level.CAUTION, "Google Fotos (backup de fotos)")
    )

    fun ruleFor(ai: ApplicationInfo): Rule {
        map[ai.packageName]?.let { return it }
        return Rule(Level.LOCKED, "Não mexer: parte do sistema")
    }

    private val carriers = listOf("com.claro", "br.com.claro", "com.tim", "br.com.timbrasil", "br.com.vivo", "com.vivo.", "com.oi.", "br.com.oi")

    fun isCarrier(pkg: String) = carriers.any { pkg.startsWith(it) }
}

// =====================================================================
//  Tela do módulo Otimizar
// =====================================================================

class OptimizeActivity : Activity() {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var statusBox: FrameLayout
    private lateinit var summary: TextView
    private lateinit var chipRow: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var animRow: LinearLayout
    private lateinit var search: android.widget.EditText
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView
    private var items: List<Item> = emptyList()
    private var undoAction: (() -> Unit)? = null
    private val hideUndo = Runnable { undoBar.visibility = View.GONE }
    private val handler = Handler(Looper.getMainLooper())
    private var filter = 0
    /** Evita que mudar uma chave pelo código dispare a ação de novo. */
    private var muting = false

    private fun revert(v: android.widget.CompoundButton, value: Boolean) {
        muting = true
        v.isChecked = value
        muting = false
    }
    private val filters = listOf("Recomendados", "Samsung", "Google", "Operadora", "Todos")

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        handler.post { refreshAll() }
    }
    private val binderListener = Shizuku.OnBinderReceivedListener { handler.post { refreshAll() } }
    private val deadListener = Shizuku.OnBinderDeadListener { handler.post { refreshAll() } }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("otimizar", Context.MODE_PRIVATE)
        window.statusBarColor = Color.rgb(8, 8, 12)

        val root = FrameLayout(this)
        root.addView(GlassBackground(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(30), dp(18), dp(40))
        }
        root.addView(ScrollView(this).apply { addView(col) })
        undoBar = LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply { setColor(Color.rgb(42, 42, 48)); cornerRadius = dp(14).toFloat() }
        }
        undoText = text("", 14f, Color.WHITE)
        undoBar.addView(undoText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        undoBar.addView(text("DESFAZER", 14f, Color.rgb(201, 167, 255), true).apply {
            setPadding(dp(12), dp(4), 0, dp(4))
            setOnClickListener {
                undoBar.visibility = View.GONE
                undoAction?.invoke()
                undoAction = null
            }
        })
        root.addView(undoBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(14), 0, dp(14), dp(20))
        })
        setContentView(root)

        col.addView(text("Otimizar", 28f, Color.WHITE, true))
        col.addView(text("Desative o que você não usa. Reative quando quiser.", 14f, Color.rgb(187, 187, 187)))

        statusBox = FrameLayout(this)
        col.addView(statusBox, lp(dp(14)))

        val sumBox = glassBox()
        summary = text("", 15f, Color.WHITE)
        sumBox.addView(summary)
        val light = Switch(this).apply {
            text = "Modo leve: desativar todos os \"Seguros\" de uma vez"
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = prefs.getBoolean("light", false)
            setPadding(0, dp(10), 0, 0)
        }
        light.setOnCheckedChangeListener { v, on ->
            if (muting) return@setOnCheckedChangeListener
            if (!Shz.granted()) { revert(v, !on); needShizuku(); return@setOnCheckedChangeListener }
            prefs.edit().putBoolean("light", on).apply()
            applyLightMode(on)
        }
        sumBox.addView(light)
        val reactivate = button("Reativar tudo que o Tempus desativou", Color.rgb(60, 60, 68))
        reactivate.setOnClickListener {
            if (!Shz.granted()) { needShizuku(); return@setOnClickListener }
            reactivateAll()
            revert(light, false)
        }
        sumBox.addView(reactivate, lp(dp(12)))
        col.addView(sumBox, lp(dp(10)))

        col.addView(text("Velocidade das animações", 17f, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(6)) })
        col.addView(text("Mais rápido deixa o celular com sensação de mais ágil.", 13f, Color.rgb(160, 160, 160)))
        animRow = LinearLayout(this)
        col.addView(hscroll(animRow), lp(dp(6)))

        col.addView(text("Apps do sistema", 17f, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(6)) })
        col.addView(text("● Seguro   ● Cuidado (explica o que para)   🔒 Não mexer", 13f, Color.rgb(160, 160, 160)))
        search = android.widget.EditText(this).apply {
            hint = "🔍 Buscar app…"
            setHintTextColor(Color.rgb(150, 150, 150))
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(20, 255, 255, 255)); cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(42, 255, 255, 255))
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { render() }
            })
        }
        col.addView(search, lp(dp(8)))
        chipRow = LinearLayout(this)
        col.addView(hscroll(chipRow), lp(dp(8)))
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(20, 255, 255, 255)); cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.argb(42, 255, 255, 255))
            }
        }
        col.addView(list, lp(dp(8)))
        col.addView(text("Desativar não apaga o app nem os dados. Se algo parar de funcionar, use \"Reativar tudo\".", 12.5f, Color.rgb(140, 140, 140)).apply { setPadding(0, dp(12), 0, 0) })

        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(deadListener)
        } catch (e: Throwable) { Registro.w("OptimizeActivity:297", e) }
        buildChips()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(deadListener)
        } catch (e: Throwable) { Registro.w("OptimizeActivity:306", e) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    private fun refreshAll() {
        buildStatus()
        buildAnim()
        loadList()
    }

    // ---------- estado do Shizuku ----------

    private fun buildStatus() {
        statusBox.removeAllViews()
        val box = glassBox()
        when {
            Shz.granted() -> {
                box.addView(text("✅ Shizuku ativo: tudo pronto", 15f, Color.rgb(95, 224, 160), true))
            }
            !Shz.installed(this) -> {
                box.addView(text("1. Instale o Shizuku", 16f, Color.WHITE, true))
                box.addView(text("É gratuito e dá ao Tempus a permissão do ADB, sem root.", 13f, Color.rgb(187, 187, 187)))
                box.addView(button("Abrir na Play Store", Color.rgb(127, 92, 255)).apply {
                    setOnClickListener { open(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Shz.PKG}"))) }
                }, lp(dp(10)))
            }
            !Shz.running() -> {
                box.addView(text("2. Inicie o Shizuku", 16f, Color.WHITE, true))
                box.addView(text(
                    "• Opções do desenvolvedor → ligue a Depuração sem fio\n" +
                        "• No Shizuku: Pareamento → digite o código (só na 1ª vez)\n" +
                        "• No Shizuku: toque em Iniciar\n" +
                        "Depois de reiniciar o celular, é só tocar em Iniciar de novo.", 13f, Color.rgb(200, 200, 200)))
                box.addView(button("Abrir o Shizuku", Color.rgb(127, 92, 255)).apply {
                    setOnClickListener { packageManager.getLaunchIntentForPackage(Shz.PKG)?.let { open(it) } }
                }, lp(dp(10)))
                box.addView(button("Abrir Opções do desenvolvedor", Color.rgb(60, 60, 68)).apply {
                    setOnClickListener { open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                }, lp(dp(8)))
            }
            else -> {
                box.addView(text("3. Permita o Tempus no Shizuku", 16f, Color.WHITE, true))
                box.addView(button("Permitir", Color.rgb(127, 92, 255)).apply {
                    setOnClickListener { Shz.request() }
                }, lp(dp(10)))
            }
        }
        statusBox.addView(box)
    }

    private fun needShizuku() {
        Toast.makeText(this, "Ative o Shizuku primeiro (veja os passos no topo)", Toast.LENGTH_LONG).show()
    }

    // ---------- animações ----------

    private fun buildAnim() {
        animRow.removeAllViews()
        val cur = try { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) } catch (e: Exception) { 1f }
        listOf("Desligadas" to 0f, "Muito rápidas (0,5x)" to 0.5f, "Normal (1x)" to 1f).forEach { (name, v) ->
            animRow.addView(chip(name, cur == v) {
                if (!Shz.granted()) { needShizuku(); return@chip }
                Thread {
                    Shz.exec("settings put global window_animation_scale $v; settings put global transition_animation_scale $v; settings put global animator_duration_scale $v")
                    handler.post { buildAnim() }
                }.start()
            })
        }
    }

    // ---------- lista de apps ----------

    private fun buildChips() {
        chipRow.removeAllViews()
        filters.forEachIndexed { i, f ->
            chipRow.addView(chip(f, i == filter) { filter = i; buildChips(); loadList() })
        }
    }

    private class Item(val ai: ApplicationInfo, val label: String, val rule: Rule, val icon: Drawable?)

    @Suppress("DEPRECATION")
    private fun loadList() {
        list.removeAllViews()
        list.addView(text("Carregando…", 14f, Color.GRAY).apply { setPadding(dp(14), dp(14), dp(14), dp(14)) })
        val f = filter
        Thread {
            val pm = packageManager
            val all = pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            val items = all.asSequence()
                .filter { it.packageName != packageName }
                .filter { ai ->
                    val sys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val pkg = ai.packageName
                    when (f) {
                        0 -> AppRules.map.containsKey(pkg) || (sys && AppRules.isCarrier(pkg))
                        1 -> sys && (pkg.contains("samsung") || pkg.startsWith("com.sec."))
                        2 -> sys && pkg.startsWith("com.google.")
                        3 -> AppRules.isCarrier(pkg)
                        else -> sys
                    }
                }
                .map { ai ->
                    val rule = if (AppRules.isCarrier(ai.packageName) && !AppRules.map.containsKey(ai.packageName))
                        Rule(Level.CAUTION, "App da operadora")
                    else AppRules.ruleFor(ai)
                    Item(ai, pm.getApplicationLabel(ai).toString(), rule, null)
                }
                .sortedWith(compareBy<Item>({ it.rule.level.ordinal }, { it.label.lowercase() }))
                .take(250)
                .map { Item(it.ai, it.label, it.rule, try { pm.getApplicationIcon(it.ai) } catch (e: Exception) { null }) }
                .toList()
            handler.post {
                if (f != filter) return@post
                this.items = items
                render()
                updateSummary()
            }
        }.start()
    }

    /** Mostra a lista aplicando a busca. */
    private fun render() {
        list.removeAllViews()
        val q = search.text?.toString()?.trim()?.lowercase() ?: ""
        val shown = if (q.isEmpty()) items else items.filter {
            it.label.lowercase().contains(q) || it.ai.packageName.lowercase().contains(q)
        }
        if (shown.isEmpty()) {
            list.addView(text(if (q.isEmpty()) "Nenhum app nesta categoria" else "Nenhum app encontrado", 14f, Color.GRAY).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14))
            })
        }
        shown.forEach { list.addView(row(it)) }
    }

    private fun showUndo(msg: String, action: () -> Unit) {
        undoText.text = msg
        undoAction = action
        undoBar.visibility = View.VISIBLE
        handler.removeCallbacks(hideUndo)
        handler.postDelayed(hideUndo, 6000L)
    }

    private fun row(it: Item): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val iv = ImageView(this)
        iv.setImageDrawable(it.icon)
        r.addView(iv, LinearLayout.LayoutParams(dp(34), dp(34)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, dp(8), 0) }
        t.addView(text(it.label, 14.5f, Color.WHITE))
        val (color, prefix) = when (it.rule.level) {
            Level.SAFE -> Color.rgb(95, 224, 160) to "● Seguro"
            Level.CAUTION -> Color.rgb(255, 195, 92) to "● Cuidado"
            Level.LOCKED -> Color.rgb(255, 122, 112) to "● Não mexer"
        }
        val state = if (it.ai.enabled) "ligado" else "desativado"
        t.addView(text("$prefix · ${it.rule.note} · $state", 11.5f, color))
        r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (it.rule.level == Level.LOCKED) {
            r.addView(text("🔒", 16f, Color.WHITE))
        } else {
            val sw = Switch(this)
            sw.isChecked = it.ai.enabled
            sw.setOnCheckedChangeListener { v, on ->
                if (muting) return@setOnCheckedChangeListener
                if (!Shz.granted()) { revert(v, !on); needShizuku(); return@setOnCheckedChangeListener }
                val pkg = it.ai.packageName
                val name = it.label
                setEnabled(pkg, on) { ok ->
                    if (!ok) revert(v, !on)
                    else showUndo("$name ${if (on) "reativado" else "desativado"}") {
                        setEnabled(pkg, !on) { ok2 -> if (ok2) revert(v, !on) }
                    }
                }
            }
            r.addView(sw)
        }
        return r
    }

    // ---------- ações ----------

    private fun disabledByUs(): MutableSet<String> = prefs.getStringSet("disabled", emptySet())!!.toMutableSet()

    private fun setEnabled(pkg: String, enable: Boolean, done: (Boolean) -> Unit) {
        Thread {
            val (code, out) = if (enable) Shz.exec("pm enable $pkg") else Shz.exec("pm disable-user --user 0 $pkg")
            val ok = code == 0
            if (ok) {
                val s = disabledByUs()
                if (enable) s.remove(pkg) else s.add(pkg)
                prefs.edit().putStringSet("disabled", s).apply()
            }
            handler.post {
                if (!ok) Toast.makeText(this, "Não foi possível: $out", Toast.LENGTH_LONG).show()
                done(ok)
                updateSummary()
            }
        }.start()
    }

    private fun applyLightMode(on: Boolean) {
        Thread {
            val safe = AppRules.map.filter { it.value.level == Level.SAFE }.keys
            val installed = safe.filter { pkg ->
                try { packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS); true } catch (e: Exception) { false }
            }
            val s = disabledByUs()
            for (pkg in installed) {
                val (code, _) = if (on) Shz.exec("pm disable-user --user 0 $pkg") else Shz.exec("pm enable $pkg")
                if (code == 0) { if (on) s.add(pkg) else s.remove(pkg) }
            }
            prefs.edit().putStringSet("disabled", s).apply()
            handler.post {
                Toast.makeText(this, if (on) "Modo leve ativado" else "Modo leve desativado", Toast.LENGTH_SHORT).show()
                loadList()
            }
        }.start()
    }

    private fun reactivateAll() {
        Thread {
            val s = disabledByUs()
            for (pkg in s.toList()) {
                val (code, _) = Shz.exec("pm enable $pkg")
                if (code == 0) s.remove(pkg)
            }
            prefs.edit().putStringSet("disabled", s).putBoolean("light", false).apply()
            handler.post {
                Toast.makeText(this, "Tudo reativado", Toast.LENGTH_SHORT).show()
                loadList()
            }
        }.start()
    }

    private fun updateSummary() {
        val n = disabledByUs().size
        summary.text = if (n == 0) "Nenhum app desativado pelo Tempus" else "$n app(s) desativado(s) pelo Tempus · tudo pode ser reativado"
    }

    // ---------- ajudantes ----------

    private fun open(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível abrir", Toast.LENGTH_SHORT).show()
        }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        val t = text(label, 14f, Color.WHITE)
        t.setPadding(dp(14), dp(9), dp(14), dp(9))
        t.background = GradientDrawable().apply {
            setColor(if (selected) Color.rgb(127, 92, 255) else Color.argb(30, 255, 255, 255))
            cornerRadius = dp(18).toFloat()
        }
        t.setOnClickListener { onClick() }
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.marginEnd = dp(8)
        t.layoutParams = p
        return t
    }

    private fun hscroll(v: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(v)
    }

    private fun glassBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.argb(20, 255, 255, 255))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.argb(42, 255, 255, 255))
        }
    }

    private fun button(label: String, color: Int): TextView {
        val t = text(label, 15f, Color.WHITE, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(12), dp(12), dp(12), dp(12))
        t.background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
        return t
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun lp(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.topMargin = top
        return p
    }
}
