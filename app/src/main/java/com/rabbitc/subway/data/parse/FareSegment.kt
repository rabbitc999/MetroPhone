package com.rabbitc.subway.data.parse

// ========================= 内部数据类 =========================
/**
 * 票价分段，由 `DataParser` 从原始 JSON 解析得到，表示某段距离区间内的票价。
 * 存储于 `DataCache` 中供运行时票价计算使用。
 */
class FareSegment {
    /** 区间起始里程（公里） */
    @JvmField var rangeStart: Double = 0.0
    /** 区间结束里程（公里） */
    @JvmField var rangeEnd: Double = 0.0
    /** 该区间内的票价（元） */
    @JvmField var fare: Double = 0.0
}
