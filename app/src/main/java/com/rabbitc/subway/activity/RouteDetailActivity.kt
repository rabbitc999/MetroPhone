package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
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
import com.rabbitc.subway.R
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.algorithm.TimeCalculator
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.RouteSegment
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.utils.LineTagUtils
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.TextMatchUtils
import com.rabbitc.subway.utils.WidgetUtils
import com.rabbitc.subway.widget.DragTipView
import com.rabbitc.subway.widget.StartEndBar
import java.util.ArrayList

/**
 * 路径详情：分段展示沿途站点、换乘信息及时间。
 */
class RouteDetailActivity : BaseActivity() {

    // ---------- 视图 ----------
    private var listView: ListView? = null

    // ---------- 数据 ----------
    private var startStation: String? = null
    private var endStation: String? = null
    private val displayItems: MutableList<Any> = ArrayList()
    private var startEndBar: StartEndBar? = null
    /** 右上角可拖动悬浮 Tip：点击 Toast 提示起终点。 */
    private var tipBubble: DragTipView? = null
    var timeMillis: Long = 0L

    // ---------- 内部数据类 ----------
    /**
     * 头部条目。
     */
    private class HeaderItem {
        var title: String?
        var color: Int
        var hasColor: Boolean

        constructor(title: String?, color: Int) {
            this.title = title
            this.color = color
            hasColor = true
        }

        constructor(title: String?) {
            this.title = title
            this.color = 0
            hasColor = false
        }
    }

    /**
     * 路线站点条目。
     */
    private class RouteStationItem {
        var index: Int = 0
        var stationName: String? = null
        var timeStr: String? = null
        var extraText: String? = null
        var isInnerTransfer = false
        var isOutTransfer = false
        var isDirText = false
        var isWalkItem = false
        var distanceStr: String? = null

        constructor(index: Int, stationName: String?, timeStr: String?, extraText: String?,
                    distanceStr: String?) {
            this.index = index
            this.stationName = stationName
            this.timeStr = timeStr
            this.distanceStr = distanceStr
            this.extraText = extraText
        }

        constructor(stationName: String?, timeStr: String?, extraText: String?) {
            this.stationName = stationName
            this.timeStr = timeStr
            this.extraText = extraText
            isDirText = true
        }
    }

    // ---------- 生命周期 ----------

    /**
     * 数据就绪后构建并展示路径详情。
     *
     * <p>接收上级页面传入的路径节点列表，通过 {@link MetroGraph} 解析为分段信息，
     * 计算每个站点的累计时间和距离，逐段展示沿途站点、换乘提示和预计到达时间。
     * 展示内容包括：行程开始（进站）、各分段标题及行驶方向、沿途站点列表、
     * 换乘信息（站内/出站）、行程结束（出站）。
     *
     * @param savedInstanceState 保存的实例状态
     */
    override fun onDataReady(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_route_detail)

        listView = findViewById(R.id.listViewStations)
        startEndBar = findViewById(R.id.startEndBar)
        startEndBar!!.setOnStartEndClickListener { finish() }
        // 起终点行不再占标题栏下一整行，改由可拖动悬浮 Tip 承载；点击 Toast 提示起终点
        tipBubble = findViewById(R.id.tipBubble)
        tipBubble!!.setOnTipClickListener { showStartEndTip() }

        val path = intent.getStringArrayListExtra(EXTRA_PATH)
        if (path == null || path.size < 2) {
            Toast.makeText(this, "路径数据无效", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        // 路径必须包含方向键|站名分隔符；纯站名列表无法解析分段，直接退出而不是崩溃
        for (node in path) {
            if (node == null || !node.contains("|")) {
                Toast.makeText(this, "无法解析路径分段", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        }

        val cache = DataCache.getInstance()
        val metroGraph = MetroGraph()
        val metroData = cache.metroData
        metroGraph.buildGraphs(metroData!!, cache.keyCity)

        val segments = metroGraph.getRouteSegments(path)
        if (segments.isEmpty()) {
            Toast.makeText(this, "无法解析路径", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        buildDisplayItems(metroGraph, path, segments)

        val adapter = RouteAdapter(this, displayItems)
        listView!!.adapter = adapter

        // 显示起终点
        startStation = intent.getStringExtra("start_station")
        endStation = intent.getStringExtra("end_station")
        updateStartEndDisplay()

        WidgetUtils.setListViewHeightBasedOnChildren(listView!!)
    }

    /**
     * 更新开始end展示。
     */
    @SuppressLint("SetTextI18n")
    private fun updateStartEndDisplay() {
        // 起终点改由悬浮 Tip 承载：两端都没拿到时球不显示（理论进不到这个分支）
        val hasAny = startStation != null || endStation != null
        tipBubble!!.visibility = if (hasAny) View.VISIBLE else View.GONE
    }

    /** 点击悬浮 Tip 时的 Toast：起点 / 终点（哪端没传就不显示哪端）。 */
    private fun showStartEndTip() {
        val message = when {
            startStation != null && endStation != null -> "$startStation → $endStation"
            startStation != null -> "起点：$startStation"
            endStation != null -> "终点：$endStation"
            else -> "尚未获取起终点"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---------- 辅助：从节点中提取站名 ----------
    /**
     * 获取站点从node。
     *
     * @param node node 参数
     * @return 结果字符串
     */
    private fun getStationFromNode(node: String): String {
        val parts = node.split("\\|".toRegex())
        return if (parts.size >= 4) parts[3] else node // fallback
    }

    // ---------- 构建显示数据 ----------
    @SuppressLint("DefaultLocale")
    private fun buildDisplayItems(metroGraph: MetroGraph, path: List<String>,
                                  segments: List<RouteSegment>) {
        val cache = DataCache.getInstance()
        // 详情列表按“段标题 + 站点明细”交替组织，适配器只负责渲染已计算好的展示模型。

        // ========== 核心修改：使用 MetrodData 代替 parsedMap ==========
        val metroData = cache.metroData
        val linesObj: Map<String, Line> = metroData?.lines ?: emptyMap()
        // ===============================================================

        // 换乘标签自动识别：与线路详情站点列表同口径，按方向站点表统计每站可见线路
        // （旧版地图 stations[].lines 为空数组时这是唯一可靠来源），并按时间轴过滤。
        val keyCity = cache.keyCity
        val visibleLines = LineTagUtils.visibleLineIdsByStation(metroData)

        var lastMinute = 0.0
        var prevEndStation: String? = null
        displayItems.add(HeaderItem("行程开始"))
        displayItems.add(RouteStationItem(
            "通过闸机后进入地铁站",
            "0.0 分钟",
            "进站"
        ))

        for (segIdx in segments.indices) {
            val seg = segments[segIdx]
            val nextSeg = if (segIdx + 1 < segments.size) segments[segIdx + 1] else null

            // 步行段：单独一行，不画等待列车和站点明细
            if (seg.isWalk) {
                val firstSeg = segIdx == 0
                val busLines = seg.walkBusLines
                val bus = "bus" == seg.walkMode && !busLines.isNullOrEmpty()
                val walkText = if (firstSeg) {
                    (if (bus) "乘 " + busLines!!.joinToString("、") else "步行 ") +
                            seg.walkMinutes + " 分钟到" + seg.endStation + "进站"
                } else {
                    if (bus) {
                        "出站换乘 " + busLines!!.joinToString("、") +
                                " 约 " + seg.walkMinutes + " 分钟到" + seg.endStation + "进站"
                    } else {
                        "出站步行 " + seg.walkMinutes + " 分钟到" + seg.endStation + "进站"
                    }
                }
                val walkItem = RouteStationItem(
                    Int.MAX_VALUE, walkText,
                    String.format("%.1f 分钟", lastMinute),
                    null, null
                )
                walkItem.isWalkItem = true
                displayItems.add(walkItem)
                continue
            }

            // 1. 分段标题
            val titleColor = getSegmentTitleColor(seg, linesObj)
            displayItems.add(HeaderItem(seg.lineName, titleColor))

            // 2. 乘坐方向
            val timeStr = buildTransferTimeStr(segIdx, lastMinute, seg,
                if (segIdx > 0) segments[segIdx - 1] else null)
            val dirItem = RouteStationItem(
                "到站台等待" + seg.direction + "方向列车",
                timeStr,
                "等待"
            )
            dirItem.isDirText = true
            displayItems.add(dirItem)

            // 3. 提取分段节点
            val segmentNodes = extractSegmentNodes(path, seg)
            if (segmentNodes.isEmpty()) continue

            // 若当前分段的起点与上一分段终点相同，去掉第一个节点
            if (seg.startStation == prevEndStation) {
                segmentNodes.removeAt(0)
            }
            prevEndStation = seg.endStation

            // 4. 计算累计时间和距离
            val accumMinutes = computeAccumulatedMinutes(path, segmentNodes, metroGraph)
            val accumDistances = computeAccumulatedDistances(path, segmentNodes, metroGraph)

            var stationIndex = 1
            for (i in segmentNodes.indices) {
                val node = segmentNodes[i]
                val station = getStationFromNode(node)
                val accumMin = accumMinutes[i]
                val accumDist = accumDistances[i]
                val nodeTime = String.format("%.1f 分钟", accumMin)
                val nodeDist = String.format("%.1f km", accumDist)
                var extraText: String? = null
                if (i == 0) extraText = "发车"
                if (i == segmentNodes.size - 1) extraText = "下车"

                val item = RouteStationItem(
                    stationIndex,
                    station,
                    nodeTime,
                    extraText, nodeDist
                )
                displayItems.add(item)
                stationIndex++
                lastMinute = accumMin
            }

            // 5. 换乘或下车提示
            if (nextSeg != null && !nextSeg.isWalk) {
                val dirKey = seg.dirKey
                val nextDirKey = nextSeg.dirKey
                var transferSeconds = if (dirKey != null && nextDirKey != null)
                    StationUtils.getTransferTime(seg.endStation, dirKey, nextDirKey)
                else 0.0
                // 异名换乘走站外步行，站内换乘表查不到，按 virtual_transfers 的步行时间算
                val virtualWalk = nextSeg.virtualWalkMinutes
                if (virtualWalk > 0) {
                    transferSeconds = virtualWalk * 60.0
                }
                val transferMinutes = transferSeconds / 60.0
                val transferType = if (nextSeg.isOutStationTransfer) "出站换乘" else "站内换乘"
                val lineName = nextSeg.lineName
                val transferDesc = if (virtualWalk > 0) {
                    // 异名换乘：两头不是同一个站，说清楚走到哪一站
                    String.format("出站步行 %d 分钟到%s换乘 %s",
                        virtualWalk, nextSeg.startStation, lineName)
                } else {
                    String.format("下车换乘 %s，%s约%.0f分钟",
                        lineName, transferType, transferMinutes)
                }
                val transferTime = String.format("%.1f 分钟", lastMinute)

                val transferItem = RouteStationItem(
                    Int.MAX_VALUE,
                    transferDesc,
                    transferTime,
                    null, null   // 距离不显示
                )
                if (nextSeg.isOutStationTransfer) {
                    transferItem.isOutTransfer = true
                } else {
                    transferItem.isInnerTransfer = true
                }
                displayItems.add(transferItem)
            } else {
                val endTime = String.format("%.1f 分钟", lastMinute)
                val endItem = RouteStationItem(
                    "在" + seg.endStation + "准备下车",
                    endTime,
                    "下车"
                )
                displayItems.add(endItem)
                // 终点落在虚拟换乘的另一头：这一段不坐车，出站步行过去就到
                if (seg.walkOutMinutes > 0 && seg.walkOutTo != null) {
                    displayItems.add(RouteStationItem(
                        "出站步行 " + seg.walkOutMinutes + " 分钟到" + seg.walkOutTo,
                        String.format("%.1f 分钟", lastMinute + seg.walkOutMinutes),
                        "步行"
                    ))
                }
            }
        }

        val avgEntryTime = DataCache.getInstance().avgEntryTime / 60
        val endTime = String.format("%.1f 分钟", lastMinute + avgEntryTime)
        displayItems.add(HeaderItem("行程结束"))
        displayItems.add(RouteStationItem(
            "通过闸机后离开地铁站",
            endTime,
            "出站"
        ))
    }

    private fun computeAccumulatedDistances(path: List<String>, segmentNodes: List<String>,
                                            metroGraph: MetroGraph): List<Double> {
        // 每个站点都从完整路径前缀重新计算，保证换乘后距离仍是全程累计值。
        val distances = ArrayList<Double>()
        for (node in segmentNodes) {
            val idx = path.indexOf(node)
            if (idx == -1) continue
            val subPath = path.subList(0, idx + 1)
            val dist = metroGraph.computePathDistance(subPath)
            distances.add(dist)
        }
        return distances
    }

    // ========== 修改了参数类型 (Map<String, Object> -> Map<String, Line>) ==========
    /**
     * 获取区间title颜色。
     *
     * @param seg seg 参数
     * @param linesObj 线路obj 参数
     * @return 计算得到的整数值
     */
    private fun getSegmentTitleColor(seg: RouteSegment, linesObj: Map<String, Line>): Int {
        val line = linesObj[seg.lineId.orEmpty()]
        var colorStr = line?.color ?: "#999999"
        if (!colorStr.startsWith("#")) colorStr = "#$colorStr"
        return Color.parseColor(colorStr)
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
        val city = line.city ?: keyCity
        val name = TextMatchUtils.cleanLineDisplayName(line.name ?: lineId) ?: lineId
        return if (city == null || city == keyCity || name.startsWith(city)) name else city + name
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

    /**
     * 构建换乘时间str。
     *
     * @param segIdx segidx 参数
     * @param lastMinute last分钟 参数
     * @param seg seg 参数
     * @param lastSeg lastseg 参数
     * @return 结果字符串
     */
    private fun buildTransferTimeStr(segIdx: Int, lastMinute: Double, seg: RouteSegment,
                                     lastSeg: RouteSegment?): String {
        val avgEntryTime = DataCache.getInstance().avgEntryTime / 60
        if (segIdx == 0) return String.format("%.1f 分钟", avgEntryTime)
        val weight = SearchWeight.fromContext(this)
        var transferTime = 0.0
        if (lastSeg != null) {
            if (lastSeg.isWalk) {
                // 上一段是站外步行段：换乘时间就是步行分钟数
                transferTime = lastSeg.walkMinutes * 60.0
            } else {
                transferTime = StationUtils.getTransferTime(
                    seg.startStation,        // 换乘站（当前段的起点）
                    lastSeg.dirKey,          // 上一方向
                    seg.dirKey               // 当前方向
                )
            }
        }
        val minute = lastMinute + (transferTime / 60.0)
        return String.format("%.1f 分钟", minute)
    }

    /**
     * extract区间nodes。
     *
     * @param path 路径
     * @param seg seg 参数
     * @return 结果列表
     */
    private fun extractSegmentNodes(path: List<String>, seg: RouteSegment): MutableList<String> {
        // 通过方向段的起终点定位原始图节点，保留方向信息供时间计算使用。
        val nodes = ArrayList<String>()
        var inSegment = false
        for (node in path) {
            val station = getStationFromNode(node)
            if (station == seg.startStation && !inSegment) {
                inSegment = true
            }
            if (inSegment) {
                nodes.add(node)
                if (station == seg.endStation) {
                    break
                }
            }
        }
        return nodes
    }

    private fun computeAccumulatedMinutes(path: List<String>, segmentNodes: List<String>,
                                          metroGraph: MetroGraph): List<Double> {
        val avgEntryTime = DataCache.getInstance().avgEntryTime / 60
        val minutes = ArrayList<Double>()
        val weight = SearchWeight.fromContext(this)
        for (node in segmentNodes) {
            val idx = path.indexOf(node)
            if (idx == -1) continue
            val subPath = path.subList(0, idx + 1)
            val timeSec = TimeCalculator.computeTotalTime(subPath, metroGraph, weight, timeMillis)
            if (timeSec < 1e-3) {
                minutes.add(avgEntryTime)
            } else {
                minutes.add(timeSec / 60.0 - avgEntryTime)
            }
        }
        return minutes
    }

    // ---------- 内部适配器 ----------
    /**
     * 列表适配器：RouteAdapter。
     */
    private class RouteAdapter(private val context: Context, private val data: List<Any>) : BaseAdapter() {
        private val inflater: LayoutInflater = LayoutInflater.from(context)

        override fun getCount(): Int = data.size
        override fun getItem(position: Int): Any? = data[position]
        override fun getItemId(position: Int): Long = position.toLong()

        /** dp → px：列表行是代码拼的，所有尺寸按 dp 换算，避免不同密度下粗细不一。 */
        private fun dp(value: Float): Int {
            return Math.round(context.resources.displayMetrics.density * value)
        }

        override fun getViewTypeCount(): Int = 3
        override fun getItemViewType(position: Int): Int {
            val obj = data[position]
            if (obj is HeaderItem) {
                return if (obj.hasColor) 0 else 2 // 有颜色=0，无颜色=2
            }
            return 1 // 站点
        }

        /**
         * Adapter 回调：按位置复用/创建列表项视图。
         *
         * @param position 列表位置
         * @param convertView 可复用的旧视图
         * @param parent 父容器
         * @return 视图对象
         */
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val type = getItemViewType(position)
            return if (type == 0 || type == 2) {
                /**
                 * 构建分组表头视图。
                 *
                 * @param position 列表位置
                 * @param convertView 可复用的旧视图
                 * @return 处理结果
                 */
                getHeaderView(position, convertView)
            } else {
                /**
                 * 构建站点列表行视图。
                 *
                 * @param position 列表位置
                 * @param convertView 可复用的旧视图
                 * @param parent 父容器
                 * @return 处理结果
                 */
                getStationView(position, convertView, parent)
            }
        }

        // 标题行（横线 + 居中文字）
        /**
         * 构建分组表头视图。
         *
         * @param position 列表位置
         * @param convertView 可复用的旧视图
         * @return 视图对象
         */
        private fun getHeaderView(position: Int, convertView: View?): View {
            val header = data[position] as HeaderItem
            val container: FrameLayout
            val tvTitle: TextView
            val colorBlock: View?

            var result: View? = convertView
            if (convertView !is FrameLayout) {
                // 创建新的标题视图
                container = FrameLayout(context)
                container.setBackgroundColor(context.resources.getColor(R.color.white))
                container.setPadding(0, dp(6f), 0, dp(6f))

                // 横线
                val line = View(context)
                line.setBackgroundColor(context.resources.getColor(R.color.qq_line))
                val lineParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1f)))
                lineParams.gravity = Gravity.CENTER_VERTICAL
                line.layoutParams = lineParams
                container.addView(line)

                // 水平布局（颜色块 + 标题文字）
                val horizontal = LinearLayout(context)
                horizontal.orientation = LinearLayout.HORIZONTAL
                horizontal.gravity = Gravity.CENTER_VERTICAL
                horizontal.setBackgroundColor(context.resources.getColor(R.color.white))
                horizontal.setPadding(dp(8f), dp(4f), dp(8f), dp(4f))

                // 颜色块（可能不存在）：线路色条，圆角小方块，宽度比旧版更细
                var block: View? = null
                if (header.hasColor) {
                    block = View(context)
                    val blockParams = LinearLayout.LayoutParams(dp(4f), dp(14f))
                    blockParams.setMargins(0, 0, dp(8f), 0)
                    block.layoutParams = blockParams
                    horizontal.addView(block)
                }
                colorBlock = block

                // 标题文字
                tvTitle = TextView(context)
                tvTitle.setTextSize(14f)
                tvTitle.setTypeface(null, Typeface.BOLD)
                tvTitle.setTextColor(context.resources.getColor(R.color.qq_text))
                horizontal.addView(tvTitle)

                // 将水平布局居中添加到容器
                val layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT)
                layoutParams.gravity = Gravity.CENTER
                container.addView(horizontal, layoutParams)

                // 保存可变子视图到 Tag（使用长度为2的数组，[0]=标题, [1]=颜色块）
                container.tag = arrayOf<Any?>(tvTitle, colorBlock)
                result = container
            } else {
                // 复用已有视图，从 Tag 中取出子视图
                container = convertView
                val tag = container.tag as? Array<*>
                if (tag != null && tag.size == 2) {
                    tvTitle = tag[0] as TextView
                    colorBlock = tag[1] as? View
                } else {
                    // 若 Tag 丢失（例如被意外清除），则回退查找（但实际不会发生）
                    return convertView
                }
            }

            // 更新标题文字
            tvTitle.text = header.title

            // 更新颜色块（若存在）
            if (colorBlock != null) {
                colorBlock.setBackgroundColor(if (header.hasColor) header.color else Color.TRANSPARENT)
                colorBlock.visibility = if (header.hasColor) View.VISIBLE else View.GONE
            }

            return result!!
        }

        // 站点行（含序号、站名、时间、换乘标签）
        /**
         * 获取站点视图。
         *
         * @param position 列表位置
         * @param convertView 可复用的旧视图
         * @param parent 父容器
         * @return 视图对象
         */
        @SuppressLint("SetTextI18n")
        private fun getStationView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row: View = if (convertView == null || convertView is TextView) {
                inflater.inflate(R.layout.item_route_station, parent, false)
            } else {
                convertView
            }
            val item = data[position] as RouteStationItem

            val tvIndex: TextView = row.findViewById(R.id.tvIndex)
            val tvStationName: TextView = row.findViewById(R.id.tvStationName)
            val tvTime: TextView = row.findViewById(R.id.tvTime)
            val tvDistance: TextView = row.findViewById(R.id.tvDistance)
            val llTransfer: LinearLayout = row.findViewById(R.id.llTransferLines)

            // 序号 / 状态签：统一走软蓝圆角签（与线路详情站点列表同一套视觉）
            tvIndex.setBackgroundResource(R.drawable.bg_compact_index)
            tvIndex.setTextColor(context.resources.getColor(R.color.qq_blue_dark))
            tvIndex.text = item.index.toString()

            tvStationName.text = item.stationName +
                    (if (item.extraText != null && !item.isDirText) "（" + item.extraText + "）" else "")
            tvStationName.setTextColor(context.resources.getColor(R.color.qq_text))
            tvTime.text = item.timeStr
            // 里程单独成列（右对齐），不再套括号，避免与分钟列挤在一起被裁
            if (item.distanceStr != null && !item.distanceStr!!.isEmpty()) {
                tvDistance.text = item.distanceStr
            } else {
                tvDistance.text = ""
            }

            // 换乘标签
            llTransfer.removeAllViews()

            // 特殊类型着色
            if (item.isOutTransfer) {
                tvStationName.setTextColor(context.resources.getColor(R.color.qq_blue_dark))
                tvIndex.text = "换乘"
            } else if (item.isInnerTransfer) {
                tvStationName.setTextColor(context.resources.getColor(R.color.qq_blue_dark))
                tvIndex.text = "换乘"
            } else if (item.isWalkItem) {
                tvStationName.setTextColor(context.resources.getColor(R.color.qq_blue_dark))
                tvIndex.text = "步行"
            } else if (item.isDirText) {
                tvStationName.setTextColor(context.resources.getColor(R.color.qq_danger))
                tvIndex.text = item.extraText
            }

            return row
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
    }
}
