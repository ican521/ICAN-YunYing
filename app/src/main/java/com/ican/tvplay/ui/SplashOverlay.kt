package com.ican.tvplay.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.ican.tvplay.R

/** 启动页淡出时长：底色 + 圆形 logo 整体渐隐，露出下面已经画好的首页 */
private const val SPLASH_FADE_OUT_MS = 450

/** 启动 logo 边长（dp） */
private val SPLASH_ICON_SIZE = 128.dp

/**
 * 自绘启动页：品牌底色 + 居中圆形 logo，叠在 [AppRoot] 之上。
 *
 * 为什么不用系统开屏的图标：HyperOS 会无视 windowSplashScreenAnimatedIcon，
 * 直接把应用图标（整幅照片）铺成方块，所以系统那层只留底色（图标已设为透明），
 * 圆形 logo 由这里绘制——一定是正圆，淡出时长也由我们自己控。
 *
 * 底色跟随系统深/浅色，与窗口底色（window_background）同源，切换时看不到接缝。
 */
@Composable
fun SplashOverlay() {
    var visible by remember { mutableStateOf(true) }
    val alpha = remember { Animatable(1f) }
    val background = if (isSystemInDarkTheme()) Color.Black else Color.White

    LaunchedEffect(Unit) {
        // 两帧：第一帧是启动页自己，第二帧保证首页已经在遮罩下面画好
        withFrameNanos { }
        withFrameNanos { }
        alpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = SPLASH_FADE_OUT_MS, easing = FastOutSlowInEasing),
        )
        visible = false
    }

    if (!visible) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.splash_logo),
            contentDescription = null,
            modifier = Modifier.size(SPLASH_ICON_SIZE),
        )
    }
}
