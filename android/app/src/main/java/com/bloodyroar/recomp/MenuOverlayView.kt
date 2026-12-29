package com.bloodyroar.recomp

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * In-game Bloody Roar Extreme style EXTRA SETTINGS page ("by Bromurok").
 * Works across USA, EUR, and JPN at any time during gameplay or menus.
 */
class MenuOverlayView(
    context: Context,
    private val touchView: TouchControlsView,
    private val region: String,
    private val onClose: () -> Unit
) : FrameLayout(context) {

    private val prefs = context.getSharedPreferences(LauncherActivity.PREFS_NAME, Context.MODE_PRIVATE)

    var menuLang = prefs.getString("menu_lang", "es") ?: "es"
    var gameLang = prefs.getInt("game_lang", 5)
    var renderPercent = prefs.getInt("render_percent", 100)
    var aspectMode = prefs.getInt("aspect_mode", 1)
    var fpsPos = prefs.getInt("fps_pos", 0)
    var aaMode = prefs.getInt("aa_mode", 1)
    var screenFilter = prefs.getInt("screen_filter", 0)
    var anisoIdx = prefs.getInt("aniso_idx", 0)
    var touchOpacity = prefs.getInt("touch_opacity", 80)
    var touchScale = prefs.getInt("touch_scale", 100)
    var audioVolume = prefs.getInt("audio_volume", 100)

    private val anisoVals = intArrayOf(0, 2, 4, 8, 16)
    private val aaNames = arrayOf("OFF", "FXAA", "SSAA")
    private val filterNames = arrayOf("OFF", "SHARPEN", "VIVID", "SCANLINES", "CRT", "HDR")
    private val langVals = intArrayOf(5, 1, 2, 4, 3, 6)
    private val langNames = arrayOf("ESPANOL", "ENGLISH", "JAPANESE", "FRANCAIS", "DEUTSCH", "ITALIANO")

    private var savedGameLang = gameLang
    private var selectedIndex = 0
    private var descTextView: TextView? = null
    private var scrollViewRef: ScrollView? = null
    private val rowViews = mutableListOf<RowHolder>()
    private val hidePreviewRunnable = Runnable {
        if (visibility == View.VISIBLE && !touchView.editLayoutMode) {
            touchView.visibility = View.GONE
        }
    }

    private fun previewTouchBriefly() {
        removeCallbacks(hidePreviewRunnable)
        touchView.visibility = View.VISIBLE
        touchView.invalidate()
        postDelayed(hidePreviewRunnable, 1500L)
    }

    private data class RowHolder(
        val container: LinearLayout,
        val labelView: TextView,
        val valueView: TextView,
        val description: String,
        val onStep: ((Int) -> Unit)? = null,
        val onActivate: (() -> Unit)? = null
    )

    init {
        setBackgroundColor(Color.argb(120, 6, 4, 16))
        isClickable = true
        isFocusable = true
        applyToNativeAndTouch()
        rebuildUi()
    }

    private fun isEs() = menuLang == "es"
    private fun tr(es: String, en: String) = if (isEs()) es else en

    private fun closeMenu() {
        removeCallbacks(hidePreviewRunnable)
        applyToNativeAndTouch()
        visibility = View.GONE
        touchView.visibility = View.VISIBLE
        onClose()
    }

    fun applyToNativeAndTouch() {
        touchView.controlsOpacity = touchOpacity
        touchView.controlsScale = touchScale
        touchView.fpsPosition = fpsPos

        val effectivePct = if (aaMode == 2) (renderPercent * 125 / 100).coerceAtMost(200) else renderPercent
        NativeBridge.nativeApplySettings(
            effectivePct,
            aspectMode,
            aaMode,
            anisoVals[anisoIdx.coerceIn(0, anisoVals.lastIndex)],
            audioVolume,
            gameLang
        )
        prefs.edit()
            .putString("menu_lang", menuLang)
            .putInt("game_lang", gameLang)
            .putInt("render_percent", renderPercent)
            .putInt("aspect_mode", aspectMode)
            .putInt("fps_pos", fpsPos)
            .putInt("aa_mode", aaMode)
            .putInt("screen_filter", screenFilter)
            .putInt("aniso_idx", anisoIdx)
            .putInt("touch_opacity", touchOpacity)
            .putInt("touch_scale", touchScale)
            .putInt("audio_volume", audioVolume)
            .apply()
    }

    private fun updateSelection(idx: Int) {
        selectedIndex = idx.coerceIn(0, (rowViews.size - 1).coerceAtLeast(0))
        rowViews.forEachIndexed { i, row ->
            val sel = (i == selectedIndex)
            val color = if (sel) Color.parseColor("#FFFF88") else Color.parseColor("#9898A8")
            row.labelView.setTextColor(color)
            row.valueView.setTextColor(if (sel) Color.parseColor("#FFBB33") else Color.parseColor("#B0B0BE"))
            row.container.setBackgroundColor(if (sel) Color.argb(45, 255, 175, 36) else Color.TRANSPARENT)
            if (sel) {
                row.labelView.setShadowLayer(8f, 0f, 0f, Color.argb(180, 255, 170, 34))
                descTextView?.text = row.description
                scrollViewRef?.post {
                    val sv = scrollViewRef ?: return@post
                    val top = row.container.top
                    val bottom = row.container.bottom
                    if (top < sv.scrollY) {
                        sv.smoothScrollTo(0, top)
                    } else if (bottom > sv.scrollY + sv.height) {
                        sv.smoothScrollTo(0, bottom - sv.height)
                    }
                }
            } else {
                row.labelView.setShadowLayer(0f, 0f, 0f, 0)
            }
        }
    }

    fun handleKey(keyCode: Int): Boolean {
        if (rowViews.isEmpty()) return false
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                val next = if (selectedIndex <= 0) rowViews.lastIndex else selectedIndex - 1
                updateSelection(next)
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                val next = if (selectedIndex >= rowViews.lastIndex) 0 else selectedIndex + 1
                updateSelection(next)
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                rowViews[selectedIndex].onStep?.invoke(-1)
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                rowViews[selectedIndex].onStep?.invoke(1)
                return true
            }
            android.view.KeyEvent.KEYCODE_BUTTON_A,
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_DPAD_CENTER -> {
                val r = rowViews[selectedIndex]
                r.onActivate?.invoke() ?: r.onStep?.invoke(1)
                return true
            }
            android.view.KeyEvent.KEYCODE_BUTTON_B,
            android.view.KeyEvent.KEYCODE_BACK -> {
                closeMenu()
                return true
            }
        }
        return false
    }

    private fun rebuildUi() {
        val prevScrollY = scrollViewRef?.scrollY ?: 0
        removeAllViews()
        rowViews.clear()

        val dp = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setPadding((36 * dp).toInt(), (18 * dp).toInt(), (36 * dp).toInt(), (14 * dp).toInt())
        }

        // Top Header (Bloody Roar Extreme Cyan Title + by Bromurok)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        val titleTv = TextView(context).apply {
            text = tr("AJUSTES EXTRA", "EXTRA SETTINGS")
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#48B8FF"))
            setShadowLayer(12f, 0f, 0f, Color.argb(190, 40, 140, 255))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val creditTv = TextView(context).apply {
            text = "BY BROMUROK"
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#8B9BB8"))
            setPadding(0, 0, (14 * dp).toInt(), 0)
        }
        val closePill = TextView(context).apply {
            text = tr("CERRAR", "CLOSE")
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.10f
            setTextColor(Color.WHITE)
            setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 12, 18, 32))
                cornerRadius = 6 * dp
                setStroke((1.2f * dp).toInt(), Color.parseColor("#FFAA22"))
            }
            setOnClickListener { closeMenu() }
        }
        header.addView(titleTv)
        header.addView(creditTv)
        header.addView(closePill)
        root.addView(header)

        // Subtle cyan divider line
        root.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1.5f * dp).toInt()).apply {
                bottomMargin = (6 * dp).toInt()
            }
            setBackgroundColor(Color.argb(110, 64, 180, 255))
        })

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        scrollViewRef = scroll
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val aspectNames = if (isEs()) arrayOf("COMPLETA", "16:9", "4:3") else arrayOf("FULL", "16:9", "4:3")
        val fpsNames = if (isEs()) arrayOf("OFF", "ARRIBA IZQ", "ARRIBA DER", "ABAJO IZQ", "ABAJO DER")
        else arrayOf("OFF", "TOP LEFT", "TOP RIGHT", "BOT LEFT", "BOT RIGHT")
        val anisoNames = arrayOf("OFF", "2X", "4X", "8X", "16X")

        fun addSettingRow(
            label: String,
            initialValue: String,
            desc: String,
            onStep: (dir: Int, valView: TextView) -> Unit
        ) {
            val idx = rowViews.size
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((8 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
            }
            val lblTv = TextView(context).apply {
                text = label
                textSize = 15.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.08f
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val prevBtn = TextView(context).apply {
                text = "<"
                textSize = 18f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(Color.parseColor("#CBD5E1"))
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                gravity = Gravity.CENTER
                minWidth = (44 * dp).toInt()
                setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            }
            val valTv = TextView(context).apply {
                text = initialValue
                textSize = 15.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                minWidth = (115 * dp).toInt()
            }
            val nextBtn = TextView(context).apply {
                text = ">"
                textSize = 18f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(Color.parseColor("#CBD5E1"))
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                gravity = Gravity.CENTER
                minWidth = (44 * dp).toInt()
                setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            }

            prevBtn.setOnClickListener {
                updateSelection(idx)
                onStep(-1, valTv)
            }
            nextBtn.setOnClickListener {
                updateSelection(idx)
                onStep(1, valTv)
            }
            row.setOnClickListener {
                updateSelection(idx)
                onStep(1, valTv)
            }

            row.addView(lblTv)
            row.addView(prevBtn)
            row.addView(valTv)
            row.addView(nextBtn)
            list.addView(row)
            rowViews.add(RowHolder(row, lblTv, valTv, desc, onStep = { d -> onStep(d, valTv) }))
        }

        fun addActionRow(label: String, desc: String, onClick: () -> Unit) {
            val idx = rowViews.size
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((8 * dp).toInt(), (9 * dp).toInt(), (8 * dp).toInt(), (9 * dp).toInt())
            }
            val lblTv = TextView(context).apply {
                text = label
                textSize = 15.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.08f
                setShadowLayer(4f, 1f, 1f, Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val dummyVal = TextView(context).apply {
                text = ""
            }
            row.setOnClickListener {
                updateSelection(idx)
                onClick()
            }
            row.addView(lblTv)
            row.addView(dummyVal)
            list.addView(row)
            rowViews.add(RowHolder(row, lblTv, dummyVal, desc, onActivate = onClick))
        }

        addSettingRow(
            tr("IDIOMA DEL MENU", "MENU LANGUAGE"),
            if (isEs()) "ESPANOL" else "ENGLISH",
            tr("Cambia el idioma de este menu.", "Change the language of this menu.")
        ) { _, _ ->
            menuLang = if (isEs()) "en" else "es"
            applyToNativeAndTouch()
            rebuildUi()
        }

        addSettingRow(
            tr("RESOLUCION", "RESOLUTION"),
            "$renderPercent%",
            tr("Escala de resolucion interna (20% - 200%).", "Internal render resolution scale (20% - 200%).")
        ) { dir, valTv ->
            renderPercent += dir * 10
            if (renderPercent > 200) renderPercent = 20
            if (renderPercent < 20) renderPercent = 200
            valTv.text = "$renderPercent%"
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("RELACION DE ASPECTO", "ASPECT RATIO"),
            aspectNames[aspectMode],
            tr("Relacion de aspecto de pantalla (COMPLETA / 16:9 / 4:3).", "Screen aspect ratio (FULL / 16:9 / 4:3).")
        ) { dir, valTv ->
            aspectMode = (aspectMode + dir + aspectNames.size) % aspectNames.size
            valTv.text = aspectNames[aspectMode]
            applyToNativeAndTouch()
        }

        addSettingRow(
            "ANTI-ALIASING",
            aaNames[aaMode],
            tr("Suavizado de bordes (OFF / FXAA / SSAA).", "Edge anti-aliasing mode (OFF / FXAA / SSAA).")
        ) { dir, valTv ->
            aaMode = (aaMode + dir + aaNames.size) % aaNames.size
            valTv.text = aaNames[aaMode]
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("FILTRO DE PANTALLA", "SCREEN FILTER"),
            filterNames[screenFilter],
            tr("Filtro visual de pantalla.", "Screen post-processing filter.")
        ) { dir, valTv ->
            screenFilter = (screenFilter + dir + filterNames.size) % filterNames.size
            valTv.text = filterNames[screenFilter]
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("FILTRADO ANISOTROPICO", "ANISOTROPIC"),
            anisoNames[anisoIdx],
            tr("Filtrado anisotropico de texturas.", "Anisotropic texture filtering.")
        ) { dir, valTv ->
            anisoIdx = (anisoIdx + dir + anisoNames.size) % anisoNames.size
            valTv.text = anisoNames[anisoIdx]
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("VOLUMEN DE AUDIO", "AUDIO VOLUME"),
            "$audioVolume%",
            tr("Volumen general de audio.", "Master audio volume.")
        ) { dir, valTv ->
            audioVolume = (audioVolume + dir * 10).coerceIn(0, 100)
            valTv.text = "$audioVolume%"
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("CONTADOR FPS", "FPS OVERLAY"),
            fpsNames[fpsPos],
            tr("Posicion del contador de FPS y memoria.", "FPS and memory overlay position.")
        ) { dir, valTv ->
            fpsPos = (fpsPos + dir + fpsNames.size) % fpsNames.size
            valTv.text = fpsNames[fpsPos]
            applyToNativeAndTouch()
        }

        addSettingRow(
            tr("OPACIDAD TACTIL", "TOUCH OPACITY"),
            "$touchOpacity%",
            tr("Transparencia de los controles tactiles.", "Touch controls opacity.")
        ) { dir, valTv ->
            touchOpacity = (touchOpacity + dir * 5).coerceIn(15, 100)
            valTv.text = "$touchOpacity%"
            applyToNativeAndTouch()
            previewTouchBriefly()
        }

        addSettingRow(
            tr("TAMANO TACTIL", "TOUCH SIZE"),
            "$touchScale%",
            tr("Tamano de los botones en pantalla.", "On-screen touch button size.")
        ) { dir, valTv ->
            touchScale = (touchScale + dir * 5).coerceIn(60, 150)
            valTv.text = "$touchScale%"
            applyToNativeAndTouch()
            previewTouchBriefly()
        }

        if (region.equals("eur", ignoreCase = true)) {
            var langIdx = langVals.indexOf(gameLang).let { if (it < 0) 0 else it }
            addSettingRow(
                tr("IDIOMA DEL JUEGO", "GAME LANGUAGE"),
                langNames[langIdx],
                tr("Idioma del juego PAL (requiere reiniciar).", "PAL game language (restart required).")
            ) { dir, valTv ->
                langIdx = (langIdx + dir + langVals.size) % langVals.size
                gameLang = langVals[langIdx]
                valTv.text = langNames[langIdx]
                applyToNativeAndTouch()
                if (gameLang != savedGameLang) {
                    descTextView?.text = tr(
                        "Idioma guardado. Reinicia el juego para aplicarlo.",
                        "Language saved. Restart the game to apply."
                    )
                }
            }
        }

        addActionRow(
            tr("EDITAR CONTROLES", "EDIT TOUCH LAYOUT"),
            tr("Mueve los botones tactiles a tu gusto.", "Drag touch buttons to customize layout.")
        ) {
            removeCallbacks(hidePreviewRunnable)
            applyToNativeAndTouch()
            visibility = View.GONE
            touchView.visibility = View.VISIBLE
            touchView.editLayoutMode = true
        }

        addActionRow(
            tr("RESTAURAR CONTROLES", "RESET TOUCH LAYOUT"),
            tr("Restaura la posicion original de los controles.", "Reset touch controls to default positions.")
        ) {
            touchView.resetCustomPositions()
        }

        addActionRow(
            tr("VOLVER", "BACK"),
            tr("Volver al juego.", "Return to game.")
        ) {
            closeMenu()
        }

        scroll.addView(list)
        root.addView(scroll)

        // Bottom description bar (like Bloody Roar Extreme)
        val descBar = TextView(context).apply {
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#E6E6F0"))
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(180, 0, 0, 10))
                setStroke((1f * dp).toInt(), Color.argb(70, 64, 180, 255))
            }
        }
        descTextView = descBar
        root.addView(descBar)

        addView(root)
        updateSelection(selectedIndex)
        if (prevScrollY > 0) {
            scroll.post { scroll.scrollTo(0, prevScrollY) }
        }
    }
}
