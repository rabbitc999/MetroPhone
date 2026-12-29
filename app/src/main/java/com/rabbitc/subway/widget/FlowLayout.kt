package com.rabbitc.subway.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/**
 * 自动换行布局，支持 margin，无第三方依赖。
 */
class FlowLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : ViewGroup(context, attrs, defStyleAttr) {

    private var lineSpacing = 8 // 行间距（dp），默认 8dp
    private var horizontalSpacing = 8 // 水平间距（dp），默认 8dp

    init {
        val density = context.resources.displayMetrics.density
        lineSpacing = (lineSpacing * density + 0.5f).toInt()
        horizontalSpacing = (horizontalSpacing * density + 0.5f).toInt()
    }

    /**
     * 测量布局尺寸，根据子 View 的测量结果和行宽约束自动换行计算总宽高。
     * <p>
     * 当子 View 超出可用宽度时自动换行，行高取该行最高子 View 的高度。
     * EXACTLY 模式下直接使用父容器指定的尺寸。
     * </p>
     *
     * @param widthMeasureSpec  宽度测量规格
     * @param heightMeasureSpec 高度测量规格
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)

        val paddingLeft = paddingLeft
        val paddingRight = paddingRight
        val paddingTop = paddingTop
        val paddingBottom = paddingBottom

        val childCount = childCount
        var totalWidth = 0
        var totalHeight = 0

        // 每行的宽度和高度（宽度不含 padding，高度不含 padding，但包含行间距）
        var lineWidth = 0
        var lineHeight = 0

        // 遍历所有子 View
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue

            // 测量子 View
            measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, 0)

            // 获取子 View 的 MarginLayoutParams
            val lp = child.layoutParams as MarginLayoutParams
            val childWidth = child.measuredWidth + lp.leftMargin + lp.rightMargin
            val childHeight = child.measuredHeight + lp.topMargin + lp.bottomMargin

            // 先把当前子项加入本行试算，超出可用宽度时再提交上一行并换行。
            // 判断是否需要换行（加上水平间距）
            val totalChildWidth = lineWidth + childWidth + (if (lineWidth > 0) horizontalSpacing else 0)
            if (lineWidth > 0 && totalChildWidth > widthSize - paddingLeft - paddingRight) {
                // 换行
                totalWidth = max(totalWidth, lineWidth)
                totalHeight += lineHeight + lineSpacing
                lineWidth = childWidth
                lineHeight = childHeight
            } else {
                lineWidth += childWidth + (if (lineWidth > 0) horizontalSpacing else 0)
                lineHeight = max(lineHeight, childHeight)
            }
        }

        // 处理最后一行
        totalWidth = max(totalWidth, lineWidth)
        totalHeight += lineHeight + paddingTop + paddingBottom

        // 如果宽度是 EXACTLY，直接使用指定宽度；否则使用计算宽度
        val finalWidth = if (widthMode == MeasureSpec.EXACTLY) widthSize else totalWidth + paddingLeft + paddingRight
        val finalHeight = if (heightMode == MeasureSpec.EXACTLY) heightSize else totalHeight + paddingBottom

        setMeasuredDimension(finalWidth, finalHeight)
    }

    /**
     * 布局子 View，按从左到右、自动换行的方式排列。
     * <p>
     * 当子 View 无法在剩余宽度内放置时自动换到下一行。每个子 View 的位置由其 margin 值调整。
     * </p>
     *
     * @param changed 布局是否发生变化
     * @param l       左边界
     * @param t       上边界
     * @param r       右边界
     * @param b       下边界
     */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val childCount = childCount
        val paddingLeft = paddingLeft
        val paddingTop = paddingTop
        val paddingRight = paddingRight

        val width = measuredWidth
        var left = paddingLeft
        var top = paddingTop
        var lineHeight = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue

            val lp = child.layoutParams as MarginLayoutParams
            val childWidth = child.measuredWidth
            val childHeight = child.measuredHeight

            var childLeft = left + lp.leftMargin
            var childTop = top + lp.topMargin
            var childRight = childLeft + childWidth
            var childBottom = childTop + childHeight

            // 测量阶段和布局阶段使用相同的换行条件，避免子项在最终布局时跳动。
            // 判断是否需要换行
            if (left + lp.leftMargin + childWidth + lp.rightMargin > width - paddingRight) {
                // 换行
                left = paddingLeft
                top += lineHeight + lineSpacing
                lineHeight = 0

                // 重新计算位置
                childLeft = left + lp.leftMargin
                childTop = top + lp.topMargin
                childRight = childLeft + childWidth
                childBottom = childTop + childHeight
            }

            child.layout(childLeft, childTop, childRight, childBottom)

            // 更新 left 和 lineHeight
            left += childWidth + lp.leftMargin + lp.rightMargin + horizontalSpacing
            lineHeight = max(lineHeight, childHeight + lp.topMargin + lp.bottomMargin)
        }
    }

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams {
        return MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun generateLayoutParams(p: ViewGroup.LayoutParams): ViewGroup.LayoutParams {
        return MarginLayoutParams(p)
    }

    override fun generateLayoutParams(attrs: AttributeSet): ViewGroup.LayoutParams {
        return MarginLayoutParams(context, attrs)
    }
}
