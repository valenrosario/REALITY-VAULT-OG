package com.realityvault.mobile

import com.realityvault.tv.L
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.haze
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.realityvault.tv.Store

@Composable
fun App(nav: Nav, onExit: () -> Unit) = IntroGate(nav) { AppBody(nav, onExit) }

@Composable
private fun AppBody(nav: Nav, onExit: () -> Unit) {
    BackHandler {
        val top = nav.top
        if (top is Screen.Login && top.required) onExit()
        else if (!nav.back()) { if (nav.top != Screen.Home) nav.section(Screen.Home) else onExit() }
    }
    if (Store.locked && nav.top !is Screen.Login && nav.top != Screen.Splash) { ClosedScreen(nav, onExit); return }
    val pfMode = if (Store.askProfile) "pick" else com.realityvault.tv.PfUi.open
    if (pfMode.isNotBlank() && Store.session != null && nav.top != Screen.Splash && nav.top !is Screen.Login) {
        com.realityvault.tv.ProfileGate(pfMode, Store.siteLogo, onAccount = { com.realityvault.tv.PfUi.open = ""; nav.section(Screen.Mine) }) { com.realityvault.tv.PfUi.open = ""; Store.askProfile = false }
        return
    }
    val haze = androidx.compose.runtime.remember { dev.chrisbanes.haze.HazeState() }
    val glass = rememberGlassBackdrop()
    val barra = androidx.compose.runtime.remember { BarraCtl() }
    androidx.compose.runtime.LaunchedEffect(nav.top) { barra.chica = false }
    Box(Modifier.fillMaxSize().background(C.bg)) {
        AnimatedContent(
            modifier = Modifier.fillMaxSize().nestedScroll(barra).then(if (GLASS_OK) Modifier.glassSource(glass) else Modifier.haze(haze)),
            targetState = nav.top,
            transitionSpec = {
                // lo que abrís sube y lo de atrás queda un paso más lejos; al volver, el mismo camino al revés
                (when {
                    nav.dir > 0 -> (slideInVertically(spring(.95f, 300f)) { it / 5 } + fadeIn(tween(240))) togetherWith (fadeOut(tween(260)) + scaleOut(spring(1f, 300f), .95f))
                    nav.dir < 0 -> (fadeIn(tween(260)) + scaleIn(spring(1f, 300f), .95f)) togetherWith (slideOutVertically(spring(1f, 300f)) { it / 5 } + fadeOut(tween(200)))
                    else -> fadeIn(tween(240)) togetherWith fadeOut(tween(180))
                }).apply { targetContentZIndex = if (nav.dir < 0) -1f else 1f } using SizeTransform(false)
            },
            label = "screens", contentKey = { it::class.simpleName + (it as? Screen.Detail)?.id + (it as? Screen.Collection)?.id + (it as? Screen.Person)?.name + (it as? Screen.Genre)?.name + (it as? Screen.Admin)?.let { a -> a.page + a.id } + (it as? Screen.LiveTv)?.channelId }
        ) { s ->
            when (s) {
                Screen.Splash -> {}
                is Screen.Player -> PlayerScreen(s, nav)
                is Screen.Detail -> DetailScreen(s.id, nav)
                is Screen.Login -> LoginScreen(s, nav)
                is Screen.Person -> PersonScreen(s.name, nav)
                is Screen.Collection -> CollectionScreen(s.id, nav)
                Screen.Account -> AccountScreen(nav)
                // al cambiar de perfil el inicio se arma de cero (si no, las filas quedaban corridas como en el otro perfil)
                Screen.Home -> androidx.compose.runtime.key(Store.profile?.id) { HomeScreen(nav) }
                Screen.Series -> GridScreen(nav, "series")
                Screen.Movies -> GridScreen(nav, "peliculas")
                is Screen.Genre -> GridScreen(nav, "g:" + s.name)
                Screen.Notifications -> NotificationsScreen(nav)
                Screen.Mine -> MineScreen(nav)
                is Screen.Admin -> AdminScreen(s, nav)
                Screen.MyList -> GridScreen(nav, "milista")
                Screen.Search -> SearchScreen(nav)
                Screen.Live -> LiveGuideScreen(nav)
                is Screen.LiveTv -> LiveWatchScreen(s, nav)
            }
        }
        // la barra de abajo queda fija mientras se cambia de sección (no parpadea con la transición)
        AnimatedVisibility(nav.top.conBarra, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(200)), exit = fadeOut(tween(120))) { BottomBar(nav, haze, glass, barra) }
        UpdateDialog(nav)
        // al agregar/sacar series de Mi lista, la campanita toma nota de sus capítulos actuales
        androidx.compose.runtime.LaunchedEffect(Store.myList, Store.titles) { Notifs.scan() }
        // al entrar o salir de una cuenta: se vuelve a comprobar si es la de administrador (sin cerrar la app)
        androidx.compose.runtime.LaunchedEffect(Store.session?.userId) {
            AdminData.reset()
            if (Store.session != null) runCatching { AdminData.checkAdmin() }
        }
    }
}

/** Botón redondo con la foto de perfil (abre "Mi cuenta"). */
@Composable
fun AvatarButton(nav: Nav, modifier: Modifier = Modifier) {
    if (Store.session != null && Store.profile != null) {
        com.realityvault.tv.ProfileAvatar(Store.profile, 36.dp, modifier.tap({ com.realityvault.tv.PfUi.open = "pick" }, .9f))
        return
    }
    val s = Store.session
    Box(
        modifier.size(36.dp).tap({ nav.section(Screen.Mine) }, .9f).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFFFFD1E6), C.accent, Color(0xFFB04C86)))),
        contentAlignment = Alignment.Center
    ) {
        val ph = avatarRes(s?.avatar)
        if (ph != null) androidx.compose.foundation.Image(painterResource(ph), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(if (s == null) "★" else (s.email.firstOrNull()?.uppercase() ?: "★"), style = ts(16, FontWeight.Bold, Color.White))
    }
}

/** Encabezado simple para las pantallas con lista (Series, Películas, Mi lista). */
@Composable
fun ScreenHeader(title: String, nav: Nav, subtitle: String? = null, back: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = if (back) 12.dp else Lado, end = Lado, top = topPad, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back) { Box(Modifier.size(42.dp).tap({ nav.back() }, .88f), contentAlignment = Alignment.Center) { Icon(Ic.back, L("Volver", "Back"), tint = Color.White, modifier = Modifier.size(22.dp)) }; androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp)) }
        Text(title, style = nd(28), maxLines = 1, modifier = Modifier.weight(1f))
        if (subtitle != null) Text(subtitle, style = ts(13.5f, color = Color.White.copy(alpha = .55f)))
    }
}

/** Pantalla que ven todos menos el admin cuando el panel tiene el sitio "cerrado". */
@Composable
fun ClosedScreen(nav: Nav, onExit: () -> Unit) {
    BackHandler { onExit() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (Store.siteLogo.isNotBlank()) {
                coil.compose.AsyncImage(Store.siteLogo, null, Modifier.height(54.dp).width(220.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                androidx.compose.foundation.layout.Spacer(Modifier.height(30.dp))
            }
            Text(L("No disponible por ahora", "Not available right now"), style = ts(24, FontWeight.Bold, Color.White).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text(Store.closedMsg.ifBlank { L("Estamos haciendo cambios. Volvé a intentar más tarde.", "We're making some changes. Please try again later.") }, style = ts(15, color = Color(0xFFC6A3B3)).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            androidx.compose.foundation.layout.Spacer(Modifier.height(30.dp))
            PillButton(L("Reintentar", "Retry"), { scope.launch { Store.refreshClosed() } }, icon = null)
        }
    }
}
