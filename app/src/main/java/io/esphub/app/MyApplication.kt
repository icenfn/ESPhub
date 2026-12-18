package io.esphub.app

import android.app.Application
import io.esphub.app.core.diagnostics.ErrorLogStore
import io.esphub.app.core.project.TextMateSetup
import io.esphub.app.data.db.AppDatabase

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Touch the database once so migrations happen off the main thread at startup.
        ErrorLogStore.install(this)
        AppDatabase.get(this)
        TextMateSetup.initialize(this)
    }
}
