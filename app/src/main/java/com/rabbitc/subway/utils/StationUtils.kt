package com.rabbitc.subway.utils

import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.parse.VirtualTransfer
import java.util.ArrayList
import java.util.Collections
import java.util.HashSet

/**
 * 站点状态工具类。
 * <p>
 * 提供站点线路状态查询、换乘状态判断、换乘时间计算、特殊线路过滤
 * 及未来/已开通站点列表获取等功能。所有数据均来源于
 * {@link DataCache} 全局缓存单例。
 * </p>
 *
 * @see DataCache
 * @see GraphKeyUtils
 */
class StationUtils {
    companion object {
        /**
         * 获取某个站点在某条线路上的状态（如 "operating", "pending" 等）。
         *
         * @param station 站点名称
         * @param lineId  线路ID
         * @return 状态字符串，默认为 "operating"
         */
        @JvmStatic
        fun getStationLineStatus(station: String?, lineId: String?): String {
            if (station == null || lineId == null) return "operating"
            val cache = DataCache.getInstance()
            val map = cache.stationLineStatusMap ?: return "operating"
            val lineMap = map[station] ?: return "operating"
            return lineMap[lineId] ?: "operating"
        }

        /**
         * 判断状态是否表示线路/站点已关闭或不可用。
         *
         * <p>未来模式下，暂缓开通（pending）视为可通行，便于规划未开通线路。</p>
         *
         * @param status 状态字符串
         * @return true 表示关闭/不可用
         */
        @JvmStatic
        fun isClosed(status: String?): Boolean {
            if (status == null || status == "operating" || status == "out_station") {
                return false
            }
            // 双时间轴：未来模式打开时 pending 站可参与规划
            if (FutureMode.isEnabled() && "pending" == status) {
                return false
            }
            return true
        }

        /**
         * 按地图原始数据判断站点是否暂缓开通，不受未来模式影响。
         * 页面展示开往 X 时应使用此方法：即使未来模式允许规划未开通站点，
         * 实际运营终点仍应是最后一个已开通站。
         */
        @JvmStatic
        fun isUnavailableStatus(status: String?): Boolean {
            return "pending" == status || "closed" == status
        }

        /**
         * 判断是否为出站换乘状态。
         *
         * @param status 状态字符串
         * @return true 表示出站换乘
         */
        @JvmStatic
        fun isOutStation(status: String?): Boolean {
            return "out_station" == status
        }

        /**
         * 获取两个方向键之间的换乘状态（站内换乘/出站换乘/关闭等）。
         *
         * @param station 换乘站名
         * @param dirKey1 方向键1
         * @param dirKey2 方向键2
         * @return 换乘状态字符串，默认为 "operating"
         */
        @JvmStatic
        fun getTransferStatus(station: String?, dirKey1: String?, dirKey2: String?): String {
            if (station == null) return "operating"
            val cache = DataCache.getInstance()
            val map = cache.transferStatusMap ?: return "operating"
            val transferMap = map[station] ?: return "operating"
            val line1 = GraphKeyUtils.getLineIdFromDirKey(dirKey1)
            val line2 = GraphKeyUtils.getLineIdFromDirKey(dirKey2)
            if (line1 == null || line2 == null) return "operating"
            // 换乘键按线路 ID 字典序拼接，保证正反方向查到同一条记录
            val key = if (line1.compareTo(line2) < 0) "$line1|$line2" else "$line2|$line1"
            return transferMap[key] ?: "operating"
        }

        /**
         * 获取站点在两线路间的换乘状态（简化版）。
         *
         * @param stationName 站点名称
         * @param lineA       线路A ID
         * @param lineB       线路B ID
         * @return 换乘状态字符串，默认为 "operating"
         */
        @JvmStatic
        fun getTransferStatusForStation(
            stationName: String?, lineA: String?, lineB: String?
        ): String {
            if (stationName == null || lineA == null || lineB == null) return "operating"
            val cache = DataCache.getInstance()
            val transferStatusMap = cache.transferStatusMap ?: return "operating"
            val stationTransfers = transferStatusMap[stationName] ?: return "operating"
            if (lineA == null || lineB == null) return "operating"
            val key = if (lineA.compareTo(lineB) < 0) "$lineA|$lineB" else "$lineB|$lineA"
            return stationTransfers[key] ?: "operating"
        }

        /**
         * 判断某个方向键是否属于特殊线路（如机场线等单独计费线路）。
         *
         * @param dirKey 方向键
         * @return true 表示特殊线路
         */
        @JvmStatic
        fun isSpecialDirKey(dirKey: String?): Boolean {
            val cache = DataCache.getInstance()
            val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey) ?: return false
            val map = cache.lineSpecialMap ?: return false
            return map[lineId] ?: false
        }

        /**
         * 查询两座**不同站名**的车站之间的虚拟换乘（出站步行）时间。
         * <p>
         * 虚拟换乘两头不是同一个站（例如广州 建设六马路 ↔ 淘金、北京 牛街 ↔ 广安门内），
         * 站内换乘表按站名建索引，查不到这种关系，必须单独读 {@code virtual_transfers}。
         * </p>
         *
         * @param stationA 站名 A
         * @param stationB 站名 B
         * @return 步行时间（秒）；两站之间没有虚拟换乘关系时返回 {@code -1}
         */
        @JvmStatic
        fun getVirtualTransferSeconds(stationA: String?, stationB: String?): Int {
            if (stationA == null || stationB == null || stationA == stationB) {
                return -1
            }
            val list: List<VirtualTransfer>? = DataCache.getInstance().virtualTransfers
            if (list == null || list.isEmpty()) {
                return -1
            }
            for (vt in list) {
                if (vt.stationA == null || vt.stationB == null) continue
                val matched = (vt.stationA == stationA && vt.stationB == stationB) ||
                        (vt.stationA == stationB && vt.stationB == stationA)
                if (matched) {
                    // 分钟转秒；负数按 0 处理，避免异常数据把虚拟换乘时间算成负值
                    return maxOf(0, vt.timeMinutes) * 60
                }
            }
            return -1
        }

        /**
         * 两个方向键所属的车站之间是否存在虚拟换乘（出站换乘）关系。
         *
         * @param nodeA 图节点（dirKey|站名）
         * @param nodeB 图节点（dirKey|站名）
         * @return true 表示需要出站步行换乘
         */
        @JvmStatic
        fun isVirtualTransferEdge(nodeA: String?, nodeB: String?): Boolean {
            if (nodeA == null || nodeB == null) return false
            val a = GraphKeyUtils.parseNode(nodeA)
            val b = GraphKeyUtils.parseNode(nodeB)
            return a.size > 1 && b.size > 1 && getVirtualTransferSeconds(a[1], b[1]) >= 0
        }

        /**
         * 查询两座不同站名车站之间的虚拟换乘 / 脱网接驳规则。
         * <p>可用于读取公交接驳线路、可选交通方式与计价时限。</p>
         *
         * @return 匹配的规则；没有则返回 {@code null}
         */
        @JvmStatic
        fun getVirtualTransfer(stationA: String?, stationB: String?): VirtualTransfer? {
            if (stationA == null || stationB == null || stationA == stationB) return null
            val list: List<VirtualTransfer>? = DataCache.getInstance().virtualTransfers
            if (list == null || list.isEmpty()) return null
            for (vt in list) {
                if (vt.stationA == null || vt.stationB == null) continue
                val matched = (vt.stationA == stationA && vt.stationB == stationB) ||
                        (vt.stationA == stationB && vt.stationB == stationA)
                if (matched) return vt
            }
            return null
        }

        /** 查询异名站站外步行换乘的计价方式；缺省按分段计价（两段独立计费）。 */
        @JvmStatic
        fun getCrossStationFareMode(stationA: String?, stationB: String?): String {
            if (stationA == null || stationB == null || stationA == stationB) return "split"
            val list: List<VirtualTransfer>? = DataCache.getInstance().virtualTransfers
            if (list == null || list.isEmpty()) return "split"
            for (vt in list) {
                if (vt.stationA == null || vt.stationB == null) continue
                val matched = (vt.stationA == stationA && vt.stationB == stationB) ||
                        (vt.stationA == stationB && vt.stationB == stationA)
                if (matched) {
                    return if ("continuous" == vt.fareMode) "continuous" else "split"
                }
            }
            return "split"
        }

        /** 查询同站出站换乘的计价方式；缺省按站内连续计价（旧数据兼容）。 */
        @JvmStatic
        fun getOutStationFareMode(station: String?, lineA: String?, lineB: String?): String {
            val map = DataCache.getInstance().outStationFareModeMap ?: return "continuous"
            if (station == null || lineA == null || lineB == null) return "continuous"
            val key = "$station|" + if (lineA.compareTo(lineB) < 0) "$lineA|$lineB" else "$lineB|$lineA"
            return map[key] ?: "continuous"
        }

        /**
         * 判断路径中相邻两节点是否为分段计价的换乘：
         * 异名站站外步行且标记 split，或同站出站换乘且标记 split。
         * 连续计价的出站换乘（如广州琶洲、上海南京西路 30 分钟内）不切断票价。
         */
        @JvmStatic
        fun isSplitFareTransferEdge(nodeA: String?, nodeB: String?): Boolean {
            if (nodeA == null || nodeB == null) return false
            val a = GraphKeyUtils.parseNode(nodeA)
            val b = GraphKeyUtils.parseNode(nodeB)
            if (a.size < 2 || b.size < 2) return false
            val lineA = GraphKeyUtils.getLineIdFromDirKey(a[0])
            val lineB = GraphKeyUtils.getLineIdFromDirKey(b[0])
            if (a[1] != b[1]) {
                return getVirtualTransferSeconds(a[1], b[1]) >= 0 &&
                        "split" == getCrossStationFareMode(a[1], b[1])
            }
            val status = getTransferStatus(a[1], a[0], b[0])
            return "out_station" == status &&
                    "split" == getOutStationFareMode(a[1], lineA, lineB)
        }

        /**
         * 从方向键集合中过滤掉特殊线路的方向键。
         *
         * @param dirKeys 方向键集合
         * @return 过滤后的集合
         */
        @JvmStatic
        fun filterOutSpecialDirs(dirKeys: Set<String>?): MutableSet<String> {
            if (dirKeys == null || dirKeys.isEmpty()) return Collections.emptySet()
            val result = HashSet<String>()
            for (dk in dirKeys) {
                if (!isSpecialDirKey(dk)) {
                    result.add(dk)
                }
            }
            return result
        }

        /**
         * 获取两个方向键在指定站点的换乘时间（秒）。
         * <p>
         * 优先级：特殊换乘时间 > 出站换乘时间 > 普通换乘时间。
         * </p>
         *
         * @param station 换乘站名
         * @param dirKey1 方向键1（格式：lineId|start|end）
         * @param dirKey2 方向键2（格式：lineId|start|end）
         * @return 换乘时间（秒），若换乘状态为关闭则返回 0（调用方应自行检查）
         */
        @JvmStatic
        fun getTransferTime(station: String?, dirKey1: String?, dirKey2: String?): Double {
            // 1. 提取线路ID
            val line1 = GraphKeyUtils.getLineIdFromDirKey(dirKey1)
            val line2 = GraphKeyUtils.getLineIdFromDirKey(dirKey2)
            if (line1 == null || line2 == null) {
                return DataCache.getInstance().avgTransferTime
            }

            // 2. 构建排序键
            val fullKey1 = "$station|$line1|$line2"
            val fullKey2 = "$station|$line2|$line1"

            // 3. 查询特殊换乘时间
            val cache = DataCache.getInstance()
            val specialMap = cache.specialTransferTimeMap
            if (specialMap != null && (specialMap.containsKey(fullKey1) || specialMap.containsKey(fullKey2))) {
                var specialTime = specialMap[fullKey1] ?: 0.0
                if (specialTime > 0) {
                    return specialTime
                }
                specialTime = specialMap[fullKey2] ?: 0.0
                if (specialTime > 0) {
                    return specialTime
                }
            }

            // 4. 无特殊时间，根据换乘状态返回默认值
            val status = getTransferStatus(station, dirKey1, dirKey2)
            return if ("out_station" == status) {
                cache.outStationTransferTime
            } else {
                cache.avgTransferTime
            }
        }

        /**
         * 获取当前缓存中的所有站点名称列表（排序后）。
         *
         * @return 站点名称列表
         */
        @JvmStatic
        fun getStationList(): MutableList<String> {
            val cache = DataCache.getInstance()
            if (cache.stationCoords == null) {
                return Collections.emptyList()
            }
            val list = ArrayList(cache.stationCoords!!.keys)
            list.sort()
            return list
        }

        /**
         * 判断站点是否为未来开通的站点。
         * <p>
         * 满足以下任一条件即为未来站点：
         * <ul>
         *     <li>该站点经过的所有方向键均为 is_future</li>
         *     <li>该站点经过的所有线路在该站的状态均为 pending（暂缓开通）</li>
         * </ul>
         * </p>
         *
         * @param station 站点名称
         * @return true 表示该站点为未来站点
         */
        @JvmStatic
        fun isFutureStation(station: String?): Boolean {
            if (station == null) return false
            // 未来模式：不再把远期站点当作不可用，全部参与规划与列表展示。
            if (FutureMode.isEnabled()) {
                return false
            }
            val cache = DataCache.getInstance()
            val dirStations = cache.dirStations
            val dirFutureMap = cache.dirFutureMap
            if (dirFutureMap == null || dirStations == null) return false

            // 获取该站点经过的所有方向键
            val dirKeys = HashSet<String>()
            for ((dirKey, stations) in dirStations) {
                if (stations.contains(station)) {
                    dirKeys.add(dirKey)
                }
            }
            if (dirKeys.isEmpty()) return false

            // 1. 检查所有方向是否均为 is_future
            var allFuture = true
            for (dirKey in dirKeys) {
                if (!(dirFutureMap[dirKey] ?: false)) {
                    allFuture = false
                    break
                }
            }
            if (allFuture) return true

            // 2. 检查该站点经过的所有线路在该站的状态是否均为 pending
            val stationLineStatusMap = cache.stationLineStatusMap ?: return false
            val lineStatusMap = stationLineStatusMap[station] ?: return false

            // 获取经过的线路ID集合（从方向键中提取线路ID）
            val lineIds = HashSet<String>()
            for (dirKey in dirKeys) {
                val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)
                if (lineId != null) lineIds.add(lineId)
            }
            if (lineIds.isEmpty()) return false

            // 检查每条线路在该站的状态是否均为 pending
            for (lineId in lineIds) {
                val status = lineStatusMap[lineId]
                // 如果状态不是 pending，则返回 false
                if ("pending" != status) {
                    return false
                }
            }
            return true // 所有线路均为 pending
        }

        /**
         * 判断给定方向键是否为未来（未开通）方向。
         *
         * @param dirKey 方向键（格式：lineId|start|end）
         * @return true 表示该方向为未来方向
         * @see DataCache#getDirFutureMap()
         */
        @JvmStatic
        fun isFutureDirection(dirKey: String?): Boolean {
            if (dirKey == null) return true
            val cache = DataCache.getInstance()
            val dirFutureMap = cache.dirFutureMap
            return !(dirFutureMap?.get(dirKey) ?: false)
        }

        /**
         * 获取“当前已开通”的站点列表
         */
        @JvmStatic
        fun getActiveStationList(): MutableList<String> {
            val all = getStationList()
            val active = ArrayList<String>()
            for (station in all) {
                if (!isFutureStation(station)) {
                    active.add(station)
                }
            }
            return active
        }
    }
}
