package com.clouddrivemount.app.data.store

import android.content.Context
import com.clouddrivemount.app.data.model.CacheSettings
import com.clouddrivemount.app.data.model.CloudAccount
import com.clouddrivemount.app.data.model.CloudProviderType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight local store for linked cloud accounts and cache preferences.
 * Note: For production Play Store builds, encrypt OAuth access tokens using
 * Android Keystore / EncryptedSharedPreferences or Tink.
 */
class AccountStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _accounts = MutableStateFlow(loadAccounts())
    val accounts: StateFlow<List<CloudAccount>> = _accounts.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CacheSettings> = _settings.asStateFlow()

    init {
        // Seed a ready-to-explore Demo Virtual Cloud on first launch
        if (_accounts.value.isEmpty()) {
            addAccount(
                CloudAccount(
                    id = "demo_primary",
                    provider = CloudProviderType.DEMO_CLOUD,
                    displayName = "Demo Virtual Cloud",
                    email = "local-sandbox@clouddrivemount.app",
                    isMounted = true,
                    usedBytes = 1480L,
                    totalBytes = 15L * 1024L * 1024L * 1024L
                )
            )
        }
    }

    fun addAccount(account: CloudAccount) {
        val updated = _accounts.value.filterNot { it.id == account.id } + account
        _accounts.value = updated
        saveAccounts(updated)
    }

    fun removeAccount(accountId: String) {
        val updated = _accounts.value.filterNot { it.id == accountId }
        _accounts.value = updated
        saveAccounts(updated)
    }

    fun setMounted(accountId: String, mounted: Boolean) {
        val updated = _accounts.value.map {
            if (it.id == accountId) it.copy(isMounted = mounted) else it
        }
        _accounts.value = updated
        saveAccounts(updated)
    }

    fun updateQuota(accountId: String, usedBytes: Long, totalBytes: Long) {
        val updated = _accounts.value.map {
            if (it.id == accountId) it.copy(usedBytes = usedBytes, totalBytes = totalBytes) else it
        }
        _accounts.value = updated
        saveAccounts(updated)
    }

    fun getAccount(accountId: String): CloudAccount? =
        _accounts.value.firstOrNull { it.id == accountId }

    fun updateSettings(settings: CacheSettings) {
        _settings.value = settings
        prefs.edit()
            .putLong(KEY_MAX_CACHE, settings.maxCacheBytes)
            .putInt(KEY_TTL_HOURS, settings.ttlHours)
            .putBoolean(KEY_WIFI_ONLY, settings.wifiOnlyFetch)
            .apply()
    }

    private fun loadAccounts(): List<CloudAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        CloudAccount(
                            id = obj.getString("id"),
                            provider = CloudProviderType.valueOf(obj.getString("provider")),
                            displayName = obj.getString("displayName"),
                            email = obj.getString("email"),
                            accessToken = obj.optString("accessToken").takeIf { it.isNotBlank() },
                            isMounted = obj.optBoolean("isMounted", true),
                            usedBytes = obj.optLong("usedBytes", 0L),
                            totalBytes = obj.optLong("totalBytes", 0L),
                            connectedAtMillis = obj.optLong("connectedAtMillis", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAccounts(list: List<CloudAccount>) {
        val array = JSONArray()
        list.forEach { acc ->
            array.put(
                JSONObject().apply {
                    put("id", acc.id)
                    put("provider", acc.provider.name)
                    put("displayName", acc.displayName)
                    put("email", acc.email)
                    put("accessToken", acc.accessToken.orEmpty())
                    put("isMounted", acc.isMounted)
                    put("usedBytes", acc.usedBytes)
                    put("totalBytes", acc.totalBytes)
                    put("connectedAtMillis", acc.connectedAtMillis)
                }
            )
        }
        prefs.edit().putString(KEY_ACCOUNTS, array.toString()).apply()
    }

    private fun loadSettings(): CacheSettings = CacheSettings(
        maxCacheBytes = prefs.getLong(KEY_MAX_CACHE, 250L * 1024L * 1024L),
        ttlHours = prefs.getInt(KEY_TTL_HOURS, 72),
        wifiOnlyFetch = prefs.getBoolean(KEY_WIFI_ONLY, false)
    )

    companion object {
        private const val PREFS_NAME = "cloud_drive_mount_prefs"
        private const val KEY_ACCOUNTS = "linked_accounts"
        private const val KEY_MAX_CACHE = "max_cache_bytes"
        private const val KEY_TTL_HOURS = "cache_ttl_hours"
        private const val KEY_WIFI_ONLY = "wifi_only_fetch"
    }
}
