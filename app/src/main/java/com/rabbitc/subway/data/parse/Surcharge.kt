package com.rabbitc.subway.data.parse

/**
 * 区间附加费，由 `DataParser` 从原始 JSON 解析得到，表示两个节点之间的额外费用。
 * 存储于 `DataCache` 中供运行时票价计算使用。
 */
class Surcharge {
    /** 起始节点标识 */
    @JvmField var node_a: String? = null
    /** 结束节点标识 */
    @JvmField var node_b: String? = null
    /** 附加费金额（元） */
    @JvmField var price: Double = 0.0
}
