package `in`.gov.smc.swmstatus

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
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
 * SWM Daily Work Status — Android app.
 * Connects to the server running on the admin PC (e.g. http://192.168.1.10:8080) and provides
 * camera / gallery photo upload, file downloads, pull-to-refresh and a "change server" option.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var progress: ProgressBar
    private val prefs by lazy { getSharedPreferences("swm", Context.MODE_PRIVATE) }
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var pendingChooser: WebChromeClient.FileChooserParams? = null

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
        swipe.setColorSchemeColors(0xFF0D5C55.toInt(), 0xFFF2A33A.toInt())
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
            userAgentString = "$userAgentString SWMStatusApp/1.0"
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
                    .setDestinationInPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
                Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show() }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else if (serverUrl() == null) askServer(first = true) else web.loadUrl(serverUrl()!!)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }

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
        val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        val chooser = Intent.createChooser(pick, "Select photo")
        if (camIntent != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camIntent))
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
        @JavascriptInterface fun version(): String = "1.0"
    }
}
