package com.rabbitc.subway

import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataParser
import com.rabbitc.subway.data.SearchWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Scanner

/**
 * DataParser 对 MetroLang JSON（v3 架构）的解析回归测试。
 *
 * <p>测试数据取自 metro-lang 仓库对 {@code samples/shenzhen.m} 的编译产物
 * （深圳地铁：16 条线路、354 座车站、103 条换乘规则、14 段阶梯票价）。
 * 覆盖：站点数组解析、站名索引、根级换乘数组归一化、票价阶梯、
 * 运营参数默认值以及 MetroGraph 的建图与寻路。</p>
 */
class DataParserTest {
    companion object {
        private lateinit var cache: DataCache

        /**
         * 设置upclass。
         */
        @BeforeClass
        @JvmStatic
        @Throws(Exception::class)
        fun setUpClass() {
            val json = readResource("/shenzhen.json")
            cache = DataCache.getInstance()
            cache.clear()
            cache.jsonData = json
            DataParser.parse()
        }

        /**
         * 读取resource。
         *
         * @param name 名称
         * @return 结果字符串
         */
        private fun readResource(name: String): String {
            val stream: InputStream? = DataParserTest::class.java.getResourceAsStream(name)
            assertNotNull("测试资源缺失: $name", stream)
            Scanner(stream, StandardCharsets.UTF_8).useDelimiter("\\A").use { scanner ->
                return if (scanner.hasNext()) scanner.next() else ""
            }
        }
    }

    /**
     * parse_marks缓存有效。
     */
    @Test
    fun parse_marksCacheValid() {
        assertTrue("解析成功后缓存应标记为有效", cache.isCacheValid)
    }

    /**
     * parse_reads元信息与params。
     */
    @Test
    fun parse_readsMetaAndParams() {
        assertEquals("深圳", cache.keyCity)
        assertEquals("站内换乘时间应来自 operation_params.inner_transfer_time", 300.0, cache.avgTransferTime, 0.01)
        assertEquals("停站时间应来自 operation_params.dwell_time", 45.0, cache.avgStopTime, 0.01)
        assertEquals("出站换乘时间应来自 operation_params.out_station_transfer_time", 600.0, cache.outStationTransferTime, 0.01)
        assertEquals("进站时间应来自 operation_params.entry_time", 120.0, cache.avgEntryTime, 0.01)
    }

    /**
     * parse_stations数组。
     */
    @Test
    fun parse_stationsArray() {
        val coords = cache.stationCoords
        assertNotNull(coords)
        assertEquals("深圳样例应有 354 座车站", 354, coords!!.size)
        assertNotNull("站名索引应建立", cache.stationIndex)
        assertEquals("站名索引条目数应与坐标数一致", 354, cache.stationIndex!!.size)
        assertNotNull("福田口岸应有坐标", coords["福田口岸"])
        assertNotNull("站点线路状态表应填充", cache.stationLineStatusMap!!["福田口岸"])
    }

    /**
     * parse_lines。
     */
    @Test
    fun parse_lines() {
        val names = cache.lineNameMap
        assertNotNull(names)
        assertEquals("深圳样例应有 16 条线路", 16, names!!.size)
        assertTrue("应包含 4 号线", names.containsKey("SZ4"))
        assertEquals("编组应从数组拼接", "6A", cache.lineFormationMap!!["SZ4"])
        assertTrue("线路颜色应以 # 开头", cache.lineColorMap!!["SZ4"]!!.startsWith("#"))
    }

    /**
     * parse_transfers数组。
     */
    @Test
    fun parse_transfersArray() {
        val status = cache.transferStatusMap
        assertNotNull(status)
        val total = status!!.values.sumOf { it.size }
        // 深圳样例 103 条换乘规则，同站同线路对重复声明合并后为 100 条
        assertEquals("换乘状态条数（站+线路对）", 100, total)

        // 出站换乘类型应归一化为 out_station：车公庙 1/7/9/11 号线间存在 OUT 类换乘
        val hasOutStation = status.values
            .flatMap { it.values }
            .any { "out_station" == it }
        assertTrue("OUT/OUT_STATION 类型应归一化为 out_station", hasOutStation)

        // 特殊换乘时间：正反双向都应写入
        val special = cache.specialTransferTimeMap
        assertNotNull(special)
        assertTrue("换乘时间应写入特殊时间表", special!!.size >= 103)
    }

    /**
     * parse_fare。
     */
    @Test
    fun parse_fare() {
        assertNotNull(cache.fareSegments)
        assertEquals("深圳样例应有 14 段阶梯票价", 14, cache.fareSegments!!.size)
        assertNotNull("线性延伸规则应解析", cache.linearExtension)
        assertEquals(96.0, cache.linearExtension!!.threshold, 0.01)
    }

    /**
     * 地铁graph_builds与finds路径。
     */
    @Test
    fun metroGraph_buildsAndFindsPath() {
        val graph = MetroGraph()
        val stations = graph.buildGraphs(cache.metroData!!, cache.keyCity)
        assertTrue("建图后站点集合不应为空", stations.size > 300)

        // 福田口岸（4号线南端）→ 深圳北站（5/6号线），跨线换乘场景
        val weight = SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        val result = graph.findTransferPath("福田口岸", "深圳北站", weight)
        assertNotNull(result)
        assertTrue(
            "福田口岸 → 深圳北 应存在可达路径，实际 transfers=" + (if (result == null) "null" else result.transfers),
            result != null && result.transfers != -1
        )
    }
}
