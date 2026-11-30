package com.chesshelper.mobile

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

class FloatingMenuView(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onRescanClick: (Boolean) -> Unit
) : LinearLayout(context) {

    private val prefs = context.getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
    private var isMinimized = false

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f

    private val bodyContainer: LinearLayout
    private val btnToggleSize: Button

    init {
        orientation = VERTICAL
        val density = resources.displayMetrics.density
        val pad = (10 * density).toInt()
        val radius = (14 * density).toFloat()

        background = GradientDrawable().apply {
            setColor(Color.parseColor("#E6161B26"))
            cornerRadius = radius
            setStroke((1.5f * density).toInt(), Color.parseColor("#3B82F6"))
        }
        setPadding(pad, pad, pad, pad)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(context).apply {
            text = "Chess Window"
            textSize = 13f
            setTextColor(Color.WHITE)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        btnToggleSize = Button(context).apply {
            text = "—"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2563EB"))
            val w = (36 * density).toInt()
            val h = (30 * density).toInt()
            layoutParams = LayoutParams(w, h)
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                setMinimized(!isMinimized)
            }
        }

        header.addView(tvTitle)
        header.addView(btnToggleSize)
        addView(header)

        val bodyTopMargin = (8 * density).toInt()
        bodyContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, bodyTopMargin, 0, 0)
            }
        }

        val swArrow = Switch(context).apply {
            text = "Стрелка"
            textSize = 12f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("showArrow", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("showArrow", checked).apply()
                if (!checked) {
                    OverlayHelperService.instance?.getOverlayView()?.clearArrow()
                } else {
                    onRescanClick(true)
                }
            }
        }
        bodyContainer.addView(swArrow)

        val swAutoMove = Switch(context).apply {
            text = "Автоход"
            textSize = 12f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("autoMove", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("autoMove", checked).apply()
            }
        }
        bodyContainer.addView(swAutoMove)

        val btnTopMargin = (6 * density).toInt()
        val btnRescan = Button(context).apply {
            text = "Обновить ход"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, btnTopMargin, 0, 0)
            }
            setOnClickListener {
                OverlayHelperService.instance?.getOverlayView()?.clearArrow()
                OverlayHelperService.instance?.onForceRescan?.invoke()
                onRescanClick(true)
            }
        }
        bodyContainer.addView(btnRescan)

        addView(bodyContainer)

        val dragListener = OnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) {
                        layoutParams.x = initialX + dx
                        layoutParams.y = initialY + dy
                        safeUpdateLayout()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }

        header.setOnTouchListener(dragListener)
        tvTitle.setOnTouchListener(dragListener)
    }

    fun setMinimized(minimized: Boolean) {
        isMinimized = minimized
        bodyContainer.visibility = if (minimized) View.GONE else View.VISIBLE
        btnToggleSize.text = if (minimized) "+" else "—"
        safeUpdateLayout()
    }

    private fun safeUpdateLayout() {
        try {
            if (isAttachedToWindow) {
                windowManager.updateViewLayout(this, layoutParams)
            }
        } catch (_: Exception) {
        }
    }
}
