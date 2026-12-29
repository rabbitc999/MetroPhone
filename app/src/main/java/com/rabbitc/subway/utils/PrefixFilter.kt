package com.rabbitc.subway.utils

import java.util.ArrayList

/**
 * 前缀过滤工具类。
 * <p>
 * 用于自动补全场景中对字符串列表按前缀分块过滤，
 * 移除连续相同前缀块中长度为 1 的孤立元素，保留多元素前缀块。
 * </p>
 */
class PrefixFilter {

    /**
     * 过滤结果封装类，包含过滤后的列表和被移除的元素数量。
     */
    class FilterResult(
        val filteredList: List<String>,
        val removedCount: Int
    )

    companion object {
        /**
         * 过滤掉连续相同前缀块中长度为1的元素。
         * 例如：[G3|a, G3|b, G1|c, G3|d] → 保留 G3|a, G3|b, G3|d（删除 G1|c）
         *
         * @param original 原始字符串列表
         * @return 过滤后的新列表
         */
        @JvmStatic
        fun filterUniquePrefixBlocksWithCount(original: List<String>?): FilterResult {
            if (original == null || original.isEmpty()) {
                return FilterResult(ArrayList(), 0)
            }

            val result = ArrayList<String>()
            var removed = 0
            var i = 0
            while (i < original.size) {
                val currentPrefix = extractPrefix(original[i])
                var j = i
                while (j < original.size && extractPrefix(original[j]) == currentPrefix) {
                    j++
                }
                val blockSize = j - i
                // 首块和尾块必须保留：它们是用户指定的起点和终点。
                // 尤其是终点只有一跳的情况（虚拟换乘的落点，例如 建设六马路 走到 淘金），
                // 尾块天然长度就是 1，删掉就等于把终点从路径里抹掉，
                // 查询结果会显示成已经到建设六马路了，票价和换乘也都跟着算错。
                val isHeadBlock = i == 0
                val isTailBlock = j == original.size
                if (blockSize > 1 || isHeadBlock || isTailBlock) {
                    result.addAll(original.subList(i, j))
                } else {
                    removed += blockSize // blockSize == 1
                }
                i = j
            }
            return FilterResult(result, removed)
        }

        /** 提取 "|" 前的部分 */
        private fun extractPrefix(s: String): String {
            val pipeIndex = s.indexOf('|')
            return if (pipeIndex == -1) s else s.substring(0, pipeIndex)
        }
    }
}
