package app.fuel

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import org.json.JSONObject
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

class HomeActivity : ComponentActivity() {
    // Photo / label buttons in the web UI use <input type=file>; WebView needs this to open the picker or camera.
    var fileCb: ValueCallback<Array<Uri>>? = null
    var shot: Uri? = null                                   // where the camera app writes the photo
    val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        val res: Array<Uri>? = when {
            r.resultCode != android.app.Activity.RESULT_OK -> null
            data?.data != null || data?.clipData != null -> WebChromeClient.FileChooserParams.parseResult(r.resultCode, data)
            shot != null -> arrayOf(shot!!)                  // camera returns no data, just fills our file
            else -> null
        }
        fileCb?.onReceiveValue(res); fileCb = null; shot = null
    }
    var camCb: (() -> Unit)? = null
    val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) camCb?.invoke() else onCamDenied?.invoke(); camCb = null }
    var onCamDenied: (() -> Unit)? = null
    var actCb: (() -> Unit)? = null
    val actPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) Steps.schedule(this); actCb?.invoke(); actCb = null }
    var notifCb: (() -> Unit)? = null
    val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { notifCb?.invoke(); notifCb = null }
    var onResumed: (() -> Unit)? = null
    override fun onResume() { super.onResume(); onResumed?.invoke() }
    /** Change the launcher icon only once the user has left: Android may close an app whose launcher entry changes.
     *  Not while the camera, a file picker or the speech screen is open on top. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && fileCb == null && onSpeech == null) Look.applyIcon(this)
    }
    var early: WebView? = null                              // the diary, already loading; DiaryWeb puts it on screen
    var openScan: () -> Unit = {}
    var openPick: () -> Unit = {}                           // scan one barcode for the page, see NativeBridge.scanFor
    var onPicked: ((String) -> Unit)? = null
    var openServer: () -> Unit = {}
    fun withCamera(go: () -> Unit, denied: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) go()
        else { camCb = go; onCamDenied = denied; camPerm.launch(Manifest.permission.CAMERA) }
    }
    /** Camera (when the page asked for capture, or alongside the gallery) + file picker in one chooser. */
    fun pick(p: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>) {
        fileCb?.onReceiveValue(null); fileCb = cb; shot = null
        fun launch(withCam: Boolean) {
            val pickIntent = p.createIntent()
            var intent: Intent = pickIntent
            if (withCam) try {
                val dir = java.io.File(cacheDir, "shots").apply { mkdirs() }
                val f = java.io.File.createTempFile("shot", ".jpg", dir)
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
                val cam = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                cam.clipData = android.content.ClipData.newRawUri("", uri)
                shot = uri
                intent = if (p.isCaptureEnabled) cam
                else Intent(Intent.ACTION_CHOOSER).putExtra(Intent.EXTRA_INTENT, pickIntent).putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cam))
            } catch (_: Exception) { shot = null }
            try { fileLauncher.launch(intent) } catch (e: Exception) {
                shot = null
                try { fileLauncher.launch(pickIntent) } catch (e2: Exception) { fileCb?.onReceiveValue(null); fileCb = null }
            }
        }
        if (p.isCaptureEnabled) withCamera({ launch(true) }, { launch(false) }) else launch(true)
    }
    var onMicPerm: (() -> Unit)? = null
    var onMicDenied: (() -> Unit)? = null
    val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) onMicPerm?.invoke() else onMicDenied?.invoke() }
    var onSpeech: ((String?) -> Unit)? = null               // null = cancelled / nothing heard
    val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        onSpeech?.invoke(text.takeIf { r.resultCode == RESULT_OK && !it.isNullOrBlank() }); onSpeech = null
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = Settings(this)
        Look.load(this)
        Steps.schedule(this)
        Steps.startService(this)                            // normally already running; no-op unless the user turned it on
        if (settings.configured) early = diaryWebView(this, settings)
        setContent {
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            val c = Look.now(dark)
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = c.acc, onPrimary = c.onAcc, background = c.bg, surface = c.bg)
                else lightColorScheme(primary = c.acc, onPrimary = c.onAcc, background = c.bg, surface = c.bg),
            ) { Surface(Modifier.fillMaxSize()) { Root(settings) } }
        }
    }
}

@Composable
fun Root(settings: Settings) {
    var configured by remember { mutableStateOf(settings.configured) }
    var tab by remember { mutableStateOf(0) }                 // always open on the diary
    val api = remember(configured) { Api(settings) }
    val act = LocalContext.current as HomeActivity
    var dirty by remember { mutableStateOf(false) }           // something was added natively; diary page is stale
    var reloadKey by remember { mutableStateOf(0) }
    var pick by remember { mutableStateOf(false) }            // the scanner hands its barcode to the page instead of logging
    LaunchedEffect(tab) { if (tab != 1) pick = false }
    LaunchedEffect(tab) { if (tab == 0 && dirty) { dirty = false; reloadKey++ } }
    DisposableEffect(Unit) { act.openScan = { pick = false; tab = 1 }; act.openPick = { pick = true; tab = 1 }; act.openServer = { tab = 2 }; onDispose { act.openScan = {}; act.openPick = {}; act.openServer = {} } }
    BackHandler(enabled = tab != 0) { tab = 0 }
    if (!configured) { SetupScreen(settings) { configured = true; tab = 0 }; return }

    Scaffold(
        bottomBar = {
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            val acc = MaterialTheme.colorScheme.primary
            val item = NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                selectedTextColor = acc,
                indicatorColor = acc,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            NavigationBar(
                containerColor = Look.now(dark).bg,
                tonalElevation = 0.dp,
            ) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.Restaurant, null) }, label = { Text("Diary", fontWeight = if (tab == 0) FontWeight.SemiBold else FontWeight.Normal) }, colors = item)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.QrCodeScanner, null) }, label = { Text("Scan", fontWeight = if (tab == 1) FontWeight.SemiBold else FontWeight.Normal) }, colors = item)
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            // Keep the diary WebView alive across tab switches so scroll/state survive.
            Box(Modifier.fillMaxSize().then(if (tab == 0) Modifier else Modifier.size(0.dp))) { DiaryWeb(settings, visible = tab == 0, reloadKey = reloadKey) }
            // Opaque surface so the diary behind it never shows through.
            if (tab != 0) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (tab) {
                    1 -> ScanScreen(settings, api, onPick = if (pick) { code -> tab = 0; act.onPicked?.invoke(code); act.onPicked = null } else null) { dirty = true }
                    2 -> SetupScreen(settings, showBack = true) { configured = true; tab = 0 }
                }
            }
        }
    }
}

/** Bridge for the web UI: voice dictation, steps, scanner and server settings. */
class NativeBridge(private val act: HomeActivity, private val web: () -> WebView?) {
    private var rec: SpeechRecognizer? = null

    @JavascriptInterface fun listen() = act.runOnUiThread { start() }
    @JavascriptInterface fun stop() = act.runOnUiThread { rec?.stopListening() }
    /** Today's steps (and finished days not yet uploaded) from the phone's step counter -> window.onNativeSteps(json). */
    @JavascriptInterface fun steps() = act.runOnUiThread {
        fun push(status: String) {
            val o = JSONObject().put("status", status).put("day", java.time.LocalDate.now().toString())
                .put("steps", Steps.today(act)).put("past", Steps.past(act))
            web()?.evaluateJavascript("window.onNativeSteps&&window.onNativeSteps(${o})", null)
        }
        if (!Steps.available(act)) { push("nosensor"); return@runOnUiThread }
        fun go() { Steps.snapshot(act) { ok -> push(if (ok) "ok" else "error") } }
        if (Steps.granted(act)) go()
        else { act.actCb = { if (Steps.granted(act)) go() else push("denied") }; act.actPerm.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
    }
    /** All-day counting and its notification: {allDay, notif} -> window.onNativeStepsCfg(json), also after coming back from the phone's settings. */
    private fun notifOn() = androidx.core.app.NotificationManagerCompat.from(act).areNotificationsEnabled()
    private fun pushCfg(denied: Boolean = false) {
        val o = JSONObject().put("allDay", Steps.allDay(act) && Steps.granted(act)).put("notif", notifOn()).put("sensor", Steps.available(act)).put("denied", denied)
        web()?.evaluateJavascript("window.onNativeStepsCfg&&window.onNativeStepsCfg(${o})", null)
    }
    @JavascriptInterface fun stepsCfg() = act.runOnUiThread { act.onResumed = { pushCfg() }; pushCfg() }
    @JavascriptInterface fun setStepsAllDay(on: Boolean) = act.runOnUiThread {
        fun go() { Steps.setAllDay(act, on); pushCfg() }
        if (!on || Steps.granted(act)) go()
        else { act.actCb = { if (Steps.granted(act)) go() else pushCfg(denied = true) }; act.actPerm.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
    }
    @JavascriptInterface fun setStepsNotif(on: Boolean) = act.runOnUiThread {
        fun openSettings() = act.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.packageName))
        if (on == notifOn()) { pushCfg(); return@runOnUiThread }
        if (!on || android.os.Build.VERSION.SDK_INT < 33) { openSettings(); return@runOnUiThread }     // only the user can switch these
        act.notifCb = { if (notifOn()) Steps.startService(act) else openSettings(); pushCfg() }          // starting again makes it appear
        act.notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    /** Shown in the web settings next to the newest version on the server. */
    @JavascriptInterface fun version(): String = act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: ""
    /** The page's color: {key, light, dark}, see app/colors.py in the server repository. Sent on every load and change. */
    @JavascriptInterface fun color(json: String) = act.runOnUiThread { Look.set(act, json) }
    @JavascriptInterface fun ackSteps(day: String) { Steps.ack(act, day) }
    /** The page's "Scan barcode" button: use the native scanner tab (reliable camera + ML Kit) instead of in-page video. */
    @JavascriptInterface fun server() = act.runOnUiThread { act.openServer() }
    /** Scan one barcode and give it to the page -> window.onNativeBarcode(code). Nothing is logged. */
    @JavascriptInterface fun scanFor() = act.runOnUiThread {
        act.onPicked = { code -> web()?.evaluateJavascript("window.onNativeBarcode&&window.onNativeBarcode(${JSONObject.quote(code)})", null) }
        act.openPick()
    }
    @JavascriptInterface fun scan() = act.runOnUiThread { act.openScan() }

    private fun push(kind: String, text: String) {
        web()?.evaluateJavascript("window.onNativeSpeech&&window.onNativeSpeech(${JSONObject.quote(text)},'$kind')", null)
    }

    private fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)

    /** Prefer the voice app's own screen: some recognizers reject background binding with ERROR_CLIENT (5). */
    private fun start() {
        act.onSpeech = { text -> if (text != null) push("final", text); push("end", "") }
        try { act.speechLauncher.launch(speechIntent()) }
        catch (_: Exception) { act.onSpeech = null; startService() }   // no such screen on this phone
    }

    private fun startService() {
        if (ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            act.onMicPerm = { startService() }; act.onMicDenied = { push("error", "microphone permission denied") }; act.micPerm.launch(Manifest.permission.RECORD_AUDIO); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(act)) { push("error", "no speech service on this phone"); return }
        rec?.destroy()
        rec = SpeechRecognizer.createSpeechRecognizer(act).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(b: android.os.Bundle) { b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { push("partial", it) } }
                override fun onResults(b: android.os.Bundle) { b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { push("final", it) }; push("end", "") }
                override fun onError(e: Int) { push(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "end" else "error", "speech error $e"); }
                override fun onReadyForSpeech(p: android.os.Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, b: android.os.Bundle?) {}
            })
            r.startListening(speechIntent().putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }
}

/** The page itself. Loading starts here, before the app's own screen is built: the two then run side by side and the diary shows sooner. */
@SuppressLint("SetJavaScriptEnabled")
fun diaryWebView(act: HomeActivity, cfg: Settings): WebView = WebView(act).apply {
    val view = this
    val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    setBackgroundColor(Look.now(night).bg.toArgb())         // no white flash before the page draws
    // The page used to be served from a stale service-worker cache; wipe web caches once per app version so updates show.
    val prefs = act.getSharedPreferences("fuel_web", 0)
    if (prefs.getInt("cache_gen", 0) < 4) {
        clearCache(true); android.webkit.WebStorage.getInstance().deleteAllData()
        prefs.edit().putInt("cache_gen", 4).apply()
    }
    settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    val home = Uri.parse(cfg.url).host
    fun browse(u: Uri) {
        try { act.startActivity(Intent(Intent.ACTION_VIEW, u)) }
        catch (_: android.content.ActivityNotFoundException) { android.widget.Toast.makeText(act, "No browser found", android.widget.Toast.LENGTH_LONG).show() }
    }
    webViewClient = object : WebViewClient() {
        // The password is for the Fuel server only.
        override fun onReceivedHttpAuthRequest(v: WebView, h: HttpAuthHandler, host: String, realm: String) {
            if (host.equals(home, ignoreCase = true)) h.proceed(cfg.username, cfg.password) else h.cancel()
        }
        // Links to other sites open in the browser. Redirects stay here, for servers behind a sign-in page on another address.
        override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest): Boolean {
            val away = r.isForMainFrame && !r.isRedirect && r.url.scheme in listOf("http", "https") &&
                !r.url.host.equals(home, ignoreCase = true) && Uri.parse(v.url ?: "").host.equals(home, ignoreCase = true)
            if (away) browse(r.url)
            return away
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
            act.pick(p, cb); return true
        }
        // getUserMedia() from the page (web barcode scanner): grant once Android's own camera permission is held.
        override fun onPermissionRequest(req: android.webkit.PermissionRequest) {
            act.runOnUiThread {
                val wantsCam = req.resources.contains(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                if (!wantsCam) { req.deny(); return@runOnUiThread }
                act.withCamera({ req.grant(arrayOf(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE)) }, { req.deny() })
            }
        }
    }
    // Downloads go to the phone's browser: a WebView ignores them.
    setDownloadListener { url, _, _, _, _ -> browse(Uri.parse(url)) }
    addJavascriptInterface(NativeBridge(act) { view }, "FuelNative")
    val hdr = if (cfg.password.isNotEmpty()) mapOf("Authorization" to okhttp3.Credentials.basic(cfg.username, cfg.password)) else emptyMap()
    loadUrl(cfg.url, hdr)
}

@Composable
fun DiaryWeb(cfg: Settings, visible: Boolean, reloadKey: Int = 0) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var seenKey by remember { mutableStateOf(reloadKey) }
    // Ask the page first: it closes what is open, or returns to the Diary, and says whether it did. Pages older than this app don't know.
    val act = LocalContext.current as HomeActivity
    BackHandler(enabled = visible) {
        val w = web
        if (w == null) act.moveTaskToBack(true)
        else w.evaluateJavascript("window.fuelBack ? String(fuelBack()) : 'unknown'") { r ->
            if (r?.contains("true") == true) return@evaluateJavascript
            if (r?.contains("unknown") == true && w.canGoBack()) w.goBack() else act.moveTaskToBack(true)
        }
    }
    AndroidView(factory = { (act.early ?: diaryWebView(act, cfg)).also { act.early = null; web = it } }, modifier = Modifier.fillMaxSize(), update = {
        if (visible) it.onResume() else it.onPause()
        if (reloadKey != seenKey) { seenKey = reloadKey; it.reload() }
    })
}

@Composable
fun SetupScreen(settings: Settings, showBack: Boolean = false, onDone: () -> Unit) {
    var url by remember { mutableStateOf(settings.url) }
    var user by remember { mutableStateOf(settings.username) }
    var pw by remember { mutableStateOf(settings.password) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Fuel server", style = MaterialTheme.typography.headlineSmall)
        Text("Address of your Fuel server, e.g. http://192.168.1.20:8420 or https://fuel.example.com")
        OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pw, { pw = it }, label = { Text("Password (if set)") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy && url.isNotBlank(), onClick = {
            busy = true; status = "Connecting…"
            settings.url = if (url.startsWith("http")) url else "http://$url"; settings.username = user; settings.password = pw
            scope.launch {
                status = try { if (Api(settings).ping()) { onDone(); "Connected" } else "Server said no (check password)" }
                catch (e: Exception) { "Can't reach server: ${e.message}" }
                busy = false
            }
        }) { Text("Connect") }
        if (status.isNotEmpty()) Text(status)
    }
}
