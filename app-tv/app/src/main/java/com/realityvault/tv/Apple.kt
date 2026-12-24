package com.realityvault.tv

import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.*
import androidx.compose.animation.core.snap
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import kotlinx.coroutines.delay

/* ======================================================================
   La app: qué pantalla va y cómo se pasa de una a otra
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
    // crear o editar un perfil (se entra desde Mi cuenta); al abrir no se pregunta quién mira
    val pfMode = PfUi.open
    if (pfMode.isNotBlank() && Store.session != null && nav.top != Screen.Splash && nav.top !is Screen.Login) {
        ProfileGate(pfMode) { PfUi.open = "" }
        return
    }
    val menu = LocalMenu.current
    Box(Modifier.fillMaxSize().background(C.bg)) {
        when (val s = nav.top) {
            // con video en pantalla completa no queda nada más armado: toda la tele para el video
            is Screen.Player -> PlayerScreen(s, nav)
            is Screen.LiveTv -> LiveWatch(s, nav)
            is Screen.Login -> LoginScreen(s, nav)
            Screen.Splash -> {}
            else -> {
                // de una pantalla a otra: la nueva aparece encima; al volver, la de encima se va y abajo ya está la anterior
                AnimatedContent(Paso(s, nav.stack.size, Store.profile?.id), transitionSpec = {
                    (if (targetState.n < initialState.n) EnterTransition.None togetherWith fadeOut(tween(240)) else fadeIn(tween(240)) togetherWith fadeOut(snap(240)))
                        .apply { targetContentZIndex = targetState.n.toFloat() } using null
                }, contentKey = { it.s to it.perfil }, label = "paso") { p ->
                    CompositionLocalProvider(LocalViva provides (transition.targetState == EnterExitState.Visible)) { Pantalla(p.s, nav) }
                }
                MenuArriba(nav)
            }
        }
        // Aviso de actualización: se dibuja último para quedar siempre arriba de todo, pero
        // UpdateOverlay se oculta solo mientras se está reproduciendo un video.
        UpdateOverlay(nav) { menu.foco++ }
    }
}

private data class Paso(val s: Screen, val n: Int, val perfil: String?)

@Composable
private fun Pantalla(s: Screen, nav: Nav) {
    when (s) {
        Screen.Home, Screen.Series, Screen.Movies -> InicioScreen(s, nav)
        is Screen.Detail -> FichaScreen(s.id, nav)
        Screen.MyList -> MiListaScreen(nav)
        is Screen.Collection -> ColeccionScreen(s.id, nav)
        is Screen.Person -> PersonaScreen(s.name, nav)
        Screen.Live -> EnVivoScreen(nav)
        Screen.Search -> BuscarScreen(nav)
        Screen.Account -> AccountScreen(nav)
        else -> {}
    }
}

/* ---------------- botones del reproductor ---------------- */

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

/* ---------------- video de vista previa ---------------- */

/**
 * Video de vista previa (campo "previewVideo" del panel, el mismo que usa la web, NO el tráiler), encima de la foto.
 * La foto se ve siempre primero; el video aparece de a poco recién cuando tiene su primer cuadro. Si tarda demasiado
 * o falla, queda la foto: nunca pantalla negra ni carga a la vista.
 */
@Composable
fun VideoPrevio(url: String, activo: Boolean, empieza: () -> Unit = {}) {
    val media = remember(url) { mediaFor(url) as? Media.Native } ?: return
    var listo by remember(url) { mutableStateOf(false) }; var sigue by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, activo) { if (activo) { sigue = true; delay(7000); if (!listo) sigue = false } }
    // el reproductor tiene que estar montado de verdad para poder avisar: solo cambia la opacidad
    val a = animateFloatAsState(if (listo && activo) 1f else 0f, tween(if (activo) 600 else 280), label = "pv")
    val seVe by remember { derivedStateOf { a.value > .01f } }
    if (sigue && (activo || seVe)) { DisposableEffect(Unit) { onDispose { listo = false } }; PreviewLayer(media, Modifier.graphicsLayer { alpha = a.value }) { listo = true; empieza() } }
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
