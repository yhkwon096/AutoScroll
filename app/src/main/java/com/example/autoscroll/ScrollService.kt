package com.example.autoscroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class ScrollService : AccessibilityService() {

    companion object {
        var instance: ScrollService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private var wm: WindowManager? = null
    private var panel: View? = null
    private var toggleBtn: TextView? = null

    private var receiverRegistered = false

    // 화면이 꺼지면 스크롤을 멈추고 플로팅 창을 숨긴다. 켜지면(잠금 해제 후) 다시 보여준다.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    stop()
                    setPanelVisible(false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    if (!km.isKeyguardLocked) setPanelVisible(true)
                }
                Intent.ACTION_USER_PRESENT -> setPanelVisible(true)
            }
        }
    }

    private fun setPanelVisible(visible: Boolean) {
        panel?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
        }
        receiverRegistered = false
    }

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
        registerScreenReceiver()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        unregisterScreenReceiver()
        hidePanel()
        instance = null
        return super.onUnbind(intent)
    }

    // ---------------------------------------------------------------- 패널 UI 도우미

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(v: Float): String = if (v % 1f == 0f) v.toInt().toString() else v.toString()

    private fun tint(tv: TextView, on: Boolean) {
        (tv.background as GradientDrawable).setColor(
            if (on) Color.rgb(33, 150, 243) else Color.rgb(70, 70, 70)
        )
    }

    private fun smallBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 13f
        gravity = Gravity.CENTER
        minWidth = dp(28)
        minHeight = dp(28)
        setPadding(dp(5), dp(1), dp(5), dp(1))
        background = GradientDrawable().apply {
            setColor(Color.rgb(70, 70, 70))
            cornerRadius = dp(6).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        setOnClickListener { onClick() }
    }

    private fun label(t: String): TextView = TextView(this).apply {
        text = t
        setTextColor(Color.WHITE)
        textSize = 12f
        minWidth = dp(44)
        setPadding(dp(4), 0, dp(4), 0)
    }

    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    /** 여러 선택지 중 하나를 고르는 줄 */
    private fun choiceRow(
        title: String,
        options: List<String>,
        current: Int,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val r = row()
        r.addView(label(title))
        val btns = mutableListOf<TextView>()
        options.forEachIndexed { i, t ->
            val b = smallBtn(t) {
                btns.forEachIndexed { j, v -> tint(v, j == i) }
                onSelect(i)
            }
            btns.add(b)
            r.addView(b)
        }
        btns.forEachIndexed { j, v -> tint(v, j == current) }
        return r
    }

    /** − 값 + 형태로 숫자를 조절하는 줄 */
    private fun stepperRow(
        title: String,
        getText: () -> String,
        onChange: (Int) -> Unit
    ): LinearLayout {
        val r = row()
        val value = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(52)
            text = getText()
        }
        r.addView(label(title))
        r.addView(smallBtn("−") { onChange(-1); value.text = getText() })
        r.addView(value)
        r.addView(smallBtn("+") { onChange(1); value.text = getText() })
        return r
    }

    // ---------------------------------------------------------------- 패널

    fun showPanel() {
        if (panel != null) return
        val cfg = Settings(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(30, 30, 30))
                cornerRadius = dp(10).toFloat()
            }
            alpha = cfg.panelAlpha / 100f
        }

        // ---- 설정 영역 (⚙ 로 펼치기/접기)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }

        box.addView(choiceRow("방식", listOf("구간", "연속"), cfg.mode) {
            cfg.mode = it
            restartIfRunning()
        })
        box.addView(choiceRow("방향", listOf("↓", "↑", "→", "←"), cfg.direction) {
            cfg.direction = it
            restartIfRunning()
        })
        box.addView(stepperRow("간격", { "${fmt(cfg.intervalSec)}초" }) { d ->
            val v = cfg.intervalSec
            val step = when {
                v < 10f -> 0.5f
                v < 60f -> 1f
                else -> 5f
            }
            cfg.intervalSec = (v + d * step).coerceIn(0.5f, 600f)
        })
        box.addView(stepperRow("거리", { "${cfg.stepPercent}%" }) { d ->
            cfg.stepPercent = (cfg.stepPercent + d * 5).coerceIn(10, 80)
        })
        box.addView(stepperRow("스와이프", { "${cfg.swipeMs}ms" }) { d ->
            cfg.swipeMs = (cfg.swipeMs + d * 100).coerceIn(200, 5000)
        })
        box.addView(stepperRow("속도", { "${cfg.speedDpPerSec}dp/s" }) { d ->
            cfg.speedDpPerSec = (cfg.speedDpPerSec + d * 10).coerceIn(10, 800)
        })

        // 투명도 슬라이더
        val alphaText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(40)
            text = "${cfg.panelAlpha}%"
        }
        val seek = SeekBar(this).apply {
            max = 80
            progress = cfg.panelAlpha - 20
            layoutParams = LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val a = 20 + p
                    root.alpha = a / 100f
                    alphaText.text = "$a%"
                    cfg.panelAlpha = a
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val alphaRow = row()
        alphaRow.addView(label("투명도"))
        alphaRow.addView(seek)
        alphaRow.addView(alphaText)
        box.addView(alphaRow)

        // ---- 상단 바: ≡ ▶ ⚙ ✕
        val handle = TextView(this).apply {
            text = "≡"
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(dp(6), 0, dp(8), 0)
        }
        val toggle = smallBtn("▶") { if (running) stop() else start() }
        val gear = smallBtn("⚙") {
            box.visibility = if (box.visibility == View.GONE) View.VISIBLE else View.GONE
        }
        val close = smallBtn("✕") { hidePanel() }
        toggleBtn = toggle

        val bar = row()
        bar.addView(handle)
        bar.addView(toggle)
        bar.addView(gear)
        bar.addView(close)

        root.addView(bar)
        root.addView(box)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
        }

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
                        wm?.updateViewLayout(root, lp)
                    }
                }
                return true
            }
        })

        wm?.addView(root, lp)
        panel = root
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
        toggleBtn?.text = "■"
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
        toggleBtn?.text = "▶"
    }

    /** 방식·방향을 바꾸면 실행 중이던 스크롤을 새 설정으로 다시 시작 */
    private fun restartIfRunning() {
        if (running) {
            stop()
            start()
        }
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
