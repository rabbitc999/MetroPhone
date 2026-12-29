package com.rabbitc.subway.algorithm

import android.annotation.SuppressLint
import java.util.HashMap
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.min

/**
 * 功率模型列车运行时间计算器。
 * 基于 Davis 阻力公式和恒定功率牵引，使用自适应辛普森积分求解加速段。
 */
final class TrainTimeCalculator private constructor() {

    // -------------------- 编组解析 --------------------
    /** consist信息。 */
    class ConsistInfo(
        /** car类型 */
        @JvmField var carType: Char,
        /** car统计 */
        @JvmField var carCount: Int,
    )

    companion object {
        private val VALID_CAR_TYPES: Set<Char> = setOf('A', 'B', 'C', 'L', 'D')

        private val MASS_PER_CAR: Map<Char, Double> = mapOf(
            'A' to 36.5,
            'B' to 33.3,
            'L' to 30.0,
            'C' to 34.0,
            'D' to 37.5,
        )

        // Davis 阻力系数 (a, b, c) 原始值
        private val DAVIS_COEFF_RAW: Map<Char, DoubleArray> = mapOf(
            'A' to doubleArrayOf(2.0895, 0.0098, 0.006),
            'B' to doubleArrayOf(1.65, 0.0247, 0.00128),
            'L' to doubleArrayOf(1.87, 0.0196, 0.00102),
            'C' to doubleArrayOf(1.80, 0.0200, 0.0015),
            'D' to doubleArrayOf(2.3, 0.012, 0.007),
        )

        private const val DAVIS_SCALE = 1.2
        private const val GRAVITY = 9.81
        private const val DEFAULT_BRAKE_DECEL = 0.85

        // ΔT 缓存: key = "编组|功率|限速|制动减速度"
        private val DELTA_CACHE = HashMap<String, Double>()
        private val SHORT_TIME_CACHE = HashMap<String, Double>()

        /** 解析consist。 */
        private fun parseConsist(consist: String?): ConsistInfo {
            if (consist.isNullOrEmpty()) {
                return ConsistInfo('B', 6)
            }

            // 编组字符串可能包含车型和节数之外的文字，因此分别提取数字与字母。
            // 提取数字（取最大值）
            val numPattern = Pattern.compile("\\d+")
            var m = numPattern.matcher(consist)
            var carCount = 6
            while (m.find()) {
                val value = m.group().toInt()
                if (value > carCount) carCount = value
            }
            if (carCount > 12) carCount = 6 // 超限保护

            // 提取字母
            val letterPattern = Pattern.compile("[A-Za-z]")
            m = letterPattern.matcher(consist)
            var rawType = 'B'
            if (m.find()) {
                rawType = Character.toUpperCase(m.group()[0])
            }
            val carType = if (rawType in VALID_CAR_TYPES) rawType else 'B'

            return ConsistInfo(carType, carCount)
        }

        // -------------------- 阻力函数 --------------------
        /** 获取resistancefunc。 */
        private fun getResistanceFunc(carType: Char, massTon: Double): FuncDouble {
            val coeff = DAVIS_COEFF_RAW.getValue(carType)
            val a = coeff[0] * DAVIS_SCALE
            val b = coeff[1] * DAVIS_SCALE
            val c = coeff[2] * DAVIS_SCALE
            val weightKN = massTon * GRAVITY

            return FuncDouble { v -> (a + b * v + c * v * v) * weightKN } // v in m/s, result in Newton
        }

        // -------------------- 功率限制速度求解 --------------------
        /** 获取powerlimitspeed。 */
        private fun findPowerLimitSpeed(powerW: Double, R: FuncDouble): Double {
            // 牵引功率等于阻力功率时达到功率上限，离散扫描结果作为后续积分的速度上界。
            // 在 0.1 ~ 100 m/s 内寻找使 v*R(v) > powerW 的第一个点
            var v = 0.1
            while (v <= 100.0) {
                if (v * R.eval(v) > powerW) {
                    return v
                }
                v += 0.05
            }
            return 50.0 // fallback
        }

        // -------------------- 自适应辛普森积分 --------------------
        private fun adaptiveSimpson(f: FuncDouble, a0: Double, b0: Double, eps: Double, maxDepth: Int): Double {
            // 先用一次 Simpson 估计整体区间，再递归细分误差较大的子区间。
            var a = a0
            var b = b0
            if (a > b) {
                val tmp = a
                a = b
                b = tmp
            }
            if (a == b) return 0.0

            val mid = (a + b) / 2
            val fa = f.eval(a)
            val fm = f.eval(mid)
            val fb = f.eval(b)
            val whole = (b - a) * (fa + 4 * fm + fb) / 6.0

            return adaptiveSimpsonRecursive(f, a, b, fa, fm, fb, whole, eps, maxDepth, 0)
        }

        private fun adaptiveSimpsonRecursive(
            f: FuncDouble,
            a: Double,
            b: Double,
            fa: Double,
            fm: Double,
            fb: Double,
            whole: Double,
            eps: Double,
            maxDepth: Int,
            depth: Int,
        ): Double {
            val mid = (a + b) / 2
            val leftMid = (a + mid) / 2
            val rightMid = (mid + b) / 2
            val fLeftMid = f.eval(leftMid)
            val fRightMid = f.eval(rightMid)

            val left = (mid - a) * (fa + 4 * fLeftMid + fm) / 6.0
            val right = (b - mid) * (fm + 4 * fRightMid + fb) / 6.0

            val diff = left + right - whole
            if (depth >= maxDepth || abs(diff) < 15 * eps) {
                return left + right + diff / 15.0
            }

            val eps2 = eps / 2.0
            return adaptiveSimpsonRecursive(f, a, mid, fa, fLeftMid, fm, left, eps2, maxDepth, depth + 1) +
                adaptiveSimpsonRecursive(f, mid, b, fm, fRightMid, fb, right, eps2, maxDepth, depth + 1)
        }

        // -------------------- 加速段计算 (时间、距离) --------------------
        private fun calcAcceleration(
            vTarget: Double,
            massKg: Double,
            powerW: Double,
            R: FuncDouble,
        ): DoubleArray {
            if (vTarget <= 0) return doubleArrayOf(0.0, 0.0)

            // 对速度积分可同时得到加速时间和加速距离，避免使用固定加速度近似。
            val vEff = vTarget * 0.99 // 避免奇点

            // 被积函数 dt/dv = m*v / (P - v*R(v))
            val integrandT = FuncDouble { v ->
                val denom = powerW - v * R.eval(v)
                if (denom > 1e-6) massKg * v / denom else 0.0
            }
            // ds/dv = v * dt/dv
            val integrandS = FuncDouble { v ->
                val denom = powerW - v * R.eval(v)
                if (denom > 1e-6) massKg * v * v / denom else 0.0
            }

            val eps = 1e-6
            val maxDepth = 200
            val t = adaptiveSimpson(integrandT, 0.0, vEff, eps, maxDepth)
            val s = adaptiveSimpson(integrandS, 0.0, vEff, eps, maxDepth)
            return doubleArrayOf(t, s)
        }

        // -------------------- 精确运行时间计算 --------------------
        @JvmStatic
        fun computeRunTimeExact(
            distanceM: Double,
            consist: String?,
            vMaxKmh: Double,
            powerKw: Double,
            brakeDecel: Double,
        ): Double {
            val info = parseConsist(consist)
            val massTon = MASS_PER_CAR.getValue(info.carType) * info.carCount
            val massKg = massTon * 1000.0
            val powerW = powerKw * 1000.0
            val vMax = vMaxKmh / 3.6

            val R = getResistanceFunc(info.carType, massTon)

            // 先限制可达最高速度，再分别计算加速、巡航和制动阶段。
            // 功率限制速度
            val vLimit = findPowerLimitSpeed(powerW, R)
            val vReach = min(vMax, vLimit * 0.99)

            // 加速段
            val accResult = calcAcceleration(vReach, massKg, powerW, R)
            val tAcc = accResult[0]
            val sAcc = accResult[1]

            // 制动段（恒定减速度）
            val tBrake = vReach / brakeDecel
            val sBrake = vReach * vReach / (2 * brakeDecel)

            if (sAcc + sBrake <= distanceM) {
                // 有巡航段
                val sCruise = distanceM - sAcc - sBrake
                val tCruise = sCruise / vReach
                return tAcc + tCruise + tBrake
            } else {
                // 短区间无法达到最高速，二分法求加速距离加制动距离恰好覆盖区间的峰值速度。
                var lo = 0.0
                var hi = vReach
                for (i in 0 until 60) {
                    val mid = (lo + hi) / 2
                    val accMid = calcAcceleration(mid, massKg, powerW, R)
                    val totalDist = accMid[1] + mid * mid / (2 * brakeDecel)
                    if (totalDist < distanceM) {
                        lo = mid
                    } else {
                        hi = mid
                    }
                }
                val vPeak = (lo + hi) / 2
                val accPeak = calcAcceleration(vPeak, massKg, powerW, R)
                val tBrakePeak = vPeak / brakeDecel
                return accPeak[0] + tBrakePeak
            }
        }

        // -------------------- ΔT 缓存 --------------------
        @SuppressLint("DefaultLocale")
        private fun getDeltaT(consist: String, powerKw: Double, vMaxKmh: Double, brakeDecel: Double): Double {
            val key = String.format("%s|%.0f|%.0f|%.2f", consist, powerKw, vMaxKmh, brakeDecel)
            val cached = DELTA_CACHE[key]
            if (cached != null) return cached

            // 以 10 km 参考距离计算相对匀速运行的额外时间，后续按区间长度复用缓存。
            val REF_DIST = 10000.0 // 10 km
            val tRef = computeRunTimeExact(REF_DIST, consist, vMaxKmh, powerKw, brakeDecel)
            val vMaxMs = vMaxKmh / 3.6
            val delta = tRef - REF_DIST / vMaxMs
            DELTA_CACHE[key] = delta
            return delta
        }

        // -------------------- 对外接口 --------------------
        /**
         * 计算区间运行时间（秒）。
         *
         * @param distanceKm 区间距离（千米）
         * @param consist    编组，如 "6B"、"8A"
         * @param vMaxKmh    最高限速（千米/小时）
         * @param powerKw    牵引功率（千瓦）
         * @param brakeDecel 制动减速度（m/s²），若 <=0 则使用默认 0.85
         * @return 运行时间（秒）
         */
        @SuppressLint("DefaultLocale")
        @JvmStatic
        fun computeSegmentTime(
            distanceKm: Double,
            consist: String,
            vMaxKmh: Double,
            powerKw: Double,
            brakeDecel: Double,
        ): Double {
            if (distanceKm <= 0) return 0.0
            var decel = brakeDecel
            if (decel <= 0) decel = DEFAULT_BRAKE_DECEL

            // 1. 构建缓存 Key
            // 将距离舍入到小数点后 5 位（即 0.00001 km = 0.01 米）
            // 在 30 m/s 速度下，0.01 米耗时 ≈ 0.00033 秒 < 0.001 秒，满足精度要求
            val roundedDist = Math.round(distanceKm * 100000.0) / 100000.0
            val key = String.format(Locale.US, "%.5f|%s|%.0f|%.0f|%.2f",
                roundedDist, consist, powerKw, vMaxKmh, decel)

            // 2. 命中缓存则直接返回
            val cached = SHORT_TIME_CACHE[key]
            if (cached != null) {
                return cached
            }

            val distanceM = distanceKm * 1000.0
            val shortThreshold = 1.5 // km

            val result: Double
            if (distanceKm <= shortThreshold) {
                // 短区间：精确积分计算
                result = computeRunTimeExact(distanceM, consist, vMaxKmh, powerKw, decel)
            } else {
                // 长区间：使用 ΔT 线性近似（已有缓存）
                val vMaxMs = vMaxKmh / 3.6
                val delta = getDeltaT(consist, powerKw, vMaxKmh, decel)
                result = distanceM / vMaxMs + delta
            }

            // 3. 仅对短区间结果进行缓存（长区间已经由 getDeltaT 缓存了 ΔT）
            if (distanceKm <= shortThreshold) {
                SHORT_TIME_CACHE[key] = result
            }

            return result
        }

        // -------------------- 函数接口（辅助） --------------------
        /** funcdouble。 */
        private fun interface FuncDouble {
            /** eval。 */
            fun eval(x: Double): Double
        }
    }
}
