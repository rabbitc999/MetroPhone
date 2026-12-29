package com.rabbitc.subway.data

/**
 * 批量查询结果的数据封装，用于在列表视图中展示每个站点的综合指标。
 * <p>
 * 包含从起点到该站点的距离、换乘次数、综合价值、票价、时间等信息。
 * </p>
 */
class StationValue(
    /** 站点名称 */
    @JvmField var station: String?,
    /** 从起点到该站点的距离（km） */
    @JvmField var distance: Double,
    /** 从起点到该站点的换乘次数 */
    @JvmField var transfers: Int,
    /** 综合价值评分（数值越小越优） */
    @JvmField var value: Double,
    /** 乘车路线描述（如 "乘坐1号线 → 换乘2号线"） */
    @JvmField var routeDesc: String?,
    /** 总票价（元） */
    @JvmField var fare: Double,
    /** 特殊线路附加费（元） */
    @JvmField var specialFare: Double,
    /** 总时间（分钟） */
    @JvmField var time: Double,
    /** 经过的站点总数（含起点和终点） */
    @JvmField var stationCount: Int,
)
