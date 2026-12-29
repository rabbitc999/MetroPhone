package com.rabbitc.subway.algorithm

import android.util.Pair
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.FareSegmentDetail
import com.rabbitc.subway.data.FareSegmentInfo
import com.rabbitc.subway.data.parse.FareSegment
import com.rabbitc.subway.data.parse.FareSystemRule
import com.rabbitc.subway.data.parse.LinearExtension
import com.rabbitc.subway.data.parse.SpecialLineRule
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.StationUtils
import java.util.ArrayList
import java.util.Collections

/**
 * 票价计算工具类，支持普通线路、特殊线路（固定票价、附加费）的计价。
 * 新增支持完整票价配置（defaultFare + segments + linear_extension）、线路组（use_lines）。
 * 提供分段明细计算功能。
 */
class FareCalculator {

    /**
     * 按计价系统累积里程。系统一切换就结算，避免地铁里程 + 城际里程
     * 被同一张阶梯表吃掉——那正是把 111 km 城际算成 17 元的原因。
     */
    private class SysAccumulator {
        private var systemId: String? = null
        private var totalDist: Double = 0.0
        private var totalSurcharge: Double = 0.0
        private var lineId: String? = null
        private var start: String? = null
        private var end: String? = null

        /** 累积一段；若系统变化，先返回上一系统的结算结果。 */
        fun accumulate(
            seg: FareSegmentInfo,
            sysId: String?,
            merge: Boolean,
            lineNameMap: Map<String, String>?
        ): MutableList<FareSegmentDetail> {
            val flushed = ArrayList<FareSegmentDetail>()
            val target = if (merge) "metro" else (sysId ?: "metro")
            if (systemId != null) {
                var combine = true
                if (!merge) {
                    val r: FareSystemRule? = DataCache.getInstance().getFareSystem(systemId)
                    if (r != null) combine = r.combine
                }
                if (systemId != target || !combine || totalDist == 0.0) {
                    flushed.addAll(flush(lineNameMap))
                }
            }
            if (systemId == null) systemId = target
            totalDist += seg.distance
            val stations = seg.stations!!
            if (lineId == null) {
                lineId = seg.lineId
                start = stations[0]
            }
            end = stations[stations.size - 1]
            return flushed
        }

        /** 结算当前累积，清空状态。 */
        fun flush(lineNameMap: Map<String, String>?): List<FareSegmentDetail> {
            if (lineId == null || totalDist <= 0) {
                reset()
                return Collections.emptyList()
            }
            val result = finishSegment(
                systemId, lineId!!, start, end, totalDist, totalSurcharge, lineNameMap
            )
            reset()
            return result
        }

        /** 重置状态。 */
        private fun reset() {
            systemId = null
            totalDist = 0.0
            totalSurcharge = 0.0
            lineId = null
            start = null
            end = null
        }
    }

    companion object {

        /**
         * 分析路径中所有普通段（排除特殊线路），返回每段的明细。
         * 此方法为旧版兼容，实际使用已内部重构。
         *
         * @param path       完整路径节点列表（来自 PathResult.path）
         * @param metroGraph MetroGraph 实例（用于获取距离和线路信息）
         * @return 普通段明细列表（如果路径为空或仅包含特殊段，则返回空列表）
         * @deprecated 推荐使用 {@link #calculateFareDetails(List, MetroGraph, boolean)}
         */
        @Deprecated("推荐使用 calculateFareDetails")
        @JvmStatic
        fun calculateFareWithSpecial(path: List<String>?, metroGraph: MetroGraph): Pair<Double, Double> {
            if (path == null || path.size < 2) {
                val cache = DataCache.getInstance()
                val defaultFare = cache.defaultFare
                return Pair(defaultFare ?: 2.0, 0.0)
            }
            val details = calculateFareDetails(path, metroGraph, false)
            var total = 0.0
            var special = 0.0
            for (d in details) {
                total += d.totalFare
                if (d.isSpecial) {
                    special += d.totalFare
                } else {
                    special += d.surcharge
                }
            }
            return Pair(total, special)
        }

        /**
         * 计算路径的总票价，排除所有特殊线路（即全部按普通计价）。
         *
         * @param path       路径节点列表
         * @param metroGraph MetroGraph 实例
         * @return Pair<总票价, 附加费>（附加费为特殊线路的额外费用，这里恒为0）
         */
        @JvmStatic
        fun calculateFareWithoutSpecial(path: List<String>?, metroGraph: MetroGraph): Pair<Double, Double> {
            if (path == null || path.size < 2) {
                val cache = DataCache.getInstance()
                val defaultFare = cache.defaultFare
                return Pair(defaultFare ?: 2.0, 0.0)
            }
            val details = calculateFareDetails(path, metroGraph, true)
            var total = 0.0
            for (d in details) {
                total += d.totalFare
            }
            return Pair(total, 0.0)
        }

        /**
         * 计算路径的票价分段详情（简化重构版）
         *
         * @param path          路径节点列表
         * @param metroGraph    地铁图
         * @param excludeSpecial 是否排除特殊线路（全部按普通计价）
         * @return 票价分段详情列表
         */
        @JvmStatic
        fun calculateFareDetails(
            path: List<String>?,
            metroGraph: MetroGraph,
            excludeSpecial: Boolean
        ): List<FareSegmentDetail> {
            if (path == null || path.size < 2) {
                return Collections.emptyList()
            }

            // 分段计价的出站换乘把一次行程切成两段独立计费：
            // 出站即结束行程，再进站按新行程另收起步价（如深圳红岭南、重庆回兴↔兴科大道）。
            // 连续计价的出站换乘（如广州琶洲、上海南京西路 30 分钟内连续计费）不切断。
            // 切点本身没有乘车里程，所以没坐车的那一段不能计费——
            // 例如起点就在换乘点 A、终点就在换乘点 B，全程步行，票价就是 0 元。
            val details = ArrayList<FareSegmentDetail>()
            var partStart = 0
            for (i in 1 until path.size) {
                if (!StationUtils.isSplitFareTransferEdge(path[i - 1], path[i])) {
                    continue
                }
                // [partStart, i-1] 是完整的一段；只有一个节点说明这一段纯步行，不计费
                if (i - 1 > partStart) {
                    details.addAll(fareDetailsForRun(
                        ArrayList(path.subList(partStart, i)), metroGraph, excludeSpecial
                    ))
                }
                partStart = i
            }
            // 最后一段（没有虚拟换乘时就是整条路径）
            if (path.size - 1 > partStart) {
                details.addAll(fareDetailsForRun(
                    ArrayList(path.subList(partStart, path.size)), metroGraph, excludeSpecial
                ))
            }
            return details
        }

        /**
         * 计算一段连续进站—出站行程的票价明细。
         * <p>调用方负责按分段计价出站换乘把整条路径切成若干段，这里只处理其中一段。</p>
         */
        private fun fareDetailsForRun(
            path: List<String>,
            metroGraph: MetroGraph,
            excludeSpecial: Boolean
        ): List<FareSegmentDetail> {
            // 先按连续方向拆段；普通线路按累计距离计价，特殊线路独立结算。
            val segments = buildSegments(path, metroGraph)
            if (segments.isEmpty()) {
                return Collections.emptyList()
            }

            val cache = DataCache.getInstance()
            val lineNameMap = cache.lineNameMap

            // 分系统累积器：同一计价系统的相邻段合并；跨系统立刻结算、各自收起步价。
            val acc = SysAccumulator()
            val details = ArrayList<FareSegmentDetail>()
            val merge = cache.isMergeAcrossSystems

            for (seg in segments) {
                if (excludeSpecial) {
                    // 忽略 specialLines 的特殊票价，但仍按计价系统分段：
                    // 一条 144 km 的市郊线不能因为不算特殊线路就被套上地铁阶梯。
                    details.addAll(acc.accumulate(seg, systemOf(seg, merge), merge, lineNameMap))
                    continue
                }

                val rule = findSpecialRule(seg.lineId)
                if (rule != null) {
                    // 完整特殊票价会截断当前系统累积，确保两套规则互不污染。
                    if (hasCompleteFareConfig(rule)) {
                        details.addAll(acc.flush(lineNameMap))
                        details.add(createSpecialDetail(seg, getSpecialFare(seg, rule), 0.0, lineNameMap))
                        continue
                    }
                    // 只有附加费的线路仍按本系统里程计价，附加费单独成行。
                    val surcharges = rule.surcharge
                    if (!surcharges.isNullOrEmpty()) {
                        details.addAll(acc.accumulate(seg, systemOf(seg, merge), merge, lineNameMap))
                        details.add(createSpecialDetail(seg, 0.0, calcSurchargeForSegment(seg, rule), lineNameMap))
                        continue
                    }
                }

                details.addAll(acc.accumulate(seg, systemOf(seg, merge), merge, lineNameMap))
            }

            details.addAll(acc.flush(lineNameMap))
            return details
        }

        /** 这一段归属哪个计价系统；mergeAcrossSystems 打开时全部并回 metro（旧行为）。 */
        private fun systemOf(seg: FareSegmentInfo, merge: Boolean): String? {
            if (merge) return "metro"
            return DataCache.getInstance().getFareSystemId(seg.lineId)
        }

        // ---------- 辅助方法（原已存在，此处仅示意） ----------
        /**
         * 判断完成票价配置是否成立。
         *
         * @param rule rule 参数
         * @return 是否满足条件
         */
        private fun hasCompleteFareConfig(rule: SpecialLineRule): Boolean {
            return rule.defaultFare != null
                    || (!rule.segments.isNullOrEmpty())
                    || rule.all != null
        }

        /**
         * 获取特殊票价。
         *
         * @param seg seg 参数
         * @param rule rule 参数
         * @return 计算得到的浮点数值
         */
        private fun getSpecialFare(seg: FareSegmentInfo, rule: SpecialLineRule): Double {
            if (rule.defaultFare != null || !rule.segments.isNullOrEmpty()) {
                /**
                 * calc票价从特殊配置。
                 *
                 * @param rule rule 参数
                 * @return 处理结果
                 */
                return calcFareFromSpecialConfig(seg.distance, rule)
            }
            if (rule.all != null) {
                return rule.all!!
            }
            return 0.0 // 不会走到这里
        }

        // ---------- 辅助方法：结算一个系统内的累计段 ----------
        private fun finishSegment(
            systemId: String?,
            lineId: String,
            start: String?,
            end: String?,
            dist: Double,
            surcharge: Double,
            lineNameMap: Map<String, String>?
        ): List<FareSegmentDetail> {
            val list = ArrayList<FareSegmentDetail>()
            if (dist <= 0) return list

            val cache = DataCache.getInstance()
            val rule: FareSystemRule? = cache.getFareSystem(systemId)
            val baseFare: Double
            var special = false
            var sysName: String? = ""
            if (rule != null && !rule.inherited) {
                val f = rule.fareFor(dist)
                baseFare = f ?: calcBaseFare(dist)
                special = true
                sysName = rule.name ?: rule.id
            } else {
                baseFare = calcBaseFare(dist)
            }
            val total = baseFare + surcharge
            val displayName = lineNameMap?.getOrDefault(lineId, lineId) ?: lineId

            val detail = FareSegmentDetail()
            detail.lineId = lineId
            detail.lineDisplayName = displayName
            detail.startStation = start
            detail.endStation = end
            detail.stations = null   // 普通段不保留中间站
            detail.distance = dist
            detail.isSpecial = special
            detail.baseFare = baseFare
            detail.surcharge = surcharge
            detail.totalFare = total
            detail.fareSystem = systemId ?: "metro"
            detail.fareSystemName = sysName
            list.add(detail)
            return list
        }

        // ---------- 辅助方法：创建特殊段明细 ----------
        private fun createSpecialDetail(
            seg: FareSegmentInfo,
            fare: Double,
            surcharge: Double,
            lineNameMap: Map<String, String>?
        ): FareSegmentDetail {
            val detail = FareSegmentDetail()
            val stations = seg.stations!!
            detail.lineId = seg.lineId
            detail.lineDisplayName = lineNameMap?.getOrDefault(seg.lineId, seg.lineId) ?: seg.lineId
            detail.startStation = stations[0]
            detail.endStation = stations[stations.size - 1]
            detail.stations = seg.stations
            detail.distance = seg.distance
            detail.isSpecial = true
            detail.baseFare = fare
            detail.surcharge = surcharge
            detail.totalFare = fare + surcharge
            detail.fareSystem = DataCache.getInstance().getFareSystemId(seg.lineId)
            val sys: FareSystemRule? = DataCache.getInstance().getFareSystem(detail.fareSystem)
            detail.fareSystemName = if (sys != null && sys.name != null) sys.name else ""
            return detail
        }

        /**
         * 计算单个分段是否触发附加费，若有则返回附加费金额，否则返回 0。
         */
        private fun calcSurchargeForSegment(seg: FareSegmentInfo, rule: SpecialLineRule): Double {
            var maxPrice = 0.0
            val stations = seg.stations!!
            for (sur in rule.surcharge.orEmpty()) {
                if (stations[0] == sur.node_a && stations[stations.size - 1] == sur.node_b) {
                    return sur.price
                }
                if (maxPrice < sur.price) {
                    maxPrice = sur.price
                }
            }
            return maxPrice
        }

        // ---------- 分段构建 ----------
        /**
         * 将路径按方向连续分为若干段，每段包含线路ID、站点列表和总距离。
         */
        @JvmStatic
        fun buildSegments(path: List<String>, metroGraph: MetroGraph): List<FareSegmentInfo> {
            val segments = ArrayList<FareSegmentInfo>()
            var curDirKey: String? = null
            var curStations = ArrayList<String>()

            for (node in path) {
                val parts = GraphKeyUtils.parseNode(node)
                val dirKey = parts[0]
                val station = parts[1]

                if (curDirKey == null) {
                    curDirKey = dirKey
                    curStations.add(station)
                } else if (curDirKey == dirKey) {
                    curStations.add(station)
                } else {
                    if (curStations.isNotEmpty()) {
                        segments.add(createSegment(curDirKey, curStations, metroGraph))
                    }
                    curDirKey = dirKey
                    curStations = ArrayList()
                    curStations.add(station)
                }
            }
            if (curStations.isNotEmpty()) {
                segments.add(createSegment(curDirKey!!, curStations, metroGraph))
            }
            return segments
        }

        /**
         * 创建区间。
         *
         * @param dirKey 方向键 参数
         * @param stations 站点 参数
         * @param metroGraph 地铁图 参数
         * @return FareSegmentInfo 实例
         */
        private fun createSegment(
            dirKey: String,
            stations: List<String>,
            metroGraph: MetroGraph
        ): FareSegmentInfo {
            val seg = FareSegmentInfo()
            seg.dirKey = dirKey
            seg.stations = stations
            seg.lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)

            var dist = 0.0
            for (i in 0 until stations.size - 1) {
                val d = metroGraph.getDistanceInDirection(dirKey, stations[i], stations[i + 1])
                if (d > 0) dist += d
            }
            seg.distance = dist
            return seg
        }

        // ---------- 基础票价计算 ----------
        /**
         * 根据总距离（km）计算基础票价（元）。
         * 使用阶梯规则或线性扩展，均从 DataCache 中获取。
         */
        @JvmStatic
        fun calcBaseFare(distance: Double): Double {
            if (distance <= 0) return 0.0

            val cache = DataCache.getInstance()

            // 1. 检查是否落在阶梯区间内
            val segments: List<FareSegment>? = cache.fareSegments
            if (segments != null) {
                for (fs in segments) {
                    if (distance >= fs.rangeStart && distance < fs.rangeEnd) {
                        return fs.fare
                    }
                }
            }

            // 2. 检查是否超过阈值，使用线性扩展
            val le: LinearExtension? = cache.linearExtension
            if (le != null && distance >= le.threshold) {
                return le.baseFare + (distance - le.threshold) * le.ratePerKm
            }

            // 3. 默认票价
            val defaultFare = cache.defaultFare
            return defaultFare ?: 2.0
        }

        /**
         * 根据 SpecialLineRule 中的完整票价配置计算票价。
         * @param distance 总距离（km）
         * @param rule 特殊规则
         * @return 票价（元）
         */
        private fun calcFareFromSpecialConfig(distance: Double, rule: SpecialLineRule): Double {
            if (distance <= 0) return 0.0
            val startPrice = rule.defaultFare ?: 2.0
            val segments = rule.segments
            if (!segments.isNullOrEmpty()) {
                var maxFare = 0.0
                for (fs in segments) {
                    if (distance >= fs.rangeStart && distance < fs.rangeEnd) {
                        return fs.fare
                    }
                    if (fs.fare > maxFare) {
                        maxFare = fs.fare
                    }
                }
                // 没有匹配到任何分段，按最高票价计算
                return maxFare
            }
            // 无分段，使用 defaultFare 作为固定票价
            return startPrice
        }

        // ---------- 特殊线路规则查找 ----------
        /**
         * 根据线路ID查找特殊计价规则，若不存在则返回 null。
         * 优先匹配 useLines 线路组，其次匹配 lineId。
         */
        private fun findSpecialRule(lineId: String?): SpecialLineRule? {
            val cache = DataCache.getInstance()
            val rules = cache.specialLineRules ?: return null
            // 优先匹配 useLines
            for (r in rules) {
                val useLines = r.useLines
                if (useLines != null && useLines.any { it == lineId }) {
                    return r
                }
            }
            // 回退到 lineId 精确匹配
            for (r in rules) {
                if (lineId == r.lineId) {
                    return r
                }
            }
            return null
        }
    }
}
