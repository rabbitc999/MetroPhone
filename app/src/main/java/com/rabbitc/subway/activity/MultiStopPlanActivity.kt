package com.rabbitc.subway.activity

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.Filter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.algorithm.MetroGraph
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.PathResult
import com.rabbitc.subway.data.SearchWeight
import com.rabbitc.subway.data.json.Line
import com.rabbitc.subway.data.json.MetroData
import com.rabbitc.subway.utils.MultiStopPlanner
import com.rabbitc.subway.utils.StationUtils
import java.util.ArrayList

/**
 * 多站点打卡任务链页面。
 *
 * <p>收集起点、终点和中间站点，生成访问顺序并展示每一段地铁路线。</p>
 */
class MultiStopPlanActivity : AppCompatActivity() {

    private lateinit var etStart: AutoCompleteTextView
    private lateinit var etEnd: AutoCompleteTextView
    private lateinit var tvSelectedPoints: TextView
    private lateinit var resultContainer: LinearLayout
    private var selectedPoints: MutableList<String> = ArrayList()

    /** 初始化站点输入框、站点选择器和规划按钮。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_multi_stop_plan)

        val btnBack: Button = findViewById(R.id.btnBack)
        btnBack.setOnClickListener { finish() }

        val allStations = StationUtils.getActiveStationList()
        val stationAdapter = FuzzyStationAdapter(this, allStations)
        etStart = findViewById(R.id.etStart)
        etStart.setAdapter(stationAdapter)
        etStart.threshold = 1
        etEnd = findViewById(R.id.etEnd)
        etEnd.setAdapter(stationAdapter)
        etEnd.threshold = 1
        tvSelectedPoints = findViewById(R.id.tvSelectedPoints)
        resultContainer = findViewById(R.id.resultContainer)

        val btnSelectPoints: Button = findViewById(R.id.btnSelectPoints)
        btnSelectPoints.setOnClickListener { showStationPicker() }

        val btnPlan: Button = findViewById(R.id.btnPlan)
        btnPlan.setOnClickListener { plan() }
    }

    /** 显示可搜索的多选站点对话框。 */
    private fun showStationPicker() {
        val allStations = StationUtils.getActiveStationList()
        val checked = BooleanArray(allStations.size)
        for (i in allStations.indices) {
            checked[i] = selectedPoints.contains(allStations[i])
        }

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        val search = EditText(this)
        search.setHint("输入站点名筛选")
        layout.addView(search)

        val listView = ListView(this)
        val adapter = StationMultiChoiceAdapter(allStations)
        listView.adapter = adapter
        listView.choiceMode = ListView.CHOICE_MODE_MULTIPLE
        for (i in allStations.indices) {
            listView.setItemChecked(i, checked[i])
        }
        layout.addView(listView)

        val tempSelected = ArrayList(selectedPoints)
        listView.setOnItemClickListener { parent, view, position, id ->
            val station = adapter.getItem(position)
            if (listView.isItemChecked(position)) {
                if (!tempSelected.contains(station)) tempSelected.add(station)
            } else {
                tempSelected.remove(station)
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter.filter.filter(s)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        AlertDialog.Builder(this)
            .setTitle("选择中间待打卡站点")
            .setView(layout)
            .setPositiveButton("确定") { dialog, which ->
                selectedPoints = tempSelected
                updateSelectedPointsText()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 列表适配器：StationMultiChoiceAdapter。
     */
    private inner class StationMultiChoiceAdapter(stations: List<String>) :
        ArrayAdapter<String>(
            this@MultiStopPlanActivity,
            android.R.layout.simple_list_item_multiple_choice,
            stations
        ) {
        private val stationPool: MutableList<String> = ArrayList(stations)

        /**
         * 获取过滤。
         *
         * @return Filter 实例
         */
        override fun getFilter(): Filter {
            return object : Filter() {
                /**
                 * 执行filtering。
                 *
                 * @param constraint constraint 参数
                 * @return FilterResults 实例
                 */
                override fun performFiltering(constraint: CharSequence?): FilterResults {
                    val results = FilterResults()
                    if (TextUtils.isEmpty(constraint)) {
                        results.values = stationPool
                        results.count = stationPool.size
                        return results
                    }
                    val input = constraint.toString().trim()
                    val matched = FuzzyStationAdapter.performFuzzyMatch(input, stationPool)
                    results.values = matched
                    results.count = matched.size
                    return results
                }

                /**
                 * 发布过滤后的结果。
                 *
                 * @param constraint constraint 参数
                 * @param results results 参数
                 */
                @Suppress("UNCHECKED_CAST")
                override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                    clear()
                    if (results.values != null) {
                        addAll(results.values as List<String>)
                    }
                    notifyDataSetChanged()
                }
            }
        }
    }

    /**
     * 更新选中站点坐标文本。
     */
    private fun updateSelectedPointsText() {
        if (selectedPoints.isEmpty()) {
            tvSelectedPoints.text = "选择中间待打卡站点"
        } else {
            tvSelectedPoints.text = TextUtils.join("、", selectedPoints)
        }
    }

    /** 根据当前输入生成任务顺序，并创建各段路线视图。 */
    private fun plan() {
        val start = etStart.text.toString().trim()
        val end = etEnd.text.toString().trim()
        if (TextUtils.isEmpty(start) || TextUtils.isEmpty(end)) {
            Toast.makeText(this, "请输入起点和终点", Toast.LENGTH_SHORT).show()
            return
        }

        val order = MultiStopPlanner.planOrder(start, end, selectedPoints)
        resultContainer.removeAllViews()

        val cache = DataCache.getInstance()
        val graph = MetroGraph()
        graph.buildGraphs(cache.metroData!!, cache.keyCity)

        for (i in 0 until order.size - 1) {
            addTaskStep(i + 1, order[i], order[i + 1], graph)
        }
    }

    /**
     * 添加taskstep。
     *
     * @param step step 参数
     * @param from 从 参数
     * @param to 转为 参数
     * @param graph 地铁图
     */
    private fun addTaskStep(step: Int, from: String, to: String, graph: MetroGraph) {
        val item = LayoutInflater.from(this).inflate(R.layout.item_task_chain_group, resultContainer, false)
        val tvTitle: TextView = item.findViewById(R.id.tvStepTitle)
        val ivExpandIcon: ImageView = item.findViewById(R.id.ivExpandIcon)   // 改为 ImageView
        val segmentsContainer: LinearLayout = item.findViewById(R.id.segmentsContainer)
        val btnCheckIn: Button = item.findViewById(R.id.btnCheckIn)

        tvTitle.text = "步骤 " + step + "：" + from + " → " + to

        val path: PathResult? = graph.findTransferPath(from, to, SearchWeight(0.0, 0.0, 1000.0, 1.0, 0.0))
        if (path != null && path.transfers != -1) {
            val segments = graph.getRouteSegments(path.path)
            for (seg in segments) {
                val segView = LayoutInflater.from(this).inflate(R.layout.item_route_segment, segmentsContainer, false)
                val colorView: View = segView.findViewById(R.id.segment_color)
                colorView.setBackgroundColor(getLineColor(seg.lineId))
                val lineName: TextView = segView.findViewById(R.id.segment_line_name)
                val direction: TextView = segView.findViewById(R.id.segment_direction)
                val startText: TextView = segView.findViewById(R.id.segment_start)
                val endText: TextView = segView.findViewById(R.id.segment_end)
                val stationCount: TextView = segView.findViewById(R.id.segment_station_count)
                val transferHint: TextView = segView.findViewById(R.id.segment_transfer_hint)

                lineName.text = seg.lineName
                direction.text = "开往 " + seg.direction + " 方向"
                startText.text = seg.startStation
                endText.text = seg.endStation
                stationCount.text = seg.stationCount.toString() + " 站"
                transferHint.visibility = if (seg.isOutStationTransfer) View.VISIBLE else View.GONE
                if (seg.isOutStationTransfer) transferHint.text = "出站换乘"
                segmentsContainer.addView(segView)
            }
        } else {
            val fail = TextView(this)
            fail.setText("未找到可用地铁线路")
            segmentsContainer.addView(fail)
        }

        // 点击标题行切换展开/收起，同时旋转箭头
        item.findViewById<View>(R.id.headerLayout).setOnClickListener { v ->
            if (segmentsContainer.visibility == View.GONE) {
                segmentsContainer.visibility = View.VISIBLE
                // 展开：箭头向下（旋转 0°）
                ivExpandIcon.animate().rotation(0f).start()
            } else {
                segmentsContainer.visibility = View.GONE
                // 收起：箭头向右（旋转 -90°）
                ivExpandIcon.animate().rotation(-90f).start()
            }
        }

        btnCheckIn.text = "打卡此站：" + to
        btnCheckIn.setOnClickListener { v ->
            val intent = Intent(this, CheckInFormActivity::class.java)
            intent.putExtra(CheckInFormActivity.EXTRA_STATION_NAME, to)
            startActivity(intent)
        }

        resultContainer.addView(item)
    }

    /**
     * 获取线路颜色（引用 QQ 色板资源）。
     *
     * @param lineId 线路id 参数
     * @return 计算得到的整数值
     */
    private fun getLineColor(lineId: String?): Int {
        val cache = DataCache.getInstance()
        val metroData: MetroData? = cache.metroData
        if (metroData != null && metroData.lines != null && lineId != null) {
            val line: Line? = metroData.lines!![lineId]
            if (line != null && line.color != null) {
                try {
                    return Color.parseColor(line.color)
                } catch (ignored: IllegalArgumentException) {
                }
            }
        }
        return resources.getColor(R.color.qq_muted)
    }
}
