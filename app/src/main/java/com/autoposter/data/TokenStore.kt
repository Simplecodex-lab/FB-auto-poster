package com.autoposter.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class TokenStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "facebook_secrets",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun getToken(): String = prefs.getString("page_token", "").orEmpty()
    fun saveToken(token: String) { prefs.edit().putString("page_token", token.trim()).apply() }

    fun savePageToken(pageId: String, token: String) {
        prefs.edit().putString(pageTokenKey(pageId), token.trim()).apply()
    }

    fun getPageToken(pageId: String): String = prefs.getString(pageTokenKey(pageId), "").orEmpty()

    fun deletePageToken(pageId: String) {
        prefs.edit().remove(pageTokenKey(pageId)).apply()
    }

    private fun pageTokenKey(pageId: String) = "page_token_${pageId.trim()}"
}
