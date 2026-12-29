package com.rabbitc.subway.data.parse

/**
 * 运营时间规则，由 `DataParser` 从原始 JSON 解析得到，表示某条线路或全局的运营时间。
 * 存储于 `DataCache` 中供运行时运营状态判断使用。
 */
class OpenTimeRule {
    /** 线路标识，可为 null 表示全局规则 */
    @JvmField var lineId: String? = null
    /** 运营开始时间，格式为 "HH:mm" */
    @JvmField var startTime: String? = null
    /** 运营结束时间，格式为 "HH:mm" */
    @JvmField var endTime: String? = null
    /** 适用的星期列表 */
    @JvmField var days: List<String>? = null
}
