package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 行车间隔规则模型（v3：MetroLang JSON 根级 headway_rules 数组条目）。
 *
 * <p>结构与 MetroLang 编译器输出对齐：按线路聚合，每条规则内嵌多个时段
 * （periods），每个时段带起止时间、发车间隔（秒）与适用星期（英文小写缩写）。
 * 运行时由 {@code DataParser} 展平为逐时段的扁平规则。</p>
 */
class HeadwayRule {

    /** 线路 ID（JSON: "id"），如 "SZ1" */
    @JvmField var id: String? = null

    /** 发车间隔时段列表 */
    @JvmField var periods: List<HeadwayPeriod>? = null
    @field:SerializedName("line_id") @JvmField var lineId: String? = null
    @field:SerializedName("start_time") @JvmField var startTime: String? = null
    @field:SerializedName("end_time") @JvmField var endTime: String? = null
    @field:SerializedName("interval_seconds") @JvmField var intervalSeconds: Int = 0
    @JvmField var days: List<String>? = null

    /** 单个发车间隔时段。 */
    class HeadwayPeriod {
        /** 时段开始，格式 "HH:mm"（JSON: "from"） */
        @JvmField var from: String? = null
        /** 时段结束，格式 "HH:mm"（JSON: "to"） */
        @JvmField var to: String? = null
        /** 发车间隔（秒）（JSON: "seconds"） */
        @JvmField var seconds: Int = 0
        /** 适用星期列表，英文小写缩写如 ["mon","tue"]（JSON: "days"） */
        @JvmField var days: List<String>? = null
    }
}
