package com.realityvault.mobile

import com.realityvault.tv.L
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.realityvault.tv.Store

/* ---------------- "Mi Vault": el espacio personal (como "Mi Netflix") ---------------- */

@Composable
fun MineScreen(nav: Nav) {
    val s = Store.session
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    if (s == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(L("Tu espacio en Reality Vault", "Your space on Reality Vault"), style = ts(22, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center))
            Text(L("Entrá para tener tu lista, seguir donde dejaste y recibir avisos de capítulos nuevos.", "Sign in to get your list, pick up where you left off and get new-episode alerts."), style = ts(14.5f, color = C.fg2).copy(textAlign = TextAlign.Center), modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(22.dp))
            PillButton(L("Entrar o crear cuenta", "Sign in or create account"), { nav.go(Screen.Login()) }, icon = null)
        }
        return
    }
    val pub = Store.published()
    val list = Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    val cont = Store.progress.mapNotNull { p -> pub.firstOrNull { it.id == p.titleId } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().background(Noche), contentPadding = PaddingValues(bottom = barPad)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(top = topPad + 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // el perfil en uso (no la cuenta); tocar la foto lo edita
                com.realityvault.tv.ProfileAvatar(Store.profile, 92.dp, Modifier.tap({ com.realityvault.tv.PfUi.open = "edit" }, .95f))
                Text(Store.profile?.name ?: s.email.substringBefore("@"), style = nd(26), modifier = Modifier.padding(top = 14.dp))
                Text(s.email, style = ts(13, color = C.muted), modifier = Modifier.padding(top = 2.dp))
                // los otros perfiles, para cambiar de un toque
                val others = Store.profiles.filter { it.id != Store.profile?.id }
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    others.forEach { p ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp).tap({ scope.launch { Store.useProfile(p) } }, .92f)) {
                            com.realityvault.tv.ProfileAvatar(p, 46.dp)
                            Text(p.name, style = ts(11.5f, color = C.muted), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
                        }
                    }
                    if (Store.profiles.size < 5) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp).tap({ com.realityvault.tv.PfUi.open = "new" }, .92f)) {
                        Box(Modifier.size(46.dp).background(Color.White.copy(alpha = .1f), CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.plus, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                        Text(L("Agregar", "Add"), style = ts(11.5f, color = C.muted), modifier = Modifier.padding(top = 5.dp))
                    }
                }
            }
        }
        item(key = "menu") {
            Column(Modifier.padding(start = Lado, end = Lado, top = 28.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = .07f))) {
                if (AdminData.isAdmin) MenuRow(Ic.settings, L("Panel de control", "Control panel"), null, false) { nav.go(Screen.Admin()) }
                MenuRow(Ic.bell, L("Notificaciones", "Notifications"), if (Notifs.unread > 0) "${Notifs.unread} " + L(if (Notifs.unread > 1) "nuevas" else "nueva", "new") else null, Notifs.unread > 0) { nav.go(Screen.Notifications) }
                MenuRow(Ic.plus, L("Mi lista", "My List"), "${list.size}", false) { nav.go(Screen.MyList) }
                MenuRow(Ic.user, L("Mi cuenta", "My account"), null, false) { nav.go(Screen.Account) }
            }
        }
        if (cont.isNotEmpty()) item(key = "cont") { MineRow(L("Seguir viendo", "Continue Watching"), cont.take(20), nav, wide = true) }
        if (list.isNotEmpty()) item(key = "list") { MineRow(L("Mi lista", "My List"), list, nav) }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, value: String?, dot: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick, .99f).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Text(label, style = ts(15.5f, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 14.dp).weight(1f))
        if (dot) Box(Modifier.padding(end = 8.dp).size(9.dp).background(Color(0xFFFF3B47), CircleShape))
        if (value != null) Text(value, style = ts(13.5f, color = C.muted), modifier = Modifier.padding(end = 8.dp))
        Icon(Ic.chevron, null, tint = Color.White.copy(alpha = .5f), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun MineRow(title: String, titles: List<com.realityvault.tv.Title>, nav: Nav, wide: Boolean = false) = Column {
    Rotulo(title)
    LazyRow(contentPadding = PaddingValues(horizontal = Lado), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(titles, key = { it.id }) { t -> if (wide) Seguir(t, 236.dp, nav) else Afiche(t, Modifier.width(124.dp), nav) } }
}
