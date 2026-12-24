package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   La ficha de un título: la foto a la derecha fundida en su propio color, y abajo los capítulos en cuadrícula.
   ====================================================================== */

/** Foto que se funde con el fondo por la izquierda y por abajo. */
@Composable
internal fun BoxScope.FotoFundida(url: String, base: () -> Color, m: Modifier = Modifier, encima: @Composable BoxScope.() -> Unit = {}) = Box(m.align(Alignment.TopEnd).size(830.dp, 467.dp)) {
    if (url.isNotBlank()) Img(url, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.56f))
    encima()
    Box(Modifier.fillMaxSize().drawWithCache {
        val b = base(); fun a(x: Float) = b.copy(alpha = x)
        val izq = Brush.horizontalGradient(0f to a(1f), .03f to a(1f), .2f to a(.78f), .4f to a(.24f), .56f to a(0f), 1f to a(0f))
        val abajo = Brush.verticalGradient(.42f to a(0f), .6f to a(.16f), .78f to a(.56f), .92f to a(.92f), 1f to a(1f))
        onDrawBehind { drawRect(izq, size = Size(size.width * .57f, size.height)); drawRect(abajo) }
    })
}

/** Cuadrícula que arma solo los renglones que están cerca de [fila]. */
@Composable
internal fun Cuadricula(n: Int, cols: Int, ancho: Dp, sep: Dp, paso: Dp, fila: Int, celda: @Composable (Int) -> Unit) {
    if (n <= 0) return
    for (r in (fila - 2).coerceAtLeast(0)..(fila + 3).coerceAtMost((n - 1) / cols)) for (k in 0 until cols) { val i = r * cols + k; if (i < n) key(i) { Box(Modifier.offset((ancho + sep) * k, paso * r).width(ancho)) { celda(i) } } }
}

/** Mueve el elegido dentro de una cuadrícula. Devuelve null si se sale por arriba o por la izquierda, y el mismo número si no hay a dónde ir. */
internal fun pasoCuadricula(i: Int, n: Int, cols: Int, k: Key): Int? = when (k) {
    Key.DirectionRight -> if (i % cols < cols - 1 && i < n - 1) i + 1 else i
    Key.DirectionLeft -> if (i % cols > 0) i - 1 else null
    Key.DirectionDown -> if (i / cols < (n - 1) / cols) (i + cols).coerceAtMost(n - 1) else i
    Key.DirectionUp -> if (i >= cols) i - cols else null
    else -> i
}

/** Póster de cuadrícula: crece apenas y lleva el aro. */
@Composable
internal fun PosterQuieto(c: Carta, foco: Boolean, w: Dp, h: Dp) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "pq")
    Box(Modifier.size(w, h).graphicsLayer { val z = 1f + .045f * f; scaleX = z; scaleY = z }.aro(8.dp) { f }) { FotoPoster(c, Modifier.fillMaxSize()) }
}

private const val Y_PEST = 440f
private const val COLS = 4

@Composable
fun FichaScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Empty(L("Este título ya no está disponible.", "This title is no longer available.")); return }
    val viva = LocalViva.current; val scope = rememberCoroutineScope(); val mem = nav.memory.focus
    LaunchedEffect(id) { Store.trackView(id) }
    val base by animateColorAsState(rememberTono(t.tvBg).color(), tween(420), label = "base")

    val prog = Store.progress.firstOrNull { it.titleId == id }; val tg = Store.playTarget(t)
    val temps = remember(t) { t.seasons.filter { it.episodes.isNotEmpty() }.sortedBy { it.number } }
    val extras = remember(t) { t.extras + t.seasons.flatMap { it.extras } }
    val sug = remember(t, Store.titles) { Store.published().filter { o -> o.id != t.id && o.genres.any { it in t.genres } }.sortedWith(compareByDescending<Title> { o -> o.genres.count { it in t.genres } }.thenBy { it.isSoon }).take(21).map { poster(it, nav) } }
    val pest = remember(t, sug) { buildList {
        if (temps.isNotEmpty()) add("ep" to L("Episodios", "Episodes")); if (extras.isNotEmpty()) add("ex" to "Extras")
        if (sug.isNotEmpty()) add("su" to L("Sugeridos", "Suggested")); if (t.cast.isNotEmpty()) add("re" to L("Reparto", "Cast"))
    } }

    // botones, pestañas, temporadas y cuadrícula
    var zona by remember { mutableIntStateOf(mem["dzone-$id"]?.toIntOrNull() ?: 0) }
    var pi by remember { mutableIntStateOf(mem["dtab-$id"]?.toIntOrNull() ?: 0) }; pi = pi.coerceIn(0, pest.lastIndex.coerceAtLeast(0))
    val nTemp = tg?.season ?: prog?.season
    var ti by remember { mutableIntStateOf(mem["season-$id"]?.toIntOrNull() ?: temps.indexOfFirst { it.number == nTemp }.coerceAtLeast(0)) }; ti = ti.coerceIn(0, temps.lastIndex.coerceAtLeast(0))
    val que = pest.getOrNull(pi)?.first.orEmpty(); val temp = temps.getOrNull(ti)
    val eps = remember(temp) { temp?.episodes?.sortedBy { it.number }.orEmpty() }
    fun actual() = if (que == "ep" && temp?.number == nTemp) eps.indexOfFirst { it.number == (tg?.episode ?: prog?.episode) }.coerceAtLeast(0) else 0
    var ci by remember { mutableIntStateOf(mem["dcel-$id"]?.toIntOrNull() ?: actual()) }
    val cols = if (que == "ep" || que == "ex") COLS else 7
    val n = when (que) { "ep" -> eps.size; "ex" -> extras.size; "su" -> sug.size; "re" -> t.cast.size; else -> 0 }
    ci = ci.coerceIn(0, (n - 1).coerceAtLeast(0))
    val hayTemps = que == "ep" && temps.size > 1
    var bi by remember { mutableIntStateOf(0) }
    val act = mainAction(t, nav) {}; val enLista = t.id in Store.myList
    val btns = buildList {
        add(Triple(act.label, if (act.play) Ic.play else null) { act.run() })
        if (!t.isSoon && Store.canRestart(t, tg)) add(Triple(L("Desde el principio", "Start over"), Ic.replay as ImageVector?) { nav.play(t, tg!!.url, tg.season, tg.episode, restart = true) })
        add(Triple(if (enLista) L("En mi lista", "In my list") else L("Mi lista", "My List"), (if (enLista) Ic.check else Ic.heart) as ImageVector?) { if (Store.session == null) nav.go(Screen.Login()) else { scope.launch { Store.toggleList(t.id) }; Unit } })
        if (mediaFor(t.trailer) != null) add(Triple(L("Tráiler", "Trailer"), Ic.clapper as ImageVector?) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) })
    }
    fun ir(z: Int) { zona = z; mem["dzone-$id"] = "$z" }
    fun celda(i: Int) { ci = i; mem["dcel-$id"] = "$i" }
    fun tocar() {
        when (que) {
            "ep" -> eps[ci].let { e -> if (e.ready && !e.soon && !temp!!.soon && !t.isSoon) nav.play(t, e.url, temp.number, e.number) }
            "ex" -> nav.playExtra(t, extras[ci].url); "su" -> sug[ci].ok(); "re" -> nav.go(Screen.Person(t.cast[ci].name))
        }
    }
    val menu = LocalMenu.current; val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    BackHandler(enabled = viva && zona > 0) { ir(0) }

    val pasoY = when (que) { "ep" -> if (eps.any { it.description.isNotBlank() }) 262f else 198f; "ex" -> if (extras.any { it.description.isNotBlank() }) 262f else 198f; "su" -> 184f; else -> 158f }
    val yCel = Y_PEST + if (hayTemps) 100f else 54f
    val fila = ci / cols
    val sc by animateFloatAsState(if (zona == 0) 0f else if (zona < 3 || fila == 0) Y_PEST - 58f else yCel + fila * pasoY - 118f, PaginaDp, label = "sc")
    val entra = remember { Animatable(0f) }; LaunchedEffect(Unit) { entra.animateTo(1f, tween(900, 40, Suave)) }
    val lejos by animateFloatAsState(if (zona == 0) 1f else 0f, Pagina, label = "lejos")
    // el video de vista previa arranca si te quedás en la portada
    var video by remember { mutableStateOf(false) }
    LaunchedEffect(zona == 0, viva) { video = false; if (zona == 0 && viva) { delay(1800); video = true } }

    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(base) }.focusRequester(req).onKeyEvent { e ->
            if (!e.baja) return@onKeyEvent false
            val k = e.key
            if (k != Key.DirectionRight && k != Key.DirectionLeft && k != Key.DirectionUp && k != Key.DirectionDown && !e.esOk) return@onKeyEvent false
            when (zona) {
                0 -> when { k == Key.DirectionRight -> if (bi < btns.lastIndex) bi++; k == Key.DirectionLeft -> if (bi > 0) bi--; k == Key.DirectionDown -> if (n > 0) ir(3); e.esOk && !e.repite -> btns[bi.coerceAtMost(btns.lastIndex)].third() }
                1 -> when { k == Key.DirectionUp -> ir(0); k == Key.DirectionDown || e.esOk -> ir(if (hayTemps && !e.esOk) 2 else 3)
                    else -> { val d = pi + if (k == Key.DirectionRight) 1 else -1; if (d in pest.indices) { pi = d; mem["dtab-$id"] = "$d"; celda(0) } } }
                2 -> when { k == Key.DirectionUp -> ir(1); k == Key.DirectionDown || e.esOk -> ir(3)
                    else -> { val d = ti + if (k == Key.DirectionRight) 1 else -1; if (d in temps.indices) { ti = d; mem["season-$id"] = "$d"; celda(0) } } }
                else -> if (e.esOk) { if (!e.repite) tocar() } else { val d = pasoCuadricula(ci, n, cols, k); if (d != null) celda(d) else if (k == Key.DirectionUp) ir(if (hayTemps) 2 else 1) }
            }
            true
        }.focusable()
    ) {
        FotoFundida(t.tvBg, { base }, Modifier.graphicsLayer { alpha = mez(.14f, 1f, lejos); val z = 1.05f - .05f * entra.value; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(1f, 0f) }) { if (t.previewVideo.isNotBlank()) VideoPrevio(t.previewVideo, video) }
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = -sc.dp.toPx() }) {
            Box(Modifier.padding(start = PadX).height((Y_PEST - 38f).dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1f - entra.value) * 26.dp.toPx(); alpha = c1(lejos * 1.5f - .5f) }, contentAlignment = Alignment.BottomStart) {
                Column {
                    Logo(t.logo, t.title, 18_500f, 340f, 138f, 50)
                    Text(listOf(datosDe(t), if (t.formats.uhd4k) "4K" else "", if (t.formats.atmos) "Dolby Atmos" else "").filter { it.isNotBlank() }.joinToString(", "), style = ts(14.5f, color = Tenue), maxLines = 1, modifier = Modifier.padding(top = 13.dp))
                    if (t.description.isNotBlank()) Text(t.description, style = ts(15, color = Color.White).copy(lineHeight = 21.5.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp).width(436.dp))
                    Row(Modifier.padding(top = 19.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) { btns.forEachIndexed { i, b -> Boton(b.first, b.second, zona == 0 && i == bi) } }
                }
            }
            if (pest.isNotEmpty()) Tiras(pest.map { it.second }, pi, zona == 1, false, Modifier.offset(y = Y_PEST.dp))
            if (hayTemps) Tiras(temps.map { it.name.ifBlank { L("Temporada ${it.number}", "Season ${it.number}") } }, ti, zona == 2, true, Modifier.offset(y = (Y_PEST + 47f).dp))
            Box(Modifier.offset(PadX, yCel.dp)) {
                key(que, ti) {
                    val foco = if (zona == 3) ci else -1
                    when (que) {
                        "ep" -> Cuadricula(n, COLS, 207.dp, 12.dp, pasoY.dp, fila) { i -> val e = eps[i]
                            val pos = Store.getPos(t.id, temp!!.number, e.number); val medio = posResumable(pos); val visto = prog?.watched?.contains("${temp.number}-${e.number}") == true && !medio
                            val pronto = e.soon || temp.soon || t.isSoon; val min = if (medio) ((pos!!.second - pos.first + 59) / 60).coerceAtLeast(1) else 0
                            Capitulo(e.thumb, t.wide, "${e.number}. ${e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") }}",
                                listOf(e.duration, if (visto) L("visto", "watched") else if (medio) L("quedan $min min", "$min min left") else "").filter { it.isNotBlank() }.joinToString(", "), e.description,
                                if (medio) pos!!.first.toFloat() / pos.second else null, if (pronto) L("Próximamente", "Coming soon") else if (!e.ready) L("Todavía sin video", "No video yet") else "", e.ready && !pronto, i == foco) }
                        "ex" -> Cuadricula(n, COLS, 207.dp, 12.dp, pasoY.dp, fila) { i -> val x = extras[i]; Capitulo(x.thumb, t.bg, x.title.ifBlank { "Extra" }, x.duration, x.description, null, "", true, i == foco) }
                        "su" -> Cuadricula(n, 7, 111.dp, 14.5.dp, pasoY.dp, fila) { i -> PosterQuieto(sug[i], i == foco, 111.dp, 166.5.dp) }
                        "re" -> Cuadricula(n, 7, 111.dp, 14.5.dp, pasoY.dp, fila) { i -> Persona(t.cast[i], i == foco) }
                    }
                }
            }
        }
    }
}

/** Una tira de opciones: pestañas (con raya) o temporadas (en cajitas). La elegida siempre queda a la vista. */
@Composable
private fun Tiras(l: List<String>, at: Int, foco: Boolean, cajas: Boolean, m: Modifier) {
    val letra = ts(if (cajas) 14 else 17, FontWeight.Bold); val tm = rememberTextMeasurer(); val den = LocalDensity.current
    val pad = if (cajas) 15.dp else 13.dp; val sep = if (cajas) 7.dp else 4.dp; val alto = if (cajas) 32.dp else 36.dp
    val anchos = remember(l, den) { l.map { with(den) { tm.measure(it, letra).size.width.toDp() } + pad * 2 } }
    val xs = remember(anchos) { anchos.runningFold(0.dp) { a, w -> a + w + sep } }
    val corre by animateFloatAsState((xs[at] + anchos[at] - 700.dp).value.coerceIn(0f, (xs.last() - 864.dp).value.coerceAtLeast(0f)), PaginaDp, label = "corre")
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "foco")
    // la primera pestaña se alinea con el resto por la letra, no por la caja
    Row(m.graphicsLayer { translationX = (PadX - (if (cajas) 0.dp else pad) - corre.dp).toPx() }.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(sep)) {
        l.forEachIndexed { i, s ->
            val on = i == at
            Box(Modifier.size(anchos[i], alto).drawBehind {
                val r = CornerRadius(8.dp.toPx())
                if (cajas) { drawRoundRect(if (on) Color.White else Color.White.copy(alpha = .13f), cornerRadius = r)
                    if (on && f > .01f) { val g = 3.5.dp.toPx(); drawRoundRect(Color.White, Offset(-g, -g), Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(r.x + g), Stroke(2.dp.toPx()), alpha = f) }
                } else if (on) { if (f > .01f) drawRoundRect(Color.White, cornerRadius = r, alpha = f); if (f < .99f) drawRoundRect(Color.White, Offset(pad.toPx(), size.height - 3.dp.toPx()), Size(size.width - 2 * pad.toPx(), 2.5.dp.toPx()), CornerRadius(9f), alpha = 1f - f) }
            }, contentAlignment = Alignment.Center) { Text(s, style = letra.copy(color = if (on) (if (cajas || foco) Color(0xFF0A0A0A) else Color.White) else Color.White.copy(alpha = if (cajas) .92f else .6f)), maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun Capitulo(foto: String, deRepuesto: String, titulo: String, abajo: String, texto: String, frac: Float?, sello: String, listo: Boolean, foco: Boolean) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "cap")
    Column {
        Box(Modifier.size(207.dp, 116.5.dp).aro(8.dp) { f }) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Hueco)) {
                var mal by remember(foto) { mutableStateOf(false) }   // sin miniatura, la del título
                val f0 = if (mal || foto.isBlank()) deRepuesto else foto
                if (f0.isNotBlank()) Img(f0, Modifier.fillMaxSize().graphicsLayer { alpha = if (listo) 1f else .5f }) { mal = true }
                if (sello.isNotBlank()) Sello(sello)
                if (frac != null) Avance(frac)
            }
        }
        Text(titulo, style = ts(14, FontWeight.Bold, Color.White).copy(lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        if (abajo.isNotBlank()) Text(abajo, style = ts(12.5f, color = Color.White.copy(alpha = .64f)), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        if (texto.isNotBlank()) Text(texto, style = ts(12.5f, color = Color.White.copy(alpha = .78f)).copy(lineHeight = 17.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun Persona(c: CastMember, foco: Boolean) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "per")
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(92.dp).graphicsLayer { val z = 1f + .06f * f; scaleX = z; scaleY = z }.aro(46.dp) { f }) { CaraDe(c, 30) }
        Text(c.name, style = ts(13.5f, FontWeight.Bold, Color.White.copy(alpha = .8f + .2f * f)).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        if (c.role.isNotBlank()) Text(c.role, style = ts(12.5f, color = Color.White.copy(alpha = .62f)).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CaraDe(c: CastMember, letra: Int) = Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
    Text(c.name.split(" ").mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = ts(letra, FontWeight.Bold, Color.White))
    if (c.photo.isNotBlank()) Img(c.photo, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
}
