package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/* ======================================================================
   Diseño "estilo Watched": banner en tarjeta, info debajo de la fila
   enfocada, ficha con menú vertical, episodios y "Más como esto" aparte.
   ====================================================================== */

private val Pill = RoundedCornerShape(99.dp)
private val Dim = Color.White.copy(alpha = .72f)

/** "Serie • Drama • 2004" (como la línea de datos de Watched). */
fun wMeta(t: Title): String =
    (listOf(t.kind()) + t.genres.take(1) + listOfNotNull(t.year.ifBlank { null })).joinToString("  •  ")

/* ---------------- banner del inicio / Series / Películas ---------------- */

@Composable
fun HeroW(all: List<Slide>, idx: Int, height: Dp, nav: Nav, req: FocusRequester, prev: () -> Unit, next: () -> Unit, onFocus: (Boolean) -> Unit) {
    val slide = all[idx]
    val t = slide.t
    val target = Store.playTarget(t)
    var edge by remember { mutableIntStateOf(0) }
    Box(
        Modifier.padding(start = 33.dp, end = 33.dp, top = 66.dp).fillMaxWidth().height(height)
            .clip(RoundedCornerShape(18.dp)).border(1.5.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(18.dp))
            .background(C.surface)
            .onFocusChanged { onFocus(it.hasFocus) }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || all.size <= 1) return@onPreviewKeyEvent false
                when {
                    e.key == Key.DirectionLeft && edge == 0 -> { prev(); true }
                    e.key == Key.DirectionRight && edge == 1 -> { next(); true }
                    else -> false
                }
            }
    ) {
        Crossfade(slide.image, animationSpec = tween(450), label = "heroW") { u ->
            Box(Modifier.fillMaxSize()) { if (u.isNotBlank()) Img(u, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false) }
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .82f), .38f to Color.Black.copy(alpha = .45f), .62f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .6f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 34.dp, bottom = 34.dp).width(430.dp)) {
            if (slide.headline.isNotBlank()) Text(slide.headline, style = ts(40, FontWeight.Bold, Color.White), maxLines = 2, lineHeight = 42.sp)
            else TitleLogo(t, 300.dp, 104.dp, 40)
            Spacer(Modifier.height(16.dp))
            MetaW(t)
            val txt = slide.text.ifBlank { t.description }
            if (txt.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(txt, style = ts(15, color = Color.White.copy(alpha = .92f)), maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp)
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    t.isSoon -> PillW(if (t.releaseDate.isNotBlank()) "Próximamente · ${t.releaseDate}" else "Próximamente", null, req, { edge = 0 }) { nav.go(Screen.Detail(t.id)) }
                    target != null -> PillW(if (target.cont) target.label else "Reproducir", Ic.play, req, { edge = 0 }) { nav.play(t, target.url, target.season, target.episode) }
                    else -> PillW("Ver detalles", null, req, { edge = 0 }) { nav.go(Screen.Detail(t.id)) }
                }
                PillW("Más info", null, null, { edge = 1 }) { nav.go(Screen.Detail(t.id)) }
            }
        }
        if (all.size > 1) Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            all.indices.forEach { i ->
                val on = i == idx
                val w by animateFloatAsState(if (on) 18f else 6f, tween(220), label = "dotW")
                Box(Modifier.width(w.dp).height(6.dp).background(if (on) Color.White else Color.White.copy(alpha = .35f), Pill))
            }
        }
    }
}

/** Botón píldora: blanco con letra negra cuando está enfocado, gris translúcido cuando no. */
@Composable
fun PillW(text: String, icon: ImageVector?, req: FocusRequester? = null, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.height(44.dp), shape = Pill, scale = 1.05f, ring = false, lift = true, requester = req, onFocus = onFocus) { f ->
        Row(
            Modifier.background(if (f) Color.White else Color.White.copy(alpha = .22f)).padding(horizontal = 24.dp).height(44.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) { Icon(icon, null, tint = if (f) Color.Black else Color.White, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(9.dp)) }
            Text(text, style = ts(16, FontWeight.Bold, if (f) Color.Black else Color.White), maxLines = 1)
        }
    }
}

@Composable
fun MetaW(t: Title) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(wMeta(t), style = ts(13, FontWeight.Bold, Color.White), maxLines = 1)
        if (t.rating.isNotBlank()) { Spacer(Modifier.width(10.dp)); RatingChipW(t.rating) }
    }
}

@Composable
fun RatingChipW(r: String) {
    Box(Modifier.background(Color.White.copy(alpha = .2f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
        Text(r, style = ts(10, FontWeight.Bold, Color.White))
    }
}

/** Datos del póster enfocado, debajo de su fila. */
@Composable
fun RowInfoW(visible: Boolean, t: Title?) {
    AnimatedVisibility(visible && t != null, enter = fadeIn(tween(200)) + expandVertically(tween(200)), exit = fadeOut(tween(150)) + shrinkVertically(tween(180))) {
        Crossfade(t, animationSpec = tween(180), label = "rowInfo") { x ->
            if (x != null) Column(Modifier.padding(start = 48.dp, top = 2.dp, bottom = 8.dp).width(440.dp)) {
                MetaW(x)
                if (x.description.isNotBlank()) {
                    Spacer(Modifier.height(7.dp))
                    Text(x.description, style = ts(14, color = Color.White.copy(alpha = .86f)), maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
                }
            }
        }
    }
}

/* ---------------- ficha de la serie / película ---------------- */

@Composable
fun DetailScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Empty("Este título ya no está disponible."); return }
    LaunchedEffect(id) { Store.trackView(id) }
    // "main" ficha · "eps" episodios y más · "more" más como esto. Se guarda para volver del reproductor al mismo lugar.
    var mode by remember(id) { mutableStateOf(nav.memory.focus["mode-$id"] ?: "main") }
    fun open(m: String) { mode = m; nav.memory.focus["mode-$id"] = m }
    BackHandler(enabled = mode != "main") { open("main") }
    val related = remember(id, Store.titles) {
        Store.published().filter { o -> o.id != t.id && o.genres.any { it in t.genres } }
            .sortedByDescending { o -> o.genres.count { it in t.genres } }.take(16)
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (mode) {
            "eps" -> EpisodesW(t, nav)
            "more" -> MoreLikeW(t, related, nav)
            else -> FichaW(t, nav, related.isNotEmpty(), ::open)
        }
    }
}

@Composable
private fun FichaW(t: Title, nav: Nav, hasRelated: Boolean, open: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val target = Store.playTarget(t)
    val first = remember { FocusRequester() }
    AutoFocus(first, t.id)
    val inList = t.id in Store.myList
    Box(Modifier.fillMaxSize()) {
        // imagen arriba a la derecha que se funde en negro hacia la izquierda y hacia abajo
        if (t.tvBg.isNotBlank()) Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(.6f).fillMaxHeight(.66f)) {
            Img(t.tvBg, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black, .32f to Color.Black.copy(alpha = .35f), .6f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black)))
        }
        Column(Modifier.padding(start = 33.dp, top = 40.dp).width(420.dp)) {
            TitleLogo(t, 330.dp, 78.dp, 36)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val facts = listOfNotNull(
                    t.year.ifBlank { null }?.let { if (t.yearEnd.isNotBlank()) "$it–${t.yearEnd}" else it },
                    t.genres.firstOrNull(),
                    if (t.isSerie && t.seasons.isNotEmpty()) "${t.seasons.size} temporada" + (if (t.seasons.size == 1) "" else "s") else t.duration.ifBlank { null }
                ).joinToString("  •  ")
                Text(facts, style = ts(13, color = Dim), maxLines = 1)
                if (t.rating.isNotBlank()) { Spacer(Modifier.width(10.dp)); RatingChipW(t.rating) }
                if (t.formats.any) { Spacer(Modifier.width(10.dp)); FmtBadges(t.formats) }
            }
            if (t.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(t.description, style = ts(15, color = Color.White.copy(alpha = .9f)), maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp)
            }
            if (t.cast.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Reparto: " + t.cast.take(4).joinToString(", ") { it.name }, style = ts(11.5f, color = Color.White.copy(alpha = .55f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(22.dp))
            Column(Modifier.width(290.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    t.isSoon -> MenuW(if (t.releaseDate.isNotBlank()) "Próximamente · ${t.releaseDate}" else "Próximamente", Ic.clock, first) {}
                    target != null -> MenuW(target.label, Ic.play, first) { nav.play(t, target.url, target.season, target.episode) }
                    else -> MenuW("No disponible por el momento", Ic.info, first) {}
                }
                if (!t.isSoon && Store.canRestart(t, target)) MenuW("Ver desde el principio", Ic.replay) { nav.play(t, target!!.url, target.season, target.episode, restart = true) }
                if (t.isSerie && t.seasons.isNotEmpty()) MenuW("Episodios y más", Ic.episodes) { open("eps") }
                MenuW(if (inList) "En Mi lista" else "Agregar a Mi lista", if (inList) Ic.check else Ic.plus) {
                    if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) }
                }
                if (mediaFor(t.trailer) != null) MenuW("Ver tráiler", Ic.clapper) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) }
                if (hasRelated) MenuW("Más como esto", Ic.grid) { open("more") }
            }
        }
    }
}

/** Renglón del menú de la ficha: ícono + texto; enfocado se vuelve una píldora blanca. */
@Composable
private fun MenuW(text: String, icon: ImageVector, req: FocusRequester? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth().height(36.dp), shape = Pill, scale = 1f, ring = false, requester = req) { f ->
        Row(
            Modifier.fillMaxSize().background(if (f) Color.White else Color.Transparent).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = if (f) Color.Black else Dim, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(13.dp))
            Text(text, style = ts(15, if (f) FontWeight.Bold else FontWeight.Normal, if (f) Color.Black else Dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ---------------- episodios y más ---------------- */

private class Group(val label: String, val count: String, val season: Season?, val extras: Boolean)

@Composable
private fun EpisodesW(t: Title, nav: Nav) {
    val groups = remember(t.id, Store.titles) {
        t.seasons.flatMap { s ->
            val g = Group(s.name.ifBlank { "Temporada ${s.number}" }, if (s.soon) "Próximamente" else "${s.episodes.size} episodio" + (if (s.episodes.size == 1) "" else "s"), s, false)
            if (s.extras.isNotEmpty()) listOf(g, Group("Extras T${s.number}", "${s.extras.size} video" + (if (s.extras.size == 1) "" else "s"), s, true)) else listOf(g)
        }
    }
    val prog = Store.progress.firstOrNull { it.titleId == t.id }
    val startG = groups.indexOfFirst { !it.extras && it.season?.number == prog?.season }.coerceAtLeast(0)
    var sel by remember(t.id) { mutableIntStateOf(nav.memory.focus["epsg-${t.id}"]?.toIntOrNull()?.takeIf { it in groups.indices } ?: startG) }
    val epReq = remember { FocusRequester() }
    AutoFocus(epReq, t.id)
    val g = groups.getOrNull(sel) ?: return
    val s = g.season ?: return
    val items = if (g.extras) s.extras else s.episodes
    val startEp = if (!g.extras && prog?.season == s.number) items.indexOfFirst { it.number == prog.episode }.coerceAtLeast(0) else 0
    val list = rememberLazyListState(startEp)

    Box(Modifier.fillMaxSize()) {
        if (t.tvBg.isNotBlank()) Img(t.tvBg, Modifier.fillMaxSize().graphicsLayer { alpha = .28f })
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black, .36f to Color.Black.copy(alpha = .92f), .7f to Color.Black.copy(alpha = .55f))))
        Row(Modifier.fillMaxSize()) {
            // columna izquierda: título y temporadas
            Column(Modifier.padding(start = 33.dp, top = 70.dp).width(285.dp)) {
                if (t.logo.isNotBlank()) Img(t.logo, Modifier.width(240.dp).height(62.dp), scale = ContentScale.Fit, alignment = Alignment.BottomStart)
                else Text(t.title.uppercase(), style = ts(28, FontWeight.Bold, Color.White), maxLines = 2, lineHeight = 30.sp)
                Spacer(Modifier.height(8.dp))
                Text(listOfNotNull(t.year.ifBlank { null }, "${t.seasons.size} temporada" + (if (t.seasons.size == 1) "" else "s")).joinToString("  •  "), style = ts(13, color = Dim))
                Spacer(Modifier.height(26.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
                    itemsIndexed(groups) { i, gr ->
                        Focusable({ sel = i; nav.memory.focus["epsg-${t.id}"] = i.toString() }, Modifier.fillMaxWidth().height(34.dp), shape = Pill, scale = 1f, ring = false,
                            onFocus = { sel = i; nav.memory.focus["epsg-${t.id}"] = i.toString() }) { f ->
                            Row(
                                Modifier.fillMaxSize().background(if (f) Color.White else if (i == sel) Color.White.copy(alpha = .14f) else Color.Transparent).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(gr.label, style = ts(15, if (f || i == sel) FontWeight.Bold else FontWeight.Normal, if (f) Color.Black else if (i == sel) Color.White else Dim), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(gr.count, style = ts(11.5f, color = if (f) Color.Black.copy(alpha = .6f) else Color.White.copy(alpha = .5f)))
                            }
                        }
                    }
                }
            }
            // derecha: episodios de la temporada elegida
            Column(Modifier.padding(start = 56.dp, end = 33.dp).weight(1f)) {
                Row(Modifier.padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(g.label, style = ts(17, FontWeight.Bold, Color.White))
                    if (t.rating.isNotBlank()) { Spacer(Modifier.width(10.dp)); RatingChipW(t.rating) }
                }
                if (s.soon && !g.extras) { Text("Esta temporada llega pronto.", style = ts(14, color = Dim)); return@Column }
                LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 200.dp, start = 4.dp, end = 4.dp)) {
                    itemsIndexed(items, key = { i, e -> "$sel-$i-${e.number}" }) { i, e ->
                        EpisodeRowW(t, s, e, g.extras, prog, if (i == startEp) epReq else null) {
                            if (g.extras) { if (isHttp(e.url)) nav.playExtra(t, e.url) }
                            else if (e.ready) nav.play(t, e.url, s.number, e.number)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowW(t: Title, s: Season, e: Episode, extra: Boolean, prog: Progress?, req: FocusRequester?, onClick: () -> Unit) {
    val seen = !extra && prog?.watched?.let { "${s.number}-${e.number}" in it || "${s.number}:${e.number}" in it } == true &&
        !posResumable(Store.getPos(t.id, s.number, e.number))
    val current = !extra && prog?.season == s.number && prog?.episode == e.number
    Focusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), scale = 1f, ring = false, requester = req) { f ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(214.dp).aspectRatio(16f / 9f)
                    .then(if (f) Modifier.border(2.dp, Color.White, RoundedCornerShape(10.dp)) else Modifier)
                    .padding(if (f) 3.dp else 0.dp).clip(RoundedCornerShape(8.dp)).background(C.surface)
            ) {
                val img = e.thumb.ifBlank { t.wide }
                if (img.isNotBlank()) Img(img, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(alpha = .7f))))
                Text(if (extra) "EXTRA" else "T${s.number}: E${e.number}", style = ts(11, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 9.dp))
                if (!e.ready && !extra) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)), contentAlignment = Alignment.Center) {
                    Text(if (e.soon) "Próximamente" else "Sin video", style = ts(11, FontWeight.Bold, Color.White))
                }
                if (f && (e.ready || extra)) Box(Modifier.align(Alignment.Center).size(38.dp).background(Color.Black.copy(alpha = .45f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Ic.play, null, tint = Color.White, modifier = Modifier.size(17.dp))
                }
                if (seen || current) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(if (current && !seen) .48f else 1f).background(C.accent))
                }
            }
            Column(Modifier.padding(start = 18.dp).weight(1f)) {
                Text(e.title.ifBlank { "Episodio ${e.number}" }, style = ts(15, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.description.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(e.description, style = ts(12.5f, color = Color.White.copy(alpha = if (f) .85f else .6f)), maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
                }
                if (e.duration.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text("(${e.duration})", style = ts(12, color = Color.White.copy(alpha = .5f)))
                }
            }
        }
    }
}

/* ---------------- más como esto ---------------- */

@Composable
private fun MoreLikeW(t: Title, related: List<Title>, nav: Nav) {
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    Column(Modifier.fillMaxSize().padding(top = 36.dp)) {
        Column(Modifier.padding(start = 33.dp)) {
            TitleLogo(t, 300.dp, 66.dp, 32)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(t.year.ifBlank { null }, t.genres.firstOrNull(), if (t.isSerie) "${t.seasons.size} temporada" + (if (t.seasons.size == 1) "" else "s") else t.duration.ifBlank { null }).joinToString("  •  "), style = ts(13, color = Dim))
                if (t.rating.isNotBlank()) { Spacer(Modifier.width(10.dp)); RatingChipW(t.rating) }
            }
        }
        Spacer(Modifier.height(if (screenH > 600.dp) 30.dp else 14.dp))
        // entra con el foco en el primer título (RowA lo recupera solo desde la memoria de foco)
        val sk = "more-${t.id}"
        if (nav.memory.focus[sk] == null && related.isNotEmpty()) nav.memory.focus[sk] = "rel/${related.first().id}"
        RowA(RowSpec("rel", "Más como esto", "poster", related), nav, sk, nav.memory.list(sk))
    }
}
