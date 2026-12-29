package com.rabbitc.subway

import com.google.gson.Gson
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataParser
import com.rabbitc.subway.data.json.MetroData
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** 内置地图必须全部能被原生 v2 DTO 直接解析，不再依赖任何 v1 转换层。 */
class BuiltInMapsV2Test {
    private val cache = DataCache.getInstance()

    /**
     * 清空内存与磁盘缓存。
     */
    @After
    fun clearCache() {
        cache.clear()
    }

    /**
     * everybuilt在地图parses作为v2。
     */
    @Test
    @Throws(Exception::class)
    fun everyBuiltInMapParsesAsV2() {
        val dir = File("../map/json")
        val files = dir.listFiles { _, name -> name.endsWith(".json") }
        assertNotNull(files)
        assertFalse(files!!.isEmpty())

        val gson = Gson()
        for (file in files) {
            val json = String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
            val data = gson.fromJson(json, MetroData::class.java)
            assertNotNull("${file.name} 缺少 stations 数组", data.stations)
            assertFalse("${file.name} 站点为空", data.stations!!.isEmpty())
            assertFalse("${file.name} 线路为空", data.lines!!.isEmpty())

            cache.clear()
            cache.jsonData = json
            DataParser.parse()
            assertNotNull("${file.name} 无法建立运行时索引", cache.metroData)
            cache.clear()
        }
    }
}
