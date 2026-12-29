package com.bloodyroar.recomp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Debug
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Global, resolution-independent on-screen controller overlay.
 * Supports dynamic opacity, size scaling, drag-to-edit layout, and FPS/stats overlay.
 */
class TouchControlsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val BTN_DPAD_UP = 1 shl 0
        const val BTN_DPAD_DOWN = 1 shl 1
        const val BTN_DPAD_LEFT = 1 shl 2
        const val BTN_DPAD_RIGHT = 1 shl 3
        const val BTN_START = 1 shl 4
        const val BTN_BACK = 1 shl 5

        const val IDX_A = 0
        const val IDX_B = 1
        const val IDX_X = 2
        const val IDX_Y = 3
        const val IDX_RB = 4
        const val IDX_LB = 5
        const val IDX_LT = 6
        const val IDX_RT = 7

        private const val PREF_LAYOUT = "bloodyroar_touch_layout"
    }

    private data class CircleBtn(
        val id: String,
        val label: String,
        val subLabel: String = "",
        var cx: Float = 0f,
        var cy: Float = 0f,
        var r: Float = 0f,
        val color: Int,
        val isBit: Boolean = false,
        val code: Int = 0,
        var pressed: Boolean = false,
        var customNormX: Float = -1f,
        var customNormY: Float = -1f
    )

    private data class PillBtn(
        val id: String,
        val label: String,
        val rect: RectF = RectF(),
        val isBit: Boolean = false,
        val code: Int = 0,
        var pressed: Boolean = false
    )

    private val buttons = listOf(
        CircleBtn("Y", "Y", subLabel = "GUARD", color = Color.argb(185, 240, 195, 50), code = IDX_Y),
        CircleBtn("X", "X", subLabel = "PUNCH", color = Color.argb(185, 65, 145, 245), code = IDX_X),
        CircleBtn("B", "B", subLabel = "BEAST", color = Color.argb(185, 235, 75, 75), code = IDX_B),
        CircleBtn("A", "A", subLabel = "KICK", color = Color.argb(185, 75, 205, 105), code = IDX_A),

        CircleBtn("LB", "LB", color = Color.argb(165, 180, 180, 195), code = IDX_LB),
        CircleBtn("LT", "LT", color = Color.argb(165, 150, 150, 165), code = IDX_LT),
        CircleBtn("RB", "RB", color = Color.argb(165, 180, 180, 195), code = IDX_RB),
        CircleBtn("RT", "RT", color = Color.argb(165, 150, 150, 165), code = IDX_RT),

        CircleBtn("UP", "▲", color = Color.argb(165, 140, 148, 168), isBit = true, code = BTN_DPAD_UP),
        CircleBtn("DN", "▼", color = Color.argb(165, 140, 148, 168), isBit = true, code = BTN_DPAD_DOWN),
        CircleBtn("LF", "◀", color = Color.argb(165, 140, 148, 168), isBit = true, code = BTN_DPAD_LEFT),
        CircleBtn("RT_D", "▶", color = Color.argb(165, 140, 148, 168), isBit = true, code = BTN_DPAD_RIGHT)
    )

    private val pills = listOf(
        PillBtn("MENU", "MENU"),
        PillBtn("HIDE", "HIDE"),
        PillBtn("GAME", "GAME"),
        PillBtn("START", "START", isBit = true, code = BTN_START)
    )

    var onMenuClicked: (() -> Unit)? = null
    var onChangeGameClicked: (() -> Unit)? = null

    private val pointerMap = mutableMapOf<Int, String>()
    private var draggingBtn: CircleBtn? = null
    private var dragOffX = 0f
    private var dragOffY = 0f

    private var insetLeft = 0f
    private var insetRight = 0f
    private var insetTop = 0f
    private var insetBottom = 0f
    private var labelTextSize = 32f

    var controlsVisible = true
        set(value) {
            field = value
            invalidate()
        }

    var controlsOpacity = 80
        set(value) {
            field = value.coerceIn(15, 100)
            invalidate()
        }

    var controlsScale = 100
        set(value) {
            field = value.coerceIn(60, 150)
            layoutControls(width.toFloat(), height.toFloat())
        }

    var fpsPosition = 0 // 0=OFF, 1=TL, 2=TR, 3=BL, 4=BR
        set(value) {
            field = value.coerceIn(0, 4)
            invalidate()
        }

    var editLayoutMode = false
        set(value) {
            field = value
            draggingBtn = null
            invalidate()
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(190, 255, 255, 255)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4ADE80")
        isFakeBoldText = true
    }
    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 12, 14, 20)
        style = Paint.Style.FILL
    }

    private var lastOverlayEpoch = -1

    private val fpsTicker = object : Runnable {
        override fun run() {
            try {
                val u = NativeBridge.nativePollOverlayUpdates()
                if (u.size >= 4) {
                    if (lastOverlayEpoch == -1) {
                        lastOverlayEpoch = u[0]
                        NativeBridge.nativeSyncOverlayFromUi(fpsPosition, controlsOpacity, controlsScale)
                    } else if (u[0] != lastOverlayEpoch) {
                        lastOverlayEpoch = u[0]
                        fpsPosition = u[1]
                        controlsOpacity = u[2]
                        controlsScale = u[3]
                        context.getSharedPreferences(LauncherActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putInt("fps_pos", fpsPosition)
                            .putInt("touch_opacity", controlsOpacity)
                            .putInt("touch_scale", controlsScale)
                            .apply()
                    }
                }
            } catch (_: Throwable) {}
            if (fpsPosition != 0) invalidate()
            postDelayed(this, 300)
        }
    }

    init {
        isClickable = true
        isFocusable = false
        loadCustomPositions()
        postDelayed(fpsTicker, 500)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(fpsTicker)
        super.onDetachedFromWindow()
    }

    fun resetCustomPositions() {
        val prefs = context.getSharedPreferences(PREF_LAYOUT, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        for (b in buttons) {
            b.customNormX = -1f
            b.customNormY = -1f
        }
        layoutControls(width.toFloat(), height.toFloat())
    }

    private fun saveCustomPositions() {
        val ed = context.getSharedPreferences(PREF_LAYOUT, Context.MODE_PRIVATE).edit()
        for (b in buttons) {
            if (b.customNormX >= 0f && b.customNormY >= 0f) {
                ed.putFloat("${b.id}_x", b.customNormX)
                ed.putFloat("${b.id}_y", b.customNormY)
            }
        }
        ed.apply()
    }

    private fun loadCustomPositions() {
        val prefs = context.getSharedPreferences(PREF_LAYOUT, Context.MODE_PRIVATE)
        for (b in buttons) {
            b.customNormX = prefs.getFloat("${b.id}_x", -1f)
            b.customNormY = prefs.getFloat("${b.id}_y", -1f)
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cutout = insets.displayCutout
            if (cutout != null) {
                insetLeft = cutout.safeInsetLeft.toFloat()
                insetRight = cutout.safeInsetRight.toFloat()
                insetTop = cutout.safeInsetTop.toFloat()
                insetBottom = cutout.safeInsetBottom.toFloat()
            }
        }
        layoutControls(width.toFloat(), height.toFloat())
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutControls(w.toFloat(), h.toFloat())
    }

    private fun layoutControls(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val safeL = insetLeft + w * 0.03f
        val safeR = w - insetRight - w * 0.03f
        val safeT = max(insetTop, h * 0.03f)
        val safeB = h - max(insetBottom, h * 0.04f)
        val safeW = safeR - safeL
        val safeH = safeB - safeT

        val scaleMul = controlsScale / 100f
        val unit = min(safeW, safeH)
        val btnR = (unit * 0.095f * scaleMul).coerceIn(36f, 130f)
        val dpadR = (unit * 0.092f * scaleMul).coerceIn(36f, 125f)
        val shoulderR = (unit * 0.072f * scaleMul).coerceIn(30f, 100f)
        labelTextSize = btnR * 0.62f
        strokePaint.strokeWidth = max(2.2f, unit * 0.0045f)

        val dpadSpread = dpadR * 2.10f
        val diamondSpread = btnR * 2.10f
        val mainY = safeB - max(dpadSpread + dpadR, diamondSpread + btnR) - unit * 0.03f

        val dpadCx = safeL + dpadSpread + dpadR + unit * 0.02f
        val dpadCy = mainY
        findBtn("UP").apply { cx = dpadCx; cy = dpadCy - dpadSpread; r = dpadR }
        findBtn("DN").apply { cx = dpadCx; cy = dpadCy + dpadSpread; r = dpadR }
        findBtn("LF").apply { cx = dpadCx - dpadSpread; cy = dpadCy; r = dpadR }
        findBtn("RT_D").apply { cx = dpadCx + dpadSpread; cy = dpadCy; r = dpadR }

        val diamondCx = safeR - diamondSpread - btnR - unit * 0.02f
        val diamondCy = mainY
        findBtn("Y").apply { cx = diamondCx; cy = diamondCy - diamondSpread; r = btnR }
        findBtn("A").apply { cx = diamondCx; cy = diamondCy + diamondSpread; r = btnR }
        findBtn("X").apply { cx = diamondCx - diamondSpread; cy = diamondCy; r = btnR }
        findBtn("B").apply { cx = diamondCx + diamondSpread; cy = diamondCy; r = btnR }

        val shY = safeT + shoulderR + unit * 0.02f
        val shGap = shoulderR * 2.75f
        findBtn("LT").apply { cx = safeL + shoulderR * 1.15f; cy = shY; r = shoulderR }
        findBtn("LB").apply { cx = safeL + shoulderR * 1.15f + shGap; cy = shY; r = shoulderR }
        findBtn("RT").apply { cx = safeR - shoulderR * 1.15f; cy = shY; r = shoulderR }
        findBtn("RB").apply { cx = safeR - shoulderR * 1.15f - shGap; cy = shY; r = shoulderR }

        for (b in buttons) {
            if (b.customNormX >= 0f && b.customNormY >= 0f) {
                b.cx = b.customNormX * w
                b.cy = b.customNormY * h
            }
        }

        val pillW = (unit * 0.145f).coerceIn(82f, 175f)
        val pillH = (unit * 0.068f).coerceIn(38f, 72f)
        val pillGap = unit * 0.02f
        val totalPillsW = pillW * pills.size + pillGap * (pills.size - 1)
        val startX = (safeL + safeR - totalPillsW) * 0.5f
        val pillY = safeT + unit * 0.015f
        pills.forEachIndexed { idx, p ->
            val left = startX + idx * (pillW + pillGap)
            p.rect.set(left, pillY, left + pillW, pillY + pillH)
        }

        invalidate()
    }

    private fun findBtn(id: String) = buttons.first { it.id == id }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val alphaMul = controlsOpacity / 100f

        if (editLayoutMode) {
            fillPaint.color = Color.argb(180, 14, 18, 28)
            val bannerR = RectF(width * 0.22f, height * 0.44f, width * 0.78f, height * 0.56f)
            canvas.drawRoundRect(bannerR, 24f, 24f, fillPaint)
            canvas.drawRoundRect(bannerR, 24f, 24f, strokePaint)
            textPaint.textSize = (min(width, height) * 0.042f).coerceIn(22f, 44f)
            textPaint.color = Color.parseColor("#FACC15")
            canvas.drawText("MODO EDICIÓN: Arrastra los botones  •  Toca MENU para guardar", bannerR.centerX(),
                bannerR.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
        }

        // Always draw HIDE/PAD and MENU pills
        drawPill(canvas, pills[0], pills[0].label, alphaMul)
        drawPill(canvas, pills[1], if (controlsVisible) "HIDE" else "PAD", alphaMul)

        if (controlsVisible || editLayoutMode) {
            drawPill(canvas, pills[2], pills[2].label, alphaMul)
            drawPill(canvas, pills[3], pills[3].label, alphaMul)

            textPaint.textSize = labelTextSize
            for (b in buttons) {
                val r = Color.red(b.color)
                val g = Color.green(b.color)
                val bl = Color.blue(b.color)
                val fillA = if (b.pressed) 210 else (85 * alphaMul).toInt().coerceIn(22, 160)
                fillPaint.color = if (b.pressed) Color.argb(fillA, r, g, bl) else Color.argb(fillA, 10, 14, 24)
                canvas.drawCircle(b.cx, b.cy, b.r, fillPaint)

                val ringA = if (b.pressed) 255 else (210 * alphaMul).toInt().coerceIn(60, 255)
                strokePaint.color = Color.argb(ringA, r, g, bl)
                canvas.drawCircle(b.cx, b.cy, b.r, strokePaint)

                textPaint.color = Color.WHITE
                textPaint.alpha = (255 * alphaMul).toInt().coerceIn(80, 255)
                if (b.subLabel.isNotEmpty()) {
                    textPaint.textSize = labelTextSize * 0.90f
                    val mainY = (b.cy - b.r * 0.16f) - (textPaint.descent() + textPaint.ascent()) * 0.5f
                    canvas.drawText(b.label, b.cx, mainY, textPaint)

                    textPaint.textSize = (b.r * 0.34f).coerceIn(13f, 24f)
                    textPaint.alpha = (230 * alphaMul).toInt().coerceIn(70, 255)
                    val subY = (b.cy + b.r * 0.38f) - (textPaint.descent() + textPaint.ascent()) * 0.5f
                    canvas.drawText(b.subLabel, b.cx, subY, textPaint)
                    textPaint.textSize = labelTextSize
                } else {
                    textPaint.textSize = labelTextSize
                    val textY = b.cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
                    canvas.drawText(b.label, b.cx, textY, textPaint)
                }
            }
            strokePaint.color = Color.argb(190, 255, 255, 255)
            strokePaint.alpha = 190
            textPaint.alpha = 255
        }

        if (fpsPosition != 0) {
            drawFpsStats(canvas)
        }
    }

    private fun drawFpsStats(canvas: Canvas) {
        val fps = NativeBridge.nativeGetFps()
        val memMb = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
        val txt = String.format("%.1f FPS | %d MB", fps, memMb)
        hudPaint.textSize = (min(width, height) * 0.032f).coerceIn(22f, 38f)
        val tw = hudPaint.measureText(txt)
        val padX = 18f
        val padY = 12f
        val boxW = tw + padX * 2
        val boxH = hudPaint.textSize + padY * 2
        val marginX = max(insetLeft, insetRight) + 24f
        val marginY = max(insetTop, insetBottom) + 20f

        val x = when (fpsPosition) {
            1, 3 -> marginX
            else -> width - marginX - boxW
        }
        val y = when (fpsPosition) {
            1, 2 -> marginY
            else -> height - marginY - boxH
        }
        val r = RectF(x, y, x + boxW, y + boxH)
        canvas.drawRoundRect(r, 14f, 14f, hudBgPaint)
        canvas.drawText(txt, x + padX, y + padY - hudPaint.ascent() * 0.85f, hudPaint)
    }

    private fun drawPill(canvas: Canvas, p: PillBtn, label: String, alphaMul: Float) {
        val corner = p.rect.height() * 0.24f
        val bgA = if (p.pressed) 235 else (175 * alphaMul).toInt().coerceIn(75, 220)
        fillPaint.color = if (p.pressed) Color.argb(bgA, 24, 34, 56) else Color.argb(bgA, 8, 12, 22)
        canvas.drawRoundRect(p.rect, corner, corner, fillPaint)

        // Subtle dark border
        strokePaint.color = Color.argb((110 * alphaMul).toInt().coerceIn(35, 160), 140, 175, 220)
        canvas.drawRoundRect(p.rect, corner, corner, strokePaint)

        // Neon bottom accent line (Amber for MENU, Cyan for HIDE/GAME, Violet for START)
        val neonColor = when (p.id) {
            "MENU" -> Color.rgb(255, 175, 36)
            "START" -> Color.rgb(168, 85, 247)
            else -> Color.rgb(34, 211, 238)
        }
        val lineH = (p.rect.height() * 0.11f).coerceAtLeast(3f)
        val padX = p.rect.width() * 0.14f
        fillPaint.color = Color.argb(if (p.pressed) 255 else (230 * alphaMul).toInt().coerceIn(90, 255),
            Color.red(neonColor), Color.green(neonColor), Color.blue(neonColor))
        canvas.drawRoundRect(
            p.rect.left + padX,
            p.rect.bottom - lineH - 2f,
            p.rect.right - padX,
            p.rect.bottom - 2f,
            lineH * 0.5f,
            lineH * 0.5f,
            fillPaint
        )

        textPaint.textSize = p.rect.height() * 0.40f
        textPaint.letterSpacing = 0.12f
        textPaint.color = if (p.pressed) neonColor else Color.WHITE
        textPaint.alpha = (255 * alphaMul).toInt().coerceIn(110, 255)
        val textY = p.rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f - lineH * 0.25f
        canvas.drawText(label, p.rect.centerX(), textY, textPaint)
        textPaint.letterSpacing = 0f
        textPaint.alpha = 255
        strokePaint.color = Color.argb(190, 255, 255, 255)
        strokePaint.alpha = 190
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        if (editLayoutMode) {
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    val x = event.x
                    val y = event.y
                    if (pills[0].rect.contains(x, y)) {
                        editLayoutMode = false
                        saveCustomPositions()
                        onMenuClicked?.invoke()
                        return true
                    }
                    draggingBtn = buttons.firstOrNull { hypot(x - it.cx, y - it.cy) <= it.r * 1.25f }
                    draggingBtn?.let {
                        dragOffX = it.cx - x
                        dragOffY = it.cy - y
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    draggingBtn?.let { b ->
                        val nx = ((event.x + dragOffX) / width.toFloat()).coerceIn(0.04f, 0.96f)
                        val ny = ((event.y + dragOffY) / height.toFloat()).coerceIn(0.05f, 0.95f)
                        b.customNormX = nx
                        b.customNormY = ny
                        b.cx = nx * width
                        b.cy = ny * height
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingBtn != null) {
                        saveCustomPositions()
                        draggingBtn = null
                    }
                }
            }
            return true
        }

        if (action == MotionEvent.ACTION_DOWN) {
            NativeBridge.nativeOnImGuiTouch(event.x, event.y, true)
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            NativeBridge.nativeOnImGuiTouch(event.x, event.y, false)
        } else if (action == MotionEvent.ACTION_MOVE) {
            NativeBridge.nativeOnImGuiTouch(event.x, event.y, true)
        }

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                handlePointerDown(pid, event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_MOVE -> {
                if (controlsVisible) {
                    for (i in 0 until event.pointerCount) {
                        val id = event.getPointerId(i)
                        val prev = pointerMap[id]
                        val hit = hitTestControl(event.getX(i), event.getY(i))
                        if (hit != prev && hit != "HIDE" && hit != "GAME" && hit != "MENU") {
                            if (prev != null) setPressed(prev, false)
                            if (hit != null) {
                                pointerMap[id] = hit
                                setPressed(hit, true)
                            } else {
                                pointerMap.remove(id)
                            }
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (action == MotionEvent.ACTION_CANCEL) {
                    pointerMap.clear()
                    buttons.forEach { it.pressed = false }
                    pills.forEach { it.pressed = false }
                } else {
                    pointerMap.remove(pid)?.let { id ->
                        when (id) {
                            "HIDE" -> controlsVisible = !controlsVisible
                            "GAME" -> onChangeGameClicked?.invoke()
                            "MENU" -> onMenuClicked?.invoke()
                        }
                        setPressed(id, false)
                    }
                }
            }
        }

        pushState()
        invalidate()
        return true
    }

    private fun handlePointerDown(pid: Int, x: Float, y: Float) {
        if (pills[0].rect.contains(x, y)) {
            pointerMap[pid] = "MENU"
            pills[0].pressed = true
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            return
        }
        if (pills[1].rect.contains(x, y)) {
            pointerMap[pid] = "HIDE"
            pills[1].pressed = true
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            return
        }
        if (!controlsVisible) return

        hitTestControl(x, y)?.let { id ->
            pointerMap[pid] = id
            setPressed(id, true)
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    private fun hitTestControl(x: Float, y: Float): String? {
        for (p in pills) {
            if (p.rect.contains(x, y)) return p.id
        }
        for (b in buttons) {
            if (hypot(x - b.cx, y - b.cy) <= b.r * 1.15f) return b.id
        }
        return null
    }

    private fun setPressed(id: String, down: Boolean) {
        buttons.firstOrNull { it.id == id }?.pressed = down
        pills.firstOrNull { it.id == id }?.pressed = down
    }

    private fun pushState() {
        var btnMask = 0
        val analog = ByteArray(8)
        for (b in buttons) {
            if (!b.pressed) continue
            if (b.isBit) btnMask = btnMask or b.code
            else analog[b.code] = 0xFF.toByte()
        }
        for (p in pills) {
            if (p.pressed && p.isBit) btnMask = btnMask or p.code
        }
        NativeBridge.nativeSetTouchPad(btnMask, analog, 0, 0, 0, 0)
    }
}
