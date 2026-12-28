package com.jax.unduhin

import android.app.Application

class UnduhinApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DownloadStore.attach(this)
        Engine.start(this)
    }
}
