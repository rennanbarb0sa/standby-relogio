package com.rennan.standby

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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
import android.widget.Toast

/** Tela de configurações: tudo tem seu botão de ligar e desligar. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var clockPreview: ClockView
    private lateinit var styleRow: LinearLayout
    private lateinit var colorRow: LinearLayout
    private lateinit var themeRow: LinearLayout
    private lateinit var nightRow: LinearLayout
    private lateinit var rainbowRow: LinearLayout
    private lateinit var calBox: LinearLayout
    private lateinit var notifModeRow: LinearLayout
    private lateinit var notifAppsBox: LinearLayout
    private lateinit var widgetsBox: LinearLayout
    private lateinit var auraInfo: TextView
    private lateinit var voiceRow: LinearLayout
    private var pendingWidget = -1
    private lateinit var status: TextView
    private lateinit var permBox: LinearLayout
    private lateinit var photoInfo: TextView
    private lateinit var glassInfo: TextView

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
            setPadding(dp(18), dp(28), dp(18), dp(40))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        }
        setContentView(scroll)

        root.addView(text("Mesa", 30f, Color.WHITE))
        root.addView(text("Relógio grande para quando o celular estiver carregando.", 15f, muted))

        clockPreview = ClockView(this)
        clockPreview.preview = true
        val card = FrameLayout(this).apply {
            background = rounded(Color.BLACK, dp(22).toFloat())
            clipToOutline = true
            addView(clockPreview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)))
        }
        root.addView(card, lp(dp(18)))

        root.addView(button("Abrir relógio agora", true) {
            startActivity(Intent(this, ClockActivity::class.java))
        }, lp(dp(12)))

        // ---------- aparência ----------
        root.addView(header("🎨 Aparência"))
        root.addView(section("Estilo"))
        styleRow = LinearLayout(this)
        root.addView(hscroll(styleRow))

        root.addView(section("Cor"))
        colorRow = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        root.addView(hscroll(colorRow))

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

        root.addView(section("Paleta do estilo 11 · Arco-íris"))
        rainbowRow = LinearLayout(this)
        root.addView(hscroll(rainbowRow))

        root.addView(section("Temas favoritos"))
        root.addView(note("Toque para usar · segure para apagar"))
        themeRow = LinearLayout(this)
        root.addView(hscroll(themeRow))

        // ---------- relógio ----------
        root.addView(header("🕘 Relógio"))
        root.addView(toggle("Formato 12h (AM/PM)", prefs.use12h) { prefs.use12h = it })
        root.addView(toggle("Mostrar segundos", prefs.showSeconds) { prefs.showSeconds = it })
        root.addView(toggle("Mostrar data", prefs.showDate) { prefs.showDate = it })
        root.addView(toggle("Mostrar próximo alarme", prefs.showAlarm) { prefs.showAlarm = it })
        root.addView(toggle("Animação ao trocar os números", prefs.animate) { prefs.animate = it })
        root.addView(toggle("Números sobrepostos (estilos 1 e 6)", prefs.overlap) { prefs.overlap = it })

        root.addView(section("Foto de fundo do estilo Vidro"))
        glassInfo = note("")
        root.addView(glassInfo)
        val glassBtns = LinearLayout(this)
        glassBtns.addView(smallButton("Escolher foto") { pickImages(REQ_GLASS, false) })
        glassBtns.addView(smallButton("Usar degradê") {
            prefs.glassPhoto = ""
            updateInfos(); refresh()
        })
        root.addView(glassBtns)

        root.addView(section("Modo noturno"))
        root.addView(note("Vermelho e brilho no mínimo para não incomodar no escuro"))
        nightRow = LinearLayout(this)
        root.addView(hscroll(nightRow))

        // ---------- telas extras ----------
        root.addView(header("📱 Telas extras"))
        root.addView(note("Deslize o dedo para o lado no relógio para trocar de tela"))
        root.addView(toggle("Clima de Macapá", prefs.pageWeather) { prefs.pageWeather = it })
        root.addView(toggle("Agenda (mês completo)", prefs.pageAgenda) {
            prefs.pageAgenda = it
            if (it && checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CAL)
            }
            buildCalendars()
        })
        calBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        root.addView(calBox)
        root.addView(toggle("Música tocando agora", prefs.pageMusic) {
            prefs.pageMusic = it
            if (it && !musicAllowed()) {
                Toast.makeText(this, "Ative \"Tempus - notificações\" na lista e volte para o app", Toast.LENGTH_LONG).show()
                open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            updateStatus()
        })
        root.addView(toggle("Porta-retrato com suas fotos", prefs.pagePhotos) { prefs.pagePhotos = it })
        photoInfo = note("")
        root.addView(photoInfo)
        root.addView(smallButton("Escolher fotos") { pickImages(REQ_PHOTOS, true) })
        root.addView(toggle("Bateria", prefs.pageBattery) { prefs.pageBattery = it })

        // ---------- abrir ao carregar ----------
        root.addView(header("⚡ Abrir ao carregar"))
        root.addView(toggle("Abrir o relógio ao conectar o carregador", prefs.autoOpen) {
            prefs.autoOpen = it
            if (it) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                }
                ChargeService.start(this)
            } else {
                ChargeService.stop(this)
            }
            updateStatus()
        })
        root.addView(toggle("Também com a tela bloqueada", prefs.showLocked) { prefs.showLocked = it })
        root.addView(toggle("Mostrar ao apertar o botão lateral (carregando)", prefs.showOnPower) { prefs.showOnPower = it })
        root.addView(toggle("Voltar para a Mesa ao bloquear (carregando)", prefs.returnOnLock) { prefs.returnOnLock = it })

        root.addView(section("Na Mesa"))
        root.addView(note("Usam o acesso às notificações (\"Tempus - notificações\")."))
        root.addView(toggle("Mostrar notificações por cima do relógio", prefs.showNotifs) {
            prefs.showNotifs = it
            if (it && !musicAllowed()) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        root.addView(toggle("Mostrar timer e cronômetro do app Relógio", prefs.showTimer) {
            prefs.showTimer = it
            if (it && !musicAllowed()) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        root.addView(toggle("Botões grandes quando o alarme tocar", prefs.alarmButtons) {
            prefs.alarmButtons = it
            if (it && !musicAllowed()) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        root.addView(toggle("Esconder os avisos do topo do Android na Mesa (Shizuku)", prefs.pauseHeadsUp) { prefs.pauseHeadsUp = it })
        root.addView(toggle("Tela grande quando alguém ligar", prefs.showCalls) {
            prefs.showCalls = it
            if (it && !musicAllowed()) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            if (it && checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS), REQ_CALLS)
            }
        })

        root.addView(header("🔔 Notificações na Mesa"))
        root.addView(note("Como mostrar (padrão para todos os apps):"))
        notifModeRow = LinearLayout(this)
        root.addView(hscroll(notifModeRow))
        root.addView(toggle("Silenciar à noite (22h às 6h)", prefs.notifQuietNight) { prefs.notifQuietNight = it })
        root.addView(toggle("Agrupar várias seguidas do mesmo app", prefs.notifGroup) { prefs.notifGroup = it })
        root.addView(note("Por app (os que já mandaram notificação aparecem aqui):"))
        notifAppsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(notifAppsBox)

        root.addView(header("🧩 Widgets na Mesa"))
        root.addView(note("Widgets da Samsung ou de outros apps, numa tela ao lado do relógio. Use ⌃ ⌄ para trocar."))
        widgetsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(widgetsBox)
        root.addView(smallButton("+ Adicionar widget") { pickWidget() })

        root.addView(header("✨ Aura"))
        root.addView(note("Sua assistente por voz na Mesa (Gemini Live)."))
        root.addView(toggle("Mostrar a Aura na Mesa", prefs.pageAura) {
            prefs.pageAura = it
            if (it && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
            updateInfos()
        })
        val wakeInfo = note("")
        root.addView(toggle("Acordar falando \"Aura\"", prefs.wakeWord) { on ->
            prefs.wakeWord = on
            if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
            if (on && !WakeWord.ready(this)) {
                wakeInfo.visibility = View.VISIBLE
                Thread {
                    try {
                        WakeWord.download(this) { msg -> runOnUiThread { wakeInfo.text = msg } }
                        runOnUiThread { wakeInfo.text = "Voz em português instalada ✓" }
                    } catch (e: Exception) {
                        runOnUiThread { wakeInfo.text = "Não consegui baixar a voz (${e.message}). Desligue e ligue de novo para tentar." }
                    }
                }.start()
            }
        })
        wakeInfo.visibility = View.GONE
        root.addView(wakeInfo)
        auraInfo = note("")
        root.addView(auraInfo)
        root.addView(note("Voz (toque no ▶ para ouvir):"))
        voiceRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(voiceRow)
        root.addView(smallButton("🏠 Aparelhos da Aura (ar, TVs e PC)") {
            startActivity(android.content.Intent(this, CasaActivity::class.java))
        })

        // chave e opções avançadas: recolhido dentro da Aura
        val adv = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(8), 0, 0, 0) }
        val advHead = text("🔑 Chave e avançado  ▸", 16f, Color.WHITE).apply { setPadding(0, dp(16), 0, dp(8)) }
        advHead.setOnClickListener {
            val show = adv.visibility != View.VISIBLE
            adv.visibility = if (show) View.VISIBLE else View.GONE
            advHead.text = "🔑 Chave e avançado  " + if (show) "▾" else "▸"
        }
        root.addView(advHead)
        root.addView(adv)
        val keyField = android.widget.EditText(this).apply {
            hint = "Chave do Google AI Studio"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.auraKey)
        }
        adv.addView(keyField)
        adv.addView(smallButton("Salvar chave") {
            prefs.auraKey = keyField.text.toString().trim()
            Toast.makeText(this, "Chave salva", Toast.LENGTH_SHORT).show()
            updateInfos()
        })
        adv.addView(note("Modelo: ${prefs.auraModel}"))
        val auraBtns = LinearLayout(this)
        auraBtns.addView(smallButton("Escolher imagem da Aura") { pickImages(REQ_AURA_IMG, false) })
        auraBtns.addView(smallButton("Usar esfera de luz") { prefs.auraImage = ""; updateInfos() })
        adv.addView(auraBtns)
        adv.addView(toggle("Acordar só durante o dia (6h às 22h)", prefs.wakeDayOnly) { prefs.wakeDayOnly = it })
        val wakeField = android.widget.EditText(this).apply {
            hint = "Palavras que acordam (separe por vírgula)"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            setText(prefs.wakeWords)
        }
        adv.addView(wakeField)
        adv.addView(smallButton("Salvar palavras") {
            prefs.wakeWords = wakeField.text.toString().trim().ifEmpty { "aura" }
            Toast.makeText(this, "Palavras salvas", Toast.LENGTH_SHORT).show()
        })
        adv.addView(note("Se ela acordar sozinha com outra palavra, deixe só \"aura\". Se não acordar, tente \"ei aura\"."))

        root.addView(header("🚗 Modo Carro"))
        root.addView(note("A Aura no carro, por voz: liga sozinha quando o celular conecta no Bluetooth do carro. A rota do Waze aparece na central pelo Android Auto; a Aura fala pelo som do carro."))
        root.addView(toggle("Ligar sozinho no carro", prefs.carMode) { on ->
            prefs.carMode = on
            if (on) askCarPermissions()
        })
        carBtInfo = note("")
        root.addView(carBtInfo)
        root.addView(smallButton("Escolher o Bluetooth do carro") { pickCarBluetooth() })
        root.addView(toggle("Ouvir \"Aura\" no carro", prefs.carWake) { prefs.carWake = it })
        root.addView(toggle("Bolinha flutuante (mostra quando ela está ouvindo)", prefs.carBubble) { prefs.carBubble = it })
        root.addView(toggle("Não abrir a Mesa no carro, mesmo carregando", prefs.carNoMesa) { prefs.carNoMesa = it })
        root.addView(toggle("Respostas curtas no carro", prefs.carShort) { prefs.carShort = it })
        root.addView(note("GPS para \"me leva até…\":"))
        carNavRow = LinearLayout(this)
        root.addView(carNavRow)
        buildCarNav()
        val carBtns = LinearLayout(this)
        carBtns.addView(smallButton("Testar agora") { askCarPermissions(); CarService.launch(this) })
        carBtns.addView(smallButton("Desligar") { CarService.stop(this) })
        root.addView(carBtns)
        root.addView(note("A música usa o YouTube Music. Para ela acordar pelo nome no carro, a voz em português precisa estar instalada (em ✨ Aura)."))
        updateCarInfo()

        root.addView(header("📏 Regras e permissões"))
        root.addView(note("Com o celular no carregador, o relógio aparece ao ligar a tela. Deslize para cima para desbloquear."))
        root.addView(section("Regras (opcional)"))
        root.addView(toggle("Só com o celular deitado na horizontal", prefs.ruleLandscape) { prefs.ruleLandscape = it })
        root.addView(toggle("Só à noite (20h às 8h)", prefs.ruleNight) { prefs.ruleNight = it })
        root.addView(toggle("Só no carregador sem fio", prefs.ruleWireless) { prefs.ruleWireless = it })
        root.addView(toggle("Não abrir se eu estiver usando o celular", prefs.ruleNotInUse) { prefs.ruleNotInUse = it })

        permBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#1B1530"), dp(18).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        status = text("", 15f, Color.WHITE)
        permBox.addView(status)
        permBox.addView(button("Permitir \"Aparecer sobre outros apps\"", true) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, lp(dp(10)))
        permBox.addView(button("Bateria: não otimizar o Tempus", false) {
            open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }, lp(dp(8)))
        root.addView(permBox, lp(dp(14)))

        root.addView(button("Protetor de tela do sistema (opcional)", false) {
            open(Intent(Settings.ACTION_DREAM_SETTINGS))
        }, lp(dp(14)))
        root.addView(note("Gestos no relógio: deslize para cima para desbloquear, para o lado para trocar de tela, toque duplo troca a cor, segure para sair."))

        buildStyles(); buildColors(); buildThemes(); buildNight(); buildRainbow(); buildCalendars(); updateInfos()
        buildNotifModes(); buildNotifApps(); buildWidgets(); buildVoices()
        collapse(root)
    }

    private lateinit var carBtInfo: TextView
    private lateinit var carNavRow: LinearLayout

    private fun updateCarInfo() {
        carBtInfo.text = if (prefs.carBtAddress.isEmpty()) "Bluetooth do carro: nenhum escolhido"
            else "Bluetooth do carro: ${prefs.carBtName.ifBlank { prefs.carBtAddress }}"
    }

    private fun buildCarNav() {
        carNavRow.removeAllViews()
        listOf("waze" to "Waze", "maps" to "Google Maps").forEach { (k, label) ->
            carNavRow.addView(chipView(label, prefs.carNav == k) { prefs.carNav = k; buildCarNav() })
        }
    }

    private fun askCarPermissions() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.BLUETOOTH_CONNECT
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_MIC)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun pickCarBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            askCarPermissions()
            Toast.makeText(this, "Permita \"Dispositivos próximos\" e toque de novo", Toast.LENGTH_LONG).show()
            return
        }
        val bt = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        val devices = try { bt?.bondedDevices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        if (devices.isEmpty()) { Toast.makeText(this, "Nenhum Bluetooth pareado. Pareie o carro primeiro.", Toast.LENGTH_LONG).show(); return }
        val names = devices.map { (try { it.name } catch (e: Exception) { null }) ?: it.address }
        android.app.AlertDialog.Builder(this)
            .setTitle("Qual é o Bluetooth do carro?")
            .setItems(names.toTypedArray()) { _, i ->
                prefs.carBtAddress = devices[i].address
                prefs.carBtName = names[i]
                if (!prefs.carMode) prefs.carMode = true
                updateCarInfo()
                Toast.makeText(this, "Modo Carro liga ao conectar em ${names[i]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Agrupa cada título com o que vem abaixo dele; toca no título para abrir/fechar (um aberto por vez). */
    private fun collapse(root: LinearLayout) {
        val all = (0 until root.childCount).map { root.getChildAt(it) }
        root.removeAllViews()
        val groups = mutableListOf<Pair<TextView, LinearLayout>>()
        var body: LinearLayout? = null
        for (v in all) {
            val title = v.tag as? String
            if (v is TextView && title != null && title.startsWith("hdr:")) {
                val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                root.addView(v); root.addView(b)
                groups += v to b
                body = b
            } else if (body != null) body.addView(v) else root.addView(v)
        }
        fun label(t: TextView, open: Boolean) {
            t.text = (t.tag as String).removePrefix("hdr:") + "   " + if (open) "▾" else "▸"
        }
        for ((t, b) in groups) {
            label(t, false)
            t.setOnClickListener {
                val open = b.visibility != View.VISIBLE
                for ((t2, b2) in groups) { b2.visibility = View.GONE; label(t2, false) }
                if (open) { b.visibility = View.VISIBLE; label(t, true) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::styleRow.isInitialized) {
            buildStyles(); buildColors(); buildThemes(); buildNight(); buildRainbow(); buildCalendars(); updateInfos(); updateStatus()
            buildNotifModes(); buildNotifApps(); buildWidgets(); buildVoices()
            refresh()
            if (prefs.autoOpen) ChargeService.start(this)
        }
    }

    private fun refresh() {
        clockPreview.invalidate()
    }

    // ---------- permissões e estado ----------

    private fun musicAllowed(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun updateStatus() {
        val overlay = ChargeService.canOpen(this)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val battery = pm.isIgnoringBatteryOptimizations(packageName)
        val lines = mutableListOf<String>()
        lines.add(if (prefs.autoOpen) "✅ Abrir ao carregar: ligado" else "⚪ Abrir ao carregar: desligado")
        lines.add(if (overlay) "✅ Aparecer sobre outros apps: permitido" else "⚠️ Falta permitir \"Aparecer sobre outros apps\"")
        lines.add(if (battery) "✅ Bateria: não otimizado" else "⚠️ Bateria: otimizado (a Samsung pode fechar o Tempus)")
        if (prefs.pageMusic || prefs.showNotifs || prefs.showTimer || prefs.alarmButtons)
            lines.add(if (musicAllowed()) "✅ Acesso às notificações: liberado" else "⚠️ Falta liberar o acesso às notificações (\"Tempus - notificações\")")
        status.text = lines.joinToString("\n")
    }

    private fun updateInfos() {
        val n = prefs.photos.split("\n").count { it.isNotBlank() }
        photoInfo.text = if (n == 0) "Nenhuma foto escolhida" else "$n foto(s) escolhida(s) · troca a cada 1 minuto"
        glassInfo.text = if (prefs.glassPhoto.isEmpty()) "Usando degradê da cor escolhida" else "Usando uma foto sua"
        if (::auraInfo.isInitialized) {
            // só aparece quando falta alguma coisa
            val issues = mutableListOf<String>()
            if (prefs.auraKey.isBlank()) issues += "⚠️ falta a chave (em Chave e avançado)"
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) issues += "⚠️ falta permitir o microfone"
            if (prefs.auraImage.isNotBlank()) issues += "usando uma imagem sua no lugar da esfera"
            auraInfo.text = issues.joinToString("\n")
            auraInfo.visibility = if (issues.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e2: Exception) { }
        }
    }

    // ---------- fotos ----------

    @Suppress("DEPRECATION")
    private fun pickImages(req: Int, multiple: Boolean) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        try { startActivityForResult(i, req) } catch (e: Exception) { }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BIND || requestCode == REQ_CONF) {
            val id = pendingWidget
            if (id < 0) return
            if (resultCode != RESULT_OK) {
                try { MesaWidgets.host(this).deleteAppWidgetId(id) } catch (e: Exception) { }
                pendingWidget = -1
                return
            }
            val info = MesaWidgets.info(this, id)
            if (requestCode == REQ_BIND && info?.configure != null) configureWidget(id) else saveWidget(id)
            return
        }
        if (resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (k in 0 until clip.itemCount) uris.add(clip.getItemAt(k).uri)
        } else {
            data.data?.let { uris.add(it) }
        }
        for (u in uris) {
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
        }
        when (requestCode) {
            REQ_GLASS -> uris.firstOrNull()?.let {
                prefs.glassPhoto = it.toString()
                if (Styles.get(prefs.style).kind != Kind.GLASS) prefs.style = 6
            }
            REQ_AURA_IMG -> uris.firstOrNull()?.let { prefs.auraImage = it.toString() }
            REQ_PHOTOS -> if (uris.isNotEmpty()) {
                prefs.photos = uris.joinToString("\n") { it.toString() }
                prefs.pagePhotos = true
            }
        }
        recreate()
    }

    // ---------- linhas de escolha ----------

    private fun buildStyles() {
        styleRow.removeAllViews()
        Styles.all.forEachIndexed { i, st ->
            styleRow.addView(chipView("${i + 1} · ${st.name}", i == prefs.style) {
                prefs.style = i
                buildStyles()
                refresh()
            }.apply { typeface = Fonts.get(this@MainActivity, st) })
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

    private fun buildThemes() {
        themeRow.removeAllViews()
        val list = prefs.themes.split(";").filter { it.count { c -> c == ',' } == 3 }
        list.forEachIndexed { i, t ->
            val parts = t.split(",")
            val st = Styles.get(parts[0].toIntOrNull() ?: 0)
            val v = chipView("★ ${i + 1} · ${st.name}", false) {
                prefs.style = parts[0].toIntOrNull() ?: 0
                prefs.color = parts[1].toIntOrNull() ?: 0
                prefs.customColor = parts[2].toIntOrNull() ?: Color.WHITE
                prefs.opacity = parts[3].toIntOrNull() ?: 100
                recreate()
            }
            v.setOnLongClickListener {
                prefs.themes = list.filterIndexed { j, _ -> j != i }.joinToString(";")
                buildThemes()
                true
            }
            themeRow.addView(v)
        }
        if (list.size < 8) {
            themeRow.addView(chipView("+ Salvar o atual", false) {
                val cur = "${prefs.style},${prefs.color},${prefs.customColor},${prefs.opacity}"
                prefs.themes = (list + cur).joinToString(";")
                buildThemes()
                Toast.makeText(this, "Tema salvo", Toast.LENGTH_SHORT).show()
            })
        }
    }

    // ---------- notificações ----------

    private fun buildNotifModes() {
        notifModeRow.removeAllViews()
        listOf("Só ícone", "Nome", "Completo").forEachIndexed { i, name ->
            notifModeRow.addView(chipView(name, prefs.notifMode == i) { prefs.notifMode = i; buildNotifModes(); buildNotifApps() })
        }
    }

    private fun buildNotifApps() {
        notifAppsBox.removeAllViews()
        val pkgs = LinkedHashSet<String>()
        for (k in listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger")) {
            if (try { packageManager.getApplicationInfo(k, 0); true } catch (e: Exception) { false }) pkgs.add(k)
        }
        pkgs.addAll(prefs.notifSeen.split(",").filter { it.isNotBlank() })
        if (pkgs.isEmpty()) { notifAppsBox.addView(note("Nenhum app ainda.")); return }
        val names = listOf("Oculto", "Só ícone", "Nome", "Completo")
        for (pkg in pkgs.take(25)) {
            val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { continue }
            notifAppsBox.addView(text(label, 15f, Color.WHITE).apply { setPadding(0, dp(8), 0, dp(4)) })
            val row = LinearLayout(this)
            val cur = prefs.appNotifMode(pkg)
            names.forEachIndexed { i, n ->
                val mode = i - 1
                row.addView(chipView(n, cur == mode) { prefs.setAppNotifMode(pkg, mode); buildNotifApps() })
            }
            notifAppsBox.addView(hscroll(row))
        }
    }

    // ---------- widgets ----------

    private fun buildWidgets() {
        widgetsBox.removeAllViews()
        val ids = MesaWidgets.ids(prefs)
        if (ids.isEmpty()) { widgetsBox.addView(note("Nenhum widget escolhido.")); return }
        for (id in ids) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            row.addView(text(MesaWidgets.label(this, MesaWidgets.info(this, id)), 15f, Color.WHITE),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(text("Remover", 14f, Color.rgb(255, 122, 112)).apply {
                setPadding(dp(12), dp(6), 0, dp(6))
                setOnClickListener { MesaWidgets.remove(this@MainActivity, prefs, id); buildWidgets() }
            })
            widgetsBox.addView(row)
        }
    }

    /** Escolher widget: grade com a imagem de prévia de cada um e busca. */
    private fun pickWidget() {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val all = mgr.installedProviders.sortedBy { MesaWidgets.label(this, it).lowercase() }
        if (all.isEmpty()) { Toast.makeText(this, "Nenhum widget encontrado", Toast.LENGTH_SHORT).show(); return }

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), 0) }
        val search = android.widget.EditText(this).apply {
            hint = "🔍 Buscar widget…"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            isSingleLine = true
            textSize = 15f
        }
        box.addView(search)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(ScrollView(this).apply { addView(grid) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.62f).toInt()))

        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Adicionar widget")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .create()

        val density = resources.displayMetrics.densityDpi
        fun render(q: String) {
            grid.removeAllViews()
            val list = if (q.isBlank()) all else all.filter { MesaWidgets.label(this, it).lowercase().contains(q.lowercase()) }
            var row: LinearLayout? = null
            list.forEachIndexed { i, info ->
                if (i % 2 == 0) {
                    row = LinearLayout(this)
                    grid.addView(row, lp(dp(10)))
                }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = rounded(Color.rgb(29, 29, 34), dp(14).toFloat())
                }
                val img = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    background = rounded(Color.rgb(16, 16, 20), dp(10).toFloat())
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
                cell.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)))
                cell.addView(text(MesaWidgets.label(this, info), 12.5f, Color.rgb(200, 200, 200)).apply {
                    maxLines = 2
                    setPadding(0, dp(6), 0, 0)
                })
                cell.setOnClickListener { dialog.dismiss(); chooseWidget(info) }
                val p = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (i % 2 == 0) p.marginEnd = dp(10)
                row?.addView(cell, p)
                // carrega a prévia sem travar a tela
                Thread {
                    val d = try { info.loadPreviewImage(this, density) ?: info.loadIcon(this, density) } catch (e: Exception) { null }
                    img.post { img.setImageDrawable(d) }
                }.start()
            }
            if (list.size % 2 == 1) row?.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            if (list.isEmpty()) grid.addView(note("Nenhum widget encontrado"))
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { render(s?.toString() ?: "") }
        })
        render("")
        dialog.show()
    }

    private fun chooseWidget(info: android.appwidget.AppWidgetProviderInfo) {
        val mgr = android.appwidget.AppWidgetManager.getInstance(this)
        val id = MesaWidgets.host(this).allocateAppWidgetId()
        pendingWidget = id
        if (mgr.bindAppWidgetIdIfAllowed(id, info.provider)) {
            if (info.configure != null) configureWidget(id) else saveWidget(id)
        } else {
            val i = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            try { startActivityForResult(i, REQ_BIND) } catch (e: Exception) {
                Toast.makeText(this, "O Android não deixou usar este widget", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun configureWidget(id: Int) {
        try {
            MesaWidgets.host(this).startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONF, null)
        } catch (e: Exception) {
            saveWidget(id)
        }
    }

    private fun saveWidget(id: Int) {
        MesaWidgets.add(prefs, id)
        pendingWidget = -1
        buildWidgets()
        Toast.makeText(this, "Widget adicionado à Mesa", Toast.LENGTH_SHORT).show()
    }

    // ---------- Aura ----------

    private fun buildVoices() {
        voiceRow.removeAllViews()
        listOf(
            "Kore" to "firme e clara", "Aoede" to "leve e suave", "Leda" to "jovem e animada",
            "Zephyr" to "luminosa e calma", "Puck" to "masculina, animada", "Charon" to "masculina, informativa",
        ).forEach { (v, desc) ->
            val sel = prefs.auraVoice == v
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(12), dp(8))
                background = rounded(if (sel) Color.rgb(58, 45, 122) else chip, dp(16).toFloat())
            }
            val play = TextView(this).apply {
                text = "▶"; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
                contentDescription = "Ouvir a voz $v"
            }
            play.setOnClickListener {
                play.text = "…"
                VoiceSample.play(this, v) { err ->
                    play.text = "▶"
                    if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                }
            }
            row.addView(play, LinearLayout.LayoutParams(dp(34), dp(34)))
            row.addView(text("$v\n$desc" + if (sel) " · escolhida" else "", 15f, Color.WHITE).apply {
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener { prefs.auraVoice = v; buildVoices() }
            voiceRow.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
    }

    private fun buildRainbow() {
        rainbowRow.removeAllViews()
        Palette.RAINBOW_NAMES.forEachIndexed { i, name ->
            val t = chipView(name, prefs.rainbowPalette == i) {
                prefs.rainbowPalette = i
                if (Styles.get(prefs.style).kind != Kind.RAINBOW) prefs.style = 10
                buildRainbow(); buildStyles(); refresh()
            }
            rainbowRow.addView(t)
        }
    }

    /** Lista as agendas do celular para escolher quais aparecem. */
    private fun buildCalendars() {
        calBox.removeAllViews()
        if (!prefs.pageAgenda) return
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            calBox.addView(note("Permita o acesso à agenda para escolher quais aparecem."))
            return
        }
        val cals = Calendars.list(this)
        if (cals.isEmpty()) {
            calBox.addView(note("Nenhuma agenda sincronizada no celular. Ative a sincronização da agenda na sua conta Google/Samsung."))
            return
        }
        calBox.addView(note("Contas que aparecem na agenda (toque no número para escolher agendas):"))
        val hidden = prefs.hiddenCalendars.split(",").mapNotNull { it.trim().toLongOrNull() }.toMutableSet()
        fun save() { prefs.hiddenCalendars = hidden.joinToString(",") }
        // agrupa por conta; agendas sem e-mail (aniversários, Wallet) ficam em "Do celular"
        val groups = cals.groupBy { if (it.account.contains("@")) it.account else "" }
            .toList().sortedBy { (acc, _) -> if (acc.isEmpty()) "~" else acc }
        for ((acc, list) in groups) {
            val title = if (acc.isEmpty()) "Do celular (aniversários, Wallet…)" else acc.substringBefore("@") +
                if (acc.endsWith("@gmail.com")) "" else " · " + acc.substringAfter("@")
            val sub = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(16), 0, 0, 0) }
            val count = note("")
            val subToggles = mutableListOf<Switch>()
            fun updateCount() {
                val on = list.count { it.id !in hidden }
                count.text = (if (on == 0) "desligada" else "$on de ${list.size} agendas") + if (sub.visibility == View.VISIBLE) " ▾" else " ▸"
            }
            val accToggle = toggle(title, list.any { it.id !in hidden }) { on ->
                list.forEach { if (on) hidden.remove(it.id) else hidden.add(it.id) }
                save()
                subToggles.forEach { it.isChecked = on }
                updateCount()
            }
            calBox.addView(accToggle)
            count.setPadding(0, 0, 0, dp(6))
            count.setOnClickListener { sub.visibility = if (sub.visibility == View.VISIBLE) View.GONE else View.VISIBLE; updateCount() }
            calBox.addView(count)
            for (c in list) {
                val t = toggle(c.name, c.id !in hidden) { on ->
                    if (on) hidden.remove(c.id) else hidden.add(c.id)
                    save(); updateCount()
                }
                subToggles += t
                sub.addView(t)
            }
            calBox.addView(sub)
            updateCount()
        }
        calBox.addView(note("Feriados que aparecem em mais de uma conta são mostrados uma vez só."))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAL) buildCalendars()
        if (requestCode == REQ_MIC) updateInfos()
    }

    private fun buildNight() {
        nightRow.removeAllViews()
        listOf("Desligado", "Por horário (22h às 6h)", "Sensor de luz").forEachIndexed { i, name ->
            nightRow.addView(chipView(name, prefs.nightMode == i) {
                prefs.nightMode = i
                buildNight()
            })
        }
    }

    // ---------- pequenos ajudantes de layout ----------

    private fun chipView(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 16f
        t.setPadding(dp(16), dp(10), dp(16), dp(10))
        t.background = rounded(if (selected) accent else chip, dp(22).toFloat())
        t.setOnClickListener { onClick() }
        val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        p.marginEnd = dp(8)
        t.layoutParams = p
        return t
    }

    private fun hscroll(v: View): HorizontalScrollView = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(v)
    }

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

    private fun note(s: String): TextView = text(s, 14f, muted).apply { setPadding(0, dp(2), 0, dp(6)) }

    private fun header(s: String): TextView {
        val t = text(s, 20f, Color.WHITE)
        t.setPadding(0, dp(18), 0, dp(14))
        t.tag = "hdr:$s"
        return t
    }

    private fun section(s: String): TextView {
        val t = text(s, 17f, Color.WHITE)
        t.setPadding(0, dp(18), 0, dp(8))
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

    private fun smallButton(label: String, onClick: () -> Unit): TextView {
        val t = chipView(label, false, onClick)
        (t.layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        return t
    }

    companion object {
        private const val REQ_GLASS = 11
        private const val REQ_PHOTOS = 12
        private const val REQ_CAL = 13
        private const val REQ_NOTIF = 14
        private const val REQ_CALLS = 15
        private const val REQ_MIC = 16
        private const val REQ_AURA_IMG = 17
        private const val REQ_BIND = 18
        private const val REQ_CONF = 19
    }
}
