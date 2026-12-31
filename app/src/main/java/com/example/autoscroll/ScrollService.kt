package com.example.autoscroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView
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
        private val BTN_GRAY = Color.rgb(70, 70, 70)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val timerHandler = Handler(Looper.getMainLooper())
    private val screenHandler = Handler(Looper.getMainLooper())

    private var running = false
    // 시작·정지·일시정지 때마다 올린다. 이전 실행에서 보낸 제스처의 콜백이 뒤늦게 와도 무시하기 위함
    private var generation = 0
    private var paused = false           // 사용자 터치로 잠시 멈춘 상태
    private var ownTouchGuardUntil = 0L  // 우리가 보낸 제스처의 시작 신호를 무시할 시각(uptime)
    private var ownGestureBusyUntil = 0L // 우리가 보낸 제스처 때문에 화면이 움직이는 것으로 볼 시각(uptime)
    private var lastActivityAt = 0L      // 사용자 조작(터치·화면 스크롤)을 마지막으로 감지한 시각(uptime)

    private var panelWanted = false      // ✕로 직접 닫지 않았다면 true (리모컨이 떠 있어야 하는 상태)
    private var hiddenByScreen = false   // 화면 꺼짐/잠금 때문에 숨겨진 상태
    private var panelAddedAt = 0L

    private var wm: WindowManager? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var toggleBtn: ImageView? = null
    private var gearBtn: View? = null
    private var closeBtn: View? = null

    // 연속 스크롤 상태
    private var stroke: GestureDescription.StrokeDescription? = null
    private var curX = 0f
    private var curY = 0f
    private var travelled = 0f

    private var receiverRegistered = false

    // 화면이 꺼지면 스크롤을 멈추고 리모컨을 숨긴다. 화면이 켜지고 잠금이 풀리면 다시 보여준다.
    // 브로드캐스트를 놓치는 경우를 대비해 (1) 화면이 켜진 동안 주기적으로 확인하고
    // (2) 다른 화면으로 전환되는 이벤트에서도 확인한다.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenHandler.removeCallbacks(unlockPoll)
                    stop()
                    hiddenByScreen = true
                    panel?.visibility = View.GONE
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    tryShowAfterScreen()
                    startUnlockPoll()
                }
            }
        }
    }

    private val unlockPoll = object : Runnable {
        override fun run() {
            if (!hiddenByScreen) return
            tryShowAfterScreen()
            if (hiddenByScreen && isInteractive()) screenHandler.postDelayed(this, 700)
        }
    }

    private fun startUnlockPoll() {
        screenHandler.removeCallbacks(unlockPoll)
        if (hiddenByScreen) screenHandler.postDelayed(unlockPoll, 500)
    }

    /**
     * 화면 스크롤 이벤트는 사용자가 조작 중인지 알아내는 용도라 일시정지 중에만 받는다.
     * 항상 받으면 다른 앱이 스크롤할 때마다 이벤트를 만들어 보내야 해서 화면이 버벅일 수 있다.
     */
    private fun setScrollEventsEnabled(enabled: Boolean) {
        try {
            val info = serviceInfo ?: return
            val base = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            val want = if (enabled) base or AccessibilityEvent.TYPE_VIEW_SCROLLED else base
            if (info.eventTypes == want) return
            info.eventTypes = want
            serviceInfo = info
        } catch (_: Exception) {
        }
    }

    private fun isInteractive(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private fun isUnlockedAndOn(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return isInteractive() && !km.isKeyguardLocked
    }

    private fun tryShowAfterScreen() {
        if (!hiddenByScreen || !isUnlockedAndOn()) return
        hiddenByScreen = false
        if (!panelWanted) return
        val v = panel
        if (v == null) showPanel() else v.visibility = View.VISIBLE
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
        setScrollEventsEnabled(false)
        // 접근성을 켜거나 시스템이 서비스를 다시 시작해도 리모컨은 자동으로 띄우지 않는다.
        // 리모컨은 앱에서 '리모컨 표시' 버튼을 눌렀을 때만 showPanel()로 뜬다.
        registerScreenReceiver()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 일시정지 중에 화면이 스크롤되면 사용자가 아직 조작 중(드래그·관성 스크롤)이므로,
        // "마지막 조작" 시각을 갱신해서 이어가기 타이머를 뒤로 미룬다. (우리가 보낸 제스처로 인한 스크롤은 제외)
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val now = SystemClock.uptimeMillis()
            if (running && paused && now >= ownGestureBusyUntil) lastActivityAt = now
            return
        }

        // 안전장치: 화면이 전환될 때 리모컨이 숨겨진 채이거나 창에서 떨어져 나갔으면 복구
        if (hiddenByScreen) {
            tryShowAfterScreen()
            return
        }
        if (!panelWanted) return
        val v = panel
        val stale = v == null ||
            (!v.isAttachedToWindow && SystemClock.uptimeMillis() - panelAddedAt > 1500)
        if (stale && isUnlockedAndOn()) {
            hidePanel()
            showPanel()
        }
    }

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

    /** 선택된 버튼은 흰 바탕에 검정, 나머지는 짙은 회색 바탕에 흰색 */
    private fun tint(v: View, on: Boolean) {
        (v.background as GradientDrawable).setColor(if (on) Color.WHITE else BTN_GRAY)
        val fg = if (on) Color.BLACK else Color.WHITE
        if (v is TextView) v.setTextColor(fg) else if (v is ImageView) v.setColorFilter(fg)
    }

    private fun btnBackground(): GradientDrawable = GradientDrawable().apply {
        setColor(BTN_GRAY)
        cornerRadius = dp(6).toFloat()
    }

    private fun iconBtn(icon: Int, desc: String, onClick: () -> Unit = {}): ImageView =
        ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            contentDescription = desc
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = btnBackground()
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                .apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener { onClick() }
        }

    private fun smallBtn(label: String, onClick: () -> Unit = {}): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 13f
        gravity = Gravity.CENTER
        minWidth = dp(28)
        minHeight = dp(28)
        setPadding(dp(5), dp(1), dp(5), dp(1))
        background = btnBackground()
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
        buttons: List<View>,
        current: Int,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val r = row()
        r.addView(label(title))
        buttons.forEachIndexed { i, b ->
            b.setOnClickListener {
                buttons.forEachIndexed { j, v -> tint(v, j == i) }
                onSelect(i)
            }
            r.addView(b)
        }
        buttons.forEachIndexed { j, v -> tint(v, j == current) }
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
        r.addView(iconBtn(R.drawable.ic_minus, "$title 줄이기") { onChange(-1); value.text = getText() })
        r.addView(value)
        r.addView(iconBtn(R.drawable.ic_plus, "$title 늘리기") { onChange(1); value.text = getText() })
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
        panelWanted = true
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

            box.addView(choiceRow("방식", listOf(smallBtn("구간"), smallBtn("연속")), cfg.mode) {
                cfg.mode = it
            })
            val arrows = listOf(
                iconBtn(R.drawable.ic_down, "아래"),
                iconBtn(R.drawable.ic_up, "위"),
                iconBtn(R.drawable.ic_right, "오른쪽"),
                iconBtn(R.drawable.ic_left, "왼쪽")
            )
            box.addView(choiceRow("방향", arrows, cfg.direction) {
                cfg.direction = it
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
            box.addView(stepperRow("조각길이", { "${fmt(cfg.segmentSec)}초" }) { d ->
                cfg.segmentSec = cfg.segmentSec + d * 0.5f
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
            box.addView(choiceRow("화면유지", listOf(smallBtn("끔"), smallBtn("켬")), if (cfg.keepScreenOn) 1 else 0) {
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
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                progressTintList = ColorStateList.valueOf(Color.WHITE)
                progressBackgroundTintList = ColorStateList.valueOf(Color.GRAY)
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

        // ---- 상단 바: 이동 손잡이, 재생, 설정, 닫기
        val handle = ImageView(this).apply {
            setImageResource(R.drawable.ic_drag)
            setColorFilter(Color.WHITE)
            contentDescription = "리모컨 이동"
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        }
        val toggle = iconBtn(R.drawable.ic_play, "시작/일시정지") {
            // 설정이 열려 있으면 먼저 닫는다
            if (settingsView.visibility == View.VISIBLE) {
                settingsView.visibility = View.GONE
                refreshAlpha()
            }
            if (running) stop() else start()
        }
        val gear = iconBtn(R.drawable.ic_settings, "설정") {
            if (settingsView.visibility == View.GONE) {
                buildBox()   // 앱 화면에서 바꾼 값이 있을 수 있으니 열 때마다 새로 읽는다
                settingsView.visibility = View.VISIBLE
            } else {
                settingsView.visibility = View.GONE
            }
            refreshAlpha()
        }
        val close = iconBtn(R.drawable.ic_close, "닫기") { hidePanel() }
        toggleBtn = toggle
        gearBtn = gear
        closeBtn = close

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
        panelAddedAt = SystemClock.uptimeMillis()

        // 잠금 화면이거나 화면이 꺼져 있으면 숨겨 두고, 풀리면 보여준다
        hiddenByScreen = !isUnlockedAndOn()
        if (hiddenByScreen) {
            root.visibility = View.GONE
            startUnlockPoll()
        }
    }

    fun hidePanel() {
        panelWanted = false
        stop()
        screenHandler.removeCallbacks(unlockPoll)
        panel?.let {
            try {
                wm?.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        panelLp = null
        toggleBtn = null
        gearBtn = null
        closeBtn = null
    }

    /** 앱 화면에서 설정을 저장할 때 실행 중인 스크롤을 멈춘다 */
    fun stopScroll() {
        if (running) stop()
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
        try {
            wm?.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- 시작/정지/일시정지

    /** ⚙ ✕ 버튼은 정지 상태에서만 보인다 */
    private fun setExtraButtonsVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        gearBtn?.visibility = v
        closeBtn?.visibility = v
    }

    private fun start() {
        if (running) return
        running = true
        paused = false
        generation++
        toggleBtn?.setImageResource(R.drawable.ic_pause)
        setExtraButtonsVisible(false)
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
        if (paused) setScrollEventsEnabled(false)
        running = false
        paused = false
        generation++
        handler.removeCallbacksAndMessages(null)
        timerHandler.removeCallbacksAndMessages(null)
        stroke = null
        toggleBtn?.setImageResource(R.drawable.ic_play)
        setExtraButtonsVisible(true)
        applyKeepScreenOn()
    }

    /** 사용자가 화면을 터치했을 때. 우리가 방금 보낸 제스처의 시작 신호는 무시한다 */
    private fun onUserTouch() {
        if (!running) return
        if (SystemClock.uptimeMillis() < ownTouchGuardUntil) return
        pauseForUser()
    }

    /** 마지막 조작으로부터 설정한 시간이 지났을 때만 이어간다. 아직이면 남은 시간만큼 더 기다림 */
    private val resumeCheck = object : Runnable {
        override fun run() {
            if (!running || !paused) return
            val sec = Settings(this@ScrollService).pauseOnTouchSec
            val remain = lastActivityAt + sec * 1000L - SystemClock.uptimeMillis()
            if (remain > 0) handler.postDelayed(this, remain) else resumeAfterPause()
        }
    }

    private fun pauseForUser() {
        if (!running) return
        val sec = Settings(this).pauseOnTouchSec
        if (sec <= 0) return
        handler.removeCallbacksAndMessages(null)
        stroke = null
        paused = true
        generation++
        setScrollEventsEnabled(true)
        lastActivityAt = SystemClock.uptimeMillis()
        toggleBtn?.setImageResource(R.drawable.ic_wait)
        handler.postDelayed(resumeCheck, sec * 1000L)
    }

    private fun resumeAfterPause() {
        if (!running || !paused) return
        paused = false
        setScrollEventsEnabled(false)
        toggleBtn?.setImageResource(R.drawable.ic_pause)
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
            val gen = generation
            ownTouchGuardUntil = SystemClock.uptimeMillis() + 600
            ownGestureBusyUntil = SystemClock.uptimeMillis() + s.swipeMs + 300
            val ok = dispatchGesture(buildStepGesture(s), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (gen == generation) scheduleStep((s.intervalSec * 1000).toLong())
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (gen != generation) return
                    ownGestureBusyUntil = 0L
                    onGestureCancelled { scheduleStep(1000) }
                }
            }, null)
            if (!ok && gen == generation) scheduleStep(1000)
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
     * 손가락을 떼지 않고 천천히 끌고 가는 하나의 긴 스트로크를 "조각"으로 이어 붙인다.
     * 조각 길이는 설정의 '조각길이'로 조절한다(기본 0.5초).
     * 화면의 60% 정도를 지나면 손을 떼고 새로 시작한다.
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
        val speed = s.speedDpPerSec * dm.density          // px/초
        var segMs = (s.segmentSec * 1000f).toLong()
        var segLen = speed * segMs / 1000f
        if (segLen > span) {                               // 조각이 화면보다 길어지지 않게
            segLen = span
            segMs = (span / speed * 1000f).toLong().coerceAtLeast(16L)
        }

        val prev = stroke
        if (prev == null) {
            curX = w / 2 - dx * span / 2
            curY = h / 2 - dy * span / 2
            travelled = 0f
            // 새 스트로크가 시작될 때 생기는 터치 신호는 사용자 터치가 아니므로 잠시 무시
            ownTouchGuardUntil = SystemClock.uptimeMillis() + 600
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

        val gen = generation
        ownGestureBusyUntil = SystemClock.uptimeMillis() + segMs + 300
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(sd).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (gen != generation) {
                        // 그사이 멈췄으면 누르고 있던 가상 손가락만 떼어 준다
                        if (willContinue) liftFinger(sd, endX, endY)
                        return
                    }
                    curX = endX
                    curY = endY
                    travelled = newTravelled
                    stroke = if (willContinue) sd else null
                    continuousStep()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (gen != generation) return
                    ownGestureBusyUntil = 0L
                    stroke = null
                    onGestureCancelled { handler.postDelayed({ continuousStep() }, 500) }
                }
            },
            null
        )
        if (!ok) {
            stroke = null
            if (running && !paused) handler.postDelayed({ continuousStep() }, 500)
        }
    }

    /** 이어 붙이던 스트로크를 그 자리에서 끝내서 가상 손가락을 화면에서 뗀다 */
    private fun liftFinger(sd: GestureDescription.StrokeDescription, x: Float, y: Float) {
        try {
            val path = Path().apply { moveTo(x, y) }
            val end = sd.continueStroke(path, 0, 1, false)
            dispatchGesture(GestureDescription.Builder().addStroke(end).build(), null, null)
        } catch (_: Exception) {
        }
    }
}
