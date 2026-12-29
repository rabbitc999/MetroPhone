package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.NonNull
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.adapter.StationListAdapter
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.algorithm.TimeCalculator
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.PathResult
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.StationValue
import com.rabbitc.subway.utils.GraphicsViewUtils
import com.rabbitc.subway.utils.StationUtils
import com.rabbitc.subway.utils.TextMatchUtils
import java.io.IOException
import java.util.ArrayList
import java.util.Collections
import java.util.Comparator
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

/**
 * 批量通勤分析页面。
 *
 * <p>以一个起点并行计算到其他站点的距离、耗时、票价和换乘信息，
 * 并支持恢复缓存结果及导出 CSV。</p>
 */
class CommuteActivity : BaseActivity() {
    private lateinit var startInput: AutoCompleteTextView
    private lateinit var batchBtn: Button
    private lateinit var exportCsvBtn: Button
    private lateinit var backBtn: Button
    private lateinit var statusText: TextView
    private lateinit var csvCount: TextView
    private lateinit var listView: ListView
    private lateinit var allStations: List<String>
    private var lastBatchData: List<StationValue> = ArrayList()

    @JvmField
    var isItemReturn: Boolean = false

    private val createDocumentLauncher: ActivityResultLauncher<Intent> = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val uri: Uri? = result.data?.data
            if (uri != null) {
                writeCsvToUri(uri)
            }
        }
    }

    /**
     * 展示缓存中的分析结果。
     */
    private fun showCachedData() {
        val adapter = StationListAdapter(lastBatchData)
        listView.adapter = adapter
    }

    /**
     * 在基础数据就绪后初始化批量查询界面和历史缓存状态。
     *
     * @param savedInstanceState 系统保存的 Activity 状态
     */
    @SuppressLint("SetTextI18n")
    override fun onDataReady(savedInstanceState: Bundle?) {
        setContentView(R.layout.activity_commute)

        initViews()
        setupListeners()

        // BaseActivity 已保证地图就绪，这里不重复加载。
        val cache = DataCache.getInstance()
        allStations = StationUtils.getActiveStationList()
        setupAutoComplete()
        // 从Intent获取起点
        val start = getIntent().getStringExtra("start_station")
        if (!start.isNullOrEmpty() && allStations.contains(start)) {
            startInput.setText(start)
        }
        enableUI()
        statusText.text = "就绪，输入起点后点击批量计算"
        statusText.setTextColor(getColor(R.color.qq_blue_dark))

        // 在 onCreate 中，加载数据之后，设置完 startInput 之后
        if (!start.isNullOrEmpty() && allStations.contains(start)) {
            startInput.setText(start)
        }

        // 检查缓存
        val cachedStart: String? = cache.cachedStartStation
        val cachedData: List<StationValue>? = cache.cachedBatchData
        if (cachedStart != null && cachedData != null && !cachedData.isEmpty() &&
            cachedStart == startInput.text.toString().trim()
        ) {
            // 复用缓存
            lastBatchData = cachedData
            showCachedData()
            statusText.text = "已恢复上次计算结果，共" + cachedData.size + " 个站点"
            statusText.setTextColor(getColor(R.color.qq_blue_dark))
            exportCsvBtn.isEnabled = true
            csvCount.text = "共 " + cachedData.size + " 条记录"
        } else {
            // 清空旧缓存
            cache.cachedBatchData = null
            cache.cachedStartStation = null
            statusText.text = "就绪，输入起点后点击批量计算"
            statusText.setTextColor(getColor(R.color.qq_blue_dark))
        }

        isItemReturn = false
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        startInput = findViewById(R.id.commuteStartInput)
        batchBtn = findViewById(R.id.commuteBatchBtn)
        exportCsvBtn = findViewById(R.id.exportCsvBtn)
        statusText = findViewById(R.id.commuteStatus)
        listView = findViewById(R.id.commuteListView)
        csvCount = findViewById(R.id.csvCount)
        backBtn = findViewById(R.id.backToMainBtn)
    }

    /**
     * 为视图绑定点击、长按、选择等事件监听。
     */
    private fun setupListeners() {
        backBtn.setOnClickListener { finish() }

        batchBtn.setOnClickListener { performBatchQuery() }

        exportCsvBtn.setOnClickListener { exportCsv() }

        listView.setOnItemClickListener { parent, _, position, _ ->
            val item = parent.getItemAtPosition(position) as StationValue?
            if (item == null) return@setOnItemClickListener
            // 回传终点
            val result = Intent()
            val start = startInput.text.toString().trim()
            if (!TextUtils.isEmpty(start)) result.putExtra("start_station", start)
            result.putExtra("end_station", item.station)  // 新增终点
            setResult(RESULT_OK, result)
            isItemReturn = true
            finish()
        }
    }

    /**
     * 配置站点名自动补全。
     */
    private fun setupAutoComplete() {
        val adapter = FuzzyStationAdapter(this, allStations)
        startInput.setAdapter(adapter)

        // 输入一个字即触发过滤
        startInput.threshold = 1
    }

    /** 使用起点站并行计算其余站点，并在所有任务完成后刷新列表。 */
    @SuppressLint("SetTextI18n")
    private fun performBatchQuery() {
        var start = startInput.text.toString().trim()
        if (TextUtils.isEmpty(start)) {
            statusText.text = "请先输入起点站"
            return
        }

        GraphicsViewUtils.hideKeyboard(this, currentFocus)
        allStations = StationUtils.getActiveStationList()
        val matchedStart = TextMatchUtils.findBestMatch(start, allStations) ?: start
        if (matchedStart != start) {
            startInput.setText(matchedStart)
            start = matchedStart
        }
        if (!allStations.contains(start)) {
            statusText.text = "起点不存在"
            return
        }

        batchBtn.isEnabled = false
        batchBtn.text = "计算中..."
        statusText.text = "正在并行计算所有站点..."
        statusText.setTextColor(getColor(R.color.qq_blue_dark))

        val finalStart = start
        // 移除起点
        val targetStations: MutableList<String> = ArrayList(allStations)
        targetStations.remove(finalStart)

        val total = targetStations.size
        val processed = AtomicInteger(0)
        // 线程安全的列表，或使用 ConcurrentLinkedQueue 最后再转 ArrayList
        val rows: MutableList<StationValue> = Collections.synchronizedList(ArrayList<StationValue>())

        // 线程池大小：可用处理器核心数，但不大于站点数
        val poolSize = Math.min(Runtime.getRuntime().availableProcessors(), total)
        val executor: ExecutorService = Executors.newFixedThreadPool(poolSize)

        val graph = MetroGraph()
        val cache = DataCache.getInstance()
        val metroData = cache.metroData!!
        val keyCity = cache.keyCity
        graph.buildGraphs(metroData, keyCity)
        val weight = SearchWeight.fromContext(this)

        val futures: MutableList<Future<*>> = ArrayList()
        for (station in targetStations) {
            val future = executor.submit {
                val result: PathResult = graph.findTransferPath(finalStart, station, weight)
                val path = result.path!!
                val routeDesc = graph.formatRouteWithDirection(path)
                val distance = graph.computePathDistance(path)
                val stationCount = graph.getUniqueStationCount(path) - 1
                val time = TimeCalculator.computeTotalTime(path, graph, weight, 1783296000L)
                val value = result.cost

                val sv = StationValue(
                    station, distance, result.transfers, value,
                    routeDesc, result.totalMoney, result.specialMoney, time / 60.0, stationCount
                )
                rows.add(sv)

                // 进度更新（降低频率）
                val current = processed.incrementAndGet()
                val percent = (current * 100.0 / total).toInt()
                runOnUiThread {
                    statusText.text = "进度 " + percent + "% （" + current + "/" + total + "）"
                }
            }
            futures.add(future)
        }

        // 所有任务完成后排序并刷新 UI
        executor.execute {
            try {
                for (f in futures) {
                    f.get() // 等待全部结束
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            rows.sortWith(Comparator.comparingDouble { a: StationValue -> a.value })

            runOnUiThread {
                batchBtn.isEnabled = true
                batchBtn.text = "批量计算"
                lastBatchData = rows
                statusText.text = "共" + rows.size + " 个可达站点，并行计算"
                statusText.setTextColor(getColor(R.color.qq_blue_dark))
                exportCsvBtn.isEnabled = true
                csvCount.text = "共 " + rows.size + " 条记录"
                val adapter = StationListAdapter(rows)
                listView.adapter = adapter
            }
            executor.shutdown()
        }
    }

    /**
     * 构建CSVcontent。
     *
     * @return 结果字符串
     */
    @SuppressLint("DefaultLocale")
    private fun buildCsvContent(): String {
        if (lastBatchData.isEmpty()) {
            Toast.makeText(this, "没有数据可导出", Toast.LENGTH_SHORT).show()
            return ""
        }

        val content = StringBuilder()
        val start = startInput.text.toString().trim()
        content.append("站点,距离(km),换乘次数,时间(分钟),站数,痛苦度,票价(元),特殊票价(元),乘车指引\n")
        content.append(start).append(",0,0,0,0,0,0,0,无需乘坐地铁\n")
        for (row in lastBatchData) {
            content.append("\"")
                .append(row.station).append("\",")
                .append(String.format(Locale.getDefault(), "%.3f", row.distance)).append(",")
                .append(row.transfers).append(",")
                .append(String.format(Locale.getDefault(), "%.1f", row.time)).append(",")
                .append(row.stationCount).append(",")
                .append(String.format(Locale.getDefault(), "%.3f", row.value)).append(",")
                .append(String.format(Locale.getDefault(), "%.2f", if (row.fare >= 0) row.fare else 0.0)).append(",")
                .append(String.format(Locale.getDefault(), "%.2f", if (row.specialFare >= 0) row.specialFare else 0.0)).append(",\"")
                .append(row.routeDesc?.replace("\"", "\"\"")).append("\"\n")
        }

        return content.toString()
    }

    /**
     * 将 CSV 写入目标地址。
     *
     * @param uri 地址
     */
    private fun writeCsvToUri(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri).use { os ->
                if (os != null) {
                    os.write(buildCsvContent().toByteArray())
                    Toast.makeText(this, "已保存到 " + uri.path, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: IOException) {
            Toast.makeText(this, "保存失败: " + e.message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 导出 CSV 文件。
     */
    fun exportCsv() {
        if (lastBatchData.isEmpty()) {
            Toast.makeText(this, "没有数据可导出", Toast.LENGTH_SHORT).show()
            return
        }

        val startStation = startInput.text.toString().trim()
        val city = DataCache.getInstance().keyCity
        val fileName = "从" + startStation + "站的通勤分析（" + city + "地铁）.csv"

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "text/csv"
        intent.putExtra(Intent.EXTRA_TITLE, fileName)

        createDocumentLauncher.launch(intent)
    }

    /**
     * 统一启用或禁用交互控件，避免数据未就绪时误操作。
     */
    private fun enableUI() {
        startInput.isEnabled = true
        batchBtn.isEnabled = true
    }

    /**
     * 权限申请结果回调：授权后继续对应操作，拒绝时给出提示。
     *
     * @param requestCode 请求码
     */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        @NonNull permissions: Array<out String>,
        @NonNull grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSION_WRITE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                exportCsv()
            } else {
                Toast.makeText(this, "需要写入权限才能导出 CSV", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 结束当前页面。
     */
    override fun finish() {
        if (!isItemReturn) {
            val result = Intent()
            val start = startInput.text.toString().trim()
            if (!TextUtils.isEmpty(start)) result.putExtra("start_station", start)
            setResult(RESULT_OK, result)
        }
        super.finish()
    }

    /**
     * 生命周期回调：销毁时释放资源、注销监听与回调。
     */
    override fun onDestroy() {
        super.onDestroy()
        val cache = DataCache.getInstance()

        // 保存当前计算结果到缓存
        if (!lastBatchData.isEmpty()) {
            cache.cachedBatchData = ArrayList(lastBatchData)
            val start = startInput.text.toString().trim()
            cache.cachedStartStation = start
        } else {
            // 若结果为空，清空缓存
            cache.cachedBatchData = null
            cache.cachedStartStation = null
        }
    }

    companion object {
        private const val REQUEST_PERMISSION_WRITE = 100
    }
}
