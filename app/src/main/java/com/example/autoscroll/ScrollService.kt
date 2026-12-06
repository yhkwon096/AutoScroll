package com.example.autoscroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class ScrollService : AccessibilityService() {

    companion object {
        var instance: ScrollService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private var wm: WindowManager? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var toggleBtn: Button? = null

    // 연속 스크롤 상태
    private var stroke: GestureDescription.StrokeDescription? = null
    private var curX = 0f
    private var curY = 0f
    private var travelled = 0f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showPanel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hidePanel()
        instance = null
        return super.onUnbind(intent)
    }

    // ---------------------------------------------------------------- 패널 UI

    fun showPanel() {
        if (panel != null) return
        val d = resources.displayMetrics.density
        val p8 = (8 * d).toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(p8, p8, p8, p8)
            background = GradientDrawable().apply {
                setColor(Color.argb(200, 30, 30, 30))
                cornerRadius = 16 * d
            }
        }

        val handle = TextView(this).apply {
            text = "≡"
            setTextColor(Color.WHITE)
            textSize = 26f
            setPadding(p8, 0, p8, 0)
        }
        val toggle = Button(this).apply {
            text = "▶ 시작"
            setOnClickListener { if (running) stop() else start() }
        }
        val close = Button(this).apply {
            text = "✕"
            setOnClickListener { hidePanel() }
        }
        toggleBtn = toggle

        layout.addView(handle)
        layout.addView(toggle)
        layout.addView(close)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * d).toInt()
            y = (120 * d).toInt()
        }
        panelLp = lp

        // ≡ 손잡이를 끌어서 패널 이동
        handle.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x; startY = lp.y
                        touchX = e.rawX; touchY = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (e.rawX - touchX).toInt()
                        lp.y = startY + (e.rawY - touchY).toInt()
                        wm?.updateViewLayout(layout, lp)
                    }
                }
                return true
            }
        })

        wm?.addView(layout, lp)
        panel = layout
    }

    fun hidePanel() {
        stop()
        panel?.let { wm?.removeView(it) }
        panel = null
        toggleBtn = null
    }

    // ---------------------------------------------------------------- 시작/정지

    private fun start() {
        if (running) return
        running = true
        toggleBtn?.text = "■ 정지"
        val s = Settings(this)
        if (s.mode == 0) {
            scheduleStep((s.intervalSec * 1000).toLong())
        } else {
            stroke = null
            continuousStep()
        }
    }

    private fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        stroke = null
        toggleBtn?.text = "▶ 시작"
    }

    // ---------------------------------------------------------------- 공통

    /** 손가락이 움직이는 방향 벡터. 아래로 보려면 손가락은 위로 밀어야 함 */
    private fun fingerVector(direction: Int): Pair<Float, Float> = when (direction) {
        0 -> 0f to -1f   // 아래로 스크롤
        1 -> 0f to 1f    // 위로 스크롤
        2 -> -1f to 0f   // 오른쪽으로 스크롤
        else -> 1f to 0f // 왼쪽으로 스크롤
    }

    // ---------------------------------------------------------------- 구간 스크롤

    private fun scheduleStep(delayMs: Long) {
        handler.postDelayed({
            if (!running) return@postDelayed
            val s = Settings(this)
            val ok = dispatchGesture(buildStepGesture(s), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (running) scheduleStep((s.intervalSec * 1000).toLong())
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (running) scheduleStep(1000)
                }
            }, null)
            if (!ok && running) scheduleStep(1000)
        }, delayMs)
    }

    private fun buildStepGesture(s: Settings): GestureDescription {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val (dx, dy) = fingerVector(s.direction)
        val vertical = dx == 0f
        val len = (if (vertical) h else w) * s.stepPercent / 100f
        val cx = w / 2
        val cy = h / 2

        val path = Path().apply {
            moveTo(cx - dx * len / 2, cy - dy * len / 2)
            lineTo(cx + dx * len / 2, cy + dy * len / 2)
        }
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, s.swipeMs.toLong()))
            .build()
    }

    // ---------------------------------------------------------------- 연속 스크롤

    /**
     * 손가락을 떼지 않고 천천히 계속 끌고 가는 하나의 긴 스트로크를 짧은 조각(0.5초)으로 이어 붙인다.
     * 화면의 60% 정도를 넘어가기 전에 스트로크를 끝내고 새로 시작한다.
     */
    private fun continuousStep() {
        if (!running) return
        val s = Settings(this)
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val (dx, dy) = fingerVector(s.direction)
        val vertical = dx == 0f

        val span = (if (vertical) h else w) * 0.6f
        val segMs = 500L
        val segLen = s.speedDpPerSec * dm.density * segMs / 1000f

        val prev = stroke
        if (prev == null) {
            curX = w / 2 - dx * span / 2
            curY = h / 2 - dy * span / 2
            travelled = 0f
        }

        val endX = curX + dx * segLen
        val endY = curY + dy * segLen
        val path = Path().apply {
            moveTo(curX, curY)
            lineTo(endX, endY)
        }
        val newTravelled = travelled + segLen
        val willContinue = newTravelled + segLen <= span

        val sd = if (prev == null) {
            GestureDescription.StrokeDescription(path, 0, segMs, willContinue)
        } else {
            prev.continueStroke(path, 0, segMs, willContinue)
        }

        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(sd).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    curX = endX
                    curY = endY
                    travelled = newTravelled
                    stroke = if (willContinue) sd else null
                    continuousStep()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    stroke = null
                    if (running) handler.postDelayed({ continuousStep() }, 500)
                }
            },
            null
        )
        if (!ok) {
            stroke = null
            if (running) handler.postDelayed({ continuousStep() }, 500)
        }
    }
}
