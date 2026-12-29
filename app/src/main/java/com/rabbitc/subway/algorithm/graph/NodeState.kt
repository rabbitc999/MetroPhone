package com.rabbitc.subway.algorithm.graph

/**
 * 用于 Dijkstra 优先队列的节点状态，包含节点标识和当前累计代价。
 */
class NodeState(
    /** 队列中待处理的图节点标识。 */
    @JvmField var node: String,
    /** 从起点到该节点的当前累计代价。 */
    @JvmField var totalCost: Double
)
