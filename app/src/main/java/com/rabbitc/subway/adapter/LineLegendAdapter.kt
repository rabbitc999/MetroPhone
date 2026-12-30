package com.rabbitc.subway.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.rabbitc.subway.R
import com.rabbitc.subway.data.LineLegendItem
import com.rabbitc.subway.widget.LegendListView

/**
 * 线路图例列表适配器，用于展示地铁线路的颜色块、名称、标签和长度信息。
 * <p>
 * 支持单条线路选中高亮、标签着色（单独计费/分段运营/有快车/环线）等功能。
 * 通过 {@link LegendListView.OnItemSelectedListener} 和 {@link LegendListView.OnItemLongClickListener} 回调交互事件。
 * </p>
 *
 * @see LegendListView
 * @see LineLegendItem
 */
class LineLegendAdapter(
    private val context: Context,
    private var items: List<LineLegendItem>?
) : BaseAdapter() {

    private var selectedLineName: String? = null
    private var itemSelectedListener: LegendListView.OnItemSelectedListener? = null
    private var itemLongClickListener: LegendListView.OnItemLongClickListener? = null

    // ---------- 设置监听器 ----------
    /**
     * 设置条目选中监听器，当用户点击某条线路图例时回调。
     *
     * @param listener 选中监听器，可为 {@code null}
     */
    fun setOnItemSelectedListener(listener: LegendListView.OnItemSelectedListener?) {
        this.itemSelectedListener = listener
    }

    /**
     * 设置条目长按监听器，当用户长按某条线路图例时回调。
     *
     * @param listener 长按监听器，可为 {@code null}
     */
    fun setOnItemLongClickListener(listener: LegendListView.OnItemLongClickListener?) {
        this.itemLongClickListener = listener
    }

    /**
     * 设置当前选中的线路名称，触发列表刷新以高亮对应条目。
     *
     * @param lineName 线路名称
     */
    fun setSelectedLineName(lineName: String?) {
        this.selectedLineName = lineName
        notifyDataSetChanged()
    }

    /**
     * 更新线路图例数据列表并刷新视图。
     *
     * @param newItems 新的图例数据列表
     */
    fun updateItems(newItems: List<LineLegendItem>?) {
        this.items = newItems
        notifyDataSetChanged()
    }

    // ---------- BaseAdapter 实现 ----------
    /**
     * 返回图例列表的条目数。
     *
     * @return 条目数量，若数据为空则返回 0
     */
    override fun getCount(): Int {
        return items?.size ?: 0
    }

    /**
     * 获取指定位置的图例数据对象。
     *
     * @param position 列表位置索引
     * @return 对应位置的 {@link LineLegendItem} 对象
     */
    override fun getItem(position: Int): LineLegendItem {
        return items!![position]
    }

    /**
     * 获取指定位置的条目 ID。
     *
     * @param position 列表位置索引
     * @return 位置索引作为条目 ID
     */
    override fun getItemId(position: Int): Long {
        return position.toLong()
    }

    /**
     * 创建或复用图例列表项视图，设置线路颜色块、名称、标签和长度信息。
     * <p>
     * 选中的条目会显示高亮背景；支持多色线路的颜色块拼接显示。
     * 条目绑定单击和长按监听器，通过 {@link LegendListView.OnItemSelectedListener} 和
     * {@link LegendListView.OnItemLongClickListener} 回调。
     * </p>
     *
     * @param position    列表位置索引
     * @param convertView 可复用的旧视图，可能为 {@code null}
     * @param parent      父视图容器
     * @return 填充了图例数据的列表项视图
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder: ViewHolder
        val itemView: View = if (convertView == null) {
            val inflated = LayoutInflater.from(context).inflate(R.layout.item_line_legend, parent, false)
            holder = ViewHolder()
            holder.scrollView = inflated.findViewById(R.id.itemScrollView)
            holder.content = inflated.findViewById(R.id.itemContent)
            holder.colorContainer = inflated.findViewById(R.id.colorContainer)
            holder.nameView = inflated.findViewById(R.id.legend_name)
            holder.tagsContainer = inflated.findViewById(R.id.legend_tags_container)
            holder.lengthView = inflated.findViewById(R.id.legend_length)
            inflated.tag = holder
            inflated
        } else {
            holder = convertView.tag as ViewHolder
            convertView
        }

        val item = getItem(position)

        // ---------- 选中高亮 ----------
        val isSelected = item.lineName == selectedLineName
        if (isSelected) {
            val selectedBg = GradientDrawable()
            selectedBg.shape = GradientDrawable.RECTANGLE
            selectedBg.cornerRadius = 8f
            selectedBg.setColor(ContextCompat.getColor(context, R.color.selected_item_bg))
            holder.content.background = selectedBg
        } else {
            holder.content.setBackgroundColor(Color.TRANSPARENT)
        }

        // ---------- 设置名称和长度 ----------
        holder.nameView.text = item.lineName
        holder.lengthView.text = item.lengthStr

        // ---------- 颜色块 ----------
        holder.colorContainer.removeAllViews()
        val colors = item.colors
        if (colors != null && colors.isNotEmpty()) {
            for (color in colors) {
                val colorView = createColorView(color)
                holder.colorContainer.addView(colorView)
            }
        } else {
            // 默认灰色占位
            val placeholder = createColorView(ContextCompat.getColor(context, R.color.qq_muted))
            holder.colorContainer.addView(placeholder)
        }

        // ---------- 标签 ----------
        holder.tagsContainer.removeAllViews()
        val tags = item.tags
        if (tags != null) {
            for (tag in tags) {
                if (tag == null || TextUtils.isEmpty(tag)) continue
                val tagView = createTagView(tag)
                holder.tagsContainer.addView(tagView)
            }
        }

        // ---------- 点击和长按监听 ----------
        holder.content.setOnClickListener {
            if (itemSelectedListener != null) {
                itemSelectedListener!!.onItemSelected(item)
            }
        }

        holder.content.setOnLongClickListener {
            if (itemLongClickListener != null) {
                itemLongClickListener!!.onItemLongClick(item)
                true
            } else {
                false
            }
        }

        return itemView
    }

    // ---------- 辅助方法 ----------
    /**
     * 创建一个颜色块 View。
     *
     * @param color 颜色 int 值
     * @return 48×48 像素的颜色块 View
     */
    private fun createColorView(color: Int): View {
        val view = View(context)
        val params = LinearLayout.LayoutParams(48, 48)
        params.setMargins(0, 0, 8, 0)
        view.layoutParams = params
        view.setBackgroundColor(color)
        return view
    }

    /**
     * 创建一个标签 TextView，具有圆角背景和白色文字。
     *
     * @param tagText 标签文本，如"单独计费"、"环线"等
     * @return 设置了样式的标签 TextView
     */
    private fun createTagView(tagText: String): TextView {
        val tagView = TextView(context)
        tagView.text = tagText
        tagView.textSize = 10f
        tagView.setTextColor(ContextCompat.getColor(context, R.color.white))
        tagView.setPadding(6, 2, 6, 2)

        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.cornerRadius = 4f
        drawable.setColor(getTagColor(tagText))
        tagView.background = drawable

        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.marginEnd = 4
        tagView.layoutParams = params
        return tagView
    }

    /**
     * 根据标签文本返回对应颜色。
     *
     * @param tag 标签文本
     * @return 标签背景颜色 int 值，未知标签返回灰色
     */
    private fun getTagColor(tag: String): Int {
        return when (tag) {
            "单独计费" -> ContextCompat.getColor(context, R.color.qq_danger)
            "分段运营" -> ContextCompat.getColor(context, R.color.qq_warn)
            "有快车" -> ContextCompat.getColor(context, R.color.qq_blue)
            "环线" -> ContextCompat.getColor(context, R.color.qq_blue_dark)
            "有支线" -> ContextCompat.getColor(context, R.color.qq_blue)
            "未来延伸" -> ContextCompat.getColor(context, R.color.qq_blue)
            "未来缩减" -> ContextCompat.getColor(context, R.color.qq_warn)
            "未来撤销" -> ContextCompat.getColor(context, R.color.qq_danger)
            else -> ContextCompat.getColor(context, R.color.qq_muted)
        }
    }

    /**
     * 列表项视图持有者，缓存子视图引用以提升滚动性能。
     */
    class ViewHolder {
        lateinit var scrollView: HorizontalScrollView
        lateinit var content: LinearLayout
        lateinit var colorContainer: LinearLayout
        lateinit var tagsContainer: LinearLayout
        lateinit var nameView: TextView
        lateinit var lengthView: TextView
    }
}
