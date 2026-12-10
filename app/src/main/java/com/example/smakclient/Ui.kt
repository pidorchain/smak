package com.example.smakclient

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun rememberTxtImporter(vm: MainViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFromUri(uri)
    }
    return { launcher.launch(arrayOf("*/*")) }
}

@Composable
fun LoginScreen(vm: MainViewModel) {
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val pickTxt = rememberTxtImporter(vm)

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Вход в почту", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = email, onValueChange = { email = it },
            label = { Text("Адрес почты") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = pass, onValueChange = { pass = it },
            label = { Text("Пароль") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        vm.error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { vm.login(email, pass) },
            enabled = !vm.loading && email.isNotBlank() && pass.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (vm.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text("Войти")
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = pickTxt, enabled = !vm.loading, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Загрузить из .txt")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Файл: по одной строке login:password. Можно несколько аккаунтов.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun InboxScreen(vm: MainViewModel, listState: LazyListState) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val shown = remember(vm.mails, vm.query) {
        if (vm.query.isBlank()) vm.mails
        else vm.mails.filter { m -> listOf(m.from, m.subject, m.preview).any { it.contains(vm.query, true) } }
    }
    val email = vm.account?.email ?: ""
    val pickTxt = rememberTxtImporter(vm)
    val ctx = LocalContext.current

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    "SmakMail", style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(24.dp, 20.dp, 24.dp, 4.dp)
                )
                Text(
                    "Аккаунтов: ${vm.accounts.size}", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
                Spacer(Modifier.height(12.dp))
                NavigationDrawerItem(
                    label = { Text("Входящие") },
                    icon = { Icon(Icons.Outlined.Inbox, null) },
                    selected = true,
                    onClick = { scope.launch { drawerState.close() } },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(vm.accounts) { i, a ->
                        NavigationDrawerItem(
                            label = { Text(a.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Avatar(a.email, 24.dp) },
                            selected = i == vm.activeIndex,
                            onClick = {
                                vm.switchAccount(i)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                NavigationDrawerItem(
                    label = { Text("Уведомления") },
                    icon = { Icon(Icons.Outlined.Notifications, null) },
                    badge = { Switch(checked = vm.notifyEnabled, onCheckedChange = null) },
                    selected = false,
                    onClick = { vm.setNotify(!vm.notifyEnabled) },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Работа в фоне (батарея)") },
                    icon = { Icon(Icons.Outlined.Settings, null) },
                    selected = false,
                    onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Добавить из .txt") },
                    icon = { Icon(Icons.Outlined.UploadFile, null) },
                    selected = false,
                    onClick = {
                        pickTxt()
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Выйти из аккаунта") },
                    icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, null) },
                    selected = false,
                    onClick = { vm.logout() },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    ) {
        Scaffold(
            topBar = {
                TextField(
                    value = vm.query, onValueChange = { vm.query = it },
                    placeholder = { Text("Поиск в почте") }, singleLine = true,
                    leadingIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, "Меню")
                        }
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Refresh, "Обновить") }
                            Avatar(email, 32.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                    },
                    shape = RoundedCornerShape(28.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                )
            }
        ) { pad ->
            Column(Modifier.padding(pad)) {
                if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                vm.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                }
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(shown, key = { it.uid }) { m ->
                        SwipeMailRow(m, onOpen = { vm.openMail(m) }, onDelete = { vm.deleteMail(m) })
                    }
                }
            }
        }
    }
}

@Composable
fun MailRow(m: MailItem, onClick: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val weight = if (m.seen) FontWeight.Normal else FontWeight.Bold

    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Avatar(m.from, 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.from, fontWeight = weight, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Text(formatDate(m.dateMillis), style = MaterialTheme.typography.labelSmall, fontWeight = weight)
            }
            Text(m.subject, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                m.preview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            m.code?.let { code ->
                AssistChip(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        Toast.makeText(ctx, "Код скопирован", Toast.LENGTH_SHORT).show()
                    },
                    label = { Text("Код: $code") },
                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)) }
                )
            }
        }
    }
}

@Composable
fun Avatar(name: String, size: Dp) {
    val palette = listOf(0xFFE53935, 0xFF8E24AA, 0xFF3949AB, 0xFF00897B, 0xFFF4511E, 0xFF6D4C41, 0xFF039BE5)
    val color = Color(palette[(name.hashCode() and 0x7fffffff) % palette.size])
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(name.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Medium)
    }
}

fun formatDate(ms: Long): String {
    if (ms == 0L) return ""
    val now = Calendar.getInstance()
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
    return SimpleDateFormat(if (sameDay) "HH:mm" else "d MMM", Locale("ru")).format(Date(ms))
}
