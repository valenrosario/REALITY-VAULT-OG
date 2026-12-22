package com.realityvault.mobile

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.realityvault.tv.*
import kotlinx.coroutines.launch

/* ---------------- ficha: foto grande, lo que sigue y todo lo demás en pestañas ---------------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Box(Modifier.fillMaxSize()) { Empty(L("Este título ya no está disponible.", "This title is no longer available.")); Volver(nav) }; return }
    LaunchedEffect(id) { Store.trackView(id) }
    val target = Store.playTarget(t); val prog = Store.progress.firstOrNull { it.titleId == id }
    var temp by remember(id) { mutableIntStateOf(t.seasons.indexOfFirst { it.number == prog?.season }.coerceAtLeast(0)) }
    val s = t.seasons.getOrNull(temp) ?: t.seasons.firstOrNull()
    val extras = s?.extras?.ifEmpty { null } ?: t.extras
    // similares: mismos géneros, mismo tipo, misma colección o mismo reparto; si hay pocos, se completa con lo más nuevo
    val related = remember(id, Store.titles, Store.colls) {
        val inColl = Store.colls.filter { t.id in it.items }.flatMap { it.items }.toSet()
        val pool = Store.published().filter { it.id != t.id && !it.isSoon }
        val scored = pool.map { o -> o to (o.genres.count { it in t.genres } * 3 + (if (o.isSerie == t.isSerie) 2 else 0) + (if (o.id in inColl) 3 else 0) + o.cast.count { c -> t.cast.any { it.name.equals(c.name, true) } } * 2) }
            .filter { it.second >= 3 }.sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
        (scored + pool.filter { it !in scored }.sortedWith(compareByDescending<Title> { it.isSerie == t.isSerie }.thenByDescending { it.featured }.thenByDescending { it.createdAt })).take(18)
    }
    val tabs = listOfNotNull("ep".takeIf { t.isSerie && s != null }, "ex".takeIf { extras.isNotEmpty() }, "pa".takeIf { related.isNotEmpty() }, "re".takeIf { t.cast.isNotEmpty() })
    var tab by remember(id) { mutableStateOf(nav.memory.text["tab-$id"]?.takeIf { it in tabs } ?: tabs.firstOrNull().orEmpty()) }
    if (tab !in tabs) tab = tabs.firstOrNull().orEmpty()
    var more by remember(id) { mutableStateOf(false) }
    val foto = fotoDe(t); val tint = lerp(rememberTint(foto), Noche, .66f); val st = nav.memory.list("detail-$id"); val scope = rememberCoroutineScope()
    val pega by remember { derivedStateOf { st.firstVisibleItemIndex >= 2 } }

    Box(Modifier.fillMaxSize().background(tint)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = barPad)) {
            item(key = "foto") { Box(Modifier.fillMaxWidth().height(480.dp).clipToBounds()) {
                val m = Modifier.fillMaxSize().graphicsLayer { translationY = st.firstVisibleItemScrollOffset * .4f; alpha = 1f - cl(st.firstVisibleItemScrollOffset / 1100f) }
                if (foto.isNotBlank()) Img(foto, m, crossfade = false) else Placeholder(t, m, big = true)
                Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = .38f), .2f to Color.Transparent, .46f to Color.Transparent, .86f to tint.copy(alpha = .9f), 1f to tint)) })
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    TitleLogo(t, 290.dp, 112.dp, 38)
                    Text(datos(t), style = ts(14.5f, color = Color.White.copy(alpha = .8f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
                    if (t.formats.any) Box(Modifier.padding(top = 9.dp)) { FmtBadges(t.formats) }
                }
            } }
            item(key = "info") { Column(Modifier.fillMaxWidth().padding(horizontal = Lado)) {
                val m = Modifier.padding(top = 20.dp).fillMaxWidth()
                when {
                    t.isSoon -> BotonVer(if (t.releaseDate.isNotBlank()) L("Próximamente, ${t.releaseDate}", "Coming soon, ${t.releaseDate}") else L("Próximamente", "Coming soon"), m, null, false) {}
                    target != null -> BotonVer(target.label, m, alto = 52.dp) { nav.play(t, target.url, target.season, target.episode) }
                    else -> BotonVer(L("No disponible por el momento", "Not available at the moment"), m, null, false) {}
                }
                if (target != null) queda(t)?.let { q -> Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Barrita(q.first, Modifier.weight(1f)); Text(q.second, style = ts(13, color = Suave), modifier = Modifier.padding(start = 12.dp)) } }
                if (t.description.isNotBlank()) Text(t.description, style = ts(15.5f, color = Color.White).copy(lineHeight = 21.5.sp), maxLines = if (more) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp).fillMaxWidth().animateContentSize().tap({ more = !more }, 1f))
                Row(Modifier.padding(top = 18.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    val si = t.id in Store.myList
                    Accion(if (si) Ic.check else Ic.plus, L("Mi lista", "My List")) { if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) } }
                    if (mediaFor(t.trailer) != null) Accion(Ic.clapper, L("Tráiler", "Trailer")) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) }
                    if (!t.isSoon && Store.canRestart(t, target)) Accion(Ic.replay, L("Desde el principio", "Start over")) { nav.play(t, target!!.url, target.season, target.episode, restart = true) }
                }
            } }
            if (tabs.isNotEmpty()) stickyHeader(key = "tabs") {
                Column(Modifier.fillMaxWidth().background(if (pega) tint else Color.Transparent).padding(top = if (pega) topPad + 44.dp else 0.dp)) {
                    LazyRow(contentPadding = PaddingValues(horizontal = Lado), horizontalArrangement = Arrangement.spacedBy(26.dp)) { items(tabs, key = { it }) { k ->
                        val a by animateFloatAsState(if (k == tab) 1f else 0f, spring(.85f, 400f), label = "tab")
                        Text(when (k) { "ep" -> L("Episodios", "Episodes"); "ex" -> "Extras"; "pa" -> L("Sugeridos", "Suggested"); else -> L("Reparto", "Cast") }, style = ts(17, FontWeight.Bold, Color.White.copy(alpha = .55f + .45f * cl(a))),
                            modifier = Modifier.tap({ tab = k; nav.memory.text["tab-$id"] = k; if (pega) scope.launch { st.scrollToItem(2) } }).drawBehind { drawRect(Color.White, Offset(size.width * (1 - a) / 2, size.height - 3.dp.toPx()), Size(size.width * a, 3.dp.toPx())) }.padding(vertical = 13.dp))
                    } }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .13f)))
                }
            }
            when (tab) {
                "ep" -> {
                    if (t.seasons.size > 1) item(key = "temps") { LazyRow(Modifier.padding(top = 14.dp, bottom = 4.dp), contentPadding = PaddingValues(horizontal = Lado), horizontalArrangement = Arrangement.spacedBy(8.dp)) { itemsIndexed(t.seasons) { i, x -> val on = i == temp
                        Text(x.name.ifBlank { L("Temporada ${x.number}", "Season ${x.number}") }, style = ts(14.5f, FontWeight.Bold, if (on) Color.Black else Color.White), modifier = Modifier.tap({ temp = i }).background(if (on) Color.White else Color.White.copy(alpha = .13f), RoundedCornerShape(99.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) } } }
                    items(s!!.episodes, key = { "e${s.number}-${it.number}" }) { e -> Capitulo(t, s, e, prog) { if (!t.isSoon && !s.soon && e.ready) nav.play(t, e.url, s.number, e.number) } }
                }
                "ex" -> items(extras, key = { "x${it.number}-${it.url}" }) { e -> Renglon(e.thumb.ifBlank { t.wide }, e.title.ifBlank { "Extra" }, e.duration, e.description, true) { nav.playExtra(t, e.url) } }
                "re" -> items(t.cast, key = { it.name }) { c -> Row(Modifier.fillMaxWidth().tap({ nav.go(Screen.Person(c.name)) }, .98f).padding(horizontal = Lado, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(58.dp).clip(CircleShape).background(Color.White.copy(alpha = .13f)), contentAlignment = Alignment.Center) { Text(c.name.split(" ").mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = ts(19, FontWeight.Bold, Color.White)); if (c.photo.isNotBlank()) Img(c.photo, Modifier.fillMaxSize()) }
                    Column(Modifier.padding(start = 14.dp)) { Text(c.name, style = ts(16, FontWeight.Bold, Color.White)); if (c.role.isNotBlank()) Text(c.role, style = ts(13.5f, color = Suave), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                } }
                "pa" -> items(related.chunked(3), key = { it.first().id }) { p -> Row(Modifier.padding(start = Lado, end = Lado, top = 11.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { p.forEach { Afiche(it, Modifier.weight(1f), nav) }; repeat(3 - p.size) { Spacer(Modifier.weight(1f)) } } }
            }
        }
        Volver(nav)
    }
}

@Composable
private fun Accion(i: ImageVector, x: String, ok: () -> Unit) = Column(Modifier.tap(ok, .92f), horizontalAlignment = Alignment.CenterHorizontally) { Icon(i, null, tint = Color.White, modifier = Modifier.size(25.dp)); Text(x, style = ts(13, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 7.dp)) }

@Composable
private fun Capitulo(t: Title, s: Season, e: Episode, prog: Progress?, ok: () -> Unit) {
    val visto = prog?.watched?.let { "${s.number}-${e.number}" in it || "${s.number}:${e.number}" in it } == true && !posResumable(Store.getPos(t.id, s.number, e.number))
    val pos = prog?.positions?.get(posKey(s.number, e.number)); val pronto = e.soon || s.soon || t.isSoon
    val v = when { pos != null && pos.second > 0 -> cl(pos.first.toFloat() / pos.second); visto -> 1f; else -> null }
    Renglon(e.thumb.ifBlank { t.wide }, "${e.number}. " + e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") },
        when { pronto -> L("Próximamente", "Coming soon"); !isHttp(e.url) -> L("Sin video", "No video"); else -> listOf(e.duration, if (visto) L("Visto", "Watched") else "").filter { it.isNotBlank() }.joinToString(", ") }, e.description, !pronto && isHttp(e.url), v, ok)
}

/** Miniatura con el nombre al lado y la sinopsis abajo: capítulos y extras. */
@Composable
private fun Renglon(img: String, nombre: String, dato: String, texto: String, listo: Boolean, v: Float? = null, ok: () -> Unit) = Column(Modifier.fillMaxWidth().tap(ok, .98f).padding(horizontal = Lado, vertical = 11.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(158.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = .08f))) {
            if (img.isNotBlank()) Img(img, Modifier.fillMaxSize())
            if (!listo) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)))
            else Box(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = if (v != null) 13.dp else 8.dp).size(26.dp).background(Color.Black.copy(alpha = .55f), CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.play, null, tint = Color.White, modifier = Modifier.size(10.dp)) }
            if (v != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = .3f))) { Box(Modifier.fillMaxWidth(v).fillMaxHeight().background(Color.White)) }
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) { Text(nombre, style = ts(15.5f, FontWeight.Bold, Color.White).copy(lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); if (dato.isNotBlank()) Text(dato, style = ts(13.5f, color = Color.White.copy(alpha = .62f)), modifier = Modifier.padding(top = 3.dp)) }
    }
    if (texto.isNotBlank()) Text(texto, style = ts(14, color = Color.White.copy(alpha = .75f)).copy(lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
}
