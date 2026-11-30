package com.legion.orion.rebuild.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

/** Attach [glassBackdrop] to the underlying content, then draw glass in a sibling above it. */
@Stable
class GlassBackdrop internal constructor(
    internal val source: GraphicsLayer,
    internal val blurred: GraphicsLayer,
) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val source = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return remember(source, blurred) { GlassBackdrop(source, blurred) }
}

/**
 * Both layers share one display list of the scene. The source draws normally; only the
 * copy sampled by [GlassSurface] has a blur effect. Keep the sampling surface outside
 * this subtree so its foreground can never feed back into the recorded layer.
 */
fun Modifier.glassBackdrop(backdrop: GlassBackdrop): Modifier {
    if (Build.VERSION.SDK_INT < 31) return this
    return onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithCache {
            val radius = 24.dp.toPx()
            backdrop.blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
            onDrawWithContent {
                backdrop.source.record { this@onDrawWithContent.drawContent() }
                backdrop.blurred.record { drawLayer(backdrop.source) }
                drawLayer(backdrop.source)
            }
        }
}

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val background = if (Build.VERSION.SDK_INT >= 31 && backdrop != null) {
        Modifier.onGloballyPositioned { origin = it.positionInRoot() }
            .drawBehind {
                val offset = backdrop.origin - origin
                translate(offset.x, offset.y) { drawLayer(backdrop.blurred) }
                drawRect(OrionColors.glass)
            }
    } else {
        Modifier.background(OrionColors.glassSolid)
    }
    Box(modifier.clip(shape).then(background), content = content)
}
