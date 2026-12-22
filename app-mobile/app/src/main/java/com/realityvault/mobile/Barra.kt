package com.realityvault.mobile

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.realityvault.tv.L
import dev.chrisbanes.haze.hazeChild
import com.realityvault.tv.Store
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Al bajar por una pantalla la barra se achica (quedan los íconos); al subir, o al cambiar de pantalla, vuelve entera. */
class BarraCtl : NestedScrollConnection {
    var chica by mutableStateOf(false); private var ac = 0f
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val dy = consumed.y
        if (dy != 0f) { if (ac * dy < 0) ac = 0f; ac += dy; if (ac < -90f) chica = true else if (ac > 50f) chica = false }
        if (available.y > 0f) chica = false     // llegó arriba de todo
        return Offset.Zero
    }
}

/**
 * La barra de abajo, de vidrio líquido. Se puede tocar o arrastrar: la lente sigue al dedo, se estira como una
 * gota, sobresale del vidrio mientras la apretás y agranda el ícono que tiene debajo.
 */
@Composable
internal fun BottomBar(nav: Nav, haze: dev.chrisbanes.haze.HazeState, glass: GlassBackdrop, ctl: BarraCtl) {
    val items = listOf(Screen.Home to L("Inicio", "Home"), Screen.Search to L("Buscar", "Search"), Screen.Live to L("En vivo", "Live"), Screen.Mine to "Mi Vault")
    val idx = items.indexOfFirst { (sc, _) -> nav.stack.first() == sc }
    val scope = rememberCoroutineScope(); val d = LocalDensity.current
    val mini by animateFloatAsState(if (ctl.chica) 1f else 0f, spring(.82f, 300f), label = "mini")
    val iw = 84.dp - 22.dp * mini; val barH = 66.dp - 12.dp * mini; val barW = iw * items.size + 10.dp; val margin = 30.dp
    val iwYa by rememberUpdatedState(iw)      // el gesto usa siempre el ancho actual (la barra se achica)
    // los dos bordes de la lente, en "pestañas": el de adelante va más firme que el de atrás y por eso se estira
    val a = remember { Animatable(idx.coerceAtLeast(0).toFloat()) }; val b = remember { Animatable(idx.coerceAtLeast(0) + 1f) }
    val press = remember { Animatable(0f) }; var dedo by remember { mutableStateOf(false) }
    fun mover(to: Float, vivo: Boolean) {
        val right = to > a.value; val firme = spring<Float>(if (vivo) .9f else .74f, if (vivo) 1400f else 520f); val blando = spring<Float>(if (vivo) .9f else .8f, if (vivo) 420f else 230f)
        scope.launch { a.animateTo(to, if (right) blando else firme) }; scope.launch { b.animateTo(to + 1f, if (right) firme else blando) }
    }
    LaunchedEffect(idx) { if (idx >= 0 && !dedo) mover(idx.toFloat(), false) }
    val lit by animateFloatAsState(if (idx >= 0 || dedo) 1f else 0f, tween(180), label = "lit")
    val lente = { val w = iw.value; val g = 5f * press.value; Rect(5f + a.value * w - g, 5f - g * 1.5f, 5f + b.value * w + g, barH.value - 5f + g * 1.5f) }

    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
        val r = barH / 2
        if (GLASS_OK) LiquidGlass(glass, Modifier.requiredSize(barW + margin * 2, barH + margin * 2), margin, r, thumb = lente, thumbRadius = { (lente().height / 2).dp }, thumbAlpha = { lit }, press = { press.value })
        Box(
            Modifier.width(barW).height(barH)
                .then(if (GLASS_OK) Modifier else Modifier.clip(RoundedCornerShape(r)).then(esmerilado(haze)).border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .30f), Color.White.copy(alpha = .06f))), RoundedCornerShape(r))
                    .drawBehind { val l = lente(); drawRoundRect(Color.White.copy(alpha = .17f * lit), Offset(l.left.dp.toPx(), 5.dp.toPx()), Size(l.width.dp.toPx(), size.height - 10.dp.toPx()), CornerRadius(size.height)) })
                .pointerInput(items.size) {
                    awaitEachGesture {
                        val down = awaitFirstDown(); down.consume(); dedo = true
                        fun en(x: Float) = ((x - with(d) { 5.dp.toPx() }) / with(d) { iwYa.toPx() })
                        scope.launch { press.animateTo(1f, spring(.7f, 600f)) }
                        // primero va hacia la pestaña que tocaste; si arrastrás, queda pegada al dedo
                        var x = down.position.x; var arrastra = false; mover(en(x).toInt().coerceIn(0, items.lastIndex).toFloat(), false)
                        while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == down.id } ?: break; x = c.position.x
                            if (!c.pressed) break; c.consume(); if (abs(x - down.position.x) > viewConfiguration.touchSlop) arrastra = true
                            if (arrastra) mover((en(x) - .5f).coerceIn(-.06f, items.lastIndex + .06f), true) }
                        val k = en(x).toInt().coerceIn(0, items.lastIndex); mover(k.toFloat(), false); dedo = false
                        scope.launch { press.animateTo(0f, spring(.62f, 380f)) }
                        ctl.chica = false; if (nav.top != items[k].first) nav.section(items[k].first)
                    }
                }
        ) {
            Row(Modifier.padding(horizontal = 5.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { i, (sc, label) ->
                    val cerca = { cl(1f - abs((a.value + b.value - 1f) / 2f - i)) * lit }
                    Box(Modifier.width(iw).fillMaxHeight().semantics { contentDescription = label; role = Role.Tab; selected = i == idx; onClick { nav.section(sc); true } }, contentAlignment = Alignment.Center) {
                        Column(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; val z = 1f + .13f * press.value * cerca(); scaleX = z; scaleY = z; alpha = .78f + .22f * cerca() }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(25.dp).graphicsLayer { translationY = mini * 8.5.dp.toPx() }, contentAlignment = Alignment.Center) {
                                if (sc == Screen.Mine) Yo(i == idx) else Icon(when (sc) { Screen.Home -> Ic.home; Screen.Live -> Ic.live; else -> Ic.search }, null, tint = Color.White, modifier = Modifier.size(25.dp))
                            }
                            Text(label, style = ts(11.5f, FontWeight.Bold, Color.White), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible, modifier = Modifier.padding(top = 3.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = cl(1f - mini * 1.8f); translationY = mini * 6.dp.toPx() })
                        }
                    }
                }
            }
        }
    }
}

/** Android 12 o anterior: vidrio esmerilado común. */
private fun esmerilado(haze: dev.chrisbanes.haze.HazeState): Modifier = Modifier.hazeChild(haze, dev.chrisbanes.haze.HazeStyle(
    backgroundColor = Color.Black, tints = listOf(dev.chrisbanes.haze.HazeTint(Color(0xFF2A2A2E).copy(alpha = .5f))), blurRadius = 24.dp, noiseFactor = .04f
))

@Composable
private fun Yo(on: Boolean) {
    val m = if (on) Modifier.border(1.5.dp, Color.White, CircleShape) else Modifier
    if (Store.profile != null) { com.realityvault.tv.ProfileAvatar(Store.profile, 25.dp, m); return }
    val ph = avatarRes(Store.session?.avatar)
    Box(m.size(25.dp).clip(CircleShape).background(C.accent), contentAlignment = Alignment.Center) {
        if (ph != null) Image(painterResource(ph), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Icon(Ic.user, null, tint = Color.Black, modifier = Modifier.size(17.dp))
    }
}
