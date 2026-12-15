package io.github.reosam.rex.android

import android.app.Application
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.androidDatabase

class RexApplication : Application() {
    lateinit var rex: RexApp
        private set

    override fun onCreate() {
        super.onCreate()
        rex = RexApp(androidDatabase(this), KeystoreSecretStore(this))
        if (rex.signedIn.value) SyncScheduler.schedulePeriodic(this)
    }
}

val android.content.Context.rex: RexApp get() = (applicationContext as RexApplication).rex
