package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 出站换乘规则：描述两座（同名或异名）车站间需要出闸再进站的换乘。
 *
 * <p>{@code fare_mode} 区分两种计价口径：
 * <ul>
 *     <li>{@code continuous}：30 分钟内一票连续计费， tariff 不切断；</li>
 *     <li>{@code split}：出站即结束行程，再进站按新行程重新计费。</li>
 * </ul>
 */
class OutStationTransfer {

    @field:SerializedName(value = "station_a", alternate = ["stationA"])
    @JvmField var stationA: String? = null

    @field:SerializedName(value = "station_b", alternate = ["stationB"])
    @JvmField var stationB: String? = null

    @field:SerializedName(value = "lines_a", alternate = ["linesA"])
    @JvmField var linesA: List<String>? = null

    @field:SerializedName(value = "lines_b", alternate = ["linesB"])
    @JvmField var linesB: List<String>? = null

    /** 出站 + 步行 + 二次安检进站总耗时（分钟） */
    @field:SerializedName(value = "time_minutes", alternate = ["timeMinutes"])
    @JvmField var timeMinutes: Int = 0

    /** "continuous" / "split" */
    @field:SerializedName(value = "fare_mode", alternate = ["fareMode"])
    @JvmField var fareMode: String? = null

    /** 连续计价的时限（分钟）；分段计价为 0 */
    @field:SerializedName(value = "limit_minutes", alternate = ["limitMinutes"])
    @JvmField var limitMinutes: Int = 0

    @JvmField var note: String? = null
}
