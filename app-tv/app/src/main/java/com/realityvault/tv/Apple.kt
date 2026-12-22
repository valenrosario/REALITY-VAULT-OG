package com.realityvault.tv

import android.graphics.drawable.BitmapDrawable
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.VideoSize
import androidx.media3.common.Player as M3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.delay

/* ======================================================================
   Diseño estilo Apple TV
   ====================================================================== */

@Composable
fun App(nav: Nav, onExit: () -> Unit) = IntroGate(nav) { AppBody(nav, onExit) }

@Composable
private fun AppBody(nav: Nav, onExit: () -> Unit) {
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
            is Screen.Player -> PlayerScreen(s, nav)
            is Screen.LiveTv -> LiveWatch(s, nav)
            // key: al pasar de una ficha a otra se arma una nueva desde cero, en vez de reusar la anterior con su foco
            is Screen.Detail -> androidx.compose.runtime.key(s.id) { FichaScreen(s.id, nav) }
            Screen.Home, Screen.Series, Screen.Movies, Screen.MyList, is Screen.Person, is Screen.Collection -> androidx.compose.runtime.key(s, Store.profile?.id) { EscenarioScreen(s, nav) }
            Screen.Live -> EnVivoScreen(nav)
            Screen.Search -> BuscarScreen(nav)
            Screen.Account -> AccountScreen(nav)
            else -> {}
        }
        // Aviso de actualización: se dibuja último para quedar siempre arriba de todo, pero
        // UpdateOverlay se oculta solo mientras se está reproduciendo un video.
        UpdateOverlay(nav)
    }
}

/* ---------------- desplazamiento: fila enfocada arriba ---------------- */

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

data class Slide(val t: Title?, val image: String, val headline: String, val text: String, val live: LiveCard? = null)

fun slides(): List<Slide> {
    // Mismo orden "al azar pero fijo durante la sesión" que usa el sitio web (ver Store.bannerSeed).
    val seededRandom = kotlin.random.Random(Store.bannerSeed)
    val fromBanners = Store.banners.shuffled(seededRandom).mapNotNull { b ->
        if (b.channelId.isNotBlank()) return@mapNotNull liveCard(b.channelId)?.let { c -> Slide(null, b.image.ifBlank { c.art }, b.headline.ifBlank { c.ch.name }, b.text.ifBlank { L("Ahora: ", "Now: ") + c.prog }, c) }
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

/* ---------------- utilidades de color ---------------- */

/** Foto de perfil elegida en la web ("a1" / "a2") → imagen incluida en la app. */
fun avatarRes(key: String?): Int? = when (key) { "a1" -> R.drawable.avatar_a1; "a2" -> R.drawable.avatar_a2; else -> null }
