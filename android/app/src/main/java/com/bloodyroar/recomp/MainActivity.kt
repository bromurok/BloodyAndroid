package com.bloodyroar.recomp

import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

class MainActivity : AppCompatActivity(), SurfaceHolder.Callback {

    private lateinit var surfaceView: SurfaceView
    private lateinit var touchOverlay: TouchControlsView
    private lateinit var menuOverlay: MenuOverlayView

    // Physical gamepad state
    private var gpButtons = 0
    private val gpAnalog = ByteArray(8)
    private var gpLx = 0
    private var gpLy = 0
    private var gpRx = 0
    private var gpRy = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val extDir = getExternalFilesDir(null)?.absolutePath ?: ""
        val prefs = getSharedPreferences(LauncherActivity.PREFS_NAME, MODE_PRIVATE)
        val gamePath = intent.getStringExtra(LauncherActivity.KEY_GAME_PATH)
            ?: prefs.getString(LauncherActivity.KEY_GAME_PATH, "")
            ?: ""
        val region = RegionProbe.nativeDetectRegion(gamePath)
        NativeBridge.loadRegion(region)
        NativeBridge.nativeInit(assets, filesDir.absolutePath, extDir, gamePath)

        val root = FrameLayout(this)
        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        touchOverlay = TouchControlsView(this)
        menuOverlay = MenuOverlayView(this, touchOverlay, region) {
            touchOverlay.visibility = View.VISIBLE
            enterImmersiveMode()
        }.apply {
            visibility = View.GONE
        }

        touchOverlay.onMenuClicked = {
            if (menuOverlay.visibility == View.VISIBLE) {
                menuOverlay.visibility = View.GONE
                touchOverlay.visibility = View.VISIBLE
            } else {
                menuOverlay.visibility = View.VISIBLE
                touchOverlay.visibility = View.GONE
            }
        }
        touchOverlay.onChangeGameClicked = {
            val i = android.content.Intent(this, LauncherActivity::class.java).apply {
                putExtra(LauncherActivity.EXTRA_FORCE_PICKER, true)
            }
            startActivity(i)
            finish()
        }

        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            touchOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            menuOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(root)
        enterImmersiveMode()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (menuOverlay.visibility == View.VISIBLE) {
                    menuOverlay.visibility = View.GONE
                    touchOverlay.visibility = View.VISIBLE
                    enterImmersiveMode()
                } else {
                    menuOverlay.visibility = View.VISIBLE
                    touchOverlay.visibility = View.GONE
                }
            }
        })
    }

    override fun onPause() {
        super.onPause()
        NativeBridge.nativeOnPause()
    }

    override fun onResume() {
        super.onResume()
        NativeBridge.nativeOnResume()
        enterImmersiveMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    private fun enterImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        NativeBridge.nativeOnSurfaceCreated(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        NativeBridge.nativeOnSurfaceChanged(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        NativeBridge.nativeOnSurfaceDestroyed()
    }

    private fun isGamepadEvent(source: Int): Boolean {
        return (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuOverlay.visibility == View.VISIBLE && menuOverlay.handleKey(keyCode)) {
            return true
        }
        if (isGamepadEvent(event.source) && handleGamepadKey(keyCode, true)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (menuOverlay.visibility == View.VISIBLE && isGamepadEvent(event.source)) {
            return true
        }
        if (isGamepadEvent(event.source) && handleGamepadKey(keyCode, false)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleGamepadKey(keyCode: Int, down: Boolean): Boolean {
        val v = if (down) 0xFF.toByte() else 0
        var handled = true
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> gpAnalog[TouchControlsView.IDX_A] = v
            KeyEvent.KEYCODE_BUTTON_B -> gpAnalog[TouchControlsView.IDX_B] = v
            KeyEvent.KEYCODE_BUTTON_X -> gpAnalog[TouchControlsView.IDX_X] = v
            KeyEvent.KEYCODE_BUTTON_Y -> gpAnalog[TouchControlsView.IDX_Y] = v
            KeyEvent.KEYCODE_BUTTON_L1 -> gpAnalog[TouchControlsView.IDX_LB] = v
            KeyEvent.KEYCODE_BUTTON_R1 -> gpAnalog[TouchControlsView.IDX_RB] = v
            KeyEvent.KEYCODE_BUTTON_L2 -> gpAnalog[TouchControlsView.IDX_LT] = v
            KeyEvent.KEYCODE_BUTTON_R2 -> gpAnalog[TouchControlsView.IDX_RT] = v
            KeyEvent.KEYCODE_BUTTON_START -> setBit(TouchControlsView.BTN_START, down)
            KeyEvent.KEYCODE_BUTTON_SELECT -> setBit(TouchControlsView.BTN_BACK, down)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> setBit(1 shl 6, down)
            KeyEvent.KEYCODE_BUTTON_THUMBR -> setBit(1 shl 7, down)
            KeyEvent.KEYCODE_DPAD_UP -> setBit(TouchControlsView.BTN_DPAD_UP, down)
            KeyEvent.KEYCODE_DPAD_DOWN -> setBit(TouchControlsView.BTN_DPAD_DOWN, down)
            KeyEvent.KEYCODE_DPAD_LEFT -> setBit(TouchControlsView.BTN_DPAD_LEFT, down)
            KeyEvent.KEYCODE_DPAD_RIGHT -> setBit(TouchControlsView.BTN_DPAD_RIGHT, down)
            else -> handled = false
        }
        if (handled) {
            NativeBridge.nativeSetGamepad(0, true, gpButtons, gpAnalog, gpLx, gpLy, gpRx, gpRy)
        }
        return handled
    }

    private fun setBit(bit: Int, down: Boolean) {
        gpButtons = if (down) (gpButtons or bit) else (gpButtons and bit.inv())
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            fun axis(a: Int): Float {
                val v = event.getAxisValue(a)
                return if (abs(v) < 0.12f) 0f else v
            }
            gpLx = (axis(MotionEvent.AXIS_X) * 32767f).toInt().coerceIn(-32768, 32767)
            gpLy = (-axis(MotionEvent.AXIS_Y) * 32767f).toInt().coerceIn(-32768, 32767)
            gpRx = (axis(MotionEvent.AXIS_Z) * 32767f).toInt().coerceIn(-32768, 32767)
            gpRy = (-axis(MotionEvent.AXIS_RZ) * 32767f).toInt().coerceIn(-32768, 32767)

            val lt = event.getAxisValue(MotionEvent.AXIS_LTRIGGER).coerceIn(0f, 1f)
            val rt = event.getAxisValue(MotionEvent.AXIS_RTRIGGER).coerceIn(0f, 1f)
            gpAnalog[TouchControlsView.IDX_LT] = (lt * 255f).toInt().toByte()
            gpAnalog[TouchControlsView.IDX_RT] = (rt * 255f).toInt().toByte()

            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            setBit(TouchControlsView.BTN_DPAD_LEFT, hatX < -0.5f)
            setBit(TouchControlsView.BTN_DPAD_RIGHT, hatX > 0.5f)
            setBit(TouchControlsView.BTN_DPAD_UP, hatY < -0.5f)
            setBit(TouchControlsView.BTN_DPAD_DOWN, hatY > 0.5f)

            NativeBridge.nativeSetGamepad(0, true, gpButtons, gpAnalog, gpLx, gpLy, gpRx, gpRy)
            return true
        }
        return super.onGenericMotionEvent(event)
    }
}
