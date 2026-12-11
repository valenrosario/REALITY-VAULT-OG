package com.realityvault.mobile

import com.realityvault.tv.L
import com.realityvault.tv.I18n
import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.realityvault.tv.Api
import com.realityvault.tv.BuildConfig
import com.realityvault.tv.R
import com.realityvault.tv.Store
import com.realityvault.tv.Title
import com.realityvault.tv.Updater
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/* ---------------- sonidito al elegir un favorito ---------------- */

private class Pick(ctx: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(3)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val id = pool.load(ctx, R.raw.pick, 1)
    fun play(up: Boolean) { pool.play(id, .55f, .55f, 1, 0, if (up) 1f else .8f) }
    fun release() = pool.release()
}

/* ---------------- entrar / crear cuenta (mismos pasos que la web) ---------------- */

@Composable
fun LoginScreen(s: Screen.Login, nav: Nav) {
    // "choose": primero se elige entre iniciar sesión o crear cuenta, como en cualquier app
    var mode by remember { mutableStateOf("choose") }
    val signup = mode == "signup"
    var step by remember { mutableIntStateOf(1) }      // crear cuenta: 1 email · 2 foto · 3 nombre y contraseña · 4 favoritos
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf("") }
    val favs = remember { mutableStateListOf<String>() }
    var show by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmMail by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val kb = LocalSoftwareKeyboardController.current
    val wall = remember { Store.published().filter { it.poster.isNotBlank() }.shuffled().take(24) }

    fun done() {
        nav.memory.clear()  // cuenta nueva u otra cuenta: el inicio arranca desde arriba
        when {
            s.then != null -> nav.replace(s.then)
            s.required -> nav.section(Screen.Home)
            else -> nav.back()
        }
    }
    fun errText(e: Exception, login: Boolean): String {
        val m = (e as? Api.HttpError)?.message.orEmpty()
        return when {
            e !is Api.HttpError -> L("Sin conexión. Probá de nuevo.", "No connection. Try again.")
            Regex("already registered|already been registered", RegexOption.IGNORE_CASE).containsMatchIn(m) -> L("Ese email ya tiene una cuenta. Tocá \"Ingresá\".", "That email already has an account. Tap \"Sign in\".")
            Regex("not confirmed", RegexOption.IGNORE_CASE).containsMatchIn(m) -> L("Tenés que confirmar tu email antes de ingresar. Revisá tu correo.", "You need to confirm your email before signing in. Check your inbox.")
            Regex("rate limit", RegexOption.IGNORE_CASE).containsMatchIn(m) -> L("Demasiados intentos. Probá en unos minutos.", "Too many attempts. Try again in a few minutes.")
            Regex("signups not allowed", RegexOption.IGNORE_CASE).containsMatchIn(m) -> L("El registro está desactivado por ahora.", "Sign-ups are turned off for now.")
            login && e.code == 400 -> L("Email o contraseña incorrectos.", "Wrong email or password.")
            else -> m.ifBlank { L("No se pudo completar.", "Couldn't complete it.") }
        }
    }
    fun doLogin() {
        if (busy) return
        if (!email.contains("@") || pass.isEmpty()) { err = L("Escribí tu email y tu contraseña.", "Enter your email and password."); return }
        kb?.hide(); busy = true; err = ""
        scope.launch {
            try { Store.login(email.trim(), pass); done() } catch (e: Exception) { err = errText(e, true) }
            busy = false
        }
    }
    fun doSignup() {
        if (busy) return
        if (name.isBlank()) { err = L("Decinos cómo te llamamos.", "Tell us what to call you."); return }
        if (pass.length < 6) { err = L("La contraseña necesita al menos 6 caracteres.", "The password needs at least 6 characters."); return }
        kb?.hide(); busy = true; err = ""
        scope.launch {
            try {
                if (Store.signup(email.trim(), pass, name.trim(), avatar)) { nav.memory.clear(); step = 4 } else confirmMail = true
            } catch (e: Exception) { err = errText(e, false) }
            busy = false
        }
    }

    // atrás del sistema: vuelve un paso (o a la pantalla de elegir); en la elección, cierra si se puede
    androidx.activity.compose.BackHandler(enabled = !busy && (mode != "choose" || !s.required)) {
        when {
            confirmMail -> { confirmMail = false; mode = "login"; step = 1 }
            mode == "signup" && step in 2..3 -> { step--; err = "" }
            mode == "signup" && step == 4 -> done()
            mode != "choose" -> { mode = "choose"; err = "" }
            else -> nav.back()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // fondo: muro de pósters del catálogo que se mueve solo, oscurecido
        if (wall.isNotEmpty()) PosterWall(wall, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(
            if (mode == "choose") Brush.verticalGradient(0f to Color.Black.copy(alpha = .55f), .35f to Color.Black.copy(alpha = .35f), .62f to Color.Black.copy(alpha = .88f), 1f to Color.Black)
            else Brush.verticalGradient(0f to Color.Black.copy(alpha = .86f), 1f to Color.Black.copy(alpha = .94f))
        ))
        if (mode == "choose") {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    if (!s.required) GlassButton(Ic.close, L("Cerrar", "Close"), { nav.back() }, size = 40.dp) else Spacer(Modifier.size(40.dp))
                }
                Spacer(Modifier.weight(1f))
                if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, Modifier.width(260.dp).height(52.dp), scale = ContentScale.Fit)
                else LocalLogo(Modifier.width(260.dp).height(52.dp))
                Text(
                    if (s.then != null) L("Para ver necesitás una cuenta. Es gratis y tarda un minuto.", "You need an account to watch. It's free and takes a minute.") else L("El lugar donde viven tus realities favoritos", "The home of your favorite realities"),
                    style = ts(21, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center, lineHeight = 27.sp), modifier = Modifier.padding(top = 18.dp)
                )
                Text(L("Series, películas y especiales en un solo lugar.", "Series, movies and specials in one place."), style = ts(14.5f, color = C.fg2).copy(textAlign = TextAlign.Center), modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(30.dp))
                PillButton(L("Crear cuenta gratis", "Create free account"), { mode = "signup"; step = 1; err = "" }, Modifier.fillMaxWidth().widthIn(max = 460.dp), icon = null)
                Spacer(Modifier.height(12.dp))
                PillButton(L("Iniciar sesión", "Sign in"), { mode = "login"; err = "" }, Modifier.fillMaxWidth().widthIn(max = 460.dp), icon = null, dark = true)
                Spacer(Modifier.height(if (s.required) 34.dp else 10.dp))
                if (!s.required) Text(L("Ahora no", "Not now"), style = ts(13.5f, FontWeight.Bold, C.muted), modifier = Modifier.tap({ nav.back() }).padding(14.dp))
            }
            return@Box
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    confirmMail || (signup && step == 4) -> Spacer(Modifier.size(40.dp))
                    signup && step in 2..3 -> GlassButton(Ic.back, L("Volver", "Back"), { step--; err = "" }, size = 40.dp)
                    else -> GlassButton(Ic.back, L("Volver", "Back"), { mode = "choose"; err = "" }, size = 40.dp)
                }
            }
            Spacer(Modifier.height(if (signup && step == 4) 4.dp else 28.dp))
            if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, Modifier.width(200.dp).height(38.dp), scale = ContentScale.Fit)
            else LocalLogo(Modifier.width(200.dp).height(38.dp))
            Spacer(Modifier.height(if (signup && step == 4) 16.dp else 34.dp))

            AnimatedContent(
                targetState = Triple(signup, step, confirmMail),
                transitionSpec = { (slideInHorizontally(tween(260)) { it / 5 } + fadeIn(tween(260))) togetherWith fadeOut(tween(150)) },
                label = "auth"
            ) { (su, st, cm) ->
                Column(Modifier.fillMaxWidth().widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        cm -> {
                            Title(L("¡Listo, ", "All set, ") + "${name.trim().split(" ").first()}!", L("Te mandamos un email para confirmar tu cuenta. Abrilo, tocá el enlace y después ingresá.", "We sent you an email to confirm your account. Open it, tap the link and then sign in."))
                            Spacer(Modifier.height(22.dp))
                            PillButton(L("Ingresar", "Sign in"), { confirmMail = false; mode = "login"; step = 1; pass = "" }, Modifier.fillMaxWidth(), icon = null)
                        }
                        !su -> {
                            Title(L("Qué bueno verte de nuevo", "Great to see you again"), if (s.then != null) L("Entrá con tu cuenta para ver este video.", "Sign in to watch this video.") else L("Entrá con tu cuenta.", "Sign in with your account."))
                            Spacer(Modifier.height(22.dp))
                            Field("EMAIL", email, { email = it }, KeyboardType.Email, ImeAction.Next, onNext = { focus.moveFocus(FocusDirection.Down) })
                            Spacer(Modifier.height(12.dp))
                            Field(L("CONTRASEÑA", "PASSWORD"), pass, { pass = it }, KeyboardType.Password, ImeAction.Done, secret = !show, onDone = { doLogin() },
                                trailing = { Text(if (show) L("Ocultar", "Hide") else L("Ver", "Watch"), style = ts(12, FontWeight.Bold, C.accent), modifier = Modifier.tap({ show = !show }).padding(6.dp)) })
                            ErrLine(err)
                            Spacer(Modifier.height(20.dp))
                            PillButton(if (busy) L("Ingresando…", "Signing in…") else L("Ingresar", "Sign in"), { doLogin() }, Modifier.fillMaxWidth(), icon = null)
                            Spacer(Modifier.height(18.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(L("¿No tenés cuenta? ", "Don't have an account? "), style = ts(13.5f, color = C.fg2))
                                Text(L("Creá una gratis", "Create one for free"), style = ts(13.5f, FontWeight.Bold, C.accent), modifier = Modifier.tap({ mode = "signup"; step = 1; err = "" }).padding(vertical = 8.dp))
                            }
                        }
                        st == 1 -> {
                            Steps(1)
                            Title(L("Creá tu cuenta gratis", "Create your free account"), L("Es gratis y tarda un minuto.", "It's free and takes a minute."))
                            Spacer(Modifier.height(22.dp))
                            Field("EMAIL", email, { email = it }, KeyboardType.Email, ImeAction.Next, onNext = {
                                if (Regex("^\\S+@\\S+\\.\\S+$").matches(email.trim())) { step = 2; err = "" } else err = L("Revisá el email, no parece válido.", "Check the email, it doesn't look valid.")
                            })
                            ErrLine(err)
                            Spacer(Modifier.height(20.dp))
                            PillButton(L("Continuar", "Continue"), { if (Regex("^\\S+@\\S+\\.\\S+$").matches(email.trim())) { step = 2; err = ""; kb?.hide() } else err = L("Revisá el email, no parece válido.", "Check the email, it doesn't look valid.") }, Modifier.fillMaxWidth(), icon = null)
                            Spacer(Modifier.height(18.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(L("¿Ya tenés cuenta? ", "Already have an account? "), style = ts(13.5f, color = C.fg2))
                                Text(L("Ingresá", "Sign in"), style = ts(13.5f, FontWeight.Bold, C.accent), modifier = Modifier.tap({ mode = "login"; err = "" }).padding(vertical = 8.dp))
                            }
                        }
                        st == 2 -> {
                            Steps(2)
                            Title(L("Elegí tu foto de perfil", "Choose your profile photo"), L("Así te vamos a ver en REALITY VAULT.", "This is how we'll see you on REALITY VAULT."))
                            Spacer(Modifier.height(26.dp))
                            AvatarPicker(avatar) { avatar = it }
                            Spacer(Modifier.height(26.dp))
                            PillButton(L("Continuar", "Continue"), { if (avatar.isNotBlank()) step = 3 }, Modifier.fillMaxWidth(), icon = null, dark = avatar.isBlank())
                        }
                        st == 3 -> {
                            Steps(3)
                            Title(L("Casi listo", "Almost done"), L("Un último paso para tener tu cuenta.", "One last step to get your account."))
                            Spacer(Modifier.height(22.dp))
                            Field(L("¿CÓMO TE LLAMAMOS?", "WHAT SHOULD WE CALL YOU?"), name, { if (it.length <= 40) name = it }, KeyboardType.Text, ImeAction.Next, onNext = { focus.moveFocus(FocusDirection.Down) })
                            Spacer(Modifier.height(12.dp))
                            Field(L("CONTRASEÑA (MÍNIMO 6 CARACTERES)", "PASSWORD (AT LEAST 6 CHARACTERS)"), pass, { pass = it }, KeyboardType.Password, ImeAction.Done, secret = !show, onDone = { doSignup() },
                                trailing = { Text(if (show) L("Ocultar", "Hide") else L("Ver", "Watch"), style = ts(12, FontWeight.Bold, C.accent), modifier = Modifier.tap({ show = !show }).padding(6.dp)) })
                            ErrLine(err)
                            Spacer(Modifier.height(20.dp))
                            PillButton(if (busy) L("Creando tu cuenta…", "Creating your account…") else L("Crear mi cuenta", "Create my account"), { doSignup() }, Modifier.fillMaxWidth(), icon = null)
                        }
                        else -> FavPicker(favs, busy) { skip ->
                            if (busy) return@FavPicker
                            busy = true
                            scope.launch { if (!skip && favs.isNotEmpty()) Store.addToList(favs.toList()); busy = false; done() }
                        }
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun Steps(n: Int) {
    Text(L("PASO $n DE 4", "STEP $n OF 4"), style = ts(11, FontWeight.Bold, C.accent).copy(letterSpacing = 2.sp))
    Row(Modifier.padding(top = 8.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(4) { i -> Box(Modifier.width(34.dp).height(4.dp).clip(RoundedCornerShape(9.dp)).background(if (i < n) C.accent else Color.White.copy(alpha = .2f))) }
    }
}

@Composable
private fun Title(h: String, sub: String) {
    Text(h, style = ts(26, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center))
    Text(sub, style = ts(14.5f, color = C.fg2).copy(textAlign = TextAlign.Center), modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun ErrLine(err: String) {
    if (err.isNotBlank()) Text(err, style = ts(13, FontWeight.Bold, Color(0xFFFF8A8A)).copy(textAlign = TextAlign.Center), modifier = Modifier.padding(top = 12.dp))
}

/** Las mismas dos fotos de perfil que la web, con un estallido de brillitos al elegir. */
@Composable
fun AvatarPicker(selected: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val sfx = remember { Pick(ctx) }
    DisposableEffect(Unit) { onDispose { sfx.release() } }
    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        listOf("a1", "a2").forEach { k ->
            val on = selected == k
            val pop = remember { Animatable(1f) }
            val burst = remember { Animatable(0f) }
            val scope = rememberCoroutineScope()
            Box(contentAlignment = Alignment.Center) {
                Sparks(burst.value, 56f)
                Box(
                    Modifier.size(118.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = if (selected.isBlank() || on) 1f else .5f }
                        .clip(CircleShape).border(3.dp, if (on) C.accent else Color.Transparent, CircleShape)
                        .tap({
                            onPick(k); sfx.play(true)
                            scope.launch { pop.snapTo(.86f); pop.animateTo(1f, spring(dampingRatio = .4f, stiffness = Spring.StiffnessMediumLow)) }
                            scope.launch { burst.snapTo(0f); burst.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
                        }, 1f)
                ) {
                    androidx.compose.foundation.Image(painterResource(avatarRes(k)!!), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                if (on) Box(Modifier.align(Alignment.BottomEnd).size(30.dp).background(C.accent, CircleShape).border(2.dp, Color.Black, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Ic.check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Brillitos que salen disparados en círculo (progreso 0 → 1). */
@Composable
private fun Sparks(p: Float, radius: Float) {
    if (p <= 0f || p >= 1f) return
    val colors = listOf(Color(0xFFFF2E93), Color(0xFFFF9A5A), Color.White, Color(0xFFFFD36B))
    Canvas(Modifier.size(1.dp)) {
        repeat(12) { i ->
            val a = i / 12f * 6.283f + .3f
            val d = (radius + 42f * p) * density
            drawCircle(colors[i % 4].copy(alpha = 1f - p), radius = (4.5f - 3f * p) * density, center = Offset(cos(a) * d, sin(a) * d))
        }
    }
}

/** Paso 4: "Armemos tu inicio". Se guardan en Mi lista y alimentan "Para vos". */
@Composable
private fun FavPicker(favs: MutableList<String>, busy: Boolean, onFinish: (skip: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val sfx = remember { Pick(ctx) }
    DisposableEffect(Unit) { onDispose { sfx.release() } }
    val pool = remember { Store.published().filter { it.poster.isNotBlank() }.shuffled().take(12) }
    Steps(4)
    Title(L("Armemos tu inicio", "Let's set up your home"), L("Elegí lo que te gusta: lo guardamos en Mi lista y te recomendamos según tus gustos.", "Pick what you like: we'll save it in My List and recommend things based on your taste."))
    Spacer(Modifier.height(20.dp))
    pool.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { t -> FavCard(t, t.id in favs, Modifier.weight(1f)) {
                val adding = t.id !in favs
                if (adding) favs.add(t.id) else favs.remove(t.id)
                sfx.play(adding)
            } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Spacer(Modifier.height(10.dp))
    PillButton(
        if (busy) L("Guardando…", "Saving…") else if (favs.isNotEmpty()) L("Guardar y entrar", "Save and enter") else L("Entrar a REALITY VAULT", "Enter REALITY VAULT"),
        { onFinish(false) }, Modifier.fillMaxWidth(), icon = null
    )
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (favs.isEmpty()) L("Elegí los que quieras · ", "Pick as many as you like · ") else "${favs.size} " + L(if (favs.size > 1) "elegidos" else "elegido", "selected") + " · ", style = ts(13, color = C.fg2))
        Text(L("Saltar", "Skip"), style = ts(13, FontWeight.Bold, C.accent), modifier = Modifier.tap({ onFinish(true) }).padding(vertical = 8.dp))
    }
}

@Composable
private fun FavCard(t: Title, on: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val pop = remember { Animatable(1f) }
    val tilt = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(modifier.aspectRatio(2f / 3f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = tilt.value }
                .clip(RoundedCornerShape(10.dp)).border(3.dp, if (on) C.accent else Color.Transparent, RoundedCornerShape(10.dp))
                .tap({
                    val adding = !on
                    onTap()
                    scope.launch {
                        if (adding) { pop.snapTo(.84f); pop.animateTo(1f, spring(dampingRatio = .38f, stiffness = Spring.StiffnessMediumLow)) }
                        else { pop.snapTo(.94f); pop.animateTo(1f, spring(dampingRatio = .6f)) }
                    }
                    if (adding) {
                        scope.launch { tilt.snapTo(-6f); tilt.animateTo(0f, spring(dampingRatio = .3f, stiffness = Spring.StiffnessLow)) }
                        scope.launch { burst.snapTo(0f); burst.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
                    }
                }, 1f)
        ) {
            PosterCard(t, Modifier.fillMaxSize())
            if (on) Box(Modifier.fillMaxSize().background(C.accent.copy(alpha = .22f)))
        }
        Sparks(burst.value, 38f)
        if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).background(C.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Ic.check, null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun Field(
    label: String, value: String, onChange: (String) -> Unit, type: KeyboardType, ime: ImeAction,
    secret: Boolean = false, onNext: () -> Unit = {}, onDone: () -> Unit = {}, trailing: (@Composable () -> Unit)? = null
) {
    Column(
        Modifier.fillMaxWidth().background(Color.White.copy(alpha = .07f), RoundedCornerShape(14.dp))
            .border(1.5.dp, Color.White.copy(alpha = .18f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(label, style = ts(10, FontWeight.Bold, C.muted))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value, onChange, singleLine = true, textStyle = ts(16, color = C.fg), cursorBrush = SolidColor(C.accent),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ime, autoCorrect = false),
                keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { onDone() }),
                modifier = Modifier.weight(1f).padding(vertical = 4.dp)
            )
            trailing?.invoke()
        }
    }
}

/* ---------------- mi cuenta ---------------- */

@Composable
fun AccountScreen(nav: Nav) {
    val s = Store.session
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(Ic.back, L("Volver", "Back"), { nav.back() }, size = 40.dp)
            Text(if (s != null) L("Mi cuenta", "My account") else L("Entrar", "Sign in"), style = ts(24, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 14.dp))
        }
        Spacer(Modifier.height(24.dp))
        if (s != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFFFFD1E6), C.accent, Color(0xFFB04C86)))), contentAlignment = Alignment.Center) {
                    val ph = avatarRes(s.avatar)
                    if (ph != null) androidx.compose.foundation.Image(painterResource(ph), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text("★", style = ts(26, color = Color.White))
                }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(s.email, style = ts(16, FontWeight.Bold))
                    Text(if (changing) L("Cerrar", "Close") else L("Cambiar foto de perfil", "Change profile photo"), style = ts(13, FontWeight.Bold, C.accent), modifier = Modifier.padding(top = 2.dp).tap({ changing = !changing }).padding(vertical = 4.dp))
                }
            }
            if (changing) {
                Spacer(Modifier.height(20.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    AvatarPicker(s.avatar) { k -> scope.launch { runCatching { Store.setAvatar(k) } } }
                }
            }
            Spacer(Modifier.height(26.dp))
            PillButton(L("Cerrar sesión", "Sign out"), { Store.logout(); nav.memory.clear(); nav.section(Screen.Login(required = true)) }, icon = null, dark = true)
        } else {
            Text(L("Con tu cuenta podés ver capítulos, guardar series en Mi lista y seguir donde dejaste.", "With your account you can watch episodes, save series to My List and pick up where you left off."), style = ts(15, color = C.fg2))
            Spacer(Modifier.height(22.dp))
            PillButton(L("Entrar o crear cuenta", "Sign in or create account"), { nav.go(Screen.Login()) }, icon = null)
        }
        Spacer(Modifier.height(34.dp))
        // idioma de toda la app: se guarda en la cuenta (vale también en la web y en la tele)
        Text(L("Idioma", "Language"), style = ts(16, FontWeight.Bold, Color.White))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Español", { scope.launch { Store.setLang(false) } }, icon = null, dark = I18n.en)
            PillButton("English", { scope.launch { Store.setLang(true) } }, icon = null, dark = !I18n.en)
        }
        Spacer(Modifier.height(34.dp))
        Text(L("Acerca de", "About"), style = ts(16, FontWeight.Bold, Color.White))
        Spacer(Modifier.height(8.dp))
        Text(L("Reality Vault · versión ${BuildConfig.VERSION_NAME}", "Reality Vault · version ${BuildConfig.VERSION_NAME}"), style = ts(13, color = C.muted))
        Text(if (Store.offline) L("Sin conexión: mostrando el último catálogo guardado.", "Offline: showing the last saved catalog.") else L("Catálogo al día.", "Catalog up to date."), style = ts(13, color = C.muted), modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(if (Updater.available != null) L("Instalar versión nueva", "Install new version") else L("Buscar actualizaciones", "Check for updates"), {
                UpdateUi.open = true; scope.launch { Updater.checkManually() }
            }, icon = null, dark = Updater.available == null)
            if (Updater.checking) CircularProgressIndicator(color = C.accent, strokeWidth = 2.dp, modifier = Modifier.padding(start = 12.dp).size(18.dp))
        }
        Spacer(Modifier.height(30.dp))
    }
}
