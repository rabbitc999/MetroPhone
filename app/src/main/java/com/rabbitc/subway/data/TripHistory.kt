package com.rabbitc.subway.data

import java.io.Serializable
import java.util.ArrayList

/**
 * 历史行程记录 — 记录一次路线查询的完整信息。
 *
 * <p>在 MainActivity 路线规划成功后自动保存，可在 TripHistoryActivity 中查看。</p>
 *
 * @see com.rabbitc.subway.utils.TripHistoryManager
 */
class TripHistory @JvmOverloads constructor(
    /** 起点站 */
    @JvmField var startStation: String? = null,
    /** 终点站 */
    @JvmField var endStation: String? = null,
    /** 查询时间戳（毫秒） */
    @JvmField var timestamp: Long = 0L,
) : Serializable {
    /** 城市名称 */
    @JvmField var city: String? = ""
    /** 总里程（公里） */
    @JvmField var distanceKm: Double = 0.0
    /** 换乘次数 */
    @JvmField var transfers: Int = 0
    /** 总票价（元） */
    @JvmField var fare: Double = 0.0
    /** 总耗时（分钟） */
    @JvmField var timeMinutes: Double = 0.0
    /** 途经站点序列（含换乘路径中的所有站名） */
    @JvmField var stations: MutableList<String> = ArrayList()
    /** 完整路径节点（格式为 "dirKey|station"） */
    @JvmField var pathNodes: MutableList<String> = ArrayList()
    /** 路径分段列表 */
    @JvmField var segments: MutableList<RouteSegment> = ArrayList()
    /** 特殊线路票价（元） */
    @JvmField var specialMoney: Double = 0.0
    /** 乘坐站数 */
    @JvmField var stationCount: Int = 0
    /** 查询模式（如 "最短时间" / "最少换乘" / "最不拥挤"） */
    @JvmField var mode: String? = null
    /** 是否需要在起点或终点补充步行提示。 */
    @JvmField var walkSuggestion: Boolean = false

    /** 获取行程方向的显示文本（"A → B"）。 */
    val routeText: String
        get() = "$startStation → $endStation"

    /** 获取耗时显示文本。 */
    val timeText: String
        get() = String.format("%.0f分钟", timeMinutes)

    /** 获取票价显示文本。 */
    val fareText: String
        get() = String.format("%.0f元", fare)

    /** 判断两条行程是否为同一条（起终点 + 时间戳相同）。用于双向同步合并时去重。 */
    fun sameAs(other: TripHistory?): Boolean {
        return other != null &&
            timestamp == other.timestamp &&
            startStation != null && startStation == other.startStation &&
            endStation != null && endStation == other.endStation
    }

    companion object {
        private const val serialVersionUID = 1L
    }
}
