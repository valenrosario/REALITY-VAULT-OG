package com.realityvault.tv

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import android.graphics.Color as AColor
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C as M3C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player as M3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ---------------- pantalla del reproductor ---------------- */

@Composable
fun PlayerScreen(s: Screen.Player, nav: Nav) {
    val t = remember(s.titleId) { Store.byId(s.titleId) }
    val episode = remember(s, t) {
        if (t != null && s.season != null && s.episode != null)
            t.seasons.firstOrNull { it.number == s.season }?.episodes?.firstOrNull { it.number == s.episode }
        else null
    }
    // español e inglés: se bajan antes y se pasan siempre a WebVTT (hay .srt y .txt cargados); si vienen mal, el video se ve igual
    val subUrls = remember(s, t, episode) {
        val x = if (t != null && s.extra) (t.seasons.flatMap { it.extras } + t.extras).firstOrNull { it.url == s.url } else episode
        when {
            x != null -> safeSub(x.subs) to safeSub(x.subsEn)
            t != null && s.trailer -> safeSub(t.trailerSubs) to ""
            t != null && !s.extra -> safeSub(t.subs) to safeSub(t.subsEn)
            else -> "" to ""
        }
    }
    val subsVtt by androidx.compose.runtime.produceState<Pair<String, String>?>(if (subUrls.first.isBlank() && subUrls.second.isBlank()) "" to "" else null, subUrls) {
        if (value == null || subUrls.first.isNotBlank() || subUrls.second.isNotBlank()) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val en = async { if (subUrls.second.isBlank()) "" else subsAsVtt(subUrls.second) }
            (if (subUrls.first.isBlank()) "" else subsAsVtt(subUrls.first)) to en.await()
        }
    }
    val media = remember(s.url, subsVtt) { mediaFor(s.url, subsVtt?.first ?: "", subsVtt?.second ?: "") }
    val next = remember(s, t) { if (t != null && !s.extra) Store.nextAfter(t, s.season, s.episode) else null }
    LaunchedEffect(s) { if (!s.trailer && !s.extra) Store.recordWatch(s.titleId, s.season, s.episode) }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (subsVtt != null) when (media) {
            is Media.Native -> NativePlayer(media, t, episode, s, next, nav)
            is Media.Embed -> EmbedPlayerScreen(media.url, t, episode, nav)
            null -> Unavailable(nav)
        }
    }
}

private fun safeSub(u: String) = if (isHttp(u)) u else ""

@Composable
fun Unavailable(nav: Nav) {
    val req = remember { FocusRequester() }
    AutoFocus(req)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(L("Esta serie no está disponible en este momento.", "This series isn't available right now."), style = ts(20, FontWeight.Bold, Color.White))
        Spacer(Modifier.height(18.dp))
        TextButtonTv(L("Volver", "Back"), { nav.back() }, requester = req)
    }
}

/* ---------------- reproductor propio de Android ---------------- */

@OptIn(UnstableApi::class)
@Composable
fun NativePlayer(m: Media.Native, t: Title?, episode: Episode?, s: Screen.Player, next: Pair<Season, Episode>?, nav: Nav) {
    val ctx = LocalContext.current
    // Solo cambia cuando el usuario realmente pausa o reanuda — no mientras bufferea o adelanta
    // (eso también pone en falso el "isPlaying" real del reproductor un instante). Todo lo visual
    // que debería reaccionar a "está en pausa de verdad" (el oscurecimiento, la tarjeta de pausa,
    // a qué botón vuelve el foco) usa esto.
    var userPaused by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    // el video no se pudo abrir (enlace caído, sin internet, formato que la tele no lee…)
    var failed by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    // 0 = línea de tiempo (◀ ▶ adelantan), 1 = botones, 2 = audio y subtítulos, 3 = capítulos
    var panel by remember { mutableIntStateOf(0) }
    var at by remember { mutableIntStateOf(0) }       // botón elegido
    var li by remember { mutableIntStateOf(0) }       // renglón elegido en audio y subtítulos
    // el salto se junta mientras apretás y se hace una sola vez al soltar: así no se traba
    var aim by remember { mutableLongStateOf(-1L) }
    var jump by remember { mutableIntStateOf(0) }
    var firstFrame by remember(m.url) { mutableStateOf(false) }
    var textTracks by remember { mutableStateOf(listOf<TrackOpt>()) }
    var audioTracks by remember { mutableStateOf(listOf<TrackOpt>()) }
    var userTrack by remember { mutableStateOf(false) }
    var subsOn by remember(m.subsUrl, m.subsEnUrl) { mutableStateOf(m.hasSubs) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val player = remember(m.url, m.subsUrl, m.subsEnUrl) {
        ExoPlayer.Builder(ctx, com.realityvault.tv.rvRenderers(ctx)).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(ctx, rvExtractors())).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().apply {
            val subs = subConfigs(m)
            val item = MediaItem.Builder().setUri(m.url).setSubtitleConfigurations(subs)
                .apply { if (m.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
            // arranca directo donde te quedaste (sin cargar primero el principio)
            val saved = if (t != null && !s.trailer && !s.extra && !s.restart) Store.getPos(t.id, s.season, s.episode) else null
            setMediaItem(item, if (posResumable(saved) && (saved!!.second <= 0 || saved.first < saved.second - 45)) saved.first * 1000 else 0L)
            prepare(); playWhenReady = true
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredTextLanguage(Store.subLang)
                .setTrackTypeDisabled(M3C.TRACK_TYPE_TEXT, !m.hasSubs).build()
        }
    }
    var cueText by remember { mutableStateOf("") }
    PauseInBackground(player)
    // --- seguir desde donde te quedaste (igual que la web) ---
    val track = t != null && !s.trailer && !s.extra
    fun savePos() {
        if (!track) return
        val d = player.duration; val c = player.currentPosition
        if (d <= 0 || d == androidx.media3.common.C.TIME_UNSET) return
        val id = t!!.id; val se = s.season; val ep = s.episode
        Store.bg.launch { Store.savePos(id, se, ep, c / 1000, d / 1000) }
    }
    var resumed by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val l = object : M3Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying && resumed) savePos() }
            // Si el MKV trae subtítulos propios (en inglés, por ejemplo), el reproductor puede elegir
            // uno de esos. Cuando hay un .vtt cargado en el panel, ese es el que manda: lo forzamos.
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                textTracks = tracks.groups.filter { it.type == M3C.TRACK_TYPE_TEXT && it.length > 0 }.mapIndexed { i, g ->
                    val f = g.getTrackFormat(0)
                    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { l -> java.util.Locale.forLanguageTag(l).getDisplayLanguage(java.util.Locale("es")).replaceFirstChar { c -> c.uppercase() } }
                    TrackOpt(g, f.label?.takeIf { it.isNotBlank() } ?: lang ?: L("Subtítulos ${i + 1}", "Subtitles ${i + 1}"), g.isSelected)
                }
                audioTracks = tracks.groups.filter { it.type == M3C.TRACK_TYPE_AUDIO && it.length > 0 }.mapIndexed { i, g ->
                    val f = g.getTrackFormat(0)
                    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { l -> java.util.Locale.forLanguageTag(l).getDisplayLanguage(java.util.Locale("es")).replaceFirstChar { c -> c.uppercase() } }
                    TrackOpt(g, f.label?.takeIf { it.isNotBlank() } ?: lang ?: "Audio ${i + 1}", g.isSelected)
                }
                if (!m.hasSubs || userTrack) return
                val g = tracks.groups.firstOrNull { it.type == M3C.TRACK_TYPE_TEXT && (0 until it.length).any { i -> it.getTrackFormat(i).id?.endsWith(m.wantSub) == true } } ?: return
                if (g.isSelected && tracks.groups.count { it.type == M3C.TRACK_TYPE_TEXT && it.isSelected } == 1) return
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
            }
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true; buffering = false }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { userPaused = !playWhenReady }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == M3Player.STATE_BUFFERING
                if (state == M3Player.STATE_READY) {
                    failed = false
                    durMs = player.duration.coerceAtLeast(0)
                    resumed = true
                }
                ended = state == M3Player.STATE_ENDED
                if (ended) savePos()
            }
            // subtítulos propios: no usamos la vista nativa (queda pegada abajo del todo y
            // no respeta nuestra tipografía); tomamos el texto del cue y lo dibujamos nosotros.
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                cueText = cueGroup.cues.joinToString("\n") { it.text?.toString().orEmpty() }.trim()
            }
        }
        player.addListener(l)
        onDispose { if (resumed) savePos(); player.removeListener(l); player.release() }
    }
    // guarda cada 15 segundos mientras se reproduce (por si se corta la luz o se cierra la app)
    LaunchedEffect(player) { while (true) { delay(15_000); if (resumed && player.isPlaying) savePos() } }
    // reloj de progreso
    LaunchedEffect(player) {
        while (true) { posMs = player.currentPosition.coerceAtLeast(0); durMs = player.duration.coerceAtLeast(0); delay(400) }
    }
    // oculta los controles solos si está reproduciendo de verdad (no mientras bufferea o adelanta)
    LaunchedEffect(lastTouch, userPaused, controlsVisible, panel) {
        if (controlsVisible && panel < 2 && !userPaused && !failed) { delay(3400); if (System.currentTimeMillis() - lastTouch >= 3300) { panel = 0; controlsVisible = false } }
    }
    fun bump() { lastTouch = System.currentTimeMillis(); controlsVisible = true }
    // Siguiente episodio, como las plataformas de streaming: en los últimos 20 s aparece una tarjeta
    // con cuenta regresiva; al llegar a cero (o con "Reproducir ahora") pasa solo. "Atrás" la cancela.
    var nextOff by remember(player) { mutableStateOf(false) }
    val remainMs = durMs - posMs
    val showNext = next != null && t != null && !nextOff && durMs > 120_000 && (ended || (remainMs in 1..20_000))
    val nextReq = remember { FocusRequester() }
    fun playNext() { panel = 0; aim = -1; jump = 0; if (next != null && t != null) nav.replace(Screen.Player(t.id, next.second.url, next.first.number, next.second.number)) }
    LaunchedEffect(showNext) { if (showNext) { panel = 0; controlsVisible = false }; if (showNext) AutoFocusOnce(nextReq) }
    LaunchedEffect(ended) {
        if (ended && next != null && t != null && !nextOff) { delay(500); if (!nextOff) playNext() }
        // sin capítulo siguiente (final de temporada, un extra, una película…): vuelve solo a la ficha
        else if (ended) { delay(1200); nav.back() }
    }

    // "Saltear intro / resumen" cargado en el panel (capítulo, extra o película).
    // Con los controles ocultos, OK del control salta directo (como Netflix); con los controles
    // en pantalla, "abajo" lleva el foco al botón.
    val skips = remember(s, t, episode) {
        when {
            s.trailer || t == null -> emptyList()
            episode != null -> episode.skips
            s.extra -> (t.seasons.flatMap { it.extras } + t.extras).firstOrNull { it.url == s.url }?.skips ?: emptyList()
            !t.isSerie -> t.skips
            else -> emptyList()
        }
    }
    val skip = if (showNext) null else skips.firstOrNull { posMs >= it.fromMs && posMs < it.toMs - 500 }
    val skipReq = remember { FocusRequester() }
    fun doSkip(k: Skip) {
        val target = if (durMs > 0) minOf(k.toMs, durMs - 1000) else k.toMs
        player.seekTo(target); posMs = target; if (!player.playWhenReady) player.play()
    }

    // Foco: siempre hay algo enfocado para que el control funcione (sin foco las teclas no llegan).
    // Sin paneles abiertos lo tiene un punto invisible; con un panel, su primer botón.
    val holdReq = remember { FocusRequester() }
    val hasCc = textTracks.isNotEmpty() || m.hasSubs
    val hasAudio = audioTracks.size > 1
    LaunchedEffect(showNext, failed) { if (!failed && !showNext) AutoFocusOnce(holdReq) }
    fun pickSub(o: TrackOpt?) {
        if (o == null) { subsOn = false; player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(M3C.TRACK_TYPE_TEXT, true).build() }
        else { subsOn = true; userTrack = true
            // el idioma elegido queda para los próximos videos
            o.group.getTrackFormat(0).id?.let { x -> if (x.endsWith("rv-en")) Store.subLang = "en" else if (x.endsWith("rv-es")) Store.subLang = "es" }
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(M3C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(androidx.media3.common.TrackSelectionOverride(o.group.mediaTrackGroup, 0)).build() }
    }
    fun pickAudio(o: TrackOpt) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(o.group.mediaTrackGroup, 0)).build()
    }

    fun hop(dir: Int, times: Int) {
        if (durMs <= 0) return
        val step = if (times > 24) 60 else if (times > 8) 30 else 10     // si dejás apretado, va cada vez más rápido
        val from = if (aim >= 0) aim else player.currentPosition
        val to = (from + dir * step * 1000L).coerceIn(0L, (durMs - 1000).coerceAtLeast(0))
        if (jump != 0 && (jump > 0) != (dir > 0)) jump = 0
        jump += ((to - from) / 1000).toInt(); aim = to; bump()
    }
    LaunchedEffect(aim) {
        if (aim < 0) return@LaunchedEffect
        delay(260); player.seekTo(aim); posMs = aim; delay(420); aim = -1; jump = 0
    }
    fun doSeekBack() = hop(-1, 0)
    fun doSeekForward() = hop(1, 0)
    fun doToggle() { if (player.playWhenReady) player.pause() else player.play(); bump() }

    // "Atrás" del control: si los botones están en pantalla, lo primero es ocultarlos — recién
    // si ya estaban ocultos, "atrás" sale de verdad del reproductor (vuelve al detalle).
    BackHandler(enabled = panel != 0) { panel = if (panel >= 2) 1 else 0; bump() }
    BackHandler(enabled = controlsVisible && panel == 0) { controlsVisible = false }
    BackHandler(enabled = showNext) { nextOff = true; controlsVisible = false }

    val subIdx = if (!subsOn) -1 else textTracks.indexOfFirst { it.selected }.let { if (it < 0 && textTracks.isNotEmpty()) 0 else it }
    val audIdx = audioTracks.indexOfFirst { it.selected }.coerceAtLeast(0)
    val seasonNow = remember(t, s) { if (t != null && episode != null) t.seasons.firstOrNull { it.number == s.season } else null }
    val caps = remember(seasonNow, s) {
        seasonNow?.episodes?.takeIf { it.size > 1 }?.let { l -> Estante("p-eps", seasonNow.name.ifBlank { L("Temporada ${seasonNow.number}", "Season ${seasonNow.number}") }, Tipo.ANCHA, l.map { e ->
            val listo = e.ready && !seasonNow.soon && t?.isSoon != true; val ps = Store.getPos(t!!.id, seasonNow.number, e.number)
            Carta("${e.number}", e.thumb.ifBlank { t.wide }, t, "${e.number}. ${e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") }}", e.duration, if (posResumable(ps)) ps!!.first.toFloat() / ps.second else null,
                if (e.number == s.episode) L("Estás viendo", "Watching") else if (e.soon || seasonNow.soon) L("Próximamente", "Coming soon") else if (!listo) L("Todavía sin video", "No video yet") else "") {
                if (listo) { panel = 0; if (e.number == s.episode) bump() else { aim = -1; jump = 0; nav.replace(Screen.Player(t.id, e.url, seasonNow.number, e.number)) } }
            }
        }) }
    }
    // lo que se puede elegir se ve cambiar en el acto; se cierra con Atrás
    val listas: List<Pair<String, List<Opcion>>> = buildList {
        if (hasCc) add(L("Subtítulos", "Subtitles") to listOf(Opcion(L("Desactivados", "Off"), subIdx < 0) { pickSub(null) }) + textTracks.mapIndexed { k, o -> Opcion(o.label, k == subIdx) { pickSub(o) } })
        if (hasAudio) add("Audio" to audioTracks.mapIndexed { k, o -> Opcion(o.label, k == audIdx) { pickAudio(o) } })
    }
    val opciones = listas.flatMap { it.second }
    val botones = buildList {
        if (listas.isNotEmpty()) add(Control(if (!hasAudio) L("Subtítulos", "Subtitles") else if (!hasCc) "Audio" else L("Audio y subtítulos", "Audio and subtitles"), Ic.subs) { li = opciones.indexOfFirst { it.puesta }.coerceAtLeast(0); panel = 2 })
        if (caps != null) add(Control(L("Episodios", "Episodes"), Ic.caps) { panel = 3 })
        add(Control(L("Desde el principio", "Start over"), Ic.replay) { player.seekTo(0); posMs = 0; if (!player.playWhenReady) player.play(); panel = 0; bump() })
        if (next != null && t != null) add(Control(L("Siguiente episodio", "Next episode"), Ic.skipNext) { playNext() })
    }
    var epAt by remember(s) { mutableIntStateOf(seasonNow?.episodes?.indexOfFirst { it.number == s.episode }?.coerceAtLeast(0) ?: 0) }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { e ->
                // se intercepta ANTES que cualquier botón: así el control de la tele
                // (adelantar/atrasar/pausa) funciona siempre, esté lo que esté enfocado,
                // y la tele no muestra su propia ventanita de reproducción encima.
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (failed) return@onPreviewKeyEvent false // con el aviso de error, las flechas mueven entre sus botones
                if (showNext) return@onPreviewKeyEvent when (e.key) {
                    Key.DirectionLeft, Key.MediaRewind -> { doSeekBack(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { doSeekForward(); true }
                    else -> false
                }
                val times = e.nativeKeyEvent.repeatCount
                // con los botones o un panel abierto, las flechas eligen ahí adentro
                if (panel != 0) { lastTouch = System.currentTimeMillis(); return@onPreviewKeyEvent when (e.key) {
                    Key.MediaPlayPause -> { doToggle(); true }
                    Key.DirectionRight -> { if (panel == 3) { if (epAt < (caps?.cartas?.lastIndex ?: 0)) epAt++ } else if (panel == 1 && at < botones.lastIndex) at++; true }
                    Key.DirectionLeft -> { if (panel == 3) { if (epAt > 0) epAt-- } else if (panel == 2) panel = 1 else if (at > 0) at--; true }
                    Key.DirectionDown -> { if (panel == 2) { if (li < opciones.lastIndex) li++ } else if (panel == 1 && caps != null) panel = 3; true }
                    Key.DirectionUp -> { if (panel == 2) { if (li > 0) li-- } else panel = if (panel == 3) 1 else 0; true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (times == 0) when (panel) { 1 -> botones.getOrNull(at)?.ok?.invoke(); 2 -> opciones.getOrNull(li)?.ok?.invoke(); else -> caps?.cartas?.getOrNull(epAt)?.ok?.invoke() }; true }
                    else -> false
                } }
                when (e.key) {
                    Key.MediaPlayPause -> { doToggle(); true }
                    Key.MediaPlay -> { player.play(); bump(); true }
                    Key.MediaPause -> { player.pause(); bump(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { hop(-1, times); true }
                    Key.DirectionRight, Key.MediaFastForward -> { hop(1, times); true }
                    // OK: saltea la intro si hay una; si no, pausa / reanuda (como Apple TV)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (skip != null) doSkip(skip) else doToggle(); true }
                    // abajo: opciones y capítulos; arriba: solo muestra los controles
                    Key.DirectionUp -> { bump(); true }
                    Key.DirectionDown -> { if (controlsVisible) { at = 0; panel = 1 }; bump(); true }
                    else -> false
                }
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                    setBackgroundColor(AColor.BLACK)
                    // ocultamos la vista nativa de subtítulos: la posición de sus cues ignora
                    // nuestro padding y queda pegada abajo del todo. Dibujamos los nuestros en Compose.
                    subtitleView?.visibility = android.view.View.GONE
                }
            }
        )
        // capa invisible: cualquier botón del control despierta la interfaz
        if (!failed) Box(Modifier.size(1.dp).focusRequester(holdReq).focusable().onKeyEvent { ev -> if (ev.type == KeyEventType.KeyDown && ev.key != Key.Back) { bump(); true } else false })

        // botón "Saltear intro / resumen"
        AnimatedVisibility(
            skip != null && panel == 0, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (controlsVisible) 176.dp else 58.dp),
            enter = fadeIn() + androidx.compose.animation.slideInHorizontally { it / 3 }, exit = fadeOut()
        ) {
            var last by remember { mutableStateOf(skip) }
            if (skip != null) last = skip
            val k = last ?: return@AnimatedVisibility
            Focusable({ doSkip(k); bump() }, Modifier.height(34.dp), shape = RoundedCornerShape(99.dp), scale = 1.06f, ring = false, requester = skipReq) { _ ->
                Box(Modifier.background(Color.White.copy(alpha = .92f), RoundedCornerShape(99.dp)).padding(horizontal = 18.dp).height(34.dp), contentAlignment = Alignment.Center) {
                    Text(k.label, style = ts(14, FontWeight.Bold, Color(0xFF111111)), maxLines = 1)
                }
            }
        }

        if (showNext && next != null && t != null) NextEpisodeCard(
            t, next, remainMs, ended, nextReq,
            Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 118.dp)
        ) { playNext() }

        // mientras carga: la foto y el logo del título, que se van cuando aparece el primer cuadro
        val cover by animateFloatAsState(if (firstFrame || failed) 0f else 1f, tween(480), label = "cover")
        if (cover > 0f && t != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover }.background(Color.Black)) {
            if (t.tvBg.isNotBlank()) Img(t.tvBg, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)))
        }
        if (t != null && !failed) {
            val ep = episode?.let { "${L("T", "S")}${s.season}:E${it.number}. " + it.title.ifBlank { L("Episodio ${it.number}", "Episode ${it.number}") } } ?: if (s.trailer) L("Tráiler", "Trailer") else if (s.extra) "Extra" else ""
            PlayerChrome(
                t, ep, if (aim >= 0) aim else posMs, durMs, userPaused && resumed, controlsVisible || panel != 0, panel,
                botones, at.coerceAtMost(botones.lastIndex), listas, li.coerceAtMost(opciones.lastIndex.coerceAtLeast(0)), caps, epAt, jump, (episode?.description?.takeIf { it.isNotBlank() } ?: t.description)
            )
        }
        // subtítulos propios: estilo elegido en el panel (MTV por defecto) o el cuadro negro de siempre
        // con audio y subtítulos abierto se siguen viendo, así ves cómo queda lo que elegís
        val conBarra = controlsVisible && panel < 2
        val corrido by animateFloatAsState(if (panel == 2) 1f else 0f, Pagina, label = "corrido")   // se hacen a un lado para no pisar la lista
        if (subsOn && cueText.isNotBlank() && panel != 3 && !(userPaused && conBarra) && Store.subStyle != "classic") {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { translationX = -corrido * 150.dp.toPx() }) {
                VodCaptions(cueText, Store.subStyle, Store.subScaleTv, Store.subLift, if (conBarra) 172.dp.value / maxHeight.value else 0f)
            }
        } else if (subsOn && cueText.isNotBlank() && panel != 3 && !(userPaused && conBarra) && Store.subStyle == "classic") {
            Box(
                Modifier.align(Alignment.BottomCenter).graphicsLayer { translationX = -corrido * 150.dp.toPx() }
                    .padding(bottom = if (conBarra) 172.dp else 64.dp)
                    .widthIn(max = 1300.dp)
                    .padding(horizontal = 56.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    cueText, style = ts(24, FontWeight.Bold, Color.White), textAlign = TextAlign.Center,
                    modifier = Modifier.background(Color.Black.copy(alpha = .68f), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }

        if (failed) {
            val retryReq = remember { FocusRequester() }
            LaunchedEffect(Unit) { AutoFocusOnce(retryReq) }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .78f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(L("No se pudo reproducir este video.", "Couldn't play this video."), style = ts(22, FontWeight.Bold, Color.White))
                    Text(L("Revisá la conexión de la tele y probá de nuevo.", "Check the TV's connection and try again."), style = ts(15, color = C.fg2), modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TextButtonTv(L("Reintentar", "Retry"), { failed = false; buffering = true; player.prepare(); player.play() }, requester = retryReq)
                        TextButtonTv(L("Volver", "Back"), { nav.back() })
                    }
                }
            }
        }
        if (buffering && !ended && !failed && aim < 0) Box(Modifier.align(Alignment.Center)) {
            StarWait()
        }
    }
}

/** Un subtítulo elegible en el menú. */
class TrackOpt(val group: androidx.media3.common.Tracks.Group, val label: String, val selected: Boolean)

/** Pide foco una vez que el árbol se termine de componer (los botones pueden tardar un frame en existir). */
@Composable
private fun NextEpisodeCard(t: Title, next: Pair<Season, Episode>, remainMs: Long, ended: Boolean, req: FocusRequester, modifier: Modifier, onPlay: () -> Unit) {
    val secs = if (ended) 0 else ((remainMs + 999) / 1000).toInt()
    val ep = next.second
    val img = ep.thumb.ifBlank { t.backdrop }.ifBlank { t.poster }
    val frac = if (ended) 1f else ((20_000 - remainMs) / 20_000f).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.width(400.dp).clip(shape).background(Color(0xEB0A0809)).border(1.dp, Color.White.copy(alpha = .16f), shape)) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, end = 14.dp, bottom = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(118.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(C.surface)) {
                if (img.isNotBlank()) Img(img, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(L("Siguiente episodio en $secs s", "Next episode in $secs s"), style = ts(11, color = Color.White.copy(alpha = .7f)))
                Text(
                    "${L("T", "S")}${next.first.number}:E${ep.number}" + (if (ep.title.isNotBlank()) ". ${ep.title}" else ""),
                    style = ts(14, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
                )
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayPill(L("Reproducir ahora", "Play now"), null, req) { onPlay() }
                    Text(L("Atrás: cancelar", "Back: cancel"), style = ts(10, color = Color.White.copy(alpha = .55f)), modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .15f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(C.accent))
        }
    }
}

suspend fun AutoFocusOnce(req: FocusRequester) {
    repeat(6) { if (runCatching { req.requestFocus() }.isSuccess) return; delay(60) }
}

/** Capa transparente para cuando los controles están ocultos: cualquier tecla del control los despierta. */
@Composable
private fun WakeLayer(modifier: Modifier = Modifier, onWake: () -> Unit) {
    val req = remember { FocusRequester() }
    LaunchedEffect(Unit) { AutoFocusOnce(req) }
    Box(
        modifier
            .focusRequester(req)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                // "Atrás" NO se consume acá: tiene que seguir de largo para que pueda cerrar el
                // reproductor de verdad. Si lo tragamos como cualquier otra tecla, la primera vez
                // que aparecen los controles ocultos, "atrás" nunca llega a salir del reproductor.
                if (e.key == Key.Back) return@onKeyEvent false
                onWake(); true
            }
    )
}

/* ---------------- reproductor del servicio donde está el video (Drive, OK.ru, YouTube…) ---------------- */

@Composable
fun EmbedPlayerScreen(url: String, t: Title?, episode: Episode?, nav: Nav) {
    Box(Modifier.fillMaxSize()) {
        EmbedPlayer(url)
        Box(Modifier.align(Alignment.TopStart).padding(24.dp)) { GlassButton(Ic.back) { nav.back() } }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmbedPlayer(url: String) {
    val html = remember(url) {
        val safe = url.replace("\"", "%22")
        """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{border:0;width:100%;height:100%}</style></head>
        <body><iframe src="$safe" allow="autoplay; fullscreen; encrypted-media; picture-in-picture" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe></body></html>"""
    }
    val holder = remember { arrayOfNulls<WebView>(1) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            val frame = FrameLayout(c).apply { setBackgroundColor(AColor.BLACK) }
            val w = WebView(c).apply {
                setBackgroundColor(AColor.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                webViewClient = WebViewClient()
                keepScreenOn = true
                isFocusable = true; isFocusableInTouchMode = true
            }
            w.webChromeClient = object : WebChromeClient() {
                var full: View? = null
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    full = view
                    frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    w.visibility = View.GONE
                    view.requestFocus()
                }
                override fun onHideCustomView() {
                    full?.let { frame.removeView(it) }; full = null
                    w.visibility = View.VISIBLE; w.requestFocus()
                }
            }
            frame.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            w.loadDataWithBaseURL(BuildConfig.SITE_URL, html, "text/html", "utf-8", null)
            w.post { w.requestFocus() }
            holder[0] = w
            frame
        }
    )
    DisposableEffect(url) {
        onDispose { holder[0]?.apply { stopLoading(); loadUrl("about:blank"); destroy() } }
    }
}
