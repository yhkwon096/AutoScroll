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
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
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

        root.addView(TextView(this).apply {
            text = "1) 아래 버튼으로 접근성 설정에 들어가 '자동 스크롤'을 켜세요.\n" +
                "2) 켜면 화면에 ▶ 시작 패널이 뜹니다. 만화 앱으로 이동해 ▶ 를 누르세요.\n" +
                "3) ≡ 를 끌면 패널 위치를 옮길 수 있어요."
        })

        root.addView(Button(this).apply {
            text = "접근성 설정 열기"
            setOnClickListener {
                startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        root.addView(Button(this).apply {
            text = "컨트롤 패널 다시 표시"
            setOnClickListener {
                val svc = ScrollService.instance
                if (svc == null) {
                    Toast.makeText(context, "접근성에서 '자동 스크롤'을 먼저 켜주세요", Toast.LENGTH_LONG).show()
                } else {
                    svc.showPanel()
                }
            }
        })

        root.addView(label("스크롤 방식"))
        val modeGroup = RadioGroup(this)
        modeGroup.addView(RadioButton(this).apply { text = "구간 스크롤 (N초마다 일정 거리)" })
        modeGroup.addView(RadioButton(this).apply { text = "연속 스크롤 (일정 속도로 꾸준히)" })
        root.addView(modeGroup)
        (modeGroup.getChildAt(s.mode) as RadioButton).isChecked = true

        root.addView(label("스크롤 방향"))
        val dirSpinner = Spinner(this)
        dirSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("아래로", "위로", "오른쪽으로", "왼쪽으로")
        )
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

        root.addView(Button(this).apply {
            text = "설정 저장"
            setOnClickListener {
                s.mode = if ((modeGroup.getChildAt(1) as RadioButton).isChecked) 1 else 0
                s.direction = dirSpinner.selectedItemPosition
                s.intervalSec = (intervalEt.text.toString().toFloatOrNull() ?: 5f).coerceIn(0.5f, 600f)
                s.stepPercent = (stepEt.text.toString().toIntOrNull() ?: 50).coerceIn(10, 80)
                s.swipeMs = (swipeEt.text.toString().toIntOrNull() ?: 1000).coerceIn(200, 5000)
                s.speedDpPerSec = (speedEt.text.toString().toIntOrNull() ?: 100).coerceIn(10, 800)
                Toast.makeText(context, "저장했어요. 다음 스크롤부터 적용돼요", Toast.LENGTH_SHORT).show()
            }
        })

        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }
}
