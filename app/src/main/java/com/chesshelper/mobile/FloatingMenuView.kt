package com.chesshelper.mobile

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs

class FloatingMenuView(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onStateChanged: (forceRescan: Boolean) -> Unit
) : LinearLayout(context) {

    private val prefs = context.getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
    private var expanded = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var initParamX = 0
    private var initParamY = 0
    private var moved = false

    private val chipButton = TextView(context).apply {
        text = "CH"
        setTextColor(Color.WHITE)
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        val w = (46 * resources.displayMetrics.density).toInt()
        layoutParams = LayoutParams(w, w)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(235, 30, 34, 42))
            setStroke((2 * resources.displayMetrics.density).toInt(), Color.argb(255, 255, 170, 0))
        }
    }

    private val panelLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = View.GONE
        val pad = (12 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        val minW = (220 * resources.displayMetrics.density).toInt()
        minimumWidth = minW
        background = GradientDrawable().apply {
            cornerRadius = 14 * resources.displayMetrics.density
            setColor(Color.argb(242, 24, 27, 34))
            setStroke((1.5f * resources.displayMetrics.density).toInt(), Color.argb(220, 255, 170, 0))
        }
    }

    private lateinit var swRunning: Switch
    private lateinit var swArrow: Switch
    private lateinit var swAutoMove: Switch
    private lateinit var tvDepth: TextView
    private lateinit var tvDelay: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.START or Gravity.TOP

        buildPanel()
        addView(chipButton)
        addView(panelLayout)

        val dragTouchListener = OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initParamX = layoutParams.x
                    initParamY = layoutParams.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > 8f || abs(dy) > 8f) {
                        moved = true
                    }
                    if (moved) {
                        layoutParams.x = initParamX + dx.toInt()
                        layoutParams.y = initParamY + dy.toInt()
                        try {
                            windowManager.updateViewLayout(this@FloatingMenuView, layoutParams)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        togglePanel()
                    }
                    true
                }
                else -> false
            }
        }

        chipButton.setOnTouchListener(dragTouchListener)
    }

    private fun buildPanel() {
        val title = TextView(context).apply {
            text = "Chess Helper"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }
        panelLayout.addView(title)

        swRunning = Switch(context).apply {
            text = "Ассистент активен"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("running", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("running", checked).apply()
                if (!checked) {
                    OverlayHelperService.instance?.getOverlayView()?.clearArrow()
                }
                onStateChanged(checked)
            }
        }
        panelLayout.addView(swRunning)

        swArrow = Switch(context).apply {
            text = "Показывать стрелку"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("showArrow", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("showArrow", checked).apply()
                if (!checked) {
                    OverlayHelperService.instance?.getOverlayView()?.clearArrow()
                }
                onStateChanged(true)
            }
        }
        panelLayout.addView(swArrow)

        swAutoMove = Switch(context).apply {
            text = "Автоход"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("autoMove", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("autoMove", checked).apply()
                onStateChanged(true)
            }
        }
        panelLayout.addView(swAutoMove)

        val initDepth = prefs.getInt("depth", 12).coerceAtLeast(6)
        tvDepth = TextView(context).apply {
            text = "Глубина: $initDepth"
            setTextColor(Color.LTGRAY)
            textSize = 12f
        }
        val seekDepth = SeekBar(context).apply {
            max = 16
            progress = initDepth
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val d = p.coerceAtLeast(6)
                    tvDepth.text = "Глубина: $d"
                    prefs.edit().putInt("depth", d).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onStateChanged(true)
                }
            })
        }
        panelLayout.addView(tvDepth)
        panelLayout.addView(seekDepth)

        val initDelay = prefs.getInt("delay", 350).coerceAtLeast(50)
        tvDelay = TextView(context).apply {
            text = "Задержка хода: ${initDelay} мс"
            setTextColor(Color.LTGRAY)
            textSize = 12f
        }
        val seekDelay = SeekBar(context).apply {
            max = 1500
            progress = initDelay
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val ms = p.coerceAtLeast(50)
                    tvDelay.text = "Задержка хода: ${ms} мс"
                    prefs.edit().putInt("delay", ms).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onStateChanged(true)
                }
            })
        }
        panelLayout.addView(tvDelay)
        panelLayout.addView(seekDelay)

        val btnRescan = Button(context).apply {
            text = "Пересканировать ход"
            textSize = 12f
            setOnClickListener {
                prefs.edit().putBoolean("running", true).apply()
                swRunning.isChecked = true
                onStateChanged(true)
            }
        }
        panelLayout.addView(btnRescan)

        val btnCollapse = Button(context).apply {
            text = "Свернуть"
            textSize = 12f
            setOnClickListener {
                setExpanded(false)
            }
        }
        panelLayout.addView(btnCollapse)
    }

    fun syncFromPrefs() {
        val d = prefs.getInt("depth", 12).coerceAtLeast(6)
        val ms = prefs.getInt("delay", 350).coerceAtLeast(50)
        swRunning.isChecked = prefs.getBoolean("running", true)
        swArrow.isChecked = prefs.getBoolean("showArrow", true)
        swAutoMove.isChecked = prefs.getBoolean("autoMove", true)
        tvDepth.text = "Глубина: $d"
        tvDelay.text = "Задержка хода: ${ms} мс"
    }

    fun setExpanded(expand: Boolean) {
        expanded = expand
        panelLayout.visibility = if (expand) View.VISIBLE else View.GONE
        chipButton.visibility = if (expand) View.GONE else View.VISIBLE
        if (expand) {
            syncFromPrefs()
        }
    }

    private fun togglePanel() {
        setExpanded(!expanded)
    }
}
