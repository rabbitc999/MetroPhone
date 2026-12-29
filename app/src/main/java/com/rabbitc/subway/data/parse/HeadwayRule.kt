package com.rabbitc.subway.data.parse

/**
 * 列车发车间隔规则，由 `DataParser` 从原始 JSON 解析得到，表示某条线路在特定时间段和星期内的列车发车间隔。
 * 存储于 `DataCache` 中供运行时刻表计算使用。
 */
class HeadwayRule {
    /** 线路标识 */
    @JvmField var lineId: String? = null
    /** 适用时间段的起始时间，格式为 "HH:mm" */
    @JvmField var startTime: String? = null
    /** 适用时间段的结束时间，格式为 "HH:mm" */
    @JvmField var endTime: String? = null
    /** 列车发车间隔（秒） */
    @JvmField var intervalSeconds: Int = 0
    /** 适用的星期列表，如 ["Monday", "Tuesday"] */
    @JvmField var days: List<String>? = null
}
