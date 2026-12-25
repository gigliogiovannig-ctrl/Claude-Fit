package it.giglio.claudefit.data

import android.content.Context

/** Ricorda solo in locale l'orologio scelto dall'utente. */
class DevicePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)

    var address: String?
        get() = prefs.getString("address", null)
        set(value) = prefs.edit().putString("address", value).apply()
}
