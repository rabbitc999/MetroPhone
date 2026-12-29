package com.rabbitc.subway.utils

import android.content.Context
import android.content.Context.INPUT_METHOD_SERVICE
import android.graphics.Color
import android.graphics.Path
import android.graphics.PointF
import android.view.View
import android.view.inputmethod.InputMethodManager
import java.util.ArrayList

/**
 * 图形与视图工具类。
 * <p>
 * 提供平滑路径生成（Catmull-Rom 样条插值）、颜色亮度判断及软键盘隐藏等辅助方法，
 * 供地铁线路图绘制及界面交互使用。
 * </p>
 */
class GraphicsViewUtils {
    companion object {
        /**
         * 通过 Catmull-Rom 样条插值生成平滑路径。
         *
         * @param points              控制点列表
         * @param closed              是否闭合路径
         * @param segmentsPerSegment  每段插值细分数
         * @return 平滑 Path 对象
         */
        @JvmStatic
        fun createSmoothPath(points: List<PointF>?, closed: Boolean, segmentsPerSegment: Int): Path {
            val path = Path()
            val samples = createSmoothPoints(points, closed, segmentsPerSegment)
            if (samples.isEmpty()) return path
            var first = true
            for (p in samples) {
                if (first) {
                    path.moveTo(p.x, p.y)
                    first = false
                } else {
                    path.lineTo(p.x, p.y)
                }
            }
            return path
        }

        /**
         * 折线版路径：逐点直线连接，拐角靠 Paint 的 ROUND join 抹圆。
         *
         * @param points 控制点列表
         * @param closed 是否闭合
         * @return 折线 Path
         */
        @JvmStatic
        fun createPolylinePath(points: List<PointF>?, closed: Boolean): Path {
            val path = Path()
            if (points == null || points.size < 2) return path
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                path.lineTo(points[i].x, points[i].y)
            }
            if (closed) path.close()
            return path
        }

        /**
         * 折线采样点：与 {@link #createSmoothPoints(List, boolean, int)} 严格同样的索引口径
         * （站点 i 落在第 i * segmentsPerSegment 个采样上、末站不含），只是相邻点之间
         * 线性插值。这样高架/计费叠加层按第几段第几个采样取点的逻辑不用改。
         */
        @JvmStatic
        fun createPolylinePoints(
            points: List<PointF>?, closed: Boolean,
            segmentsPerSegment: Int
        ): MutableList<PointF> {
            val samples = ArrayList<PointF>()
            if (points == null || points.size < 2) return samples
            val seg = maxOf(1, segmentsPerSegment)
            val n = points.size
            val last = if (closed) n else n - 1   // 闭合时多一段（末点 → 首点）
            for (i in 0 until last) {
                val a = points[i]
                val b = points[(i + 1) % n]
                for (j in 0 until seg) {
                    val t = j.toFloat() / seg.toFloat()
                    samples.add(PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
                }
            }
            return samples
        }

        /**
         * 与 {@link #createSmoothPath(List, boolean, int)} 完全同源的采样点版本：
         * 返回平滑折线的采样点列表（站点 i 恰好落在第 i * segmentsPerSegment 个采样上，
         * 末站不含在内——与既有路径行为一致）。供需要在平滑路径上截取子段
         * （如高架段叠加）的视图复用。
         */
        @JvmStatic
        fun createSmoothPoints(
            points: List<PointF>?, closed: Boolean, segmentsPerSegment: Int
        ): MutableList<PointF> {
            val samples = ArrayList<PointF>()
            if (points == null || points.size < 2) return samples
            if (points.size == 2) {
                samples.add(points[0])
                samples.add(points[1])
                return samples
            }
            val pts = ArrayList(points)
            if (pts.size < 4) {
                samples.addAll(pts)
                return samples
            }
            val expanded = ArrayList<PointF>()
            if (closed) {
                val n = pts.size
                expanded.add(pts[n - 2])
                expanded.add(pts[n - 1])
                expanded.addAll(pts)
                expanded.add(pts[0])
                expanded.add(pts[1])
            } else {
                val first = pts[0]
                val second = pts[1]
                val last = pts[pts.size - 1]
                val prevLast = pts[pts.size - 2]
                expanded.add(PointF(first.x - (second.x - first.x), first.y - (second.y - first.y)))
                expanded.addAll(pts)
                expanded.add(PointF(last.x + (last.x - prevLast.x), last.y + (last.y - prevLast.y)))
            }

            for (i in 0 until (expanded.size - 3)) {
                val p0 = expanded[i]
                val p1 = expanded[i + 1]
                val p2 = expanded[i + 2]
                val p3 = expanded[i + 3]
                for (j in 0 until segmentsPerSegment) {
                    val t = j.toFloat() / segmentsPerSegment.toFloat()
                    val t2 = t * t
                    val t3 = t2 * t
                    val x = 0.5f * ((2f * p1.x) +
                            (-p0.x + p2.x) * t +
                            (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * t2 +
                            (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * t3)
                    val y = 0.5f * ((2f * p1.y) +
                            (-p0.y + p2.y) * t +
                            (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 +
                            (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3)
                    samples.add(PointF(x, y))
                }
            }
            return samples
        }

        /**
         * 判断颜色是否明亮（用于决定文字颜色）。
         *
         * @param color 颜色值
         * @return true 表示亮色
         */
        @JvmStatic
        fun isColorBright(color: Int): Boolean {
            val luminance = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
            return luminance > 160
        }

        /**
         * 隐藏软键盘。
         *
         * @param context 上下文
         * @param view    当前获得焦点的视图
         */
        @JvmStatic
        fun hideKeyboard(context: Context, view: View?) {
            if (view != null) {
                val imm = context.getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                if (imm != null) {
                    imm.hideSoftInputFromWindow(view.windowToken, 0)
                }
            }
        }
    }
}
