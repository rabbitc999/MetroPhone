// com.rabbitc.subway.widget.StartEndBar.kt
package com.rabbitc.subway.widget

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.Nullable
import com.rabbitc.subway.R

/**
 * 起终点站点栏控件，用于显示和切换当前查询的起点和终点站点。
 * <p>
 * 支持从 XML 属性设置起终点文本、提示文本和返回按钮可见性。
 * 通过 {@link OnStartEndClickListener} 回调返回按钮点击事件。
 * </p>
 */
class StartEndBar @JvmOverloads constructor(
    context: Context,
    @Nullable attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private lateinit var tvStart: TextView
    private lateinit var tvEnd: TextView
    private lateinit var tvHint: TextView
    private var tvHeadTitle: TextView? = null
    private var headBar: LinearLayout? = null
    private var selectionRow: LinearLayout? = null
    private lateinit var btnBack: Button
    /** 右侧 40dp 占位（第一块）：用于补齐左侧元素，保证标题居中。 */
    private var headSpacer: View? = null
    /** 右侧 40dp 占位（第二块）：左侧同时有头像和返回键时再补一块。 */
    private var headSpacer2: View? = null
    /** 左侧 40dp 占位：既无头像也无返回键时顶替，保证标题仍居中。 */
    private var headLeftSpacer: View? = null
    /** 标题栏头像：点击打开左侧抽屉。 */
    private var headMenu: View? = null
    private var showMenu = false
    private var showBackButton = false

    /** 由 {@code app:alwaysShowSelection} 控制：两端都未选时是否仍显示这一行（地图页需要）。 */
    private var alwaysShowSelection = false

    /** 头部栏自带的下边距（QqHeadBar 的 12dp marginBottom），起终点行隐藏时一并收起。 */
    private var headBarBottomMargin = 0

    private var listener: OnStartEndClickListener? = null

    /**
     * 起终点栏回调接口。
     */
    fun interface OnStartEndClickListener {
        /**
         * 当用户点击返回按钮时回调。
         */
        fun onBackClick()
    }

    init {
        initView(context, attrs)
    }

    /**
     * 初始化组件内部状态。
     *
     * @param context 上下文
     * @param attrs attrs 参数
     */
    private fun initView(context: Context, attrs: AttributeSet?) {
        LayoutInflater.from(context).inflate(R.layout.view_start_end_bar, this, true)

        tvStart = findViewById(R.id.tv_start)
        tvEnd = findViewById(R.id.tv_end)
        tvHint = findViewById(R.id.tv_hint)
        btnBack = findViewById(R.id.btn_back)
        headSpacer = findViewById(R.id.head_spacer)
        headSpacer2 = findViewById(R.id.head_spacer2)
        headLeftSpacer = findViewById(R.id.head_left_spacer)
        headMenu = findViewById(R.id.imgTitleMenu)
        selectionRow = findViewById(R.id.selectionRow)
        headBar = findViewById(R.id.headBar)
        tvHeadTitle = findViewById(R.id.tv_head_title)

        btnBack.setOnClickListener {
            if (listener != null) listener?.onBackClick()
        }

        // 记录头部栏自带的下边距（QqHeadBar 的 12dp marginBottom），
        // 起终点行整行隐藏时要把这段边距一并收起，否则白底会把它染成一条白边
        val headParams = headBar?.layoutParams
        if (headParams is MarginLayoutParams) {
            headBarBottomMargin = headParams.bottomMargin
        }

        // 从 XML 读取自定义属性
        if (attrs != null) {
            val a: TypedArray = context.obtainStyledAttributes(attrs, R.styleable.StartEndBar)
            val startText = a.getString(R.styleable.StartEndBar_startText)
            val endText = a.getString(R.styleable.StartEndBar_endText)
            val hintText = a.getString(R.styleable.StartEndBar_hintText)
            val showBack = a.getBoolean(R.styleable.StartEndBar_showBackButton, false)
            val showHint = a.getBoolean(R.styleable.StartEndBar_showHint, false)
            alwaysShowSelection = a.getBoolean(R.styleable.StartEndBar_alwaysShowSelection, false)
            showMenu = a.getBoolean(R.styleable.StartEndBar_showMenu, false)
            val titleText = a.getString(R.styleable.StartEndBar_titleText)
            a.recycle()

            if (startText != null) tvStart.text = startText
            if (endText != null) tvEnd.text = endText
            if (hintText != null) tvHint.text = hintText
            setTitle(titleText)
            showBackButton(showBack)
            tvHint.visibility = if (showHint) View.VISIBLE else View.GONE
        }
        // 详情类页面（城市详情 / 线路详情 / 方向详情）没有选中站点时不该露出未选择 → 未选择这一行
        updateSelectionVisibility()
    }

    /**
     * 起终点行可见性：XML 显式给了文案（地图页）就常驻，否则有任一端选中才显示。
     *
     * <p>行被隐藏时同步把头部栏的下边距清零：本控件的白底背景会覆盖子 View 的
     * margin 区域，留着 12dp 下边距就会在浅蓝标题下面露出一条白边。
     */
    private fun updateSelectionVisibility() {
        val row = selectionRow
        val bar = headBar
        if (row == null || bar == null) return
        val visible = alwaysShowSelection || getStartStation() != null || getEndStation() != null
        row.visibility = if (visible) View.VISIBLE else View.GONE
        val marginParams = bar.layoutParams
        if (marginParams is MarginLayoutParams) {
            marginParams.bottomMargin = if (visible) headBarBottomMargin else 0
            bar.layoutParams = marginParams
        }

    }

    // ----- 公共方法 -----
    /**
     * 设置浅蓝色通栏标题；传 null / 空串时隐藏标题栏。
     */
    fun setTitle(title: String?) {
        val bar = headBar
        val titleView = tvHeadTitle
        if (bar == null || titleView == null) return
        if (title == null || title.isEmpty()) {
            bar.visibility = View.GONE
        } else {
            titleView.text = title
            bar.visibility = View.VISIBLE
        }
    }

    /**
     * 设置起点站点名称。
     *
     * @param station 站点名称，{@code null} 时显示"未选择"
     */
    fun setStartStation(station: String?) {
        tvStart.text = station ?: "未选择"
        updateSelectionVisibility()
    }

    /**
     * 设置终点站点名称。
     *
     * @param station 站点名称，{@code null} 时显示"未选择"
     */
    fun setEndStation(station: String?) {
        tvEnd.text = station ?: "未选择"
        updateSelectionVisibility()
    }

    /**
     * 设置返回按钮的可见性。
     *
     * @param show {@code true} 显示返回按钮，{@code false} 隐藏
     */
    fun showBackButton(show: Boolean) {
        showBackButton = show
        updateHeadBalance(show)
    }

    /** 是否显示左侧菜单入口。 */
    fun showMenu(show: Boolean) {
        showMenu = show
        updateHeadBalance(showBackButton)
    }

    /**
     * 菜单图标固定在最左（与主界面/地图页一致），返回键紧跟其后；右侧按左侧可见
     * 元素数量补等量 40dp 占位，使标题在四种有/无返回键、有/无菜单组合下
     * 都真正居中。二者都没有时左侧用一个占位顶替。
     */
    private fun updateHeadBalance(showBack: Boolean) {
        val menu = headMenu
        if (menu != null) {
            menu.visibility = if (showMenu) View.VISIBLE else View.GONE
        }
        btnBack.visibility = if (showBack) View.VISIBLE else View.GONE

        // 左侧可见元素数量：菜单 + 返回键，都没有则放一个占位。
        var leftCount = (if (showMenu) 1 else 0) + (if (showBack) 1 else 0)
        val leftSpacer = headLeftSpacer
        if (leftSpacer != null) {
            leftSpacer.visibility = if (leftCount == 0) View.VISIBLE else View.GONE
        }
        if (leftCount == 0) leftCount = 1

        // 右侧补等量占位，标题两侧等宽。
        val spacer = headSpacer
        if (spacer != null) {
            spacer.visibility = if (leftCount >= 1) View.VISIBLE else View.GONE
        }
        val spacer2 = headSpacer2
        if (spacer2 != null) {
            spacer2.visibility = if (leftCount >= 2) View.VISIBLE else View.GONE
        }
    }

    /**
     * 设置提示文本的可见性。
     *
     * @param show {@code true} 显示提示，{@code false} 隐藏
     */
    fun showHint(show: Boolean) {
        tvHint.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * 设置起终点栏点击监听器（返回按钮）。
     *
     * @param listener 点击监听器，可为 {@code null}
     */
    fun setOnStartEndClickListener(listener: OnStartEndClickListener?) {
        this.listener = listener
    }

    /**
     * 获取起点站点名称。
     *
     * @return 站点名称，若为"未选择"则返回 {@code null}
     */
    fun getStartStation(): String? {
        val text = tvStart.text.toString().trim()
        return if (text.isEmpty() || text == "未选择") null else text
    }

    /**
     * 获取终点站点名称。
     *
     * @return 站点名称，若为"未选择"则返回 {@code null}
     */
    fun getEndStation(): String? {
        val text = tvEnd.text.toString().trim()
        return if (text.isEmpty() || text == "未选择") null else text
    }
}
