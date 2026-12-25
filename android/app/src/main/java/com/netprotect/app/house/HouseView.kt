package com.netprotect.app.house

import com.netprotect.app.live.PositionsSession
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.netprotect.app.account.AccountState
import com.netprotect.app.account.AccountViewModel
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.Job as PhoneJob
import com.netprotect.app.pairing.Phone
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException

private const val TAG = "HouseView"
private const val ORIGIN = "https://appassets.androidplatform.net"

/** Address of the 3D page. The host is reserved by Android and served from the app's own files. */
const val HOUSE_URL = "$ORIGIN/assets/house/index.html"

private const val COMBINE_MS = 1_000L
private const val RETRY_MS = 5_000L

/** How each camera phone is, for the fog view. */
private fun healthMessage(account: AccountViewModel): String {
    val cameras = account.phones.filter { it.role == PhoneJob.Camera.wireName }
    val phones = cameraList(account)
    cameras.forEachIndexed { i, phone ->
        val health = phone.health?.let {
            JSONObject().put("recording", it.recording).put("healthState", it.state.wireName)
                .put("stoppedForHeat", it.stoppedForHeat)
        }
        phones.getJSONObject(i).put("status", phone.status ?: JSONObject.NULL)
            .put("lastSeenAt", phone.lastSeenMs ?: JSONObject.NULL).put("health", health ?: JSONObject.NULL)
    }
    val offline = (account.state as? AccountState.Home)?.offline == true
    return JSONObject().put("type", "health").put("offline", offline).put("phones", phones)
        .put("sensors", sensorList(account)).toString()
}

/** The camera phones the page may place, with their angles of view if they have reported them. */
private fun cameraList(account: AccountViewModel) = JSONArray(
    account.phones.filter { it.role == PhoneJob.Camera.wireName }.map { phone ->
        // A phone that has been moved since it was calibrated no longer knows where people stand.
        val moved = account.events.filter { it.deviceId == phone.id && it.type == "tamper" && it.reason in MOVED }
            .maxOfOrNull { it.startedAtMs }
        JSONObject().put("id", phone.id).put("name", phone.name)
            .putOpt("horizontalFov", phone.health?.horizontalFov).putOpt("verticalFov", phone.health?.verticalFov)
            .putOpt("movedAt", moved)
    },
)

private val MOVED = setOf("moved", "power_and_movement")

/** The vibration phones, which the page fixes to doors and windows. */
private fun sensorList(account: AccountViewModel) = JSONArray(
    account.phones.filter { it.role == PhoneJob.Vibration.wireName }.map { phone ->
        val felt = account.events.filter { it.deviceId == phone.id && it.type in MOVEMENT_EVENTS }
            .maxOfOrNull { it.startedAtMs }
        JSONObject().put("id", phone.id).put("name", phone.name)
            .put("listening", phone.health?.detecting == true)
            .put("status", phone.status ?: JSONObject.NULL)
            .put("lastSeenAt", phone.lastSeenMs ?: JSONObject.NULL)
            .put("lastEventAt", felt ?: JSONObject.NULL)
    },
)

private val MOVEMENT_EVENTS = setOf("knock", "opened", "forced_entry")

/** A web view that can show the app's own pages and nothing else. */
@SuppressLint("SetJavaScriptEnabled")
private fun localPage(context: Context): WebView {
    val assets = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    return WebView(context).apply {
        // Without this the page gets a zero-height viewport and draws nothing.
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            // Only the app's own files. Everything else gets an empty refusal.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                assets.shouldInterceptRequest(request.url)
                    ?: WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
    }
}

/**
 * The made-up example home. It needs no account or internet, and the page is given no way to
 * reach the app, so it can neither read nor save anything.
 */
@Composable
fun ExampleScreen(modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { localPage(it).apply { loadUrl("$HOUSE_URL#demo") } },
        onRelease = { it.destroy() },
    )
}

/** A saved event to show in the house, and the moment the video beside it is at. */
class Replay(val message: String, val atMs: () -> Long)

/** The house builder, for a signed-in member of a household. */
@Composable
fun HouseScreen(
    modifier: Modifier = Modifier,
    onOpenCamera: (String) -> Unit = {},
    replay: Replay? = null,
    account: AccountViewModel = viewModel(),
) {
    val home = account.state as? AccountState.Home
    if (home == null) {
        CircularProgressIndicator()
    } else if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        Text("Update Android System WebView to use the house plan.", modifier, textAlign = TextAlign.Center)
    } else {
        HousePage(home.householdId, account, onOpenCamera, replay, modifier)
    }
}

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
@Composable
private fun HousePage(
    householdId: String,
    account: AccountViewModel,
    onOpenCamera: (String) -> Unit,
    replay: Replay?,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val plans = remember(householdId) {
        HousePlans(HouseStore(context.applicationContext), createBackend(context), householdId)
    }
    var watching by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    // Sessions with the cameras: where people are now, and pictures for calibration.
    var page by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var positions by remember { mutableStateOf(false) }
    val stills = remember(householdId) { mutableMapOf<String, PositionsSession>() }
    fun session(deviceId: String, wantStill: Boolean, onSight: (JSONObject) -> Unit, onStill: (JSONObject) -> Unit, onFailed: () -> Unit) =
        PositionsSession(
            context.applicationContext, createBackend(context), householdId, deviceId, wantStill, onSight, onStill,
        ) { onFailed() }
    // Ends as soon as the owner looks elsewhere, so the cameras stop sending.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(positions, owner) {
        if (!positions) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val running = mutableMapOf<String, PositionsSession>()
            try {
                while (true) {
                    // A camera that couldn't be reached is asked again.
                    account.phones.filter { it.role == PhoneJob.Camera.wireName && it.id !in running }.forEach { phone ->
                        running[phone.id] = session(
                            phone.id, false, { page?.invoke(it.toString()) }, {},
                            { running.remove(phone.id) },
                        ).also { it.start() }
                    }
                    delay(RETRY_MS)
                }
            } finally {
                running.values.toList().forEach { it.close() }
            }
        }
    }
    DisposableEffect(householdId) { onDispose { stills.values.toList().forEach { it.close() } } }

    fun takeStill(deviceId: String) {
        fun done(answer: String) {
            stills.remove(deviceId)?.close()
            page?.invoke(answer)
        }
        stills.remove(deviceId)?.close()
        stills[deviceId] = session(
            deviceId, true, {}, { done(it.toString()) },
            { done(JSONObject().put("type", "still").put("deviceId", deviceId).put("image", JSONObject.NULL).toString()) },
        ).also { it.start() }
    }

    // "Open a file" and "Save a file" use the phone's own file screens.
    var chosen by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        chosen?.onReceiveValue(uri?.let { arrayOf(it) })
        chosen = null
    }
    var exporting by remember { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = exporting
        exporting = null
        if (uri != null && text != null) {
            try {
                context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
            } catch (e: IOException) {
                Log.w(TAG, "Could not save the file", e)
                failed = "The file couldn't be saved."
            }
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        failed?.let {
            Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            Button({ failed = null; attempt++ }) { Text("Try again") }
        }
        androidx.compose.runtime.key(attempt) {
            AndroidView(
                modifier = Modifier.weight(1f).clipToBounds(),
                factory = { viewContext ->
                    localPage(viewContext).apply {
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                view: WebView,
                                callback: ValueCallback<Array<Uri>>,
                                parameters: FileChooserParams,
                            ): Boolean {
                                chosen?.onReceiveValue(null)
                                chosen = callback
                                open.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                return true
                            }
                        }
                        // The object this adds exists only for pages from the app itself.
                        WebViewCompat.addWebMessageListener(this, "netprotect", setOf(ORIGIN)) { _, message, _, isMainFrame, reply ->
                            if (!isMainFrame) return@addWebMessageListener
                            when (val request = pageMessage(message.data, householdId)) {
                                PageMessage.Ready -> scope.launch {
                                    try {
                                        val saved = plans.load()
                                        val answer = JSONObject().put("type", "load").put("householdId", householdId)
                                            .put("plan", saved?.plan ?: JSONObject.NULL)
                                            .put("placements", saved?.placements ?: JSONObject.NULL)
                                            .put("cameras", cameraList(account))
                                            .put("sensors", sensorList(account))
                                            .put("fog", HouseStore(context.applicationContext).readFog(householdId) ?: JSONObject.NULL)
                                            .put("weakest", plans.loadWeakest() ?: JSONObject.NULL)
                                        reply.postMessage(answer.toString())
                                    } catch (e: IOException) {
                                        Log.w(TAG, "No plan to show", e)
                                        failed = "Connect to the internet to load your house."
                                    }
                                }
                                is PageMessage.Save -> plans.save(request.plan, request.ready, request.placements)
                                is PageMessage.Export -> {
                                    exporting = request.plan
                                    create.launch("house.json")
                                }
                                is PageMessage.Fog -> HouseStore(context.applicationContext).writeFog(householdId, request.memory)
                                is PageMessage.Weakest -> plans.saveWeakest(request.result)
                                is PageMessage.Positions -> {
                                    page = reply::postMessage
                                    positions = request.on
                                }
                                is PageMessage.Still -> {
                                    page = reply::postMessage
                                    takeStill(request.deviceId)
                                }
                                is PageMessage.Open -> onOpenCamera(request.deviceId)
                                PageMessage.Watch -> {
                                    watching?.cancel()
                                    watching = scope.launch {
                                        launch {
                                            snapshotFlow { healthMessage(account) }.conflate().collect {
                                                reply.postMessage(it)
                                                delay(COMBINE_MS) // Quick changes arrive together.
                                            }
                                        }
                                        if (replay != null) launch {
                                            // Health first: it says which phones have been moved.
                                            reply.postMessage(healthMessage(account))
                                            reply.postMessage(replay.message)
                                            snapshotFlow(replay.atMs).collect {
                                                reply.postMessage(JSONObject().put("type", "clock").put("at", it).toString())
                                            }
                                        }
                                        plans.changes().collect {
                                            val update = JSONObject().put("type", "plan").put("plan", it.plan)
                                                .put("placements", it.placements ?: JSONObject.NULL)
                                            reply.postMessage(update.toString())
                                        }
                                    }
                                }
                                null -> Log.w(TAG, "Ignored a message from the page")
                            }
                        }
                        loadUrl(HOUSE_URL)
                    }
                },
                onRelease = {
                    watching?.cancel()
                    it.destroy()
                },
            )
        }
    }
}
