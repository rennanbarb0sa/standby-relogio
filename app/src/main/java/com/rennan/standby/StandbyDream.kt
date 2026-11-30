package com.rennan.standby

import android.service.dreams.DreamService

/**
 * Protetor de tela do Android (onde a One UI ainda oferece essa opção).
 */
class StandbyDream : DreamService() {
    private var light: LightWatcher? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val clock = ClockView(this)
        setContentView(clock)
        light = LightWatcher(this) { clock.invalidate() }.also { it.start() }
    }

    override fun onDetachedFromWindow() {
        light?.stop()
        super.onDetachedFromWindow()
    }
}
