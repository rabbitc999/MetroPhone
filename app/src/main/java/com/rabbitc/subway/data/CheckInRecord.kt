package com.rabbitc.subway.data

import java.io.Serializable
import java.util.ArrayList

/**
 * 站点打卡记录 — 记录用户在地铁站打卡的城市、时间与位置信息。
 *
 * <p>序列化为 JSON 存储在内部存储，可通过 TCP 同步导出到 MetroEditor PC 端。</p>
 *
 * @see com.rabbitc.subway.utils.CheckInManager
 */
class CheckInRecord @JvmOverloads constructor(
    /** 站点名 */
    @JvmField var station: String? = null,
    /** 打卡时间戳（毫秒） */
    @JvmField var timestamp: Long = 0L,
    /** 打卡时的经度 */
    @JvmField var longitude: Double = 0.0,
    /** 打卡时的纬度 */
    @JvmField var latitude: Double = 0.0,
    /** 打卡时与站点的距离（米） */
    @JvmField var distance: Double = 0.0,
) : Serializable {
    /** 城市名称 */
    @JvmField var city: String? = ""
    /** 小作文（HTML 或 Markdown 文本） */
    @JvmField var essay: String? = null
    /** 备注（可选） */
    @JvmField var note: String? = null
    /** 打卡日期（yyyy-MM-dd，用户可选，默认打卡当天） */
    @JvmField var date: String? = null
    /** 打卡图片（Base64 JPEG，可选，来自相册或拍照，已压缩）；保留为第一张图片 */
    @JvmField var imageBase64: String? = null
    /** 打卡图片列表（支持多张） */
    @JvmField var images: MutableList<String> = ArrayList()

    /** 获取格式化的距离文本，如 "125米" 或 "1.2公里"；手动打卡（distance < 0）返回 "手动打卡" */
    val distanceText: String
        get() {
            if (distance < 0) return "手动打卡"
            if (distance < 1000) return String.format("%.0f米", distance)
            return String.format("%.1f公里", distance / 1000)
        }

    @JvmName("distanceTextMethod")
    fun getDistanceText(): String = distanceText

    /** 判断两条记录是否为同一条（城市 + 站点 + 时间戳相同）。用于双向同步合并时去重。 */
    fun sameAs(other: CheckInRecord?): Boolean {
        return other != null &&
            timestamp == other.timestamp &&
            city != null && city == other.city &&
            station != null && station == other.station
    }

    override fun toString(): String {
        return "CheckInRecord{" +
            "city='" + city + '\'' +
            ", station='" + station + '\'' +
            ", timestamp=" + timestamp +
            ", distance=" + distance +
            ", date='" + date + '\'' +
            ", hasImage=" + (!imageBase64.isNullOrEmpty()) +
            '}'
    }

    companion object {
        private const val serialVersionUID = 1L
    }
}
