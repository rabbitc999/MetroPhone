package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 限速规则模型，定义线路中特定区段的速度限制。
 * 用于模拟列车运行时的实际限速情况。
 */
class SpeedLimit {

    /** 运行方向键（JSON: "direction_key"） */
    @field:SerializedName("direction_key") @JvmField var directionKey: String? = null

    /** 限速区段起始站点（JSON: "from_station"） */
    @field:SerializedName("from_station") @JvmField var fromStation: String? = null

    /** 限速区段终止站点（JSON: "to_station"） */
    @field:SerializedName("to_station") @JvmField var toStation: String? = null

    /** 该区段的限速值（公里/小时）（JSON: "speed_kmh"） */
    @field:SerializedName("speed_kmh") @JvmField var speedKmh: Int = 0
}
