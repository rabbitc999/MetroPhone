package com.rabbitc.subway.data

import com.rabbitc.subway.data.json.SegmentType

/**
 * 线路方向信息，表示某条线路的一个行驶方向。
 * <p>
 * 包含该方向的起终点、沿途站点及未来规划标记。
 * </p>
 */
class LineDirection @JvmOverloads constructor(
    /** 线路ID */
    @JvmField var lineID: String?,
    /** 方向起点站名 */
    @JvmField var start: String?,
    /** 方向终点站名 */
    @JvmField var end: String?,
    /** 沿途站点列表（按顺序） */
    @JvmField var stations: List<String>?,
    /** 是否为规划线路 */
    @JvmField var isFuture: Boolean,
    /** 路段敷设类型叠加（高架/地面段声明），可为 null */
    @JvmField var segmentTypes: List<SegmentType>? = null,
) {
    /**
     * 绘图模式：空/默认走 Catmull-Rom 平滑曲线；`"polyline"` 走折线。
     * <p>
     * 折线给形状点稀疏、站间距几十公里的线路（城际、市郊铁路）用：Catmull-Rom
     * 的切向量取前后站连线的半向量，跨度一大曲线就被甩出去，画出离谱的绕行。
     * </p>
     */
    @JvmField var geometry: String? = null
}
