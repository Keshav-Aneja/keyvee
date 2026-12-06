package com.keyvee.pianocoach

import android.app.Application
import com.keyvee.pianocoach.di.AppContainer

class PianoCoachApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
