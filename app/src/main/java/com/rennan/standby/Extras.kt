package com.rennan.standby

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =====================================================================
//  Novidades de cada versão
// =====================================================================

object News {
    /** O que aparece depois de atualizar (a primeira linha é o título). */
    val current = listOf(
        "Novidades da 4.1",
        "🧾 Registro de erros: falhas que o Tempus contorna sozinho agora ficam anotadas",
        "Veja em Sobre → Ver registro de erros; dá para copiar e mandar",
        "O relatório de quando o app fecha também traz os últimos avisos"
    )
}

// =====================================================================
//  Backup das configurações
// =====================================================================

object Backup {
    private val files = listOf("standby", "otimizar")
    private val skip = setOf("auraKey", "weatherCache", "lastBackup", "backupFolder")

    /** Todas as configurações num JSON (a chave da Aura fica de fora). */
    fun export(ctx: Context): String {
        val root = JSONObject()
        root.put("app", "Tempus")
        root.put("versao", Updater.currentName(ctx))
        root.put("data", SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date()))
        for (f in files) {
            val sp = ctx.getSharedPreferences(f, Context.MODE_PRIVATE)
            val o = JSONObject()
            for ((k, v) in sp.all) {
                if (k in skip) continue
                val e = JSONObject()
                when (v) {
                    is Boolean -> e.put("t", "b").put("v", v)
                    is Int -> e.put("t", "i").put("v", v)
                    is Long -> e.put("t", "l").put("v", v)
                    is Float -> e.put("t", "f").put("v", v.toDouble())
                    is String -> e.put("t", "s").put("v", v)
                    is Set<*> -> e.put("t", "set").put("v", org.json.JSONArray(v.map { it.toString() }))
                    else -> continue
                }
                o.put(k, e)
            }
            root.put(f, o)
        }
        return root.toString(2)
    }

    /** Restaura um backup. Retorna quantas configurações foram aplicadas. */
    fun import(ctx: Context, json: String): Int {
        val root = JSONObject(json)
        if (root.optString("app") != "Tempus") throw Exception("Esse arquivo não é um backup do Tempus")
        var n = 0
        for (f in files) {
            val o = root.optJSONObject(f) ?: continue
            val ed = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit()
            for (k in o.keys()) {
                if (k in skip) continue
                val e = o.getJSONObject(k)
                when (e.getString("t")) {
                    "b" -> ed.putBoolean(k, e.getBoolean("v"))
                    "i" -> ed.putInt(k, e.getInt("v"))
                    "l" -> ed.putLong(k, e.getLong("v"))
                    "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                    "s" -> ed.putString(k, e.getString("v"))
                    "set" -> {
                        val a = e.getJSONArray("v")
                        ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                    }
                    else -> continue
                }
                n++
            }
            ed.apply()
        }
        return n
    }

    fun writeTo(ctx: Context, uri: Uri) {
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(export(ctx).toByteArray(Charsets.UTF_8)) }
            ?: throw Exception("Não consegui abrir o arquivo")
        Prefs(ctx).lastBackup = System.currentTimeMillis()
    }

    fun readFrom(ctx: Context, uri: Uri): Int {
        val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw Exception("Não consegui abrir o arquivo")
        return import(ctx, text)
    }

    /** Backup automático: uma vez por semana, na pasta escolhida. */
    fun autoIfDue(ctx: Context) {
        val p = Prefs(ctx)
        if (!p.autoBackup || p.backupFolder.isEmpty()) return
        if (System.currentTimeMillis() - p.lastBackup < 7L * 24 * 3600 * 1000) return
        Thread {
            try {
                val tree = Uri.parse(p.backupFolder)
                val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val name = "tempus-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
                val file = DocumentsContract.createDocument(ctx.contentResolver, dir, "application/json", name)
                if (file != null) writeTo(ctx, file)
            } catch (e: Exception) { Registro.w("Extras:131", e) }
        }.start()
    }
}

// =====================================================================
//  Tela de Backup
// =====================================================================

class BackupActivity : Activity() {
    private lateinit var info: TextView
    private val prefs by lazy { Prefs(this) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 8, 12)
        val col = screen(this, "Backup", "Todas as configurações do Tempus")
        info = ui(this).text("", 14f, Color.rgb(200, 200, 200))
        col.addView(ui(this).glass(info), ui(this).lp(dp(14)))
        col.addView(ui(this).button("Salvar backup agora", true) {
            val name = "tempus-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, name)
            startActivityForResult(i, REQ_SAVE)
        }, ui(this).lp(dp(12)))
        col.addView(ui(this).button("Restaurar de um arquivo", false) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            startActivityForResult(i, REQ_OPEN)
        }, ui(this).lp(dp(8)))

        val sw = Switch(this).apply {
            text = "☁️ Backup automático semanal"
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = prefs.autoBackup
            setPadding(0, dp(18), 0, dp(4))
        }
        sw.setOnCheckedChangeListener { _, on ->
            prefs.autoBackup = on
            if (on && prefs.backupFolder.isEmpty()) chooseFolder()
            update()
        }
        col.addView(sw)
        col.addView(ui(this).button("Escolher pasta do backup automático", false) { chooseFolder() }, ui(this).lp(dp(6)))
        col.addView(ui(this).text("Dica: escolha uma pasta do Google Drive para guardar fora do celular. " +
            "O backup guarda só as configurações do Tempus.", 13f, Color.rgb(150, 150, 150)).apply { setPadding(0, dp(12), 0, 0) })
        update()
    }

    private fun chooseFolder() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE)
    }

    private fun update() {
        val last = if (prefs.lastBackup == 0L) "nunca" else
            SimpleDateFormat("dd/MM 'às' HH:mm", Locale("pt", "BR")).format(Date(prefs.lastBackup))
        val folder = if (prefs.backupFolder.isEmpty()) "nenhuma" else Uri.decode(prefs.backupFolder.substringAfterLast("/"))
        info.text = "Último backup: $last\nPasta do automático: $folder"
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        try {
            when (requestCode) {
                REQ_SAVE -> { Backup.writeTo(this, uri); toast("Backup salvo") }
                REQ_OPEN -> {
                    val n = Backup.readFrom(this, uri)
                    toast("Restaurado: $n configurações")
                }
                REQ_TREE -> {
                    contentResolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    prefs.backupFolder = uri.toString()
                    prefs.lastBackup = 0L
                    Backup.autoIfDue(this)
                    toast("Pasta escolhida")
                }
            }
        } catch (e: Exception) {
            toast("Não deu certo: ${e.message}")
        }
        update()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_SAVE = 31
        private const val REQ_OPEN = 32
        private const val REQ_TREE = 33
    }
}

// =====================================================================
//  Tela Sobre
// =====================================================================

class AboutActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 8, 12)
        val u = ui(this)
        val col = screen(this, "Sobre", "")

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = "Ícone do Tempus"
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        t.addView(u.text("Tempus ${Updater.currentName(this)}", 18f, Color.WHITE, true))
        t.addView(u.text("Seu Android, do seu jeito", 13f, Color.rgb(170, 170, 170)))
        head.addView(t)
        col.addView(u.glass(head), u.lp(dp(8)))

        col.addView(u.row("✨ Novidades desta versão") { showText(News.current.first(), News.current.drop(1).joinToString("\n\n")) }, u.lp(dp(10)))
        col.addView(u.row("💬 Enviar sugestão ou erro") {
            val body = "Tempus ${Updater.currentName(this)} · ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n\n"
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://github.com/rennanbarb0sa/standby-relogio/issues/new?body=" + Uri.encode(body))))
            } catch (e: Exception) { Registro.w("Extras:260", e) }
        }, u.lp(dp(8)))
        col.addView(u.row("🧾 Ver registro de erros") { showLog() }, u.lp(dp(8)))
        col.addView(u.row("📄 Política de privacidade") { showText("Privacidade", PRIVACY) }, u.lp(dp(8)))
        col.addView(u.row("⚖️ Licenças") { showText("Licenças", LICENSES) }, u.lp(dp(8)))
        col.addView(u.row("🛠 Configuração inicial (permissões)") {
            startActivity(Intent(this, SetupActivity::class.java))
        }, u.lp(dp(8)))
    }

    /** Registro de erros: dá para copiar e mandar, ou limpar. */
    private fun showLog() {
        val text = Registro.text(this)
        val tv = TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.rgb(220, 220, 220))
            setTextIsSelectable(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Registro de erros (${Registro.count})")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Copiar") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Registro do Tempus", text))
                Toast.makeText(this, "Registro copiado", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Limpar") { _, _ ->
                Registro.clear()
                Toast.makeText(this, "Registro limpo", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun showText(title: String, body: String) {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(body).setPositiveButton("Ok", null).show()
    }

    companion object {
        const val PRIVACY = "O Tempus funciona no seu celular e não tem servidor próprio.\n\n" +
            "• Configurações, fotos escolhidas e agendas ficam só no aparelho.\n" +
            "• Notificações e chamadas são lidas apenas para mostrar na Mesa; nada é guardado ou enviado.\n" +
            "• Clima: consulta a Open-Meteo com a localização fixa de Macapá.\n" +
            "a chave fica criptografada no celular.\n" +
            "• Atualizações: o app consulta o GitHub para ver se há versão nova.\n" +
            "• Backup: o arquivo vai só para onde você escolher."
        const val LICENSES = "Fontes: Roboto, Inter, Anton, Lora, Montserrat, Archivo Black e Poppins — SIL Open Font License 1.1.\n\n" +
            "Shizuku API — Apache License 2.0 (RikkaApps).\n\n" +
            "Dados do clima — Open-Meteo (CC BY 4.0)."
    }
}

// =====================================================================
//  Ajudantes de tela (visual de vidro)
// =====================================================================

/** Monta a tela padrão (fundo de vidro + título) e devolve a coluna para o conteúdo. */
fun screen(act: Activity, title: String, subtitle: String): LinearLayout {
    val root = FrameLayout(act)
    root.addView(GlassBackground(act), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    val d = act.resources.displayMetrics.density
    val col = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((18 * d).toInt(), (30 * d).toInt(), (18 * d).toInt(), (36 * d).toInt())
    }
    root.addView(ScrollView(act).apply { addView(col) })
    act.setContentView(root)
    val u = ui(act)
    col.addView(u.text(title, 28f, Color.WHITE, true))
    if (subtitle.isNotEmpty()) col.addView(u.text(subtitle, 14f, Color.rgb(187, 187, 187)))
    return col
}

fun ui(ctx: Context) = Ui(ctx)

class Ui(private val ctx: Context) {
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun glass(child: android.view.View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.argb(20, 255, 255, 255)); cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.argb(42, 255, 255, 255))
        }
        addView(child)
    }

    fun button(label: String, primary: Boolean, onClick: () -> Unit) = text(label, 15f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(13), dp(12), dp(13))
        background = GradientDrawable().apply {
            setColor(if (primary) Color.rgb(127, 92, 255) else Color.argb(30, 255, 255, 255))
            cornerRadius = dp(14).toFloat()
        }
        setOnClickListener { onClick() }
    }

    fun row(label: String, onClick: () -> Unit): LinearLayout = glass(text(label, 15f, Color.WHITE)).apply {
        setOnClickListener { onClick() }
    }

    fun lp(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = top
    }
}
