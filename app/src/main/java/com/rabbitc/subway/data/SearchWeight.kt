package com.rabbitc.subway.data

import android.content.Context
import com.rabbitc.subway.algorithm.FareCalculator
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.utils.GraphKeyUtils

/**
 * 多维度搜索权重配置，用于地铁路径规划中各因素的加权计算。
 *
 * <p>搜索时使用的权重包括：距离、换乘次数、时间、站点数，以及可选的拥挤度。
 * 票价权重仅用于最终路径的综合价值计算（[computeValue]），不参与路径搜索过程。</p>
 *
 * <p>预置方案：</p>
 * <ul>
 *   <li>[getShortestWeight] — 最短距离搜索（仅距离权重为 1）</li>
 *   <li>[fromContext] — 从 SharedPreferences 读取用户自定义权重</li>
 * </ul>
 *
 * @see com.rabbitc.subway.algorithm.MetroGraph
 */
class SearchWeight @JvmOverloads constructor(
    /** 距离权重（公里数），值越大越偏向短距离路径 */
    @JvmField val distanceWeight: Double,
    /** 换乘权重（换乘次数），值越大越偏向少换乘路径 */
    @JvmField val transferWeight: Double,
    /** 票价权重，仅用于最终价值计算，搜索时不使用 */
    @JvmField val moneyWeight: Double,
    /** 时间权重（分钟数），搜索时使用，值越大越偏向省时路径 */
    @JvmField val timeWeight: Double,
    /** 站点数权重，值越大越偏向少站点路径 */
    @JvmField val stationWeight: Double,
    /** 拥挤度权重，值越大越偏向避开拥挤路段 */
    @JvmField var crowdWeight: Double = 0.0,
) {
    /** 将当前权重保存到 SharedPreferences，作为上一个权重供下次使用。 */
    fun saveToContext(context: Context) {
        val prefs = context.getSharedPreferences("subway_weights", Context.MODE_PRIVATE)
        prefs.edit()
            .putFloat("length_weight", distanceWeight.toFloat())
            .putFloat("transfer_weight", transferWeight.toFloat())
            .putFloat("money_weight", moneyWeight.toFloat())
            .putFloat("time_weight", timeWeight.toFloat())
            .putFloat("station_weight", stationWeight.toFloat())
            .putFloat("crowd_weight", crowdWeight.toFloat())
            .apply()
    }

    /** 综合价值计算（包含所有因子） */
    fun computeValue(
        path: List<String>?,
        shortest: List<String>?,
        time: Double,
        graph: MetroGraph,
    ): Double {
        if (path == null || path.size < 2) return Double.MAX_VALUE

        // 1. 当前路径的指标
        val distance = graph.computePathDistance(path)
        val transfers = GraphKeyUtils.countTransfers(path)
        val stationCount = graph.getUniqueStationCount(path)

        // 2. 票价：基于最短距离路径（如果 shortest 有效）
        var fare = 0.0
        if (shortest != null) {
            val rawFare = FareCalculator.calculateFareWithoutSpecial(shortest, graph).first
            fare = Math.max(0.0, rawFare)
        }

        // 3. 综合价值
        return distance * distanceWeight +
            transfers * transferWeight +
            fare * moneyWeight +
            time * timeWeight / 60 +
            stationCount * stationWeight
    }

    companion object {
        /** 创建最短距离搜索权重（仅考虑距离，距离权重为 1，其余为 0）。 */
        @JvmStatic
        fun getShortestWeight(): SearchWeight {
            return SearchWeight(1.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0)
        }

        /** 从 SharedPreferences 中读取用户自定义的路径搜索权重。 */
        @JvmStatic
        fun fromContext(context: Context): SearchWeight {
            val prefs = context.getSharedPreferences("subway_weights", Context.MODE_PRIVATE)
            val length = prefs.getFloat("length_weight", 0.02f)
            val transfer = prefs.getFloat("transfer_weight", 0.5f)
            val money = prefs.getFloat("money_weight", 0.2f)
            val time = prefs.getFloat("time_weight", 0.01f)
            val station = prefs.getFloat("station_weight", 0.1f)
            val crowd = prefs.getFloat("crowd_weight", 0.1f)
            return SearchWeight(
                length.toDouble(), transfer.toDouble(), money.toDouble(),
                time.toDouble(), station.toDouble(), crowd.toDouble(),
            )
        }
    }
}
