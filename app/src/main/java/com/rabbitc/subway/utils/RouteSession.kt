// com.rabbitc.subway.utils.RouteSession.kt
package com.rabbitc.subway.utils

import com.rabbitc.subway.activity.MainActivity
import java.util.ArrayList

/**
 * 跨页面共享的查询会话。
 *
 * <p>查询 / 地图 / 历史行程三个顶层页面通过底栏互跳（{@code CLEAR_TOP} 重建、不带 extras），
 * 页面状态会丢失。本类作为进程级单例保存最近一次的起终点与查询结果：
 * <ul>
 *   <li>查询页查到结果 / 回填历史 → {@link #syncQuery}</li>
 *   <li>地图页选点、清除、接收线路详情回传 → {@link #syncStations} / {@link #clearRoute}</li>
 *   <li>查询页重建时读 {@link #getLastResult()} 恢复结果区；地图页重建时读起终点恢复绘制</li>
 * </ul>
 */
class RouteSession private constructor() {

    var startStation: String? = null
        private set
    var endStation: String? = null
        private set

    /** 最近一次查询结果（含完整节点 path），查询页重建时据此恢复结果区。 */
    var lastResult: MainActivity.QueryResultData? = null
        private set

    /** 完整路径节点（方向键|站名），转交路线详情页用。 */
    var pathNodes: List<String>? = null
        private set

    /** 纯站名列表，地图页画线用。 */
    var pathStations: List<String>? = null
        private set

    /** 查询页产出结果后调用：同步起终点 + 结果 + 路径（节点由调用方传，避免摸内部字段）。 */
    fun syncQuery(
        start: String?,
        end: String?,
        result: MainActivity.QueryResultData?,
        nodes: List<String>?
    ) {
        this.startStation = start
        this.endStation = end
        this.lastResult = result
        this.pathNodes = nodes
        this.pathStations = stationNamesFrom(pathNodes)
    }

    /** 仅同步起终点（地图页选点 / 线路详情回传），不动查询结果。 */
    fun syncStations(start: String?, end: String?) {
        this.startStation = start
        this.endStation = end
    }

    /** 地图页拿到外部路径时同步两份列表。 */
    fun syncPath(nodes: List<String>?, stations: List<String>?) {
        this.pathNodes = nodes
        this.pathStations = stations
    }

    /** 清除起终点与路径（地图页重置路线）。查询结果保留，避免把查询页结果也抹掉。 */
    fun clearRoute() {
        this.startStation = null
        this.endStation = null
        this.pathNodes = null
        this.pathStations = null
    }

    companion object {
        @Volatile
        private var sInstance: RouteSession? = null

        /**
         * 获取数据。
         *
         * @return RouteSession 实例
         */
        @JvmStatic
        fun get(): RouteSession {
            return sInstance ?: synchronized(RouteSession::class.java) {
                sInstance ?: RouteSession().also { sInstance = it }
            }
        }

        /** 从完整节点列表提取站名列表；节点异常时返回原样元素，保证地图页画线不至于没数据。 */
        private fun stationNamesFrom(nodes: List<String?>?): List<String>? {
            if (nodes == null) return null
            val names = ArrayList<String>()
            for (node in nodes) {
                if (node == null) continue
                val idx = node.lastIndexOf('|')
                names.add(if (idx >= 0) node.substring(idx + 1) else node)
            }
            return names
        }
    }
}
