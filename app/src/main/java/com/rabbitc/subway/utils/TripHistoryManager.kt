package com.rabbitc.subway.utils

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import com.rabbitc.subway.data.RouteSegment
import com.rabbitc.subway.data.TripHistory
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * 历史行程管理器 — 行程记录的增、删、查。
 *
 * <p>数据以 JSON 数组形式存储在 SharedPreferences 中，按时间倒序排列
 * （最近行程在前）。行程记录在路线规划成功后自动保存。</p>
 *
 * @see TripHistory
 */
class TripHistoryManager(context: Context) {

    companion object {
        private const val PREF_NAME = "trip_history"
        private const val KEY_RECORDS = "records"
        private const val MAX_RECORDS = 200

        /**
         * 构建路线键。
         *
         * @param record 记录 参数
         * @return 结果字符串
         */
        private fun buildRouteKey(record: TripHistory): String {
            val sb = StringBuilder()
            sb.append(record.startStation).append('|').append(record.endStation)
            sb.append('|').append(record.distanceKm)
            sb.append('|').append(record.transfers)
            sb.append('|').append(record.fare)
            sb.append('|').append(record.timeMinutes)
            sb.append('|').append(record.mode)
            if (record.pathNodes != null) {
                sb.append('|').append(record.pathNodes!!.joinToString(","))
            }
            return sb.toString()
        }

        /**
         * 记录转为JSON。
         *
         * @param r r 参数
         * @return JSONObject 实例
         */
        private fun recordToJson(r: TripHistory): JSONObject {
            val obj = JSONObject()
            try {
                obj.put("city", if (r.city != null) r.city else "")
                obj.put("start", r.startStation)
                obj.put("end", r.endStation)
                obj.put("timestamp", r.timestamp)
                obj.put("distanceKm", r.distanceKm)
                obj.put("transfers", r.transfers)
                obj.put("fare", r.fare)
                obj.put("timeMinutes", r.timeMinutes)
                obj.put("mode", if (r.mode != null) r.mode else "")
                obj.put("specialMoney", r.specialMoney)
                obj.put("stationCount", r.stationCount)
                obj.put("stations", stringListToJson(r.stations))
                obj.put("pathNodes", stringListToJson(r.pathNodes))
                obj.put("segments", segmentsToJson(r.segments))
            } catch (e: JSONException) {
                e.printStackTrace()
            }
            return obj
        }

        /**
         * 把分隔符文本解析为字符串列表。
         *
         * @param obj obj 参数
         * @param key 键
         * @return 结果列表
         */
        private fun parseStringList(obj: JSONObject, key: String): MutableList<String> {
            val result = ArrayList<String>()
            val array = obj.optJSONArray(key)
            if (array != null) {
                for (i in 0 until array.length()) {
                    result.add(array.optString(i, ""))
                }
            }
            return result
        }

        /**
         * string列表转为JSON。
         *
         * @param list 列表
         * @return JSONArray 实例
         */
        private fun stringListToJson(list: List<String>?): JSONArray {
            val array = JSONArray()
            if (list != null) {
                for (s in list) {
                    array.put(if (s == null) "" else s)
                }
            }
            return array
        }

        /**
         * 解析segments。
         *
         * @param array 数组 参数
         * @return 结果列表
         */
        private fun parseSegments(array: JSONArray?): MutableList<RouteSegment> {
            val segments = ArrayList<RouteSegment>()
            if (array == null) return segments
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                segments.add(
                    RouteSegment(
                        obj.optString("startStation", ""),
                        obj.optString("lineId", ""),
                        obj.optString("lineName", ""),
                        obj.optString("direction", ""),
                        obj.optString("endStation", ""),
                        obj.optInt("stationCount", 0),
                        obj.optBoolean("isOutStationTransfer", false),
                        obj.optString("dirKey", "")
                    )
                )
            }
            return segments
        }

        /**
         * segments转为JSON。
         *
         * @param segments segments 参数
         * @return JSONArray 实例
         */
        private fun segmentsToJson(segments: List<RouteSegment>?): JSONArray {
            val array = JSONArray()
            if (segments == null) return array
            for (seg in segments) {
                val obj = JSONObject()
                try {
                    obj.put("startStation", seg.startStation)
                    obj.put("lineId", seg.lineId)
                    obj.put("lineName", seg.lineName)
                    obj.put("direction", seg.direction)
                    obj.put("endStation", seg.endStation)
                    obj.put("stationCount", seg.stationCount)
                    obj.put("isOutStationTransfer", seg.isOutStationTransfer)
                    obj.put("dirKey", seg.dirKey)
                } catch (e: JSONException) {
                    e.printStackTrace()
                }
                array.put(obj)
            }
            return array
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /**
     * 加载记录。
     *
     * @return 结果列表
     */
    fun loadRecords(): MutableList<TripHistory> {
        val json = prefs.getString(KEY_RECORDS, "")
        // 历史记录是可选数据；首次使用或清空后返回空列表。
        if (TextUtils.isEmpty(json)) {
            return ArrayList()
        }
        return try {
            val array = JSONArray(json)
            val records = ArrayList<TripHistory>(array.length())
            // JSON 数组本身已经按时间倒序保存，因此无需额外排序。
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val record = TripHistory()
                record.city = obj.optString("city", "")
                record.startStation = obj.getString("start")
                record.endStation = obj.getString("end")
                record.timestamp = obj.getLong("timestamp")
                record.distanceKm = obj.optDouble("distanceKm", 0.0)
                record.transfers = obj.optInt("transfers", 0)
                record.fare = obj.optDouble("fare", 0.0)
                record.timeMinutes = obj.optDouble("timeMinutes", 0.0)
                record.mode = obj.optString("mode", "")
                record.specialMoney = obj.optDouble("specialMoney", 0.0)
                record.stationCount = obj.optInt("stationCount", 0)
                record.stations = parseStringList(obj, "stations")
                record.pathNodes = parseStringList(obj, "pathNodes")
                record.segments = parseSegments(obj.optJSONArray("segments"))
                records.add(record)
            }
            records
        } catch (e: JSONException) {
            e.printStackTrace()
            ArrayList()
        }
    }

    /**
     * 添加记录。
     *
     * @param record 记录 参数
     */
    fun addRecord(record: TripHistory) {
        var records = loadRecords()
        // 新路线置顶，超出容量时丢弃最旧的尾部记录。
        records.add(0, record)
        if (records.size > MAX_RECORDS) {
            records = ArrayList(records.subList(0, MAX_RECORDS))
        }
        saveRecords(records)
    }

    /**
     * 删除记录。
     *
     * @param index 索引
     */
    fun removeRecord(index: Int) {
        val records = loadRecords()
        if (index >= 0 && index < records.size) {
            records.removeAt(index)
            saveRecords(records)
        }
    }

    /**
     * 删除行程信息完全相同的重复记录，仅保留最新一条。
     */
    fun removeDuplicateRoutes() {
        val records = loadRecords()
        // LinkedHashMap 保留首次出现顺序，同时用时间戳挑出同一路线的最新记录。
        val unique = LinkedHashMap<String, TripHistory>()
        for (record in records) {
            val key = buildRouteKey(record)
            val existing = unique[key]
            if (existing == null || record.timestamp > existing.timestamp) {
                unique[key] = record
            }
        }
        val deduplicated = ArrayList(unique.values)
        if (deduplicated.size != records.size) {
            deduplicated.sortWith(Comparator { a, b -> java.lang.Long.compare(b.timestamp, a.timestamp) })
            saveRecords(deduplicated)
        }
    }

    /**
     * 清空all。
     */
    fun clearAll() {
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    /**
     * 返回列表项总数。
     *
     * @return 计算得到的整数值
     */
    fun getCount(): Int {
        return loadRecords().size
    }

    /**
     * 导出作为JSON。
     *
     * @return 结果字符串
     */
    fun exportAsJson(): String {
        val records = loadRecords()
        val root = JSONObject()
        val array = JSONArray()
        try {
            for (r in records) {
                array.put(recordToJson(r))
            }
            root.put("count", records.size)
            root.put("records", array)
        } catch (e: JSONException) {
            e.printStackTrace()
        }
        return root.toString()
    }

    /**
     * 合并从JSON。
     *
     * @param json  JSON 文本
     * @return 计算得到的整数值
     */
    fun mergeFromJson(json: String?): Int {
        if (TextUtils.isEmpty(json)) return 0
        return try {
            val root = JSONObject(json!!)
            val array = root.optJSONArray("records") ?: return -1

            var existing = loadRecords()
            var added = 0
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val record = TripHistory()
                record.city = obj.optString("city", "")
                record.startStation = obj.getString("start")
                record.endStation = obj.getString("end")
                record.timestamp = obj.getLong("timestamp")
                record.distanceKm = obj.optDouble("distanceKm", 0.0)
                record.transfers = obj.optInt("transfers", 0)
                record.fare = obj.optDouble("fare", 0.0)
                record.timeMinutes = obj.optDouble("timeMinutes", 0.0)
                record.mode = obj.optString("mode", "")
                record.specialMoney = obj.optDouble("specialMoney", 0.0)
                record.stationCount = obj.optInt("stationCount", 0)
                record.stations = parseStringList(obj, "stations")
                record.pathNodes = parseStringList(obj, "pathNodes")
                record.segments = parseSegments(obj.optJSONArray("segments"))

                var duplicate = false
                for (e in existing) {
                    if (e.sameAs(record)) {
                        duplicate = true
                        break
                    }
                }
                if (!duplicate) {
                    existing.add(record)
                    added++
                }
            }

            if (added > 0) {
                // 远端记录合并后统一排序并执行容量裁剪。
                existing.sortWith(Comparator { a, b -> java.lang.Long.compare(b.timestamp, a.timestamp) })
                if (existing.size > MAX_RECORDS) {
                    existing = ArrayList(existing.subList(0, MAX_RECORDS))
                }
                saveRecords(existing)
            }
            added
        } catch (e: JSONException) {
            e.printStackTrace()
            -1
        }
    }

    /**
     * 保存记录。
     *
     * @param records 记录 参数
     */
    private fun saveRecords(records: List<TripHistory>) {
        val array = JSONArray()
        for (r in records) {
            array.put(recordToJson(r))
        }
        prefs.edit().putString(KEY_RECORDS, array.toString()).apply()
    }
}
