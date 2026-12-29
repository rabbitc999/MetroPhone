package com.rabbitc.subway

import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataParser
import com.rabbitc.subway.data.PathResult
import com.rabbitc.subway.data.RouteSegment
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.VirtualTransferMode
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * 用真实资产跑一遍深圳线网，保证 应人石 → 罗湖 这类常规查询在 App 侧可规划。
 */
class ShenzhenAssetRoutingTest {
    private val cache = DataCache.getInstance()

    /**
     * 清空内存与磁盘缓存。
     */
    @After
    fun clearCache() {
        cache.clear()
    }

    /**
     * 加载shenzhen。
     */
    @Throws(Exception::class)
    private fun loadShenzhen() {
        var p: Path = Paths.get("src", "main", "assets", "map", "深圳地铁.json")
        if (!Files.exists(p)) {
            p = Paths.get("app", "src", "main", "assets", "map", "深圳地铁.json")
        }
        val json = String(Files.readAllBytes(p), StandardCharsets.UTF_8)
        cache.jsonData = json
        DataParser.parse()
    }

    /**
     * 路线。
     *
     * @param from 从 参数
     * @param to 转为 参数
     * @return PathResult 实例
     */
    private fun route(from: String, to: String): PathResult {
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        return graph.findTransferPath(from, to, SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0))
    }

    /**
     * yingrenshi转为luohu是否routable。
     */
    @Test
    @Throws(Exception::class)
    fun yingrenshiToLuohuIsRoutable() {
        loadShenzhen()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        val all = graph.getAllStations()
        println("GRAPH_STATIONS=" + all.size
                + " HAS_YING=" + all.contains("应人石")
                + " HAS_LUOHU=" + all.contains("罗湖"))
        val dirKey = GraphKeyUtils.makeDirKey(
            "SZ13", "李松蓢", "深圳湾口岸"
        )
        println("SZ13_0 dirKey=$dirKey"
                + " dist应人石→百旺=" + graph.getDistanceInDirection(dirKey, "应人石", "百旺"))
        println("应人石 dirs=" + DataCache.getInstance()
            .stationIndex!!["应人石"]!!.lines!!.size)
        println("FUTURE_YING=" + StationUtils.isFutureStation("应人石")
                + " FUTURE_LUOHU=" + StationUtils.isFutureStation("罗湖"))
        val r = graph.findTransferPath("应人石", "罗湖",
            SearchWeight(1.0, 0.5, 0.0, 0.01, 0.1, 0.0))
        println("PATH=" + r.path)
        assertNotNull("应人石 → 罗湖 应该有路径", r)
        assertTrue(r.path!!.size >= 2)
        assertTrue("路径应包含起点: ${r.path}", r.path.toString().contains("应人石"))
        assertTrue("路径应包含终点: ${r.path}", r.path.toString().contains("罗湖"))
    }

    /**
     * 虚拟换乘开关blocks步行routes。
     */
    @Test
    @Throws(Exception::class)
    fun virtualTransferSwitchBlocksWalkRoutes() {
        loadShenzhen()
        VirtualTransferMode.setCachedForTest(false)
        try {
            val graph = MetroGraph()
            graph.buildGraphs(cache.metroData!!, cache.keyCity)
            val r = graph.findTransferPath("梅塘", "深理工",
                SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0))
            assertTrue("关闭虚拟换乘后 梅塘↔深理工 不应连通",
                r.path.isNullOrEmpty() || r.transfers == -1)
            val random = graph.findRandomPath("梅塘", "坪地六联",
                SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0), 4)
            assertTrue("关闭虚拟换乘后随机路线也不能步行",
                random.path.isNullOrEmpty() || random.transfers == -1)
        } finally {
            VirtualTransferMode.setCachedForTest(null)
        }
    }

    /**
     * thirty随机routesstay有效。
     */
    @Test
    @Throws(Exception::class)
    fun thirtyRandomRoutesStayValid() {
        loadShenzhen()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        for (i in 0 until 30) {
            val r = graph.findRandomPath("福田口岸", "双拥街",
                SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0), 8)
            assertNotNull("第 $i 次随机路线为空", r)
            assertTrue("第 $i 次随机路线无路径", !r.path.isNullOrEmpty())
            val p = r.path!!
            assertTrue(p[0].contains("福田口岸"))
            assertTrue(p[p.lastIndex].contains("双拥街"))
            for (s in graph.getRouteSegments(p)) {
                assertNotNull("第 $i 次分段为空", s)
            }
        }
    }

    /**
     * thirty随机routeswithout虚拟换乘never步行。
     */
    @Test
    @Throws(Exception::class)
    fun thirtyRandomRoutesWithoutVirtualTransferNeverWalk() {
        loadShenzhen()
        VirtualTransferMode.setCachedForTest(false)
        try {
            val graph = MetroGraph()
            graph.buildGraphs(cache.metroData!!, cache.keyCity)
            for (i in 0 until 30) {
                val r = graph.findRandomPath("福田口岸", "双拥街",
                    SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0), 8)
                if (r.path.isNullOrEmpty()) continue
                for (s: RouteSegment in graph.getRouteSegments(r.path)) {
                    assertTrue("关闭虚拟换乘后不应出现步行段（第 $i 次）", !s.isWalk)
                }
            }
        } finally {
            VirtualTransferMode.setCachedForTest(null)
        }
    }

    /**
     * thirtylongestroutesstay有效。
     */
    @Test
    @Throws(Exception::class)
    fun thirtyLongestRoutesStayValid() {
        loadShenzhen()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        for (i in 0 until 30) {
            val r = graph.findLongestPath("福田口岸", "双拥街",
                SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0), 8)
            assertNotNull("第 $i 次最长路线为空", r)
            assertTrue(!r.path.isNullOrEmpty())
        }
    }

    /**
     * 随机路径是否有效。
     */
    @Test
    @Throws(Exception::class)
    fun randomPathIsValid() {
        loadShenzhen()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        val r = graph.findRandomPath("福田口岸", "双拥街",
            SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0), 8)
        assertNotNull("随机路线不应为空", r)
        assertTrue(!r.path.isNullOrEmpty())
        val p = r.path!!
        assertTrue(p[0].contains("福田口岸"))
        assertTrue(p[p.lastIndex].contains("双拥街"))
        assertTrue(r.transfers >= 0)
    }

    /**
     * meitang转为zhongda是否routable。
     */
    @Test
    @Throws(Exception::class)
    fun meitangToZhongdaIsRoutable() {
        loadShenzhen()
        val r = route("梅塘", "中大")
        assertNotNull("梅塘 → 中大 应该有路径", r)
        assertTrue(r.path!!.size >= 2)
    }

    /**
     * meitang转为pingdi是否拥有步行区间。
     */
    @Test
    @Throws(Exception::class)
    fun meitangToPingdiHasWalkSegment() {
        loadShenzhen()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)
        val r = graph.findTransferPath("梅塘", "坪地六联",
            SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0))
        assertNotNull(r)
        assertTrue(r.path!!.size > 2)
        val segs: List<RouteSegment> = graph.getRouteSegments(r.path)
        var walk = false
        for (s in segs) {
            if (s.isWalk) {
                walk = true
                assertTrue(s.walkMinutes > 0)
                assertNotNull(s.endStation)
            }
        }
        assertTrue("梅塘 → 坪地六联 应包含站外步行段", walk)
    }
}
