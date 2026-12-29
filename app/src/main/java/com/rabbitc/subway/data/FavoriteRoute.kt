package com.rabbitc.subway.data

/**
 * 用户收藏的路线，包含城市、起点、终点和自定义标签。
 * <p>
 * 通过 [com.rabbitc.subway.utils.FavoriteRouteManager] 进行持久化存储。
 * </p>
 */
class FavoriteRoute(
    /** 城市名称（用于区分不同城市的地图） */
    @JvmField var keyCity: String?,
    /** 起点站名称 */
    @JvmField var start: String?,
    /** 终点站名称 */
    @JvmField var end: String?,
    /** 用户自定义标签（如 "去公司"、"回家"），可为空 */
    @JvmField var label: String?,
)
