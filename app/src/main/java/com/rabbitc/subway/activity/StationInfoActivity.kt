package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.CheckInRecord
import com.rabbitc.subway.data.json.Station
import com.rabbitc.subway.data.json.StationFacilities
import com.rabbitc.subway.data.json.StationFacilityItem
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.utils.CheckInManager
import com.rabbitc.subway.utils.FavoriteRouteManager
import com.rabbitc.subway.utils.FutureMode
import com.rabbitc.subway.utils.GraphicsViewUtils
import com.rabbitc.subway.utils.ImageUtils
import com.rabbitc.subway.utils.LineTagUtils
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.TextMatchUtils
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Date
import java.util.HashSet
import java.util.LinkedHashSet
import java.util.Locale

/**
 * 站点详情页，提供站点信息查询功能。
 *
 * <p>用户可通过输入框输入站点名称（支持模糊匹配），查询该站点的基本信息，包括：
 * 经纬度坐标、所属线路、换乘线路、站点运营状态、虚拟换乘信息和无障碍设施等。
 * 查询结果以标签形式展示各线路的颜色和名称，支持去重显示换乘线路对。
 *
 * <p>本页面继承自 {@link BaseActivity}，通过 {@link #onDataReady(Bundle)}
 * 回调确保在数据缓存有效后执行初始化。
 *
 * @see BaseActivity
 * @see DataCache
 * @see FuzzyStationAdapter
 */
class StationInfoActivity : BaseActivity() {

    private var stationInput: AutoCompleteTextView? = null
    private var queryBtn: Button? = null
    private var backBtn: Button? = null
    private var stationName: TextView? = null
    private var stationCoord: TextView? = null
    private var stationStatus: TextView? = null
    private var emptyHint: TextView? = null
    private var tvVirtualTransfer: TextView? = null
    private var tvFacilities: TextView? = null
    private var tvFavoriteInfo: TextView? = null
    private var tvCheckInTitle: TextView? = null
    private var stationCheckInContainer: LinearLayout? = null
    private var stationLinkCard: LinearLayout? = null
    private var stationLinkContainer: LinearLayout? = null
    private var stationLinesContainer: ViewGroup? = null
    private var stationTransfersContainer: ViewGroup? = null
    private var infoContainer: LinearLayout? = null

    private lateinit var allStations: MutableList<String>
    private var currentMatchedStation: String? = null

    /** 站名 → 当前时间轴下停靠该站的线路 ID；所属线路与换乘线路都按它过滤。 */
    private var stationVisibleLines: Map<String, Set<String>>? = null
    /** 索引是按哪个时间轴算的，模式切换后要重建。 */
    private var stationVisibleLinesFutureMode = false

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

    /**
     * 数据就绪后的初始化回调。
     *
     * <p>加载数据、初始化视图和监听器，设置自动完成适配器，
     * 并显示初始空状态提示界面。
     *
     * @param savedInstanceState 保存的实例状态
     */
    protected override fun onDataReady(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_station_info)

        // BaseActivity 已保证地图就绪，这里不重复加载。
        allStations = StationUtils.getStationList()
        initViews()
        setupListeners()
        setupAutoComplete()
        showEmptyHint()

        displayStationInfo("")
        emptyHint?.visibility = View.VISIBLE
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        stationInput = findViewById(R.id.stationInput)
        queryBtn = findViewById(R.id.queryBtn)
        backBtn = findViewById(R.id.backToMainBtn)
        stationName = findViewById(R.id.stationName)
        stationCoord = findViewById(R.id.stationCoord)
        stationLinesContainer = findViewById(R.id.stationLinesContainer)
        stationTransfersContainer = findViewById(R.id.stationTransfersContainer)
        stationStatus = findViewById(R.id.stationStatus)
        emptyHint = findViewById(R.id.emptyHint)
        infoContainer = findViewById(R.id.infoContainer)
        tvVirtualTransfer = findViewById(R.id.tvVirtualTransfer)
        tvFacilities = findViewById(R.id.tvFacilities)
        tvFavoriteInfo = findViewById(R.id.tvFavoriteInfo)
        tvCheckInTitle = findViewById(R.id.tvCheckInTitle)
        stationCheckInContainer = findViewById(R.id.stationCheckInContainer)
        stationLinkCard = findViewById(R.id.stationLinkCard)
        stationLinkContainer = findViewById(R.id.stationLinkContainer)
    }

    /**
     * 为视图绑定点击、长按、选择等事件监听。
     */
    private fun setupListeners() {
        backBtn?.setOnClickListener { finish() }
        queryBtn?.setOnClickListener { performQuery() }
    }

    /**
     * 配置站点名自动补全。
     */
    private fun setupAutoComplete() {
        val adapter = FuzzyStationAdapter(this, allStations)
        stationInput?.setAdapter(adapter)
        stationInput?.threshold = 1
    }

    /**
     * 执行查询。
     */
    @SuppressLint("SetTextI18n")
    private fun performQuery() {
        val input = stationInput?.text.toString().trim()
        if (TextUtils.isEmpty(input)) {
            Toast.makeText(this, "请输入站点名", Toast.LENGTH_SHORT).show()
            return
        }

        GraphicsViewUtils.hideKeyboard(this, currentFocus)

        allStations = StationUtils.getActiveStationList()
        val matched = TextMatchUtils.findBestMatch(input, allStations)
        if (matched == null) {
            Toast.makeText(this, "未找到匹配站点", Toast.LENGTH_SHORT).show()
            showEmptyHint()
            return
        }

        if (matched != input) {
            stationInput?.setText(matched)
            Toast.makeText(this, "已自动匹配：" + matched, Toast.LENGTH_SHORT).show()
        }

        currentMatchedStation = matched
        displayStationInfo(matched)
    }

    /**
     * 展示站点信息。
     *
     * @param station 站点名
     */
    @SuppressLint("SetTextI18n")
    private fun displayStationInfo(station: String) {
        val cache = DataCache.getInstance()

        // ========== 核心修改：用 MetroData 替换 parsedMap ==========
        val metroData = cache.metroData
        val linesObj = if (metroData != null) metroData.lines else null
        // v3：无障碍设施内联在站点条目上，通过站名索引获取
        val stationIndex = cache.stationIndex
        // ===========================================================

        // 坐标
        val coords = cache.stationCoords
        if (coords != null && coords.containsKey(station)) {
            val lonLat = coords[station]
            stationCoord?.text = String.format("经度：%.6f  纬度：%.6f", lonLat!![0], lonLat[1])
        } else {
            stationCoord?.text = "经度：无  纬度：无"
        }

        // -------- 当前时间轴下本站真正属于哪些线路 --------
        // 广州/北京/上海 的 stations[].lines 是空数组，只靠 stationLineStatusMap 会显示无，
        // 所以以可见方向索引为主：现在模式不列未来才通的线路（广州 10 号线现在只到杨箕东，
        // 石牌桥不该挂 10 号线），未来模式不列已撤销的方向（3 号线支线撤销后石牌桥不再属 3 号线）。
        val stationLineStatusMap = cache.stationLineStatusMap
        val visibleLines = stationVisibleLines()
        val stationLines = LinkedHashSet<String>()
        val visibleLineIds = visibleLines[station]
        if (visibleLineIds != null) {
            stationLines.addAll(visibleLineIds)
        } else {
            // 索引里没有这个站时回退：先看方向站点（兼容旧版地图），再看站点自身的 lines
            val dirStations = cache.dirStations
            if (dirStations != null) {
                for (entry in dirStations.entries) {
                    val stations = entry.value
                    if (stations != null && stations.contains(station)) {
                        // dirKey 格式：lineId|start|end
                        stationLines.add(entry.key.split("|")[0])
                    }
                }
            }
            if (stationLines.isEmpty() && stationLineStatusMap != null
                && stationLineStatusMap.containsKey(station)) {
                stationLines.addAll(stationLineStatusMap[station]!!.keys)
            }
        }
        // 按线路名排序，标签顺序稳定
        val lineList = ArrayList(stationLines)
        lineList.sortWith { a, b ->
            TextMatchUtils.compareLineName(
                getLineDisplayName(a, linesObj, cache.keyCity),
                getLineDisplayName(b, linesObj, cache.keyCity))
        }

        // -------- 所属线路（使用标签） --------
        val linesContainer = stationLinesContainer ?: return
        val transfersContainer = stationTransfersContainer ?: return
        linesContainer.removeAllViews()
        val lineStatusMap = if (stationLineStatusMap == null) null else stationLineStatusMap[station]
        for (lineId in lineList) {
            val status = if (lineStatusMap == null) "operating"
            else lineStatusMap.getOrDefault(lineId, "operating")
            val lineName = getLineDisplayName(lineId, linesObj, cache.keyCity)
            val color = getLineColor(lineId, linesObj)
            val tag = createLineTag(color, lineName)
            if ("operating" != status) {
                tag.text = lineName + "(" + translateStatus(status) + ")"
                tag.background = createRoundedBackground(resources.getColor(R.color.qq_muted))
                tag.setTextColor(resources.getColor(R.color.white))
            }
            linesContainer.addView(tag)
        }
        if (linesContainer.childCount == 0) {
            val noTag = TextView(this)
            noTag.text = "无"
            noTag.setTextColor(resources.getColor(R.color.qq_muted))
            linesContainer.addView(noTag)
        }

        // -------- 换乘线路（独立卡片，并去重） --------
        transfersContainer.removeAllViews()

        // 生成所有线路对（无序，去重）
        val transferPairs = HashSet<String>()
        for (i in lineList.indices) {
            for (j in i + 1 until lineList.size) {
                val lineA = lineList[i]
                val lineB = lineList[j]
                // 排序保证一致性
                val pairKey = if (lineA.compareTo(lineB) < 0) "$lineA|$lineB" else "$lineB|$lineA"
                transferPairs.add(pairKey)
            }
        }

        // 显示每对换乘
        for (pairKey in transferPairs) {
            val parts = pairKey.split("|")
            val lineA = parts[0]
            val lineB = parts[1]

            val nameA = getLineDisplayName(lineA, linesObj, cache.keyCity)
            val nameB = getLineDisplayName(lineB, linesObj, cache.keyCity)
            val colorA = getLineColor(lineA, linesObj)
            val colorB = getLineColor(lineB, linesObj)

            // 判断换乘状态：如果某条线路在此站状态非 operating，则整体标记为暂缓
            var statusA = "operating"
            var statusB = "operating"
            if (stationLineStatusMap != null && stationLineStatusMap.containsKey(station)) {
                val lineStatus = stationLineStatusMap[station]
                statusA = lineStatus!!.getOrDefault(lineA, "operating")
                statusB = lineStatus.getOrDefault(lineB, "operating")
            }
            val isPending = "operating" != statusA || "operating" != statusB

            // 创建水平容器
            val pairLayout = LinearLayout(this)
            pairLayout.orientation = LinearLayout.HORIZONTAL
            pairLayout.gravity = Gravity.CENTER_VERTICAL
            pairLayout.setPadding(0, 4, 0, 4)

            val tagA = createLineTag(colorA, nameA)
            if (isPending) {
                tagA.text = nameA + "(暂缓)"
                tagA.background = createRoundedBackground(resources.getColor(R.color.qq_muted))
                tagA.setTextColor(resources.getColor(R.color.white))
            }
            pairLayout.addView(tagA)

            val arrow = TextView(this)
            arrow.text = "↔"
            arrow.setTextSize(14f)
            arrow.setTextColor(resources.getColor(R.color.qq_muted))
            arrow.setPadding(4, 0, 4, 0)
            pairLayout.addView(arrow)

            val tagB = createLineTag(colorB, nameB)
            if (isPending) {
                tagB.text = nameB + "(暂缓)"
                tagB.background = createRoundedBackground(resources.getColor(R.color.qq_muted))
                tagB.setTextColor(resources.getColor(R.color.white))
            }
            pairLayout.addView(tagB)

            val lp = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val marginRight = (resources.displayMetrics.density * 8).toInt()
            lp.setMargins(0, 0, marginRight, 0)
            pairLayout.layoutParams = lp

            transfersContainer.addView(pairLayout)
        }

        if (transfersContainer.childCount == 0) {
            val noTag = TextView(this)
            noTag.text = "无"
            noTag.setTextColor(resources.getColor(R.color.qq_muted))
            transfersContainer.addView(noTag)
        }

        // 站点状态
        if (stationLineStatusMap != null && stationLineStatusMap.containsKey(station)) {
            val statusMap = stationLineStatusMap[station]!!
            val operatingCount = statusMap.values.stream().filter { "operating" == it }.count()
            val total = statusMap.size.toLong()

            if (total == 0L || operatingCount == total) {
                stationStatus?.text = "正常运营"
            } else if (operatingCount == 0L) {
                stationStatus?.text = "暂缓开通"
            } else {
                stationStatus?.text = "部分线路暂缓开通"
            }
        } else {
            stationStatus?.text = "无"
        }

        // ========== 虚拟换乘 ==========
        tvVirtualTransfer?.text = "无"
        val virtualTransfers = cache.virtualTransfers
        if (virtualTransfers != null) {
            val vtBuilder = StringBuilder()
            for (vt in virtualTransfers) {
                if (station == vt.stationA) {
                    vtBuilder.append("出站换乘至 ").append(vt.stationB)
                        .append("，步行 ").append(vt.timeMinutes).append(" 分钟")
                        .append(if (vt.securityCheck) "需安检" else "").append("；")
                } else if (station == vt.stationB) {
                    vtBuilder.append("出站换乘自 ").append(vt.stationA)
                        .append("，步行 ").append(vt.timeMinutes).append(" 分钟")
                        .append(if (vt.securityCheck) "需安检" else "").append("；")
                }
            }
            if (vtBuilder.isNotEmpty()) {
                tvVirtualTransfer?.text = "" + vtBuilder.toString()
            }
        }

        // ========== 无障碍设施 ==========
        // 按类别 · 区域 · 线路/位置逐条列出。以前这里每个站都硬凑一句
        // 卫生间——因为那时候压根没有设施数据；现在有就照实列，没有就说没有。
        val stInfo = if (stationIndex != null && stationIndex.containsKey(station))
            stationIndex[station] else null
        val fac: StationFacilities? = stInfo?.accessibility
        if (fac == null || fac.isEmpty()) {
            tvFacilities?.text = "暂无收录\n" +
                    "该站设施位置未收录，可询问车站客服中心或查看站内导向标识"
        } else {
            val sb = StringBuilder()
            appendFacilityGroup(sb, "卫生间", fac.toilets, "normal")
            appendFacilityGroup(sb, "无障碍卫生间", fac.toilets, "accessible")
            appendFacilityGroup(sb, "第三卫生间", fac.toilets, "third")
            appendFacilityGroup(sb, "母婴室", fac.nursing, null)
            appendFacilityGroup(sb, "无障碍电梯", fac.elevators, null)
            appendFacilityGroup(sb, "坡道", fac.ramps, null)
            appendFacilityGroup(sb, "招援/求助", fac.helpPoints, null)
            appendFacilityGroup(sb, "其他设施", fac.extras, null)

            if ("available" == fac.tactilePaving) {
                sb.append("盲道｜全站公共区域铺设\n")
            } else if ("partial" == fac.tactilePaving) {
                sb.append("盲道｜仅部分区域铺设\n")
            }

            val source = fac.source
            val updated = fac.updated
            if (source != null && source.isNotEmpty()) {
                sb.append("— 数据来源：").append(source)
                if (updated != null && updated.isNotEmpty()) {
                    sb.append("（").append(updated).append("）")
                }
            } else {
                val last = sb.length - 1
                if (last >= 0 && sb[last] == '\n') {
                    sb.setLength(last)
                }
            }
            tvFacilities?.text = sb.toString()
        }

        // ========== 收藏信息 ==========
        val favoriteRouteManager = FavoriteRouteManager(this)
        val favoriteRoutes = favoriteRouteManager.loadRoutes()
        var asStart = 0
        var asEnd = 0
        val favLabels = StringBuilder()
        val currentCity = cache.keyCity
        for (route in favoriteRoutes) {
            if (currentCity != route.keyCity) continue
            if (station == route.start) {
                asStart++
                if (favLabels.isNotEmpty()) favLabels.append("；")
                favLabels.append(route.start).append(" → ").append(route.end)
            }
            if (station == route.end) {
                asEnd++
                if (favLabels.isNotEmpty()) favLabels.append("；")
                favLabels.append(route.start).append(" → ").append(route.end)
            }
        }
        if (asStart > 0 || asEnd > 0) {
            tvFavoriteInfo?.text = "作为起点 " + asStart + " 次，作为终点 " + asEnd + " 次" +
                    (if (favLabels.isNotEmpty()) "（" + favLabels + "）" else "")
        } else {
            tvFavoriteInfo?.text = "无"
        }

        // ========== 打卡信息 ==========
        val checkInManager = CheckInManager(this)
        val allCheckIns = checkInManager.loadRecords()
        val stationCheckIns = ArrayList<CheckInRecord>()
        for (record in allCheckIns) {
            val recordCity = if (TextUtils.isEmpty(record.city)) currentCity else record.city
            if (recordCity == currentCity && station == record.station) {
                stationCheckIns.add(record)
            }
        }
        val checkInContainer = stationCheckInContainer ?: return
        checkInContainer.removeAllViews()
        if (stationCheckIns.isEmpty()) {
            tvCheckInTitle?.text = "无"
        } else {
            tvCheckInTitle?.text = "" + stationCheckIns.size + " 条"
            val inflater = LayoutInflater.from(this)
            for (record in stationCheckIns) {
                val item = inflater.inflate(R.layout.item_checkin_record, checkInContainer, false)

                val tvCity = item.findViewById<TextView>(R.id.tvCheckInCity)
                val tvName = item.findViewById<TextView>(R.id.tvStationName)
                val tvTime = item.findViewById<TextView>(R.id.tvCheckInTime)
                val tvDate = item.findViewById<TextView>(R.id.tvCheckInDate)
                val tvNote = item.findViewById<TextView>(R.id.tvCheckInNote)
                val ivImage = item.findViewById<ImageView>(R.id.ivCheckInImage)
                val btnEdit = item.findViewById<TextView>(R.id.btnEdit)
                val btnDelete = item.findViewById<TextView>(R.id.btnDelete)

                val city = if (TextUtils.isEmpty(record.city)) currentCity else record.city
                tvCity?.text = "" + city
                tvName?.text = record.station
                tvTime?.text = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(Date(record.timestamp))

                if (!TextUtils.isEmpty(record.date)) {
                    tvDate?.visibility = View.VISIBLE
                    tvDate?.text = "" + record.date
                } else {
                    tvDate?.visibility = View.GONE
                }
                val note = record.note
                if (!TextUtils.isEmpty(note)) {
                    tvNote?.visibility = View.VISIBLE
                    val shortNote = if (note!!.length > 15) note.substring(0, 15) + "..." else note
                    tvNote?.text = "" + shortNote
                } else {
                    tvNote?.visibility = View.GONE
                }

                if (record.images != null && record.images.isNotEmpty()) {
                    val bitmap: Bitmap? = ImageUtils.decodeBase64(record.images[0])
                    if (bitmap != null) {
                        ivImage?.setImageBitmap(bitmap)
                        ivImage?.visibility = View.VISIBLE
                    }
                } else {
                    ivImage?.visibility = View.GONE
                }

                btnEdit?.visibility = View.GONE
                btnDelete?.visibility = View.GONE
                checkInContainer.addView(item)
            }
        }

        // 站点名称
        if (station.isEmpty()) {
            stationName?.text = "请输入站点名称"
        } else {
            stationName?.text = station
        }

        setupStationLinks(station, cache)

        emptyHint?.visibility = View.GONE
        infoContainer?.visibility = View.VISIBLE
    }

    // ---------- 辅助方法 ----------
    // ========== 参数类型修改为 Map<String, Line> ==========
    /**
     * 获取线路显示名（跨城带城市前缀）。
     *
     * @param lineId 线路id 参数
     * @param linesObj 线路obj 参数
     * @param keyCity 键城市 参数
     * @return 结果字符串
     */
    private fun getLineDisplayName(lineId: String, linesObj: Map<String, Line>?, keyCity: String?): String {
        if (linesObj == null) return lineId
        val line = linesObj[lineId] ?: return lineId
        val lineCity = line.city
        val city = lineCity ?: keyCity
        val lineName = line.name
        val name = lineName ?: lineId
        return if (city == keyCity || name.startsWith(city ?: "")) name else city + name
    }

    // ========== 参数类型修改为 Map<String, Line> ==========
    /**
     * 获取线路颜色（引用 QQ 色板资源）。
     *
     * @param lineId 线路id 参数
     * @param linesObj 线路obj 参数
     * @return 计算得到的整数值
     */
    private fun getLineColor(lineId: String, linesObj: Map<String, Line>?): Int {
        if (linesObj == null) return resources.getColor(R.color.qq_muted)
        val line = linesObj[lineId] ?: return resources.getColor(R.color.qq_muted)
        var colorStr = line.color ?: "#999999"
        if (!colorStr.startsWith("#")) colorStr = "#$colorStr"
        return try {
            Color.parseColor(colorStr)
        } catch (e: Exception) {
            /**
             * 获取resources。
             *
             * @return 处理结果
             */
            resources.getColor(R.color.qq_muted)
        }
    }

    /**
     * 翻译状态。
     *
     * @param status 状态 参数
     * @return 结果字符串
     */
    private fun translateStatus(status: String?): String {
        if (status == null) return "未知"
        return when (status) {
            "operating" -> "运营中"
            "pending" -> "暂缓"
            "out_station" -> "出站换乘"
            else -> status
        }
    }

    /**
     * 创建线路标签。
     *
     * @param color 颜色
     * @param text 文本
     * @return TextView 实例
     */
    private fun createLineTag(color: Int, text: String): TextView {
        val tag = TextView(this)
        tag.text = text
        tag.setTextColor(
            if (isColorBright(color)) resources.getColor(R.color.qq_text)
            else resources.getColor(R.color.white))
        tag.setTextSize(12f)
        tag.setPadding(16, 4, 16, 4)
        tag.background = createRoundedBackground(color)
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.marginEnd = 8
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
        drawable.cornerRadius = 8f
        drawable.setColor(color)
        return drawable
    }

    /**
     * 判断颜色bright是否成立。
     *
     * @param color 颜色
     * @return 是否满足条件
     */
    private fun isColorBright(color: Int): Boolean {
        val brightness = (0.299 * Color.red(color) + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255
        return brightness > 0.5
    }

    /** 站点资料链接：优先展示数据里的百科词条，没有时用城市+站名搜索页兜底。 */
    private fun setupStationLinks(station: String, cache: DataCache) {
        val linkContainer = stationLinkContainer ?: return
        val linkCard = stationLinkCard ?: return
        linkContainer.removeAllViews()
        if (TextUtils.isEmpty(station)) {
            linkCard.visibility = View.GONE
            return
        }

        val stationIndex = cache.stationIndex
        val info: Station? = if (stationIndex != null) stationIndex[station] else null
        val sources = ArrayList<String>()
        val infoLinks = info?.link
        if (infoLinks != null) {
            sources.addAll(infoLinks)
        }

        val infoCity = info?.city
        val city = if (info != null && !TextUtils.isEmpty(infoCity)) infoCity else cache.keyCity
        val fullName = if (station.endsWith("站")) station else station + "站"
        val cityStr = city ?: ""
        val query = if (TextUtils.isEmpty(city) || fullName.startsWith(cityStr))
            fullName else city + fullName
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

        addStationLink("维基百科 · 站点资料", wikiArticle ?: wikipedia)
        addStationLink("百度百科 · 站点资料", baiduArticle ?: baidu)
        for (uri in others) addStationLink(uri.host ?: "", uri)
        linkCard.visibility = View.VISIBLE
    }

    /**
     * 添加站点link。
     *
     * @param label 标签 参数
     * @param uri 地址
     */
    private fun addStationLink(label: String, uri: Uri) {
        val linkContainer = stationLinkContainer ?: return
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

    /**
     * 显示为空提示。
     */
    private fun showEmptyHint() {
        stationName?.text = "站点名称"
        stationCoord?.text = "经度：无  纬度：无"
        stationLinesContainer?.removeAllViews()
        stationTransfersContainer?.removeAllViews()
        stationStatus?.text = "无"
        tvVirtualTransfer?.text = "无"
        tvFacilities?.text = "无"
        tvFavoriteInfo?.text = "无"
        tvCheckInTitle?.text = "无"
        stationCheckInContainer?.removeAllViews()
        stationLinkContainer?.removeAllViews()
        stationLinkCard?.visibility = View.GONE
        emptyHint?.visibility = View.VISIBLE
        infoContainer?.visibility = View.VISIBLE
    }

    // ========== 无障碍设施渲染辅助 ==========

    /**
     * 输出一类设施，一条一行：{@code 类别｜区域｜线路 位置}。
     *
     * @param kindFilter 非空时只输出 {@code kind} 匹配的条目（卫生间分普通/无障碍/第三）
     */
    private fun appendFacilityGroup(
        sb: StringBuilder,
        label: String,
        items: List<StationFacilityItem>?,
        kindFilter: String?
    ) {
        if (items == null || items.isEmpty()) {
            return
        }
        var printedHeader = false
        for (item in items) {
            if (kindFilter != null && kindFilter != item.kind) {
                continue
            }
            if (!printedHeader) {
                sb.append(label)
                printedHeader = true
            }
            sb.append('\n').append("　· ")
            val area = areaLabel(item.area)
            if (area != null) {
                sb.append(area).append("　")
            }
            val where = buildWhere(item)
            sb.append(where)
            val note = item.note
            if (note != null && note.isNotEmpty()) {
                sb.append("（").append(note).append("）")
            }
        }
        if (printedHeader) {
            sb.append('\n')
        }
    }

    /** 把线路 + 位置拼成一句；电梯补上起点↔终点。 */
    private fun buildWhere(item: StationFacilityItem): String {
        val sb = StringBuilder()
        val itemLine = item.line
        if (itemLine != null && itemLine.isNotEmpty()) {
            sb.append(itemLine).append(' ')
        }
        val itemName = item.name
        if (itemName != null && itemName.isNotEmpty()) {
            sb.append(itemName).append(' ')
        }
        val where = item.where
        if (where != null) {
            sb.append(where)
        }
        // 官网原文里已经写了（自助）、站厅-站台的，别再补一遍
        val raw = where ?: ""
        val rawHasDirection = raw.contains("↔") || raw.contains("-") || raw.contains("—")
                || raw.contains("至") || raw.contains("到")
        val from = scopeLabel(item.from)
        val to = scopeLabel(item.to)
        if (!rawHasDirection && from != null && to != null) {
            sb.append("（").append(from).append("↔").append(to).append("）")
        } else if (!rawHasDirection && item.scope != null) {
            sb.append("（").append(scopeLabelOf(item.scope)).append("）")
        }
        if (!raw.contains("自助")) {
            if (java.lang.Boolean.TRUE.equals(item.selfService)) {
                sb.append(" 自助")
            } else if (java.lang.Boolean.FALSE.equals(item.selfService)) {
                sb.append(" 需联系站务")
            }
        }
        return sb.toString().trim()
    }

    /**
     * area标签。
     *
     * @param area area 参数
     * @return 结果字符串
     */
    private fun areaLabel(area: String?): String? {
        if (area == null) {
            return null
        }
        return when (area) {
            "paid" -> "付费区内"
            "unpaid" -> "付费区外"
            "outside" -> "车站外"
            "mixed" -> "付费区内外"
            else -> null
        }
    }

    /**
     * scope标签。
     *
     * @param scope scope 参数
     * @return 结果字符串
     */
    private fun scopeLabel(scope: String?): String? {
        if (scope == null) {
            return null
        }
        return when (scope) {
            "street" -> "地面"
            "concourse" -> "站厅"
            "platform" -> "站台"
            "entrance" -> "出入口"
            else -> null
        }
    }

    /**
     * scope标签的。
     *
     * @param scope scope 参数
     * @return 结果字符串
     */
    private fun scopeLabelOf(scope: String?): String? {
        val label = scopeLabel(scope)
        return label ?: scope
    }
}
