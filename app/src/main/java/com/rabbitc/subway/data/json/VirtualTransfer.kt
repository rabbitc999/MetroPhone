package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 虚拟换乘模型，定义两个物理上不相连的站点之间的虚拟换乘关系。
 * 用于计算需出站再入站的换乘路径及时间。
 * <p>
 * JSON 侧统一用下划线命名（{@code station_a} / {@code time_minutes} …），
 * 同时通过 {@code alternate} 兼容早期驼峰写法。
 * </p>
 */
class VirtualTransfer {

    /** 换乘起始站名 */
    @field:SerializedName(value = "station_a", alternate = ["stationA"])
    @JvmField var stationA: String? = null

    /** 换乘目的站名 */
    @field:SerializedName(value = "station_b", alternate = ["stationB"])
    @JvmField var stationB: String? = null

    /** 虚拟换乘所需时间（分钟），即两站之间的出站步行时间 */
    @field:SerializedName(value = "time_minutes", alternate = ["timeMinutes"])
    @JvmField var timeMinutes: Int = 0

    /** 是否需要重新安检 */
    @field:SerializedName(value = "security_check", alternate = ["securityCheck"])
    @JvmField var securityCheck: Boolean = false

    /** 换乘途经的方向键列表，用于指定特定方向的换乘路径 */
    @field:SerializedName(value = "via_directions", alternate = ["viaDirections"])
    @JvmField var viaDirections: List<String>? = null

    /**
     * 未来撤销：现在模式可用，未来模式下这条虚拟换乘不再存在
     * （例如深理工↔梅塘的步行接驳，未来由 6 支线北延取代）。
     */
    @field:SerializedName(value = "future_removed", alternate = ["futureRemoved"])
    @JvmField var futureRemoved: Boolean? = null

    /** 计价方式："continuous"（连续计价）或 "split"（分段计价）；缺省按分段计价 */
    @field:SerializedName(value = "fare_mode", alternate = ["fareMode"])
    @JvmField var fareMode: String? = null

    /** 连续计价时限（分钟），如武汉汉口火车站 ↔ 汉口站北广场为 45 分钟 */
    @field:SerializedName(value = "limit_minutes", alternate = ["limitMinutes"])
    @JvmField var limitMinutes: Int = 0

    /** 远距脱网接驳的推荐交通方式："walk" 或 "bus"；缺省为 "walk" */
    @field:SerializedName(value = "mode")
    @JvmField var mode: String? = null

    /** 接驳公交线路（与 {@link #mode} = "bus" 配套） */
    @field:SerializedName(value = "bus_lines", alternate = ["busLines"])
    @JvmField var busLines: List<String>? = null

    /** 可选交通方式列表，参考 MetroEditor 的 modes 结构 */
    @field:SerializedName(value = "modes")
    @JvmField var modes: List<TransferMode>? = null

    /** 接驳说明（换乘走法、票价、运营时间等） */
    @field:SerializedName(value = "note")
    @JvmField var note: String? = null

    /** 一种可选的接驳交通方式。 */
    class TransferMode {
        /** "walk" 或 "bus" */
        @field:SerializedName(value = "mode") @JvmField var mode: String? = null
        /** 该方式耗时（分钟） */
        @field:SerializedName(value = "minutes") @JvmField var minutes: Int = 0
        /** 展示标签 */
        @field:SerializedName(value = "label") @JvmField var label: String? = null
        /** 该方式对应的公交线路 */
        @field:SerializedName(value = "lines") @JvmField var lines: List<String>? = null
    }
}
