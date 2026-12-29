package com.rabbitc.subway.data

/**
 * 换乘线路信息，用于显示某站点可换乘的其他线路。
 * <p>
 * 包含线路ID、显示名称、颜色及换乘状态。
 * </p>
 */
class TransferLineInfo(
    /** 线路ID（如 "line_1"） */
    @JvmField var lineId: String?,
    /** 线路显示名称（如 "1号线" 或 "机场线"） */
    @JvmField var displayName: String?,
    /** 线路颜色（ARGB 值） */
    @JvmField var color: Int,
    /**
     * 换乘状态，取值：
     * <ul>
     *     <li>"operating" - 正常换乘</li>
     *     <li>"pending" - 暂缓开通</li>
     *     <li>"under_construction" - 建设中</li>
     *     <li>"planned" - 规划中</li>
     *     <li>"out_station" - 出站换乘</li>
     * </ul>
     */
    @JvmField var status: String?,
)
