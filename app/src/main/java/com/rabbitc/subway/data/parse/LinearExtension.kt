package com.rabbitc.subway.data.parse

/**
 * 线性延伸票价规则，由 `DataParser` 从原始 JSON 解析得到，表示超出分段计价范围后的线性计价方式。
 * 存储于 `DataCache` 中供运行时票价计算使用。
 */
class LinearExtension {
    /** 线性计价起始里程阈值（公里），超过此里程后按线性规则计价 */
    @JvmField var threshold: Double = 0.0
    /** 线性计价基础票价（元） */
    @JvmField var baseFare: Double = 0.0
    /** 每公里加价费率（元/公里） */
    @JvmField var ratePerKm: Double = 0.0
}
