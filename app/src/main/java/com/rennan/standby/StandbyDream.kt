package com.rennan.standby

import android.service.dreams.DreamService

/**
 * Protetor de tela do Android. Depois de escolhido em
 * Configurações → Tela → Protetor de tela, abre sozinho ao carregar.
 */
class StandbyDream : DreamService() {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        setContentView(ClockView(this))
    }
}
