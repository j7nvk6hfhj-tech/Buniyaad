package com.dhaamsolutions.buniyaad

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        initFirebase(this)
        Notes.channels(this)
    }

    companion object {
        fun initFirebase(app: Application) {
            if (FirebaseApp.getApps(app).isEmpty()) {
                FirebaseApp.initializeApp(
                    app,
                    FirebaseOptions.Builder()
                        .setApiKey(Cfg.API_KEY)
                        .setApplicationId(Cfg.APP_ID)
                        .setProjectId(Cfg.PROJECT_ID)
                        .setGcmSenderId(Cfg.SENDER_ID)
                        .setStorageBucket(Cfg.STORAGE)
                        .build()
                )
            }
        }
    }
}
