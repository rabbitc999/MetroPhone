package com.rabbitc.subway.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import androidx.annotation.NonNull
import com.rabbitc.subway.R
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.LineDirection
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.LineGeometry
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.data.json.SpecialLineRule
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.GraphKeyUtils
import com.rabbitc.subway.utils.GraphicsViewUtils
import com.rabbitc.subway.utils.LineTagUtils
import java.util.Collections
import java.util.TreeMap
import java.util.TreeSet
import kotlin.math.max
import kotlin.math.min

/**
 * 单条线路的示意图视图，用于显示线路走向、站点及高亮。
 * <p>
 * 自动适配坐标范围，支持未来（规划）线路灰色显示。
 * 以当前显示的线路为基准划定区域：落在区域内的其他线路用 50% 透明度淡显，
 * 且同样沿各自的真实线位绘制（有实测轨道就不会画成站点插值的示意线），
 * 当前线路上的换乘站用黄点标出。
 * </p>
 */
@SuppressLint("ViewConstructor")
class LineMapView : View {

    // ==================== 成员变量 ====================
    private val directions: List<LineDirection>?
    private val coords: Map<String, DoubleArray>?
    private val lineColor: Int // 线路默认颜色
    /** 线级实测轨道图（§13）。null = 城市还没生成轨道，走原有站坐标插值。 */
    private val geometry: LineGeometry?
    private var highlightedStation: String? = null

    // 轨道几何索引（进入 onDraw 时惰性建立）：按 "from|to" 取 span、按 id 取轨道累计里程。
    // 当前线路与背景线路各持一份 TrackIndex——背景线路也因此能沿自己的实测轨道走。
    private var ownIndex: TrackIndex? = null
    /** 背景线路的轨道索引，按线路 ID 缓存；数据对象被替换（换城市/重载）时整体失效。 */
    private val contextIndexes = HashMap<String, TrackIndex>()
    private var indexSource: MetroData? = null

    // 绘制缓存：边界及变换参数
    private var drawMinLon = 0.0
    private var drawMaxLon = 0.0
    private var drawMinLat = 0.0
    private var drawMaxLat = 0.0
    private var scale = 0f
    private var offsetX = 0f
    private var offsetY = 0f

    // 背景线路与换乘站缓存：尺寸变化或首次绘制时重建，避免每帧遍历整张路网
    private val contextPaths = ArrayList<Path>()
    private val contextColors = ArrayList<Int>()
    private val transferDots = ArrayList<PointF>()
    private var cacheWidth = -1
    private var cacheHeight = -1

    // ==================== Paint 对象（复用） ====================
    private val mainLinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val contextLinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val transferDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val transferRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val overlayCasingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val overlayCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fareCasingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fareCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // ==================== 构造方法 ====================
    /**
     * 构造单线路示意图视图。
     *
     * @param context    上下文
     * @param directions 线路方向列表
     * @param coords     站点名称到经纬度坐标的映射
     * @param lineColor  线路默认颜色
     */
    constructor(
        context: Context,
        directions: List<LineDirection>?,
        coords: Map<String, DoubleArray>?,
        lineColor: Int,
    ) : this(context, directions, coords, lineColor, null)

    /**
     * 构造单线路示意图视图（带线级实测轨道图）。
     *
     * @param context    上下文
     * @param directions 线路方向列表
     * @param coords     站点名称到经纬度坐标的映射
     * @param lineColor  线路默认颜色
     * @param geometry   线级轨道图；null 时按站坐标插值（与老数据一致）
     */
    constructor(
        context: Context,
        directions: List<LineDirection>?,
        coords: Map<String, DoubleArray>?,
        lineColor: Int,
        geometry: LineGeometry?,
    ) : super(context) {
        this.directions = directions
        this.coords = coords
        this.lineColor = lineColor
        this.geometry = geometry
        initPaints()
    }

    // ==================== 初始化 Paint ====================
    /**
     * 初始化paints。
     */
    private fun initPaints() {
        // 主线画笔（粗线）
        mainLinePaint.color = lineColor
        mainLinePaint.strokeWidth = LINE_STROKE_WIDTH
        mainLinePaint.style = Paint.Style.STROKE
        // 折线模式的拐角靠圆角连接抹平，默认 MITER 会在尖角处甩出长刺
        mainLinePaint.strokeJoin = Paint.Join.ROUND
        mainLinePaint.strokeCap = Paint.Cap.ROUND

        // 区域内其他线路画笔（半透明，颜色按各自线路取；透明度在绘制时按色值拼）
        contextLinePaint.strokeWidth = CONTEXT_STROKE_WIDTH
        contextLinePaint.style = Paint.Style.STROKE
        contextLinePaint.strokeJoin = Paint.Join.ROUND

        // 换乘站黄点：白圈打底，压在彩色线路上仍然醒目
        transferDotPaint.color = TRANSFER_DOT_COLOR
        transferDotPaint.style = Paint.Style.FILL
        transferRingPaint.color = Color.WHITE
        transferRingPaint.style = Paint.Style.FILL

        // 高亮画笔（填充圆）
        highlightPaint.color = Color.RED
        highlightPaint.style = Paint.Style.FILL

        // 叠加层画笔：色底胶囊（同线色）+ 浅色芯，画在主线之上
        overlayCasingPaint.color = lineColor
        overlayCasingPaint.style = Paint.Style.STROKE
        overlayCasingPaint.strokeWidth = OVERLAY_CASING_WIDTH
        overlayCasingPaint.strokeCap = Paint.Cap.ROUND
        overlayCasingPaint.strokeJoin = Paint.Join.ROUND
        overlayCorePaint.color = tintColor(lineColor, OVERLAY_CORE_TINT)
        overlayCorePaint.style = Paint.Style.STROKE
        overlayCorePaint.strokeWidth = OVERLAY_CORE_WIDTH
        overlayCorePaint.strokeCap = Paint.Cap.ROUND
        overlayCorePaint.strokeJoin = Paint.Join.ROUND
        // 内芯不要纯色实心，85% 不透明度与 map.js 的叠加层口径一致
        overlayCorePaint.alpha = 217

        // 独立计费段画笔：线色底 + 本线色浅调内芯（轨道样式，与官方图例市郊铁路一致）
        fareCasingPaint.color = lineColor
        fareCasingPaint.style = Paint.Style.STROKE
        fareCasingPaint.strokeWidth = FARE_CASING_WIDTH
        fareCasingPaint.strokeCap = Paint.Cap.ROUND
        fareCasingPaint.strokeJoin = Paint.Join.ROUND
        fareCorePaint.color = tintColor(lineColor, OVERLAY_CORE_TINT)
        fareCorePaint.style = Paint.Style.STROKE
        fareCorePaint.strokeWidth = FARE_CORE_WIDTH
        fareCorePaint.strokeCap = Paint.Cap.ROUND
        fareCorePaint.strokeJoin = Paint.Join.ROUND
        fareCorePaint.alpha = 217
    }

    // ==================== 公共 API ====================
    /**
     * 高亮显示指定站点（红色圆圈）。
     *
     * @param stationName 站点名称
     */
    fun highlightStation(stationName: String?) {
        this.highlightedStation = stationName
        invalidate()
    }

    // ==================== 绘制主流程 ====================
    /**
     * 绘制单线路示意图的主流程，按顺序执行：
     * <ol>
     * <li>计算数据边界（经纬度范围）</li>
     * <li>计算屏幕变换参数（缩放、偏移）</li>
     * <li>绘制区域内其他线路（50% 透明，作为背景）</li>
     * <li>绘制当前线路（粗线，未来线路灰色显示）</li>
     * <li>绘制换乘站黄点</li>
     * <li>绘制高亮站点（红色圆圈 + 文字标签）</li>
     * </ol>
     *
     * @param canvas 画布对象
     * @see #computeBounds()
     * @see #computeTransformParams()
     * @see #drawContextLines(Canvas)
     * @see #drawLines(Canvas)
     * @see #drawTransferDots(Canvas)
     * @see #drawHighlight(Canvas)
     */
    @SuppressLint("DrawAllocation")
    override fun onDraw(@NonNull canvas: Canvas) {
        super.onDraw(canvas)
        val dirList = directions
        val coordMap = coords
        if (dirList == null || dirList.isEmpty() || coordMap == null || coordMap.isEmpty()) {
            return
        }

        // 1. 计算数据边界
        computeBounds()

        // 2. 计算变换参数
        computeTransformParams()

        // 3. 缓存背景线路与换乘站（尺寸变化时重建）
        if (cacheWidth != width || cacheHeight != height) {
            buildContext()
            cacheWidth = width
            cacheHeight = height
        }

        // 4. 区域内其他线路 → 当前线路 → 换乘站 → 高亮站点
        drawContextLines(canvas)
        drawLines(canvas)
        drawTransferDots(canvas)
        drawHighlight(canvas)
    }

    // ==================== 边界计算 ====================
    /**
     * 计算bounds。
     */
    private fun computeBounds() {
        // 仅统计有坐标的站点；缺失坐标不会影响其他方向的边界计算。
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE

        val coordMap = coords.orEmpty()
        for (dir in directions.orEmpty()) {
            for (station in dir.stations.orEmpty()) {
                val c = coordMap[station]
                if (c != null) {
                    if (c[0] < minLon) minLon = c[0]
                    if (c[0] > maxLon) maxLon = c[0]
                    if (c[1] < minLat) minLat = c[1]
                    if (c[1] > maxLat) maxLat = c[1]
                }
            }
        }

        if (minLon == Double.MAX_VALUE) return

        val lonRange = max(maxLon - minLon, 0.001)
        val latRange = max(maxLat - minLat, 0.001)
        val marginLon = lonRange * 0.1
        val marginLat = latRange * 0.1

        drawMinLon = minLon - marginLon
        drawMaxLon = maxLon + marginLon
        drawMinLat = minLat - marginLat
        drawMaxLat = maxLat + marginLat
    }

    // ==================== 变换参数计算 ====================
    /**
     * 计算transformparams。
     */
    private fun computeTransformParams() {
        // 经度和纬度分别计算缩放比例，取较小值以完整容纳线路并保持居中。
        val width = width
        val height = height
        if (width == 0 || height == 0) return

        val lonRange = (drawMaxLon - drawMinLon) * 1.1
        val latRange = (drawMaxLat - drawMinLat) * 1.1

        val scaleX = (width / lonRange).toFloat()
        val scaleY = (height / latRange).toFloat()
        scale = min(scaleX, scaleY)

        val contentWidth = (lonRange * scale).toFloat()
        val contentHeight = (latRange * scale).toFloat()
        offsetX = (width - contentWidth) / 2f
        offsetY = (height - contentHeight) / 2f
    }

    // ==================== 背景线路 / 换乘站缓存 ====================
    /**
     * 按当前显示线路的坐标范围，收集区域内其他线路的绘制路径与换乘站位置。
     * <p>
     * 基于显示的线路：区域由当前线路（含全部方向）的经纬度范围决定，
     * 只有当其他线路的走向真正落进这块区域时才淡显，不会把整张路网都摊上来。
     * </p>
     */
    private fun buildContext() {
        contextPaths.clear()
        contextColors.clear()
        transferDots.clear()
        if (scale <= 0 || width == 0 || height == 0) return

        val cache = DataCache.getInstance()
        val metroData = cache.metroData
        val region = RectF(0f, 0f, width.toFloat(), height.toFloat())

        // 当前线路的线路 ID：这些方向属于当前线路，不参与淡显
        val ownLines = HashSet<String>()
        for (dir in directions.orEmpty()) {
            val lineId = dir.lineID
            if (lineId != null) ownLines.add(lineId)
        }

        val dirStations = cache.dirStations
        val lineColors = cache.lineColorMap
        val allFuture = cache.allFutureMap
        val dirFuture = cache.dirFutureMap
        if (dirStations != null) {
            // 同一条线路的正反两个方向几何重合，只画一条
            val drawnShapes = HashSet<String>()
            for (entry in dirStations.entries) {
                val dirKey = entry.key
                val lineId: String? = GraphKeyUtils.getLineIdFromDirKey(dirKey)
                if (lineId == null || ownLines.contains(lineId)) continue

                val stations = entry.value
                if (stations == null || stations.size < 2) continue

                // 未来线路在未来模式关闭时不显示，与规划逻辑保持一致
                if (!FutureMode.isEnabled() && allFuture?.get(lineId) == true) continue
                // 混合线路（部分运营 + 部分规划）也一样：现在模式只画运营段，
                // 否则背景里会出现灰色（半透明）的未来段，像即将开通的预览
                if (!FutureMode.isEnabled() && dirFuture?.get(dirKey) == true) continue

                val shapeKey = ArrayList(stations)
                shapeKey.sort()
                if (!drawnShapes.add("$lineId#$shapeKey")) continue

                val isLoop = cache.dirLoopMap?.get(dirKey) == true
                // 背景线路也走真实线位：有实测轨道的按 span 切轨道，没有轨道的才退回
                // 站坐标插值（见 buildContextPath）。
                val path = buildContextPath(metroData, lineId, stations, isLoop, region)
                if (path == null) continue
                contextPaths.add(path)
                contextColors.add(parseColor(lineColors?.get(lineId)))
            }
        }

        // 当前线路上的换乘站：站名出现在两条及以上线路里
        val stationLines = cache.stationLineStatusMap
        // 自动识别：旧版地图 stations[].lines 常为空数组，stationLineStatusMap 查不到
        // 换乘关系，改用 LineTagUtils 的可见线路索引（按方向站点表统计，尊重时间轴，
        // 与站点信息页/线路详情站点列表同口径）。索引里没有的站再回退旧判定。
        val visibleLines = LineTagUtils.visibleLineIdsByStation(cache.metroData)
        val visited = HashSet<String>()
        val coordMap = coords.orEmpty()
        for (dir in directions.orEmpty()) {
            for (station in dir.stations.orEmpty()) {
                if (!visited.add(station)) continue
                val detected = visibleLines[station]
                val isTransfer: Boolean
                if (detected != null) {
                    isTransfer = detected.size > 1
                } else {
                    isTransfer = isTransferStation(station, stationLines)
                }
                if (!isTransfer) continue
                val c = coordMap[station] ?: continue
                transferDots.add(toScreen(c[0], c[1]))
            }
        }
    }

    /**
     * 判断换乘站点是否成立。
     *
     * @param station 站点名
     * @param stationLines 站点线路 参数
     * @return 是否满足条件
     */
    private fun isTransferStation(station: String, stationLines: Map<String, Map<String, String>>?): Boolean {
        if (stationLines == null) return false
        val lines = stationLines[station] ?: return false
        // 同一站点挂了多条线路即为换乘站；停运线路不计入
        var active = 0
        for (entry in lines.entries) {
            if (entry.value != "closed") active++
        }
        return active > 1
    }

    // ==================== 绘制其他线路 ====================
    /**
     * 绘制context线路。
     *
     * @param canvas 是否canvas
     */
    private fun drawContextLines(canvas: Canvas) {
        for (i in contextPaths.indices) {
            // 注意：setColor 会把颜色里的 alpha 一起写进去，
            // 所以 50% 透明度必须在这里按色值重新拼，不能在 initPaints 里 setAlpha 了事。
            val color = contextColors[i]
            contextLinePaint.color = Color.argb(
                CONTEXT_ALPHA,
                Color.red(color), Color.green(color), Color.blue(color),
            )
            canvas.drawPath(contextPaths[i], contextLinePaint)
        }
    }

    // ==================== 绘制当前线路 ====================
    /**
     * 绘制线路。
     *
     * @param canvas 是否canvas
     */
    private fun drawLines(canvas: Canvas) {
        // 正反两个方向站序互为镜像时只画一个，避免同一走廊双线重影。
        val drawnShapes = HashSet<String>()
        val coordMap = coords.orEmpty()
        // 每个方向独立绘制，环线通过闭合参数生成平滑路径，未来方向再覆盖灰色。
        for (dir in directions.orEmpty()) {
            // 先过滤缺坐标的站，保证站序 ↔ 屏幕点序一一对应（站对匹配用）
            val validStations = ArrayList<String>()
            for (station in dir.stations.orEmpty()) {
                if (coordMap.containsKey(station)) validStations.add(station)
            }
            if (validStations.isNotEmpty()) {
                val fwd = ArrayList(validStations)
                val rev = ArrayList(validStations)
                Collections.reverse(rev)
                val key = if (fwd.toString() <= rev.toString()) fwd.toString() else rev.toString()
                if (!drawnShapes.add(key)) continue
            }
            val points = getPointsForStations(validStations)
            if (points.size < 2) continue

            val isLoop = DataCache.getInstance().dirLoopMap?.get(
                GraphKeyUtils.makeDirKey(dir.lineID, dir.start, dir.end)
            ) == true
            // 主线和叠加层共用同一套采样：站 i 落在第 i * SMOOTH_SEGMENTS 个采样上。
            // 有实测轨道时采样沿轨道走（替掉按站坐标的 Catmull-Rom），
            // 没轨道的老数据行为完全不变。
            val samples = buildSamples(dir, validStations, points, isLoop)
            val path = pathFromSamples(samples)

            // 绘制线路（粗线）
            // 只在未来模式下才拿得到未来方向，所以这里不再叠灰色区分——
            // 现在模式由调用方直接不传未来方向（见 DirectionInfoActivity#filterDirections），
            // 概览图只画当前运营的线段，全部用线路本色。
            canvas.drawPath(path, mainLinePaint)

            drawSegmentOverlays(canvas, dir, validStations, points, isLoop, samples)
        }
    }

    // ==================== 线级轨道图（§13） ====================
    /**
     * 一条线路的轨道索引：站对 → span、轨道 id → 轨道、轨道 id → 顶点累计里程。
     *
     * <p>当前线路与背景线路共用这套结构，区别只在各自的 {@link LineGeometry}。
     * 背景线路以前一律按站坐标插值（Catmull-Rom）画成示意走向，有了这份索引
     * 之后它们也沿各自的实测轨道走。</p>
     */
    private class TrackIndex {
        val spanByPair = HashMap<String, LineGeometry.Span>()
        val trackById = HashMap<String, LineGeometry.Track>()
        /** 轨道 id → 每个顶点的累计里程（km），首次取用时才计算。 */
        val cumKm = HashMap<String, DoubleArray>()

        companion object {
            /**
             * 构建。
             *
             * @param geometry geometry 参数
             * @return TrackIndex 实例
             */
            @JvmStatic
            fun build(geometry: LineGeometry?): TrackIndex {
                val idx = TrackIndex()
                if (geometry == null) return idx
                val tracks = geometry.tracks
                if (tracks != null) {
                    for (t in tracks) {
                        if (t == null) continue
                        val id = t.id ?: continue
                        idx.trackById[id] = t
                    }
                }
                val spans = geometry.spans
                if (spans != null) {
                    for (s in spans) {
                        if (s == null) continue
                        val from = s.from
                        val to = s.to
                        if (from != null && to != null) {
                            idx.spanByPair["$from|$to"] = s
                        }
                    }
                }
                return idx
            }
        }

        /** 没有轨道或没有站对映射时，无法沿轨道出图。 */
        fun isEmpty(): Boolean {
            return spanByPair.isEmpty() || trackById.isEmpty()
        }
    }

    /** 当前线路的轨道索引（首次使用时才建立）。 */
    private fun ownIndex(): TrackIndex {
        if (ownIndex == null) ownIndex = TrackIndex.build(geometry)
        return ownIndex!!
    }

    /** 按线路 ID 取线级轨道图；数据缺失时返回 null。 */
    private fun lineGeometryOf(metroData: MetroData?, lineId: String?): LineGeometry? {
        if (metroData == null || lineId == null) return null
        val lines = metroData.lines ?: return null
        val line: Line? = lines[lineId]
        return line?.geometry
    }

    /** 背景线路的轨道索引（按线路缓存；数据对象被替换时整体重建）。 */
    private fun contextIndex(metroData: MetroData?, lineId: String): TrackIndex {
        if (indexSource !== metroData) {
            contextIndexes.clear()
            indexSource = metroData
        }
        var idx = contextIndexes[lineId]
        if (idx == null) {
            idx = TrackIndex.build(lineGeometryOf(metroData, lineId))
            contextIndexes[lineId] = idx
        }
        return idx
    }

    /**
     * 背景线路的绘制路径。
     *
     * <p>真实线位优先：线路 JSON 里有 {@code geometry.tracks/spans} 时，按站对把轨道切成
     * 子段拼成路径（与当前线路 {@link #buildSamples} 同一套里程口径）；轨道覆盖不到的
     * 站对用站坐标平滑曲线补上。完全没有轨道的老线路（{@code geometry} 缺省为 Catmull-Rom，
     * {@code "polyline"} 为站间直线）沿用原来的画法，行为与旧版一致。</p>
     *
     * @return 落在当前可视区域内的路径；不落在区域内或点数不足时返回 null
     */
    private fun buildContextPath(
        metroData: MetroData?,
        lineId: String,
        stations: List<String>,
        isLoop: Boolean,
        region: RectF,
    ): Path? {
        val g = lineGeometryOf(metroData, lineId)
        // "polyline" 模式：只有折线标记、没有轨道数据，站间直接连直线
        val polyline = g != null && g.polyline
        val idx = if (polyline) null else contextIndex(metroData, lineId)

        val stationPts = getStationPoints(stations)
        var trackPoints: List<PointF>? = null
        if (idx != null && !idx.isEmpty()) {
            val trackPts = buildTrackPoints(idx, stations, stationPts, isLoop)
            // 有轨道图但这条方向的站对一个都没匹配上（数据异常）时，仍然退回站坐标
            if (trackPts.size >= 2) trackPoints = trackPts
        }
        val fromTrack = trackPoints != null
        val points: List<PointF> = trackPoints ?: stationPts.filterNotNull()
        if (points.size < 2 || !crossesRegion(points, region)) return null

        if (polyline) return GraphicsViewUtils.createPolylinePath(points, isLoop)
        // 轨道点已经很密，直接折线连接；站坐标插值仍要过一遍 Catmull-Rom
        if (fromTrack) return pathFromSamples(points)
        return GraphicsViewUtils.createSmoothPath(points, isLoop, SMOOTH_SEGMENTS)
    }

    /**
     * 沿轨道把整条方向拼成一串屏幕点。
     *
     * <p>逐站对按 span 的里程区间切轨道子段；某个站对没有 span（OSM 缺段）时不直接连
     * 长直线，而是把这段连续缺口的站坐标做 Catmull-Rom 平滑补上，避免一条十几站的
     * 延伸段被画成几根折线。相邻线段首尾点重合（span 在同一里程处分割），
     * 拼接时跳过重复点即可保持连续。</p>
     */
    private fun buildTrackPoints(
        idx: TrackIndex,
        stations: List<String>,
        stationPts: List<PointF?>,
        isLoop: Boolean,
    ): MutableList<PointF> {
        val n = stations.size
        if (n < 2) return ArrayList()
        val pairs = if (isLoop) n else n - 1
        val out = ArrayList<PointF>()
        var gapStart = -1
        for (i in 0 until pairs) {
            val a = stations[i]
            val b = stations[(i + 1) % n]
            val seg = trackSliceScreen(idx, a, b, isLoop)
            if (seg == null || seg.size < 2) {
                if (gapStart < 0) gapStart = i
                continue
            }
            if (gapStart >= 0) {
                appendSmoothRun(out, stationPts, gapStart, i)
                gapStart = -1
            }
            // 跳过与上一个点像素级重合的顶点：地铁图缩放下 1px 内的差别看不出来，
            // 却能让整张背景网的点数降一个量级（OSM 轨道点非常密）。
            appendDedup(out, seg, if (out.isEmpty()) 0 else 1)
        }
        if (gapStart >= 0) appendSmoothRun(out, stationPts, gapStart, min(pairs, n - 1))
        return out
    }

    /**
     * 主线采样。
     *
     * <p>有轨道：逐站对按 span 的里程区间裁剪轨道，再等距重采样成 SMOOTH_SEGMENTS 个点
     * （不含该段终点），保持站 i = 第 i*SMOOTH_SEGMENTS 个采样的既有索引口径，
     * 高架/计费叠加层按站对取子段的逻辑一行都不用改。</p>
     *
     * <p>没轨道：沿用 Catmull-Rom（或折线）——与旧版本逐点一致。</p>
     */
    private fun buildSamples(
        dir: LineDirection,
        stations: List<String>,
        points: List<PointF>,
        isLoop: Boolean,
    ): List<PointF> {
        val idx = ownIndex()
        if (idx.isEmpty()) {
            return if (isPolyline(dir)) {
                GraphicsViewUtils.createPolylinePoints(points, isLoop, SMOOTH_SEGMENTS)
            } else {
                GraphicsViewUtils.createSmoothPoints(points, isLoop, SMOOTH_SEGMENTS)
            }
        }
        val n = stations.size
        val pairs = if (isLoop) n else n - 1
        val samples = ArrayList<PointF>()
        for (i in 0 until pairs) {
            val a = stations[i]
            val b = stations[(i + 1) % n]
            var seg = trackSliceScreen(idx, a, b, isLoop)
            if (seg == null || seg.size < 2) {
                // 这一段 OSM 没有轨道（缺站/缺段），退回站间直线，别整条线画不出来
                seg = ArrayList(2)
                seg.add(points[i])
                seg.add(points[(i + 1) % n])
            }
            appendResampled(samples, seg, SMOOTH_SEGMENTS)
        }
        return samples
    }

    /** 取某站对沿轨道的屏幕点列；没有 span 返回 null。方向按 from→to 摆正。 */
    private fun trackSliceScreen(idx: TrackIndex, from: String, to: String, isLoop: Boolean): List<PointF>? {
        val sp = idx.spanByPair["$from|$to"] ?: return null
        val trackId = sp.track ?: return null
        val tk = idx.trackById[trackId] ?: return null
        val trackPath = tk.path ?: return null
        if (trackPath.size < 2) return null
        var cd = idx.cumKm[trackId]
        if (cd == null) {
            cd = buildCumKm(trackPath)
            idx.cumKm[trackId] = cd
        }
        val total = cd[cd.size - 1]
        // 环线接缝：站对跨在链的首尾（10 号线首经贸→丰台站、2 号线
        // 西直门→积水潭），里程差接近全长，直接切会绕整圈——走短边拆两段。
        val d = sp.toKm - sp.fromKm
        // 只有环线才有首尾接缝；非环线的长区间（超过半条线）是正常长段
        if (isLoop && d > total / 2) {
            val a = sliceLinearScreen(trackPath, cd, sp.fromKm, 0.0)
            val b = sliceLinearScreen(trackPath, cd, total, sp.toKm)
            a.addAll(b.subList(1, b.size))
            return a
        }
        if (isLoop && -d > total / 2) {
            val a = sliceLinearScreen(trackPath, cd, sp.fromKm, total)
            val b = sliceLinearScreen(trackPath, cd, 0.0, sp.toKm)
            a.addAll(b.subList(1, b.size))
            return a
        }
        return sliceLinearScreen(trackPath, cd, sp.fromKm, sp.toKm)
    }

    /** [fromKm, toKm] 的屏幕点列，按 from→to 摆正（反序整体反转）。 */
    private fun sliceLinearScreen(
        path: Array<DoubleArray>,
        cd: DoubleArray,
        fromKm: Double,
        toKm: Double,
    ): MutableList<PointF> {
        val rev = if (toKm < fromKm) -1.0 else 1.0
        val lo = min(fromKm, toKm)
        val hi = max(fromKm, toKm)
        val out = ArrayList<PointF>()
        out.add(trackPointAt(path, cd, lo))
        for (i in path.indices) {
            if (cd[i] > lo && cd[i] < hi) {
                out.add(toScreen(path[i][0], path[i][1]))
            }
        }
        out.add(trackPointAt(path, cd, hi))
        if (rev < 0) Collections.reverse(out)
        return out
    }

    /**
     * trackpointat。
     *
     * @param path 路径
     * @param cd cd 参数
     * @param km km 参数
     * @return PointF 实例
     */
    private fun trackPointAt(path: Array<DoubleArray>, cd: DoubleArray, km: Double): PointF {
        val last = path.size - 1
        if (km <= 0) return toScreen(path[0][0], path[0][1])
        if (km >= cd[last]) return toScreen(path[last][0], path[last][1])
        var lo = 0
        var hi = last
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cd[mid] <= km) lo = mid else hi = mid
        }
        val seg = cd[hi] - cd[lo]
        val t = if (seg > 0) (km - cd[lo]) / seg else 0.0
        val lon = path[lo][0] + (path[hi][0] - path[lo][0]) * t
        val lat = path[lo][1] + (path[hi][1] - path[lo][1]) * t
        return toScreen(lon, lat)
    }

    // ==================== 叠加层（高架/地面胶囊 + 独立计费轨道） ====================
    /**
     * 在主线上叠加两类区段样式（与 map.js 同口径）：
     * <ul>
     * <li>segment_types 声明的 elevated / ground 相邻站对：空心胶囊（宽色底 + 浅色芯）；
     *     underground 即默认画法，不叠加；</li>
     * <li>price.specialLines 声明的独立计费区段：本线色浅调内芯的轨道样式（整线或 from..to 区间）。</li>
     * </ul>
     * 子段取自与主线完全同源的平滑采样（站点 i 落在第 i * SMOOTH_SEGMENTS 个采样上），
     * 保证叠加层与主线逐点贴合。
     */
    private fun drawSegmentOverlays(
        canvas: Canvas,
        dir: LineDirection,
        stations: List<String>,
        points: List<PointF>,
        isLoop: Boolean,
        samples: List<PointF>,
    ) {
        val n = stations.size
        if (n < 2) return

        // 与主线同一套采样（站点 i = 第 i * SMOOTH_SEGMENTS 个采样）——
        // 由 drawLines 统一生成并传进来，保证叠加层与主线逐点贴合。
        if (samples.isEmpty()) return

        // 1) segment_types：只处理相邻站（与 map.js 同口径）。
        //    r0/r1（可选）= 沿方向站序的站对采样比例，画区间内某一段。
        val elevatedPairs = HashMap<Int, FloatArray?>()
        val segmentTypes = dir.segmentTypes
        if (segmentTypes != null) {
            for (seg in segmentTypes) {
                if (seg == null) continue
                val segFrom = seg.from ?: continue
                val segTo = seg.to ?: continue
                val type = seg.type ?: ""
                val lower = type.lowercase()
                if (lower != "elevated" && lower != "ground") continue
                val i = stations.indexOf(segFrom)
                val j = stations.indexOf(segTo)
                if (i < 0 || j < 0 || Math.abs(i - j) != 1) continue
                val pairIdx = min(i, j)
                val r0 = seg.r0?.toFloat() ?: 0f
                val r1 = seg.r1?.toFloat() ?: 1f
                if (r0 <= 0f && r1 >= 1f) {
                    elevatedPairs[pairIdx] = null // 整段
                } else {
                    elevatedPairs[pairIdx] = floatArrayOf(r0, r1)
                }
            }
        }

        // 2) 独立计费区段：两条来源并用
        //    a. price.specialLines 按 line 匹配，整线或 from..to 区间展开；
        //    b. 整条线挂在非地铁计价系统上（fare_system != metro）——1.1.0 把
        //       独立计费迁到计价系统之后，城际/市郊/有轨只剩这一条线索，
        //       不再认它的话金山铁路这类线路就彻底没有轨道标记了。
        val farePairs = HashSet<Int>()
        val cache = DataCache.getInstance()
        val metroData = cache.metroData
        val rules: List<SpecialLineRule>? = metroData?.price?.specialLines
        if (rules != null) {
            for (rule in rules) {
                if (rule == null) continue
                val ruleLine = rule.line ?: continue
                if (dir.lineID == null || dir.lineID != ruleLine) continue
                if (rule.all) {
                    for (i in 0 until n - 1) farePairs.add(i)
                } else {
                    val segment = rule.segment
                    val rFrom = segment?.from
                    val rTo = segment?.to
                    if (rFrom == null || rTo == null) continue
                    val i = stations.indexOf(rFrom)
                    val j = stations.indexOf(rTo)
                    if (i < 0 || j < 0) continue
                    for (k in min(i, j) until max(i, j)) farePairs.add(k)
                }
            }
        }
        if (dir.lineID != null) {
            val sys: String? = cache.getFareSystemId(dir.lineID)
            if (sys != "metro") {
                for (i in 0 until n - 1) farePairs.add(i)
            }
        }
        farePairs.removeAll(elevatedPairs.keys) // 高架胶囊已覆盖的段不再叠轨道芯

        // 逐段取平滑采样子段绘制。连续高架合并成一条 run 再画：
        // 一站一画会在每个中间站收一个圆头，长高架会被画成一串链条。
        val elevatedRuns = ArrayList<IntArray>() // {fromPair, toPair}
        val elevatedParts = ArrayList<FloatArray>() // {pairIdx, r0, r1} 半段，天然断开
        var runStart = -1
        var prevPair = -2
        for (e in TreeMap(elevatedPairs).entries) {
            val idx = e.key
            val rr = e.value
            if (rr != null) {
                if (runStart >= 0) {
                    elevatedRuns.add(intArrayOf(runStart, prevPair))
                    runStart = -1
                }
                elevatedParts.add(floatArrayOf(idx.toFloat(), rr[0], rr[1]))
                prevPair = -2
                continue
            }
            if (runStart < 0) {
                runStart = idx
            } else if (idx != prevPair + 1) {
                elevatedRuns.add(intArrayOf(runStart, prevPair))
                runStart = idx
            }
            prevPair = idx
        }
        if (runStart >= 0) {
            elevatedRuns.add(intArrayOf(runStart, prevPair))
        }

        for (run in elevatedRuns) {
            val sub = smoothRunPath(samples, points, run[0], run[1], 0f, 1f)
            if (sub != null) {
                canvas.drawPath(sub, overlayCasingPaint)
                canvas.drawPath(sub, overlayCorePaint)
            }
        }
        for (part in elevatedParts) {
            val sub = smoothSubPath(samples, points, part[0].toInt(), part[1], part[2])
            if (sub != null) {
                canvas.drawPath(sub, overlayCasingPaint)
                canvas.drawPath(sub, overlayCorePaint)
            }
        }
        // 独立计费轨道芯同样按连续 run 合并
        val fareRuns = ArrayList<IntArray>()
        var fStart = -1
        var fPrev = -2
        for (idx in TreeSet(farePairs)) {
            if (fStart < 0) {
                fStart = idx
            } else if (idx != fPrev + 1) {
                fareRuns.add(intArrayOf(fStart, fPrev))
                fStart = idx
            }
            fPrev = idx
        }
        if (fStart >= 0) {
            fareRuns.add(intArrayOf(fStart, fPrev))
        }
        for (run in fareRuns) {
            val sub = smoothRunPath(samples, points, run[0], run[1], 0f, 1f)
            if (sub != null) {
                canvas.drawPath(sub, fareCasingPaint)
                canvas.drawPath(sub, fareCorePaint)
            }
        }
    }

    /**
     * 取第 pairIdx 段（站 pairIdx → pairIdx+1）的平滑采样子路径。
     * 每段贡献 SMOOTH_SEGMENTS 个采样且不含端点，末站采样缺失时补上精确站坐标。
     * r0/r1（0~1）：沿方向站序在该段采样上的比例位置，画区间内某一段；
     * 缺省 0/1 = 整段。分数位置沿线段插值，避免断头错位。
     */
    private fun smoothSubPath(
        samples: List<PointF>,
        points: List<PointF>,
        pairIdx: Int,
        r0: Float,
        r1: Float,
    ): Path? {
        return smoothRunPath(samples, points, pairIdx, pairIdx, r0, r1)
    }

    /**
     * 取 [fromPair, toPair] 这几段连续站对的平滑采样路径。
     *
     * <p>合并成一条 path 再画，是为了让圆头端点只出现在整段高架的两端，
     * 而不是每个中间站都鼓一个圆——西郊线那种 20 多站连续高架，
     * 一站一画会被画成一串链条。</p>
     */
    private fun smoothRunPath(
        samples: List<PointF>,
        points: List<PointF>,
        fromPair: Int,
        toPair: Int,
        r0Input: Float,
        r1Input: Float,
    ): Path? {
        val from = fromPair * SMOOTH_SEGMENTS
        if (from < 0 || from >= samples.size) return null
        val to = min((toPair + 1) * SMOOTH_SEGMENTS, samples.size - 1)
        val sub = ArrayList<PointF>()
        sub.add(samples[from])
        for (i in from + 1..to) {
            sub.add(samples[i])
        }
        // 最后一段的终点采样缺失时，补精确站坐标（与主线缺口一致，胶囊能盖住）
        if ((toPair + 1) * SMOOTH_SEGMENTS > to && toPair + 1 < points.size) {
            sub.add(points[toPair + 1])
        }
        if (sub.size < 2) return null

        var r0 = max(0f, min(1f, r0Input))
        var r1 = max(0f, min(1f, r1Input))
        val n = sub.size - 1
        val i0 = Math.ceil((r0 * n).toDouble()).toInt()
        val i1 = Math.floor((r1 * n).toDouble()).toInt()
        val path = Path()
        if (r0 <= 0f && r1 >= 1f) {
            path.moveTo(sub[0].x, sub[0].y)
            for (i in 1 until sub.size) path.lineTo(sub[i].x, sub[i].y)
            return path
        }
        val a = lerpPoint(sub, r0 * n)
        val b = lerpPoint(sub, r1 * n)
        path.moveTo(a.x, a.y)
        for (i in i0..i1) {
            if (i >= sub.size) break
            path.lineTo(sub[i].x, sub[i].y)
        }
        path.lineTo(b.x, b.y)
        return path
    }

    // ==================== 绘制换乘站 ====================
    /**
     * 绘制换乘dots。
     *
     * @param canvas 是否canvas
     */
    private fun drawTransferDots(canvas: Canvas) {
        for (dot in transferDots) {
            canvas.drawCircle(dot.x, dot.y, TRANSFER_DOT_RADIUS + TRANSFER_DOT_RING, transferRingPaint)
            canvas.drawCircle(dot.x, dot.y, TRANSFER_DOT_RADIUS, transferDotPaint)
        }
    }

    // ==================== 绘制高亮站点 ====================
    /**
     * 绘制highlight。
     *
     * @param canvas 是否canvas
     */
    private fun drawHighlight(canvas: Canvas) {
        val station = highlightedStation ?: return
        val coordMap = coords.orEmpty()
        val c = coordMap[station] ?: return
        val x = ((c[0] - drawMinLon) * scale).toFloat() + offsetX
        val y = ((drawMaxLat - c[1]) * scale).toFloat() + offsetY

        // 1. 绘制圆（原有）
        canvas.drawCircle(x, y, HIGHLIGHT_CIRCLE_RADIUS, highlightPaint)

        // 2. 确定文字目标中心点（圆正上方）
        val desiredX = x
        val desiredY = y - HIGHLIGHT_CIRCLE_RADIUS - 15 // 间距10px

        // 3. 文字画笔（推荐复用，这里仅示例）
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        textPaint.color = resources.getColor(R.color.white)
        textPaint.textSize = 20f
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.style = Paint.Style.FILL

        val fm = textPaint.fontMetrics
        val baseline = desiredY - (fm.descent + fm.ascent) / 2f

        // 4. 测量文字宽度和高度
        val textWidth = textPaint.measureText(station)

        // 5. 背景参数（内边距，建议使用dp转px）
        val padding = 8f // 可根据需要调整
        val bgLeft = desiredX - textWidth / 2 - padding
        val bgTop = baseline + fm.ascent - padding // 文字顶部向上偏移
        val bgRight = desiredX + textWidth / 2 + padding
        val bgBottom = baseline + fm.descent + padding

        // 6. 绘制背景（半透明圆角矩形）
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        bgPaint.color = Color.argb(180, 0, 0, 0) // 半透黑，可根据需要修改
        bgPaint.style = Paint.Style.FILL
        canvas.drawRoundRect(bgLeft, bgTop, bgRight, bgBottom, 8f, 8f, bgPaint)

        // 7. 绘制文字
        canvas.drawText(station, desiredX, baseline, textPaint)
    }

    // ==================== 辅助方法 ====================
    /**
     * 将站点列表转换为屏幕坐标点列表（跳过缺坐标的站，长度可能与入参不同）。
     */
    private fun getPointsForStations(stationNames: List<String>): MutableList<PointF> {
        // Android Canvas 的 y 轴向下，因此纬度越大需要映射到越小的屏幕 y。
        val points = ArrayList<PointF>(stationNames.size)
        val coordMap = coords.orEmpty()
        for (station in stationNames) {
            val c = coordMap[station]
            if (c != null) {
                points.add(toScreen(c[0], c[1]))
            }
        }
        return points
    }

    /**
     * 与站序严格对齐的屏幕点列表：缺坐标的站留 null 占位。
     *
     * <p>沿轨道出图时只靠 span 定位，不依赖站坐标；但轨道缺段的兜底要按站序
     * 取点，所以这里必须保住下标对齐，不能像 {@link #getPointsForStations} 那样跳过。</p>
     */
    private fun getStationPoints(stationNames: List<String>): MutableList<PointF?> {
        val points = ArrayList<PointF?>(stationNames.size)
        val coordMap = coords.orEmpty()
        for (station in stationNames) {
            val c = coordMap[station]
            points.add(if (c == null) null else toScreen(c[0], c[1]))
        }
        return points
    }

    /** 经纬度 → 屏幕坐标。 */
    private fun toScreen(lon: Double, lat: Double): PointF {
        val x = ((lon - drawMinLon) * scale).toFloat() + offsetX
        val y = ((drawMaxLat - lat) * scale).toFloat() + offsetY
        return PointF(x, y)
    }

    /**
     * 折线是否与可视区域相交：只要有一个点落在区域内，或任一相邻两点连线穿过区域，
     * 就认为这条线路属于区域内，需要淡显。
     */
    private fun crossesRegion(points: List<PointF>, region: RectF): Boolean {
        for (p in points) {
            if (region.contains(p.x, p.y)) return true
        }
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            if (segmentsIntersect(a.x, a.y, b.x, b.y, region.left, region.top, region.right, region.top)
                || segmentsIntersect(a.x, a.y, b.x, b.y, region.right, region.top, region.right, region.bottom)
                || segmentsIntersect(a.x, a.y, b.x, b.y, region.right, region.bottom, region.left, region.bottom)
                || segmentsIntersect(a.x, a.y, b.x, b.y, region.left, region.bottom, region.left, region.top)
            ) {
                return true
            }
        }
        return false
    }

    /** 解析 #RRGGBB / RRGGBB；缺失或非法时退回中性灰。 */
    private fun parseColor(value: String?): Int {
        if (value == null || value.isEmpty()) return resources.getColor(R.color.qq_muted)
        val text = if (value.startsWith("#")) value else "#$value"
        return try {
            Color.parseColor(text)
        } catch (error: IllegalArgumentException) {
            resources.getColor(R.color.qq_muted)
        }
    }

    companion object {
        // ==================== 常量 ====================
        private const val LINE_STROKE_WIDTH = 8f
        /** 其他线路比当前线路略细，避免喧宾夺主。 */
        private const val CONTEXT_STROKE_WIDTH = 6f
        /** 其他线路 10% 透明度。 */
        private const val CONTEXT_ALPHA = 26
        /**
         * 背景线路取点时的最小像素间距：OSM 轨道顶点非常密，屏幕距离不到 1px 时
         * 丢掉后画出来一模一样，却能让整张背景网的点数降一个量级。
         */
        private const val CONTEXT_MIN_POINT_GAP = 0.75f
        private const val HIGHLIGHT_CIRCLE_RADIUS = 10f
        private const val SMOOTH_SEGMENTS = 12
        /** 换乘站黄点半径，略大于线宽以便压在线上也能看清。 */
        private const val TRANSFER_DOT_RADIUS = 7f
        private const val TRANSFER_DOT_RING = 2f
        private val TRANSFER_DOT_COLOR = 0xFFFFC107.toInt()

        // 叠加层（高架/地面空心胶囊 + 独立计费轨道）宽度：按 map.js 的
        // 线宽 1.2 : 底 1.9 : 芯 1.05 比例换算到主线 8f 的画布。
        private const val OVERLAY_CASING_WIDTH = 10.5f
        private const val OVERLAY_CORE_WIDTH = 5f
        private const val FARE_CASING_WIDTH = 9f
        private const val FARE_CORE_WIDTH = 4f
        /**
         * 叠加层内芯混入白色的比例：内芯若用线路本色，就跟下面的线色底完全同色、
         * 等于看不见；纯白又会把线路从中间劈断，看不出这段属于哪条线。
         * 取本线色的浅色调：既一眼看出属于哪条线，又保留双线轨道的观感。
         * 与 map.js 的 OVERLAY_CORE_TINT 保持一致。
         */
        private const val OVERLAY_CORE_TINT = 0.5f

        /**
         * 取线路色的浅色调：向白色混合。
         *
         * @param color        线路本色
         * @param towardWhite  混入白色的比例，0 = 原色，1 = 纯白
         * @return 同色相的浅色
         */
        @JvmStatic
        private fun tintColor(color: Int, towardWhite: Float): Int {
            val t = max(0f, min(1f, towardWhite))
            val r = Math.round(Color.red(color) + (255 - Color.red(color)) * t)
            val g = Math.round(Color.green(color) + (255 - Color.green(color)) * t)
            val b = Math.round(Color.blue(color) + (255 - Color.blue(color)) * t)
            return Color.rgb(r, g, b)
        }

        /**
         * 把站序 [from, to] 的站坐标做 Catmull-Rom 平滑后补进点列（末站精确补上，
         * 与 {@link GraphicsViewUtils#createSmoothPoints} 不含终点的口径对齐）。
         */
        @JvmStatic
        private fun appendSmoothRun(out: MutableList<PointF>, stationPts: List<PointF?>, from: Int, to: Int) {
            val sub = ArrayList<PointF>()
            for (i in max(0, from)..to) {
                if (i >= stationPts.size) break
                val p = stationPts[i]
                if (p != null) sub.add(p)
            }
            if (sub.size < 2) return
            val run = ArrayList(GraphicsViewUtils.createSmoothPoints(sub, false, SMOOTH_SEGMENTS))
            if (sub.size > 2) run.add(PointF(sub[sub.size - 1]))
            if (run.isEmpty()) return
            if (out.isEmpty()) out.addAll(run)
            else out.addAll(run.subList(1, run.size))
        }

        /** 轨道顶点的累计里程（km），与 tools/osm_tracks.py 的 cumdist 同口径。 */
        @JvmStatic
        private fun buildCumKm(path: Array<DoubleArray>): DoubleArray {
            val cd = DoubleArray(path.size)
            for (i in 1 until path.size) {
                cd[i] = cd[i - 1] + haversineKm(
                    path[i - 1][0], path[i - 1][1],
                    path[i][0], path[i][1],
                )
            }
            return cd
        }

        /** 两点大圆距离（km），与 map.js / osm_tracks.py 同口径。 */
        @JvmStatic
        private fun haversineKm(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
            val R = 6371.0088
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val h = Math.sin(dp / 2) * Math.sin(dp / 2) +
                Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
            return 2 * R * Math.asin(min(1.0, Math.sqrt(h)))
        }

        /**
         * 该方向是否走折线绘制（线路 JSON 里声明 {@code geometry: "polyline"}）。
         */
        @JvmStatic
        private fun isPolyline(dir: LineDirection?): Boolean {
            return dir != null && dir.geometry == "polyline"
        }

        /** 追加一段点列，跳过与上一个点相距不足 {@link #CONTEXT_MIN_POINT_GAP} 像素的点。 */
        @JvmStatic
        private fun appendDedup(out: MutableList<PointF>, seg: List<PointF>, skipFirst: Int) {
            for (i in skipFirst until seg.size) {
                val p = seg[i]
                if (out.isNotEmpty()) {
                    val last = out[out.size - 1]
                    val dx = p.x - last.x
                    val dy = p.y - last.y
                    if (dx * dx + dy * dy < CONTEXT_MIN_POINT_GAP * CONTEXT_MIN_POINT_GAP) continue
                }
                out.add(p)
            }
        }

        /**
         * 沿折线等距重采样 count 个点（不含终点），追平
         * GraphicsViewUtils.createSmoothPoints 的每段 SMOOTH_SEGMENTS 个采样口径。
         */
        @JvmStatic
        private fun appendResampled(out: MutableList<PointF>, seg: List<PointF>, count: Int) {
            val n = seg.size
            if (n < 2 || count <= 0) return
            val len = DoubleArray(n)
            for (i in 1 until n) {
                val a = seg[i - 1]
                val b = seg[i]
                len[i] = len[i - 1] + Math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
            }
            val total = len[n - 1]
            var cursor = 0
            for (j in 0 until count) {
                val target = total * j / count
                while (cursor < n - 2 && len[cursor + 1] < target) cursor++
                val segLen = len[cursor + 1] - len[cursor]
                val t = if (segLen > 0) (target - len[cursor]) / segLen else 0.0
                val a = seg[cursor]
                val b = seg[cursor + 1]
                out.add(
                    PointF(
                        (a.x + (b.x - a.x) * t).toFloat(),
                        (a.y + (b.y - a.y) * t).toFloat(),
                    ),
                )
            }
        }

        /**
         * 路径从samples。
         *
         * @param samples samples 参数
         * @return Path 实例
         */
        @JvmStatic
        private fun pathFromSamples(samples: List<PointF>?): Path {
            val path = Path()
            if (samples == null || samples.size < 2) return path
            path.moveTo(samples[0].x, samples[0].y)
            for (i in 1 until samples.size) {
                path.lineTo(samples[i].x, samples[i].y)
            }
            return path
        }

        /** 沿折线按点数比例取插值点（与 map.js 的 pairPathD 切取口径一致）。 */
        @JvmStatic
        private fun lerpPoint(pts: List<PointF>, idx: Float): PointF {
            val n = pts.size - 1
            val f = max(0f, min(n.toFloat(), idx))
            val i0 = f.toInt()
            val i1 = min(n, i0 + 1)
            val t = f - i0
            val p0 = pts[i0]
            val p1 = pts[i1]
            return PointF(p0.x + (p1.x - p0.x) * t, p0.y + (p1.y - p0.y) * t)
        }

        /** 标准线段相交判定（跨立实验）。 */
        @JvmStatic
        private fun segmentsIntersect(
            x1: Float, y1: Float, x2: Float, y2: Float,
            x3: Float, y3: Float, x4: Float, y4: Float,
        ): Boolean {
            val d1 = cross(x3, y3, x4, y4, x1, y1)
            val d2 = cross(x3, y3, x4, y4, x2, y2)
            val d3 = cross(x1, y1, x2, y2, x3, y3)
            val d4 = cross(x1, y1, x2, y2, x4, y4)
            return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
                ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
        }

        /**
         * cross。
         *
         * @param ax ax 参数
         * @param ay ay 参数
         * @param bx bx 参数
         * @param by by 参数
         * @param cx cx 参数
         * @param cy cy 参数
         * @return 计算得到的浮点数值
         */
        @JvmStatic
        private fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float {
            return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        }
    }
}
