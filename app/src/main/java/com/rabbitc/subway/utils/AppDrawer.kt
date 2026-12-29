package com.rabbitc.subway.utils

import android.app.Activity
import android.graphics.Rect
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.Nullable
import androidx.drawerlayout.widget.DrawerLayout
import com.rabbitc.subway.R
import com.rabbitc.subway.activity.AboutActivity
import com.rabbitc.subway.activity.CheckInActivity
import com.rabbitc.subway.activity.CityInfoActivity
import com.rabbitc.subway.activity.CoverageActivity
import com.rabbitc.subway.activity.FavoriteRoutesActivity
import com.rabbitc.subway.activity.JdListActivity
import com.rabbitc.subway.activity.MapManageActivity
import com.rabbitc.subway.activity.MapViewActivity
import com.rabbitc.subway.activity.MetroV2Activity
import com.rabbitc.subway.activity.SettingActivity
import com.rabbitc.subway.activity.StationDetectorActivity
import com.rabbitc.subway.activity.StationInfoActivity
import com.rabbitc.subway.activity.SyncActivity
import com.rabbitc.subway.activity.TripHistoryActivity
import java.util.Collections

/**
 * 左侧抽屉的通用绑定：布局上 <include layout="@layout/include_drawer_panel"/>
 * 放进各页的 DrawerLayout（id 固定 mainDrawer），代码里一行 {@link #bind}
 * 即可接上全部入口。查询页 MainActivity 因查看地图 / 城市详情要带
 * 起终点与回传结果，仍走自己的专用绑定，不用本类。
 */
class AppDrawer private constructor() {

    companion object {
        /**
         * 绑定抽屉宽度、入口点击、返回键与手势排除区。页面 setContentView 之后调用。
         * 查询页等需要特殊跳转参数的页面自行绑定同名控件即可，本方法对
         * 找不到的控件全部静默跳过。
         */
        @JvmStatic
        fun bind(activity: ComponentActivity) {
            val drawer: DrawerLayout = activity.findViewById<DrawerLayout>(R.id.mainDrawer) ?: return

            // 设计稿：抽屉宽度 = 屏宽 82%
            val drawerRoot = activity.findViewById<View>(R.id.drawerRoot)
            if (drawerRoot != null) {
                val lp0 = drawerRoot.layoutParams
                if (lp0 is DrawerLayout.LayoutParams) {
                    lp0.width = (activity.resources.displayMetrics.widthPixels * 0.82f).toInt()
                    drawerRoot.layoutParams = lp0
                }
            }

            // 标题栏菜单入口（首页之外的页面）：点击从左侧打开抽屉。
            val titleMenu = activity.findViewById<View>(R.id.imgTitleMenu)
            if (titleMenu != null) {
                titleMenu.setOnClickListener { drawer.openDrawer(android.view.Gravity.START) }
            }

            // 城市详情 / 查看地图 / 站点信息：顶层三页互相跳转，普通 start 即可
            // （顶层页之间由 BottomNavHelper/CLEAR_TOP 语义自然收敛，无需回传结果）。
            bindRow(activity, R.id.toCityInfoBtn, CityInfoActivity::class.java)
            bindRow(activity, R.id.showMapBtn, MapViewActivity::class.java)
            bindRow(activity, R.id.toStationInfoBtn, StationInfoActivity::class.java)
            bindRow(activity, R.id.mapFileBtn, MapManageActivity::class.java)
            bindRow(activity, R.id.syncBtn, SyncActivity::class.java)
            bindRow(activity, R.id.checkInBtn, CheckInActivity::class.java)
            bindRow(activity, R.id.tripHistoryBtn, TripHistoryActivity::class.java)
            bindRow(activity, R.id.jdAssistantBtn, JdListActivity::class.java)
            bindRow(activity, R.id.favoriteBtn, FavoriteRoutesActivity::class.java)
            bindRow(activity, R.id.stationDetectorBtn, StationDetectorActivity::class.java)
            bindRow(activity, R.id.coveragePreviewBtn, CoverageActivity::class.java)
            bindRow(activity, R.id.editMetroV2Btn, MetroV2Activity::class.java)
            bindRow(activity, R.id.drawerFootSettings, SettingActivity::class.java)

            // 关于作者是弹出的关于页，同样直接 start
            val about = View.OnClickListener {
                closeDrawer(drawer) {
                    activity.startActivity(android.content.Intent(activity, AboutActivity::class.java))
                }
            }
            setClick(activity, R.id.drawerFootAbout, drawer, about)

            // 返回键先收抽屉，再走默认返回
            activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
                /**
                 * OnBackPressedDispatcher 回调：处理返回键的自定义逻辑。
                 */
                override fun handleOnBackPressed() {
                    if (drawer.isDrawerVisible(android.view.Gravity.START)) {
                        drawer.closeDrawer(android.view.Gravity.START)
                    } else {
                        isEnabled = false
                        activity.onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            })

            excludeSystemGestureForDrawer(activity)
        }

        /**
         * 绑定行。
         *
         * @param activity 宿主 Activity
         * @param id 标识符
         * @param target 目标
         */
        private fun bindRow(activity: Activity, id: Int, target: Class<*>) {
            setClick(activity, id, null, View.OnClickListener {
                activity.startActivity(android.content.Intent(activity, target))
            })
        }

        private fun setClick(
            activity: Activity, id: Int, @Nullable drawer: DrawerLayout?,
            action: View.OnClickListener
        ) {
            val v = activity.findViewById<View>(id)
            if (v == null) return
            v.setOnClickListener { view ->
                if (drawer != null) {
                    closeDrawer(drawer) { action.onClick(view) }
                } else {
                    action.onClick(view)
                }
            }
        }

        /**
         * 关闭抽屉。
         *
         * @param drawer 抽屉 参数
         * @param action action 参数
         */
        private fun closeDrawer(drawer: DrawerLayout, action: Runnable) {
            // 等抽屉收起动画过半再跳，避免视觉上先跳页后收抽屉的闪动
            drawer.closeDrawer(android.view.Gravity.START)
            drawer.postDelayed(action, 150)
        }

        /**
         * 手势导航设备上左缘滑动默认触发系统返回。声明左缘手势排除区
         * （系统限制每侧最多 200dp，取竖直居中一段），保证该区域左滑优先
         * 打开抽屉而非触发返回（API 29+）。与查询页实现一致。
         */
        private fun excludeSystemGestureForDrawer(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            val decor = activity.window.decorView
            decor.viewTreeObserver.addOnGlobalLayoutListener {
                val density = activity.resources.displayMetrics.density
                val edgeWidth = (24 * density).toInt()
                val edgeHeight = (200 * density).toInt() // 系统上限 200dp，超出会被整体忽略
                val top = Math.max(0, (decor.height - edgeHeight) / 2)
                decor.systemGestureExclusionRects = Collections.singletonList(
                    Rect(0, top, edgeWidth, top + edgeHeight)
                )
            }
        }
    }
}
