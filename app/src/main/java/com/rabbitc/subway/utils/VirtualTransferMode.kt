package com.rabbitc.subway.utils

import android.content.Context

/**
 * 虚拟换乘开关（全局，默认开启）。
 *
 * <p>关闭后路径规划不再使用 {@code virtual_transfers}（异名站之间的站外步行换乘），
 * 例如 梅塘 ↔ 深理工、复兴门 ↔ 太平桥。状态保存在
 * {@code SharedPreferences("app_settings")}，键名 {@code virtual_transfer}。</p>
 *
 * <p>与 {@link FutureMode} 一样做静态缓存；没有注入 Context 时（纯算法/单元测试）
 * 按默认开启返回。</p>
 */
class VirtualTransferMode private constructor() {

    companion object {
        private const val PREFS = "app_settings"
        private const val KEY_ENABLED = "virtual_transfer"

        @Volatile
        private var cached: Boolean? = null
        private var appContext: Context? = null

        /** 注入 Context，保证首次读取能拿到已保存的值。 */
        @JvmStatic
        fun init(context: Context?) {
            if (context != null) {
                appContext = context.applicationContext
            }
        }

        /** 是否允许虚拟换乘；未注入 Context 时默认开启。 */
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

        /** 写入并立即生效；调用方负责提示用户重新规划。 */
        @JvmStatic
        fun setEnabled(context: Context?, enabled: Boolean) {
            init(context)
            cached = enabled
            val target = appContext ?: context
            ConfigStore.putBoolean(target, KEY_ENABLED, enabled)
        }

        /** 仅供单元测试：直接改内存缓存，{@code null} 表示清空缓存。 */
        @JvmStatic
        fun setCachedForTest(value: Boolean?) {
            cached = value
        }
    }
}
