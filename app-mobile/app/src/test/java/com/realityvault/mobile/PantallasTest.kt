package com.realityvault.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import coil.Coil
import coil.ImageLoader
import com.realityvault.tv.*
import kotlinx.coroutines.Dispatchers
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/** Dibuja la app del celular en la compu, manejada con un dedo de mentira, y guarda un video. Uso: RV_FOTOS=… RV_SALIDA=… */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-w412dp-h892dp-port-xhdpi", application = android.app.Application::class)
class PantallasTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fotos = System.getProperty("rv.fotos").orEmpty()
    private val out = File(System.getProperty("rv.salida").orEmpty().ifBlank { "build/pantallas" }).apply { mkdirs() }
    private val nav = Nav()
    private var ff: java.io.OutputStream? = null
    private var buf: Bitmap? = null
    private var dedo: Pair<Float, Float>? = null; private var fx = 0f; private var fy = 0f; private var fa = 0f

    private fun cuadro() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofNanos(33_333_333)); rule.mainClock.advanceTimeBy(33)
        rule.runOnUiThread {
            val v = rule.activity.window.decorView; val b = buf ?: Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { buf = it }
            val c = Canvas(b); c.drawColor(android.graphics.Color.BLACK); v.draw(c)
            dedo?.let { fx = it.first; fy = it.second }; fa = if (dedo != null) 1f else (fa - .2f).coerceAtLeast(0f)
            if (fa > 0f) { c.drawCircle(fx, fy, 38f, Paint(1).apply { color = android.graphics.Color.WHITE; alpha = (105 * fa).toInt() }); c.drawCircle(fx, fy, 38f, Paint(1).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = android.graphics.Color.BLACK; alpha = (70 * fa).toInt() }) }
            b.compress(Bitmap.CompressFormat.JPEG, 93, ff!!)
        }
    }
    /** El vidrio: toma lo que ya está dibujado abajo, lo desenfoca y le pasa el mismo shader que usa la app. */
    private fun vidrio(c: Canvas, u: Map<String, FloatArray>, p: androidx.compose.ui.geometry.Offset, s: androidx.compose.ui.geometry.Size, blur: Float) {
        val b = buf!!; val w = s.width.toInt(); val h = s.height.toInt(); val x = p.x.toInt(); val y = p.y.toInt()
        val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(a).drawBitmap(b, -x.toFloat(), -y.toFloat(), null)
        val q = blur.coerceAtLeast(2f) * .5f; val medio = Bitmap.createScaledBitmap(a, w / 2, h / 2, true)
        val fondo = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(medio, (w / q).toInt(), (h / q).toInt(), true), w, h, true)
        val src = IntArray(w * h); fondo.getPixels(src, 0, w, 0, 0, w, h); val o = IntArray(w * h); Vidrio.pintar(src, o, w, h, u)
        val r = Bitmap.createBitmap(o, w, h, Bitmap.Config.ARGB_8888)
        c.save(); val m = android.graphics.Matrix(); @Suppress("DEPRECATION") c.getMatrix(m); val inv = android.graphics.Matrix(); m.invert(inv); c.concat(inv); c.drawBitmap(r, x.toFloat(), y.toFloat(), null); c.restore()
    }
    private fun foto(n: String) { val b = Bitmap.createBitmap(824, 1784, Bitmap.Config.ARGB_8888); buf = b; rule.runOnUiThread { rule.activity.window.decorView.draw(Canvas(b)) }; File(out, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    private fun pasar(ms: Int) = repeat(ms / 33) { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(33)); rule.mainClock.advanceTimeBy(33) }
    /** Las cuatro opciones: inicio, un poco más abajo y la ficha. */
    private fun opcion(n: Int) {
        rule.mainClock.autoAdvance = false
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { OpcionApp(nav, n) } }
        pasar(1800); foto("o$n-1")
    }
    @Test fun op1() = opcion(1)
    @Test fun op2() = opcion(2)
    @Test fun op3() = opcion(3)
    @Test fun op4() = opcion(4)
    private fun video(n: Int) {
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { OpcionApp(nav, n) } }
        grabar("op$n") {
            roll(1300)
            when (n) { 1 -> { swipe(300, 330, 120, 332, 230, 900); swipe(320, 330, 110, 332, 200, 800); swipe(110, 330, 330, 332, 230, 800); swipe(110, 330, 330, 332, 230, 900) }
                4 -> { swipe(330, 330, 80, 332, 230, 1200) }
                else -> {} }
            swipe(210, 600, 212, 230, 300, 900); swipe(210, 600, 212, 200, 280, 900); swipe(210, 600, 212, 200, 280, 1000); if (n == 3) { swipe(330, 420, 90, 422, 230, 800); swipe(210, 600, 212, 160, 280, 1000) }
            repeat(if (n == 3) 6 else 4) { swipe(210, 240, 212, 720, 150, 260) }; roll(400)
            if (n == 2) { rule.runOnUiThread { nav.go(Screen.Detail(Store.published().first { it.title == "The Simple Life" }.id)) }; roll(1900) } else toque(206, if (n == 1) 330 else 300, 1900)
            swipe(210, 640, 212, 260, 330, 1000); swipe(210, 640, 212, 260, 330, 1000); swipe(210, 640, 212, 200, 300, 1100)
        }
    }
    @Test fun vop1() = video(1)
    @Test fun vop2() = video(2)
    @Test fun vop3() = video(3)
    @Test fun vop4() = video(4)
    private fun roll(ms: Int) = repeat(ms * 30 / 1000) { cuadro() }
    private var t0 = 0L
    private fun ev(a: Int, x: Float, y: Float) = rule.runOnUiThread { val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), a, x, y, 0); rule.activity.dispatchTouchEvent(e); e.recycle() }
    /** Medidas en dp. */
    private fun swipe(x0: Int, y0: Int, x1: Int, y1: Int, ms: Int = 230, luego: Int = 900) {
        t0 = SystemClock.uptimeMillis(); val n = ms * 30 / 1000; dedo = x0 * 2f to y0 * 2f; ev(MotionEvent.ACTION_DOWN, x0 * 2f, y0 * 2f); cuadro()
        for (i in 1..n) { val k = (i.toFloat() / n).let { it * it * (3 - 2 * it) * .6f + it * .4f }; val x = (x0 + (x1 - x0) * k) * 2; val y = (y0 + (y1 - y0) * k) * 2; dedo = x to y; ev(MotionEvent.ACTION_MOVE, x, y); cuadro() }
        ev(MotionEvent.ACTION_UP, x1 * 2f, y1 * 2f); dedo = null; roll(luego)
    }
    private fun toque(x: Int, y: Int, luego: Int = 1200) { t0 = SystemClock.uptimeMillis(); dedo = x * 2f to y * 2f; ev(MotionEvent.ACTION_DOWN, x * 2f, y * 2f); roll(100); ev(MotionEvent.ACTION_UP, x * 2f, y * 2f); dedo = null; roll(luego) }
    private fun escribir(s: String) { for (c in s) { rule.onNode(hasSetTextAction()).performTextInput(c.toString()); roll(170) }; roll(900) }
    private fun grabar(name: String, f: () -> Unit) {
        rule.mainClock.autoAdvance = false
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "image2pipe", "-framerate", "30", "-c:v", "mjpeg", "-i", "-", "-c:v", "libx264", "-crf", "19", "-preset", "veryfast", "-pix_fmt", "yuv420p", "$out/$name.mp4").redirectErrorStream(true).start()
        ff = java.io.BufferedOutputStream(p.outputStream, 1 shl 20); f(); ff!!.close(); println(p.inputStream.bufferedReader().readText()); p.waitFor()
    }

    @Before fun datos() {
        Assume.assumeTrue("falta RV_FOTOS", File(fotos, "catalog.json").exists())
        // sin internet: los banners con foto de afuera usan la foto de fondo del título
        val j = org.json.JSONObject(File(fotos, "catalog.json").readText()); val bs = j.getJSONArray("banners")
        for (i in 0 until bs.length()) { val b = bs.getJSONObject(i).let { it.optJSONObject("data") ?: it }; for (k in listOf("image", "imageMobile")) if (b.optString(k).startsWith("http")) b.put(k, "") }
        File(rule.activity.filesDir, "catalog.json").writeText(j.toString())
        glassTest = ::vidrio
        val ctx = rule.activity
        Coil.setImageLoader(ImageLoader.Builder(ctx).allowHardware(false).interceptorDispatcher(Dispatchers.Main.immediate).fetcherDispatcher(Dispatchers.Unconfined).decoderDispatcher(Dispatchers.Unconfined).build())
        Store.init(ctx); I18n.en = false
        Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE); Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!)
        Store.closed = false; val p = Store.published(); val sl = p.first { it.title == "The Simple Life" }.id
        Store.top10 = p.filter { !it.isSoon }.shuffled(Random(4)).take(10).map { it.id }; Store.myList = p.shuffled(Random(9)).take(6).map { it.id }
        Store.progress = listOf(Progress(sl, 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L)))) + p.filter { !it.isSerie && !it.isSoon }.shuffled(Random(2)).take(5).map { Progress(it.id, null, null, emptyList(), "", mapOf("m" to (1500L to 5000L))) }
        (1L..900L).firstOrNull { Store.bannerSeed = it; slides().mapNotNull { x -> x.t }.let { l -> l.getOrNull(1)?.id == sl && !l[0].isSoon && l.getOrNull(2)?.isSoon == false } }
        Store.loaded = true; Store.askProfile = false; nav.section(Screen.Home)
    }

    @Test fun comoLaTele() {
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { EscenaApp(nav) } }
        grabar("celu-tele") {
            roll(1500); swipe(300, 740, 170, 736); swipe(320, 300, 60, 305, 260, 1300)      // pasar títulos
            swipe(210, 640, 206, 400, 230, 1100); swipe(210, 640, 212, 400, 230, 900); swipe(300, 730, 180, 730, 200, 900); swipe(210, 640, 206, 400, 230, 1100)  // bajar filas
            swipe(210, 400, 212, 660, 200, 500); swipe(210, 400, 212, 660, 200, 500); swipe(210, 400, 212, 660, 200, 700)
            toque(382, 57, 1000); toque(80, 505, 1700); swipe(300, 740, 170, 736, 230, 1200)     // menú y en vivo
            swipe(110, 400, 380, 402, 300, 800); toque(80, 268, 1000); escribir("paris"); swipe(210, 700, 208, 480, 260, 800)
            nav.section(Screen.Home); roll(900); swipe(300, 740, 170, 736, 230, 1200); toque(220, 300, 2300)
            swipe(210, 640, 212, 250, 330, 1000); swipe(330, 420, 150, 424, 220, 700); swipe(330, 420, 120, 424, 200, 1100); swipe(210, 640, 212, 200, 330, 1100); swipe(210, 640, 212, 300, 330, 900); swipe(210, 250, 212, 760, 200, 1200)
            toque(32, 57, 1300)
        }
    }

    @Test fun comoLaWeb() {
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { WebApp(nav) } }
        grabar("celu-web") {
            roll(1500); swipe(340, 420, 70, 424, 260, 1200)
            swipe(210, 700, 212, 330, 300, 900); swipe(210, 700, 212, 260, 300, 900); swipe(330, 480, 120, 482, 220, 900); swipe(210, 700, 212, 200, 280, 900); swipe(210, 700, 212, 200, 260, 1000)
            swipe(210, 250, 212, 800, 130, 500); swipe(210, 250, 212, 800, 130, 500); swipe(210, 250, 212, 800, 130, 600); swipe(210, 250, 212, 800, 130, 600); swipe(210, 250, 212, 800, 130, 700)
            toque(210, 350, 2200); swipe(210, 700, 212, 300, 330, 900); swipe(210, 700, 212, 260, 330, 900); swipe(210, 780, 212, 120, 160, 1100); swipe(210, 250, 212, 800, 120, 900)
            rule.runOnUiThread { nav.back() }; roll(1200); toque(130, 120, 1300); toque(274, 61, 1000); escribir("paris"); swipe(210, 700, 208, 480, 260, 900)
        }
    }
}
