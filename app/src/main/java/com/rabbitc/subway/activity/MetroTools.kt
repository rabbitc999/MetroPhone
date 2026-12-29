package com.rabbitc.subway.activity

import android.content.Context
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.Gson
import com.rabbitc.subway.data.DataCache
import com.rabbitc.subway.data.DataLoader

/**
 * 地图编辑与实测页的共享入口与数据加载工具。
 */
class MetroTools(private val activity: AppCompatActivity) {

    /** 设计稿 17：覆盖与打卡预览已改为独立全屏 Activity，布局与数据绑定见 CoverageActivity。 */
    fun showCoverage() {
        activity.startActivity(Intent(activity, CoverageActivity::class.java))
    }

    companion object {
        /**
         * 加载激活地图。
         *
         * @param context 上下文
         * @param model model 参数
         */
        internal fun loadActiveMap(context: Context, model: MetroV2ViewModel): String {
            check(DataLoader.loadData(context)) { "当前没有可用的地铁地图" }
            val name = requireNotNull(DataLoader.getActiveMapName(context)) { "无法识别当前地图" }
            val json = requireNotNull(DataCache.getInstance().jsonData) { "无法读取当前地图" }
            model.open(name.substringBeforeLast('.'), json)
            context.getSharedPreferences("metro_measurement", Context.MODE_PRIVATE)
                .getString("session:$name", null)
                ?.let { model.restore(Gson().fromJson(it, MetroV2ViewModel.Session::class.java)) }
            return name
        }
    }
}
