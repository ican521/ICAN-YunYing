package com.ican.tvplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * 承载体：整屏铺品牌底色，首页（[content]）画在下面，[SplashOverlay] 叠在最上层淡出。
 *
 * 底色跟随系统深/浅色，与主题 window_background 同源——系统开屏窗口正在消失的那一帧，
 * 这里已经画着同色底，衔接处不会闪出别的颜色。
 */
@Composable
fun SplashHost(content: @Composable () -> Unit) {
    val background = if (isSystemInDarkTheme()) Color.Black else Color.White
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background),
    ) {
        content()
        SplashOverlay()
    }
}
