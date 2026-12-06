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
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** 화면 높이의 55%까지만 커지는 스크롤뷰 (설정 항목이 많아도 화면을 넘지 않게) */
private class MaxHeightScrollView(context: Context) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxH = (resources.displayMetrics.heightPixels * 0.55f).toInt()
        super.onMeasure(
            widthMeasureSpec,
            View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST)
        )
    }
}

class ScrollService : AccessibilityService() {

    companion object {
        var instance: ScrollService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val timerHandler = Handler(Looper.getMainLooper())

    private var running = false
    private var paused = false          // 사용자 터치로 잠시 멈춘 상태
    private var gestureInFlight = false // 우리가 보낸 제스처가 진행 중인 동안 true

    private var wm: WindowManager? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var toggleBtn: TextView? = null

    // 연속 스크롤 상태
    private var stroke: GestureDescription.StrokeDescription? = null
    private var curX = 0f
    private var curY = 0f
    private var travelled = 0f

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

    private fun toast(m: String) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    }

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
        minWidth = dp(62)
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

    /** 눌러서 바로 동작하는 버튼들이 한 줄로 늘어선 줄 (프리셋 등) */
    private fun buttonRow(title: String, labels: List<String>, onClick: (Int) -> Unit): LinearLayout {
        val r = row()
        r.addView(label(title))
        labels.forEachIndexed { i, t -> r.addView(smallBtn(t) { onClick(i) }) }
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

        // ---- 설정 영역 (⚙ 로 펼치기/접기). 항목이 많아서 스크롤 가능
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val settingsView = MaxHeightScrollView(this).apply {
            visibility = View.GONE
            addView(box)
        }

        // 설정창이 열려 있으면 불투명(1.0), 닫혀 있으면 저장된 투명도.
        // preview = true 이면 설정창이 열려 있어도 저장된 투명도를 임시로 적용(슬라이더 조절 중 확인용)
        fun refreshAlpha(preview: Boolean = false) {
            root.alpha =
                if (preview || settingsView.visibility != View.VISIBLE) cfg.panelAlpha / 100f else 1f
        }

        fun buildBox() {
            box.removeAllViews()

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

            box.addView(stepperRow("터치정지", {
                if (cfg.pauseOnTouchSec == 0) "끔" else "${cfg.pauseOnTouchSec}초"
            }) { d ->
                cfg.pauseOnTouchSec = cfg.pauseOnTouchSec + d
            })
            box.addView(stepperRow("종료타이머", {
                if (cfg.timerMin == 0) "끔" else "${cfg.timerMin}분"
            }) { d ->
                cfg.timerMin = cfg.timerMin + d * 5
            })
            box.addView(choiceRow("화면유지", listOf("끔", "켬"), if (cfg.keepScreenOn) 1 else 0) {
                cfg.keepScreenOn = (it == 1)
                applyKeepScreenOn()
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
                    var tracking = false

                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val a = 20 + p
                        alphaText.text = "$a%"
                        cfg.panelAlpha = a
                        if (tracking) refreshAlpha(preview = true)
                    }

                    override fun onStartTrackingTouch(sb: SeekBar?) {
                        tracking = true
                        refreshAlpha(preview = true)
                    }

                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        tracking = false
                        refreshAlpha()
                    }
                })
            }
            val alphaRow = row()
            alphaRow.addView(label("투명도"))
            alphaRow.addView(seek)
            alphaRow.addView(alphaText)
            box.addView(alphaRow)

            // 프리셋 (방식·방향·간격·거리·스와이프 시간·속도를 묶어서 저장)
            box.addView(buttonRow("프리셋 불러오기", listOf("1", "2", "3")) { i ->
                if (cfg.loadPreset(i + 1)) {
                    restartIfRunning()
                    buildBox()
                    toast("프리셋 ${i + 1}을 불러왔어요")
                } else {
                    toast("프리셋 ${i + 1}은 비어 있어요")
                }
            })
            box.addView(buttonRow("프리셋 저장", listOf("1", "2", "3")) { i ->
                cfg.savePreset(i + 1)
                toast("현재 설정을 프리셋 ${i + 1}에 저장했어요")
            })
        }
        buildBox()

        // ---- 상단 바: ≡ ▶ ⚙ ✕
        val handle = TextView(this).apply {
            text = "≡"
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(dp(6), 0, dp(8), 0)
        }
        val toggle = smallBtn("▶") {
            // 설정이 열려 있으면 먼저 닫는다
            if (settingsView.visibility == View.VISIBLE) {
                settingsView.visibility = View.GONE
                refreshAlpha()
            }
            if (running) stop() else start()
        }
        val gear = smallBtn("⚙") {
            settingsView.visibility =
                if (settingsView.visibility == View.GONE) View.VISIBLE else View.GONE
            refreshAlpha()
        }
        val close = smallBtn("✕") { hidePanel() }
        toggleBtn = toggle

        val bar = row()
        bar.addView(handle)
        bar.addView(toggle)
        bar.addView(gear)
        bar.addView(close)

        root.addView(bar)
        root.addView(settingsView)

        // ---- 창 설정 (저장된 위치 복원)
        val dm = resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (cfg.panelX >= 0) {
                cfg.panelX.coerceAtMost((dm.widthPixels - dp(48)).coerceAtLeast(0))
            } else dp(16)
            y = if (cfg.panelY >= 0) {
                cfg.panelY.coerceAtMost((dm.heightPixels - dp(48)).coerceAtLeast(0))
            } else dp(120)
        }

        // ≡ 손잡이를 끌어서 패널 이동 (손을 떼면 위치 저장)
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
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        cfg.panelX = lp.x.coerceAtLeast(0)
                        cfg.panelY = lp.y.coerceAtLeast(0)
                    }
                }
                return true
            }
        })

        // 패널 바깥(= 다른 앱 화면)을 사용자가 터치하면 일시정지
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) onUserTouch()
            false
        }

        wm?.addView(root, lp)
        panel = root
        panelLp = lp
    }

    fun hidePanel() {
        stop()
        panel?.let { wm?.removeView(it) }
        panel = null
        panelLp = null
        toggleBtn = null
    }

    /** 스크롤 실행 중에만 화면 켜짐 유지 (설정에서 끌 수 있음) */
    private fun applyKeepScreenOn() {
        val lp = panelLp ?: return
        val v = panel ?: return
        val want = running && Settings(this).keepScreenOn
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val has = (lp.flags and flag) != 0
        if (want == has) return
        lp.flags = if (want) lp.flags or flag else lp.flags and flag.inv()
        wm?.updateViewLayout(v, lp)
    }

    // ---------------------------------------------------------------- 시작/정지/일시정지

    private fun start() {
        if (running) return
        running = true
        paused = false
        toggleBtn?.text = "■"
        applyKeepScreenOn()

        val s = Settings(this)
        timerHandler.removeCallbacksAndMessages(null)
        if (s.timerMin > 0) {
            timerHandler.postDelayed({
                if (running) {
                    stop()
                    toast("타이머가 끝나서 자동 스크롤을 멈췄어요")
                }
            }, s.timerMin * 60_000L)
        }

        if (s.mode == 0) {
            scheduleStep((s.intervalSec * 1000).toLong())
        } else {
            stroke = null
            continuousStep()
        }
    }

    private fun stop() {
        running = false
        paused = false
        gestureInFlight = false
        handler.removeCallbacksAndMessages(null)
        timerHandler.removeCallbacksAndMessages(null)
        stroke = null
        toggleBtn?.text = "▶"
        applyKeepScreenOn()
    }

    /** 방식·방향을 바꾸면 실행 중이던 스크롤을 새 설정으로 다시 시작 */
    private fun restartIfRunning() {
        if (running) {
            stop()
            start()
        }
    }

    /** 사용자가 화면을 터치했을 때 (우리가 보낸 제스처가 진행 중일 때 생긴 터치는 무시) */
    private fun onUserTouch() {
        if (!running || gestureInFlight) return
        pauseForUser()
    }

    private fun pauseForUser() {
        if (!running) return
        val sec = Settings(this).pauseOnTouchSec
        if (sec <= 0) return
        handler.removeCallbacksAndMessages(null)
        stroke = null
        paused = true
        toggleBtn?.text = "⏸"
        handler.postDelayed({ resumeAfterPause() }, sec * 1000L)
    }

    private fun resumeAfterPause() {
        if (!running || !paused) return
        paused = false
        toggleBtn?.text = "■"
        val s = Settings(this)
        if (s.mode == 0) {
            scheduleStep((s.intervalSec * 1000).toLong())
        } else {
            stroke = null
            continuousStep()
        }
    }

    /** 제스처가 취소됐다 = 사용자가 화면을 만졌을 가능성이 큼 */
    private fun onGestureCancelled(retry: () -> Unit) {
        if (!running) return
        if (Settings(this).pauseOnTouchSec > 0) pauseForUser() else retry()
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
            if (!running || paused) return@postDelayed
            val s = Settings(this)
            gestureInFlight = true
            val ok = dispatchGesture(buildStepGesture(s), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    if (running && !paused) scheduleStep((s.intervalSec * 1000).toLong())
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    onGestureCancelled { scheduleStep(1000) }
                }
            }, null)
            if (!ok) {
                gestureInFlight = false
                if (running && !paused) scheduleStep(1000)
            }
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
        if (!running || paused) return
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

        gestureInFlight = true
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(sd).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    if (!running || paused) {
                        stroke = null
                        return
                    }
                    curX = endX
                    curY = endY
                    travelled = newTravelled
                    stroke = if (willContinue) sd else null
                    continuousStep()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    stroke = null
                    onGestureCancelled { handler.postDelayed({ continuousStep() }, 500) }
                }
            },
            null
        )
        if (!ok) {
            gestureInFlight = false
            stroke = null
            if (running && !paused) handler.postDelayed({ continuousStep() }, 500)
        }
    }
}
