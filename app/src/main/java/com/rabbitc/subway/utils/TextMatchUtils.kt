package com.rabbitc.subway.utils

import android.text.TextUtils
import java.util.HashSet
import java.util.regex.Pattern

/**
 * 文本匹配工具类。
 * <p>
 * 提供 Levenshtein 编辑距离计算、线路名称前缀与数字提取、
 * 线路名称排序比较及站点名称模糊匹配等功能，
 * 用于站点搜索自动补全与线路列表排序等场景。
 * </p>
 */
class TextMatchUtils {

    companion object {
        /**
         * 计算两个字符串的 Levenshtein 编辑距离。
         *
         * @param s1 字符串1
         * @param s2 字符串2
         * @return 编辑距离
         */
        @JvmStatic
        fun levenshteinDistance(s1: String, s2: String): Int {
            val len1 = s1.length
            val len2 = s2.length
            val dp = Array(len1 + 1) { IntArray(len2 + 1) }
            for (i in 0..len1) dp[i][0] = i
            for (j in 0..len2) dp[0][j] = j
            for (i in 1..len1) {
                val c1 = s1[i - 1]
                for (j in 1..len2) {
                    val c2 = s2[j - 1]
                    val cost = if (c1 == c2) 0 else 1
                    dp[i][j] = Math.min(
                        Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                        dp[i - 1][j - 1] + cost
                    )
                }
            }
            return dp[len1][len2]
        }

        /**
         * 去掉线路展示名里的共线、贯通字样。
         * 这些数据字段仍保留原文用于识别共线关系，只在界面展示时清理。
         */
        @JvmStatic
        fun cleanLineDisplayName(name: String?): String? {
            if (name == null) return null
            val cleaned = name.replace("共线", "").replace("贯通", "")
            return if (cleaned.isEmpty()) name else cleaned
        }

        /**
         * 提取线路名称的纯汉字前缀（去除数字和"号线"）。
         * 例如："1号线" -> ""， "佛山1号线" -> "佛山"。
         *
         * @param lineName 线路名称
         * @return 前缀字符串
         */
        @JvmStatic
        fun extractPrefix(lineName: String): String {
            val p = Pattern.compile("^(\\D*?)(\\d+)")
            val m = p.matcher(lineName)
            var prefix = ""
            if (m.find()) {
                prefix = m.group(1)
            }
            if (prefix.endsWith("号线")) {
                prefix = prefix.substring(0, prefix.length - 2)
            }
            return prefix
        }

        /**
         * 从线路名称中提取第一个数字。
         * 例如 "1号线/八通线" -> 1, "10号线" -> 10, "佛山1号线" -> 1。
         *
         * @param lineName 线路名称
         * @return 数字，若未找到返回 Integer.MAX_VALUE
         */
        @JvmStatic
        fun extractLineNumber(lineName: String): Int {
            val p = Pattern.compile("\\d+")
            val m = p.matcher(lineName)
            if (m.find()) {
                return Integer.parseInt(m.group())
            }
            return Int.MAX_VALUE
        }

        /**
         * 比较两条线路名称，按数字、前缀排序（用于列表排序）。
         *
         * @param nameA 线路名称A
         * @param nameB 线路名称B
         * @return 比较结果
         */
        @JvmStatic
        fun compareLineName(nameA: String, nameB: String): Int {
            val prefixA = extractPrefix(nameA)
            val prefixB = extractPrefix(nameB)
            val emptyA = prefixA.isEmpty()
            val emptyB = prefixB.isEmpty()
            if (emptyA != emptyB) {
                return if (emptyA) -1 else 1
            }
            val cmpPrefix = prefixA.compareTo(prefixB)
            if (cmpPrefix != 0) {
                return cmpPrefix
            }
            val numA = extractLineNumber(nameA)
            val numB = extractLineNumber(nameB)
            if (numA != numB) {
                return numA.compareTo(numB)
            }
            return nameA.compareTo(nameB)
        }

        /**
         * 在站点列表中寻找与输入最匹配的站点名称。
         * 规则：精确匹配 → 前缀匹配 → 模糊匹配（至少一个共同汉字，编辑距离≤2）。
         *
         * @param input       输入字符串
         * @param stationList 候选站点列表
         * @return 最佳匹配站名，若无则返回 null
         */
        @JvmStatic
        fun findBestMatch(input: String?, stationList: List<String>?): String? {
            if (TextUtils.isEmpty(input)) return ""
            val trimmed = input!!.trim()

            // 1. 精确匹配
            for (s in stationList!!) {
                if (s == trimmed) return s
            }

            // 2. 前缀匹配
            for (s in stationList) {
                if (s.startsWith(trimmed)) return s
            }

            // 3. 模糊匹配
            val inputChars = HashSet<Char>()
            for (c in trimmed.toCharArray()) inputChars.add(c)
            var best = ""
            var bestDist = Int.MAX_VALUE

            for (station in stationList) {
                var hasCommon = false
                for (c in station.toCharArray()) {
                    if (inputChars.contains(c)) {
                        hasCommon = true
                        break
                    }
                }
                if (!hasCommon) continue
                val dist = levenshteinDistance(trimmed, station)
                if (dist <= 2 && dist < bestDist) {
                    bestDist = dist
                    best = station
                }
            }
            return best
        }
    }
}
