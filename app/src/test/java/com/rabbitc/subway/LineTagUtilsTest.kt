package com.rabbitc.subway

import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.DirectionStation
import com.rabbitc.subway.utils.LineTagUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单元测试：分段运营与支线按连通分量分层判定。
 */
class LineTagUtilsTest {

    /** 构造一条按顺序经过给定站点的方向。 */
    private fun dir(vararg names: String): Direction {
        val direction = Direction()
        direction.start = names.firstOrNull()
        direction.end = names.lastOrNull()
        direction.station = names.map { name ->
            val station = DirectionStation()
            station.name = name
            station
        }
        return direction
    }

    /**
     * 互不连通的长短两段属于分段运营，不算支线。
     */
    @Test
    fun segmentedSectionsAreNotBranches() {
        val visible = listOf(
            dir("小街", "A", "西站"),
            dir("西站", "A", "小街"),
            dir("东南角", "B", "新兴村"),
            dir("新兴村", "B", "东南角")
        )
        assertTrue(LineTagUtils.isSegmented(visible))
        assertFalse(LineTagUtils.hasShortTurn(visible))
        assertTrue(LineTagUtils.shortTurnStationSets(visible).isEmpty())
    }

    /**
     * 共线分岔的短交路算一条支线，正反方向去重。
     */
    @Test
    fun sharedTrunkBranchIsDetectedOnce() {
        val visible = listOf(
            dir("星桥", "东岳", "西溪湿地南", "洪园", "联胜路", "吴山前村"),
            dir("吴山前村", "联胜路", "洪园", "西溪湿地南", "东岳", "星桥"),
            dir("星桥", "东岳", "西溪湿地南", "留下", "石马"),
            dir("石马", "留下", "西溪湿地南", "东岳", "星桥")
        )
        assertFalse(LineTagUtils.isSegmented(visible))
        assertTrue(LineTagUtils.hasShortTurn(visible))
        assertEquals(1, LineTagUtils.shortTurnStationSets(visible).size)
    }

    /**
     * 只在分岔站衔接的短交路也算支线。
     */
    @Test
    fun singleStationJoinBranchIsDetected() {
        val visible = listOf(
            dir("东风", "新和", "太平", "广州火车站"),
            dir("广州火车站", "太平", "新和", "东风"),
            dir("新和", "红卫", "镇龙"),
            dir("镇龙", "红卫", "新和")
        )
        assertFalse(LineTagUtils.isSegmented(visible))
        assertTrue(LineTagUtils.hasShortTurn(visible))
        assertEquals(1, LineTagUtils.shortTurnStationSets(visible).size)
    }

    /**
     * 只有等长往返主线时不挂支线标签。
     */
    @Test
    fun equalLengthRoundTripsHaveNoBranch() {
        val visible = listOf(dir("A", "B", "C"), dir("C", "B", "A"))
        assertFalse(LineTagUtils.isSegmented(visible))
        assertFalse(LineTagUtils.hasShortTurn(visible))
        assertTrue(LineTagUtils.shortTurnStationSets(visible).isEmpty())
    }

    /**
     * 分段运营与支线是两个正交维度，可以并存。
     */
    @Test
    fun segmentedAndBranchCanCoexist() {
        val visible = listOf(
            dir("A", "B", "C", "D"),
            dir("D", "C", "B", "A"),
            dir("A", "B", "E"),
            dir("E", "B", "A"),
            dir("F", "G")
        )
        assertTrue(LineTagUtils.isSegmented(visible))
        assertTrue(LineTagUtils.hasShortTurn(visible))
        assertEquals(1, LineTagUtils.shortTurnStationSets(visible).size)
    }
}
