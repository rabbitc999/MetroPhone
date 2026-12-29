package com.rabbitc.subway.utils

import android.graphics.Color
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.LineLegendItem
import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashSet
import java.util.Locale

/**
 * 图例构建工具类。
 * <p>
 * 从 {@link DataCache} 中聚合线路方向、颜色、标签及里程数据，
 * 构建用于线路图例展示的 {@link LineLegendItem} 列表。
 * 支持按线路名称排序，并可过滤仅显示未来规划线路。
 * </p>
 *
 * @see DataCache
 * @see LineLegendItem
 * @see GraphKeyUtils
 * @see TextMatchUtils
 */
class LegendBuilder {
    companion object {
        /**
         * 从 DataCache 构建线路图例数据，时间轴跟随全局 {@link FutureMode}。
         *
         * @param cache            DataCache 实例
         * @param exisitFutureOnly 是否连同只有规划里程、当前不可用的线路一起列出
         * @return 图例项列表
         */
        @JvmStatic
        fun buildLegendItems(cache: DataCache, exisitFutureOnly: Boolean): MutableList<LineLegendItem> {
            return buildLegendItems(cache, exisitFutureOnly, FutureMode.isEnabled())
        }

        /**
         * 从 DataCache 构建指定时间轴的线路图例数据。
         *
         * <p>与全局开关解耦，供城市详情页同时生成现有线路和规划线路两套列表。
         * 现在视图用不含未来方向的里程并过滤仅规划线路，未来视图用非撤销方向的里程。</p>
         *
         * @param cache            DataCache 实例
         * @param exisitFutureOnly 是否忽略里程过滤，把线路全部列出
         * @param futureTimeline   {@code true} 取未来时间轴，{@code false} 取现在时间轴
         * @return 图例项列表
         */
        @JvmStatic
        fun buildLegendItems(
            cache: DataCache, exisitFutureOnly: Boolean,
            futureTimeline: Boolean
        ): MutableList<LineLegendItem> {
            val dirStations = cache.dirStations
            val lineNameMap = cache.lineNameMap
            val lineCityMap = cache.lineCityMap
            val lineColorMap = cache.lineColorMap
            val keyCity = cache.keyCity

            // 按 lineId 分组所有方向键
            val lineIdToDirKeys = HashMap<String, MutableSet<String>>()
            if (dirStations != null) {
                for (dirKey in dirStations.keys) {
                    val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)
                    if (lineId == null) continue
                    lineIdToDirKeys.computeIfAbsent(lineId) { HashSet() }.add(dirKey)
                }
            }

            val items = ArrayList<LineLegendItem>()
            for ((lineId, _) in lineIdToDirKeys) {
                // 收集标签
                val tagsList = ArrayList<String>()
                val isSpecial = cache.lineSpecialMap?.get(lineId) ?: java.lang.Boolean.FALSE
                val hasLoop = cache.hasLoopMap?.get(lineId) ?: java.lang.Boolean.FALSE
                val hasFast = cache.lineHasFastMap?.get(lineId) ?: java.lang.Boolean.FALSE

                // 确定显示名称
                var displayName = lineNameMap?.get(lineId) ?: ""
                if (displayName.isEmpty()) {
                    val city = lineCityMap?.get(lineId) ?: ""
                    val lineName = lineNameMap?.get(lineId) ?: lineId
                    displayName = if (city != keyCity) city + lineName else lineName
                }

                // 收集颜色
                val colorSet = LinkedHashSet<Int>()
                val colorStr = lineColorMap?.get(lineId)
                val color = if (colorStr != null) Color.parseColor(colorStr) else Color.parseColor("#999999")
                colorSet.add(color)
                val colors = ArrayList(colorSet)

                if (java.lang.Boolean.TRUE == isSpecial) tagsList.add("单独计费")
                if (java.lang.Boolean.TRUE == hasLoop) tagsList.add("环线")
                if (java.lang.Boolean.TRUE == hasFast) tagsList.add("有快车")

                // 分段运营 / 有交路按当前时间轴重算：
                // 广州 12 号线未来贯通后不再分段，3 号线未来支线撤销后不再有交路。
                val metroData: MetroData? = cache.metroData
                if (metroData != null && metroData.lines != null) {
                    val lineInfo: Line? = metroData.lines!![lineId]
                    val visibleDirs: List<Direction> = LineTagUtils.visibleDirections(lineInfo, futureTimeline)
                    if (LineTagUtils.isSegmented(visibleDirs)) tagsList.add("分段运营")
                    if (LineTagUtils.hasShortTurn(visibleDirs)) tagsList.add("有交路")
                }

                val curLen = cache.lineTotalLengthMapWithoutFuture?.get(lineId)
                val futureLen = cache.lineTotalLengthMap?.get(lineId)
                val hasCurLen = curLen != null && curLen > 1e-3
                val hasFutureLen = futureLen != null && futureLen > 1e-3

                // 里程只跟随传入的时间轴：未来视图写未来里程，现在视图写现在里程。
                // 现在视图里尚未开工的线路写规划 X km；未来视图已单独成段，只写数字。
                var lengthStr = ""
                if (futureTimeline) {
                    if (hasFutureLen) {
                        lengthStr = String.format(Locale.CHINA, "%.1f km", futureLen!!)
                    }
                } else if (hasCurLen) {
                    lengthStr = String.format(Locale.CHINA, "%.1f km", curLen!!)
                } else if (hasFutureLen) {
                    lengthStr = String.format(Locale.CHINA, "规划 %.1f km", futureLen!!)
                }

                // 地图图例不列只有规划里程的线路，与地图上不画这些线路保持一致；
                // 城市详情页传 false，使两段列表各自只收本时间轴下有里程的线路。
                val hasLength = if (futureTimeline) hasFutureLen else hasCurLen
                if (exisitFutureOnly || hasLength) {
                    items.add(LineLegendItem(lineId, displayName, colors, tagsList, lengthStr))
                }
            }

            // 按显示名称排序
            items.sortWith(Comparator { a, b -> TextMatchUtils.compareLineName(a.lineName.orEmpty(), b.lineName.orEmpty()) })
            return items
        }

        /**
         * 线路在当前时间轴下是否有里程。为 {@code false} 时说明它是纯规划线路。
         */
        @JvmStatic
        fun hasCurrentLength(cache: DataCache, lineId: String): Boolean {
            return lineLength(cache.lineTotalLengthMapWithoutFuture, lineId) > 0.05
        }

        /**
         * 线路在未来时间轴下是否有里程。为 {@code false} 时说明它未来会被撤销。
         */
        @JvmStatic
        fun hasFutureLength(cache: DataCache, lineId: String): Boolean {
            return lineLength(cache.lineTotalLengthMap, lineId) > 0.05
        }

        /**
         * 现有线路在未来发生的变化：延长、缩短或整条撤销；没有变化返回 {@code null}。
         *
         * <p>只比较线路级里程，共线区间在两套里程里同口径去重。</p>
         */
        @JvmStatic
        fun futureChangeTag(cache: DataCache, lineId: String): String? {
            val now = lineLength(cache.lineTotalLengthMapWithoutFuture, lineId)
            val later = lineLength(cache.lineTotalLengthMap, lineId)
            if (later > now + 0.05) return "未来延伸"
            if (now > later + 0.05) return if (later > 0.05) "未来缩减" else "未来撤销"
            return null
        }

        /**
         * 线路length。
         *
         * @param lengths lengths 参数
         * @param lineId 线路id 参数
         * @return 计算得到的浮点数值
         */
        private fun lineLength(lengths: Map<String, Double>?, lineId: String?): Double {
            if (lengths == null || lineId == null) return 0.0
            val value = lengths[lineId]
            return value ?: 0.0
        }
    }
}
