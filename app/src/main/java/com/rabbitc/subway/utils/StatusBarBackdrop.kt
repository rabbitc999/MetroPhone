package com.rabbitc.subway.utils

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.rabbitc.subway.R

/**
 * 让状态栏与浅蓝标题栏连成一片。
 * <p>
 * Android 15（API 35）起，targetSdk 35 的应用被强制 edge-to-edge，{@code android:statusBarColor}
 * 与 {@code Window.setStatusBarColor()} 都已失效，状态栏区域会露出页面背景（#F5F6F8），
 * 于是系统状态栏一段灰 + 浅蓝标题栏一段被切成两块。
 * </p>
 * <p>
 * 这里不再和系统 API 较劲，而是在每个 Activity 的内容层顶部盖一条与标题栏同色（qq_head）的
 * {@link View}，高度取状态栏 inset。所有页面根布局都用 {@code fitsSystemWindows="true"}
 * 把内容让到状态栏下方，所以这条色带只覆盖空白区域，不会挡住真实内容，也不拦截触摸。
 * </p>
 * <p>
 * 时机很关键：只能挂在 {@code onActivityResumed} 再加，因为 {@code AppCompatDelegateImpl.setContentView}
 * 内部会先 {@code removeAllViews()}，在 onCreate 期间加进去的 View 会被清掉。
 * </p>
 * <p>
 * API 35 以下 {@code statusBarColor} 仍然生效（见 themes.xml），无需重复绘制。
 * </p>
 * <p>
 * 例外：声明了 {@link WindowManager.LayoutParams#FLAG_FULLSCREEN} 的页面
 * （如全屏地图 MapFullscreenActivity）本来就不要状态栏，这里直接跳过，
 * 否则色带会盖住这类页面最顶部的内容。
 * </p>
 */
class StatusBarBackdrop : Application.ActivityLifecycleCallbacks {

    companion object {
        private const val TAG = "status_bar_backdrop"

        /**
         * 判断backdrop是否成立。
         *
         * @param content content 参数
         * @return 是否满足条件
         */
        private fun hasBackdrop(content: ViewGroup): Boolean {
            for (i in 0 until content.childCount) {
                if (TAG == content.getChildAt(i).tag) {
                    return true
                }
            }
            return false
        }

        /** 兜底高度：优先读系统 status_bar_height，读不到给一个常见值。 */
        private fun statusBarHeight(context: Context): Int {
            val resources: Resources = context.resources
            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
            val height = if (id > 0) resources.getDimensionPixelSize(id) else 0
            return if (height > 0) height else Math.round(24 * resources.displayMetrics.density)
        }
    }

    /**
     * 响应组件resumed。
     *
     * @param activity 宿主 Activity
     */
    override fun onActivityResumed(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return
        }
        // 声明了 FLAG_FULLSCREEN 的页面（如全屏地图）本来就不要状态栏，
        // 再盖一条 qq_head 色带只会挡住内容顶部（地图的缩放按钮会被切掉半个）。
        if ((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0) {
            return
        }
        val content: ViewGroup? = activity.findViewById(android.R.id.content)
        if (content == null || hasBackdrop(content)) {
            return
        }

        val strip = View(activity)
        strip.tag = TAG
        strip.setBackgroundColor(ContextCompat.getColor(activity, R.color.qq_head))
        strip.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            statusBarHeight(activity),
            Gravity.TOP
        )
        content.addView(strip, params)

        // insets 可能还没分发，拿到真实高度后按需修正（取不到时保留资源里的默认高度）。
        val decor = activity.window.decorView
        decor.post {
            val insets: WindowInsetsCompat? = ViewCompat.getRootWindowInsets(decor)
            if (insets == null) {
                return@post
            }
            // 页面根布局的 fitsSystemWindows 用的是状态栏 ∪ 刘海的并集高度，
            // 只取 statusBars 会在有刘海/挖孔的设备上留下一条灰边。
            val bars: Insets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (bars.top > 0 && bars.top != params.height) {
                params.height = bars.top
                strip.layoutParams = params
            }
        }
    }

    // ---------- 其余生命周期回调无需处理 ----------

    /**
     * 响应组件created。
     *
     * @param activity 宿主 Activity
     * @param savedInstanceState 保存的实例状态
     */
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
    }

    /**
     * 响应组件started。
     *
     * @param activity 宿主 Activity
     */
    override fun onActivityStarted(activity: Activity) {
    }

    /**
     * 响应组件paused。
     *
     * @param activity 宿主 Activity
     */
    override fun onActivityPaused(activity: Activity) {
    }

    /**
     * 响应组件stopped。
     *
     * @param activity 宿主 Activity
     */
    override fun onActivityStopped(activity: Activity) {
    }

    /**
     * 响应组件保存instance状态。
     *
     * @param activity 宿主 Activity
     * @param outState 待保存状态
     */
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
    }

    /**
     * 响应组件destroyed。
     *
     * @param activity 宿主 Activity
     */
    override fun onActivityDestroyed(activity: Activity) {
    }
}
