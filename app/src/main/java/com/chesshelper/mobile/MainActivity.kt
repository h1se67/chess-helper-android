package com.chesshelper.mobile

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var swAutoStart: Switch
    private lateinit var swRunning: Switch

    private val prefs by lazy {
        getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!prefs.contains("running")) {
            prefs.edit().putBoolean("running", true).apply()
        }
        if (!prefs.contains("auto_start")) {
            prefs.edit().putBoolean("auto_start", true).apply()
        }

        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.parseColor("#14171F"))
        }

        val title = TextView(this).apply {
            text = "Chess Helper"
            textSize = 24f
            setTextColor(Color.WHITE)
        }
        root.addView(title)

        tvStatus = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.LTGRAY)
            val topPad = (12 * resources.displayMetrics.density).toInt()
            setPadding(0, topPad, 0, topPad)
        }
        root.addView(tvStatus)

        swAutoStart = Switch(this).apply {
            text = "Автозапуск при входе в приложение"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("auto_start", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("auto_start", checked).apply()
                if (checked) {
                    ensureOverlayAndRunning()
                }
                refreshStatus()
            }
        }
        root.addView(swAutoStart)

        swRunning = Switch(this).apply {
            text = "Ассистент активен"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("running", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("running", checked).apply()
                if (checked) {
                    ensureOverlayAndRunning()
                } else {
                    OverlayHelperService.instance?.getOverlayView()?.clearArrow()
                }
                refreshStatus()
            }
        }
        root.addView(swRunning)

        val btnOverlayPerm = Button(this).apply {
            text = "Разрешить показ поверх окон"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }
        root.addView(btnOverlayPerm)

        val btnAccessibilityPerm = Button(this).apply {
            text = "Открыть Специальные возможности"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        root.addView(btnAccessibilityPerm)

        val btnStartNow = Button(this).apply {
            text = "Запустить / Перезапустить оверлей"
            setOnClickListener {
                prefs.edit().putBoolean("running", true).apply()
                swRunning.isChecked = true
                startOverlayServiceNow()
                OverlayHelperService.instance?.triggerRescan()
                refreshStatus()
            }
        }
        root.addView(btnStartNow)

        val btnStopNow = Button(this).apply {
            text = "Остановить оверлей"
            setOnClickListener {
                prefs.edit().putBoolean("running", false).apply()
                swRunning.isChecked = false
                stopService(Intent(this@MainActivity, OverlayHelperService::class.java))
                refreshStatus()
            }
        }
        root.addView(btnStopNow)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)

        if (prefs.getBoolean("auto_start", true)) {
            ensureOverlayAndRunning()
        }
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (prefs.getBoolean("auto_start", true)) {
            ensureOverlayAndRunning()
        }
        refreshStatus()
    }

    private fun ensureOverlayAndRunning() {
        if (!Settings.canDrawOverlays(this)) return
        prefs.edit().putBoolean("running", true).apply()
        if (::swRunning.isInitialized) {
            swRunning.isChecked = true
        }
        startOverlayServiceNow()
    }

    private fun startOverlayServiceNow() {
        if (!Settings.canDrawOverlays(this)) return
        val intent = Intent(this, OverlayHelperService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabled.any { it.resolveInfo.serviceInfo.packageName == packageName }
    }

    private fun refreshStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = isAccessibilityServiceEnabled()
        val svcAlive = OverlayHelperService.instance != null
        val running = prefs.getBoolean("running", true)

        tvStatus.gravity = Gravity.START
        tvStatus.text = buildString {
            appendLine("Оверлей разрешён: ${if (overlayOk) "ДА" else "НЕТ"}")
            appendLine("Служба спец. возможностей: ${if (a11yOk) "ВКЛ" else "ВЫКЛ"}")
            appendLine("Сервис оверлея запущен: ${if (svcAlive) "ДА" else "НЕТ"}")
            append("Состояние ассистента: ${if (running) "АКТИВЕН" else "ВЫКЛЮЧЕН"}")
        }
    }
}
