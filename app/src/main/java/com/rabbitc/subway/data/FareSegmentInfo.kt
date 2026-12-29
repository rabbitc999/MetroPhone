package com.rabbitc.subway.data

/**
 * 票价计算中的分段信息，表示路径中一段连续同方向的行驶区间。
 * <p>
 * 用于票价计算器 [com.rabbitc.subway.algorithm.FareCalculator]。
 * </p>
 */
class FareSegmentInfo {
    /** 方向键（lineId|start|end） */
    @JvmField var dirKey: String? = null

    /** 线路ID */
    @JvmField var lineId: String? = null

    /** 该分段内的站点列表（按顺序） */
    @JvmField var stations: List<String>? = null

    /** 该分段的总距离（km） */
    @JvmField var distance: Double = 0.0
}
