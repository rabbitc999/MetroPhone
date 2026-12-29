package com.rabbitc.subway.data.json

import com.google.gson.annotations.SerializedName

/**
 * 票价体系数据模型，是地铁票价规则的全量配置。
 * 定义货币类型、计价方式、默认票价、分段票价、延伸计价、换乘优惠、
 * 票价上限及特殊线路票价规则等完整的票价体系。
 */
class Price {

    /** 货币单位代码（如 "CNY"） */
    @JvmField var currency: String? = null

    /** 计价方式类型（JSON: "pricingType"） */
    @field:SerializedName("pricingType") @JvmField var pricingType: String? = null

    /** 默认票价金额（JSON: "default_fare"） */
    @field:SerializedName("default_fare") @JvmField var defaultFare: Double = 0.0

    /** 按里程分段的票价列表 */
    @JvmField var segments: List<FareSegment>? = null

    /** 线性延伸计价规则 */
    @JvmField var linearExtension: LinearExtension? = null

    /** 换乘优惠政策（JSON: "transferDiscount"） */
    @field:SerializedName("transferDiscount") @JvmField var transferDiscount: TransferDiscount? = null

    /** 票价上限（元），超过该金额不再累加（JSON: "fare_cap"） */
    @field:SerializedName("fare_cap") @JvmField var fareCap: Double = 0.0

    /** 特殊线路票价规则列表，用于机场线等有独立计价规则的线路（JSON: "specialLines"） */
    @field:SerializedName("specialLines") @JvmField var specialLines: List<SpecialLineRule>? = null

    /** 计价系统列表；线路用 {@code lines[].fare_system} 引用（JSON: "systems"） */
    @JvmField var systems: List<FareSystem>? = null

    /**
     * 是否允许跨系统合并计价（JSON: "mergeAcrossSystems"）。
     * 默认 false —— 不同体系各自收起步价，互不污染。
     */
    @field:SerializedName("mergeAcrossSystems") @JvmField var mergeAcrossSystems: Boolean? = null

}
