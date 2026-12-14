package com.dhaamsolutions.buniyaad

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.Priority
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** The Buniyaad website, inside the app, plus what only an app can do (see Bridge). */
class MainActivity : AppCompatActivity() {
    lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var camUri: Uri? = null
    private var afterPerm: (() -> Unit)? = null
    private var pageReady = false
    private val opens = ArrayList<String>()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val f = afterPerm; afterPerm = null; f?.invoke(); resumed()
    }
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> gotFiles(r.resultCode, r.data) }
    private val settingsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { resumed() }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        WebView.setWebContentsDebuggingEnabled(true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION") databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            setGeolocationEnabled(true)
            textZoom = 100
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = "$userAgentString BuniyaadApp/${BuildConfig.VERSION_CODE}"
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(Bridge(this), "BNYApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = route(request.url)
            override fun onPageFinished(view: WebView, url: String) { pageReady = true; deliver() }
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) { pageReady = false }
        }
        web.webChromeClient = Chrome()
        web.setDownloadListener { url, _, cd, mime, _ -> download(url, cd, mime) }
        onBackPressedDispatcher.addCallback(this) { back() }
        takeIntent(intent)
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(Cfg.SITE)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { Quiet.sync(applicationContext); Push.ensureToken(applicationContext) } }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); web.saveState(outState) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); takeIntent(intent); deliver() }
    override fun onResume() { super.onResume(); Updater.foreground = true; resumed()
        lifecycleScope.launch(Dispatchers.IO) { runCatching { Updater.check(applicationContext) } } }
    override fun onPause() { super.onPause(); Updater.foreground = false }

    /** Tell the page the app came back (after a settings page, for example) */
    fun resumed() {
        if (pageReady) web.evaluateJavascript("window.__bnyAppResume&&window.__bnyAppResume()", null)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { Quiet.sync(applicationContext) } }
    }

    // ---------- links ----------
    private fun route(u: Uri): Boolean {
        val s = u.scheme ?: ""
        if ((s == "https" || s == "http") && u.host == Cfg.SITE_HOST) return false
        if (s == "blob" || s == "data" || s == "about" || s == "javascript") return false
        openExternal(u.toString()); return true
    }

    fun openExternal(url: String) = runOnUiThread {
        try {
            val i = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i)
        } catch (e: Exception) { toast("No app on this phone can open this.") }
    }

    // ---------- opening a screen from a notification ----------
    private fun takeIntent(i: Intent?) {
        if (i == null) return
        val j = JSONObject()
        i.getStringExtra("rule")?.let { j.put("rule", it) }
        i.getStringExtra("checkin")?.let { j.put("checkin", it) }
        if (j.length() > 0) opens.add(j.toString())
        i.removeExtra("rule"); i.removeExtra("checkin")
    }
    private fun deliver() {
        if (!pageReady) return
        while (opens.isNotEmpty()) { val j = opens.removeAt(0); web.evaluateJavascript("window.__bnyAppOpen&&window.__bnyAppOpen($j)", null) }
    }

    private fun back() {
        web.evaluateJavascript("(window.__bnyAppBack&&window.__bnyAppBack())?'1':''") { r ->
            if (r?.contains("1") == true) return@evaluateJavascript
            if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
        }
    }

    fun js(cb: String, data: JSONObject) = runOnUiThread {
        web.evaluateJavascript("window.__bnyAppCb&&window.__bnyAppCb(${JSONObject.quote(cb)},$data)", null)
    }
    fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }

    // ---------- Google sign-in (Google does not allow it inside web pages in apps) ----------
    fun signIn(cb: String) = lifecycleScope.launch {
        try {
            val opt = GetSignInWithGoogleOption.Builder(Cfg.WEB_CLIENT_ID).build()
            val res = CredentialManager.create(this@MainActivity)
                .getCredential(this@MainActivity, GetCredentialRequest.Builder().addCredentialOption(opt).build())
            val cr = res.credential
            if (cr is CustomCredential && cr.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val tok = GoogleIdTokenCredential.createFrom(cr.data).idToken
                withContext(Dispatchers.IO) { runCatching { FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(tok, null)).await() } }
                js(cb, JSONObject().put("ok", true).put("idToken", tok))
            } else js(cb, JSONObject().put("ok", false).put("err", "Unexpected sign-in type"))
        } catch (e: GetCredentialCancellationException) {
            js(cb, JSONObject().put("ok", false).put("cancel", true))
        } catch (e: Exception) {
            js(cb, JSONObject().put("ok", false).put("err", (e.javaClass.simpleName + ": " + (e.message ?: ""))))
        }
    }

    fun signOut() = lifecycleScope.launch(Dispatchers.IO) {
        runCatching { Quiet.stop(applicationContext) }
        runCatching { Push.dropToken(applicationContext) }
        runCatching { FirebaseAuth.getInstance().signOut() }
        Store.setUser(applicationContext, null)
        runCatching { CredentialManager.create(this@MainActivity).clearCredentialState(ClearCredentialStateRequest()) }
    }

    // ---------- permissions and settings pages ----------
    fun ask(what: String): Unit = runOnUiThread {
        try {
            when (what) {
                "loc" -> permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                "always" -> when {
                    !Perm.fine(this) -> { afterPerm = { if (Perm.fine(this)) ask("always") }
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
                    Build.VERSION.SDK_INT >= 29 -> { afterPerm = { if (!Perm.always(this)) settingsLauncher.launch(Perm.appSettings(this)) }
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }
                    else -> resumed()
                }
                "activity" -> if (Build.VERSION.SDK_INT >= 29) {
                    afterPerm = { if (!Perm.activity(this)) settingsLauncher.launch(Perm.appSettings(this)) }
                    permLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                }
                "notif" -> if (Build.VERSION.SDK_INT >= 33 && !Perm.notif(this)) {
                    afterPerm = { if (!Perm.notif(this)) settingsLauncher.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
                    permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                } else settingsLauncher.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                "battery" -> try { settingsLauncher.launch(Perm.batteryAsk(this)) } catch (e: Exception) { settingsLauncher.launch(Perm.appSettings(this)) }
                "oem" -> settingsLauncher.launch(Perm.firstWorking(this, Perm.oemIntents()) ?: Perm.appSettings(this))
                "gps" -> settingsLauncher.launch(Perm.locationSettings())
                "camera" -> permLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                "installs" -> settingsLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
                else -> settingsLauncher.launch(Perm.appSettings(this))
            }
        } catch (e: Exception) {
            try { settingsLauncher.launch(Perm.appSettings(this)) } catch (_: Exception) { }
        }
    }

    /** One accurate reading for a check-in, with the fake-GPS flag the website can't see */
    fun fix(cb: String) = lifecycleScope.launch {
        if (!Perm.anyLoc(this@MainActivity)) { js(cb, JSONObject().put("ok", false).put("err", "perm")); return@launch }
        val l = withContext(Dispatchers.IO) { Quiet.where(applicationContext, Priority.PRIORITY_HIGH_ACCURACY, 20_000) }
        if (l == null) { js(cb, JSONObject().put("ok", false).put("err", "nofix")); return@launch }
        val mock = if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider
        if (mock) Store.setLastMock(applicationContext, System.currentTimeMillis())
        js(cb, JSONObject().put("ok", true).put("lat", l.latitude).put("lng", l.longitude)
            .put("acc", if (l.hasAccuracy()) l.accuracy.toDouble() else 0.0).put("mock", mock).put("t", l.time))
    }

    // ---------- files ----------
    private fun download(url: String, cd: String?, mime: String?) {
        if (!url.startsWith("http")) return
        try {
            val name = URLUtil.guessFileName(url, cd, mime)
            val r = DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mime)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
            toast("Downloading $name")
        } catch (e: Exception) { openExternal(url) }
    }

    /** A file the page made (Excel, PDF…): saved to Downloads/Buniyaad and opened */
    fun saveFile(name: String, mime: String, b64: String) = lifecycleScope.launch {
        val uri = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Buniyaad")
                    }
                    val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                    contentResolver.openOutputStream(u)!!.use { it.write(bytes) }
                    u
                } else {
                    val dir = File(getExternalFilesDir(null), "Download").apply { mkdirs() }
                    val f = File(dir, name); f.writeBytes(bytes)
                    FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                }
            }.getOrNull()
        }
        if (uri == null) { toast("Couldn't save the file."); return@launch }
        toast(if (Build.VERSION.SDK_INT >= 29) "Saved in Downloads/Buniyaad: $name" else "Saved: $name")
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }

    private fun gotFiles(code: Int, data: Intent?) {
        val cb = fileCb ?: return
        fileCb = null
        if (code != RESULT_OK) { cb.onReceiveValue(null); return }
        val list = ArrayList<Uri>()
        data?.clipData?.let { for (i in 0 until it.itemCount) list.add(it.getItemAt(i).uri) }
        if (list.isEmpty()) data?.data?.let { list.add(it) }
        if (list.isEmpty()) camUri?.let { u ->
            val size = runCatching { contentResolver.openFileDescriptor(u, "r")?.use { it.statSize } ?: 0L }.getOrDefault(0L)
            if (size > 0) list.add(u)
        }
        cb.onReceiveValue(if (list.isEmpty()) null else list.toTypedArray())
    }

    inner class Chrome : WebChromeClient() {
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            if (Perm.anyLoc(this@MainActivity)) { callback.invoke(origin, true, false); return }
            afterPerm = { callback.invoke(origin, Perm.anyLoc(this@MainActivity), false) }
            permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread {
                if (request.origin.host != Cfg.SITE_HOST) { request.deny(); return@runOnUiThread }
                val wantsCam = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                val grant = {
                    val ok = request.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && Perm.camera(this@MainActivity) }.toTypedArray()
                    if (ok.isEmpty()) request.deny() else request.grant(ok)
                }
                if (wantsCam && !Perm.camera(this@MainActivity)) { afterPerm = grant; permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) } else grant()
            }
        }

        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
            fileCb?.onReceiveValue(null)
            fileCb = cb
            val accept = p.acceptTypes.joinToString(",").lowercase()
            val image = accept.contains("image")
            val go = {
                val pick = p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                var cam: Intent? = null
                if (image && Perm.camera(this@MainActivity)) {
                    val f = File(cacheDir, "cam/shot-${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
                    camUri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                    cam = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, camUri)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else camUri = null
                val i = if (p.isCaptureEnabled && cam != null) cam
                        else Intent.createChooser(pick, null).apply { if (cam != null) putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cam)) }
                try { fileLauncher.launch(i) } catch (e: Exception) { fileCb?.onReceiveValue(null); fileCb = null }
            }
            if (image && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                afterPerm = go; permLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            } else go()
            return true
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val tmp = WebView(this@MainActivity)
            tmp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val u = r.url
                    if (u.host == Cfg.SITE_HOST) web.loadUrl(u.toString()) else openExternal(u.toString())
                    v.destroy(); return true
                }
            }
            (resultMsg.obj as WebView.WebViewTransport).webView = tmp
            resultMsg.sendToTarget()
            return true
        }
    }
}
