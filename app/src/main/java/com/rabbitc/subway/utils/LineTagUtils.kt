package com.rabbitc.subway.utils

import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.DirectionStation
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.Stack

/**
 * 线路标签计算工具类（按当前时间轴）。
 *
 * <p>有支线、分段运营这两个标签描述的是**当前这张线网**的形态，按连通性分层判定：
 * 站点图存在多个连通分量时为分段运营，同一分量内比主线更短且与主线共享站的交路才算支线。
 * <ul>
 *   <li>广州 3 号线：现在有 20 站的支线交路，未来支线撤销（{@code is_future_removed}）后只剩一条贯通线，
 *       所以现在模式有有支线、未来模式没有；</li>
 *   <li>天津 4 号线：小街—西站与东南角—新兴村两段互不连通，属于分段运营而非支线。</li>
 * </ul>
 * 只按现在的方向算会在这类线路上出错，因此标签一律用本类的可见方向重新计算。
 * </p>
 *
 * @see FutureMode
 */
class LineTagUtils private constructor() {

    companion object {
        /**
         * 取出当前时间轴下真正可见的方向（已剔除快车方向与不可见的时间轴方向）。
         *
         * <p>现在模式剔除 {@code is_future}（未来才开通），未来模式剔除
         * {@code is_future_removed}（未来会撤销），与线路详情方向胶囊、地图图例的口径一致。</p>
         *
         * @param line 线路对象，可为 {@code null}
         * @return 可见方向列表（不含快车方向、不含空站序方向）；无可见方向时返回空列表
         */
        @JvmStatic
        fun visibleDirections(line: Line?): MutableList<Direction> {
            return visibleDirections(line, FutureMode.isEnabled())
        }

        /**
         * 按指定时间轴取出可见方向，与全局 {@link FutureMode} 开关解耦。
         *
         * <p>城市详情页需要同时展示现在和未来两套线路，不能让两个列表都跟着
         * 全局开关走。现在视图剔除 {@code is_future}，未来视图剔除
         * {@code is_future_removed}，口径与线路详情、地图渲染一致。</p>
         *
         * @param line          线路对象，可为 {@code null}
         * @param futureTimeline {@code true} 取未来时间轴，{@code false} 取现在时间轴
         * @return 可见方向列表；无可见方向时返回空列表
         */
        @JvmStatic
        fun visibleDirections(line: Line?, futureTimeline: Boolean): MutableList<Direction> {
            if (line == null || line.direction == null) return Collections.emptyList()
            val result = ArrayList<Direction>()
            for (dir in line.direction!!) {
                if (dir == null || dir.isFast) continue
                if (if (futureTimeline) dir.isFutureRemoved else dir.isFuture) continue
                if (dir.station == null || dir.station!!.isEmpty()) continue
                result.add(dir)
            }
            return result
        }

        /**
         * 建立站点 → 当前时间轴下真正停靠本站的线路 ID 集合索引。
         *
         * <p>线路详情的换乘标签必须按时间轴取：广州 10 号线现在只到杨箕东，石牌桥/岗顶/华师/五山
         * 要到未来贯通后才属于 10 号线；反过来 3 号线支线（体育西路—天河客运站）未来撤销后，
         * 这些站就不再换乘 3 号线。用可见方向重算一遍，标签才不会穿越时间轴。</p>
         *
         * @param data 整份地图数据，可为 {@code null}
         * @return 站名 → 线路 ID 集合；没有可见方向的线路不会出现在任何集合里
         */
        @JvmStatic
        fun visibleLineIdsByStation(data: MetroData?): MutableMap<String, MutableSet<String>> {
            val result = HashMap<String, MutableSet<String>>()
            if (data == null || data.lines == null) return result
            for ((lineId, line) in data.lines!!) {
                if (lineId == null) continue
                for (dir in visibleDirections(line)) {
                    for (ds in dir.station ?: emptyList<DirectionStation>()) {
                        val name = ds.name ?: continue
                        result.computeIfAbsent(name) { HashSet() }.add(lineId)
                    }
                }
            }
            return result
        }

        /**
         * 判断某条线路在当前时间轴下是否停靠某站。
         *
         * @param index    {@link #visibleLineIdsByStation(MetroData)} 的结果
         * @param station  站名
         * @param lineId   线路 ID
         * @return 索引里没有这个站时返回 {@code true}（数据缺失时保持原有展示，不做过滤）
         */
        @JvmStatic
        fun servesStation(
            index: Map<String, Set<String>>?, station: String?, lineId: String?
        ): Boolean {
            if (index == null || station == null || lineId == null) return true
            val lines = index[station] ?: return true
            return lines.contains(lineId)
        }

        /**
         * 建立可见方向的站点邻接图。
         *
         * <p>用相邻站边建无向图，环线（首尾同站）补齐闭合边。分段运营与支线判定共用这张图，
         * 保证两个标签的连通性口径一致。</p>
         *
         * @param visible 可见方向列表，通常来自 {@link #visibleDirections(Line)}
         * @return 站名到相邻站名集合的映射；站名为空时不建边
         */
        private fun buildAdjacency(visible: List<Direction>?): MutableMap<String, MutableSet<String>> {
            val adj = HashMap<String, MutableSet<String>>()
            if (visible == null) return adj
            for (dir in visible) {
                val stations = dir.station ?: continue
                for (i in 0 until (stations.size - 1)) {
                    val a = stations[i].name
                    val b = stations[i + 1].name
                    if (a == null || b == null) continue
                    adj.computeIfAbsent(a) { HashSet() }.add(b)
                    adj.computeIfAbsent(b) { HashSet() }.add(a)
                }
                // 环线闭合边：起点与终点同名时把首尾站连起来
                if (dir.start != null && dir.start == dir.end && stations.size > 1) {
                    val first = stations[0].name
                    val last = stations[stations.size - 1].name
                    if (first != null && last != null) {
                        adj.computeIfAbsent(first) { HashSet() }.add(last)
                        adj.computeIfAbsent(last) { HashSet() }.add(first)
                    }
                }
            }
            return adj
        }

        /**
         * 求站点邻接图的连通分量。
         *
         * @param adj 站点邻接图
         * @return 各连通分量的站名集合；空图返回空列表
         */
        private fun connectedComponents(adj: Map<String, MutableSet<String>>): MutableList<MutableSet<String>> {
            val visited = HashSet<String>()
            val components = ArrayList<MutableSet<String>>()
            for (station in adj.keys) {
                if (!visited.add(station)) continue
                val component = HashSet<String>()
                val stack = Stack<String>()
                stack.push(station)
                while (!stack.isEmpty()) {
                    val current = stack.pop()
                    component.add(current)
                    for (neighbor in adj[current] ?: Collections.emptySet()) {
                        if (visited.add(neighbor)) stack.push(neighbor)
                    }
                }
                components.add(component)
            }
            return components
        }

        /**
         * 取方向上的非空站名集合，用于主线与支线的交集比较。
         *
         * @param dir 方向对象，可为 {@code null}
         * @return 非空站名集合
         */
        private fun stationNames(dir: Direction?): MutableSet<String> {
            val names = HashSet<String>()
            for (ds in dir?.station ?: emptyList<DirectionStation>()) {
                val name = ds.name ?: continue
                names.add(name)
            }
            return names
        }

        /**
         * 统计支线的站点集合，按站点集合去重。
         *
         * <p>判定按连通分量分层：先用可见方向建站点图求连通分量，每个分量内站点数最多的交路
         * 视为主线，其余严格更短且与主线至少共享一站的交路才算支线。这样分段运营中互不连通、
         * 长短不一的区间不会被误判为支线，而共线分岔或单站衔接的支线仍能识别。
         * 正反方向站点集合相同，去重后同一条支线只计一次。</p>
         *
         * @param visible 可见方向列表，通常来自 {@link #visibleDirections(Line)}
         * @return 支线站点集合；没有支线时返回空集合
         */
        @JvmStatic
        fun shortTurnStationSets(visible: List<Direction>?): MutableSet<MutableSet<String>> {
            val result = HashSet<MutableSet<String>>()
            if (visible == null || visible.isEmpty()) return result
            val components = connectedComponents(buildAdjacency(visible))
            for (component in components) {
                val local = ArrayList<Direction>()
                for (dir in visible) {
                    val stations = dir.station ?: continue
                    if (stations.isEmpty()) continue
                    val first = stations[0].name ?: continue
                    if (component.contains(first)) local.add(dir)
                }
                if (local.size <= 1) continue

                var main: Direction? = null
                var mainCount = 0
                for (dir in local) {
                    val count = dir.station?.size ?: 0
                    if (count > mainCount) {
                        mainCount = count
                        main = dir
                    }
                }
                val mainStations = stationNames(main)
                if (mainStations.isEmpty()) continue

                for (dir in local) {
                    val count = dir.station?.size ?: 0
                    if (count >= mainCount || count == 0) continue
                    val stationSet = stationNames(dir)
                    if (stationSet.isEmpty() || Collections.disjoint(mainStations, stationSet)) continue
                    result.add(stationSet)
                }
            }
            return result
        }

        /**
         * 判断当前时间轴下是否存在支线。
         *
         * @param visible 可见方向列表
         * @return 存在与主线共享站的更短交路时为 {@code true}
         */
        @JvmStatic
        fun hasShortTurn(visible: List<Direction>?): Boolean {
            return shortTurnStationSets(visible).isNotEmpty()
        }

        /**
         * 判断当前时间轴下线路是否分段运营（站点图存在多个连通分量）。
         *
         * <p>与 {@link #shortTurnStationSets(List)} 共用站点邻接图；分量多于一个即分段运营。</p>
         *
         * @param visible 可见方向列表
         * @return 连通分量多于一个时为 {@code true}
         */
        @JvmStatic
        fun isSegmented(visible: List<Direction>?): Boolean {
            val adj = buildAdjacency(visible)
            if (adj.isEmpty()) return false
            return connectedComponents(adj).size > 1
        }
    }
}
