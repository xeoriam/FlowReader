package com.flowreader.app.tts

import android.content.Context
import android.util.Log
import com.flowreader.app.tts.NeuralVoices.ModelFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 *   / total and the current file label; the UI shows % + MB.
 * - Retry/resume: a failed download can be retried; a partial `.part`
 *   file resumes with an HTTP `Range` request when the CDN honours it.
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
    }

    private val modelsDir = File(appContext.filesDir, "neural-voices").apply { mkdirs() }
    private val stateFile = File(modelsDir, "download-state.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<EngineId, Job>()

    private val _states = MutableStateFlow<Map<EngineId, DownloadState>>(restoreStates())
    /** Live download state per engine — collect this in the Voice panel. */
    val states: StateFlow<Map<EngineId, DownloadState>> = _states.asStateFlow()

    companion object {
        private const val TAG = "EngineDownloader"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_MIN_INTERVAL_MS = 150L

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
        if (_states.value[engine] is DownloadState.Downloading) return
        val previous = jobs[engine]
        jobs[engine] = scope.launch {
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
            jobs[engine]?.cancelAndJoin()
            val current = _states.value[engine]
            if (current is DownloadState.Downloading) {
                setState(engine, DownloadState.NotDownloaded)
                persistStates()
            }
        }
    }

    /** Delete a downloaded engine (files + state) so it can be re-downloaded. */
    fun deleteDownload(engine: EngineId) {
        scope.launch {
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
                setState(
                    engine,
                    DownloadState.Downloading(done, total, file.fileName),
                )
                downloadOneFile(file, engineDir(engine)) { downloaded ->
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
            val message = humanErrorMessage(e)
            Log.e(TAG, "$engine download failed: $message", e)
            setState(engine, DownloadState.Failed(message))
            persistStates()
        }
    }

    /**
     * Download one file with resume + verification.
     * [onProgress] reports bytes written for *this* file (throttled).
     * Suspends only to honour cancellation — the IO itself is blocking,
     * so [ensureActive] is checked every buffer read.
     * @throws IOException on any network / verification failure.
     */
    @Throws(IOException::class)
    private suspend fun downloadOneFile(file: ModelFile, dir: File, onProgress: (Long) -> Unit) {
        val target = File(dir, file.fileName)
        val tmp = File(dir, file.fileName + ".part")
        var downloaded = if (tmp.exists()) tmp.length() else 0L
        if (downloaded > file.expectedSizeBytes) {
            // Stale oversized partial — start clean.
            tmp.delete()
            downloaded = 0L
        }
        val connection = (URL(file.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "FlowReader-Android/1.0")
            if (downloaded > 0) setRequestProperty("Range", "bytes=$downloaded-")
        }
        try {
            connection.connect()
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK && downloaded > 0) {
                // Server ignored Range — restart from zero, don't append.
                tmp.delete()
                downloaded = 0L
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
            "无法连接下载服务器（无网络或 DNS 失败）· 请检查网络后重试"
        is SocketTimeoutException ->
            "下载连接超时 · 请检查网络后重试"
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
