package com.rabbitc.subway.activity

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.annotation.Nullable
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataLoader
import com.rabbitc.subway.data.MapFileInfo
import com.rabbitc.subway.network.SyncCallback
import com.rabbitc.subway.network.TcpSyncClient
import com.rabbitc.subway.utils.RouteSession
import java.io.File
import java.io.IOException

/**
 * 地图文件管理：列出可用地图、导入、导出、删除、重命名（内部文件）。
 */
class MapManageActivity : AppCompatActivity() {

    // ---------- 视图 ----------
    private var listView: ListView? = null
    private var adapter: MapAdapter? = null

    // ---------- 数据 ----------
    private var mapList: List<MapFileInfo> = emptyList()
    private var selectedPosition = -1 // -1 表示未选中
    private var tcpSyncClient: TcpSyncClient? = null

    // ---------- 生命周期 ----------
    /**
     * Activity/组件生命周期回调：创建时初始化视图、数据绑定与监听器。
     *
     * @param savedInstanceState 保存的实例状态
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_manage)

        initViews()
        setupListeners()
        refreshList()
    }

    /**
     * 处理子页面或系统选择器返回的结果。
     *
     * @param requestCode 请求码
     * @param resultCode 结果码
     * @param data 数据
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            val uri = data.data
            if (requestCode == REQUEST_IMPORT) {
                handleImport(uri)
            } else if (requestCode == REQUEST_EXPORT) {
                handleExport(uri)
            }
        }
    }

    // ---------- 初始化 ----------
    /**
     * 按 XML 布局 ID 查找并缓存视图引用。
     */
    private fun initViews() {
        listView = findViewById(R.id.listView)
        findViewById<View>(R.id.backMainBtn).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_import).setOnClickListener { importMap() }
        findViewById<View>(R.id.btn_export).setOnClickListener { exportSelected() }
        findViewById<View>(R.id.btn_refresh).setOnClickListener { refreshList() }
    }

    /**
     * 为视图绑定点击、长按、选择等事件监听。
     */
    private fun setupListeners() {
        // 单击：直接切换地图并返回主界面
        listView!!.setOnItemClickListener { _, _, position, _ ->
            val info = mapList[position]
            switchMapAndReturnMain(info.fileName)
        }

        // 长按：选中该项并弹出操作菜单（重命名 或 删除）
        listView!!.setOnItemLongClickListener { _, _, position, _ ->
            val info = mapList[position]
            if (!info.isInternal) {
                Toast.makeText(this, "内置地图不可操作", Toast.LENGTH_SHORT).show()
                return@setOnItemLongClickListener true
            }
            selectedPosition = position
            adapter!!.setSelectedPosition(selectedPosition)
            adapter!!.notifyDataSetChanged()
            showOperationDialog(info)
            true
        }

        findViewById<View>(R.id.syncBtn).setOnClickListener { showSyncDialog() }
    }

    /**
     * 切换当前地图后直接回到主界面。
     *
     * <p>这里必须清空整个任务栈，而不是只加 {@code CLEAR_TOP|SINGLE_TOP}：底栏切换会
     * finish 当前顶层页，从地图页进选择地图时栈里残留着旧 MapViewActivity；回主界面
     * 时 MainActivity 已不在栈中（早被 finish），用 CLEAR_TOP 只会新建一个压在旧地图页
     * 之上，随后再点地图时旧实例被复用，仍显示上一张地图。
     * {@code NEW_TASK|CLEAR_TASK} 保证任务栈只剩全新的 MainActivity。
     */
    private fun switchMapAndReturnMain(fileName: String?) {
        val success = DataLoader.loadMapByName(this, fileName)
        if (!success) {
            Toast.makeText(this, "地铁数据加载失败", Toast.LENGTH_LONG).show()
            return
        }

        // 旧城市的起终点/路径不能带进新地图。
        RouteSession.get().clearRoute()

        val cache = DataCache.getInstance()
        val stationCount = cache.stationIndex?.size ?: 0
        Toast.makeText(this,
            "已加载" + cache.keyCity + "地铁，共" + stationCount + "个站点",
            Toast.LENGTH_SHORT).show()

        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        startActivity(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(AppCompatActivity.OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(AppCompatActivity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
        finish()
    }

    // ---------- 操作对话框：重命名 / 删除 ----------
    /**
     * 显示operation对话框。
     *
     * @param info 信息 参数
     */
    private fun showOperationDialog(info: MapFileInfo) {
        val options = arrayOf("重命名", "删除")
        AlertDialog.Builder(this)
            .setTitle("操作文件: " + info.fileName)
            .setItems(options) { _, which ->
                if (which == 0) {
                    showRenameDialog(info)
                } else {
                    showDeleteConfirmDialog(info)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 重命名对话框 ----------
    /**
     * 显示rename对话框。
     *
     * @param info 信息 参数
     */
    private fun showRenameDialog(info: MapFileInfo) {
        val oldFile = File(DataLoader.getMapsDir(this), info.fileName)
        if (!oldFile.exists()) {
            Toast.makeText(this, "文件不存在，请刷新", Toast.LENGTH_SHORT).show()
            refreshList()
            return
        }

        // 输入框
        val input = EditText(this)
        input.setText(info.fileName)
        input.setSelection(info.fileName?.lastIndexOf('.') ?: -1) // 光标定位到扩展名前

        AlertDialog.Builder(this)
            .setTitle("重命名")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val newName = input.text.toString().trim()
                if (TextUtils.isEmpty(newName)) {
                    Toast.makeText(this, "文件名不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // 检查扩展名合法性（必须 .json 或 .bmetro）
                if (!newName.endsWith(".json") && !newName.endsWith(".bmetro")) {
                    Toast.makeText(this, "文件名必须以 .json 或 .bmetro 结尾", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // 检查是否与现有文件重名（排除自身）
                val newFile = File(DataLoader.getMapsDir(this), newName)
                if (newFile.exists()) {
                    Toast.makeText(this, "文件已存在，请换一个名称", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // 执行重命名
                val success = oldFile.renameTo(newFile)
                if (success) {
                    // 改过名的文件算用户自己的，别再被内置地图的刷新逻辑顶掉
                    DataLoader.unmarkUserImported(this, info.fileName)
                    DataLoader.markUserImported(this, newName)
                    Toast.makeText(this, "重命名成功", Toast.LENGTH_SHORT).show()
                    // 如果当前缓存的地图正好是这个文件，需要清除缓存并重新加载
                    val cache = DataCache.getInstance()
                    if (cache.jsonData != null && cache.jsonData!!.contains(oldFile.name)) {
                        // 简单处理：重新加载数据（可选择加载新文件）
                        cache.clear()
                        DataLoader.loadMapByName(this, newName)
                    }
                    refreshList()
                } else {
                    Toast.makeText(this, "重命名失败", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 列表刷新 ----------
    /**
     * 刷新列表数据。
     */
    private fun refreshList() {
        mapList = DataLoader.getAvailableMaps(this)
        if (adapter == null) {
            adapter = MapAdapter(mapList)
            listView!!.adapter = adapter
        } else {
            adapter!!.updateData(mapList)
        }
        // 检查选中位置是否有效
        if (selectedPosition >= mapList.size) {
            selectedPosition = -1
        }
        adapter!!.setSelectedPosition(selectedPosition)
        adapter!!.notifyDataSetChanged()

        val fileCount = findViewById<TextView>(R.id.tvFileCount)
        if (fileCount != null) {
            fileCount.text = mapList.size.toString() + " 个文件"
        }
    }

    // ---------- 导入导出 ----------
    /**
     * 导入地图。
     */
    private fun importMap() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        // .bmetro 是 gzip 压缩的 JSON，扩展名多样，几个 MIME 都收
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
            arrayOf("application/json", "application/octet-stream", "application/gzip"))
        startActivityForResult(intent, REQUEST_IMPORT)
    }

    /**
     * 导出选中。
     */
    private fun exportSelected() {
        if (selectedPosition == -1 || selectedPosition >= mapList.size) {
            Toast.makeText(this, "请先长按选中一个内部地图文件", Toast.LENGTH_SHORT).show()
            return
        }
        val info = mapList[selectedPosition]
        if (!info.isInternal) {
            Toast.makeText(this, "只能导出内部保存的地图", Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(DataLoader.getMapsDir(this), info.fileName)
        if (!file.exists()) {
            Toast.makeText(this, "文件已被删除，请刷新列表", Toast.LENGTH_SHORT).show()
            return
        }
        // 导出一律是 gzip 压缩的 .bmetro（线网 JSON），不再按原后缀走。
        val outName = (info.fileName ?: "").replace(Regex("\\.(json|bmetro)$"), "") + ".bmetro"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        // 报 octet-stream，避免系统按 MIME 给文件名补后缀
        intent.type = "application/octet-stream"
        intent.putExtra(Intent.EXTRA_TITLE, outName)
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    // ---------- 处理导入导出结果 ----------

    /**
     * 导入：格式识别和落盘都在 {@link DataLoader#importMap} 里，这里只做线程切换和提示。
     */
    private fun handleImport(uri: Uri?) {
        if (uri == null) return
        val fileName = getFileNameFromUri(this, uri)
        Toast.makeText(this, "正在导入...", Toast.LENGTH_SHORT).show()
        Thread({
            var saved: String? = null
            var error: String? = null
            try {
                contentResolver.openInputStream(uri).use { input ->
                    if (input == null) throw IOException("无法读取所选文件")
                    saved = DataLoader.importMap(this, input, fileName ?: "")
                }
            } catch (e: Exception) {
                Log.e(TAG, "导入异常", e)
                error = e.message
            }
            val actual = saved
            val err = error
            runOnUiThread {
                if (actual == null) {
                    val msg = if (err != null) "导入异常: " + err else "导入失败，格式无法识别或文件已损坏"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                Toast.makeText(this, "导入成功: " + actual, Toast.LENGTH_SHORT).show()
                DataLoader.loadMapByName(this, actual)
                refreshList()
            }
        }, "map-import").start()
    }

    /**
     * 导出：现压一个 .bmetro（gzip 线网 JSON），放后台线程避免卡 UI。
     */
    private fun handleExport(uri: Uri?) {
        if (selectedPosition == -1 || selectedPosition >= mapList.size) {
            Toast.makeText(this, "未选中有效文件", Toast.LENGTH_SHORT).show()
            return
        }
        val info = mapList[selectedPosition]
        if (info == null || !info.isInternal) {
            Toast.makeText(this, "未选中有效文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (uri == null) {
            Toast.makeText(this, "保存位置无效", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = info.fileName
        Toast.makeText(this, "正在导出...", Toast.LENGTH_SHORT).show()
        Thread({
            var ok = false
            var error: String? = null
            try {
                contentResolver.openOutputStream(uri).use { output ->
                    if (output == null) throw IOException("无法创建输出流，请检查存储权限")
                    ok = DataLoader.exportMapToStream(this, fileName ?: "", output)
                }
            } catch (e: Exception) {
                Log.e(TAG, "导出异常", e)
                error = e.message
            }
            val success = ok
            val err = error
            runOnUiThread {
                if (success) {
                    Toast.makeText(this, "导出成功: " + fileName, Toast.LENGTH_SHORT).show()
                } else {
                    val msg = if (err != null) "导出异常: " + err else "导出失败，文件可能已损坏"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }, "map-export").start()
    }

    // ---------- 删除确认对话框 ----------
    /**
     * 显示删除确认对话框。
     *
     * @param info 信息 参数
     */
    private fun showDeleteConfirmDialog(info: MapFileInfo) {
        AlertDialog.Builder(this)
            .setTitle("删除地图")
            .setMessage("确定要删除地图文件 \"" + info.fileName + "\" 吗？")
            .setPositiveButton("确定") { _, _ ->
                val deleted = DataLoader.deleteMapFile(this, info.fileName ?: "")
                if (deleted) {
                    Toast.makeText(this, "已删除: " + info.fileName, Toast.LENGTH_SHORT).show()
                    // 如果删除的是当前地图，清除缓存并重新加载
                    val cache = DataCache.getInstance()
                    cache.clear()
                    if (!DataLoader.loadData(this)) {
                        Toast.makeText(this, "无可用地图，请导入", Toast.LENGTH_LONG).show()
                    }
                    refreshList()
                } else {
                    Toast.makeText(this, "删除失败", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 工具方法 ----------

    // ---------- 内部适配器 ----------
    /**
     * 列表适配器：MapAdapter。
     */
    private inner class MapAdapter(data: List<MapFileInfo>) :
        ArrayAdapter<MapFileInfo>(this@MapManageActivity, R.layout.item_map_file, R.id.tvMapFileName, data) {
        private var selectedPos = -1

        /**
         * 设置选中位置。
         *
         * @param pos pos 参数
         */
        fun setSelectedPosition(pos: Int) {
            selectedPos = pos
        }

        /**
         * 更新数据。
         *
         * @param newData new数据 参数
         */
        fun updateData(newData: List<MapFileInfo>) {
            clear()
            addAll(newData)
            notifyDataSetChanged()
        }

        /**
         * Adapter 回调：按位置复用/创建列表项视图。
         *
         * @param position 列表位置
         * @return 视图对象
         */
        @SuppressLint("SetTextI18n")
        @NonNull
        override fun getView(position: Int, @Nullable convertView: View?, @NonNull parent: ViewGroup): View {
            val view = super.getView(position, convertView, parent)
            val title: TextView = view.findViewById(R.id.tvMapFileName)
            val info = getItem(position)!!
            val prefix = if (info.isInternal) "" else "[内置] "
            title.text = prefix + info.fileName

            // 选中高亮：统一使用 QQ 色板，不再硬编码 0xFFCCCCCC
            val selected = selectedPos == position && info.isInternal
            view.setBackgroundColor(this@MapManageActivity.resources.getColor(
                if (selected) R.color.qq_blue_soft else R.color.white))
            return view
        }
    }

    // ======================== TCP 设备同步 ========================

    /**
     * 显示设备同步对话框，输入服务端 IP 和端口后连接。
     */
    @SuppressLint("SetTextI18n")
    private fun showSyncDialog() {
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dpToPx(20), dpToPx(16), dpToPx(20), dpToPx(8))

        // 状态提示
        val tvStatus = TextView(this)
        tvStatus.setTextSize(12f)
        tvStatus.setPadding(0, 0, 0, dpToPx(12))

        val client = tcpSyncClient
        if (client != null && client.isConnected()) {
            tvStatus.text = "已连接: " + client.getServerName()
            tvStatus.setTextColor(resources.getColor(R.color.qq_blue_dark))
        } else {
            tvStatus.text = "未连接，请输入 MetroEditor 的 IP 和端口"
            tvStatus.setTextColor(resources.getColor(R.color.qq_muted))
        }
        layout.addView(tvStatus)

        // IP 输入
        val ipRow = createLabeledInput("IP地址", "192.168.1.100")
        layout.addView(ipRow)

        // 端口输入
        val portRow = createLabeledInput("端口", "28080")
        layout.addView(portRow)

        // 日志区
        val tvLog = TextView(this)
        tvLog.setTextSize(12f)
        tvLog.setTextColor(resources.getColor(R.color.qq_muted))
        tvLog.setPadding(0, dpToPx(12), 0, 0)
        tvLog.visibility = View.GONE
        layout.addView(tvLog)

        val builder = AlertDialog.Builder(this)
        builder.setTitle("设备同步")

        // 手机互传有独立页面（本机开监听 / 连到对方 / 看日志），这里只做一跳。
        builder.setNeutralButton("手机互传") { _, _ ->
            startActivity(Intent(this, SyncActivity::class.java))
        }

        // 根据连接状态显示不同按钮
        if (client != null && client.isConnected()) {
            builder.setPositiveButton("断开") { _, _ ->
                if (tcpSyncClient != null) {
                    tcpSyncClient!!.disconnect()
                    Toast.makeText(this, "已断开连接", Toast.LENGTH_SHORT).show()
                }
            }
            builder.setNegativeButton("关闭", null)
        } else {
            builder.setPositiveButton("连接") { _, _ ->
                val etIp = ipRow.getChildAt(1) as EditText
                val etPort = portRow.getChildAt(1) as EditText
                val host = etIp.text.toString().trim()
                val portStr = etPort.text.toString().trim()

                if (TextUtils.isEmpty(host)) {
                    Toast.makeText(this, "请输入 IP 地址", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                val port = portStr.toIntOrNull()
                if (port == null || port <= 0 || port > 65535) {
                    Toast.makeText(this, "端口无效", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                startTcpSync(host, port)
            }
            builder.setNegativeButton("取消", null)
        }

        builder.setView(layout)
        builder.show()
    }

    /**
     * 启动 TCP 同步客户端并连接到服务端。
     */
    private fun startTcpSync(host: String, port: Int) {
        if (tcpSyncClient != null) {
            tcpSyncClient!!.disconnect()
        }

        tcpSyncClient = TcpSyncClient(this, object : SyncCallback {
            /**
             * 网络连接建立回调。
             *
             * @param serverName 服务端名称 参数
             */
            override fun onConnected(serverName: String) {
                Toast.makeText(this@MapManageActivity,
                    "已连接到电脑端: " + serverName, Toast.LENGTH_LONG).show()
            }

            /**
             * 网络连接断开回调。
             *
             * @param reason 原因
             */
            override fun onDisconnected(reason: String) {
                Toast.makeText(this@MapManageActivity, "与电脑端断开连接: " + reason, Toast.LENGTH_SHORT).show()
            }

            /**
             * 同步完成回调。
             *
             * @param fileName 文件名称 参数
             * @param success success 参数
             * @param message 消息
             */
            override fun onDataSynced(fileName: String, success: Boolean, message: String) {
                if (success) {
                    Toast.makeText(this@MapManageActivity, "同步成功: " + fileName, Toast.LENGTH_LONG).show()
                    // 重新加载地图数据
                    DataLoader.loadMapByName(this@MapManageActivity, fileName)
                    rebuildAfterSync()
                } else {
                    Toast.makeText(this@MapManageActivity, "同步失败: " + message, Toast.LENGTH_LONG).show()
                }
            }

            /**
             * 日志回调：追加一条运行日志。
             *
             * @param message 消息
             */
            override fun onLog(message: String) {
                // 可选：记录日志，此处不显示
            }
        })

        tcpSyncClient!!.connect(host, port)
        Toast.makeText(this, "正在连接 " + host + ":" + port + "...", Toast.LENGTH_SHORT).show()
    }

    /**
     * 数据同步后重新构建地铁图和界面。
     */
    private fun rebuildAfterSync() {
        val cache = DataCache.getInstance()
        Toast.makeText(this, "已重新加载" + cache.keyCity + "地铁", Toast.LENGTH_LONG).show()
    }

    /**
     * 页面销毁时清理线程池资源。
     */
    override fun onDestroy() {
        super.onDestroy()

        // 断开 TCP 同步客户端
        if (tcpSyncClient != null) {
            tcpSyncClient!!.disconnect()
            tcpSyncClient = null
        }
    }

    /**
     * 创建一个水平布局：左侧固定宽度标签 + 右侧输入框
     */
    @SuppressLint("SetTextI18n")
    private fun createLabeledInput(labelText: String, defaultValue: String?): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dpToPx(4), 0, dpToPx(4))
        row.gravity = Gravity.CENTER_VERTICAL

        // 左侧标签（固定宽度，右对齐）
        val label = TextView(this)
        label.text = labelText + "："
        label.setTextSize(14f)
        label.setTextColor(resources.getColor(R.color.qq_text))
        label.width = dpToPx(60)  // 固定宽度，保证对齐
        label.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        label.setPadding(0, 0, dpToPx(8), 0)
        row.addView(label)

        // 右侧输入框
        val editText = EditText(this)
        editText.setText(defaultValue ?: "")
        editText.hint = "请输入" + labelText
        editText.isSingleLine = true
        editText.layoutParams = LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1.0f
        )
        row.addView(editText)

        return row
    }

    /**
     * 把 dp 密度无关尺寸换算为屏幕像素。
     *
     * @param dp dp 值
     * @return 计算得到的整数值
     */
    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density + 0.5f).toInt()
    }

    companion object {
        private const val TAG = "MapManage"

        // ---------- 常量 ----------
        private const val REQUEST_IMPORT = 1001
        private const val REQUEST_EXPORT = 1002

        /**
         * 从 Uri 中提取文件名。
         *
         * <p>优先通过 {@link android.provider.OpenableColumns#DISPLAY_NAME} 查询内容提供者
         * 获取显示名称；如果查询失败，则从 Uri 的路径中提取最后一段作为文件名。
         *
         * @param context 上下文
         * @param uri     文件 URI
         * @return 提取到的文件名，如果无法获取则返回 {@code null}
         */
        @JvmStatic
        fun getFileNameFromUri(context: Context, uri: Uri): String? {
            var fileName: String? = null
            if (uri.scheme == "content") {
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIndex != -1) {
                                fileName = cursor.getString(nameIndex)
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            if (fileName == null) {
                val path = uri.path
                if (path != null) {
                    val lastSlash = path.lastIndexOf('/')
                    if (lastSlash >= 0) {
                        fileName = path.substring(lastSlash + 1)
                    }
                }
            }
            return fileName
        }
    }
}
