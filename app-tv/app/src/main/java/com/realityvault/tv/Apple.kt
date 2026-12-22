package com.realityvault.tv

import android.graphics.drawable.BitmapDrawable
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.VideoSize
import androidx.media3.common.Player as M3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   Diseño estilo Apple TV
   ====================================================================== */

@Composable
fun App(nav: Nav, onExit: () -> Unit) {
    BackHandler {
        val top = nav.top
        if (top is Screen.Login && top.required) {
            // es la puerta de entrada: no hay a dónde volver, salir de la app
            onExit()
        } else if (!nav.back()) {
            if (nav.top != Screen.Home) nav.section(Screen.Home) else onExit()
        }
    }
    if (Store.locked && nav.top !is Screen.Login && nav.top != Screen.Splash) { ClosedScreen(nav, onExit); return }
    // perfiles: al abrir la app (si hay más de uno) o desde el avatar de arriba
    val pfMode = if (Store.askProfile) "pick" else PfUi.open
    if (pfMode.isNotBlank() && Store.session != null && nav.top != Screen.Splash && nav.top !is Screen.Login) {
        ProfileGate(pfMode, Store.siteLogo, onAccount = { PfUi.open = ""; nav.go(Screen.Account) }) { PfUi.open = ""; Store.askProfile = false }
        return
    }
    Box(Modifier.fillMaxSize().background(C.bg)) {
        when (val s = nav.top) {
            Screen.Splash -> SplashScreen(nav)
            is Screen.Player -> PlayerScreen(s, nav)
            is Screen.LiveTv -> LiveWatch(s, nav)
            // key: al pasar de una ficha a otra se arma una nueva desde cero, en vez de reusar la anterior con su foco
            is Screen.Detail -> androidx.compose.runtime.key(s.id) { FichaScreen(s.id, nav) }
            Screen.Home, Screen.Series, Screen.Movies, Screen.MyList -> androidx.compose.runtime.key(s, Store.profile?.id) { EscenarioScreen(s, nav) }
            is Screen.Login -> LoginScreen(s, nav)
            else -> MainFrame(nav) {
                val heroReq = remember { FocusRequester() }
                when (s) {
                    Screen.Home -> androidx.compose.runtime.key(Store.profile?.id) { HomeScreen(nav, heroReq) }
                    Screen.Series -> androidx.compose.runtime.key("s") { GridScreen(nav, "series") }
                    Screen.Movies -> androidx.compose.runtime.key("m") { GridScreen(nav, "peliculas") }
                    Screen.MyList -> androidx.compose.runtime.key("l") { GridScreen(nav, "milista") }
                    Screen.Live -> LiveGuide(nav)
                    Screen.Search -> SearchScreen(nav)
                    Screen.Account -> AccountScreen(nav)
                    is Screen.Person -> PersonScreen(s.name, nav)
                    is Screen.Collection -> CollectionScreen(s.id, nav)
                    else -> {}
                }
            }
        }
        // Aviso de actualización: se dibuja último para quedar siempre arriba de todo, pero
        // UpdateOverlay se oculta solo mientras se está reproduciendo un video.
        UpdateOverlay(nav)
    }
}

/* ---------------- desplazamiento: fila enfocada arriba ---------------- */

@OptIn(ExperimentalFoundationApi::class)
class PivotSpec(private val pivotPx: Float, private val atTop: () -> Boolean) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (atTop()) return 0f
        val delta = offset - pivotPx
        // Mover el foco de costado dentro de una misma fila también dispara este cálculo
        // (no solo bajar/subir de fila), y ahí "offset" cae casi siempre en el mismo lugar.
        // Sin este margen, una diferencia de redondeo de menos de un pixel hacía que la
        // lista se reacomodara sola en cada tecla, y eso se sentía como un tembleque en
        // toda la pantalla. Si ya está prácticamente en su lugar, no hace falta reanimar.
        return if (kotlin.math.abs(delta) < 2f) 0f else delta
    }
}

/** Asegura que una tarjeta que se abre a lo ancho entre ENTERA en la fila, calculando con su
 * ancho ya abierto (fijo) — así el resultado no cambia mientras se va abriendo y no tiembla. */
@OptIn(ExperimentalFoundationApi::class)
class OpenSpec(private val openPx: Float, private val leftPx: Float, private val rightPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val w = maxOf(size, openPx)
        val over = offset + w - (containerSize - rightPx)
        val d = when {
            offset < leftPx -> offset - leftPx
            over > 0f -> minOf(over, offset - leftPx)
            else -> 0f
        }
        return if (kotlin.math.abs(d) < 2f) 0f else d
    }
}

/* ---------------- color de fondo sacado de la imagen ---------------- */

private val tintCache = HashMap<String, Color>()

@Composable
fun rememberTint(url: String): Color {
    val ctx = LocalContext.current
    var c by remember(url) { mutableStateOf(tintCache[url] ?: Color(0xFF1C1A24)) }
    LaunchedEffect(url) {
        if (url.isBlank() || tintCache.containsKey(url)) return@LaunchedEffect
        val r = runCatching { ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).size(48).allowHardware(false).build()) }.getOrNull()
        val bmp = (r?.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val hist = FloatArray(36); val hsv = FloatArray(3)
        px.forEach { p -> android.graphics.Color.colorToHSV(p, hsv); if (hsv[2] > .2f) hist[(hsv[0] / 10).toInt().coerceIn(0, 35)] += hsv[1] * hsv[1] }
        val best = hist.indices.maxByOrNull { hist[it] } ?: 0
        val sat = if (hist[best] < 0.5f) .12f else .55f
        val col = Color.hsl(best * 10f + 5f, sat, .30f)
        tintCache[url] = col; c = col
    }
    return c
}

/* ---------------- inicio ---------------- */

data class Slide(val t: Title, val image: String, val headline: String, val text: String)

fun slides(): List<Slide> {
    // Mismo orden "al azar pero fijo durante la sesión" que usa el sitio web (ver Store.bannerSeed).
    val seededRandom = kotlin.random.Random(Store.bannerSeed)
    val fromBanners = Store.banners.shuffled(seededRandom).mapNotNull { b ->
        val t = Store.byId(b.titleId)?.takeIf { it.status != "borrador" } ?: return@mapNotNull null
        Slide(t, t.bannerTv.ifBlank { t.backdropTv.ifBlank { t.backdrop.ifBlank { b.image.ifBlank { t.tvHero } } } }, b.headline, b.text.ifBlank { t.tagline.ifBlank { t.description } })
    }
    if (fromBanners.isNotEmpty()) return fromBanners
    return Store.published().filter { it.featured }.shuffled(seededRandom).take(6).map { Slide(it, it.tvHero, "", it.tagline.ifBlank { it.description }) }
}

@Composable
fun PlayPill(text: String, icon: ImageVector?, req: FocusRequester? = null, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.height(46.dp), shape = RoundedCornerShape(99.dp), scale = 1.06f, ring = false, lift = true, requester = req, onFocus = onFocus) {
        Row(Modifier.background(Color.White).padding(horizontal = 28.dp).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = Color.Black, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, style = ts(15, FontWeight.Bold, Color.Black), maxLines = 1)
        }
    }
}

@Composable
fun GlassButton(icon: ImageVector, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.size(42.dp), shape = CircleShape, scale = 1.1f, ring = false, lift = true, onFocus = onFocus) { f ->
        Box(Modifier.fillMaxSize().background(if (f) Color.White else Color(0x9C3C3C42)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (f) Color.Black else Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

/* ---------------- colección "de borde a borde" (opcional, se elige en el panel) ---------------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollFullRow(r: RowSpec, nav: Nav, screenKey: String, state: LazyListState, restore: String?) {
    val c = r.coll ?: return
    val rowTs = c.rowItems.mapNotNull { id -> r.titles.firstOrNull { it.id == id } }.ifEmpty { r.titles }
    val col = c.colorArgb?.let { Color(it) } ?: Color(0xFF3A1230)
    val density = LocalDensity.current
    // la fila empieza justo después del texto: ahí se clava la tarjeta enfocada
    val rowSpec = remember { PivotSpec(with(density) { 18.dp.toPx() }) { false } }
    // franja tipo HBO Max: texto a la izquierda con un resplandor detrás, pósters chicos a la derecha
    Box(Modifier.padding(top = 26.dp, bottom = 8.dp).fillMaxWidth().height(272.dp).background(col)) {
        if (c.image.isNotBlank()) Img(c.image, Modifier.fillMaxSize().graphicsLayer { alpha = .3f })
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.White.copy(alpha = .3f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(330f, 260f), radius = 620f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .3f), .25f to Color.Transparent, .75f to Color.Transparent, 1f to Color.Black.copy(alpha = .35f))))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(start = SideX, end = 20.dp).width(250.dp)) {
                Text(L("COLECCIÓN", "COLLECTION"), style = ts(10, FontWeight.Bold, Color.White.copy(alpha = .8f)).copy(letterSpacing = 2.sp))
                if (c.logo.isNotBlank()) Img(c.logo, Modifier.padding(top = 8.dp).width(250.dp).height(76.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else Text(c.name, style = ts(28, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(12.5f, color = Color.White.copy(alpha = .85f)), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Box(Modifier.padding(top = 14.dp)) {
                    CardA("${r.key}/ver", restore, nav, screenKey, { nav.go(Screen.Collection(c.id)) }, Modifier.height(36.dp), scale = 1.06f) { f ->
                        Box(Modifier.fillMaxHeight().background(if (f) Color.White else Color.White.copy(alpha = .9f)).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                            Text(L("Ver colección", "See collection"), style = ts(12.5f, FontWeight.Bold, Color.Black))
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                LazyRow(state = state, modifier = Modifier.weight(1f), contentPadding = PaddingValues(start = 18.dp, end = 48.dp, top = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(rowTs, key = { _, t -> t.id }) { _, t ->
                        ExpandPoster(t, 118.dp, "${r.key}/${t.id}", restore, nav, screenKey) { nav.go(Screen.Detail(t.id)) }
                    }
                }
            }
        }
    }
}

/**
 * Devuelve el foco a la tarjeta donde estabas (al volver de una ficha, por ejemplo) — pero
 * SOLO si sigue siendo la última que tuvo el foco. Antes, si la fila se volvía a dibujar
 * mientras ibas pasando de costado (o una tarjeta vieja volvía a entrar en pantalla), esa
 * tarjeta vieja "se robaba" el foco y saltabas de la nada a una más atrás.
 */
@Composable
fun RestoreFocus(req: FocusRequester, key: String, nav: Nav, screenKey: String) {
    LaunchedEffect(key) {
        repeat(6) {
            if (nav.memory.focus[screenKey] != key) return@LaunchedEffect
            if (runCatching { req.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(60)
        }
    }
}

/**
 * Póster que, al quedar enfocado, se ABRE A LO ANCHO en el mismo lugar como en Netflix:
 * mantiene exactamente la misma altura que tenía (no se agranda nada para arriba ni para
 * abajo, así el espaciado entre filas y el desplazamiento vertical no cambian), y solo se
 * estira hacia la derecha hasta quedar en formato horizontal 16:9, corriendo a las vecinas.
 * Mientras se abre, el póster vertical se funde con la imagen horizontal del título, y
 * después arranca el "Video del banner principal" (previewVideo) con un crossfade.
 */
@Composable
fun ExpandPoster(t: Title, baseW: Dp, key: String, restore: String?, nav: Nav, screenKey: String, entry: FocusRequester? = null, swap: RowSwap? = null, idx: Int = 0, onClick: () -> Unit) {
    val req = remember { FocusRequester() }
    if (key == restore) RestoreFocus(req, key, nav, screenKey)
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val h = baseW * 1.5f
    val openW = h * (16f / 9f)
    val density = LocalDensity.current
    // Entrar o salir de la fila: se abre / se cierra con un resorte suave. Moverse de costado dentro de
    // la fila: el abierto pasa al siguiente SIN cerrarse y abrirse (cambia en el acto, la fila se corre
    // un lugar y la imagen se funde con la anterior).
    val instant = remember(focused) { swap != null && (if (focused) swap.sibling else swap.cur >= 0 && swap.cur != idx) }
    val wA = remember { androidx.compose.animation.core.Animatable(baseW.value) }
    val oA = remember { androidx.compose.animation.core.Animatable(0f) }
    val wT = if (focused) openW.value else baseW.value
    val oT = if (focused) 1f else 0f
    LaunchedEffect(focused) {
        val sp = spring<Float>(dampingRatio = .92f, stiffness = 220f)
        if (instant) { wA.snapTo(wT); oA.snapTo(oT) }
        else { launch { wA.animateTo(wT, sp) }; launch { oA.animateTo(oT, sp) } }
    }
    val w = (if (instant) wT else wA.value).dp
    val open = (if (instant) oT else oA.value).coerceIn(0f, 1f)
    Focusable(
        // el abierto siempre se dibuja ENCIMA de sus vecinos: al volver para atrás, el póster que deja de estar
        // abierto sale deslizándose desde abajo del cuadro abierto en vez de pasarle por arriba
        onClick, Modifier.zIndex(if (focused) 1f else 0f).entry(entry != null, entry ?: req).graphicsLayer { if (swap != null && swap.pinned && idx > swap.cur && swap.cur >= 0) translationX = swap.shift.value }
            .width(w).height(h), shape = RoundedCornerShape(9.dp), scale = 1f, ring = true, lift = true,
        requester = req, onFocus = {
            nav.memory.focus[screenKey] = key
            swap?.moveTo(idx, t.tvBg, with(density) { (baseW + 15.dp).toPx() })
        }, pivotTop = true, interactionSource = src
    ) { f ->
        Box(Modifier.fillMaxSize().background(C.surface)) {
            if (t.poster.isNotBlank()) Img(t.poster, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open })
            else Placeholder(t, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open })
            // imagen de FONDO del título (no la miniatura)
            if (open > 0f && t.tvBg.isNotBlank()) Img(t.tvBg, Modifier.fillMaxSize().graphicsLayer { alpha = open })
            // la imagen del que estaba abierto se desvanece encima, así el cambio no es de golpe
            if (f && swap != null && swap.prevBg.isNotBlank() && swap.cur == idx) Img(swap.prevBg, Modifier.fillMaxSize().graphicsLayer { alpha = swap.fade.value })
            PreviewOverlay(t, f)
            if (open > 0f) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = open }.background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .75f))))
                Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp).graphicsLayer { alpha = open }) {
                    TitleLogo(t, 150.dp, 42.dp, 15)
                }
            }
            if (t.isSoon) Text(
                L("Próximamente", "Coming soon"), style = ts(8, FontWeight.Bold, Color.Black),
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(C.accent, RoundedCornerShape(99.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun CardA(key: String, restore: String?, nav: Nav, screenKey: String, onClick: () -> Unit, modifier: Modifier, scale: Float = 1.08f, content: @Composable (focused: Boolean) -> Unit) {
    val req = remember { FocusRequester() }
    if (key == restore) RestoreFocus(req, key, nav, screenKey)
    Focusable(onClick, modifier, shape = RoundedCornerShape(9.dp), scale = scale, ring = true, lift = true, requester = req, onFocus = { nav.memory.focus[screenKey] = key }, pivotTop = true) { f -> content(f) }
}

/**
 * Vista previa en video de un título, dibujada ENCIMA de la imagen sin tocar el tamaño de
 * nada — el agrandado al enfocar sigue siendo puramente la escala visual de Focusable (la
 * que no tiembla). La imagen se ve siempre primero; recién cuando el video (campo
 * "previewVideo" del panel — el mismo que usa el banner de la versión web, NO el tráiler)
 * tiene su primer cuadro listo aparece con un crossfade. Si no hay video cargado, tarda
 * demasiado o falla, se queda con la imagen y listo — nunca pantalla negra ni carga visible.
 */
@Composable
fun PreviewOverlay(t: Title, focused: Boolean) {
    val media = remember(t.previewVideo) { mediaFor(t.previewVideo) as? Media.Native }
    var showVideo by remember(t.id) { mutableStateOf(false) }
    var videoReady by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(focused, media) {
        showVideo = false; videoReady = false
        if (focused && media != null) {
            // espera breve: si el usuario ya pasó de largo, nunca llega a pedir el video
            delay(550)
            showVideo = true
            // si tarda demasiado en estar listo, se abandona y se queda con la imagen
            delay(6000)
            if (!videoReady) showVideo = false
        }
    }
    // OJO: el reproductor tiene que estar montado DE VERDAD para poder avisar que ya
    // tiene su primer cuadro — por eso esto no puede depender de "videoReady" para
    // mostrarse (quedaría esperando algo que nunca llega a pasar). Se monta apenas hay
    // que mostrar video, y el crossfade es solo la opacidad, no el montaje.
    if (showVideo && media != null) {
        val alpha by animateFloatAsState(if (videoReady) 1f else 0f, tween(380), label = "pv")
        PreviewLayer(media, Modifier.graphicsLayer { this.alpha = alpha }) { videoReady = true }
    }
}

/** Reproductor de la vista previa: se monta solo mientras hace falta y se desmonta
 * (liberando el reproductor automáticamente) apenas deja de hacer falta — así nunca
 * queda sonando ni reservando memoria el video de una selección anterior. */
@OptIn(UnstableApi::class)
@Composable
private fun PreviewLayer(media: Media.Native, modifier: Modifier = Modifier, onReady: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember(media.url) {
        ExoPlayer.Builder(ctx).build().apply {
            volume = 0f
            repeatMode = M3Player.REPEAT_MODE_ONE
            val item = MediaItem.Builder().setUri(media.url)
                .apply { if (media.hls) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }.build()
            setMediaItem(item)
            prepare()
            playWhenReady = true
        }
    }
    // TextureView (no PlayerView/SurfaceView): una SurfaceView se dibuja en una capa aparte,
    // por encima de todo, sin respetar las esquinas redondeadas, la opacidad del crossfade
    // ni el tamaño de la tarjeta. La TextureView sí se comporta como cualquier otra vista.
    PauseInBackground(player)
    val vsize = remember { IntArray(2) }
    val tvRef = remember { arrayOfNulls<TextureView>(1) }
    DisposableEffect(player) {
        val l = object : M3Player.Listener {
            override fun onRenderedFirstFrame() { onReady() }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                vsize[0] = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt(); vsize[1] = videoSize.height
                tvRef[0]?.cropTo(vsize[0], vsize[1])
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.clearVideoTextureView(tvRef[0]); player.release() }
    }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { c ->
            TextureView(c).apply {
                tvRef[0] = this
                player.setVideoTextureView(this)
                // recorta al centro para llenar la tarjeta sin deformar (también mientras se abre)
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> (v as TextureView).cropTo(vsize[0], vsize[1]) }
            }
        }
    )
}

/** Pausa el reproductor cuando la app sale de pantalla (Home, apagar TV, otra app) y al
 * volver queda en pausa. Sin esto el audio/video seguía sonando. */
@Composable
fun PauseInBackground(player: M3Player) {
    val owner = LocalContext.current as? androidx.lifecycle.LifecycleOwner ?: return
    DisposableEffect(owner, player) {
        val ob = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> player.playWhenReady = false
                else -> {}
            }
        }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob) }
    }
}

/** Escala el video para que LLENE la vista recortando lo que sobra (centrado), sin estirarlo. */
private fun TextureView.cropTo(vw: Int, vh: Int) {
    val w = width.toFloat(); val h = height.toFloat()
    if (w <= 0f || h <= 0f || vw <= 0 || vh <= 0) return
    val va = vw.toFloat() / vh; val viewA = w / h
    val m = android.graphics.Matrix()
    if (va > viewA) m.setScale(va / viewA, 1f, w / 2f, h / 2f) else m.setScale(1f, viewA / va, w / 2f, h / 2f)
    setTransform(m)
}

@Composable
fun FeatCard(t: Title, item: FeatItem) {
    val img = item.image.ifBlank { t.wide }
    Box(Modifier.fillMaxSize().background(C.surface)) {
        if (img.isNotBlank()) Img(img, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to Color.Black)))
        Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (t.logo.isNotBlank()) Img(t.logo, Modifier.fillMaxWidth(.8f).height(32.dp), scale = ContentScale.Fit, alignment = Alignment.BottomCenter)
            else Text(t.title, style = ts(12, FontWeight.Bold, Color.White), maxLines = 2)
            if (item.label.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(item.label, style = ts(9, FontWeight.Bold, C.fg2), maxLines = 1) }
        }
    }
}

@Composable
fun CastA(c: CastMember, req: FocusRequester? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.width(100.dp), shape = RoundedCornerShape(10.dp), scale = 1f, ring = false, clipContent = false, requester = req) { f ->
        val sc by animateFloatAsState(if (f) 1.08f else 1f, tween(160), label = "c")
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Box(
                Modifier.size(80.dp).graphicsLayer { scaleX = sc; scaleY = sc }
                    .then(if (f) Modifier.shadow(12.dp, CircleShape) else Modifier)
                    .clip(CircleShape).background(Color.White.copy(alpha = .14f)),
                contentAlignment = Alignment.Center
            ) {
                if (c.photo.isNotBlank()) Img(c.photo, Modifier.fillMaxSize())
                else Text(c.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, style = ts(24, FontWeight.Bold, Color.White.copy(alpha = .75f)))
            }
            Spacer(Modifier.height(7.dp))
            Text(c.name, style = ts(12, color = if (f) Color.White else Color.White.copy(alpha = .85f)), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (c.role.isNotBlank()) Text(c.role, style = ts(11, color = Color.White.copy(alpha = .55f)), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/* ---------------- utilidades de color ---------------- */

fun Color.darken(f: Float) = Color(red * (1 - f), green * (1 - f), blue * (1 - f), alpha)
fun Color.lighten(f: Float) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)

/** Foto de perfil elegida en la web ("a1" / "a2") → imagen incluida en la app. */
fun avatarRes(key: String?): Int? = when (key) { "a1" -> R.drawable.avatar_a1; "a2" -> R.drawable.avatar_a2; else -> null }

/** Marca la tarjeta por la que se entra a una fila (ver RowA). */
private fun Modifier.entry(on: Boolean, req: FocusRequester): Modifier = if (on) this.focusRequester(req) else this

/**
 * Estado compartido de una fila de pósters para que, al moverte de costado, el póster abierto pase al
 * siguiente sin cerrarse y volver a abrirse: la fila salta un lugar en el mismo cuadro (el abierto queda
 * clavado a la izquierda, donde estaba), los pósters de la derecha se deslizan un lugar con suavidad y la
 * imagen del anterior se desvanece sobre la nueva.
 */
class RowSwap(private val state: LazyListState, private val scope: kotlinx.coroutines.CoroutineScope, val pinned: Boolean) {
    var cur = -1                       // índice enfocado en esta fila (-1 = la fila no tiene el foco)
    var prevBg = ""
    var sibling = false                // el último foco llegó desde otro póster de esta misma fila
    private var curBg = ""
    val shift = androidx.compose.animation.core.Animatable(0f)
    val fade = androidx.compose.animation.core.Animatable(0f)
    fun moveTo(i: Int, bg: String, slotPx: Float) {
        val from = cur
        cur = i
        sibling = from >= 0 && from != i
        if (sibling) {
            prevBg = curBg
            if (pinned) {
                state.requestScrollToItem(i)
                val dir = if (i > from) 1f else -1f
                scope.launch { shift.snapTo(dir * slotPx); shift.animateTo(0f, spring(dampingRatio = .92f, stiffness = 260f)) }
            }
            scope.launch { fade.snapTo(1f); fade.animateTo(0f, tween(260)) }
        }
        curBg = bg
    }
}


