package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.rabbitc.subway.R
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.LineLegendItem
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.listener.OnStationLongClickListener
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.LegendBuilder
import com.rabbitc.subway.utils.RouteSession
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.view.SubwayMapView
import com.rabbitc.subway.widget.DragTipView
import com.rabbitc.subway.widget.LegendListView
import java.util.ArrayList
import java.util.HashSet
import java.util.Locale

/**
 * 地铁线路地图页面，支持缩放、平移、线路高亮、起终点设置及路径展示。
 */
class MapViewActivity : BaseActivity(), OnStationLongClickListener,
    SubwayMapView.OnBlankLongClickListener {

    // ---------- 视图 ----------
    private var mapView: SubwayMapView? = null
    private var legendListView: LegendListView? = null
    private var incomingPathStations: MutableList<String>? = null
    /** 完整路径节点（方向键|站名）：路线详情页的分段计算依赖完整节点，站名列表不行。 */
    private var incomingPathNodes: MutableList<String>? = null

    // ---------- 数据 ----------
    private val legendItems: MutableList<LineLegendItem> = ArrayList()
    private var highlightedLineName: String? = null
    private var startStation: String? = null
    private var endStation: String? = null
    private var metroGraph: MetroGraph? = null
    private var stationCoords: Map<String, DoubleArray>? = null
    /** 右上角可拖动悬浮 Tip：点击弹窗展示当前起终点并提供重置路线 / 路线详情。 */
    private lateinit var mapTipBubble: DragTipView
    /**
     * 建图时的地图 JSON 快照。
     *
     * <p>底栏切换用 CLEAR_TOP|SINGLE_TOP 复用顶层页；从选择地图切到别的城市后，
     * 栈里残留的本页旧实例可能只走 onNewIntent/onResume 而不走 onDataReady()。
     * 用快照比对 DataCache 即可识别这种数据已换、页面未重建的情况。
     */
    private var mapJsonSnapshot: String? = null
    /** 建图时的未来模式快照；模式切换后需要重新注入数据并重绘地图。 */
    private var mapFutureModeSnapshot: Boolean? = null

    // ---------- 生命周期 ----------

    /**
     * 数据就绪后初始化交互式地铁地图页面。
     *
     * <p>执行以下初始化流程：
     * <ol>
     *   <li>初始化 {@link SubwayMapView} 和 {@link LegendListView} 视图</li>
     *   <li>加载站点坐标、线路数据和图例列表</li>
     *   <li>构建 {@link MetroGraph} 用于路径搜索</li>
     *   <li>从 Intent 恢复起终点状态，如有外部路径直接绘制</li>
     * </ol>
     *
     * @param savedInstanceState 保存的实例状态
     */
    @SuppressLint("SetTextI18n")
    override fun onDataReady(savedInstanceState: Bundle?) {
        try {
            setContentView(R.layout.activity_map)
            // 右滑抽屉与查询页共用同一份 include_drawer_panel 布局与绑定逻辑
            com.rabbitc.subway.utils.AppDrawer.bind(this)
            initViews()
            setupListeners()
            com.rabbitc.subway.utils.BottomNavHelper.attach(this, R.id.nav_map)
            loadDataAndBuildGraph()
            restoreStateFromIntent()
            // 记录本次建图所用的地图数据；旧实例被复用时据此判断是否已切换城市。
            mapJsonSnapshot = DataCache.getInstance().jsonData
            mapFutureModeSnapshot = FutureMode.isEnabled()
        } catch (e: Exception) {
            Log.e("MapActivity", "启动失败", e)
            Toast.makeText(this, "错误: " + e.message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    /**
     * 页面回到前台时校验地图数据是否已被其它页面换掉。
     *
     * <p>从地图页进入选择地图并切换城市后，本页旧实例可能仍留在任务栈里；
     * 再次点底栏地图时 {@code CLEAR_TOP|SINGLE_TOP} 会直接复用它，只走
     * onNewIntent/onResume，不会重新执行 {@link #onDataReady(Bundle)}，于是仍显示旧图。
     * 用 JSON 快照比对即可识别这种数据已换、页面未重建的情况并原地重建。
     */
    override fun onResume() {
        super.onResume()
        val currentJson = DataCache.getInstance().jsonData
        val modeChanged = mapFutureModeSnapshot != null &&
                mapFutureModeSnapshot != FutureMode.isEnabled()
        if (mapJsonSnapshot != null && mapJsonSnapshot != currentJson) {
            rebuildAfterMapSwitch(currentJson)
        } else if (modeChanged) {
            // 未来/现在模式切换：重新建图（MetroGraph 建图受模式影响）并把模式注入 JS，
            // 让 WebView 从现在的图切换为未来的图。
            Log.i("MapActivity", "检测到未来模式切换，重绘地图")
            loadDataAndBuildGraph()
            mapFutureModeSnapshot = FutureMode.isEnabled()
        } else {
            mapJsonSnapshot = currentJson
        }
    }

    /** 地图数据已换：清掉旧城市的高亮/起终点/路径，按新数据重建整张图。 */
    private fun rebuildAfterMapSwitch(currentJson: String?) {
        Log.i("MapActivity", "检测到地图数据变化，重建地图")
        mapJsonSnapshot = currentJson
        mapFutureModeSnapshot = FutureMode.isEnabled()

        highlightedLineName = null
        startStation = null
        endStation = null
        incomingPathStations = null
        incomingPathNodes = null
        if (legendListView != null) legendListView?.setSelectedLine(null)
        if (mapView != null) {
            mapView?.clearPath()
            mapView?.highlightLines(emptySet<String>())
        }

        loadDataAndBuildGraph()
        // 切城市后旧起终点与路径都失效。不调用 restoreStateFromIntent()，
        // 否则旧 Intent extras 里的站名会被当成新城市站点恢复回来。
        RouteSession.get().clearRoute()
    }

    /**
     * 处理从线路详情页返回的结果。
     *
     * <p>当用户在 {@link DirectionInfoActivity} 中修改了起终点后，
     * 回传结果更新起终点显示。如果起终点发生变化且均已设置，
     * 则清除外部路径并重新搜索路径。
     *
     * @param requestCode 请求码
     * @param resultCode  结果码
     * @param data        返回的 Intent 数据
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_LINE_DETAIL) {
            handleLineDetailResult(resultCode, data)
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

    // ---------- 初始化 ----------
    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        val mv: SubwayMapView = findViewById(R.id.subwayMapView)
        mapView = mv
        mv.setOnStationLongClickListener(this)
        mv.setOnBlankLongClickListener(this)
        legendListView = findViewById(R.id.legendListView)
        // 起终点行与重置路线 / 路线详情按钮已删除，改由可拖动悬浮 Tip 承载
        mapTipBubble = findViewById(R.id.mapTipBubble)
        mapTipBubble.setOnTipClickListener(object : DragTipView.OnTipClickListener {
            override fun onTipClick() {
                showMapTipDialog()
            }
        })
    }

    /** 点击悬浮 Tip 弹出的对话框：展示当前起终点，并给出入口按钮。 */
    private fun showMapTipDialog() {
        val message = StringBuilder()
        if (startStation != null) message.append("起点：").append(startStation).append('\n')
        if (endStation != null) message.append("终点：").append(endStation).append('\n')
        if (message.isEmpty()) message.append("尚未设置起点和终点\n")
        message.append("\n长按地图选点设置起终点，长按空白处清除。")

        AlertDialog.Builder(this)
            .setTitle("路线信息")
            .setMessage(message.toString().trim())
            .setNegativeButton("重置路线") { _, _ -> onBlankLongClick() }
            .setPositiveButton("路线详情") { _, _ -> openRouteDetail() }
            .show()
    }

    /** 从外部路径或起终点搜索结果进入路线详情页。 */
    private fun openRouteDetail() {
        // 优先用完整节点（方向键|站名）；只有站名列表时路线详情页无法解析分段
        val nodes: List<String>? = if (incomingPathNodes != null && incomingPathNodes!!.isNotEmpty())
            incomingPathNodes else incomingPathStations
        if (nodes == null || nodes.isEmpty()) {
            Toast.makeText(this, "请先查询或选择起终点", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, RouteDetailActivity::class.java)
        intent.putStringArrayListExtra(RouteDetailActivity.EXTRA_PATH, ArrayList(nodes))
        if (startStation != null) intent.putExtra("start_station", startStation)
        if (endStation != null) intent.putExtra("end_station", endStation)
        startActivity(intent)
    }

    /**
     * 为视图绑定点击、长按、选择等事件监听。
     */
    private fun setupListeners() {
        // 地图信息卡右上角的原生全屏按钮
        findViewById<View>(R.id.btnFullScreen).setOnClickListener { openFullscreenMap() }

        // 图例点击只改变显示状态；真正的路径绘制仍由起终点或外部路径触发。
        legendListView?.setItems(legendItems)
        legendListView?.setOnItemSelectedListener(object : LegendListView.OnItemSelectedListener {
            override fun onItemSelected(item: LineLegendItem) {
                openLineDetail(item.lineId)
            }
        })

        // 设计稿 02：右上角网格入口 → 选择地图
        findViewById<View>(R.id.btnMapGrid).setOnClickListener {
            startActivity(Intent(this, MapManageActivity::class.java))
        }

        // 设计稿 02：44dp 搜索胶囊，按线路名过滤图例
        val searchInput: EditText = findViewById(R.id.searchInput)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                filterLegend(if (s == null) "" else s.toString().trim())
            }
        })
    }

    /** 按线路名关键字过滤线路图例，空关键字恢复全量。 */
    private fun filterLegend(keyword: String) {
        if (keyword.isEmpty()) {
            legendListView?.setItems(legendItems)
            return
        }
        val lower = keyword.lowercase(Locale.getDefault())
        val filtered: MutableList<LineLegendItem> = ArrayList()
        for (item in legendItems) {
            val name = item.lineName
            if (name != null && name.lowercase(Locale.getDefault()).contains(lower)) {
                filtered.add(item)
            }
        }
        legendListView?.setItems(filtered)
    }

    // ---------- 全屏 ----------

    /**
     * 打开独立的全屏地图页。
     *
     * <p>全屏不采用把 WebView 搬来搬去的做法：卡片里的地图是 300dp 高的，
     * 搬进全屏容器后 viewport 变化、insets 与横竖屏切换都会互相牵扯，容易出
     * 半屏白边或投影按旧尺寸算的问题。交给一个专门的 Activity 更干净——
     * 它自己就是全屏、自己就能横竖屏，返回也天然是退出全屏。</p>
     *
     * <p>起终点和已选路径通过 Intent 带过去，全屏页重新注入同一份数据并重画，
     * 用户看到的还是同一条路线。</p>
     */
    private fun openFullscreenMap() {
        val intent = Intent(this, MapFullscreenActivity::class.java)
        if (startStation != null) intent.putExtra("start_station", startStation)
        if (endStation != null) intent.putExtra("end_station", endStation)
        if (incomingPathStations != null) {
            intent.putStringArrayListExtra("path_stations", ArrayList(incomingPathStations!!))
        }
        if (incomingPathNodes != null) {
            intent.putStringArrayListExtra("path_nodes", ArrayList(incomingPathNodes!!))
        }
        startActivity(intent)
    }

    // ---------- 数据加载 ----------
    /**
     * 加载地图数据并重建线路图。
     */
    private fun loadDataAndBuildGraph() {
        val cache = DataCache.getInstance()
        // 坐标、图例和路径图都从同一份 DataCache 构建，避免页面之间出现名称不一致。
        stationCoords = cache.stationCoords
        if (stationCoords == null || stationCoords!!.isEmpty()) {
            mapView?.showError("站点坐标数据为空")
            return
        }

        // 构建图例数据
        val keyCity = cache.keyCity
        buildLegendData()

        // 构建 MetroGraph
        val graph = MetroGraph()
        val metroData: MetroData = cache.metroData!!
        graph.buildGraphs(metroData, keyCity)
        metroGraph = graph
        mapView?.setData()
        mapView?.setMetroGraph(graph)
    }

    /**
     * 构建图例展示数据。
     */
    private fun buildLegendData() {
        legendItems.clear()
        legendItems.addAll(LegendBuilder.buildLegendItems(DataCache.getInstance(), false))
    }

    // ---------- 恢复 Intent 状态 ----------
    /**
     * 恢复状态从intent。
     */
    @SuppressLint("SetTextI18n")
    private fun restoreStateFromIntent() {
        val intent = getIntent()
        startStation = intent.getStringExtra("start_station")
        endStation = intent.getStringExtra("end_station")

        // 底栏互跳不带 extras：从跨页会话兜底恢复，保证查询 → 地图状态不丢
        val session = RouteSession.get()
        if (startStation == null) startStation = session.startStation
        if (endStation == null) endStation = session.endStation

        // 获取外部传入的路径站点列表（优先）
        val pathList: ArrayList<String>? = intent.getStringArrayListExtra("path_stations")
        if (pathList != null && !pathList.isEmpty()) {
            incomingPathStations = ArrayList(pathList)
        } else {
            val sessionStations = session.pathStations
            if (sessionStations != null && !sessionStations.isEmpty()) {
                incomingPathStations = ArrayList(sessionStations)
            }
        }
        // 完整节点（方向键|站名）：转交路线详情页时必须用这一份
        val nodeList: ArrayList<String>? = intent.getStringArrayListExtra("path_nodes")
        if (nodeList != null && !nodeList.isEmpty()) {
            incomingPathNodes = ArrayList(nodeList)
        } else {
            val sessionNodes = session.pathNodes
            if (sessionNodes != null && !sessionNodes.isEmpty()) {
                incomingPathNodes = ArrayList(sessionNodes)
            }
        }

        // 决策：如果有外部路径，直接绘制；否则按原有逻辑（起终点搜索）
        if (incomingPathStations != null && !incomingPathStations!!.isEmpty()) {
            drawExternalPath(incomingPathStations!!)
        } else if (startStation != null && endStation != null) {
            highlightPath() // 自动搜索
        }
        legendListView?.setSelectedLine(null)

        // 本页的最新状态回写会话，供查询页 / 路线详情页读取
        session.syncStations(startStation, endStation)
        if (incomingPathNodes != null || incomingPathStations != null) {
            session.syncPath(incomingPathNodes, incomingPathStations)
        }
    }

    /**
     * 绘制external路径。
     *
     * @param pathStations 路径站点 参数
     */
    private fun drawExternalPath(pathStations: List<String>) {
        // 外部传入的是站点名称而非图节点，交给 WebView 统一完成坐标映射和绘制。
        if (mapView != null) {
            mapView?.clearPath()
            mapView?.drawPathWithStations(pathStations)
            // 缩放至这些站点
            mapView?.zoomToFitStations(HashSet(pathStations))
        }
    }

    // ---------- 路径绘制 ----------
    /**
     * highlight路径。
     */
    private fun highlightPath() {
        // 只有起终点齐全时才规划路径；否则清除旧路线避免残留视觉状态。
        val start = startStation
        val end = endStation
        if (start == null || end == null) {
            Toast.makeText(this, "请先设置起点和终点", Toast.LENGTH_SHORT).show()
            return
        }
        val graph = metroGraph
        if (graph == null || stationCoords == null || stationCoords!!.isEmpty()) {
            Toast.makeText(this, "数据未就绪，请重新加载", Toast.LENGTH_SHORT).show()
            return
        }
        val allStations = graph.getAllStations()
        if (!allStations.contains(start) || !allStations.contains(end)) {
            Toast.makeText(this, "起点或终点不存在", Toast.LENGTH_SHORT).show()
            return
        }
        mapView?.clearPath()
        mapView?.drawPath(start, end)
        mapView?.zoomToFitStations(setOf(start, end))
    }

    // ---------- 线路详情跳转 ----------
    /**
     * 打开线路详情页。
     *
     * @param lineId 线路id 参数
     */
    private fun openLineDetail(lineId: String?) {
        val detailIntent = Intent(this, DirectionInfoActivity::class.java)
        detailIntent.putExtra(DirectionInfoActivity.EXTRA_LINE_ID, lineId)
        if (startStation != null) detailIntent.putExtra("start_station", startStation)
        if (endStation != null) detailIntent.putExtra("end_station", endStation)
        startActivityForResult(detailIntent, REQUEST_LINE_DETAIL)
    }

    /**
     * 处理线路详情结果。
     *
     * @param resultCode 结果码
     * @param data 数据
     */
    @SuppressLint("SetTextI18n")
    private fun handleLineDetailResult(resultCode: Int, data: Intent?) {
        // 清除线路高亮（解除长按图例的高亮态）
        highlightedLineName = null
        mapView?.highlightLines(emptySet<String>())

        if (resultCode == RESULT_OK && data != null) {
            val start: String? = data.getStringExtra("start_station")
            val end: String? = data.getStringExtra("end_station")
            val hasNewStart = start != null && start != startStation
            val hasNewEnd = end != null && end != endStation
            if (hasNewStart) {
                startStation = start
            }
            if (hasNewEnd) {
                endStation = end
            }

            // 起终点变化同步到跨页会话，供查询页回填
            RouteSession.get().syncStations(startStation, endStation)

            // 如果起终点发生变化，清除外部路径并重新搜索
            if ((hasNewStart || hasNewEnd) && startStation != null && endStation != null) {
                incomingPathStations = null // 清除外部路径
                incomingPathNodes = null
                highlightPath()
            } else if (start != null && end != null && incomingPathStations == null) {
                // 如果没有外部路径，且起终点都有效，则搜索（但通常不会发生）
                highlightPath()
            }

            // ⚠️ 这里绝不能再调 highlightLines(empty)：JS 端 setAllMode 会把
            // tempLineGroup 整个清掉，刚刚 highlightPath() 画出的路线会被立即抹掉。
            legendListView?.setSelectedLine(null)
        }
    }

    // ---------- 长按事件（站点 + 空白区域） ----------

    /**
     * 处理地图上站点的长按事件，用于设置或重置起终点。
     *
     * <p>行为逻辑：
     * <ul>
     *   <li>如果该站点是规划建设站点，直接返回不处理</li>
     *   <li>如果起终点全部为空，弹出对话框询问设为起点还是终点</li>
     *   <li>如果起终点均已设置，询问是否重置（将该站点设为起点并清空终点）</li>
     * </ul>
     *
     * @param stationName 被长按的站点名称
     */
    @SuppressLint("SetTextI18n")
    override fun onStationLongClick(stationName: String) {
        if (StationUtils.isFutureStation(stationName)) return
        if (startStation == null || endStation == null) {
            // 第一次设置
            showSetStationDialog(stationName)
        } else {
            // 已存在起终点，询问重置
            AlertDialog.Builder(this)
                .setTitle("重置起终点")
                .setMessage("已存在起点和终点，是否重置？")
                .setPositiveButton("重置，将此站设置为起点") { _, _ ->
                    startStation = stationName
                    endStation = null
                    incomingPathStations = null
                    incomingPathNodes = null
                    RouteSession.get().clearRoute()
                    RouteSession.get().syncStations(stationName, null)
                    Toast.makeText(this, "起点已重置，请再长按设置终点", Toast.LENGTH_SHORT).show()
                    mapView?.clearPath()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /**
     * 处理地图空白区域的长按事件，用于清除已设置的起终点。
     *
     * <p>如果未设置起终点则提示用户；否则弹出确认对话框，
     * 确认后清除起终点、外部路径和高亮状态，恢复地图初始状态。
     */
    override fun onBlankLongClick() {
        if (startStation == null && endStation == null) {
            Toast.makeText(this, "当前未设置起点和终点", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("清除起终点")
            .setMessage("是否清除已设置的起点和终点？")
            .setPositiveButton("清除") { _, _ ->
                startStation = null
                endStation = null
                incomingPathStations = null
                incomingPathNodes = null
                RouteSession.get().clearRoute()
                mapView?.highlightLines(emptySet<String>())
                highlightedLineName = null
                Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show()
                mapView?.clearPath()
                mapView?.highlightLines(emptySet<String>())
                highlightedLineName = null
                legendListView?.setSelectedLine(null)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 显示设置站点对话框。
     *
     * @param stationName 站点名
     */
    @SuppressLint("SetTextI18n")
    private fun showSetStationDialog(stationName: String) {
        AlertDialog.Builder(this)
            .setTitle("设置站点")
            .setMessage("将 \"" + stationName + "\" 设为起点还是终点？")
            .setNegativeButton("起点") { _, _ ->
                startStation = stationName
                incomingPathStations = null
                incomingPathNodes = null
                RouteSession.get().syncStations(startStation, endStation)
                Toast.makeText(this, "起点已设为 " + stationName, Toast.LENGTH_SHORT).show()
                if (endStation != null) highlightPath()
            }
            .setPositiveButton("终点") { _, _ ->
                endStation = stationName
                incomingPathStations = null
                incomingPathNodes = null
                RouteSession.get().syncStations(startStation, endStation)
                Toast.makeText(this, "终点已设为 " + stationName, Toast.LENGTH_SHORT).show()
                if (startStation != null) highlightPath()
            }
            .setNeutralButton("取消", null)
            .show()
    }

    companion object {
        // ---------- 常量 ----------
        private const val REQUEST_LINE_DETAIL = 100
    }
}
