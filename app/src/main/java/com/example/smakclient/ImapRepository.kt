package com.example.smakclient

import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.FetchProfile
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility
import java.io.OutputStream
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ImapRepository {

    private fun connect(acc: Account, forWatch: Boolean = false): Store {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.connectiontimeout", "15000")
            if (!forWatch) put("mail.imaps.timeout", "20000") // для IDLE таймаут чтения не нужен
        }
        val store = Session.getInstance(props).getStore("imaps")
        store.connect(acc.host, acc.port, acc.email, acc.password)
        return store
    }

    /** Долгоживущее соединение для IDLE (без таймаута чтения). */
    fun connectForWatch(acc: Account): Store = connect(acc, true)

    suspend fun verify(acc: Account) = withContext(Dispatchers.IO) {
        connect(acc).close()
    }

    suspend fun loadInbox(acc: Account, limit: Int = 40): List<MailItem> =
        withContext(Dispatchers.IO) {
            val store = connect(acc)
            try {
                val folder = store.getFolder("INBOX")
                folder.open(Folder.READ_ONLY)
                val total = folder.messageCount
                if (total == 0) return@withContext emptyList()

                val msgs = folder.getMessages(maxOf(1, total - limit + 1), total)
                val fp = FetchProfile().apply {
                    add(FetchProfile.Item.ENVELOPE)
                    add(FetchProfile.Item.FLAGS)
                    add(UIDFolder.FetchProfileItem.UID)
                }
                folder.fetch(msgs, fp)
                val uf = folder as UIDFolder

                msgs.reversed().map { m ->
                    val a = m.from?.firstOrNull() as? InternetAddress
                    val name = a?.personal?.takeIf { it.isNotBlank() } ?: a?.address ?: "Неизвестно"
                    val subject = m.subject ?: "(без темы)"
                    val text = runCatching { clean(textOf(m)) }.getOrDefault("")
                    MailItem(
                        uid = uf.getUID(m),
                        from = name,
                        subject = subject,
                        preview = text.take(140),
                        dateMillis = (m.receivedDate ?: m.sentDate)?.time ?: 0L,
                        seen = m.isSet(Flags.Flag.SEEN),
                        code = findCode("$subject $text")
                    )
                }
            } finally {
                runCatching { store.close() }
            }
        }


    /** Блокирующая: собирает MailItem по уже загруженным заголовкам письма. */
    fun describe(folder: Folder, m: Message): MailItem {
        val a = m.from?.firstOrNull() as? InternetAddress
        val name = a?.personal?.takeIf { it.isNotBlank() } ?: a?.address ?: "Неизвестно"
        val subject = m.subject ?: "(без темы)"
        val text = runCatching { clean(textOf(m)) }.getOrDefault("")
        return MailItem(
            uid = (folder as UIDFolder).getUID(m),
            from = name,
            subject = subject,
            preview = text.take(140),
            dateMillis = (m.receivedDate ?: m.sentDate)?.time ?: 0L,
            seen = false,
            code = findCode("$subject $text")
        )
    }

    // ---------- Открытие письма, удаление, вложения ----------

    private class Parts {
        var html: String? = null
        var text: String? = null
        val atts = mutableListOf<Part>()
    }

    private fun walk(p: Part, out: Parts) {
        try {
            if (p.isMimeType("multipart/*")) {
                val mp = p.content as Multipart
                for (i in 0 until mp.count) walk(mp.getBodyPart(i), out)
                return
            }
            if (Part.ATTACHMENT.equals(p.disposition, true) || p.fileName != null) {
                out.atts.add(p)
                return
            }
            when {
                p.isMimeType("text/html") -> if (out.html == null) out.html = p.content as? String
                p.isMimeType("text/plain") -> if (out.text == null) out.text = p.content as? String
            }
        } catch (e: Exception) {
            // пропускаем нечитаемую часть
        }
    }

    private fun attName(p: Part, i: Int): String =
        runCatching { p.fileName?.let { MimeUtility.decodeText(it) } }.getOrNull() ?: "attachment_$i"

    private fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun openRw(store: Store): Folder {
        val f = store.getFolder("INBOX")
        try {
            f.open(Folder.READ_WRITE)
        } catch (e: Exception) {
            f.open(Folder.READ_ONLY)
        }
        return f
    }

    suspend fun loadDetail(acc: Account, uid: Long): MailDetail = withContext(Dispatchers.IO) {
        val store = connect(acc)
        try {
            val folder = openRw(store)
            try {
                val m = (folder as UIDFolder).getMessageByUID(uid)
                    ?: throw IllegalStateException("Письмо не найдено")
                val out = Parts()
                walk(m, out)
                runCatching { m.setFlag(Flags.Flag.SEEN, true) }
                val html = out.html
                    ?: ("<pre style=\"white-space:pre-wrap\">" + escapeHtml(out.text ?: "") + "</pre>")
                MailDetail(
                    uid, html,
                    out.atts.mapIndexed { i, p -> Attachment(i, attName(p, i), runCatching { p.size }.getOrDefault(0)) }
                )
            } finally {
                runCatching { folder.close(false) }
            }
        } finally {
            runCatching { store.close() }
        }
    }

    suspend fun delete(acc: Account, uid: Long) = withContext(Dispatchers.IO) {
        val store = connect(acc)
        try {
            val folder = openRw(store)
            val m = (folder as UIDFolder).getMessageByUID(uid)
            if (m != null) m.setFlag(Flags.Flag.DELETED, true)
            folder.close(true) // expunge
        } finally {
            runCatching { store.close() }
        }
    }

    /** Блокирующая: вызывать из Dispatchers.IO */
    fun saveAttachment(acc: Account, uid: Long, index: Int, out: OutputStream) {
        val store = connect(acc)
        try {
            val folder = openRw(store)
            try {
                val m = (folder as UIDFolder).getMessageByUID(uid)
                    ?: throw IllegalStateException("Письмо не найдено")
                val parts = Parts()
                walk(m, parts)
                val part = parts.atts.getOrNull(index) ?: throw IllegalStateException("Вложение не найдено")
                part.inputStream.use { it.copyTo(out) }
            } finally {
                runCatching { folder.close(false) }
            }
        } finally {
            runCatching { store.close() }
        }
    }

    private fun textOf(p: Part): String = try {
        when {
            p.isMimeType("text/plain") -> p.content as String
            p.isMimeType("text/html") -> (p.content as String)
                .replace(Regex("(?is)<(script|style).*?</\\1>"), " ")
                .replace(Regex("<[^>]+>"), " ")
            p.isMimeType("multipart/*") -> {
                val mp = p.content as Multipart
                val parts = (0 until mp.count).map { textOf(mp.getBodyPart(it)) }.filter { it.isNotBlank() }
                if (p.isMimeType("multipart/alternative")) parts.firstOrNull() ?: "" else parts.joinToString(" ")
            }
            else -> ""
        }
    } catch (e: Exception) {
        ""
    }

    private fun clean(s: String) = s
        .replace("&nbsp;", " ").replace("&amp;", "&")
        .replace(Regex("\\s+"), " ").trim()

    // Эвристика: 4-8 символов из A-Z/0-9, среди них хотя бы одна цифра
    private val codeRegex = Regex("\\b(?=[A-Z0-9]*\\d)[A-Z0-9]{4,8}\\b")
    private fun findCode(s: String): String? = codeRegex.find(s)?.value
}
