package cl.duoc.deepsource

import android.app.Application
import cl.duoc.deepsource.data.firebase.FirebasePlatform

class DeepSourceApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebasePlatform.initialize(this)
    }
}
