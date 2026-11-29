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

    /** 必须在 Activity.onCreate 的 super 之前调用 */
    public static void install(Activity activity) {
        SplashScreen splashScreen = SplashScreen.installSplashScreen(activity);
        // 首帧画出后自己淡出：启动页（品牌底 + logo）渐隐，露出下面已经画好的首页
        splashScreen.setOnExitAnimationListener(provider -> {
            provider.getView().animate()
                    .alpha(0f)
                    .setDuration(320L)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(provider::remove)
                    .start();
        });
    }
}
