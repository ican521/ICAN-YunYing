package com.ican.tvplay.player

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager

/**
 * 播放页里网盘类 jar「投机弹窗」的抑制器。
 *
 * ## 现象与实测
 * 网盘类 jar（🍊橘猫 / 🗂我的云盘 等）在 playerContent 里会先弹一个
 * 「选择任意网盘扫码登录（夸父 / 优汐 / 嘟嘟）」的 AlertDialog，判断出这条片子
 * 不需要登录后再自己关掉。真机日志（logcat_state2.log 23:40:33）：
 *
 *   33.432 playerContent 开始 -> 33.518 showSurfaceRobustly -> 33.680 hideSurface
 *
 * 窗口活 157~162ms，远超 addWindow 到拿到 surface 的往返（~50ms），所以必然上屏。
 * 峰米（fongmi）同设备上看不到，是因为它已登录夸克/UC（spUtils.xml 的 quark_ck /
 * uc_ck / ucSt 都有值），jar 走的是不弹窗的分支；把本机 myDrive_useState 改成 true
 * 复测，弹窗照旧，说明这两个布尔不是开关。
 *
 * ## 为什么这样拦
 * - 试过 getSystemService(WINDOW_SERVICE) 返回 Proxy：Window.setWindowManager 会强转
 *   (WindowManagerImpl) wm，而 WindowManagerImpl 是 final 类，jar 建 Dialog 直接
 *   ClassCastException，把真实扫码登录也一起打死。不可用。
 * - 只压 view 的 alpha 也不够：内容确实不画了，但对话框背后的遮罩层
 *   （WindowManager.LayoutParams.dimAmount，默认 0.6）由 WindowManager 单独绘制。
 *   实测压了 DecorView 的 alpha 之后窗口照样上屏、用户照样看到「闪一下」，
 *   那一下其实是整屏变暗。
 *
 * 所以这里压的是窗口自身：把该弹窗窗口的 alpha 置 0、dimAmount 置 0。
 * 改窗口属性需要一个 WindowManager，而 WindowManagerImpl.updateViewLayout 内部是走
 * 进程级的 WindowManagerGlobal，按 view 反查 ViewRootImpl，不校验窗口归属，
 * 因此用播放页自己的 windowManager 就能改这个弹窗窗口，不需要任何代理。
 *
 * 抓 window 的方式：给播放页 LayoutInflater 装 Factory2，只在「解析进行中」（arm 期间）
 * 且是最外层容器（parent == null）那一次 inflate 时介入，构造这一个容器并挂 attach
 * 监听；其余 tag 一律返回 null 交回系统默认流程，不改任何外观、主题、字体。
 *
 * 效果：投机弹窗整窗不可见（400ms 后它早已 dismiss）；真扫码登录弹窗 400ms 后恢复，
 * 功能不受影响。
 */
object JarDialogQuieter {

    /** 弹窗先按住多久：足够覆盖 jar 那次「弹出到关掉」的投机窗口（实测 ~160ms） */
    private const val HOLD_MS = 400L

    /** disarm 后的尾巴：jar 可能在解析返回前后一两帧才真正 show，留一点余量 */
    private const val TAIL_MS = 600L

    /** 单次 arm 的最长生效时间，防止异常路径漏掉 disarm 时永久生效 */
    private const val MAX_ARM_MS = 15_000L

    @Volatile
    private var armedUntil = 0L

    /** 解析即将开始：接下来这一小段时间内出现的弹窗先按住。 */
    fun arm() {
        armedUntil = SystemClock.uptimeMillis() + MAX_ARM_MS
    }

    /** 解析结束：再保留 TAIL_MS 让延迟 show 的窗口也被覆盖。 */
    fun disarm() {
        armedUntil = SystemClock.uptimeMillis() + TAIL_MS
    }

    private fun isArmed(): Boolean = SystemClock.uptimeMillis() < armedUntil

    /**
     * 给播放页装拦截工厂。可重复调用，重复时直接返回。
     * 必须在 onCreate 里、jar 有机会 inflate 之前调用。
     */
    fun install(activity: Activity) {
        val inflater = activity.layoutInflater
        if (inflater.factory2 is DialogHoldFactory) return
        inflater.factory2 = DialogHoldFactory(activity, inflater.factory2)
    }

    private class DialogHoldFactory(
        private val activity: Activity,
        private val base: LayoutInflater.Factory2?,
    ) : LayoutInflater.Factory2 {

        override fun onCreateView(
            parent: View?,
            name: String,
            context: Context,
            attrs: AttributeSet,
        ): View? {
            // 只抓弹窗布局的最外层容器；子 view、播放页自身内容一律不介入
            if (parent != null || !isArmed()) return null
            val created = base?.onCreateView(parent, name, context, attrs)
                ?: createPlatformView(name, context, attrs)
                ?: run {
                    log("miss tag=$name（构造失败，交回系统）")
                    return null
                }
            log("catch tag=$name -> ${created.javaClass.name}")
            created.addOnAttachStateChangeListener(Holder(activity))
            return created
        }

        override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? = null
    }

    /** 按系统默认前缀反射构造：只用于最外层容器（FrameLayout / LinearLayout / RecycleListView 这类） */
    private fun createPlatformView(name: String, context: Context, attrs: AttributeSet): View? {
        if (name.contains('.')) return instantiate(name, context, attrs)
        for (prefix in PLATFORM_PREFIXES) {
            val view = instantiate(prefix + name, context, attrs)
            if (view != null) return view
        }
        return null
    }

    private fun instantiate(className: String, context: Context, attrs: AttributeSet): View? =
        runCatching {
            Class.forName(className)
                .getConstructor(Context::class.java, AttributeSet::class.java)
                .newInstance(context, attrs) as View
        }.getOrNull()

    private val PLATFORM_PREFIXES = listOf("android.widget.", "android.view.", "android.webkit.")

    private class Holder(private val activity: Activity) : View.OnAttachStateChangeListener {

        override fun onViewAttachedToWindow(v: View) {
            val root = v.rootView ?: return
            log("attach root=${root.javaClass.name}")
            // 播放页自己的 decorView 不动，只处理「另一个窗口」——也就是弹窗
            val activityDecor = runCatching { activity.window?.decorView }.getOrNull()
            if (root === activityDecor) {
                log("skip：是播放页自身窗口")
                return
            }
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: run {
                log("skip：root.layoutParams 不是 WindowManager.LayoutParams")
                return
            }

            val originAlpha = lp.alpha
            val originDim = lp.dimAmount
            lp.alpha = 0f
            lp.dimAmount = 0f
            val applied = applyWindowLayout(root, lp)
            // 兜底：窗口属性改不动时至少把 view 压透明（遮罩仍在，但内容不会画）
            if (!applied) root.alpha = 0f
            log("hold window alpha=0 dim=0 applied=$applied (原 alpha=$originAlpha dim=$originDim)")

            root.postDelayed({
                if (!root.isAttachedToWindow) return@postDelayed
                lp.alpha = originAlpha
                lp.dimAmount = originDim
                val restored = applyWindowLayout(root, lp)
                if (restored) {
                    root.alpha = 1f
                }
                log("release applied=$restored (alpha=$originAlpha dim=$originDim)")
            }, HOLD_MS)
        }

        override fun onViewDetachedFromWindow(v: View) = Unit

        /**
         * 用播放页自己的 WindowManager 改这个弹窗窗口的属性：
         * WindowManagerImpl.updateViewLayout 走进程级 WindowManagerGlobal，按 view 反查
         * ViewRootImpl，不校验窗口归属，所以对「别人的窗口」也生效。
         */
        private fun applyWindowLayout(root: View, lp: WindowManager.LayoutParams): Boolean =
            runCatching { activity.windowManager.updateViewLayout(root, lp) }.isSuccess
    }
}

/** 仅 debug 包输出，用来确认拦截点是否命中（正式包静默） */
private fun log(msg: String) {
    if (com.ican.tvplay.BuildConfig.DEBUG) android.util.Log.d("ICAN_QUIET", msg)
}
