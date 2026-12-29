package com.rabbitc.subway.utils

import android.content.Context

/**
 * 防沉迷模式（全局开关，默认开启）。
 *
 * <p>开启时，随机路线 / 最长路线的总时长上限为 <b>4 小时</b>；
 * 关闭后不再限制（只保留不短于最短路径 1.2 倍的下限）。
 * 状态保存在 {@code SharedPreferences("app_settings")} 的 {@code anti_addiction} 键。</p>
 */
class AntiAddictionMode private constructor() {

    companion object {
        private const val PREFS = "app_settings"
        private const val KEY_ENABLED = "anti_addiction"

        @Volatile
        private var cached: Boolean? = null
        private var appContext: Context? = null

        /**
         * 初始化组件内部状态。
         *
         * @param context 上下文
         */
        @JvmStatic
        fun init(context: Context?) {
            if (context != null) appContext = context.applicationContext
        }

        /** 是否开启防沉迷（默认开启；无 Context 时按开启处理）。 */
        @JvmStatic
        fun isEnabled(): Boolean {
            val value = cached
            if (value != null) return value
            val context = appContext
            if (context == null) return true
            val result = ConfigStore.getBoolean(context, KEY_ENABLED, true)
            cached = result
            return result
        }

        /** 随机 / 最长路线的时长上限（小时）；关掉防沉迷时给一个很大的值。 */
        @JvmStatic
        fun maxHours(): Double {
            return if (isEnabled()) 4.0 else 24.0 * 365
        }

        /**
         * 设置开关状态并即时生效。
         *
         * @param context 上下文
         * @param enabled 是否启用
         */
        @JvmStatic
        fun setEnabled(context: Context?, enabled: Boolean) {
            init(context)
            cached = enabled
            val target = appContext ?: context
            ConfigStore.putBoolean(target, KEY_ENABLED, enabled)
        }
    }
}
