package com.realityvault.tv

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import coil.Coil
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

/** Las copias guardadas: se hacen una vez, después van esas (sin red), y si una se daña se pide de nuevo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FotosTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private fun <T> espera(f: suspend () -> T): T { val d = CoroutineScope(Dispatchers.IO).async { f() }; val fin = System.currentTimeMillis() + 15_000; while (!d.isCompleted && System.currentTimeMillis() < fin) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(4) }; return runBlocking { d.await() } }
    private fun cargador() = ImageLoader.Builder(ctx).components { add(Fotos.Guardadas()) }.diskCache(null).interceptorDispatcher(Dispatchers.IO).build().also { Coil.setImageLoader(it) }
    private fun imagen(w: Int, h: Int, alfa: Boolean): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); if (!alfa) c.drawColor(0xFF203050.toInt()); c.drawCircle(w / 2f, h / 2f, h / 3f, android.graphics.Paint().apply { color = 0xFFF5A3C4.toInt() })
        return ByteArrayOutputStream().also { b.compress(if (alfa) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    @Test fun copias() {
        var pedidos = 0; val foto = imagen(1600, 2400, false); val logo = imagen(1400, 500, true)
        val srv = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (!srv.isClosed) runCatching { srv.accept().use { x ->
            val r = x.getInputStream().bufferedReader(); val ruta = r.readLine().split(' ')[1]; while (r.readLine().isNotBlank()) Unit
            pedidos++; val b = when (ruta) { "/logo.png" -> logo; "/foto.jpg" -> foto; else -> null }; val o = x.getOutputStream()
            o.write("HTTP/1.1 ${if (b == null) "404 No" else "200 OK"}\r\nContent-Length: ${b?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray()); if (b != null) o.write(b); o.flush()
        } } }
        val u = "http://127.0.0.1:${srv.localPort}/foto.jpg"; val l = "http://127.0.0.1:${srv.localPort}/logo.png"
        Fotos.init(ctx); val dir = File(ctx.cacheDir, "fotos")
        fun pide(url: String, w: Int, h: Int, s: Scale = Scale.FILL) = espera { Coil.imageLoader(ctx).execute(ImageRequest.Builder(ctx).data(url).size(w, h).scale(s).precision(Precision.INEXACT).build()) }
        fun bmp(r: Any) = ((r as SuccessResult).drawable as BitmapDrawable).bitmap
        fun copias(n: Int): List<File> { val fin = System.currentTimeMillis() + 8000; while (dir.listFiles().orEmpty().count { !it.name.endsWith(".tmp") } < n && System.currentTimeMillis() < fin) Thread.sleep(10); return dir.listFiles().orEmpty().toList() }
        cargador()
        // la primera vez se baja, y queda del tamaño justo
        assertEquals(236 to 354, bmp(pide(u, 236, 354)).let { it.width to it.height }); assertEquals(1, pedidos)
        val c = copias(1); assertEquals(1, c.size); println("COPIA ${c[0].length()} bytes (la original: ${foto.size})"); assertTrue(c[0].length() < foto.size / 4)
        // con otro cargador (la app abierta de nuevo) sale de la copia, sin red
        cargador(); assertEquals(236 to 354, bmp(pide(u, 236, 354)).let { it.width to it.height }); assertEquals(1, pedidos)
        // un logo guarda la transparencia
        val lg = bmp(pide(l, 660, 264, Scale.FIT)); assertEquals(660, lg.width); copias(2); cargador(); assertEquals(0, bmp(pide(l, 660, 264, Scale.FIT)).copy(Bitmap.Config.ARGB_8888, false).getPixel(2, 2)); assertEquals(2, pedidos)
        // si la copia se daña, se pide de nuevo y se arregla
        c[0].writeText("rota"); cargador(); assertEquals(236, bmp(pide(u, 236, 354)).width); assertEquals(3, pedidos)
        val fin = System.currentTimeMillis() + 8000; while (c[0].length() < 100 && System.currentTimeMillis() < fin) Thread.sleep(10); assertTrue(c[0].length() > 100)
        // adelantar no repite las que ya están y no se corta con una que no existe
        Fotos.tecla = -100_000; espera { Fotos.adelanta(ctx, listOf(Triple(u, 236, 354), Triple("http://127.0.0.1:${srv.localPort}/nada.jpg", 236, 354), Triple(u, 404, 227))) }
        assertEquals(5, pedidos); assertEquals(3, copias(3).count { !it.name.endsWith(".tmp") })
        // la chica queda a mano para mostrarla mientras llega la grande
        pide(u, 629, 354); assertNotNull(Fotos.vista(ctx, u))
        // los colores también se guardan
        val t = espera { tonoDe(ctx, u) }; assertNotNull(t); assertNotNull(Fotos.lee("t", u))
        srv.close()
    }

    @Test fun medidas() {
        val b = "https://image.tmdb.org/t/p/"
        assertEquals(b + "w1920/x.jpg", Fotos.medida(b + "original/x.jpg", 1920)); assertEquals(b + "w342/x.jpg", Fotos.medida(b + "w780/x.jpg", 236)); assertEquals(b + "w500/x.jpg", Fotos.medida(b + "original/x.jpg", 404))
        assertEquals(b + "w780/x.jpg", Fotos.medida(b + "original/x.jpg", 629)); assertEquals(b + "w1280/x.jpg", Fotos.medida(b + "w500/x.jpg", 857)); assertEquals("https://otro.com/t/p/w780/x.jpg", Fotos.medida("https://otro.com/t/p/w780/x.jpg", 236))
    }
}
