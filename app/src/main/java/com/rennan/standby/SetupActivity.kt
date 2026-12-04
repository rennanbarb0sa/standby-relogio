package com.rennan.standby

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Assistente de configuração: todas as permissões em sequência. */
class SetupActivity : Activity() {

    private lateinit var list: LinearLayout
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private class Step(val title: String, val why: String, val done: () -> Boolean, val action: () -> Unit, val optional: Boolean = false)

    private val steps: List<Step> by lazy {
        listOf(
            Step("Notificações", "Para o aviso discreto \"Tempus ativo\".",
                { Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED },
                { if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }),
            Step("Aparecer sobre outros apps", "Para a Mesa abrir sozinha ao carregar e ao bloquear.",
                { Settings.canDrawOverlays(this) },
                { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }),
            Step("Bateria: não otimizar", "Evita que a Samsung feche o Tempus em segundo plano.",
                { (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) },
                { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }),
            Step("Instalar atualizações", "Para atualizar o Tempus por dentro do app.",
                { packageManager.canRequestPackageInstalls() },
                { open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }),
            Step("Acesso às notificações", "Música, avisos, timer e alarme na Mesa. Ative \"Tempus - notificações\".",
                { (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName) },
                { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, optional = true),
            Step("Shizuku", "Para o módulo Otimizar e atualizar sem toque.",
                { Shz.granted() },
                { startActivity(Intent(this, OptimizeActivity::class.java)) }, optional = true)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 8, 12)
        val root = FrameLayout(this)
        root.addView(GlassBackground(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(36), dp(20), dp(30))
        }
        root.addView(ScrollView(this).apply { addView(col) })
        setContentView(root)

        col.addView(text("BEM-VINDO AO TEMPUS", 13f, Color.rgb(201, 167, 255), true))
        col.addView(text("Vamos deixar tudo pronto", 26f, Color.WHITE, true))
        col.addView(text("Toque em cada item. O que já estiver pronto aparece com ✓.", 14f, Color.rgb(187, 187, 187)))
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(20, 255, 255, 255)); cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.argb(42, 255, 255, 255))
            }
        }
        col.addView(list, lp(dp(16)))

        val done = text("Concluir", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = GradientDrawable().apply { setColor(Color.rgb(127, 92, 255)); cornerRadius = dp(16).toFloat() }
            setOnClickListener { Prefs(this@SetupActivity).setupDone = true; finish() }
        }
        col.addView(done, lp(dp(18)))
        val skip = text("Pular por enquanto", 14f, Color.rgb(160, 160, 160)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
            setOnClickListener { Prefs(this@SetupActivity).setupDone = true; finish() }
        }
        col.addView(skip, lp(0))
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        build()
    }

    private fun build() {
        list.removeAllViews()
        steps.forEachIndexed { i, s ->
            val ok = try { s.done() } catch (e: Exception) { false }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
            val badge = text(if (ok) "✓" else "${i + 1}", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (ok) Color.rgb(47, 197, 124) else Color.rgb(127, 92, 255))
                }
            }
            row.addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)))
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            t.addView(text(s.title + if (s.optional) " (opcional)" else "", 15.5f, Color.WHITE, !ok))
            t.addView(text(s.why, 12.5f, Color.rgb(170, 170, 170)))
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (!ok) {
                row.addView(text("Permitir", 14f, Color.rgb(201, 167, 255), true))
                row.setOnClickListener { s.action() }
            }
            list.addView(row)
        }
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e2: Exception) { }
        }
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
