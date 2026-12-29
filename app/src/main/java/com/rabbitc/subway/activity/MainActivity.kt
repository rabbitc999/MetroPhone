package com.rabbitc.subway.activity

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.NonNull
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.adapter.RouteSegmentAdapter
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.algorithm.TimeCalculator
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataLoader
import com.rabbitc.subway.data.FavoriteRoute
import com.rabbitc.subway.data.PathResult
import com.rabbitc.subway.data.RouteSegment
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.TripHistory
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.update.UpdateChecker
import com.rabbitc.subway.utils.BottomNavHelper
import com.rabbitc.subway.utils.CoordinateUtils
import com.rabbitc.subway.utils.FavoriteRouteManager
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.GraphicsViewUtils
import com.rabbitc.subway.utils.LocationHelper
import com.rabbitc.subway.utils.RouteSession
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.TextMatchUtils
import com.rabbitc.subway.utils.TripHistoryManager
import com.rabbitc.subway.utils.VirtualTransferMode
import java.util.ArrayList
import java.util.Collections
import java.util.HashSet
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

/**
 * 主界面：地铁线路查询、路径规划、收藏路线、地图切换等。
 * <p>
 * 新增功能：附近站点每 10 秒自动刷新一次（仅在视图可见时执行）。
 */
class MainActivity : AppCompatActivity() {

    // ---------- 常量 ----------
    private companion object {
        const val REQUEST_CODE_MAP = 5
        const val REQUEST_CODE_SETTINGS = 8
        const val REQUEST_CODE_CITY_INFO = 9
        const val REQUEST_CODE_LINE_INFO = 10
        const val REQUEST_CODE_TRIP_HISTORY = 11
        const val REQUEST_LOCATION_PERMISSION = 1001
    }

    // ---------- 视图 ----------
    private lateinit var startInput: AutoCompleteTextView
    private lateinit var endInput: AutoCompleteTextView
    private lateinit var swapBtn: Button
    private lateinit var randomBtn: Button
    private lateinit var showMapBtn: View
    private lateinit var mapFileBtn: View
    private lateinit var timeMinButton: Button
    private lateinit var transferMinButton: Button
    private lateinit var crowdMinButton: Button
    private lateinit var shortestDistanceButton: Button
    private lateinit var cheapRouteButton: Button
    private lateinit var customWeightButton: Button
    private lateinit var jdAssistantBtn: View
    private lateinit var summaryText: TextView
    private lateinit var favoriteContainer: LinearLayout
    private lateinit var btnSaveFavorite: Button
    private lateinit var btnShowPath: Button
    private lateinit var checkInBtn: View
    private lateinit var tripHistoryBtn: View
    private lateinit var favoriteBtn: View
    private var nearbyStationView: View? = null
    private lateinit var nearbyStationContainer: LinearLayout
    private var summaryTable: View? = null
    private var resultView: View? = null
    private lateinit var mainDrawer: DrawerLayout
    private var routeSegmentContainer: LinearLayout? = null
    private lateinit var moreStrategyBtn: Button
    private lateinit var strategyGridLayout: GridLayout
    private lateinit var tvTitle: TextView
    private var imgTitleMenu: ImageView? = null
    private lateinit var metroTools: MetroTools

    // ---------- 数据 ----------
    private var metroGraph: MetroGraph? = null
    private var graphJson: String? = null
    /** 当前图是否在未来模式下构建，用于开关切换后自动重建。 */
    private var graphFutureMode: Boolean? = null
    private var graphVirtualTransfer: Boolean? = null
    private var allStations: MutableList<String>? = null
    private var searchPath: List<String>? = ArrayList()
    private var favoriteManager: FavoriteRouteManager? = null
    private var tripHistoryManager: TripHistoryManager? = null
    private var lastResult: QueryResultData? = null
    private var lastQueryMode = "综合推荐"

    // ---------- 线程与异步 ----------
    private val singleQueryExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var batchQueryExecutor: ExecutorService? = null
    private var currentSingleTask: Future<*>? = null
    private val singleQueryId = AtomicLong(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    // ---------- 附近站点定时刷新 ----------
    private var mHandler = Handler(Looper.getMainLooper())          // 主线程 Handler
    private var mRefreshNearbyRunnable: Runnable? = null           // 定时刷新任务
    private var isFetchingLocation = false                          // 防止重复定位请求

    // ---------- 生命周期 ----------

    /**
     * 应用启动入口，初始化主界面。
     * <p>
     * 执行以下初始化流程：
     * <ol>
     *   <li>初始化所有视图控件（起终点输入框、查询按钮、结果展示区域等）</li>
     *   <li>检查 {@link DataCache} 缓存有效性，无效则通过 {@link DataLoader} 加载数据</li>
     *   <li>构建 {@link MetroGraph} 地铁图数据结构</li>
     *   <li>初始化收藏路线管理器 {@link FavoriteRouteManager}</li>
     *   <li>加载用户偏好 {@link SearchWeight} 权重配置</li>
     *   <li>启动附近站点定时刷新任务（每 10 秒执行一次）</li>
     * </ol>
     *
     * @param savedInstanceState 保存的实例状态
     */
    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        // 未来模式开关需要在建图前初始化，保证首次读取到用户保存的设置
        FutureMode.init(this)
        super.onCreate(savedInstanceState)
        metroTools = MetroTools(this)
        setContentView(R.layout.activity_main)
        // 不上架商店就没有更新通道：启动时静默查一次 GitHub 发行版（每个进程最多一次，可在设置里关）
        UpdateChecker.checkOnLaunch(this)
        excludeSystemGestureForDrawer()

        initViews()
        setupListeners()
        BottomNavHelper.attach(this, R.id.nav_query)

        val cache = DataCache.getInstance()
        if (!cache.isCacheValid) {
            val loaded = DataLoader.loadData(this)
            if (!loaded) {
                Toast.makeText(this, "地铁数据加载失败", Toast.LENGTH_LONG).show()
                enableUI(false)
                return
            }
        }

        favoriteManager = FavoriteRouteManager(this)
        tripHistoryManager = TripHistoryManager(this)
        buildMetroGraph()
        enableUI(true)

        summaryTable?.visibility = View.GONE
        resultView?.visibility = View.GONE
        btnShowPath.visibility = View.GONE
        lastResult = null

        // 底栏互跳会以 CLEAR_TOP 重建本页、intent 不带 extras：
        // 从会话恢复最近一次查询（输入框 + 结果区），保证查询 → 地图 → 查询状态不丢
        val session = RouteSession.get()
        val sessionStart = session.startStation
        val sessionEnd = session.endStation
        val inputEmpty = startInput.text.toString().trim().isEmpty()
                && endInput.text.toString().trim().isEmpty()
        if (inputEmpty && !TextUtils.isEmpty(sessionStart) && !TextUtils.isEmpty(sessionEnd)) {
            startInput.setText(sessionStart)
            endInput.setText(sessionEnd)
            val cached = session.lastResult
            if (cached != null && sessionStart == cached.start && sessionEnd == cached.end) {
                // 起终点没变：直接复用上次结果（不重跑查询、不重复记行程历史）
                lastResult = cached
                renderResult(cached)
            } else {
                // 地图上新选的起终点：按当前策略立即查询一次，让结果与输入一致
                performSingleQuery(getEffectiveWeight())
            }
        }

        // 刷新附近站点（首次加载）
        loadNearbyStations()

        // 获取位置权限
        if (!LocationHelper.hasLocationPermission(this)) {
            ActivityCompat.requestPermissions(this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQUEST_LOCATION_PERMISSION
            )
        }

        // ========== 启动附近站点定时刷新（每 10 秒） ==========
        val refreshRunnable = object : Runnable {
            /**
             * 执行任务主体。
             */
            override fun run() {
                // 只有当附近站点视图可见时才执行刷新，避免不必要的定位
                if (nearbyStationView != null && nearbyStationView?.visibility == View.VISIBLE) {
                    loadNearbyStations()
                }
                // 继续下一轮定时
                mHandler.postDelayed(this, 10000)
            }
        }
        mRefreshNearbyRunnable = refreshRunnable
        mHandler.postDelayed(refreshRunnable, 10000)
        // ===================================================

        // 从历史行程页直接带 extra 拉起时（底部导航 tab 场景），启动后立刻回填
        val launchIntent = intent
        if (launchIntent != null && (launchIntent.hasExtra(TripHistoryActivity.EXTRA_RETURN_TRIP)
                    || launchIntent.hasExtra(TripHistoryActivity.EXTRA_RETURN_START))
        ) {
            window.decorView.post { applyTripHistorySelection(intent) }
        }
    }

    /**
     * 切换菜单展开/收起。
     */
    private fun toggleMenu() {
        if (mainDrawer.isDrawerVisible(Gravity.START)) {
            mainDrawer.closeDrawer(Gravity.START)
        } else {
            hideKeyboard()
            mainDrawer.openDrawer(Gravity.START)
        }
    }

    /**
     * 设置抽屉action。
     *
     * @param button button 参数
     * @param action action 参数
     */
    private fun setDrawerAction(button: View, action: View.OnClickListener) {
        button.setOnClickListener { view ->
            mainDrawer.closeDrawer(Gravity.START)
            action.onClick(view)
        }
    }

    /**
     * 手势导航设备上左缘滑动默认触发系统"返回"。
     * 声明左缘手势排除区（系统限制每侧最多 200dp，取竖直居中一段），
     * 保证该区域左滑优先打开菜单而非触发返回（API 29+）。
     */
    private fun excludeSystemGestureForDrawer() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val decor = window.decorView
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            val density = resources.displayMetrics.density
            val edgeWidth = (24 * density).toInt()
            val edgeHeight = (200 * density).toInt() // 系统上限 200dp，超出会被整体忽略
            val top = Math.max(0, (decor.height - edgeHeight) / 2)
            decor.systemGestureExclusionRects = Collections.singletonList(
                Rect(0, top, edgeWidth, top + edgeHeight)
            )
        }
    }

    /**
     * 页面恢复时刷新收藏路线卡片，并尝试加载附近站点（若已授权）。
     */
    override fun onResume() {
        super.onResume()
        if (DataCache.getInstance().isCacheValid && favoriteManager != null) {
            val mapChanged = !java.util.Objects.equals(graphJson, DataCache.getInstance().jsonData)
            // 在设置页切换未来模式后，返回本页要按新规则重建图和站点候选
            val futureModeChanged = graphFutureMode != null
                    && graphFutureMode != FutureMode.isEnabled()
            // 虚拟换乘开关同理：关掉后必须重建图，否则旧图里还留着步行边
            val vtModeChanged = graphVirtualTransfer != null
                    && graphVirtualTransfer != VirtualTransferMode.isEnabled()
            if (mapChanged || futureModeChanged || vtModeChanged) {
                clearPath()
                clearResults()
                buildMetroGraph()
            }
            updateFavoriteCards()
            if (nearbyStationView != null && nearbyStationView?.visibility != View.VISIBLE
                && LocationHelper.hasLocationPermission(this)
            ) {
                loadNearbyStations()
            }
        }
    }

    /**
     * 页面销毁时清理资源：
     * <ul>
     *   <li>停止定时刷新任务（移除 Handler 回调）</li>
     *   <li>关闭线程池，移除所有待处理消息</li>
     * </ul>
     */
    override fun onDestroy() {
        super.onDestroy()
        // 停止定时刷新
        if (mHandler != null && mRefreshNearbyRunnable != null) {
            mRefreshNearbyRunnable?.let { mHandler.removeCallbacks(it) }
        }
        // 关闭线程池
        if (singleQueryExecutor != null) singleQueryExecutor.shutdownNow()
        if (batchQueryExecutor != null) batchQueryExecutor?.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
    }

    /** 应用历史行程页选中的行程：回填起终点并恢复/重新计算结果。 */
    private fun applyTripHistorySelection(data: Intent?) {
        if (data == null) return
        val trip = data.getSerializableExtra(TripHistoryActivity.EXTRA_RETURN_TRIP) as? TripHistory
        val backStart = trip?.startStation
            ?: data.getStringExtra(TripHistoryActivity.EXTRA_RETURN_START)
        val backEnd = trip?.endStation
            ?: data.getStringExtra(TripHistoryActivity.EXTRA_RETURN_END)
        val backMode = trip?.mode
            ?: data.getStringExtra(TripHistoryActivity.EXTRA_RETURN_MODE)
        if (TextUtils.isEmpty(backStart) || TextUtils.isEmpty(backEnd)) return

        startInput.setText(backStart)
        endInput.setText(backEnd)
        lastQueryMode = if (TextUtils.isEmpty(backMode)) "综合推荐" else backMode!!
        hideKeyboard()
        if (trip != null && trip.pathNodes != null && !trip.pathNodes.isNullOrEmpty()
            && trip.segments != null
        ) {
            restoreTripResult(trip)
        } else if ("最长路线" == lastQueryMode) {
            performLongestQuery()
        } else if ("随机路线" == lastQueryMode) {
            performRandomQuery()
        } else {
            performSingleQuery(createWeightForMode(lastQueryMode))
        }
    }

    /**
     * 复用已有 Activity 时收到新 Intent：更新目标站点/路线并刷新。
     *
     * @param intent 来源 Intent
     */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        if (intent.hasExtra(TripHistoryActivity.EXTRA_RETURN_TRIP)
            || intent.hasExtra(TripHistoryActivity.EXTRA_RETURN_START)
        ) {
            // 等这一轮布局结束再回填，避免 performSingleQuery 在控件还没测量时跑
            window.decorView.post { applyTripHistorySelection(intent) }
        }
    }

    /**
     * 处理从子页面返回的结果。
     * （原有逻辑不变，略作保留）
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return

        if (requestCode == REQUEST_CODE_TRIP_HISTORY) {
            applyTripHistorySelection(data)
            return
        }

        val start = data.getStringExtra("start_station")
        val end = data.getStringExtra("end_station")
        val validStart = start != null && !start.contains("未选择")
        val validEnd = end != null && !end.contains("未选择")

        when (requestCode) {
            REQUEST_CODE_MAP, REQUEST_CODE_CITY_INFO, REQUEST_CODE_LINE_INFO -> {
                if (validStart) startInput.setText(start)
                else {
                    startInput.setText("")
                    clearPath()
                }
                if (validEnd) endInput.setText(end)
                else {
                    endInput.setText("")
                    clearPath()
                }
                if (!validStart || !validEnd) return
                val returnedStart = startInput.text.toString().trim()
                val returnedEnd = endInput.text.toString().trim()
                if (lastResult != null
                    && returnedStart == lastResult?.start
                    && returnedEnd == lastResult?.end
                ) {
                    restoreLastResult()
                } else {
                    performSingleQuery(getEffectiveWeight())
                }
                return
            }
            REQUEST_CODE_SETTINGS -> {
                val currentStart = startInput.text.toString().trim()
                val currentEnd = endInput.text.toString().trim()
                if (!TextUtils.isEmpty(currentStart) && !TextUtils.isEmpty(currentEnd)) {
                    performSingleQuery(getEffectiveWeight())
                }
                return
            }
        }
    }

    // ---------- 初始化视图与监听器 ----------

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        startInput = findViewById(R.id.startInput)
        endInput = findViewById(R.id.endInput)
        swapBtn = findViewById(R.id.swapBtn)
        timeMinButton = findViewById(R.id.timeMinButton)
        transferMinButton = findViewById(R.id.transferMinButton)
        crowdMinButton = findViewById(R.id.crowdMinButton)
        summaryText = findViewById(R.id.summaryText)
        routeSegmentContainer = findViewById(R.id.routeSegmentContainer)
        showMapBtn = findViewById(R.id.showMapBtn)
        mapFileBtn = findViewById(R.id.mapFileBtn)
        btnSaveFavorite = findViewById(R.id.btnSaveFavorite)
        favoriteContainer = findViewById(R.id.favoriteContainer)
        summaryTable = findViewById(R.id.summaryTable)
        resultView = findViewById(R.id.resultView)
        btnShowPath = findViewById(R.id.btnShowPath)
        randomBtn = findViewById(R.id.randomBtn)
        shortestDistanceButton = findViewById(R.id.shortestDistanceButton)
        cheapRouteButton = findViewById(R.id.cheapRouteButton)
        customWeightButton = findViewById(R.id.customWeightButton)
        jdAssistantBtn = findViewById(R.id.jdAssistantBtn)
        tvTitle = findViewById(R.id.tvTitle)
        mainDrawer = findViewById(R.id.mainDrawer)
        // 设计稿：抽屉宽度 = 屏宽 82%
        val drawerRoot: View? = findViewById(R.id.drawerRoot)
        if (drawerRoot != null) {
            val drawerLp = drawerRoot.layoutParams as DrawerLayout.LayoutParams
            drawerLp.width = (resources.displayMetrics.widthPixels * 0.82f).toInt()
            drawerRoot.layoutParams = drawerLp
        }
        imgTitleMenu = findViewById(R.id.imgTitleMenu)
        // 标题栏菜单图标从左滑出菜单
        imgTitleMenu?.setOnClickListener { toggleMenu() }
        checkInBtn = findViewById(R.id.checkInBtn)
        tripHistoryBtn = findViewById(R.id.tripHistoryBtn)
        favoriteBtn = findViewById(R.id.favoriteBtn)
        nearbyStationView = findViewById(R.id.nearbyStationView)
        nearbyStationContainer = findViewById(R.id.nearbyStationContainer)
        moreStrategyBtn = findViewById(R.id.moreStrategyBtn)
        strategyGridLayout = findViewById(R.id.strategyGridLayout)

    }

    /**
     * 为视图绑定点击、长按、选择等事件监听。
     */
    private fun setupListeners() {
        // 选择地图直接进地图管理 Activity，不再先弹城市列表对话框。
        setDrawerAction(mapFileBtn) { v ->
            hideKeyboard()
            mainDrawer.closeDrawers()
            startActivity(Intent(this@MainActivity, MapManageActivity::class.java))
        }
        // 多端同步：两台手机互换打卡与行程，走局域网，不起服务器
        setDrawerAction(findViewById(R.id.syncBtn)) { v ->
            hideKeyboard()
            mainDrawer.closeDrawers()
            startActivity(Intent(this@MainActivity, SyncActivity::class.java))
        }
        // 底部三格：设置 / 关于（夜间模式已取消，只保留白天配色）
        setDrawerAction(findViewById(R.id.drawerFootSettings)) { v ->
            startActivity(Intent(this@MainActivity, SettingActivity::class.java))
        }
        setDrawerAction(findViewById(R.id.drawerFootAbout)) { v -> showAboutAuthorDialog() }
        setDrawerAction(findViewById(R.id.stationDetectorBtn)) { v ->
            startActivity(Intent(this@MainActivity, StationDetectorActivity::class.java))
        }
        setDrawerAction(findViewById(R.id.coveragePreviewBtn)) { v -> metroTools.showCoverage() }

        setDrawerAction(checkInBtn) { v ->
            hideKeyboard()
            startActivity(Intent(this@MainActivity, CheckInActivity::class.java))
        }

        setDrawerAction(tripHistoryBtn) { v ->
            hideKeyboard()
            val intent = Intent(this@MainActivity, TripHistoryActivity::class.java)
            startActivityForResult(intent, REQUEST_CODE_TRIP_HISTORY)
        }

        setDrawerAction(favoriteBtn) { v ->
            startActivity(Intent(this@MainActivity, FavoriteRoutesActivity::class.java))
        }

        setDrawerAction(showMapBtn) { v ->
            hideKeyboard()
            v.postDelayed({
                val intent = Intent(this@MainActivity, MapViewActivity::class.java)
                val start = startInput.text.toString().trim()
                val end = endInput.text.toString().trim()
                if (!TextUtils.isEmpty(start)) intent.putExtra("start_station", start)
                if (!TextUtils.isEmpty(end)) intent.putExtra("end_station", end)
                val nodes = searchPath
                if (nodes != null && nodes.isNotEmpty()) {
                    val stationNames = ArrayList<String>()
                    for (node in nodes) {
                        val parts = GraphKeyUtils.parseNode(node)
                        stationNames.add(parts[1])
                    }
                    intent.putStringArrayListExtra("path_stations", stationNames)
                    // 完整节点（方向键|站名）：路线详情页的分段/时间计算依赖它，
                    // 只传站名会让 getRouteSegments 在 parseNode 时越界崩溃
                    intent.putStringArrayListExtra("path_nodes", ArrayList(nodes))
                }
                startActivityForResult(intent, REQUEST_CODE_MAP)
            }, 100)
        }

        swapBtn.setOnClickListener { v ->
            hideKeyboard()
            val tmp = startInput.text.toString()
            startInput.setText(endInput.text.toString())
            endInput.setText(tmp)
            performSingleQuery(getEffectiveWeight())
        }

        timeMinButton.setOnClickListener { v ->
            val weight = SearchWeight(0.0, 0.0, Double.POSITIVE_INFINITY, 1.0, 0.0)
            lastQueryMode = "最短时间"
            hideKeyboard()
            performSingleQuery(weight)
        }

        transferMinButton.setOnClickListener { v ->
            val weight = SearchWeight(0.1, 1.0, Double.POSITIVE_INFINITY, 0.0, 0.0)
            lastQueryMode = "最少换乘"
            hideKeyboard()
            performSingleQuery(weight)
        }

        crowdMinButton.setOnClickListener { v ->
            val weight = SearchWeight(0.0, 0.1, Double.POSITIVE_INFINITY, 0.0, 0.0, 1.0)
            lastQueryMode = "最不拥挤"
            hideKeyboard()
            performSingleQuery(weight)
        }

        btnSaveFavorite.setOnClickListener { v -> saveCurrentRoute() }
        btnShowPath.setOnClickListener { v -> showStationsAlongSegment() }

        randomBtn.setOnClickListener { v ->
            lastQueryMode = "随机路线"
            hideKeyboard()
            performRandomQuery()
        }

        shortestDistanceButton.setOnClickListener { v ->
            val weight = SearchWeight.getShortestWeight()
            lastQueryMode = "最短距离"
            hideKeyboard()
            performSingleQuery(weight)
        }

        cheapRouteButton.setOnClickListener { v ->
            lastQueryMode = "最长路线"
            hideKeyboard()
            performLongestQuery()
        }

        customWeightButton.setOnClickListener { v -> showCustomWeightDialog() }
        setDrawerAction(jdAssistantBtn) { v ->
            startActivity(Intent(this@MainActivity, JdListActivity::class.java))
        }

        // 菜单统一从左侧滑出（见 AGENTS.md），其余按钮不负责开合菜单

        setDrawerAction(findViewById(R.id.editMetroV2Btn)) { v ->
            startActivity(Intent(this, MetroV2Activity::class.java))
        }
        val backCallback = object : OnBackPressedCallback(true) {
            /**
             * OnBackPressedDispatcher 回调：处理返回键的自定义逻辑。
             */
            override fun handleOnBackPressed() {
                if (mainDrawer.isDrawerVisible(Gravity.START)) {
                    mainDrawer.closeDrawer(Gravity.START)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        setDrawerAction(findViewById(R.id.toCityInfoBtn)) { v ->
            val intent = Intent(this@MainActivity, CityInfoActivity::class.java)
            val start = startInput.text.toString().trim()
            val end = endInput.text.toString().trim()
            if (!TextUtils.isEmpty(start)) intent.putExtra("start_station", start)
            if (!TextUtils.isEmpty(end)) intent.putExtra("end_station", end)
            startActivityForResult(intent, REQUEST_CODE_CITY_INFO)
        }

        setDrawerAction(findViewById(R.id.toStationInfoBtn)) { v ->
            val intent = Intent(this@MainActivity, StationInfoActivity::class.java)
            startActivityForResult(intent, REQUEST_CODE_CITY_INFO)
        }

        // 分段行的点击在填充时逐行挂，见 fillSegmentRows()

        moreStrategyBtn.setOnClickListener { v ->
            if (strategyGridLayout.visibility == View.GONE) {
                strategyGridLayout.visibility = View.VISIBLE
                moreStrategyBtn.text = "收起选项"
            } else {
                strategyGridLayout.visibility = View.GONE
                moreStrategyBtn.text = "更多选项"
            }
        }
    }

    /**
     * 显示区间详情对话框。
     *
     * @param segment 区间 参数
     */
    @SuppressLint("SetTextI18n")
    private fun showSegmentDetailDialog(segment: RouteSegment) {
        val cache = DataCache.getInstance()
        val dirStations = cache.dirStations
        val dirKey = segment.dirKey ?: run {
            Toast.makeText(this, "无法获取该分段站点数据", Toast.LENGTH_SHORT).show()
            return
        }
        if (dirStations == null || !dirStations.containsKey(dirKey)) {
            Toast.makeText(this, "无法获取该分段站点数据", Toast.LENGTH_SHORT).show()
            return
        }
        val stations = dirStations[dirKey]
        if (stations == null || stations.isEmpty()) {
            Toast.makeText(this, "站点数据为空", Toast.LENGTH_SHORT).show()
            return
        }
        val startIdx = segment.startStation?.let { stations.indexOf(it) } ?: -1
        val endIdx = segment.endStation?.let { stations.indexOf(it) } ?: -1
        if (startIdx == -1 || endIdx == -1) {
            Toast.makeText(this, "无法定位起终点站点", Toast.LENGTH_SHORT).show()
            return
        }
        val subStations: MutableList<String>
        if (startIdx <= endIdx) {
            subStations = stations.subList(startIdx, endIdx + 1)
        } else {
            subStations = stations.subList(endIdx, startIdx + 1)
            Collections.reverse(subStations)
        }
        val displayItems = ArrayList<String>()
        for (i in subStations.indices) {
            displayItems.add((i + 1).toString() + ". " + subStations[i])
        }

        val metroData: MetroData? = cache.metroData
        var lineColor = resources.getColor(R.color.qq_muted)
        if (metroData != null && metroData.lines != null) {
            val line: Line? = segment.lineId?.let { metroData.lines?.get(it) }
            if (line != null && line.color != null) {
                val rawColor = line.color
                val colorStr = if (rawColor!!.startsWith("#")) rawColor else "#$rawColor"
                try {
                    lineColor = Color.parseColor(colorStr)
                } catch (ignored: Exception) {}
            }
        }

        val titleText = (segment.lineName ?: "") + " - " + (segment.direction ?: "") + "方向"
        val titleSpan = SpannableString(titleText)
        titleSpan.setSpan(
            ForegroundColorSpan(lineColor),
            0,
            titleText.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        val builder = AlertDialog.Builder(this)
        builder.setTitle(titleSpan)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16))

        val listView = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayItems)
        listView.adapter = adapter

        val maxHeight = (resources.displayMetrics.heightPixels * 0.6).toInt()
        val frameLayout = FrameLayout(this)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxHeight
        )
        frameLayout.addView(listView, lp)
        layout.addView(frameLayout)

        builder.setView(layout)
        builder.setPositiveButton("关闭", null)
        builder.show()
    }

    // ---------- 数据构建 ----------

    /**
     * 从当前地图数据重建地铁图（含双时间轴与未开通站过滤）。
     */
    private fun buildMetroGraph() {
        graphJson = DataCache.getInstance().jsonData
        // 地图切换后重新构建图和站点补全器，旧图不会继续参与新的查询。
        val cache = DataCache.getInstance()
        val keyCity = cache.keyCity
        metroGraph = MetroGraph()
        try {
            val metroData = cache.metroData
            metroGraph!!.buildGraphs(metroData!!, keyCity)
        } catch (ex: Exception) {
            Log.e(MainActivity::class.java.toString(), ex.message ?: "")
            return
        }
        allStations = StationUtils.getActiveStationList()
        Collections.sort(allStations!!)
        setupAutoComplete()
        updateFavoriteCards()
        graphFutureMode = FutureMode.isEnabled()
        graphVirtualTransfer = VirtualTransferMode.isEnabled()
    }

    /**
     * 配置站点名自动补全。
     */
    private fun setupAutoComplete() {
        val adapter = FuzzyStationAdapter(this, allStations!!)
        startInput.setAdapter(adapter)
        endInput.setAdapter(adapter)
        startInput.threshold = 1
        endInput.threshold = 1

        val favoriteFilterWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateFavoriteCards()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        startInput.addTextChangedListener(favoriteFilterWatcher)
        endInput.addTextChangedListener(favoriteFilterWatcher)
    }

    // ---------- 查询逻辑 ----------

    /**
     * 路径finder。
     */
    private fun interface PathFinder {
        /**
         * 获取。
         *
         * @param graph 地铁图
         * @param start 起点站
         * @param end 终点站
         * @param weight 查询权重
         * @return PathResult 实例
         */
        fun find(graph: MetroGraph, start: String, end: String, weight: SearchWeight): PathResult?
    }

    /**
     * 在后台线程执行路径规划并把结果切回主线程展示。
     *
     * @param finder finder 参数
     * @param showSuggestion 是否显示建议
     */
    private fun performQueryAsync(finder: PathFinder, showSuggestion: Boolean) {
        performQueryAsync(finder, showSuggestion, null)
    }

    /**
     * 在后台线程执行路径规划并把结果切回主线程展示。
     *
     * @param finder finder 参数
     * @param showSuggestion 是否显示建议
     * @param weightOverride 权重override 参数
     */
    @SuppressLint("DefaultLocale", "SetTextI18n")
    private fun performQueryAsync(
        finder: PathFinder,
        showSuggestion: Boolean,
        weightOverride: SearchWeight?
    ) {
        // 输入校验和模糊匹配在主线程完成，耗时的图搜索及时间计算交给单线程执行器。
        val summarySuggestion: TextView = findViewById(R.id.summarySuggestion)
        summarySuggestion.visibility = View.GONE
        val btnNavigate: Button = findViewById(R.id.btnNavigateAmap)
        btnNavigate.visibility = View.GONE

        if (metroGraph == null) {
            summaryText.setText("请先加载数据")
            hideResultViews()
            return
        }

        var start = startInput.text.toString().trim()
        var end = endInput.text.toString().trim()
        if (TextUtils.isEmpty(start) || TextUtils.isEmpty(end)) {
            summaryText.setText("请输入起点和终点")
            hideResultViews()
            return
        }

        allStations = StationUtils.getActiveStationList()
        val matchedStart = TextMatchUtils.findBestMatch(start, allStations!!)
        val matchedEnd = TextMatchUtils.findBestMatch(end, allStations!!)
        if (matchedStart == null || matchedEnd == null) {
            summaryText.setText("站点不存在，请检查输入")
            hideResultViews()
            return
        }

        if (matchedStart != start) {
            startInput.setText(matchedStart)
            Toast.makeText(this, "自动匹配起点：$matchedStart", Toast.LENGTH_SHORT).show()
            start = matchedStart
        }
        if (matchedEnd != end) {
            endInput.setText(matchedEnd)
            Toast.makeText(this, "自动匹配终点：$matchedEnd", Toast.LENGTH_SHORT).show()
            end = matchedEnd
        }

        if (start == end) {
            summaryText.setText("无需乘坐地铁")
            hideResultViews()
            return
        }

        summaryText.setText("正在计算路线...")
        summaryTable?.visibility = View.GONE
        resultView?.visibility = View.GONE
        btnShowPath.visibility = View.GONE
        routeSegmentContainer?.removeAllViews()
        routeSegmentContainer?.visibility = View.GONE

        if (currentSingleTask != null && !currentSingleTask!!.isDone) {
            currentSingleTask!!.cancel(true)
        }

        val finalStart = start
        val finalEnd = end
        val thisQueryId = singleQueryId.incrementAndGet()

        // 每次查询递增 ID；旧任务即使晚返回，也不会覆盖最近一次结果。
        currentSingleTask = singleQueryExecutor.submit {
            try {
                val graph = metroGraph!!
                val weight = weightOverride ?: SearchWeight.fromContext(this@MainActivity)
                val result = finder.find(graph, finalStart, finalEnd, weight)
                if (result == null || result.transfers == -1) {
                    mainHandler.post {
                        if (thisQueryId == singleQueryId.get()) {
                            summaryText.setText("无法规划路线，请确认线路是否脱网或站点未开通")
                            hideResultViews()
                        }
                    }
                    return@submit
                }

                val path = result.path ?: emptyList()
                val distance = graph.computePathDistance(path)
                val time = TimeCalculator.computeTotalTime(
                    path, graph, weight, System.currentTimeMillis()
                )
                val stationCount = graph.getUniqueStationCount(path) - 1
                val segments = graph.getRouteSegments(path)
                val routeText = graph.formatRouteWithDirection(path).replace("；", "\n")

                val data = QueryResultData(
                    result, distance, time / 60, stationCount, segments, routeText, weight,
                    finalStart, finalEnd, showSuggestion
                )

                // 计算完成后切回主线程，只更新与当前 queryId 相同的结果。
                mainHandler.post {
                    if (thisQueryId == singleQueryId.get()) {
                        applySingleResult(data)
                    }
                }
            } catch (error: RuntimeException) {
                Log.e("MainActivity", "路线计算失败", error)
                mainHandler.post {
                    if (thisQueryId == singleQueryId.get()) {
                        summaryText.setText("路线计算失败，请检查当前地图数据")
                        hideResultViews()
                    }
                }
            }
        }
    }

    /**
     * 隐藏结果视图。
     */
    private fun hideResultViews() {
        summaryTable?.visibility = View.GONE
        resultView?.visibility = View.GONE
        btnShowPath.visibility = View.GONE
        if (routeSegmentContainer != null) {
            routeSegmentContainer?.removeAllViews()
            routeSegmentContainer?.visibility = View.GONE
        }
    }

    /**
     * 应用single结果。
     *
     * @param data 数据
     */
    private fun applySingleResult(data: QueryResultData) {
        lastResult = data
        renderResult(data)
        saveTripHistory(data)
    }

    /**
     * 恢复last结果。
     */
    private fun restoreLastResult() {
        if (lastResult != null) {
            renderResult(lastResult!!)
        }
    }

    /**
     * 把乘车分段逐行铺进 {@code routeSegmentContainer}。
     * <p>
     * 之前用的是 ListView + 手动测量总高度，在 ScrollView 里很容易算矮一行
     * （最后一段的起终点被卡片边缘切掉）。改成 LinearLayout 逐行 addView 后，
     * 高度完全由内容决定，不再依赖测量时机。每一行点击进入分段详情。
     * </p>
     *
     * @param segments 乘车分段列表
     */
    private fun fillSegmentRows(segments: List<RouteSegment>) {
        routeSegmentContainer?.removeAllViews()
        for (i in segments.indices) {
            val row = RouteSegmentAdapter.inflateItem(this, routeSegmentContainer!!)
            RouteSegmentAdapter.bindItem(this, row, segments, i)
            val segment = segments[i]
            row.setOnClickListener { v -> showSegmentDetailDialog(segment) }
            routeSegmentContainer?.addView(row)
        }
    }

    /**
     * 把路径规划结果渲染到列表与地图上。
     *
     * @param data 数据
     */
    private fun renderResult(data: QueryResultData) {
        // 先刷新摘要统计，再铺开车段行，最后保存图节点供地图页复用。
        val result = data.result
        val distance = data.distance
        val time = data.time
        val stationCount = data.stationCount
        val segments = data.segments

        val hour = ((time + 0.5f) / 60).toInt()
        val minute = (time - hour * 60 + 0.5f).toInt()

        val tvTransfers: TextView = findViewById(R.id.tvTransfers)
        val tvDistance: TextView = findViewById(R.id.tvDistance)
        val tvFare: TextView = findViewById(R.id.tvFare)
        val tvTime: TextView = findViewById(R.id.tvTime)

        tvDistance.setText(String.format(Locale.US, "%.1f千米", distance))
        tvFare.setText(String.format(Locale.US, "%d元", Math.round(result.totalMoney)))
        if (hour > 0) tvTime.setText(String.format(Locale.US, "%d时%d分", hour, minute))
        else tvTime.setText(String.format(Locale.US, "%d分", minute))
        tvTransfers.setText(String.format(Locale.US, "%d次换乘", result.transfers))

        summaryText.setText("点击“路线详情”按钮可查看该分段沿途所有站点")
        summaryTable?.visibility = View.VISIBLE
        resultView?.visibility = View.VISIBLE
        btnShowPath.visibility = View.VISIBLE

        if (segments != null && segments.isNotEmpty()) {
            fillSegmentRows(segments)
            routeSegmentContainer?.visibility = View.VISIBLE
        } else {
            routeSegmentContainer?.visibility = View.GONE

            // 起终点正好是虚拟换乘的两头：全程只有出站步行，没有乘车段可列，
            // 这里明确写出来，而不是留一张空卡片。
            val walkSeconds = StationUtils.getVirtualTransferSeconds(data.start, data.end)
            if (walkSeconds >= 0) {
                summaryText.setText(
                    String.format(
                        Locale.US,
                        "出站步行约 %d 分钟即可到达，无需乘车",
                        Math.max(1, Math.round(walkSeconds / 60f))
                    )
                )
                // 没有乘车段，整块乘车路线都别留空壳
                resultView?.visibility = View.GONE
            }
        }

        searchPath = result.path

        // 同步到跨页会话：地图页 / 路线详情页 / 查询页重建都从这里取数据
        RouteSession.get().syncQuery(data.start, data.end, data, result.path ?: emptyList())

        // 全程只有出站步行时，上面已经写了步行约 X 分钟即可到达，
        // 再弹一条比地铁快的建议既重复又自相矛盾，跳过。
        val walkOnly = segments == null || segments.isEmpty()
        if (!walkOnly && data.showSuggestion) addWalkingSuggestion(data.start, data.end, time)
    }

    /**
     * 恢复行程结果。
     *
     * @param trip 行程 参数
     */
    private fun restoreTripResult(trip: TripHistory) {
        val result = PathResult(trip.transfers, 0.0, ArrayList(trip.pathNodes))
        result.totalMoney = trip.fare
        result.specialMoney = trip.specialMoney
        val data = QueryResultData(
            result,
            trip.distanceKm,
            trip.timeMinutes,
            trip.stationCount,
            ArrayList(trip.segments),
            "",
            createWeightForMode(trip.mode),
            trip.startStation,
            trip.endStation,
            trip.walkSuggestion
        )
        lastResult = data
        renderResult(data)
    }

    /**
     * 保存行程历史。
     *
     * @param data 数据
     */
    private fun saveTripHistory(data: QueryResultData) {
        if (tripHistoryManager == null) return
        try {
            // 行程同时保存人类可读站名和图节点，详情页可直接恢复原始方向信息。
            val record = TripHistory(data.start, data.end, System.currentTimeMillis())
            record.city = DataCache.getInstance().keyCity
            record.distanceKm = data.distance
            record.transfers = data.result.transfers
            record.fare = data.result.totalMoney
            record.timeMinutes = data.time
            record.mode = lastQueryMode

            val stationNames = ArrayList<String>()
            if (data.result.path != null) {
                for (node in data.result.path!!) {
                    val parts = GraphKeyUtils.parseNode(node)
                    if (parts.size >= 2) stationNames.add(parts[1])
                }
            }
            record.stations = stationNames
            record.pathNodes = ArrayList(data.result.path ?: emptyList())
            record.segments = ArrayList(data.segments ?: emptyList())
            record.specialMoney = data.result.specialMoney
            record.stationCount = data.stationCount
            record.walkSuggestion = data.showSuggestion

            tripHistoryManager!!.addRecord(record)
        } catch (e: Exception) {
            Log.e("MainActivity", "保存行程记录失败", e)
        }
    }

    /**
     * 执行single查询。
     *
     * @param weight 查询权重
     */
    @SuppressLint("SetTextI18n")
    private fun performSingleQuery(weight: SearchWeight?) {
        val finalWeight = weight ?: getEffectiveWeight()
        performQueryAsync({ graph, s, e, w -> graph.findTransferPath(s, e, w) }, true, finalWeight)
    }

    /**
     * 创建权重为模式。
     *
     * @param mode 模式
     * @return SearchWeight 实例
     */
    private fun createWeightForMode(mode: String?): SearchWeight {
        if ("最短时间" == mode) {
            return SearchWeight(0.0, 0.0, Double.POSITIVE_INFINITY, 1.0, 0.0)
        }
        if ("最少换乘" == mode) {
            return SearchWeight(0.1, 1.0, Double.POSITIVE_INFINITY, 0.0, 0.0)
        }
        if ("最不拥挤" == mode) {
            return SearchWeight(0.0, 0.1, Double.POSITIVE_INFINITY, 0.0, 0.0, 1.0)
        }
        if ("最短距离" == mode) {
            return SearchWeight.getShortestWeight()
        }
        if ("最长路线" == mode || "氪金路线" == mode) {
            return SearchWeight(0.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        }
        return SearchWeight.fromContext(this)
    }

    /**
     * 显示custom权重对话框。
     */
    @SuppressLint("SetTextI18n")
    private fun showCustomWeightDialog() {
        // 滑块只修改内存中的当前权重；用户确认或停止拖动时才持久化并重新查询。
        val baseWeight = getEffectiveWeight()
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dpToPx(20), dpToPx(16), dpToPx(20), dpToPx(8))

        val values = doubleArrayOf(
            baseWeight.distanceWeight, baseWeight.transferWeight, baseWeight.moneyWeight,
            baseWeight.timeWeight, baseWeight.stationWeight, baseWeight.crowdWeight
        )
        val labels = arrayOf("距离", "换乘", "票价", "时间", "站点数", "拥挤度")
        val bars = arrayOfNulls<SeekBar>(labels.size)
        val valueTexts = arrayOfNulls<TextView>(labels.size)

        for (i in labels.indices) {
            val label = TextView(this)
            label.setText(labels[i])
            label.setTextColor(resources.getColor(R.color.qq_text))
            layout.addView(label)

            val bar = SeekBar(this)
            bar.max = 100
            bar.progress = Math.round(values[i] * 100).toInt()
            bars[i] = bar
            layout.addView(bar)

            val value = TextView(this)
            value.setText(String.format(Locale.US, "%.2f", values[i]))
            value.setTextColor(resources.getColor(R.color.qq_muted))
            valueTexts[i] = value
            layout.addView(value)
        }

        val current = arrayOf(baseWeight)
        for (i in bars.indices) {
            val index = i
            bars[i]?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = progress / 100.0
                    valueTexts[index]?.setText(String.format(Locale.US, "%.2f", v))
                    values[index] = v
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    current[0] = SearchWeight(
                        values[0], values[1], values[2], values[3], values[4], values[5]
                    )
                    lastQueryMode = "自定义"
                    current[0].saveToContext(this@MainActivity)
                    if (!TextUtils.isEmpty(startInput.text.toString().trim())
                        && !TextUtils.isEmpty(endInput.text.toString().trim())
                    ) {
                        performSingleQuery(current[0])
                    }
                }
            })
        }

        AlertDialog.Builder(this)
            .setTitle("调整路线偏好")
            .setView(layout)
            .setPositiveButton("查询") { dialog, which ->
                current[0] = SearchWeight(
                    values[0], values[1], values[2], values[3], values[4], values[5]
                )
                lastQueryMode = "自定义"
                current[0].saveToContext(this)
                performSingleQuery(current[0])
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 获取effective权重。
     *
     * @return SearchWeight 实例
     */
    private fun getEffectiveWeight(): SearchWeight {
        return if (lastResult != null) lastResult!!.weight else SearchWeight.fromContext(this)
    }

    /**
     * 执行随机查询。
     */
    @SuppressLint("SetTextI18n")
    private fun performRandomQuery() {
        performQueryAsync({ graph, s, e, w -> graph.findRandomPath(s, e, w, 20) }, false)
    }

    /**
     * 执行longest查询。
     */
    @SuppressLint("SetTextI18n")
    private fun performLongestQuery() {
        performQueryAsync({ graph, s, e, w -> graph.findLongestPath(s, e, w, 20) }, false)
    }

    /**
     * 添加walkingsuggestion。
     *
     * @param start 起点站
     * @param end 终点站
     * @param time 时间 参数
     */
    @SuppressLint("SetTextI18n")
    private fun addWalkingSuggestion(start: String?, end: String?, time: Double) {
        // 用局部平面距离估算两站步行时间，仅在明显快于地铁且距离较短时提示。
        val cache = DataCache.getInstance()
        val coords = cache.stationCoords
        if (coords == null || start == null || end == null
            || !coords.containsKey(start) || !coords.containsKey(end)
        ) return

        val summarySuggestion: TextView = findViewById(R.id.summarySuggestion)
        val btnNavigate: Button = findViewById(R.id.btnNavigateAmap)
        val startCoord = coords[start]
        val endCoord = coords[end]

        val latDiff = (startCoord!![1] - endCoord!![1]) * 111320
        val lonDiff = (startCoord[0] - endCoord[0]) * 111320 * Math.cos(
            Math.toRadians((startCoord[1] + endCoord[1]) / 2)
        )
        val walkDistance = Math.abs(latDiff) + Math.abs(lonDiff)
        val walkTimeMin = walkDistance * 1.2 / 1.35 / 60.0
        val metroTimeMin = time

        if (walkTimeMin < metroTimeMin) {
            val suggestion = String.format(
                Locale.CHINA,
                "温馨建议：步行约%.0f分钟(约%.0f米)，比地铁快约%.0f分钟",
                walkTimeMin, walkDistance, metroTimeMin - walkTimeMin
            )
            summarySuggestion.visibility = View.VISIBLE
            summarySuggestion.text = suggestion
            btnNavigate.visibility = View.VISIBLE
            btnNavigate.setOnClickListener { v -> navigateToAmap(start, end) }
        } else {
            summarySuggestion.visibility = View.GONE
            btnNavigate.visibility = View.GONE
        }
    }

    /**
     * navigate转为amap。
     *
     * @param start 起点站
     * @param end 终点站
     */
    @SuppressLint("QueryPermissionsNeeded")
    private fun navigateToAmap(start: String?, end: String?) {
        val cache = DataCache.getInstance()
        val coords = cache.stationCoords
        if (coords == null || start == null || end == null
            || !coords.containsKey(start) || !coords.containsKey(end)
        ) {
            Toast.makeText(this, "无法获取坐标", Toast.LENGTH_SHORT).show()
            return
        }

        val startCoord = coords[start]!!
        val endCoord = coords[end]!!
        val startGcj = CoordinateUtils.toGcj02IfInChina(startCoord[0], startCoord[1])
        val endGcj = CoordinateUtils.toGcj02IfInChina(endCoord[0], endCoord[1])

        val startLon = startGcj[0]
        val startLat = startGcj[1]
        val endLon = endGcj[0]
        val endLat = endGcj[1]

        val uri = "androidamap://route?sourceApplication=" + packageName +
                "&sname=" + Uri.encode(start) + "(地铁站)" +
                "&slat=" + startLat +
                "&slon=" + startLon +
                "&dname=" + Uri.encode(end) + "(地铁站)" +
                "&dlat=" + endLat +
                "&dlon=" + endLon +
                "&dev=0" +
                "&m=0" +
                "&t=4"

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        intent.setPackage("com.autonavi.minimap")
        try {
            startActivity(intent)
            Log.d("Amap", "唤起高德步行导航: $uri")
        } catch (e: Exception) {
            Log.e("Amap", "唤起高德失败", e)
            val webUri = "https://uri.amap.com/navigation?from=" + startLon + "," + startLat + "," + Uri.encode(start) +
                    "&to=" + endLon + "," + endLat + "," + Uri.encode(end) +
                    "&mode=walk"
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webUri))
            if (webIntent.resolveActivity(packageManager) != null) {
                startActivity(webIntent)
            } else {
                Toast.makeText(this, "请安装高德地图或使用浏览器", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- 清空路径 ----------

    /**
     * 清除地图上的高亮路径。
     */
    private fun clearPath() {
        startInput.setText("")
        endInput.setText("")
        routeSegmentContainer?.removeAllViews()
        routeSegmentContainer?.visibility = View.GONE
        if (summaryTable != null) {
            summaryTable?.visibility = View.GONE
            resultView?.visibility = View.GONE
            btnShowPath.visibility = View.GONE
        }
        summaryText.setText("请输入起点和终点进行查询")
        summaryText.visibility = View.VISIBLE
        startInput.clearFocus()
        endInput.clearFocus()

        val summarySuggestion: TextView = findViewById(R.id.summarySuggestion)
        val btnNavigate: Button = findViewById(R.id.btnNavigateAmap)
        summarySuggestion.visibility = View.GONE
        btnNavigate.visibility = View.GONE

        GraphicsViewUtils.hideKeyboard(this, currentFocus)
    }

    // ---------- 收藏路线 ----------

    /**
     * 保存当前路线。
     */
    @SuppressLint("SetTextI18n")
    private fun saveCurrentRoute() {
        val start = startInput.text.toString().trim()
        val end = endInput.text.toString().trim()
        if (TextUtils.isEmpty(start) || TextUtils.isEmpty(end)) {
            Toast.makeText(this, "请先输入起点和终点", Toast.LENGTH_SHORT).show()
            return
        }

        val builder = AlertDialog.Builder(this)
        builder.setTitle("保存常用路线")

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(8))

        val hint = TextView(this)
        hint.setText("保存路线：$start → $end")
        hint.setTextSize(14f)
        hint.setTextColor(resources.getColor(R.color.qq_muted))
        hint.setPadding(0, 0, 0, dpToPx(12))
        layout.addView(hint)

        val labelRow = createLabeledInput("标签", "")
        layout.addView(labelRow)

        builder.setView(layout)
        builder.setPositiveButton("保存") { dialog, which ->
            val etLabel = labelRow.getChildAt(1) as EditText
            var label = etLabel.text.toString().trim()
            if (label.isEmpty()) label = start + "→" + end

            val city = DataCache.getInstance().keyCity
            val all = favoriteManager!!.loadRoutes()
            for (r in all) {
                if (r.keyCity == city && r.label.equals(label, ignoreCase = true)) {
                    Toast.makeText(
                        this@MainActivity,
                        "标签 \"" + label + "\" 已存在，请更换名称",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setPositiveButton
                }
            }

            val route = FavoriteRoute(city, start, end, label)
            favoriteManager!!.addRoute(route)
            updateFavoriteCards()
            Toast.makeText(this@MainActivity, "已保存", Toast.LENGTH_SHORT).show()
            GraphicsViewUtils.hideKeyboard(this@MainActivity, currentFocus)
            startInput.clearFocus()
            endInput.clearFocus()
        }
        builder.setNegativeButton("取消", null)
        builder.show()
    }

    // ---------- 附近站点（快速输入） ----------

    /**
     * 加载 5km 范围内的最近地铁站，以标签形式显示在起终点输入框下方。
     * <p>
     * 该方法加入了并发控制（{@link #isFetchingLocation}），
     * 防止在上一次定位未完成时重复发起请求。
     */
    private fun loadNearbyStations() {
        // 定位回调可能多次触发，isFetchingLocation 防止并发请求重复刷新卡片。
        // 如果已有定位请求正在进行，则跳过本次，避免并发冲突
        if (isFetchingLocation) {
            return
        }

        if (!LocationHelper.hasLocationPermission(this)) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQUEST_LOCATION_PERMISSION
            )
            return
        }

        if (!DataCache.getInstance().isCacheValid) {
            nearbyStationView?.visibility = View.GONE
            return
        }

        // 标记开始请求
        isFetchingLocation = true

        LocationHelper.getCurrentLocation(
            this,
            LocationHelper.LOCATION_TIMEOUT_MS,
            object : LocationHelper.OnLocationResult {
                /**
                 * 定位成功回调：经纬度为 WGS-84 坐标。
                 *
                 * @param longitude 经度（WGS-84）
                 * @param latitude 纬度（WGS-84）
                 */
                override fun onLocation(longitude: Double, latitude: Double) {
                    runOnUiThread {
                        showNearbyStations(longitude, latitude)
                        isFetchingLocation = false   // 请求结束
                    }
                }

                /**
                 * 错误回调：记录原因并向用户提示。
                 *
                 * @param reason 原因
                 */
                override fun onError(reason: String?) {
                    runOnUiThread {
                        nearbyStationView?.visibility = View.GONE
                        Toast.makeText(this@MainActivity, reason, Toast.LENGTH_SHORT).show()
                        isFetchingLocation = false   // 请求结束
                    }
                }
            }
        )
    }

    /**
     * 在主线程渲染附近站点标签列表。
     *
     * @param longitude 当前经度（WGS-84）
     * @param latitude  当前纬度（WGS-84）
     */
    @SuppressLint("SetTextI18n")
    private fun showNearbyStations(longitude: Double, latitude: Double) {
        val nearby = LocationHelper.findNearbyStations(
            longitude, latitude,
            LocationHelper.DEFAULT_RADIUS_METERS, 2
        )
        nearbyStationContainer.removeAllViews()

        if (nearby.isEmpty()) {
            nearbyStationView?.visibility = View.GONE
            return
        }

        for (station in nearby) {
            val card = layoutInflater.inflate(
                R.layout.item_near_favorite_route, favoriteContainer, false
            )
            // 附近站点的气泡用浅灰底；收藏路线另有 item_favorite_chip（浅主题色 + 星标），两者不共用。
            card.setBackgroundResource(R.drawable.bg_card_gray)
            val tvInfo: TextView = card.findViewById(R.id.tvFavoriteInfo)
            tvInfo.setText((station.name ?: "") + " (" + station.distanceText + ")")

            card.setOnClickListener { v ->
                startInput.setText(station.name)
                startInput.setSelection(station.name.orEmpty().length)
                Toast.makeText(this, "已填入起点：" + station.name, Toast.LENGTH_SHORT).show()
            }
            tvInfo.setOnClickListener { v ->
                startInput.setText(station.name)
                startInput.setSelection(station.name.orEmpty().length)
                Toast.makeText(this, "已填入起点：" + station.name, Toast.LENGTH_SHORT).show()
            }

            card.setOnLongClickListener { v ->
                endInput.setText(station.name)
                endInput.setSelection(station.name.orEmpty().length)
                Toast.makeText(this, "已填入终点：" + station.name, Toast.LENGTH_SHORT).show()
                true
            }
            tvInfo.setOnLongClickListener { v ->
                endInput.setText(station.name)
                endInput.setSelection(station.name.orEmpty().length)
                Toast.makeText(this, "已填入终点：" + station.name, Toast.LENGTH_SHORT).show()
                true
            }

            nearbyStationContainer.addView(card)
        }
        nearbyStationView?.visibility = View.VISIBLE
    }

    /**
     * 定位权限请求结果回调 — 授权成功后自动加载附近站点。
     * 若权限被拒绝，则停止定时刷新或仅提示一次（这里选择隐藏视图）。
     */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        @NonNull permissions: Array<String>,
        @NonNull grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0]
                == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                loadNearbyStations()
            } else {
                Toast.makeText(this, "未授予定位权限，无法显示附近站点", Toast.LENGTH_SHORT).show()
                nearbyStationView?.visibility = View.GONE
                // 如果权限被拒绝，可以选择停止定时刷新以节省资源，但这里保持定时继续，
                // 但每次调用 loadNearbyStations 时会检测权限并再次请求，可能导致频繁弹窗，
                // 因此建议在权限被拒绝时取消定时任务。
                if (mHandler != null && mRefreshNearbyRunnable != null) {
                    mRefreshNearbyRunnable?.let { mHandler.removeCallbacks(it) }
                }
            }
        }
    }

    // ---------- 收藏卡片更新 ----------

    /**
     * 更新favoritecards。
     */
    private fun updateFavoriteCards() {
        favoriteContainer.removeAllViews()
        val favoriteView: View = findViewById(R.id.favoriteView)
        val currentCity = DataCache.getInstance().keyCity
        if (TextUtils.isEmpty(currentCity)) {
            favoriteView.visibility = View.GONE
            return
        }

        val startQuery = startInput.text.toString().trim().lowercase(Locale.getDefault())
        val endQuery = endInput.text.toString().trim().lowercase(Locale.getDefault())

        val routes = favoriteManager!!.loadRoutes()
        var totalMatches = 0
        var shown = 0

        for (route in routes) {
            if (route.keyCity != currentCity) continue
            if (!TextUtils.isEmpty(startQuery)
                && route.start?.lowercase(Locale.getDefault())?.contains(startQuery) != true
            ) continue
            if (!TextUtils.isEmpty(endQuery)
                && route.end?.lowercase(Locale.getDefault())?.contains(endQuery) != true
            ) continue

            totalMatches++
            if (shown >= 3) continue
            shown++

            // 收藏用浅主题色星标胶囊，和下面附近站点的灰块区分开：
            // 这两个区块语义不同（自己存的常用路线 vs 定位给的候选项），长得一样容易点错。
            val card = layoutInflater.inflate(R.layout.item_favorite_chip, favoriteContainer, false)
            val tvInfo: TextView = card.findViewById(R.id.tvFavoriteInfo)
            val display = if (TextUtils.isEmpty(route.label)) {
                (route.start ?: "") + " → " + (route.end ?: "")
            } else {
                (route.label ?: "") + "（" + (route.start ?: "") + " → " + (route.end ?: "") + "）"
            }
            tvInfo.setText(display)

            card.setOnClickListener { v ->
                startInput.setText(route.start)
                endInput.setText(route.end)
                performSingleQuery(getEffectiveWeight())
            }
            tvInfo.setOnClickListener { v ->
                startInput.setText(route.start)
                endInput.setText(route.end)
                performSingleQuery(getEffectiveWeight())
            }

            val longClick = View.OnLongClickListener { v ->
                val options = arrayOf("修改路线", "删除路线")
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("操作")
                    .setItems(options) { dialog, which ->
                        if (which == 0) showEditRouteDialog(route)
                        else {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("删除常用路线")
                                .setMessage("确定删除 \"" + display + "\" 吗？")
                                .setPositiveButton("删除") { d, w ->
                                    val all = favoriteManager!!.loadRoutes()
                                    all.removeIf { r ->
                                        r.start == route.start && r.end == route.end && r.keyCity == route.keyCity
                                    }
                                    favoriteManager!!.saveRoutes(all)
                                    updateFavoriteCards()
                                    Toast.makeText(this@MainActivity, "已删除", Toast.LENGTH_SHORT).show()
                                }
                                .setNegativeButton("取消", null)
                                .show()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
                true
            }
            card.setOnLongClickListener(longClick)
            tvInfo.setOnLongClickListener(longClick)

            favoriteContainer.addView(card)
        }

        favoriteView.visibility = if (totalMatches > 0) View.VISIBLE else View.GONE
    }

    /**
     * 显示编辑路线对话框。
     *
     * @param route 路线 参数
     */
    @SuppressLint("SetTextI18n")
    private fun showEditRouteDialog(route: FavoriteRoute) {
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16))

        val hint = TextView(this)
        hint.setText("修改路线：" + (route.start ?: "") + " → " + (route.end ?: ""))
        hint.setTextSize(14f)
        hint.setTextColor(resources.getColor(R.color.qq_muted))
        hint.setPadding(0, 0, 0, dpToPx(12))
        layout.addView(hint)

        if (!TextUtils.isEmpty(route.label)) {
            val labelHint = TextView(this)
            labelHint.setText("当前标签：" + route.label)
            labelHint.setTextSize(12f)
            labelHint.setTextColor(resources.getColor(R.color.qq_muted))
            labelHint.setPadding(0, 0, 0, dpToPx(8))
            layout.addView(labelHint)
        }

        val startLayout = createLabeledInput("起点", route.start)
        layout.addView(startLayout)

        val endLayout = createLabeledInput("终点", route.end)
        layout.addView(endLayout)

        val labelLayout = createLabeledInput("标签", route.label)
        layout.addView(labelLayout)

        val builder = AlertDialog.Builder(this)
        builder.setTitle("修改常用路线")
        builder.setView(layout)
        builder.setPositiveButton("保存") { dialog, which ->
            val etStart = startLayout.getChildAt(1) as EditText
            val etEnd = endLayout.getChildAt(1) as EditText
            val etLabel = labelLayout.getChildAt(1) as EditText
            val newStart = etStart.text.toString().trim()
            val newEnd = etEnd.text.toString().trim()
            var newLabel = etLabel.text.toString().trim()

            if (newStart.isEmpty() || newEnd.isEmpty()) {
                Toast.makeText(this@MainActivity, "起点和终点不能为空", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }
            if (newLabel.isEmpty()) {
                newLabel = newStart + "→" + newEnd
            }

            val all = favoriteManager!!.loadRoutes()
            for (r in all) {
                if (r.start != route.start || r.end != route.end || r.keyCity != route.keyCity) {
                    if (r.keyCity == route.keyCity && r.label.equals(newLabel, ignoreCase = true)) {
                        Toast.makeText(
                            this@MainActivity,
                            "标签 \"" + newLabel + "\" 已存在，请更换",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setPositiveButton
                    }
                }
            }

            val updated = FavoriteRoute(route.keyCity, newStart, newEnd, newLabel)
            all.removeIf { r ->
                r.start == route.start && r.end == route.end && r.keyCity == route.keyCity
            }
            all.add(updated)
            favoriteManager!!.saveRoutes(all)
            updateFavoriteCards()
            Toast.makeText(this@MainActivity, "已更新", Toast.LENGTH_SHORT).show()
        }
        builder.setNegativeButton("取消", null)
        builder.show()
    }

    /**
     * 创建labeled输入。
     *
     * @param labelText 标签文本 参数
     * @param defaultValue 默认value 参数
     * @return LinearLayout 实例
     */
    @SuppressLint("SetTextI18n")
    private fun createLabeledInput(labelText: String, defaultValue: String?): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dpToPx(4), 0, dpToPx(4))
        row.gravity = Gravity.CENTER_VERTICAL

        val label = TextView(this)
        label.setText("$labelText：")
        label.setTextSize(14f)
        label.setTextColor(resources.getColor(R.color.qq_text))
        label.width = dpToPx(60)
        label.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        label.setPadding(0, 0, dpToPx(8), 0)
        row.addView(label)

        val editText = EditText(this)
        editText.setText(defaultValue ?: "")
        editText.setHint("请输入$labelText")
        editText.isSingleLine = true
        editText.layoutParams = LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1.0f
        )
        row.addView(editText)

        return row
    }

    /**
     * 把 dp 密度无关尺寸换算为屏幕像素。
     *
     * @param dp dp 值
     * @return 计算得到的整数值
     */
    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density + 0.5f).toInt()
    }

    // ---------- 地图文件选择 ----------

    /** 关于作者：已改成独立页面 AboutActivity，外链逻辑也一并搬过去。 */
    private fun showAboutAuthorDialog() {
        hideKeyboard()
        startActivity(Intent(this, AboutActivity::class.java))
    }

    // ---------- 工具方法 ----------

    /**
     * 统一启用或禁用交互控件，避免数据未就绪时误操作。
     *
     * @param enabled 是否启用
     */
    private fun enableUI(enabled: Boolean) {
        startInput.isEnabled = enabled
        endInput.isEnabled = enabled
        swapBtn.isEnabled = enabled
        timeMinButton.isEnabled = enabled
        transferMinButton.isEnabled = enabled
        crowdMinButton.isEnabled = enabled
        showMapBtn.isEnabled = enabled
        shortestDistanceButton.isEnabled = enabled
        cheapRouteButton.isEnabled = enabled
        customWeightButton.isEnabled = enabled
        randomBtn.isEnabled = enabled
    }

    /**
     * 清空查询结果与相关 UI。
     */
    private fun clearResults() {
        startInput.setText("")
        endInput.setText("")
        summaryText.setText("数据已加载，请选择站点查询。")
        if (routeSegmentContainer != null) {
            routeSegmentContainer?.removeAllViews()
            routeSegmentContainer?.visibility = View.GONE
        }
    }

    /**
     * 隐藏软键盘。
     */
    private fun hideKeyboard() {
        GraphicsViewUtils.hideKeyboard(this, currentFocus)
        startInput.clearFocus()
        endInput.clearFocus()
    }

    /**
     * 显示站点along区间。
     */
    private fun showStationsAlongSegment() {
        val intent = Intent(this, RouteDetailActivity::class.java)
        val start = startInput.text.toString().trim()
        val end = endInput.text.toString().trim()
        if (!TextUtils.isEmpty(start)) intent.putExtra("start_station", start)
        if (!TextUtils.isEmpty(end)) intent.putExtra("end_station", end)
        intent.putStringArrayListExtra(
            RouteDetailActivity.EXTRA_PATH,
            ArrayList(searchPath ?: emptyList())
        )
        startActivity(intent)
    }

    // ---------- 内部数据类 ----------

    /**
     * 查询结果数据。
     */
    class QueryResultData(
        @JvmField val result: PathResult,
        @JvmField val distance: Double,
        @JvmField val time: Double,
        @JvmField val stationCount: Int,
        @JvmField val segments: List<RouteSegment>?,
        @JvmField val routeText: String?,
        @JvmField val weight: SearchWeight,
        @JvmField val start: String?,
        @JvmField val end: String?,
        @JvmField val showSuggestion: Boolean
    )
}
