package dev.pranav.applock.features.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import dev.pranav.applock.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates.
 *
 * Every push to master makes GitHub Actions publish a release (tag "v<versionCode>") with the APK.
 * The app checks the latest release of R.string.update_repo, and if its number is higher than the
 * installed version, offers to download and install it. Only GitHub is contacted; nothing is uploaded.
 */
data class UpdateInfo(
    val versionCode: Long,
    val title: String,
    val notes: String,
    val apkUrl: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data class ReadyToInstall(val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

object UpdateManager {
    private const val TAG = "Updater"

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appContext: Context? = null
    private var autoChecked = false

    /** Checks once per app start, silently (no dialog unless an update exists). */
    fun autoCheck(context: Context) {
        appContext = context.applicationContext
        if (autoChecked) return
        autoChecked = true
        check(manual = false)
    }

    /** "Check for updates" button: also reports "up to date" and errors. */
    fun requestManualCheck() = check(manual = true)

    fun dismiss() {
        state = UpdateState.Idle
    }

    private fun check(manual: Boolean) {
        val ctx = appContext ?: return
        if (state is UpdateState.Checking || state is UpdateState.Downloading) return
        if (manual) state = UpdateState.Checking
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetchLatest(ctx) } }
            result.exceptionOrNull()?.let { Log.w(TAG, "Update check failed", it) }
            val info = result.getOrNull()
            state = when {
                info != null -> UpdateState.Available(info)
                !manual -> UpdateState.Idle
                result.isFailure -> UpdateState.Error("Couldn't check for updates. Check your internet and try again.")
                else -> UpdateState.UpToDate
            }
        }
    }

    fun download(info: UpdateInfo) {
        val ctx = appContext ?: return
        state = UpdateState.Downloading(0f)
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    downloadApk(ctx, info.apkUrl) { p -> state = UpdateState.Downloading(p) }
                }
                state = UpdateState.ReadyToInstall(file)
                install(file)
            } catch (e: Exception) {
                Log.w(TAG, "Download failed", e)
                state = UpdateState.Error("Download failed. Please try again.")
            }
        }
    }

    fun install(file: File) {
        val ctx = appContext ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            // One-time: allow "Install unknown apps" for this app, then come back and tap Install.
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${ctx.packageName}".toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun installedVersionCode(ctx: Context): Long =
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))

    /** Returns the latest release if it's newer than what's installed, else null. */
    private fun fetchLatest(ctx: Context): UpdateInfo? {
        val repo = ctx.getString(R.string.update_repo).trim()
        if (repo.isEmpty()) return null
        val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "AppLock-updater")
        }
        try {
            if (conn.responseCode == 404) return null // no releases yet
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val code = json.optString("tag_name").filter { it.isDigit() }.toLongOrNull() ?: return null
            if (code <= installedVersionCode(ctx)) return null

            val assets = json.optJSONArray("assets") ?: return null
            val apkUrl = (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") }
                ?.optString("browser_download_url")
                ?: return null

            return UpdateInfo(
                versionCode = code,
                title = json.optString("name").ifBlank { "New version" },
                notes = json.optString("body"),
                apkUrl = apkUrl,
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadApk(ctx: Context, url: String, onProgress: (Float) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "update.apk")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AppLock-updater")
        }
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var done = 0L
            var lastReported = -1
            conn.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct / 100f)
                            }
                        }
                    }
                }
            }
            return file
        } finally {
            conn.disconnect()
        }
    }
}

/** Put this on a screen: checks for updates on start and shows the update dialogs. */
@Composable
fun UpdateChecker() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { UpdateManager.autoCheck(context) }

    when (val s = UpdateManager.state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { UpdateManager.dismiss() },
            title = { Text("Update available 🎉") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(s.info.title, style = MaterialTheme.typography.titleMedium)
                    if (s.info.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(s.info.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { UpdateManager.download(s.info) }) { Text("Update") } },
            dismissButton = { TextButton(onClick = { UpdateManager.dismiss() }) { Text("Later") } },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading update…") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("${(s.progress * 100).toInt()}%")
                }
            },
            confirmButton = {},
        )

        is UpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = { UpdateManager.dismiss() },
            title = { Text("Ready to install") },
            text = {
                Text(
                    "Tap Install. If Android asks, allow \"Install unknown apps\" for App Lock, " +
                        "then come back and tap Install again. Your PIN and settings are kept."
                )
            },
            confirmButton = { TextButton(onClick = { UpdateManager.install(s.file) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = { UpdateManager.dismiss() }) { Text("Later") } },
        )

        is UpdateState.UpToDate -> AlertDialog(
            onDismissRequest = { UpdateManager.dismiss() },
            title = { Text("You're up to date ❤️") },
            text = { Text("This is the latest version.") },
            confirmButton = { TextButton(onClick = { UpdateManager.dismiss() }) { Text("OK") } },
        )

        is UpdateState.Error -> AlertDialog(
            onDismissRequest = { UpdateManager.dismiss() },
            title = { Text("Update") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { UpdateManager.dismiss() }) { Text("OK") } },
        )

        UpdateState.Idle, UpdateState.Checking -> Unit
    }
}
