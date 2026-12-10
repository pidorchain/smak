package com.example.smakclient

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AccountStore(app)

    var accounts by mutableStateOf(store.loadAll())
        private set
    var activeIndex by mutableStateOf(store.loadActive().coerceIn(0, maxOf(0, accounts.size - 1)))
        private set
    val account: Account? get() = accounts.getOrNull(activeIndex)

    var mails by mutableStateOf<List<MailItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var query by mutableStateOf("")

    // открытое письмо
    var opened by mutableStateOf<MailItem?>(null)
        private set
    var detail by mutableStateOf<MailDetail?>(null)
        private set
    var detailLoading by mutableStateOf(false)
        private set
    var detailError by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    var notifyEnabled by mutableStateOf(store.notifyEnabled())
        private set

    init {
        if (account != null) refresh()
        // пришло новое письмо, пока приложение открыто
        viewModelScope.launch {
            NewMailBus.events.collect { if (opened == null) refresh() }
        }
    }

    fun setNotify(v: Boolean) {
        notifyEnabled = v
        store.setNotify(v)
        MailService.sync(getApplication<Application>())
    }

    private fun setAccounts(list: List<Account>, active: Int) {
        accounts = list
        activeIndex = active
        store.saveAll(list)
        store.setActive(active)
        MailService.sync(getApplication<Application>())
    }

    fun clearNotice() {
        notice = null
    }

    fun login(email: String, password: String) {
        viewModelScope.launch {
            loading = true
            error = null
            val acc = Account(email.trim(), password)
            try {
                ImapRepository.verify(acc)
                val rest = accounts.filter { !it.email.equals(acc.email, true) }
                setAccounts(rest + acc, rest.size)
                mails = emptyList()
                loading = false
                refresh()
            } catch (e: Exception) {
                error = e.message ?: "Не удалось подключиться"
                loading = false
            }
        }
    }

    /** Файл .txt: по одной строке login:password */
    fun importFromUri(uri: Uri) {
        viewModelScope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver
                        .openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }
            } catch (e: Exception) {
                null
            }
            if (text == null) {
                error = "Не удалось прочитать файл"
                return@launch
            }
            importFromText(text)
        }
    }

    fun importFromText(text: String) {
        val parsed = text.lineSequence()
            .map { it.trim().trimStart('\uFEFF') }
            .mapNotNull { line ->
                val i = line.indexOf(':')
                if (i <= 0) return@mapNotNull null
                val e = line.substring(0, i).trim()
                val p = line.substring(i + 1).trim()
                if (e.contains('@') && p.isNotEmpty()) Account(e, p) else null
            }
            .distinctBy { it.email.lowercase() }
            .toList()
        if (parsed.isEmpty()) {
            error = "В файле нет строк вида login:password"
            return
        }
        val kept = accounts.filter { a -> parsed.none { it.email.equals(a.email, true) } }
        setAccounts(kept + parsed, kept.size)
        mails = emptyList()
        error = null
        refresh()
    }

    fun switchAccount(i: Int) {
        if (i == activeIndex || i !in accounts.indices) return
        activeIndex = i
        store.setActive(i)
        MailService.sync(getApplication<Application>())
        mails = emptyList()
        refresh()
    }

    fun refresh() {
        val acc = account ?: return
        viewModelScope.launch {
            loading = true
            error = null
            try {
                mails = ImapRepository.loadInbox(acc)
            } catch (e: Exception) {
                error = e.message ?: "Ошибка загрузки"
            } finally {
                loading = false
            }
        }
    }

    fun openMail(m: MailItem) {
        val acc = account ?: return
        opened = m
        detail = null
        detailError = null
        detailLoading = true
        viewModelScope.launch {
            try {
                detail = ImapRepository.loadDetail(acc, m.uid)
                mails = mails.map { if (it.uid == m.uid) it.copy(seen = true) else it }
            } catch (e: Exception) {
                detailError = e.message ?: "Не удалось открыть письмо"
            } finally {
                detailLoading = false
            }
        }
    }

    fun closeMail() {
        opened = null
        detail = null
        detailError = null
    }

    fun deleteMail(m: MailItem) {
        val acc = account ?: return
        mails = mails.filter { it.uid != m.uid }
        if (opened?.uid == m.uid) closeMail()
        viewModelScope.launch {
            try {
                ImapRepository.delete(acc, m.uid)
            } catch (e: Exception) {
                error = "Не удалось удалить: ${e.message}"
                refresh()
            }
        }
    }

    fun saveAttachment(a: Attachment, uri: Uri) {
        val acc = account ?: return
        val uid = opened?.uid ?: return
        viewModelScope.launch {
            notice = try {
                withContext(Dispatchers.IO) {
                    val os = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Не удалось создать файл")
                    os.use { ImapRepository.saveAttachment(acc, uid, a.index, it) }
                }
                "Файл сохранён"
            } catch (e: Exception) {
                "Ошибка: ${e.message}"
            }
        }
    }

    fun logout() {
        if (account == null) return
        val rest = accounts.toMutableList().also { it.removeAt(activeIndex) }
        setAccounts(rest, 0)
        mails = emptyList()
        error = null
        closeMail()
        if (rest.isNotEmpty()) refresh()
    }
}
