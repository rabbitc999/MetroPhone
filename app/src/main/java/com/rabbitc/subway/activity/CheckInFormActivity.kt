package com.rabbitc.subway.activity

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Nullable
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.rabbitc.subway.R
import com.rabbitc.subway.data.CheckInRecord
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.utils.CheckInManager
import com.rabbitc.subway.utils.ImageUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 新增站点打卡表单。
 *
 * <p>负责收集日期、备注、小作文和多张图片，并交给 {@link CheckInManager}
 * 保存为一条打卡记录。</p>
 */
class CheckInFormActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CITY = "measurement_city"
        const val EXTRA_STATION_NAME = "station_name"

        private const val REQUEST_PICK_IMAGES = 5001
        private const val REQUEST_TAKE_PHOTO = 5002

        private val DAY_FORMAT = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    }

    private lateinit var tvStation: TextView
    private lateinit var tvDate: TextView
    private lateinit var etNote: EditText
    private lateinit var etEssay: EditText
    private lateinit var imageListContainer: LinearLayout
    private val pendingImages: MutableList<String> = ArrayList()
    private var pendingDate: String? = null
    private var cameraTmpFile: File? = null
    private lateinit var checkInManager: CheckInManager

    /** 初始化表单、日期和待提交图片预览。 */
    override fun onCreate(@Nullable savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_check_in_form)

        checkInManager = CheckInManager(this)
        pendingDate = DAY_FORMAT.format(Date())

        initViews()
        renderImagePreview()
    }

    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        val btnBack: Button = findViewById(R.id.btnBack)
        val btnAddImages: Button = findViewById(R.id.btnAddImages)
        val btnTakePhoto: Button = findViewById(R.id.btnTakePhoto)
        val btnClearImages: Button = findViewById(R.id.btnClearImages)
        val btnSave: Button = findViewById(R.id.btnSave)

        tvStation = findViewById(R.id.tvStation)
        tvDate = findViewById(R.id.tvDate)
        etNote = findViewById(R.id.etNote)
        etEssay = findViewById(R.id.etEssay)
        imageListContainer = findViewById(R.id.imageListContainer)

        val station = intent.getStringExtra(EXTRA_STATION_NAME)
        tvStation.text = if (TextUtils.isEmpty(station)) "请选择站点" else "" + station
        tvDate.text = pendingDate

        btnBack.setOnClickListener { finish() }
        tvDate.setOnClickListener { showDatePicker() }
        btnAddImages.setOnClickListener { pickImages() }
        btnTakePhoto.setOnClickListener { takePhoto() }
        btnClearImages.setOnClickListener {
            pendingImages.clear()
            renderImagePreview()
        }
        btnSave.setOnClickListener { save() }

        val btnBold: Button = findViewById(R.id.btnBold)
        val btnItalic: Button = findViewById(R.id.btnItalic)
        val btnHeading: Button = findViewById(R.id.btnHeading)
        btnBold.setOnClickListener { applyEssayFormat(etEssay, "<b>", "</b>") }
        btnItalic.setOnClickListener { applyEssayFormat(etEssay, "<i>", "</i>") }
        btnHeading.setOnClickListener { applyEssayFormat(etEssay, "<h3>", "</h3>") }
    }

    /**
     * 渲染图片预览。
     */
    private fun renderImagePreview() {
        imageListContainer.removeAllViews()
        if (pendingImages.isEmpty()) return

        val inflater = LayoutInflater.from(this)
        for (i in pendingImages.indices) {
            val index = i
            val row = inflater.inflate(R.layout.item_checkin_image, imageListContainer, false)
            val iv: ImageView = row.findViewById(R.id.ivPhoto)
            val btnDelete: Button = row.findViewById(R.id.btnDeletePhoto)

            val bmp: Bitmap? = ImageUtils.decodeBase64(pendingImages[index])
            if (bmp != null) {
                iv.setImageBitmap(bmp)
                // ---- 核心修改：动态调整宽高 ----
                val params = iv.layoutParams
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                iv.layoutParams = params
                iv.adjustViewBounds = true
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
            } else {
                iv.setImageResource(android.R.drawable.ic_menu_gallery)
                // 占位图也可以使用相同逻辑，或保留默认
            }

            btnDelete.setOnClickListener {
                pendingImages.removeAt(index)
                renderImagePreview()
            }
            imageListContainer.addView(row)
        }
    }

    /**
     * 从相册选择图片。
     */
    private fun pickImages() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "image/*"
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(Intent.createChooser(intent, "选择打卡照片"), REQUEST_PICK_IMAGES)
    }

    /**
     * 调起相机拍照并读取结果。
     */
    private fun takePhoto() {
        try {
            val dir = File(cacheDir, "checkin_images")
            if (!dir.exists()) dir.mkdirs()
            cameraTmpFile = File(dir, "form_photo_" + System.currentTimeMillis() + ".jpg")
            val uri = FileProvider.getUriForFile(this, "com.rabbitc.subway.fileprovider", cameraTmpFile!!)
            val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivityForResult(intent, REQUEST_TAKE_PHOTO)
        } catch (e: Exception) {
            Toast.makeText(this, "无法启动相机", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 弹出日期选择器。
     */
    private fun showDatePicker() {
        val cal = Calendar.getInstance()
        try {
            val d = DAY_FORMAT.parse(pendingDate)
            if (d != null) cal.time = d
        } catch (ignored: Exception) {
        }
        android.app.DatePickerDialog(
            this,
            { view, year, month, dayOfMonth ->
                val picked = Calendar.getInstance()
                picked.set(year, month, dayOfMonth)
                pendingDate = DAY_FORMAT.format(picked.time)
                tvDate.text = pendingDate
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    /**
     * 处理子页面或系统选择器返回的结果。
     *
     * @param requestCode 请求码
     * @param resultCode 结果码
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, @Nullable data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uris: MutableList<Uri> = ArrayList()
        if (requestCode == REQUEST_PICK_IMAGES && data != null) {
            val clipData: ClipData? = data.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    val uri = clipData.getItemAt(i).uri
                    if (uri != null) uris.add(uri)
                }
            } else {
                data.data?.let { uris.add(it) }
            }
        } else if (requestCode == REQUEST_TAKE_PHOTO && cameraTmpFile != null) {
            uris.add(Uri.fromFile(cameraTmpFile))
        }
        for (uri in uris) {
            val base64 = ImageUtils.compressToBase64(this, uri)
            if (!base64.isNullOrEmpty() && !pendingImages.contains(base64)) pendingImages.add(base64)
        }
        renderImagePreview()
    }

    /**
     * 应用作文排版格式。
     *
     * @param editText 编辑文本 参数
     * @param prefix prefix 参数
     * @param suffix suffix 参数
     */
    private fun applyEssayFormat(editText: EditText, prefix: String, suffix: String) {
        val start = editText.selectionStart
        val end = editText.selectionEnd
        val selected = editText.text.subSequence(start, end).toString()
        editText.text.replace(start, end, prefix + selected + suffix)
    }

    /**
     * 在光标处插入作文文本。
     *
     * @param editText 编辑文本 参数
     * @param text 文本
     */
    private fun insertEssayText(editText: EditText, text: String) {
        val start = Math.max(editText.selectionStart, 0)
        editText.text.insert(start, text)
    }

    /**
     * 把数据持久化到本地存储。
     */
    private fun save() {
        val station = intent.getStringExtra(EXTRA_STATION_NAME)
        if (TextUtils.isEmpty(station)) {
            Toast.makeText(this, "未指定站点", Toast.LENGTH_SHORT).show()
            return
        }
        val record = CheckInRecord(station, System.currentTimeMillis(), 0.0, 0.0, -1.0)
        val city = intent.getStringExtra(EXTRA_CITY)
        record.city = if (TextUtils.isEmpty(city)) DataCache.getInstance().keyCity else city
        record.note = etNote.text.toString().trim()
        record.date = pendingDate
        record.essay = etEssay.text.toString().trim()
        record.images = ArrayList(pendingImages)
        record.imageBase64 = if (pendingImages.isEmpty()) null else pendingImages[0]
        checkInManager.addRecord(record)
        Toast.makeText(this, "打卡成功：" + station, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }
}
