package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 运营时间规则模型（v3：MetroLang JSON 根级 open_times 数组条目），
 * 定义线路在不同日期的首末班运营时段。
 */
class OpenTimeRule {

    /** 线路标识符，或 "GLOBAL" 表示全局默认（JSON: "id"） */
    @JvmField var id: String? = null
    @field:SerializedName("line_id") @JvmField var lineId: String? = null

    /** 运营开始时间，格式 "HH:mm"（JSON: "from"） */
    @JvmField var from: String? = null
    @field:SerializedName("start_time") @JvmField var startTime: String? = null

    /** 运营结束时间，格式 "HH:mm"（JSON: "to"） */
    @JvmField var to: String? = null
    @field:SerializedName("end_time") @JvmField var endTime: String? = null

    /** 适用日期修饰符原文，如 "WORKDAY"；为空表示不限（JSON: "days"） */
    @JvmField var days: String? = null
}
