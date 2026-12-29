/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.provider.Settings
import android.text.Layout
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import androidx.annotation.Keep
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import com.osfans.trime.R
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.footprints.WordbookHighlight
import com.osfans.trime.data.footprints.WordbookHighlightColors
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.GeneralStyle
import com.osfans.trime.ime.candidates.bilingual.CANDIDATE_TRANSLATION_MAX_WIDTH_DP
import com.osfans.trime.ime.candidates.bilingual.CandidatePresentation
import com.osfans.trime.ime.candidates.bilingual.CandidateTranslationRevealController
import com.osfans.trime.ime.candidates.bilingual.CandidateTranslationRevealListener
import com.osfans.trime.ime.candidates.bilingual.UNROLLED_CANDIDATE_MIN_HEIGHT_DP
import com.osfans.trime.ime.candidates.bilingual.UNROLLED_CANDIDATE_PHONETIC_HEIGHT_DP
import com.osfans.trime.ime.candidates.bilingual.bilingualPhoneticLineHeight
import com.osfans.trime.ime.candidates.bilingual.bilingualTranslationLineHeight
import com.osfans.trime.ime.candidates.bilingual.candidateSourceRowHeight
import com.osfans.trime.ime.candidates.bilingual.defaultBilingualCandidatePresenter
import com.osfans.trime.ime.candidates.bilingual.posTranslationSpan
import com.osfans.trime.ime.candidates.bilingual.resolveCandidateTypography
import com.osfans.trime.ime.candidates.bilingual.translationDisplay
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.GestureFrame
import com.osfans.trime.ime.keyboard.KeyBehavior
import com.osfans.trime.util.roundedRippleDrawable
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.baselineToBaselineOf
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.bottomToTopOf
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.topToBottomOf
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.horizontalPadding
import kotlin.math.ceil

/** 候选字实际测量与格子宽之间的余量：吸收 float→Int 舍入与字形墨迹外溢。 */
internal const val CANDIDATE_TEXT_FIT_SAFETY_PX = 2

internal fun candidateRequiredCellWidth(
    textMeasuredWidth: Float,
    commentMeasuredWidth: Float,
    commentOnRight: Boolean,
    commentGapPx: Int,
    horizontalPaddingPx: Int,
): Int {
    val textWidth = ceil(textMeasuredWidth).toInt() + CANDIDATE_TEXT_FIT_SAFETY_PX
    val commentWidth =
        if (commentMeasuredWidth <= 0f) {
            0
        } else {
            ceil(commentMeasuredWidth).toInt() + commentGapPx
        }
    val contentWidth =
        if (commentOnRight) {
            textWidth + commentWidth
        } else {
            maxOf(textWidth, commentWidth)
        }
    return contentWidth + horizontalPaddingPx * 2
}

class CandidateItemUi internal constructor(
    override val ctx: Context,
    private val theme: Theme,
    private val layoutMode: LayoutMode = LayoutMode.COMPACT,
    /** 只在「词书揭示状态变了」这种罕见事件里补查一次；每帧的译文由调用端随格子一起给。 */
    private val translationProvider: (CandidateProto) -> CandidatePresentation =
        defaultBilingualCandidatePresenter::present,
) : Ui {

    enum class LayoutMode {
        COMPACT,
        EXPANDED,
    }

    private val isExpanded = layoutMode == LayoutMode.EXPANDED

    /**
     * 一格内容的水平对齐：**一律靠左**（2026-10-15 用户拍板「确保候选词靠左显示」）。
     *
     * 旧实现是「只有当前页第 1 格且高亮才靠左，其余居中」，于是同一个候选会因为高亮
     * 挪到第 2 格而从靠左翻成居中——用户看到的就是「候选词偶尔还是会居中」。
     * 现在对齐不再看高不高亮、在第几格，格子只要比内容宽，字和译文都从头开始排。
     */
    private val itemGravity = Gravity.LEFT or Gravity.CENTER_VERTICAL

    /** 行内水平位置由注释链的 horizontalBias 决定（`text` 是 wrapContent，text.gravity 管不到它）。 */
    private val itemHorizontalBias = 0f
    private val itemWidth = ViewGroup.LayoutParams.MATCH_PARENT

    private val commentSize = theme.generalStyle.commentTextSize
    private val typography = theme.generalStyle.run {
        resolveCandidateTypography(
            candidateTextSize = candidateTextSize,
            commentTextSize = commentTextSize,
            compactCandidateTextSize = compactCandidateTextSize,
            compactTranslationTextSize = compactTranslationTextSize,
            compactPhoneticTextSize = compactPhoneticTextSize,
        )
    }
    private val textSize = typography.candidateTextSize
    private val translationSize = typography.translationTextSize
    private val translationLineHeight =
        bilingualTranslationLineHeight(translationSize * ctx.resources.configuration.fontScale, theme.generalStyle.commentHeight)
    private val phoneticSize = typography.phoneticTextSize
    private val phoneticLineHeight = bilingualPhoneticLineHeight(phoneticSize * ctx.resources.configuration.fontScale)

    private val textFont = FontManager.getTypeface("candidate_font")
    private val commentFont = FontManager.getTypeface("comment_font")

    private val textColor = ColorManager.getColor("candidate_text_color")
    private val commentColor = ColorManager.getColor("comment_text_color")

    private val hlCommentColor = ColorManager.getColor("hilited_comment_text_color")
    private val hlTextColor = ColorManager.getColor("hilited_candidate_text_color")
    private val hlBackColor = ColorManager.getColor("hilited_candidate_back_color")

    // 词书强调色走 app 资源而非键盘主题：主题里没有这个键，缺省会解析成透明色。
    private val wordbookColor: Int
        get() = ContextCompat.getColor(ctx, WordbookHighlightColors.colorRes(WordbookHighlight.colorIndex))

    /** 候选格下滑：把这一格显示的译词直接填进编辑框。由候选栏适配器挂上，没挂就是无操作。 */
    var onSwipeDown: (() -> Unit)? = null

    /** 手指下滑越过阈值、进入「松手就输入」的预选态：交出这一格在窗口里的位置。 */
    var onSwipeDownPreview: ((Rect) -> Unit)? = null

    /** 预选态结束：滑回阈值以内、手势被系统接管，或已经上屏。 */
    var onSwipeDownPreviewEnd: (() -> Unit)? = null

    init {
        WordbookHighlight.start()
    }

    private val commentPosition = theme.generalStyle.commentPosition
    private val commentVerticalBias = theme.generalStyle.commentVerticalBias
    private val candidateTextVerticalBias = theme.generalStyle.candidateTextVerticalBias

    private val di = InputDependencyManager.getInstance().di
    private val revealController: CandidateTranslationRevealController by di.instance()
    private var boundItem: CandidateProto? = null
    private var boundHighlighted = false
    private var restrictCompactTranslation = false
    private var boundCompactTranslation: String? = null
    private var readableSourceViewport = false
    private var followSourceTail = false
    private var viewportSource: String? = null
    private var viewportWidth = 0
    private var viewportContentWidth = 0
    private var viewportFollowTail = false
    /** 上次排版用的 readableSourceViewport；展开视图据此决定 scaleMode，变了必须重排。 */
    private var viewportSourceMode = false
    private var viewportGeneration = 0

    @Keep
    private val revealListener = CandidateTranslationRevealListener {
        // 词书刚揭示/刚收起：这一格的译文要重算一次，这是本视图唯一会自己查库的时机
        boundItem?.let { item -> render(item, boundHighlighted, translationProvider(item)) }
    }

    private val attachStateListener =
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                revealController.addListener(revealListener)
            }

            override fun onViewDetachedFromWindow(view: View) {
                revealController.removeListener(revealListener)
                translation.animate().cancel()
                phonetic.animate().cancel()
            }
        }

    private val text =
        view(::AutoScaleTextView) {
            id = View.generateViewId()
            this.textSize = this@CandidateItemUi.textSize
            typeface = textFont
            isSingleLine = true
            // 紧凑候选字交回 TextView 原生测量/绘制，宽度 wrapContent、永不省略末字；
            // 展开视图保留原 AutoScaleTextView 自绘路径。
            useNativeLayout = !isExpanded
            if (useNativeLayout) ellipsize = null
            gravity = itemGravity
            scaleMode = AutoScaleTextView.Mode.Proportional
        }

    private val comment =
        view(::AutoScaleTextView) {
            id = View.generateViewId()
            this.textSize = commentSize
            typeface = commentFont
            isSingleLine = true
            gravity = itemGravity
            scaleMode = AutoScaleTextView.Mode.Proportional
        }

    private val translation =
        textView {
            id = View.generateViewId()
            this.textSize = translationSize
            typeface = commentFont
            // 译词永远只占一行：栏高必须恒定，否则候选栏一变高，输入法窗口跟着变高，
            // 毛玻璃背景图就按新高度重新缩放一次，看上去就是"壁纸跳了一下"。
            // 宽度上限交给格子本身（排版端按译词自然宽加宽这一格），这里再钉一个 160dp
            // 会把加宽出来的部分截断，所以不设；只有展开视图仍按原上限收。
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minimumHeight = dp(translationLineHeight)
            if (isExpanded) maxWidth = dp(CANDIDATE_TRANSLATION_MAX_WIDTH_DP)
            // 顶对齐：这一行比文字高，居中会把一半富余留在文字上方，正好变成候选字和译文之间的空白。
            gravity = Gravity.LEFT or Gravity.TOP
            horizontalPadding = dp(theme.generalStyle.candidatePadding)
            isVisible = false
        }

    private val phonetic =
        textView {
            id = View.generateViewId()
            this.textSize = phoneticSize
            typeface = commentFont
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            if (!isExpanded) maxWidth = dp(CANDIDATE_TRANSLATION_MAX_WIDTH_DP)
            gravity = itemGravity
            horizontalPadding = dp(theme.generalStyle.candidatePadding)
            isVisible = false
        }

    private val content = constraintLayout {
        horizontalPadding = dp(theme.generalStyle.candidatePadding)
        when (commentPosition) {
            GeneralStyle.CommentPosition.RIGHT -> {
                add(
                    text,
                    lParams(wrapContent, wrapContent) {
                        // 底对齐而不是居中：候选字行比字形高，居中留下的下半段空隙会推高译文条。
                        bottomOfParent()
                        startOfParent()
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, wrapContent) {
                        startToEndOf(text, ctx.dp(1))
                        baselineToBaselineOf(text)
                    },
                )
            }
            GeneralStyle.CommentPosition.TOP -> {
                add(
                    text,
                    lParams(wrapContent, matchConstraints) {
                        // 靠左（见 alignsLeft）：块内水平位置由链的 bias 决定，居中约束会把字推回中间。
                        startOfParent()
                        endOfParent()
                        horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
                        horizontalBias = itemHorizontalBias
                        bottomOfParent()
                        topToBottomOf(comment)
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, matchConstraints) {
                        matchConstraintPercentHeight = 0.4f
                        startOfParent()
                        endOfParent()
                        horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
                        horizontalBias = itemHorizontalBias
                        topOfParent()
                        bottomToTopOf(text)
                    },
                )
            }
            GeneralStyle.CommentPosition.OVERLAY -> {
                add(
                    text,
                    lParams(wrapContent, wrapContent) {
                        startOfParent()
                        horizontalBias = itemHorizontalBias
                        verticalBias = candidateTextVerticalBias
                    },
                )
                add(
                    comment,
                    lParams(wrapContent, wrapContent) {
                        startOfParent()
                        horizontalBias = itemHorizontalBias
                        verticalBias = commentVerticalBias
                    },
                )
            }
        }
    }

    private val candidateContentTouch: GestureFrame = object : GestureFrame(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // HorizontalScrollView normally measures its child with an unspecified width.
            // Honor natural text width so the viewport clips/pans without reducing glyph size.
            val contentWidth = layoutParams?.width ?: -1
            val widthSpec = if (contentWidth > 0) MeasureSpec.makeMeasureSpec(contentWidth, MeasureSpec.EXACTLY) else widthMeasureSpec
            super.onMeasure(widthSpec, heightMeasureSpec)
        }

        /**
         * 下滑填译词「一旦判出下滑就钉死」（2026-10-11 用户报「下滑太多就不行了」）：
         * 基类按主导轴判向，手指往下拖时只要横向漂一下（|dx| > |dy|）就翻成左右滑，
         * 气泡当场被收掉、松手也不上屏——滑得越远越容易漂，就成了「滑太多不行」。
         */
        override fun detectSwipe(dx: Float, dy: Float): KeyBehavior {
            val behavior = super.detectSwipe(dx, dy)
            if (behavior == KeyBehavior.SWIPE_DOWN) swipeDownLocked = true
            // 手指回到起点上方才算放弃，回一点点不取消预选
            if (dy <= 0f) swipeDownLocked = false
            return if (swipeDownLocked) KeyBehavior.SWIPE_DOWN else behavior
        }

        /** 只要已经在往下拖，长按计时就让位——慢慢拖到底也不会弹出候选菜单。 */
        override fun yieldsLongPress(dx: Float, dy: Float): Boolean = dy > touchSlop

        // 一旦在往下拖就不许父级（HorizontalScrollView / 候选栏 RecyclerView）中途把这条
        // 序列截走：被拦截后子视图收 ACTION_CANCEL，气泡当场没、松手也不上屏。
        // DOWN 时不设，否则候选栏横向滚动又会被吃掉（2026-10-09 那个坑）。
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartY = event.y
                    swipeDownLocked = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.y - touchStartY > touchSlop) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.onTouchEvent(event)
        }

        private var touchStartY = 0f
        private var swipeDownLocked = false
    }.apply {
        // 让位开关只对这一格开：键盘按键仍要原地按住才连发/弹菜单
        longPressYieldsToMove = true
        add(content, FrameLayout.LayoutParams(-1, -1))
        // The inner gesture target lets HorizontalScrollView cancel taps/long presses when dragging.
        setOnClickListener { root.performClick() }
        setOnLongClickListener { root.performLongClick() }
        onSwipeDown = { this@CandidateItemUi.onSwipeDown?.invoke() }
        onSwipe = { behavior ->
            if (behavior == KeyBehavior.SWIPE_DOWN) {
                val location = IntArray(2)
                root.getLocationInWindow(location)
                onSwipeDownPreview?.invoke(
                    Rect(
                        location[0],
                        location[1],
                        location[0] + root.width,
                        location[1] + root.height,
                    ),
                )
            } else {
                onSwipeDownPreviewEnd?.invoke()
            }
        }
        onCancel = { onSwipeDownPreviewEnd?.invoke() }
    }

    private val candidateContentViewport = object : HorizontalScrollView(ctx) {
        // 格子内容没有可平移的余量时不接手势：HorizontalScrollView 只要横着拖过
        // touchSlop 就会 startDrag 并 requestDisallowInterceptTouchEvent，把整栏的
        // 横向滑动吃掉——外层候选栏 RecyclerView 就永远滚不动（2026-10-09 用户报
        // 「向右滑不动，只显示前几个候选」的根因）。有余量的格子（高亮格长译词）
        // 照旧内部平移，两种手势互不打架。
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val canPan = computeHorizontalScrollRange() > computeHorizontalScrollExtent()
            return if (canPan) super.onTouchEvent(event) else false
        }
    }.apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // 主题行高是下限：只有一行的时候格子高度不能塌
        minimumHeight = dp(candidateSourceRowHeight(theme.generalStyle.candidateViewHeight, textSize, ctx.resources.configuration.fontScale))
        // 子视图按内容量高，候选字换第二行时才撑得开；贴底放保住原来"文字坐在行底"的观感
        addView(candidateContentTouch, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) boundItem?.let(::updateCandidateViewport)
        }
    }

    private val stackedContent = verticalLayout {
        gravity = itemGravity
        add(
            candidateContentViewport,
            // 高亮那一格的候选字换行时这一行要跟着长高，所以不再钉死行高；一行的余量走 minimumHeight。
            lParams(itemWidth, wrapContent) {
                gravity = itemGravity
            },
        )
        add(
            translation,
            lParams(itemWidth, wrapContent) {
                gravity = itemGravity
            },
        )
        add(
            phonetic,
            lParams(itemWidth, dp(phoneticLineHeight)) {
                gravity = itemGravity
            },
        )
    }

    override val root: GestureFrame = view(::GestureFrame) {
        if (isExpanded) minimumHeight = dp(UNROLLED_CANDIDATE_MIN_HEIGHT_DP)
        addOnAttachStateChangeListener(attachStateListener)
        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) boundItem?.let(::renderCandidateText)
        }
        /**
         * candidate long press feedback is handled by `showCandidateActionMenu`
         */
        add(
            stackedContent,
            lParams(itemWidth, wrapContent) {
                gravity = itemGravity
            },
        )
    }

    @SuppressLint("UseKtx")
    internal fun update(
        item: CandidateProto,
        highlighted: Boolean,
        presentation: CandidatePresentation,
        prioritizeSource: Boolean = false,
    ) {
        boundItem = item
        boundHighlighted = highlighted
        restrictCompactTranslation = false
        readableSourceViewport = prioritizeSource
        followSourceTail = prioritizeSource
        boundCompactTranslation = null
        render(item, highlighted, presentation)
    }

    private fun renderCandidateText(item: CandidateProto) {
        root.contentDescription = item.text
        // 紧凑候选栏里候选格格宽由排版端按候选字自然宽给足，格子比栏宽就让整栏
        // 向右延伸横向滚动，绝不在格内缩字号或裁切（2026-12-17 用户口径）。
        // 只有展开视图固定三列网格，非整句格才保留按比例缩字号兜底。
        text.scaleMode =
            if (!isExpanded || readableSourceViewport) {
                AutoScaleTextView.Mode.None
            } else {
                AutoScaleTextView.Mode.Proportional
            }
        text.gravity = if (alignsLeft()) Gravity.LEFT or Gravity.CENTER_VERTICAL else itemGravity
        alignReadableSource()
        sizeSourceToContent()
        text.text = item.text
        updateCandidateViewport(item)
    }

    /**
     * 紧凑候选字保持 wrapContent，宽度交给 TextView 原生 Layout 自己量足（2026-12-26）。
     *
     * 12-17 曾把 `lp.width` 手钉成 `measureText + 2` 像素，但格内 `Mode.None` 自绘在链重排/
     * ViewHolder 复用时仍会偶发拿到约一个字宽的视图宽，把「晚了」画成「晚」、「控制」画成「控」。
     * 原生路径下 `useNativeLayout` 走 `super.onMeasure`/`super.onDraw`，wrapContent 按完整字串
     * 排版宽度测量，格宽则由 `ensureCandidateTextFits` 保底（不缩字号、不加省略号）。
     */
    private fun sizeSourceToContent() {
        val lp = text.layoutParams
        if (lp != null && lp.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
            text.layoutParams = lp
        }
    }

    /**
     * 格内水平对齐：**一律靠左**（2026-10-15 用户拍板「确保候选词靠左显示」）。
     *
     * 对齐独立于缩字号判据，不随高亮或第几格变化；原先靠左挂在含「只有第 1 格为真」
     * 的判据上，同一个候选会因为高亮挪到第 2 格而从靠左翻成居中。
     */
    private fun alignsLeft(): Boolean = true

    /**
     * 候选字是 wrapContent，text.gravity 管不到它在格子里的水平位置——那由注释链的
     * horizontalBias 决定（构造时一律 0.5 居中）。高亮格会按译词预算和行宽富余加宽到
     * 比内容宽，此时要把 bias 置 0，字和注释才真的靠左。
     */
    private fun alignReadableSource() {
        val bias = if (alignsLeft()) 0f else 0.5f
        for (aligned in arrayOf(text, comment)) {
            val params = aligned.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (params.horizontalBias != bias) {
                params.horizontalBias = bias
                aligned.layoutParams = params
            }
        }
    }

    private fun updateCandidateViewport(item: CandidateProto) {
        // 视口本身是 MATCH_PARENT，测量值要等一轮布局才更新；复用的格子直接读 .width
        // 会拿到上一格的宽度，文本在过宽的画布里居中，再被本格的右边缘切掉。
        val width = root.layoutParams.width.takeIf { it > 0 } ?: candidateContentViewport.width
        if (width <= 0) return
        // 格子宽由排版端给定，而排版端已经按候选字和译词的自然宽加宽过这一格，所以候选字
        // 永远排得下；整行都让给这一格还装不下才收省略号。不换行是硬要求——栏一长高，
        // 输入法窗口跟着变高，毛玻璃背景图就会按新高度重缩放一次。
        val desiredWidth = width
        text.isSingleLine = true
        text.maxWidth = Int.MAX_VALUE
        text.gravity = if (alignsLeft()) Gravity.LEFT or Gravity.CENTER_VERTICAL else itemGravity
        // 展开视图的 scaleMode 由 readableSourceViewport 决定（见 renderCandidateText）；
        // 它以前没进 changed 判断：格子被复用时状态翻了，宽度和文本都没变 →
        // 提前返回 → scaleMode 停在上一轮的值，同一行里就会出现「有的字大、有的字小」（2026-11-15 修）。
        val sourceMode = readableSourceViewport
        val changed =
            viewportSource != item.text ||
                viewportWidth != width ||
                viewportContentWidth != desiredWidth ||
                viewportFollowTail != followSourceTail ||
                viewportSourceMode != sourceMode
        if (!changed) return // A translation arriving must not disturb manual inspection of the source.
        viewportSource = item.text
        viewportWidth = width
        viewportContentWidth = desiredWidth
        viewportFollowTail = followSourceTail
        viewportSourceMode = sourceMode
        val generation = ++viewportGeneration
        if (candidateContentTouch.layoutParams.width != desiredWidth) {
            candidateContentTouch.layoutParams = candidateContentTouch.layoutParams.apply { this.width = desiredWidth }
        }
        candidateContentTouch.doOnLayout {
            // Run after the parent's layout; HorizontalScrollView restores/clamps its scroll
            // position after laying out this child and would otherwise undo the tail update.
            candidateContentViewport.post {
                if (generation == viewportGeneration && candidateContentViewport.isAttachedToWindow) {
                    val tail = (candidateContentTouch.width - candidateContentViewport.width).coerceAtLeast(0)
                    // 整句格靠左从头显示：滚到尾部会把句头切掉，看起来像「只剩译文」。
                    val showTail = followSourceTail && !readableSourceViewport && !isExpanded
                    candidateContentViewport.scrollTo(if (showTail) tail else 0, 0)
                }
            }
        }
    }

    internal fun updateCompact(
        item: CandidateProto,
        highlighted: Boolean,
        presentation: CandidatePresentation,
        compactTranslation: String?,
    ) {
        boundItem = item
        boundHighlighted = highlighted
        restrictCompactTranslation = true
        boundCompactTranslation = compactTranslation
        readableSourceViewport = false
        followSourceTail = false
        ensureCandidateTextFits(item)
        render(item, highlighted, presentation)
    }

    /**
     * 用候选字真正绘制时那把 Paint 再复核一次格子宽度。
     *
     * 排版端（CompactCandidateDelegate）用另一份 TextPaint 预算格宽；只要字体/字号/回退字体
     * 有任何偏差（例如运行中改过系统字体缩放、主题字体缓存），预算出来的格子就可能比
     * 实际排版的汉字窄，Mode.None 下末字会被 View 边界裁掉。这里以视图自己的 Paint 为准，
     * 格子不够宽就当场撑开（整栏横向滚动看全），不缩字号也不裁字。
     */
    private fun ensureCandidateTextFits(item: CandidateProto) {
        val params = root.layoutParams ?: return
        if (params.width <= 0) return
        val textWidth =
            maxOf(
                text.paint.measureText(item.text),
                Layout.getDesiredWidth(item.text, text.paint),
            )
        val required =
            candidateRequiredCellWidth(
                textMeasuredWidth = textWidth,
                commentMeasuredWidth = comment.paint.measureText(item.comment),
                commentOnRight = commentPosition == GeneralStyle.CommentPosition.RIGHT,
                commentGapPx = ctx.dp(1),
                horizontalPaddingPx = ctx.dp(theme.generalStyle.candidatePadding),
            )
        if (params.width < required) {
            params.width = required
            root.layoutParams = params
        }
    }

    @SuppressLint("UseKtx")
    private fun render(
        item: CandidateProto,
        highlighted: Boolean,
        presentation: CandidatePresentation,
    ) {
        val tColor = if (highlighted) hlTextColor else textColor
        val cColor = if (highlighted) hlCommentColor else commentColor
        val cornerRadius = if (isExpanded) 0f else ctx.dp(theme.generalStyle.candidateCornerRadius)
        // 高亮格无论有没有译词都有底色
        val contentColor = if (highlighted) hlBackColor else Color.TRANSPARENT

        root.background = roundedRippleDrawable(hlBackColor, cornerRadius, contentColor)
        renderCandidateText(item)
        text.setTextColor(tColor)

        val commentText = item.comment
        comment.text = commentText
        comment.setTextColor(cColor)
        comment.isVisible = commentText.isNotEmpty()
        if (commentPosition == GeneralStyle.CommentPosition.RIGHT) {
            // 注释为空时要把 text→comment 的 1dp 间隔归零：GONE 的注释仍参与约束链，
            // 留着间隔会让链比格内可用宽多出几像素，把末字挤出 TextView 被裁掉。
            val commentParams = comment.layoutParams as? ConstraintLayout.LayoutParams
            val gap = if (commentText.isEmpty()) 0 else ctx.dp(1)
            if (commentParams != null && commentParams.marginStart != gap) {
                commentParams.marginStart = gap
                comment.layoutParams = commentParams
            }
        }

        // 译文取哪一条、要不要因模式藏掉、词书有没有揭示，都在排版端判完了随格子一起给；
        // 展开视图没有排版端参与，用的就是 presentation 里词典那条，高亮格也一样显示。
        val display = translationDisplay(restrictCompactTranslation, boundCompactTranslation, presentation)
        val translationText = display.text
        val revealTranslation = translation.text.isNullOrEmpty() && !translationText.isNullOrEmpty()
        translation.animate().cancel()
        phonetic.animate().cancel()
        translation.alpha = 1f
        phonetic.alpha = 1f
        // 命中所选词书的译词换强调色；词性前缀跟着淡化成同色系，正文与注释色不再共用一个变量。
        val translationColor = if (WordbookHighlight.contains(translationText)) wordbookColor else cColor
        val translationContent = translationText?.let { text ->
            display.pos?.let { pos -> posTranslationSpan(pos, text, translationColor) } ?: text
        }
        // 高亮格靠左时译文条也跟着靠左，否则字在左、译文居中，一格两种对齐
        translation.gravity =
            if (alignsLeft()) Gravity.LEFT or Gravity.TOP else Gravity.CENTER_HORIZONTAL or Gravity.TOP
        translation.text = translationContent ?: ""
        translation.setTextColor(translationColor)
        translation.visibility =
            when {
                !translationText.isNullOrEmpty() -> View.VISIBLE
                presentation.reserveTranslationLine -> View.INVISIBLE
                else -> View.GONE
            }

        // 音标跟着词典译词走；高亮格被整句译文占据时不显示词典音标
        val phoneticText = presentation.phonetic.takeIf {
            !translationText.isNullOrEmpty() && translationText == presentation.translation
        }
        phonetic.text = phoneticText.orEmpty()
        phonetic.setTextColor(cColor)
        phonetic.visibility =
            when {
                !phoneticText.isNullOrEmpty() -> View.VISIBLE
                presentation.reservePhoneticLine -> View.INVISIBLE
                else -> View.GONE
            }
        if (revealTranslation && Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f) {
            translation.alpha = 0f
            translation.animate().alpha(1f).setDuration(120).start()
            if (!phoneticText.isNullOrEmpty()) {
                phonetic.alpha = 0f
                phonetic.animate().alpha(1f).setDuration(120).start()
            }
        }
        if (isExpanded) {
            root.minimumHeight = ctx.dp(
                if (presentation.reservePhoneticLine) {
                    UNROLLED_CANDIDATE_PHONETIC_HEIGHT_DP
                } else {
                    UNROLLED_CANDIDATE_MIN_HEIGHT_DP
                },
            )
        }
    }
}
