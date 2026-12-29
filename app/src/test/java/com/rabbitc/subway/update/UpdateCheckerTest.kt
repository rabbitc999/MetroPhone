package com.rabbitc.subway.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本比较是这段逻辑里唯一会「悄悄判错」的地方：
 * 判新了会天天弹窗，判旧了等于没有更新通道。所以单独钉几条。
 */
class UpdateCheckerTest {

    /**
     * 标签。
     */
    @Test
    fun `tag 带 v 前缀也能比`() {
        assertTrue(UpdateChecker.isNewer("v1.2.0", "1.0.0"))
        assertTrue(UpdateChecker.isNewer("v1.0.0", "0.9.9"))
    }

    /**
     * 本机版本带。
     */
    @Test
    fun `本机版本带 flavor 后缀时按数字段比较`() {
        // versionName 实际是 1.0.0-full
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.0.0-full"))
        assertTrue(UpdateChecker.isNewer("v1.0.1", "1.0.0-lite"))
    }

    /**
     * 按数字比而不是按字符串比。
     */
    @Test
    fun `按数字比而不是按字符串比`() {
        assertTrue(UpdateChecker.isNewer("v1.10.0", "1.9.0"))
        assertTrue(UpdateChecker.isNewer("v1.2.0", "1.10.0").not())
    }

    /**
     * 位数不同时缺失位按。
     */
    @Test
    fun `位数不同时缺失位按 0 算`() {
        assertFalse(UpdateChecker.isNewer("v1.0", "1.0.1"))
        assertTrue(UpdateChecker.isNewer("v1.0.1", "1.0"))
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.0"))
    }

    /**
     * 三段主版本按数字逐段比较，同号不误报，升段才提醒。
     */
    @Test
    fun `三段主版本按数字逐段比较`() {
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.0.0-full"))
        assertTrue(UpdateChecker.isNewer("v1.0.1", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("v1.0.1", "1.0.1-full"))
        assertTrue(UpdateChecker.isNewer("v1.0.2", "1.0.1-full"))
        assertTrue(UpdateChecker.isNewer("v1.0.2", "v1.0.1"))
        assertTrue(UpdateChecker.isNewer("v1.0.10", "v1.0.9"))
    }

    /**
     * 界面版本显示三段产品版本，空值时兜底当前主版本。
     */
    @Test
    fun `界面版本显示三段产品版本`() {
        assertEquals("1.0.0", UpdateChecker.displayVersion("1.0.0"))
        assertEquals("1.0.0", UpdateChecker.displayVersion("1.0.0-full"))
        assertEquals("1.2.3", UpdateChecker.displayVersion("v1.2.3"))
        assertEquals("1.0.0", UpdateChecker.displayVersion(null))
        assertEquals("1.1.0", UpdateChecker.displayVersion("1.1.0-full"))
    }

    /**
     * 远端解析不出数字时不误报。
     */
    @Test
    fun `远端解析不出数字时不误报`() {
        assertFalse(UpdateChecker.isNewer(null, "1.0.0"))
        assertFalse(UpdateChecker.isNewer("", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("nightly", "1.0.0"))
    }

    // ==================== 进程级去重与跳过版本 ====================

    /**
     * 每个应用进程只查一次：底部导航切根页会重建 MainActivity，
     * 不能因为开关还开着就重新请求；进程被系统杀掉后标记复位才会再查。
     */
    @Test
    fun `每个应用进程只检查一次`() {
        assertFalse(UpdateChecker.shouldCheckOnProcessStart(alreadyCheckedInProcess = false, enabled = false))
        assertTrue(UpdateChecker.shouldCheckOnProcessStart(alreadyCheckedInProcess = false, enabled = true))
        assertFalse(UpdateChecker.shouldCheckOnProcessStart(alreadyCheckedInProcess = true, enabled = true))
        assertFalse(UpdateChecker.shouldCheckOnProcessStart(alreadyCheckedInProcess = true, enabled = false))
    }

    /**
     * 弹窗只取决于开关与跳过此版本：跳过仅屏蔽同一版本，
     * 发布更高版本仍提醒；关闭不落偏好，下次进程启动照常提醒。
     */
    @Test
    fun `弹窗只取决于开关与跳过版本`() {
        assertFalse(UpdateChecker.shouldPromptOnLaunch(false, null, "v1.9.5"))
        assertTrue(UpdateChecker.shouldPromptOnLaunch(true, null, "v1.9.5"))
        assertTrue(UpdateChecker.shouldPromptOnLaunch(true, "v1.9.4", "v1.9.5"))
        assertFalse(UpdateChecker.shouldPromptOnLaunch(true, "v1.9.5", "v1.9.5"))
        assertTrue(UpdateChecker.shouldPromptOnLaunch(true, "v1.9.5", "v1.9.6"))
    }

    /**
     * 跳过版本比对忽略 tag 首尾空白，避免同一版本因写法不同重复弹窗。
     */
    @Test
    fun `跳过版本比对忽略首尾空白`() {
        assertFalse(UpdateChecker.shouldPromptOnLaunch(true, " v1.9.5 ", "v1.9.5"))
        assertFalse(UpdateChecker.shouldPromptOnLaunch(true, "v1.9.5", " v1.9.5\n"))
        assertTrue(UpdateChecker.shouldPromptOnLaunch(true, " v1.9.5 ", "v1.9.6"))
    }
}
