package com.rabbitc.subway.data

/**
 * 路径规划结果，包含换乘次数和路径节点列表。
 * <p>
 * 由 [com.rabbitc.subway.algorithm.MetroGraph] 返回。
 * </p>
 */
class PathResult(
    /**
     * 换乘次数，-1 表示路径不可达。
     * <p>
     * 注意：此换乘次数是路径中方向变化的次数，
     * 与 [com.rabbitc.subway.utils.GraphKeyUtils.countTransfers] 一致。
     * </p>
     */
    @JvmField var transfers: Int,
    /** 按搜索权重计算出的路径总代价。 */
    @JvmField var cost: Double,
    /** 路径节点列表，每个节点格式为 "dirKey|station" */
    @JvmField var path: List<String>?,
) {
    /** 普通线路累计票价，未计算时保持默认值。 */
    @JvmField var totalMoney: Double = 0.0

    /** 特殊线路或附加规则产生的票价。 */
    @JvmField var specialMoney: Double = 0.0
}
