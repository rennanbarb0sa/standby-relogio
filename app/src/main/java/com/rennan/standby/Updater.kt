package com.rennan.standby

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização dentro do app: confere a última versão publicada no GitHub,
 * baixa o APK e pede ao Android para instalar por cima (sem desinstalar).
 */
object Updater {
    private const val API = "https://api.github.com/repos/rennanbarb0sa/standby-relogio/releases/latest"

    class Info(val code: Long, val name: String, val notes: String, val url: String, val size: Long, val shaUrl: String)

    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
    }

    fun currentName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** Lê a última versão publicada. Retorna null se não conseguir. */
    fun check(): Info? {
        return try {
            val c = URL(API).openConnection() as HttpURLConnection
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Tempus-Android")
            c.connectTimeout = 10000
            c.readTimeout = 10000
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val j = JSONObject(body)
            val tag = j.getString("tag_name") // ex.: v3.0.12
            val code = tag.substringAfterLast('.').toLongOrNull() ?: return null
            val assets = j.getJSONArray("assets")
            var url = ""
            var size = 0L
            var shaUrl = ""
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                if (name.endsWith(".apk")) {
                    url = a.getString("browser_download_url")
                    size = a.optLong("size", 0L)
                } else if (name.endsWith(".apk.sha256")) {
                    shaUrl = a.getString("browser_download_url")
                }
            }
            if (url.isEmpty()) return null
            val notes = j.optString("body", "").trim().removePrefix("\"").removeSuffix("\"").replace("\\n", "\n")
            Info(code, tag.removePrefix("v"), notes, url, size, shaUrl)
        } catch (e: Exception) {
            null
        }
    }

    /** Baixa o APK para a pasta interna do app, avisando o progresso (0 a 1). */
    fun download(ctx: Context, info: Info, progress: (Float) -> Unit): File {
        val out = File(ctx.cacheDir, "tempus-update.apk")
        fun connect(u: URL): HttpURLConnection = (u.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Tempus-Android")
            connectTimeout = 15000
            readTimeout = 30000
        }
        var url = URL(info.url)
        var c = connect(url)
        var hops = 0
        var code = c.responseCode
        while (code in 300..399 && hops < 5) {
            val loc = c.getHeaderField("Location") ?: break
            c.disconnect()
            url = URL(url, loc)
            c = connect(url)
            code = c.responseCode
            hops++
        }
        if (code != 200) throw Exception("servidor respondeu $code")
        val total = if (c.contentLengthLong > 0) c.contentLengthLong else info.size
        c.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (total > 0 && done - last > 128 * 1024) {
                        last = done
                        progress(done.toFloat() / total)
                    }
                }
            }
        }
        c.disconnect()
        progress(1f)
        try {
            verify(ctx, info, out)
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        return out
    }

    /** Lê um arquivo de texto curto (segue os redirecionamentos do GitHub). */
    private fun fetchText(u: String): String {
        var url = URL(u)
        repeat(5) {
            val c = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Tempus-Android")
                connectTimeout = 15000
                readTimeout = 15000
            }
            val code = c.responseCode
            if (code in 300..399) {
                url = URL(url, c.getHeaderField("Location") ?: throw Exception("redirecionamento inválido"))
                c.disconnect()
            } else {
                if (code != 200) throw Exception("servidor respondeu $code")
                return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
            }
        }
        throw Exception("redirecionamentos demais")
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Certificados de assinatura de um pacote (instalado ou de um arquivo), em SHA-256. */
    @Suppress("DEPRECATION")
    private fun certs(pi: android.content.pm.PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.apkContentsSigners?.toList() ?: emptyList()
            else pi.signatures?.toList() ?: emptyList()
        return sigs.map { hex(java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    /**
     * Confere o APK antes de instalar: a impressão digital (SHA-256) publicada junto da versão
     * e o certificado da assinatura, que precisa ser o mesmo do Tempus instalado.
     */
    fun verify(ctx: Context, info: Info, apk: File) {
        if (info.shaUrl.isEmpty()) throw Exception("a versão não traz a impressão digital do arquivo; instalação cancelada")
        val expected = fetchText(info.shaUrl).trim().take(64).lowercase()
        val actual = apk.inputStream().use { input ->
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            hex(md.digest())
        }
        if (expected.length != 64 || actual != expected) throw Exception("o arquivo baixado não confere com o publicado; instalação cancelada")
        val flags = if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            else @Suppress("DEPRECATION") android.content.pm.PackageManager.GET_SIGNATURES
        val mine = certs(ctx.packageManager.getPackageInfo(ctx.packageName, flags))
        val theirs = certs(ctx.packageManager.getPackageArchiveInfo(apk.path, flags))
        if (mine.isEmpty() || theirs.isEmpty() || mine != theirs) {
            throw Exception("o arquivo foi assinado com outra chave; instalação cancelada")
        }
    }

    /** Entrega o APK ao instalador do Android (ele mostra "Atualizar"). */
    fun install(ctx: Context, apk: File) {
        // Com o Shizuku ativo, instala direto, sem a janela de confirmação
        if (Shz.granted()) {
            val (code, out) = Shz.execWithInput("pm install -r -S ${apk.length()}", apk)
            if (code == 0 && out.contains("Success")) return
        }
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = pi.createSession(params)
        val session = pi.openSession(id)
        session.openWrite("tempus", 0, apk.length()).use { os ->
            apk.inputStream().use { it.copyTo(os) }
            session.fsync(os)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val intent = Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName)
        val pending = PendingIntent.getBroadcast(ctx, id, intent, flags)
        session.commit(pending.intentSender)
        session.close()
    }
}

/** Recebe a resposta do instalador do Android. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(confirm) } catch (e: Exception) { Registro.w("Updater:211", e) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erro desconhecido"
                Toast.makeText(context, "Não foi possível atualizar: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
