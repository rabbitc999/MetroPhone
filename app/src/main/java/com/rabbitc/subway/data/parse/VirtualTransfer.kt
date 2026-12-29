package com.rabbitc.subway.data.parse

/**
 * 虚拟换乘规则，由 `DataParser` 从原始 JSON 解析得到，表示两个车站之间的虚拟换乘信息。
 * 存储于 `DataCache` 中供运行时路径规划使用。
 */
class VirtualTransfer {
    /** 换乘起点车站名称 */
    @JvmField var stationA: String? = null
    /** 换乘终点车站名称 */
    @JvmField var stationB: String? = null
    /** 换乘步行时间（分钟） */
    @JvmField var timeMinutes: Int = 0
    /** 是否需要重新安检 */
    @JvmField var securityCheck: Boolean = false
    /** 换乘途经方向指引列表 */
    @JvmField var viaDirections: List<String>? = null
    /** 未来撤销：现在可用，未来模式不存在（深理工↔梅塘步行接驳） */
    @JvmField var futureRemoved: Boolean = false
    /** 计价方式："continuous"（连续计价）或 "split"（分段计价） */
    @JvmField var fareMode: String? = null
    /** 连续计价时限（分钟） */
    @JvmField var limitMinutes: Int = 0
    /** 推荐交通方式："walk" 或 "bus"；缺省为 "walk" */
    @JvmField var mode: String? = null
    /** 接驳公交线路 */
    @JvmField var busLines: List<String>? = null
    /** 可选交通方式列表 */
    @JvmField var modes: List<Mode>? = null
    /** 接驳说明 */
    @JvmField var note: String? = null

    /** 一种可选的接驳交通方式。 */
    class Mode {
        @JvmField var mode: String? = null
        @JvmField var minutes: Int = 0
        @JvmField var label: String? = null
        @JvmField var lines: List<String>? = null
    }
}
