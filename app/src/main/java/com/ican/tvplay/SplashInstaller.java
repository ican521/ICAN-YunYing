package com.ican.tvplay;

import android.app.Activity;
import android.view.animation.DecelerateInterpolator;

import androidx.core.splashscreen.SplashScreen;

/**
 * 启动页安装器（用 Java 写）：
 * core-splashscreen 是 Kotlin 编译的老库，在当前 Kotlin 2.4 + AGP 9 组合下，
 * Kotlin 侧解析不到 SplashScreen 的 installSplashScreen / 监听器成员（编译报 Unresolved reference），
 * 但字节码里方法都在。交给 javac 直接调用即可绕开该解析问题。
 */
public final class SplashInstaller {

    private SplashInstaller() {
    }

    /** 启动页最短停留（ms）：太短会像闪一下，配合淡出观感才像正式启动页（KernelSU 同款 500ms） */
    private static final long MIN_SHOW_MS = 500L;

    /** 撤下时的淡出时长（ms） */
    private static final long FADE_OUT_MS = 500L;

    /** 必须在 Activity.onCreate 的 super 之前调用 */
    public static void install(Activity activity) {
        SplashScreen splashScreen = SplashScreen.installSplashScreen(activity);
        final long startedAt = android.os.SystemClock.uptimeMillis();
        // 至少显示 MIN_SHOW_MS 再撤，避免首帧画得很快时启动页一闪而过
        splashScreen.setKeepOnScreenCondition(
                () -> android.os.SystemClock.uptimeMillis() - startedAt < MIN_SHOW_MS);
        // 撤下时淡出：启动页（品牌底 + 圆形 logo）渐隐，露出下面已经画好的首页
        splashScreen.setOnExitAnimationListener(provider -> {
            provider.getView().animate()
                    .alpha(0f)
                    .setDuration(FADE_OUT_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(provider::remove)
                    .start();
        });
    }
}
