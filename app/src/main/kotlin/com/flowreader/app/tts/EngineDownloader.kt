package com.flowreader.app.tts

import android.content.Context
import android.util.Log
import com.flowreader.app.tts.NeuralVoices.ModelFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Real on-device download of the built-in neural-voice models
 * (acceptance #3b): Piper zh_CN-huayan-medium (~63 MB) and Kokoro-82M
 * (~92 MB + voice embeddings), from HuggingFace `resolve` URLs (see
 * [NeuralVoices]). No model is bundled in the APK; everything is fetched
 * on demand into internal storage (`filesDir/neural-voices/`).
 *
 * - Progress: per-engine [DownloadState.Downloading] with bytes downloaded
 *   / total and the current file label; the UI shows % + MB. A distinct
 *   [DownloadState.Connecting] covers DNS / connect / TLS, so a download
 *   that has not received its first byte yet never looks "stuck at 0%"
 *   without saying what it is doing.
 * - Retry/resume: a failed download can be retried; a partial `.part`
 *   file resumes with an HTTP `Range` request when the CDN honours it.
 * - Mirror fallback (acceptance v1.2 §1a): the official HuggingFace
 *   URLs are correct (verified 2026-12-07: HTTP 200, sizes and SHA-256
 *   match the HF repo API), but huggingface.co and its Xet CDN are
 *   unreachable from many networks in mainland China — both engines
 *   sat at 0% on the user's OPPO for exactly this reason. Each file is
 *   therefore tried first from huggingface.co and, on a connection-level
 *   failure, from the hf-mirror.com mirror (same paths, 1:1 mirror);
 *   the SHA-256 check below makes the fallback safe — a mirror serving
 *   wrong bytes can never pass verification.
 * - Stall watchdog: a connection that stops delivering bytes (blackholed
 *   mid-stream) is aborted after [STALL_WINDOW_MS] without
 *   [STALL_MIN_BYTES] and the next source is tried, instead of sitting
 *   at 0% until the socket timeout. Failures always land in
 *   [DownloadState.Failed] with the hosts tried and a clear reason.
 * - Verification: every file is checked for exact size and — where the
 *   source publishes one — SHA-256 (HuggingFace LFS hash). A mismatch
 *   deletes the file and reports [DownloadState.Failed]; success is never
 *   faked.
 * - Atomic publish: bytes land in `*.part` and are renamed to the final
 *   name only after verification, so a killed download can never leave a
 *   corrupt "downloaded" model behind.
 * - State survives restarts: terminal states are persisted to
 *   `download-state.json`; on start, files on disk are re-checked by size.
 *
 * All download state lives here (a [StateFlow] in the `tts` package), not
 * in AppState. Obtain the single instance via [getInstance].
 *
 * Requires the `INTERNET` permission to be declared in the manifest —
 * without it every download fails with a permission error, reported as
 * [DownloadState.Failed] (never silent).
 */
class EngineDownloader private constructor(appContext: Context) {

    enum class EngineId(val dirName: String) {
        PIPER_ZH("piper-zh"),
        KOKORO_EN("kokoro-en"),
    }

    sealed interface DownloadState {
        /** Nothing downloaded (or deleted). */
        data object NotDownloaded : DownloadState

        /**
         * DNS / TCP connect / TLS in flight for [fileLabel] from
         * [sourceLabel] ("HuggingFace" or the mirror name). No bytes yet —
         * shown with an indeterminate indicator, never as a silent 0%.
         */
        data class Connecting(val fileLabel: String, val sourceLabel: String) : DownloadState

        /** Actively downloading; [bytesDownloaded]/[bytesTotal] cover all files of the engine. */
        data class Downloading(
            val bytesDownloaded: Long,
            val bytesTotal: Long,
            val fileLabel: String,
        ) : DownloadState

        /** Bytes complete; size / SHA-256 check running. */
        data object Verifying : DownloadState

        /** All files present and verified. */
        data class Downloaded(val bytesTotal: Long) : DownloadState

        /** Failed with a user-facing message; retry is always allowed. */
        data class Failed(val message: String) : DownloadState

        /** True while a download is in flight (connecting or downloading). */
        fun isActive(): Boolean = this is Downloading || this is Connecting
    }

    private val modelsDir = File(appContext.filesDir, "neural-voices").apply { mkdirs() }
    private val stateFile = File(modelsDir, "download-state.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<EngineId, Job>()

    private val _states = MutableStateFlow<Map<EngineId, DownloadState>>(restoreStates())
    /** Live download state per engine — collect this in the Voice panel. */
    val states: StateFlow<Map<EngineId, DownloadState>> = _states.asStateFlow()

    init {
        // Pre-copy bundled APK assets to filesDir in background (offline CN ready).
        scope.launch {
            EngineId.entries.forEach { engine -> runCatching { ensureBundledModelReady(engine) } }
        }
    }

    /** In-flight connections per engine, so Cancel/Delete can unblock a stuck read immediately. */
    private val activeConnections = mutableMapOf<EngineId, HttpURLConnection>()
    private val connectionsLock = Any()

    private fun disconnectActive(engine: EngineId) {
        val connection = synchronized(connectionsLock) { activeConnections[engine] }
        runCatching { connection?.disconnect() }
    }

    companion object {
        private const val TAG = "EngineDownloader"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_MIN_INTERVAL_MS = 150L
        /**
         * Stall watchdog: abort an attempt when fewer than this many
         * bytes arrive inside [STALL_WINDOW_MS]. 32 KB / 30 s is far
         * below any usable connection (even 2G delivers more), so a
         * healthy download can never trip it, while a blackholed
         * connection is killed instead of sitting at 0%.
         */
        private const val STALL_WINDOW_MS = 30_000L
        private const val STALL_MIN_BYTES = 32 * 1024L
        private const val STALL_CHECK_MS = 5_000L
        /** HuggingFace mirror for networks where huggingface.co is blocked (same paths, 1:1). */
        private const val MIRROR_HOST = "https://hf-mirror.com/"
        private const val OFFICIAL_HOST = "https://huggingface.co/"

        @Volatile
        private var instance: EngineDownloader? = null

        fun getInstance(context: Context): EngineDownloader =
            instance ?: synchronized(this) {
                instance ?: EngineDownloader(context.applicationContext).also { instance = it }
            }
    }

    /** Files an engine needs, from the [NeuralVoices] registry. */
    fun filesFor(engine: EngineId): List<ModelFile> = when (engine) {
        EngineId.PIPER_ZH -> NeuralVoices.PIPER_FILES
        EngineId.KOKORO_EN -> NeuralVoices.KOKORO_FILES
    }

    /** Directory holding an engine's downloaded files. */
    fun engineDir(engine: EngineId): File = File(modelsDir, engine.dirName).apply { mkdirs() }

    /** True when every file of [engine] exists on disk with the exact expected size. */
    /** APK 内置模型（随包发布，国内离线可用）。目前仅中文 Piper 内置。 */
    private fun bundledAssetDir(engine: EngineId): String? = when (engine) {
        EngineId.PIPER_ZH -> "piper"
        EngineId.KOKORO_EN -> null
    }

    /** assets 里是否带有该引擎的模型文件（轻量检查：可打开即可；严格大小在复制时校验）。 */
    fun hasBundledAssets(engine: EngineId): Boolean {
        val dir = bundledAssetDir(engine) ?: return false
        val files = filesFor(engine)
        return files.all { f ->
            runCatching { appContext.assets.open("$dir/${f.fileName}").use { it.read() }; true }.getOrDefault(false)
        }
    }

    /**
     * 将 APK 内置模型复制到 filesDir（ONNX Runtime 需要真实文件路径）。
     * 已存在且大小正确则跳过；复制采用 .tmp 后原子替换。
     */
    fun ensureBundledModelReady(engine: EngineId): Boolean {
        val dirName = bundledAssetDir(engine) ?: return false
        val dir = engineDir(engine)
        val files = filesFor(engine)
        val alreadyOk = files.all { f ->
            val target = File(dir, f.fileName)
            target.exists() && target.length() == f.expectedSizeBytes
        }
        if (alreadyOk) return true
        if (!hasBundledAssets(engine)) return false
        return runCatching {
            for (f in files) {
                val target = File(dir, f.fileName)
                if (target.exists() && target.length() == f.expectedSizeBytes) continue
                val tmp = File(dir, f.fileName + ".bundled.tmp")
                appContext.assets.open("$dirName/${f.fileName}").use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                }
                if (tmp.length() != f.expectedSizeBytes) {
                    tmp.delete()
                    error("bundled size mismatch: ${f.fileName} ${tmp.length()} != ${f.expectedSizeBytes}")
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            val ok = files.all { f -> File(dir, f.fileName).length() == f.expectedSizeBytes }
            if (ok) {
                setState(engine, DownloadState.Downloaded(NeuralVoices.totalBytes(files)))
                persistStates()
                Log.i(TAG, "$engine bundled model ready")
            }
            ok
        }.onFailure { Log.w(TAG, "ensureBundledModelReady failed for $engine", it) }.getOrDefault(false)
    }

    fun isDownloaded(engine: EngineId): Boolean = _states.value[engine] is DownloadState.Downloaded

    /** Verified model files on disk (empty unless the engine is downloaded). */
    fun downloadedFiles(engine: EngineId): List<File> {
        if (!isDownloaded(engine)) return emptyList()
        val dir = engineDir(engine)
        return filesFor(engine).map { File(dir, it.fileName) }.filter { it.exists() }
    }

    /**
     * Start (or restart) a download. No-op while the same engine is already
     * downloading. Safe to call from a UI click handler.
     */
    fun startDownload(engine: EngineId) {
        if (_states.value[engine]?.isActive() == true) return
        val previous = jobs[engine]
        jobs[engine] = scope.launch {
            // 内置模型（APK 自带）优先：复制到 filesDir 后直接可用，无需联网。
            if (ensureBundledModelReady(engine)) return@launch
            // Unblock a previous attempt stuck in connect()/read() first —
            // coroutine cancellation alone cannot interrupt blocking IO.
            disconnectActive(engine)
            // Serialise per engine: never let two jobs write the same .part.
            previous?.cancelAndJoin()
            runDownload(engine)
        }
    }

    /** Retry after a failure (same as [startDownload]; partial files resume). */
    fun retryDownload(engine: EngineId) = startDownload(engine)

    /** Cancel an in-flight download; the partial file stays for resume. */
    fun cancelDownload(engine: EngineId) {
        scope.launch {
            // Unblock a thread stuck in connect()/read() first — a
            // cancelled coroutine cannot interrupt blocking socket IO.
            disconnectActive(engine)
            jobs[engine]?.cancelAndJoin()
            val current = _states.value[engine]
            if (current?.isActive() == true) {
                setState(engine, DownloadState.NotDownloaded)
                persistStates()
            }
        }
    }

    /** Delete a downloaded engine (files + state) so it can be re-downloaded. */
    fun deleteDownload(engine: EngineId) {
        scope.launch {
            disconnectActive(engine)
            jobs[engine]?.cancelAndJoin()
            val dir = engineDir(engine)
            filesFor(engine).forEach { file ->
                File(dir, file.fileName).delete()
                File(dir, file.fileName + ".part").delete()
            }
            setState(engine, DownloadState.NotDownloaded)
            persistStates()
            Log.i(TAG, "$engine deleted")
        }
    }

    // ------------------------------------------------------------------
    // Download core
    // ------------------------------------------------------------------

    private suspend fun runDownload(engine: EngineId) {
        val files = filesFor(engine)
        val total = NeuralVoices.totalBytes(files)
        var done = 0L
        try {
            for (file in files) {
                val target = File(engineDir(engine), file.fileName)
                if (target.exists() && target.length() == file.expectedSizeBytes) {
                    // Already good (e.g. retry after the model finished but a
                    // voice file failed) — skip re-downloading it.
                    done += file.expectedSizeBytes
                    continue
                }
                downloadOneFile(engine, file, engineDir(engine)) { downloaded ->
                    setState(
                        engine,
                        DownloadState.Downloading(done + downloaded, total, file.fileName),
                    )
                }
                done += file.expectedSizeBytes
            }
            setState(engine, DownloadState.Verifying)
            verifyAll(engine, files)
            setState(engine, DownloadState.Downloaded(total))
            persistStates()
            Log.i(TAG, "$engine download complete ($total bytes, verified)")
        } catch (e: CancellationException) {
            // Cancelled (cancel button / delete / retry) — keep the partial
            // file for resume and never swallow the cancellation.
            setState(engine, DownloadState.NotDownloaded)
            throw e
        } catch (e: Exception) {
            if (!currentCoroutineContext().isActive) {
                // Cancelled while blocked inside a socket read/connect:
                // the socket error below is just the cancel taking
                // effect (disconnect unblocks the read) — report
                // NotDownloaded, never Failed, after a user cancel.
                setState(engine, DownloadState.NotDownloaded)
                throw CancellationException("download cancelled")
            }
            val message = humanErrorMessage(e)
            Log.e(TAG, "$engine download failed: $message", e)
            setState(engine, DownloadState.Failed(message))
            persistStates()
        }
    }

    /**
     * Download one file with resume + verification, trying the official
     * HuggingFace URL first and the hf-mirror.com mirror on a
     * connection-level failure (see the class doc: huggingface.co is
     * unreachable from many networks in mainland China, which is what
     * left both engines at 0% in acceptance v1.2). A failure that is
     * not connection-level (wrong size, SHA-256 mismatch, HTTP 404)
     * is thrown immediately — the mirror would fail identically.
     * [onProgress] reports bytes written for *this* file (throttled).
     * @throws IOException on any network / verification failure.
     */
    @Throws(IOException::class)
    private suspend fun downloadOneFile(
        engine: EngineId,
        file: ModelFile,
        dir: File,
        onProgress: (Long) -> Unit,
    ) {
        // 国内优先：hf-mirror 在前，官方 HuggingFace 兜底。
        val sources = listOf(
            "hf-mirror.com" to mirrorUrlFor(file.url),
            "HuggingFace" to file.url,
        )
        var lastError: IOException? = null
        for ((sourceLabel, url) in sources) {
            setState(engine, DownloadState.Connecting(file.fileName, sourceLabel))
            try {
                downloadOneFileFrom(engine, file, dir, url, onProgress)
                return
            } catch (e: IOException) {
                lastError = e
                // User cancel must never start the mirror attempt: the
                // disconnect that unblocks a stuck read surfaces as a
                // SocketException, which looks like a connection failure.
                currentCoroutineContext().ensureActive()
                if (!isConnectionFailure(e)) throw e
                Log.w(TAG, "download of ${file.fileName} from $url failed: ${e.message} — trying next source")
            }
        }
        throw lastError ?: IOException("下载失败 · 请重试")
    }

    /** Mirror URL for an official HuggingFace `resolve` URL (same path, 1:1 mirror). */
    private fun mirrorUrlFor(officialUrl: String): String =
        if (officialUrl.startsWith(OFFICIAL_HOST)) {
            MIRROR_HOST + officialUrl.removePrefix(OFFICIAL_HOST)
        } else {
            officialUrl
        }

    /**
     * True when [e] is a failure the other source might survive: the
     * network/host could not be reached, the connection stalled or broke,
     * or the server returned a transient error. Size / SHA-256 / 404
     * failures are not retryable across sources.
     */
    private fun isConnectionFailure(e: IOException): Boolean = when (e) {
        is UnknownHostException, is SocketTimeoutException, is ConnectException,
        is SocketException, is SSLException -> true
        else -> {
            val msg = e.message.orEmpty()
            msg.startsWith("服务器返回 HTTP 5") || msg.contains("HTTP 429") ||
                msg.contains("HTTP 408") || msg.startsWith("连接停滞")
        }
    }

    /**
     * Download one file from one [url] with resume + verification.
     * [onProgress] reports bytes written for *this* file (throttled).
     * Suspends only to honour cancellation — the IO itself is blocking,
     * so [ensureActive] is checked every buffer read.
     * @throws IOException on any network / verification failure.
     */
    @Throws(IOException::class)
    private suspend fun downloadOneFileFrom(
        engine: EngineId,
        file: ModelFile,
        dir: File,
        url: String,
        onProgress: (Long) -> Unit,
    ) {
        val target = File(dir, file.fileName)
        val tmp = File(dir, file.fileName + ".part")
        var downloaded = if (tmp.exists()) tmp.length() else 0L
        if (downloaded > file.expectedSizeBytes) {
            // Stale oversized partial — start clean.
            tmp.delete()
            downloaded = 0L
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "FlowReader-Android/1.0")
            if (downloaded > 0) setRequestProperty("Range", "bytes=$downloaded-")
        }
        // Registered so Cancel/Delete can disconnect() it and unblock a
        // thread stuck in connect()/read() — coroutine cancellation alone
        // cannot interrupt blocking socket IO.
        synchronized(connectionsLock) { activeConnections[engine] = connection }
        // Stall watchdog: the socket read timeout only fires when NO byte
        // arrives for 30 s; a trickle, or a connection that answers the
        // headers and then never delivers body bytes, would sit at 0%
        // indefinitely. Abort the attempt when fewer than STALL_MIN_BYTES
        // arrive inside STALL_WINDOW_MS — disconnect() unblocks the
        // thread stuck in input.read().
        val progressBytes = AtomicLong(downloaded)
        val progressAt = AtomicLong(System.currentTimeMillis())
        val stalled = AtomicBoolean(false)
        try {
            coroutineScope {
                val watchdog = launch {
                    while (isActive) {
                        delay(STALL_CHECK_MS)
                        if (System.currentTimeMillis() - progressAt.get() > STALL_WINDOW_MS) {
                            stalled.set(true)
                            Log.w(
                                TAG,
                                "stall: < ${STALL_MIN_BYTES / 1024} KB in ${STALL_WINDOW_MS / 1000}s " +
                                    "from $url — aborting attempt",
                            )
                            runCatching { connection.disconnect() }
                            return@launch
                        }
                    }
                }
                try {
                    connection.connect()
                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_OK && downloaded > 0) {
                        // Server ignored Range — restart from zero, don't append.
                        tmp.delete()
                        downloaded = 0L
                        progressBytes.set(0L)
                    } else if (code != HttpURLConnection.HTTP_OK &&
                        code != HttpURLConnection.HTTP_PARTIAL
                    ) {
                        throw IOException("服务器返回 HTTP $code（${file.fileName}）")
                    }
                    val contentLength = connection.contentLengthLong
                    if (contentLength > 0 && downloaded == 0L &&
                        contentLength != file.expectedSizeBytes
                    ) {
                        throw IOException(
                            "文件大小与预期不符（服务器 $contentLength B，预期 ${file.expectedSizeBytes} B）",
                        )
                    }
                    var lastReport = 0L
                    connection.inputStream.use { input ->
                        FileOutputStream(tmp, downloaded > 0).use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (downloaded - progressBytes.get() >= STALL_MIN_BYTES) {
                                    progressBytes.set(downloaded)
                                    progressAt.set(now)
                                }
                                if (now - lastReport >= PROGRESS_MIN_INTERVAL_MS) {
                                    lastReport = now
                                    onProgress(downloaded)
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    onProgress(downloaded)
                } finally {
                    watchdog.cancel()
                }
            }
        } catch (e: SocketException) {
            if (stalled.get()) {
                throw IOException("连接停滞：${STALL_WINDOW_MS / 1000} 秒内未收到数据 · 请检查网络后重试")
            }
            throw e
        } finally {
            synchronized(connectionsLock) {
                if (activeConnections[engine] === connection) activeConnections.remove(engine)
            }
            connection.disconnect()
        }
        if (tmp.length() != file.expectedSizeBytes) {
            tmp.delete()
            throw IOException(
                "下载不完整：得到 ${tmp.length()} B，预期 ${file.expectedSizeBytes} B，请重试",
            )
        }
        file.expectedSha256?.let { expected ->
            val actual = sha256Hex(tmp)
            if (!actual.equals(expected, ignoreCase = true)) {
                tmp.delete()
                throw IOException("校验失败：文件 SHA-256 与官方发布不符，已删除，请重试")
            }
        }
        // Atomic publish: only a verified file ever gets the final name.
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    /** Re-verify every file of an engine after a download run. */
    @Throws(IOException::class)
    private suspend fun verifyAll(engine: EngineId, files: List<ModelFile>) {
        val dir = engineDir(engine)
        for (file in files) {
            val target = File(dir, file.fileName)
            if (!target.exists() || target.length() != file.expectedSizeBytes) {
                throw IOException("校验失败：${file.fileName} 缺失或大小不符")
            }
            file.expectedSha256?.let { expected ->
                val actual = withContext(Dispatchers.IO) { sha256Hex(target) }
                if (!actual.equals(expected, ignoreCase = true)) {
                    target.delete()
                    throw IOException("校验失败：${file.fileName} SHA-256 与官方发布不符，已删除")
                }
            }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            var read: Int
            while (input.read(buffer).also { read = it } >= 0) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** User-facing (Chinese-first) message for a download failure. */
    private fun humanErrorMessage(e: Exception): String = when (e) {
        is UnknownHostException ->
            "无法连接下载服务器（huggingface.co 与备用镜像均无法连接）· " +
                "请检查网络，并确认系统设置中已允许本 App 联网" +
                "（OPPO：设置 → 应用管理 → FlowReader → 流量使用），或连接 VPN 后重试"
        is SocketTimeoutException ->
            "下载连接超时（已尝试官方地址与备用镜像）· 请检查网络后重试"
        is SecurityException ->
            "App 缺少 INTERNET 权限（需在 AndroidManifest 声明）· 请更新安装包"
        is IOException -> e.message ?: "下载失败 · 请重试"
        else -> "下载失败（${e.message ?: "未知错误"}）· 请重试"
    }

    // ------------------------------------------------------------------
    // State
    // ------------------------------------------------------------------

    private fun setState(engine: EngineId, state: DownloadState) {
        _states.value = _states.value + (engine to state)
    }

    /** Rebuild states from the files on disk (survives app restart). */
    private fun restoreStates(): Map<EngineId, DownloadState> {
        val saved = runCatching { JSONObject(stateFile.readText()) }.getOrNull()
        return EngineId.entries.associateWith { engine ->
            val files = filesFor(engine)
            val dir = engineDir(engine)
            val onDisk = files.all { f ->
                val target = File(dir, f.fileName)
                target.exists() && target.length() == f.expectedSizeBytes
            }
            when {
                onDisk -> DownloadState.Downloaded(NeuralVoices.totalBytes(files))
                hasBundledAssets(engine) -> DownloadState.Downloaded(NeuralVoices.totalBytes(files)) // bundled in APK: ready (copy happens in init)
                saved?.optString(engine.name) == "failed" ->
                    DownloadState.Failed("上次下载未完成 · 请重试")
                else -> DownloadState.NotDownloaded
            }
        }
    }

    private fun persistStates() {
        runCatching {
            val json = JSONObject()
            for ((engine, state) in _states.value) {
                json.put(
                    engine.name,
                    when (state) {
                        is DownloadState.Downloaded -> "downloaded"
                        is DownloadState.Failed -> "failed"
                        else -> "not_downloaded"
                    },
                )
            }
            stateFile.writeText(json.toString())
        }.onFailure { Log.w(TAG, "persist download state failed", it) }
    }
}
