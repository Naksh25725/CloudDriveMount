package com.clouddrivemount.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.DocumentsContract
import com.clouddrivemount.app.data.cache.OfflineCacheManager
import com.clouddrivemount.app.data.model.CloudProviderType
import com.clouddrivemount.app.data.remote.CloudProvider
import com.clouddrivemount.app.data.remote.DemoCloudProvider
import com.clouddrivemount.app.data.remote.GoogleDriveProvider
import com.clouddrivemount.app.data.remote.TeraBoxProvider
import com.clouddrivemount.app.data.store.AccountStore
import com.clouddrivemount.app.saf.CloudDocumentsProvider
import java.util.concurrent.ConcurrentHashMap

class CloudDriveApp : Application() {

    lateinit var accountStore: AccountStore
        private set

    lateinit var cacheManager: OfflineCacheManager
        private set

    private val providers = ConcurrentHashMap<String, CloudProvider>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        accountStore = AccountStore(this)
        cacheManager = OfflineCacheManager(this) { accountStore.settings.value }
    }

    fun getProvider(accountId: String): CloudProvider? {
        val account = accountStore.getAccount(accountId) ?: return null
        return providers.getOrPut(accountId) {
            when (account.provider) {
                CloudProviderType.DEMO_CLOUD -> DemoCloudProvider(accountId)
                CloudProviderType.GOOGLE_DRIVE -> GoogleDriveProvider(accountId) {
                    accountStore.getAccount(accountId)?.accessToken
                }
                CloudProviderType.TERABOX -> TeraBoxProvider(accountId) {
                    accountStore.getAccount(accountId)?.accessToken
                }
            }
        }
    }

    fun invalidateProvider(accountId: String) {
        providers.remove(accountId)
        notifySafRootsChanged()
    }

    fun notifySafRootsChanged() {
        val rootsUri = DocumentsContract.buildRootsUri(CloudDocumentsProvider.AUTHORITY)
        contentResolver.notifyChange(rootsUri, null)
    }

    fun isOnWifi(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    companion object {
        @Volatile
        lateinit var instance: CloudDriveApp
            private set
    }
}
