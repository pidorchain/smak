package com.example.smakclient

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Store
import javax.mail.UIDFolder

/** Сигнал для открытого приложения: пришло новое письмо, обновить список. */
object NewMailBus {
    val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}

/**
 * Фоновая служба: держит IMAP-соединение с активным аккаунтом (IMAP IDLE, если сервер
 * поддерживает, иначе опрос раз в ~25 сек) и показывает уведомление о каждом новом письме.
 */
class MailService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    private var currentStore: Store? = null
    private val prefs by lazy { getSharedPreferences("watch", Context.MODE_PRIVATE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_WATCH, "Фоновая работа", NotificationManager.IMPORTANCE_MIN)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_MAIL, "Новая почта", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground нужно вызвать сразу
        foreground("Слежу за почтой")

        val acc = AccountStore(this).let { it.loadAll().getOrNull(it.loadActive()) }
        stopWatching()
        if (acc == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        foreground("Слежу за почтой: ${acc.email}")
        job = scope.launch { watch(acc) }
        return START_STICKY
    }

    override fun onDestroy() {
        stopWatching()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun foreground(text: String) {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = NotificationCompat.Builder(this, CH_WATCH)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("SmakClient")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun stopWatching() {
        job?.cancel()
        job = null
        currentStore?.let { s ->
            currentStore = null
            // закрытие сокета прерывает блокирующий idle(); сеть нельзя трогать в главном потоке
            Thread { runCatching { s.close() } }.start()
        }
    }

    private suspend fun watch(acc: Account) {
        var backoff = 5_000L
        while (true) {
            var store: Store? = null
            try {
                store = ImapRepository.connectForWatch(acc)
                currentStore = store
                val folder = store.getFolder("INBOX") as IMAPFolder
                folder.open(Folder.READ_ONLY)
                backoff = 5_000L

                val key = "seen:${acc.email.lowercase()}"
                var next = prefs.getLong(key, -1L)
                if (next < 0) {
                    next = folder.uidNext // старые письма не показываем
                    prefs.edit().putLong(key, next).apply()
                }
                val idle = runCatching { (store as IMAPStore).hasCapability("IDLE") }.getOrDefault(false)

                coroutineScope {
                    // IDLE молчит до 30 минут, раз в 9 минут проверяем, что соединение живо
                    val heartbeat = if (idle) launch {
                        while (true) {
                            delay(9 * 60_000L)
                            folder.messageCount
                        }
                    } else null
                    try {
                        while (true) {
                            next = checkNew(folder, next, key)
                            if (idle) {
                                folder.idle()
                            } else {
                                delay(25_000L)
                                folder.messageCount // NOOP: сервер сообщит о новых письмах
                            }
                            delay(300)
                        }
                    } finally {
                        heartbeat?.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // обрыв связи: переподключимся
            } finally {
                currentStore = null
                runCatching { store?.close() }
            }
            delay(backoff)
            backoff = minOf(backoff * 2, 120_000L)
        }
    }

    private fun checkNew(folder: IMAPFolder, next: Long, key: String): Long {
        val msgs = folder.getMessagesByUID(next, UIDFolder.LASTUID)
            .filter { folder.getUID(it) >= next }
        if (msgs.isEmpty()) return next

        val fresh = msgs.takeLast(5)
        val fp = FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
        }
        folder.fetch(fresh.toTypedArray(), fp)
        fresh.forEach { notifyMail(ImapRepository.describe(folder, it)) }

        val newNext = msgs.maxOf { folder.getUID(it) } + 1
        prefs.edit().putLong(key, newNext).apply()
        NewMailBus.events.tryEmit(Unit)
        return newNext
    }

    private fun notifyMail(m: MailItem) {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val id = 1000 + (m.uid % 100000).toInt()
        val b = NotificationCompat.Builder(this, CH_MAIL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(m.code?.let { "Код: $it" } ?: m.from)
            .setContentText(if (m.code != null) "${m.from} · ${m.subject}" else m.subject)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.preview.ifBlank { m.subject }))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
        m.code?.let { code ->
            val copy = PendingIntent.getBroadcast(
                this, id,
                Intent(this, CopyCodeReceiver::class.java).putExtra("code", code).putExtra("nid", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(0, "Копировать код", copy)
        }
        runCatching { NotificationManagerCompat.from(this).notify(id, b.build()) }
    }

    companion object {
        private const val CH_WATCH = "watch"
        private const val CH_MAIL = "mail_new"

        /** Запускает или останавливает службу по текущим настройкам. */
        fun sync(ctx: Context) {
            val store = AccountStore(ctx)
            val intent = Intent(ctx, MailService::class.java)
            if (store.notifyEnabled() && store.loadAll().isNotEmpty()) {
                runCatching { ContextCompat.startForegroundService(ctx, intent) }
            } else {
                ctx.stopService(intent)
            }
        }
    }
}

class CopyCodeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val code = intent.getStringExtra("code") ?: return
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("code", code))
        Toast.makeText(ctx, "Код скопирован", Toast.LENGTH_SHORT).show()
        NotificationManagerCompat.from(ctx).cancel(intent.getIntExtra("nid", 0))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) MailService.sync(ctx)
    }
}
