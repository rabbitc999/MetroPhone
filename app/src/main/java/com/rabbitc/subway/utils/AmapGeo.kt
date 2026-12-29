package com.rabbitc.subway.utils

import android.content.SharedPreferences
import android.text.TextUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 高德 Web 服务地址解析的三件套：POI 搜索、geocode、regeo。
 *
 * <p>通勤距离页（详细地址 → 最近站）和设置页（住处设置）共用。
 * 没填 API Key 时调用方自行降级成手填最近地铁站 + 步行距离。</p>
 *
 * <p>坐标口径：本类所有输入输出都是 GCJ-02（高德的坐标系）。要和 WGS-84 的
 * GPS 坐标打交道，先用 {@link CoordinateUtils#toGcj02IfInChina} 转换。</p>
 */
class AmapGeo private constructor() {

    companion object {
        /** 默认步行速度：米/分钟（≈ 4.8 km/h）。 */
        const val DEFAULT_WALK_SPEED = 80f
        /** 默认步行距离膨胀系数：直线距离 × 1.3 ≈ 实际走路里程。 */
        const val DEFAULT_WALK_INFLATE = 1.3f

        // ==================== 步行参数（commute_settings 里可配置） ====================

        /** 步行速度（米/分钟），clamp 到 [20, 200]。 */
        @JvmStatic
        fun walkSpeed(prefs: SharedPreferences): Float {
            return parseFloat(prefs.getString("walk_speed", ""), DEFAULT_WALK_SPEED, 20f, 200f)
        }

        /** 步行距离膨胀系数（直线 → 实际步行里程），clamp 到 [1.0, 3.0]。 */
        @JvmStatic
        fun walkInflate(prefs: SharedPreferences): Float {
            return parseFloat(prefs.getString("walk_inflate", ""), DEFAULT_WALK_INFLATE, 1.0f, 3.0f)
        }

        /** 直线距离按膨胀系数折算成估测步行距离，取整到 10 米。 */
        @JvmStatic
        fun inflateWalkMeters(straightMeters: Double, inflate: Float): Long {
            return Math.round(straightMeters * inflate / 10) * 10
        }

        /** 步行距离 → 步行分钟数（按配置速度），保留 1 位小数。 */
        @JvmStatic
        fun walkMinutes(walkMeters: Double, speedMPerMin: Float): Double {
            if (speedMPerMin <= 0) return 0.0
            return Math.round(walkMeters / speedMPerMin * 10) / 10.0
        }

        /**
         * 解析float。
         *
         * @param raw raw 参数
         * @param def def 参数
         * @param min min 参数
         * @param max max 参数
         * @return 计算得到的浮点数值
         */
        private fun parseFloat(raw: String?, def: Float, min: Float, max: Float): Float {
            if (raw == null || raw.trim().isEmpty()) return def
            return try {
                val v = raw.trim().toFloat()
                maxOf(min, minOf(max, v))
            } catch (e: NumberFormatException) {
                def
            }
        }

        /**
         * 地址 → 坐标。POI 搜索优先（能搜到楼栋，比 geocode 准：
         * 雪花科创城润智研发中心1栋 geocode 会错配到龙岗，POI 才是宝安），
         * POI 没结果再退回 geocode。
         */
        @JvmStatic
        fun resolveAddress(address: String?, city: String?, apiKey: String?): DoubleArray? {
            val poi = poiSearch(address, city, apiKey)
            return poi ?: geocode(address, city, apiKey)
        }

        /** 高德 POI 搜索：地址关键词 → 第一个命中的坐标。失败返回 null。 */
        @JvmStatic
        fun poiSearch(keywords: String?, city: String?, apiKey: String?): DoubleArray? {
            val url = StringBuilder("https://restapi.amap.com/v3/place/text?key=")
                .append(apiKey)
                .append("&keywords=").append(urlEncode(keywords))
                .append("&output=JSON&offset=5")
            appendCity(url, city)
            return readLocation(url.toString(), "pois")
        }

        /** 高德 geocode：结构化地址 → 坐标。失败返回 null。 */
        @JvmStatic
        fun geocode(address: String?, city: String?, apiKey: String?): DoubleArray? {
            val url = StringBuilder("https://restapi.amap.com/v3/geocode/geo?key=")
                .append(apiKey)
                .append("&address=").append(urlEncode(address))
                .append("&output=JSON")
            appendCity(url, city)
            return readLocation(url.toString(), "geocodes")
        }

        /** 高德逆地理编码：坐标 → 详细地址（formatted_address）。失败返回 null。 */
        @JvmStatic
        fun regeo(lon: Double, lat: Double, apiKey: String?): String? {
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(
                    "https://restapi.amap.com/v3/geocode/regeo?key=" + apiKey
                        + "&location=" + lon + "," + lat + "&output=JSON"
                )
                conn = open(url)
                val root = JSONObject(readAll(conn))
                if ("1" != root.optString("status")) return null
                val regeo = root.optJSONObject("regeocode")
                regeo?.optString("formatted_address", "")
            } catch (e: Exception) {
                null
            } finally {
                disconnect(conn)
            }
        }

        // ==================== 内部 ====================

        /** 从 place/text 或 geocode/geo 的响应里取第一个 location。 */
        private fun readLocation(url: String, arrayKey: String): DoubleArray? {
            var conn: HttpURLConnection? = null
            return try {
                conn = open(URL(url))
                val root = JSONObject(readAll(conn))
                if ("1" != root.optString("status")) return null
                val items: JSONArray? = root.optJSONArray(arrayKey)
                if (items == null || items.length() == 0) return null
                val location = items.getJSONObject(0).optString("location")
                if (TextUtils.isEmpty(location)) return null
                val parts = location.split(",")
                if (parts.size < 2) return null
                doubleArrayOf(parts[0].toDouble(), parts[1].toDouble())
            } catch (e: Exception) {
                null
            } finally {
                disconnect(conn)
            }
        }

        /**
         * 追加城市。
         *
         * @param url 链接 参数
         * @param city 城市
         */
        private fun appendCity(url: StringBuilder, city: String?) {
            if (!TextUtils.isEmpty(city)) url.append("&city=").append(urlEncode(city))
        }

        /**
         * 链接encode。
         *
         * @param s s 参数
         * @return 结果字符串
         */
        private fun urlEncode(s: String?): String? {
            return try {
                URLEncoder.encode(s!!, "UTF-8")
            } catch (e: Exception) {
                s
            }
        }

        /**
         * 打开并载入指定数据。
         *
         * @param url 链接 参数
         * @return HttpURLConnection 实例
         */
        @Throws(Exception::class)
        private fun open(url: URL): HttpURLConnection {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            return conn
        }

        /**
         * 读取all。
         *
         * @param conn conn 参数
         * @return 结果字符串
         */
        @Throws(Exception::class)
        private fun readAll(conn: HttpURLConnection): String {
            val reader = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8"))
            val response = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: break
                response.append(line)
            }
            return response.toString()
        }

        /**
         * 断开。
         *
         * @param conn conn 参数
         */
        private fun disconnect(conn: HttpURLConnection?) {
            if (conn != null) conn.disconnect()
        }
    }
}
