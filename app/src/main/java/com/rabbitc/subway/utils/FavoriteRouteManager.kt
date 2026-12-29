package com.rabbitc.subway.utils

import android.content.Context
import android.content.SharedPreferences
import android.text.TextUtils
import com.rabbitc.subway.data.FavoriteRoute
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.ArrayList

/**
 * 收藏路线管理工具类，负责将用户收藏的路线（城市、起点、终点、标签）保存至 SharedPreferences。
 * <p>
 * 数据以 JSON 数组形式存储，支持增、删、查、改操作。
 * </p>
 */
class FavoriteRouteManager(context: Context) {

    // ---------- 成员变量 ----------
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // ---------- 公共API ----------

    /**
     * 加载所有收藏路线。
     *
     * @return 收藏路线列表，若无数据则返回空列表
     */
    fun loadRoutes(): MutableList<FavoriteRoute> {
        val json = prefs.getString(KEY_ROUTES, "")
        // 收藏为空时返回可变列表，调用方可直接追加或删除。
        if (TextUtils.isEmpty(json)) {
            return ArrayList()
        }
        return try {
            val array = JSONArray(json ?: "")
            val routes = ArrayList<FavoriteRoute>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val keyCity = obj.getString("keyCity")
                val start = obj.getString("start")
                val end = obj.getString("end")
                val label = obj.optString("label", "")
                routes.add(FavoriteRoute(keyCity, start, end, label))
            }
            routes
        } catch (e: JSONException) {
            e.printStackTrace()
            ArrayList()
        }
    }

    /**
     * 保存收藏路线列表（覆盖式写入）。
     *
     * @param routes 路线列表
     */
    fun saveRoutes(routes: List<FavoriteRoute>) {
        val array = JSONArray()
        // 采用整体覆盖写入，避免单条更新时残留已删除的旧记录。
        for (route in routes) {
            val obj = JSONObject()
            try {
                obj.put("keyCity", route.keyCity)
                obj.put("start", route.start)
                obj.put("end", route.end)
                obj.put("label", route.label ?: "")
            } catch (e: JSONException) {
                e.printStackTrace()
            }
            array.put(obj)
        }
        prefs.edit().putString(KEY_ROUTES, array.toString()).apply()
    }

    /**
     * 添加一条收藏路线，若已存在相同（城市、起点、终点）的路线，则覆盖更新。
     *
     * @param route 要添加的路线
     */
    fun addRoute(route: FavoriteRoute) {
        val routes = loadRoutes()
        // 同一城市的同一起终点只保留一条，新的标签和内容覆盖旧值。
        // 移除重复项（同一城市、起点、终点）
        routes.removeIf { r -> r.start == route.start && r.end == route.end && r.keyCity == route.keyCity }
        routes.add(route)
        saveRoutes(routes)
    }

    companion object {
        // ---------- 常量 ----------
        private const val PREF_NAME = "favorite_routes"
        private const val KEY_ROUTES = "routes"
    }
}
