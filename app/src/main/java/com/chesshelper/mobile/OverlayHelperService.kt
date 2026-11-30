package com.chesshelper.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat

class OverlayHelperService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: ArrowOverlayView? = null
    private var floatingMenuView: FloatingMenuView? = null

    @Volatile
    var onForceRescan: (() -> Unit)? = null

    companion object {
        @Volatile
        var instance: OverlayHelperService? = null
            private set

        private const val CHANNEL_ID = "chess_helper_overlay_channel"
        private const val NOTIFICATION_ID = 1001
    }

    fun getOverlayView(): ArrowOverlayView? = overlayView

    fun triggerRescan() {
        onForceRescan?.invoke()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startAsForeground()

        if (!Settings.canDrawOverlays(this)) {
            Log.w("ChessHelper", "Overlay permission not granted")
            stopSelf()
            return
        }

        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            stopSelf()
            return
        }
        windowManager = wm

        val arrowView = ArrowOverlayView(this)
        val arrowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(arrowView, arrowParams)
            overlayView = arrowView
        } catch (e: Exception) {
            Log.e("ChessHelper", "Failed to add ArrowOverlayView", e)
            overlayView = null
        }

        try {
            val menuParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (16 * resources.displayMetrics.density).toInt()
                y = (140 * resources.displayMetrics.density).toInt()
            }

            val menuView = FloatingMenuView(this, wm, menuParams) { force ->
                if (force) {
                    onForceRescan?.invoke()
                }
            }
            wm.addView(menuView, menuParams)
            floatingMenuView = menuView
        } catch (e: Exception) {
            Log.e("ChessHelper", "Failed to add FloatingMenuView", e)
            floatingMenuView = null
        }

        if (overlayView == null && floatingMenuView == null) {
            stopSelf()
        }
    }

    private fun startAsForeground() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Chess Helper Overlay",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Активный слой подсказок и плавающее меню"
                }
                manager.createNotificationChannel(channel)
            }

            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Chess Helper активен")
                .setContentText("Плавающее меню и оверлей готовы")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build()

            startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.e("ChessHelper", "Failed to start foreground notification", e)
        }
    }

    override fun onDestroy() {
        onForceRescan = null
        try {
            overlayView?.clearArrow()
        } catch (_: Exception) {
        }
        floatingMenuView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        floatingMenuView = null
        overlayView = null
        windowManager = null
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }
}
