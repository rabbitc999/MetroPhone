package com.rabbitc.subway.data.parse

/**
 * 计价系统在运行时的规则对象（由 `DataParser` 从 JSON 转换而来）。
 */
class FareSystemRule {

    /** 系统 id */
    @JvmField var id: String? = null

    /** 展示名 */
    @JvmField var name: String? = ""

    /** ladder / perKm / flat */
    @JvmField var mode: String? = "ladder"

    /** 起步价（perKm）或单一票价（flat） */
    @JvmField var baseFare: Double? = null

    /** 每公里单价（perKm） */
    @JvmField var ratePerKm: Double? = null

    /** 最低票价 */
    @JvmField var minFare: Double? = null

    /** 保留小数位，0 = 取整；null = 保留原值 */
    @JvmField var roundTo: Int? = null

    /** 同系统内连续段是否合并计价 */
    @JvmField var combine: Boolean = true

    /** ladder 模式的阶梯（可为空，为空时回落到根级 price.segments） */
    @JvmField var segments: List<FareSegment>? = null

    /** ladder 模式的线性延伸（可为空，回落根级） */
    @JvmField var linearExtension: LinearExtension? = null

    /** 兜底票价 */
    @JvmField var defaultFare: Double? = null

    /** 数据里人工写的规则说明，城市信息页原样展示 */
    @JvmField var note: String? = null

    /** true 表示这套系统就是根级 price 那套（metro），直接走 calcBaseFare */
    @JvmField var inherited: Boolean = false

    /**
     * 按里程算这套系统的票价。
     *
     * @param distance 该系统内累计里程（km）
     * @return 票价（元），未配置时返回 null 让调用方回落
     */
    fun fareFor(distance: Double): Double? {
        if (distance <= 0) {
            return 0.0
        }
        val m = mode ?: "ladder"
        var raw: Double? = when {
            "flat" == m -> baseFare ?: defaultFare
            "perKm" == m -> {
                val base = baseFare ?: 0.0
                val rate = ratePerKm ?: 0.0
                base + rate * distance
            }
            else -> ladderFare(distance)
        }
        val computed = raw ?: return null
        var value = computed
        val min = minFare
        if (min != null && value < min) {
            value = min
        }
        val round = roundTo
        if (round != null) {
            val p = Math.pow(10.0, round.toDouble())
            value = Math.round(value * p) / p
            if (round == 0) {
                value = Math.round(value).toDouble()
            }
        }
        return value
    }

    /**
     * 本系统自带的里程阶梯。没有配置阶梯时返回 null，
     * 由调用方回落到根级 `price.segments`（metro 那套）。
     */
    private fun ladderFare(distance: Double): Double? {
        val segs = segments
        if (segs == null || segs.isEmpty()) {
            return null
        }
        var maxFare = 0.0
        for (fs in segs) {
            if (distance >= fs.rangeStart && distance < fs.rangeEnd) {
                return fs.fare
            }
            if (fs.fare > maxFare) {
                maxFare = fs.fare
            }
        }
        // 超出阶梯尾端时走线性延伸（北京市郊铁路每 1 元可乘 20 公里）
        val le = linearExtension
        if (le != null && distance >= le.threshold) {
            return le.baseFare + (distance - le.threshold) * le.ratePerKm
        }
        return maxFare
    }
}
