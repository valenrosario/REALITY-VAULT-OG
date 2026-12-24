package com.realityvault.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/* ---------------- modelos ---------------- */

data class Episode(
    val number: Int, val title: String, val description: String,
    val duration: String, val url: String, val thumb: String, val subs: String = "",
    val skips: List<Skip> = emptyList(),
    /** Marcado "Próximamente" en el panel: se ve en la lista pero todavía no se puede reproducir. */
    val soon: Boolean = false,
    /** Subtítulos en inglés (los de siempre, [subs], son en español). */
    val subsEn: String = ""
) {
    val ready get() = !soon && isHttp(url)
}

/** "Saltear intro / resumen" cargado en el panel: entre [fromMs] y [toMs] se muestra un botón que lleva a [toMs]. */
data class Skip(val label: String, val fromMs: Long, val toMs: Long)

/** Mismo formato que la web: "1:30" = 1 min 30 s · "1:02:03" · "2" = minuto 2. Devuelve segundos o null. */
fun parseSkipTime(v: String): Long? {
    val t = v.trim().replace(',', '.'); if (t.isEmpty()) return null
    if (Regex("^\\d+(\\.\\d+)?$").matches(t)) return Math.round(t.toDouble() * 60)
    if (!Regex("^\\d{1,2}(:\\d{1,2}){1,2}$").matches(t)) return null
    val p = t.split(':').map { it.toLong() }
    if (p.drop(1).any { it > 59 }) return null
    return p.fold(0L) { a, n -> a * 60 + n }
}

private fun skipsOf(o: JSONObject): List<Skip> {
    val a = o.optJSONArray("skips") ?: return emptyList()
    return (0 until a.length()).mapNotNull { i ->
        val k = a.optJSONObject(i) ?: return@mapNotNull null
        val from = parseSkipTime(k.s("from")) ?: 0L
        val to = parseSkipTime(k.s("to")) ?: return@mapNotNull null
        if (to <= from) null else Skip(k.s("label").trim().ifBlank { L("Saltear intro", "Skip intro") }, from * 1000, to * 1000)
    }.sortedBy { it.fromMs }
}

/** extras: material adicional de la temporada (detrás de cámaras, escenas eliminadas…); no cuentan como capítulos. */
data class Season(val number: Int, val name: String, val episodes: List<Episode>, val extras: List<Episode> = emptyList(), val soon: Boolean = false)

data class CastMember(val name: String, val role: String, val photo: String)

/** 4K / HDR / Dolby Atmos / 5.1, marcados desde el panel de web (campo "formats" del título). */
data class Formats(val uhd4k: Boolean = false, val hdr: Boolean = false, val atmos: Boolean = false, val surround51: Boolean = false, val hd: Boolean = false) {
    val any get() = uhd4k || hdr || atmos || surround51 || hd
}

data class Title(
    val id: String, val type: String, val title: String, val tagline: String,
    val description: String, val year: String, val yearEnd: String, val rating: String,
    val duration: String, val genres: List<String>, val poster: String, val backdrop: String,
    val logo: String, val thumbWide: String, val bannerImage: String, val url: String,
    val trailer: String, val featured: Boolean, val status: String, val availability: String,
    val releaseDate: String, val createdAt: Long, val seasons: List<Season>,
    val cast: List<CastMember> = emptyList(), val bannerTv: String = "", val backdropTv: String = "", val subs: String = "",
    val trailerSubs: String = "",
    val formats: Formats = Formats(),
    // El mismo video silencioso que se reproduce en los banners de la versión web al
    // quedarse encima de un título (campo "previewVideo" del panel) — NO es el tráiler
    // (ese puede ser un link de YouTube y se abre aparte, en una ventana).
    val previewVideo: String = "",
    // Imágenes pensadas para el celular (las mismas que usa la web en pantallas chicas).
    val bannerMobile: String = "", val backdropMobile: String = "",
    val skips: List<Skip> = emptyList(),
    /** extras de una película (detrás de cámaras, entrevistas…); en las series van por temporada */
    val extras: List<Episode> = emptyList(),
    val subsEn: String = ""
) {
    val isSerie get() = type == "serie"
    val isSoon get() = availability == "proximamente"
    val wide get() = thumbWide.ifBlank { backdrop.ifBlank { bannerImage.ifBlank { poster } } }
    val bg get() = backdrop.ifBlank { bannerImage.ifBlank { thumbWide.ifBlank { poster } } }
    /** Fondo de la ficha en la tele (imagen solo para TV si la cargaste). */
    val tvBg get() = backdropTv.ifBlank { bg }
    /** Imagen del banner del inicio en la tele. */
    val tvHero get() = bannerTv.ifBlank { backdropTv.ifBlank { backdrop.ifBlank { bannerImage.ifBlank { thumbWide.ifBlank { poster } } } } }
    fun kind() = if (isSerie) L("Serie", "Series") else L("Película", "Movie")
    fun meta(): String {
        val parts = mutableListOf<String>()
        if (year.isNotBlank()) parts += if (yearEnd.isNotBlank()) "$year–$yearEnd" else year
        if (isSerie) { if (seasons.isNotEmpty()) parts += L("${seasons.size} temporada", "${seasons.size} season") + if (seasons.size == 1) "" else "s" }
        else if (duration.isNotBlank()) parts += duration
        if (genres.isNotEmpty()) parts += genres.take(2).joinToString(", ")
        return parts.joinToString("  •  ")
    }
}

data class Banner(
    val id: String, val titleId: String, val image: String, val headline: String,
    val text: String, val active: Boolean, val order: Int, val imageMobile: String = "",
    /** Banner de un canal en vivo (en vez de un título). */
    val channelId: String = "",
    /** Cómo se encuadró la foto en el panel. */
    val frame: Marco? = null,
    val logo: String = "", val logoOff: Boolean = false, val video: String = ""
)

/** Encuadre de una foto: posición (0 a 100), zoom y proporción de la foto. [logo]: tamaño del logo elegido en el editor nuevo. */
data class Marco(val x: Float, val y: Float, val z: Float, val ar: Float, val logo: Float = 1f)
private fun marcoDe(o: JSONObject?): Marco? {
    val ar = o?.optDouble("ar", 0.0)?.toFloat() ?: return null
    if (!(ar > 0f)) return null
    fun n(k: String, d: Double) = o.optDouble(k, d).let { if (it.isNaN()) d else it }.toFloat()
    return Marco(n("x", 50.0), n("y", 50.0), n("z", 1.0).coerceIn(1f, 5f), ar, if (o.optInt("v") == 2) n("ls", 1.0).coerceIn(.4f, 2.2f) else 1f)
}

data class FeatItem(val titleId: String, val label: String, val image: String)
data class FeatRow(val id: String, val title: String, val items: List<FeatItem>)
/** Colección armada desde el panel de la web (site/collections). */
data class Coll(
    val id: String, val name: String, val tagline: String, val image: String, val items: List<String>,
    /** Opcionales del panel: "full" = de borde a borde con fila; logo PNG; color de fondo (#rrggbb); títulos de la fila. */
    val style: String = "", val logo: String = "", val color: String = "", val row: List<String> = emptyList()
) {
    val full get() = style == "full"
    /** Los títulos de la fila: los marcados (en el orden de la colección) o, si no hay, todos. */
    val rowItems get() = if (row.isEmpty()) items else items.filter { it in row }
    /** Color elegido o null (automático). */
    val colorArgb: Long? get() = Regex("^#[0-9a-fA-F]{6}$").takeIf { it.matches(color) }?.let { 0xFF000000L or color.substring(1).toLong(16) }
}

data class Progress(val titleId: String, val season: Int?, val episode: Int?, val watched: List<String>, val updated: String,
    /** Minuto por el que vas en cada capítulo/película (mismo formato que la web): clave "m" o "T-E" → (segundo, duración). */
    val positions: Map<String, Pair<Long, Long>> = emptyMap())

/** Posición guardada: clave igual a la de la web — "m" para película, "temporada-episodio" para series. */
fun posKey(season: Int?, episode: Int?) = if (season == null || episode == null) "m" else "$season-$episode"
fun posDone(t: Long, d: Long) = d > 0 && (d - t <= 45 || t.toDouble() / d >= 0.95)
fun posResumable(p: Pair<Long, Long>?) = p != null && p.second > 0 && p.first >= 10 && !posDone(p.first, p.second)

/** Perfil de la cuenta (hasta 5). "main" es el de siempre; los demás guardan su lista y progreso con el prefijo p<id>:: */
data class Profile(val id: String, val name: String, val avatar: String, val likes: List<String>)

data class Session(val access: String, val refresh: String, val userId: String, val email: String, val expiresAt: Long, val avatar: String = "")

/* ---------------- lectura de JSON ---------------- */

private fun JSONObject.s(k: String) = when (val v = opt(k)) { null, JSONObject.NULL -> ""; else -> v.toString() }
private fun JSONObject.i(k: String, d: Int = 0) = s(k).trim().toIntOrNull() ?: d
private fun JSONObject.strs(k: String): List<String> {
    val a = optJSONArray(k) ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
}

/** Enlace que usa la tele: el "Enlace para la TV" (4K) si está cargado y es válido; si no, el normal de la web. */
private fun tvUrl(o: JSONObject): String {
    // En el celular (BuildConfig.TV_LINKS = false) se usa siempre el enlace normal, el mismo que la web.
    val tv = if (BuildConfig.TV_LINKS) o.s("urlTv").trim() else ""
    return if (tv.startsWith("http://") || tv.startsWith("https://")) tv else o.s("url").trim()
}

/** Ya llegó la fecha exacta de estreno (releaseAt, "2026-12-25", hora argentina): con video cargado, el título se habilita solo. */
private fun released(iso: String): Boolean = Regex("\\d{4}-\\d\\d-\\d\\d").matches(iso) &&
    iso <= java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("America/Argentina/Buenos_Aires") }.format(java.util.Date())

fun parseTitle(o: JSONObject): Title {
    val seasons = mutableListOf<Season>()
    o.optJSONArray("seasons")?.let { sa ->
        for (i in 0 until sa.length()) {
            val so = sa.optJSONObject(i) ?: continue
            val eps = mutableListOf<Episode>()
            so.optJSONArray("episodes")?.let { ea ->
                for (j in 0 until ea.length()) {
                    val eo = ea.optJSONObject(j) ?: continue
                    eps += Episode(eo.i("number", j + 1), eo.s("title"), eo.s("description"), eo.s("duration"), tvUrl(eo), eo.s("thumb"), eo.s("subs").trim(), skipsOf(eo), eo.s("availability") == "proximamente", eo.s("subsEn").trim())
                }
            }
            val xs = mutableListOf<Episode>()
            so.optJSONArray("extras")?.let { xa ->
                for (j in 0 until xa.length()) {
                    val xo = xa.optJSONObject(j) ?: continue
                    val u = tvUrl(xo)
                    if (u.startsWith("http")) xs += Episode(j + 1, xo.s("title"), xo.s("description"), xo.s("duration"), u, xo.s("thumb"), xo.s("subs").trim(), skipsOf(xo), subsEn = xo.s("subsEn").trim())
                }
            }
            seasons += Season(so.i("number", i + 1), so.s("name").ifBlank { so.s("title") }, eps, xs, so.s("availability") == "proximamente")
        }
    }
    val movieXs = mutableListOf<Episode>()
    o.optJSONArray("extras")?.let { xa ->
        for (j in 0 until xa.length()) {
            val xo = xa.optJSONObject(j) ?: continue
            val u = tvUrl(xo)
            if (u.startsWith("http")) movieXs += Episode(j + 1, xo.s("title"), xo.s("description"), xo.s("duration"), u, xo.s("thumb"), xo.s("subs").trim(), skipsOf(xo), subsEn = xo.s("subsEn").trim())
        }
    }
    return Title(
        id = o.s("id"), type = o.s("type"), title = o.s("title"), tagline = o.s("tagline"),
        description = o.s("description"), year = o.s("year"), yearEnd = o.s("yearEnd"), rating = o.s("rating"),
        duration = o.s("duration"), genres = o.strs("genres"), poster = o.s("poster"), backdrop = o.s("backdrop"),
        logo = o.s("logo"), thumbWide = o.s("thumbWide"), bannerImage = o.s("bannerImage"), url = tvUrl(o),
        trailer = o.s("trailer").trim(), featured = o.optBoolean("featured"), status = o.s("status"),
        availability = if (o.s("availability") == "proximamente" && released(o.s("releaseAt")) && (o.s("url").isNotBlank() || seasons.any { se -> se.episodes.any { it.url.isNotBlank() } })) "disponible" else o.s("availability"), releaseDate = o.s("releaseDate"), createdAt = o.optLong("createdAt"),
        seasons = seasons.sortedBy { it.number },
        cast = o.optJSONArray("cast")?.let { a -> (0 until a.length()).mapNotNull { k -> a.optJSONObject(k)?.let { c -> CastMember(c.s("name"), c.s("role"), c.s("photo")).takeIf { it.name.isNotBlank() } } } } ?: emptyList(),
        bannerTv = o.s("bannerImageTv"), backdropTv = o.s("backdropTv"), subs = o.s("subs").trim(), trailerSubs = o.s("trailerSubs").trim(),
        formats = o.optJSONObject("formats")?.let { f -> Formats(f.optBoolean("uhd4k"), f.optBoolean("hdr"), f.optBoolean("atmos"), f.optBoolean("surround51"), f.optBoolean("hd")) } ?: Formats(),
        previewVideo = o.s("previewVideo").trim(),
        bannerMobile = o.s("bannerImageMobile"), backdropMobile = o.s("backdropMobile"),
        skips = skipsOf(o),
        extras = if (o.s("type") == "serie") emptyList() else movieXs,
        subsEn = o.s("subsEn").trim()
    )
}

fun isHttp(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)

/* ---------------- conexión con Supabase ---------------- */

/** Reloj común: la hora del servidor (se ajusta con cada respuesta de Supabase). */
object Clock {
    @Volatile private var offset = 0L
    @Volatile private var synced = false
    fun sync(serverMs: Long) {
        val off = serverMs - System.currentTimeMillis()
        // el encabezado tiene precisión de 1 s: se suaviza para que no salte de a un segundo
        offset = if (!synced) off else (offset * 3 + off) / 4
        synced = true
    }
    fun now(): Long = System.currentTimeMillis() + offset
}

object Api {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val key = BuildConfig.SUPABASE_KEY

    class HttpError(val code: Int, msg: String) : Exception(msg)

    suspend fun call(
        method: String, path: String, body: String? = null, token: String? = null,
        prefer: String? = null
    ): String = withContext(Dispatchers.IO) {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 12000; c.readTimeout = 20000
            c.setRequestProperty("apikey", key)
            c.setRequestProperty("Authorization", "Bearer " + (token ?: key))
            c.setRequestProperty("Accept", "application/json")
            if (prefer != null) c.setRequestProperty("Prefer", prefer)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            // hora del servidor (encabezado Date): la TV en vivo usa esta hora y no la del aparato,
            // así todas las teles y celulares están en el mismo segundo aunque su reloj esté mal
            c.getHeaderFieldDate("Date", 0L).takeIf { it > 0 }?.let { srv -> Clock.sync(srv + 500) }
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).let { j -> j.optString("msg").ifBlank { j.optString("error_description").ifBlank { j.optString("message") } } } }.getOrNull()
                throw HttpError(code, msg?.ifBlank { null } ?: "Error $code")
            }
            text
        } finally { c.disconnect() }
    }
}

/* ---------------- estado de la app ---------------- */

object Store {
    var titles by mutableStateOf<List<Title>>(emptyList())
    var banners by mutableStateOf<List<Banner>>(emptyList())
    var featRows by mutableStateOf<List<FeatRow>>(emptyList())
    var colls by mutableStateOf<List<Coll>>(emptyList())
    var siteLogo by mutableStateOf("")
    /** Canales de la TV en vivo (documento site/live del panel). */
    var live by mutableStateOf<LiveData?>(null)
    var top10 by mutableStateOf<List<String>>(emptyList())
    var myList by mutableStateOf<List<String>>(emptyList())
    var progress by mutableStateOf<List<Progress>>(emptyList())
    var session by mutableStateOf<Session?>(null)

    /* ---------- perfiles (los mismos que en la web: se guardan en la cuenta) ---------- */
    var profiles by mutableStateOf<List<Profile>>(emptyList())
    var profile by mutableStateOf<Profile?>(null)
    /** true = al abrir la app hay que preguntar quién mira (siempre, una vez por apertura). */
    /** Fotos para elegir: las que subió el admin (panel → Sitio) y las caritas de colores. */
    var avatarLib by mutableStateOf<List<String>>(emptyList())
    val avatarDefaults = (1..12).map { "${BuildConfig.SITE_URL.trimEnd('/')}/avatars/d$it.png" }
    fun avatarChoices() = avatarLib + avatarDefaults
    private const val PF_SEP = "::"
    private fun pid() = profile?.id ?: "main"
    fun pfKey(id: String) = if (pid() == "main") id else "p${pid()}$PF_SEP$id"
    private fun pfMine(tid: String) = if (pid() == "main") !tid.contains(PF_SEP) else tid.startsWith("p${pid()}$PF_SEP")
    private fun pfStrip(tid: String) = tid.indexOf(PF_SEP).let { if (it < 0) tid else tid.substring(it + PF_SEP.length) }
    private var lastMeta: JSONObject? = null
    private fun parseProfiles(meta: JSONObject?) {
        lastMeta = meta
        val arr = meta?.optJSONArray("profiles")
        val list = ArrayList<Profile>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.s("id"); val name = o.s("name"); if (id.isBlank() || name.isBlank()) continue
            val lk = o.optJSONArray("likes")
            list += Profile(id, name, o.s("avatar"), if (lk == null) emptyList() else (0 until lk.length()).map { lk.optString(it) })
        }
        if (list.none { it.id == "main" }) {
            val av = meta?.s("avatar").orEmpty()
            val name = meta?.s("name").orEmpty().ifBlank { session?.email?.substringBefore('@').orEmpty() }.ifBlank { "Yo" }
            list.add(0, Profile("main", name, if (av == "a1" || av == "a2") "${BuildConfig.SITE_URL.trimEnd('/')}/avatars/$av.jpg" else avatarDefaults[0], emptyList()))
        }
        profiles = list.take(5)
        val saved = prefs.getString("pf.${session?.userId}", "") ?: ""
        profile = profiles.firstOrNull { it.id == (profile?.id ?: saved) } ?: profiles.firstOrNull { it.id == saved } ?: profiles.first()
    }
    /** Cambia de perfil: trae su lista y su progreso. */
    suspend fun useProfile(p: Profile) {
        profile = p
        prefs.edit().putString("pf.${session?.userId}", p.id).apply()
        myList = emptyList(); progress = emptyList()
        loadMine()
    }
    private fun profilesJson(list: List<Profile>) = JSONArray().apply {
        list.forEach { p -> put(JSONObject().put("id", p.id).put("name", p.name).put("avatar", p.avatar).put("likes", JSONArray(p.likes.take(40)))) }
    }
    /** Guarda los perfiles en la cuenta (los ve también la web). */
    suspend fun saveProfiles(list: List<Profile>) {
        val tk = token() ?: throw IllegalStateException(L("sin sesión", "not signed in"))
        Api.call("PUT", "/auth/v1/user", JSONObject().put("data", JSONObject().put("profiles", profilesJson(list))).toString(), tk)
        profiles = list
        profile = list.firstOrNull { it.id == profile?.id } ?: list.first()
    }
    suspend fun deleteProfile(p: Profile) {
        if (p.id == "main") return
        saveProfiles(profiles.filter { it.id != p.id })
        val tk = token() ?: return; val uid = session?.userId ?: return
        val pre = enc("p${p.id}$PF_SEP") + "*"
        runCatching { Api.call("DELETE", "/rest/v1/user_lists?user_id=eq.$uid&title_id=like.$pre", token = tk) }
        runCatching { Api.call("DELETE", "/rest/v1/watch_progress?user_id=eq.$uid&title_id=like.$pre", token = tk) }
        if (profile?.id == p.id) useProfile(profiles.first())
    }
    fun newProfileId() = java.lang.Long.toString(System.nanoTime() % 2176782336L, 36)

    /** Recomendados: géneros de lo que eligió al crear el perfil, de Mi lista y de lo que vio. */
    fun recommendedTitles(): List<Title> {
        // sin póster no se recomienda (quedaba un cuadro vacío)
        val pub = published().filter { it.poster.isNotBlank() }
        val likes = profile?.likes ?: emptyList()
        val liked = (likes + myList + progress.map { it.titleId }).distinct().mapNotNull { byId(it) }
        val seen = (myList + progress.map { it.titleId }).toSet()
        val gw = HashMap<String, Int>()
        liked.forEach { t -> val w = if (t.id in likes) 2 else 1; t.genres.forEach { g -> gw[g] = (gw[g] ?: 0) + w } }
        val series = liked.count { it.isSerie }; val movies = liked.size - series
        val scored = pub.filter { it.id !in seen }.map { t ->
            t to (t.genres.sumOf { gw[it] ?: 0 } * 3 + (if (t.isSerie == (series >= movies)) 1 else 0) + liked.count { l -> l.cast.any { c -> t.cast.any { it.name.equals(c.name, true) } } } * 2)
        }.filter { it.second > 1 }.sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenByDescending { it.first.createdAt }).map { it.first }
        val fill = pub.filter { it.id !in seen && it !in scored }.sortedWith(compareByDescending<Title> { it.featured }.thenByDescending { it.createdAt })
        return (scored + fill).take(20)
    }
    var loaded by mutableStateOf(false)
    var offline by mutableStateOf(false)

    /* ---------- interruptor "cerrado" del panel: solo entra la cuenta admin ---------- */
    var closed by mutableStateOf(false)
    var closedMsg by mutableStateOf("")
    var isOwner by mutableStateOf(false)
    val locked get() = closed && !isOwner

    /** Subtítulos de series y películas (se eligen en el panel → Sitio). "classic" = cuadro negro de siempre. */
    var subStyle = "mtv"; var subScale = 1f; var subScaleTv = 1f; var subLift = 0f
    private fun applySubs(d: JSONObject) {
        subStyle = d.s("subStyle").ifBlank { "mtv" }
        subScale = d.optDouble("subScale", 1.0).toFloat().coerceIn(.6f, 1.8f)
        subScaleTv = d.optDouble("subScaleTv", 1.0).toFloat().coerceIn(.6f, 1.8f)
        subLift = d.optDouble("subLift", 0.0).toFloat().coerceIn(0f, .15f)
    }
    private fun applyClosed(d: JSONObject) { closed = d.optBoolean("closed"); closedMsg = d.s("closedMsg"); applySubs(d) }

    /** Consulta liviana (solo la configuración del sitio) para enterarse rápido si se cerró o se abrió. */
    suspend fun refreshClosed() {
        runCatching {
            val a = JSONArray(Api.call("GET", "/rest/v1/site?select=data&id=eq.config"))
            a.optJSONObject(0)?.optJSONObject("data")?.let { applyClosed(it) }
        }
        if (closed && !isOwner) checkOwner()
    }

    /** Solo los canales en vivo (pesa poco): al abrir la guía, para que un canal recién creado aparezca enseguida. */
    suspend fun refreshLive() {
        runCatching {
            val a = JSONArray(Api.call("GET", "/rest/v1/site?select=data&id=eq.live"))
            a.optJSONObject(0)?.optJSONObject("data")?.let { liveRaw = it; live = parseLive(if (I18n.en) I18n.loc(it) else it) }
        }
    }

    /** ¿La cuenta iniciada es la del admin? Si no hay internet se conserva lo último que se supo. */
    suspend fun checkOwner() {
        val tk = token()
        if (tk == null) { putOwner(false); return }
        runCatching { Api.call("POST", "/rest/v1/rpc/is_admin", "{}", tk).trim() == "true" }.onSuccess { putOwner(it) }
    }
    private fun putOwner(v: Boolean) { if (isOwner != v) { isOwner = v; prefs.edit().putBoolean("owner", v).apply() } }

    // Orden de los banners del hero: se decide UNA sola vez por apertura de la app (como en el
    // sitio, que también sortea un orden nuevo en cada visita) y se mantiene fijo mientras la
    // app sigue abierta, para que no salte de golpe mientras estás navegando.
    var bannerSeed = System.nanoTime(); internal set

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("rv", Context.MODE_PRIVATE)
    private val cacheFile get() = File(app.filesDir, "catalog.json")

    val viewerId: String get() {
        session?.let { return it.userId }
        var v = prefs.getString("viewer", null)
        if (v == null) { v = "tv-" + UUID.randomUUID().toString().take(12); prefs.edit().putString("viewer", v).apply() }
        return v
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        isOwner = prefs.getBoolean("owner", false)
        // idioma: el de la cuenta (se guarda acá al entrar); sin cuenta, el del dispositivo
        I18n.en = prefs.getString("lang", null)?.let { it == "en" } ?: (java.util.Locale.getDefault().language == "en")
        prefs.getString("session", null)?.let { s ->
            runCatching {
                val j = JSONObject(s)
                session = Session(j.s("access"), j.s("refresh"), j.s("userId"), j.s("email"), j.optLong("expiresAt"), j.s("avatar"))
            }
        }
        // arranque instantáneo con lo último que se descargó
        runCatching { if (cacheFile.exists()) applyCatalog(JSONObject(cacheFile.readText())) }
    }

    /** Idioma de subtítulos elegido en el reproductor ("es" / "en"); si nunca se eligió, el de la app. */
    var subLang: String
        get() = prefs.getString("subLang", null) ?: if (I18n.en) "en" else "es"
        set(v) { prefs.edit().putString("subLang", v).apply() }

    fun published() = titles.filter { it.status != "borrador" }
    fun byId(id: String) = titles.firstOrNull { it.id == id }

    // lo último que llegó tal cual (en español + campos _en): para cambiar de idioma sin volver a descargar
    private var lastCatalog: JSONObject? = null
    private var liveRaw: JSONObject? = null

    private fun applyCatalog(raw: JSONObject) {
        lastCatalog = raw
        val j = if (I18n.en) I18n.loc(raw) else raw
        val ts = j.optJSONArray("titles") ?: JSONArray()
        titles = (0 until ts.length()).mapNotNull { k ->
            val r = ts.optJSONObject(k) ?: return@mapNotNull null
            val d = r.optJSONObject("data") ?: return@mapNotNull null
            if (d.s("id").isBlank()) d.put("id", r.s("id"))
            runCatching { parseTitle(d) }.getOrNull()
        }
        val bs = j.optJSONArray("banners") ?: JSONArray()
        banners = (0 until bs.length()).mapNotNull { k ->
            val d = bs.optJSONObject(k)?.optJSONObject("data") ?: return@mapNotNull null
            Banner(d.s("id").ifBlank { bs.optJSONObject(k)?.s("id") ?: "" }, d.s("titleId"), d.s("image"), d.s("headline"), d.s("text"),
                d.opt("active") != false, d.i("order"), d.s("imageMobile"), d.s("channelId"), marcoDe(d.optJSONObject("frame")), d.s("logo").trim(), d.optBoolean("logoOff"), d.s("video").trim())
        }.filter { it.active }.sortedBy { it.order }
        val site = j.optJSONArray("site") ?: JSONArray()
        var rows = emptyList<FeatRow>()
        var cl = emptyList<Coll>()
        for (k in 0 until site.length()) {
            val r = site.optJSONObject(k) ?: continue
            val d = r.optJSONObject("data") ?: continue
            when (r.s("id")) {
                "config" -> { siteLogo = d.s("logo"); applyClosed(d); avatarLib = d.optJSONArray("avatars")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.startsWith("http") } } ?: emptyList() }
                "live" -> live = runCatching { parseLive(d) }.getOrNull()
                "collections" -> {
                    val la = d.optJSONArray("list") ?: JSONArray()
                    cl = (0 until la.length()).mapNotNull { x ->
                        val co = la.optJSONObject(x) ?: return@mapNotNull null
                        Coll(co.s("id"), co.s("name"), co.s("tagline").trim(), co.s("image").trim(), co.strs("items"),
                            co.s("style"), co.s("logo").trim(), co.s("color").trim(), co.strs("row"))
                    }
                }
                "rows" -> {
                    val ra = d.optJSONArray("rows") ?: JSONArray()
                    rows = (0 until ra.length()).mapNotNull { x ->
                        val ro = ra.optJSONObject(x) ?: return@mapNotNull null
                        val ia = ro.optJSONArray("items") ?: JSONArray()
                        FeatRow(ro.s("id"), ro.s("title"), (0 until ia.length()).mapNotNull { y ->
                            ia.optJSONObject(y)?.let { FeatItem(it.s("titleId"), it.s("label"), it.s("image")) }
                        })
                    }
                }
            }
        }
        featRows = rows
        colls = cl
        loaded = true
    }

    suspend fun refreshCatalog() {
        // antes de enterarse de un cierre, confirma si esta cuenta es la del admin: así al admin nunca le aparece el cartel
        if (session != null && !isOwner) checkOwner()
        try {
            val t = Api.call("GET", "/rest/v1/titles?select=id,data")
            val b = Api.call("GET", "/rest/v1/banners?select=id,data")
            val s = Api.call("GET", "/rest/v1/site?select=id,data")
            val j = JSONObject().put("titles", JSONArray(t)).put("banners", JSONArray(b)).put("site", JSONArray(s))
            applyCatalog(j)
            offline = false
            withContext(Dispatchers.IO) { runCatching { cacheFile.writeText(j.toString()) } }
        } catch (e: Exception) {
            offline = true
            loaded = true
        }
        refreshTop10()
    }

    suspend fun refreshTop10() {
        runCatching {
            val a = JSONArray(Api.call("POST", "/rest/v1/rpc/top10", "{}"))
            top10 = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.s("title_id") }
        }
    }

    /* ---------- cuenta ---------- */

    private fun saveSession(j: JSONObject) {
        val user = j.optJSONObject("user")
        val s = Session(
            j.s("access_token"), j.s("refresh_token"), user?.s("id") ?: session?.userId ?: "",
            user?.s("email") ?: session?.email ?: "",
            System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600),
            // la foto de perfil que eligió en la web (a1 / a2) viene en los datos del usuario
            user?.optJSONObject("user_metadata")?.s("avatar") ?: session?.avatar ?: ""
        )
        session = s
        prefs.edit().putString("session", JSONObject()
            .put("access", s.access).put("refresh", s.refresh).put("userId", s.userId)
            .put("email", s.email).put("expiresAt", s.expiresAt).put("avatar", s.avatar).toString()).apply()
    }

    suspend fun login(email: String, pass: String) {
        val body = JSONObject().put("email", email).put("password", pass).toString()
        saveSession(JSONObject(Api.call("POST", "/auth/v1/token?grant_type=password", body)))
        refreshUser()
    }

    /**
     * Crea la cuenta (igual que la web: nombre y foto de perfil en los datos del usuario).
     * Devuelve false si Supabase pide confirmar el email antes de poder entrar.
     */
    suspend fun signup(email: String, pass: String, name: String = "", avatar: String = ""): Boolean {
        val body = JSONObject().put("email", email).put("password", pass)
            .put("data", JSONObject().put("name", name).put("avatar", avatar).put("lang", if (I18n.en) "en" else "es")).toString()
        val r = JSONObject(Api.call("POST", "/auth/v1/signup", body))
        if (r.s("access_token").isNotBlank()) { saveSession(r); refreshUser(); return true }
        return runCatching { login(email, pass); true }.getOrDefault(false)
    }

    /** Cambia la foto de perfil (la misma que se ve en la web). */
    suspend fun setAvatar(avatar: String) {
        val tk = token() ?: return
        Api.call("PUT", "/auth/v1/user", JSONObject().put("data", JSONObject().put("avatar", avatar)).toString(), tk)
        val cur = session ?: return
        session = cur.copy(avatar = avatar)
        prefs.edit().putString("session", JSONObject(prefs.getString("session", "{}") ?: "{}").put("avatar", avatar).toString()).apply()
    }

    /** Agrega varios títulos a Mi lista de una vez (los favoritos elegidos al crear la cuenta). */
    suspend fun addToList(ids: List<String>) {
        val tk = token() ?: return
        val uid = session?.userId ?: return
        val add = ids.filter { it !in myList }.distinct()
        if (add.isEmpty()) return
        myList = add + myList
        val rows = org.json.JSONArray(); add.forEach { rows.put(JSONObject().put("user_id", uid).put("title_id", pfKey(it))) }
        runCatching { Api.call("POST", "/rest/v1/user_lists", rows.toString(), tk, "return=minimal") }
    }

    /* ---------- activar la tele desde el celular ---------- */

    private fun unquote(s: String) = s.trim().trim('"')

    suspend fun tvCreate(code: String, secret: String): Boolean {
        val body = JSONObject().put("p_code", code).put("p_secret", secret).toString()
        return unquote(Api.call("POST", "/rest/v1/rpc/tv_code_create", body)) == "true"
    }

    suspend fun tvStatus(code: String, secret: String): String {
        val body = JSONObject().put("p_code", code).put("p_secret", secret).toString()
        return unquote(Api.call("POST", "/rest/v1/rpc/tv_code_status", body))
    }

    suspend fun tvFinish(code: String, secret: String) {
        val body = JSONObject().put("code", code).put("secret", secret).toString()
        saveSession(JSONObject(Api.call("POST", "/functions/v1/tv-login", body)))
        refreshUser()
    }

    fun logout() {
        session = null; myList = emptyList(); progress = emptyList(); isOwner = false
        profiles = emptyList(); profile = null; lastMeta = null
        prefs.edit().remove("session").remove("owner").apply()
    }

    /** Token válido (lo renueva si está por vencer). */
    // Un solo pedido de renovación a la vez: si dos partes de la app (lista, progreso, catálogo…)
    // renuevan al mismo tiempo con el mismo refresh_token, el segundo pedido falla y antes eso
    // cerraba la sesión sola.
    private val tokenLock = kotlinx.coroutines.sync.Mutex()

    suspend fun token(): String? {
        val first = session ?: return null
        if (first.expiresAt - 60 > System.currentTimeMillis() / 1000) return first.access
        return tokenLock.withLock {
            val s = session ?: return@withLock null
            if (s.expiresAt - 60 > System.currentTimeMillis() / 1000) return@withLock s.access // otro ya lo renovó
            try {
                val body = JSONObject().put("refresh_token", s.refresh).toString()
                saveSession(JSONObject(Api.call("POST", "/auth/v1/token?grant_type=refresh_token", body)))
                session?.access
            } catch (e: Api.HttpError) {
                // solo si Supabase dice de verdad que la sesión ya no sirve (no por límite de pedidos, etc.)
                if (e.code == 400 || e.code == 401 || e.code == 403) logout()
                null
            } catch (e: Exception) { null }
        }
    }

    /** Cambia el idioma de la app y vuelve a armar el catálogo con los textos de ese idioma. */
    fun applyLang(en: Boolean) {
        prefs.edit().putString("lang", if (en) "en" else "es").apply()
        if (I18n.en == en) return
        I18n.en = en
        lastCatalog?.let { runCatching { applyCatalog(it) } }
        liveRaw?.let { r -> runCatching { live = parseLive(if (en) I18n.loc(r) else r) } }
    }

    /** Elegido desde la app: se guarda en la cuenta, así vale también en la web y en las otras apps. */
    suspend fun setLang(en: Boolean) {
        applyLang(en)
        val tk = token() ?: return
        runCatching { Api.call("PUT", "/auth/v1/user", JSONObject().put("data", JSONObject().put("lang", if (en) "en" else "es")).toString(), tk) }
    }

    suspend fun refreshUser() {
        checkOwner()
        val tk = token() ?: return
        // sesiones ya iniciadas antes de esta versión: trae la foto de perfil elegida en la web
        runCatching {
            val u = JSONObject(Api.call("GET", "/auth/v1/user", token = tk))
            val av = u.optJSONObject("user_metadata")?.s("avatar") ?: ""
            parseProfiles(u.optJSONObject("user_metadata"))
            // idioma elegido en la cuenta (web, tele o celular)
            val lg = u.optJSONObject("user_metadata")?.s("lang") ?: ""
            // cuentas de antes (sin idioma guardado): en español, como siempre
            applyLang(lg == "en")
            val cur = session
            if (cur != null && cur.avatar != av) {
                session = cur.copy(avatar = av)
                prefs.edit().putString("session", JSONObject(prefs.getString("session", "{}") ?: "{}").put("avatar", av).toString()).apply()
            }
        }
        if (profiles.isEmpty()) parseProfiles(lastMeta)
        loadMine()
    }

    /** Mi lista y Seguir viendo del perfil elegido (no se mezclan entre perfiles). */
    suspend fun loadMine() {
        val tk = token() ?: return
        runCatching {
            val a = JSONArray(Api.call("GET", "/rest/v1/user_lists?select=title_id&order=created_at.desc", token = tk))
            myList = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.s("title_id") }.filter { pfMine(it) }.map { pfStrip(it) }
        }
        runCatching {
            val a = JSONArray(Api.call("GET", "/rest/v1/watch_progress?select=*&order=updated_at.desc", token = tk))
            progress = (0 until a.length()).mapNotNull { k ->
                val o = a.optJSONObject(k) ?: return@mapNotNull null
                if (!pfMine(o.s("title_id"))) return@mapNotNull null
                val w = o.optJSONArray("watched")
                val po = o.optJSONObject("positions")
                val pos = HashMap<String, Pair<Long, Long>>()
                po?.keys()?.forEach { kk -> po.optJSONObject(kk)?.let { v -> pos[kk] = v.optLong("t") to v.optLong("d") } }
                Progress(pfStrip(o.s("title_id")), o.s("last_season").toIntOrNull(), o.s("last_episode").toIntOrNull(),
                    if (w == null) emptyList() else (0 until w.length()).map { w.optString(it) }, o.s("updated_at"), pos)
            }
        }
    }

    suspend fun toggleList(id: String) {
        val tk = token() ?: return
        val uid = session?.userId ?: return
        val on = id in myList
        myList = if (on) myList - id else listOf(id) + myList
        runCatching {
            if (on) Api.call("DELETE", "/rest/v1/user_lists?user_id=eq.$uid&title_id=eq.${enc(pfKey(id))}", token = tk)
            else Api.call("POST", "/rest/v1/user_lists", JSONObject().put("user_id", uid).put("title_id", pfKey(id)).toString(), tk, "return=minimal")
        }
    }

    suspend fun recordWatch(id: String, season: Int?, episode: Int?) {
        val tk = token() ?: return
        val uid = session?.userId ?: return
        val prev = progress.firstOrNull { it.titleId == id }
        val watched = LinkedHashSet(prev?.watched ?: emptyList())
        // misma clave que la web ("T-E"), así lo visto en la tele también figura como visto en la web
        // abrir un capítulo ya no lo marca como visto: se marca al terminarlo (ver savePos)
        val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
        val p = Progress(id, season, episode, watched.toList(), now, prev?.positions ?: emptyMap())
        progress = listOf(p) + progress.filter { it.titleId != id }
        val row = JSONObject().put("user_id", uid).put("title_id", pfKey(id))
            .put("last_season", season ?: JSONObject.NULL).put("last_episode", episode ?: JSONObject.NULL)
            .put("watched", JSONArray(watched.toList())).put("updated_at", now)
        runCatching { Api.call("POST", "/rest/v1/watch_progress", row.toString(), tk, "resolution=merge-duplicates,return=minimal") }
    }

    /** Segundo guardado (y duración) de esa película o capítulo, si hay. */
    fun getPos(id: String, season: Int?, episode: Int?): Pair<Long, Long>? =
        progress.firstOrNull { it.titleId == id }?.positions?.get(posKey(season, episode))

    /** Guarda el minuto por el que vas (lo mismo que hace la web) para poder seguir desde ahí. */
    suspend fun savePos(id: String, season: Int?, episode: Int?, tSec: Long, dSec: Long) {
        if (dSec <= 0) return
        val tk = token() ?: return
        val uid = session?.userId ?: return
        val row = progress.firstOrNull { it.titleId == id } ?: return
        val k = posKey(season, episode)
        val pos = HashMap(row.positions)
        val done = posDone(tSec, dSec)
        if (done) pos.remove(k) else pos[k] = tSec to dSec
        val watched = LinkedHashSet(row.watched)
        if (done && season != null && episode != null) watched += "$season-$episode"
        progress = progress.map { if (it.titleId == id) it.copy(positions = pos, watched = watched.toList()) else it }
        val jo = JSONObject(); pos.forEach { (kk, v) -> jo.put(kk, JSONObject().put("t", v.first).put("d", v.second)) }
        // upsert solo con "positions": no toca el resto de la fila (temporada, vistos, fecha)
        val body = JSONObject().put("user_id", uid).put("title_id", pfKey(id)).put("positions", jo)
        if (done) body.put("watched", JSONArray(watched.toList()))
        runCatching { Api.call("POST", "/rest/v1/watch_progress", body.toString(), tk, "resolution=merge-duplicates,return=minimal") }
    }

    /** Para guardar aunque la pantalla del reproductor ya se haya cerrado. */
    val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    suspend fun removeProgress(id: String) {
        val tk = token() ?: return
        val uid = session?.userId ?: return
        progress = progress.filter { it.titleId != id }
        runCatching { Api.call("DELETE", "/rest/v1/watch_progress?user_id=eq.$uid&title_id=eq.${enc(pfKey(id))}", token = tk) }
    }

    private val lastViews = HashMap<String, Long>()
    suspend fun trackView(id: String) {
        val now = System.currentTimeMillis()
        if ((lastViews[id] ?: 0) > now - 10 * 60_000) return
        lastViews[id] = now
        runCatching {
            Api.call("POST", "/rest/v1/title_views", JSONObject().put("title_id", id).put("viewer", viewerId).toString(), prefer = "return=minimal")
        }
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /** Lo que se reproduce al tocar "Ver" (mismo criterio que el sitio). */
    data class Target(val url: String, val season: Int?, val episode: Int?, val label: String, val cont: Boolean)

    fun playTarget(t: Title): Target? {
        if (t.isSoon) return null
        val p = progress.firstOrNull { it.titleId == t.id }
        if (!t.isSerie) return if (isHttp(t.url)) {
            val res = posResumable(p?.positions?.get("m"))
            Target(t.url, null, null, if (res) L("Continuar", "Continue") else if (p != null) L("Volver a ver", "Watch again") else L("Ver", "Watch"), res)
        } else null
        val eps = t.seasons.filter { !it.soon }.flatMap { s -> s.episodes.filter { it.ready }.map { s to it } }
        if (eps.isEmpty()) return null
        var i = 0; var cont = false
        if (p != null) {
            val j = eps.indexOfFirst { it.first.number == p.season && it.second.number == p.episode }
            // si el último capítulo quedó a medias, se sigue en ese mismo; si no, el siguiente
            if (j >= 0) {
                val wk = "${p.season}-${p.episode}"
                // se sigue en el mismo capítulo si quedó a medias o si todavía no lo terminaste
                i = if (posResumable(p.positions[posKey(p.season, p.episode)]) || wk !in p.watched || j + 1 >= eps.size) j else j + 1; cont = true
            }
        }
        val (s, e) = eps[i]
        return Target(e.url, s.number, e.number, "${if (cont) L("Continuar", "Continue") else L("Ver", "Watch")} ${L("T", "S")}${s.number}:E${e.number}", cont)
    }

    /** ¿Se puede "empezar desde el principio"? Solo si lo que se va a reproducir está a medias. */
    fun canRestart(t: Title, tg: Target?): Boolean = tg != null && posResumable(getPos(t.id, tg.season, tg.episode))

    /** Capítulos con enlace para reproducir, en orden. */
    fun flatPlayable(t: Title): List<Pair<Season, Episode>> =
        t.seasons.filter { !it.soon }.sortedBy { it.number }.flatMap { s -> s.episodes.filter { it.ready }.sortedBy { it.number }.map { s to it } }

    /** El capítulo que sigue después de este (para pasar solo al terminar). */
    fun nextAfter(t: Title, season: Int?, episode: Int?): Pair<Season, Episode>? {
        if (season == null || episode == null) return null
        val eps = flatPlayable(t)
        val i = eps.indexOfFirst { it.first.number == season && it.second.number == episode }
        return if (i in eps.indices && i + 1 < eps.size) eps[i + 1] else null
    }
}


/**
 * Reparte filas especiales (filas destacadas y colecciones) entre las filas comunes, en lugares al azar
 * pero fijos durante la sesión (como en la web): cada especial va después de una fila común distinta,
 * así nunca quedan dos seguidas. Si hay más especiales que filas comunes, las que sobran van al final.
 */
fun <T> mixSpecials(rows: List<T>, specials: List<T>): List<T> {
    if (specials.isEmpty()) return rows
    val r = kotlin.random.Random(Store.bannerSeed xor 0x5EEDL)
    val sp = specials.shuffled(r)
    val slots = rows.indices.shuffled(r).take(sp.size).sorted()
    val at = slots.withIndex().associate { (i, s) -> s to sp[i] }
    val out = ArrayList<T>(rows.size + sp.size)
    rows.forEachIndexed { i, row -> out += row; at[i]?.let { out += it } }
    out += sp.drop(slots.size)
    return out
}
