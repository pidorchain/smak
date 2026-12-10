package com.example.smakclient

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class AccountStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "account_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun loadAll(): List<Account> =
        (prefs.getString("accounts", "") ?: "").lineSequence().mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else Account(l.substring(0, i), l.substring(i + 1))
        }.toList()

    fun saveAll(list: List<Account>) {
        prefs.edit()
            .putString("accounts", list.joinToString("\n") { "${it.email}:${it.password}" })
            .apply()
    }

    fun loadActive(): Int = prefs.getInt("active", 0)

    fun setActive(i: Int) {
        prefs.edit().putInt("active", i).apply()
    }

    fun notifyEnabled(): Boolean = prefs.getBoolean("notify", true)

    fun setNotify(v: Boolean) {
        prefs.edit().putBoolean("notify", v).apply()
    }
}
