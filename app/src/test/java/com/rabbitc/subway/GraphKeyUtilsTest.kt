package com.rabbitc.subway

import com.rabbitc.subway.utils.GraphKeyUtils
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 单元测试：GraphKeyUtilsTest。
 */
class GraphKeyUtilsTest {
    /**
     * reverse方向响应same线路是否not换乘。
     */
    @Test
    fun reverseDirectionOnSameLineIsNotTransfer() {
        assertEquals(0, GraphKeyUtils.countTransfers(listOf(
            "SZ6|松岗|科学馆|上屋",
            "SZ6|科学馆|松岗|上屋"
        )))
    }

    /**
     * changing线路是否换乘。
     */
    @Test
    fun changingLineIsTransfer() {
        assertEquals(1, GraphKeyUtils.countTransfers(listOf(
            "SZ6|松岗|科学馆|上屋",
            "SZ1|罗湖|机场东|科学馆"
        )))
    }

    /**
     * 同一线路不同支线/交路切换（广州14号线新和：支线↔主线）算一次换乘。
     */
    @Test
    fun branchSwitchOnSameLineIsTransfer() {
        assertEquals(1, GraphKeyUtils.countTransfers(listOf(
            "G14|东风|广州火车站|太平",
            "G14|东风|广州火车站|新和",
            "G14|新和|镇龙|新和",
            "G14|新和|镇龙|红卫"
        )))
    }

    /**
     * 同方向分段运营延续（共用终点）不算换乘。
     */
    @Test
    fun sameDirectionSegmentContinuationIsNotTransfer() {
        assertEquals(0, GraphKeyUtils.countTransfers(listOf(
            "G12|大学城南|二沙岛|大学城南",
            "G12|浔峰岗|二沙岛|大学城南"
        )))
    }
}
