package com.realityvault.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.Coil
import coil.ImageLoader
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Dibuja las pantallas de la tele en la compu, manejándolas con las teclas del control, y guarda un PNG de cada paso.
 * Uso: RV_FOTOS=/carpeta/con/fotos RV_SALIDA=/tmp/tele gradle :app:testDebugUnitTest
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-w960dp-h540dp-land-television-xhdpi", shadows = [SinVideo::class])
class PantallasTest {
    // modo control remoto, antes de abrir la app (en modo táctil nada toma el foco)
    @get:Rule(order = 0) val control = object : org.junit.rules.ExternalResource() {
        override fun before() { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private val fotos = System.getProperty("rv.fotos").orEmpty()
    private val out = File(System.getProperty("rv.salida").orEmpty().ifBlank { "build/pantallas" }).apply { mkdirs() }
    private lateinit var nav: Nav
    private var n = 0
    private var video by mutableStateOf(false)
    private var vuelta by mutableIntStateOf(0)
    private val ancho = System.getenv("RV_ANCHO")?.toInt() ?: 1280   // de los videos
    private var lento = 0   // cuánto tarda cada foto en llegar (ms): de esto a el doble
    private var ff: java.io.OutputStream? = null
    private var buf: Bitmap? = null
    private var entero: Bitmap? = null; private var cuadros = 0

    /** Avanza el reloj cuadro a cuadro y manda cada cuadro a ffmpeg (30 por segundo). */
    private fun roll(ms: Int) {
        repeat(ms * 30 / 1000) {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofNanos(33_333_333)); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(33)
            rule.runOnUiThread {
                val v = rule.activity.window.decorView; val b = buf ?: Bitmap.createBitmap(ancho, ancho * 9 / 16, Bitmap.Config.ARGB_8888).also { buf = it }
                // se dibuja con las mismas capas que usa la tele (v.draw a secas recorta lo que está a medio aparecer)
                val e = entero ?: Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { entero = it }
                if (++cuadros % 12 == 0) System.gc()   // las capas de cada cuadro quedan en memoria hasta que pasa el recolector
                android.view.PixelCopy.request(rule.activity.window, e, {}, android.os.Handler(android.os.Looper.getMainLooper()))
                Canvas(b).drawBitmap(e, null, android.graphics.Rect(0, 0, b.width, b.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                b.compress(Bitmap.CompressFormat.JPEG, 94, ff!!)
            }
        }
    }
    private fun press(k: Char, ms: Int = 620) {
        rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes[k]!!)); rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codes[k]!!)) }
        roll(ms)
    }
    private fun grabar(name: String, intro: Boolean = false, f: () -> Unit) {
        video = true
        if (intro) { Intro.open = 0f; Intro.done = false; rule.runOnUiThread { nav.stack.clear(); nav.stack.add(Screen.Splash); vuelta++ } }
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "image2pipe", "-framerate", "30", "-c:v", "mjpeg", "-i", "-", "-c:v", "libx264", "-crf", "18", "-preset", "veryfast", "-pix_fmt", "yuv420p", "$out/$name.mp4").redirectErrorStream(true).start()
        ff = java.io.BufferedOutputStream(p.outputStream, 1 shl 20); f(); ff!!.close(); println(p.inputStream.bufferedReader().readText()); p.waitFor()
    }
    /** Abre la app desde cero, con la intro. */
    @Test fun videoIntro() = grabar("intro", true) { roll(200); roll(2300); press('R', 1200) }
    @Test fun video1() = grabar("inicio") {
        Assume.assumeTrue(real)
        roll(1200); press('R', 1500); press('R', 1300); press('D', 1100); press('R', 500); press('R', 700); press('D', 800); press('R', 450); press('R', 700); press('D', 700); press('D', 1100); press('R', 800)
        press('R', 330); press('R', 330); press('R', 900); press('B', 1300); press('U', 700); press('R', 400); press('O', 1700); press('D', 900); press('R', 900)
    }
    /** La barra de arriba con las fotos tardando, como en una tele de verdad: moverse por el menú, cambiar de sección, pasar banners, entrar y volver. */
    @Test fun videoBarra() { lento = 450; grabar("barra", true) {
        Assume.assumeTrue(real)
        roll(3400); press('R', 1300); press('U', 500); press('R', 330); press('R', 330); press('L', 330); press('O', 1700); press('U', 420); press('R', 420); press('O', 1700); press('U', 420); press('L', 260); press('L', 420); press('O', 1700)
        press('D', 900); press('U', 1000); press('O', 1200); press('B', 1500)
    } }
    /** La ficha de una serie y la de una película: portada, capítulos, temporadas, extras, sugeridos, reparto y volver. */
    @Test fun videoFicha() { lento = System.getenv("RV_LENTO")?.toInt() ?: 0; grabar("ficha") {
        Assume.assumeTrue(real)
        roll(900); press('R', 1500); rule.runOnUiThread { nav.go(Screen.Detail(id("The Simple Life"))) }; roll(2000); press('R', 520); press('R', 520); press('L', 330); press('L', 700); press('D', 1700); press('R', 1100); press('R', 1500); press('U', 700); press('R', 1300); press('D', 1000); press('R', 1100)
        press('D', 1100); press('D', 1300); press('R', 1000); press('R', 1300); press('D', 1000); press('B', 1300); press('B', 800)
        rule.runOnUiThread { nav.go(Screen.Detail(id("Zola"))) }; roll(1700); press('R', 600); press('L', 500); press('D', 1500); press('R', 1500); press('B', 1200)
    } }
    /** Las temporadas: de una en una, dos rápido, volver y bajar en el medio. */
    @Test fun videoTemporadas() { grabar("temporadas") {
        Assume.assumeTrue(real); rule.runOnUiThread { nav.go(Screen.Detail(Store.titles.first { it.title == "The Simple Life" }.id)) }
        roll(900); press('D', 700); press('U', 500); press('R', 700); press('R', 100); press('R', 700); press('L', 600); press('R', 60); press('D', 700)
        // muchas, y con nombres propios
        rule.runOnUiThread {
            val t = Store.titles.first { it.title == "The Simple Life" }; val m = t.seasons.first()
            Store.titles = Store.titles.map { if (it.id != t.id) it else t.copy(seasons = List(22) { i -> m.copy(number = i + 1, name = when (i) { 2 -> "Especiales"; 4 -> "Temporada 5"; 6 -> "Reencuentro"; else -> "" }) }) }
            nav.memory.focus.keys.filter { it.startsWith("ficha-") }.forEach { nav.memory.focus.remove(it) }; vuelta++
        }
        roll(700); press('D', 600); press('U', 400); repeat(7) { press('R', 520) }; repeat(3) { press('L', 300) }; repeat(17) { press('R', 130) }; roll(700); repeat(20) { press('L', 90) }; roll(600)
    } }
    /** Lo nuevo de corrido: la barra de arriba, cambiar de sección, y el detalle de una serie y de una película. */
    @Test fun videoNuevo() { grabar("nuevo") {
        Assume.assumeTrue(real)
        rule.runOnUiThread { Store.top10 = listOf("Hairspray Live!", "Paris & Nicole: The Encore", "The Simple Life", "Zola").mapNotNull { n -> Store.titles.firstOrNull { it.title.equals(n, true) }?.id } + Store.top10.take(6); Store.top10 = Store.top10.distinct() }
        roll(900); press('R', 1700); press('U', 520); press('R', 420); press('R', 420); press('L', 480); press('O', 1500); press('U', 480); press('L', 460); press('O', 1300)
        press('D', 750); press('D', 750); press('R', 420); press('R', 750); press('O', 2100); press('R', 700); press('R', 750); press('L', 330); press('L', 550)
        press('D', 2000); press('R', 1400); press('R', 1600); press('U', 750); press('R', 1500); press('D', 700); press('R', 1300); press('D', 1700); press('D', 1700); press('R', 1300); press('R', 1500); press('D', 1300); press('B', 1500); press('B', 900)
        press('R', 700); press('O', 1700); press('R', 700); press('L', 450); press('D', 1700); press('B', 1300)
    } }
    @Test fun videoVivo() = grabar("envivo") { nav.section(Screen.Live); roll(1500); press('R', 1300); press('R', 1300); press('L', 1000) }
    /** Un recorrido entero: banners, menú, filas, una ficha con sus capítulos y volver. */
    @Test fun video2() = grabar("recorrido") {
        Assume.assumeTrue(real)
        roll(1300); press('R', 1700); press('R', 1300); press('D', 1000); press('R', 500); press('D', 800); press('R', 450); press('R', 800); press('O', 2000); press('R', 450); press('L', 450); press('D', 1300); press('R', 700); press('U', 500); press('R', 1100); press('B', 900); press('B', 900)
        press('D', 700); press('D', 1000); press('R', 800); press('R', 800); press('B', 1300)
    }
    /** El reproductor de verdad encima de cuadros de un video: botones, audio y subtítulos, capítulos y pausa. */
    @Test fun videoReproductor() = grabar("reproductor") {
        Assume.assumeTrue(real)
        nav.go(Screen.Player(id("The Simple Life"), "https://x.com/v.mp4", 1, 3)); roll(1500); foto("r1"); press('D', 900); foto("r2"); press('R', 750); foto("r3"); press('R', 600); press('R', 750); press('L', 280); press('L', 280); press('L', 600)
        press('O', 1300); foto("r4"); press('D', 600); press('O', 1200); press('B', 800)
        press('R', 500); press('O', 1300); press('R', 700); press('R', 900); foto("r5"); press('B', 800); press('B', 500); press('R', 300); press('R', 300); press('R', 420); foto("r6"); roll(1500); press('O', 260); foto("r7"); roll(1700); foto("r8"); press('O', 1200)
        rule.runOnUiThread { nav.stack[nav.stack.lastIndex] = Screen.Player(id("The Simple Life"), "https://x.com/v.mp4", 1, 3, restart = true) }; roll(4600); foto("r9"); roll(900); press('O', 1900)   // el que sigue toma el foco solo: OK lo pone
        org.junit.Assert.assertEquals(4, (nav.top as Screen.Player).episode)
    }
    private fun foto(n: String) { val v = rule.activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(Canvas(b)) }; File(out, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    private fun f(k: String) = if (k.isBlank()) "" else "file://$fotos/$k.jpg"

    private fun title(id: String, name: String, serie: Boolean, year: String, seasons: Int, bg: String, genres: List<String>, thumb: String = bg, soon: String = "", desc: String) = parseTitle(JSONObject().apply {
        put("id", id); put("type", if (serie) "serie" else "pelicula"); put("title", name); put("year", year); put("description", desc)
        put("rating", "13+"); put("genres", JSONArray(genres)); put("poster", f(if (bg == "sl") "slp" else bg)); put("backdrop", f(bg)); put("thumbWide", f(thumb)); put("featured", true)
        put("url", if (serie) "" else "https://x.com/$id.mp4"); put("duration", if (serie) "" else "1 h 52 min"); put("createdAt", year.toLong())
        if (soon.isNotBlank()) { put("availability", "proximamente"); put("releaseDate", soon) }
        put("trailer", "https://x.com/t.mp4")
        put("cast", JSONArray(listOf("Paris Hilton", "Nicole Richie", "Kathy Hilton").map { JSONObject().put("name", it).put("role", "Ella misma") }))
        put("formats", JSONObject().put("uhd4k", true).put("atmos", true))
        if (serie) put("seasons", JSONArray((1..seasons).map { s -> JSONObject().put("number", s).put("episodes", JSONArray((1..8).map { e ->
            JSONObject().put("number", e).put("title", if (e % 4 == 0) "" else "Capítulo $s-$e").put("duration", "${20 + e} min").put("description", "Lo que pasa en este capítulo contado en una o dos líneas, para ver cómo queda cuando el texto es más largo que el renglón y sigue abajo.")
                .put("url", if (e == 7) "" else "https://x.com/$id-$s-$e.mp4").put("thumb", f("e${(e + s) % 6 + 1}")).put("subs", "https://x.com/a.vtt")
        })).put("extras", if (s == 1) JSONArray((1..3).map { JSONObject().put("title", "Extra $it").put("duration", "4 min").put("url", "https://x.com/x$it.mp4").put("thumb", f("e$it")) }) else JSONArray()) }))
    })

    /** RV_FOTOS puede ser una carpeta con un catalog.json de verdad (el mismo que guarda la app); si no está, se usan títulos de prueba. */
    private val real get() = File(fotos, "catalog.json").exists()
    private fun id(t: String) = Store.titles.first { it.title.equals(t, true) }.id

    @Before fun datos() {
        Assume.assumeTrue("falta RV_FOTOS", fotos.isNotBlank()); System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        runCatching { Class.forName("androidx.test.espresso.IdlingPolicies").getMethod("setMasterPolicyTimeout", Long::class.java, java.util.concurrent.TimeUnit::class.java).invoke(null, 12L, java.util.concurrent.TimeUnit.SECONDS) }
        if (real) File(fotos, "catalog.json").copyTo(File(rule.activity.filesDir, "catalog.json"), true)
        val ctx = rule.activity
        Fotos.init(ctx); Fotos.adelanto = false
        Coil.setImageLoader(ImageLoader.Builder(ctx).components { add(Fotos.Guardadas()); add(coil.intercept.Interceptor { ch -> val r = ch.request; val ya = r.memoryCacheKey?.let { Coil.imageLoader(ctx).memoryCache?.get(it) } != null; if (lento > 0 && !ya) delay(if (r.data is File) 25L else lento + (r.data.toString().hashCode() and 0xffff) % lento.toLong()); if (System.getenv("RV_PIDE") != null && !ya) println("PIDE ${r.memoryCacheKey?.key ?: r.data} | ${r.data}"); ch.proceed(r) }) }.allowHardware(false).interceptorDispatcher(Dispatchers.Main).fetcherDispatcher(Dispatchers.Unconfined).decoderDispatcher(Dispatchers.Unconfined).eventListener(object : coil.EventListener { override fun onError(request: coil.request.ImageRequest, result: coil.request.ErrorResult) { println("IMG ERROR ${request.data} ${result.throwable}") } }).build())
        Store.init(ctx)
        I18n.en = false
        Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE)
        Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!)
        if (real) {
            Store.closed = false
            val p = Store.published()
            Store.top10 = p.shuffled(kotlin.random.Random(4)).take(10).map { it.id }
            Store.myList = p.shuffled(kotlin.random.Random(9)).take(6).map { it.id }
            Store.progress = listOf(id("The Simple Life")).map { Progress(it, 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L))) } + p.filter { !it.isSerie }.shuffled(kotlin.random.Random(2)).take(5).map { Progress(it.id, null, null, emptyList(), "", mapOf("m" to (1500L to 5000L))) }
            if (Store.live?.channels.isNullOrEmpty()) Store.live = parseLive(JSONObject().put("channels", JSONArray((p.filter { it.isSerie }.take(4) + p.filter { !it.isSerie }.take(3)).mapIndexed { i, t ->
                val eps = t.seasons.flatMap { s -> s.episodes.take(6).map { s.number to it.number } }.ifEmpty { listOf(0 to 0) }
                JSONObject().put("id", "c$i").put("name", t.title).put("number", i + 1).put("epoch", System.currentTimeMillis() - 600_000L * (i + 1)).put("items", JSONArray(eps.map { (a, b) -> JSONObject().put("id", "$i-$a-$b").put("titleId", t.id).put("season", a).put("episode", b).put("dur", 1400 + 300 * i).put("url", "https://x.com/$i-$a-$b.mp4") }))
            })))
        } else prueba()
        Store.loaded = true
        LiveUi.signal = false
        nav = Nav(); nav.section(Screen.Home)
        if (real) (1L..900L).first { Store.bannerSeed = it; laminas(Screen.Home, nav).mapNotNull { x -> x.t?.title }.let { l -> l.getOrNull(1) == "The Simple Life" && l[0].startsWith("iHeart") } }
       ; Intro.open = 1f; Intro.done = true
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { key(vuelta) { CompositionLocalProvider(LocalStage provides remember { StageCtl() }) { if (video && nav.top is Screen.Player) key(nav.top) { DemoPlayer(nav.top as Screen.Player, nav) } else App(nav) {} } } } }
        tick(1200)
    }

    private fun prueba() {
        val g1 = listOf("Reality", "Comedia"); val g2 = listOf("Música")
        Store.titles = listOf(
            title("sl", "The Simple Life", true, "2003", 5, "sl", g1, desc = "Paris Hilton y Nicole Richie dejan Beverly Hills para vivir con una familia de granjeros en Arkansas, sin plata ni tarjetas."),
            title("lux", "LUX Tour 2026", false, "2026", 0, "lux", g2, soon = "25 de diciembre", desc = "La película del concierto de Rosalía grabado en Miami, donde lleva al escenario el universo de LUX en un espectáculo que fusiona ballet, ópera, pop y música electrónica."),
            title("pil", "Paris in Love", true, "2021", 2, "pil", g1, desc = "Los preparativos del casamiento."),
            title("cwp", "Cooking with Paris", true, "2021", 1, "cwp", listOf("Cocina", "Reality"), thumb = "", desc = "Paris cocina con invitados."),
            title("how", "House of Wax", false, "2005", 0, "how", listOf("Terror"), desc = "Un pueblo con un museo de cera."),
            title("vma", "2021 MTV Video Music Awards", false, "2021", 0, "vma", g2, desc = "La ceremonia completa."),
            title("jb", "Jingle Ball", false, "2026", 0, "jb", g2, desc = "El show de fin de año."),
            title("lb", "Laguna Beach", true, "2004", 3, "lb", g1, desc = "El último año de secundaria."),
            title("th", "The Hills", true, "2006", 6, "th", g1, desc = "Lauren se muda a Los Ángeles."),
        )
        Store.top10 = listOf("sl", "pil", "lux", "jb", "how", "th", "vma", "lb", "cwp", "xx")
        Store.myList = listOf("th", "how")
        Store.progress = listOf(
            Progress("sl", 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L))),
            Progress("pil", 1, 2, listOf("1-1"), "", mapOf("1-2" to (300L to 1330L))),
            Progress("jb", null, null, emptyList(), "", mapOf("m" to (3000L to 5000L))),
            Progress("cwp", 1, 1, emptyList(), "", mapOf("1-1" to (900L to 1330L))),
        )
        Store.colls = listOf(Coll("c1", "MTV", "", "", listOf("vma", "th", "lb")), Coll("c2", "Paris Hilton", "Todo Paris", "", listOf("sl", "pil", "cwp", "how"), color = "#d33e65"), Coll("c3", "Navidad", "", "", listOf("jb")), Coll("c4", "Conciertos", "Lo mejor en vivo", f("lux"), listOf("lux", "jb", "vma")),
            Coll("c5", "Realities de los 2000", "De borde a borde", "", listOf("sl", "th", "lb", "pil"), style = "full", color = "#1c5a33"))
        fun item(t: String, s: Int, e: Int, d: Int) = JSONObject().put("id", "$t$s$e").put("titleId", t).put("season", s).put("episode", e).put("dur", d).put("url", "https://x.com/$t$s$e.mp4")
        fun ch(id: String, name: String, num: Int, items: List<JSONObject>, gt: String = "") = JSONObject().put("id", id).put("name", name).put("number", num).put("epoch", System.currentTimeMillis() - 600_000).put("items", JSONArray(items)).put("guideTitle", gt)
        Store.live = parseLive(JSONObject().put("channels", JSONArray(listOf(
            ch("a", "The Simple Life", 1, (1..8).map { item("sl", 1, it, 1320) }), ch("b", "2021 MTV VMA", 2, listOf(item("vma", 0, 0, 8000))),
            ch("c", "Todo de Paris", 3, listOf(item("pil", 1, 1, 2600), item("cwp", 1, 1, 2700))), ch("d", "Música en vivo", 4, listOf(item("jb", 0, 0, 5000)), "Las mejores performances"), ch("e", "Realities", 5, listOf(item("th", 1, 1, 1500), item("lb", 1, 1, 1500)))))))
    }

    /** Espera a que no quede nada por dibujar. A veces el reloj de mentira queda un cuadro atrás del de Android: se lo adelanta y se vuelve a mirar. Si sigue igual, es un problema de verdad. */
    private fun quieta() {
        try { rule.waitForIdle() } catch (e: Throwable) {
            if (e.javaClass.simpleName != "AppNotIdleException") throw e
            println("NO QUEDA QUIETA en ${nav.top}"); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(20)); rule.waitForIdle()
        }
    }
    private fun tick(ms: Long) { repeat((ms / 100).toInt()) { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100)); rule.mainClock.advanceTimeBy(100) }; quieta() }
    private val codes = mapOf('L' to KeyEvent.KEYCODE_DPAD_LEFT, 'R' to KeyEvent.KEYCODE_DPAD_RIGHT, 'U' to KeyEvent.KEYCODE_DPAD_UP, 'D' to KeyEvent.KEYCODE_DPAD_DOWN, 'O' to KeyEvent.KEYCODE_DPAD_CENTER, 'B' to KeyEvent.KEYCODE_BACK)
    /** Aprieta las teclas y saca una foto. Con esperar = false no saca. */
    private fun go(keys: String, foto: String = "") {
        for (k in keys) {
            rule.runOnUiThread {
                rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes[k]!!)); rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codes[k]!!))
            }
            tick(420)
        }
        tick(600)
        if (foto.isNotBlank()) {
            val v = rule.activity.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            // las fotos aparecen de a poco desde la primera vez que se dibujan: se dibuja una vez, se espera y se saca
            rule.runOnUiThread { v.draw(Canvas(b)) }; tick(400); rule.runOnUiThread { v.draw(Canvas(b)) }
            File(out, "%02d_%s.png".format(++n, foto)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        println("$keys $foto → ${nav.top} foco=${nav.memory.focus}")
    }

    @Test fun inicio() {
        go("", "inicio"); go("R", "banner2"); go("R", "banner3"); go("L"); go("U", "menu"); go("RR", "menu-peliculas"); go("D"); go("D", "seguir"); go("RR", "seguir3"); go("D", "top"); go("RR", "top3"); go("D", "novedades"); go("D", "posters"); go("RR", "posters3"); go("DDD", "mas-abajo"); go("DDDDDD", "abajo"); go("B", "volver-arriba")
        org.junit.Assert.assertEquals("0", nav.memory.focus["esc-Home-r"])
        go("DD"); go("O", "ficha"); go("B", "vuelve")
    }
    @Test fun secciones() {
        go("U"); go("R"); go("O", "series"); go("D", "series-filas"); go("R", "series-filas2"); go("BU"); go("R"); go("O", "peliculas"); go("D"); go("D", "peliculas-genero")
        nav.section(Screen.Search); go("", "buscar"); go("RRR", "buscar-letra"); go("O", "buscar-d"); go("LLLO", "buscar-da"); go("RRRRRR", "resultado"); go("RD", "resultado2"); go("O", "de-buscar"); go("B", "vuelve-buscar"); go("B", "teclado"); go("B", "vacio"); go("U", "menu-buscar"); go("B")
        nav.section(Screen.MyList); go("", "milista"); nav.section(Screen.Account); go("", "cuenta")
        Store.myList = emptyList(); nav.section(Screen.MyList); go("", "milista-vacia")
    }
    /** Aprieta cualquier cosa durante un rato, mientras los datos cambian por atrás: nada se tiene que romper. */
    @Test fun cualquierTecla() {
        val r = kotlin.random.Random(5); val todo = Store.titles; val ban = Store.banners; val prog = Store.progress; val visto = HashSet<String>()
        repeat(900) { v ->
            val k = "RRRRLLDDDDUUOBU"[r.nextInt(15)]
            rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes[k]!!)); rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codes[k]!!)) }
            tick(if (r.nextInt(4) == 0) 500 else 100); visto += nav.top::class.simpleName.orEmpty()
            if (nav.top is Screen.Player || nav.top is Screen.LiveTv || rule.activity.isFinishing) rule.runOnUiThread { nav.section(com.realityvault.tv.secciones()[r.nextInt(7)].first) }
            if (PfUi.open.isNotBlank() && r.nextInt(6) == 0) PfUi.open = ""
            if (Store.session == null) rule.runOnUiThread { Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE); Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!); nav.section(Screen.Home) }
            if (v % 60 == 59) rule.runOnUiThread { when (r.nextInt(6)) { 0 -> Store.progress = if (Store.progress.isEmpty()) prog else emptyList(); 1 -> Store.banners = if (Store.banners.isEmpty()) ban else emptyList(); 2 -> Store.titles = if (Store.titles.size < 9) todo else todo.shuffled(r).take(7); 3 -> Store.titles = todo; 4 -> Store.myList = todo.shuffled(r).take(r.nextInt(20)).map { it.id }; 5 -> Store.top10 = todo.shuffled(r).take(r.nextInt(11)).map { it.id } } }
        }
        println("VISTO $visto")
    }
    /** Sin cuenta: la entrada con el código para el celular, y pide entrar también al reproducir algo. */
    @Test fun entrada() {
        rule.runOnUiThread { Store.session = null; nav.section(Screen.Login(required = true)) }; go("", "login"); go("O", "login-email")
        rule.runOnUiThread { nav.section(Screen.Home); Store.titles.firstOrNull { !it.isSerie && it.url.startsWith("http") }?.let { nav.play(it, it.url, null, null) } }; go("", "login-al-reproducir")
        org.junit.Assert.assertTrue(nav.top is Screen.Login)
    }
    /** Menú → tu nombre: la cuenta con los perfiles; se edita, se cambia y se agrega sin preguntar quién mira. */
    @Test fun perfiles() {
        rule.runOnUiThread { Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE); Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!, Profile("p2", "Paris", "", emptyList())) }
        go("", "sin-pregunta"); go("U"); go("RRRRRR", "menu-cuenta"); go("O", "cuenta-perfiles"); go("O", "editar"); go("B", "cuenta-vuelve"); go("RR", "agregar-foco"); go("O", "nuevo"); go("B"); go("R"); go("O", "cambiado")
        println("PERFIL ${Store.profile?.name}"); org.junit.Assert.assertEquals("Paris", Store.profile?.name)
    }
    @Test fun ficha() {
        val serie = Store.titles.firstOrNull { it.title == "The Simple Life" } ?: Store.titles.first { it.isSerie && it.cast.isNotEmpty() && it.seasons.any { s -> s.episodes.size > 3 } }
        nav.go(Screen.Detail(serie.id)); go("", "ficha"); go("R", "ficha-lista"); go("RR", "ficha-ultimo"); go("LLL"); go("D", "capitulos"); go("RR", "capitulos3"); go("U", "temporadas"); go("R", "temporada2"); go("D", "temporada2-caps"); go("D", "extras"); go("D", "sugeridos"); go("RRRR", "sugeridos5"); go("D", "reparto"); go("R", "reparto2"); go("O", "persona"); go("B", "vuelve-al-reparto"); go("B", "portada-otra-vez")
        org.junit.Assert.assertEquals(Screen.Detail(serie.id), nav.top); go("B"); org.junit.Assert.assertEquals(Screen.Home, nav.top)
        Store.titles.first { !it.isSerie && it.cast.isNotEmpty() && !it.isSoon }.let { nav.go(Screen.Detail(it.id)); go("", "pelicula"); go("D", "pelicula-abajo"); go("B"); go("B") }
        Store.titles.firstOrNull { it.isSoon }?.let { nav.go(Screen.Detail(it.id)); go("", "proximamente"); go("B") }
        Store.titles.firstOrNull { it.logo.isBlank() && it.isSerie }?.let { nav.go(Screen.Detail(it.id)); go("", "sin-logo"); go("D", "sin-logo-abajo"); go("BB") }
        Store.colls.firstOrNull()?.let { nav.go(Screen.Collection(it.id)); go("", "coleccion") }
    }
    /** Un canal en vivo como banner: con su etiqueta, y al entrar abre el canal. */
    @Test fun bannerEnVivo() {
        val ch = liveChannels().first()
        Store.banners = listOf(Banner("bv", "", "", "", "", true, 0, "", ch.id)); tick(600)
        go("", "banner-en-vivo")
        rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes['O']!!)) }
        org.junit.Assert.assertEquals(Screen.LiveTv(ch.id), nav.top)
    }
    @Test fun envivo() { nav.section(Screen.Live); go("", "envivo"); go("R", "envivo2"); go("RR", "envivo4") }
    @Test fun reproductor() {
        val t = Store.titles.first { it.isSerie && it.seasons.any { s -> s.episodes.size > 3 } }; val se = t.seasons.first { it.episodes.size > 3 }; val ep = se.episodes[1]
        nav.go(Screen.Player(t.id, "https://x.com/v.mp4", se.number, ep.number)); go("", "video-carga"); go("D", "botones"); go("R", "botones2"); go("O", "capitulos"); go("RR", "capitulos3"); go("B", "botones-otra-vez"); go("B", "linea"); go("DLL"); go("DO", "capitulo-elegido"); go("B", "salir")
    }
}

/** El reproductor sin video de verdad (acá no se puede decodificar): cuadros de /tmp/vf detrás de los controles reales. */
@androidx.compose.runtime.Composable
private fun DemoPlayer(s: Screen.Player, nav: Nav) {
    val t = Store.byId(s.titleId)!!; val se = t.seasons.firstOrNull { it.number == s.season }; val ep = se?.episodes?.firstOrNull { it.number == s.episode }
    val dur = if (se == null) 7_860_000L else 1_330_000L; var pos by remember { mutableLongStateOf(if (s.restart) dur - 23_000L else 612_000L) }   // restart: acá, el final del capítulo
    var paused by remember { mutableStateOf(false) }; var bar by remember { mutableStateOf(true) }; var panel by remember { mutableIntStateOf(0) }
    var at by remember { mutableIntStateOf(0) }; var li by remember { mutableIntStateOf(0) }; var ec by remember { mutableIntStateOf((s.episode ?: 1) - 1) }; var jump by remember { mutableIntStateOf(0) }; var touch by remember { mutableIntStateOf(0) }
    var sub by remember { mutableIntStateOf(1) }; var frame by remember { mutableIntStateOf(1) }
    LaunchedEffect(paused) { var last = withFrameMillis { it }; while (!paused) withFrameMillis { pos += it - last; last = it; frame++ } }
    LaunchedEffect(touch) { delay(700); jump = 0; delay(2600); if (!paused && panel < 2) { bar = false; panel = 0 } }
    val listas = listOf("Subtítulos" to listOf("Desactivados", "Español", "Inglés").mapIndexed { i, n -> Opcion(n, i == sub) { sub = i } }, "Audio" to listOf("Inglés", "Español latino").mapIndexed { i, n -> Opcion(n, i == 0) {} })
    val botones = listOfNotNull(Control("Audio y subtítulos", Ic.subs) { panel = 2; li = sub }, if (se != null) Control("Episodios", Ic.caps) { panel = 3 } else null, Control("Desde el principio", Ic.replay) {}, if (se != null) Control("Siguiente episodio", Ic.skipNext) {} else null)
    val req = remember { FocusRequester() }; AutoFocus(req)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
        touch++; bar = true
        when (e.key) {
            Key.DirectionRight -> if (panel == 3) ec++ else if (panel == 1) at++ else if (panel == 0) { jump += 10; pos += 10_000 }
            Key.DirectionLeft -> if (panel == 3) ec-- else if (panel == 1) at-- else if (panel == 2) panel = 1 else { jump -= 10; pos -= 10_000 }
            Key.DirectionDown -> if (panel == 2) li++ else panel = if (panel == 0) 1 else 3
            Key.DirectionUp -> if (panel == 2) li-- else panel = if (panel == 3) 1 else 0
            Key.DirectionCenter -> when (panel) { 0 -> paused = !paused; 1 -> botones[at].ok(); 2 -> listas.flatMap { it.second }[li].ok(); else -> {} }
            Key.Back -> if (panel != 0) panel = if (panel >= 2) 1 else 0 else return@onKeyEvent false
            else -> return@onKeyEvent false
        }
        true
    }) {
        val n = File("/tmp/vf").list()?.size ?: 1
        val bmp = remember(frame) { android.graphics.BitmapFactory.decodeFile("/tmp/vf/%04d.jpg".format((frame - 1) % n + 1)) }
        if (bmp != null) androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        androidx.compose.foundation.layout.Box(Modifier.size(1.dp).focusRequester(req).focusable())
        val sh = remember { se?.let { x -> Estante("e", "Temporada ${s.season}", Tipo.ANCHA, x.episodes.map { Carta("${it.number}", it.thumb.ifBlank { t.wide }, t, "${it.number}. ${it.title}", it.duration, sello = if (it.number == s.episode) "Estás viendo" else "") {} }) } }
        PlayerChrome(t, if (se != null) "T${s.season}:E${s.episode}. ${ep?.title}" else "", pos, dur, paused, bar || panel != 0, panel, botones, at, listas, li, sh, ec, jump, ep?.description ?: t.description)
        val conBarra = bar && panel < 2; val sigue = if (se != null) Store.nextAfter(t, s.season, s.episode) else null; val falta = sigue != null && dur - pos < 20_000
        if (sigue != null) androidx.compose.animation.AnimatedVisibility(falta, Modifier.fillMaxSize(), enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(340)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(420, easing = Suave)) { it / 14 }) {
            val nr = remember { FocusRequester() }; LaunchedEffect(Unit) { bar = false; AutoFocusOnce(nr) }
            Siguiente(t, sigue.second, dur - pos, false, nr, { if (bar) 1f else 0f }) { nav.replace(Screen.Player(s.titleId, s.url, sigue.first.number, sigue.second.number)) }
        }
        val corrido by androidx.compose.animation.core.animateFloatAsState(if (panel == 2 || falta) 1f else 0f, Pagina, label = "c")
        if (sub > 0 && panel != 3 && !(paused && conBarra)) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { translationX = -corrido * 150.dp.toPx() }) { VodCaptions(if (sub == 1) "Hola, ¿cómo están?" else "Hi, how are you?", Store.subStyle, Store.subScaleTv, Store.subLift, if (conBarra) SOBRE_CONTROLES / maxHeight.value else 0f) }
    }
}

/** Acá no hay placa de video: la superficie donde va el video no se dibuja (queda la foto de atrás). */
@org.robolectric.annotation.Implements(android.view.TextureView::class)
class SinVideo : org.robolectric.shadows.ShadowView() { @org.robolectric.annotation.Implementation override fun draw(c: Canvas) {} }
