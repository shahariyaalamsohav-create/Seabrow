package tech.xvanturing.freeproxy.data

import com.google.firebase.FirebaseApp
import com.google.firebase.database.FirebaseDatabase

/**
 * Resolves the Firebase Realtime Database instance using the configured databaseUrl
 * from FirebaseApp options, falling back to the project's default RTDB URL if omitted
 * from google-services.json.
 */
object FirebaseRtdb {
    const val DEFAULT_DATABASE_URL = "https://srafb-5eeae-default-rtdb.firebaseio.com"

    fun databaseUrl(): String {
        val fromOptions = runCatching {
            FirebaseApp.getInstance().options.databaseUrl
        }.getOrNull()?.trim()?.trimEnd('/')
        return if (!fromOptions.isNullOrEmpty()) fromOptions else DEFAULT_DATABASE_URL
    }

    fun getInstance(): FirebaseDatabase {
        val url = databaseUrl()
        return runCatching {
            FirebaseDatabase.getInstance(url)
        }.getOrElse {
            FirebaseDatabase.getInstance()
        }
    }
}
