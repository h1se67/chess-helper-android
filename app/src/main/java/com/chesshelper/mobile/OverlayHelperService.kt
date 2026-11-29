package com.chesshelper.mobile

import android.app.*
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat

class OverlayHelperService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: ArrowOverlayView? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForegroundNotif()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = ArrowOverlayView(this)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        windowManager.addView(overlayView, params)
    }

    fun getOverlayView(): ArrowOverlayView? = overlayView

    fun updateMoveArrow(
        boardRect: RectF,
        bestMove: String?,
        isFlipped: Boolean,
        evalText: String = "",
        whiteRatio: Float = 0.5f
    ) {
        overlayView?.post {
            overlayView?.updateState(boardRect, bestMove, isFlipped, evalText, whiteRatio)
        }
    }

    fun clearMoveArrow() {
        overlayView?.post {
            overlayView?.clearArrow()
        }
    }

    private fun startForegroundNotif() {
        val channelId = "chess_helper_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "Chess Helper Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }

        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Chess Helper активен")
            .setContentText("Стрелка и автоход за нижнюю сторону работают поверх Chess.com")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        startForeground(1001, notif)
    }

    override fun onDestroy() {
        instance = null
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        var instance: OverlayHelperService? = null
    }
}
