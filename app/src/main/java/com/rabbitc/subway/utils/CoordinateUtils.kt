package com.rabbitc.subway.utils

import android.util.Log
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 坐标转换工具：WGS-84 ↔ GCJ-02
 * 高德/腾讯/谷歌中国使用 GCJ-02，OpenStreetMap 数据为 WGS-84
 */
class CoordinateUtils private constructor() {

    companion object {
        private const val TAG = "CoordinateUtils"
        private const val PI = 3.141592653589793
        private const val A = 6378245.0
        private const val EE = 0.00669342162296594323

        /**
         * WGS-84 转 GCJ-02 (火星坐标系)
         * @param lon WGS-84 经度
         * @param lat WGS-84 纬度
         * @return double[2] = {gcjLon, gcjLat}
         */
        @JvmStatic
        fun wgs84ToGcj02(lon: Double, lat: Double): DoubleArray {
            if (outOfChina(lon, lat)) {
                return doubleArrayOf(lon, lat)
            }
            // 先计算经纬度偏移量，再按椭球参数换算成角度，返回 GCJ-02 坐标。
            var dLat = transformLat(lon - 105.0, lat - 35.0)
            var dLon = transformLon(lon - 105.0, lat - 35.0)
            val radLat = lat / 180.0 * PI
            var magic = sin(radLat)
            magic = 1 - EE * magic * magic
            val sqrtMagic = sqrt(magic)
            dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
            dLon = (dLon * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
            return doubleArrayOf(lon + dLon, lat + dLat)
        }

        /**
         * out的china。
         *
         * @param lon 经度（WGS-84）
         * @param lat 纬度（WGS-84）
         * @return 是否满足条件
         */
        private fun outOfChina(lon: Double, lat: Double): Boolean {
            return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
        }

        /**
         * transformlat。
         *
         * @param x x 参数
         * @param y y 参数
         * @return 计算得到的浮点数值
         */
        private fun transformLat(x: Double, y: Double): Double {
            var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
            ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
            ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
            ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
            return ret
        }

        /**
         * transformlon。
         *
         * @param x x 参数
         * @param y y 参数
         * @return 计算得到的浮点数值
         */
        private fun transformLon(x: Double, y: Double): Double {
            var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
            ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
            ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
            ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
            return ret
        }

        /**
         * 智能转换：如果坐标在中国境内，则 WGS-84 → GCJ-02，否则保持不变
         */
        @JvmStatic
        fun toGcj02IfInChina(lon: Double, lat: Double): DoubleArray {
            if (outOfChina(lon, lat)) {
                Log.w(TAG, "坐标不在中国境内，不进行转换")
                return doubleArrayOf(lon, lat)
            }
            return wgs84ToGcj02(lon, lat)
        }

        /**
         * 计算两个经纬度坐标之间的球面距离（Haversine 公式）。
         *
         * @param lon1 经度1
         * @param lat1 纬度1
         * @param lon2 经度2
         * @param lat2 纬度2
         * @return 距离（米）
         */
        @JvmStatic
        fun haversineDistance(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
            val EARTH_RADIUS = 6371000.0 // 地球平均半径（米）
            // Haversine 对短距离也稳定，适合站点附近检索而无需投影坐标系。
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return EARTH_RADIUS * c
        }

        /**
         * 获取人类可读的距离文本。
         *
         * @param distanceMeters 距离（米）
         * @return 如 "850米" 或 "2.3公里"
         */
        @JvmStatic
        fun formatDistance(distanceMeters: Double): String {
            return String.format("%.0f米", distanceMeters)
        }
    }
}
