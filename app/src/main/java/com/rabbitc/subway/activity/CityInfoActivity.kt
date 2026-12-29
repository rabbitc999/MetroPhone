package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Layout
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.core.content.ContextCompat
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.LineLegendAdapter
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.LineLegendItem
import com.rabbitc.subway.data.NetworkMileage
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.data.json.OperatorCompany
import com.rabbitc.subway.data.parse.FareSegment
import com.rabbitc.subway.data.parse.FareSystemRule
import com.rabbitc.subway.data.parse.LinearExtension
import com.rabbitc.subway.data.parse.SpecialLineRule
import com.rabbitc.subway.data.parse.Surcharge
import com.rabbitc.subway.utils.AppDrawer
import com.rabbitc.subway.utils.BottomNavHelper
import com.rabbitc.subway.utils.LegendBuilder
import com.rabbitc.subway.utils.WidgetUtils
import com.rabbitc.subway.widget.DragTipView
import com.rabbitc.subway.widget.LegendListView
import com.rabbitc.subway.widget.StartEndBar
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Locale

/**
 * 城市信息页面：展示城市基本信息、票价表、线路列表（图例）。
 */
class CityInfoActivity : BaseActivity() {

    // ---------- 视图 ----------
    private var tvCityName: TextView? = null
    private var tvVersion: TextView? = null
    private var tvUpdateDate: TextView? = null
    private var tvTotalMileage: TextView? = null
    private var tvFutureMileage: TextView? = null
    private var tvOperators: TextView? = null
    private var tvCurrentLineSummary: TextView? = null
    private var tvFutureLineSummary: TextView? = null
    private var cityFutureRow: View? = null
    private var futureLineSection: View? = null
    private var priceTable: LinearLayout? = null
    private var lineListView: LegendListView? = null
    private var futureLineListView: LegendListView? = null

    // ---------- 数据 ----------
    private val legendItems: MutableList<LineLegendItem> = ArrayList()
    private val futureLegendItems: MutableList<LineLegendItem> = ArrayList()
    private var legendAdapter: LineLegendAdapter? = null
    private var futureLegendAdapter: LineLegendAdapter? = null
    private var startStation: String? = null
    private var endStation: String? = null
    private var startEndBar: StartEndBar? = null
    /** 有路线时浮在页面上的 Tip 球；点击提示本次查询的起终点。 */
    private var tipBubble: DragTipView? = null

    // ---------- 生命周期 ----------

    /**
     * 数据就绪后加载并展示城市综合信息。
     *
     * <p>依次执行以下展示：
     * <ol>
     *   <li><b>基本信息</b>：城市名称、文件版本、更新日期、现在与未来两套总里程</li>
     *   <li><b>票价表</b>：分段计价规则、线性扩展规则和特殊线路计价规则</li>
     *   <li><b>线路列表</b>：按时间轴拆成现有线路和规划线路两段，支持点击跳转到 {@link DirectionInfoActivity}</li>
     * </ol>
     *
     * @param savedInstanceState 保存的实例状态
     */
    override fun onDataReady(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_city_info)

        // 右滑抽屉与查询页共用同一份 include_drawer_panel 布局与绑定逻辑
        AppDrawer.bind(this)

        initViews()
        restoreIntentState()
        displayCityInfo()
        displayPriceTable()
        displayLineList()
    }

    /**
     * 处理从线路详情页返回的结果。
     *
     * <p>当用户在 {@link DirectionInfoActivity} 中设置了新的起终点后，
     * 回传结果更新当前页面的起终点显示。
     *
     * @param requestCode 请求码
     * @param resultCode  结果码
     * @param data        返回的 Intent 数据
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_LINE_DETAIL && resultCode == RESULT_OK && data != null) {
            val newStart = data.getStringExtra("start_station")
            val newEnd = data.getStringExtra("end_station")
            if (newStart != null) startStation = newStart
            if (newEnd != null) endStation = newEnd
            updateStartEndDisplay()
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
        tvCityName = findViewById(R.id.cityName)
        tvVersion = findViewById(R.id.cityVersion)
        tvUpdateDate = findViewById(R.id.cityUpdateDate)
        tvTotalMileage = findViewById(R.id.cityTotalMileage)
        priceTable = findViewById(R.id.cityPriceTable)
        lineListView = findViewById(R.id.legendListView)
        tvFutureMileage = findViewById(R.id.cityFutureMileage)
        cityFutureRow = findViewById(R.id.cityFutureRow)
        tvOperators = findViewById(R.id.cityOperators)
        tvCurrentLineSummary = findViewById(R.id.currentLineSummary)
        tvFutureLineSummary = findViewById(R.id.futureLineSummary)
        futureLineSection = findViewById(R.id.futureLineSection)
        futureLineListView = findViewById(R.id.futureLegendListView)
        legendAdapter = LineLegendAdapter(this, legendItems)
        lineListView!!.adapter = legendAdapter
        futureLegendAdapter = LineLegendAdapter(this, futureLegendItems)
        futureLineListView!!.adapter = futureLegendAdapter
        startEndBar = findViewById(R.id.startEndBar)
        startEndBar!!.setOnStartEndClickListener { finish() }
        // 起终点行取消，改为可拖动的悬浮 Tip（与线路详情页一致）：
        // 起终点行只在 StartEndBar 内部显示，这里从不写值，所以它始终是隐藏的
        tipBubble = findViewById(R.id.tipBubble)
        tipBubble!!.setOnTipClickListener { showStartEndTip() }

        // 底栏第三个 tab 就是本页；作为顶层页进来时去掉标题栏的返回箭头
        BottomNavHelper.attach(this, R.id.nav_city)
        if (intent.getBooleanExtra(EXTRA_AS_TAB, false)) {
            startEndBar!!.showBackButton(false)
        }
    }

    /**
     * 从 Intent 恢复表单状态。
     */
    private fun restoreIntentState() {
        startStation = intent.getStringExtra("start_station")
        endStation = intent.getStringExtra("end_station")
        updateStartEndDisplay()
    }

    // ---------- 显示城市基本信息 ----------
    /**
     * 展示城市信息。
     */
    @SuppressLint("SetTextI18n")
    private fun displayCityInfo() {
        val cache = DataCache.getInstance()
        val city = cache.keyCity
        val version = cache.version
        val updateDate = cache.updateDate

        // 同一物理区间在城市路网里程中只计一次。
        val metroData: MetroData? = cache.metroData
        val totalFuture = NetworkMileage.total(metroData, true)
        val totalCurrent = NetworkMileage.total(metroData, false)

        // 未来里程无法统计时（数据缺失为 0，或与当前里程一致）不显示该瓷片
        val hasFuture = totalFuture > 0 && Math.abs(totalFuture - totalCurrent) > 1e-3

        val mileageFutureStr = String.format(Locale.CHINA, "%.1f km", totalFuture)
        val mileageStr = String.format(Locale.CHINA, "%.1f km", totalCurrent)

        tvCityName!!.text = "" + (if (TextUtils.isEmpty(city)) "未知" else city)
        tvVersion!!.text = "" + (if (TextUtils.isEmpty(version)) "未知" else version)
        tvUpdateDate!!.text = "" + (if (TextUtils.isEmpty(updateDate)) "未知" else updateDate)
        val companies = metroData?.operatorCompanies
        if (companies != null && !companies.isEmpty()) {
            val names = ArrayList<String>()
            for (company: OperatorCompany in companies) {
                val name = company.Name
                if (!TextUtils.isEmpty(name)) names.add(name!!)
            }
            tvOperators!!.text = "" + (if (names.isEmpty()) "暂无数据" else TextUtils.join("、", names))
        } else {
            tvOperators!!.text = "暂无数据"
        }

        tvTotalMileage!!.text = "" + mileageStr
        if (hasFuture) {
            cityFutureRow!!.visibility = View.VISIBLE
            tvFutureMileage!!.text = "" + mileageFutureStr
        } else {
            // 整行隐藏：只隐藏值会留下未来总里程空瓷片和一行空白
            cityFutureRow!!.visibility = View.GONE
        }
    }

    // ---------- 显示票价表 ----------
    /**
     * 渲染票价表。
     *
     * <p>行用 {@link LinearLayout} 而不是 {@code TableLayout}：表里既有里程区间 → 票价
     * 这种短值，也有0~6 km 3 元 · 6~12 km 4 元 … 这种整句长值。TableLayout 的
     * {@code stretchColumns} 遇到长文本不会收缩，会把值列顶出卡片外；换成横向 LinearLayout、
     * 值列 weight=1 后，长值只在右列内换行，标签列永远保持自然宽度。</p>
     */
    private fun displayPriceTable() {
        if (priceTable == null) return
        priceTable!!.removeAllViews()

        val cache = DataCache.getInstance()

        addSectionTitle("分段计价")
        addHeaderRow("里程区间(km)", "票价(元)")

        // ========== 分段规则 ==========
        val segments = cache.fareSegments
        var hasData = false
        var rowIndex = 0

        if (segments != null && !segments.isEmpty()) {
            for (fs: FareSegment in segments) {
                val range = String.format(Locale.US, "%.0f ~ %.0f", fs.rangeStart, fs.rangeEnd)
                val fare = String.format(Locale.US, "%.1f 元", fs.fare)
                addRuleRow(range, fare, rowIndex++ % 2 == 0)
                hasData = true
            }
        }

        // ========== 线性扩展 ==========
        val le: LinearExtension? = cache.linearExtension
        if (le != null && le.threshold > 0) {
            addRuleRow("> " + le.threshold.toInt() + " km",
                String.format(Locale.US, "附加部分每公里 %.2f 元", le.ratePerKm),
                rowIndex++ % 2 == 0)
            hasData = true
        }

        if (!hasData) {
            addRuleRow("暂无分段规则", "\u2014", true)
        }

        // ========== 特殊线路 ==========
        val specials = cache.specialLineRules
        if (specials != null && !specials.isEmpty()) {

            addSectionTitle("特殊线路")
            addHeaderRow("线路名称", "计价规则")

            val lineNameMap = cache.lineNameMap
            // 同一条线路可能有多条规则（分段加价、双向各一条），表格里按线路合并成一行，
            // 否则北京大兴机场线会出现 3 行一模一样的大兴机场线。
            val byLine: MutableMap<String, MutableList<SpecialLineRule>> = LinkedHashMap()
            for (r: SpecialLineRule in specials) {
                byLine.getOrPut(r.lineId.orEmpty()) { ArrayList() }.add(r)
            }
            var specialIndex = 0
            for (entry in byLine.entries) {
                var displayName = lineNameMap?.get(entry.key) ?: entry.key
                if (TextUtils.isEmpty(displayName)) displayName = entry.key
                addRuleRow(displayName, getFareInfo(entry.value), specialIndex++ % 2 == 0)
            }
        }

        // ========== 计价系统 ==========
        appendFareSystems(cache)
    }

    /**
     * 追加计价系统区块。
     *
     * <p>1.1.0 起一个城市里可以并存多套互不相通的票价体系：城市轨道按里程阶梯、
     * 市郊铁路用另一张低价表、城际按起步价 + 每公里、有轨电车一票制。
     * 上面那张表只讲根级 {@code price.segments}（地铁那套），这里把
     * {@code price.systems[]} 逐套摊开：计价方式、参数、阶梯、取整、是否合并，
     * 以及哪些线路归它管（{@code lines[].fare_system} 反查）。</p>
     */
    private fun appendFareSystems(cache: DataCache) {
        val systems = cache.fareSystems
        if (systems == null || systems.isEmpty()) return

        val others = ArrayList<FareSystemRule>()
        for (s: FareSystemRule in systems.values) {
            if (s != null && "metro" != s.id) others.add(s)
        }
        // 只有地铁一套阶梯时，上面的分段计价表已经说完了，不用再开一节
        if (others.isEmpty()) return

        val lineNameMap = cache.lineNameMap
        val sysByLine = cache.lineFareSystemMap

        // 反查系统 → 线路名，顺带统计没写 fare_system 的线路（它们都算地铁）
        val linesBySystem: MutableMap<String, MutableList<String>> = LinkedHashMap()
        var assigned = 0
        if (sysByLine != null) {
            for (e in sysByLine.entries) {
                var sid = if (TextUtils.isEmpty(e.value)) "metro" else e.value
                if (!systems.containsKey(sid)) sid = "metro"   // 引用了不存在的系统，按地铁兜底
                var nm = if (lineNameMap != null) lineNameMap[e.key] else null
                if (TextUtils.isEmpty(nm)) nm = e.key
                linesBySystem.getOrPut(sid) { ArrayList() }.add(nm!!)
                assigned++
            }
        }
        val totalLines = lineNameMap?.size ?: assigned
        val metroExtra = Math.max(0, totalLines - assigned)

        addSectionTitle("计价系统")
        addHeaderRow("项目", "规则")

        // 地铁那套就是上面的分段计价表，这里只说明它管哪些线路
        val metro = systems["metro"]
        val metroName = metro?.name
        addSubTitleRow(if (TextUtils.isEmpty(metroName)) "城市轨道交通" else metroName!!)
        var i = 0
        addRuleRow("计价方式", "里程阶梯，见上方分段计价", i++ % 2 == 0)
        addRuleRow("合并计价", "全网合并计费", i++ % 2 == 0)
        val metroLines = linesBySystem["metro"]
        val metroCount = (metroLines?.size ?: 0) + metroExtra
        addRuleRow("适用线路", "其余 " + metroCount + " 条线路", i++ % 2 == 0)

        for (s: FareSystemRule in others) {
            addSubTitleRow(if (TextUtils.isEmpty(s.name)) s.id ?: "" else s.name!!)
            i = 0
            val mode = s.mode ?: "ladder"
            if ("perKm" == mode) {
                val baseFare = s.baseFare
                addRuleRow("计价方式", "起步价 + 每公里单价", i++ % 2 == 0)
                addRuleRow("起步价", if (baseFare != null && baseFare > 0)
                    numStr(baseFare) + " 元" else "无", i++ % 2 == 0)
                addRuleRow("每公里", numStr(s.ratePerKm) + " 元", i++ % 2 == 0)
                if (s.minFare != null) {
                    addRuleRow("最低票价", numStr(s.minFare) + " 元", i++ % 2 == 0)
                }
            } else if ("flat" == mode) {
                addRuleRow("计价方式", "一票制，不分里程", i++ % 2 == 0)
                addRuleRow("单程票价", numStr(s.baseFare) + " 元", i++ % 2 == 0)
            } else {
                addRuleRow("计价方式", "里程阶梯", i++ % 2 == 0)
                val seg = segmentSummary(s.segments)
                addRuleRow("里程阶梯", if (seg != null) seg else "沿用城市轨道的分段计价表", i++ % 2 == 0)
                val ext = s.linearExtension
                if (ext != null && ext.threshold > 0) {
                    addRuleRow("阶梯延伸", numStr(ext.threshold) + " km 以上每公里 "
                            + numStr(ext.ratePerKm) + " 元", i++ % 2 == 0)
                }
                if (s.minFare != null) {
                    addRuleRow("最低票价", numStr(s.minFare) + " 元", i++ % 2 == 0)
                }
            }
            if (s.roundTo != null) {
                addRuleRow("取整", if (s.roundTo == 0) "按元取整" else "保留 " + s.roundTo + " 位小数",
                    i++ % 2 == 0)
            }
            addRuleRow("合并计价", if (s.combine) "同系统内连续乘车合并" else "按线路单独计费",
                i++ % 2 == 0)
            val names = linesBySystem[s.id.orEmpty()]
            addRuleRow("适用线路",
                if (names == null || names.isEmpty()) "暂无线路使用" else TextUtils.join("、", names),
                i++ % 2 == 0)
            if (!TextUtils.isEmpty(s.note)) {
                addRuleRow("说明", s.note ?: "", i++ % 2 == 0)
            }
        }

        addRuleRow("跨系统", if (cache.isMergeAcrossSystems)
            "合并计费，跨系统里程连续累计"
        else "不合并，每换一套系统重新收一次起步价", true)
    }

    // ========== 表格行构造 ==========

    /** 区块标题：16sp 加粗 */
    private fun addSectionTitle(text: String?) {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(16f)
        tv.setTextColor(ContextCompat.getColor(this, R.color.qq_text))
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.setPadding(0, dp(16), 0, dp(8))
        priceTable!!.addView(tv)
    }

    /** 二级标题：某个计价系统的名字 */
    private fun addSubTitleRow(text: String?) {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(15f)
        tv.setTextColor(ContextCompat.getColor(this, R.color.qq_blue_dark))
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.setPadding(0, dp(14), 0, dp(4))
        priceTable!!.addView(tv)
    }

    /** 表头行：蓝底，左标签右数值 */
    private fun addHeaderRow(col1: String?, col2: String?) {
        addTwoColRow(col1, col2, ContextCompat.getColor(this, R.color.qq_blue_soft), true)
    }

    /** 数据行：斑马纹，短的价格值加粗 */
    private fun addRuleRow(label: String?, value: String?, isEven: Boolean) {
        val bg = if (isEven) ContextCompat.getColor(this, R.color.qq_field)
        else ContextCompat.getColor(this, R.color.white)
        addTwoColRow(label, value, bg, false)
    }

    /**
     * 两列行：标签左对齐、值右对齐。
     *
     * <p>值列 {@code weight=1}（宽度 0dp）吃掉剩余宽度，因此长值只在右列内换行，
     * 标签列始终是自然宽度，不会被压成一列单字。</p>
     */
    private fun addTwoColRow(label: String?, value: String?, bgColor: Int, header: Boolean) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        row.setBackgroundColor(bgColor)

        val tv1 = TextView(this)
        tv1.text = label
        tv1.setTextSize(14f)
        tv1.setTextColor(ContextCompat.getColor(this,
            if (header) R.color.qq_blue_dark else R.color.qq_muted))
        tv1.setPadding(dp(16), dp(10), dp(8), dp(10))
        tv1.gravity = Gravity.START
        row.addView(tv1)

        val tv2 = TextView(this)
        tv2.text = value
        tv2.setTextSize(14f)
        tv2.setTextColor(ContextCompat.getColor(this,
            if (header) R.color.qq_blue_dark else R.color.qq_text))
        tv2.setPadding(dp(8), dp(10), dp(16), dp(10))
        tv2.gravity = Gravity.END
        tv2.setLineSpacing(dp(3).toFloat(), 1f)
        // 均衡断行：右对齐的长句不会被拆出价这种一两个字的末行
        tv2.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
        // 只给短的价格值加粗，长句（阶梯串、说明）加粗会糊成一片
        if (!header && value != null && value.length <= 10
            && (value.contains("元") || value.contains("+"))) {
            tv2.typeface = Typeface.DEFAULT_BOLD
        }
        val lp = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(tv2, lp)

        priceTable!!.addView(row)
    }

    /**
     * 把 dp 密度无关尺寸换算为屏幕像素。
     *
     * @param v v 参数
     * @return 计算得到的整数值
     */
    private fun dp(v: Int): Int {
        return Math.round(v * resources.displayMetrics.density)
    }

    // ---------- 显示线路列表（图例） ----------
    /**
     * 线路列表按时间轴拆成两段：现有线路用不含未来方向的里程，规划线路用
     * 未来仍存在的里程。两段都不跟随设置页的全局未来模式，避免同一页面
     * 里的总里程瓷片与线路列表口径不一致。
     */
    private fun displayLineList() {
        val cache = DataCache.getInstance()

        legendItems.clear()
        legendItems.addAll(LegendBuilder.buildLegendItems(cache, false, false))
        markFutureChanges(cache, legendItems)
        legendAdapter!!.notifyDataSetChanged()
        bindLegendClicks(lineListView!!, legendItems)
        tvCurrentLineSummary!!.text = "共 " + legendItems.size + " 条"

        futureLegendItems.clear()
        futureLegendItems.addAll(LegendBuilder.buildLegendItems(cache, false, true))
        // 未来时间轴包含所有尚未撤销的线路，这里只留现在完全没有里程的纯规划线路；
        // 未来会延长/缩短的现有线路留在上一段，用标签说明变化。
        futureLegendItems.removeAll { item -> LegendBuilder.hasCurrentLength(cache, item.lineId.orEmpty()) }
        futureLegendAdapter!!.notifyDataSetChanged()
        bindLegendClicks(futureLineListView!!, futureLegendItems)
        val hasFuture = !futureLegendItems.isEmpty()
        futureLineSection!!.visibility = if (hasFuture) View.VISIBLE else View.GONE
        tvFutureLineSummary!!.text = "共 " + futureLegendItems.size + " 条"

        // 关键：强制重新测量 ListView 高度，使其完全展开
        WidgetUtils.setListViewHeightBasedOnChildren(lineListView!!)
        if (hasFuture) WidgetUtils.setListViewHeightBasedOnChildren(futureLineListView!!)
    }

    /** 两个列表共用同一套点击/长按跳转线路详情的行为。 */
    private fun bindLegendClicks(view: LegendListView, items: MutableList<LineLegendItem>) {
        view.setItems(items)
        view.setOnItemSelectedListener(object : LegendListView.OnItemSelectedListener {
            override fun onItemSelected(item: LineLegendItem) {
                openStationLineDetailActivity(item)
            }
        })
        view.setOnItemLongClickListener(object : LegendListView.OnItemLongClickListener {
            override fun onItemLongClick(item: LineLegendItem) {
                openStationLineDetailActivity(item)
            }
        })
    }

    /**
     * 打开站点线路详情页。
     *
     * @param item 列表项
     */
    private fun openStationLineDetailActivity(item: LineLegendItem) {
        val intent = Intent(this, DirectionInfoActivity::class.java)
        intent.putExtra(DirectionInfoActivity.EXTRA_LINE_ID, item.lineId)
        // 起终点直接取本页字段（StartEndBar 那一行已不显示，不能从控件里读）
        if (!TextUtils.isEmpty(startStation)) intent.putExtra("start_station", startStation)
        if (!TextUtils.isEmpty(endStation)) intent.putExtra("end_station", endStation)
        startActivityForResult(intent, REQUEST_LINE_DETAIL)
    }

    // ---------- 更新起终点显示 ----------
    /** 起终点不再占一整行：有路线时露出悬浮 Tip，无路线时连球都不出现。 */
    private fun updateStartEndDisplay() {
        val hasRoute = !TextUtils.isEmpty(startStation) || !TextUtils.isEmpty(endStation)
        tipBubble!!.visibility = if (hasRoute) View.VISIBLE else View.GONE
    }

    /** 点击悬浮球时的 Toast：起点 / 终点（哪端没设置就不提哪端）。 */
    private fun showStartEndTip() {
        val message = when {
            !TextUtils.isEmpty(startStation) && !TextUtils.isEmpty(endStation) ->
                "$startStation → $endStation"
            !TextUtils.isEmpty(startStation) -> "起点：$startStation"
            !TextUtils.isEmpty(endStation) -> "终点：$endStation"
            else -> "尚未设置起终点"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        // ---------- 常量 ----------
        private const val REQUEST_LINE_DETAIL = 100

        /**
         * 从底栏进入（顶层页）的标记。
         * <p>
         * 作为底栏第三个 tab 时，本页没有上一页可回，标题栏不该出现返回箭头；
         * 从主界面抽屉（城市信息）进来时仍是二级页，保留返回箭头。
         * </p>
         */
        const val EXTRA_AS_TAB = "extra_as_tab"

        /** 票价数字去掉无意义的小数位：3.0 → 3，0.66 → 0.66 */
        @JvmStatic
        @NonNull
        private fun numStr(v: Double?): String {
            if (v == null) return "\u2014"
            return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString()
        }

        /** 把一套阶梯压成一行：0~6 km 3 元 · 6~12 km 4 元，尾端 999 视为以上 */
        @JvmStatic
        @NonNull
        private fun segmentSummary(segs: List<FareSegment>?): String {
            if (segs == null || segs.isEmpty()) return ""
            val sb = StringBuilder()
            for (s: FareSegment in segs) {
                if (sb.isNotEmpty()) sb.append(" · ")
                if (s.rangeEnd >= 900) {
                    sb.append(numStr(s.rangeStart)).append(" km 以上 ")
                        .append(numStr(s.fare)).append(" 元")
                } else {
                    sb.append(numStr(s.rangeStart)).append("~").append(numStr(s.rangeEnd))
                        .append(" km ").append(numStr(s.fare)).append(" 元")
                }
            }
            return sb.toString()
        }

        /**
         * 获取票价信息。
         *
         * @param rules 规则 参数
         * @return 结果字符串
         */
        @JvmStatic
        @NonNull
        private fun getFareInfo(rules: List<SpecialLineRule>): String {
            var wholeLine: Double? = null
            var maxSurcharge = 0.0
            var hasSurcharge = false
            for (r: SpecialLineRule in rules) {
                val all = r.all
                if (all != null) {
                    wholeLine = if (wholeLine == null) all else Math.max(wholeLine, all)
                }
                val surcharges = r.surcharge
                if (surcharges != null) {
                    for (sur: Surcharge in surcharges) {
                        hasSurcharge = true
                        if (sur.price > maxSurcharge) maxSurcharge = sur.price
                    }
                }
            }
            if (wholeLine != null) {
                return "全程 " + wholeLine + "元"
            }
            if (hasSurcharge) {
                return "基础+附加费(最高" + maxSurcharge + "元)"
            }
            return "未知"
        }

        /**
         * 现有线路里给会在未来变化的线路加标签：
         * 延长写未来延伸，缩短写未来缩减，整条撤销写未来撤销。
         * 只按线路级里程比较，共线区间在两套里程里同口径去重。
         */
        @JvmStatic
        private fun markFutureChanges(cache: DataCache, items: List<LineLegendItem>) {
            for (item: LineLegendItem in items) {
                val tag = LegendBuilder.futureChangeTag(cache, item.lineId.orEmpty())
                if (tag != null) (item.tags as MutableList<String>).add(tag)
            }
        }
    }
}
