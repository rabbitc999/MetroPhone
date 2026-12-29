package com.rabbitc.subway.adapter

import android.content.Context
import android.os.Build
import android.util.Pair
import android.widget.ArrayAdapter
import android.widget.Filter
import androidx.annotation.NonNull
import com.rabbitc.subway.utils.TextMatchUtils
import java.util.ArrayList
import java.util.Comparator
import java.util.HashSet
import java.util.LinkedHashSet

/**
 * 支持模糊匹配的站点输入适配器。
 * <p>
 * 匹配策略：
 * 1. 优先前缀匹配（站名以输入开头）
 * 2. 若无前缀匹配，则进行模糊匹配：
 *    - 站名必须包含输入中的至少一个汉字（避免无关推荐）
 *    - 计算编辑距离，距离 ≤ 1 的站点被推荐，并按距离升序排列
 * </p>
 */
class FuzzyStationAdapter(context: Context, stations: List<String>) :
    ArrayAdapter<String>(context, android.R.layout.simple_dropdown_item_1line, stations) {

    // ---------- 成员变量 ----------
    private val allStations: List<String> = ArrayList(stations)

    // ---------- 核心：自定义过滤器 ----------
    /**
     * 返回自定义 {@link Filter}，支持前缀优先匹配和基于编辑距离的模糊匹配。
     * <p>
     * 过滤逻辑：先尝试前缀匹配，若无结果则进行模糊匹配（要求站名包含输入中的至少一个字符，且编辑距离 ≤ 2）。
     * </p>
     *
     * @return 自定义 Filter 实例
     */
    @NonNull
    override fun getFilter(): Filter {
        return object : Filter() {

            /**
             * 执行filtering。
             *
             * @param constraint constraint 参数
             * @return FilterResults 实例
             */
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val results = FilterResults()
                if (constraint == null || constraint.isEmpty()) {
                    results.values = allStations
                    results.count = allStations.size
                    return results
                }

                val input = constraint.toString().trim()
                val matched = LinkedHashSet<String>()

                // 先给出确定性最高的前缀结果，再追加编辑距离匹配结果。
                // 1. 优先前缀匹配
                for (station in allStations) {
                    if (station.startsWith(input)) {
                        matched.add(station)
                    }
                }

                // 2. 若无前缀匹配，进入模糊匹配
                matched.addAll(performFuzzyMatch(input, allStations))

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    results.values = matched.toList()
                }
                results.count = matched.size
                return results
            }

            /**
             * 发布过滤后的结果。
             *
             * @param constraint constraint 参数
             * @param results results 参数
             */
            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                clear()
                if (results.values != null) {
                    addAll(results.values as List<String>)
                }
                notifyDataSetChanged()
            }
        }
    }

    companion object {

        // ---------- 模糊匹配逻辑 ----------
        /**
         * 执行模糊匹配：筛选出与输入字符串编辑距离 ≤ 2 且包含共同字符的站点。
         * <p>
         * 候选项按编辑距离升序排列，距离越小匹配度越高。
         * </p>
         *
         * @param input 用户输入的搜索字符串
         * @return 按匹配度排序的匹配站点列表
         * @see TextMatchUtils#levenshteinDistance(String, String)
         */
        @JvmStatic
        fun performFuzzyMatch(input: String, allStations: List<String>): List<String> {
            val inputCharSet = HashSet<Char>()
            for (c in input.toCharArray()) {
                inputCharSet.add(c)
            }

            val candidates = ArrayList<Pair<String, Int>>()

            for (station in allStations) {
                // 【关键过滤】站名必须至少包含输入中的一个汉字
                var hasCommonChar = false
                for (c in station.toCharArray()) {
                    if (inputCharSet.contains(c)) {
                        hasCommonChar = true
                        break
                    }
                }
                if (!hasCommonChar) {
                    continue // 完全无关，不推荐
                }

                // 计算编辑距离，距离 ≤ 2 才推荐
                val distance = TextMatchUtils.levenshteinDistance(input, station)
                if (distance <= 2) {
                    candidates.add(Pair(station, distance))
                }
            }

            // 先按编辑距离排序，距离相同的站点保持原始数据顺序。
            // 按编辑距离升序排序
            candidates.sortWith(Comparator.comparingInt { p: Pair<String, Int> -> p.second })

            val result = ArrayList<String>()
            for (p in candidates) {
                result.add(p.first)
            }
            return result
        }
    }
}
