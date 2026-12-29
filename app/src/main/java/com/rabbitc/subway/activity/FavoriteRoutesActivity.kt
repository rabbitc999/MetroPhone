package com.rabbitc.subway.activity

import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.rabbitc.subway.R
import com.rabbitc.subway.adapter.FuzzyStationAdapter
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.FavoriteRoute
import com.rabbitc.subway.utils.FavoriteRouteManager
import com.rabbitc.subway.utils.StationUtils
import java.util.ArrayList
import java.util.Locale

/**
 * 收藏路线管理页面。
 *
 * <p>仅显示当前城市的收藏路线，并提供查看、编辑、删除和排序入口。</p>
 */
class FavoriteRoutesActivity : AppCompatActivity() {

    private lateinit var manager: FavoriteRouteManager
    private lateinit var container: LinearLayout
    private var currentCity: String? = null
    private val routes: MutableList<FavoriteRoute> = ArrayList()
    /** 搜索过滤后，列表行对应的 routes 真实下标。 */
    private val visibleIndices: MutableList<Int> = ArrayList()
    private lateinit var searchInput: EditText
    private lateinit var tvEditStart: TextView
    private lateinit var tvEditEnd: TextView
    private lateinit var tvEditLabel: TextView
    private var query = ""
    private var selectedIndex = -1

    /** 初始化收藏路线管理器并加载当前城市的路线列表。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_favorite_routes)
        manager = FavoriteRouteManager(this)
        currentCity = DataCache.getInstance().keyCity

        val btnBack: Button = findViewById(R.id.btnBack)
        btnBack.setOnClickListener { finish() }
        container = findViewById(R.id.favoriteListContainer)

        // 设计稿 13：44dp 搜索胶囊 + 修改收藏路线 field-line 卡
        searchInput = findViewById(R.id.searchInput)
        tvEditStart = findViewById(R.id.tvEditStart)
        tvEditEnd = findViewById(R.id.tvEditEnd)
        tvEditLabel = findViewById(R.id.tvEditLabel)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = if (s == null) "" else s.toString().trim()
                refreshList()
            }
        })
        val editLineClick = View.OnClickListener { v ->
            if (selectedIndex < 0 || selectedIndex >= routes.size) {
                Toast.makeText(this, "请先选择一条收藏路线", Toast.LENGTH_SHORT).show()
                return@OnClickListener
            }
            showEditDialog(routes[selectedIndex], selectedIndex)
        }
        findViewById<View>(R.id.editStartLine).setOnClickListener(editLineClick)
        findViewById<View>(R.id.editEndLine).setOnClickListener(editLineClick)
        findViewById<View>(R.id.editLabelLine).setOnClickListener(editLineClick)

        refreshList()
    }

    /** 搜索匹配标签、起点或终点。 */
    private fun matches(route: FavoriteRoute, keyword: String): Boolean {
        if (keyword.isEmpty()) return true
        val lower = keyword.lowercase(Locale.getDefault())
        return (route.label?.lowercase(Locale.getDefault())?.contains(lower) == true)
            || (route.start?.lowercase(Locale.getDefault())?.contains(lower) == true)
            || (route.end?.lowercase(Locale.getDefault())?.contains(lower) == true)
    }

    /** 把选中路线回填到修改收藏路线卡。 */
    private fun updateEditCard(route: FavoriteRoute?) {
        if (tvEditStart == null) return
        tvEditStart.text = if (route == null) "—" else route.start
        tvEditEnd.text = if (route == null) "—" else route.end
        tvEditLabel.text = if (route == null || TextUtils.isEmpty(route.label)) "—" else route.label
    }

    /**
     * 刷新列表数据。
     */
    private fun refreshList() {
        routes.clear()
        for (route in manager.loadRoutes()) {
            if (!TextUtils.isEmpty(currentCity) && currentCity != route.keyCity) continue
            routes.add(route)
        }

        container.removeAllViews()
        visibleIndices.clear()
        val shown: MutableList<FavoriteRoute> = ArrayList()
        for (i in routes.indices) {
            if (matches(routes[i], query)) {
                shown.add(routes[i])
                visibleIndices.add(i)
            }
        }

        if (selectedIndex >= routes.size) selectedIndex = -1
        updateEditCard(if (selectedIndex >= 0) routes[selectedIndex] else null)

        if (shown.isEmpty()) {
            val empty = TextView(this)
            empty.text = if (query.isEmpty()) "暂无当前城市的收藏路线" else "没有匹配的收藏路线"
            empty.gravity = Gravity.CENTER
            empty.textSize = 14f
            empty.setTextColor(resources.getColor(R.color.qq_muted))
            empty.setPadding(0, dp(24), 0, dp(24))
            container.addView(empty)
            return
        }

        for (pos in shown.indices) {
            val route = shown[pos]
            val realIndex = visibleIndices[pos]

            val item = layoutInflater.inflate(R.layout.item_favorite_route, container, false)
            val label: TextView = item.findViewById(R.id.tvFavoriteLabel)
            val sub: TextView = item.findViewById(R.id.tvFavoriteRoute)
            label.text = if (TextUtils.isEmpty(route.label))
                route.start + " → " + route.end
            else
                route.label
            sub.text = route.start + " → " + route.end

            item.setOnClickListener { v ->
                selectedIndex = realIndex
                updateEditCard(routes[realIndex])
                showRouteDialog(routes[realIndex], realIndex)
            }
            item.setOnLongClickListener { v ->
                selectedIndex = realIndex
                updateEditCard(routes[realIndex])
                showManageMenu(routes[realIndex], realIndex)
                true
            }
            container.addView(item)
        }
    }

    /**
     * 显示路线编辑对话框。
     *
     * @param route 路线 参数
     * @param index 索引
     */
    private fun showRouteDialog(route: FavoriteRoute, index: Int) {
        val options = arrayOf("修改", "删除", "取消")
        AlertDialog.Builder(this)
            .setTitle(route.start + " → " + route.end)
            .setItems(options) { dialog, which ->
                if (which == 0) showEditDialog(route, index)
                else if (which == 1) deleteRoute(index)
            }
            .show()
    }

    /**
     * 显示管理菜单。
     *
     * @param route 路线 参数
     * @param index 索引
     */
    private fun showManageMenu(route: FavoriteRoute, index: Int) {
        val options = arrayOf("上移", "下移", "修改", "删除")
        AlertDialog.Builder(this)
            .setTitle("管理收藏路线")
            .setItems(options) { dialog, which ->
                if (which == 0) moveRoute(index, -1)
                else if (which == 1) moveRoute(index, 1)
                else if (which == 2) showEditDialog(route, index)
                else if (which == 3) deleteRoute(index)
            }
            .show()
    }

    /**
     * 显示编辑对话框。
     *
     * @param route 路线 参数
     * @param index 索引
     */
    private fun showEditDialog(route: FavoriteRoute, index: Int) {
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dp(16), dp(16), dp(16), dp(8))

        val etStart = AutoCompleteTextView(this)
        etStart.setAdapter(FuzzyStationAdapter(this, StationUtils.getActiveStationList()))
        etStart.threshold = 1
        etStart.setHint("起点站")
        etStart.setText(route.start)
        layout.addView(etStart)

        val etEnd = AutoCompleteTextView(this)
        etEnd.setAdapter(FuzzyStationAdapter(this, StationUtils.getActiveStationList()))
        etEnd.threshold = 1
        etEnd.setHint("终点站")
        etEnd.setText(route.end)
        layout.addView(etEnd)

        val etLabel = EditText(this)
        etLabel.setHint("标签，选填")
        etLabel.setText(route.label)
        layout.addView(etLabel)

        AlertDialog.Builder(this)
            .setTitle("修改收藏路线")
            .setView(layout)
            .setPositiveButton("保存") { dialog, which ->
                val start = etStart.text.toString().trim()
                val end = etEnd.text.toString().trim()
                val label = etLabel.text.toString().trim()
                if (start.isEmpty() || end.isEmpty()) {
                    Toast.makeText(this, "起点和终点不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                route.start = start
                route.end = end
                route.label = label
                routes[index] = route
                saveRoutes()
                refreshList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 调整收藏路线顺序。
     *
     * @param index 索引
     * @param delta delta 参数
     */
    private fun moveRoute(index: Int, delta: Int) {
        val target = index + delta
        if (index < 0 || target < 0 || target >= routes.size) return
        val route = routes.removeAt(index)
        routes.add(target, route)
        saveRoutes()
        refreshList()
    }

    /**
     * 删除收藏路线。
     *
     * @param index 索引
     */
    private fun deleteRoute(index: Int) {
        AlertDialog.Builder(this)
            .setTitle("删除收藏路线")
            .setMessage("确定删除吗？")
            .setPositiveButton("删除") { dialog, which ->
                routes.removeAt(index)
                saveRoutes()
                refreshList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 保存收藏路线。
     */
    private fun saveRoutes() {
        val all = manager.loadRoutes()
        // 先移除当前城市的所有记录，再按当前排序写入
        all.removeIf { r -> !TextUtils.isEmpty(currentCity) && currentCity == r.keyCity }
        all.addAll(routes)
        manager.saveRoutes(all)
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
