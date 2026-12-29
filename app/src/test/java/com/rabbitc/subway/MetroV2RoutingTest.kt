package com.rabbitc.subway

import com.google.gson.JsonParseException
import com.rabbitc.subway.algorithm.FareCalculator
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.algorithm.TimeCalculator
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataParser
import com.rabbitc.subway.data.MetroV2
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.StationUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * 单元测试：MetroV2RoutingTest。
 */
class MetroV2RoutingTest {
    private val cache = DataCache.getInstance()

    /**
     * 清空内存与磁盘缓存。
     */
    @After
    fun clearCache() {
        cache.clear()
    }

    /**
     * v1地图是否rejected。
     */
    @Test(expected = JsonParseException::class)
    fun v1MapIsRejected() {
        MetroV2.parse("{\"stations\":{\"A\":{}},\"lines\":{}}")
    }

    /**
     * 为空documentcannot替换激活地图。
     */
    @Test(expected = IllegalArgumentException::class)
    @Throws(Exception::class)
    fun emptyDocumentCannotReplaceActiveMap() {
        cache.jsonData = "{\"stations\":[],\"lines\":{}}"
        DataParser.parse()
    }

    /**
     * measuredrundwell与换乘reach路线calculations。
     */
    @Test
    @Throws(Exception::class)
    fun measuredRunDwellAndTransferReachRouteCalculations() {
        cache.jsonData = "{" +
                "\"key_city\":\"测试\"," +
                "\"operation_params\":{\"entry_time\":0,\"dwell_time\":30}," +
                "\"stations\":[{\"name\":\"A\"},{\"name\":\"B\"},{\"name\":\"C\"}]," +
                "\"lines\":{" +
                "\"L1\":{\"direction\":[{\"start\":\"A\",\"end\":\"B\",\"station\":[" +
                "{\"name\":\"A\",\"next\":1.2,\"dwell_time\":19,\"run_time_seconds\":83.5},{\"name\":\"B\"}]}]}," +
                "\"L2\":{\"direction\":[{\"start\":\"B\",\"end\":\"C\",\"station\":[" +
                "{\"name\":\"B\",\"next\":1},{\"name\":\"C\"}]}]}}," +
                "\"transfers\":[{\"type\":\"OPERATING\",\"station\":\"B\",\"from\":\"L1\",\"to\":\"L2\",\"time\":47.5}]}"
        DataParser.parse()
        assertEquals(2.0, FareCalculator.calcBaseFare(1.2), 0.001)
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        val first = GraphKeyUtils.makeDirKey("L1", "A", "B")
        val second = GraphKeyUtils.makeDirKey("L2", "B", "C")
        assertEquals(1.2, graph.getDistanceInDirection(first, "A", "B"), 0.001)
        assertEquals(83.5, graph.computeRunTime(1.2, 80, "L1", first, "A", "B"), 0.001)
        assertEquals(19.0, cache.stationStopTimeMap!!["A|$first"]!!, 0.001)
        assertEquals(47.5, StationUtils.getTransferTime("B", first, second), 0.001)
        assertTrue(graph.computeRunTime(1.2, 80, "L1", first, "B", "A") != 83.5)

        val now = 1_700_000_000_000L
        val path = listOf("$first|A", "$first|B")
        val wait = TimeCalculator.computeTransferWaitTime(first, now, cache)
        val total = TimeCalculator.computeTotalTime(
            path, graph, SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0), now
        )
        assertEquals(83.5 + 19 + wait, total, 0.001)
    }

    /**
     * 同一线路不同支线之间可通行，但必须下车换乘另一趟车，应计一次换乘。
     */
    @Test
    @Throws(Exception::class)
    fun sameLineBranchTransferIsPassableAndCounted() {
        cache.jsonData = "{" +
                "\"key_city\":\"测试\"," +
                "\"operation_params\":{\"entry_time\":0,\"dwell_time\":0}," +
                "\"stations\":[{\"name\":\"A\"},{\"name\":\"B\"},{\"name\":\"C\"}]," +
                "\"lines\":{\"L1\":{\"direction\":[" +
                "{\"start\":\"A\",\"end\":\"B\",\"station\":[{\"name\":\"A\",\"next\":1},{\"name\":\"B\"}]}," +
                "{\"start\":\"B\",\"end\":\"A\",\"station\":[{\"name\":\"B\",\"next\":1},{\"name\":\"A\"}]}," +
                "{\"start\":\"C\",\"end\":\"B\",\"station\":[{\"name\":\"C\",\"next\":1},{\"name\":\"B\"}]}," +
                "{\"start\":\"B\",\"end\":\"C\",\"station\":[{\"name\":\"B\",\"next\":1},{\"name\":\"C\"}]}" +
                "]}}}"
        DataParser.parse()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        val result = graph.findTransferPath(
            "A", "C", SearchWeight(1.0, 0.5, 0.0, 0.01, 0.1, 0.0)
        )
        assertTrue(result.path!!.contains(GraphKeyUtils.makeDirKey("L1", "A", "B") + "|A"))
        assertTrue(result.path!!.contains(GraphKeyUtils.makeDirKey("L1", "B", "C") + "|C"))
        assertEquals(1, result.transfers)
    }

    /**
     * 站点link数组是否parsednatively。
     */
    @Test
    @Throws(Exception::class)
    fun stationLinkArrayIsParsedNatively() {
        cache.jsonData = "{" +
                "\"key_city\":\"测试\"," +
                "\"operation_params\":{\"entry_time\":0,\"dwell_time\":0}," +
                "\"stations\":[{\"name\":\"A\",\"lon\":0,\"lat\":0," +
                "\"link\":[\"https://baike.baidu.com/item/A%E7%AB%99\"]}]," +
                "\"lines\":{\"L1\":{\"direction\":[{\"start\":\"A\",\"end\":\"B\",\"station\":[" +
                "{\"name\":\"A\",\"next\":1},{\"name\":\"B\"}]}]}}}"
        DataParser.parse()
        val station = cache.stationIndex!!["A"]
        assertEquals(1, station!!.link!!.size)
        assertEquals("https://baike.baidu.com/item/A%E7%AB%99", station.link!![0])
    }

    /**
     * missingterminal距离falls返回转为reverse方向。
     */
    @Test
    @Throws(Exception::class)
    fun missingTerminalDistanceFallsBackToReverseDirection() {
        // 正向 B→D 漏写 next，反向 D→B 有距离；两个方向都必须可达，否则正反查询不对称。
        cache.jsonData = "{" +
                "\"key_city\":\"测试\"," +
                "\"operation_params\":{\"entry_time\":0,\"dwell_time\":0}," +
                "\"stations\":[{\"name\":\"A\"},{\"name\":\"B\"},{\"name\":\"D\"}]," +
                "\"lines\":{\"L1\":{\"direction\":[" +
                "{\"start\":\"A\",\"end\":\"D\",\"station\":[" +
                "{\"name\":\"A\",\"next\":1},{\"name\":\"B\"},{\"name\":\"D\"}]}," +
                "{\"start\":\"D\",\"end\":\"A\",\"station\":[" +
                "{\"name\":\"D\",\"next\":1},{\"name\":\"B\",\"next\":1},{\"name\":\"A\"}]}" +
                "]}}}"
        DataParser.parse()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        val weight = SearchWeight(1.0, 0.5, 0.0, 0.01, 0.1, 0.0)
        val fixedTime = 1_700_000_000_000L
        val forward = graph.findTransferPath("A", "D", weight, fixedTime)
        val reverse = graph.findTransferPath("D", "A", weight, fixedTime)

        assertTrue(forward.path!!.contains(GraphKeyUtils.makeDirKey("L1", "A", "D") + "|D"))
        assertTrue(reverse.path!!.contains(GraphKeyUtils.makeDirKey("L1", "D", "A") + "|A"))
        assertEquals(0, forward.transfers)
        assertEquals(0, reverse.transfers)
    }

    /**
     * 环线方向类型ignorecaseshowsinnerouter。
     */
    @Test
    @Throws(Exception::class)
    fun loopDirectionTypeIgnoreCaseShowsInnerOuter() {
        cache.jsonData = "{" +
                "\"key_city\":\"测试\"," +
                "\"operation_params\":{\"entry_time\":0,\"dwell_time\":0}," +
                "\"stations\":[{\"name\":\"X\"},{\"name\":\"Y\"},{\"name\":\"Z\"}]," +
                "\"lines\":{\"L2\":{\"direction\":[" +
                "{\"start\":\"X\",\"end\":\"Y\",\"is_loop\":true,\"direction_type\":\"OUTER\"," +
                "\"station\":[{\"name\":\"X\",\"next\":1},{\"name\":\"Y\",\"next\":1},{\"name\":\"Z\",\"next\":1}]}," +
                "{\"start\":\"X\",\"end\":\"Z\",\"is_loop\":true,\"direction_type\":\"INNER\"," +
                "\"station\":[{\"name\":\"X\",\"next\":1},{\"name\":\"Z\",\"next\":1},{\"name\":\"Y\",\"next\":1}]}" +
                "]}}}"
        DataParser.parse()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        val outer = graph.findTransferPath(
            "X", "Y", SearchWeight(1.0, 0.5, 0.0, 0.01, 0.1, 0.0)
        )
        val outerSegments = graph.getRouteSegments(outer.path)
        assertEquals("Y 外环", outerSegments[0].direction)

        val inner = graph.findTransferPath(
            "X", "Z", SearchWeight(1.0, 0.5, 0.0, 0.01, 0.1, 0.0)
        )
        val innerSegments = graph.getRouteSegments(inner.path)
        assertEquals("Z 内环", innerSegments[0].direction)
    }

    /**
     * 广州14号线支线到主线经新和换乘：太平到朱村应为两次换乘（新和、镇龙）。
     */
    @Test
    @Throws(Exception::class)
    fun guangzhouBranchSwitchAtXinheCountsAsTransfer() {
        val file = File("../map/json/广州地铁.json")
        val json = String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
        cache.jsonData = json
        DataParser.parse()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        val result = graph.findTransferPath(
            "太平", "朱村", SearchWeight.getShortestWeight()
        )
        assertEquals(2, result.transfers)
        val segments = graph.getRouteSegments(result.path)
        assertEquals(3, segments.size)
        assertEquals("新和", segments[0].endStation)
        assertEquals("镇龙", segments[1].endStation)
        assertEquals("朱村", segments[2].endStation)
    }

    /**
     * 武汉三大火车站及 12 号线关联站均为官方连续计价虚拟换乘。
     */
    @Test
    @Throws(Exception::class)
    fun wuhanRailwayStationVirtualTransfersAreContinuous() {
        val file = File("../map/json/武汉地铁.json")
        val json = String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
        cache.jsonData = json
        DataParser.parse()

        assertEquals("continuous", StationUtils.getCrossStationFareMode("武汉火车站", "武汉站东广场"))
        assertEquals("continuous", StationUtils.getCrossStationFareMode("武汉火车站", "武汉站西广场"))
        assertEquals("continuous", StationUtils.getCrossStationFareMode("武昌火车站", "武昌站东广场"))
        assertEquals("continuous", StationUtils.getCrossStationFareMode("汉口火车站", "汉口站北广场"))
        assertEquals("continuous", StationUtils.getCrossStationFareMode("复兴路", "紫阳湖"))
        val hankou = StationUtils.getVirtualTransfer("汉口火车站", "汉口站北广场")
        assertEquals(45, hankou!!.limitMinutes)
        assertEquals("continuous", hankou.fareMode)
    }

    /**
     * 深理工 ↔ 梅塘脱网接驳标记为公交方式，且按分段计价。
     */
    @Test
    @Throws(Exception::class)
    fun shenzhenMeitangToShenligongUsesBusMode() {
        val file = File("../map/json/深圳地铁.json")
        val json = String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
        cache.jsonData = json
        DataParser.parse()

        val vt = StationUtils.getVirtualTransfer("梅塘", "深理工")
        assertEquals("bus", vt!!.mode)
        assertTrue(vt.busLines.toString().contains("莞深畅行接驳线"))
        assertEquals("split", vt.fareMode)
        assertEquals("split", StationUtils.getCrossStationFareMode("梅塘", "深理工"))
    }

    /**
     * 连续计价虚拟换乘不切断票价；分段计价虚拟换乘与出站换乘切断票价。
     */
    @Test
    @Throws(Exception::class)
    fun continuousAndSplitFareEdgesSplitFareDetailsCorrectly() {
        val wuhan = File("../map/json/武汉地铁.json")
        cache.jsonData = String(Files.readAllBytes(wuhan.toPath()), StandardCharsets.UTF_8)
        DataParser.parse()
        val wuhanGraph = MetroGraph()
        wuhanGraph.buildGraphs(cache.metroData!!, cache.keyCity)
        val wuhanA = GraphKeyUtils.makeNode("WH4|柏林|武汉火车站", "武汉火车站")
        val wuhanB = GraphKeyUtils.makeNode("WH5|武汉站东广场|红霞", "武汉站东广场")
        val wuhanC = GraphKeyUtils.makeNode("WH5|武汉站东广场|红霞", "厂前")
        assertFalse(StationUtils.isSplitFareTransferEdge(wuhanA, wuhanB))
        assertEquals("连续计价虚拟换乘不切断票价", 1,
            FareCalculator.calculateFareDetails(
                listOf(wuhanA, wuhanB, wuhanC), wuhanGraph, false
            ).size)

        cache.clear()
        val shenzhen = File("../map/json/深圳地铁.json")
        cache.jsonData = String(Files.readAllBytes(shenzhen.toPath()), StandardCharsets.UTF_8)
        DataParser.parse()
        val szGraph = MetroGraph()
        szGraph.buildGraphs(cache.metroData!!, cache.keyCity)
        // 民乐 ↔ 梅林关：分段计价虚拟换乘
        val szA = GraphKeyUtils.makeNode("SZ4|牛湖|福田口岸", "上梅林")
        val szB = GraphKeyUtils.makeNode("SZ4|牛湖|福田口岸", "民乐")
        val szC = GraphKeyUtils.makeNode("SZ6|松岗|科学馆", "梅林关")
        val szD = GraphKeyUtils.makeNode("SZ6|松岗|科学馆", "深圳北站")
        assertTrue(StationUtils.isSplitFareTransferEdge(szB, szC))
        assertEquals("分段计价虚拟换乘切断票价", 2,
            FareCalculator.calculateFareDetails(
                listOf(szA, szB, szC, szD), szGraph, false
            ).size)

        // 福田口岸 4/10 号线：分段计价同名站出站换乘
        val outA = GraphKeyUtils.makeNode("SZ4|牛湖|福田口岸", "福民")
        val outB = GraphKeyUtils.makeNode("SZ4|牛湖|福田口岸", "福田口岸")
        val outC = GraphKeyUtils.makeNode("SZ10|福田口岸|双拥街", "福田口岸")
        val outD = GraphKeyUtils.makeNode("SZ10|福田口岸|双拥街", "福民")
        assertTrue(StationUtils.isSplitFareTransferEdge(outB, outC))
        assertEquals("分段计价出站换乘切断票价", 2,
            FareCalculator.calculateFareDetails(
                listOf(outA, outB, outC, outD), szGraph, false
            ).size)
    }
}
