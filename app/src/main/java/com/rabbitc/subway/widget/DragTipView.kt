package com.rabbitc.subway.widget

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.Nullable

/**
 * 可拖动的悬浮 Tip 球。
 *
 * <p>平时只是页面角落的一颗小圆球；按住可以拖动（始终被限制在父容器范围内），
 * 原地点击（手指位移未超过触摸 slop）时回调 {@link OnTipClickListener}，
 * 由宿主决定展示什么内容（如 Toast 提示起终点）。
 */
class DragTipView @JvmOverloads constructor(
    context: Context,
    @Nullable attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    /** 点击（非拖动）回调。 */
    fun interface OnTipClickListener {
        /** 用户原地点击了悬浮球。 */
        fun onTipClick()
    }

    private var listener: OnTipClickListener? = null
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0f
    private var startY = 0f
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop

    /** 注册原地点击回调。 */
    fun setOnTipClickListener(listener: OnTipClickListener?) {
        this.listener = listener
    }

    /**
     * 响应attached转为window。
     */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 悬浮球不参与滚动/按键焦点链，避免抢走列表的触摸事件
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES)
    }

    /**
     * 响应触摸event。
     *
     * @param event event 参数
     * @return 是否满足条件
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                downRawX = event.rawX
                downRawY = event.rawY
                startX = x
                startY = y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && Math.hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    x = clamp(startX + dx, 0f, parentWidth() - width)
                    y = clamp(startY + dy, 0f, parentHeight() - height)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging && listener != null) {
                    listener?.onTipClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }

            else -> return super.onTouchEvent(event)
        }
    }

    /**
     * parentwidth。
     *
     * @return 计算得到的浮点数值
     */
    private fun parentWidth(): Float {
        val parent = parent as? ViewGroup
        return parent?.width?.toFloat() ?: width.toFloat()
    }

    /**
     * parentheight。
     *
     * @return 计算得到的浮点数值
     */
    private fun parentHeight(): Float {
        val parent = parent as? ViewGroup
        return parent?.height?.toFloat() ?: height.toFloat()
    }

    private companion object {
        @JvmStatic
        fun clamp(value: Float, min: Float, max: Float): Float {
            if (max < min) return min
            return kotlin.math.max(min, kotlin.math.min(max, value))
        }
    }
}
