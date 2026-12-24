package com.realityvault.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.transform.Transformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/* ======================================================================
   Piezas de la interfaz: cómo se mueve todo, el color que sale de cada foto, los logos,
   el aro del elegido y el menú de arriba.
   Solo se animan posición, tamaño dibujado y transparencia: nada se vuelve a medir
   mientras se mueve, así corre parejo en cualquier tele.
   ====================================================================== */

/** De una parte de la pantalla a otra. El último número es cuándo se da por quieto: chico, para que no pegue un saltito al llegar. */
internal val Pagina: AnimationSpec<Float> = spring(1f, 130f, .0004f)
internal val PaginaDp: AnimationSpec<Float> = spring(1f, 130f, .2f)
/** De una tarjeta a la de al lado. */
internal val Corre: AnimationSpec<Float> = spring(1f, 230f, .0015f)
/** Lo que se prende y se apaga al pasar. */
internal val Toque: AnimationSpec<Float> = spring(1f, 700f, .004f)
internal val Suave = CubicBezierEasing(.16f, 1f, .3f, 1f)
internal val Tenue = Color.White.copy(alpha = .74f)
internal val Hueco = Color(0xFF1B1B20)
internal fun c1(x: Float) = x.coerceIn(0f, 1f)
internal fun mez(a: Float, b: Float, k: Float) = a + (b - a) * k

internal val KeyEvent.baja get() = type == KeyEventType.KeyDown
internal val KeyEvent.esOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
/** Se está manteniendo apretada. */
internal val KeyEvent.repite get() = nativeKeyEvent.repeatCount > 0

/** false mientras una pantalla se está yendo: ya no tiene que atender el botón Atrás ni tocar el menú. */
val LocalViva = compositionLocalOf { true }

/** Entra junto con la estrella de la intro (y después no molesta). */
internal fun GraphicsLayerScope.sube(por: Dp) { val q = 1f - Suave.transform(c1(Intro.open * 1.9f - .9f)); if (q > 0f && !Intro.done) translationY += q * por.toPx() }

/* ---------------- el color de cada foto ---------------- */

/** Tono, fuerza y si es una foto clara del lado donde va el texto. */
class Tono(val h: Float, val s: Float, val clara: Boolean) {
    fun color(l: Float = .085f) = if (s <= 0f) Color.hsl(240f, .05f, l) else Color.hsl(h, s, l)
}
private val SinTono = Tono(0f, 0f, false)
private val tonos = HashMap<String, Tono>()

/** El color que manda en la foto. La piel pesa menos: si no, todo termina marrón. */
private fun calcula(b: Bitmap): Tono {
    val n = 48; val px = IntArray(n * n)
    Bitmap.createScaledBitmap(b, n, n, true).getPixels(px, 0, n, 0, 0, n, n)
    val w = FloatArray(24); val hh = FloatArray(24); val ss = FloatArray(24); val hsv = FloatArray(3); var luz = 0f; var cant = 0
    px.forEachIndexed { i, p ->
        android.graphics.Color.colorToHSV(p, hsv)
        val x = i % n; val y = i / n
        if (x < n / 2 && y in n * 3 / 10..n * 8 / 10) { luz += ((p shr 16) and 255) * .3f + ((p shr 8) and 255) * .59f + (p and 255) * .11f; cant++ }
        val dl = hsv[1] * hsv[2]
        if (dl >= .1f) { val k = (hsv[0] / 15f).toInt() % 24; val q = dl * dl * if (hsv[0] in 8f..45f && hsv[1] < .62f) .35f else 1f; w[k] += q; hh[k] += hsv[0] * q; ss[k] += hsv[1] * q }
    }
    val clara = luz / cant > 150f
    val k = (0 until 24).maxByOrNull { w[it] + (w[(it + 23) % 24] + w[(it + 1) % 24]) / 2 } ?: 0
    if (w[k] <= 0f) return Tono(0f, 0f, clara)
    val h = hh[k] / w[k]
    return Tono(if (h > 44f && h < 68f) 44f else h, (ss[k] / w[k] * .9f).coerceIn(.4f, .58f), clara)
}

suspend fun tonoDe(ctx: Context, url: String): Tono? {
    if (url.isBlank()) return SinTono
    tonos[url]?.let { return it }
    val r = runCatching { ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(imgUrl(url)).size(64).allowHardware(false).build()) }.getOrNull()
    val b = (r?.drawable as? BitmapDrawable)?.bitmap ?: return null
    return withContext(Dispatchers.Default) { calcula(b) }.also { tonos[url] = it }
}

@Composable
fun rememberTono(url: String): Tono {
    val ctx = LocalContext.current
    var t by remember(url) { mutableStateOf(tonos[url]) }
    LaunchedEffect(url) { if (t == null) tonoDe(ctx, url)?.let { t = it } }
    return t ?: SinTono
}

/** Versión más viva del mismo color, para el reproductor y los canales. */
@Composable
fun rememberTint(url: String): Color = rememberTono(url).let { if (it.s <= 0f) Color.hsl(240f, .12f, .3f) else Color.hsl(it.h, it.s, .3f) }

/* ---------------- logos ---------------- */

private val razones = HashMap<String, Float>()

/**
 * Logo del título, o su nombre. Todos ocupan más o menos la misma superficie ([area], en dp²): uno alargado y uno
 * cuadrado pesan igual a la vista. [fino]: con cuánto detalle se carga (1 si después se va a dibujar más chico).
 */
@Composable
fun Logo(url: String, nombre: String, area: Float, maxW: Float, maxH: Float, letra: Int, k: Float = 1f, abajo: Alignment = Alignment.BottomStart, fino: Float = 1.3f) {
    var mal by remember(url) { mutableStateOf(false) }
    if (url.isBlank() || mal) {
        Text(nombre, style = td(letra * (if (nombre.length > 34) .72f else if (nombre.length > 20) .86f else 1f) * k), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = (maxW * 1.3f).dp))
        return
    }
    val ctx = LocalContext.current; val den = LocalDensity.current.density
    var ar by remember(url) { mutableFloatStateOf(razones[url] ?: 2.4f) }
    var w = sqrt(area * ar) * k; var h = w / ar
    if (w > maxW * k) { h *= maxW * k / w; w = maxW * k }
    if (h > maxH * k) { w *= maxH * k / h; h = maxH * k }
    AsyncImage(
        remember(url) { ImageRequest.Builder(ctx).data(imgUrl(url)).size((maxW * den * fino).toInt(), (maxH * den * fino).toInt()).crossfade(160).build() }, null,
        Modifier.size(w.dp, h.dp), contentScale = ContentScale.Fit, alignment = abajo, onError = { mal = true },
        onSuccess = { val s = it.painter.intrinsicSize; if (s.width > 0f && s.height > 0f) { val q = s.width / s.height; razones[url] = q; ar = q } }
    )
}

/* ---------------- botones y foco ---------------- */

/** Aro blanco del elegido, separado de la foto. [ancho] (en píxeles) si la tarjeta se está abriendo. */
internal fun Modifier.aro(r: Dp, ancho: (DrawScope.() -> Float)? = null, f: () -> Float) = drawWithContent {
    drawContent()
    val a = f(); if (a <= .01f) return@drawWithContent
    val w = 2.5.dp.toPx(); val g = 4.5.dp.toPx() - w / 2
    drawRoundRect(Color.White, Offset(-g, -g), Size((ancho?.invoke(this) ?: size.width) + 2 * g, size.height + 2 * g), CornerRadius(r.toPx() + g), Stroke(w), alpha = c1(a))
}

@Composable
internal fun Boton(texto: String, icono: ImageVector?, foco: Boolean) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "b")
    val letra = lerp(Color.White, Color(0xFF0A0A0A), c1(f))
    Row(
        Modifier.height(41.dp).graphicsLayer { val z = 1f + .05f * f; scaleX = z; scaleY = z }
            .drawBehind { drawRoundRect(lerp(Color.White.copy(alpha = .17f), Color.White, c1(f)), cornerRadius = CornerRadius(9.5.dp.toPx())) }.padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icono != null) { Icon(icono, null, tint = letra, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(8.dp)) }
        Text(texto, style = ts(15, FontWeight.Bold, letra), maxLines = 1)
    }
}

/** Etiqueta chica sobre una foto. */
@Composable
internal fun BoxScope.Sello(texto: String, vivo: Boolean = false) = Text(
    texto, style = ts(11.5f, FontWeight.Bold, Color.White), maxLines = 1,
    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(if (vivo) Rosa else Color.Black.copy(alpha = .72f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
)
internal val Rosa = Color(0xFFFF2E93)

@Composable
internal fun BoxScope.Avance(frac: Float) = Box(Modifier.align(Alignment.BottomCenter).padding(7.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .34f), CircleShape)) {
    Box(Modifier.fillMaxWidth(frac.coerceIn(.02f, 1f)).fillMaxHeight().background(Color.White, CircleShape))
}

/* ---------------- menú de arriba ---------------- */

fun secciones(): List<Pair<Screen, String>> = listOf(Screen.Home to L("Inicio", "Home"), Screen.Series to "Series", Screen.Movies to L("Películas", "Movies"), Screen.Live to L("En vivo", "Live"), Screen.MyList to L("Mi lista", "My List"), Screen.Search to L("Buscar", "Search"), Screen.Account to "")

/** El menú está siempre en el mismo lugar, por encima de las pantallas; cada una le dice cuándo esconderse y le pasa las teclas mientras está abierto. */
class Menu {
    var abierto by mutableStateOf(false)
    var at by mutableIntStateOf(0)
    var oculto by mutableStateOf(false)
    /** Lo que se ve a través del vidrio, ya desenfocado. */
    var vidrio by mutableStateOf<(DrawScope.(Offset) -> Unit)?>(null)
    /** Cambia cuando una ventana de encima se cierra: la pantalla vuelve a tomar el control. */
    var foco by mutableIntStateOf(0)

    fun abrir(nav: Nav) { at = secciones().indexOfFirst { it.first == nav.top }.coerceAtLeast(0); oculto = false; abierto = true }
    fun tecla(e: KeyEvent, nav: Nav): Boolean {
        if (!e.baja) return false
        when {
            e.key == Key.DirectionRight -> if (at < 6) at++
            e.key == Key.DirectionLeft -> if (at > 0) at--
            e.key == Key.DirectionDown || e.key == Key.Menu -> abierto = false
            e.key == Key.DirectionUp -> {}
            e.esOk -> if (!e.repite) { val s = secciones()[at].first; abierto = false; if (s != nav.top) nav.section(s) }
            else -> return false
        }
        return true
    }
}
val LocalMenu = staticCompositionLocalOf { Menu() }

@Composable
fun MenuArriba(nav: Nav) {
    val m = LocalMenu.current; val items = secciones(); val aqui = items.indexOfFirst { it.first == nav.top }
    val ve by animateFloatAsState(if (aqui >= 0 && !m.oculto) 1f else 0f, Pagina, label = "ve")
    val ab by animateFloatAsState(if (m.abierto && m.at < 6) 1f else 0f, Toque, label = "ab")
    BackHandler(enabled = m.abierto) { m.abierto = false }
    val letra = ts(13.5f, FontWeight.Bold); val tm = rememberTextMeasurer(); val den = LocalDensity.current
    val anchos = remember(I18n.en, den) { items.dropLast(1).map { tm.measure(it.second, letra).size.width + with(den) { 32.dp.roundToPx() } } }
    val xs = remember(anchos) { anchos.runningFold(0) { a, w -> a + w } }
    // la marca se desliza de una sección a otra
    val marca = if (m.abierto && m.at < 6) m.at else aqui.takeIf { it in 0..5 } ?: -1
    val mx = remember { Animatable(-1f) }; val mw = remember { Animatable(0f) }
    LaunchedEffect(marca, anchos) {
        if (marca < 0) return@LaunchedEffect
        val x = xs[marca].toFloat(); val w = anchos[marca].toFloat()
        if (mx.value < 0f) { mx.snapTo(x); mw.snapTo(w) } else { launch { mw.animateTo(w, spring(1f, 420f, .5f)) }; mx.animateTo(x, spring(1f, 420f, .5f)) }
    }
    val hay by animateFloatAsState(if (marca >= 0) 1f else 0f, Toque, label = "hay")
    var lugar by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxWidth().height(82.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = -(1f - ve) * 76.dp.toPx(); alpha = c1(ve * 1.4f - .4f); sube((-30).dp) }) {
        // durante la intro el logo todavía está viajando hasta acá
        val lm = Modifier.padding(start = PadX, top = 30.dp).height(19.dp).width(130.dp).graphicsLayer { alpha = if (Intro.done) 1f else 0f }
        if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, lm, scale = ContentScale.Fit, alignment = Alignment.CenterStart, crossfade = false)
        else androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), null, lm, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 20.5.dp).height(38.dp).onGloballyPositioned { if (ve > .99f) lugar = it.positionInRoot() }.clip(CircleShape)
                .drawBehind {
                    val v = m.vidrio
                    if (v != null) { v(lugar); drawRect(Color(0xFF0C0C10), alpha = .4f) } else drawRect(Color.White, alpha = .1f)
                }.border(.75.dp, Color.White.copy(alpha = .16f), CircleShape).padding(3.dp)
        ) {
            Row(Modifier.drawBehind {
                if (hay > .01f && mx.value >= 0f) drawRoundRect(lerp(Color.White.copy(alpha = .2f), Color.White, c1(ab)), Offset(mx.value, 0f), Size(mw.value, size.height), CornerRadius(size.height), alpha = hay)
            }) {
                items.dropLast(1).forEachIndexed { i, (_, n) ->
                    Box(Modifier.size(with(den) { anchos[i].toDp() }, 32.dp), contentAlignment = Alignment.Center) {
                        Text(n, style = letra.copy(color = if (m.abierto && i == m.at) Color(0xFF0A0A0A) else Color.White.copy(alpha = if (i == aqui) 1f else .84f)), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        val yo by animateFloatAsState(if (m.abierto && m.at == 6) 1f else 0f, Toque, label = "yo")
        Box(Modifier.align(Alignment.TopEnd).padding(end = PadX, top = 24.5.dp).graphicsLayer { val z = 1f + .16f * yo; scaleX = z; scaleY = z }.aro(15.dp) { maxOf(yo, if (aqui == 6 && !m.abierto) .5f else 0f) }) { ProfileAvatar(Store.profile, 30.dp) }
    }
}

/* ---------------- vidrio ---------------- */

/** La foto tal como se ve en el banner, chiquita y desenfocada: es lo que se ve a través del menú. */
private class VidrioT(private val m: Marco?) : Transformation {
    override val cacheKey = "vidrio-$m-v2"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap {
        val w = 240; val h = 135; val src = if (input.config == Bitmap.Config.HARDWARE) input.copy(Bitmap.Config.ARGB_8888, false) else input
        val foto = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(foto)
        val r = encuadre(m ?: Marco(50f, 0f, 1f, src.width / src.height.toFloat()), w.toFloat(), h.toFloat())
        c.drawBitmap(src, null, android.graphics.RectF(r[0], r[1], r[0] + r[2], r[1] + r[3]), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        val out = Blur.up(Blur.pyramid(foto, 3), 1, w, h)
        val fin = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(fin).drawBitmap(out, 0f, 0f, android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(1.5f) }) })
        return fin
    }
}

/** Dónde va una foto encuadrada desde el panel dentro de un cuadro de w×h: x, y, ancho y alto. Igual que en la web. */
internal fun encuadre(m: Marco, w: Float, h: Float): FloatArray { val bw = maxOf(w, h * m.ar) * m.z; val bh = bw / m.ar; return floatArrayOf((w - bw) * m.x / 100f, (h - bh) * m.y / 100f, bw, bh) }

@Composable
internal fun rememberVidrio(url: String, m: Marco?): ImageBitmap? {
    val ctx = LocalContext.current
    val b by produceState<ImageBitmap?>(null, url, m) {
        if (url.isBlank()) return@produceState
        val r = runCatching { ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(imgUrl(url)).size(480, 270).allowHardware(false).transformations(VidrioT(m)).build()) }.getOrNull()
        value = (r?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
    }
    return b
}
