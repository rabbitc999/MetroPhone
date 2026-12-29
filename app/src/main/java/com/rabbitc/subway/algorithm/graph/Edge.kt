package com.rabbitc.subway.algorithm.graph

/**
 * 图中的边，表示两个节点之间的连接。
 * <p>
 * weight 字段用于区分边类型：
 * - 0：表示同一线路内的相邻站点边
 * - 1：表示换乘边（不同线路之间的连接）
 * </p>
 */
class Edge(
    /** 目标节点（格式：lineId|dirKey|station）。 */
    @JvmField var node: String,
    /** 边类型代价：0 表示同线相邻站，1 表示换乘连接。 */
    @JvmField var weight: Int
)
