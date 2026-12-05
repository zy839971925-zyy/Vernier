package com.vernierweather.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * 进程级确定性磨砂玻璃微粒纹理（128x128，64KB 常量内存，零每帧分配）。
 * 采用整数 SplitMix32 哈希，确保每次启动纹理一致且呈柔和的二氧化硅毛玻璃漫射感。
 */
internal object FrostedGrainTexture {
    val shader: BitmapShader by lazy(LazyThreadSafetyMode.NONE) {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        var state = 0x51A7F3C9
        for (i in pixels.indices) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            val v = state and 0xFF
            pixels[i] = when {
                v > 206 -> ((v - 180).coerceIn(0, 75) shl 24) or 0x00FFFFFF
                v < 46 -> (((46 - v) * 2).coerceIn(0, 75) shl 24)
                else -> 0x00000000
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
}

internal fun Color.withAlphaArgb(alpha: Float): Int {
    return this.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()
}
