package com.rabbitc.subway.data

/**
 * 线路图例项，用于在地图或线路列表中显示线路信息。
 * <p>
 * 包含线路ID、显示名称、颜色、标签和长度。
 * </p>
 */
class LineLegendItem(
    /** 线路ID（如 "line_1"） */
    @JvmField var lineId: String?,
    /** 线路显示名称（如 "1号线"） */
    @JvmField var lineName: String?,
    /** 线路颜色列表（支持渐变色线路） */
    @JvmField var colors: List<Int>?,
    /** 线路标签列表（如 "环线"、"有快车"） */
    @JvmField var tags: List<String>?,
    /** 线路长度字符串（如 "32.5 km"） */
    @JvmField var lengthStr: String?,
)
