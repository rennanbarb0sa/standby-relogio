package com.rennan.standby

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// =====================================================================
//  Aparelhos da Aura: ar-condicionado (Smart Life), TVs (ADB) e PC (Aurora)
// =====================================================================

/** Configurações dos aparelhos (arquivo separado: os segredos não vão no backup). */
class CasaPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("casa", Context.MODE_PRIVATE)
    private fun secret(k: String) = Secure.decrypt(sp.getString(k, "") ?: "")
    private fun setSecret(k: String, v: String) =
        sp.edit().putString(k, if (v.isEmpty()) "" else try { Secure.encrypt(v) } catch (e: Exception) { v }).apply()

    var tuyaRegion: Int
        get() = sp.getInt("tuyaRegion", 0)
        set(v) { sp.edit().putInt("tuyaRegion", v).apply() }
    var tuyaId: String
        get() = sp.getString("tuyaId", "") ?: ""
        set(v) { sp.edit().putString("tuyaId", v).apply() }
    var tuyaSecret: String
        get() = secret("tuyaSecret")
        set(v) = setSecret("tuyaSecret", v)
    /** quando a conta de desenvolvedor foi ligada (o acesso grátis vale 6 meses) */
    var tuyaSince: Long
        get() = sp.getLong("tuyaSince", 0L)
        set(v) { sp.edit().putLong("tuyaSince", v).apply() }
    /** ar-condicionados: "nome|idDoEmissor|idDoControle;..." */
    var acs: String
        get() = sp.getString("acs", "") ?: ""
        set(v) { sp.edit().putString("acs", v).apply() }
    var acTemp: Int
        get() = sp.getInt("acTemp", 23)
        set(v) { sp.edit().putInt("acTemp", v).apply() }
    var acMode: Int
        get() = sp.getInt("acMode", 0)
        set(v) { sp.edit().putInt("acMode", v).apply() }
    var acWind: Int
        get() = sp.getInt("acWind", 0)
        set(v) { sp.edit().putInt("acWind", v).apply() }

    /** TVs: "nome|ip:porta;..." */
    var tvs: String
        get() = sp.getString("tvs", "TV|192.168.1.73:5555;TV da sala|192.168.1.89:5555") ?: ""
        set(v) { sp.edit().putString("tvs", v).apply() }

    var pcHost: String
        get() = sp.getString("pcHost", "") ?: ""
        set(v) { sp.edit().putString("pcHost", v).apply() }
    var pcName: String
        get() = sp.getString("pcName", "PC") ?: "PC"
        set(v) { sp.edit().putString("pcName", v).apply() }
    var pcToken: String
        get() = secret("pcToken")
        set(v) = setSecret("pcToken", v)
    var pcMac: String
        get() = sp.getString("pcMac", "") ?: ""
        set(v) { sp.edit().putString("pcMac", v).apply() }
    var pcBroadcast: String
        get() = sp.getString("pcBroadcast", "") ?: ""
        set(v) { sp.edit().putString("pcBroadcast", v).apply() }
    /** ferramentas que a Aurora do PC aceita (vêm do PC no pareamento) */
    var pcTools: String
        get() = sp.getString("pcTools", "[]") ?: "[]"
        set(v) { sp.edit().putString("pcTools", v).apply() }

    fun acList() = acs.split(";").mapNotNull { s ->
        val p = s.split("|"); if (p.size == 3) Triple(p[0], p[1], p[2]) else null
    }
    fun tvList() = tvs.split(";").mapNotNull { s ->
        val p = s.split("|"); if (p.size == 2 && p[1].isNotBlank()) p[0] to p[1] else null
    }
    val tuyaReady get() = tuyaId.isNotBlank() && tuyaSecret.isNotBlank()
    val pcReady get() = pcHost.isNotBlank() && pcToken.isNotBlank()
    /** dias até vencer o acesso grátis da Tuya (180 dias) */
    fun tuyaDaysLeft(): Int = if (tuyaSince == 0L) 999 else
        180 - ((System.currentTimeMillis() - tuyaSince) / 86_400_000L).toInt()
}

private fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}"), "").lowercase(Locale.ROOT).trim()

// ---------------------------------------------------------------------
//  Smart Life / Tuya (nuvem)
// ---------------------------------------------------------------------

object Tuya {
    val REGIONS = listOf(
        "Américas" to "https://openapi.tuyaus.com",
        "Europa" to "https://openapi.tuyaeu.com",
        "Índia" to "https://openapi.tuyain.com",
        "China" to "https://openapi.tuyacn.com",
    )
    private var token = ""
    private var tokenUntil = 0L
    private var tokenFor = ""

    class TuyaError(msg: String) : Exception(msg)

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha256(s: String) = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
    private fun hmac(key: String, s: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return hex(m.doFinal(s.toByteArray())).uppercase(Locale.ROOT)
    }

    private fun call(c: CasaPrefs, method: String, path: String, body: String = "", withToken: Boolean = true): JSONObject {
        val id = c.tuyaId.trim()
        val secret = c.tuyaSecret.trim()
        val base = REGIONS[c.tuyaRegion.coerceIn(0, REGIONS.size - 1)].second
        val tk = if (withToken) accessToken(c) else ""
        val t = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString()
        val toSign = "$method\n${sha256(body)}\n\n$path"
        val sign = hmac(secret, id + tk + t + nonce + toSign)
        val conn = URL(base + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 8000
        conn.readTimeout = 10000
        conn.setRequestProperty("client_id", id)
        conn.setRequestProperty("sign", sign)
        conn.setRequestProperty("t", t)
        conn.setRequestProperty("nonce", nonce)
        conn.setRequestProperty("sign_method", "HMAC-SHA256")
        if (tk.isNotEmpty()) conn.setRequestProperty("access_token", tk)
        conn.setRequestProperty("Content-Type", "application/json")
        if (body.isNotEmpty()) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val text = (if (conn.responseCode < 400) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        val j = JSONObject(text)
        if (!j.optBoolean("success")) {
            val code = j.optInt("code")
            if (code == 1010 || code == 1011) tokenUntil = 0L // token vencido: pega outro na próxima
            throw TuyaError(explain(code, j.optString("msg")))
        }
        return j
    }

    private fun explain(code: Int, msg: String): String = when {
        code == 1004 -> "Smart Life: o Access Secret está errado"
        code == 1005 || code == 2009 -> "Smart Life: o Access ID está errado"
        code == 1106 || code == 1100 -> "Smart Life: a conta do app não está ligada ao projeto da Tuya"
        msg.contains("expired", true) -> "Smart Life: o acesso grátis da Tuya venceu. Renove em iot.tuya.com"
        msg.contains("subscri", true) || msg.contains("permission", true) ->
            "Smart Life: falta ativar o serviço \"IR Control Hub Open Service\" no projeto da Tuya"
        msg.contains("region", true) || code == 1013 -> "Smart Life: a região está errada (no Brasil costuma ser Américas)"
        else -> "Smart Life: $msg ($code)"
    }

    @Synchronized
    private fun accessToken(c: CasaPrefs): String {
        val key = c.tuyaId + c.tuyaRegion
        if (token.isNotEmpty() && tokenFor == key && System.currentTimeMillis() < tokenUntil) return token
        val r = call(c, "GET", "/v1.0/token?grant_type=1", withToken = false).getJSONObject("result")
        token = r.getString("access_token")
        tokenUntil = System.currentTimeMillis() + (r.optLong("expire_time", 7200) - 120) * 1000
        tokenFor = key
        return token
    }

    /** Procura os ar-condicionados cadastrados nos emissores infravermelho da conta. */
    fun findAcs(c: CasaPrefs): List<Triple<String, String, String>> {
        val devs = call(c, "GET", "/v1.0/iot-01/associated-users/devices?size=100")
            .optJSONObject("result")?.optJSONArray("devices") ?: JSONArray()
        if (devs.length() == 0) throw TuyaError("Smart Life: nenhum aparelho encontrado. Confira se ligou a conta do app ao projeto (QR code)")
        val found = mutableListOf<Triple<String, String, String>>()
        var lastErr: Exception? = null
        val list = (0 until devs.length()).map { devs.getJSONObject(it) }
            .sortedByDescending { it.optString("category") == "wnykq" }
        for (d in list) {
            val id = d.optString("id")
            try {
                val res = call(c, "GET", "/v2.0/infrareds/$id/remotes").opt("result")
                val arr = when (res) { is JSONArray -> res; is JSONObject -> res.optJSONArray("remotes") ?: JSONArray(); else -> JSONArray() }
                for (i in 0 until arr.length()) {
                    val r = arr.getJSONObject(i)
                    if (r.optString("category_id") == "5") {
                        val name = r.optString("remote_name").ifBlank { "Ar-condicionado" }
                        found.add(Triple(name.replace("|", " ").replace(";", " "), id, r.optString("remote_id")))
                    }
                }
            } catch (e: Exception) {
                if (d.optString("category") == "wnykq") lastErr = e
            }
        }
        if (found.isEmpty() && lastErr != null) throw lastErr!!
        return found
    }

    /** O emissor está online na nuvem? */
    fun online(c: CasaPrefs, deviceId: String): Boolean =
        call(c, "GET", "/v1.0/devices/$deviceId").optJSONObject("result")?.optBoolean("online") ?: false

    /** power 1/0; mode 0 frio,1 quente,2 auto,3 ventilar,4 secar; wind 0 auto,1 baixo,2 médio,3 alto */
    fun acScene(c: CasaPrefs, ir: String, remote: String, power: Int, mode: Int, temp: Int, wind: Int) {
        val body = JSONObject().put("power", power).put("mode", mode).put("temp", temp).put("wind", wind).toString()
        try {
            call(c, "POST", "/v2.0/infrareds/$ir/air-conditioners/$remote/scenes/command", body)
        } catch (e: TuyaError) {
            if (power != 0) throw e
            call(c, "POST", "/v2.0/infrareds/$ir/air-conditioners/$remote/command",
                JSONObject().put("code", "power").put("value", 0).toString())
        }
    }
}

// ---------------------------------------------------------------------
//  ADB pela rede (protocolo próprio, sem bibliotecas)
// ---------------------------------------------------------------------

object Adb {
    private const val CNXN = 0x4e584e43
    private const val AUTH = 0x48545541
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val CLSE = 0x45534c43
    private const val WRTE = 0x45545257
    private const val STLS = 0x534c5453

    private class Msg(val cmd: Int, val a0: Int, val a1: Int, val data: ByteArray)

    @Synchronized
    private fun keys(ctx: Context): KeyPair {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        val kf = KeyFactory.getInstance("RSA")
        if (priv.exists() && pub.exists()) {
            try {
                val p = kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes()))
                val parts = pub.readText().split(":")
                val u = kf.generatePublic(RSAPublicKeySpec(BigInteger(parts[0], 16), BigInteger(parts[1], 16)))
                return KeyPair(u, p)
            } catch (e: Exception) { }
        }
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        val u = kp.public as RSAPublicKey
        priv.writeBytes(kp.private.encoded)
        pub.writeText(u.modulus.toString(16) + ":" + u.publicExponent.toString(16))
        return kp
    }

    /** Chave pública no formato que o Android espera (com o nome que aparece na TV). */
    private fun adbPublicKey(u: RSAPublicKey): ByteArray {
        val n = u.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32)
        val rr = BigInteger.ONE.shiftLeft(2048).modPow(BigInteger.valueOf(2), n)
        val bb = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64)
        bb.putInt(n0inv.toLong().toInt())
        for (i in 0 until 64) bb.putInt(n.shiftRight(32 * i).mod(r32).toLong().toInt())
        for (i in 0 until 64) bb.putInt(rr.shiftRight(32 * i).mod(r32).toLong().toInt())
        bb.putInt(u.publicExponent.toInt())
        val b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP)
        return ("$b64 Tempus@celular\u0000").toByteArray()
    }

    private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

    private fun signToken(kp: KeyPair, token: ByteArray): ByteArray {
        val block = ByteArray(256)
        block[0] = 0; block[1] = 1
        val dataLen = SHA1_PREFIX.size + token.size
        for (i in 2 until 256 - dataLen - 1) block[i] = 0xff.toByte()
        block[256 - dataLen - 1] = 0
        System.arraycopy(SHA1_PREFIX, 0, block, 256 - dataLen, SHA1_PREFIX.size)
        System.arraycopy(token, 0, block, 256 - token.size, token.size)
        val c = Cipher.getInstance("RSA/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, kp.private)
        return c.doFinal(block)
    }

    private fun send(out: java.io.OutputStream, cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
        var sum = 0
        for (b in data) sum += (b.toInt() and 0xff)
        val bb = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(cmd).putInt(a0).putInt(a1).putInt(data.size).putInt(sum).putInt(cmd.inv()).put(data)
        out.write(bb.array())
        out.flush()
    }

    private fun read(ins: DataInputStream): Msg {
        val h = ByteArray(24)
        ins.readFully(h)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int; val a0 = bb.int; val a1 = bb.int; val len = bb.int
        if (len < 0 || len > 1 shl 20) throw IllegalStateException("resposta inválida")
        val data = ByteArray(len)
        ins.readFully(data)
        return Msg(cmd, a0, a1, data)
    }

    /**
     * Roda um comando na TV e devolve a saída. Na primeira vez a TV pergunta
     * "Permitir depuração?": espera até 30 s pela resposta.
     */
    class NeedsApproval : Exception("falta aceitar o aviso na TV")

    /** 0 = conectada, 1 = falta aceitar na TV, 2 = desligada / fora da rede */
    fun check(ctx: Context, address: String): Int = try {
        shell(ctx, address, "echo ok", allowPrompt = false, connectTimeout = 1500); 0
    } catch (e: NeedsApproval) { 1 } catch (e: Exception) { 2 }

    fun shell(ctx: Context, address: String, command: String, allowPrompt: Boolean = true, connectTimeout: Int = 4000): String {
        val host = address.substringBefore(":")
        val port = address.substringAfter(":", "5555").toIntOrNull() ?: 5555
        val kp = keys(ctx)
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), connectTimeout)
            s.soTimeout = 6000
            val ins = DataInputStream(s.getInputStream().buffered())
            val out = s.getOutputStream()
            send(out, CNXN, 0x01000000, 4096, "host::\u0000".toByteArray())
            var signed = false
            while (true) {
                val m = read(ins)
                when (m.cmd) {
                    CNXN -> break
                    STLS -> throw IllegalStateException("essa TV só aceita depuração com pareamento por código")
                    AUTH -> if (!signed) {
                        send(out, AUTH, 2, 0, signToken(kp, m.data)); signed = true
                    } else {
                        if (!allowPrompt) throw NeedsApproval()
                        send(out, AUTH, 3, 0, adbPublicKey(kp.public as RSAPublicKey))
                        s.soTimeout = 30000 // tempo para aceitar na TV
                    }
                }
            }
            s.soTimeout = 8000
            send(out, OPEN, 1, 0, "shell:$command\u0000".toByteArray())
            val result = StringBuilder()
            var remote = 0
            while (true) {
                val m = read(ins)
                when (m.cmd) {
                    OKAY -> remote = m.a0
                    WRTE -> { result.append(String(m.data)); send(out, OKAY, 1, m.a0) }
                    CLSE -> { try { send(out, CLSE, 1, remote) } catch (e: Exception) { }; break }
                }
            }
            return result.toString().trim()
        }
    }
}

// ---------------------------------------------------------------------
//  PC (Aurora) pela rede de casa
// ---------------------------------------------------------------------

object Pc {
    const val PORT = 8777

    fun request(host: String, method: String, path: String, body: JSONObject? = null, token: String = "", timeout: Int = 15000): Pair<Int, JSONObject> {
        val h = if (host.contains(":")) host else "$host:$PORT"
        val conn = URL("http://$h$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 2500
        conn.readTimeout = timeout
        if (token.isNotEmpty()) conn.setRequestProperty("x-aurora-token", token)
        conn.setRequestProperty("Content-Type", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: "{}"
        return code to (try { JSONObject(text) } catch (e: Exception) { JSONObject() })
    }

    /** IP do celular no Wi-Fi (para procurar a Aurora na mesma rede). */
    fun myIp(ctx: Context): Inet4Address? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().firstOrNull { !it.isLoopbackAddress }
    }

    /** Procura a Aurora em todos os endereços da rede (x.x.x.1–254). */
    fun scan(ctx: Context): String? {
        val me = myIp(ctx) ?: return null
        val b = me.address
        val prefix = "${b[0].toInt() and 255}.${b[1].toInt() and 255}.${b[2].toInt() and 255}."
        val pool = Executors.newFixedThreadPool(48)
        var found: String? = null
        for (i in 1..254) pool.execute {
            if (found != null) return@execute
            val ip = prefix + i
            try {
                Socket().use { s -> s.connect(InetSocketAddress(ip, PORT), 350) }
                val (code, j) = request(ip, "GET", "/oi", timeout = 1500)
                if (code == 200 && j.optString("app") == "aurora") found = ip
            } catch (e: Exception) { }
        }
        pool.shutdown()
        pool.awaitTermination(20, TimeUnit.SECONDS)
        return found
    }

    fun wake(c: CasaPrefs) {
        val mac = c.pcMac.split(":", "-").mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (mac.size != 6) throw IllegalStateException("O PC ainda não informou o endereço da placa de rede. Pareie de novo.")
        val pkt = ByteArray(102)
        for (i in 0 until 6) pkt[i] = 0xff.toByte()
        for (r in 1..16) for (i in 0 until 6) pkt[r * 6 + i] = mac[i]
        DatagramSocket().use { s ->
            s.broadcast = true
            val targets = listOfNotNull("255.255.255.255", c.pcBroadcast.ifBlank { null })
            for (t in targets) for (port in listOf(9, 7)) {
                try { s.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(t), port)) } catch (e: Exception) { }
            }
        }
    }

    fun broadcastOf(ip: String, mask: String): String = try {
        val a = InetAddress.getByName(ip).address
        val m = InetAddress.getByName(mask).address
        (0 until 4).joinToString(".") { ((a[it].toInt() and 255) or (m[it].toInt().inv() and 255)).toString() }
    } catch (e: Exception) { "" }
}

// ---------------------------------------------------------------------
//  Ferramentas que a Aura (Gemini Live) pode chamar
// ---------------------------------------------------------------------

object CasaTools {
    class Result(val response: JSONObject, val card: String? = null, val endSession: Boolean = false)

    /** Procura no YouTube e devolve (id do vídeo, título) do primeiro resultado. */
    fun youtubeFirst(query: String): Pair<String, String> {
        val q = URLEncoder.encode(query, "UTF-8")
        val conn = URL("https://www.youtube.com/results?search_query=$q&sp=EgIQAQ%253D%253D").openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36")
        conn.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9")
        conn.setRequestProperty("Cookie", "CONSENT=YES+1")
        val html = conn.inputStream.bufferedReader().readText()
        val m = Regex("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\".{0,2000}?\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"", RegexOption.DOT_MATCHES_ALL).find(html)
        if (m != null) {
            val title = try { JSONObject("{\"t\":\"${m.groupValues[2]}\"}").getString("t") } catch (e: Exception) { query }
            return m.groupValues[1] to title
        }
        val id = Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html)?.groupValues?.get(1)
            ?: throw IllegalStateException("não achei essa música no YouTube")
        return id to query
    }

    private val MODES = listOf("frio", "quente", "auto", "ventilar", "secar")
    private val WINDS = listOf("auto", "baixo", "medio", "alto")

    private val TV_APPS = mapOf(
        "youtube" to "com.google.android.youtube.tv", "netflix" to "com.netflix.ninja",
        "globoplay" to "com.globo.globotv", "prime video" to "com.amazon.amazonvideo.livingroom",
        "disney" to "com.disney.disneyplus", "spotify" to "com.spotify.tv.android",
        "stremio" to "com.stremio.one", "max" to "com.wbd.stream", "twitch" to "tv.twitch.android.app",
        "configuracoes" to "com.android.tv.settings",
    )
    private val TV_KEYS = mapOf(
        "ligar" to "224", "desligar" to "223", "liga_desliga" to "26",
        "volume_subir" to "24", "volume_descer" to "25", "mudo" to "164",
        "canal_subir" to "166", "canal_descer" to "167", "inicio" to "3",
        "voltar" to "4", "tocar_pausar" to "85", "ok" to "23",
    )

    private fun str(desc: String, enum: List<String>? = null) = JSONObject().put("type", "STRING").put("description", desc)
        .apply { if (enum != null) put("enum", JSONArray(enum)) }
    private fun num(desc: String) = JSONObject().put("type", "NUMBER").put("description", desc)
    private fun fn(name: String, desc: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", desc).put("parameters", JSONObject()
            .put("type", "OBJECT").put("properties", props).apply { if (required.isNotEmpty()) put("required", JSONArray(required)) })

    fun declarations(ctx: Context): JSONArray {
        val c = CasaPrefs(ctx)
        val arr = JSONArray()
        val acs = c.acList()
        if (acs.isNotEmpty()) arr.put(fn("ar_condicionado",
            "Controla o ar-condicionado pelo emissor infravermelho (Smart Life). Execute direto, sem pedir confirmação. " +
                "Aparelhos: ${acs.joinToString { it.first }}.",
            JSONObject()
                .put("acao", str("O que fazer", listOf("ligar", "desligar", "temperatura", "modo", "ventilador")))
                .put("temperatura", num("Temperatura em graus, de 16 a 30"))
                .put("modo", str("Modo", MODES))
                .put("ventilador", str("Velocidade do ventilador", WINDS))
                .put("aparelho", str("Nome do ar, se houver mais de um")),
            listOf("acao")))
        val tvs = c.tvList()
        if (tvs.isNotEmpty()) arr.put(fn("tv",
            "Controla uma TV Android pela rede. Execute direto. TVs: ${tvs.joinToString { it.first }}. " +
                "\"ligar\" só funciona se a TV estiver em espera com a rede ativa.",
            JSONObject()
                .put("aparelho", str("Nome da TV, como o usuário disse"))
                .put("acao", str("O que fazer", TV_KEYS.keys.toList() + listOf("abrir_app", "youtube_buscar")))
                .put("app", str("Para abrir_app: nome do app (YouTube, Netflix, Globoplay, Prime Video, Disney, Spotify, Stremio, Max, Twitch)"))
                .put("busca", str("Para youtube_buscar: o que procurar"))
                .put("vezes", num("Para volume e canal: quantas vezes apertar (padrão 1, máximo 20)")),
            listOf("acao")))
        if (c.pcReady) {
            try {
                val pcTools = JSONArray(c.pcTools)
                for (i in 0 until pcTools.length()) arr.put(pcTools.get(i))
            } catch (e: Exception) { }
            if (c.pcMac.isNotBlank()) arr.put(fn("pc_ligar",
                "Liga o PC (${c.pcName}) pela rede (Wake-on-LAN). Execute direto."))
        }
        arr.put(fn("navegar",
            "Abre o GPS (${if (Prefs(ctx).carNav == "maps") "Google Maps" else "Waze"}) com a rota para um lugar, na hora, sem pedir confirmação. " +
                "Use quando pedirem para ir, levar, navegar ou abrir um lugar no Waze/mapa. Passe o endereço completo " +
                "(nome do lugar + rua + cidade) se você souber, por exemplo da pesquisa que acabou de fazer.",
            JSONObject()
                .put("destino", str("Endereço ou nome do lugar com a cidade, ex.: Pizzaria X, Av. Y, Macapá"))
                .put("app", str("Qual GPS, só se o usuário disser", listOf("waze", "maps"))),
            listOf("destino")))
        arr.put(fn("diagnostico_celular",
            "Mostra na tela o diagnóstico do celular (RAM, armazenamento, bateria, temperatura) e devolve os números. " +
                "Use quando perguntarem como está o celular, memória, espaço, bateria ou temperatura. Para fechar o painel, acao=fechar.",
            JSONObject().put("acao", str("abrir ou fechar o painel", listOf("abrir", "fechar")))))
        arr.put(fn("tocar_musica",
            "Toca uma música ou vídeo do YouTube na hora, SEM pedir confirmação. Use sempre que pedirem para tocar/colocar uma música, " +
                "artista, álbum ou vídeo. Onde: celular (padrão, YouTube Music)" +
                (if (tvs.isNotEmpty()) ", tv (diga qual em aparelho)" else "") + (if (c.pcReady) ", pc" else "") +
                ". Depois de tocar, confirme em poucas palavras com o nome da música.",
            JSONObject()
                .put("busca", str("O que tocar, como o usuário disse (música, artista, álbum)"))
                .put("onde", str("Onde tocar", listOf("celular", "tv", "pc")))
                .put("aparelho", str("Nome da TV, se for na TV")),
            listOf("busca")))
        if (arr.length() > 0) arr.put(fn("aparelhos_listar", "Lista os aparelhos da casa que a Aura controla."))
        return arr
    }

    fun summary(ctx: Context): String {
        val c = CasaPrefs(ctx)
        val parts = mutableListOf<String>()
        if (c.acList().isNotEmpty()) parts += "ar-condicionado (${c.acList().joinToString { it.first }})"
        if (c.tvList().isNotEmpty()) parts += "TVs (${c.tvList().joinToString { it.first }})"
        if (c.pcReady) parts += "o computador (${c.pcName})"
        return if (parts.isEmpty()) "" else
            " Você controla aparelhos da casa com as ferramentas: ${parts.joinToString(", ")}. " +
                "Quando pedirem, use a ferramenta e depois confirme em poucas palavras. Se der erro, diga o motivo de forma simples."
    }

    private fun pick(list: List<String>, wanted: String): Int {
        if (wanted.isBlank()) return 0
        val w = norm(wanted)
        val i = list.indexOfFirst { norm(it) == w }
        if (i >= 0) return i
        return list.indexOfFirst { norm(it).contains(w) || w.contains(norm(it)) }
    }

    fun run(ctx: Context, name: String, args: JSONObject): Result = try {
        when (name) {
            "ar_condicionado" -> ac(ctx, args)
            "tv" -> tv(ctx, args)
            "pc_ligar" -> { Pc.wake(CasaPrefs(ctx)); Result(JSONObject().put("ok", true).put("aviso", "sinal enviado; o PC leva uns segundos para ligar"), "🖥️ ${CasaPrefs(ctx).pcName}\nLigando…") }
            "tocar_musica" -> music(ctx, args)
            "navegar" -> navigate(ctx, args)
            "diagnostico_celular" -> {
                val open = args.optString("acao", "abrir") != "fechar"
                AuraUi.diag?.invoke(open)
                Result(if (open) Diag.json(ctx) else JSONObject().put("ok", true))
            }
            "aparelhos_listar" -> Result(JSONObject().put("aparelhos", summary(ctx)))
            else -> if (name.startsWith("pc_")) pc(ctx, name, args) else Result(JSONObject().put("erro", "ferramenta desconhecida"))
        }
    } catch (e: Exception) {
        Result(JSONObject().put("erro", e.message ?: "falhou"))
    }

    /** Abre o Waze (ou o Maps) com a rota. No carro, a rota aparece na central pelo Android Auto. */
    private fun navigate(ctx: Context, a: JSONObject): Result {
        val dest = a.optString("destino").trim()
        if (dest.isEmpty()) return Result(JSONObject().put("erro", "faltou o destino"))
        val q = Uri.encode(dest)
        val useMaps = (a.optString("app").ifBlank { Prefs(ctx).carNav }) == "maps"
        val pm = ctx.packageManager
        val waze = Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=$q&navigate=yes"))
            .setPackage("com.waze").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$q"))
            .setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=$q&navigate=yes")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val order = if (useMaps) listOf(maps, waze, web) else listOf(waze, maps, web)
        val chosen = order.firstOrNull { it.resolveActivity(pm) != null }
            ?: return Result(JSONObject().put("erro", "não achei o Waze nem o Maps no celular"))
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
            if (ctx is Activity && km?.isKeyguardLocked == true) {
                try { km.requestDismissKeyguard(ctx, null) } catch (e: Exception) { }
            }
            try { ctx.startActivity(chosen) } catch (e: Exception) { }
        }
        val app = if (chosen === maps) "Maps" else "Waze"
        return Result(JSONObject().put("ok", true).put("abrindo", app).put("destino", dest), "🧭 $app\n$dest")
    }

    private fun music(ctx: Context, a: JSONObject): Result {
        val busca = a.optString("busca").trim()
        if (busca.isEmpty()) return Result(JSONObject().put("erro", "faltou o que tocar"))
        val (id, title) = youtubeFirst(busca)
        val c = CasaPrefs(ctx)
        when (norm(a.optString("onde", "celular"))) {
            "tv" -> {
                val tvs = c.tvList()
                val idx = pick(tvs.map { it.first }, a.optString("aparelho"))
                if (idx < 0) return Result(JSONObject().put("erro", "não achei essa TV. Tenho: ${tvs.joinToString { it.first }}"))
                val (nome, addr) = tvs[idx]
                try {
                    Adb.shell(ctx, addr, "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/watch?v=$id' com.google.android.youtube.tv")
                } catch (e: Exception) {
                    throw IllegalStateException("a $nome está desligada ou não respondeu")
                }
                return Result(JSONObject().put("ok", true).put("tocando", title).put("onde", nome), "🎵 $nome\n$title")
            }
            "pc" -> {
                if (!c.pcReady) return Result(JSONObject().put("erro", "PC não pareado no Tempus"))
                val r = pc(ctx, "pc_abrir_site", JSONObject().put("url", "https://www.youtube.com/watch?v=$id"))
                if (r.response.has("erro")) return r
                return Result(JSONObject().put("ok", true).put("tocando", title).put("onde", "PC"), "🎵 ${c.pcName}\n$title")
            }
            else -> {
                val pm = ctx.packageManager
                val ytm = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=$id"))
                    .setPackage("com.google.android.apps.youtube.music").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val yt = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val chosen = listOf(ytm, yt, web).firstOrNull { it.resolveActivity(pm) != null }
                val ok = chosen != null
                if (chosen != null) android.os.Handler(android.os.Looper.getMainLooper()).post {
                    // com a Mesa na tela bloqueada, pede o desbloqueio (rosto/digital) para o app abrir
                    val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
                    if (ctx is Activity && km?.isKeyguardLocked == true) {
                        try { km.requestDismissKeyguard(ctx, null) } catch (e: Exception) { }
                    }
                    try { ctx.startActivity(chosen) } catch (e: Exception) { }
                }
                if (!ok) return Result(JSONObject().put("erro", "não achei o YouTube Music no celular"))
                // ela encerra a conversa para não ouvir a música
                return Result(JSONObject().put("ok", true).put("tocando", title).put("onde", "celular"), "🎵 Tocando\n$title", endSession = true)
            }
        }
    }

    private fun ac(ctx: Context, a: JSONObject): Result {
        val c = CasaPrefs(ctx)
        if (!c.tuyaReady) return Result(JSONObject().put("erro", "Smart Life não configurado no Tempus"))
        val acs = c.acList()
        val idx = pick(acs.map { it.first }, a.optString("aparelho"))
        if (idx < 0) return Result(JSONObject().put("erro", "não achei esse ar. Tenho: ${acs.joinToString { it.first }}"))
        val (nome, ir, remote) = acs[idx]
        if (a.has("temperatura")) c.acTemp = a.optInt("temperatura", c.acTemp).coerceIn(16, 30)
        a.optString("modo").takeIf { it.isNotBlank() }?.let { m -> MODES.indexOf(norm(m)).takeIf { it >= 0 }?.let { c.acMode = it } }
        a.optString("ventilador").takeIf { it.isNotBlank() }?.let { w -> WINDS.indexOf(norm(w)).takeIf { it >= 0 }?.let { c.acWind = it } }
        val off = a.optString("acao") == "desligar"
        Tuya.acScene(c, ir, remote, if (off) 0 else 1, c.acMode, c.acTemp, c.acWind)
        val card = if (off) "❄️ $nome\nDesligado" else
            "❄️ $nome\n${c.acTemp}°C · Ligado · ${MODES[c.acMode].replaceFirstChar { it.uppercase() }} · Vent. ${WINDS[c.acWind]}"
        return Result(JSONObject().put("ok", true).put("ligado", !off).put("temperatura", c.acTemp)
            .put("modo", MODES[c.acMode]).put("ventilador", WINDS[c.acWind]), card)
    }

    private fun tv(ctx: Context, a: JSONObject): Result {
        val c = CasaPrefs(ctx)
        val tvs = c.tvList()
        val idx = pick(tvs.map { it.first }, a.optString("aparelho"))
        if (idx < 0) return Result(JSONObject().put("erro", "não achei essa TV. Tenho: ${tvs.joinToString { it.first }}"))
        val (nome, addr) = tvs[idx]
        val acao = a.optString("acao")
        val vezes = a.optInt("vezes", 1).coerceIn(1, 20)
        val cmd: String
        val shown: String
        when (acao) {
            in TV_KEYS -> {
                val k = TV_KEYS.getValue(acao)
                val n = if (acao.startsWith("volume") || acao.startsWith("canal")) vezes else 1
                cmd = List(n) { "input keyevent $k" }.joinToString("; ")
                shown = acao.replace("_", " ").replaceFirstChar { it.uppercase() } + if (n > 1) " ×$n" else ""
            }
            "abrir_app" -> {
                val app = norm(a.optString("app"))
                val pkg = TV_APPS.entries.firstOrNull { app.contains(it.key) || it.key.contains(app) && app.isNotBlank() }?.value
                    ?: a.optString("app").takeIf { Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$").matches(it) }
                    ?: return Result(JSONObject().put("erro", "não conheço esse app"))
                cmd = "monkey -p $pkg -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p $pkg -c android.intent.category.LAUNCHER 1"
                shown = "Abrindo ${a.optString("app")}"
            }
            "youtube_buscar" -> {
                val q = URLEncoder.encode(a.optString("busca").take(120), "UTF-8")
                if (q.isBlank()) return Result(JSONObject().put("erro", "faltou o que buscar"))
                cmd = "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=$q' com.google.android.youtube.tv"
                shown = "YouTube: ${a.optString("busca")}"
            }
            else -> return Result(JSONObject().put("erro", "ação desconhecida"))
        }
        try {
            Adb.shell(ctx, addr, cmd)
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("a $nome não respondeu. Se apareceu um aviso na TV, aceite e tente de novo")
        } catch (e: java.net.ConnectException) {
            throw IllegalStateException("a $nome está desligada ou fora da rede")
        } catch (e: java.net.NoRouteToHostException) {
            throw IllegalStateException("a $nome está desligada ou fora da rede")
        }
        return Result(JSONObject().put("ok", true), "📺 $nome\n$shown")
    }

    private fun pc(ctx: Context, name: String, args: JSONObject): Result {
        val c = CasaPrefs(ctx)
        if (!c.pcReady) return Result(JSONObject().put("erro", "PC não pareado no Tempus"))
        val (code, j) = try {
            Pc.request(c.pcHost, "POST", "/comando", JSONObject().put("nome", name).put("args", args), c.pcToken, 30000)
        } catch (e: Exception) {
            throw IllegalStateException("o PC parece desligado ou a Aurora está fechada")
        }
        if (code == 401) throw IllegalStateException("o PC não reconhece mais o celular; pareie de novo no Tempus")
        val res = j.optJSONObject("resultado") ?: j
        val label = name.removePrefix("pc_").replace("_", " ").replaceFirstChar { it.uppercase() }
        return Result(res, "🖥️ ${c.pcName}\n" + if (res.has("erro")) "Não deu: ${res.optString("erro").take(60)}" else label)
    }
}

// ---------------------------------------------------------------------
//  Tela "Aparelhos da Aura"
// ---------------------------------------------------------------------

class CasaActivity : Activity() {
    private val c by lazy { CasaPrefs(this) }
    private lateinit var tuyaInfo: TextView
    private lateinit var regionRow: LinearLayout
    private lateinit var tvBox: LinearLayout
    private lateinit var pcInfo: TextView
    private lateinit var listBox: LinearLayout
    private var listReady = false
    private var gen = 0
    private val muted = Color.rgb(150, 150, 150)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(t: Runnable) = Thread(t).start()
    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(8, 8, 12)
        val col = screen(this, "Aparelhos da Aura", "Ar-condicionado, TVs e PC por voz")
        val u = ui(this)

        // ---- lista dos aparelhos, com o status de cada um ----
        col.addView(title("Seus aparelhos"))
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 22, 28)); cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(42, 42, 51))
            }
        }
        col.addView(listBox, u.lp(dp(6)))
        col.addView(note("Toque num aparelho para testar, renomear ou remover. O status é conferido ao abrir esta tela.").apply {
            setOnClickListener { buildList() }
        })
        col.addView(ui(this).text("+ Adicionar aparelho", 20f, Color.WHITE, true).apply { setPadding(0, dp(26), 0, 0) })

        // ---- ar-condicionado ----
        col.addView(title("❄️ Ar-condicionado (Smart Life)"))
        col.addView(note("Passo a passo (uma vez):\n" +
            "1. Em iot.tuya.com, crie uma conta e um projeto Cloud (Smart Home, data center Western America).\n" +
            "2. Em Devices → Link App Account, leia o QR code com o app Smart Life (Eu → ícone de leitura).\n" +
            "3. Em Service API, ative \"IR Control Hub Open Service\".\n" +
            "4. Copie o Access ID e o Access Secret do projeto e cole aqui."))
        col.addView(u.button("Abrir iot.tuya.com", false) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://iot.tuya.com")))
        }, u.lp(dp(6)))
        col.addView(note("Região da conta:"))
        regionRow = LinearLayout(this)
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(regionRow) })
        buildRegions()
        val idField = field("Access ID", false, c.tuyaId)
        val secretField = field("Access Secret", true, c.tuyaSecret)
        col.addView(idField, u.lp(dp(8)))
        col.addView(secretField, u.lp(dp(6)))
        col.addView(u.button("Conectar e procurar o ar", true) {
            c.tuyaId = idField.text.toString().trim()
            c.tuyaSecret = secretField.text.toString().trim()
            tuyaInfo.text = "Procurando…"
            bg {
                try {
                    val found = Tuya.findAcs(c)
                    c.acs = found.joinToString(";") { "${it.first}|${it.second}|${it.third}" }
                    if (c.tuyaSince == 0L) c.tuyaSince = System.currentTimeMillis()
                    runOnUiThread { updateTuya() }
                    if (found.isEmpty()) toast("Conectou, mas não achei ar-condicionado no emissor. Cadastre o ar no app Smart Life.")
                } catch (e: Exception) {
                    runOnUiThread { tuyaInfo.text = e.message ?: "Não deu certo" }
                }
            }
        }, u.lp(dp(10)))
        tuyaInfo = note("")
        col.addView(tuyaInfo)
        col.addView(u.button("Renovei o acesso grátis da Tuya", false) {
            c.tuyaSince = System.currentTimeMillis(); updateTuya(); toast("Anotado: vale por mais 6 meses")
        }, u.lp(dp(4)))
        updateTuya()

        // ---- TVs ----
        col.addView(title("📺 TVs (pela rede)"))
        col.addView(note("A TV precisa estar com a depuração ADB ligada. Na primeira vez, aceite o aviso \"Permitir depuração\" na TV e marque \"Sempre permitir\"."))
        tvBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tvBox)
        val tvName = field("Nome (ex.: TV do quarto)", false, "")
        val tvIp = field("IP (ex.: 192.168.1.73)", false, "").apply { inputType = InputType.TYPE_CLASS_PHONE }
        col.addView(tvName, u.lp(dp(8)))
        col.addView(tvIp, u.lp(dp(6)))
        col.addView(u.button("Adicionar TV", false) {
            val n = tvName.text.toString().trim().replace("|", " ").replace(";", " ")
            var ip = tvIp.text.toString().trim()
            if (n.isEmpty() || !Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+(:\\d+)?$").matches(ip)) { toast("Preencha o nome e um IP válido"); return@button }
            if (!ip.contains(":")) ip += ":5555"
            c.tvs = (c.tvList() + (n to ip)).joinToString(";") { "${it.first}|${it.second}" }
            tvName.setText(""); tvIp.setText("")
            buildTvs()
        }, u.lp(dp(8)))
        buildTvs()

        // ---- PC ----
        col.addView(title("🖥️ Computador (Aurora)"))
        col.addView(note("A Aurora precisa estar aberta no PC, na mesma rede Wi-Fi. Na primeira vez, o Windows pode perguntar se libera a rede para a Aurora: escolha Redes privadas."))
        pcInfo = note("")
        col.addView(pcInfo)
        col.addView(u.button("Procurar e parear a Aurora", true) { pairFlow(null) }, u.lp(dp(8)))
        val manual = field("Ou digite o IP do PC", false, "").apply { inputType = InputType.TYPE_CLASS_PHONE }
        col.addView(manual, u.lp(dp(8)))
        col.addView(u.button("Parear por IP", false) {
            val ip = manual.text.toString().trim()
            if (ip.isNotEmpty()) pairFlow(ip)
        }, u.lp(dp(6)))
        col.addView(u.button("Esquecer o PC", false) {
            c.pcToken = ""; c.pcHost = ""; c.pcTools = "[]"; updatePc()
        }, u.lp(dp(6)))
        updatePc()
    }

    override fun onResume() {
        super.onResume()
        listReady = true
        buildList()
    }

    private class Dev(val kind: Int, val icon: String, val name: String, val sub: String, val key: String)

    /** Monta a lista e confere, em segundo plano, se cada aparelho responde. */
    private fun buildList() {
        listBox.removeAllViews()
        val my = ++gen
        val devs = mutableListOf<Dev>()
        c.acList().forEach { devs += Dev(0, "❄️", it.first, "Smart Life · emissor infravermelho", "${it.second}|${it.third}") }
        if (c.acList().isEmpty()) devs += Dev(9, "❄️", "Ar-condicionado", "Smart Life · emissor infravermelho", "ac")
        c.tvList().forEach { devs += Dev(1, "📺", it.first, "Wi-Fi (depuração ADB) · ${it.second.substringBefore(":")}", it.second) }
        devs += if (c.pcReady) Dev(2, "🖥️", c.pcName, "Aurora do PC · ${c.pcHost}", "pc")
            else Dev(9, "🖥️", "Computador", "Aurora do PC", "pc")
        devs.forEachIndexed { i, d ->
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(12)) }
            row.addView(TextView(this).apply {
                text = d.icon; textSize = 20f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(Color.rgb(36, 36, 44)); cornerRadius = dp(12).toFloat() }
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            row.addView(TextView(this).apply {
                text = "${d.name}\n${d.sub}"; setTextColor(Color.WHITE); textSize = 15f
                setPadding(dp(12), 0, dp(8), 0)
                val sp = android.text.SpannableString(text)
                sp.setSpan(android.text.style.ForegroundColorSpan(Color.rgb(140, 140, 150)), d.name.length, text.length, 0)
                sp.setSpan(android.text.style.RelativeSizeSpan(0.8f), d.name.length, text.length, 0)
                text = sp
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val chip = TextView(this).apply { textSize = 12f; setPadding(dp(10), dp(5), dp(10), dp(5)) }
            setChip(chip, if (d.kind == 9) "Configurar" else "…", if (d.kind == 9) 1 else 2)
            row.addView(chip)
            row.setOnClickListener { actions(d) }
            listBox.addView(row)
            if (i < devs.size - 1) listBox.addView(android.view.View(this).apply { setBackgroundColor(Color.rgb(38, 38, 46)) },
                LinearLayout.LayoutParams(-1, dp(1)))
            if (d.kind != 9) bg {
                val (label, tone) = status(d)
                runOnUiThread { if (my == gen) setChip(chip, label, tone) }
            }
        }
    }

    /** tom: 0 verde, 1 amarelo, 2 cinza, 3 vermelho */
    private fun status(d: Dev): Pair<String, Int> = when (d.kind) {
        0 -> try {
            if (Tuya.online(c, d.key.substringBefore("|"))) "Conectado" to 0 else "Offline" to 2
        } catch (e: Exception) { "Erro" to 3 }
        1 -> when (Adb.check(this, d.key)) { 0 -> "Conectado" to 0; 1 -> "Aceitar na TV" to 1; else -> "Desligada" to 2 }
        2 -> try {
            val (code, _) = Pc.request(c.pcHost, "GET", "/info", token = c.pcToken, timeout = 2500)
            if (code == 200) "Conectado" to 0 else if (code == 401) "Parear de novo" to 1 else "Erro" to 3
        } catch (e: Exception) { "Desligado" to 2 }
        else -> "Configurar" to 1
    }

    private fun setChip(t: TextView, label: String, tone: Int) {
        val (bgc, fg) = when (tone) {
            0 -> Color.rgb(31, 61, 38) to Color.rgb(123, 224, 142)
            1 -> Color.rgb(61, 51, 31) to Color.rgb(224, 192, 123)
            3 -> Color.rgb(66, 30, 30) to Color.rgb(255, 140, 130)
            else -> Color.rgb(40, 40, 48) to Color.rgb(170, 170, 178)
        }
        t.text = label
        t.setTextColor(fg)
        t.background = GradientDrawable().apply { setColor(bgc); cornerRadius = dp(10).toFloat() }
    }

    private fun actions(d: Dev) {
        when (d.kind) {
            9 -> toast("Configure em \"+ Adicionar aparelho\", logo abaixo")
            0 -> AlertDialog.Builder(this).setTitle(d.name).setItems(arrayOf("Renomear", "Remover")) { _, w ->
                if (w == 0) rename(d.name) { n ->
                    c.acs = c.acList().joinToString(";") { if ("${it.second}|${it.third}" == d.key) "$n|${it.second}|${it.third}" else "${it.first}|${it.second}|${it.third}" }
                    updateTuya()
                } else {
                    c.acs = c.acList().filter { "${it.second}|${it.third}" != d.key }.joinToString(";") { "${it.first}|${it.second}|${it.third}" }
                    updateTuya()
                }
            }.show()
            1 -> AlertDialog.Builder(this).setTitle(d.name).setItems(arrayOf("Testar (aceite o aviso na TV)", "Renomear", "Remover")) { _, w ->
                when (w) {
                    0 -> {
                        toast("Testando ${d.name}… se aparecer um aviso na TV, aceite e marque \"Sempre permitir\"")
                        bg {
                            try { Adb.shell(this, d.key, "echo ok"); toast("${d.name} conectada ✓") }
                            catch (e: Exception) { toast("${d.name} não respondeu: ${e.message ?: e.javaClass.simpleName}") }
                            runOnUiThread { buildList() }
                        }
                    }
                    1 -> rename(d.name) { n ->
                        c.tvs = c.tvList().joinToString(";") { if (it.second == d.key && it.first == d.name) "$n|${it.second}" else "${it.first}|${it.second}" }
                        buildTvs()
                    }
                    else -> {
                        c.tvs = c.tvList().filter { !(it.second == d.key && it.first == d.name) }.joinToString(";") { "${it.first}|${it.second}" }
                        buildTvs()
                    }
                }
            }.show()
            2 -> AlertDialog.Builder(this).setTitle(d.name).setItems(arrayOf("Testar", "Esquecer o PC")) { _, w ->
                if (w == 0) buildList() else { c.pcToken = ""; c.pcHost = ""; c.pcTools = "[]"; updatePc() }
            }.show()
        }
    }

    private fun rename(current: String, onName: (String) -> Unit) {
        val input = EditText(this).apply { setText(current); isSingleLine = true }
        AlertDialog.Builder(this).setTitle("Novo nome").setView(input)
            .setPositiveButton("Salvar") { _, _ ->
                val n = input.text.toString().trim().replace("|", " ").replace(";", " ")
                if (n.isNotEmpty()) onName(n)
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun buildRegions() {
        regionRow.removeAllViews()
        Tuya.REGIONS.forEachIndexed { i, (name, _) ->
            regionRow.addView(TextView(this).apply {
                text = name; setTextColor(Color.WHITE); textSize = 15f
                setPadding(dp(14), dp(9), dp(14), dp(9))
                background = GradientDrawable().apply {
                    setColor(if (c.tuyaRegion == i) Color.rgb(127, 92, 255) else Color.rgb(40, 40, 48)); cornerRadius = dp(20).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }
                setOnClickListener { c.tuyaRegion = i; buildRegions() }
            })
        }
    }

    private fun updateTuya() {
        if (listReady) buildList()
        val acs = c.acList()
        val sb = StringBuilder()
        if (acs.isEmpty()) sb.append(if (c.tuyaReady) "Nenhum ar encontrado ainda." else "Não conectado.")
        else sb.append("Encontrado: ").append(acs.joinToString { it.first })
        if (c.tuyaSince > 0) {
            val until = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date(c.tuyaSince + 180L * 86_400_000L))
            sb.append("\nAcesso grátis da Tuya até $until (renove no site antes disso).")
        }
        tuyaInfo.text = sb
    }

    private fun buildTvs() {
        if (listReady) buildList()
        tvBox.removeAllViews()
        for ((name, addr) in c.tvList()) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            row.addView(TextView(this).apply {
                text = "$name\n$addr"; setTextColor(Color.WHITE); textSize = 15f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(small("Testar") {
                toast("Testando $name… se aparecer um aviso na TV, aceite")
                bg {
                    try {
                        val model = Adb.shell(this, addr, "getprop ro.product.model")
                        toast("$name respondeu ✓ ($model)")
                    } catch (e: Exception) {
                        toast("$name não respondeu: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            })
            row.addView(small("Remover") {
                c.tvs = c.tvList().filter { it.first != name || it.second != addr }.joinToString(";") { "${it.first}|${it.second}" }
                buildTvs()
            })
            tvBox.addView(row)
        }
        if (c.tvList().isEmpty()) tvBox.addView(note("Nenhuma TV."))
    }

    private fun updatePc() {
        if (listReady) buildList()
        pcInfo.text = if (c.pcReady) "Pareado: ${c.pcName} (${c.pcHost})" +
            (if (c.pcMac.isNotBlank()) "\nPode ligar o PC pela rede, se o Wake-on-LAN estiver ativo." else "")
        else "Não pareado."
    }

    private fun pairFlow(manualIp: String?) {
        pcInfo.text = if (manualIp == null) "Procurando a Aurora na rede…" else "Conectando…"
        bg {
            val ip = manualIp ?: Pc.scan(this)
            if (ip == null) { runOnUiThread { pcInfo.text = "Não achei a Aurora. Confira se ela está aberta no PC e se o celular está no mesmo Wi-Fi." }; return@bg }
            try {
                val (code, j) = Pc.request(ip, "POST", "/parear", JSONObject())
                if (code != 200 || !j.optBoolean("precisaCodigo")) throw IllegalStateException(j.optString("erro", "a Aurora não respondeu"))
                runOnUiThread { askCode(ip) }
            } catch (e: Exception) {
                runOnUiThread { pcInfo.text = "Não deu certo: ${e.message}" }
            }
        }
    }

    private fun askCode(ip: String) {
        pcInfo.text = "Aurora encontrada em $ip"
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Código de 6 dígitos" }
        AlertDialog.Builder(this)
            .setTitle("Código do PC")
            .setMessage("Digite o código que apareceu na tela do PC.")
            .setView(input)
            .setPositiveButton("Parear") { _, _ ->
                val code = input.text.toString().trim()
                bg {
                    try {
                        val (st, j) = Pc.request(ip, "POST", "/parear", JSONObject().put("codigo", code).put("aparelho", android.os.Build.MODEL))
                        if (st != 200) throw IllegalStateException(j.optString("erro", "recusado"))
                        c.pcHost = ip
                        c.pcToken = j.getString("token")
                        c.pcName = j.optString("nome", "PC")
                        c.pcMac = j.optString("mac")
                        c.pcBroadcast = Pc.broadcastOf(j.optString("ip"), j.optString("mascara"))
                        val (_, info) = Pc.request(ip, "GET", "/info", token = c.pcToken)
                        c.pcTools = (info.optJSONArray("ferramentas") ?: JSONArray()).toString()
                        runOnUiThread { updatePc() }
                        toast("PC pareado ✓")
                    } catch (e: Exception) {
                        runOnUiThread { pcInfo.text = "Não deu certo: ${e.message}" }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun title(s: String) = ui(this).text(s, 17f, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(4)) }
    private fun note(s: String) = ui(this).text(s, 13.5f, muted).apply { setPadding(0, dp(4), 0, dp(4)) }
    private fun field(hint: String, password: Boolean, value: String) = EditText(this).apply {
        this.hint = hint
        setHintTextColor(Color.GRAY)
        setTextColor(Color.WHITE)
        textSize = 15f
        isSingleLine = true
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        setText(value)
    }
    private fun small(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 14f
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply { setColor(Color.rgb(40, 40, 48)); cornerRadius = dp(16).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }
}
