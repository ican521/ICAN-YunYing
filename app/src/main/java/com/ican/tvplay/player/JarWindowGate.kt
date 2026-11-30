package com.ican.tvplay.player

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.WeakHashMap

/**
 * 站源 jar（网盘类，如橘猫/剧迷 `csp_JumiTvGuard`）在 `detailContent` / `playerContent`
 * 期间会投机性弹一个「选择任意网盘扫码登录（夸父/优汐/嘟嘟）」Dialog，拿到直链后自己立刻 dismiss。
 *
 * 同一份 jar、同一套参数，峰米看不到这个弹窗、我们能看到，实测差异是**窗口存活时长**：
 * - 峰米（View 播放页 VideoActivity）：窗口 14ms 内被 jar 关掉，连 surface 都没建 → 用户看不到；
 * - 我们（Compose 播放页 PlayerActivity）：解析瞬间主线程正在合成首帧，jar 的 dismiss 排队被推后，
 *   窗口撑到 ~40ms、跨过一个 vsync 真的画上屏 → 就是那个「闪一下」。
 *
 * 这里不丢弃窗口，只把 `addView` 延后 [ADD_DELAY_MS]：一帧内就被 jar 自己关掉的窗口永远不会上屏；
 * 真需要用户操作的弹窗（网盘扫码登录）只是晚 300ms 出现，功能不受影响。
 *
 * 只在 [arm] ~ [disarm] 之间生效（由 SpiderManager 在 jar 调用前后夹住），其余时间直通，
 * 播放页自己的对话框/弹窗不受影响。
 */
object JarWindowGate {

    private const val TAG = "ICAN_WINGATE"

    /** addView 延后多久真正执行：长于一帧（~8ms），短到用户无感 */
    private const val ADD_DELAY_MS = 300L

    /** disarm 之后的尾巴：jar 可能在解析返回后才关窗 */
    private const val DISARM_TAIL_MS = 500L

    /** arm 的硬上限，避免异常路径忘记 disarm 后长时间拦截 */
    private const val MAX_ARM_MS = 15_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 一个真实 WindowManager 只包一个代理，保证同一 Activity 内身份稳定 */
    private val proxies = WeakHashMap<WindowManager, WindowManager>()

    @Volatile
    private var armedUntil = 0L

    @Volatile
    private var disarmToken = 0

    /** jar 调用前开启拦截 */
    fun arm() {
        disarmToken++
        armedUntil = System.currentTimeMillis() + MAX_ARM_MS
    }

    /** jar 调用结束后关闭拦截（留 [DISARM_TAIL_MS] 尾巴，覆盖 jar 延迟关窗） */
    fun disarm() {
        val token = ++disarmToken
        mainHandler.postDelayed({
            if (token == disarmToken) armedUntil = 0L
        }, DISARM_TAIL_MS)
    }

    private fun isArmed(): Boolean {
        val until = armedUntil
        return until != 0L && System.currentTimeMillis() < until
    }

    /** 包装真实 WindowManager（同一对象复用同一个代理） */
    fun wrap(real: WindowManager): WindowManager {
        synchronized(proxies) {
            proxies[real]?.let { return it }
            val proxy = Proxy.newProxyInstance(
                JarWindowGate::class.java.classLoader,
                arrayOf(WindowManager::class.java),
                GateHandler(real),
            ) as WindowManager
            proxies[real] = proxy
            return proxy
        }
    }

    private class GateHandler(private val real: WindowManager) : InvocationHandler {

        private class Pending(
            var params: ViewGroup.LayoutParams,
            val handler: Handler,
        ) {
            var task: Runnable? = null
        }

        private val pending = HashMap<View, Pending>()

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val a = args ?: emptyArray()
            when {
                method.name == "addView" && a.size >= 2 && a[0] is View && a[1] is ViewGroup.LayoutParams ->
                    return addView(a[0] as View, a[1] as ViewGroup.LayoutParams)

                method.name == "removeView" && a.isNotEmpty() && a[0] is View ->
                    return remove(a[0] as View, false)

                method.name == "removeViewImmediate" && a.isNotEmpty() && a[0] is View ->
                    return remove(a[0] as View, true)

                method.name == "updateViewLayout" && a.size >= 2 && a[0] is View && a[1] is ViewGroup.LayoutParams ->
                    return update(a[0] as View, a[1] as ViewGroup.LayoutParams)
            }
            return invokeReal(method, a)
        }

        private fun addView(view: View, params: ViewGroup.LayoutParams) {
            if (!isArmed()) {
                real.addView(view, params)
                return
            }
            // 用调用方所在 Looper：addView 必须在 View 所属线程执行
            val looper = Looper.myLooper() ?: Looper.getMainLooper()
            val handler = if (looper == Looper.getMainLooper()) mainHandler else Handler(looper)
            val entry = Pending(params, handler)
            val existed = synchronized(pending) { pending.putIfAbsent(view, entry) != null }
            if (existed) return
            val task = Runnable {
                val stillPending = synchronized(pending) { pending.remove(view) != null }
                if (!stillPending) return@Runnable
                Log.d(TAG, "flush addView: ${view.javaClass.name}")
                real.addView(view, entry.params)
            }
            entry.task = task
            handler.postDelayed(task, ADD_DELAY_MS)
            Log.d(
                TAG,
                "hold addView ${ADD_DELAY_MS}ms: ${view.javaClass.name} ${params.width}x${params.height}",
            )
        }

        private fun remove(view: View, immediate: Boolean) {
            val entry = synchronized(pending) { pending.remove(view) }
            if (entry != null) {
                entry.task?.let { entry.handler.removeCallbacks(it) }
                Log.d(TAG, "cancel addView (jar 关窗早于一帧): ${view.javaClass.name}")
                return
            }
            if (immediate) real.removeViewImmediate(view) else real.removeView(view)
        }

        private fun update(view: View, params: ViewGroup.LayoutParams) {
            val entry = synchronized(pending) { pending[view] }
            if (entry != null) {
                entry.params = params
                return
            }
            real.updateViewLayout(view, params)
        }

        private fun invokeReal(method: Method, args: Array<out Any?>): Any? = try {
            method.invoke(real, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
}
