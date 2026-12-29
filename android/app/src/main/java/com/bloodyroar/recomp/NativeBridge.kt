package com.bloodyroar.recomp

import android.content.res.AssetManager
import android.view.Surface

object NativeBridge {
    private var loaded = false

    fun loadRegion(region: String) {
        if (loaded) return
        val lib = when (region.lowercase()) {
            "eur" -> "bloodyroar_eur"
            "jpn" -> "bloodyroar_jpn"
            else -> "bloodyroar_usa"
        }
        System.loadLibrary(lib)
        loaded = true
    }

    @JvmStatic external fun nativeInit(assetManager: AssetManager, filesDir: String, externalDir: String, gamePath: String)
    @JvmStatic external fun nativeOnSurfaceCreated(surface: Surface)
    @JvmStatic external fun nativeOnSurfaceChanged(width: Int, height: Int)
    @JvmStatic external fun nativeOnSurfaceDestroyed()
    @JvmStatic external fun nativeOnPause()
    @JvmStatic external fun nativeOnResume()

    @JvmStatic external fun nativeSetTouchPad(
        buttons: Int,
        analog: ByteArray,
        lx: Int,
        ly: Int,
        rx: Int,
        ry: Int
    )

    @JvmStatic external fun nativeSetGamepad(
        port: Int,
        connected: Boolean,
        buttons: Int,
        analog: ByteArray,
        lx: Int,
        ly: Int,
        rx: Int,
        ry: Int
    )

    @JvmStatic external fun nativeOnImGuiTouch(x: Float, y: Float, down: Boolean)

    @JvmStatic external fun nativeApplySettings(
        renderPercent: Int,
        aspectMode: Int,
        aaMode: Int,
        aniso: Int,
        volumePct: Int,
        language: Int
    )

    @JvmStatic external fun nativeGetFps(): Float
    @JvmStatic external fun nativeSyncOverlayFromUi(fpsPos: Int, opacityPct: Int, scalePct: Int)
    @JvmStatic external fun nativePollOverlayUpdates(): IntArray
}
