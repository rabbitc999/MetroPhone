package com.rabbitc.subway.activity

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Nullable
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.TripHistory
import com.rabbitc.subway.utils.BottomNavHelper
import com.rabbitc.subway.utils.TripHistoryManager
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Date
import java.util.Locale

/**
 * 历史行程界面 — 展示路线查询的历史记录。
 *
 * <p>功能：</p>
 * <ul>
 *   <li>按时间倒序显示历史行程（起终点、时间、里程、耗时、换乘、票价）</li>
 *   <li>分页显示，每页 20 条，底部上一页 / 下一页翻页</li>
 *   <li>点击行程卡片可将起终点回填到主界面快速重新查询</li>
 *   <li>支持单条删除和一键清空</li>
 * </ul>
 *
 * @see TripHistoryManager
 */
class TripHistoryActivity : AppCompatActivity() {

    companion object {
        /** 回传起点站的 Intent 键 */
        const val EXTRA_RETURN_START = "return_start"
        /** 回传终点站的 Intent 键 */
        const val EXTRA_RETURN_END = "return_end"
        /** 回传查询模式的 Intent 键 */
        const val EXTRA_RETURN_MODE = "return_mode"
        /** 回传完整行程记录的 Intent 键 */
        const val EXTRA_RETURN_TRIP = "return_trip"

        /** 每页显示的历史行程条数。 */
        private const val PAGE_SIZE = 20

        /** 时间格式化 */
        private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }

    // ---------- 视图 ----------
    private lateinit var tvHistoryTitle: TextView
    private lateinit var searchInput: EditText
    private lateinit var historyContainer: LinearLayout
    private lateinit var tvEmptyHistory: TextView
    private lateinit var historyScroll: ScrollView
    private lateinit var pagerBar: View
    private lateinit var btnPrevPage: Button
    private lateinit var btnNextPage: Button
    private lateinit var tvPageIndicator: TextView

    // ---------- 数据 ----------
    private lateinit var historyManager: TripHistoryManager

    /** 当前页码，从 0 开始；筛选/删除后会被夹回有效范围。 */
    private var currentPage = 0

    /**
     * Activity/组件生命周期回调：创建时初始化视图、数据绑定与监听器。
     */
    override fun onCreate(@Nullable savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trip_history)

        historyManager = TripHistoryManager(this)
        historyManager.removeDuplicateRoutes()

        initViews()
        // 底栏第三个 tab 已让给城市详情，历史行程改成查询页的二级页（主界面抽屉进入），
        // 底栏因此高亮查询这一格，而不是留三个都不亮。
        BottomNavHelper.attach(this, R.id.nav_query)
        refreshHistoryList()
    }

    // ======================== 视图初始化 ========================

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        val btnClearAll: Button = findViewById(R.id.btnClearAll)
        tvHistoryTitle = findViewById(R.id.tvHistoryTitle)
        searchInput = findViewById(R.id.searchInput)
        historyContainer = findViewById(R.id.historyContainer)
        tvEmptyHistory = findViewById(R.id.tvEmptyHistory)
        historyScroll = findViewById(R.id.historyScroll)
        pagerBar = findViewById(R.id.pagerBar)
        btnPrevPage = findViewById(R.id.btnPrevPage)
        btnNextPage = findViewById(R.id.btnNextPage)
        tvPageIndicator = findViewById(R.id.tvPageIndicator)

        btnClearAll.setOnClickListener { confirmClearAll() }

        btnPrevPage.setOnClickListener { turnPage(-1) }
        btnNextPage.setOnClickListener { turnPage(1) }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // 关键字一变，结果集就变了，页码必须回到第一页，否则容易停在空页上
                currentPage = 0
                refreshHistoryList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    /**
     * 翻页：切到第 {@code delta} 页后重绘列表并回到顶部。
     *
     * @param delta 相对位移，-1 上一页，+1 下一页
     */
    private fun turnPage(delta: Int) {
        currentPage += delta
        refreshHistoryList()
        if (historyScroll != null) {
            historyScroll.scrollTo(0, 0)
        }
    }

    // ======================== 列表刷新 ========================

    /**
     * 刷新历史行程列表。
     */
    private fun refreshHistoryList() {
        val allRecords = historyManager.loadRecords()
        val currentCity = DataCache.getInstance().keyCity
        val query = searchInput.text.toString().trim().lowercase(Locale.getDefault())
        val records: MutableList<TripHistory> = ArrayList()
        for (record in allRecords) {
            if (!TextUtils.isEmpty(currentCity) && !TextUtils.isEmpty(record.city)
                && record.city != currentCity
            ) {
                continue
            }
            if (TextUtils.isEmpty(query)) {
                records.add(record)
            } else {
                val text = (record.routeText + " " + record.mode).lowercase(Locale.getDefault())
                if (text.contains(query)) records.add(record)
            }
        }
        historyContainer.removeAllViews()

        val totalPages = Math.max(1, (records.size + PAGE_SIZE - 1) / PAGE_SIZE)
        // 删掉最后一条、或改关键字把页数改小了，都要把页码夹回有效范围
        if (currentPage > totalPages - 1) currentPage = totalPages - 1
        if (currentPage < 0) currentPage = 0

        var countText = String.format(Locale.getDefault(), "共 %d 条行程", records.size)
        if (totalPages > 1) {
            countText += String.format(Locale.getDefault(), " · 每页 %d 条", PAGE_SIZE)
        }
        tvHistoryTitle.text = countText

        if (records.isEmpty()) {
            pagerBar.visibility = View.GONE
            tvEmptyHistory.visibility = View.VISIBLE
            return
        }
        tvEmptyHistory.visibility = View.GONE

        pagerBar.visibility = if (totalPages > 1) View.VISIBLE else View.GONE
        tvPageIndicator.text = String.format(
            Locale.getDefault(),
            "第 %d / %d 页", currentPage + 1, totalPages
        )
        btnPrevPage.isEnabled = currentPage > 0
        btnNextPage.isEnabled = currentPage < totalPages - 1

        val from = currentPage * PAGE_SIZE
        val to = Math.min(records.size, from + PAGE_SIZE)

        val inflater = LayoutInflater.from(this)
        for (i in from until to) {
            val record = records[i]
            val item = inflater.inflate(R.layout.item_trip_history, historyContainer, false)

            val tvRoute: TextView = item.findViewById(R.id.tvRoute)
            val tvTime: TextView = item.findViewById(R.id.tvTime)
            val tvDistance: TextView = item.findViewById(R.id.tvDistance)
            val tvTime2: TextView = item.findViewById(R.id.tvTime2)
            val tvTransfers: TextView = item.findViewById(R.id.tvTransfers)
            val tvFare: TextView = item.findViewById(R.id.tvFare)
            val btnDelete: TextView = item.findViewById(R.id.btnDelete)

            tvRoute.text = record.routeText
            tvTime.text = DATE_FORMAT.format(Date(record.timestamp)) +
                (if (!record.mode.isNullOrEmpty()) " · " + record.mode else "")
            tvDistance.text = String.format(Locale.getDefault(), "%.1f公里", record.distanceKm)
            tvTime2.text = record.timeText
            tvTransfers.text = String.format(Locale.getDefault(), "%d次换乘", record.transfers)
            tvFare.text = record.fareText

            // 点击卡片回传起终点到主界面。
            // 注意：本页同时是底部导航的一个 tab，从底部切进来时没有调用方等结果，
            // 只 setResult + finish 会表现为点一下就闪退，所以无调用方时显式带回主界面。
            item.setOnClickListener {
                val payload = Intent()
                payload.putExtra(EXTRA_RETURN_TRIP, record)
                payload.putExtra(EXTRA_RETURN_START, record.startStation)
                payload.putExtra(EXTRA_RETURN_END, record.endStation)
                payload.putExtra(EXTRA_RETURN_MODE, record.mode)

                if (callingActivity == null) {
                    val intent = Intent(this@TripHistoryActivity, MainActivity::class.java)
                    intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    intent.putExtras(payload)
                    startActivity(intent)
                    // 从底部 tab 进入时等同于页签切换，不要 Activity 默认转场动画。
                    overridePendingTransition(0, 0)
                } else {
                    setResult(Activity.RESULT_OK, payload)
                }
                finish()
                overridePendingTransition(0, 0)
            }

            val target = record
            btnDelete.setOnClickListener {
                AlertDialog.Builder(this@TripHistoryActivity)
                    .setTitle("删除历史行程")
                    .setMessage("确定删除这条历史行程吗？")
                    .setPositiveButton("删除") { dialog, which ->
                        val all = historyManager.loadRecords()
                        var removeIndex = -1
                        for (j in all.indices) {
                            if (all[j].sameAs(target)) {
                                removeIndex = j
                                break
                            }
                        }
                        if (removeIndex >= 0) {
                            historyManager.removeRecord(removeIndex)
                            refreshHistoryList()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }

            historyContainer.addView(item)
        }
    }

    // ======================== 清空记录 ========================

    /**
     * 确认清空全部历史行程。
     */
    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle("清空历史行程")
            .setMessage("确定要删除全部历史行程吗？此操作不可恢复。")
            .setPositiveButton("清空") { dialog, which ->
                historyManager.clearAll()
                refreshHistoryList()
                Toast.makeText(this, "已清空全部行程", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
