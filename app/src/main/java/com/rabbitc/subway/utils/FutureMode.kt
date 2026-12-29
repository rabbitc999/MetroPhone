package com.rabbitc.subway.utils

import android.content.Context

/**
 * 未来模式（全局开关）。
 *
 * <p>开启后，路径规划会把数据中 {@code is_future = true} 的线路方向与远期站点当作可用，
 * 从而解锁尚未开通的线路（例如广州地铁 24 号线）。开关与高德 API Key 同在设置页，
 * 状态保存在 {@code SharedPreferences("app_settings")}。</p>
 *
 * <p>读取会被静态缓存，避免在绘图、列表过滤等高频路径里反复访问磁盘；
 * {@link #setEnabled(Context, boolean)} 会同步刷新缓存。</p>
 */
class FutureMode private constructor() {

    companion object {
        private const val PREFS = "app_settings"
        private const val KEY_ENABLED = "future_mode"

        @Volatile
        private var cached: Boolean? = null
        private var appContext: Context? = null

        /** 在 Activity 启动时注入 Context，保证首次 {@link #isEnabled()} 能读到已保存的值。 */
        @JvmStatic
        fun init(context: Context?) {
            if (context != null) {
                appContext = context.applicationContext
            }
        }

        /**
         * 是否开启未来模式。
         *
         * <p>未注入 Context 时返回 {@code false} 且不写缓存，避免纯算法/单元测试环境被误判。</p>
         */
        @JvmStatic
        fun isEnabled(): Boolean {
            val value = cached
            if (value != null) {
                return value
            }
            val context = appContext
            if (context == null) {
                return false
            }
            val result = ConfigStore.getBoolean(context, KEY_ENABLED, false)
            cached = result
            return result
        }

        /** 写入并立即生效；调用方负责提示用户重新规划。 */
        @JvmStatic
        fun setEnabled(context: Context?, enabled: Boolean) {
            init(context)
            cached = enabled
            val target = appContext ?: context
            ConfigStore.putBoolean(target, KEY_ENABLED, enabled)
        }
    }
}
