package com.rabbitc.subway.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.ListView
import com.rabbitc.subway.adapter.LineLegendAdapter
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.LineLegendItem
import com.rabbitc.subway.utils.LegendBuilder

/**
 * 线路图例列表视图，封装 {@link ListView} 并与 {@link LineLegendAdapter} 配合使用。
 * <p>
 * 支持从 {@link DataCache} 缓存加载图例数据、设置选中线路、以及通过
 * {@link OnItemSelectedListener} 和 {@link OnItemLongClickListener} 回调交互事件。
 * </p>
 *
 * @see LineLegendAdapter
 * @see LineLegendItem
 * @see LegendBuilder
 */
class LegendListView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ListView(context, attrs, defStyleAttr) {

    private var adapter: LineLegendAdapter? = null
    private var onItemSelectedListener: OnItemSelectedListener? = null
    private var onItemLongClickListener: OnItemLongClickListener? = null

    init {
        initView(context)
    }

    /**
     * 初始化组件内部状态。
     *
     * @param context 上下文
     */
    private fun initView(context: Context) {
        setDivider(null)
        setDividerHeight(0)
        isVerticalScrollBarEnabled = true
    }

    /**
     * 设置图例数据列表。首次调用会创建适配器并绑定；后续调用会更新数据。
     *
     * @param items 图例数据列表
     */
    fun setItems(items: List<LineLegendItem>?) {
        val current = adapter
        if (current == null) {
            val created = LineLegendAdapter(context, items)
            // 将已保存的监听传给适配器
            if (onItemSelectedListener != null) {
                created.setOnItemSelectedListener(onItemSelectedListener)
            }
            if (onItemLongClickListener != null) {
                created.setOnItemLongClickListener(onItemLongClickListener)
            }
            adapter = created
            setAdapter(created)
        } else {
            current.updateItems(items)
            current.notifyDataSetChanged()
        }
    }

    /**
     * 设置当前选中的线路名称，列表将高亮对应条目。
     *
     * @param lineName 线路名称
     */
    fun setSelectedLine(lineName: String?) {
        adapter?.setSelectedLineName(lineName)
    }

    /**
     * 设置条目选中监听器，在创建适配器时同步传递。
     *
     * @param listener 选中监听器，可为 {@code null}
     */
    fun setOnItemSelectedListener(listener: OnItemSelectedListener?) {
        this.onItemSelectedListener = listener
        adapter?.setOnItemSelectedListener(listener)
    }

    /**
     * 设置条目长按监听器，在创建适配器时同步传递。
     *
     * @param listener 长按监听器，可为 {@code null}
     */
    fun setOnItemLongClickListener(listener: OnItemLongClickListener?) {
        this.onItemLongClickListener = listener
        adapter?.setOnItemLongClickListener(listener)
    }

    // ---------- 回调接口 ----------
    /**
     * 图例条目选中回调接口。
     */
    fun interface OnItemSelectedListener {
        /**
         * 当用户点击某条线路图例时回调。
         *
         * @param item 被选中的图例数据
         */
        fun onItemSelected(item: LineLegendItem)
    }

    /**
     * 图例条目长按回调接口。
     */
    fun interface OnItemLongClickListener {
        /**
         * 当用户长按某条线路图例时回调。
         *
         * @param item 被长按的图例数据
         */
        fun onItemLongClick(item: LineLegendItem)
    }
}
