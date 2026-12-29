package com.rabbitc.subway.data.parse

/**
 * 拥挤度规则，由 `DataParser` 从原始 JSON 解析得到，表示某方向在特定时间段和星期内的拥挤因子。
 * 存储于 `DataCache` 中供运行时行程时间修正使用。
 */
class CrowdRule {
    /** 方向标识键 */
    @JvmField var directionKey: String? = null
    /** 适用时间段的起始时间，格式为 "HH:mm" */
    @JvmField var startTime: String? = null
    /** 适用时间段的结束时间，格式为 "HH:mm" */
    @JvmField var endTime: String? = null
    /** 拥挤因子，用于修正行程时间 */
    @JvmField var factor: Double = 0.0
    /** 适用的星期列表 */
    @JvmField var days: List<String>? = null
}
