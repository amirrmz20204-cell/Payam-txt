package com.example.core.storage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TransportMode {
    AUTO,
    BLE_ONLY,
    NOSTR_ONLY
}

data class SecuritySettings(
    val transportMode: TransportMode = TransportMode.AUTO,
    val torArtiEnabled: Boolean = true, // ALWAYS ON by default per anti-censorship spec
    val torSocksHost: String = "127.0.0.1",
    val torSocksPort: Int = 9050,
    val ramOnlyMode: Boolean = false,
    val localCrashReportingOptIn: Boolean = false, // Opt-in, local-only, never uploaded
    val maxMeshHops: Int = 7,
    val ephemeralGeohashEnabled: Boolean = true,
    val geohashZone: String = "tnke", // Ephemeral routing zone tag (coarse, rotates every 15m)
    val darkTheme: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val displayAlias: String = "کاربر"
)

/**
 * Local-only security & transport preference store.
 * Zero analytics IDs, zero Firebase Remote Config, zero cloud sync.
 */
class SecurityPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<SecuritySettings> = _settings.asStateFlow()

    private fun load(): SecuritySettings = SecuritySettings(
        transportMode = runCatching {
            TransportMode.valueOf(prefs.getString(KEY_TRANSPORT, TransportMode.AUTO.name)!!)
        }.getOrDefault(TransportMode.AUTO),
        torArtiEnabled = prefs.getBoolean(KEY_TOR_ENABLED, true),
        torSocksHost = prefs.getString(KEY_TOR_HOST, "127.0.0.1") ?: "127.0.0.1",
        torSocksPort = prefs.getInt(KEY_TOR_PORT, 9050),
        ramOnlyMode = prefs.getBoolean(KEY_RAM_ONLY, false),
        localCrashReportingOptIn = prefs.getBoolean(KEY_CRASH_OPT_IN, false),
        maxMeshHops = prefs.getInt(KEY_MAX_HOPS, 7).coerceIn(1, 7),
        ephemeralGeohashEnabled = prefs.getBoolean(KEY_EPHEMERAL_GEO, true),
        geohashZone = prefs.getString(KEY_GEO_ZONE, "tnke") ?: "tnke",
        darkTheme = prefs.getBoolean(KEY_DARK_THEME, true),
        onboardingCompleted = prefs.getBoolean(KEY_ONBOARDED, false),
        displayAlias = prefs.getString(KEY_ALIAS, "کاربر") ?: "کاربر"
    )

    fun update(transform: (SecuritySettings) -> SecuritySettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString(KEY_TRANSPORT, next.transportMode.name)
            .putBoolean(KEY_TOR_ENABLED, next.torArtiEnabled)
            .putString(KEY_TOR_HOST, next.torSocksHost)
            .putInt(KEY_TOR_PORT, next.torSocksPort)
            .putBoolean(KEY_RAM_ONLY, next.ramOnlyMode)
            .putBoolean(KEY_CRASH_OPT_IN, next.localCrashReportingOptIn)
            .putInt(KEY_MAX_HOPS, next.maxMeshHops.coerceIn(1, 7))
            .putBoolean(KEY_EPHEMERAL_GEO, next.ephemeralGeohashEnabled)
            .putString(KEY_GEO_ZONE, next.geohashZone)
            .putBoolean(KEY_DARK_THEME, next.darkTheme)
            .putBoolean(KEY_ONBOARDED, next.onboardingCompleted)
            .putString(KEY_ALIAS, next.displayAlias)
            .commit()
    }

    fun wipe() {
        prefs.edit().clear().commit()
        _settings.value = SecuritySettings()
    }

    companion object {
        private const val PREFS_FILE = "gereh_local_settings"
        private const val KEY_TRANSPORT = "transport_mode"
        private const val KEY_TOR_ENABLED = "tor_arti_enabled"
        private const val KEY_TOR_HOST = "tor_socks_host"
        private const val KEY_TOR_PORT = "tor_socks_port"
        private const val KEY_RAM_ONLY = "ram_only_mode"
        private const val KEY_CRASH_OPT_IN = "local_crash_opt_in"
        private const val KEY_MAX_HOPS = "max_mesh_hops"
        private const val KEY_EPHEMERAL_GEO = "ephemeral_geo_enabled"
        private const val KEY_GEO_ZONE = "geo_zone"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_ONBOARDED = "onboarded"
        private const val KEY_ALIAS = "display_alias"
    }
}
