package com.rabbitc.subway.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.rabbitc.subway.R
import com.rabbitc.subway.data.StationValue

/**
 * 批量查询结果列表适配器：把序号 / 站名 / 距离 / 时间 / 路费填进紧凑表行。
 * <p>
 * 配色统一由 {@code item_station_row.xml} 定义（数值列用主蓝强调），适配器不再逐格染背景色：
 * 旧版绿→黄→红渐变块与 QQ 单色强调色体系冲突，也和 44dp 紧凑表行的观感不搭。
 * </p>
 */
class StationListAdapter(
    private val data: List<StationValue>
) : BaseAdapter() {

    // ---------- BaseAdapter 实现 ----------
    /**
     * 返回数据列表的总条目数。
     *
     * @return 站点数据列表的大小
     */
    override fun getCount(): Int {
        return data.size
    }

    /**
     * 获取指定位置的站点数据对象。
     *
     * @param position 列表位置索引
     * @return 对应位置的 {@link StationValue} 对象
     */
    override fun getItem(position: Int): Any {
        return data[position]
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
     * 创建或复用列表项视图，根据位置对应的站点数据显示排名、站名、距离、时间、路费。
     *
     * @param position    列表位置索引
     * @param convertView 可复用的旧视图，可能为 {@code null}
     * @param parent      父视图容器
     * @return 填充了数据的列表项视图
     */
    @SuppressLint("DefaultLocale")
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val itemView = if (convertView == null) {
            LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_station_row, parent, false)
        } else {
            convertView
        }

        val item = data[position]

        val tvIndex: TextView = itemView.findViewById(R.id.tvIndex)
        val tvStation: TextView = itemView.findViewById(R.id.tvStation)
        val tvDistance: TextView = itemView.findViewById(R.id.tvDistance)
        val tvValue: TextView = itemView.findViewById(R.id.tvValue)
        val tvTime: TextView = itemView.findViewById(R.id.tvTime)

        tvIndex.setText((position + 1).toString())
        tvStation.setText(item.station)
        tvDistance.setText(String.format("%.1f", item.distance))
        tvTime.setText(String.format("%.1f", item.time))
        tvValue.setText(String.format("%.1f", item.fare))

        return itemView
    }
}
