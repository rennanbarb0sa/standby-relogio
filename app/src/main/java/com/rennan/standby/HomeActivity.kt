package com.rennan.standby

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max

/** Fundo de vidro: manchas de cor suaves sobre quase preto. */
class GlassBackground(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.rgb(8, 8, 12))
        val m = max(w, h)
        val blobs = listOf(
            Triple(0.15f to 0.06f, 0.55f, Color.argb(90, 255, 95, 162)),
            Triple(0.95f to 0.40f, 0.60f, Color.argb(80, 47, 134, 240)),
            Triple(0.30f to 0.95f, 0.55f, Color.argb(70, 127, 92, 255))
        )
        for ((pos, r, c) in blobs) {
            val x = pos.first * w
            val y = pos.second * h
            p.shader = RadialGradient(x, y, r * m, intArrayOf(c, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r * m, p)
        }
        p.shader = null
    }
}

/** Tela inicial do Tempus: os módulos em cartões de vidro. */
class HomeActivity : Activity() {

    private lateinit var crashBox: FrameLayout
    private lateinit var newsBox: FrameLayout
    private lateinit var updateBox: FrameLayout
    private lateinit var shizukuBox: FrameLayout
    private lateinit var footer: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var lastCheck = 0L

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 8, 12)

        val root = FrameLayout(this)
        root.addView(GlassBackground(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(30), dp(18), dp(30))
        }
        root.addView(ScrollView(this).apply { addView(col) })
        setContentView(root)

        // cabeçalho
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = ImageView(this)
        icon.setImageResource(R.mipmap.ic_launcher)
        head.addView(icon, LinearLayout.LayoutParams(dp(56), dp(56)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(text("Tempus", 30f, Color.WHITE, true))
        titles.addView(text("Seu Android, do seu jeito", 14f, Color.rgb(187, 187, 187)))
        head.addView(titles)
        col.addView(head)

        newsBox = FrameLayout(this)
        col.addView(newsBox, lp(dp(14)))
        crashBox = FrameLayout(this)
        col.addView(crashBox, lp(dp(14)))
        updateBox = FrameLayout(this)
        col.addView(updateBox, lp(dp(10)))
        shizukuBox = FrameLayout(this)
        col.addView(shizukuBox, lp(dp(10)))

        // módulos
        val modules = listOf(
            Module("Mesa", "Relógio ao carregar", "🕘", Color.rgb(162, 79, 208), true) {
                startActivity(Intent(this, MainActivity::class.java))
            },
            Module("Otimizar", "Desativar apps do sistema", "⚙", Color.rgb(47, 197, 124), true) {
                startActivity(Intent(this, OptimizeActivity::class.java))
            },
            Module("Widgets", "Em breve", "▦", Color.rgb(47, 134, 240), false, null),
            Module("Fundo", "Em breve", "🌄", Color.rgb(33, 199, 168), false, null),
            Module("Bordas", "Em breve", "✦", Color.rgb(240, 138, 47), false, null),
            Module("Perfis", "Em breve", "◐", Color.rgb(162, 79, 208), false, null),
            Module("Bateria", "Em breve", "⚡", Color.rgb(47, 197, 124), false, null),
            Module("Backup", "Salvar e restaurar", "⤓", Color.rgb(90, 90, 100), true) {
                startActivity(Intent(this, BackupActivity::class.java))
            }
        )
        var row: LinearLayout? = null
        modules.forEachIndexed { i, m ->
            if (i % 2 == 0) {
                row = LinearLayout(this)
                col.addView(row, lp(dp(11)))
            }
            val p = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (i % 2 == 1) p.marginStart = dp(11)
            row?.addView(card(m), p)
        }

        footer = text("", 13f, Color.rgb(150, 150, 150))
        footer.gravity = Gravity.CENTER
        footer.setPadding(0, dp(22), 0, dp(4))
        col.addView(footer)
        val check = text("Procurar atualização", 15f, Color.rgb(201, 167, 255), true)
        check.gravity = Gravity.CENTER
        check.setPadding(0, dp(8), 0, dp(8))
        check.setOnClickListener { checkUpdate(manual = true) }
        col.addView(check)
        val about = text("Sobre o Tempus", 14f, Color.rgb(170, 170, 170))
        about.gravity = Gravity.CENTER
        about.setPadding(0, dp(4), 0, dp(4))
        about.setOnClickListener { startActivity(Intent(this, AboutActivity::class.java)) }
        col.addView(about)
        val setup = text("Configuração inicial (permissões)", 14f, Color.rgb(170, 170, 170))
        setup.gravity = Gravity.CENTER
        setup.setPadding(0, dp(4), 0, dp(8))
        setup.setOnClickListener { startActivity(Intent(this, SetupActivity::class.java)) }
        col.addView(setup)
    }

    override fun onResume() {
        super.onResume()
        HeadsUp.restore(this)
        footer.text = "Tempus ${Updater.currentName(this)}"
        buildCrashCard()
        buildNews()
        Backup.autoIfDue(this)
        buildShizukuBanner()
        if (!Prefs(this).setupDone) {
            Prefs(this).setupDone = true
            startActivity(Intent(this, SetupActivity::class.java))
        }
        if (System.currentTimeMillis() - lastCheck > 10 * 60 * 1000L) checkUpdate(manual = false)
    }

    // ---------- atualização ----------

    private fun checkUpdate(manual: Boolean) {
        lastCheck = System.currentTimeMillis()
        if (manual) Toast.makeText(this, "Procurando atualização…", Toast.LENGTH_SHORT).show()
        Thread {
            val info = Updater.check()
            handler.post {
                if (isFinishing) return@post
                val cur = Updater.currentCode(this)
                if (info != null && info.code > cur) {
                    showUpdate(info)
                } else {
                    updateBox.removeAllViews()
                    if (manual) {
                        val msg = if (info == null) "Não consegui verificar agora (sem internet?)"
                        else "Você já tem a versão mais nova"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun showUpdate(info: Updater.Info) {
        updateBox.removeAllViews()
        val box = glassBox(Color.rgb(127, 92, 255))
        box.addView(text("NOVA VERSÃO DISPONÍVEL", 12f, Color.rgb(201, 167, 255), true))
        box.addView(text("Tempus ${info.name}", 19f, Color.WHITE, true))
        box.addView(text("Você tem a ${Updater.currentName(this)} · ${"%.1f".format(info.size / 1048576f)} MB", 12.5f, Color.rgb(187, 187, 187)))
        if (info.notes.isNotBlank()) {
            val n = text("O que mudou:\n" + info.notes.lines().filter { it.isNotBlank() && !it.startsWith("Co-Authored") && !it.startsWith("Claude-Session") }.take(6).joinToString("\n"), 13f, Color.rgb(221, 221, 221))
            n.setPadding(0, dp(8), 0, 0)
            box.addView(n)
        }
        val status = text("", 13f, Color.rgb(187, 187, 187))
        val btn = button("Atualizar agora")
        btn.setOnClickListener {
            if (!packageManager.canRequestPackageInstalls()) {
                Toast.makeText(this, "Permita que o Tempus instale apps e volte aqui", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } catch (e: Exception) { }
                return@setOnClickListener
            }
            btn.isEnabled = false
            btn.alpha = 0.5f
            status.text = "Baixando…"
            Thread {
                try {
                    val f = Updater.download(this, info) { p ->
                        handler.post { status.text = "Baixando… ${(p * 100).toInt()}%" }
                    }
                    val silent = Shz.granted()
                    handler.post {
                        status.text = if (silent) "Instalando sozinho (Shizuku ativo)…" else "Confirme em \"Atualizar\" na janela do Android"
                    }
                    Updater.install(this, f)
                } catch (e: Exception) {
                    handler.post {
                        status.text = "Falhou: ${e.message ?: "erro no download"}"
                        btn.isEnabled = true
                        btn.alpha = 1f
                    }
                }
            }.start()
        }
        box.addView(btn, lp(dp(12)))
        status.setPadding(0, dp(8), 0, 0)
        box.addView(status)
        updateBox.addView(box)
    }

    // ---------- novidades da versão ----------

    private fun buildNews() {
        newsBox.removeAllViews()
        val p = Prefs(this)
        val cur = Updater.currentCode(this)
        if (p.lastNewsVersion >= cur) return
        val box = glassBox(Color.rgb(127, 92, 255))
        box.addView(text("ATUALIZADO", 12f, Color.rgb(201, 167, 255), true))
        box.addView(text(News.current.first(), 20f, Color.WHITE, true))
        for (line in News.current.drop(1)) {
            box.addView(text(line, 13.5f, Color.rgb(221, 221, 221)).apply { setPadding(0, dp(6), 0, 0) })
        }
        val ok = button("Ok, entendi")
        ok.setOnClickListener { p.lastNewsVersion = cur; newsBox.removeAllViews() }
        box.addView(ok, lp(dp(12)))
        newsBox.addView(box)
    }

    // ---------- relatório de erro ----------

    private fun buildCrashCard() {
        crashBox.removeAllViews()
        val report = Crash.read(this)
        if (report == null) { buildTuyaCard(); return }
        val box = glassBox(Color.rgb(255, 122, 112))
        box.addView(text("O TEMPUS FECHOU SOZINHO", 12f, Color.rgb(255, 154, 144), true))
        box.addView(text("Encontrei um erro da última vez. Copie o relatório e cole no chat para eu corrigir.", 13.5f, Color.rgb(221, 221, 221)))
        val copy = button("Copiar relatório")
        copy.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Relatório do Tempus", report))
            Toast.makeText(this, "Relatório copiado. Cole no chat.", Toast.LENGTH_LONG).show()
        }
        box.addView(copy, lp(dp(10)))
        val ignore = text("Apagar relatório", 13.5f, Color.rgb(170, 170, 170))
        ignore.gravity = Gravity.CENTER
        ignore.setPadding(0, dp(10), 0, 0)
        ignore.setOnClickListener { Crash.clear(this); buildCrashCard() }
        box.addView(ignore)
        crashBox.addView(box)
    }

    /** Aviso para renovar o acesso grátis da Tuya (ar-condicionado da Aura). */
    private fun buildTuyaCard() {
        val c = CasaPrefs(this)
        if (!c.tuyaReady || c.acList().isEmpty()) return
        val days = c.tuyaDaysLeft()
        if (days > 14) return
        val box = glassBox(Color.rgb(255, 190, 90))
        box.addView(text("AR-CONDICIONADO DA AURA", 12f, Color.rgb(255, 205, 130), true))
        box.addView(text(if (days > 0) "O acesso grátis da Tuya vence em $days dias. Renove em iot.tuya.com (Cloud → Projeto → Renovar)."
            else "O acesso grátis da Tuya pode ter vencido. Renove em iot.tuya.com para a Aura voltar a controlar o ar.",
            13.5f, Color.rgb(221, 221, 221)))
        val open = button("Abrir Aparelhos da Aura")
        open.setOnClickListener { startActivity(Intent(this, CasaActivity::class.java)) }
        box.addView(open, lp(dp(10)))
        crashBox.addView(box)
    }

    // ---------- aviso do Shizuku ----------

    private fun buildShizukuBanner() {
        shizukuBox.removeAllViews()
        if (Shz.granted()) return
        val box = glassBox(null)
        val rowV = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        rowV.addView(text("⚠️", 22f, Color.WHITE))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        t.addView(text("Otimizar precisa do Shizuku", 15f, Color.WHITE, true))
        t.addView(text("Toque para ver como ativar", 12.5f, Color.rgb(187, 187, 187)))
        rowV.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rowV.addView(text("Ver", 14f, Color.rgb(201, 167, 255), true))
        box.addView(rowV)
        box.setOnClickListener { startActivity(Intent(this, OptimizeActivity::class.java)) }
        shizukuBox.addView(box)
    }

    // ---------- cartões ----------

    private class Module(
        val name: String, val desc: String, val emoji: String, val color: Int,
        val enabled: Boolean, val onClick: (() -> Unit)?
    )

    private fun card(m: Module): View {
        val box = glassBox(null)
        box.minimumHeight = dp(118)
        val ic = TextView(this).apply {
            text = m.emoji
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(m.color); cornerRadius = dp(12).toFloat() }
        }
        val top = FrameLayout(this)
        top.addView(ic, FrameLayout.LayoutParams(dp(40), dp(40)))
        if (m.enabled) {
            val dot = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(47, 197, 124)) }
            }
            top.addView(dot, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.END or Gravity.TOP))
        }
        box.addView(top)
        val n = text(m.name, 17f, Color.WHITE, true)
        n.setPadding(0, dp(10), 0, 0)
        box.addView(n)
        box.addView(text(m.desc, 12.5f, Color.rgb(187, 187, 187)))
        if (!m.enabled) box.alpha = 0.5f
        m.onClick?.let { f -> box.setOnClickListener { f() } }
        return box
    }

    private fun glassBox(border: Int?): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.argb(20, 255, 255, 255))
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), border ?: Color.argb(42, 255, 255, 255))
        }
    }

    private fun button(label: String): TextView {
        val t = text(label, 15f, Color.WHITE, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(12), dp(12), dp(12), dp(12))
        t.background = GradientDrawable().apply { setColor(Color.rgb(127, 92, 255)); cornerRadius = dp(14).toFloat() }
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
