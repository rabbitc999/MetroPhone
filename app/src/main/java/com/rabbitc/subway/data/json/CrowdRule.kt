package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 拥挤度规则模型（v3：MetroLang JSON 根级 crowd_rules 数组条目）。
 *
 * <p>结构与 MetroLang 编译器输出对齐：按方向聚合（id 为方向 ID，如 "SZ1_0"），
 * 每条规则内嵌多个时段（periods），每个时段带起止时间、拥挤系数与适用星期
 * （英文小写缩写）。运行时由 {@code DataParser} 结合方向 ID → 方向键映射
 * 展平为逐时段的扁平规则。</p>
 */
class CrowdRule {

    /** 方向 ID（JSON: "id"），如 "SZ1_0" */
    @JvmField var id: String? = null

    /** 拥挤时段列表 */
    @JvmField var periods: List<CrowdPeriod>? = null
    @field:SerializedName("direction_key") @JvmField var directionKey: String? = null
    @field:SerializedName("start_time") @JvmField var startTime: String? = null
    @field:SerializedName("end_time") @JvmField var endTime: String? = null
    @JvmField var factor: Double = 0.0
    @JvmField var days: List<String>? = null

    /** 单个拥挤时段。 */
    class CrowdPeriod {
        /** 时段开始，格式 "HH:mm"（JSON: "from"） */
        @JvmField var from: String? = null
        /** 时段结束，格式 "HH:mm"（JSON: "to"） */
        @JvmField var to: String? = null
        /** 拥挤系数，数值越大表示越拥挤（JSON: "factor"） */
        @JvmField var factor: Double = 0.0
        /** 适用星期列表，英文小写缩写如 ["mon","tue"]（JSON: "days"） */
        @JvmField var days: List<String>? = null
    }
}
