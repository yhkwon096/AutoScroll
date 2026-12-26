package com.example.autoscroll

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Settings(this)
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val pad = dp(16)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 2)
        }

        fun label(t: String) = TextView(this).apply {
            text = t
            textSize = 16f
            setPadding(0, pad, 0, 0)
        }

        fun field(value: String, decimal: Boolean) = EditText(this).apply {
            setText(value)
            inputType = if (decimal) {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else {
                InputType.TYPE_CLASS_NUMBER
            }
        }

        // 버튼 위쪽에 간격을 두고 추가
        fun addButton(label: String, topMarginDp: Int, onClick: (Button) -> Unit): Button {
            val b = Button(this).apply { text = label }
            b.setOnClickListener { onClick(b) }
            root.addView(
                b,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(topMarginDp) }
            )
            return b
        }

        root.addView(TextView(this).apply {
            text = "1) 아래 버튼으로 접근성 설정에 들어가 '자동 스크롤'을 켜세요.\n" +
                "2) 이 앱으로 돌아와 '리모컨 표시'를 누르면 리모컨이 뜹니다. (접근성을 켜도 자동으로 뜨지 않아요)\n" +
                "3) 만화 앱으로 이동해 ▶ 를 누르세요. ≡ 를 끌면 리모컨 위치를 옮길 수 있어요.\n" +
                "4) ✕ 로 닫았다면 다시 '리모컨 표시'를 누르세요."
        })

        addButton("접근성 설정 열기", 16) {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        addButton("리모컨 표시", 12) {
            val svc = ScrollService.instance
            if (svc == null) {
                Toast.makeText(this, "접근성에서 '자동 스크롤'을 먼저 켜주세요", Toast.LENGTH_LONG).show()
            } else {
                svc.showPanel()
            }
        }

        root.addView(label("스크롤 방식"))
        val modeGroup = RadioGroup(this)
        modeGroup.addView(RadioButton(this).apply { text = "구간 스크롤 (N초마다 일정 거리)" })
        modeGroup.addView(RadioButton(this).apply { text = "연속 스크롤 (일정 속도로 꾸준히)" })
        root.addView(modeGroup)
        (modeGroup.getChildAt(s.mode) as RadioButton).isChecked = true

        root.addView(label("스크롤 방향"))
        val dirSpinner = Spinner(this)
        val dirAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf("아래로", "위로", "오른쪽으로", "왼쪽으로")
        )
        dirAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        dirSpinner.adapter = dirAdapter
        dirSpinner.setSelection(s.direction)
        root.addView(dirSpinner)

        root.addView(label("[구간] 스크롤 간격 (초)"))
        val intervalEt = field(s.intervalSec.toString(), true)
        root.addView(intervalEt)

        root.addView(label("[구간] 한 번에 이동할 거리 (화면 길이 대비 %, 10~80)"))
        val stepEt = field(s.stepPercent.toString(), false)
        root.addView(stepEt)

        root.addView(label("[구간] 스와이프 시간 (ms, 200~5000) - 길수록 관성이 줄어요"))
        val swipeEt = field(s.swipeMs.toString(), false)
        root.addView(swipeEt)

        root.addView(label("[연속] 속도 (dp/초, 10~800)"))
        val speedEt = field(s.speedDpPerSec.toString(), false)
        root.addView(speedEt)

        addButton("설정 저장", 24) {
            s.mode = if ((modeGroup.getChildAt(1) as RadioButton).isChecked) 1 else 0
            s.direction = dirSpinner.selectedItemPosition
            s.intervalSec = (intervalEt.text.toString().toFloatOrNull() ?: 5f).coerceIn(0.5f, 600f)
            s.stepPercent = (stepEt.text.toString().toIntOrNull() ?: 50).coerceIn(10, 80)
            s.swipeMs = (swipeEt.text.toString().toIntOrNull() ?: 1000).coerceIn(200, 5000)
            s.speedDpPerSec = (speedEt.text.toString().toIntOrNull() ?: 100).coerceIn(10, 800)
            Toast.makeText(this, "저장했어요. 다음 스크롤부터 적용돼요", Toast.LENGTH_SHORT).show()
        }

        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }
}
