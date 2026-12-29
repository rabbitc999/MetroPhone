package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 计价系统（票价体系）模型。
 *
 * <p>一条线网里可能同时存在多套互不相通的票价体系：城市轨道按里程阶梯、
 * 珠三角城际按起步价 + 每公里单价、北京市郊铁路又是另一套低价表。
 * 每个系统各自定义计价参数，并用 {@code combine} 决定同系统内的连续乘车
 * 是否合并计费；跨系统<b>一律分开</b>结算（各自收一次起步价），
 * 除非在 price 上显式打开 {@code mergeAcrossSystems}。</p>
 *
 * <p>数据示例：</p>
 * <pre>
 * "systems": [
 *   {"id": "intercity", "name": "城际铁路", "mode": "perKm",
 *    "baseFare": 5, "ratePerKm": 0.55, "minFare": 3, "roundTo": 1},
 *   {"id": "tram", "name": "有轨电车", "mode": "flat", "baseFare": 2, "combine": false}
 * ]
 * </pre>
 */
class FareSystem {

    /** 系统 id，线路通过 {@code lines[].fare_system} 引用（JSON: "id"） */
    @JvmField var id: String? = null

    /** 展示名（JSON: "name"） */
    @JvmField var name: String? = null

    /** 计价方式：ladder（里程阶梯）/ perKm（起步价 + 单价）/ flat（单一票价）（JSON: "mode"） */
    @JvmField var mode: String? = null

    /** 起步价或单一票价（JSON: "baseFare"） */
    @field:SerializedName("baseFare") @JvmField var baseFare: Double? = null

    /** 每公里单价（JSON: "ratePerKm"） */
    @field:SerializedName("ratePerKm") @JvmField var ratePerKm: Double? = null

    /** 最低票价（JSON: "minFare"） */
    @field:SerializedName("minFare") @JvmField var minFare: Double? = null

    /** 结果保留小数位，0 表示取整（JSON: "roundTo"） */
    @field:SerializedName("roundTo") @JvmField var roundTo: Int? = null

    /** 同系统内连续乘车是否合并计价，默认 true（JSON: "combine"） */
    @JvmField var combine: Boolean? = null

    /** mode=ladder 时的阶梯区间，缺省回落到根级 price.segments */
    @JvmField var segments: List<FareSegment>? = null

    /** mode=ladder 时的线性延伸，缺省回落到根级 price.linearExtension */
    @field:SerializedName("linearExtension") @JvmField var linearExtension: LinearExtension? = null

    /** 默认票价（mode 未给出或数据缺失时兜底）（JSON: "defaultFare"） */
    @field:SerializedName("defaultFare") @JvmField var defaultFare: Double? = null

    /** 人工撰写的规则说明，直接展示给用户（JSON: "note"） */
    @JvmField var note: String? = null
}
