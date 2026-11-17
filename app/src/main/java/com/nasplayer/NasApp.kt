package com.nasplayer

import android.app.Application
import com.nasplayer.data.AppStore
import com.nasplayer.remote.RemoteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NasApp : Application() {

    lateinit var store: AppStore
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = AppStore(this)
        RemoteRegistry.sync(store.current.servers)
        appScope.launch {
            store.data.collect { RemoteRegistry.sync(it.servers) }
        }
    }

    companion object {
        lateinit var instance: NasApp
            private set

        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
