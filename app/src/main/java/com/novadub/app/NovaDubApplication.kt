package com.novadub.app

import android.app.Application

class NovaDubApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTerminate() {
        container.playerController.release()
        super.onTerminate()
    }
}
