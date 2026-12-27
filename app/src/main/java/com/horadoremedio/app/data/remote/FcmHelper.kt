package com.horadoremedio.app.data.remote

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.horadoremedio.app.data.local.EncryptedTokenStore

/**
 * Safely wraps Firebase Cloud Messaging so the APK works seamlessly even when
 * compiled without google-services.json (Local/Demo Mode or pre-Firebase setup).
 */
object FcmHelper {

    fun isFirebaseAvailable(context: Context): Boolean {
        return runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
    }

    fun fetchAndSaveTokenIfAvailable(context: Context, onToken: (String) -> Unit = {}) {
        if (!isFirebaseAvailable(context)) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val token = task.result ?: return@addOnCompleteListener
                    EncryptedTokenStore(context.applicationContext).saveFcmToken(token)
                    onToken(token)
                }
            }
        }
    }
}
