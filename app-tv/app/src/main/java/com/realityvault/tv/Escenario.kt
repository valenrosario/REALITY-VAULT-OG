package com.realityvault.tv

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   El fondo de los canales en vivo: la foto del canal elegido a pantalla entera, teñida con su propio color.
   ====================================================================== */

val PadX = 48.dp
private val OutX = CubicBezierEasing(.16f, 1f, .3f, 1f)
private fun cl(x: Float) = x.coerceIn(0f, 1f)

/* ---------------- fondo ---------------- */

/** Lo que se ve de fondo. Vive por encima de las pantallas: de una a otra, la foto sigue ahí. */
class StageCtl {
    var art by mutableStateOf("")
    /** Cuánto se oscurece (0 a 1), para leer listas encima. */
    var dim by mutableFloatStateOf(0f)
    // las fotos viven acá: al pasar de pantalla siguen en el mismo punto, sin corte
    internal val layers = mutableStateListOf<ArtLayer>()
    internal var n = 0
}
val LocalStage = staticCompositionLocalOf { StageCtl() }

internal class ArtLayer(val url: String, val n: Int) {
    val a = Animatable(0f); val z = Animatable(1.09f)
    var ready by mutableStateOf(false)
}

@Composable
fun StageBackdrop(ctl: StageCtl, bare: () -> Float = { 0f }, over: @Composable BoxScope.() -> Unit = {}) {
    val layers = ctl.layers
    LaunchedEffect(ctl.art) {
        if (ctl.art.isBlank()) return@LaunchedEffect
        if (layers.isNotEmpty()) delay(130)   // si pasás rápido por una fila no se cargan todas las fotos
        if (layers.lastOrNull()?.url != ctl.art) layers.add(ArtLayer(ctl.art, ctl.n++))
    }
    val tint = rememberTint(layers.lastOrNull { it.ready }?.url.orEmpty())
    val base by animateColorAsState(lerp(tint, Color.Black, .62f), tween(800), label = "amb")
    val dim by animateFloatAsState(ctl.dim, tween(420), label = "dim")
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().drawBehind { drawRect(base) }) {
        layers.forEach { l ->
            key(l.n) {
                LaunchedEffect(l.ready) {
                    if (!l.ready) return@LaunchedEffect
                    launch { l.z.animateTo(1f, tween(1500, easing = OutX)); l.z.animateTo(1.05f, tween(16000, easing = LinearEasing)) }
                    l.a.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
                    while (layers.isNotEmpty() && layers.first() !== l) layers.removeAt(0)
                }
                AsyncImage(
                    remember { ImageRequest.Builder(ctx).data(l.url).crossfade(false).build() }, null, onSuccess = { l.ready = true },
                    contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = l.a.value; scaleX = l.z.value; scaleY = l.z.value; transformOrigin = TransformOrigin(.7f, .3f) }
                )
            }
        }
        over()
        // el texto se apoya en el color de la propia foto, no en un negro parejo
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - bare() }.drawBehind {
            drawRect(Brush.horizontalGradient(0f to base.copy(alpha = .95f), .28f to base.copy(alpha = .8f), .46f to base.copy(alpha = .46f), .7f to Color.Transparent))
            drawRect(Brush.verticalGradient(0f to base.copy(alpha = .35f), .2f to Color.Transparent, .5f to Color.Transparent, .8f to base.copy(alpha = .86f), 1f to base))
            if (dim > 0f) drawRect(base.copy(alpha = cl(dim * .82f)))
        })
    }
}
