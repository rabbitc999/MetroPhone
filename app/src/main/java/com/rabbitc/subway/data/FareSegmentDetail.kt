package com.rabbitc.subway.data

import android.annotation.SuppressLint
import androidx.annotation.NonNull

/**
 * 票价段明细，表示路径中一段连续乘坐区间的票价构成。
 */
class FareSegmentDetail {
    /** 线路ID */
    @JvmField var lineId: String? = null
    /** 显示名称（含城市前缀） */
    @JvmField var lineDisplayName: String? = null
    /** 本段起点站 */
    @JvmField var startStation: String? = null
    /** 本段终点站 */
    @JvmField var endStation: String? = null
    /** 途径站点列表（含起终点） */
    @JvmField var stations: List<String>? = null
    /** 本段里程（公里） */
    @JvmField var distance: Double = 0.0
    /** 是否为特殊计价线路 */
    @JvmField var isSpecial: Boolean = false
    /** 基础票价（按距离阶梯计算） */
    @JvmField var baseFare: Double = 0.0
    /** 附加费（特殊线路额外费用） */
    @JvmField var surcharge: Double = 0.0
    /** 本段总票价 = baseFare + surcharge */
    @JvmField var totalFare: Double = 0.0
    /** 计价系统 id（metro / intercity / suburban / tram …） */
    @JvmField var fareSystem: String? = "metro"
    /** 计价系统展示名，用于在详情里标注城际铁路这类体系差异 */
    @JvmField var fareSystemName: String? = ""

    /** 返回可读的字符串表示。 */
    @SuppressLint("DefaultLocale")
    @NonNull
    override fun toString(): String {
        return String.format(
            "【%s】%s → %s，%.1f km，%s票价：基础 %.2f + 附加 %.2f = %.2f 元",
            lineDisplayName, startStation, endStation, distance,
            if (isSpecial) "特殊" else "普通", baseFare, surcharge, totalFare,
        )
    }
}
