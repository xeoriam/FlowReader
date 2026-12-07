package com.flowreader.app.data.import

import java.io.InputStream
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * In-house .docx parser (ARCHITECTURE.md §8.2, CHOSEN option A).
 *
 * A .docx is a ZIP; `word/document.xml` is flat XML. This parser streams it
 * with [XmlPullParser] (`java.util.zip` + XmlPullParser, zero extra
 * dependency — no Apache POI, no docx4j, no WebView + mammoth.js):
 * - `w:p` → paragraph (concatenate `w:t` runs; `w:tab`/`w:br` become spaces)
 * - `w:tbl` → table (`w:tr`/`w:tc` → rows/cells; first row = header)
 * - heading detection via `w:pStyle` (`Heading1/2/3`) OR the preview's text
 *   regex (applied later by [ChapterSplitter])
 * - bold runs (`w:r` with `w:rPr`/`w:b`) → [DocElement.Paragraph.keyPhrases]
 * - skipped: `w:instrText` (fields), `w:footnoteReference`
 * - included: `w:hyperlink` run text
 * - nested tables: inner-table text is flattened into the enclosing cell
 *   (no nested review nodes)
 * - lines containing "书页" (page-footer noise) are dropped, as in §8.1
 *
 * The parser never loads the whole file into memory: the ZIP entry is read
 * through [ZipInputStream] and the XML is pull-parsed event by event.
 *
 * Throws [DocxParseException] when the file is not a readable .docx
 * (not a ZIP, no `word/document.xml`, malformed XML, password-protected).
 */
class DocxParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

object DocxParser {
    private const val DOCUMENT_ENTRY = "word/document.xml"

    /**
     * Sanity cap on parsed elements: a .docx with more than this many
     * paragraphs/tables is either corrupt or hostile, and growing the list
     * without bound ends in an OutOfMemoryError mid-import. Real books are
     * far below this (a 300-page book is ~10–20k paragraphs). Hitting the
     * cap fails the import with a clear reason instead of killing the app.
     */
    private const val MAX_ELEMENTS = 200_000

    /** Heading styles (Word `w:pStyle` values) that mark a chapter heading. */
    private val HEADING_STYLES = setOf("Heading1", "Heading2", "Heading3", "heading 1", "heading 2", "heading 3")

    /**
     * Parse a .docx stream into ordered [DocElement]s.
     * The caller owns [input] and must close it.
     */
    fun parse(input: InputStream): List<DocElement> {
        val elements = ArrayList<DocElement>()
        val zip = ZipInputStream(input)
        try {
            var entry = zip.nextEntry
            var found = false
            while (entry != null) {
                if (entry.name == DOCUMENT_ENTRY) {
                    found = true
                    parseDocumentXml(zip, elements)
                    break
                }
                entry = zip.nextEntry
            }
            if (!found) {
                throw DocxParseException(
                    "word/document.xml not found — not a valid .docx (may be password-protected or a .doc file)",
                )
            }
        } catch (e: DocxParseException) {
            throw e
        } catch (e: Exception) {
            throw DocxParseException("DOCX file could not be parsed (it may be damaged)", e)
        } finally {
            runCatching { zip.close() }
        }
        return elements
    }

    private fun parseDocumentXml(stream: InputStream, out: MutableList<DocElement>) {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newPullParser()
        parser.setInput(stream, "UTF-8")

        var tableDepth = 0
        var inCell = false
        var cellText: StringBuilder? = null
        var currentRow: MutableList<String>? = null
        var currentTableRows: MutableList<List<String>>? = null

        var inPara = false
        var paraInCell = false
        val paraText = StringBuilder()
        val paraBold = ArrayList<String>()
        var paraIsHeading = false

        var inRun = false
        var runBold = false
        var inRPr = false
        val boldRunText = StringBuilder()
        var inInstr = false

        fun localName(raw: String): String {
            val colon = raw.indexOf(':')
            return if (colon >= 0) raw.substring(colon + 1) else raw
        }

        fun flushParagraph() {
            if (!inPara) return
            val text = paraText.toString().replace(Regex("\\s+"), " ").trim()
            if (paraInCell) {
                val cell = cellText
                if (cell != null && text.isNotEmpty()) {
                    if (cell.isNotEmpty()) cell.append(' ')
                    cell.append(text)
                }
            } else if (text.isNotEmpty() && "书页" !in text) {
                out += DocElement.Paragraph(
                    text = text,
                    isStyleHeading = paraIsHeading,
                    keyPhrases = paraBold.distinct().filter { it.isNotEmpty() },
                )
            }
            inPara = false
            paraText.setLength(0)
            paraBold.clear()
            paraIsHeading = false
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (out.size > MAX_ELEMENTS) {
                throw DocxParseException("DOCX has too many paragraphs/tables (over $MAX_ELEMENTS) to import safely")
            }
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (localName(parser.name)) {
                        "tbl" -> {
                            tableDepth++
                            if (tableDepth == 1) currentTableRows = ArrayList()
                        }
                        "tr" -> {
                            if (tableDepth == 1) currentRow = ArrayList()
                        }
                        "tc" -> {
                            if (tableDepth == 1) {
                                inCell = true
                                cellText = StringBuilder()
                            }
                        }
                        "p" -> {
                            inPara = true
                            paraInCell = inCell
                            paraText.setLength(0)
                            paraBold.clear()
                            paraIsHeading = false
                        }
                        "pStyle" -> {
                            if (inPara) {
                                val style = parser.getAttributeValue(null, "w:val")
                                    ?: parser.getAttributeValue(null, "val")
                                if (style != null && style in HEADING_STYLES) paraIsHeading = true
                            }
                        }
                        "r" -> {
                            if (inPara) {
                                inRun = true
                                runBold = false
                                boldRunText.setLength(0)
                            }
                        }
                        "rPr" -> {
                            if (inRun) inRPr = true
                        }
                        "b" -> {
                            if (inRPr) runBold = true
                        }
                        "t" -> {
                            if (inPara && !inInstr) {
                                // nextText() consumes through the matching END_TAG.
                                val text = parser.nextText()
                                paraText.append(text)
                                if (runBold) boldRunText.append(text)
                            }
                        }
                        "tab", "br" -> {
                            if (inPara) paraText.append(' ')
                        }
                        "instrText" -> {
                            inInstr = true
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localName(parser.name)) {
                        "instrText" -> inInstr = false
                        "rPr" -> inRPr = false
                        "r" -> {
                            if (inRun) {
                                val bold = boldRunText.toString().trim()
                                if (runBold && bold.isNotEmpty()) paraBold += bold
                                boldRunText.setLength(0)
                                inRun = false
                            }
                        }
                        "p" -> flushParagraph()
                        "tc" -> {
                            if (tableDepth == 1) {
                                currentRow?.add(cellText?.toString()?.trim().orEmpty())
                                inCell = false
                                cellText = null
                            }
                        }
                        "tr" -> {
                            if (tableDepth == 1) {
                                val row = currentRow
                                if (row != null && row.any { it.isNotBlank() }) {
                                    currentTableRows?.add(row.toList())
                                }
                                currentRow = null
                            }
                        }
                        "tbl" -> {
                            // Malformed XML can close more tables than it
                            // opened; never let the depth go negative (the
                            // `== 1` checks below would then never match
                            // again and tables would silently vanish).
                            tableDepth = (tableDepth - 1).coerceAtLeast(0)
                            if (tableDepth == 0) {
                                val rows = currentTableRows.orEmpty()
                                if (rows.isNotEmpty()) {
                                    out += DocElement.Table(
                                        headers = rows.first(),
                                        rows = rows.drop(1),
                                    )
                                }
                                currentTableRows = null
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        // A paragraph left open at EOF (malformed XML) still flushes.
        flushParagraph()
    }
}
