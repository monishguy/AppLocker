package com.monish.applocker.core.util

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** 把应用图标 Drawable 烘焙成固定尺寸的 ImageBitmap（用于 Compose 列表）。 */
fun Drawable.toAppIconBitmap(sizePx: Int): ImageBitmap? = runCatching {
    val bitmap: Bitmap = when (this) {
        is BitmapDrawable -> if (bitmap != null && bitmap.width >= sizePx) {
            Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)
        } else {
            toBitmap(sizePx, sizePx)
        }

        else -> toBitmap(sizePx, sizePx)
    }
    bitmap.asImageBitmap()
}.getOrNull()
