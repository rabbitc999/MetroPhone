package com.rabbitc.subway.activity

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Nullable
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.data.CheckInRecord
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.utils.CheckInManager
import com.rabbitc.subway.utils.CheckInMarkdownExporter
import com.rabbitc.subway.utils.ImageUtils
import com.rabbitc.subway.utils.StationUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * 站点打卡记录列表界面。
 *
 * <p>本界面只负责展示当前城市的打卡记录；新增打卡在 {@link AddCheckInActivity} 中完成。</p>
 */
class CheckInActivity : AppCompatActivity() {
    private lateinit var recordContainer: LinearLayout
    private lateinit var tvRecordCount: TextView
    private lateinit var tvEmptyRecord: TextView
    private lateinit var tvCurrentCity: TextView
    private lateinit var searchInput: AutoCompleteTextView
    private lateinit var tvLastExport: TextView
    private lateinit var checkInManager: CheckInManager

    /** 是否处于批量删除选择模式：为 true 时列表每行显示勾选框，点整行＝勾选而不是进详情。 */
    private var selecting: Boolean = false

    /** 已勾选的记录（按 sameAs 比对，不依赖视图下标）。 */
    private val selectedRecords: MutableList<CheckInRecord> = ArrayList()

    private lateinit var btnBatchDelete: MaterialButton
    private lateinit var btnBatchCancel: MaterialButton

    /**
     * Activity/组件生命周期回调：创建时初始化视图、数据绑定与监听器。
     */
    override fun onCreate(@Nullable savedInstanceState: Bundle?) {
        // 列表页每次创建和恢复时都会重新读取记录，保证从编辑页返回后内容即时更新。
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_check_in)

        checkInManager = CheckInManager(this)
        initViews()
        refreshRecordList()
    }

    /**
     * 生命周期回调：界面回到前台时恢复状态或刷新数据。
     */
    override fun onResume() {
        // 其他页面可能新增、编辑或删除记录，因此恢复时不依赖旧的内存列表。
        super.onResume()
        refreshRecordList()
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        // 绑定操作按钮和筛选框；筛选文本变化时只重建当前城市的可见列表。
        val btnBack: Button = findViewById(R.id.btnBack)
        val btnAdd: Button = findViewById(R.id.btnAdd)
        val btnClearAll: Button = findViewById(R.id.btnClearAll)
        val btnPlan: Button = findViewById(R.id.btnPlan)
        tvRecordCount = findViewById(R.id.tvRecordCount)
        tvCurrentCity = findViewById(R.id.tvCurrentCity)
        searchInput = findViewById(R.id.searchInput)
        searchInput.setAdapter(FuzzyStationAdapter(this, StationUtils.getActiveStationList()))
        searchInput.threshold = 1
        recordContainer = findViewById(R.id.recordContainer)
        tvEmptyRecord = findViewById(R.id.tvEmptyRecord)
        tvLastExport = findViewById(R.id.tvLastExport)

        btnBack.setOnClickListener { finish() }
        btnPlan.setOnClickListener { startActivity(Intent(this, MultiStopPlanActivity::class.java)) }
        btnAdd.setOnClickListener {
            startActivity(Intent(this, AddCheckInActivity::class.java))
        }
        btnClearAll.setOnClickListener { confirmClearAll() }

        // 设计稿 10 当前定位卡：附近站点交给站点探测器，手动输入跳到新增打卡的手动补卡区。
        findViewById<View>(R.id.btnNearbyCheckIn).setOnClickListener {
            startActivity(Intent(this, StationDetectorActivity::class.java))
        }
        findViewById<View>(R.id.btnManualCheckIn).setOnClickListener {
            startActivity(
                Intent(this, AddCheckInActivity::class.java)
                    .putExtra(AddCheckInActivity.EXTRA_FOCUS_MANUAL, true)
            )
        }

        findViewById<View>(R.id.btnExportAll).setOnClickListener { exportMarkdown(false) }
        findViewById<View>(R.id.btnExportMonth).setOnClickListener { exportMarkdown(true) }

        // 批量删除：同一个按钮先进入选择模式，再点一次＝删除已勾选的记录
        btnBatchDelete = findViewById(R.id.btnBatchDelete)
        btnBatchCancel = findViewById(R.id.btnBatchCancel)
        btnBatchDelete.setOnClickListener {
            if (!selecting) {
                setSelecting(true)
            } else {
                confirmBatchDelete()
            }
        }
        btnBatchCancel.setOnClickListener { setSelecting(false) }

        val last: String? = getSharedPreferences("checkin_export", MODE_PRIVATE)
            .getString("last_md_export", null)
        if (last != null) tvLastExport.text = last

        searchInput.addTextChangedListener(object : TextWatcher {
            /**
             * TextWatcher 回调：文本变化前触发。
             *
             * @param s s 参数
             * @param start 起点站
             * @param count 统计 参数
             * @param after 之后 参数
             */
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            }

            /**
             * TextWatcher 回调：文本正在变化时触发。
             *
             * @param s s 参数
             * @param start 起点站
             * @param before 之前 参数
             * @param count 统计 参数
             */
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshRecordList()
            }

            /**
             * TextWatcher 回调：文本变化完成后触发。
             *
             * @param s s 参数
             */
            override fun afterTextChanged(s: Editable?) {
            }
        })
    }

    /**
     * 刷新打卡记录列表。
     */
    private fun refreshRecordList() {
        // 先按城市隔离数据，再按站点关键词过滤，避免切换城市后误显示其他城市记录。
        var currentCity: String? = DataCache.getInstance().keyCity
        if (TextUtils.isEmpty(currentCity)) {
            currentCity = ""
        }
        tvCurrentCity.visibility = View.VISIBLE
        tvCurrentCity.text = "当前城市：" + (if (TextUtils.isEmpty(currentCity)) "未知" else currentCity)
        val query = searchInput.text.toString().trim().lowercase(Locale.getDefault())
        val records = checkInManager.loadRecords()
        val visible: MutableList<CheckInRecord> = ArrayList()
        for (record in records) {
            val recordCity = if (TextUtils.isEmpty(record.city)) currentCity else record.city
            if (recordCity != currentCity) {
                continue
            }
            if (!TextUtils.isEmpty(query)) {
                val st = record.station
                val station = if (st == null) "" else st.lowercase(Locale.getDefault())
                if (!station.contains(query)) {
                    continue
                }
            }
            visible.add(record)
        }
        recordContainer.removeAllViews()
        // 标题固定在 XML，记录条数单独作为卡片底部的 meta 行（设计稿 10）。
        tvRecordCount.text = String.format(
            Locale.getDefault(),
            "共 %d 条打卡记录", visible.size
        )

        if (visible.isEmpty()) {
            tvEmptyRecord.visibility = View.VISIBLE
            return
        }
        tvEmptyRecord.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        for (i in visible.indices) {
            val record = visible[i]
            val item: View = inflater.inflate(R.layout.item_checkin_record, recordContainer, false)

            val tvCity: TextView = item.findViewById(R.id.tvCheckInCity)
            val tvName: TextView = item.findViewById(R.id.tvStationName)
            val tvTime: TextView = item.findViewById(R.id.tvCheckInTime)
            val tvDate: TextView = item.findViewById(R.id.tvCheckInDate)
            val tvNote: TextView = item.findViewById(R.id.tvCheckInNote)
            val ivImage: ImageView = item.findViewById(R.id.ivCheckInImage)
            val btnDelete: TextView = item.findViewById(R.id.btnDelete)
            val btnEdit: TextView = item.findViewById(R.id.btnEdit)

            val recordCity = if (TextUtils.isEmpty(record.city))
                (if (TextUtils.isEmpty(DataCache.getInstance().keyCity)) "未知" else DataCache.getInstance().keyCity)
            else record.city
            tvCity.text = "" + recordCity
            tvName.text = record.station
            tvTime.text = DATE_FORMAT.format(Date(record.timestamp))

            if (!TextUtils.isEmpty(record.date)) {
                tvDate.visibility = View.VISIBLE
                tvDate.text = "" + record.date
            } else {
                tvDate.visibility = View.GONE
            }

            val note = record.note
            if (!TextUtils.isEmpty(note)) {
                tvNote.visibility = View.VISIBLE
                val shortNote = if (note != null && note.length > 15)
                    note.substring(0, 15) + "..."
                else note
                tvNote.text = "" + shortNote
            } else {
                tvNote.visibility = View.GONE
            }

            val imageBase64 = record.imageBase64
            val images: List<String> = if (!record.images.isEmpty())
                record.images
            else if (!imageBase64.isNullOrEmpty())
                Collections.singletonList(imageBase64)
            else
                ArrayList()

            // 兼容旧记录只有 imageBase64 的格式，并将首图作为列表缩略图。
            if (!images.isEmpty()) {
                val bitmap: Bitmap? = ImageUtils.decodeBase64(images[0])
                if (bitmap != null) {
                    ivImage.setImageBitmap(bitmap)
                    ivImage.visibility = View.VISIBLE
                }
            } else {
                ivImage.visibility = View.GONE
            }

            // 删除时不能使用过滤列表索引，需通过 sameAs 在全量记录中定位真实条目。
            val target = record
            val cbSelect: CheckBox = item.findViewById(R.id.cbCheckInSelect)
            val checked = isSelected(target)

            if (selecting) {
                // 选择模式下：整行点按＝勾选/取消，单条的修改/删除先藏起来，避免误触
                cbSelect.visibility = View.VISIBLE
                cbSelect.isChecked = checked
                // 背景带一点选中态，不然只有小勾框不容易看出勾了哪几行
                item.alpha = if (checked) 1f else 0.75f
                btnEdit.visibility = View.GONE
                btnDelete.visibility = View.GONE
                item.setOnClickListener {
                    if (isSelected(target)) {
                        removeSelected(target)
                    } else {
                        selectedRecords.add(target)
                    }
                    refreshRecordList()
                }
            } else {
                cbSelect.visibility = View.GONE
                item.alpha = 1f
                btnEdit.visibility = View.VISIBLE
                btnDelete.visibility = View.VISIBLE
                item.setOnClickListener {
                    val intent = Intent(this, CheckInDetailActivity::class.java)
                    intent.putExtra(CheckInDetailActivity.EXTRA_RECORD, target)
                    startActivity(intent)
                }
            }
            btnEdit.setOnClickListener {
                val intent = Intent(this, EditCheckInActivity::class.java)
                intent.putExtra(EditCheckInActivity.EXTRA_RECORD, target)
                startActivity(intent)
            }
            btnDelete.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("删除打卡记录")
                    .setMessage("确定删除这条打卡记录吗？")
                    .setPositiveButton("删除") { _, _ ->
                        val all = checkInManager.loadRecords()
                        var removeIndex = -1
                        for (j in all.indices) {
                            if (all[j].sameAs(target)) {
                                removeIndex = j
                                break
                            }
                        }
                        if (removeIndex >= 0) {
                            checkInManager.removeRecord(removeIndex)
                            refreshRecordList()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }

            recordContainer.addView(item)
        }
    }

    /** 导出打卡记录为 Markdown 文档；monthOnly 为 true 时只导出本月。 */
    private fun exportMarkdown(monthOnly: Boolean) {
        val records = checkInManager.loadRecords()
        if (records.isEmpty()) {
            Toast.makeText(this, "暂无打卡记录可导出", Toast.LENGTH_SHORT).show()
            return
        }
        var target: List<CheckInRecord> = records
        if (monthOnly) {
            val month = SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(Date())
            val monthly = ArrayList<CheckInRecord>()
            for (r in records) {
                val date = r.date
                val d = if (date.isNullOrEmpty())
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(r.timestamp))
                else date
                if (d.startsWith(month)) monthly.add(r)
            }
            target = monthly
            if (target.isEmpty()) {
                Toast.makeText(this, "本月没有打卡记录", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val file: File? = CheckInMarkdownExporter.export(this, target, monthOnly)
        if (file != null) {
            tvLastExport.text = file.name
            getSharedPreferences("checkin_export", MODE_PRIVATE).edit()
                .putString("last_md_export", file.name).apply()
            Toast.makeText(this, "已导出：" + file.absolutePath, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClearAll() {        // 清空操作不可逆，必须由用户确认后再持久化删除并刷新界面。
        AlertDialog.Builder(this)
            .setTitle("清空打卡记录")
            .setMessage("确定要删除全部打卡记录吗？此操作不可恢复。")
            .setPositiveButton("清空") { _, _ ->
                checkInManager.clearAll()
                refreshRecordList()
                Toast.makeText(this, "已清空全部记录", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ==================== 批量删除 ====================

    /**
     * 判断是否处于选中态。
     *
     * @param record 记录 参数
     * @return 是否满足条件
     */
    private fun isSelected(record: CheckInRecord): Boolean {
        for (r in selectedRecords) {
            if (r.sameAs(record)) return true
        }
        return false
    }

    /**
     * 移除选中项。
     *
     * @param record 记录 参数
     */
    private fun removeSelected(record: CheckInRecord) {
        for (i in selectedRecords.indices.reversed()) {
            if (selectedRecords[i].sameAs(record)) selectedRecords.removeAt(i)
        }
    }

    /** 切换选择模式。退出时清空已勾选项，避免下次进入时残留上次的选择。 */
    private fun setSelecting(on: Boolean) {
        selecting = on
        if (!on) selectedRecords.clear()
        btnBatchCancel.visibility = if (on) View.VISIBLE else View.GONE
        btnBatchDelete.text = if (on) "删除所选" else "批量删除"
        refreshRecordList()
    }

    /**
     * 弹出批量删除二次确认。
     */
    private fun confirmBatchDelete() {
        if (selectedRecords.isEmpty()) {
            Toast.makeText(this, "先点要删除的记录", Toast.LENGTH_SHORT).show()
            return
        }
        val n = selectedRecords.size
        val targets: MutableList<CheckInRecord> = ArrayList(selectedRecords)
        AlertDialog.Builder(this)
            .setTitle("⚠ 批量删除打卡记录")
            .setMessage("确定删除选中的 " + n + " 条打卡记录吗？此操作不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                val removed = checkInManager.removeRecords(targets)
                setSelecting(false)
                Toast.makeText(this, "已删除 " + removed + " 条记录", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    companion object {
        private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    }
}
