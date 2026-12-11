/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.Candidates
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.HANDWRITING_COMMIT_SETTLE_MS
import com.osfans.trime.data.prefs.HANDWRITING_FAST_COMMIT_SETTLE_MS
import com.osfans.trime.data.prefs.HANDWRITING_PREVIEW_DELAY_MS
import com.osfans.trime.data.prefs.MAX_AUTO_COMMIT_DELAY_MS
import com.osfans.trime.data.prefs.MIN_AUTO_COMMIT_DELAY_MS
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.KeyActionManager
import com.osfans.trime.ime.broadcast.InputBroadcaster
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.keyboard.isIconFont
import com.osfans.trime.ime.keyboard.toIconName
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ime.window.ResidentWindow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import timber.log.Timber
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 手写键盘（单字模式）：画布写一个字 → 出候选并上屏 → 写下一个。
 *
 * 交互分两级计时（2026-10-27 用户「候选出来延迟有点高，卡卡的」「写完就上屏」）：
 * 抬笔 [HANDWRITING_PREVIEW_DELAY_MS] 后先跑一次识别、只把候选显示到栏上；
 * 再静默 [HANDWRITING_COMMIT_SETTLE_MS] 把第一候选送进编辑器。两级之间共用同一份
 * 识别结果（见 [lastRecognition]），笔画没动就不重算。
 * 识别前换新笔画缓冲并清画布，下一个字不会把上一个字再识别一遍。
 *
 * 引擎分主备：模型已下载时走 [MlKitRecognizer]（神经网络，连笔质量最好）；
 * 候选不足 [OFFLINE_FALLBACK_BELOW] 时才回退 zinnia+HanziLookup 双引擎补位
 * （全离线，见 [mergeEngineCandidates]）——每次全跑是旧版「卡」的直接来源。
 * 「下载模型」按钮挂在设置页，用户触发一次即可。
 *
 * 全屏书写：画布透明铺满整屏、候选栏与控制条收缩到屏幕底部，见
 * [fullscreenWriting] 与 `InputView.applyFullscreenWritingLayout`。
 *
 * 挂载方式与 [com.osfans.trime.ime.symbol.LiquidWindow] 相同：ResidentWindow 常驻缓存，
 * 由工具栏的 `keywords_handwriting` FUNCTION 键与键盘选择窗口的「手写」项经
 * [CommonKeyboardActionListener] 切入，「键盘」键回 [KeyboardWindow]。
 * 刻意用 NoBarBoardWindow：Bar 版会在画布上方多出一行标题栏压薄画布，
 * 而返回入口控制条上已经有「键盘」键。
 *
 * 候选不设窗口内候选条：识别结果经 [InputBroadcaster] 广播 [Candidates.Bulk]，
 * 主候选栏与拼音输入同一行、同一渲染管线，译词、点击、长按菜单全部复用。
 * 主候选栏的点选经 [TrimeInputMethodService.selectCandidateFromPresentation] 的
 * 手写分支回到 [commitCandidateAt] 上屏——手写候选不在 Rime 组字里，
 * rime 的候选选择器对不上号。
 */
class HandwritingWindow :
    BoardWindow.NoBarBoardWindow(),
    ResidentWindow {
    private val service: TrimeInputMethodService by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val commonKeyboardActionListener: CommonKeyboardActionListener by di.instance()
    private val broadcaster: InputBroadcaster by di.instance()

    // 识别专用单线程执行器：按需起线程，空闲 60s 回收，不常驻进程。
    private val recognitionExecutor =
        ThreadPoolExecutor(0, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
            allowCoreThreadTimeOut(true)
        }

    /** 每次清屏/上屏/离开窗口自增，迟到的识别结果按代次丢弃。 */
    private val generation = AtomicInteger()

    private var engineReady = false

    /** 第二引擎 HanziLookup 是否就绪（离线兜底，见 [HanziLookupRecognizer]）。 */
    private var hanziReady = false

    /** 主引擎 ML Kit 是否可用（recognizer 已创建；模型下载状态另见 [mlKitModelReady]）。 */
    private var mlKitReady = false

    /**
     * ML Kit 模型是否已下载（决定走 ML Kit 还是离线双引擎）。
     *
     * 必须跟着 [MlKitRecognizer.modelState] 走，不能只在 onAttached 里刷一次：
     * 下载入口在设置页（2026-10-26 用户要求搬过去），用户在那边下载完再切回来时
     * 本窗口可能一直是活着的，`onAttached` 那一段还被三个引擎的就绪判断包着、
     * 可能整段跳过。这里用订阅保证「下载完成 → 下一次识别立刻走主引擎」。
     */
    @Volatile
    private var mlKitModelReady = false

    /** [MlKitRecognizer.modelState] 的订阅；窗口常驻，只建一次。 */
    private var modelStateJob: Job? = null

    /** 主线程 Handler：驱动抬笔后的两阶段计时（先识别出候选，再决定上屏）。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 预识别：抬笔 [HANDWRITING_PREVIEW_DELAY_MS] 后跑一次识别，只显示候选。 */
    private val previewRunnable = Runnable { recognizeCurrentStrokes(commitAfter = false) }

    /** 提交：抬笔 [HANDWRITING_COMMIT_SETTLE_MS] 后把第一候选上屏（写完整字就进去）。 */
    private val commitRunnable = Runnable { recognizeCurrentStrokes(commitAfter = true) }

    /** 「停顿后上屏」的计时：识别回来且是第一候选时才排，落笔/换字即撤销。 */
    private val autoCommitRunnable = Runnable { commitFirstCandidate() }

    /**
     * 抬笔后排两级计时：先预识别出候选，再按「这一笔到底算不算写完」决定何时上屏。
     *
     * 静默窗口按档位取（[commitSettleMs]）：默认档 800ms，最快档 500ms。
     * 上一版固定 350ms，用户立刻反馈「没写完，就停顿一点就上屏了」——
     * 350 比一个字内部两笔之间的自然停顿还短，第一笔刚停就被当成整字。
     */
    private fun scheduleStrokeTimers() {
        mainHandler.removeCallbacks(previewRunnable)
        mainHandler.removeCallbacks(commitRunnable)
        mainHandler.postDelayed(previewRunnable, HANDWRITING_PREVIEW_DELAY_MS)
        mainHandler.postDelayed(commitRunnable, commitSettleMs())
    }

    /**
     * 抬笔到上屏要安静多久（毫秒）。
     *
     * - [AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION]：候选一出来就上屏，但仍要
     *   跨过「一个字内部两笔之间」的停顿，所以取 500ms 而不是 0；
     * - 其余档位：800ms。旧版「停顿后上屏」用偏好里的 `autoCommitDelay`（默认 700），
     *   而 700 对多笔字同样偏短，这里统一抬到 800；
     * - `ON_STROKE` / `OFF` 不靠这个计时上屏（前者等下一笔，后者不自动），
     *   但预识别仍需要它来兜底显示候选，取 800 即可。
     */
    private fun commitSettleMs(): Long {
        val mode = prefs.autoCommit.getValue()
        return if (mode == AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION) {
            HANDWRITING_FAST_COMMIT_SETTLE_MS
        } else {
            HANDWRITING_COMMIT_SETTLE_MS
        }
    }

    private val prefs get() = AppPrefs.defaultInstance().handwriting

    /** 控制条：全屏书写时要整条隐藏，所以留引用。 */
    private var controlRow: View? = null

    private val _requestedBoardHeight =
        MutableStateFlow(0)

    /**
     * 手写窗口希望输入区域有多高（像素），0 表示不干预。
     *
     * `InputView` 订阅它：手写窗口是常驻窗口，贴上去的时候 `InputView` 才知道
     * 该把 `windowManager.view` 拉多高。改动前那里只有「主键盘高度 + 候选栏让出的高」
     * 一个来源，所以手写画布永远只有键盘那么高——这是「画板太小」的结构性原因。
     */
    val requestedBoardHeight: StateFlow<Int> = _requestedBoardHeight.asStateFlow()

    /**
     * 本窗口此刻是否贴在栈顶。
     *
     * 单独用一个流而不是让 `InputView` 去问 `BoardWindowManager.isAttached`：
     * 后者是拉取式布尔值，切换窗口时不会发通知，flow 就不会重算，
     * 结果是从手写切回拼音键盘后高度不还原。
     */
    private val _attached = MutableStateFlow(false)

    /** 手写窗口是否正贴在栈顶；`InputView` 据此决定用请求高度还是主键盘高度。 */
    val attached: StateFlow<Boolean> = _attached.asStateFlow()

    /**
     * 此刻是否处于**全屏书写**（偏好打开且本窗口贴在栈顶）。
     *
     * 全屏书写不是「把输入区域拉高」那么简单：输入法窗口要占满整屏、画布透明，
     * 应用只被底部那一条（候选栏 + 控制条）顶起——这才对齐其他输入法的做法
     * （用户原话「全屏书写的时候键盘会向下收缩，然后整个屏幕都能书写，
     * 没有画板，或者画板是透明的」）。
     *
     * 因此这个流有两个消费者：
     * - `InputView` 用它翻转布局（候选栏从顶部移到底部）并把画布铺满、背景透明；
     * - `TrimeInputMethodService.onComputeInsets` 用它走
     *   [com.osfans.trime.ime.core.ImeInsetsPolicy.fullscreenContentTop]，
     *   只把底栏算作键盘，而不是把整块屏都算成键盘（那样应用会被顶到屏幕外）。
     */
    private val _fullscreenWriting = MutableStateFlow(false)

    /** 是否处于全屏书写（含「本窗口是否在栈顶」的判断）。 */
    val fullscreenWriting: StateFlow<Boolean> = _fullscreenWriting.asStateFlow()

    /** 最近一次识别出的候选，主候选栏显示的就是它；点击路由见 service 的手写分支。 */
    var activeCandidates: List<String> = emptyList()
        private set

    /**
     * 待落盘的样本：最近一次识别时的完整画布笔画（原始坐标）。上屏时连同选中的
     * 字追加进本地样本文件（仅 debug 构建，不出设备），清屏/离开视为拒绝、丢弃。
     * 只在主线程读写（识别入口与上屏都在主线程），无需加锁。
     */
    private var pendingSample: Pair<IntArray, IntArray>? = null

    /** 是否正有手写候选挂在主候选栏上（service 据此路由点选）。 */
    val hasActiveCandidates: Boolean
        get() = activeCandidates.isNotEmpty()

    /**
     * 最近一次识别结果，供「提交阶段」复用（见 [recognizeCurrentStrokes]）。
     *
     * [revision] 是产生这份结果时的 [HandwritingCanvasView.strokeRevision]：
     * 预识别与提交之间用户若又写了一笔，修订号变了就重算，绝不拿旧候选上屏。
     * 只在主线程读写（识别回来的回调与提交都在主线程）。
     */
    private var lastRecognition: RecognitionResult? = null

    private data class RecognitionResult(
        val revision: Int,
        val generation: Int,
        val protos: List<CandidateProto>,
    )

    /**
     * 最近一次**自动上屏**送进编辑器的字，null 表示没有待改选的字。
     *
     * 用户改选候选时先把它删掉（见 [replacePreviousAutoCommitIfAny]）；
     * 手动点选、清屏、离开窗口都会把它清空。
     */
    private var autoCommittedText: String? = null

    private lateinit var canvasView: HandwritingCanvasView

    companion object : ResidentWindow.Key {
        const val MAX_CANDIDATES = 20

        /**
         * 双引擎候选按名次交错合并（去重，[limit] 截断）。HanziLookup 排前面：
         * 连笔、笔数不齐、笔顺错位正是 zinnia 整字 SVM 的死穴而对齐打分的强项；
         * 工整书写两引擎第一通常一致，不一致时 zinnia 的答案退居第二仍可见。
         */
        fun mergeEngineCandidates(
            hanzi: List<ZinniaRecognizer.Candidate>,
            zinnia: List<ZinniaRecognizer.Candidate>,
            limit: Int,
        ): List<String> {
            val out = ArrayList<String>(minOf(limit, hanzi.size + zinnia.size))
            val seen = HashSet<String>()
            for (i in 0 until maxOf(hanzi.size, zinnia.size)) {
                hanzi.getOrNull(i)?.let { if (out.size < limit && seen.add(it.text)) out.add(it.text) }
                zinnia.getOrNull(i)?.let { if (out.size < limit && seen.add(it.text)) out.add(it.text) }
            }
            return out
        }

        /**
         * 离线双引擎与 ML Kit 候选的合并：ML Kit 置信度排序可信（神经网络），
         * 全部排前；离线结果按名次接在后面兜底（ML Kit 偶发漏字时仍可见）。
         */
        fun mergeWithMlKit(
            mlKit: List<String>,
            offline: List<String>,
            limit: Int,
        ): List<String> {
            val out = ArrayList<String>(minOf(limit, mlKit.size + offline.size))
            val seen = HashSet<String>()
            for (c in mlKit) if (out.size < limit && seen.add(c)) out.add(c)
            for (c in offline) if (out.size < limit && seen.add(c)) out.add(c)
            return out
        }

        /** 笔画送识别前先归一化进这个边长的正方形（见 [HandwritingStrokes.prepareForRecognition]）。 */
        const val NORMALIZED_CANVAS_SIZE = 256

        /**
         * 每次分类（单变体×单笔顺）向引擎要的候选深度；合并去重后取 [MAX_CANDIDATES] 展示。
         */
        const val MERGE_DEPTH = 30

        /**
         * ML Kit 候选少于这个数量时才跑离线引擎补位。
         *
         * 2026-10-27 用户反馈「候选出来延迟有点高，卡卡的」：旧实现无论 ML Kit 是否
         * 已经给出结果，都把 zinnia（还要按笔顺排列乘上去）与 HanziLookup 全跑一遍，
         * 而 ML Kit 在模型就绪时几乎总能给出足够候选。补位门槛设为 6，
         * 既保证「ML Kit 偶发只回一两个字」时仍有离线兜底，又消掉绝大多数无用计算。
         */
        const val OFFLINE_FALLBACK_BELOW = 6

        /**
         * 抬笔到**出候选**的间隔（毫秒），见 `HANDWRITING_PREVIEW_DELAY_MS`。
         *
         * 旧实现是「抬笔后 800ms 才开始识别」，把识别耗时又叠在 800ms 之上，
         * 用户感知就是「抬起手，卡一下，才有候选」。
         */
        const val PREVIEW_DELAY_MS = HANDWRITING_PREVIEW_DELAY_MS

        /**
         * 抬笔到**上屏**的间隔（毫秒），见 `HANDWRITING_COMMIT_SETTLE_MS`。
         * 必须跨过「一个字内部两笔之间」的停顿（约 400~600ms），800 是实测手感值。
         */
        const val COMMIT_SETTLE_MS = HANDWRITING_COMMIT_SETTLE_MS

        /** 「写完就上屏」最快档的静默窗口，见 `HANDWRITING_FAST_COMMIT_SETTLE_MS`。 */
        const val FAST_COMMIT_SETTLE_MS = HANDWRITING_FAST_COMMIT_SETTLE_MS

        /**
         * 底部按键区高度（dp）。
         *
         * 2026-10-27 对照搜狗手写键盘从 44 提到 52：按键行要能容下 22dp 图标 + 上下内距，
         * 44 装出来偏扁，按起来像"细条"而不是键。52 与主键盘键高下限接近。
         */
        const val CONTROL_ROW_HEIGHT_DP = 52
        const val CONTROL_TEXT_SIZE_SP = 15f
        const val CONTROL_ICON_SIZE_DP = 24
        const val CONTROL_ICON_PADDING_DP = 12

        /** 键帽圆角（dp），与主键盘同一档视觉。 */
        const val KEY_CORNER_DP = 8

        /** 键与键之间的缝（dp）。 */
        const val KEY_GAP_DP = 4

        /**
         * 底部按键的宽度权重（2026-10-27 对照搜狗手写键盘）。
         *
         * 空格最宽、功能键等宽：这是真实键盘的比例关系，用户不用重新学。
         * 旧版是六个按钮平分，空格和退格一样窄，手感与主键盘完全对不上。
         */
        const val CONTROL_WEIGHT_SPACE = 3.2f
        const val CONTROL_WEIGHT_SIDE = 1.4f
        const val CANVAS_INK_WIDTH_DP = 6
        const val REPEAT_DELAY_MS = 400L
        const val REPEAT_INTERVAL_MS = 50L

        /**
         * 全屏书写时**旧的**请求高度比例，仅作历史参考保留。
         *
         * 2026-10-27 起全屏书写不再用「屏高 × 比例」去拉高输入区域：那片被拉高的区域
         * 仍然会把应用往上顶，而且底部还留着一条不透明的画板底边——用户的原话是
         * 「全屏书写很不合理……整个屏幕都能书写，没有画板，或者画板是透明的」。
         * 现在的做法是输入法窗口满屏 + 画布透明 + 底栏收缩，见
         * `InputView.applyFullscreenWritingLayout` 与 `resolveBoardWindowHeight` 的
         * `fullscreen` 分支。这个常量不再参与任何计算，删掉会丢失「为什么改」的线索。
         */
        @Deprecated("全屏书写改用整屏透明写入层，不再按比例加高输入区域")
        const val FULLSCREEN_HEIGHT_RATIO = 0.78f
    }

    override val key: ResidentWindow.Key
        get() = HandwritingWindow

    override fun onCreateView(): View {
        canvasView =
            HandwritingCanvasView(context).apply {
                // 两阶段交互（2026-10-27 用户「候选出来慢、卡卡的」）：
                // 抬笔后先排**预识别**——只把候选显示到栏上，不进编辑器；
                // 再排**提交**——静默到「这一笔确实写完了」才把第一候选上屏。
                // 拆成两个计时器的原因：识别本身要几十到几百毫秒，旧实现把它整个
                // 塞进 800ms 之后才开始，用户感知就是「抬笔 → 卡一会儿 → 才有候选」。
                onStrokeFinished = {
                    scheduleStrokeTimers()
                }
                onStrokeStarted = {
                    mainHandler.removeCallbacks(previewRunnable)
                    mainHandler.removeCallbacks(commitRunnable)
                    // 「落笔即上屏」：上一字的候选还挂着时，这一笔表示用户要继续写下一个字，
                    // 于是先把第一候选送进编辑器。必须**先**上屏再让新笔画进来，
                    // 顺序反了会把两个字并进同一次识别。
                    commitOnStrokeIfNeeded()
                }
                // 全屏书写时控制条整条隐藏，双击画布退出（见 HandwritingCanvasView）。
                onDoubleTap = { exitFullscreen() }
                onDoubleTapConsumed = {
                    mainHandler.removeCallbacks(previewRunnable)
                    mainHandler.removeCallbacks(commitRunnable)
                }
            }

        // 悬浮布局：画布吃满窗口全高，控制条悬浮在下边缘。
        // 线性堆叠会把画布压到只剩 160dp 左右，写字施展不开。
        //
        // 2026-10-27 全屏书写时画布透明铺满整屏，控制条仍是这条悬浮带——
        // 「键盘向下收缩」之后，用户能看到的那一块底栏就是「候选栏 + 这条控制条」，
        // 两者加起来正是 `onComputeInsets` 报给系统的键盘高度（见 fullscreenBottomBarHeight）。
        return FrameLayout(context).apply {
            addView(
                canvasView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            controlRow = buildControlRow()
            addView(
                controlRow,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(CONTROL_ROW_HEIGHT_DP), Gravity.BOTTOM),
            )
        }
    }

    override fun onAttached() {
        applyThemeColors()
        applyBoardPreferences()
        _attached.value = true
        notifyFullscreenState()
        HanziPinyin.ensureLoaded(context)
        // 模型状态改成常驻订阅（见 mlKitModelReady 注释）：不能只在 onAttached 刷一次。
        if (modelStateJob == null) {
            modelStateJob =
                service.lifecycleScope.launch {
                    MlKitRecognizer.modelState.collect { ready ->
                        mlKitModelReady = ready == true
                        Timber.d("hw mlkit model ready=$ready")
                    }
                }
        }
        if (!engineReady || !hanziReady || !mlKitReady) {
            val gen = generation.get()
            recognitionExecutor.execute {
                val zinniaOk = engineReady || ZinniaRecognizer.ensureOpened(context)
                val hanziOk = hanziReady || HanziLookupRecognizer.ensureOpened(context)
                ContextCompat.getMainExecutor(context).execute {
                    if (generation.get() != gen) return@execute
                    engineReady = zinniaOk
                    hanziReady = hanziOk
                    // ML Kit recognizer 的创建很轻（模型加载在首次识别），主线程做；
                    // 模型状态走上面的订阅，这里只需要建好 recognizer 并主动查一次。
                    mlKitReady = MlKitRecognizer.ensureOpened(context)
                    MlKitRecognizer.refreshDownloadedState { }
                    if (zinniaOk || hanziOk || mlKitReady) {
                        // 引擎就绪前已经画下的笔画补一次识别（只出候选，不抢着上屏：
                        // 这时用户可能还在写，交给上面的计时器决定）。
                        recognizeCurrentStrokes(commitAfter = false)
                    } else {
                        Toast.makeText(context, R.string.handwriting_init_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            // 引擎都就绪时上面那段会跳过，但仍要主动确认一次模型状态：
            // 用户可能刚在设置页下载完模型，而它上次的情况是「未下载」。
            MlKitRecognizer.refreshDownloadedState { }
        }
    }

    override fun onDetached() {
        _attached.value = false
        // 必须重算全屏状态再走：`fullscreenWriting` = 全屏偏好 && attached。
        // detach 后若不重算，离开手写（比如切回拼音键盘）时它仍停在 true，
        // InputView 就永远不会执行全屏退出的还原分支——拼音键盘被装进全屏约束里，
        // 键帽叠在候选栏和底部工具行上（2026-11-06 实测：进过一次全屏后，切回拼音
        // 再点工具栏开任何弹层，回来键盘整个错乱，且本进程内不会自愈）。
        // onAttached 里有对称的 notifyFullscreenState() 调用。
        notifyFullscreenState()
        mainHandler.removeCallbacks(previewRunnable)
        mainHandler.removeCallbacks(commitRunnable)
        mainHandler.removeCallbacks(autoCommitRunnable)
        generation.incrementAndGet()
        lastRecognition = null
        autoCommittedText = null
        pendingSample = null
        canvasView.clearInk()
        showCandidates(emptyList())
    }

    private fun applyThemeColors() {
        canvasView.inkColor = ColorManager.getColor("candidate_text_color")
        canvasView.canvasColor = ColorManager.getColor("keyboard_back_color")
        canvasView.inkWidthPx = context.dp(CANVAS_INK_WIDTH_DP).toFloat()
        // 参考格取次要文字色，透明度由画布统一压淡（见 HandwritingCanvasView.GRID_ALPHA）。
        canvasView.guideColor = ColorManager.getColor("comment_text_color")
    }

    /**
     * 应用手写偏好（画板高度 / 全屏书写）。
     *
     * 画板高度做成本窗口的**请求高度**而不是去改主键盘：主键盘高度是全局量
     * （`InputView` 用它算整个输入区域的高），手写窗口改它会连累拼音键盘。
     * 这里把请求高度推给 `InputView` 订阅的 [requestedBoardHeight]。
     */
    private fun applyBoardPreferences() {
        // 2026-10-27 改：全屏书写**保留控制条**。上一版把它整条隐藏，结果全屏里
        // 既删不了字也退不出去（只能靠双击这个隐藏手势）。现在控制条属于
        // 「键盘向下收缩」的那一条底栏，和候选栏一起排在屏幕底部。
        controlRow?.visibility = View.VISIBLE
        rebuildControlRow()
        notifyBoardHeightChanged()
    }

    /**
     * 重建底部按键区。
     *
     * 必须重建而不是只改可见性：全屏键在「已经全屏」时整颗都不该存在
     * （见 [buildControlRow]），按键数量变了，权重分配也要跟着重算。
     * 这是本窗口内唯一的 UI 重建点，负担很轻。
     */
    private fun rebuildControlRow() {
        val container = controlRow?.parent as? ViewGroup ?: return
        val old = controlRow
        val fresh = buildControlRow()
        val index = container.indexOfChild(old)
        container.removeView(old)
        container.addView(
            fresh,
            index.coerceAtLeast(0),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(CONTROL_ROW_HEIGHT_DP),
                Gravity.BOTTOM,
            ),
        )
        controlRow = fresh
    }

    /** 把当前偏好的结果推到 [requestedBoardHeight]；0 表示「不干预，用默认键盘高」。 */
    private fun notifyBoardHeightChanged() {
        _requestedBoardHeight.value = resolveRequestedBoardHeight()
    }

    /**
     * 本窗口希望输入区域内容有多高（像素）；0 表示不干预、沿用主键盘高度。
     *
     * - 全屏书写：由 `InputView` 直接按整屏高接管（见 `resolveBoardWindowHeight` 的
     *   `fullscreen` 分支），这里返回 0 表示不参与，避免两个来源互相覆盖；
     * - 档位模式：主键盘高度 × 档位百分比（[AppPrefs.Handwriting.BoardHeight.percent]），
     *   `COMPACT` 档等于 100%，行为与改动前完全一致；更高档位再放大。
     */
    private fun resolveRequestedBoardHeight(): Int {
        if (prefs.fullscreen.getValue()) return 0
        val base = keyboardHeightPx
        if (base <= 0) return 0
        return (base * prefs.boardHeight.getValue().percent / 100f).toInt()
    }

    /**
     * 主键盘当前高度，由 `InputView` 注入（它持有 `KeyboardWindow`）。
     * 手写窗口自己拿不到键盘高度，所以反向依赖由上层推送。
     */
    fun updateKeyboardHeight(heightPx: Int) {
        if (keyboardHeightPx == heightPx) return
        keyboardHeightPx = heightPx
        notifyBoardHeightChanged()
    }

    private var keyboardHeightPx: Int = 0

    /** 设置页改过偏好后回到输入法时，按新偏好重算一次（幂等）。 */
    fun refreshBoardPreferences() {
        // 视图还没创建过（输入法窗口从未建立）时什么都不用做：
        // 下次 onAttached 会按当时的偏好重新算，这里硬算只会碰到未初始化的 canvasView。
        if (!::canvasView.isInitialized) return
        applyBoardPreferences()
        notifyFullscreenState()
    }

    /**
     * 把「此刻是否全屏书写」推到 [fullscreenWriting]，并按状态切换画布的透明底色。
     *
     * 全屏书写时画布**不画底色**，只画墨迹——用户看到的画面是应用本体 + 自己的笔迹，
     * 这就是用户要的「没有画板、或者画板是透明的」。退出全屏恢复主题底色。
     */
    private fun notifyFullscreenState() {
        if (!::canvasView.isInitialized) return
        val active = prefs.fullscreen.getValue() && _attached.value
        _fullscreenWriting.value = active
        canvasView.canvasColor =
            if (active) Color.TRANSPARENT else ColorManager.getColor("keyboard_back_color")
        // 全屏要求画板完全透明以露出应用界面，这时不能压参考格（会挡住应用内容）；
        // 非全屏时参考格给出「字写多大、写哪」的锚点，对齐搜狗手写的淡格。
        canvasView.showGuideGrid = !active
    }

    /**
     * `InputView` 切完全屏布局后回调。
     *
     * 全屏切换会改宿主高度（键盘高 → 整屏），画布尺寸随之变化；清掉笔画缓冲，
     * 避免把「按旧尺寸归一化过的坐标」带进新布局。
     */
    fun onFullscreenWritingLayoutChanged(fullscreen: Boolean) {
        if (!::canvasView.isInitialized) return
        mainHandler.removeCallbacks(previewRunnable)
        mainHandler.removeCallbacks(commitRunnable)
        generation.incrementAndGet()
        lastRecognition = null
        autoCommittedText = null
        canvasView.clearInk()
        showCandidates(emptyList())
        Timber.d("hw fullscreen layout changed: fullscreen=$fullscreen")
    }

    /**
     * 全屏书写时底部条（候选栏 + 控制条）的高度，供 `onComputeInsets` 只把这一条算作键盘。
     *
     * 控制条在全屏时**保留**（清屏/退格/空格/回车/退出全屏都在上面）：整条隐藏过一版，
     * 结果用户在全屏里既删不了字也退不出去。它现在排在候选栏下方的那个透明带里，
     * 属于「键盘向下收缩」的那一条。
     */
    fun fullscreenBottomBarHeight(barHeightPx: Int): Int {
        if (!::canvasView.isInitialized) return barHeightPx
        val control =
            if (controlRow?.visibility == View.VISIBLE) context.dp(CONTROL_ROW_HEIGHT_DP) else 0
        return barHeightPx + control
    }

    /** 双击画布退出全屏书写：写回偏好并立刻按新偏好重排布局。 */
    private fun exitFullscreen() {
        if (!prefs.fullscreen.getValue()) return
        prefs.fullscreen.setValue(false)
        applyBoardPreferences()
        notifyFullscreenState()
        Toast.makeText(context, R.string.handwriting_fullscreen_exit, Toast.LENGTH_SHORT).show()
    }

    /**
     * 控制条上的「全屏书写」键：进全屏。
     *
     * 进全屏后控制条**保留**在底部条里（清屏/退格/空格/回车/退出都在上面），
     * 退出另有画布双击这一条捷径。
     */
    private fun enterFullscreen() {
        if (prefs.fullscreen.getValue()) return
        prefs.fullscreen.setValue(true)
        applyBoardPreferences()
        notifyFullscreenState()
        Toast.makeText(context, R.string.handwriting_fullscreen_exit, Toast.LENGTH_SHORT).show()
    }

    /**
     * 底部按键区（2026-10-27 用户要求「参考搜狗输入法的手写键盘」）。
     *
     * 搜狗的形态是：**一整行真正的键盘键**（符 / 123 / 空格 / 中英 / 退格），
     * 右侧再挂一列竖排标点。本项目旧版不是这样——它是一排等宽文字/图标按钮
     * （橡皮/退格/空格/回车/全屏/键盘），既不像键盘、也不方便连按。
     *
     * 现在改成：
     * - 左：清屏（手写专属，必须有，否则擦了重写要切走）
     * - 中：空格键（最宽，与主键盘同比例手感）
     * - 右：退格（可长按连发）
     * - 末尾：回车、全屏、切回键盘
     * 标点不做成右侧竖排：竖排要占掉画布右侧整条，手写时反而更窄
     * （本项目是单字模式，不像搜狗那样需要给整行留白）。
     */
    private fun buildControlRow(): View {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(displayedControlBackground())
                // 键之间留一条细缝，视觉上才是「一排按键」而不是一条色带。
                setPadding(KEY_GAP_DP, KEY_GAP_DP, KEY_GAP_DP, KEY_GAP_DP)
            }

        fun key(view: View, weight: Float) {
            // 键帽：与主键盘同色系（key_back_color），圆角与内距同源，
            // 这样手写键盘看起来就是同一套键盘，而不是另一套控件。
            view.background =
                GradientDrawable().apply {
                    setColor(ColorManager.getColor("key_back_color"))
                    cornerRadius = context.dp(KEY_CORNER_DP).toFloat()
                }
            row.addView(
                view,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                    val gap = context.dp(KEY_GAP_DP)
                    setMargins(gap / 2, 0, gap / 2, 0)
                },
            )
        }

        fun textKey(
            label: CharSequence,
            weight: Float,
            repeatable: Boolean = false,
            onClick: () -> Unit,
        ) {
            val label1 =
                TextView(context).apply {
                    text = label
                    textSize = CONTROL_TEXT_SIZE_SP
                    gravity = Gravity.CENTER
                    setTextColor(ColorManager.getColor("key_text_color"))
                    if (repeatable) enablePressRepeat(onClick) else setOnClickListener { onClick() }
                }
            key(label1, weight)
        }

        fun iconKey(
            icon: String,
            labelRes: Int,
            weight: Float,
            repeatable: Boolean = false,
            onClick: () -> Unit,
        ) {
            val drawable =
                IconicsDrawable(context, icon.toIconName()).apply {
                    sizeDp = CONTROL_ICON_SIZE_DP
                }
            drawable.colorFilter =
                PorterDuffColorFilter(ColorManager.getColor("key_text_color"), PorterDuff.Mode.SRC_IN)
            val pad = context.dp(CONTROL_ICON_PADDING_DP)
            val buttonView =
                ImageView(context).apply {
                    setImageDrawable(drawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = context.getString(labelRes)
                    setPadding(pad, pad, pad, pad)
                    if (repeatable) enablePressRepeat(onClick) else setOnClickListener { onClick() }
                }
            key(buttonView, weight)
        }

        iconKey("ic@eraser", R.string.handwriting_clear, CONTROL_WEIGHT_SIDE) { clearDraft() }
        textKey(context.getString(R.string.handwriting_space), CONTROL_WEIGHT_SPACE) { dispatchKeyAction("space") }
        iconKey("ic@backspace_outline", R.string.handwriting_backspace, CONTROL_WEIGHT_SIDE, repeatable = true) {
            dispatchBackspace()
        }
        iconKey("ic@keyboard_return", R.string.handwriting_return, CONTROL_WEIGHT_SIDE) { dispatchKeyAction("Return") }
        // 全屏键只在非全屏时出现：已经全屏了还挂着它，按下去没有任何反馈（幂等 return），
        // 用户会以为坏了。退出全屏统一走双击屏幕。
        if (!prefs.fullscreen.getValue()) {
            iconKey("ic@fullscreen", R.string.handwriting_fullscreen_enter, CONTROL_WEIGHT_SIDE) { enterFullscreen() }
        }
        iconKey("ic@keyboard", R.string.handwriting_to_keyboard, CONTROL_WEIGHT_SIDE) {
            windowManager.attachWindow(KeyboardWindow)
        }
        return row
    }

    /** 控制条底色：全屏书写时画布透明，控制条必须自带不透明底色（见 applyBoardPreferences）。 */
    private fun displayedControlBackground(): Int = ColorManager.getColor(if (prefs.fullscreen.getValue()) "candidate_background" else "keyboard_back_color")

    private fun clearDraft() {
        generation.incrementAndGet()
        pendingSample = null
        lastRecognition = null
        autoCommittedText = null
        canvasView.clearInk()
        showCandidates(emptyList())
    }

    // 退格/空格/回车直接复用键盘按键管线：组字中删组字、否则编辑目标应用文本，
    // 与物理键盘行为一致。send token 走 KeyCode.parse，不依赖主题里的 preset key 名。
    private fun dispatchBackspace() = dispatchKeyAction("BackSpace")

    private fun dispatchKeyAction(token: String) {
        commonKeyboardActionListener.listener.onAction(KeyActionManager.getAction(token))
    }

    /**
     * 识别一次当前笔画并把候选显示到主候选栏；[commitAfter] 为真时，识别回来立刻把
     * 第一候选上屏（「写完就上屏」）。
     *
     * 两阶段共用同一次识别结果：**预识别**（抬笔 200ms）先出候选，
     * **提交**（抬笔 350ms）只要笔画没动就直接复用上一次的候选、不再跑引擎。
     * 这条复用是「卡卡的」的主要修法——旧实现每次提交都要把 ML Kit、
     * zinnia 的多笔顺排列、HanziLookup 全部重算一遍，而这些结果刚刚已经算过一次了。
     */
    private fun recognizeCurrentStrokes(commitAfter: Boolean) {
        if (!engineReady && !hanziReady && !mlKitReady) return
        val canvasWidth = canvasView.width
        val canvasHeight = canvasView.height
        if (canvasWidth <= 0 || canvasHeight <= 0) return
        val revision = canvasView.strokeRevision
        val (points, strokeLengths) = canvasView.recognitionInput()
        if (points.isEmpty()) {
            showCandidates(emptyList())
            return
        }
        // 笔画没动且这一代已有识别结果：提交阶段直接复用，不再跑引擎。
        val cached = lastRecognition
        if (cached != null && cached.revision == revision && cached.generation == generation.get()) {
            Timber.d("hw recognize: reuse revision=$revision commitAfter=$commitAfter")
            if (commitAfter) {
                applyCommitAfterRecognition()
            } else {
                showCandidateProtos(cached.protos)
            }
            return
        }
        pendingSample = points to strokeLengths
        val canvasTop = IntArray(2).also { canvasView.getLocationOnScreen(it) }[1]
        Timber.d(
            "hw recognize: strokes=${strokeLengths.size} points=${points.size} lens=${strokeLengths.toList()} " +
                "canvas=${canvasWidth}x$canvasHeight top=$canvasTop commitAfter=$commitAfter gen=${generation.get()}",
        )
        // 2026-10-27 修正：**识别阶段不清笔画缓冲**。
        //
        // 两阶段时序下，预识别（200ms）如果像旧实现那样「提交即换新缓冲 + 清墨迹」，
        // 350ms 的提交阶段再读画布就是空的 → 广播空候选 → 候选栏闪一下消失、
        // 那一笔也永远上不了屏（实测日志：`showCandidates: 20` 之后 130ms 就 `showCandidates: 0`）。
        // 现在改为「缓冲与墨迹留到真正上屏时再清」（见 commitCandidateAt），
        // 靠 lastRecognition 的修订号防止重复识别同一次笔画。
        val gen = generation.get()
        val startedAt = SystemClock.uptimeMillis()
        recognitionExecutor.execute {
            // 主引擎 ML Kit：神经网络吃原始坐标，不需要归一化/分割/笔顺重排。
            val useMlKit = mlKitReady && mlKitModelReady
            val mlKit =
                if (useMlKit) {
                    MlKitRecognizer.classify(points, strokeLengths, MERGE_DEPTH)
                } else {
                    emptyList()
                }
            // 「下载了模型却还是不准」这类反馈，第一步要能看出**这次到底走了哪个引擎**。
            // 上一版这条日志不存在，只能靠猜；现在把三个开关和 ML Kit 实际返回都打出来。
            Timber.d(
                "hw engine: mlkitReady=$mlKitReady modelReady=$mlKitModelReady useMlKit=$useMlKit " +
                    "mlkitHits=${mlKit.size} zinniaReady=$engineReady hanziReady=$hanziReady " +
                    "downloadedFlag=${MlKitRecognizer.isModelDownloaded}",
            )
            // ML Kit 已经给出候选时，离线引擎只在「候选太少」时才补位：
            // 二者都要几十毫秒起步（zinnia 还要按笔顺排列乘上去），每次都全跑是「卡」的直接来源。
            val needOffline = mlKit.size < OFFLINE_FALLBACK_BELOW
            // 离线兜底 zinnia：变体一按抬笔划分（正常书写），变体二 ShortStraw 拐点分割
            // （连笔一笔连写多画）。每个变体各自归一化后按多笔顺分类，按最高分合并。
            val zinniaBest = HashMap<String, Float>()
            if (engineReady && needOffline) {
                val variants =
                    buildList {
                        add(points to strokeLengths)
                        HandwritingStrokes.splitConnected(points, strokeLengths)?.let { add(it) }
                    }
                for ((rawPoints, rawLengths) in variants) {
                    val (normalized, normalizedLengths) =
                        HandwritingStrokes.prepareForRecognition(rawPoints, rawLengths, NORMALIZED_CANVAS_SIZE)
                    for (order in HandwritingStrokes.strokeOrderings(normalizedLengths.size)) {
                        val (orderedPoints, orderedLengths) =
                            HandwritingStrokes.permuteStrokes(normalized, normalizedLengths, order)
                        for (candidate in ZinniaRecognizer.classify(
                            NORMALIZED_CANVAS_SIZE,
                            NORMALIZED_CANVAS_SIZE,
                            orderedPoints,
                            orderedLengths,
                            MERGE_DEPTH,
                        )) {
                            val existing = zinniaBest[candidate.text]
                            if (existing == null || existing < candidate.score) {
                                zinniaBest[candidate.text] = candidate.score
                            }
                        }
                    }
                }
            }
            val zinnia =
                zinniaBest.entries
                    .sortedByDescending { it.value }
                    .take(MAX_CANDIDATES)
                    .map { ZinniaRecognizer.Candidate(it.key, it.value) }
            // HanziLookup：DP 对齐天然容忍连笔与笔数不齐，只吃原始笔画（其拐点分析自带分割）。
            val hanzi =
                if (hanziReady && needOffline) {
                    val (normalized, normalizedLengths) =
                        HandwritingStrokes.prepareForRecognition(points, strokeLengths, NORMALIZED_CANVAS_SIZE)
                    HanziLookupRecognizer.classify(normalized, normalizedLengths, MERGE_DEPTH)
                } else {
                    emptyList()
                }
            // ML Kit 结果排前，离线双引擎按名次接后兜底。
            val candidates =
                mergeWithMlKit(mlKit, mergeEngineCandidates(hanzi, zinnia, MAX_CANDIDATES), MAX_CANDIDATES)
            // 第一候选的拼音注在 comment 位（与 rime 候选的 comment 同一渲染通道，用户要求的功能）
            val annotated =
                candidates.mapIndexed { index, text ->
                    if (index == 0) {
                        CandidateProto(text = text, comment = HanziPinyin.of(text).orEmpty(), label = "")
                    } else {
                        CandidateProto(text = text, comment = "", label = "")
                    }
                }
            val elapsed = SystemClock.uptimeMillis() - startedAt
            Timber.d(
                "hw classify (${elapsed}ms) -> mlkit=${mlKit.take(3)} zinnia=${zinnia.take(3)} " +
                    "hanzi=${hanzi.take(3)} merged=$candidates",
            )
            ContextCompat.getMainExecutor(context).execute {
                if (generation.get() != gen) return@execute
                lastRecognition = RecognitionResult(revision, gen, annotated)
                showCandidateProtos(annotated)
                // 「写完就上屏」：候选一回来就把第一候选送进编辑器，不再等下一笔或下一个计时器。
                if (commitAfter) applyCommitAfterRecognition()
            }
        }
    }

    /**
     * 识别结果已上栏之后，按当前档位决定要不要立刻上屏。
     *
     * 与 [scheduleAutoCommitIfNeeded] 的分工：这里处理「识别这一刻」的即时上屏
     * （[AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION]），那里处理「识别之后再等一段」
     * （`ON_TIMEOUT`）。两处都只在有候选时才动，清屏广播的空候选不会触发。
     *
     * 2026-10-27 二次修正：这里**不再直接上屏**，改为排一个「确认计时」。
     *
     * 真因（实测日志 `strokes=1`）：上一版在识别回来时直接上屏，而上屏会清空笔画缓冲，
     * 等于强行切字。写「王」四笔、笔间停 500ms，第一次静止就把第一笔上屏成「一」，
     * 后续每一笔又各自成字，最终输入框得到「一丨一一」——任何调大阈值的做法都只是
     * 把「抢跑」往后推，写慢一点照样中招。
     *
     * 现在改成：笔画一直累积（不清缓冲），识别只负责把候选摆到栏上；
     * 真正上屏由 [scheduleAutoCommitIfNeeded] 的**确认计时**触发——用户停手够久，
     * 才认为这个字写完了。这同时满足两个诉求：
     * - 「写完就上屏」：停手即进，不用等下一笔；
     * - 「没写完不能抢跑」：多笔字的笔间停顿短于确认窗口，笔画会继续累积。
     *
     * 各档的区别只在确认窗口长短（见 [commitSettleMs]），**不再有「这一档不排计时」**
     * 的分支——那正是上一轮「默认档永远不上屏、笔画无限累积」的成因。
     */
    private fun applyCommitAfterRecognition() {
        scheduleAutoCommitIfNeeded()
    }

    private fun showCandidates(candidates: List<String>) {
        showCandidateProtos(candidates.map { CandidateProto(text = it, comment = "", label = "") })
    }

    private fun showCandidateProtos(protos: List<CandidateProto>) {
        Timber.d("hw showCandidates: ${protos.size} active=${protos.take(3).map { it.text }}")
        activeCandidates = protos.map { it.text }
        // total 传确切数量：主候选栏「栏没排满就向 rime 追加批次」的补位逻辑按 total
        // 判尽头，确切数量让它在 startIndex 到达 total 时自然短路，rime 自己的候选
        // 不会混进手写这一行。
        broadcaster.onCandidateListUpdate(
            Candidates.Bulk(
                total = protos.size,
                highlighted = 0,
                candidates = protos.toTypedArray(),
            ),
        )
        scheduleAutoCommitIfNeeded()
    }

    /**
     * 排「第一候选自动上屏」的**确认计时**（用户原话「手写字要**保证**的一个候选词自动上屏」）。
     *
     * 2026-10-27 二次修正：四档的区别只在**确认窗口长短**，不再有「某档不排计时」：
     * - `ON_RECOGNITION`（默认）→ [HANDWRITING_FAST_COMMIT_SETTLE_MS]（500ms，最快）；
     * - `ON_TIMEOUT` → 偏好里的 `autoCommitDelay`（默认 700，可调 300~3000）；
     * - `ON_STROKE` / `OFF` → [HANDWRITING_COMMIT_SETTLE_MS]（800ms）。
     *
     * 为什么 `ON_STROKE` 也要排：它原本的语义是「写下一笔才上屏」，但「写下一笔」
     * 在新模型里意味着**开始新字**（[commitOnStrokeIfNeeded] 会腾空画布），
     * 而多笔字的后续笔画不该触发那个动作。所以它必须靠确认计时上屏，
     * 否则写完一个字停手就永远不进编辑器。
     * `OFF` 例外：它是「完全不自动」，本函数直接返回。
     *
     * 只有第一候选存在时才排：清屏/离开窗口广播的空候选不能触发上屏。
     */
    private fun scheduleAutoCommitIfNeeded() {
        mainHandler.removeCallbacks(autoCommitRunnable)
        val mode = prefs.autoCommit.getValue()
        if (mode == AppPrefs.Handwriting.AutoCommit.OFF) return
        if (activeCandidates.isEmpty()) return
        mainHandler.postDelayed(autoCommitRunnable, confirmDelayMs())
    }

    /**
     * 确认窗口：识别出候选后要安静多久才算「这个字写完了」。
     *
     * 与 [commitSettleMs]（抬笔到**开始**判断的间隔）是两个不同的量：
     * 前者从「候选出现」起算，后者从「抬笔」起算。这里取前者，
     * 因为候选出现才是用户能确认「识别对不对」的时刻。
     */
    private fun confirmDelayMs(): Long = when (prefs.autoCommit.getValue()) {
        AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION -> HANDWRITING_FAST_COMMIT_SETTLE_MS
        AppPrefs.Handwriting.AutoCommit.ON_TIMEOUT -> autoCommitDelayMs()
        AppPrefs.Handwriting.AutoCommit.ON_STROKE -> HANDWRITING_COMMIT_SETTLE_MS
        AppPrefs.Handwriting.AutoCommit.OFF -> 0L
    }

    /** 停顿上屏的延时；读偏好并夹在合法区间内（偏好文件可被外部改坏）。 */
    private fun autoCommitDelayMs(): Long = prefs.autoCommitDelay.getValue()
        .coerceIn(MIN_AUTO_COMMIT_DELAY_MS, MAX_AUTO_COMMIT_DELAY_MS)
        .toLong()

    /**
     * 落笔时的处理。**必须在笔画进入缓冲之前调用。**
     *
     * 2026-10-27 二次修正后的最终语义：
     *
     * 笔画一直累积在画布上，识别只把候选摆到栏上；**上屏由确认计时触发**
     * （见 [scheduleAutoCommitIfNeeded]），上屏时才清画布与缓冲。
     * 所以落笔这里只剩一件事必须做：撤销上一次的确认计时。
     *
     * 为什么必须撤：用户抬笔 300ms 后候选已出、确认计时正在走，此时他落笔写第二笔——
     * 若不撤销，计时到点就把「只有第一笔」的候选上屏了，第二笔随后又单独成字，
     * 这就是用户反馈的「没写完，就停顿一点就上屏了」。
     * `scheduleStrokeTimers` 在抬笔时也会重排，但落笔到抬笔之间有一段窗口，
     * 计时可能正好落在这段里，所以这里必须显式撤。
     */
    private fun commitOnStrokeIfNeeded() {
        if (prefs.autoCommit.getValue() == AppPrefs.Handwriting.AutoCommit.OFF) return
        mainHandler.removeCallbacks(autoCommitRunnable)
    }

    /**
     * 自动上屏第一候选；用户正在点选/没有候选时什么都不做。
     *
     * 与 [commitCandidateAt] 的区别：自动上屏**保留候选列**（见 [autoCommittedText]），
     * 让用户能看见「刚才识别成了什么」并在认错时改选。手动点选才是终局，会清栏。
     */
    private fun commitFirstCandidate() {
        if (activeCandidates.isEmpty()) return
        commitCandidateAt(0, keepCandidates = true)
    }

    /** 主候选栏点选手写候选（service 手写分支回叫）：上屏、清画布、清候选。 */
    fun commitCandidateAt(index: Int) {
        commitCandidateAt(index, keepCandidates = false)
    }

    /**
     * 上屏第 [index] 个候选。
     *
     * [keepCandidates] 为真表示这是**自动上屏**（「写完就上屏」）：候选列继续挂在栏上，
     * 并记下已上屏的那个字（[autoCommittedText]）。用户若发现识别错了，直接点栏上
     * 正确的候选，[commitCandidateAt] 会先把刚才自动送进去的字删掉再上屏新的——
     * 否则一次误识别就得手动退格，自动上屏在准确率不足时反而更烦。
     */
    private fun commitCandidateAt(
        index: Int,
        keepCandidates: Boolean,
    ) {
        val candidate = activeCandidates.getOrNull(index) ?: return
        // 待执行的确认计时必须撤销，否则会把同一个字再上一次。
        mainHandler.removeCallbacks(autoCommitRunnable)
        if (keepCandidates) {
            // ── 自动上屏（写完就上屏）：这是**新字**，前一个字已经确认，绝不能删。
            //
            // 2026-10-27 实测踩到的坑：这条路径原先也调 replacePreviousAutoCommitIfAny，
            // 于是写第二个字时把第一个字删掉了——输入框「王」写完再写「十」，
            // 结果只剩「十」。自动上屏的语义是「追加」，不是「改选」。
            service.commitText(candidate)
            saveSampleIfAny(candidate)
            // 上屏即「这个字写完了」：清画布与缓冲，用户能看到笔迹消失、字进了输入框。
            // 候选列留着，万一是误识别，用户点别的候选仍可改选（见下面的分支）。
            autoCommittedText = candidate
            lastRecognition = null
            canvasView.resetStrokeBuffer()
            canvasView.clearInk()
        } else {
            // ── 用户手动点选候选：这是**改选**（或首次采纳）。
            // 若刚才自动上屏过一个字，先把它删掉，避免「错字 + 对字」并排留着。
            replacePreviousAutoCommitIfAny()
            service.commitText(candidate)
            saveSampleIfAny(candidate)
            autoCommittedText = null
            clearDraft()
        }
    }

    /**
     * 上一字是自动上屏的、且用户现在要改选：把那个字从编辑器里删掉。
     *
     * 判据取「光标前就是它」，与 `KeyWordsTranslationWindow.replaceInEditor` 同一手法：
     * 用户在这期间可能已经移动了光标，那时不该替他删任何东西。
     */
    private fun replacePreviousAutoCommitIfAny() {
        val previous = autoCommittedText ?: return
        autoCommittedText = null
        val ic = service.currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(previous.length, 0)?.toString().orEmpty()
        if (before.endsWith(previous)) ic.deleteSurroundingText(previous.length, 0)
    }

    /** 上屏即采纳：把这次笔画连同选中的字存为样本（仅 debug，供真实连笔回归）。 */
    private fun saveSampleIfAny(char: String) {
        val (points, lengths) = pendingSample ?: return
        pendingSample = null
        if (!BuildConfig.DEBUG) return
        runCatching {
            HanziSampleStore.append(context, HanziSample(char, points.toList(), lengths.toList()))
        }.onFailure { Timber.w(it, "handwriting sample save failed") }
    }

    /** 按住连发（退格）：先立即执行，长按 [REPEAT_DELAY_MS] 后每 [REPEAT_INTERVAL_MS] 重复。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun View.enablePressRepeat(action: () -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val repeat =
            object : Runnable {
                override fun run() {
                    action()
                    handler.postDelayed(this, REPEAT_INTERVAL_MS)
                }
            }
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    action()
                    handler.postDelayed(repeat, REPEAT_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    handler.removeCallbacks(repeat)
                    true
                }
                else -> false
            }
        }
    }
}
