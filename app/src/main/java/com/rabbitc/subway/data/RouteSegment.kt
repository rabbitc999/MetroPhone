package com.rabbitc.subway.data

import java.io.Serializable

/**
 * 行程分段信息，用于展示路径中每一段的具体细节。
 * <p>
 * 由 [com.rabbitc.subway.algorithm.MetroGraph.getRouteSegments] 构建。
 * </p>
 */
class RouteSegment(
    /** 该段起点站名 */
    @JvmField var startStation: String?,
    /** 线路ID */
    @JvmField var lineId: String?,
    /** 线路显示名称 */
    @JvmField var lineName: String?,
    /** 行驶方向描述（如 "番禺广场" 或 "内环"） */
    @JvmField var direction: String?,
    /** 该段终点站名 */
    @JvmField var endStation: String?,
    /** 该段内经过的站点数（区间数） */
    @JvmField var stationCount: Int,
    /** 该段起点是否需要出站换乘（仅对非首段有效） */
    @JvmField var isOutStationTransfer: Boolean,
    /** 方向键（lineId|start|end） */
    @JvmField var dirKey: String?,
) : Serializable {
    /**
     * 异名换乘（虚拟换乘）的站外步行分钟数。
     * <p>大于 0 表示这一段是从上一段终点站走出站、步行到本段起点站，
     * 两座站不是同一个站；0 表示同站换乘。</p>
     */
    @JvmField var virtualWalkMinutes: Int = 0

    /**
     * 本段下车后还要站外步行到的车站名（终点正好落在虚拟换乘另一头时使用）。
     * <p>非空表示在这里下车，走出站步行到 [walkOutTo] 就是目的地，
     * 这段步行不坐车，所以不再生成乘车段。</p>
     */
    @JvmField var walkOutTo: String? = null

    /** 下车后站外步行的分钟数，配合 [walkOutTo] 使用。 */
    @JvmField var walkOutMinutes: Int = 0

    /** 本段是否为站外步行段（虚拟换乘的步行那一截，不坐车） */
    @JvmField var isWalk: Boolean = false

    /** 步行段的分钟数（[isWalk] 为 true 时有效） */
    @JvmField var walkMinutes: Int = 0

    /** 站外接驳方式："walk" 或 "bus"（远距脱网线路可用公交接驳） */
    @JvmField var walkMode: String? = null

    /** 公交接驳线路名列表（[walkMode] 为 "bus" 时有效） */
    @JvmField var walkBusLines: List<String>? = null

    /** 接驳说明（线路、票价、时限等，可为空） */
    @JvmField var walkNote: String? = null

    /** 生成站外接驳提示；远距脱网线路用公交接驳时写出线路名与耗时。 */
    fun walkOutHint(): String {
        val to = if (isWalk) endStation else walkOutTo
        val minutes = if (isWalk) walkMinutes else walkOutMinutes
        val bus = "bus" == walkMode && !walkBusLines.isNullOrEmpty()
        if (bus) {
            return "下车换乘 " + walkBusLines!!.joinToString("、") +
                " 约 " + minutes + " 分钟到" + to
        }
        return "下车出站步行 " + minutes + " 分钟到" + to
    }

    companion object {
        private const val serialVersionUID = 1L
    }
}
