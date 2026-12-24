package com.zapvideostreamer.core.cast

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

@Suppress("DEPRECATION")
object SecurePreferences {
    fun create(
        context: Context,
        name: String,
    ): SharedPreferences {
        val masterKey =
            MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
        return EncryptedSharedPreferences.create(
            context.applicationContext,
            name,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun createOrFallback(
        context: Context,
        name: String,
    ): SharedPreferences =
        runCatching { create(context, name) }
            .getOrElse { context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE) }
}
