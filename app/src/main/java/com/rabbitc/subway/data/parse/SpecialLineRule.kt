package com.rabbitc.subway.data.parse

/**
 * 特殊线路票价规则，由 `DataParser` 从原始 JSON 解析得到，表示特殊线路的完整票价配置。
 * 包含统一票价、分段票价、线性延伸和区间附加费，存储于 `DataCache` 中供运行时票价计算使用。
 */
class SpecialLineRule {
    /** 单条线路标识（兼容旧逻辑） */
    @JvmField var lineId: String? = null
    /** 线路组列表（新逻辑） */
    @JvmField var useLines: List<String>? = null
    /** 统一票价（元），当所有区间票价相同时使用 */
    @JvmField var all: Double? = null
    /** 区间附加费列表 */
    @JvmField var surcharge: List<Surcharge>? = null
    // 新增完整票价配置
    /** 默认票价（元） */
    @JvmField var defaultFare: Double? = null
    /** 票价分段列表 */
    @JvmField var segments: List<FareSegment>? = null
    /** 线性延伸票价规则 */
    @JvmField var linearExtension: LinearExtension? = null
}
