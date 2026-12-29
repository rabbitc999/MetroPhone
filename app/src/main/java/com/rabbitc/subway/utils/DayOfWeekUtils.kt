package com.rabbitc.subway.utils

import java.util.Calendar
import java.util.Locale

/**
 * 星期匹配工具：把规则里的 {@code days} 与当前星期比较。
 *
 * <p>地铁数据里星期有两种历史写法——MetroLang 早期输出用 3 字母小写（{@code "mon"}），
 * 深圳那批数据用英文全名（{@code "Monday"}）。这里统一取前 3 个字母比较，两种写法都能命中。
 * 早期实现直接用 {@code List.contains("Monday")}，对 {@code "mon"} 永远为假，
 * 导致拥挤度、行车间隔规则静默失效（永远按默认值 1.0 / 120 秒计算）。</p>
 */
class DayOfWeekUtils private constructor() {

    companion object {
        /** 今天（按设备日历）的 {@link Calendar#DAY_OF_WEEK} 值。 */
        @JvmStatic
        fun today(): Int {
            return Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        }

        /** {@link Calendar#DAY_OF_WEEK} 值转 3 字母小写缩写。 */
        @JvmStatic
        fun abbr(calendarDayOfWeek: Int): String {
            return when (calendarDayOfWeek) {
                Calendar.MONDAY -> "mon"
                Calendar.TUESDAY -> "tue"
                Calendar.WEDNESDAY -> "wed"
                Calendar.THURSDAY -> "thu"
                Calendar.FRIDAY -> "fri"
                Calendar.SATURDAY -> "sat"
                Calendar.SUNDAY -> "sun"
                else -> ""
            }
        }

        /**
         * 规则声明的星期是否包含指定日子。{@code days} 为空视为每天适用。
         *
         * @param days            规则里的星期列表，元素可为 "mon" / "Monday" / "MON"
         * @param calendarDayOfWeek {@link Calendar#DAY_OF_WEEK} 值
         */
        @JvmStatic
        fun matches(days: List<String?>?, calendarDayOfWeek: Int): Boolean {
            if (days == null || days.isEmpty()) return true
            val target = abbr(calendarDayOfWeek)
            if (target.isEmpty()) return false
            for (day in days) {
                if (day == null) continue
                val normalized = day.trim().lowercase(Locale.ROOT)
                if (normalized.length >= 3 && normalized.startsWith(target)) return true
            }
            return false
        }
    }
}
