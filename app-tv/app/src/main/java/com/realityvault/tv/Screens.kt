package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/* ---------------- navegación ---------------- */

sealed class Screen {
    data object Splash : Screen()
    data object Home : Screen()
    data object Series : Screen()
    data object Movies : Screen()
    data object MyList : Screen()
    data object Search : Screen()
    data object Account : Screen()
    /** Guía de la TV en vivo (pestaña "En vivo"). */
    data object Live : Screen()
    /** Mirando un canal en vivo. */
    data class LiveTv(val channelId: String) : Screen()
    data class Detail(val id: String) : Screen()
    data class Player(val titleId: String, val url: String, val season: Int?, val episode: Int?, val trailer: Boolean = false, val extra: Boolean = false, val restart: Boolean = false) : Screen()
    /** required = true: es la puerta de entrada obligatoria, no se puede saltear. */
    data class Login(val then: Screen? = null, val required: Boolean = false) : Screen()
    data class Person(val name: String) : Screen()
    data class Collection(val id: String) : Screen()
}

/** Guarda dónde estaba parado el usuario en cada pantalla para volver justo ahí. */
class Memory {
    val lists = HashMap<String, LazyListState>()
    val grids = HashMap<String, LazyGridState>()
    val focus = HashMap<String, String>()
    fun list(k: String) = lists.getOrPut(k) { LazyListState() }
    fun grid(k: String) = grids.getOrPut(k) { LazyGridState() }
}

class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Splash)
    val top get() = stack.last()
    val memory = Memory()
    // abrir una ficha de nuevo arranca siempre desde la primera temporada
    fun go(s: Screen) { if (s is Screen.Detail) listOf("season-", "dtab-", "dzone-", "dcel-").forEach { memory.focus.remove(it + s.id) }; stack.add(s) }
    /** A una sección del menú: siempre se ve desde el principio, con las filas en la primera. */
    fun section(s: Screen) { memory.focus.keys.removeAll { it.startsWith("esc-") || it.startsWith("rej-") }; stack.clear(); stack.add(s) }
    fun back(): Boolean { if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }; return false }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }

    /** Ver algo: pide cuenta igual que el sitio. */
    fun play(t: Title, url: String, season: Int?, episode: Int?, restart: Boolean = false) {
        val p = Screen.Player(t.id, url, season, episode, restart = restart)
        if (Store.session == null) go(Screen.Login(p)) else go(p)
    }

    /** Ver un extra de temporada: no cuenta para "Seguir viendo" ni para el siguiente capítulo. */
    fun playExtra(t: Title, url: String) {
        val p = Screen.Player(t.id, url, null, null, extra = true)
        if (Store.session == null) go(Screen.Login(p)) else go(p)
    }
}

/* ---------------- buscar ---------------- */

// Misma idea que el buscador de la web: sin acentos, tolera errores de tipeo y ordena por relevancia.
private fun nrm(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        .replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()

private fun levMax(a: String, b: String, max: Int): Int {
    if (kotlin.math.abs(a.length - b.length) > max) return max + 1
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1); cur[0] = i; var rmin = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (cur[j] < rmin) rmin = cur[j]
        }
        if (rmin > max) return max + 1
        prev = cur
    }
    return prev[b.length]
}

private fun wordScore(qw: String, words: List<String>): Double {
    var best = 0.0
    for (w in words) {
        if (w.isEmpty()) continue
        val s = when {
            w == qw -> 10.0
            w.startsWith(qw) -> 8.0
            qw.length >= 3 && w.contains(qw) -> 5.0
            qw.length >= 4 -> {
                val max = if (qw.length >= 7) 2 else 1
                val d = minOf(levMax(qw, w, max), levMax(qw, w.take(qw.length), max))
                if (d <= max) (6 - d).toDouble() else 0.0
            }
            else -> 0.0
        }
        if (s > best) best = s
    }
    return best
}

fun searchTitles(q: String, pub: List<Title>): List<Title> {
    val qn = nrm(q); if (qn.isBlank()) return emptyList()
    val qws = qn.split(" ")
    return pub.mapNotNull { t ->
        val tt = nrm(t.title)
        val fields = listOf(tt to 6.0, t.genres.joinToString(" ") { nrm(it) } to 2.5, t.cast.joinToString(" ") { nrm(it.name) } to 3.0)
        val long = nrm(t.tagline + " " + t.description)
        var total = 0.0
        for (qw in qws) {
            var best = 0.0
            for ((txt, w) in fields) { if (txt.isEmpty()) continue; val s = wordScore(qw, txt.split(" ")) * w / 6.0; if (s > best) best = s }
            if (best == 0.0 && long.contains(qw)) best = 1.0
            if (best == 0.0) return@mapNotNull null
            total += best
        }
        if (tt.startsWith(qn)) total += 20 else if (tt.contains(qn)) total += 10
        t to total
    }.sortedByDescending { it.second }.map { it.first }
}

/* ---------------- cuenta ---------------- */

@Composable
fun EmailLogin(nav: Nav, done: () -> Unit, note: String?, required: Boolean = false, onBack: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var active by remember { mutableStateOf("email") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val kbReq = remember { FocusRequester() }
    AutoFocus(kbReq)
    fun run(signup: Boolean) {
        if (busy) return
        if (!email.contains("@") || pass.length < 6) { err = L("Escribí tu email y una contraseña de al menos 6 caracteres.", "Enter your email and a password of at least 6 characters."); return }
        busy = true; err = ""
        scope.launch {
            try {
                if (signup) {
                    val ok = Store.signup(email.trim(), pass)
                    // si el proyecto pide confirmar el email, no hay sesión todavía: se lo decimos en vez de seguir como si nada
                    if (!ok && Store.session == null) { err = L("Te mandamos un email para confirmar la cuenta. Confirmalo y después tocá Entrar.", "We sent you an email to confirm the account. Confirm it and then tap Sign in."); busy = false; return@launch }
                } else Store.login(email.trim(), pass)
                done()
            }
            catch (e: Exception) {
                err = when {
                    e is Api.HttpError && e.code == 400 && !signup -> L("Email o contraseña incorrectos.", "Wrong email or password.")
                    e is Api.HttpError -> e.message ?: L("No se pudo entrar.", "Couldn't sign in.")
                    else -> L("Sin conexión. Probá de nuevo.", "No connection. Try again.")
                }
            }
            busy = false
        }
    }
    Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF2A1520), Color.Black), radius = 1400f)), contentAlignment = Alignment.Center) {
        Row(Modifier.width(900.dp), horizontalArrangement = Arrangement.spacedBy(56.dp)) {
            Column(Modifier.width(380.dp)) {
                if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, Modifier.width(220.dp).height(42.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else LocalLogo(Modifier.width(220.dp).height(42.dp))
                Spacer(Modifier.height(18.dp))
                Text(note ?: L("Entrá con tu cuenta para ver series y películas", "Sign in to watch series and movies"), style = ts(14, color = C.fg2))
                Spacer(Modifier.height(22.dp))
                TvFieldChip("EMAIL", email, active == "email") { active = "email" }
                Spacer(Modifier.height(10.dp))
                TvFieldChip(L("CONTRASEÑA", "PASSWORD"), pass, active == "password", masked = true) { active = "password" }
                if (err.isNotBlank()) { Spacer(Modifier.height(12.dp)); Text(err, style = ts(13, FontWeight.Bold, C.accent)) }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PillButton(if (busy) L("Entrando…", "Signing in…") else L("Entrar", "Sign in"), { run(false) }, icon = null)
                    TextButtonTv(L("Crear cuenta", "Create account"), { run(true) })
                }
                Spacer(Modifier.height(10.dp))
                TextButtonTv(if (note == null) L("Volver", "Back") else L("Ahora no", "Not now"), { if (note == null || required) onBack() else nav.back() })
            }
            TvKeyboard(
                onChar = { c -> if (active == "email") email += c else pass += c },
                onBackspace = { if (active == "email") email = email.dropLast(1) else pass = pass.dropLast(1) },
                onDone = { run(false) },
                doneLabel = L("Entrar ✓", "Sign in ✓"),
                modifier = Modifier.width(460.dp),
                firstReq = kbReq
            )
        }
    }
}

@Composable
fun AccountScreen(nav: Nav) {
    val s = Store.session; val sc = rememberCoroutineScope()
    val menu = LocalMenu.current; val viva = LocalViva.current; val fm = LocalFocusManager.current
    val req = remember { FocusRequester() }
    AutoFocus(req, menu.foco)
    LaunchedEffect(viva) { if (viva) menu.oculto = false; Intro.lista = true }
    Box(
        Modifier.fillMaxSize().background(Tono(0f, 0f, false).color())
            .onPreviewKeyEvent { e -> if (menu.abierto) menu.tecla(e, nav) else false }
            // arriba de todo no queda nada más: se pasa al menú
            .onKeyEvent { e -> if (e.baja && e.key == Key.DirectionUp) { if (!fm.moveFocus(FocusDirection.Up) && !e.repite) menu.abrir(nav); true } else if (e.baja && e.key == Key.Menu) { menu.abrir(nav); true } else false }
    ) {
        Row(Modifier.padding(start = PadX, end = PadX, top = 92.dp).graphicsLayer { alpha = if (menu.abierto) .5f else 1f }, horizontalArrangement = Arrangement.spacedBy(56.dp)) {
            Column(Modifier.width(470.dp)) {
                Text(if (s != null) L("Mi cuenta", "My account") else L("Entrar", "Sign in"), style = td(40))
                if (s != null) {
                    Text(s.email, style = ts(16, color = Tenue), maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                    // los perfiles: con otro se cambia, con el que está en uso se edita
                    Row(Modifier.padding(top = 30.dp).offset(x = (-10).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Store.profiles.forEach { p -> val mio = p.id == Store.profile?.id
                            PerfilTv(p.name, if (mio) L("Editar", "Edit") else L("Cambiar", "Switch"), mio, if (mio) req else null, { if (mio) PfUi.open = "edit" else sc.launch { Store.useProfile(p); nav.section(Screen.Home) } }) { ProfileAvatar(p, 66.dp) }
                        }
                        if (Store.profiles.size < 5) PerfilTv(L("Agregar", "Add"), "", false, null, { PfUi.open = "new" }) { Box(Modifier.size(66.dp).background(Color.White.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) { Text("+", style = ts(28, color = Color.White)) } }
                    }
                    Spacer(Modifier.height(34.dp))
                    TextButtonTv(L("Cerrar sesión", "Sign out"), { Store.logout(); nav.section(Screen.Home) })
                } else {
                    Text(L("Con tu cuenta podés ver capítulos, guardar series en Mi lista y seguir donde dejaste.", "With your account you can watch episodes, save series to My List and pick up where you left off."), style = ts(16, color = Tenue), modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
                    TextButtonTv(L("Entrar o crear cuenta", "Sign in or create account"), { nav.go(Screen.Login()) }, requester = req)
                }
            }
            Column(Modifier.padding(top = 14.dp)) {
                // idioma de toda la app: se guarda en la cuenta (vale también en la web y en el celular)
                Text(L("Idioma", "Language"), style = ts(17, FontWeight.Bold, Color.White))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TextButtonTv((if (!I18n.en) "✓  " else "") + "Español", { sc.launch { Store.setLang(false) } })
                    TextButtonTv((if (I18n.en) "✓  " else "") + "English", { sc.launch { Store.setLang(true) } })
                }
                Spacer(Modifier.height(38.dp))
                AboutSection()
            }
        }
    }
}

/** Foto redonda con el nombre abajo; al pararse encima dice qué hace OK. */
@Composable
private fun PerfilTv(nombre: String, accion: String, enUso: Boolean, req: FocusRequester?, ok: () -> Unit, foto: @Composable () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Column(Modifier.width(86.dp).onFocusChanged { f = it.hasFocus }, horizontalAlignment = Alignment.CenterHorizontally) {
        Focusable(ok, Modifier.size(66.dp), shape = CircleShape, scale = 1.1f, requester = req) { foto() }
        Text(if (f && accion.isNotBlank()) accion else nombre, style = ts(13, FontWeight.Bold, Color.White.copy(alpha = if (f || enUso) 1f else .6f)), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
    }
}

/* ---------------- acerca de / actualizaciones ---------------- */

@Composable
private fun AboutSection() {
    val scope = rememberCoroutineScope()
    Column {
        Text(L("Acerca de", "About"), style = ts(17, FontWeight.Bold, Color.White))
        Text(L("Versión ${BuildConfig.VERSION_NAME}", "Version ${BuildConfig.VERSION_NAME}"), style = ts(14, color = Tenue), modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TextButtonTv(if (Updater.checking) L("Buscando…", "Checking…") else L("Buscar actualizaciones", "Check for updates"), { scope.launch { Updater.checkManually() } })
        }
        Updater.lastResult?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = ts(13, color = C.fg2))
        }
    }
}

/* ---------------- estados vacíos ---------------- */

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        StarWait()
    }
}

@Composable
fun Empty(msg: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(if (Store.offline) L("Sin conexión a internet. Revisá la red de la tele.", "No internet connection. Check the TV's network.") else msg, style = ts(20, color = C.fg2))
    }
}

@Composable
fun LocalLogo(modifier: Modifier) {
    Image(painterResource(R.drawable.site_logo), null, modifier, contentScale = ContentScale.Fit)
}

/** Pantalla que ven todos menos el admin cuando el panel tiene el sitio "cerrado". */
@Composable
fun ClosedScreen(nav: Nav, onExit: () -> Unit) {
    BackHandler { onExit() }
    val req = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    AutoFocus(req)
    Box(Modifier.fillMaxSize().background(C.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (Store.siteLogo.isNotBlank()) {
                coil.compose.AsyncImage(Store.siteLogo, null, Modifier.height(70.dp).width(300.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                Spacer(Modifier.height(34.dp))
            }
            Text(L("No disponible por ahora", "Not available right now"), style = ts(40, FontWeight.Bold, Color.White))
            Spacer(Modifier.height(12.dp))
            Text(Store.closedMsg.ifBlank { L("Estamos haciendo cambios. Volvé a intentar más tarde.", "We're making some changes. Please try again later.") }, style = ts(18, color = C.muted))
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                TextButtonTv(L("Reintentar", "Retry"), { scope.launch { Store.refreshClosed() } }, requester = req)
                TextButtonTv(L("Salir", "Exit"), onExit)
            }
        }
    }
}
