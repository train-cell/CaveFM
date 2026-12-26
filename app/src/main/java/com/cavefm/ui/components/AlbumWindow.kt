package com.cavefm.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import androidx.core.graphics.toColorInt
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.cavefm.ui.theme.CaveFmMono
import com.cavefm.ui.theme.GlacialCyan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun AlbumWindow(
    url: String?,
    modifier: Modifier = Modifier,
    onTint: (Color) -> Unit = {},
    offlineStrict: Boolean = false,
) {
    val ctx = LocalContext.current
    var bitmap by remember(url, offlineStrict) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(bitmap) {
        val original = bitmap ?: return@LaunchedEffect
        val tint =
            withContext(Dispatchers.Default) {
                runCatching {
                    val b = Bitmap.createScaledBitmap(original, 16, 16, true)
                    var red = 0
                    var green = 0
                    var blue = 0
                    repeat(256) { i ->
                        val px = b[i % 16, i / 16]
                        red += android.graphics.Color.red(px)
                        green += android.graphics.Color.green(px)
                        blue += android.graphics.Color.blue(px)
                    }
                    Color(8 + red / 1500, 13 + green / 1500, 20 + blue / 1500)
                }.getOrNull()
            }
        tint?.let(onTint)
    }
    Box(modifier.clip(RoundedCornerShape(9.dp))) {
        if (bitmap == null) CaveArt()
        // NEW-16: Strict offline mode never fetches remote album art over the network.
        if (!offlineStrict && !url.isNullOrBlank()) {
            AsyncImage(
                model =
                    remember(url) {
                        ImageRequest
                            .Builder(ctx)
                            .data(url)
                            .allowHardware(false)
                            .build()
                    },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { bitmap = (it.result.image as? BitmapImage)?.bitmap },
            )
        }
    }
}

@Composable fun CaveArt() {
    val layers =
        remember {
            listOf(
                "#407e92" to "M0 54L120 79 168 106 208 89 238 95 360 36V184H0Z",
                "#194963" to "M0 80L116 98 180 131 237 111 360 89V184H0Z",
                "#091723" to "M0 0H120L78 25 58 54 100 101 210 146 290 120 318 78 306 38 267 0H360V184H0Z",
            ).map { (color, path) -> Color(color.toColorInt()) to PathParser().parsePathString(path).toPath() }
        }
    val contours =
        remember {
            List(15) { i ->
                PathParser()
                    .parsePathString(
                        "M${102 - i * 8} 0 Q ${9 - i * 6} 49 ${93 - i * 6} ${108 + i * 3} T ${307 + i * 7} ${124 + i * 4} Q ${365 + i * 7} 61 ${275 + i * 7} 0",
                    ).toPath()
            }
        }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF113148), Color(0xFF5CA9BC))))) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 360, size.height / 184, Offset.Zero) {
                drawCircle(Color(0xFFDCFFAF), 44f, Offset(221f, 79f))
                layers.forEach { (c, p) -> drawPath(p, c) }
                contours.forEach { drawPath(it, GlacialCyan.copy(alpha = .39f), style = Stroke(1f)) }
            }
        }
        Text(
            "CAVE SESSIONS   /   01",
            modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
            letterSpacing = 2.sp,
            fontSize = 10.sp,
            fontFamily = CaveFmMono,
            color = Color(0xFFE0F8FF),
        )
    }
}
