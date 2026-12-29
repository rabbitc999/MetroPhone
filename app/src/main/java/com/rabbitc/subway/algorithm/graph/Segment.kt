package com.rabbitc.subway.algorithm.graph

/**
 * 表示路径中一个连续的方向段，包含方向键和该段内的站点列表（按顺序）。
 */
class Segment(
    /** 连续方向的唯一键（通常包含线路和方向端点）。 */
    @JvmField var dirKey: String,
    /** 该方向段覆盖的站点，按乘车顺序排列。 */
    @JvmField var stations: List<String>
)
