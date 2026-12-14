package com.dhaamsolutions.buniyaad

/** Fixed settings. None of these are secret: the website shows the same Firebase values. */
object Cfg {
    const val SITE = "https://j7nvk6hfhj-tech.github.io/Buniyaad/"
    const val SITE_HOST = "j7nvk6hfhj-tech.github.io"
    const val PROJECT_ID = "dhaam-buniyaad"
    const val SENDER_ID = "1097753227610"
    const val STORAGE = "dhaam-buniyaad.firebasestorage.app"
    // From Firebase console → Project settings → the Android app (filled in after the app is registered)
    const val API_KEY = "AIzaSyBn46BAT-e7PkEPpBJR3xuNqDKqZP5R_U8"
    const val APP_ID = "1:1097753227610:android:4cf9d6b3e2174953968363"
    // Firebase console → Authentication → Sign-in method → Google → Web SDK configuration → Web client ID
    const val WEB_CLIENT_ID = "1097753227610-spqqntcfruvbhufcs2a7jacj9oj70cvv.apps.googleusercontent.com"

    // Quiet mode
    const val DEALER_RADIUS = 120f      // metres around a dealer
    const val MOVE_RADIUS = 300f        // the moving circle
    const val DWELL_MS = 3 * 60 * 1000  // at a dealer this long without a check-in: one reminder
    const val MAX_DEALER_FENCES = 95    // Android allows 100 circles per app
    const val REFRESH_KM = 3.0          // pick the nearest dealers again after moving this far
}
