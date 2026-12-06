package com.example.autoscroll

import android.content.Context

class Settings(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 0 = 구간 스크롤(N초마다 일정 거리), 1 = 연속 스크롤(일정 속도) */
    var mode: Int
        get() = p.getInt("mode", 0)
        set(v) { p.edit().putInt("mode", v).apply() }

    /** 0 = 아래, 1 = 위, 2 = 오른쪽, 3 = 왼쪽 (보고 싶은 쪽 방향) */
    var direction: Int
        get() = p.getInt("direction", 0)
        set(v) { p.edit().putInt("direction", v).apply() }

    /** 구간 스크롤: 스크롤 간격(초) */
    var intervalSec: Float
        get() = p.getFloat("intervalSec", 5f)
        set(v) { p.edit().putFloat("intervalSec", v).apply() }

    /** 구간 스크롤: 한 번에 이동할 거리 (화면 길이 대비 %) */
    var stepPercent: Int
        get() = p.getInt("stepPercent", 50)
        set(v) { p.edit().putInt("stepPercent", v).apply() }

    /** 구간 스크롤: 스와이프에 걸리는 시간(ms). 길수록 천천히 밀어서 관성이 줄어듦 */
    var swipeMs: Int
        get() = p.getInt("swipeMs", 1000)
        set(v) { p.edit().putInt("swipeMs", v).apply() }

    /** 연속 스크롤: 속도 (dp/초) */
    var speedDpPerSec: Int
        get() = p.getInt("speedDpPerSec", 100)
        set(v) { p.edit().putInt("speedDpPerSec", v).apply() }

    /** 연속 스크롤: 한 번에 보내는 조각 길이(초). 길수록 끊김이 줄지만 터치 반응은 느려짐 */
    var segmentSec: Float
        get() = p.getFloat("segmentSec", 1.5f)
        set(v) { p.edit().putFloat("segmentSec", v.coerceIn(0.5f, 5f)).apply() }

    /** 플로팅 창 불투명도 (%, 20~100) */
    var panelAlpha: Int
        get() = p.getInt("panelAlpha", 85)
        set(v) { p.edit().putInt("panelAlpha", v.coerceIn(20, 100)).apply() }

    /** 스크롤 실행 중 화면이 꺼지지 않게 유지 */
    var keepScreenOn: Boolean
        get() = p.getBoolean("keepScreenOn", true)
        set(v) { p.edit().putBoolean("keepScreenOn", v).apply() }

    /** 화면을 터치하면 일시정지하고, 이 시간(초) 뒤에 이어서 스크롤. 0 = 사용 안 함 */
    var pauseOnTouchSec: Int
        get() = p.getInt("pauseOnTouchSec", 5)
        set(v) { p.edit().putInt("pauseOnTouchSec", v.coerceIn(0, 30)).apply() }

    /** 시작 후 이 시간(분)이 지나면 자동 정지. 0 = 사용 안 함 */
    var timerMin: Int
        get() = p.getInt("timerMin", 0)
        set(v) { p.edit().putInt("timerMin", v.coerceIn(0, 180)).apply() }

    /** 플로팅 창 위치 (-1 = 저장된 값 없음) */
    var panelX: Int
        get() = p.getInt("panelX", -1)
        set(v) { p.edit().putInt("panelX", v).apply() }

    var panelY: Int
        get() = p.getInt("panelY", -1)
        set(v) { p.edit().putInt("panelY", v).apply() }

    // ------------------------------------------------------------ 프리셋 (슬롯 1~3)
    // 저장 항목: 방식, 방향, 간격, 이동 거리, 스와이프 시간, 속도

    fun savePreset(slot: Int) {
        val v = "$mode,$direction,$intervalSec,$stepPercent,$swipeMs,$speedDpPerSec"
        p.edit().putString("preset$slot", v).apply()
    }

    /** 저장된 프리셋을 현재 설정으로 불러온다. 비어 있으면 false */
    fun loadPreset(slot: Int): Boolean {
        val str = p.getString("preset$slot", null) ?: return false
        val t = str.split(",")
        if (t.size != 6) return false
        mode = t[0].toIntOrNull() ?: mode
        direction = t[1].toIntOrNull() ?: direction
        intervalSec = t[2].toFloatOrNull() ?: intervalSec
        stepPercent = t[3].toIntOrNull() ?: stepPercent
        swipeMs = t[4].toIntOrNull() ?: swipeMs
        speedDpPerSec = t[5].toIntOrNull() ?: speedDpPerSec
        return true
    }
}
