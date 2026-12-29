package com.rabbitc.subway.data.json

/**
 * 停站时间规则（v3：MetroLang JSON 根级 dwell_rules 数组条目）。
 *
 * <p>结构与 MetroLang 编译器输出对齐：按线路或按站点声明列车停站时间，
 * 运行时由 {@code DataParser} 展开为 "站点名|方向键 → 秒" 的停站时间表。</p>
 */
class DwellRule {

    /** 规则作用域："line"（整条线路）或 "station"（单站）（JSON: "scope"） */
    @JvmField var scope: String? = null

    /** 线路 ID；scope 为 "line" 时有效（JSON: "line"） */
    @JvmField var line: String? = null

    /** 站点名称；scope 为 "station" 时有效（JSON: "station"） */
    @JvmField var station: String? = null

    /** 停站时间（秒）（JSON: "seconds"） */
    @JvmField var seconds: Double = 0.0
}
