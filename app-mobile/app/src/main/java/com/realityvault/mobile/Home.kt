package com.realityvault.mobile

import com.realityvault.tv.L
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.realityvault.tv.Banner
import com.realityvault.tv.Coll
import com.realityvault.tv.FeatItem
import com.realityvault.tv.LiveCard
import com.realityvault.tv.liveCard
import com.realityvault.tv.Store
import com.realityvault.tv.Title

/* ---------------- datos del inicio (mismo criterio que la TV y la web) ---------------- */

data class Slide(val t: Title?, val image: String, val headline: String, val text: String, val live: LiveCard? = null)

fun slides(live: Boolean = true, match: (Title) -> Boolean = { true }): List<Slide> {
    // Mismo orden "al azar pero fijo durante la sesión" que usa el sitio web (ver Store.bannerSeed).
    val seededRandom = kotlin.random.Random(Store.bannerSeed)
    val fromBanners = Store.banners.shuffled(seededRandom).mapNotNull { b: Banner ->
        // un canal en vivo: solo en "Para vos" (no es ni serie ni película)
        if (b.channelId.isNotBlank()) return@mapNotNull if (!live) null else liveCard(b.channelId)?.let { c -> Slide(null, b.imageMobile.ifBlank { b.image.ifBlank { c.art } }, b.headline, b.text.ifBlank { L("Ahora: ", "Now: ") + c.prog }, c) }
        val t = Store.byId(b.titleId)?.takeIf { it.status != "borrador" && match(it) } ?: return@mapNotNull null
        // en el celular: primero la imagen vertical pensada para celular (como la web)
        val img = b.imageMobile.ifBlank { t.bannerMobile.ifBlank { b.image.ifBlank { t.bannerImage.ifBlank { t.backdrop.ifBlank { t.poster } } } } }
        Slide(t, img, b.headline, b.text.ifBlank { t.tagline.ifBlank { t.description } })
    }
    if (fromBanners.isNotEmpty()) return fromBanners
    val pool = Store.published().filter(match)
    return pool.filter { it.featured }.ifEmpty { pool.sortedByDescending { it.createdAt } }.shuffled(seededRandom).take(6).map {
        Slide(it, it.bannerMobile.ifBlank { it.bannerImage.ifBlank { it.backdrop.ifBlank { it.poster } } }, "", it.tagline.ifBlank { it.description })
    }
}

class RowSpec(val key: String, val title: String, val kind: String, val titles: List<Title>, val feat: List<Pair<Title, FeatItem>> = emptyList(), val coll: Coll? = null)

/** Recomendados según tus gustos: géneros de Mi lista (los favoritos que elegiste) y de lo que viste. */
fun recommended(): List<Title> = Store.recommendedTitles()

private fun tabMatch(tab: String): (Title) -> Boolean = when (tab) {
    "Series" -> { t -> t.isSerie }
    L("Películas", "Movies") -> { t -> !t.isSerie }
    L("Para vos", "For you") -> { _ -> true }
    else -> { t -> tab in t.genres }
}

fun homeRows(tab: String = L("Para vos", "For you")): List<RowSpec> {
    if (tab != L("Para vos", "For you")) return tabRows(tab)
    val pub = Store.published()
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "wide", cont)
    val rec = recommended()
    if (rec.isNotEmpty()) rows += RowSpec("rec", (if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you")), "poster", rec)
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.isNotEmpty()) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val list = Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    if (list.isNotEmpty()) rows += RowSpec("list", L("Mi lista", "My List"), "wide", list)
    val rest = mutableListOf<RowSpec>()
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rest += RowSpec("feat", L("Destacados", "Featured"), "poster", feat)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rest += RowSpec("new", L("Novedades", "New releases"), "poster", newest)
    val series = pub.filter { it.isSerie }; if (series.isNotEmpty()) rest += RowSpec("series", "Series", "poster", series)
    val movies = pub.filter { !it.isSerie }; if (movies.isNotEmpty()) rest += RowSpec("movies", L("Películas", "Movies"), "poster", movies)
    pub.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rest += RowSpec("g-$g", g, "poster", l) }
    // las filas destacadas y las colecciones se reparten al azar entre las filas, igual que en la web
    val specials = featSpecials(pub) + Store.colls.mapNotNull { c ->
        val ts = c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } }
        if (ts.isEmpty()) null else RowSpec("c-" + c.id, c.name, "coll", ts, coll = c)
    }
    return rows + com.realityvault.tv.mixSpecials(rest, specials)
}

private fun featSpecials(pub: List<Title>): List<RowSpec> = Store.featRows.mapNotNull { r ->
    val items = r.items.mapNotNull { i -> pub.firstOrNull { it.id == i.titleId }?.let { it to i } }
    if (items.isEmpty()) null else RowSpec("f-" + r.id, r.title, "feat", emptyList(), items)
}

/**
 * Reparte las colecciones entre las filas comunes: nunca dos colecciones seguidas.
 * Si hay más colecciones que lugares, las que sobran no se muestran en esa pestaña.
 */
private fun spread(rows: List<RowSpec>, colls: List<RowSpec>): List<RowSpec> {
    if (colls.isEmpty()) return rows
    if (rows.isEmpty()) return colls.take(1)
    val gap = maxOf(2, (rows.size + 1) / (colls.size + 1))
    val out = mutableListOf<RowSpec>(); var ci = 0
    rows.forEachIndexed { i, r -> out += r; if (ci < colls.size && (i + 1) % gap == 0 && i < rows.lastIndex) out += colls[ci++] }
    if (ci < colls.size && out.lastOrNull()?.kind != "coll") out += colls[ci]
    return out
}

/** Filas de una pestaña (Series, Películas o un género): todo se arma ahí mismo, sin salir del inicio. */
private fun tabRows(tab: String): List<RowSpec> {
    val match = tabMatch(tab)
    val pub = Store.published().filter(match)
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" && match(it) } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "wide", cont)
    val rec = recommended().filter(match)
    if (rec.size >= 3) rows += RowSpec("rec", (if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you")), "poster", rec)
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.size >= 3) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rows += RowSpec("new", L("Novedades", "New releases"), "poster", newest)
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rows += RowSpec("feat", L("Destacados", "Featured"), "poster", feat)
    pub.flatMap { t -> t.genres.filter { it != tab }.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.filter { it.value.size >= 2 }.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rows += RowSpec("g-$g", g, "poster", l) }
    val colls = Store.colls.mapNotNull { c ->
        val ts = c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } }
        if (ts.size >= 2) RowSpec("c-" + c.id, c.name, "coll", ts, coll = c) else null
    }
    if (rows.none { it.key == "new" } && pub.isNotEmpty()) rows += RowSpec("all", tab, "poster", pub)
    // "Seguir viendo" y "Recomendado" van arriba; las colecciones se reparten en el resto
    val head = rows.takeWhile { it.key == "cont" || it.key == "rec" }
    return head + spread(rows.drop(head.size), colls)
}

/* ---------------- pantalla de inicio (diseño tipo discovery+) ---------------- */

@Composable
fun WideCard(t: Title, p: com.realityvault.tv.Progress?, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.surface)) {
        if (t.wide.isNotBlank()) Img(t.wide, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        if (p != null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .75f))))
            if (p.season != null) Text("${L("T", "S")}${p.season}:E${p.episode}", style = ts(10.5f, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 16.dp))
            val frac = p.positions[com.realityvault.tv.posKey(p.season, p.episode)]?.let { (tt, d) -> if (d > 0) (tt.toFloat() / d).coerceIn(0f, 1f) else null } ?: .45f
            Box(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .35f), RoundedCornerShape(9.dp))) {
                Box(Modifier.fillMaxWidth(frac).height(3.dp).background(Color.White, RoundedCornerShape(9.dp)))
            }
        }
    }
}

@Composable
fun FeatCard(t: Title, item: FeatItem, modifier: Modifier = Modifier) {
    val img = item.image.ifBlank { t.wide }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.surface)) {
        if (img.isNotBlank()) Img(img, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to Color.Black)))
        Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (t.logo.isNotBlank()) Img(t.logo, Modifier.fillMaxWidth(.8f).height(32.dp), scale = ContentScale.Fit, alignment = Alignment.BottomCenter)
            else Text(t.title, style = ts(12, FontWeight.Bold, Color.White), maxLines = 2)
            if (item.label.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(item.label, style = ts(9, FontWeight.Bold, C.fg2), maxLines = 1) }
        }
    }
}

/* ---------------- colección "de borde a borde" con su fila (opcional, se elige en el panel) ---------------- */

@Composable
fun CollFull(r: RowSpec, nav: Nav, tab: String) {
    val c = r.coll ?: return
    val rowTs = c.rowItems.mapNotNull { id -> r.titles.firstOrNull { it.id == id } }.ifEmpty { r.titles }
    val col = c.colorArgb?.let { Color(it) } ?: Color(0xFF3A1230)
    // franja tipo HBO Max: color de fondo con un resplandor detrás del texto, y los pósters chicos en fila
    Box(Modifier.padding(top = 28.dp).fillMaxWidth().background(col)) {
        if (c.image.isNotBlank()) Img(c.image, Modifier.matchParentSize().graphicsLayer { alpha = .3f })
        Box(Modifier.matchParentSize().background(Brush.radialGradient(listOf(Color.White.copy(alpha = .26f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(160f, 140f), radius = 900f)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(alpha = .4f))))
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().tap({ nav.go(Screen.Collection(c.id)) }, 1f).padding(start = 20.dp, end = 20.dp, top = 24.dp)) {
                Text(L("COLECCIÓN", "COLLECTION"), style = ts(10.5f, FontWeight.Bold, Color.White.copy(alpha = .8f)).copy(letterSpacing = 2.5.sp))
                if (c.logo.isNotBlank()) Img(c.logo, Modifier.padding(top = 8.dp).fillMaxWidth(.65f).height(64.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else Text(c.name, style = ts(26, FontWeight.Bold, Color.White).copy(lineHeight = 29.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(13.5f, color = Color.White.copy(alpha = .88f)).copy(lineHeight = 19.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Text(L("Ver colección", "See collection"), style = ts(13, FontWeight.Bold, Color.Black),
                    modifier = Modifier.padding(top = 14.dp).background(Color.White, RoundedCornerShape(99.dp)).padding(horizontal = 18.dp, vertical = 9.dp))
            }
            LazyRow(
                state = nav.memory.fila("$tab-" + r.key, rowTs.map { it.id }),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(rowTs, key = { _, t -> t.id }) { _, t ->
                    Column(Modifier.width(112.dp).tap({ nav.go(Screen.Detail(t.id)) })) {
                        PosterCard(t, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                        Text(t.title, style = ts(12, FontWeight.Bold, Color.White.copy(alpha = .9f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

/* ---------------- banner de colección (igual al de la web y la TV) ---------------- */

@Composable
fun CollBanner(r: RowSpec, nav: Nav) {
    val c = r.coll ?: return
    val ps = r.titles.filter { it.poster.isNotBlank() }
    val bg = Color(0xFF15100F)
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.padding(top = 24.dp, start = 18.dp, end = 18.dp).fillMaxWidth().height(158.dp).tap({ nav.go(Screen.Collection(c.id)) }, .98f).clip(shape)) {
        // resplandor de color sacado de la imagen (como el desenfoque de color de la web)
        val tint = rememberTint(c.image.ifBlank { ps.firstOrNull()?.poster ?: "" })
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, .45f to bg, 1f to tint.copy(alpha = .75f)))) {
            if (c.image.isNotBlank()) {
                Img(c.image, Modifier.fillMaxSize(), alignment = Alignment.CenterEnd)
            } else if (ps.isNotEmpty()) {
                // muro de pósters inclinado a la derecha; las filas se deslizan solas, una para cada lado
                val k = if (ps.size >= 4) (ps.size + 1) / 2 else ps.size
                val r1 = ps.take(k); val r2 = if (ps.size >= 4) ps.drop(k) else ps
                fun fill(a: List<Title>): List<Title> { val o = mutableListOf<Title>(); while (o.size < 7) o += a; return o.take(7) }
                val setPx = with(LocalDensity.current) { (7 * (70 + 10)).dp.toPx() }
                val inf = rememberInfiniteTransition(label = "coll")
                val f1 by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(70000, easing = LinearEasing)), label = "c1")
                val f2 by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(85000, easing = LinearEasing)), label = "c2")
                Column(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.7f).graphicsLayer { rotationZ = -9f; scaleX = 1.3f; scaleY = 1.3f; translationX = 40f }
                        .wrapContentSize(Alignment.CenterStart, unbounded = true),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(Modifier.graphicsLayer { translationX = -f1 * setPx }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val l = fill(r1); (l + l).forEach { t -> Img(t.poster, Modifier.width(70.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(7.dp)), crossfade = false) }
                    }
                    Row(Modifier.padding(start = 36.dp).graphicsLayer { translationX = -(1f - f2) * setPx }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val l = fill(r2); (l + l).forEach { t -> Img(t.poster, Modifier.width(70.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(7.dp)), crossfade = false) }
                    }
                }
            }
            // difuminado del lado izquierdo, donde va el texto
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, .30f to bg.copy(alpha = .96f), .46f to bg.copy(alpha = .78f), .62f to bg.copy(alpha = .38f), .80f to bg.copy(alpha = .08f), 1f to Color.Transparent)))
            Column(Modifier.align(Alignment.CenterStart).padding(start = 20.dp).fillMaxWidth(.56f)) {
                Text(L("COLECCIÓN", "COLLECTION"), style = ts(9.5f, FontWeight.Bold, C.accent).copy(letterSpacing = 2.sp))
                Text(c.name, style = ts(21, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(11, color = Color.White.copy(alpha = .75f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                Text(
                    L("Ver colección", "See collection"), style = ts(11.5f, FontWeight.Bold, Color.Black),
                    modifier = Modifier.padding(top = 10.dp).background(Color.White, RoundedCornerShape(99.dp)).padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

/* ---------------- estados vacíos ---------------- */

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { StarWait() }
}

@Composable
fun Empty(msg: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(if (Store.offline) L("Sin conexión a internet. Revisá tu red.", "No internet connection. Check your network.") else msg, style = ts(17, color = C.fg2).copy(textAlign = TextAlign.Center))
    }
}
