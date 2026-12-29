package com.rabbitc.subway.data

import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.data.json.Station
import com.rabbitc.subway.data.parse.CrowdRule
import com.rabbitc.subway.data.parse.FareSegment
import com.rabbitc.subway.data.parse.FareSystemRule
import com.rabbitc.subway.data.parse.HeadwayRule
import com.rabbitc.subway.data.parse.LinearExtension
import com.rabbitc.subway.data.parse.OpenTimeRule
import com.rabbitc.subway.data.parse.SpecialLineRule
import com.rabbitc.subway.data.parse.SpeedLimit
import com.rabbitc.subway.data.parse.VirtualTransfer

/**
 * 全局数据缓存单例，用于存储原始 JSON 字符串及其解析后的结构化数据。
 * <p>
 * 采用线程安全的懒加载单例模式（静态内部类），所有数据通过 getter/setter 访问，
 * 关键写操作通过 {@code synchronized} 保证线程安全。
 * </p>
 */
class DataCache private constructor() {

    // ========================= 单例实现 =========================

    /**
     * holder。
     */
    private object Holder {
        val INSTANCE = DataCache()
    }

    companion object {
        /** 返回进程内唯一的全局数据缓存实例。 */
        @JvmStatic
        fun getInstance(): DataCache = Holder.INSTANCE
    }

    // ========================= 原始数据 =========================
    @get:Synchronized
    @set:Synchronized
    var jsonData: String? = null

    // ========================= 解析后的数据 =========================
    @get:Synchronized
    @set:Synchronized
    var stationCoords: MutableMap<String, DoubleArray>? = null

    @get:Synchronized
    @set:Synchronized
    var dirStations: MutableMap<String, MutableList<String>>? = null

    @get:Synchronized
    @set:Synchronized
    var lineNameMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var lineColorMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var lineCityMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var hasLoopMap: MutableMap<String, Boolean>? = null

    @get:Synchronized
    @set:Synchronized
    var keyCity: String? = null

    @get:Synchronized
    @set:Synchronized
    var lineTotalLengthMap: MutableMap<String, Double>? = null

    @get:Synchronized
    @set:Synchronized
    var lineSpecialMap: MutableMap<String, Boolean>? = null

    @get:Synchronized
    @set:Synchronized
    var lineHasFastMap: MutableMap<String, Boolean>? = null

    @get:Synchronized
    @set:Synchronized
    var lineMaxSpeedMap: MutableMap<String, Int>? = null

    @get:Synchronized
    @set:Synchronized
    var dirDirectionTypeMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var stationLineStatusMap: MutableMap<String, MutableMap<String, String>>? = null

    @get:Synchronized
    @set:Synchronized
    var transferStatusMap: MutableMap<String, MutableMap<String, String>>? = null

    @get:Synchronized
    @set:Synchronized
    var specialTransferTimeMap: MutableMap<String, Double>? = null

    // 双时间轴口径：is_future 与 is_future_removed 互斥；建图、里程、线路标签、地图渲染必须同口径
    @get:Synchronized
    @set:Synchronized
    var dirFutureMap: MutableMap<String, Boolean>? = null

    @get:Synchronized
    @set:Synchronized
    var dirLoopMap: MutableMap<String, Boolean>? = null

    var hasFutureMap: MutableMap<String, Boolean>? = null

    var allFutureMap: MutableMap<String, Boolean>? = null

    @get:Synchronized
    @set:Synchronized
    var lineBrakeMap: MutableMap<String, Double>? = null

    @get:Synchronized
    @set:Synchronized
    var stationStopTimeMap: MutableMap<String, Double>? = null

    var lineTotalLengthMapWithoutFuture: MutableMap<String, Double>? = null

    // 这些是列车运行之外的附加耗时默认值，UI 读数与算法共用，改前先确认回归基线
    @get:Synchronized
    @set:Synchronized
    var avgTransferTime: Double = 120.0

    @get:Synchronized
    @set:Synchronized
    var avgStopTime: Double = 45.0

    @get:Synchronized
    @set:Synchronized
    var outStationTransferTime: Double = 300.0

    @get:Synchronized
    @set:Synchronized
    var avgEntryTime: Double = 120.0

    @get:Synchronized
    @set:Synchronized
    var pricingType: String? = null

    @get:Synchronized
    @set:Synchronized
    var fareSegments: MutableList<FareSegment>? = null

    @get:Synchronized
    @set:Synchronized
    var linearExtension: LinearExtension? = null

    @get:Synchronized
    @set:Synchronized
    var specialLineRules: MutableList<SpecialLineRule>? = null

    /** 计价系统：systemId -> 规则。默认只有 metro（继承根级 price.segments） */
    @get:Synchronized
    @set:Synchronized
    var fareSystems: MutableMap<String, FareSystemRule>? = null

    /** lineId -> systemId，缺省 "metro" */
    @get:Synchronized
    @set:Synchronized
    var lineFareSystemMap: MutableMap<String, String>? = null

    /** 是否允许跨系统合并计价，默认 false（各系统隔离，各自收起步价） */
    @get:Synchronized
    @set:Synchronized
    var isMergeAcrossSystems: Boolean = false

    @get:Synchronized
    @set:Synchronized
    var defaultFare: Double? = null

    @get:Synchronized
    @set:Synchronized
    var version: String? = null

    @get:Synchronized
    @set:Synchronized
    var updateDate: String? = null

    @get:Synchronized
    @set:Synchronized
    var cachedBatchData: MutableList<StationValue>? = null

    @get:Synchronized
    @set:Synchronized
    var cachedStartStation: String? = null

    @get:Synchronized
    @set:Synchronized
    var speedLimits: MutableList<SpeedLimit>? = null

    @get:Synchronized
    @set:Synchronized
    var headwayRules: MutableList<HeadwayRule>? = null

    @get:Synchronized
    @set:Synchronized
    var crowdRules: MutableList<CrowdRule>? = null

    @get:Synchronized
    @set:Synchronized
    var lineFormationMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var linePowerKwMap: MutableMap<String, Double>? = null

    @get:Synchronized
    @set:Synchronized
    var defaultBoardTime: Double = 3.0

    @get:Synchronized
    @set:Synchronized
    var openTimes: MutableList<OpenTimeRule>? = null

    @get:Synchronized
    @set:Synchronized
    var virtualTransfers: MutableList<VirtualTransfer>? = null

    /** 同站出站换乘计价方式："站名|线路A|线路B" -> "continuous" / "split" */
    @get:Synchronized
    @set:Synchronized
    var outStationFareModeMap: MutableMap<String, String>? = null

    @get:Synchronized
    @set:Synchronized
    var fareCap: Double = 0.0

    var metroData: MetroData? = null

    @get:Synchronized
    @set:Synchronized
    var stationIndex: MutableMap<String, Station>? = null

    // ========================= 缓存有效性标记 =========================
    @Volatile
    private var cacheValid = false

    // ========================= 清理与状态 =========================

    /** 清空原始数据、解析结果和计算缓存，并恢复默认参数。 */
    @Synchronized
    fun clear() {
        // 清空时同步复位全部派生映射，避免切城市后残留旧图数据
        jsonData = null
        stationCoords = null
        dirStations = null
        lineNameMap = null
        lineColorMap = null
        lineCityMap = null
        hasLoopMap = null
        keyCity = null
        lineTotalLengthMap = null
        lineSpecialMap = null
        transferStatusMap = null
        stationLineStatusMap = null
        specialTransferTimeMap = null
        avgTransferTime = 120.0
        avgStopTime = 45.0
        outStationTransferTime = 300.0
        pricingType = null
        fareSegments = null
        linearExtension = null
        specialLineRules = null
        fareSystems = null
        lineFareSystemMap = null
        isMergeAcrossSystems = false
        defaultFare = null
        cachedBatchData = null
        cachedStartStation = null
        lineHasFastMap = null
        lineMaxSpeedMap = null
        dirDirectionTypeMap = null
        dirFutureMap = null
        lineTotalLengthMapWithoutFuture = null
        hasFutureMap = null
        avgEntryTime = 120.0
        lineBrakeMap = null
        stationStopTimeMap = null
        defaultBoardTime = 3.0
        headwayRules = null
        crowdRules = null
        lineFormationMap = null
        linePowerKwMap = null
        openTimes = null
        virtualTransfers = null
        outStationFareModeMap = null
        allFutureMap = null
        metroData = null
        stationIndex = null
        cacheValid = false
    }

    /** 判断缓存是否具备可供页面和算法使用的完整原始数据。 */
    val isCacheValid: Boolean
        get() = cacheValid && jsonData != null

    @Synchronized
    fun setCacheValid(cacheValid: Boolean) {
        this.cacheValid = cacheValid
    }

    /** 某条线所属的计价系统 id，缺省 metro */
    @Synchronized
    fun getFareSystemId(lineId: String?): String {
        val map = lineFareSystemMap
        if (map == null || lineId == null) return "metro"
        val v = map[lineId]
        return if (v == null || v.isEmpty()) "metro" else v
    }

    /** 取某系统的规则；metro 或未配置时返回 null（调用方走根级阶梯） */
    @Synchronized
    fun getFareSystem(systemId: String?): FareSystemRule? {
        val systems = fareSystems
        if (systems == null || systemId == null) return null
        return systems[systemId]
    }
}
