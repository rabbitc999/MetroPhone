package com.rabbitc.subway.activity

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Nullable
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.data.CheckInRecord
import com.rabbitc.subway.utils.CheckInManager
import com.rabbitc.subway.utils.ImageUtils
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Date
import java.util.Locale

/**
 * 打卡详情页：显示完整备注和全部打卡照片，支持添加、删除照片。
 */
class CheckInDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_RECORD = "checkin_record"

        private const val REQUEST_PICK_IMAGES = 3001

        private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    }

    private var currentRecord: CheckInRecord? = null
    private lateinit var checkInManager: CheckInManager
    private lateinit var tvStation: TextView
    private lateinit var tvMeta: TextView
    private lateinit var tvNote: TextView
    private lateinit var tvEssay: TextView
    private lateinit var imageContainer: LinearLayout

    /**
     * Activity/组件生命周期回调：创建时初始化视图、数据绑定与监听器。
     */
    override fun onCreate(@Nullable savedInstanceState: Bundle?) {
        // 详情页依赖列表页传入的可序列化记录；缺少记录时直接结束，避免空指针渲染。
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_check_in_detail)

        currentRecord = intent.getSerializableExtra(EXTRA_RECORD) as CheckInRecord?
        if (currentRecord == null) {
            finish()
            return
        }
        checkInManager = CheckInManager(this)

        initViews()
        renderRecord()
    }

    /**
     * 生命周期回调：界面回到前台时恢复状态或刷新数据。
     */
    override fun onResume() {
        // 从编辑页返回后重新读取同一条记录，确保备注或图片变更立即可见。
        super.onResume()
        if (currentRecord != null) {
            val refreshed = findRecord(currentRecord!!)
            if (refreshed != null) {
                currentRecord = refreshed
                renderRecord()
            }
        }
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        // 详情页只负责绑定展示控件和导航动作，数据填充集中在 renderRecord 中。
        val btnBack: Button = findViewById(R.id.btnBack)
        val btnEdit: Button = findViewById(R.id.btnEdit)
        val btnAddImage: Button = findViewById(R.id.btnAddImage)
        tvStation = findViewById(R.id.tvStation)
        tvMeta = findViewById(R.id.tvMeta)
        tvNote = findViewById(R.id.tvNote)
        tvEssay = findViewById(R.id.tvEssay)
        imageContainer = findViewById(R.id.imageContainer)

        btnBack.setOnClickListener { finish() }
        btnEdit.setOnClickListener {
            val intent = Intent(this, EditCheckInActivity::class.java)
            intent.putExtra(EditCheckInActivity.EXTRA_RECORD, currentRecord)
            startActivity(intent)
        }
        btnAddImage.setOnClickListener { pickImages() }
    }

    /**
     * 渲染单条打卡记录。
     */
    private fun renderRecord() {
        val record = currentRecord ?: return
        // 先刷新文本元数据，再重建图片容器，保证删除或新增图片后不会残留旧视图。
        tvStation.text = record.station
        val meta = StringBuilder()
        if (!TextUtils.isEmpty(record.city)) meta.append("").append(record.city).append("  ")
        meta.append("").append(DATE_FORMAT.format(Date(record.timestamp)))
        if (!TextUtils.isEmpty(record.date)) meta.append("").append(record.date)
        tvMeta.text = meta.toString()
        tvNote.text = if (TextUtils.isEmpty(record.note)) "无备注" else "" + record.note
        if (TextUtils.isEmpty(record.essay)) {
            tvEssay.visibility = View.GONE
        } else {
            tvEssay.visibility = View.VISIBLE
            tvEssay.text = Html.fromHtml(record.essay, Html.FROM_HTML_MODE_LEGACY)
        }

        imageContainer.removeAllViews()
        if (record.images == null || record.images.isEmpty()) {
            val empty = TextView(this)
            empty.setText("暂无照片")
            empty.gravity = Gravity.CENTER
            empty.setTextColor(resources.getColor(R.color.qq_muted))
            empty.setPadding(0, dp(20), 0, dp(20))
            imageContainer.addView(empty)
            return
        }

        for (i in record.images.indices) {
            // 每张图片独立创建一行，后续可按索引扩展删除或预览操作。
            val index = i
            val base64 = record.images[i]
            val row = LayoutInflater.from(this).inflate(R.layout.item_checkin_image, imageContainer, false)
            val iv: ImageView = row.findViewById(R.id.ivPhoto)
            val btnDelete: Button = row.findViewById(R.id.btnDeletePhoto)

            val bitmap: Bitmap? = ImageUtils.decodeBase64(base64)
            if (bitmap != null) {
                iv.setImageBitmap(bitmap)

                // 1. 宽度填满父容器，高度自适应（依赖图片比例）
                val params = iv.layoutParams
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                iv.layoutParams = params

                // 2. 【核心】开启自适应边界，让高度随宽度等比缩放
                iv.adjustViewBounds = true

                // 3. 设置缩放类型（保持比例，居中显示，不裁剪）
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
            } else {
                iv.setImageResource(android.R.drawable.ic_menu_gallery)
                // 占位图可以沿用布局默认尺寸，或者也设置为 MATCH_PARENT
            }

            btnDelete.visibility = View.GONE
            imageContainer.addView(row)
        }
    }

    /**
     * 从相册选择图片。
     */
    private fun pickImages() {
        // 使用系统选择器并允许多选，实际压缩和去重在 onActivityResult 中完成。
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "image/*"
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(Intent.createChooser(intent, "选择打卡照片"), REQUEST_PICK_IMAGES)
    }

    /**
     * 处理子页面或系统选择器返回的结果。
     *
     * @param requestCode 请求码
     * @param resultCode 结果码
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, @Nullable data: Intent?) {
        // 将系统返回的 ClipData 或单个 Uri 统一收集后追加到当前记录。
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_IMAGES || resultCode != RESULT_OK || data == null) return

        val uris: MutableList<Uri> = ArrayList()
        val clipData: ClipData? = data.clipData
        if (clipData != null) {
            for (i in 0 until clipData.itemCount) {
                val uri = clipData.getItemAt(i).uri
                if (uri != null) uris.add(uri)
            }
        } else {
            data.data?.let { uris.add(it) }
        }

        val record = currentRecord ?: return
        if (record.images == null) record.images = ArrayList()
        var added = 0
        for (uri in uris) {
            val base64 = ImageUtils.compressToBase64(this, uri)
            if (base64.isNullOrEmpty() || record.images.contains(base64)) continue
            record.images.add(base64)
            added++
        }
        if (added > 0) {
            record.imageBase64 = record.images[0]
            checkInManager.updateRecord(record, record)
            renderRecord()
        } else {
            Toast.makeText(this, "未添加有效照片", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 获取记录。
     *
     * @param target 目标
     * @return CheckInRecord 实例
     */
    private fun findRecord(target: CheckInRecord): CheckInRecord? {
        // 通过城市、站点和时间戳匹配记录，而不是依赖详情页打开时的列表位置。
        val records = checkInManager.loadRecords()
        for (record in records) {
            if (record.sameAs(target)) return record
        }
        return null
    }

    /**
     * 把 dp 密度无关尺寸换算为屏幕像素。
     *
     * @param value 值
     * @return 计算得到的整数值
     */
    private fun dp(value: Int): Int {
        return Math.round(value * resources.displayMetrics.density)
    }
}
