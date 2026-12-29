package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.appcompat.app.AlertDialog
import com.rabbitc.subway.R
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DisplayItem
import com.rabbitc.subway.data.LineDirection
import com.rabbitc.subway.data.parse.OpenTimeRule
import com.rabbitc.subway.data.TransferLineInfo
import com.rabbitc.subway.data.parse.HeadwayRule
import com.rabbitc.subway.data.json.Direction
import com.rabbitc.subway.data.json.DirectionStation
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.Station
import com.rabbitc.subway.listener.OnStationActionListener
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.DayOfWeekUtils
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.GraphicsViewUtils
import com.rabbitc.subway.utils.LineTagUtils
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.TextMatchUtils
import com.rabbitc.subway.utils.WidgetUtils
import com.rabbitc.subway.view.LineMapView
import com.rabbitc.subway.widget.DragTipView
import com.rabbitc.subway.widget.FlowLayout
import com.rabbitc.subway.widget.StartEndBar
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Collections
import java.util.Comparator
import java.util.Date
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import java.util.Objects

/**
 * 展示某条线路的详细信息，包括基本信息、标签、站点列表及换乘信息，
 * 并内置线路示意图（LineMapView）。
 */
class DirectionInfoActivity : BaseActivity() {

    // ---------- 常量 ----------
    companion object {
        const val EXTRA_LINE_ID = "line_id"
        private const val REQUEST_LINE_DETAIL = 200
    }

    // ---------- 视图控件 ----------
    private var tvLineName: TextView? = null
    private var tvCity: TextView? = null
    private var tvFormation: TextView? = null
    private var tvOpenYear: TextView? = null
    private var tvMaxSpeed: TextView? = null
    private var tvOpenTimes: TextView? = null
    private var tvPower: TextView? = null
    private var tvBrake: TextView? = null
    private var tvSpeedLimits: TextView? = null
    private var tvVirtualTransfer: TextView? = null
    private var tvCurrentCrowd: TextView? = null
    private var tvMaxCrowd: TextView? = null
    private var tvMinCrowd: TextView? = null
    private var tvCurrentHeadway: TextView? = null
    private var tvMaxHeadway: TextView? = null
    private var tvMinHeadway: TextView? = null
    private var tvShortTurnCount: TextView? = null
    private var tvCurrentLength: TextView? = null
    private var tvFutureLength: TextView? = null
    private var tvCurrentDirection: TextView? = null
    private var tvDirectionStationCount: TextView? = null
    private var tvStationSampleCount: TextView? = null
    private var listViewStations: ListView? = null
    private var mapContainer: FrameLayout? = null
    private var lineTagsContainer: ViewGroup? = null
    private var tvLink: LinearLayout? = null
    private var directionSelectorCard: View? = null
    private var directionChipContainer: FlowLayout? = null
    private var selectedDirectionIndex = 0

    // ---------- 数据 ----------
    private lateinit var selectedLineId: String
    private var selectedLineDisplayName: String? = null
    private var startStation: String? = null
    private var endStation: String? = null
    private val fastStations: MutableSet<String> = HashSet()
    private var mLineColor = 0 // 存放线路颜色，供后台线程计算使用
    /** 环线基准方向：反方向展示时直接反转它的站序，避免有些线路数据没反转。 */
    private var mLoopBaseDirId: String? = null
    private var mLoopBaseStations: List<DirectionStation>? = null
    private var lineMapView: LineMapView? = null
    private var startEndBar: StartEndBar? = null
    private var tipBubble: DragTipView? = null

    /** 站名 → 当前时间轴下停靠该站的线路 ID；换乘标签用它做时间轴过滤。 */
    private var stationVisibleLines: Map<String, Set<String>>? = null
    /** 上面那张索引是按哪个时间轴算的，模式切换后要重建。 */
    private var stationVisibleLinesFutureMode = false

    // ---------- 生命周期 ----------

    /**
     * 数据就绪后加载并展示线路详细信息。
     *
     * <p>依次执行以下步骤：
     * <ol>
     *   <li>初始化视图和起终点显示</li>
     *   <li>在主线程极速渲染线路头部基本信息（名称、城市、编组、开通时间等）</li>
     *   <li>后台计算复杂的站点列表、运营时间、发车间隔、拥挤度、技术参数、限速区间和虚拟换乘</li>
     *   <li>根据计算结果刷新 UI 并绘制线路示意图</li>
     * </ol>
     *
     * @param savedInstanceState 保存的实例状态
     */
    protected override fun onDataReady(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_direction_info)

        startStation = intent.getStringExtra("start_station")
        endStation = intent.getStringExtra("end_station")

        initViews()
        updateStartEndDisplay()

        val lineIdExtra = intent.getStringExtra(EXTRA_LINE_ID)
        if (lineIdExtra == null) {
            Toast.makeText(this, "未指定线路", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        selectedLineId = lineIdExtra

        val cache = DataCache.getInstance()
        if (!cache.isCacheValid) {
            Toast.makeText(this, "数据未加载", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        try {
            // 1. 主线程极速渲染头部信息
            loadBasicLineInfo()

            // 2. 执行复杂的列表构建与规则计算
            val result = buildComplexDisplayListInBackground()
            applyResultToUI(result)
            setupMap()
        } catch (e: Exception) {
            Log.e("ERROR", "加载地铁数据失败", e)
            Toast.makeText(this, "数据加载失败，请检查文件格式", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // ---------- 初始化视图 ----------
    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        tvLineName = findViewById(R.id.tvLineName)
        tvCity = findViewById(R.id.tvCity)
        tvFormation = findViewById(R.id.tvFormation)
        tvOpenYear = findViewById(R.id.tvOpenYear)
        tvLink = findViewById(R.id.tvLink)
        tvFutureLength = findViewById(R.id.tvFutureLength)
        tvCurrentLength = findViewById(R.id.tvCurrentLength)
        listViewStations = findViewById(R.id.listViewStations)
        tvMaxSpeed = findViewById(R.id.tvMaxSpeed)
        tvShortTurnCount = findViewById(R.id.tvShortTurnCount)
        mapContainer = findViewById(R.id.mapContainer)
        lineTagsContainer = findViewById(R.id.lineTagsContainer)
        tvOpenTimes = findViewById(R.id.tvOpenTimes)
        tvPower = findViewById(R.id.tvPower)
        tvBrake = findViewById(R.id.tvBrake)
        tvSpeedLimits = findViewById(R.id.tvSpeedLimits)
        tvVirtualTransfer = findViewById(R.id.tvVirtualTransfer)
        tvCurrentCrowd = findViewById(R.id.tvCurrentCrowd)
        tvMaxCrowd = findViewById(R.id.tvMaxCrowd)
        tvMinCrowd = findViewById(R.id.tvMinCrowd)
        tvCurrentHeadway = findViewById(R.id.tvCurrentHeadway)
        tvMaxHeadway = findViewById(R.id.tvMaxHeadway)
        tvMinHeadway = findViewById(R.id.tvMinHeadway)
        startEndBar = findViewById(R.id.startEndBar)
        startEndBar?.setOnStartEndClickListener { finish() }
        // 起终点行取消，改为可拖动的悬浮 Tip；点击浮球时 Toast 提示起终点
        tipBubble = findViewById(R.id.tipBubble)
        tipBubble?.setOnTipClickListener { showStartEndTip() }
        directionSelectorCard = findViewById(R.id.directionSelectorCard)
        directionChipContainer = findViewById(R.id.directionChipContainer)

        // 设计稿 09 新增：方向级信息与瓷片容器
        tvCurrentDirection = findViewById(R.id.tvCurrentDirection)
        tvDirectionStationCount = findViewById(R.id.tvDirectionStationCount)
        tvStationSampleCount = findViewById(R.id.tvStationSampleCount)
    }

    /**
     * 更新路线起终点显示。
     */
    private fun updateStartEndDisplay() {
        // 起终点不再占标题栏下面一整行，只由可拖动的悬浮 Tip 承载：
        // 两端都没设置时连悬浮球也不显示；设置了任一端才浮出来。
        val hasAny = startStation != null || endStation != null
        tipBubble?.visibility = if (hasAny) View.VISIBLE else View.GONE
    }

    /** 点击悬浮球时的 Toast：起点 / 终点（哪端没设置就不提哪端）。 */
    private fun showStartEndTip() {
        val message: String
        if (startStation != null && endStation != null) {
            message = startStation + " → " + endStation
        } else if (startStation != null) {
            message = "起点：" + startStation
        } else if (endStation != null) {
            message = "终点：" + endStation
        } else {
            message = "尚未设置起终点"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ========== 1. 仅做基础信息展示（在主线程执行） ==========
    /**
     * 加载basic线路信息。
     */
    @SuppressLint("SetTextI18n", "DefaultLocale")
    private fun loadBasicLineInfo() {
        val cache = DataCache.getInstance()
        val metroData = cache.metroData ?: return
        val linesObj = metroData.lines
        if (linesObj == null || !linesObj.containsKey(selectedLineId)) return

        val lineInfo = linesObj[selectedLineId] ?: return
        val keyCity = cache.keyCity

        val lineName = lineInfo.name
        val baseName = TextMatchUtils.cleanLineDisplayName(
            lineName ?: selectedLineId) ?: selectedLineId
        // ⚠️ 默认城市的线路 city 字段是空串（不是 null），必须把空串也回退到 keyCity，
        // 否则所属城市瓷片显示空白、线路名也看不出归属（用户反馈：广州地铁本城线路不显示城市）
        val lineCity = lineInfo.city
        val city = if (lineCity != null && lineCity.isNotEmpty()) lineCity else keyCity
        val formationList = lineInfo.formation
        val formation = if (formationList != null && formationList.isNotEmpty())
            formationList.joinToString(" / ") else "未知"
        val openYearInt = lineInfo.openYear
        val openYear = if (openYearInt > 0) openYearInt.toString() else "未知"
        val maxSpeed = lineInfo.maxspeed

        // 线路名一律带城市前缀：默认城市线路也要能看出归属（如上海2号线、佛山广佛线），
        // 只有 city.equals(keyCity) 时才不加前缀的老写法会让本城线路看起来没有所属城市
        var displayBase = baseName
        if (city != null && city.isNotEmpty() && !baseName.contains(city)) {
            displayBase = city + baseName
        }
        selectedLineDisplayName = displayBase
        var colorStr = lineInfo.color ?: "#999999"
        if (!colorStr.startsWith("#")) colorStr = "#$colorStr"
        mLineColor = Color.parseColor(colorStr)

        // 设计稿 09 的瓷片只显示值，标签由 XML 定义，Java 不再拼标签：前缀
        tvLineName?.text = selectedLineDisplayName
        tvCity?.text = city
        tvFormation?.text = formation
        tvOpenYear?.text = openYear
        tvMaxSpeed?.text = if (maxSpeed > 0) "$maxSpeed km/h" else "未知"

        // 计算小交路数量：按当前时间轴可见的方向统计（未来模式下支线撤销的线路不再算交路）
        val shortTurnSets = LineTagUtils.shortTurnStationSets(
            LineTagUtils.visibleDirections(lineInfo))
        tvShortTurnCount?.text = if (shortTurnSets.size > 0) shortTurnSets.size.toString() + " 条" else "无"

        setupTagsAndLink(lineInfo, cache, baseName)

        val curLen = cache.lineTotalLengthMapWithoutFuture?.get(selectedLineId)
        val futureLenMap = cache.lineTotalLengthMap
        val futureLen = futureLenMap?.get(selectedLineId)
        val futureMode = FutureMode.isEnabled()

        // 线路总长度永远跟随当前时间轴：现在模式给现在的里程，未来模式给未来（含撤销）的里程。
        val shownLen = if (futureMode)
            (futureLen ?: 0.0)
        else
            (curLen ?: 0.0)
        tvCurrentLength?.text = if (shownLen > 1e-3)
            String.format(Locale.getDefault(), "%.1f km", shownLen) else "—"

        // 未来长度：未来口径和现在口径不同才有意义。变长、变短都算变化
        // （广州 3 号线支线撤销后是变短），完全一致才写暂无规划。
        val lengthChanged = curLen != null && futureLen != null
                && Math.abs(futureLen - curLen) > 1e-3
        if (lengthChanged) {
            // 未来长度瓷片始终占位，保持 2 列网格完整
            tvFutureLength?.text = String.format(Locale.getDefault(), "%.1f km", futureLen)
        } else {
            tvFutureLength?.text = "暂无规划"
        }
    }


    // ==================== 2. 结果包装类 ====================
    /**
     * 加载结果。
     */
    private class LoadResult {
        var displayList: List<DisplayItem>? = null
        /** 每个方向单独渲染好的站点列表（已附加换乘信息），供方向选择器切换。 */
        var directionDisplayLists: List<List<DisplayItem>>? = null
        /** 方向标签，用于方向选择胶囊；终点相同时用起点区分。 */
        var directionLabels: List<String>? = null
        /** 简短方向名（如开往 番禺广场），用于方向信息卡的当前方向瓷片。 */
        var directionCurrentLabels: List<String>? = null
        var openTimeStr: String? = null
        var currentHeadwayStr: String? = null
        var maxHeadwayStr: String? = null
        var minHeadwayStr: String? = null
        var currentCrowdStr: String? = null
        var maxCrowdStr: String? = null
        var minCrowdStr: String? = null
        var powerStr: String? = null
        var brakeStr: String? = null
        var speedLimitsStr: String? = null
        var virtualTransferStr: String? = null
    }

    // ==================== 3. 后台复杂计算 ====================
    /**
     * 构建complex展示列表在background。
     *
     * @return LoadResult 实例
     */
    private fun buildComplexDisplayListInBackground(): LoadResult {
        val cache = DataCache.getInstance()
        val metroData = cache.metroData
        val linesObj = metroData!!.lines!!
        val keyCity = cache.keyCity
        val lineInfo = linesObj[selectedLineId]!!
        val lineDirections = lineInfo.direction
        val directions: List<Direction> = lineDirections ?: Collections.emptyList()
        val isLoop = java.lang.Boolean.TRUE.equals(cache.hasLoopMap?.get(selectedLineId))

        // 收集快车站
        fastStations.clear()
        for (dir in directions) {
            val stations = dir.station
            if (dir.isFast && stations != null) {
                for (ds in stations) {
                    val name = ds.name
                    if (name != null) fastStations.add(name)
                }
            }
        }

        val mainDirs = filterDirections(directions, isLoop)
        // 方向胶囊要展示每一个实际方向（如开往 罗湖、开往 机场东），
        // 不再把逆序/同站集方向视为重复而删掉。总览列表仍用上面的 mainDirs，
        // 避免同一批站点在总览里重复出现两次。
        val chipDirs = ArrayList<Direction>()
        val futureMode = FutureMode.isEnabled()
        for (dir in directions) {
            if (dir.isFast) continue
            // 未来模式下不显示将撤销的方向（如广州 3 号线支线/天河客运站）；
            // 现在模式下方向正常显示。
            if (dir.isFutureRemoved && futureMode) continue
            // 现在模式不显示未来方向（规划方向只属于未来时间轴）。
            if (dir.isFuture && !futureMode) continue
            chipDirs.add(dir)
        }
        // 整条线都还是规划线路时，filterDirections 会兜底返回规划方向，这里保持一致。
        if (chipDirs.isEmpty()) chipDirs.addAll(mainDirs)

        val result = LoadResult()
        result.displayList = buildDisplayList(mainDirs, mLineColor)
        attachTransferInfo(result.displayList, cache.stationIndex, linesObj, keyCity)

        // 环线基准方向：取第一个可见环线方向，另一个方向展示时反转它
        mLoopBaseDirId = null
        mLoopBaseStations = null
        for (d in mainDirs) {
            val stations = d.station
            if (d.isLoop && !d.isFuture && stations != null) {
                mLoopBaseDirId = d.id
                mLoopBaseStations = stations
                break
            }
        }

        // 每个方向单独渲染一份站点列表，供方向选择器切换（含规划方向）
        val directionDisplayLists = ArrayList<List<DisplayItem>>()
        val directionLabels = ArrayList<String>()
        val directionCurrentLabels = ArrayList<String>()
        val shortLabels = ArrayList<String>()
        val origins = ArrayList<String>()
        val futureFlags = ArrayList<Boolean>()
        for (dir in chipDirs) {
            val perDir = buildDisplayList(Collections.singletonList(dir), mLineColor)
            attachTransferInfo(perDir, cache.stationIndex, linesObj, keyCity)
            directionDisplayLists.add(perDir)
            val terminal = effectiveDirectionTerminal(dir, selectedLineId)
            val dirStart = dir.start
            val origin = dirStart ?: ""
            val shortLabel: String
            if (dir.isLoop) {
                var cw = if (mLoopBaseStations != null)
                    isLoopClockwise(mLoopBaseStations)
                else
                    isLoopClockwise(dir.station)
                val baseId = mLoopBaseDirId
                if (baseId != null && baseId != dir.id) cw = !cw
                shortLabel = if (cw) "内环" else "外环"
            } else {
                shortLabel = "开往 $terminal"
            }
            shortLabels.add(shortLabel)
            origins.add(origin)
            futureFlags.add(dir.isFuture)
            directionCurrentLabels.add(shortLabel)
        }
        // 设计稿的主线 · 开往 X / 支线 · 开往 Y：终点相同的方向用起点前缀区分
        for (i in shortLabels.indices) {
            var label = shortLabels[i]
            var sameTerminal = 0
            for (other in shortLabels) if (other == label) sameTerminal++
            if (sameTerminal > 1 && origins[i].isNotEmpty()) {
                label = "经 " + origins[i] + " · " + label
            }
            directionLabels.add(label)
        }
        result.directionDisplayLists = directionDisplayLists
        result.directionLabels = directionLabels
        result.directionCurrentLabels = directionCurrentLabels

        // ====== 计算时间、发车间隔、拥挤度、基础参数 ======
        val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val currentDay = DayOfWeekUtils.today()

        // 1. 运营时间
        //    线路专属记录优先，其次才用 line_id 为空的全局兜底记录。
        //    （原实现按数组顺序遍历、命中即 break，全局记录排在前时会把线路自己的时间盖掉）
        val openTimes = cache.openTimes
        var openTimeStr = "未知"
        var opStart: String? = null
        var opEnd: String? = null
        var lineRule: OpenTimeRule? = null
        var globalRule: OpenTimeRule? = null
        if (openTimes != null) {
            for (rule in openTimes) {
                val ruleLineId = rule.lineId
                if (ruleLineId != null && ruleLineId == selectedLineId) {
                    lineRule = rule
                    break
                }
                if (ruleLineId == null && globalRule == null) {
                    globalRule = rule
                }
            }
        }
        val chosen = lineRule ?: globalRule
        if (chosen != null) {
            openTimeStr = chosen.startTime + " - " + chosen.endTime
            opStart = chosen.startTime
            opEnd = chosen.endTime
        }
        // 瓷片只显示值；标签已在 XML 中定义
        result.openTimeStr = openTimeStr

        // 2. 发车间隔
        val headwayRules = cache.headwayRules
        var currentMinInterval = -1
        var currentMaxInterval = -1
        var globalMinInterval = -1
        var globalMaxInterval = -1

        if (headwayRules != null) {
            val lineRules = ArrayList<HeadwayRule>()
            for (rule in headwayRules) {
                val ruleLineId = rule.lineId
                if (ruleLineId != null && ruleLineId == selectedLineId) {
                    if (opStart != null && opEnd != null) {
                        // 取与运营时段有重叠的规则，而不是完全落在运营时段内。
                        // 后者会把跨运营窗口的规则整条丢掉：磁浮线首班 06:45，而它的
                        // 发车间隔规则从 06:00 开始，用包含判断过滤后一条都不剩，界面就显示无数据。
                        val ruleStart = rule.startTime
                        val ruleEnd = rule.endTime
                        if (ruleStart != null && ruleEnd != null
                                && ruleEnd.compareTo(opStart) >= 0
                                && ruleStart.compareTo(opEnd) <= 0) {
                            lineRules.add(rule)
                        }
                    } else {
                        lineRules.add(rule)
                    }
                }
            }

            if (lineRules.isNotEmpty()) {
                val comparator = Comparator.comparingInt { r: HeadwayRule -> r.intervalSeconds }
                globalMinInterval = Collections.min(lineRules, comparator).intervalSeconds
                globalMaxInterval = Collections.max(lineRules, comparator).intervalSeconds

                val inOperation: Boolean
                if (opStart != null && opEnd != null) {
                    inOperation = isTimeInRange(currentTime, opStart, opEnd)
                } else {
                    inOperation = true
                }

                if (inOperation) {
                    for (rule in lineRules) {
                        if (DayOfWeekUtils.matches(rule.days, currentDay) &&
                                isTimeInRange(currentTime, rule.startTime, rule.endTime)) {
                            if (currentMinInterval == -1 || rule.intervalSeconds < currentMinInterval)
                                currentMinInterval = rule.intervalSeconds
                            if (currentMaxInterval == -1 || rule.intervalSeconds > currentMaxInterval)
                                currentMaxInterval = rule.intervalSeconds
                        }
                    }
                    if (currentMinInterval == -1) {
                        currentMinInterval = globalMinInterval
                        currentMaxInterval = globalMaxInterval
                    }
                } else {
                    currentMinInterval = -1
                    currentMaxInterval = -1
                }
            }
        }

        // 发车间隔按设计稿显示为X 分 Y 秒
        result.currentHeadwayStr = formatInterval(currentMinInterval)
        result.maxHeadwayStr = formatInterval(globalMaxInterval)
        result.minHeadwayStr = formatInterval(globalMinInterval)

        // 拥挤规则提供行程时间修正系数。线路级页面取当前命中方向中的最高值。
        val operationNow = opStart == null || opEnd == null
                || isTimeInRange(currentTime, opStart, opEnd)
        val crowdRules = cache.crowdRules
        var currentFactor = -1.0
        var maxFactor = -1.0
        var minFactor = Double.POSITIVE_INFINITY
        if (crowdRules != null) {
            val directionPrefix = "$selectedLineId|"
            for (rule in crowdRules) {
                val directionKey = rule.directionKey
                if (directionKey == null || !directionKey.startsWith(directionPrefix)
                        || !java.lang.Double.isFinite(rule.factor) || rule.factor <= 0) {
                    continue
                }
                maxFactor = Math.max(maxFactor, rule.factor)
                minFactor = Math.min(minFactor, rule.factor)
                if (operationNow && DayOfWeekUtils.matches(rule.days, currentDay)
                        && isTimeInRange(currentTime, rule.startTime, rule.endTime)) {
                    currentFactor = Math.max(currentFactor, rule.factor)
                }
            }
        }

        result.currentCrowdStr = if (!operationNow) "非运营时段" else formatCrowdFactor(currentFactor)
        result.maxCrowdStr = formatCrowdFactor(maxFactor)
        result.minCrowdStr = formatCrowdFactor(minFactor)

        // 4. 技术参数
        val power = cache.linePowerKwMap?.get(selectedLineId)
        val brake = cache.lineBrakeMap?.get(selectedLineId)
        val powerVal = if (power != null && power > 0) power.toInt() else 2000
        val brakeVal = if (brake != null && brake > 0) brake else 0.85
        result.powerStr = String.format(Locale.getDefault(), "%,d kW", powerVal)
        result.brakeStr = String.format(Locale.getDefault(), "%.1f m/s²", brakeVal)

        // 5. 限速区间
        val speedLimits = cache.speedLimits
        val limitsSb = StringBuilder()
        if (speedLimits != null) {
            for (sl in speedLimits) {
                val directionKey = sl.directionKey
                if (directionKey != null && directionKey.startsWith("$selectedLineId|")) {
                    limitsSb.append(sl.fromStation).append(" → ").append(sl.toStation)
                        .append(" ").append(sl.speedKmh).append(" km/h；")
                }
            }
        }
        result.speedLimitsStr = if (limitsSb.isNotEmpty()) limitsSb.toString() else "无"

        // 6. 虚拟换乘
        //    只看当前模式下真正展示的方向的站点：原来把全网络所有方向的站点都塞进 lineStations，
        //    于是任何一条虚拟换乘都会挂在每条线路上——广州 22 号线会显示建设六马路 ↔ 淘金，
        //    而这两个站都不在 22 号线上。现在直接用 mainDirs（已按现/未来模式过滤），
        //    屏幕上画出来的线路和这里统计的站点就是同一批。
        val virtualTransfers = cache.virtualTransfers
        val virtualSb = StringBuilder()
        if (virtualTransfers != null) {
            val lineStations = HashSet<String>()
            for (dir in mainDirs) {
                val stations = dir.station ?: continue
                for (ds in stations) {
                    val name = ds.name
                    if (name != null) lineStations.add(name)
                }
            }
            for (vt in virtualTransfers) {
                val stationA = vt.stationA
                val stationB = vt.stationB
                if (lineStations.contains(stationA) || lineStations.contains(stationB)) {
                    virtualSb.append(stationA).append(" ↔ ").append(stationB)
                        .append(" (").append(vt.timeMinutes).append("分钟)")
                    if (vt.securityCheck) virtualSb.append(" 需安检")
                    virtualSb.append("; ")
                }
            }
        }
        result.virtualTransferStr = if (virtualSb.isNotEmpty()) virtualSb.toString() else "无"

        return result
    }

    /** 把秒数格式化为设计稿的X 分 Y 秒。 */
    private fun formatInterval(seconds: Int): String {
        if (seconds < 0) return "无数据"
        return String.format(Locale.getDefault(), "%d 分 %d 秒", seconds / 60, seconds % 60)
    }

    /** dp 转 px，供代码生成的换乘标签使用。 */
    private fun dp(value: Float): Float {
        return value * resources.displayMetrics.density
    }

    // ==================== 4. 切回主线程刷新全量 UI ====================
    /**
     * 把后台加载结果应用到界面。
     *
     * @param result 结果
     */
    private fun applyResultToUI(result: LoadResult) {
        tvOpenTimes?.text = result.openTimeStr
        if (tvCurrentHeadway != null) {
            tvCurrentHeadway?.text = result.currentHeadwayStr
            tvMaxHeadway?.text = result.maxHeadwayStr
            tvMinHeadway?.text = result.minHeadwayStr
        }
        if (tvCurrentCrowd != null) {
            tvCurrentCrowd?.text = result.currentCrowdStr
            tvMaxCrowd?.text = result.maxCrowdStr
            tvMinCrowd?.text = result.minCrowdStr
        }
        tvPower?.text = result.powerStr
        tvBrake?.text = result.brakeStr
        tvSpeedLimits?.text = result.speedLimitsStr
        tvVirtualTransfer?.text = result.virtualTransferStr

        setupDirectionChips(result)
        renderStationListForDirection(result, selectedDirectionIndex)
    }

    /** 方向选择器：多于一个方向时显示胶囊切换行。 */
    private fun setupDirectionChips(result: LoadResult) {
        val container = directionChipContainer ?: return
        container.removeAllViews()
        val labels = result.directionLabels
        if (labels == null || labels.isEmpty()) {
            directionSelectorCard?.visibility = View.GONE
            return
        }
        directionSelectorCard?.visibility = View.VISIBLE
        for (i in labels.indices) {
            val index = i
            val chip = getLayoutInflater()
                .inflate(R.layout.item_direction_chip, container, false) as TextView
            chip.text = labels[i]
            chip.setOnClickListener {
                if (selectedDirectionIndex == index) return@setOnClickListener
                selectedDirectionIndex = index
                refreshDirectionChips()
                renderStationListForDirection(result, index)
            }
            container.addView(chip)
        }
        refreshDirectionChips()
    }

    /**
     * 刷新方向切换标签。
     */
    private fun refreshDirectionChips() {
        val container = directionChipContainer ?: return
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val selected = i == selectedDirectionIndex
            child.isSelected = selected
            if (child is TextView) {
                child.setTextColor(
                    if (selected) getColor(R.color.qq_blue_dark) else getColor(R.color.qq_muted))
            }
        }
    }

    /**
     * 按方向渲染站点列表。
     *
     * @param result 结果
     * @param index 索引
     */
    private fun renderStationListForDirection(result: LoadResult, index: Int) {
        val lists = result.directionDisplayLists
        val items = if (lists != null && index >= 0 && index < lists.size)
            lists[index]
        else
            result.displayList ?: emptyList()

        // 设计稿站点列表为纯紧凑行，不再插入方向标题行（线路名已在顶部卡片展示）
        val stationItems = ArrayList<DisplayItem>()
        for (item in items) {
            if (item.type == 1) stationItems.add(item)
        }

        // 方向信息卡联动：当前方向 / 方向站点数 / 站点总数
        if (tvCurrentDirection != null) {
            val shortLabels = result.directionCurrentLabels
            val labels = result.directionLabels
            val directionText: String
            if (shortLabels != null && index >= 0 && index < shortLabels.size) {
                directionText = shortLabels[index]
            } else if (labels != null && index >= 0 && index < labels.size) {
                directionText = labels[index]
            } else {
                directionText = "全线"
            }
            tvCurrentDirection?.text = directionText
            tvDirectionStationCount?.text = stationItems.size.toString() + " 个"
            tvStationSampleCount?.text = stationItems.size.toString() + " 站"
        }

        val adapter = StationLineAdapter(stationItems, mLineColor,
            /**
             * 响应站点action监听器。
             *
             * @return 处理结果
             */
            object : OnStationActionListener {
                /**
                 * 站点点击回调：打开站点详情。
                 *
                 * @param stationName 站点名
                 */
                override fun onStationClick(stationName: String) {
                    if (lineMapView != null) {
                        lineMapView?.highlightStation(stationName)
                    }
                }

                /**
                 * 站点长按回调：设置起终点。
                 *
                 * @param stationName 站点名
                 */
                override fun onStationLongClick(stationName: String) {
                    showSetEndpointDialog(stationName)
                }
            })
        listViewStations?.adapter = adapter
        // 方向切换后站点数变化，需重新撑开嵌套在 ScrollView 中的 ListView
        listViewStations?.let { WidgetUtils.setListViewHeightBasedOnChildren(it) }
    }

    /**
     * 格式化crowdfactor。
     *
     * @param factor factor 参数
     * @return 结果字符串
     */
    private fun formatCrowdFactor(factor: Double): String {
        if (!java.lang.Double.isFinite(factor) || factor <= 0) {
            return "无数据"
        }
        return String.format(Locale.getDefault(), "%.2f×", factor)
    }

    // 辅助方法：判断当前时间是否在区间内
    /**
     * 判断时间在range是否成立。
     *
     * @param current 当前 参数
     * @param start 起点站
     * @param end 终点站
     * @return 是否满足条件
     */
    private fun isTimeInRange(current: String?, start: String?, end: String?): Boolean {
        try {
            val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
            val now = if (current == null) null else sdf.parse(current)
            val s = if (start == null) null else sdf.parse(start)
            val e = if (end == null) null else sdf.parse(end)
            return now != null && s != null && e != null && !now.before(s) && now.before(e)
        } catch (e: Exception) {
            return false
        }
    }

    // ---------- 辅助方法：设置标签和链接 ----------
    /**
     * 配置线路标签与来源链接。
     *
     * @param lineInfo 线路信息 参数
     * @param cache 缓存 参数
     * @param lineName 线路名称 参数
     */
    private fun setupTagsAndLink(lineInfo: Line, cache: DataCache, lineName: String) {
        val tagsContainer = lineTagsContainer ?: return
        val linkContainer = tvLink ?: return
        tagsContainer.removeAllViews()
        val tags = ArrayList<String>()

        if (java.lang.Boolean.TRUE.equals(cache.hasFutureMap?.get(selectedLineId))) tags.add("含规划建设")
        if (java.lang.Boolean.TRUE.equals(cache.hasLoopMap?.get(selectedLineId))) tags.add("环线")
        if (java.lang.Boolean.TRUE.equals(cache.lineHasFastMap?.get(selectedLineId))) tags.add("有快车")
        if (java.lang.Boolean.TRUE.equals(cache.lineSpecialMap?.get(selectedLineId))) tags.add("单独计费")

        // 分段运营 / 有交路必须按当前时间轴重算：只按现在方向算会在未来模式下误判
        // （广州 12 号线未来已贯通、3 号线未来支线撤销，都不该再挂这两个标签）。
        val visibleDirs = LineTagUtils.visibleDirections(lineInfo)
        if (LineTagUtils.isSegmented(visibleDirs)) tags.add("分段运营")
        if (LineTagUtils.hasShortTurn(visibleDirs)) tags.add("有交路")

        // 为每个标签 inflate 设计稿 .tag 软蓝胶囊（不再用代码画 GradientDrawable / 硬编码色）
        for (tagText in tags) {
            val tagView = getLayoutInflater()
                .inflate(R.layout.item_line_tag, tagsContainer, false) as TextView
            tagView.text = tagText
            tagsContainer.addView(tagView)
        }

        // 没有标签就整块隐藏，不要留一个无占位胶囊
        tagsContainer.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE

        linkContainer.removeAllViews()
        val lineCity = lineInfo.city
        val city = if (TextUtils.isEmpty(lineCity)) cache.keyCity else lineCity
        val query = if (TextUtils.isEmpty(city) || lineName.startsWith(city ?: ""))
            lineName else city + "地铁" + lineName.replaceFirst("^地铁", "")
        val sources = ArrayList<String>()
        val lineLinks = lineInfo.link
        if (lineLinks != null) sources.addAll(lineLinks)
        val wikipedia = Uri.parse("https://zh.wikipedia.org/w/index.php").buildUpon()
            .appendQueryParameter("search", query).build()
        val baidu = Uri.parse("https://baike.baidu.com/search/word").buildUpon()
            .appendQueryParameter("word", query).build()
        var wikiArticle: Uri? = null
        var baiduArticle: Uri? = null
        val others = ArrayList<Uri>()
        for (source in sources) {
            val uri = Uri.parse(source)
            val host = uri.host
            val scheme = uri.scheme
            if (host == null || !("https" == scheme || "http" == scheme)) continue
            if (host == "wikipedia.org" || host.endsWith(".wikipedia.org")) {
                if (wikiArticle == null) wikiArticle = uri
            } else if (host == "baike.baidu.com") {
                if (baiduArticle == null) baiduArticle = uri
            } else if (!others.contains(uri)) {
                others.add(uri)
            }
        }
        addResourceLink("维基百科 · 线路沿革与站序", wikiArticle ?: wikipedia)
        addResourceLink("百度百科 · 线路概况与运营资料", baiduArticle ?: baidu)
        for (uri in others) addResourceLink(uri.host ?: "", uri)
    }

    /**
     * 添加resourcelink。
     *
     * @param label 标签 参数
     * @param uri 地址
     */
    private fun addResourceLink(label: String, uri: Uri) {
        val linkContainer = tvLink ?: return
        val link = getLayoutInflater()
            .inflate(R.layout.item_direction_resource_link, linkContainer, false)
        val title = link.findViewById<TextView>(R.id.tvLinkTitle)
        val sub = link.findViewById<TextView>(R.id.tvLinkSub)
        val parts = label.split(" · ", ignoreCase = false, limit = 2)
        title?.text = parts[0]
        sub?.text = if (parts.size > 1) parts[1] else "点击打开资料来源"
        link.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "找不到可打开链接的浏览器", Toast.LENGTH_SHORT).show()
            }
        }
        linkContainer.addView(link)
    }

    // ---------- 辅助方法：过滤方向列表 ----------
    /**
     * 按双时间轴口径过滤方向。
     *
     * @param directions directions 参数
     * @param isLoop 是否是否环线
     * @return 结果列表
     */
    private fun filterDirections(directions: List<Direction>, isLoop: Boolean): List<Direction> {
        val raw = ArrayList<Direction>()
        // 未来模式下排除将撤销的方向，使总览列表与方向选择器保持一致。
        val futureMode = FutureMode.isEnabled()
        for (dir in directions) {
            if (dir.isFast) continue
            if (dir.isFutureRemoved && futureMode) continue
            // 现在模式不展示、也不预览未来方向：规划方向只属于未来时间轴。
            if (dir.isFuture && !futureMode) continue
            raw.add(dir)
        }
        // 兜底：整条线都还没开通（如广州 24 号线、北京 22 号线）时，
        // 现在模式下按定义没有任何运营方向，此时退回展示规划方向，避免详情页整页空白。
        if (raw.isEmpty()) {
            for (dir in directions) {
                if (!dir.isFast) raw.add(dir)
            }
        }
        // 去除重复方向（同序、逆序、站点集合相同、子集关系）
        // 仅在同类别（运营 / 未来）内去重，避免误删跨类别方向
        val filtered = ArrayList<Direction>()
        for (dir in raw) {
            val stationNames = extractStationNames(dir)
            var isDuplicate = false
            for (existing in filtered) {
                if (dir.isFuture != existing.isFuture) continue
                val existingNames = extractStationNames(existing)
                if (GraphKeyUtils.isDuplicateDirection(stationNames, existingNames, isLoop)) {
                    isDuplicate = true
                    break
                }
            }
            if (!isDuplicate) {
                filtered.add(dir)
            }
        }
        return filtered
    }

    /**
     * extract站点names。
     *
     * @param dir 方向 参数
     * @return 结果列表
     */
    private fun extractStationNames(dir: Direction): List<String> {
        val names = ArrayList<String>()
        val stations = dir.station
        if (stations != null) {
            for (ds in stations) {
                val name = ds.name
                if (name != null) names.add(name)
            }
        }
        return names
    }

    // ---------- 构建显示列表 ----------
    /** 环线站序是否顺时针（按经纬度 shoelace，x=lon、y=lat）。 */
    private fun isLoopClockwise(stations: List<DirectionStation>?): Boolean {
        if (stations == null || stations.size < 3) return true
        val coords = DataCache.getInstance().stationCoords
        var area = 0.0
        for (i in 0 until stations.size - 1) {
            val aName = stations[i].name
            val bName = stations[i + 1].name
            if (aName == null || bName == null) continue
            val a = coords?.get(aName)
            val b = coords?.get(bName)
            if (a == null || b == null) continue
            area += a[0] * b[1] - b[0] * a[1]
        }
        return area < 0
    }

    /**
     * 构建展示条目列表。
     *
     * @param mainDirs maindirs 参数
     * @param lineColor 线路颜色 参数
     * @return 结果列表
     */
    private fun buildDisplayList(mainDirs: List<Direction>, lineColor: Int): List<DisplayItem> {
        val displayList = ArrayList<DisplayItem>()

        // 获取站点坐标（用于纬度比较）
        val cache = DataCache.getInstance()
        val coords = cache.stationCoords

        // ---- 运营中方向 ----
        var mainIndex = 1
        var mainCount = 0
        for (dir in mainDirs) {
            if (dir.isFuture) continue
            mainCount++
        }
        for (dir in mainDirs) {
            val dirStations = dir.station
            if (dirStations == null || dirStations.isEmpty()) continue
            val isLoop = dir.isLoop
            val isFuture = dir.isFuture
            if (isFuture) continue
            // 未来会撤销的方向只在现在模式展示
            if (FutureMode.isEnabled() && dir.isFutureRemoved) continue

            val title = buildTitle(isLoop, mainCount, mainIndex, isFuture)
            val tag = buildLineTag()
            displayList.add(DisplayItem(title, lineColor))

            // ---- 有些线路两个方向的数据没有反转：列表起点不是 dir.start 就翻过来 ----
            var reverse = false
            val dirStart = dir.start
            if (dirStations.isNotEmpty() && dirStart != null) {
                val first = dirStations[0].name
                val last = dirStations[dirStations.size - 1].name
                reverse = dirStart != first && dirStart == last
            }

            val baseStations = mLoopBaseStations
            val orderedStations: MutableList<DirectionStation>
            if (isLoop && baseStations != null) {
                orderedStations = ArrayList(baseStations)
                val baseId = mLoopBaseDirId
                if (baseId != null && baseId != dir.id) {
                    Collections.reverse(orderedStations)
                }
            } else {
                orderedStations = ArrayList(dirStations)
                if (reverse) {
                    Collections.reverse(orderedStations)
                }
            }

            var index = 1
            for (ds in orderedStations) {
                val name = ds.name
                if (name == null) continue
                displayList.add(DisplayItem(name, "main", index++, tag))
            }
            mainIndex++
        }

        // ---- 未来（规划）线路 ----
        var futureIndex = 1
        val futureCount = mainDirs.size - mainCount
        for (dir in mainDirs) {
            val dirStations = dir.station
            if (dirStations == null || dirStations.isEmpty()) continue
            val isLoop = dir.isLoop
            val isFuture = dir.isFuture
            if (!isFuture) continue
            // 规划/在建方向只在未来模式展示，否则现在模式也会列出丽泽→机场这类方向
            if (!FutureMode.isEnabled()) continue

            val title = buildTitle(isLoop, futureCount, futureIndex, isFuture)
            val tag = buildLineTag()
            displayList.add(DisplayItem(title, lineColor))

            // ---- 有些线路两个方向的数据没有反转：列表起点不是 dir.start 就翻过来 ----
            var reverse = false
            val dirStart = dir.start
            if (dirStations.isNotEmpty() && dirStart != null) {
                val first = dirStations[0].name
                val last = dirStations[dirStations.size - 1].name
                reverse = dirStart != first && dirStart == last
            }

            val orderedStations = ArrayList(dirStations)
            if (reverse) {
                Collections.reverse(orderedStations)
            }

            var index = 1
            for (ds in orderedStations) {
                val name = ds.name
                if (name == null) continue
                displayList.add(DisplayItem(name, "main", index++, tag))
            }
            futureIndex++
        }

        return displayList
    }

    /**
     * 构建标题文本。
     *
     * @param isLoop 是否是否环线
     * @param total total 参数
     * @param index 索引
     * @param isFuture 是否处于未来模式
     * @return 结果字符串
     */
    private fun buildTitle(isLoop: Boolean, total: Int, index: Int, isFuture: Boolean): String {
        val prefix = if (isFuture) "规划建设线路" else "线路"
        return if (isLoop) {
            if (total > 1) prefix + index + " 环线" else prefix + "环线站点"
        } else {
            if (total > 1) prefix + index else prefix + "站点"
        }
    }

    /**
     * 构建线路标签。
     *
     * @return 结果字符串
     */
    private fun buildLineTag(): String {
        return selectedLineDisplayName ?: ""
    }

    /**
     * 方向页开往 X 使用最后一个可运营站。
     * 例如深圳 13 号线数据终点是东角头，但东角头/歌剧院暂缓开通，
     * 实际应显示开往深圳湾口岸。
     */
    private fun effectiveDirectionTerminal(dir: Direction?, lineId: String): String? {
        if (dir == null) return null
        val names = ArrayList<String>()
        val stations = dir.station
        if (stations != null) {
            for (ds in stations) {
                val name = ds?.name
                if (name != null) names.add(name)
            }
        }
        val dirEnd = dir.end
        val rawEnd = dirEnd ?: (if (names.isEmpty()) null else names[names.size - 1])
        for (i in names.indices.reversed()) {
            val name = names[i]
            val status = StationUtils.getStationLineStatus(name, lineId)
            // 这里只看原始运营状态：未来模式只是允许规划未开通区间，
            // 不应把开往 X 改成仍未开通的数据终点。
            if (!StationUtils.isUnavailableStatus(status)) {
                return name
            }
        }
        return rawEnd
    }

    // ---------- 附加换乘信息 ----------
    /**
     * 取站点 → 当前时间轴下停靠本站的线路索引，模式变化或首次调用时重建。
     *
     * @return 站名到线路 ID 集合的映射；数据缺失时返回空表（此时不做过滤）
     */
    private fun stationVisibleLines(): Map<String, Set<String>> {
        val futureMode = FutureMode.isEnabled()
        if (stationVisibleLines != null && stationVisibleLinesFutureMode == futureMode) {
            return stationVisibleLines!!
        }
        stationVisibleLines = LineTagUtils.visibleLineIdsByStation(
            DataCache.getInstance().metroData)
        stationVisibleLinesFutureMode = futureMode
        return stationVisibleLines!!
    }

    private fun attachTransferInfo(
        displayList: List<DisplayItem>?,
        stationsObj: Map<String, Station>?,
        linesObj: Map<String, Line>?,
        keyCity: String?
    ) {
        if (stationsObj == null || displayList == null || linesObj == null) return

        // 换乘标签按当前时间轴算：现在模式不列未来才通的线路，未来模式不列已撤销的方向。
        val visibleLines = stationVisibleLines()

        // 为每个站点构建换乘列表
        for (item in displayList) {
            if (item.type != 1) continue
            val station = item.stationName ?: continue
            val stInfo = stationsObj[station]
            val unique = LinkedHashMap<String, TransferLineInfo>()
            val lineIds = LinkedHashSet<String>()
            val stLines = stInfo?.lines
            if (stLines != null) {
                for (lineEntry in stLines) {
                    val id = lineEntry.id
                    if (id != null) lineIds.add(id)
                }
            }
            // 兼容旧版内置地图：站点 lines 可能为空，方向站点列表仍包含完整线路索引。
            val directionStations = DataCache.getInstance().dirStations
            if (directionStations != null) {
                for (entry in directionStations.entries) {
                    if (entry.value.contains(station)) {
                        val lineId = GraphKeyUtils.getLineIdFromDirKey(entry.key)
                        if (lineId != null) lineIds.add(lineId)
                    }
                }
            }
            for (lid in lineIds) {
                // 站点列表只展示可换乘的其他线路，不重复展示当前线路自身。
                // 深圳 2/8 共线这类另一条线仍会保留，供共线信息展示。
                if (lid == selectedLineId) continue
                // 时间轴过滤：该线路在当前模式下必须真的停靠本站。
                // 否则广州 10 号线现在只到杨箕东，石牌桥却挂着10号线；
                // 未来 3 号线支线撤销后，石牌桥又反过来挂着3号线。
                if (!LineTagUtils.servesStation(visibleLines, station, lid)) continue

                // 获取线路显示名和颜色
                val display = getLineDisplayName(lid, linesObj, keyCity)
                val color = getLineColor(lid, linesObj)

                val transferStatus = StationUtils.getTransferStatusForStation(station, selectedLineId, lid)
                val key = "$lid|$display"
                if (!unique.containsKey(key)) {
                    unique[key] = TransferLineInfo(lid, display, color, transferStatus)
                }
            }

            val temp = ArrayList(unique.values)
            temp.sortWith { a, b ->
                TextMatchUtils.compareLineName(a.displayName ?: "", b.displayName ?: "")
            }

            val result = ArrayList<TransferLineInfo>()
            val seen = HashSet<String>()
            for (info in temp) {
                val displayName = info.displayName ?: ""
                if (seen.add(displayName)) { // add返回true表示之前没出现过
                    result.add(info)
                }
            }
            item.transfers = result
        }
    }

    /**
     * 获取线路显示名（跨城带城市前缀）。
     *
     * @param lineId 线路id 参数
     * @param linesObj 线路obj 参数
     * @param keyCity 键城市 参数
     * @return 结果字符串
     */
    private fun getLineDisplayName(lineId: String, linesObj: Map<String, Line>, keyCity: String?): String {
        val line = linesObj[lineId] ?: return lineId
        val lineCity = line.city
        val city = lineCity ?: keyCity
        val lineName = line.name
        val name = TextMatchUtils.cleanLineDisplayName(lineName ?: lineId) ?: lineId
        return if (city == keyCity || name.startsWith(city ?: "")) name else city + name
    }

    /**
     * 获取线路颜色（引用 QQ 色板资源）。
     *
     * @param lineId 线路id 参数
     * @param linesObj 线路obj 参数
     * @return 计算得到的整数值
     */
    private fun getLineColor(lineId: String, linesObj: Map<String, Line>): Int {
        val line = linesObj[lineId]
        var colorStr = line?.color ?: "#999999"
        if (!colorStr.startsWith("#")) colorStr = "#$colorStr"
        return Color.parseColor(colorStr)
    }

    // ---------- 地图绘制 ----------
    /**
     * 初始化地图视图。
     */
    private fun setupMap() {
        val cache = DataCache.getInstance()
        val metroData = cache.metroData ?: return
        val baseCoords = cache.stationCoords ?: return
        // 多线共站：本线如果登记了站台坐标（stations[].platform_coords），
        // 概览图优先用它——站点落在本线线位上，也不用为了对齐站点去拽轨道。
        val stationCoords = HashMap(baseCoords)
        val metroStations = metroData.stations
        if (metroStations != null) {
            for (st in metroStations) {
                val stName = st.name
                if (st == null || stName == null) continue
                var pc: DoubleArray? = null
                val platformCoords = st.platformCoords
                if (platformCoords != null) {
                    pc = platformCoords[selectedLineId]
                }
                // 兼容 metro-lang 旧写法（lines[].platform_coord）
                if (pc == null) {
                    val stLines = st.lines
                    if (stLines != null) {
                        for (sl in stLines) {
                            val coord = sl?.platformCoord
                            if (sl != null && selectedLineId == sl.id && coord != null) {
                                pc = doubleArrayOf(coord.lon, coord.lat)
                                break
                            }
                        }
                    }
                }
                if (pc != null && pc.size >= 2) {
                    stationCoords[stName] = doubleArrayOf(pc[0], pc[1])
                }
            }
        }

        val linesObj = metroData.lines ?: return
        val lineInfo = linesObj[selectedLineId] ?: return

        var colorStr = lineInfo.color ?: "#999999"
        if (!colorStr.startsWith("#")) colorStr = "#$colorStr"
        val lineColor = Color.parseColor(colorStr)

        val directions = lineInfo.direction ?: return

        val isLoop = java.lang.Boolean.TRUE.equals(cache.hasLoopMap?.get(selectedLineId))
        val mainDirs = filterDirections(directions, isLoop)

        val dirs = ArrayList<LineDirection>()
        for (dir in mainDirs) {
            val dirStart = dir.start
            val dirEnd = dir.end
            val isFuture = dir.isFuture
            val stationList = dir.station ?: continue
            val stations = ArrayList<String>()
            for (ds in stationList) {
                val name = ds.name
                if (name != null) stations.add(name)
            }
            val ld = LineDirection(selectedLineId, dirStart, dirEnd, stations, isFuture,
                dir.segmentTypes)
            // 方向上的 geometry 只表示绘图模式（字符串 "polyline"）；
            // 线级轨道图是对象，单独传给 LineMapView（见 LineMapView 的 5 参构造）。
            val geometry = lineInfo.geometry
            ld.geometry = if (geometry != null && geometry.polyline)
                "polyline" else null
            dirs.add(ld)
        }

        lineMapView = LineMapView(this, dirs, stationCoords, lineColor, lineInfo.geometry)
        val container = mapContainer ?: return
        container.removeAllViews()
        container.addView(lineMapView)
    }

    // ---------- 设置起点/终点对话框 ----------
    /**
     * 显示设置endpoint对话框。
     *
     * @param stationName 站点名
     */
    private fun showSetEndpointDialog(stationName: String) {
        val status = StationUtils.getStationLineStatus(stationName, selectedLineId)
        if ("operating" != status) {
            Toast.makeText(this, getStatusMessage(status), Toast.LENGTH_LONG).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("设置站点")
            .setMessage("将 \"" + stationName + "\" 设为起点还是终点？")
            .setNegativeButton("起点") { _, _ ->
                startStation = stationName
                updateStartEndDisplay()
            }
            .setPositiveButton("终点") { _, _ ->
                endStation = stationName
                updateStartEndDisplay()
            }
            .setNeutralButton("取消", null)
            .show()
    }

    /**
     * 把状态码转换为提示文案。
     *
     * @param status 状态 参数
     * @return 结果字符串
     */
    @NonNull
    private fun getStatusMessage(status: String?): String {
        return "该站点在" + selectedLineDisplayName + "暂缓开通，不可设置为起终点。"
    }

    // ---------- Activity 结果回调 ----------

    /**
     * 处理从子页面返回的结果。
     *
     * <p>当从线路详情页（自身的嵌套跳转）返回时，获取用户设置的
     * 起终点站点信息并更新显示，同时将结果回传给上级页面。
     *
     * @param requestCode 请求码
     * @param resultCode  结果码
     * @param data        返回的 Intent 数据
     */
    protected override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_LINE_DETAIL && resultCode == RESULT_OK && data != null) {
            val newStart = data.getStringExtra("start_station")
            val newEnd = data.getStringExtra("end_station")
            if (newStart != null) startStation = newStart
            if (newEnd != null) endStation = newEnd
            updateStartEndDisplay()

            val resultIntent = Intent()
            if (startStation != null) resultIntent.putExtra("start_station", startStation)
            if (endStation != null) resultIntent.putExtra("end_station", endStation)
            setResult(RESULT_OK, resultIntent)
        }
    }

    /**
     * 退出当前页面时将起终点信息回传给上级 Activity。
     *
     * <p>将 {@code startStation} 和 {@code endStation} 封装到结果 Intent 中，
     * 通过 {@link #setResult(int, Intent)} 传递给发起方。
     */
    override fun finish() {
        val resultIntent = Intent()
        if (startStation != null) resultIntent.putExtra("start_station", startStation)
        if (endStation != null) resultIntent.putExtra("end_station", endStation)
        setResult(RESULT_OK, resultIntent)
        super.finish()
    }

    // ---------- 内部适配器 ----------
    /**
     * 列表适配器：StationLineAdapter。
     */
    private inner class StationLineAdapter(
        private val data: List<DisplayItem>,
        private val lineColor: Int,
        private val listener: OnStationActionListener
    ) : BaseAdapter() {
        private val inflater: LayoutInflater = LayoutInflater.from(this@DirectionInfoActivity)

        override fun getCount(): Int { return data.size }
        override fun getItem(position: Int): Any? { return data[position] }
        override fun getItemId(position: Int): Long { return position.toLong() }

        override fun getViewTypeCount(): Int { return 2 }
        override fun getItemViewType(position: Int): Int { return data[position].type }

        /**
         * Adapter 回调：按位置复用/创建列表项视图。
         *
         * @param position 列表位置
         * @param convertView 可复用的旧视图
         * @param parent 父容器
         * @return 视图对象
         */
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = data[position]
            return if (item.type == 0) {
                /**
                 * 构建分组表头视图。
                 *
                 * @param convertView 可复用的旧视图
                 * @param item 列表项
                 * @return 处理结果
                 */
                getHeaderView(convertView, item)
            } else {
                /**
                 * 构建站点列表行视图。
                 *
                 * @param position 列表位置
                 * @param convertView 可复用的旧视图
                 * @param parent 父容器
                 * @param item 列表项
                 * @return 处理结果
                 */
                getStationView(position, convertView, parent, item)
            }
        }

        // 标题行（横线 + 居中文字）
        /**
         * 构建分组表头视图。
         *
         * @param convertView 可复用的旧视图
         * @param item 列表项
         * @return 视图对象
         */
        private fun getHeaderView(convertView: View?, item: DisplayItem): View {
            val view: View
            if (convertView !is FrameLayout) {
                val container = FrameLayout(this@DirectionInfoActivity)
                container.setPadding(16, 16, 16, 16)

                val line = View(this@DirectionInfoActivity)
                line.setBackgroundColor(resources.getColor(R.color.qq_line))
                val lineParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 2)
                lineParams.gravity = Gravity.CENTER_VERTICAL
                line.layoutParams = lineParams
                container.addView(line)

                val horizontalLayout = LinearLayout(this@DirectionInfoActivity)
                horizontalLayout.orientation = LinearLayout.HORIZONTAL
                horizontalLayout.gravity = Gravity.CENTER_VERTICAL
                horizontalLayout.setBackgroundColor(resources.getColor(R.color.white))
                horizontalLayout.setPadding(16, 8, 16, 8)

                val colorBlock = View(this@DirectionInfoActivity)
                val blockParams = LinearLayout.LayoutParams(48, 48)
                blockParams.setMargins(0, 0, 16, 0)
                colorBlock.layoutParams = blockParams
                horizontalLayout.addView(colorBlock)

                val textView = TextView(this@DirectionInfoActivity)
                textView.setTextSize(18f)
                textView.setTypeface(null, android.graphics.Typeface.BOLD)
                textView.setTextColor(resources.getColor(R.color.qq_text))
                textView.setBackgroundColor(resources.getColor(R.color.white))
                horizontalLayout.addView(textView)

                val layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
                layoutParams.gravity = Gravity.CENTER
                container.addView(horizontalLayout, layoutParams)

                view = container
                view.tag = arrayOf<Any>(colorBlock, textView)
            } else {
                view = convertView
            }
            val tag = view.tag as Array<Any>
            (tag[0] as View).setBackgroundColor(item.headerColor)
            (tag[1] as TextView).text = item.headerTitle
            return view
        }

        // 站点行
        /**
         * 获取站点视图。
         *
         * @param position 列表位置
         * @param convertView 可复用的旧视图
         * @param parent 父容器
         * @param item 列表项
         * @return 视图对象
         */
        @SuppressLint("SetTextI18n")
        private fun getStationView(
            position: Int,
            convertView: View?,
            parent: ViewGroup?,
            item: DisplayItem
        ): View {
            val row: View = if (convertView == null || convertView.findViewById<View>(R.id.contentLayout) == null) {
                inflater.inflate(R.layout.item_station_line, parent, false)
            } else {
                convertView
            }

            val content = row.findViewById<LinearLayout>(R.id.contentLayout)
            val tvIndex = row.findViewById<TextView>(R.id.tvIndex)
            val tvStationName = row.findViewById<TextView>(R.id.tvStationName)
            val llStatus = row.findViewById<LinearLayout>(R.id.llStatus)
            val llTransferLines = row.findViewById<LinearLayout>(R.id.llTransferLines)

            // 序号：软蓝圆角块 + 深蓝数字（设计稿 .compact-index）
            val tvIndexDrawable = GradientDrawable()
            tvIndexDrawable.shape = GradientDrawable.RECTANGLE
            tvIndexDrawable.cornerRadius = dp(6f)
            tvIndexDrawable.setColor(resources.getColor(R.color.qq_blue_soft))
            tvIndex?.setTextColor(resources.getColor(R.color.qq_blue_dark))
            tvIndex?.text = String.format(Locale.getDefault(), "%02d", item.index)
            tvIndex?.background = tvIndexDrawable

            tvStationName?.text = item.stationName
            tvStationName?.setTextColor(resources.getColor(R.color.qq_text))
            llTransferLines?.removeAllViews()
            llStatus?.removeAllViews()
            llStatus?.visibility = View.GONE

            // 当前查询的起点 / 终点：紧贴站名标一个胶囊，方便在长列表里定位
            val endpointTag = createEndpointTag(item.stationName)
            if (endpointTag != null) {
                llTransferLines?.addView(endpointTag)
            }

            // 未开通状态：参考历史版本，在站点行追加一张状态卡提示。
            // 未来模式下所有线路与换乘均视为可用，不再显示未开通字样。
            // 注意 llStatus 在 XML 中默认 gone，这里必须显式改回 visible，否则标签会被隐藏。
            val futureMode = FutureMode.isEnabled()
            val status = StationUtils.getStationLineStatus(item.stationName, selectedLineId)
            if (!futureMode && ("pending" == status || "closed" == status)) {
                val statusTag = createTagTextView(
                    resources.getColor(R.color.qq_danger), "未开通")
                llStatus?.addView(statusTag)
                llStatus?.visibility = View.VISIBLE
            }

            // 换乘线路标签：未来模式下直接允许所有换乘，不再区分暂缓开通。
            val transfers = item.transfers
            val transferEnable = futureMode || "operating" == status
            if (transfers != null && transfers.isNotEmpty()) {
                val shownNames = HashSet<String>()   // 记录已显示的 displayName
                for (info in transfers) {
                    val displayName = info.displayName ?: ""
                    // === 去重核心：如果 name 已经出现过，直接跳过 ===
                    // 1. 过滤掉与当前线路相同的换乘
                    if (Objects.equals(item.lineTag, displayName)) {
                        continue
                    }
                    // 2. 按 displayName 去重（利用 Set.add 返回值）
                    if (!shownNames.add(displayName)) {
                        continue
                    }

                    val tag = createTagTextView(info.color, displayName)
                    // 未来模式下所有换乘都直接可用，不显示灰底 + 下划线的不可换乘样式。
                    val isClosed = !futureMode && StationUtils.isClosed(info.status)
                    val cannotTransfer = isClosed || !transferEnable
                    tag.paintFlags = tag.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv() and
                            Paint.UNDERLINE_TEXT_FLAG.inv()
                    if (cannotTransfer) {
                        // 参考历史版本的灰底不可换乘标签；按用户要求用下划线提示。
                        tag.background = createRoundedBackground(resources.getColor(R.color.qq_line))
                        tag.setTextColor(resources.getColor(R.color.qq_muted))
                        tag.paintFlags = tag.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                    } else if (StationUtils.isOutStation(info.status)) {
                        tag.text = displayName + "(出站)"
                    }

                    val lineId = info.lineId
                    tag.setOnClickListener {
                        val intent = Intent(this@DirectionInfoActivity, DirectionInfoActivity::class.java)
                        intent.putExtra(EXTRA_LINE_ID, lineId)
                        if (isClosed || !transferEnable) {
                            Toast.makeText(this@DirectionInfoActivity, "该换乘暂缓开通", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        if (startStation != null) intent.putExtra("start_station", startStation)
                        if (endStation != null) intent.putExtra("end_station", endStation)
                        startActivityForResult(intent, REQUEST_LINE_DETAIL)
                    }
                    tag.isClickable = true
                    tag.isFocusable = true
                    llTransferLines?.addView(tag)
                }
            }

            // 整行点击与长按
            content?.setOnClickListener {
                if (item.type == 1) {
                    listener.onStationClick(item.stationName ?: "")
                }
            }
            content?.setOnLongClickListener {
                if (item.type == 1) {
                    listener.onStationLongClick(item.stationName ?: "")
                    true
                } else {
                    false
                }
            }

            // 确保 contentLayout 可点击（默认 true，但显式设置更安全）
            content?.isClickable = true
            content?.isFocusable = true

            return row
        }

        /**
         * 创建标签文本视图。
         *
         * @param color 颜色
         * @param text 文本
         * @return TextView 实例
         */
        private fun createTagTextView(color: Int, text: String): TextView {
            val tag = TextView(this@DirectionInfoActivity)
            tag.text = text
            tag.setTextColor(
                if (GraphicsViewUtils.isColorBright(color))
                    resources.getColor(R.color.qq_text)
                else
                    resources.getColor(R.color.white))
            tag.setTextSize(10f)
            tag.gravity = Gravity.CENTER
            tag.minWidth = dp(26f).toInt()
            tag.minHeight = dp(18f).toInt()
            tag.setPadding(dp(5f).toInt(), dp(2f).toInt(), dp(5f).toInt(), dp(2f).toInt())
            tag.background = createRoundedBackground(color)
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.marginStart = dp(8f).toInt()
            tag.layoutParams = params
            return tag
        }

        /** 站点是当前起点 / 终点时返回对应的胶囊标签，否则返回 null。 */
        private fun createEndpointTag(stationName: String?): TextView? {
            val label: String
            if (stationName == null) {
                return null
            } else if (stationName == startStation) {
                label = "起点"
            } else if (stationName == endStation) {
                label = "终点"
            } else {
                return null
            }
            val tag = TextView(this@DirectionInfoActivity)
            tag.text = label
            tag.setTextColor(resources.getColor(R.color.qq_blue_dark))
            tag.setTextSize(10f)
            tag.gravity = Gravity.CENTER
            tag.minWidth = dp(26f).toInt()
            tag.minHeight = dp(18f).toInt()
            tag.setPadding(dp(5f).toInt(), dp(2f).toInt(), dp(5f).toInt(), dp(2f).toInt())
            tag.background = createRoundedBackground(resources.getColor(R.color.qq_blue_soft))
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.marginStart = dp(8f).toInt()
            tag.layoutParams = params
            return tag
        }

        /**
         * 创建roundedbackground。
         *
         * @param color 颜色
         * @return GradientDrawable 实例
         */
        private fun createRoundedBackground(color: Int): GradientDrawable {
            val drawable = GradientDrawable()
            drawable.shape = GradientDrawable.RECTANGLE
            drawable.cornerRadius = dp(6f)
            drawable.setColor(color)
            return drawable
        }
    }
}
