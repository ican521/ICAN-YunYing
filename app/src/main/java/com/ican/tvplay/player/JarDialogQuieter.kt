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
 * ## 要解决的现象
 * 部分网盘类 jar（🍊橘猫 / 🗂我的云盘 等）在 `playerContent` 里会先弹一个
 * 「选择任意网盘扫码登录（夸父 / 优汐 / 嘟嘟）」的选择框，判断出不需要登录后再自己关掉。
 * 真机实测（`logcat_seq.log` 23:30:53）：窗口 53.834 拿到 surface、53.991 才关闭，活 ~157ms，
 * 无论解析在什么时候发起都必然被画到屏上 —— 表现为进播放页时「闪一下」。
 * 峰米同样会创建这个窗口，只是它运气好（14ms 内关掉、没拿到 surface），不是可复制的时序。
 *
 * ## 为什么不用 WindowManager 代理
 * 试过 `getSystemService(WINDOW_SERVICE)` 返回一个 `Proxy`：jar 用
 * `new AlertDialog.Builder(activity)` 建窗时，`Window.setWindowManager` 会强转
 * `((WindowManagerImpl) wm).createLocalWindowManager(this)`，而 `WindowManagerImpl` 是 final 类，
 * 直接 `ClassCastException` —— 弹窗连创建都失败，把真实的扫码登录也一起打死了。不可用。
 *
 * ## 这里的做法（不碰 WindowManager）
 * 给播放页的 `LayoutInflater` 装一个 [LayoutInflater.Factory2]：
 * - 只在「解析进行中」（[arm] 期间）且是**最外层容器**（`parent == null`）那一次 inflate 时介入，
 *   自己构造这一个容器并挂 attach 监听；
 * - 其余 tag 一律返回 `null`，完全交回系统默认流程，不改任何外观、主题、字体；
 * - attach 时如果根视图不是播放页自己的 decorView（即确实是另一个窗口，也就是弹窗），
 *   把该窗口 decorView 的 `alpha` 置 0，[HOLD_MS] 后淡入恢复。
 *
 * 效果：投机弹窗全程不可见（等它该关的时候早就关掉了）；真·扫码登录弹窗 400ms 后淡入出现，
 * 功能完全不受影响。
 */
object JarDialogQuieter {

    /** 弹窗先按住多久：足够覆盖 jar 那次「弹出→关掉」的投机窗口（实测 ~157ms） */
    private const val HOLD_MS = 400L

    /** 恢复时的淡入时长，避免真实弹窗生硬地跳出来 */
    private const val FADE_MS = 160L

    /** disarm 后的尾巴：jar 可能在解析返回前后一两帧才真正 show，留一点余量 */
    private const val TAIL_MS = 600L

    /** 单次 arg 的最长生效时间，防止异常路径漏掉 disarm 时永久生效 */
    private const val MAX_ARM_MS = 15_000L

    @Volatile
    private var armedUntil = 0L

    /** 解析即将开始：接下来这一小段时间内出现的弹窗先按住。 */
    fun arm() {
        armedUntil = SystemClock.uptimeMillis() + MAX_ARM_MS
    }

    /** 解析结束：再保留 [TAIL_MS] 让延迟 show 的窗口也被覆盖。 */
    fun disarm() {
        armedUntil = SystemClock.uptimeMillis() + TAIL_MS
    }

    private fun isArmed(): Boolean = SystemClock.uptimeMillis() < armedUntil

    /**
     * 给播放页装拦截工厂。可重复调用，重复时直接返回。
     * 必须在 `onCreate` 里、jar 有机会 inflate 之前调用。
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

    /** 按系统默认前缀反射构造：只用于最外层容器（LinearLayout / FrameLayout / ScrollView 这类无外观语义的容器） */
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
            // 播放页自己的 decorView 不动，只处理「另一个窗口」——也就是弹窗
            val activityDecor = runCatching { activity.window?.decorView }.getOrNull()
            if (root === activityDecor) {
                log("attach 是播放页自身窗口，跳过")
                return
            }
            if (root.layoutParams !is WindowManager.LayoutParams) {
                log("attach root=${root.javaClass.name} 非 WindowManager.LayoutParams，跳过")
                return
            }
            if (root.alpha == 0f) return

            log("hold root=${root.javaClass.name}")
            root.alpha = 0f
            root.postDelayed({
                if (!root.isAttachedToWindow || root.alpha != 0f) return@postDelayed
                log("release")
                root.animate().alpha(1f).setDuration(FADE_MS).start()
            }, HOLD_MS)
        }

        override fun onViewDetachedFromWindow(v: View) = Unit
    }
}

/** 仅 debug 包输出，定位 Factory2 是否抓到弹窗根容器（正式包静默） */
private fun log(msg: String) {
    if (com.ican.tvplay.BuildConfig.DEBUG) android.util.Log.d("ICAN_QUIET", msg)
}
