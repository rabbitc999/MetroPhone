package com.rabbitc.subway.utils

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import com.rabbitc.subway.data.CheckInRecord
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.ArrayList

/**
 * 站点打卡管理器 — 打卡记录的增、删、查、导出。
 *
 * <p>数据以 JSON 数组形式存储在 SharedPreferences 中，按时间倒序排列
 * （最新打卡在前）。可通过 {@link #exportAsJson()} 导出全部记录，
 * 供 TCP 同步到 MetroEditor PC 端。</p>
 *
 * @see CheckInRecord
 */
class CheckInManager(context: Context) {

    // ---------- 常量 ----------
    companion object {
        private const val PREF_NAME = "station_checkins"
        private const val KEY_RECORDS = "records"
        /** 最大保存条数，超出后丢弃最旧的记录 */
        private const val MAX_RECORDS = 500

        /**
         * 将单条记录转换为 JSON 对象。
         */
        private fun recordToJson(r: CheckInRecord): JSONObject {
            val obj = JSONObject()
            try {
                obj.put("city", if (r.city != null) r.city else "")
                obj.put("station", r.station)
                obj.put("timestamp", r.timestamp)
                obj.put("longitude", r.longitude)
                obj.put("latitude", r.latitude)
                obj.put("distance", r.distance)
                obj.put("note", if (r.note != null) r.note else "")
                obj.put("essay", if (r.essay != null) r.essay else "")
                obj.put("date", if (r.date != null) r.date else "")
                obj.put("image", if (r.imageBase64 != null) r.imageBase64 else "")
                val imagesArray = JSONArray()
                if (r.images != null) {
                    for (image in r.images!!) {
                        if (!TextUtils.isEmpty(image)) imagesArray.put(image)
                    }
                }
                obj.put("images", imagesArray)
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
                    val value = array.optString(i, "")
                    if (!TextUtils.isEmpty(value)) result.add(value)
                }
            }
            return result
        }
    }

    // ---------- 成员变量 ----------
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // ---------- 公共 API ----------

    /**
     * 加载所有打卡记录（按时间倒序，最新在前）。
     *
     * @return 打卡记录列表
     */
    fun loadRecords(): MutableList<CheckInRecord> {
        val json = prefs.getString(KEY_RECORDS, "")
        // SharedPreferences 只保存字符串；空值直接视为“尚无记录”。
        if (TextUtils.isEmpty(json)) {
            return ArrayList()
        }
        return try {
            val array = JSONArray(json)
            val records = ArrayList<CheckInRecord>(array.length())
            // 按保存顺序恢复记录，调用方可直接用于倒序列表展示。
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val record = CheckInRecord()
                record.city = obj.optString("city", "")
                record.station = obj.getString("station")
                record.timestamp = obj.getLong("timestamp")
                record.longitude = obj.optDouble("longitude", 0.0)
                record.latitude = obj.optDouble("latitude", 0.0)
                record.distance = obj.optDouble("distance", 0.0)
                record.note = obj.optString("note", "")
                record.essay = obj.optString("essay", "")
                record.date = obj.optString("date", "")
                record.imageBase64 = obj.optString("image", "")
                record.images = parseStringList(obj, "images")
                if (record.images.isEmpty() && !TextUtils.isEmpty(record.imageBase64)) {
                    record.images.add(record.imageBase64!!)
                }
                if (!record.images.isEmpty()) {
                    record.imageBase64 = record.images[0]
                }
                record.images = parseStringList(obj, "images")
                if (record.images.isEmpty() && !TextUtils.isEmpty(record.imageBase64)) {
                    record.images.add(record.imageBase64!!)
                }
                if (!record.images.isEmpty()) {
                    record.imageBase64 = record.images[0]
                }
                records.add(record)
            }
            records
        } catch (e: JSONException) {
            e.printStackTrace()
            ArrayList()
        }
    }

    /**
     * 添加一条打卡记录（插入到最前），超出上限时移除最旧记录。
     *
     * @param record 打卡记录
     */
    fun addRecord(record: CheckInRecord) {
        var records = loadRecords()
        // 新打卡插入头部；裁剪尾部即可保留最新 MAX_RECORDS 条。
        records.add(0, record)
        if (records.size > MAX_RECORDS) {
            records = ArrayList(records.subList(0, MAX_RECORDS))
        }
        saveRecords(records)
    }

    /**
     * 更新一条打卡记录（按城市 + 站点 + 时间戳定位原记录）。
     */
    fun updateRecord(oldRecord: CheckInRecord, newRecord: CheckInRecord) {
        val records = loadRecords()
        for (i in records.indices) {
            if (records[i].sameAs(oldRecord)) {
                records[i] = newRecord
                saveRecords(records)
                return
            }
        }
    }

    /**
     * 根据索引删除一条打卡记录。
     *
     * @param index 索引（从 0 开始）
     */
    fun removeRecord(index: Int) {
        val records = loadRecords()
        if (index >= 0 && index < records.size) {
            records.removeAt(index)
            saveRecords(records)
        }
    }

    /**
     * 清空全部打卡记录。
     */
    fun clearAll() {
        prefs.edit().remove(KEY_RECORDS).apply()
    }

    /**
     * 批量删除打卡记录。
     *
     * <p>按 [CheckInRecord#sameAs] 匹配删除，不要传索引——列表页是过滤/分页后的视图，
     * 视图下标与 {@link #loadRecords()} 的全量下标对不上，按索引删会删错条目。
     * 一次读写完成，避免逐条 {@link #removeRecord} 反复落盘。</p>
     *
     * @param targets 要删除的记录（只用于比对，不要求是同一个对象）
     * @return 实际删除的条数
     */
    fun removeRecords(targets: Collection<CheckInRecord>?): Int {
        if (targets == null || targets.isEmpty()) return 0
        val all = loadRecords()
        val before = all.size
        val kept = ArrayList<CheckInRecord>(before)
        for (record in all) {
            var hit = false
            for (target in targets) {
                if (record.sameAs(target)) {
                    hit = true
                    break
                }
            }
            if (!hit) kept.add(record)
        }
        val removed = before - kept.size
        if (removed > 0) saveRecords(kept)
        return removed
    }

    /**
     * 获取打卡记录数量。
     */
    fun getCount(): Int {
        return loadRecords().size
    }

    /**
     * 导出全部打卡记录为 JSON 字符串（用于 TCP 传输到 PC 端）。
     *
     * <p>格式：{"count": N, "records": [...]}</p>
     *
     * @return JSON 字符串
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
     * 从 JSON 合并导入打卡记录（用于接收 PC 端推送，按站点+时间戳去重）。
     *
     * <p>JSON 格式与 {@link #exportAsJson()} 相同。</p>
     *
     * @param json PC 端推送的 JSON 字符串
     * @return 合并导入的新增条数（-1 表示 JSON 解析失败）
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
                val record = CheckInRecord()
                record.city = obj.optString("city", "")
                record.station = obj.optString("station", "")
                record.timestamp = obj.optLong("timestamp", 0)
                record.longitude = obj.optDouble("longitude", 0.0)
                record.latitude = obj.optDouble("latitude", 0.0)
                record.distance = obj.optDouble("distance", 0.0)
                record.note = obj.optString("note", "")
                record.essay = obj.optString("essay", "")
                record.date = obj.optString("date", "")
                record.imageBase64 = obj.optString("image", "")
                record.images = parseStringList(obj, "images")
                if (record.images.isEmpty() && !TextUtils.isEmpty(record.imageBase64)) {
                    record.images.add(record.imageBase64!!)
                }
                if (!record.images.isEmpty()) {
                    record.imageBase64 = record.images[0]
                }

                if (record.station.isNullOrEmpty() || record.timestamp <= 0) continue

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
                // 合并完成后重新排序并限长，保证本地与远端同步后的顺序一致。
                // 按时间戳倒序（最新在前）后保存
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

    // ---------- 私有方法 ----------

    /**
     * 保存打卡记录列表（覆盖式写入）。
     */
    private fun saveRecords(records: List<CheckInRecord>) {
        val array = JSONArray()
        for (r in records) {
            array.put(recordToJson(r))
        }
        prefs.edit().putString(KEY_RECORDS, array.toString()).apply()
    }
}
