package com.rabbitc.subway.algorithm

import androidx.annotation.NonNull
import com.rabbitc.subway.algorithm.graph.Edge
import com.rabbitc.subway.algorithm.graph.NodeState
import com.rabbitc.subway.algorithm.graph.Segment
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.PathResult
import com.rabbitc.subway.data.RouteSegment
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.DirectionStation
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.data.json.Station
import com.rabbitc.subway.data.parse.VirtualTransfer
import com.rabbitc.subway.utils.AntiAddictionMode
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.PrefixFilter
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.VirtualTransferMode
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.Collections
import java.util.Deque
import java.util.HashMap
import java.util.HashSet
import java.util.PriorityQueue
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadLocalRandom

/**
 * 地铁线路图的核心数据结构与路径规划算法。
 * <p>
 * 支持距离、换乘、时间、站数等权重，自动处理方向显示。
 * </p>
 */
class MetroGraph {
    private val measuredRunTimes: MutableMap<List<String>, Double> = HashMap()

    // ==================== 图结构 ====================
    private val transferGraph: MutableMap<String, MutableList<Edge>> = HashMap()
    private val stationLines: MutableMap<String, MutableSet<String>> = HashMap()
    private val lineAdjDist: MutableMap<String, MutableMap<String, MutableMap<String, Double>>> = HashMap()

    // ==================== 辅助映射 ====================
    private val dirStations: MutableMap<String, MutableList<String>> = HashMap()
    /** 虚拟换乘（出站步行）表：站名A|站名B（字典序）→ 步行秒数。 */
    private val virtualWalkSeconds: MutableMap<String, Int> = HashMap()
    private val lineNameMap: MutableMap<String, String> = HashMap()
    private val lineCityMap: MutableMap<String, String> = HashMap()
    private val hasLoopMap: MutableMap<String, Boolean> = HashMap()
    private val dirDisplayNameMap: MutableMap<String, String?> = HashMap()
    private var keyCity: String? = null

    // ==================== 构建图（公共入口） ====================
    /**
     * 从 Gson POJO 数据构建地铁图。
     *
     * @param metroData 解析后的数据对象（包含 lines 和 stations）
     * @param keyCity   当前城市的名称，用于判断是否显示城市前缀
     * @return 所有站点名称的集合
     */
    fun buildGraphs(metroData: MetroData, keyCity: String?): Set<String> {
        this.keyCity = keyCity

        val lines = metroData.lines ?: throw IllegalArgumentException("数据中缺少 LINE 字段")

        // 第一阶段：解析线路方向
        parseLines(lines)
        // 个别地图数据的进入终点站区间只写了运行时间、漏写 next 距离，
        // 反向查询会因取不到距离而禁行，导致同一对站点正反路径不对称。
        fillMissingReverseDistances()

        // 第二阶段：解析站点，建立换乘边
        val stations = metroData.stations ?: throw IllegalArgumentException("数据中缺少 STATION 字段")
        parseStations(stations)

        // 第三阶段：虚拟换乘（异名换乘 / 出站换乘），把两座不同站名的车站连起来
        parseVirtualTransfers()

        // 后处理：构建方向显示名称
        buildDirDisplayNames()

        return stationLines.keys
    }

    /**
     * 建立虚拟换乘边。
     * <p>
     * 异名换乘的两座车站在数据里是两个独立站点（广州 建设六马路 ↔ 淘金、
     * 北京 牛街 ↔ 广安门内），同站换乘表按站名建索引，永远连不上，
     * 必须按 {@code virtual_transfers} 逐对儿补一条站外步行边。
     * 只要有一头在当前时间轴下不存在（例如规划站没开通、未来模式关闭），这条边就不建。
     * </p>
     */
    private fun parseVirtualTransfers() {
        // 用户在设置里关掉虚拟换乘：整批不建边
        if (!VirtualTransferMode.isEnabled()) return
        val list: List<VirtualTransfer>? = DataCache.getInstance().virtualTransfers
        if (list.isNullOrEmpty()) return

        for (vt in list) {
            val stationA = vt.stationA
            val stationB = vt.stationB
            if (stationA == null || stationB == null) continue
            // 未来撤销的虚拟换乘：未来模式下不建边
            if (vt.futureRemoved && FutureMode.isEnabled()) continue
            val dirsA = stationLines[stationA]
            val dirsB = stationLines[stationB]
            if (dirsA.isNullOrEmpty() || dirsB.isNullOrEmpty()) {
                // 一头没有可用方向（未建成 / 未开通 / 被时间轴过滤），整条换乘不成立
                continue
            }
            val seconds = Math.max(0, vt.timeMinutes) * 60
            virtualWalkSeconds[virtualKey(stationA, stationB)] = seconds
            for (da in dirsA) {
                for (db in dirsB) {
                    val n1 = GraphKeyUtils.makeNode(da, stationA)
                    val n2 = GraphKeyUtils.makeNode(db, stationB)
                    if (n1 == n2) continue
                    addEdgeToGraph(n1, n2, 1)
                }
            }
        }
    }

    /**
     * 查询两站之间的虚拟换乘步行时间。
     *
     * @return 秒数；没有虚拟换乘关系返回 {@code -1}
     */
    fun getVirtualWalkSeconds(stationA: String?, stationB: String?): Int {
        if (stationA == null || stationB == null || stationA == stationB) return -1
        val seconds = virtualWalkSeconds[virtualKey(stationA, stationB)]
        return seconds ?: -1
    }

    // ==================== 第一阶段：解析线路方向 ====================
    /**
     * 解析线路。
     *
     * @param linesMap 线路地图 参数
     */
    private fun parseLines(linesMap: Map<String, Line>) {
        for ((lineId, line) in linesMap) {
            // 线路基本信息
            val lineName = line.name ?: lineId
            lineNameMap[lineId] = lineName

            // 默认城市线路的 city 是空串（不是 null），同样要回退，否则线路城市映射为空
            val lineCity = line.city
            val city = if (!lineCity.isNullOrEmpty()) {
                lineCity
            } else if (!keyCity.isNullOrEmpty()) {
                keyCity!!
            } else {
                "广州"
            }
            lineCityMap[lineId] = city

            val directions = line.direction
            if (directions.isNullOrEmpty()) continue

            // 遍历每个方向
            for (dir in directions) {
                // 跳过快车方向、区间车；未来方向仅在未来模式开启时参与建图
                if (dir.isFast) continue
                if (dir.isFuture && !FutureMode.isEnabled()) continue
                // 未来会撤销的方向（如广州 3 号线支线/天河客运站）与 is_future 对称：
                // 现在仍在运营，但未来模式下这条方向已不存在，不再参与路径规划建图。
                if (dir.isFutureRemoved && FutureMode.isEnabled()) continue

                val start = dir.start
                val end = dir.end
                val isLoop = dir.isLoop
                val dirKey = GraphKeyUtils.makeDirKey(lineId, start, end)
                hasLoopMap[lineId] = isLoop

                // 解析站点列表；在建站（status=pending）不进图——列车过站不停，
                // 其两侧距离并入跨站区间（望京南站这类运营线路上的在建换乘站）。
                val stationList = dir.station
                if (stationList.isNullOrEmpty()) continue

                val openList = ArrayList<DirectionStation>()
                val pendingDistBefore = DoubleArray(stationList.size + 1)
                var pendingAcc = 0.0
                for (ds in stationList) {
                    if (ds.name == null) continue
                    if ("pending" == ds.status) {
                        val next = ds.next
                        if (next != null) pendingAcc += next
                        continue
                    }
                    pendingDistBefore[openList.size] = pendingAcc
                    pendingAcc = 0.0
                    openList.add(ds)
                }

                val stationNames = ArrayList<String>()
                val adj = HashMap<String, MutableMap<String, Double>>()
                lineAdjDist[dirKey] = adj
                dirStations[dirKey] = stationNames

                // 遍历站点，建立相邻距离
                for (i in openList.indices) {
                    val ds = openList[i]
                    val dsName = ds.name!!
                    stationNames.add(dsName)

                    if (i < openList.size - 1) {
                        val nxtDs = openList[i + 1]
                        val nxtName = nxtDs.name!!
                        // 跨在建站的区间距离 = 前站 next + 中间在建站 next 之和
                        val bridged = pendingDistBefore[i + 1]
                        val next = ds.next
                        if (next != null) {
                            val dist = next + bridged
                            adj.getOrPut(dsName) { HashMap<String, Double>() }[nxtName] = dist
                            adj.getOrPut(nxtName) { HashMap<String, Double>() }[dsName] = dist
                        }
                        // 跨在建站的区间运行时间不可靠（缺中间停站），不记录，走距离模型
                        if (bridged <= 0) {
                            recordRunTime(dirKey, dsName, nxtName, ds.runTimeSeconds)
                        }
                    }
                }

                // 环线闭合边
                if (isLoop && openList.size > 1) {
                    val lastDs = openList[openList.size - 1]
                    val lastName = lastDs.name!!
                    val firstName = openList[0].name!!
                    // 闭合区间跨过的在建站 = 尾段未清空的 pending 累计
                    val bridged = pendingAcc
                    val next = lastDs.next
                    if (next != null) {
                        val dist = next + bridged
                        adj.getOrPut(lastName) { HashMap<String, Double>() }[firstName] = dist
                        adj.getOrPut(firstName) { HashMap<String, Double>() }[lastName] = dist
                    }
                }

                // 添加同线路相邻站点边（构建 transferGraph）
                for (i in 0 until stationNames.size - 1) {
                    addEdge(dirKey, stationNames[i], stationNames[i + 1])
                }
                if (isLoop && stationNames.size > 1) {
                    addEdge(dirKey, stationNames[stationNames.size - 1], stationNames[0])
                }
            }
        }
    }

    /**
     * 用反方向的区间距离补齐正方向漏写的 {@code next}。
     * <p>
     * 建图时同一区间必须在 adj 表里双向都有距离，否则 {@link #computeEdgeCost}
     * 会把它当成不可通行。地图数据里偶发终点站前一站 next=null，但反向有距离
     * 的情况（如深圳 6 号线 溪头→松岗、通新岭→科学馆），会让 A→B 可走而 B→A
     * 被迫绕路。这里只做距离兜底，不动运行时间等口径字段。
     * </p>
     */
    private fun fillMissingReverseDistances() {
        for ((dirKey, stations) in dirStations) {
            val parts = GraphKeyUtils.parseDirKey(dirKey)
            if (parts.size < 3) continue
            val reverseKey = GraphKeyUtils.makeDirKey(parts[0], parts[2], parts[1])
            if (reverseKey == dirKey) continue

            val adj = lineAdjDist[dirKey] ?: continue
            val reverseAdj = lineAdjDist[reverseKey] ?: continue

            for (i in 0 until stations.size - 1) {
                val from = stations[i]
                val to = stations[i + 1]
                val fromMap = adj[from]
                if (fromMap != null && fromMap.containsKey(to)) continue

                val reverseFromMap = reverseAdj[to]
                val distance = reverseFromMap?.get(from)
                if (distance == null || distance <= 0) continue

                adj.getOrPut(from) { HashMap<String, Double>() }[to] = distance
                adj.getOrPut(to) { HashMap<String, Double>() }[from] = distance
            }
        }
    }

    // ==================== 第二阶段：解析站点，建立换乘边 ====================
    /**
     * 解析站点。
     *
     * @param stations 站点 参数
     */
    private fun parseStations(stations: List<Station>) {
        for (stInfo in stations) {
            if (stInfo == null || stInfo.name == null) continue
            val stationName = stInfo.name!!

            // 收集该站点所有有效方向键（排除已关闭的线路）
            val dirKeys = HashSet<String>()
            val infoLines = stInfo.lines
            if (infoLines != null) {
                for (lineEntry in infoLines) {
                    val id = lineEntry.id
                    val start = lineEntry.start
                    val end = lineEntry.end
                    val status = StationUtils.getStationLineStatus(stationName, id)
                    if (StationUtils.isClosed(status)) continue
                    dirKeys.add(GraphKeyUtils.makeDirKey(id, start, end))
                }
            }
            // 部分旧版内置地图的站点 lines 数组为空，方向列表才是唯一可靠索引。
            if (dirKeys.isEmpty()) {
                for ((dirKey, stList) in dirStations) {
                    if (stList.contains(stationName)) {
                        val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)
                        if (!StationUtils.isClosed(StationUtils.getStationLineStatus(stationName, lineId))) {
                            dirKeys.add(dirKey)
                        }
                    }
                }
            }

            // 建立换乘边（不同方向之间）
            val dirKeyList = ArrayList(dirKeys)
            for (i in dirKeyList.indices) {
                for (j in i + 1 until dirKeyList.size) {
                    val dk1 = dirKeyList[i]
                    val dk2 = dirKeyList[j]
                    val transferStatus = StationUtils.getTransferStatus(stationName, dk1, dk2)
                    if (StationUtils.isClosed(transferStatus)) continue
                    val n1 = GraphKeyUtils.makeNode(dk1, stationName)
                    val n2 = GraphKeyUtils.makeNode(dk2, stationName)
                    addEdgeToGraph(n1, n2, 1)
                }
            }

            // 记录站点与方向的关系
            for (dk in dirKeys) {
                stationLines.getOrPut(stationName) { HashSet<String>() }.add(dk)
            }
        }
    }

    // ==================== 后处理：构建方向显示名称 ====================
    /**
     * 构建方向展示names。
     */
    private fun buildDirDisplayNames() {
        for (dirKey in dirStations.keys) {
            val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)
            val city = if (lineId != null) lineCityMap[lineId] else null
            val lineName = if (lineId != null) lineNameMap[lineId] else null
            dirDisplayNameMap[dirKey] = buildDisplayName(city, lineName)
        }
    }

    /**
     * 构建展示名称。
     *
     * @param city 城市
     * @param lineName 线路名称 参数
     * @return 结果字符串
     */
    private fun buildDisplayName(city: String?, lineName: String?): String? {
        return if (city == keyCity) {
            lineName
        } else {
            city + lineName
        }
    }

    // ==================== 图边添加辅助方法 ====================
    /**
     * 添加边。
     *
     * @param dirKey 方向键 参数
     * @param from 从 参数
     * @param to 转为 参数
     */
    private fun addEdge(dirKey: String, from: String, to: String) {
        val n1 = GraphKeyUtils.makeNode(dirKey, from)
        val n2 = GraphKeyUtils.makeNode(dirKey, to)
        // 同线路边必须按站点顺序有向，否则环线会倒着走，内外环方向也会混乱。
        addDirectedEdgeToGraph(n1, n2, 0)

        stationLines.getOrPut(from) { HashSet<String>() }.add(dirKey)
        stationLines.getOrPut(to) { HashSet<String>() }.add(dirKey)
    }

    /** 同线路方向边：只允许沿 dirKey 定义的站点顺序前进。 */
    private fun addDirectedEdgeToGraph(n1: String, n2: String, weight: Int) {
        transferGraph.getOrPut(n1) { ArrayList<Edge>() }.add(Edge(n2, weight))
    }

    /** 换乘边：两个方向节点之间双向可通行。 */
    private fun addEdgeToGraph(n1: String, n2: String, weight: Int) {
        transferGraph.getOrPut(n1) { ArrayList<Edge>() }.add(Edge(n2, weight))
        transferGraph.getOrPut(n2) { ArrayList<Edge>() }.add(Edge(n1, weight))
    }

    // ==================== 路径查找（公共入口） ====================
    /**
     * 根据权重查找起点到终点的综合最优路径。
     *
     * @param start 起点站名
     * @param end 终点站名
     * @param weight 搜索权重
     * @param travelTimeMillis 出发时间，单位为毫秒时间戳
     * @return 路径结果；不可达时 transfers 为 -1
     */
    fun findTransferPath(start: String, end: String, weight: SearchWeight, travelTimeMillis: Long): PathResult {
        val shortestWeight = SearchWeight.getShortestWeight()

        // 并行执行三种候选：排除特殊线路、允许特殊线路，以及用于计费基准的最短距离路径。
        val future1: CompletableFuture<PathResult> = CompletableFuture.supplyAsync {
            findTransferPathInternal(start, end, weight, true, travelTimeMillis)
        }
        val future2: CompletableFuture<PathResult> = CompletableFuture.supplyAsync {
            findTransferPathInternal(start, end, weight, false, travelTimeMillis)
        }
        val futureShortest: CompletableFuture<PathResult> = CompletableFuture.supplyAsync {
            findTransferPathInternal(start, end, shortestWeight, true, travelTimeMillis)
        }

        // join 会等待后台搜索完成；调用方应在工作线程调用此入口，避免阻塞主线程。
        val result1 = future1.join()
        val result2 = future2.join()
        val shortest = futureShortest.join()  // 计费一般基于最小路径
        val unique1 = PrefixFilter.filterUniquePrefixBlocksWithCount(result1.path.orEmpty())
        val unique2 = PrefixFilter.filterUniquePrefixBlocksWithCount(result2.path.orEmpty())
        val unique3 = PrefixFilter.filterUniquePrefixBlocksWithCount(shortest.path.orEmpty())
        result1.path = ArrayList(unique1.filteredList)
        result2.path = ArrayList(unique2.filteredList)
        shortest.path = ArrayList(unique3.filteredList)
        // 不能简单减去被删节点数：删掉一个中间的异线节点会同时消掉前后两次换乘。
        // 按 countTransfers 的口径（lineId 变化）重新统计；空路径保持不可达标记 -1。
        result1.transfers = if (result1.path.isNullOrEmpty()) -1 else countTransfers(result1.path!!)
        result2.transfers = if (result2.path.isNullOrEmpty()) -1 else countTransfers(result2.path!!)
        shortest.transfers = if (shortest.path.isNullOrEmpty()) -1 else countTransfers(shortest.path!!)
        // 票价基于清理后的路径计算，避免重复方向节点造成重复计费。
        val fare1 = FareCalculator.calculateFareWithoutSpecial(shortest.path, this)
        val fare2 = FareCalculator.calculateFareWithSpecial(result2.path, this)

        val fare1Value = fare1.first ?: 2.0
        val fare2Value = fare2.first ?: 2.0
        val cost1 = fare1Value * weight.moneyWeight + result1.cost
        val cost2 = fare2Value * weight.moneyWeight + result2.cost

        result1.totalMoney = fare1Value
        result1.specialMoney = fare1.second ?: 0.0
        result2.totalMoney = fare2Value
        result2.specialMoney = fare2.second ?: 0.0

        if (weight.moneyWeight == Double.POSITIVE_INFINITY && result1.transfers != -1) {
            result1.totalMoney = fare1Value
            result1.specialMoney = 0.0
            return result1
        } else if (result1.transfers == -1) {
            return result2
        } else {
            result1.cost = cost1
            result2.cost = cost2

            return if (cost1 < cost2) result1 else result2
        }
    }

    /**
     * 查找从 start 到 end 的最佳路径，根据权重参数优化。
     * 若排除特殊线路（如机场线）失败，则自动重试允许特殊线路。
     */
    fun findTransferPath(start: String, end: String, weight: SearchWeight): PathResult {
        /**
         * 获取换乘路径。
         *
         * @param start 起点站
         * @param end 终点站
         * @param weight 查询权重
         * @return 处理结果
         */
        return findTransferPath(start, end, weight, System.currentTimeMillis())
    }

    // ==================== 内部 Dijkstra 实现 ====================
    /**
     * 获取换乘路径internal。
     *
     * @param start 起点站
     * @param end 终点站
     * @param weight 查询权重
     * @param excludeSpecial exclude特殊 参数
     * @param travelTimeMillis travel时间millis 参数
     * @return PathResult 实例
     */
    fun findTransferPathInternal(
        start: String,
        end: String,
        weight: SearchWeight,
        excludeSpecial: Boolean,
        travelTimeMillis: Long
    ): PathResult {
        if (start == end) {
            val dirs = stationLines[start]
            if (!dirs.isNullOrEmpty()) {
                val filtered: Set<String> = if (excludeSpecial) StationUtils.filterOutSpecialDirs(dirs) else dirs
                if (filtered.isNotEmpty()) {
                    val firstDir = filtered.iterator().next()
                    return PathResult(0, 0.0, Collections.singletonList(GraphKeyUtils.makeNode(firstDir, start)))
                }
            }
            return PathResult(0, 0.0, Collections.emptyList())
        }

        var startDirs = stationLines[start]
        var endDirs = stationLines[end]
        if (startDirs == null || endDirs == null || startDirs.isEmpty() || endDirs.isEmpty()) {
            return PathResult(-1, 0.0, Collections.emptyList())
        }

        if (excludeSpecial) {
            startDirs = StationUtils.filterOutSpecialDirs(startDirs)
            endDirs = StationUtils.filterOutSpecialDirs(endDirs)
            if (startDirs.isEmpty() || endDirs.isEmpty()) {
                return PathResult(-1, 0.0, Collections.emptyList())
            }
        }

        val distTotal = HashMap<String, Double>()
        val prev = HashMap<String, String>()
        val heap = PriorityQueue<NodeState>(compareBy { ns: NodeState -> ns.totalCost })

        // 初始化起点节点
        for (dir in startDirs) {
            val lineId = GraphKeyUtils.getLineIdFromDirKey(dir)
            val status = StationUtils.getStationLineStatus(start, lineId)
            if (StationUtils.isClosed(status)) continue
            if (StationUtils.isFutureStation(start)) continue  // 新增
            val node = GraphKeyUtils.makeNode(dir, start)
            distTotal[node] = 0.0
            heap.add(NodeState(node, 0.0))
        }

        val cache = DataCache.getInstance()
        var foundNode: String? = null
        var costValue = 0.0

        // Dijkstra 主循环：堆顶始终是当前累计代价最低的候选节点。
        while (!heap.isEmpty()) {
            val cur = heap.poll()
            val curNode = cur.node
            val curCost = cur.totalCost
            if (distTotal.getOrDefault(curNode, Double.POSITIVE_INFINITY) < curCost - 1e-9) continue

            val curParsed = GraphKeyUtils.parseNode(curNode)
            val station = curParsed[1]

            // 到达终点后仍需检查线路状态，关闭或特殊线路节点不能直接作为结果。
            // 到达终点
            if (station == end) {
                val dirKey = curParsed[0]
                if (excludeSpecial && StationUtils.isSpecialDirKey(dirKey)) continue
                val lineId = GraphKeyUtils.getLineIdFromDirKey(dirKey)
                val status = StationUtils.getStationLineStatus(end, lineId)
                if (StationUtils.isClosed(status)) continue
                foundNode = curNode
                break
            }

            val edges = transferGraph[curNode] ?: continue

            for (edge in edges) {
                val neighbor = edge.node
                val edgeCost = computeEdgeCost(curNode, neighbor, weight, cache, excludeSpecial, travelTimeMillis)
                if (edgeCost < 0) continue // 不可通行

                val newCost = curCost + edgeCost
                val oldCost = distTotal[neighbor]
                if (oldCost == null || newCost < oldCost - 1e-9) {
                    costValue = newCost
                    distTotal[neighbor] = newCost
                    prev[neighbor] = curNode
                    heap.add(NodeState(neighbor, newCost))
                }
            }
        }

        val startNode = foundNode ?: return PathResult(-1, 0.0, Collections.emptyList())

        // 回溯路径
        val path = ArrayList<String>()
        var backNode = startNode
        while (prev.containsKey(backNode)) {
            path.add(backNode)
            backNode = prev.getValue(backNode)
        }
        path.add(backNode)
        Collections.reverse(path)

        val transfers = countTransfers(path)
        return PathResult(transfers, costValue, path)
    }

    // ==================== 边代价计算 ====================
    /**
     * 计算从 fromNode 到 toNode 的边代价（用于 Dijkstra 搜索）。
     * <p>
     * 对于换乘边（方向不同），会查询特殊换乘时间；若换乘状态为关闭，则返回 -1 表示不可通行。
     * </p>
     *
     * @param fromNode      当前节点（格式：dirKey|station）
     * @param toNode        目标节点（格式：dirKey|station）
     * @param weight        权重配置（包含换乘权重、时间权重等）
     * @param cache         DataCache 实例（用于获取线路最高速度等）
     * @param excludeSpecial 是否排除特殊线路（如机场线）
     * @return 边代价，若不可通行则返回 -1
     */
    private fun computeEdgeCost(
        fromNode: String,
        toNode: String,
        weight: SearchWeight,
        cache: DataCache,
        excludeSpecial: Boolean,
        travelTimeMillis: Long
    ): Double {
        val fromParsed = GraphKeyUtils.parseNode(fromNode)
        val toParsed = GraphKeyUtils.parseNode(toNode)
        val fromDir = fromParsed[0]
        val toDir = toParsed[0]
        val fromStation = fromParsed[1]
        val toStation = toParsed[1]

        // 虚拟换乘（异名换乘）：两站之间只有站外步行，不计里程、不查站内换乘表，
        // 代价就是步行时间。票价那侧会在同一条边上"切断"，按两段独立计费。
        if (fromStation != toStation) {
            val walkSeconds = getVirtualWalkSeconds(fromStation, toStation)
            if (walkSeconds >= 0) {
                return weight.transferWeight + weight.timeWeight * walkSeconds
            }
        }

        // 方向键变化即为换乘/换方向。原实现用 isEndEqual 判断，会把支线反向切换
        // 误判成同方向，再因查不到 adj[站][站] 而禁行；这里按实际物理行为处理。
        // 换乘次数由 countTransfers 统计：线路变化或同线不同支线/交路切换都算换乘。
        if (fromDir != toDir) {
            // 换乘边不增加里程，只叠加换乘耗时、候车时间和换乘次数权重。
            val transferStatus = StationUtils.getTransferStatus(fromStation, fromDir, toDir)
            if (StationUtils.isClosed(transferStatus)) {
                return -1.0
            }
            val transferTime = StationUtils.getTransferTime(fromStation, fromDir, toDir)
            val line2 = GraphKeyUtils.getLineIdFromDirKey(toDir)
            val waitTime = TimeCalculator.computeTransferWaitTime(toDir, travelTimeMillis, cache)
            return weight.transferWeight + weight.timeWeight * (transferTime + waitTime)
        }

        // 同一方向内的边
        // 同方向边必须在邻接距离表中存在，缺失距离视为不可通行而不是估算。
        if (excludeSpecial && StationUtils.isSpecialDirKey(fromDir)) {
            return -1.0
        }

        val adj = lineAdjDist[fromDir] ?: return -1.0

        var addDist: Double? = null
        val fromMap = adj[fromStation]
        if (fromMap != null) {
            addDist = fromMap[toStation]
        }
        if (addDist == null) {
            val toMap = adj[toStation]
            if (toMap != null) {
                addDist = toMap[fromStation]
            }
        }
        if (addDist == null) {
            return -1.0
        }

        val lineId = GraphKeyUtils.getLineIdFromDirKey(fromDir) ?: ""
        val speedMap = cache.lineMaxSpeedMap
        val maxSpeed = speedMap?.getOrDefault(lineId, 80) ?: 80

        // ***** 修改此处：传入方向键和起终点站名以支持限速 *****
        val segmentTime = computeRunTime(addDist, maxSpeed, lineId, fromDir, fromStation, toStation)

        // 基础代价（距离 + 时间 + 站数）
        var cost = weight.distanceWeight * addDist
                + weight.timeWeight * segmentTime
                + weight.stationWeight * 1

        // ========== 新增拥挤度惩罚 ==========
        // 拥挤倍率只增加代价，不因低于 1 而奖励路线，避免算法偏向异常低倍率时段。
        if (weight.crowdWeight > 0) {
            val crowdFactor = TimeCalculator.findCrowdFactor(fromDir, travelTimeMillis)
            // 只惩罚拥挤（factor > 1），宽松不减少代价（保持中性）
            if (crowdFactor > 1.0) {
                cost += weight.crowdWeight * (crowdFactor - 1.0)
            }
        }

        return cost
    }

    /**
     * 统计transfers。
     *
     * @param path 路径
     * @return 计算得到的整数值
     */
    private fun countTransfers(path: List<String>): Int {
        var transfers = GraphKeyUtils.countTransfers(path)
        // 最后一跳如果是虚拟换乘（走出站直接到终点站），那是"走到目的地"，
        // 后面没有第二段乘车，不算一次换乘。
        if (path.size >= 2
                && StationUtils.isVirtualTransferEdge(path[path.size - 2], path[path.size - 1])
        ) {
            val dir1 = GraphKeyUtils.parseNode(path[path.size - 2])[0]
            val dir2 = GraphKeyUtils.parseNode(path[path.size - 1])[0]
            if (GraphKeyUtils.getLineIdFromDirKey(dir1) != GraphKeyUtils.getLineIdFromDirKey(dir2)) {
                transfers--
            }
        }
        return transfers
    }

    // ==================== 路径信息查询 ====================
    /**
     * 计算路径中相邻站点区间的总距离，返回值单位为公里。
     */
    fun computePathDistance(path: List<String>): Double {
        var total = 0.0
        for (i in 0 until path.size - 1) {
            val p1 = GraphKeyUtils.parseNode(path[i])
            val p2 = GraphKeyUtils.parseNode(path[i + 1])
            val dir1 = p1[0]
            val st1 = p1[1]
            val dir2 = p2[0]
            val st2 = p2[1]
            if (st1 == st2 || dir1 != dir2) continue
            val adj = lineAdjDist[dir1] ?: continue
            var d = adj[st1]?.get(st2)
            if (d == null) d = adj[st2]?.get(st1)
            if (d != null) total += d
        }
        return total
    }

    /**
     * 返回路径中不重复的站点数量。
     */
    fun getUniqueStationCount(path: List<String>?): Int {
        if (path.isNullOrEmpty()) return 0
        val stationSet = HashSet<String>()
        for (node in path) {
            stationSet.add(GraphKeyUtils.parseNode(node)[1])
        }
        return stationSet.size
    }

    /**
     * 获取同一方向内两站之间的距离，若不存在则返回 -1。
     */
    fun computeRunTime(
        distance: Double,
        maxSpeed: Int,
        lineId: String,
        direction: String,
        from: String,
        to: String
    ): Double {
        val measured = measuredRunTimes[listOf(direction, from, to)]
        return measured
                ?: TimeCalculator.computeSegmentTime(distance, maxSpeed, lineId, direction, from, to)
    }

    /**
     * 记录run时间。
     *
     * @param direction 方向 参数
     * @param from 从 参数
     * @param to 转为 参数
     * @param seconds 秒数
     */
    private fun recordRunTime(direction: String, from: String?, to: String?, seconds: Double?) {
        if (from != null && to != null && seconds != null && seconds.isFinite() && seconds > 0) {
            measuredRunTimes[listOf(direction, from, to)] = seconds
        }
    }

    /**
     * 获取距离在方向。
     *
     * @param dirKey 方向键 参数
     * @param from 从 参数
     * @param to 转为 参数
     * @return 计算得到的浮点数值
     */
    fun getDistanceInDirection(dirKey: String, from: String, to: String): Double {
        val adj = lineAdjDist[dirKey] ?: return -1.0
        var d = adj[from]?.get(to)
        if (d == null) d = adj[to]?.get(from)
        return d ?: -1.0
    }

    // ==================== 获取行程分段（用于界面展示） ====================
    /**
     * 根据路径返回结构化的行程分段列表，自动判断方向。
     */
    fun getRouteSegments(path: List<String>?): MutableList<RouteSegment> {
        var segments: MutableList<RouteSegment> = ArrayList()
        if (path == null || path.size < 2) return segments

        // 1. 将路径拆分为连续同方向段；每次方向变化都代表一次换乘。
        val rawSegments = ArrayList<Segment>()
        val firstParsed = GraphKeyUtils.parseNode(path[0])
        var curDir = firstParsed[0]
        var curStations = ArrayList<String>()
        curStations.add(firstParsed[1])

        for (i in 1 until path.size) {
            val parsed = GraphKeyUtils.parseNode(path[i])
            val dir = parsed[0]
            val st = parsed[1]
            if (dir == curDir) {
                curStations.add(st)
            } else {
                rawSegments.add(Segment(curDir, curStations))
                curDir = dir
                curStations = ArrayList()
                curStations.add(st)
            }
        }
        rawSegments.add(Segment(curDir, curStations))
        val originStation = if (firstParsed.size > 1) firstParsed[1] else null

        // 2. 转换为 RouteSegment
        for (idx in rawSegments.indices) {
            val seg = rawSegments[idx]
            val dirKey = seg.dirKey
            val stations = seg.stations
            if (stations.isEmpty()) continue

            val startStation = stations[0]
            val endStation = stations[stations.size - 1]

            // 出发前就要走一段（起点不在第一段乘车的站上）：插一个步行段
            val prevStation: String? = if (idx > 0) {
                val prevStations = rawSegments[idx - 1].stations
                if (prevStations.isEmpty()) null else prevStations[prevStations.size - 1]
            } else {
                originStation
            }
            if (prevStation != null && prevStation != startStation) {
                val w = StationUtils.getVirtualTransferSeconds(prevStation, startStation)
                if (w >= 0) {
                    val walk = RouteSegment(prevStation, null, "站外步行",
                        null, startStation, 0, true, null)
                    walk.isWalk = true
                    walk.walkMinutes = Math.max(1, Math.round(w / 60f))
                    val vtRule: VirtualTransfer? =
                        StationUtils.getVirtualTransfer(prevStation, startStation)
                    if (vtRule != null) {
                        walk.walkMode = vtRule.mode
                        walk.walkBusLines = vtRule.busLines
                        walk.walkNote = vtRule.note
                    }
                    segments.add(walk)
                }
            }

            // 只有一个站点说明这一段没坐车（虚拟换乘的落点）：
            // 它在票价上已经不计费，这里也不该冒出一条X → X、0 站 的乘车段，
            // 只把下车后步行到哪一站记到上一段上。
            if (stations.size < 2) {
                if (segments.isNotEmpty()) {
                    val last = segments[segments.size - 1]
                    val lastEnd = last.endStation
                    if (lastEnd != null && lastEnd != startStation) {
                        val walkSeconds = StationUtils.getVirtualTransferSeconds(lastEnd, startStation)
                        if (walkSeconds >= 0) {
                            last.walkOutTo = startStation
                            last.walkOutMinutes = Math.max(1, Math.round(walkSeconds / 60f))
                            val vtRule: VirtualTransfer? =
                                StationUtils.getVirtualTransfer(lastEnd, startStation)
                            if (vtRule != null) {
                                last.walkMode = vtRule.mode
                                last.walkBusLines = vtRule.busLines
                                last.walkNote = vtRule.note
                            }
                        }
                    }
                }
                continue
            }

            // 判断是否为出站换乘，状态由站点换乘表提供。
            var isOutStationTransfer = false
            var virtualWalkMinutes = 0
            if (idx > 0) {
                val prevDirKey = rawSegments[idx - 1].dirKey
                val status = StationUtils.getTransferStatus(startStation, prevDirKey, dirKey)
                if ("out_station" == status) {
                    isOutStationTransfer = true
                }
                // 异名换乘：上一段终点站与本段起点站不是同一个站，中间是站外步行。
                // 这种换乘在站内换乘表里查不到，只能靠 virtual_transfers 认出来。
                val prevStations = rawSegments[idx - 1].stations
                val prevEnd = if (prevStations.isEmpty()) null else prevStations[prevStations.size - 1]
                if (prevEnd != null && prevEnd != startStation) {
                    val walkSeconds = StationUtils.getVirtualTransferSeconds(prevEnd, startStation)
                    if (walkSeconds >= 0) {
                        isOutStationTransfer = true
                        virtualWalkMinutes = Math.max(1, Math.round(walkSeconds / 60f))
                    }
                }
            }

            val dirParts = GraphKeyUtils.parseDirKey(dirKey)
            val lineId = dirParts[0]
            val start = dirParts[1]
            val end = dirParts[2]

            // 判断实际行驶终点（考虑方向）；反向乘车时终点应显示为方向起点。
            val stList = dirStations[dirKey]
            var actualEnd = end
            if (stList != null && stations.size >= 2) {
                val first = stations[0]
                val last = stations[stations.size - 1]
                val idxFirst = stList.indexOf(first)
                val idxLast = stList.indexOf(last)
                if (idxFirst >= 0 && idxLast >= 0) {
                    actualEnd = if (idxFirst < idxLast) end else start
                }
            }

            // 构建方向显示文本
            val directionDisplay = buildDirectionDisplay(lineId, dirKey, stations, actualEnd)

            // 线路名称
            val lineName = dirDisplayNameMap.getOrDefault(dirKey, lineId)

            // 站数
            val stationCount = stations.size - 1

            segments.add(RouteSegment(
                startStation, lineId, lineName,
                directionDisplay, endStation, stationCount,
                isOutStationTransfer, dirKey
            ))
            if (virtualWalkMinutes > 0) {
                segments[segments.size - 1].virtualWalkMinutes = virtualWalkMinutes
            }
        }

        // Merge adjacent segments that belong to the same physical line and direction
        // family. Direction keys may change at a segmented-operation boundary, but
        // passengers should see one continuous line segment; a branch switch (e.g.
        // Guangzhou Line 14 at Xinhe) requires alighting and must stay separate.
        if (segments.size > 1) {
            val merged = ArrayList<RouteSegment>()
            for (current in segments) {
                if (merged.isNotEmpty()) {
                    val previous = merged[merged.size - 1]
                    if (!previous.isWalk && !current.isWalk
                            && previous.lineId != null && current.lineId != null
                            && previous.lineId == current.lineId
                            && !GraphKeyUtils.isBranchSwitch(previous.dirKey!!, current.dirKey!!)
                            && !previous.isOutStationTransfer
                            && !current.isOutStationTransfer
                            && previous.endStation != null
                            && previous.endStation == current.startStation
                    ) {
                        previous.endStation = current.endStation
                        previous.stationCount += current.stationCount
                        previous.direction = current.direction
                        previous.dirKey = current.dirKey
                        continue
                    }
                }
                merged.add(current)
            }
            segments = merged
        }

        return segments
    }

    private fun buildDirectionDisplay(
        lineId: String?,
        dirKey: String,
        stations: List<String>,
        actualEnd: String
    ): String? {
        val isLoop = if (lineId != null) hasLoopMap[lineId] else null
        if (isLoop != null && isLoop) {
            val dirType = DataCache.getInstance().dirDirectionTypeMap?.get(dirKey)
            // 地图里的 direction_type 是大写 INNER/OUTER，这里必须忽略大小写比较。
            if (stations.size > 1 && "inner".equals(dirType, ignoreCase = true)) {
                return stations[1] + " 内环"
            } else if (stations.size > 1 && "outer".equals(dirType, ignoreCase = true)) {
                return stations[1] + " 外环"
            } else {
                return actualEnd
            }
        }

        // 如果终点是暂缓开通站，需要替换为最近的非暂缓站。
        // 这里必须按原始状态判断：未来模式只影响规划通行性，不改变实际运营终点展示。
        val status = StationUtils.getStationLineStatus(actualEnd, lineId)
        if (StationUtils.isUnavailableStatus(status)) {
            // 从站点列表中向前找第一个非暂缓站
            val stList = dirStations[dirKey]
            if (!stList.isNullOrEmpty()) {
                // 确定方向：stations 的第一个和最后一个在 stList 中的索引
                val startIdx = stList.indexOf(stations[0])
                val endIdx = stList.indexOf(stations[stations.size - 1])
                if (startIdx >= 0 && endIdx >= 0) {
                    // 根据方向遍历
                    val step = if (startIdx < endIdx) -1 else 1 // 向前搜索（从终点往起点方向）
                    var idx = endIdx
                    while (idx < stList.size && idx >= 0) {
                        val candidate = stList[idx]
                        val candStatus = StationUtils.getStationLineStatus(candidate, lineId)
                        if (!StationUtils.isUnavailableStatus(candStatus)) {
                            return candidate
                        }
                        idx += step // 继续向前
                    }
                }
            }
        }

        return actualEnd
    }

    // ==================== 格式化乘车指引 ====================
    /**
     * 生成自然语言的乘车指引。
     */
    fun formatRouteWithDirection(path: List<String>): String {
        val segments = getRouteSegments(path)
        if (segments.isEmpty()) return "不可达"
        if (path.size == 1) return "无需乘坐地铁"

        val descParts = ArrayList<String>()
        for (idx in segments.indices) {
            val seg = segments[idx]
            val part = buildRouteDescription(seg, idx)
            descParts.add(part)
        }
        return descParts.joinToString("；")
    }

    /**
     * 构建路线description。
     *
     * @param seg seg 参数
     * @param idx idx 参数
     * @return 结果字符串
     */
    @NonNull
    private fun buildRouteDescription(seg: RouteSegment, idx: Int): String {
        val lineDisplay = seg.lineName
        val directionQuote = "\"" + seg.direction + "\""
        val endQuote = "\"" + seg.endStation + "\""
        return if (idx == 0) {
            "乘坐开往" + directionQuote + "的" + lineDisplay +
                    "，" + seg.stationCount + "站后到达" + endQuote
        } else {
            val transferQuote = "\"" + seg.startStation + "\""
            val transferType = if (seg.isOutStationTransfer) "出站换乘" else "换乘"
            "再" + transferQuote + transferType + "开往" + directionQuote +
                    "的" + lineDisplay + "，" + seg.stationCount + "站后到达" + endQuote
        }
    }

    /**
     * 生成一条随机路径（基于高斯随机权重），并确保总时间不超过指定小时数。
     *
     * @param start       起点
     * @param end         终点
     * @param weight      权重配置
     * @param maxAttempts 最大尝试次数
     * @return 满足时间限制的随机路径，若多次失败则返回最短路径
     */
    fun findRandomPath(start: String, end: String, weight: SearchWeight, maxAttempts: Int): PathResult {
        val shortestResult = findTransferPath(start, end, SearchWeight.getShortestWeight())
        if (shortestResult.path.isNullOrEmpty()) return shortestResult
        val maxHours = AntiAddictionMode.maxHours() // 防沉迷：默认 4 小时上限
        val minHours = shortestResult.cost * 1.2 / 60.0

        for (attempt in 0 until Math.max(1, maxAttempts)) {
            val result = randomizedWalkPath(start, end, weight) ?: continue
            if (result.transfers != -1 && !result.path.isNullOrEmpty()) {
                val totalHours = result.cost / 3600.0
                if (totalHours <= maxHours && totalHours >= minHours) {
                    val fare1 = FareCalculator.calculateFareWithoutSpecial(result.path, this)
                    result.totalMoney = fare1.first ?: 0.0
                    result.specialMoney = fare1.second ?: 0.0
                    val unique = PrefixFilter.filterUniquePrefixBlocksWithCount(result.path.orEmpty())
                    result.path = ArrayList(unique.filteredList)
                    result.transfers -= unique.removedCount
                    return result
                }
            }
        }
        return shortestResult
    }

    /** 随机游走 DFS 的一层：当前节点 + 打乱后的邻居 + 已尝试到第几个。 */
    private class WalkFrame(
        @JvmField val node: String,
        @JvmField val options: List<Edge>
    ) {
        @JvmField var idx: Int = 0
    }

    /**
     * 随机游走（随机化 DFS + 回退）：每一步在当前站的可用邻居里随机挑一个没走过的，
     * 撞到死胡同就退回来换下一个方向，直到走到终点。
     *
     * <p>和原来的给每个站撒高斯权重再跑 Dijkstra 是两套完全不同的做法：
     * 这里不优化任何代价，只是一路随机散步，走出来的路径通常绕路、换乘多。</p>
     */
    private fun randomizedWalkPath(start: String, end: String, weight: SearchWeight): PathResult? {
        if (start == end) {
            val dirs = stationLines[start]
            if (!dirs.isNullOrEmpty()) {
                return PathResult(0, 0.0,
                    Collections.singletonList(GraphKeyUtils.makeNode(dirs.iterator().next(), start)))
            }
            return PathResult(0, 0.0, Collections.emptyList())
        }

        val startDirs = stationLines[start]
        val endDirs = stationLines[end]
        if (startDirs == null || startDirs.isEmpty() || endDirs == null || endDirs.isEmpty()) {
            return null
        }

        val rand = Random()
        val startNodes = ArrayList<String>()
        for (dir in startDirs) {
            val lineId = GraphKeyUtils.getLineIdFromDirKey(dir)
            if (StationUtils.isClosed(StationUtils.getStationLineStatus(start, lineId))) continue
            startNodes.add(GraphKeyUtils.makeNode(dir, start))
        }
        if (startNodes.isEmpty()) return null
        Collections.shuffle(startNodes, rand)

        val cache = DataCache.getInstance()
        val stepLimit = 200 + 4 * stationLines.size

        for (restart in 0 until 3) {
            val first = startNodes[restart % startNodes.size]
            val path = ArrayList<String>()
            val visited = HashSet<String>()
            val visitedStations = HashSet<String>()
            val stack: Deque<WalkFrame> = ArrayDeque()

            path.add(first)
            visited.add(first)
            visitedStations.add(GraphKeyUtils.parseNode(first)[1])
            stack.push(WalkFrame(first, shuffledEdges(first, rand)))

            while (!stack.isEmpty()) {
                val frame = stack.peek()
                if (frame.idx >= frame.options.size) {
                    stack.pop()
                    if (path.size > 1) path.removeAt(path.size - 1)
                    continue
                }
                val edge = frame.options[frame.idx++]
                val next = edge.node
                if (next == null || visited.contains(next)) continue
                val parsed = GraphKeyUtils.parseNode(next)
                if (parsed.size < 2) continue
                if (visitedStations.contains(parsed[1])) continue
                if (computeEdgeCost(frame.node, next, weight, cache, false, 0) < 0) continue

                visited.add(next)
                visitedStations.add(parsed[1])
                path.add(next)

                if (parsed[1] == end) {
                    val transfers = countTransfers(path)
                    val totalTimeSec = TimeCalculator.computeTotalTime(path, this, weight, 1783296000)
                    return PathResult(transfers, totalTimeSec, path)
                }
                if (path.size > stepLimit) break
                stack.push(WalkFrame(next, shuffledEdges(next, rand)))
            }
        }
        return null
    }

    /** 取节点邻居并打乱顺序（随机游走的方向选择）。 */
    private fun shuffledEdges(node: String, rand: Random): List<Edge> {
        val edges = transferGraph[node]
        if (edges == null || edges.isEmpty()) return Collections.emptyList()
        val copy = ArrayList(edges)
        Collections.shuffle(copy, rand)
        return copy
    }

    /**
     * 生成一条最长路径（随机近似算法，基于高斯随机权重），并确保总时间不超过指定小时数。
     *
     * @param start       起点
     * @param end         终点
     * @param weight      权重配置
     * @param maxAttempts 最大尝试次数
     * @return 满足时间限制的随机路径，若多次失败则返回最短路径
     */
    fun findLongestPath(start: String, end: String, weight: SearchWeight, maxAttempts: Int): PathResult {
        // 1. 先获取最短路径作为基准
        var longestPath = findTransferPath(start, end, SearchWeight.getShortestWeight())
        val maxHours = AntiAddictionMode.maxHours() // 防沉迷：默认 4 小时上限
        val minHours = longestPath.cost * 1.2 / 60.0 // 固定下限

        // 2. 准备任务列表（每个尝试独立）
        val tasks = ArrayList<Callable<PathResult?>>(maxAttempts)
        for (attempt in 0 until maxAttempts) {
            tasks.add(Callable {
                // 每个任务独立生成随机权重
                val sortedStations = ArrayList(stationLines.keys)
                Collections.sort(sortedStations)
                val stationRandomWeight = HashMap<String, Double>()
                for (station in sortedStations) {
                    // 使用 ThreadLocalRandom 避免竞争
                    stationRandomWeight[station] = ThreadLocalRandom.current().nextGaussian()
                }

                // 执行随机 Dijkstra
                val result = doRandomDijkstra(start, end, weight, stationRandomWeight)
                if (result != null && result.transfers != -1) {
                    val totalHours = result.cost / 3600.0
                    if (totalHours <= maxHours && totalHours >= minHours) {
                        // 计算票价（与原逻辑一致）
                        val fare = FareCalculator.calculateFareWithoutSpecial(result.path, this)
                        result.totalMoney = fare.first ?: 0.0
                        result.specialMoney = fare.second ?: 0.0
                        return@Callable result
                    }
                }
                return@Callable null // 不符合条件则返回 null
            })
        }

        // 3. 使用固定线程池并行执行
        val executor: ExecutorService = Executors.newFixedThreadPool(4)
        try {
            val futures: List<Future<PathResult?>> = executor.invokeAll(tasks)
            // 4. 收集结果，更新最优路径
            for (future in futures) {
                val result = future.get() // 可能抛出异常，但这里假设任务不抛异常
                if (result != null && result.cost > longestPath.cost) {
                    longestPath = result

                    val unique = PrefixFilter.filterUniquePrefixBlocksWithCount(longestPath.path.orEmpty())
                    longestPath.path = ArrayList(unique.filteredList)
                    longestPath.transfers -= unique.removedCount
                }
            }
        } catch (e: InterruptedException) {
            // 适当处理异常，例如记录日志，此处简化为重新抛出运行时异常
            Thread.currentThread().interrupt()
            throw RuntimeException("Parallel execution failed", e)
        } catch (e: ExecutionException) {
            Thread.currentThread().interrupt()
            throw RuntimeException("Parallel execution failed", e)
        } finally {
            executor.shutdown()
        }

        // 5. 返回最优路径（若无更优则返回最短路径）
        return longestPath
    }

    private fun doRandomDijkstra(
        start: String,
        end: String,
        weight: SearchWeight,
        stationRandomWeight: Map<String, Double>
    ): PathResult? {
        if (start == end) {
            val dirs = stationLines[start]
            if (!dirs.isNullOrEmpty()) {
                val firstDir = dirs.iterator().next()
                return PathResult(0, 0.0, Collections.singletonList(GraphKeyUtils.makeNode(firstDir, start)))
            }
            return PathResult(0, 0.0, Collections.emptyList())
        }

        val startDirs = stationLines[start]
        val endDirs = stationLines[end]
        if (startDirs == null || startDirs.isEmpty() || endDirs == null || endDirs.isEmpty()) {
            return null
        }

        // ---------- Dijkstra 数据结构 ----------
        val dist = HashMap<String, Double>()
        val prev = HashMap<String, String>()
        val visitedStations = HashSet<String>()
        val heap = PriorityQueue<NodeState>(compareBy { ns: NodeState -> ns.totalCost })

        for (dir in startDirs) {
            val node = GraphKeyUtils.makeNode(dir, start)
            dist[node] = 0.0
            heap.add(NodeState(node, 0.0))
        }

        // 为了偶尔引入随机选择，从堆顶取两个节点随机选一个（保留一点随机性）
        val rand = Random()

        var foundNode: String? = null
        while (!heap.isEmpty()) {
            // 随机化选择：从堆顶的两个候选节点中随机选一个
            val first = heap.poll()
            val second = heap.peek()
            val cur: NodeState
            if (second != null && rand.nextBoolean()) {
                cur = heap.poll()
                heap.add(first)  // 将第一个放回
            } else {
                cur = first
            }

            val curNode = cur.node
            val curCost = cur.totalCost
            if (dist.getOrDefault(curNode, Double.POSITIVE_INFINITY) < curCost - 1e-9) continue

            val parsed = GraphKeyUtils.parseNode(curNode)
            val station = parsed[1]

            if (station == end) {
                foundNode = curNode
                break
            }

            val edges = transferGraph[curNode] ?: continue

            for (edge in edges) {
                val neighborNode = edge.node
                val neighborParsed = GraphKeyUtils.parseNode(neighborNode)
                val neighborStation = neighborParsed[1]

                // 跳过已访问站点
                if (visitedStations.contains(neighborStation)) continue

                // 计算基础边代价（距离、时间、换乘等）
                if (computeEdgeCost(curNode, neighborNode, weight, DataCache.getInstance(), false, 0) < 0) continue

                // 叠加随机权重（目标站点的高斯权重）
                val edgeCost = stationRandomWeight.getOrDefault(neighborStation, 0.0)

                val newCost = curCost + edgeCost
                val oldCost = dist[neighborNode]
                if (oldCost == null || newCost < oldCost - 1e-9) {
                    dist[neighborNode] = newCost
                    prev[neighborNode] = curNode
                    heap.add(NodeState(neighborNode, newCost))
                }
            }

            visitedStations.add(station)
        }

        val startNode = foundNode ?: return null

        // 回溯路径
        val path = ArrayList<String>()
        var node = startNode
        while (prev.containsKey(node)) {
            path.add(node)
            node = prev.getValue(node)
        }
        path.add(node)
        Collections.reverse(path)

        val transfers = countTransfers(path)
        val totalTimeSec = TimeCalculator.computeTotalTime(path, this, weight, 1783296000)
        return PathResult(transfers, totalTimeSec, path)
    }

    // ==================== 访问器 ====================
    /**
     * 获取all站点。
     *
     * @return 结果集合
     */
    fun getAllStations(): Set<String> {
        return stationLines.keys
    }

    companion object {
        /** 虚拟换乘表的键：站名按字典序拼，保证 (A,B) 与 (B,A) 落到同一个键。 */
        private fun virtualKey(a: String, b: String): String {
            return if (a.compareTo(b) <= 0) "$a|$b" else "$b|$a"
        }
    }
}
