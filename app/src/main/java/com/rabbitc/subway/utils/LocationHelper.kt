package com.rabbitc.subway.utils

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.NonNull
import androidx.core.content.ContextCompat
import com.rabbitc.subway.data.DataCache
import java.util.ArrayList

/**
 * 位置工具类 — 获取当前 GPS 位置、查找最近地铁站。
 *
 * <p>核心功能：</p>
 * <ul>
 *   <li>{@link #getCurrentLocation(Context, long, OnLocationResult)} — 获取最后一次已知位置或监听新定位</li>
 *   <li>{@link #findNearbyStations(double, double, double, int)} — 查找指定范围内的站点（按距离升序）</li>
 *   <li>{@link #findNearestStation(double, double)} — 查找最近的一个站点</li>
 * </ul>
 *
 * <p>注意：站点坐标存储在 {@link DataCache#getStationCoords()}（GCJ-02 火星坐标），
 * GPS 原始坐标为 WGS-84，两者间误差约 50-500 米。对于 5km 范围内的站点查找，
 * 此误差可接受；如需精确匹配，调用方可先通过 {@link CoordinateUtils#toGcj02IfInChina} 转换。</p>
 *
 * @see CoordinateUtils#haversineDistance(double, double, double, double)
 */
class LocationHelper private constructor() {

    // ======================== 数据结构 ========================

    /**
     * 附近站点信息 — 站点名与距离。
     */
    class NearbyStation @JvmOverloads constructor(
        /** 站点名 */
        @JvmField val name: String?,
        /** 距离（米） */
        @JvmField val distanceMeters: Double
    ) {
        /** 获取距离显示文本。 */
        val distanceText: String
            get() = CoordinateUtils.formatDistance(distanceMeters)
    }

    /**
     * 定位结果回调接口。
     */
    interface OnLocationResult {
        /** 定位成功。 */
        fun onLocation(longitude: Double, latitude: Double)

        /**
         * 定位失败。
         *
         * @param reason 失败原因
         */
        fun onError(reason: String?)
    }

    companion object {
        /** 定位超时时间（毫秒） */
        const val LOCATION_TIMEOUT_MS = 10000L
        /** 默认搜索半径（米） */
        const val DEFAULT_RADIUS_METERS = 3000.0

        // ======================== 权限检查 ========================

        /**
         * 检查是否已授予定位权限。
         *
         * @param context 上下文
         * @return {@code true} 已授予精确定位权限
         */
        @JvmStatic
        fun hasLocationPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
        }

        // ======================== 定位 ========================

        /**
         * 获取当前位置（异步）。
         *
         * <p>优先使用最后已知位置（快速返回）；否则监听 GPS/网络定位，
         * 超时（默认 10 秒）后回调失败。</p>
         *
         * @param context  上下文
         * @param timeoutMs 超时时间（毫秒）
         * @param callback 定位结果回调（主线程回调）
         */
        @JvmStatic
        fun getCurrentLocation(context: Context, timeoutMs: Long, callback: OnLocationResult) {
            if (!hasLocationPermission(context)) {
                callback.onError("未授予定位权限")
                return
            }

            val locationManager =
                context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (locationManager == null) {
                callback.onError("无法获取位置服务")
                return
            }

            // 尝试最后已知位置
            var lastLocation: Location? = null
            try {
                if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lastLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                }
                if (lastLocation == null && locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lastLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                }
            } catch (e: SecurityException) {
                callback.onError("定位权限被拒绝")
                return
            }

            // 最后已知位置足够新（5 分钟内）则直接使用
            if (lastLocation != null
                && System.currentTimeMillis() - lastLocation.time < 5 * 60 * 1000
            ) {
                callback.onLocation(lastLocation.longitude, lastLocation.latitude)
                return
            }

            // 监听新定位
            val mainHandler = Handler(Looper.getMainLooper())
            var finished = false

            val listener: LocationListener = object : LocationListener {
                /**
                 * 响应定位变更。
                 */
                override fun onLocationChanged(@NonNull location: Location) {
                    if (finished) return
                    finished = true
                    try {
                        locationManager.removeUpdates(this)
                    } catch (ignored: SecurityException) {
                    }
                    mainHandler.post {
                        callback.onLocation(location.longitude, location.latitude)
                    }
                }

                /**
                 * 响应状态变更。
                 *
                 * @param provider provider 参数
                 * @param status 状态 参数
                 * @param extras extras 参数
                 */
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
                }

                /**
                 * 响应provider启用。
                 */
                override fun onProviderEnabled(@NonNull provider: String) {
                }

                /**
                 * 响应providerdisabled。
                 */
                override fun onProviderDisabled(@NonNull provider: String) {
                }
            }

            try {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 0L, 0f, listener,
                    Looper.getMainLooper()
                )
                if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 0L, 0f, listener,
                        Looper.getMainLooper()
                    )
                }
            } catch (e: SecurityException) {
                callback.onError("定位权限被拒绝")
                return
            }

            // 超时处理
            mainHandler.postDelayed({
                if (finished) return@postDelayed
                finished = true
                try {
                    locationManager.removeUpdates(listener)
                } catch (ignored: SecurityException) {
                }
                // 超时后回退到最后已知位置（即使较旧）
                var fallback: Location? = null
                try {
                    fallback = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    if (fallback == null) {
                        fallback = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    }
                } catch (ignored: SecurityException) {
                }
                if (fallback != null) {
                    callback.onLocation(fallback.longitude, fallback.latitude)
                } else {
                    callback.onError("定位超时，请确保已开启 GPS 或网络定位")
                }
            }, timeoutMs)
        }

        // ======================== 附近站点查询 ========================

        /**
         * 查找指定范围内的站点（按距离升序排列）。
         *
         * @param longitude     当前位置经度（WGS-84，内部自动转 GCJ-02）
         * @param latitude      当前位置纬度（WGS-84，内部自动转 GCJ-02）
         * @param radiusMeters  搜索半径（米），默认 3000
         * @param maxCount      最多返回站点数
         * @return 附近站点列表（按距离升序），无数据返回空列表
         */
        @JvmStatic
        fun findNearbyStations(
            longitude: Double, latitude: Double, radiusMeters: Double, maxCount: Int
        ): MutableList<NearbyStation> {
            val result = ArrayList<NearbyStation>()
            val coords = DataCache.getInstance().stationCoords
            if (coords == null || coords.isEmpty()) {
                return result
            }

            // GPS 坐标 (WGS-84) 转换为 GCJ-02 以匹配站点坐标系
            val gcj = CoordinateUtils.toGcj02IfInChina(longitude, latitude)

            for ((name, stationCoord) in coords) {
                if (stationCoord == null || stationCoord.size < 2) continue

                val dist = CoordinateUtils.haversineDistance(
                    gcj[0], gcj[1], stationCoord[0], stationCoord[1]
                )

                if (dist <= radiusMeters) {
                    result.add(NearbyStation(name, dist))
                }
            }

            result.sortWith(Comparator { s, s2 -> s.distanceMeters.compareTo(s2.distanceMeters) })

            if (result.size > maxCount) {
                return ArrayList(result.subList(0, maxCount))
            }
            return result
        }

        /**
         * 查找最近的一个站点。
         *
         * @param longitude 当前位置经度（WGS-84）
         * @param latitude  当前位置纬度（WGS-84）
         * @return 最近的站点信息，无站点数据返回 {@code null}
         */
        @JvmStatic
        fun findNearestStation(longitude: Double, latitude: Double): NearbyStation? {
            val list = findNearbyStations(
                longitude, latitude, Double.MAX_VALUE, 1
            )
            return if (list.isEmpty()) null else list[0]
        }

        /**
         * 查找最近的一个站点 —— 输入坐标<b>已经是 GCJ-02</b>。
         *
         * <p>高德 POI / 逆地理编码返回的就是 GCJ-02，直接再走 WGS→GCJ 转换会
         * 平移几百米，把最近的站选错（应人石 949 米被错选成 1821 米外的百旺）。</p>
         *
         * @param lonGcj 当前位置经度（GCJ-02）
         * @param latGcj 当前位置纬度（GCJ-02）
         * @return 最近的站点信息，无站点数据返回 {@code null}
         */
        @JvmStatic
        fun findNearestStationGcj(lonGcj: Double, latGcj: Double): NearbyStation? {
            val coords = DataCache.getInstance().stationCoords
            if (coords == null || coords.isEmpty()) return null
            var bestName: String? = null
            var bestDist = Double.MAX_VALUE
            for ((name, c) in coords) {
                if (c == null || c.size < 2) continue
                val dist = CoordinateUtils.haversineDistance(lonGcj, latGcj, c[0], c[1])
                if (dist < bestDist) {
                    bestDist = dist
                    bestName = name
                }
            }
            return if (bestName == null) null else NearbyStation(bestName, bestDist)
        }
    }
}
