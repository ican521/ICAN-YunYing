package com.ican.tvplay.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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

/** 启动页淡出时长：黑底 + 图标渐隐，露出下面已经画好的首页 */
private const val SPLASH_FADE_OUT_MS = 450

/** 启动图标边长（dp）：平板/手机通用，太小显廉价，太大像开屏广告 */
private val SPLASH_ICON_SIZE = 112.dp

/**
 * 应用内启动页：纯黑底 + 居中应用图标，叠在 [AppRoot] 之上。
 *
 * 系统在 Android 12+ 会先画自己的 splash（同色底 + 同一枚图标），两者观感连续；
 * 这里等首页首帧真正落屏两帧后再淡出，避免「首页还没画出来就把遮罩撤掉」导致中间闪黑。
 */
@Composable
fun SplashOverlay() {
    var visible by remember { mutableStateOf(true) }
    val alpha = remember { Animatable(1f) }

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
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.mipmap.ic_launcher_round),
            contentDescription = null,
            modifier = Modifier.size(SPLASH_ICON_SIZE),
        )
    }
}
