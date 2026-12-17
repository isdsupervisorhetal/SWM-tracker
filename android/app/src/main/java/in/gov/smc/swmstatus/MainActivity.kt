package `in`.gov.smc.swmstatus

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.location.LocationManagerCompat
import org.json.JSONObject
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.webkit.*
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * SWM Project Desk — Android app (5.0.10; the app shows the web app of the server).
 * Connects to the SWM server (admin PC or SMC server) and adds native features that browsers
 * only allow on https:// — GPS location, voice typing (Gujarati/English/Hindi, auto-detected by
 * Google), phone notifications — plus camera/any-file upload, downloads and pull-to-refresh.
 */
class MainActivity : AppCompatActivity() {
    private val ALERTS = "swm_alerts"
    private lateinit var web: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var progress: ProgressBar
    private val prefs by lazy { getSharedPreferences("swm", Context.MODE_PRIVATE) }
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var pendingChooser: WebChromeClient.FileChooserParams? = null
    private var resumed = false
    private var notifId = 100

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    // ---- voice typing through Google's recognizer (handles its own microphone permission) ----
    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (res.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) js("window.__swmSpeech && window.__swmSpeech({text:${JSONObject.quote(text)},done:true})")
        else js("window.__swmSpeech && window.__swmSpeech({done:true})")
    }
    // ---- location (works on http:// too, unlike the browser API) ----
    private var pendingLocation = false
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (pendingLocation) { pendingLocation = false; if (r.values.any { it }) fetchLocation() else js("window.__swmLoc && window.__swmLoc({status:'denied',error:'Location permission was denied.'})") }
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val chooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileCallback ?: return@registerForActivityResult
        fileCallback = null
        if (res.resultCode != Activity.RESULT_OK) { cb.onReceiveValue(null); return@registerForActivityResult }
        val data = res.data
        val uris = mutableListOf<Uri>()
        data?.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
        if (uris.isEmpty()) data?.data?.let { uris.add(it) }
        if (uris.isEmpty()) cameraUri?.let { u -> if (File(cacheDir, "camera/" + u.lastPathSegment).length() > 0) uris.add(u) }
        cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        pendingChooser?.let { openChooser(it) }
        pendingChooser = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        swipe = findViewById(R.id.swipe)
        progress = findViewById(R.id.progress)
        swipe.setColorSchemeColors(0xFF1747B8.toInt(), 0xFFF59E0B.toInt())
        swipe.setOnRefreshListener { web.reload() }
        swipe.setOnChildScrollUpCallback { _, _ -> web.scrollY > 0 }

        CookieManager.getInstance().setAcceptCookie(true)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(false)
            allowFileAccess = false
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "$userAgentString SWMStatusApp/2.0"
        }
        web.addJavascriptInterface(Bridge(), "SWMApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val url = req.url
                val base = Uri.parse(serverUrl() ?: "")
                if ((url.scheme == "http" || url.scheme == "https") && url.host == base.host && url.port == base.port) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: ActivityNotFoundException) { }
                return true
            }
            override fun onPageFinished(view: WebView, url: String) { swipe.isRefreshing = false; CookieManager.getInstance().flush() }
            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) showOffline(err.description?.toString() ?: "")
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                progress.progress = p
                progress.visibility = if (p < 100) View.VISIBLE else View.GONE
            }
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = cb
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    pendingChooser = params
                    cameraPermission.launch(Manifest.permission.CAMERA)
                } else openChooser(params)
                return true
            }
        }
        web.setDownloadListener { url, ua, disp, mime, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) { Toast.makeText(this, "Please download backups from the admin PC browser.", Toast.LENGTH_LONG).show(); return@setDownloadListener }
            try {
                val name = URLUtil.guessFileName(url, disp, mime)
                val r = DownloadManager.Request(Uri.parse(url))
                    .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    .addRequestHeader("User-Agent", ua)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
                Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show() }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })

        if (Build.VERSION.SDK_INT >= 26) {   // v2.2: alert channel with the SWM tune (channel sound cannot change later, so a new id)
            val tune = Uri.parse("android.resource://$packageName/${R.raw.swm_tune}")
            val attrs = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).apply {
                deleteNotificationChannel("swm")
                createNotificationChannel(NotificationChannel(ALERTS, "Remarks & updates", NotificationManager.IMPORTANCE_HIGH).apply { setSound(tune, attrs); enableVibration(true); vibrationPattern = longArrayOf(0, 180, 120, 260) })
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else if (serverUrl() == null) askServer(first = true) else web.loadUrl(serverUrl()!!)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onPause() { super.onPause(); resumed = false; CookieManager.getInstance().flush() }
    override fun onResume() { super.onResume(); resumed = true }
    override fun onDestroy() { if (isFinishing) KeepAliveService.stop(this); super.onDestroy() }

    @SuppressLint("MissingPermission")
    private fun fetchLocation() {
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        } ?: return js("window.__swmLoc && window.__swmLoc({status:'unavailable',error:'Location is turned off. Please switch on GPS / Location.'})")
        var answered = false
        val cancel = CancellationSignal()
        val send = { l: Location? ->
            if (!answered) {
                answered = true
                js(if (l != null) "window.__swmLoc && window.__swmLoc({status:'shared',lat:${l.latitude},lng:${l.longitude},acc:${l.accuracy}})"
                   else "window.__swmLoc && window.__swmLoc({status:'unavailable',error:'Location could not be found. Move to open sky and try again.'})")
            }
        }
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, cancel, ContextCompat.getMainExecutor(this)) { l -> send(l ?: lm.getLastKnownLocation(provider)) }
            Handler(Looper.getMainLooper()).postDelayed({ if (!answered) { cancel.cancel(); send(lm.getLastKnownLocation(provider)) } }, 20000)
        } catch (e: SecurityException) { send(null) }
    }

    private fun serverUrl(): String? = prefs.getString("server", null)

    private fun openChooser(params: WebChromeClient.FileChooserParams) {
        val camOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        var camIntent: Intent? = null
        if (camOk) {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
            cameraUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else cameraUri = null
        // <input capture> → open camera directly
        if (params.isCaptureEnabled && camIntent != null) { chooserLauncher.launch(camIntent); return }
        val accept = params.acceptTypes?.filter { it.isNotBlank() } ?: emptyList()
        val onlyImages = accept.isNotEmpty() && accept.all { it.startsWith("image/") }
        val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (onlyImages) "image/*" else "*/*")
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        val chooser = Intent.createChooser(pick, if (onlyImages) "Select photo" else "Select file")
        if (camIntent != null && onlyImages) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camIntent))
        chooserLauncher.launch(chooser)
    }

    private fun askServer(first: Boolean) {
        val input = EditText(this).apply {
            hint = "http://192.168.1.10:8080"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setText(serverUrl() ?: "http://")
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply { setPadding(56, 24, 56, 0); addView(input) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Server address")
            .setMessage("Enter the address shown on the admin PC (Settings & Backup page or the server window).")
            .setView(box)
            .setCancelable(!first)
            .setPositiveButton("Connect", null)
            .apply { if (!first) setNegativeButton("Cancel", null) }
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                var url = input.text.toString().trim().trimEnd('/')
                if (!url.startsWith("http")) url = "http://$url"
                Toast.makeText(this, "Checking $url …", Toast.LENGTH_SHORT).show()
                thread {
                    val ok = try {
                        val c = URL("$url/api/health").openConnection() as HttpURLConnection
                        c.connectTimeout = 6000; c.readTimeout = 6000
                        val code = c.responseCode; c.disconnect(); code == 200
                    } catch (_: Exception) { false }
                    runOnUiThread {
                        if (ok) {
                            prefs.edit().putString("server", url).apply()
                            dlg.dismiss(); web.clearHistory(); web.loadUrl(url)
                        } else Toast.makeText(this, "Cannot reach $url. Check the address and that you are on the SMC network.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dlg.show()
    }

    private fun showOffline(reason: String) {
        val html = """
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
            <body style="font-family:sans-serif;background:#f3f6f5;color:#14211f;display:flex;align-items:center;justify-content:center;height:90vh;margin:0;text-align:center;padding:24px">
            <div><div style="font-size:52px">📡</div><h2>Server not reachable</h2>
            <p style="color:#5c6b68">Make sure the admin PC is switched on, the SWM server is running and your phone is on the SMC network.</p>
            <p style="color:#9aa">${serverUrl() ?: ""}<br><small>$reason</small></p>
            <button onclick="SWMApp.retry()" style="background:#0d5c55;color:#fff;border:0;padding:12px 22px;border-radius:10px;font-size:16px">Retry</button><br><br>
            <button onclick="SWMApp.changeServer()" style="background:#fff;border:1px solid #ccd;padding:10px 18px;border-radius:10px;font-size:15px">Change server address</button></div></body></html>"""
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        swipe.isRefreshing = false
    }

    inner class Bridge {
        @JavascriptInterface fun changeServer() = runOnUiThread { askServer(first = false) }
        @JavascriptInterface fun retry() = runOnUiThread { serverUrl()?.let { web.loadUrl(it) } }
        @JavascriptInterface fun version(): String = "5.0.10"

        /** lang: "auto" (Gujarati + English + Hindi, detected by Google), or e.g. "gu-IN", "en-IN" */
        @JavascriptInterface fun startSpeech(lang: String) = runOnUiThread {
            val primary = if (lang == "auto" || lang.isBlank()) "gu-IN" else lang
            val others = arrayListOf("gu-IN", "en-IN", "hi-IN").filter { it != primary }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your update (ગુજરાતી / English)")
            if (lang == "auto") {
                i.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", others.toTypedArray())
                if (Build.VERSION.SDK_INT >= 34) {
                    i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    i.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, arrayListOf("gu-IN", "en-IN", "hi-IN"))
                    i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    i.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, arrayListOf("gu-IN", "en-IN", "hi-IN"))
                }
            }
            try { speechLauncher.launch(i) }
            catch (e: ActivityNotFoundException) { js("window.__swmSpeech && window.__swmSpeech({error:'Voice typing is not available on this phone. Install/enable the Google app.',done:true})") }
        }
        @JavascriptInterface fun stopSpeech() { }

        @JavascriptInterface fun getLocation() = runOnUiThread {
            val fine = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (fine || coarse) fetchLocation()
            else { pendingLocation = true; locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
        }

        /** shows a phone notification when the app is in the background */
        @JavascriptInterface fun notify(title: String, body: String) {
            if (resumed) return
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val open = PendingIntent.getActivity(this@MainActivity, 0, Intent(this@MainActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(this@MainActivity, ALERTS).setSmallIcon(R.mipmap.ic_launcher).setContentTitle(title.take(120)).setContentText(body.take(300))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(300))).setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setSound(Uri.parse("android.resource://$packageName/${R.raw.swm_tune}")).setVibrate(longArrayOf(0, 180, 120, 260)).build()
            try { NotificationManagerCompat.from(this@MainActivity).notify(notifId++, n) } catch (_: SecurityException) { }
        }
        @JavascriptInterface fun setBadge(count: Int) { }

        /** v2.2: the page reports sign-in / sign-out; while signed in a quiet foreground service keeps alerts coming in the background */
        @JavascriptInterface fun setLoggedIn(on: Boolean) {
            runOnUiThread { if (on) KeepAliveService.start(this@MainActivity) else KeepAliveService.stop(this@MainActivity) }
        }

        /** v2.1: save a file made in the page (e.g. an Excel sheet) to Downloads and offer to open it. */
        @JavascriptInterface fun saveFile(name: String, base64: String, mime: String) {
            val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100).ifBlank { "file" }
            val type = mime.ifBlank { "application/octet-stream" }
            try {
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                val uri: Uri
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safe); put(MediaStore.MediaColumns.MIME_TYPE, type)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SWM")
                    }
                    uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Exception("Cannot create file")
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                } else {
                    val dir = java.io.File(getExternalFilesDir(null), "Download").apply { mkdirs() }
                    val out = java.io.File(dir, safe); out.writeBytes(bytes)
                    uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", out)
                }
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Saved: Downloads/SWM/$safe", Toast.LENGTH_LONG).show()
                    try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open $safe")) } catch (_: Exception) { }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Could not save file: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
}
