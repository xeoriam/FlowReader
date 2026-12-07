package com.flowreader.app.data.import

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.flowreader.app.CrashContext
import com.flowreader.app.data.local.BookRepository
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Import flow (ARCHITECTURE.md §8.1): file-picker entry point + dispatch +
 * persist + set active book.
 *
 * Entry points (UI layer): Home card 导入文档, bottom-tab 导入. The picker is
 * the standard SAF `ActivityResultContracts.OpenDocument()` with
 * [IMPORT_MIME_TYPES] (`.txt` / `.md` / `.docx`) — the system picker, so the
 * user can browse and pick a file from anywhere (Downloads, Documents, cloud
 * drives, …). There is no allow-list and no "trusted files" restriction:
 * any file the picker shows can be picked, and this class validates it by
 * extension (falling back to the provider-reported MIME type) and reports a
 * clear reason when it cannot be imported.
 *
 * Supported types: `.txt`, `.md`, `.docx`. A `.doc` (OLE2, not ZIP) is
 * rejected as unsupported; a password-protected or damaged `.docx` fails
 * with [ImportFailure.DOCX_UNPARSEABLE]. Importing clears history +
 * bookmarks and replaces the active book (spec §3.4, A15); previous books'
 * Room rows are kept.
 *
 * Parsing runs on [Dispatchers.IO] and streams (the preview blocked the UI
 * thread; native must not — spec §8.2).
 */
class BookImporter(
    private val context: Context,
    private val repository: BookRepository,
) {
    enum class ImportFailure(val messageZh: String, val messageEn: String) {
        EMPTY("该文件里没有文本", "The file contains no text"),
        UNSUPPORTED_TYPE("只支持 TXT / MD / DOCX 文件", "Only TXT / MD / DOCX files are supported"),
        /** Old OLE2 `.doc` (Word 97–2003) — not a ZIP, so the DOCX parser cannot read it. */
        DOC_LEGACY(
            "不支持旧版 .doc 文件 · 请在 Word / WPS 中另存为 .docx 后再导入",
            "Legacy .doc files are not supported — re-save as .docx in Word / WPS and try again",
        ),
        DOCX_UNPARSEABLE(
            "导入失败：DOCX 文件无法解析（可能已损坏）",
            "Import failed: the DOCX file could not be parsed (it may be damaged)",
        ),
        IO_ERROR("导入失败：无法读取文件", "Import failed: the file could not be read"),
    }

    class ImportException(val failure: ImportFailure, cause: Throwable? = null) :
        Exception(failure.messageZh, cause)

    data class ImportResult(
        val bookId: String,
        val title: String,
        val chapterCount: Int,
        val paragraphCount: Int,
        val nodeCount: Int,
    )

    companion object {
        const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val MIME_TXT = "text/plain"
        const val MIME_MD = "text/markdown"

        /** MIME types for `ActivityResultContracts.GetContent()`. */
        val IMPORT_MIME_TYPES = arrayOf(MIME_TXT, MIME_MD, MIME_DOCX)

        /** MIME type for the node-JSON export/import pickers (spec §8.3). */
        const val MIME_JSON = "application/json"
    }

    /**
     * Import the document at [uri]. Resolves the display name for the book
     * title (base name, extension stripped); falls back to the MIME type
     * when the name is unavailable.
     *
     * @throws ImportException with the exact user-facing failure.
     */
    suspend fun importDocument(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri)
        CrashContext.note("import: start ${displayName ?: "?"}")
        val extension = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        // getType() can throw (e.g. SecurityException when the SAF grant
        // was revoked); a missing MIME type just falls back to the extension.
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val title = displayName?.substringBeforeLast('.')?.ifEmpty { null }
            ?: "Imported book"

        val parsed: ParsedBook = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when {
                    extension == "docx" || mimeType == MIME_DOCX -> {
                        DocxParser.parse(stream).let { elements ->
                            ChapterSplitter.split(title, elements)
                        }
                    }
                    extension == "txt" || extension == "md" ||
                        mimeType == MIME_TXT || mimeType == MIME_MD -> {
                        val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                        PlainTextParser.parseReader(title, reader)
                    }
                    extension == "doc" -> throw ImportException(ImportFailure.DOC_LEGACY)
                    else -> throw ImportException(ImportFailure.UNSUPPORTED_TYPE)
                }
            } ?: throw ImportException(ImportFailure.IO_ERROR)
        } catch (e: ImportException) {
            throw e
        } catch (e: DocxParseException) {
            throw ImportException(ImportFailure.DOCX_UNPARSEABLE, e)
        } catch (e: Exception) {
            throw ImportException(ImportFailure.IO_ERROR, e)
        }

        if (parsed.totalParagraphs == 0 && parsed.chapters.all { it.blocks.isEmpty() }) {
            throw ImportException(ImportFailure.EMPTY)
        }
        // The persist step used to throw raw (a Room failure mid-import) —
        // HomeScreen catches only ImportException, so the raw throw escaped
        // its coroutine and killed the app with no message. Map it to
        // IO_ERROR so the user gets "导入失败：无法读取文件" instead.
        val bookId = try {
            repository.saveImportedBook(parsed)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashContext.note("import: save failed ${e.javaClass.simpleName}")
            throw ImportException(ImportFailure.IO_ERROR, e)
        }
        CrashContext.note("import: saved $bookId (${parsed.chapters.size} ch)")
        ImportResult(
            bookId = bookId,
            title = parsed.title,
            chapterCount = parsed.chapters.size,
            paragraphCount = parsed.totalParagraphs,
            nodeCount = parsed.totalNodes,
        )
    }

    /** Display name via [OpenableColumns.DISPLAY_NAME]; null when unavailable. */
    fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else {
                        null
                    }
                }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * WIRING (for the Home screen's 导入文档 action — already live in
 * HomeScreen.kt; this class intentionally does NOT touch any ui/ file):
 *
 * ```kotlin
 * // In HomeScreen (or HomeViewModel's host composable):
 * val context = LocalContext.current
 * val importer = (context.applicationContext as FlowReaderApp).container.bookImporter
 * val scope = rememberCoroutineScope()
 * // Standard SAF picker — the system file browser (Downloads, Documents,
 * // cloud drives, …). No allow-list, no "trusted files" restriction: the
 * // MIME filter only decides which files the picker *shows*; anything
 * // picked is validated by [BookImporter.importDocument] (extension first,
 * // provider MIME type as fallback) with a clear failure reason.
 * val importLauncher = rememberLauncherForActivityResult(
 *     ActivityResultContracts.OpenDocument(),
 * ) { uri ->
 *     if (uri == null) return@rememberLauncherForActivityResult
 *     scope.launch {
 *         try {
 *             val result = importer.importDocument(uri)
 *             // toast: "已导入《${result.title}》· 共 ${result.chapterCount} 章
 *             //   ${result.paragraphCount} 段 · 生成 ${result.nodeCount} 个图表复习节点"
 *             // then open the Reader at chapter 0.
 *         } catch (e: BookImporter.ImportException) {
 *             // toast e.failure.messageZh (or messageEn per language setting)
 *         }
 *     }
 * }
 * // Home card + bottom-tab 导入 both call:
 * importLauncher.launch(BookImporter.IMPORT_MIME_TYPES)
 * ```
 *
 * `OpenDocument()` (not `GetContent()`) is what lets the user freely
 * browse every provider: `GetContent()` takes a single MIME type and on
 * some devices opens a narrowed view. Either contract returns a `Uri`
 * this class consumes.
 */
object ImportWiringDoc
