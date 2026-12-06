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

    /** 플로팅 창 불투명도 (%, 20~100) */
    var panelAlpha: Int
        get() = p.getInt("panelAlpha", 85)
        set(v) { p.edit().putInt("panelAlpha", v.coerceIn(20, 100)).apply() }
}
