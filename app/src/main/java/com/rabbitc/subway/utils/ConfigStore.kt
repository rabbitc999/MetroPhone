package com.rabbitc.subway.utils

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * 全局配置存储：把未来模式 / 虚拟换乘 / 防沉迷三个开关整体存到手机文件
 * {@code filesDir/config.json}，App 重启后按文件恢复。
 *
 * <p>以前每项各写一个 SharedPreferences 键，换机/清数据后容易只剩一半；
 * 这里统一成一个 JSON 文件，任何开关变化都会整份重写。</p>
 */
class ConfigStore private constructor() {

    companion object {
        private const val FILE_NAME = "config.json"

        private var cache: JSONObject? = null

        /**
         * 文件。
         *
         * @param context 上下文
         * @return File 实例
         */
        @JvmStatic
        fun file(context: Context): File {
            return File(context.applicationContext.filesDir, FILE_NAME)
        }

        /**
         * 从本地存储读取数据。
         *
         * @param context 上下文
         * @return JSONObject 实例
         */
        private fun load(context: Context): JSONObject = synchronized(ConfigStore::class.java) {
            val cached = cache
            if (cached != null) return@synchronized cached
            var obj = JSONObject()
            val f = file(context)
            if (f.exists()) {
                try {
                    FileInputStream(f).use { input ->
                        val buf = ByteArray(f.length().toInt())
                        val n = input.read(buf)
                        if (n > 0) {
                            obj = JSONObject(String(buf, 0, n, StandardCharsets.UTF_8))
                        }
                    }
                } catch (ignored: Exception) {
                    // 文件损坏就当空配置，下次写入会重建
                }
            }
            cache = obj
            obj
        }

        /** 读一个布尔配置；没有记录时先从旧 SharedPreferences 迁移，再回默认值。 */
        @JvmStatic
        fun getBoolean(context: Context?, key: String, def: Boolean): Boolean =
            synchronized(ConfigStore::class.java) {
                if (context == null) return@synchronized def
                try {
                    val obj = load(context)
                    if (obj.has(key)) return@synchronized obj.getBoolean(key)
                    // 旧版本把三项分别存在 app_settings 里，这里做一次迁移
                    val legacy = context.applicationContext
                        .getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                        .getBoolean(key, def)
                    obj.put(key, legacy)
                    save(context, obj)
                    legacy
                } catch (e: Exception) {
                    def
                }
            }

        /** 写一个布尔配置并立即整份保存到手机。 */
        @JvmStatic
        fun putBoolean(context: Context?, key: String, value: Boolean) {
            synchronized(ConfigStore::class.java) {
                if (context == null) return@synchronized
                try {
                    val obj = load(context)
                    obj.put(key, value)
                    save(context, obj)
                } catch (ignored: Exception) {
                }
            }
        }

        /**
         * 把数据持久化到本地存储。
         *
         * @param context 上下文
         * @param obj obj 参数
         */
        private fun save(context: Context, obj: JSONObject) {
            val f = file(context)
            val parent = f.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            FileOutputStream(f).use { out ->
                out.write(obj.toString(2).toByteArray(StandardCharsets.UTF_8))
            }
        }
    }
}
