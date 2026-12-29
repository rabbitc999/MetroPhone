package com.rabbitc.subway.view

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.listener.OnStationLongClickListener
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.GraphKeyUtils
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections

/**
 * 基于 WebView 的地铁线路图视图，加载 HTML/JS 地图并实现交互。
 * <p>
 * 对外接口与旧版 SubwayMapView 保持一致，以便 MapActivity 无缝切换。
 * </p>
 */
class SubwayMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : WebView(context, attrs, defStyleAttr) {

    // ==================== 成员变量 ====================
    private var stationLongClickListener: OnStationLongClickListener? = null
    private var blankLongClickListener: OnBlankLongClickListener? = null

    private var cachedJsonData: String? = null
    private var isPageLoaded = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var metroGraph: MetroGraph? = null

    // 用于延迟绘制路径（页面未加载时暂存起终点）
    private var pendingStartStation: String? = null
    private var pendingEndStation: String? = null

    private var pendingStationNames: List<String>? = null

    init {
        initView()
    }

    // ==================== 初始化 ====================
    /**
     * 初始化组件。
     */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun initView() {
        // WebView 基本设置
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // 调试包放开 chrome://inspect：地图的坐标空间、zoomTransform 这些只有
        // 在页面里读才准，靠截图反推等于猜。正式包不放开。
        // 用 debuggable 标志判断，省掉为了一个开关去开 buildConfig 生成
        if ((context.applicationInfo.flags
                and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        ) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        // 导入的地图包解在 filesDir 下，底图瓦片走 file:// 直读，必须放开文件访问。
        // 页面本身只加载 app 自己的 assets，不加载任何外部站点。
        settings.allowFileAccess = true
        settings.allowFileAccessFromFileURLs = true
        settings.allowUniversalAccessFromFileURLs = true

        // 关掉 WebView 自带的缩放。页内投影完全按 window.innerWidth/Height 计算，
        // 一旦原生缩放改掉页面 scale，整张图就会按新宽度重画一遍——表现出来就是
        // 控件大小变了。平移/缩放本来就由页内的 d3-zoom 负责，原生这一层只会打架。
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false

        // 页面不能滚动：内容只由 d3-zoom 平移，文档层一旦可滚，长按拖动就能把内容滚走。
        setVerticalScrollBarEnabled(false)
        setHorizontalScrollBarEnabled(false)
        overScrollMode = OVER_SCROLL_NEVER

        // 吃掉原生长按。默认长按会进入文字选择、元素拖拽（把按钮、底图瓦片拖到浏览器）和
        // 放大镜这套原生行为；站点长按的语义由页内 JS 的 500ms 计时器自己实现，
        // 走 AndroidBridge.onStationLongClick 回调，完全不依赖这一层，关掉没有副作用。
        setLongClickable(false)
        setHapticFeedbackEnabled(false)
        setOnLongClickListener { true }

        // 添加 Android ↔ JS 桥接；JS 只能通过 AndroidBridge 暴露的白名单方法回调。
        addJavascriptInterface(AndroidBridge(), "Android")

        // 设置 WebViewClient
        webViewClient = object : WebViewClient() {
            /**
             * WebView 页面加载完成回调。
             *
             * @param view 视图
             * @param url 链接 参数
             */
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                isPageLoaded = true
                // 夜间模式已取消，地图固定用浅色主题
                evaluateJavascript("document.documentElement.dataset.theme = 'light'", null)
                // 页面完成后再注入缓存，避免 evaluateJavascript 早于脚本定义。
                // 若有缓存数据，注入
                val json = cachedJsonData
                if (json != null) {
                    injectData(json)
                }
            }
        }

        // 设置 WebChromeClient 以查看 console 日志
        webChromeClient = object : WebChromeClient() {
            /**
             * 响应console消息。
             *
             * @param consoleMessage console消息 参数
             * @return 是否满足条件
             */
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                Log.d("SubwayMapView", "JS Console: " + consoleMessage?.message())
                return true
            }
        }

        // 加载地图 HTML
        loadUrl(MAP_HTML_PATH)
    }

    // ==================== 数据注入 ====================
    /**
     * 将 JSON 数据注入到 JS 环境。
     *
     * @param json 完整的线路数据 JSON 字符串
     */
    private fun injectData(json: String?) {
        if (json == null || json.isEmpty()) return

        try {
            // 压缩 JSON（去除换行，转义引号），确保拼接 javascript: URL 时语法完整。
            val obj = JSONObject(json)
            val compact = obj.toString()
            val escaped = compact.replace("\\", "\\\\").replace("\"", "\\\"")

            // 检查 JS 函数是否存在，若不存在则延迟重试
            evaluateJavascript(JS_CHECK_FUNCTION) { value ->
                if ("true" != value) {
                    Log.w("SubwayMapView", "loadDataFromAndroid 未定义，延迟重试注入")
                    mainHandler.postDelayed({ injectData(json) }, INJECT_RETRY_DELAY_MS)
                    return@evaluateJavascript
                }
                // 函数确认存在后才执行注入，失败会由上面的重试逻辑兜底。
                // 第二个参数告诉 JS 当前处于未来模式还是现在模式，决定渲染未来/现在的图像。
                val mode = if (FutureMode.isEnabled()) "future" else "now"
                val js = String.format(JS_INJECT_DATA, escaped, mode)
                evaluateJavascript(js, null)
            }
        } catch (e: JSONException) {
            Log.e("SubwayMapView", "JSON 压缩失败", e)
        }
    }

    /**
     * 将 DataCache 中的 JSON 注入 WebView；页面未就绪时延迟到加载完成后注入。
     * 实际上只需要 DataCache 中的完整 JSON，忽略传入的 Map 参数。
     */
    fun setData() {
        val cache = DataCache.getInstance()
        val json: String? = cache.jsonData
        this.cachedJsonData = json
        if (isPageLoaded && json != null) {
            injectData(json)
        }
    }

    // ==================== 对外交互方法 ====================

    /**
     * 高亮指定线路。
     *
     * @param lineIds 线路ID集合
     */
    fun highlightLines(lineIds: Set<String>?) {
        if (!isPageLoaded) return
        val ids: Set<String?> = lineIds ?: Collections.emptySet()

        val sb = StringBuilder("[")
        var count = 0
        for (id in ids) {
            if (id == null || id.isEmpty()) continue
            if (DataCache.getInstance().allFutureMap?.get(id) == true) continue
            if (count > 0) sb.append(",")
            sb.append("'").append(id).append("'")
            count++
        }
        sb.append("]")

        val js = String.format(JS_HIGHLIGHT_LINES, sb)
        Log.d("SubwayMapView", "调用 JS: " + js)
        evaluateJavascript(js, null)
    }

    /**
     * 直接绘制给定的站点名称列表（不进行路径搜索）
     * @param stationNames 按顺序的站点名称列表
     */
    fun drawPathWithStations(stationNames: List<String>?) {
        if (!isPageLoaded) {
            // WebView 尚未完成初始化时只记录请求，页面加载回调会负责重放。
            // 页面未加载，暂存
            this.pendingStationNames = stationNames
            return
        }
        if (stationNames == null || stationNames.size < 2) {
            showError("路径站点不足")
            return
        }
        // 构建 JSON 数组交给 JS，保持 Android 侧不参与地图坐标计算。
        val sb = StringBuilder("[")
        for (i in stationNames.indices) {
            if (i > 0) sb.append(",")
            sb.append("\"").append(stationNames[i]).append("\"")
        }
        sb.append("]")
        val js = String.format(JS_DRAW_PATH, sb)
        evaluateJavascript(js, null)
    }

    /**
     * 清除已绘制的路径。
     */
    fun clearPath() {
        if (!isPageLoaded) return
        evaluateJavascript(JS_CLEAR_PATH, null)
    }

    /**
     * 设置 MetroGraph 实例，用于路径计算。
     *
     * @param metroGraph MetroGraph 实例
     */
    fun setMetroGraph(metroGraph: MetroGraph?) {
        this.metroGraph = metroGraph
    }

    /** 根据起终点调用 MetroGraph 规划路线，并把站点序列交给 JavaScript 绘制。 */
    fun drawPath(startStation: String?, endStation: String?) {
        if (!isPageLoaded) {
            // 页面未加载，暂存起终点，等待 onMapReady 回调
            this.pendingStartStation = startStation
            this.pendingEndStation = endStation
            return
        }

        val graph = metroGraph
        if (graph == null) {
            Log.e("SubwayMapView", "MetroGraph 未设置，无法规划路径")
            showError("无法规划路径：数据未就绪")
            return
        }

        if (startStation == null || endStation == null) {
            showError("无法规划路径")
            return
        }
        val weight = SearchWeight.fromContext(context)
        val result = graph.findTransferPath(startStation, endStation, weight)
        if (result.transfers == -1) {
            showError("无法规划路径")
            return
        }

        // 提取路径中的站点名（保留顺序）
        val stationNames = ArrayList<String>()
        for (node in result.path.orEmpty()) {
            val parts = GraphKeyUtils.parseNode(node)
            stationNames.add(parts[1])
        }

        // 构建 JSON 数组字符串
        val sb = StringBuilder("[")
        for (i in stationNames.indices) {
            if (i > 0) sb.append(",")
            sb.append("\"").append(stationNames[i]).append("\"")
        }
        sb.append("]")

        val js = String.format(JS_DRAW_PATH, sb)
        evaluateJavascript(js, null)
    }

    /**
     * 缩放至指定站点集合。
     *
     * @param stationNames 站点名称集合
     */
    fun zoomToFitStations(stationNames: Set<String>?) {
        if (!isPageLoaded || stationNames == null || stationNames.isEmpty()) return
        val jsArray = buildJsonArray(stationNames)
        val js = String.format(JS_ZOOM_TO_STATIONS, jsArray)
        evaluateJavascript(js, null)
    }

    // ==================== 监听器设置 ====================
    /**
     * 设置站点长按事件监听器。当用户在 WebView 地图上长按站点时通过 JS 桥接回调。
     *
     * @param listener 站点长按监听器，可为 {@code null}
     * @see OnStationLongClickListener#onStationLongClick(String)
     */
    fun setOnStationLongClickListener(listener: OnStationLongClickListener?) {
        this.stationLongClickListener = listener
    }

    /**
     * 设置空白区域长按事件监听器。当用户在 WebView 地图空白处长按时通过 JS 桥接回调。
     *
     * @param listener 空白区域长按监听器，可为 {@code null}
     * @see OnBlankLongClickListener#onBlankLongClick()
     */
    fun setOnBlankLongClickListener(listener: OnBlankLongClickListener?) {
        this.blankLongClickListener = listener
    }

    /**
     * 让页面按当前尺寸重算一次投影。
     *
     * <p>转屏（全屏地图页是 {@code sensor}）或 WebView 尺寸变化后，页内
     * {@code window.innerWidth/Height} 可能还没来得及更新，主动补一次最稳。</p>
     */
    fun refreshLayout() {
        evaluateJavascript("javascript:window.dispatchEvent(new Event('resize'));", null)
    }

    /**
     * 尺寸真正变化后补发一次 resize。
     *
     * <p>JS 侧的投影完全按窗口宽高算，尺寸变了就必须重画；而 WebView 原生
     * {@code resize} 事件在转屏、窗口 inset 变化时不一定会发出来。这里在尺寸
     * 确定变化后补一次，JS 侧有 250ms 防抖，和原生事件撞上也不会重复绘制。</p>
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) {
            post { refreshLayout() }
        }
    }

    // ==================== 错误显示 ====================
    /**
     * 在地图页面上显示错误提示信息，通过 JS 调用前端展示层实现。
     *
     * @param msg 错误提示文本
     */
    fun showError(msg: String?) {
        val js = String.format(JS_SHOW_ERROR, msg)
        evaluateJavascript(js, null)
    }

    // ==================== 辅助方法 ====================
    /**
     * 构建JSON数组。
     *
     * @param items items 参数
     * @return 结果字符串
     */
    private fun buildJsonArray(items: Set<String>): String {
        val sb = StringBuilder("[")
        var count = 0
        for (item in items) {
            if (count > 0) sb.append(",")
            sb.append("\"").append(item).append("\"")
            count++
        }
        sb.append("]")
        return sb.toString()
    }

    // ==================== 内部接口（与旧版保持一致） ====================
    /**
     * 地图空白区域长按回调接口。
     */
    fun interface OnBlankLongClickListener {
        /**
         * 当用户在地图空白区域执行长按时回调。
         */
        fun onBlankLongClick()
    }

    // ==================== Android ↔ JS 桥接 ====================
    /**
     * Android ↔ JavaScript 桥接类，供 WebView 中的 D3.js 地图页面调用。
     * <p>
     * 所有方法均标注 {@link JavascriptInterface}，在页面加载完成、站点长按、空白长按时从 JS 端回调。
     * </p>
     */
    private inner class AndroidBridge {
        /**
         * JS 页面初始化完成回调，处理暂存的路径绘制请求（起终点路径或直接站点路径）。
         */
        @JavascriptInterface
        fun onMapReady() {
            val start = pendingStartStation
            val end = pendingEndStation
            if (start != null && end != null) {
                mainHandler.postDelayed({
                    drawPath(start, end)
                    pendingStartStation = null
                    pendingEndStation = null
                }, DRAW_PATH_DELAY_MS)
            }
            // 新增：处理暂存的直接路径
            val names = pendingStationNames
            if (names != null && names.isNotEmpty()) {
                mainHandler.postDelayed({
                    drawPathWithStations(names)
                    pendingStationNames = null
                }, DRAW_PATH_DELAY_MS)
            }
        }

        /**
         * JS 回调：用户在地图页面上长按某一站点。
         *
         * @param stationName 被长按的站点名称
         */
        @JavascriptInterface
        fun onStationLongClick(stationName: String) {
            mainHandler.post {
                if (stationLongClickListener != null) {
                    stationLongClickListener?.onStationLongClick(stationName)
                }
            }
        }

        /**
         * JS 回调：用户在地图页面空白区域执行长按操作。
         */
        @JavascriptInterface
        fun onBlankLongClick() {
            mainHandler.post {
                if (blankLongClickListener != null) {
                    blankLongClickListener?.onBlankLongClick()
                }
            }
        }
    }

    private companion object {
        const val MAP_HTML_PATH = "file:///android_asset/html/map.html"
        const val JS_INJECT_DATA = "javascript:loadDataFromAndroid(JSON.parse(\"%s\"), '%s');"
        const val JS_HIGHLIGHT_LINES = "javascript:highlightLinesFromAndroid(%s);"
        const val JS_CLEAR_PATH = "javascript:clearRouteFromAndroid();"
        const val JS_DRAW_PATH = "javascript:drawPathFromAndroid(%s);"
        const val JS_ZOOM_TO_STATIONS = "javascript:zoomToStationsFromAndroid(%s);"
        const val JS_SHOW_ERROR = "javascript:showErrorFromAndroid('%s');"
        const val JS_CHECK_FUNCTION = "javascript:typeof loadDataFromAndroid === 'function';"

        const val INJECT_RETRY_DELAY_MS = 500L
        const val DRAW_PATH_DELAY_MS = 1000L
    }
}
