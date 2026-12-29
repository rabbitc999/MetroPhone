package com.rabbitc.subway.data

/**
 * 线路详情页面的显示项，用于适配器渲染。
 * <p>
 * 支持两种类型：
 * <ul>
 *     <li>type = 0：标题行（显示线路分段名称）</li>
 *     <li>type = 1：站点行（显示站点名称、序号、换乘标签等）</li>
 * </ul>
 * </p>
 */
class DisplayItem {
    /** 类型：0 = 标题行，1 = 站点行 */
    @JvmField var type: Int = 0

    /** 标题行：标题文本 */
    @JvmField var headerTitle: String? = null

    /** 标题行：标题颜色 */
    @JvmField var headerColor: Int = 0

    /** 站点行：站点名称 */
    @JvmField var stationName: String? = null

    @JvmField var lineTag: String? = null

    /** 站点行：站点类型（如 "main"，保留用于行内样式区分） */
    @JvmField var stationType: String? = null

    /** 站点行：在该方向中的序号（从 1 开始） */
    @JvmField var index: Int = 0

    /** 站点行：可换乘的线路列表 */
    @JvmField var transfers: List<TransferLineInfo>? = null

    /** 构造站点行（type = 1） */
    constructor(stationName: String?, stationType: String?, index: Int, lineTag: String?) {
        this.type = 1
        this.stationName = stationName
        this.stationType = stationType
        this.index = index
        this.lineTag = lineTag
    }

    /** 构造标题行（type = 0） */
    constructor(headerTitle: String?, headerColor: Int) {
        this.type = 0
        this.headerTitle = headerTitle
        this.headerColor = headerColor
        this.stationName = null
        this.stationType = null
        this.index = -1
        this.lineTag = null
    }
}
