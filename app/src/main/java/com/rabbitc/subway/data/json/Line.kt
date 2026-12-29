package com.rabbitc.subway.data.json

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName

/**
 * 地铁线路数据模型，是线路的全量属性定义。
 * 包含线路基本属性（名称、颜色、编组）、速度参数（最高速度、牵引功率、制动加速度）、
 * 线路开通年份、所属城市以及各运行方向的详细信息。
 */
class Line {

    /** 线路标识颜色（十六进制色值） */
    @JvmField var color: String? = null

    /** 列车编组形式（v2 为数组，如 ["6A"]） */
    @JvmField var formation: List<String>? = null

    /** 线路开通年份（JSON: "open_year"） */
    @field:SerializedName("open_year") @JvmField var openYear: Int = 0

    /** 线路所属城市 */
    @JvmField var city: String? = null

    /** 线路最高运行速度（公里/小时） */
    @JvmField var maxspeed: Int = 0

    /** 线路相关链接（如官网介绍页面），v2 原生为数组 */
    @JvmField var link: List<String>? = null

    /** 线路名称 */
    @JvmField var name: String? = null

    /** 线路英文名称（JSON: "english_name"） */
    @field:SerializedName("english_name") @JvmField var englishName: String? = null

    /** 列车牵引功率（千瓦）（JSON: "power_kw"） */
    @field:SerializedName("power_kw") @JvmField var powerKw: Double = 0.0

    /** 列车制动加速度（m/s²），用于运行模拟计算 */
    @JvmField var brake: Double = 0.0

    /** 该线路是否已停用 */
    @JvmField var disabled: Boolean = false

    /** 是否为特殊线路（如机场线、磁浮线等有独立计费规则的线路） */
    @JvmField var special: Boolean = false

    /**
     * 所属计价系统 id（JSON: "fare_system"）。
     * 缺省为 "metro"（走根级 price.segments 阶梯）；城际 / 市域 / 有轨电车
     * 各自一套，跨系统不会合并计价。
     */
    @field:SerializedName("fare_system") @JvmField var fareSystem: String? = null

    /**
     * 绘图模式 / 线级轨道图（JSON: "geometry"）。
     *
     * <p>两种写法都合法，由 {@link LineGeometryAdapter} 兼容：
     * <ul>
     *   <li>字符串 "polyline"：折线模式（城际/市郊站距大时用）；</li>
     *   <li>对象：{@code {tracks, spans}} 实测轨道几何（见 §13）。</li>
     * </ul>
     * 空/缺省 = Catmull-Rom 平滑曲线（按站坐标插值）。
     */
    @field:JsonAdapter(LineGeometryAdapter::class)
    @JvmField var geometry: LineGeometry? = null

    /** 线路运行方向列表，每个方向包含该方向的站点序列和属性 */
    @JvmField var direction: List<Direction>? = null
}
