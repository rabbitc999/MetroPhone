package com.rabbitc.subway.data

import com.google.gson.Gson
import com.rabbitc.subway.data.json.DirectionStation
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.data.json.Price
import com.rabbitc.subway.data.json.Station
import com.rabbitc.subway.data.json.TransferType
import com.rabbitc.subway.data.parse.CrowdRule
import com.rabbitc.subway.data.parse.FareSegment
import com.rabbitc.subway.data.parse.FareSystemRule
import com.rabbitc.subway.data.parse.HeadwayRule
import com.rabbitc.subway.data.parse.LinearExtension
import com.rabbitc.subway.data.parse.OpenTimeRule
import com.rabbitc.subway.data.parse.SpecialLineRule
import com.rabbitc.subway.data.parse.SpeedLimit
import com.rabbitc.subway.data.parse.Surcharge
import com.rabbitc.subway.data.parse.VirtualTransfer
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.TextMatchUtils
import java.util.Collections
import java.util.Locale

/**
 * 地图数据解析器，使用 Gson 将原始 JSON 字符串解析为结构化数据并存入 {@link DataCache}。
 */
class DataParser private constructor() {

    companion object {
        private const val TAG = "DataParser"
        private val GSON = Gson()

        // ======================== 公共入口 ========================

        /**
         * 将缓存中的 JSON 解析为运行时模型，并构建路线规划索引。
         *
         * @throws Exception 解析失败时抛出
         */
        @JvmStatic
        @Throws(Exception::class)
        fun parse() {
            val cache = DataCache.getInstance()
            val jsonData = cache.jsonData
            if (jsonData == null) {
                cache.clear()
                return
            }

            // 1. 内置地图统一为 v2，Gson 直接反序列化，不再做 v1→v2 / v2→v1 的结构转换。
            val data = GSON.fromJson(jsonData, MetroData::class.java)
            val stations = data?.stations
            val lines = data?.lines
            if (data == null || stations == null || stations.isEmpty()
                || lines == null || lines.isEmpty()
            ) {
                throw IllegalArgumentException("地图必须包含站点和线路")
            }
            cache.metroData = data

            // 2. 基础运营参数：缺省值保证旧格式地图也能参与时间计算。
            val keyCity = data.keyCity ?: "未知"
            cache.keyCity = keyCity
            val operationParams = data.operationParams
            if (operationParams != null) {
                cache.avgTransferTime = operationParams.innerTransferTime
                cache.avgStopTime = operationParams.dwellTime
                cache.outStationTransferTime = operationParams.outStationTransferTime
                cache.avgEntryTime = operationParams.entryTime
            } else {
                cache.avgTransferTime = 120.0
                cache.avgStopTime = 45.0
                cache.outStationTransferTime = 300.0
                cache.avgEntryTime = 120.0
            }

            // 3. 解析站点相关：先建立坐标和状态索引，后续图构建与页面查询都复用这些表。
            val stationCoords = HashMap<String, DoubleArray>()
            val stationIndex = HashMap<String, Station>()
            val stationLineStatus = HashMap<String, MutableMap<String, String>>()
            parseStations(stations, stationCoords, stationIndex, stationLineStatus)
            cache.stationCoords = stationCoords
            cache.stationIndex = stationIndex
            cache.stationLineStatusMap = stationLineStatus

            // 换乘规则在 v2 里是根级 transfers，直接展开为站点索引，不再依赖站内内联结构。
            val transferStatus = HashMap<String, MutableMap<String, String>>()
            val specialTransferTimeMap = HashMap<String, Double>()
            val outStationFareModeMap = HashMap<String, String>()
            parseTransfers(data, transferStatus, specialTransferTimeMap, outStationFareModeMap)
            cache.transferStatusMap = transferStatus
            cache.specialTransferTimeMap = specialTransferTimeMap
            cache.outStationFareModeMap = outStationFareModeMap

            // 4. 解析线路相关：方向键是路径图的主键，同时保存线路级和方向级属性。
            val dirStations = HashMap<String, MutableList<String>>()
            val lineNameMap = HashMap<String, String>()
            val lineColorMap = HashMap<String, String>()
            val lineCityMap = HashMap<String, String>()
            val hasLoopMap = HashMap<String, Boolean>()
            val lineTotalLengthMap = HashMap<String, Double>()
            val lineSpecialMap = HashMap<String, Boolean>()
            val lineFareSystemMap = HashMap<String, String>()
            val lineHasFastMap = HashMap<String, Boolean>()
            val lineMaxSpeedMap = HashMap<String, Int>()
            val dirDirectionTypeMap = HashMap<String, String>()
            val dirFutureMap = HashMap<String, Boolean>()
            val lineBrakeMap = HashMap<String, Double>()
            val stationStopTimeMap = HashMap<String, Double>()
            val lineFormationMap = HashMap<String, String>()
            val linePowerKwMap = HashMap<String, Double>()
            val lineTotalLengthWithoutFutureMap = HashMap<String, Double>()
            val hasFutureMap = HashMap<String, Boolean>()
            val lineAllFutureMap = HashMap<String, Boolean>()
            val dirLoopMap = HashMap<String, Boolean>()

            if (data.lines != null) {
                parseLines(
                    lines, keyCity, dirStations, lineNameMap, lineColorMap,
                    lineCityMap, hasLoopMap, lineTotalLengthMap, lineSpecialMap,
                    lineHasFastMap, lineMaxSpeedMap, dirDirectionTypeMap,
                    dirFutureMap, lineBrakeMap, stationStopTimeMap, lineFormationMap, linePowerKwMap,
                    lineTotalLengthWithoutFutureMap, hasFutureMap, lineAllFutureMap, dirLoopMap,
                    lineFareSystemMap
                )
            }

            // 5. 限速规则：把 JSON DTO 转成运行时模型，避免算法层依赖 Gson 映射类。
            val speedLimits = data.speedLimits
            if (speedLimits != null) {
                val cacheSpeedLimits = ArrayList<SpeedLimit>()
                for (sl in speedLimits) {
                    val cacheSl = SpeedLimit()
                    cacheSl.directionKey = sl.directionKey
                    cacheSl.fromStation = sl.fromStation
                    cacheSl.toStation = sl.toStation
                    cacheSl.speedKmh = sl.speedKmh
                    cacheSpeedLimits.add(cacheSl)
                }
                cache.speedLimits = cacheSpeedLimits
            }

            // 6. 存入线路与基础属性到缓存；完成后 MetroGraph 才能安全构建索引。
            cache.stationStopTimeMap = stationStopTimeMap
            cache.dirDirectionTypeMap = dirDirectionTypeMap
            cache.dirStations = dirStations
            cache.lineNameMap = lineNameMap
            cache.lineColorMap = lineColorMap
            cache.lineCityMap = lineCityMap
            cache.hasLoopMap = hasLoopMap
            cache.lineTotalLengthMap = lineTotalLengthMap
            cache.lineSpecialMap = lineSpecialMap
            cache.lineFareSystemMap = lineFareSystemMap
            cache.lineHasFastMap = lineHasFastMap
            cache.lineMaxSpeedMap = lineMaxSpeedMap
            cache.lineBrakeMap = lineBrakeMap
            cache.lineFormationMap = lineFormationMap
            cache.linePowerKwMap = linePowerKwMap
            cache.dirFutureMap = dirFutureMap
            cache.allFutureMap = lineAllFutureMap
            cache.dirLoopMap = dirLoopMap

            // 7. 版本信息
            cache.version = data.version ?: "未知"
            cache.updateDate = data.updateDate ?: "未知"

            // 8. 票价解析：普通分段、线性延伸和特殊线路规则统一交给缓存保存。
            parsePrice(data.price, cache)

            val directionIdMap = buildDirectionIdMap(lines)

            // 9. 拥挤规则 (crowd_rules)：保留原始时段和倍率，查询时再按出发时间匹配。
            val crowdRules = data.crowdRules
            if (crowdRules != null) {
                val rules = ArrayList<CrowdRule>()
                for (cr in crowdRules) {
                    val crId = cr.id
                    val directionKey = (if (crId != null) directionIdMap[crId] else null)
                        ?: cr.directionKey
                    val periods = cr.periods
                    if (periods != null) {
                        for (period in periods) {
                            val rule = CrowdRule()
                            rule.directionKey = directionKey
                            rule.startTime = period.from
                            rule.endTime = period.to
                            rule.factor = period.factor
                            rule.days = period.days
                            rules.add(rule)
                        }
                    } else {
                        val rule = CrowdRule()
                        rule.directionKey = directionKey
                        rule.startTime = cr.startTime
                        rule.endTime = cr.endTime
                        rule.factor = cr.factor
                        rule.days = cr.days
                        rules.add(rule)
                    }
                }
                cache.crowdRules = rules
            }

            // 10. 行车间隔 (headway_rules)：用于估算站台候车时间。
            val headwayRules = data.headwayRules
            if (headwayRules != null) {
                val rules = ArrayList<HeadwayRule>()
                for (hr in headwayRules) {
                    val periods = hr.periods
                    if (periods != null) {
                        for (period in periods) {
                            val rule = HeadwayRule()
                            rule.lineId = hr.id ?: hr.lineId
                            rule.startTime = period.from
                            rule.endTime = period.to
                            rule.intervalSeconds = period.seconds
                            rule.days = period.days
                            rules.add(rule)
                        }
                    } else {
                        val rule = HeadwayRule()
                        rule.lineId = hr.lineId ?: hr.id
                        rule.startTime = hr.startTime
                        rule.endTime = hr.endTime
                        rule.intervalSeconds = hr.intervalSeconds
                        rule.days = hr.days
                        rules.add(rule)
                    }
                }
                cache.headwayRules = rules
            }

            // 11. 运营时间 (open_times)：路径算法据此跳过未营业线路。
            val openTimes = data.openTimes
            if (openTimes != null) {
                val cacheOpenTimes = ArrayList<OpenTimeRule>()
                for (ot in openTimes) {
                    val rule = OpenTimeRule()
                    rule.lineId = ot.lineId
                    rule.startTime = ot.startTime
                    rule.endTime = ot.endTime
                    val days = ot.days
                    rule.days = if (days == null) null else Collections.singletonList(days)
                    cacheOpenTimes.add(rule)
                }
                cache.openTimes = cacheOpenTimes
            }

            // 12. 虚拟换乘 (virtual_transfers) + 异名站出站换乘 (out_station_transfers)：
            // 统一映射为图上的站外步行边，并保留各自的计价方式。
            val virtualTransfers = ArrayList<VirtualTransfer>()
            val dataVirtualTransfers = data.virtualTransfers
            if (dataVirtualTransfers != null) {
                for (vt in dataVirtualTransfers) {
                    val cacheVt = VirtualTransfer()
                    cacheVt.stationA = vt.stationA
                    cacheVt.stationB = vt.stationB
                    cacheVt.timeMinutes = vt.timeMinutes
                    cacheVt.securityCheck = vt.securityCheck
                    cacheVt.viaDirections = vt.viaDirections
                    val futureRemoved = vt.futureRemoved
                    cacheVt.futureRemoved = futureRemoved != null && futureRemoved
                    cacheVt.fareMode = vt.fareMode
                    cacheVt.limitMinutes = vt.limitMinutes
                    cacheVt.mode = vt.mode
                    cacheVt.busLines = vt.busLines
                    cacheVt.note = vt.note
                    val modes = vt.modes
                    if (modes != null) {
                        val modeList = ArrayList<VirtualTransfer.Mode>()
                        for (m in modes) {
                            val cm = VirtualTransfer.Mode()
                            cm.mode = m.mode
                            cm.minutes = m.minutes
                            cm.label = m.label
                            cm.lines = m.lines
                            modeList.add(cm)
                        }
                        cacheVt.modes = modeList
                    }
                    virtualTransfers.add(cacheVt)
                }
            }
            val outStationTransfers = data.outStationTransfers
            if (outStationTransfers != null) {
                for (ot in outStationTransfers) {
                    if (ot == null || ot.stationA == null || ot.stationB == null
                        || ot.stationA == ot.stationB
                    ) {
                        continue
                    }
                    val cacheVt = VirtualTransfer()
                    cacheVt.stationA = ot.stationA
                    cacheVt.stationB = ot.stationB
                    cacheVt.timeMinutes = ot.timeMinutes
                    cacheVt.securityCheck = true
                    cacheVt.fareMode = ot.fareMode
                    virtualTransfers.add(cacheVt)
                }
            }
            cache.virtualTransfers = virtualTransfers

            // 13. 设置其他信息
            cache.hasFutureMap = hasFutureMap
            cache.lineTotalLengthMapWithoutFuture = lineTotalLengthWithoutFutureMap

            // 14. 标记缓存有效
            cache.setCacheValid(true)
        }

        // ======================== Gson 对象转 DataCache 核心转换 ========================

        /**
         * 构建方向id地图。
         *
         * @param lines 线路 参数
         * @return 映射结果
         */
        private fun buildDirectionIdMap(lines: Map<String, Line>?): Map<String, String> {
            val result = HashMap<String, String>()
            if (lines == null) return result
            for ((lineId, line) in lines) {
                val directions = line.direction ?: continue
                for (direction in directions) {
                    val id = direction.id
                    val start = direction.start
                    val end = direction.end
                    if (id != null && start != null && end != null) {
                        result[id] = GraphKeyUtils.makeDirKey(lineId, start, end)
                    }
                }
            }
            return result
        }

        /**
         * 解析 v2 站点数组，填充站点坐标表、站点线路状态与站点索引。
         * 站点身份来自条目自带的 name 字段，不再由外层对象键提供。
         *
         * @param stations          v2 站点数组
         * @param stationCoords     输出：站点坐标表（站点名 → [经度, 纬度]）
         * @param stationIndex      输出：站点对象索引
         * @param stationLineStatus 输出：站点线路状态表（站点名 → (线路ID → 状态)）
         */
        private fun parseStations(
            stations: List<Station>,
            stationCoords: MutableMap<String, DoubleArray>,
            stationIndex: MutableMap<String, Station>,
            stationLineStatus: MutableMap<String, MutableMap<String, String>>
        ) {
            for (st in stations) {
                val name = st?.name
                if (name == null || name.isEmpty()) continue
                if (!stationIndex.containsKey(name)) stationIndex[name] = st
                if (!stationLineStatus.containsKey(name)) stationLineStatus[name] = HashMap()
                stationCoords[name] = doubleArrayOf(st.lon, st.lat)

                val stLines = st.lines
                if (stLines != null) {
                    val lineStatusMap = HashMap<String, String>()
                    for (sl in stLines) {
                        val slId = sl?.id
                        if (slId == null) continue
                        lineStatusMap[slId] = sl.status ?: "operating"
                    }
                    stationLineStatus[name] = lineStatusMap
                }
            }
        }

        /** 站内换乘类型 id 在 transfer_types 缺失时应视为可通行（OPERATING）。 */
        private fun isInStationTransferType(id: String?): Boolean {
            return "SAME".equals(id, ignoreCase = true) || "HALL".equals(id, ignoreCase = true) ||
                "STAIR".equals(id, ignoreCase = true) || "CHANNEL".equals(id, ignoreCase = true) ||
                "CHANNEL_LONG".equals(id, ignoreCase = true) || "OPERATING".equals(id, ignoreCase = true)
        }

        /**
         * 把 v2 根级 transfers 展开成运行时换乘索引。状态取 transfer_types 的 status
         * （缺省用类型 id），耗时取规则自带 time，缺省回落到换乘类型的 time；
         * 特殊耗时同时登记正反两个方向。
         */
        private fun parseTransfers(
            data: MetroData,
            transferStatus: MutableMap<String, MutableMap<String, String>>,
            specialTransferTimeMap: MutableMap<String, Double>,
            outStationFareModeMap: MutableMap<String, String>
        ) {
            val transfers = data.transfers ?: return
            val types = HashMap<String, TransferType>()
            val transferTypes = data.transferTypes
            if (transferTypes != null) {
                for (type in transferTypes) {
                    val typeId = type?.id
                    if (type != null && typeId != null) types[typeId] = type
                }
            }
            for (tr in transfers) {
                val station = tr?.station
                val from = tr?.from
                val to = tr?.to
                if (station == null || from == null || to == null) continue
                val trType = tr.type
                val type = if (trType != null) types[trType] else null
                val typeStatus = type?.status
                val status: String? = if (typeStatus != null) typeStatus else trType
                val baseStatus = if (status == null || isInStationTransferType(status)) {
                    "OPERATING"
                } else {
                    status
                }
                val normStatus = baseStatus.lowercase(Locale.ROOT)
                // 换乘状态与计价方式按线路 ID 字典序建键，保证正反查询命中同一条规则
                val key = if (from.compareTo(to) < 0) "$from|$to" else "$to|$from"
                transferStatus.getOrPut(station) { HashMap() }[key] = normStatus

                val time = if (tr.time > 0) tr.time else (type?.time ?: 0.0)
                if (time > 0) {
                    specialTransferTimeMap["$station|$key"] = time
                    specialTransferTimeMap["$station|$to|$from"] = time
                }
                if ("out_station" == normStatus) {
                    val mode = tr.fareMode ?: "continuous"
                    outStationFareModeMap["$station|$key"] = mode
                }
            }
        }

        /**
         * 解析线路数据，填充方向站点列表、线路属性表以及方向级属性表。
         *
         * <p>遍历每条线路的所有方向，提取以下信息：</p>
         * <ul>
         *   <li>方向站点列表（方向键 → 站点名列表）</li>
         *   <li>线路级属性：名称、颜色、城市、环线、快车、最大速度等</li>
         *   <li>方向级属性：方向类型、未来标记、环线标记等</li>
         *   <li>线路距离：通过去重边计算总长度（含/不含未来方向）</li>
         * </ul>
         *
         * @param lines                          JSON 解析出的线路集合（线路ID → Line）
         * @param keyCity                        默认城市（key_city）
         * @param dirStations                    输出：方向站点表（方向键 → 站点名列表）
         * @param lineNameMap                    输出：线路显示名称表（线路ID → 名称）
         * @param lineColorMap                   输出：线路颜色表（线路ID → #RRGGBB）
         * @param lineCityMap                    输出：线路所属城市表（线路ID → 城市名）
         * @param hasLoopMap                     输出：线路是否有环线（线路ID → boolean）
         * @param lineTotalLengthMap             输出：线路总长度表（线路ID → 公里数）
         * @param lineSpecialMap                 输出：线路是否为特殊线路（线路ID → boolean）
         * @param lineHasFastMap                 输出：线路是否有快车（线路ID → boolean）
         * @param lineMaxSpeedMap                输出：线路最高速度表（线路ID → km/h）
         * @param dirDirectionTypeMap            输出：方向类型表（方向键 → 类型字符串）
         * @param dirFutureMap                   输出：方向未来状态表（方向键 → isFuture）
         * @param lineBrakeMap                   输出：线路制动加速度表（线路ID → m/s²）
         * @param stationStopTimeMap             输出：站点停站时间表（站点名|方向键 → 秒）
         * @param lineFormationMap               输出：线路编组表（线路ID → 编组类型如"6B"）
         * @param linePowerKwMap                 输出：线路功率表（线路ID → kW）
         * @param lineTotalLengthWithoutFutureMap 输出：不含未来站点的线路长度表（线路ID → 公里数）
         * @param hasFutureMap                   输出：线路是否包含未来方向（线路ID → boolean）
         * @param lineAllFutureMap               输出：线路是否全为未来方向（线路ID → boolean）
         * @param dirLoopMap                     输出：方向环线标记（方向键 → isLoop）
         */
        private fun parseLines(
            lines: Map<String, Line>,
            keyCity: String,
            dirStations: MutableMap<String, MutableList<String>>,
            lineNameMap: MutableMap<String, String>,
            lineColorMap: MutableMap<String, String>,
            lineCityMap: MutableMap<String, String>,
            hasLoopMap: MutableMap<String, Boolean>,
            lineTotalLengthMap: MutableMap<String, Double>,
            lineSpecialMap: MutableMap<String, Boolean>,
            lineHasFastMap: MutableMap<String, Boolean>,
            lineMaxSpeedMap: MutableMap<String, Int>,
            dirDirectionTypeMap: MutableMap<String, String>,
            dirFutureMap: MutableMap<String, Boolean>,
            lineBrakeMap: MutableMap<String, Double>,
            stationStopTimeMap: MutableMap<String, Double>,
            lineFormationMap: MutableMap<String, String>,
            linePowerKwMap: MutableMap<String, Double>,
            lineTotalLengthWithoutFutureMap: MutableMap<String, Double>,
            hasFutureMap: MutableMap<String, Boolean>,
            lineAllFutureMap: MutableMap<String, Boolean>,
            dirLoopMap: MutableMap<String, Boolean>,
            lineFareSystemMap: MutableMap<String, String>
        ) {
            for ((lineId, line) in lines) {
                var allFuture = true

                // 性能参数
                if (line.powerKw > 0) linePowerKwMap[lineId] = line.powerKw
                if (line.brake > 0) lineBrakeMap[lineId] = line.brake

                val city = line.city ?: keyCity
                val baseName = TextMatchUtils.cleanLineDisplayName(line.name ?: lineId) ?: lineId
                var color = line.color ?: "#999999"
                if (!color.startsWith("#")) color = "#$color"
                // 客场城市的线路加城市前缀便于区分；但数据里的 name 若已自带城市名
                // （如东莞1号线），再拼就会变成东莞东莞1号线，所以先判一次。
                val displayName = if (city == keyCity || baseName.startsWith(city)) {
                    baseName
                } else {
                    city + baseName
                }

                lineMaxSpeedMap[lineId] = line.maxspeed
                lineNameMap[lineId] = displayName
                lineColorMap[lineId] = color
                lineCityMap[lineId] = city

                lineSpecialMap[lineId] = line.special
                // 计价系统：缺省 metro（根级阶梯），城际/市域/有轨电车各自一套，互不合并
                val fareSystem = line.fareSystem
                lineFareSystemMap[lineId] = if (fareSystem == null || fareSystem.isEmpty()) {
                    "metro"
                } else {
                    fareSystem
                }
                val formation = line.formation
                if (formation != null && formation.isNotEmpty()) {
                    lineFormationMap[lineId] = formation.joinToString(" / ")
                }

                // ---- 方向遍历 & 长度计算合并 ----
                val directions = line.direction
                if (directions != null) {
                    var hasLoop = false
                    var hasFast = false
                    var hasFuture = false

                    // 用于去重边（总长度 & 不含未来方向长度）
                    val edgeSetAll = HashSet<String>()
                    val edgeSetWithoutFuture = HashSet<String>()
                    var totalLengthAll = 0.0
                    var totalLengthWithoutFuture = 0.0

                    for (dir in directions) {
                        if (dir.isFast) {
                            hasFast = true
                            continue // 快车不计入长度
                        }

                        val start = dir.start
                        val end = dir.end
                        if (start == null || start.isEmpty() || end == null || end.isEmpty()) {
                            continue
                        }
                        val dirKey = GraphKeyUtils.makeDirKey(lineId, start, end)

                        // 未来标记
                        if (dir.isFuture) hasFuture = true else allFuture = false
                        dirFutureMap[dirKey] = dir.isFuture

                        if (dir.isLoop) {
                            hasLoop = true
                            dirLoopMap[dirKey] = true
                            val directionType = dir.directionType
                            if (directionType != null && directionType.isNotEmpty()) {
                                dirDirectionTypeMap[dirKey] = directionType
                            }
                        } else {
                            dirLoopMap[dirKey] = false
                        }

                        // 站点列表 & 停站时间 & 距离累加
                        val stationNames = ArrayList<String>()
                        val dirStationList = dir.station
                        if (dirStationList != null) {
                            val size = dirStationList.size
                            for (i in 0 until size) {
                                val ds: DirectionStation = dirStationList[i]
                                val name = ds.name.orEmpty()
                                stationNames.add(name)
                                val dwellTime = ds.dwellTime
                                if (dwellTime != null && dwellTime > 0) {
                                    stationStopTimeMap["$name|$dirKey"] = dwellTime
                                }

                                // 计算边长（去重）
                                if (i < size - 1) {
                                    val nextName = dirStationList[i + 1].name.orEmpty()
                                    val dist = ds.next ?: 0.0
                                    val key = if (name.compareTo(nextName) < 0) {
                                        "$name|$nextName"
                                    } else {
                                        "$nextName|$name"
                                    }
                                    // 未来视图不含将撤销方向，所以这类方向只进现在里程
                                    if (!dir.isFutureRemoved && edgeSetAll.add(key)) {
                                        totalLengthAll += dist
                                    }
                                    if (!dir.isFuture && edgeSetWithoutFuture.add(key)) {
                                        totalLengthWithoutFuture += dist
                                    }
                                } else if (dir.isLoop) {
                                    // 环线闭合边
                                    val firstName = dirStationList[0].name.orEmpty()
                                    val dist = ds.next ?: 0.0
                                    val key = if (name.compareTo(firstName) < 0) {
                                        "$name|$firstName"
                                    } else {
                                        "$firstName|$name"
                                    }
                                    if (!dir.isFutureRemoved && edgeSetAll.add(key)) {
                                        totalLengthAll += dist
                                    }
                                    if (!dir.isFuture && edgeSetWithoutFuture.add(key)) {
                                        totalLengthWithoutFuture += dist
                                    }
                                }
                            }
                        }
                        dirStations[dirKey] = stationNames
                    }

                    // 线路级属性
                    hasLoopMap[lineId] = hasLoop
                    lineHasFastMap[lineId] = hasFast
                    lineAllFutureMap[lineId] = allFuture

                    // 存储长度结果
                    lineTotalLengthMap[lineId] = totalLengthAll
                    lineTotalLengthWithoutFutureMap[lineId] = totalLengthWithoutFuture
                    hasFutureMap[lineId] = hasFuture
                }
            }
        }

        // ======================== 票价解析 ========================

        /**
         * 解析票价数据并填充缓存。
         *
         * <p>处理票价体系中的四个核心部分：</p>
         * <ul>
         *   <li><b>计价类型</b>（pricingType）：如 "distance" 按里程计价</li>
         *   <li><b>阶梯区间</b>（segments）：里程范围与对应的票价</li>
         *   <li><b>线性扩展</b>（linearExtension）：超出阶梯上限后的线性计价规则</li>
         *   <li><b>特殊线路规则</b>（specialLines）：特定线路的附加费或独立计价规则</li>
         * </ul>
         * <p>还会设置票价封顶（fareCap）和默认票价（defaultFare）。</p>
         *
         * @param price JSON 解析出的票价对象（可为 null）
         * @param cache 全局数据缓存实例
         */
        private fun parsePrice(price: Price?, cache: DataCache) {
            if (price == null) {
                cache.fareSegments = null
                cache.specialLineRules = null
                cache.defaultFare = null
                return
            }

            cache.pricingType = price.pricingType ?: "distance"

            // 阶梯区间
            val priceSegments = price.segments
            if (priceSegments != null) {
                val segments = ArrayList<FareSegment>()
                for (fs in priceSegments) {
                    val cacheFs = FareSegment()
                    cacheFs.rangeStart = fs.rangeStart
                    cacheFs.rangeEnd = fs.rangeEnd
                    cacheFs.fare = fs.fare
                    segments.add(cacheFs)
                }
                cache.fareSegments = segments
            }

            // 线性扩展
            val priceLinearExtension = price.linearExtension
            if (priceLinearExtension != null) {
                val le = LinearExtension()
                le.threshold = priceLinearExtension.threshold
                le.baseFare = priceLinearExtension.baseFare
                le.ratePerKm = priceLinearExtension.ratePerKm
                cache.linearExtension = le
            }

            // 特殊线路规则
            val specialLines = price.specialLines
            if (specialLines != null) {
                val rules = ArrayList<SpecialLineRule>()
                for (sp in specialLines) {
                    val rule = SpecialLineRule()
                    rule.lineId = sp.line
                    val line = sp.line
                    rule.useLines = if (line == null) null else Collections.singletonList(line)
                    rule.all = if (sp.all) sp.fare else null
                    rule.defaultFare = if (sp.all) sp.fare else null
                    val segment = sp.segment
                    if (segment != null) {
                        val surchargeList = ArrayList<Surcharge>()
                        val surcharge = Surcharge()
                        surcharge.node_a = segment.from
                        surcharge.node_b = segment.to
                        surcharge.price = sp.fare
                        surchargeList.add(surcharge)
                        rule.surcharge = surchargeList
                    }
                    rules.add(rule)
                }
                cache.specialLineRules = rules
            }

            cache.fareCap = price.fareCap
            cache.defaultFare = price.defaultFare

            // ---- 计价系统 ----
            // metro 永远存在，直接继承根级 price.segments / linearExtension；
            // 其余系统来自 price.systems。跨系统默认不合并（各自收起步价）。
            val systems = LinkedHashMap<String, FareSystemRule>()
            val metro = FareSystemRule()
            metro.id = "metro"
            metro.name = "城市轨道交通"
            metro.mode = "ladder"
            metro.inherited = true
            metro.combine = true
            metro.defaultFare = price.defaultFare
            metro.note = "按里程阶梯计价，全网合并计费"
            systems["metro"] = metro
            val priceSystems = price.systems
            if (priceSystems != null) {
                for (fs in priceSystems) {
                    val fsId = fs?.id
                    if (fsId == null || fsId.isEmpty()) continue
                    if ("metro" == fsId) continue // metro 以根级为准
                    val rule = FareSystemRule()
                    rule.id = fsId
                    rule.name = fs.name ?: fsId
                    rule.mode = fs.mode ?: "ladder"
                    rule.baseFare = fs.baseFare
                    rule.ratePerKm = fs.ratePerKm
                    rule.minFare = fs.minFare
                    rule.roundTo = fs.roundTo
                    val combine = fs.combine
                    rule.combine = combine == null || combine
                    rule.defaultFare = fs.defaultFare
                    rule.note = fs.note
                    val fsSegments = fs.segments
                    if (fsSegments != null) {
                        val segs = ArrayList<FareSegment>()
                        for (fseg in fsSegments) {
                            val cf = FareSegment()
                            cf.rangeStart = fseg.rangeStart
                            cf.rangeEnd = fseg.rangeEnd
                            cf.fare = fseg.fare
                            segs.add(cf)
                        }
                        rule.segments = segs
                    }
                    // 阶梯尾端之后的线性延伸：北京市郊铁路32 公里以上每公里 0.05 元。
                    // 漏拷会导致超过 32 公里后票价被截在尾部阶梯（6 元）不再增长。
                    val fsLinearExtension = fs.linearExtension
                    if (fsLinearExtension != null) {
                        val le = LinearExtension()
                        le.threshold = fsLinearExtension.threshold
                        le.baseFare = fsLinearExtension.baseFare
                        le.ratePerKm = fsLinearExtension.ratePerKm
                        rule.linearExtension = le
                    }
                    systems[fsId] = rule
                }
            }
            cache.fareSystems = systems
            cache.isMergeAcrossSystems = price.mergeAcrossSystems == true
        }
    }
}
