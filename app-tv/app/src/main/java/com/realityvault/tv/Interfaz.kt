package com.realityvault.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/* ======================================================================
   Piezas compartidas: qué filas tiene el inicio, el botón principal, los datos de un título.
   ====================================================================== */


/* ---------------- piezas ---------------- */

/** "2003, 5 temporadas, Reality" */
fun metaPlain(t: Title): String = listOfNotNull(
    t.year.takeIf { it.isNotBlank() }?.let { if (t.yearEnd.isNotBlank()) "$it – ${t.yearEnd}" else it },
    if (t.isSerie) t.seasons.size.takeIf { it > 0 }?.let { n -> L("$n temporada", "$n season") + if (n == 1) "" else "s" } else t.duration.ifBlank { null },
    t.genres.take(2).joinToString(", ").ifBlank { null }
).joinToString(", ")

/** Texto y acción del botón principal de un título. */
class MainAction(val label: String, val play: Boolean, val run: () -> Unit)

fun mainAction(t: Title, nav: Nav, onNothing: () -> Unit): MainAction {
    val tg = Store.playTarget(t)
    return when {
        t.isSoon -> MainAction(L("Próximamente", "Coming soon") + if (t.releaseDate.isNotBlank()) ", ${t.releaseDate}" else "", false, onNothing)
        tg != null -> MainAction(tg.label, true) { nav.play(t, tg.url, tg.season, tg.episode) }
        else -> MainAction(L("No disponible por ahora", "Not available right now"), false, onNothing)
    }
}

@Composable
fun SeenBar(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).background(Color.White.copy(alpha = .32f), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(frac.coerceIn(.02f, 1f)).fillMaxHeight().background(Color.White, RoundedCornerShape(2.dp)))
    }
}

/* ---------------- inicio ---------------- */

class RowSpec(val key: String, val title: String, val kind: String, val titles: List<Title>, val feat: List<Pair<Title, FeatItem>> = emptyList(), val coll: Coll? = null, val colls: List<Coll> = emptyList())

fun homeRows(): List<RowSpec> {
    val pub = Store.published()
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "cont", cont)
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.isNotEmpty()) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rows += RowSpec("new", L("Novedades", "New releases"), "wide", newest)
    // con tres colecciones o más van en su propia fila; con una o dos, cada una se muestra abierta
    val colls = Store.colls.map { c -> c to c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } } }.filter { it.second.isNotEmpty() }
    val tiles = colls.filter { !it.first.full }
    if (tiles.size > 2) rows += RowSpec("colls", L("Colecciones", "Collections"), "colls", emptyList(), colls = tiles.map { it.first })
    else tiles.forEach { (c, l) -> rows += RowSpec("c-" + c.id, c.name, "coll", l, coll = c) }
    val rec = Store.recommendedTitles()
    if (rec.size >= 3) rows += RowSpec("rec", if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you"), "wide", rec)
    val list = Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    if (list.isNotEmpty()) rows += RowSpec("list", L("Mi lista", "My List"), "wide", list)
    val rest = mutableListOf<RowSpec>()
    val series = pub.filter { it.isSerie }; if (series.isNotEmpty()) rest += RowSpec("series", "Series", "wide", series)
    val movies = pub.filter { !it.isSerie }; if (movies.isNotEmpty()) rest += RowSpec("movies", L("Películas", "Movies"), "wide", movies)
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rest += RowSpec("feat", L("Destacados", "Featured"), "wide", feat)
    pub.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rest += RowSpec("g-$g", g, "wide", l) }
    // las filas destacadas y las colecciones "de borde a borde" del panel se reparten entre las demás, igual que en la web
    val specials = Store.featRows.mapNotNull { r ->
        val its = r.items.mapNotNull { i -> pub.firstOrNull { it.id == i.titleId }?.let { it to i } }
        if (its.isEmpty()) null else RowSpec("f-" + r.id, r.title, "feat", emptyList(), its)
    } + colls.filter { it.first.full }.map { (c, l) -> RowSpec("c-" + c.id, c.name, "coll", l, coll = c) }
    return rows + mixSpecials(rest, specials)
}

/** Logo grande del título, o su nombre. */
@Composable
fun BigMark(t: Title, maxW: Dp, maxH: Dp, size: Int) {
    // si el logo no carga, va el nombre
    var bad by remember(t.logo) { mutableStateOf(false) }
    if (t.logo.isNotBlank() && !bad) Img(t.logo, Modifier.width(maxW).height(maxH), scale = ContentScale.Fit, alignment = Alignment.BottomStart, crossfade = false) { bad = true }
    else Text(t.title, style = td(size), maxLines = 2, overflow = TextOverflow.Ellipsis)
}
