package com.dhaamsolutions.buniyaad

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        initFirebase(this)
        Notes.channels(this)
        // Every 6 hours or so: is there a newer app? (all app users, reps or not)
        androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork("update", androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            androidx.work.PeriodicWorkRequestBuilder<UpdateWorker>(6, java.util.concurrent.TimeUnit.HOURS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()).build())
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
