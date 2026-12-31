package com.example.autoscroll

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

class MainActivity : Activity() {

    private val ink = Color.BLACK
    private val muted = Color.parseColor("#6B6B73")
    private val soft = Color.parseColor("#F1F1F3")
    private val line = Color.parseColor("#E4E4E7")

    // 설정값이 바뀔 때 화면을 다시 그리는 함수들
    private val refreshers = mutableListOf<() -> Unit>()
    private val cfg by lazy { Settings(this) }
    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    private fun prefs() = getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun refresh() = refreshers.forEach { it() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = column()
        hero(root)

        val body = column().apply { setPadding(dp(24), dp(8), dp(24), dp(40)) }
        root.addView(body)

        val mode = section(body, "스크롤 방식")
        segmented(mode, listOf("구간" to null, "연속" to null), { cfg.mode }, { cfg.mode = it })
        val modeHint = text("", 13f, muted)
        mode.addView(modeHint, params(top = 10))

        val dir = section(body, "방향")
        segmented(
            dir,
            listOf(
                "아래" to R.drawable.ic_down, "위" to R.drawable.ic_up,
                "오른쪽" to R.drawable.ic_right, "왼쪽" to R.drawable.ic_left
            ),
            { cfg.direction }, { cfg.direction = it }
        )

        val step = section(body, "구간 스크롤")
        stepper(step, "간격", "초", 0.5f, 0.5f, 600f, true,
            { cfg.intervalSec }, { cfg.intervalSec = it })
        stepper(step, "이동 거리", "%", 5f, 10f, 80f, false,
            { cfg.stepPercent.toFloat() }, { cfg.stepPercent = it.toInt() })
        stepper(step, "스와이프 시간", "ms", 100f, 200f, 5000f, false,
            { cfg.swipeMs.toFloat() }, { cfg.swipeMs = it.toInt() })

        val cont = section(body, "연속 스크롤")
        stepper(cont, "속도", "dp/s", 10f, 10f, 800f, false,
            { cfg.speedDpPerSec.toFloat() }, { cfg.speedDpPerSec = it.toInt() })

        refreshers.add {
            val isStep = cfg.mode == 0
            modeHint.text = if (isStep) "정한 시간마다 정한 거리만큼 넘겨요" else "일정한 속도로 계속 흘려요"
            (step.parent as View).visibility = if (isStep) View.VISIBLE else View.GONE
            (cont.parent as View).visibility = if (isStep) View.GONE else View.VISIBLE
        }

        val guide = section(body, "사용 방법")
        listOf(
            "접근성 설정에서 ‘자동 스크롤’을 켜요.",
            "‘리모컨 표시’를 누르고 만화 앱으로 이동해요.",
            "리모컨의 재생 버튼을 누르면 스크롤이 시작돼요.",
            "세 줄 손잡이를 끌어 리모컨을 옮겨요."
        ).forEachIndexed { i, s ->
            guide.addView(text("${i + 1}.  $s", 14f, muted), params(top = 8))
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    /** 상단의 검은 영역: 앱 이름, 접근성 상태, 주요 버튼 */
    private fun hero(root: LinearLayout) {
        val box = column().apply {
            background = GradientDrawable().apply {
                setColor(ink)
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
            setPadding(dp(24), dp(36), dp(24), dp(24))
        }
        box.addView(text("자동 스크롤", 32f, Color.WHITE, true))
        val status = text("", 14f, Color.parseColor("#B4B4BC"))
        box.addView(status, params(top = 6))

        val show = button("리모컨 표시", Color.WHITE, ink, null) {
            val svc = ScrollService.instance
            if (svc == null) {
                Toast.makeText(this, "접근성에서 ‘자동 스크롤’을 먼저 켜주세요", Toast.LENGTH_LONG).show()
            } else {
                svc.showPanel()
            }
        }
        box.addView(show, params(top = 24))
        box.addView(
            button("접근성 설정 열기", ink, Color.WHITE, Color.parseColor("#4A4A52")) {
                startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            params(top = 10)
        )
        refreshers.add {
            val on = ScrollService.instance != null
            status.text = if (on) "● 접근성이 켜져 있어요" else "○ 접근성을 먼저 켜주세요"
            show.alpha = if (on) 1f else 0.4f
        }
        root.addView(box, params())
    }

    /** 제목 + 내용 + 아래 구분선. 내용을 담는 레이아웃을 돌려준다 */
    private fun section(parent: LinearLayout, title: String): LinearLayout {
        val wrap = column()
        val content = column().apply { setPadding(0, dp(20), 0, dp(20)) }
        content.addView(text(title, 17f, ink, true))
        wrap.addView(content)
        wrap.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(MATCH, dp(1)))
        parent.addView(wrap)
        return content
    }

    private fun segmented(
        parent: LinearLayout,
        items: List<Pair<String, Int?>>,
        get: () -> Int,
        set: (Int) -> Unit
    ) {
        val bar = row().apply {
            background = shape(soft, 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        items.forEachIndexed { i, (name, icon) ->
            val v: View = if (icon == null) {
                text(name, 15f, ink, true).apply { gravity = Gravity.CENTER }
            } else {
                ImageView(this).apply {
                    setImageResource(icon)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(0, dp(11), 0, dp(11))
                }
            }
            v.contentDescription = name
            v.setOnClickListener {
                if (get() != i) {
                    ScrollService.instance?.stopScroll()
                    set(i)
                }
            }
            bar.addView(v, LinearLayout.LayoutParams(0, dp(46), 1f))
            refreshers.add {
                val on = get() == i
                v.isSelected = on
                v.background = if (on) shape(ink, 12) else null
                val fg = if (on) Color.WHITE else ink
                if (v is TextView) v.setTextColor(fg) else (v as ImageView).setColorFilter(fg)
            }
        }
        parent.addView(bar, params(top = 12))
    }

    /** 이름 ……… − 값 + (값을 누르면 직접 입력) */
    private fun stepper(
        parent: LinearLayout,
        title: String,
        unit: String,
        stepSize: Float,
        min: Float,
        max: Float,
        decimal: Boolean,
        get: () -> Float,
        set: (Float) -> Unit
    ) {
        fun put(v: Float) = set(v.coerceIn(min, max))
        val value = text("", 16f, ink, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(84)
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { ask(title, get(), decimal) { put(it) } }
        }
        val r = row()
        r.addView(text(title, 15f), LinearLayout.LayoutParams(0, WRAP, 1f))
        r.addView(round(R.drawable.ic_minus, "$title 줄이기") { put(get() - stepSize) })
        r.addView(value)
        r.addView(round(R.drawable.ic_plus, "$title 늘리기") { put(get() + stepSize) })
        refreshers.add { value.text = "${fmt(get())}$unit" }
        parent.addView(r, params(top = 12))
    }

    private fun ask(title: String, current: Float, decimal: Boolean, onOk: (Float) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or
                (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
            setText(fmt(current))
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("확인") { _, _ -> input.text.toString().toFloatOrNull()?.let(onOk) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun round(icon: Int, desc: String, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(ink)
        contentDescription = desc
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = ripple(shape(soft, 20))
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        setOnClickListener { onClick() }
    }

    private fun button(label: String, fill: Int, fg: Int, stroke: Int?, onClick: () -> Unit) =
        text(label, 16f, fg, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(15), 0, dp(15))
            background = ripple(shape(fill, 16).apply { if (stroke != null) setStroke(dp(1), stroke) })
            setOnClickListener { onClick() }
        }

    private fun text(value: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun ripple(bg: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(Color.argb(60, 128, 128, 128)), bg, null)

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun params(top: Int = 0) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun fmt(v: Float): String = if (v % 1f == 0f) v.toInt().toString() else v.toString()

    override fun onResume() {
        super.onResume()
        refresh()
        prefs().registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onPause() {
        prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onPause()
    }

    // 접근성 설정에서 돌아온 직후에도 상태가 갱신되도록
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }
}
