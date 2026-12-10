package com.example.smakclient

import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeMailRow(m: MailItem, onOpen: () -> Unit, onDelete: () -> Unit) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            if (v != SwipeToDismissBoxValue.Settled) {
                onDelete()
                true
            } else false
        }
    )
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val toEnd = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Box(
                Modifier.fillMaxSize().background(Color(0xFFD93025)).padding(horizontal = 24.dp),
                contentAlignment = if (toEnd) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Icon(Icons.Outlined.Delete, "Удалить", tint = Color.White)
            }
        }
    ) {
        Surface(color = MaterialTheme.colorScheme.background) { MailRow(m, onOpen) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailScreen(vm: MainViewModel) {
    val m = vm.opened ?: return
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var pending by remember { mutableStateOf<Attachment?>(null) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val a = pending
        if (uri != null && a != null) vm.saveAttachment(a, uri)
        pending = null
    }

    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show()
            vm.clearNotice()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = { vm.closeMail() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                },
                actions = {
                    IconButton(onClick = { vm.deleteMail(m) }) { Icon(Icons.Outlined.Delete, "Удалить") }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                m.subject, style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(16.dp, 4.dp, 16.dp, 12.dp)
            )
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(m.from, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(m.from, fontWeight = FontWeight.Medium)
                    Text(formatDate(m.dateMillis), style = MaterialTheme.typography.labelSmall)
                }
            }
            m.code?.let { code ->
                AssistChip(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        Toast.makeText(ctx, "Код скопирован", Toast.LENGTH_SHORT).show()
                    },
                    label = { Text("Код: $code") },
                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)) },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            if (vm.detailLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            vm.detailError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            vm.detail?.let { d ->
                if (d.attachments.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        items(d.attachments) { a ->
                            AssistChip(
                                onClick = {
                                    pending = a
                                    saver.launch(a.name)
                                },
                                label = { Text(a.name + sizeText(a.size)) },
                                leadingIcon = { Icon(Icons.Outlined.AttachFile, null, Modifier.size(16.dp)) }
                            )
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp))
                MailWebView(d.html, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

private fun sizeText(b: Int): String = when {
    b <= 0 -> ""
    b < 1024 -> " · $b Б"
    b < 1024 * 1024 -> " · ${b / 1024} КБ"
    else -> " · ${b / (1024 * 1024)} МБ"
}

@Composable
fun MailWebView(html: String, modifier: Modifier = Modifier) {
    val doc = "<html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<style>body{margin:12px;font-family:sans-serif;overflow-wrap:anywhere}" +
            "img{max-width:100%;height:auto}table{max-width:100%}</style></head><body>" +
            html + "</body></html>"
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(0xFFFFFFFF.toInt())
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true // скрипты и удалённые картинки не грузим
                settings.allowFileAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        runCatching {
                            ctx.startActivity(
                                Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        return true
                    }
                }
            }
        },
        update = {
            if (it.tag != doc) {
                it.tag = doc
                it.loadDataWithBaseURL(null, doc, "text/html", "utf-8", null)
            }
        }
    )
}
