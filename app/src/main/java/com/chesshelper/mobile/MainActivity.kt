package com.chesshelper.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var tvPermStatus: TextView
    private lateinit var seekDepth: SeekBar
    private lateinit var seekDelay: SeekBar
    private lateinit var tvDepth: TextView
    private lateinit var tvDelay: TextView
    private lateinit var cbShowArrow: CheckBox
    private lateinit var cbAutoMove: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvPermStatus = findViewById(R.id.tvPermStatus)
        seekDepth = findViewById(R.id.seekDepth)
        seekDelay = findViewById(R.id.seekDelay)
        tvDepth = findViewById(R.id.tvDepth)
        tvDelay = findViewById(R.id.tvDelay)
        cbShowArrow = findViewById(R.id.cbShowArrow)
        cbAutoMove = findViewById(R.id.cbAutoMove)

        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        seekDepth.progress = prefs.getInt("depth", 12)
        seekDelay.progress = prefs.getInt("delay", 350)
        cbShowArrow.isChecked = prefs.getBoolean("showArrow", true)
        cbAutoMove.isChecked = prefs.getBoolean("autoMove", true)

        tvDepth.text = "Глубина анализа: ${seekDepth.progress.coerceAtLeast(6)}"
        tvDelay.text = "Задержка автохода: ${seekDelay.progress.coerceAtLeast(50)} мс"

        seekDepth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val d = p.coerceAtLeast(6)
                tvDepth.text = "Глубина анализа: $d"
                prefs.edit().putInt("depth", d).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val d = p.coerceAtLeast(50)
                tvDelay.text = "Задержка автохода: $d мс"
                prefs.edit().putInt("delay", d).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        cbShowArrow.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("showArrow", isChecked).apply()
        }

        cbAutoMove.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("autoMove", isChecked).apply()
        }

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "Разрешение наложения уже выдано", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnAccPerm).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnStartOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Сначала разрешите наложение поверх окон", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs.edit().putBoolean("running", true).apply()
            val svc = Intent(this, OverlayHelperService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
            Toast.makeText(this, "Запущено! Откройте приложение Chess.com", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnStopOverlay).setOnClickListener {
            prefs.edit().putBoolean("running", false).apply()
            stopService(Intent(this, OverlayHelperService::class.java))
            Toast.makeText(this, "Остановлено", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = isAccessibilityEnabled()
        tvPermStatus.text = buildString {
            append(if (overlayOk) "✔ Наложение поверх окон: ВКЛ\n" else "✖ Наложение поверх окон: ВЫКЛ\n")
            append(if (accOk) "✔ Спец. возможности (Автоход): ВКЛ" else "✖ Спец. возможности (Автоход): ВЫКЛ")
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${ChessAccessibilityService::class.java.canonicalName}"
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        while (splitter.hasNext()) {
            if (splitter.next().equals(expected, ignoreCase = true)) return true
        }
        return false
    }
}
