package com.rabbitc.subway.algorithm

import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.parse.CrowdRule
import com.rabbitc.subway.data.parse.HeadwayRule
import com.rabbitc.subway.data.parse.SpeedLimit
import com.rabbitc.subway.utils.DayOfWeekUtils
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.StationUtils
import java.util.Calendar

/**
 * 时间计算工具类，用于计算列车区间运行时间及完整路径总时间。
 */
class TimeCalculator {

    companion object {
        /** 汇总列车运行、停站、换乘、进站和候车时间，返回秒数。 */
        @JvmStatic
        fun computeTotalTime(
            path: List<String>,
            metroGraph: MetroGraph,
            weight: SearchWeight,
            travelTimeMillis: Long,
        ): Double {
            // 总耗时由运行、换乘、停站、进站和起点候车五部分组成，单位统一为秒。
            val trainTime = computeTrainTime(path, metroGraph)
            val transferTime = computeTotalTransferTime(path, travelTimeMillis)
            val stopTime = computeStopTime(path, metroGraph)
            val entryTime = DataCache.getInstance().avgEntryTime

            // 纯步行路径（虚拟换乘直达）：没有乘车段，就不该算进站和起点候车
            var hasRide = false
            for (i in 0 until path.size - 1) {
                val a = GraphKeyUtils.parseNode(path[i])[0]
                val b = GraphKeyUtils.parseNode(path[i + 1])[0]
                if (a == b) {
                    hasRide = true
                    break
                }
            }
            if (!hasRide) return transferTime

            // ======== 新增：起点站等待时间 ========
            var startWaitTime = 0.0
            if (path.isNotEmpty()) {
                val parts = GraphKeyUtils.parseNode(path[0])
                val dirKey = parts[0]
                val cache = DataCache.getInstance()
                startWaitTime = computeTransferWaitTime(dirKey, travelTimeMillis, cache)
            }

            return trainTime + transferTime + stopTime + entryTime * 2 + startWaitTime
        }

        // ---------- 子方法：行驶时间 ----------
        /** 计算train时间。 */
        private fun computeTrainTime(path: List<String>, metroGraph: MetroGraph): Double {
            var trainTime = 0.0
            var currentDirKey = ""
            var prevStation = ""

            for (i in path.indices) {
                val parts = GraphKeyUtils.parseNode(path[i])
                val dirKey = parts[0]
                val station = parts[1]

                if (i == 0) {
                    currentDirKey = dirKey
                    prevStation = station
                    continue
                }

                if (dirKey != currentDirKey) {
                    currentDirKey = dirKey
                    prevStation = station
                    continue
                }

                // 方向变化表示换乘，不计入列车运行距离；下一站重新作为新方向的起点。
                val distance = metroGraph.getDistanceInDirection(dirKey, prevStation, station)
                if (distance > 0) {
                    val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey) ?: ""
                    val maxSpeed = getLineMaxSpeed(lineId)
                    trainTime += metroGraph.computeRunTime(
                        distance, maxSpeed, lineId, dirKey, prevStation, station,
                    )
                }
                prevStation = station
            }
            return trainTime
        }

        /** 获取线路maxspeed。 */
        private fun getLineMaxSpeed(lineId: String?): Int {
            val cache = DataCache.getInstance()
            val map = cache.lineMaxSpeedMap
            return if (map != null && lineId != null) map.getOrDefault(lineId, 80) else 80
        }

        // ---------- 子方法：换乘时间 ----------
        /** 计算total换乘时间。 */
        @JvmStatic
        fun computeTotalTransferTime(path: List<String>, travelTimeMillis: Long): Double {
            val cache = DataCache.getInstance()
            var total = 0.0
            var prevDir = ""
            for (i in path.indices) {
                val parsed = GraphKeyUtils.parseNode(path[i])
                val dirKey = parsed[0]
                if (i == 0) {
                    prevDir = dirKey
                    continue
                }
                if (dirKey != prevDir) {
                    val transferStation = GraphKeyUtils.parseNode(path[i - 1])[1]
                    // 步行时间可能包含出站换乘；候车时间由发车间隔和拥挤规则共同决定。
                    // 步行时间（含出站换乘）
                    var walkTime = StationUtils.getTransferTime(transferStation, prevDir, dirKey)
                    // 异名换乘（出站步行）：站内换乘表按站名建索引，查不到这种关系，
                    // 必须用 virtual_transfers 里的步行时间，否则会按默认换乘时间少算。
                    val arrivalStation = GraphKeyUtils.parseNode(path[i])[1]
                    val virtualWalk = StationUtils.getVirtualTransferSeconds(transferStation, arrivalStation)
                    if (virtualWalk >= 0) {
                        walkTime = virtualWalk.toDouble()
                    }
                    // 等待时间（含拥挤度、发车间隔）：只有换过去后确实要坐车才算
                    val rideAfter = i + 1 < path.size &&
                        dirKey == GraphKeyUtils.parseNode(path[i + 1])[0]
                    val waitTime = if (rideAfter) {
                        computeTransferWaitTime(dirKey, travelTimeMillis, cache)
                    } else {
                        0.0
                    }
                    total += walkTime + waitTime
                    prevDir = dirKey
                }
            }
            return total
        }

        // ---------- 子方法：停站时间 ----------
        /** 计算停止时间。 */
        private fun computeStopTime(path: List<String>?, metroGraph: MetroGraph): Double {
            if (path == null || path.size < 2) return 0.0

            val cache = DataCache.getInstance()
            val stopTimeMap = cache.stationStopTimeMap
            val avgStopTime = cache.avgStopTime
            var totalStopTime = 0.0

            // 除去最后一个站点（终点站通常不停站或单独处理）
            for (i in 0 until path.size - 1) {
                val parts = GraphKeyUtils.parseNode(path[i])
                if (parts.size < 2) continue
                val dirKey = parts[0]
                val stationName = parts[1]

                // 尝试获取自定义停站时间
                var customTime: Double? = null
                if (stopTimeMap != null) {
                    val key = "$stationName|$dirKey"
                    customTime = stopTimeMap[key]
                }
                if (customTime != null && customTime > 0) {
                    totalStopTime += customTime
                } else {
                    // 使用全局平均值
                    totalStopTime += avgStopTime
                }
            }
            return totalStopTime
        }

        // ---------- 核心：区间运行时间计算 ----------
        // 原来的方法签名保持不变，但实现改为调用 TrainTimeCalculator
        /** 结合限速和车辆参数计算单个区间的运行时间，返回秒数。 */
        @JvmStatic
        fun computeSegmentTime(
            distance: Double,
            maxSpeedKmh: Int,
            lineId: String,
            dirKey: String,
            fromStation: String,
            toStation: String,
        ): Double {
            val cache = DataCache.getInstance()
            var speedKmh = maxSpeedKmh

            // 查询限速（可选）
            val speedLimits = cache.speedLimits
            if (speedLimits != null) {
                for (sl: SpeedLimit in speedLimits) {
                    if (sl.directionKey == dirKey &&
                        sl.fromStation == fromStation &&
                        sl.toStation == toStation
                    ) {
                        speedKmh = sl.speedKmh
                        break
                    }
                }
            }

            // 获取线路参数
            val formation = cache.lineFormationMap?.get(lineId) ?: "6B"
            val powerKw = cache.linePowerKwMap?.get(lineId) ?: 2000.0
            val brake = cache.lineBrakeMap?.get(lineId) ?: 0.85

            // 调用功率模型
            return TrainTimeCalculator.computeSegmentTime(distance, formation, speedKmh.toDouble(), powerKw, brake)
        }

        /** 根据方向键和当前时间获取拥挤度因子（默认为 1.0） */
        private fun findCrowdFactor(dirKey: String?, travelTimeMillis: Long, cache: DataCache): Double {
            val rules = cache.crowdRules
            if (rules == null || rules.isEmpty()) return 1.0

            val cal = Calendar.getInstance()
            cal.timeInMillis = travelTimeMillis
            val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK) // 1=Sunday, 2=Monday, ...
            val minutesOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            for (rule: CrowdRule in rules) {
                if (dirKey == null || dirKey != rule.directionKey ||
                    !rule.factor.isFinite() || rule.factor <= 0
                ) continue
                // 检查星期
                if (!DayOfWeekUtils.matches(rule.days, dayOfWeek)) continue
                // 检查时间范围（字符串 "HH:mm"）
                val startMin = parseTimeToMinutes(rule.startTime)
                val endMin = parseTimeToMinutes(rule.endTime)
                if (minutesOfDay >= startMin && minutesOfDay < endMin) {
                    return rule.factor
                }
            }
            return 1.0
        }

        /** 解析时间转为minutes。 */
        private fun parseTimeToMinutes(time: String?): Int {
            val parts = time!!.split(":")
            return parts[0].toInt() * 60 + parts[1].toInt()
        }

        /** 根据线路ID和当前时间获取发车间隔（秒），默认 120 秒 */
        private fun findHeadway(lineId: String?, travelTimeMillis: Long, cache: DataCache): Int {
            val rules = cache.headwayRules
            if (rules == null || rules.isEmpty()) return 120

            val cal = Calendar.getInstance()
            cal.timeInMillis = travelTimeMillis
            val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
            val minutesOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            for (rule: HeadwayRule in rules) {
                if (rule.lineId == null || rule.lineId != lineId) continue
                if (!DayOfWeekUtils.matches(rule.days, dayOfWeek)) continue
                val start = parseTimeToMinutes(rule.startTime)
                val end = parseTimeToMinutes(rule.endTime)
                if (minutesOfDay >= start && minutesOfDay < end) {
                    return rule.intervalSeconds
                }
            }
            return 120
        }

        /** 计算在换乘站等待下一趟车的时间（秒） */
        @JvmStatic
        fun computeTransferWaitTime(
            targetDirKey: String,
            travelTimeMillis: Long,
            cache: DataCache,
        ): Double {
            val targetLineId = GraphKeyUtils.getLineIdFromDirKey(targetDirKey)
            val headway = findHeadway(targetLineId, travelTimeMillis, cache)
            val crowdFactor = findCrowdFactor(targetDirKey, travelTimeMillis, cache)
            val boardTime = cache.defaultBoardTime // 默认 3 秒
            // 公式：E[W] = T/2 + t_board + (crowdFactor - 1) * T
            return headway / 2.0 + boardTime + (crowdFactor - 1) * headway
        }

        /** 获取crowdfactor。 */
        @JvmStatic
        fun findCrowdFactor(dirKey: String?, travelTimeMillis: Long): Double {
            return findCrowdFactor(dirKey, travelTimeMillis, DataCache.getInstance())
        }
    }
}
