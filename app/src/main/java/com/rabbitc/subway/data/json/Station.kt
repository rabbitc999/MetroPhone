package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 地铁站点数据模型（v3：MetroLang JSON 数组条目），表示一个地铁车站的完整信息。
 *
 * <p>站点自带 {@link #name} 身份字段，同名车站允许跨城市共存；
 * 无障碍设施（{@link #accessibility}）直接内联在站点条目上，
 * 不再依赖旧版根级 facilities 字典。</p>
 */
class Station {

    /** 站点名称（身份字段，数组不按站名建索引） */
    @JvmField var name: String = ""

    /** 站点经度（WGS-84 坐标系） */
    @JvmField var lon: Double = 0.0

    /** 站点纬度（WGS-84 坐标系） */
    @JvmField var lat: Double = 0.0

    /** 站点所属城市名称 */
    @JvmField var city: String? = null

    /** 多语言别名列表（MetroLang OTHER_NAME / OTHER_NAMES） */
    @JvmField var otherNames: List<String>? = null

    /** 该站点途经的线路方向摘要列表 */
    @JvmField var lines: List<StationLine>? = null

    /** 内联的无障碍设施信息；站点没有任何设施时该字段不存在 */
    @JvmField var accessibility: StationFacilities? = null

    /**
     * 各线路在本站的**实际站台坐标**（JSON: "platform_coords"）。
     * 形如 {@code {"B13": [lon, lat]}}；多线共站时每条线走自己的位置，
     * 缺省则回落到站点主坐标。
     *
     * <p>不放 `lines[]` 里是有意的：MetroGraph 一旦看到 lines 条目就不再走
     * 按方向站点表补全的兜底，而一条 StationLine 只能带一组 start/end，
     * 会丢掉反向方向。</p>
     */
    @field:SerializedName("platform_coords") @JvmField var platformCoords: Map<String, DoubleArray>? = null

    /** 站点相关链接（如百科词条），v2 原生为数组 */
    @JvmField var link: List<String>? = null
}
