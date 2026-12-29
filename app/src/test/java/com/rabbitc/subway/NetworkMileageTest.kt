package com.rabbitc.subway

import com.google.gson.Gson
import com.rabbitc.subway.data.NetworkMileage
import com.rabbitc.subway.data.json.MetroData
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 单元测试：NetworkMileageTest。
 */
class NetworkMileageTest {
    /**
     * onlydeclaredsharedtrackcountsonce。
     */
    @Test
    fun onlyDeclaredSharedTrackCountsOnce() {
        val json = "{\"stations\":[],\"lines\":{" +
                "\"L1\":{\"direction\":[{\"id\":\"L1_0\",\"station\":[{\"name\":\"A\",\"next\":1.8},{\"name\":\"B\"}]}]}," +
                "\"L2\":{\"direction\":[{\"id\":\"L2_0\",\"via_directions\":[\"L1_0\"],\"station\":[" +
                "{\"name\":\"A\",\"next\":1.7},{\"name\":\"B\",\"next\":2},{\"name\":\"C\"}]}]}," +
                "\"L3\":{\"direction\":[{\"id\":\"L3_0\",\"station\":[{\"name\":\"A\",\"next\":1.9},{\"name\":\"B\"}]}]}," +
                "\"L4\":{\"direction\":[{\"id\":\"L4_0\",\"is_future\":true,\"station\":[{\"name\":\"C\",\"next\":3},{\"name\":\"D\"}]}]}" +
                "}}"
        val data = Gson().fromJson(json, MetroData::class.java)
        assertEquals(5.7, NetworkMileage.total(data, false), 0.001)
        assertEquals(8.7, NetworkMileage.total(data, true), 0.001)
    }
}
