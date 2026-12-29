package com.rabbitc.subway.utils

import com.rabbitc.subway.data.DataCache
import java.util.ArrayList
import java.util.HashSet

/**
 * 多站点打卡路径排序：先按直线距离贪心，再做 2-opt 局部交换优化。
 */
class MultiStopPlanner private constructor() {

    companion object {
        /** 使用贪心排序和 2-opt 优化生成多站点访问顺序。 */
        @JvmStatic
        fun planOrder(start: String, end: String, points: List<String>): List<String> {
            // 先固定起点，再从未访问站点中选择最近者；这样可在站点较多时保持较低计算量。
            val coords = DataCache.getInstance().stationCoords
            val ordered = ArrayList<String>()
            ordered.add(start)

            val remaining = ArrayList(points)
            val used = HashSet<String>()
            used.add(start)

            var current = start
            while (remaining.isNotEmpty()) {
                var next: String? = null
                var best = Double.MAX_VALUE
                for (candidate in remaining) {
                    if (used.contains(candidate)) continue
                    val d = distance(coords, current, candidate)
                    if (d < best) {
                        best = d
                        next = candidate
                    }
                }
                if (next == null) break
                ordered.add(next)
                used.add(next)
                remaining.remove(next)
                current = next
            }

            ordered.add(end)
            // 贪心结果容易留下局部绕路，2-opt 只交换相邻中间点并在有收益时保留交换。
            optimize2Opt(ordered, coords)
            return ordered
        }

        /**
         * optimize2opt。
         *
         * @param order order 参数
         * @param coords coords 参数
         */
        private fun optimize2Opt(order: MutableList<String>, coords: Map<String, DoubleArray>?) {
            // 持续扫描直到一轮没有改进，保证每次交换都不会增加当前两条边的直线距离。
            var improved = true
            while (improved) {
                improved = false
                for (i in 1 until order.size - 2) {
                    val before = segmentDistance(order, i - 1, i, coords) +
                        segmentDistance(order, i, i + 1, coords)
                    swap(order, i, i + 1)
                    val after = segmentDistance(order, i - 1, i, coords) +
                        segmentDistance(order, i, i + 1, coords)
                    if (after < before) {
                        improved = true
                    } else {
                        swap(order, i, i + 1)
                    }
                }
            }
        }

        /**
         * 区间距离。
         *
         * @param order order 参数
         * @param a a 参数
         * @param b b 参数
         * @param coords coords 参数
         * @return 计算得到的浮点数值
         */
        private fun segmentDistance(
            order: List<String>,
            a: Int,
            b: Int,
            coords: Map<String, DoubleArray>?
        ): Double {
            return distance(coords, order[a], order[b])
        }

        /**
         * 距离。
         *
         * @param coords coords 参数
         * @param a a 参数
         * @param b b 参数
         * @return 计算得到的浮点数值
         */
        private fun distance(
            coords: Map<String, DoubleArray>?,
            a: String?,
            b: String?
        ): Double {
            // 任一站点缺少坐标时返回最大值，使其不会被贪心阶段优先选中。
            if (a == null || b == null || coords == null) return Double.MAX_VALUE
            val ca = coords[a]
            val cb = coords[b]
            if (ca == null || cb == null) return Double.MAX_VALUE
            return CoordinateUtils.haversineDistance(ca[0], ca[1], cb[0], cb[1])
        }

        /**
         * swap。
         *
         * @param list 列表
         * @param a a 参数
         * @param b b 参数
         */
        private fun swap(list: MutableList<String>, a: Int, b: Int) {
            val tmp = list[a]
            list[a] = list[b]
            list[b] = tmp
        }
    }
}
