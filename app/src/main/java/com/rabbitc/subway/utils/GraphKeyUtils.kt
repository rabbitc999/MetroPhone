package com.rabbitc.subway.utils

import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import java.util.Collections
import java.util.HashSet

/**
 * 图论键工具类。
 * <p>
 * 负责地铁线路图中有向边（方向键）和节点的构造与解析。
 * 方向键格式为 {@code lineId|start|end}，节点格式为 {@code dirKey|station}。
 * 提供键的生成、拆分、线路 ID 提取、方向同异性判断、换乘次数计算
 * 及重复方向检测等方法，供路径规划与图构建使用。
 * </p>
 *
 * @see DataCache
 */
class GraphKeyUtils {
    companion object {
        /**
         * 构造方向键：lineId|start|end。
         *
         * @param lineId 线路ID
         * @param start  起点站名
         * @param end    终点站名
         * @return 方向键字符串
         */
        @JvmStatic
        fun makeDirKey(lineId: String?, start: String?, end: String?): String {
            return lineId + "|" + start + "|" + end
        }

        /**
         * 解析方向键，返回 [lineId, start, end]。
         *
         * @param dirKey 方向键
         * @return 字符串数组
         */
        @JvmStatic
        fun parseDirKey(dirKey: String): Array<String> {
            // 方向键的三个字段均由固定分隔符连接，线路 ID 和站名本身不含 '|'.
            return dirKey.split("\\|".toRegex()).toTypedArray()
        }

        /**
         * 构造节点：dirKey|station。
         *
         * @param dirKey  方向键
         * @param station 站点名称
         * @return 节点字符串
         */
        @JvmStatic
        fun makeNode(dirKey: String?, station: String?): String {
            return dirKey + "|" + station
        }

        /**
         * 解析节点，返回 [dirKey, station]。
         * 使用 lastIndexOf 提高性能。
         *
         * @param node 节点字符串
         * @return 字符串数组 [dirKey, station]
         */
        @JvmStatic
        fun parseNode(node: String): Array<String> {
            // 站名可能包含分隔符样式字符，因此从末尾切分才能保留完整方向键。
            val idx = node.lastIndexOf('|')
            return arrayOf(node.substring(0, idx), node.substring(idx + 1))
        }

        /**
         * 从方向键中提取线路ID。
         *
         * @param dirKey 方向键
         * @return 线路ID，若解析失败返回 null
         */
        @JvmStatic
        fun getLineIdFromDirKey(dirKey: String?): String? {
            val parts = if (dirKey == null) return null else parseDirKey(dirKey)
            return if (parts.isNotEmpty()) parts[0] else null
        }

        /**
         * 判断两个方向键是否表示同一线路的同一方向（包含正向和反向）。
         *
         * @param dir1 方向键1
         * @param dir2 方向键2
         * @return true 如果属于同一线路且方向相同或相反
         */
        @JvmStatic
        fun isEndEqual(dir1: String, dir2: String): Boolean {
            val cache = DataCache.getInstance()
            val lineId1 = getLineIdFromDirKey(dir1)
            val lineId2 = getLineIdFromDirKey(dir2)
            if (lineId1 == null || lineId1 != lineId2) return false

            val metroData: MetroData? = cache.metroData
            val lines = metroData?.lines ?: return false
            val line: Line? = lines[lineId1] ?: return false
            var dirList: List<Direction> = line?.direction ?: Collections.emptyList()

            val parts1 = parseDirKey(dir1)
            val parts2 = parseDirKey(dir2)
            if (parts1.size < 3 || parts2.size < 3) return false
            val start1 = parts1[1]
            val end1 = parts1[2]
            val start2 = parts2[1]
            val end2 = parts2[2]
            var loop1 = false
            var loop2 = false

            /* 环线没有确定的终点 */
            for (dir in dirList) // 改为 Direction
            {
                val isLoop = dir.isLoop
                val start = dir.start
                val end = dir.end
                if (start1 == start && end1 == end && isLoop) loop1 = true
                if (start2 == start && end2 == end && isLoop) loop2 = true
            }
            if (loop1 && loop2) return true

            val isSameDir = end1 == end2
            val isRevDir = start1 == end2 || start2 == end1
            return isSameDir || isRevDir
        }

        /**
         * 判断同一线路内两个方向是否属于不同支线/运行交路，必须下车换乘另一趟车。
         * <p>同一交路的正反方向（起终点互换）、同方向分段运营（起点或终点相同）都不算换车。
         * 例如广州 14 号线在新和站：东风/广州火车站支线 ↔ 新和/镇龙主线，起点终点都不同，必须换乘。
         */
        @JvmStatic
        fun isBranchSwitch(dir1: String, dir2: String): Boolean {
            if (dir1 == dir2) return false
            val line1 = getLineIdFromDirKey(dir1)
            val line2 = getLineIdFromDirKey(dir2)
            if (line1 == null || line1 != line2) return false
            val p1 = parseDirKey(dir1)
            val p2 = parseDirKey(dir2)
            if (p1.size < 3 || p2.size < 3) return false
            val s1 = p1[1]
            val e1 = p1[2]
            val s2 = p2[1]
            val e2 = p2[2]
            // 同一交路的正反方向，或同方向分段运营的延续（共用起点或终点），不算换车。
            if ((s1 == e2 && e1 == s2) || s1 == s2 || e1 == e2) return false
            return true
        }

        /**
         * 计算路径中的换乘次数：线路变化，或同一线路内不同支线/交路之间切换，各算一次。
         * 同一交路切换正反方向不属于换乘。
         *
         * @param path 路径节点列表
         * @return 换乘次数
         */
        @JvmStatic
        fun countTransfers(path: List<String>): Int {
            var transfers = 0
            for (i in 0 until (path.size - 1)) {
                val dir1 = parseNode(path[i])[0]
                val dir2 = parseNode(path[i + 1])[0]
                if (getLineIdFromDirKey(dir1) != getLineIdFromDirKey(dir2)
                    || isBranchSwitch(dir1, dir2)
                ) {
                    transfers++
                }
            }
            return transfers
        }

        /**
         * 判断两个站点列表是否为重复方向。
         * <p>
         * 依次检查以下四种情况，任一命中即视为重复：
         * <ol>
         *   <li>完全相同（同序）</li>
         *   <li>互为逆序（正向 ↔ 反向）</li>
         *   <li>站点集合相同（顺序不同但站点完全一致，含环线旋转情况）</li>
         *   <li>子集关系（一个方向的站点完全包含在另一个方向中）</li>
         * </ol>
         *
         * @param a      列表1
         * @param b      列表2
         * @param isLoop 是否为环线（保留参数以兼容调用方，实际不影响判断逻辑）
         * @return true 如果二者属于重复方向
         */
        @JvmStatic
        fun isDuplicateDirection(a: List<String>, b: List<String>, isLoop: Boolean): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false

            // 1. 完全相同（同序）
            if (a == b) return true

            // 2. 互为逆序
            if (a.size == b.size) {
                var isReverse = true
                for (i in a.indices) {
                    if (a[i] != b[a.size - 1 - i]) {
                        isReverse = false
                        break
                    }
                }
                if (isReverse) return true
            }

            // 3. 站点集合相同（不同顺序但站点完全一致，含环线旋转）
            val setA = HashSet(a)
            val setB = HashSet(b)
            if (setA == setB) return true

            // 4. 子集关系：一个方向的站点完全包含在另一个方向中
            if (setA.containsAll(setB) || setB.containsAll(setA)) return true

            return false
        }
    }
}
