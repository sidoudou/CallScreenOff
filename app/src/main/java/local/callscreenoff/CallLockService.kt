package local.callscreenoff

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class CallLockService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val timerRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")

    private var windowManager: WindowManager? = null
    private var blackOverlayView: View? = null

    private var callbackRegistered = false
    private var wasRinging = false
    private var awaitingOutgoingAnswer = false
    private var handledCurrentCall = false

    private val showOverlayRunnable = Runnable {
        if (!handledCurrentCall && !isSpeakerOrBluetoothActive()) {
            handledCurrentCall = true
            awaitingOutgoingAnswer = false
            showBlackOverlay()
        } else {
            awaitingOutgoingAnswer = false
        }
    }

    private val registerRetryRunnable = object : Runnable {
        override fun run() {
            if (callbackRegistered) return
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                val tm = getSystemService(TelephonyManager::class.java)
                tm?.registerTelephonyCallback(mainExecutor, callCallback)
                callbackRegistered = true
            } else {
                handler.postDelayed(this, 2000L)
            }
        }
    }

    private val callCallback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            when (state) {
                TelephonyManager.CALL_STATE_RINGING -> {
                    wasRinging = true
                    awaitingOutgoingAnswer = false
                    handledCurrentCall = false
                }
                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    if (wasRinging) {
                        wasRinging = false
                        handler.postDelayed(showOverlayRunnable, 500L)
                    } else if (!handledCurrentCall) {
                        awaitingOutgoingAnswer = true
                    }
                }
                TelephonyManager.CALL_STATE_IDLE -> {
                    handler.removeCallbacks(showOverlayRunnable)
                    hideBlackOverlay()
                    wasRinging = false
                    awaitingOutgoingAnswer = false
                    handledCurrentCall = false
                }
            }
        }
    }

    override fun onServiceConnected() {
        windowManager = getSystemService(WindowManager::class.java)
        registerRetryRunnable.run()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!awaitingOutgoingAnswer || handledCurrentCall) return

        val pkg = event?.packageName?.toString() ?: return
        if (!pkg.contains("dialer") && !pkg.contains("incallui") && !pkg.contains("telecom")) return

        val root = rootInActiveWindow ?: return
        if (hasCallTimer(root)) {
            awaitingOutgoingAnswer = false
            handler.postDelayed(showOverlayRunnable, 300L)
        }
    }

    private fun showBlackOverlay() {
        if (blackOverlayView != null) return

        var tapCount = 0
        var firstTapTime = 0L

        val overlay = View(this).apply {
            setBackgroundColor(Color.BLACK)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    val now = System.currentTimeMillis()
                    if (now - firstTapTime > 700L) {
                        tapCount = 1
                        firstTapTime = now
                    } else {
                        tapCount++
                        if (tapCount >= 3) {
                            tapCount = 0
                            hideBlackOverlay()
                        }
                    }
                }
                true
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            screenBrightness = 0.01f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            windowManager?.addView(overlay, params)
            blackOverlayView = overlay
        } catch (_: Exception) {
            blackOverlayView = null
        }
    }

    private fun hideBlackOverlay() {
        val view = blackOverlayView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        } finally {
            blackOverlayView = null
        }
    }

    private fun isSpeakerOrBluetoothActive(): Boolean {
        val audioManager = getSystemService(AudioManager::class.java) ?: return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val deviceType = audioManager.communicationDevice?.type
            if (deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                deviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER
            ) {
                return true
            }
        }

        @Suppress("DEPRECATION")
        return audioManager.isSpeakerphoneOn || audioManager.isBluetoothScoOn
    }

    private fun hasCallTimer(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val text = node.text?.toString()?.trim()
        if (text != null && timerRegex.matches(text)) return true
        for (i in 0 until node.childCount) {
            if (hasCallTimer(node.getChild(i))) return true
        }
        return false
    }

    override fun onInterrupt() {
        hideBlackOverlay()
    }

    override fun onDestroy() {
        handler.removeCallbacks(registerRetryRunnable)
        handler.removeCallbacks(showOverlayRunnable)
        if (callbackRegistered) {
            getSystemService(TelephonyManager::class.java)?.unregisterTelephonyCallback(callCallback)
            callbackRegistered = false
        }
        hideBlackOverlay()
        super.onDestroy()
    }
}
