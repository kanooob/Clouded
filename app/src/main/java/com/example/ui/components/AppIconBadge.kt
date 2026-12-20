package com.example.ui.components

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private object AppIconCache {
    private val cache = LruCache<String, ImageBitmap>(64)

    fun get(packageName: String): ImageBitmap? = cache.get(packageName)

    fun put(packageName: String, bitmap: ImageBitmap) {
        cache.put(packageName, bitmap)
    }
}

private val fallbackPalette = listOf(
    Color(0xFF0F766E),
    Color(0xFF1D4ED8),
    Color(0xFF0369A1),
    Color(0xFF4338CA),
    Color(0xFFB45309),
    Color(0xFF475569),
    Color(0xFF0E7490),
    Color(0xFF15803D),
)

@Composable
fun AppIconBadge(
    packageName: String,
    appName: String,
    size: Dp = 44.dp,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cached = AppIconCache.get(packageName)
    val iconBitmap = produceState(initialValue = cached, key1 = packageName) {
        if (value == null && packageName.isNotBlank()) {
            value = withContext(Dispatchers.IO) {
                loadPackageIconBitmap(context.packageManager, packageName)?.also {
                    AppIconCache.put(packageName, it)
                }
            }
        }
    }.value

    val shape = RoundedCornerShape(cornerRadius)
    if (iconBitmap != null) {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .border(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    shape = shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = iconBitmap,
                contentDescription = "Icône de $appName",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        val colorIndex = abs(packageName.hashCode()) % fallbackPalette.size
        val badgeColor = fallbackPalette[colorIndex]
        val initial = appName.trim().firstOrNull()?.uppercaseChar()?.toString()
            ?: packageName.trim().firstOrNull()?.uppercaseChar()?.toString()
            ?: "?"
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(badgeColor.copy(alpha = 0.14f))
                .border(1.dp, badgeColor.copy(alpha = 0.32f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                color = badgeColor,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.4f).sp,
            )
        }
    }
}

private fun loadPackageIconBitmap(pm: PackageManager, packageName: String): ImageBitmap? {
    return try {
        val drawable = pm.getApplicationIcon(packageName)
        drawableToBitmap(drawable).asImageBitmap()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: Exception) {
        null
    }
}

private fun drawableToBitmap(drawable: Drawable): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap
    }
    val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 128
    val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 128
    val bitmap = Bitmap.createBitmap(width.coerceAtMost(256), height.coerceAtMost(256), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}
