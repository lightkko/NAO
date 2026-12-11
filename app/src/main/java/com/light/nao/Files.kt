package com.light.nao

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 파일 읽기(첨부)와 만들기(PDF, 워드, 엑셀, CSV, 텍스트, 마크다운).
 * 읽기: PDF(pdfbox), DOCX, XLSX, PPTX, HWPX, 텍스트류. 예전 HWP(바이너리)는 못 읽음.
 */
object Files {

    data class Doc(val name: String, val text: String)

    fun nameOf(ctx: Context, uri: Uri): String {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { return it }
        }
        return uri.lastPathSegment ?: "파일"
    }

    /** 첨부 파일의 글을 뽑는다 (너무 길면 앞부분만) */
    fun read(ctx: Context, uri: Uri, limit: Int = 6000): Doc {
        val name = nameOf(ctx, uri)
        val ext = name.substringAfterLast('.', "").lowercase()
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        val text = try {
            when (ext) {
                "pdf" -> pdfText(ctx, bytes)
                "docx" -> zipText(bytes, Regex("word/document\\.xml"), "w:t", "w:p")
                "pptx" -> zipText(bytes, Regex("ppt/slides/slide\\d+\\.xml"), "a:t", "a:p")
                "hwpx" -> zipText(bytes, Regex("Contents/section\\d+\\.xml"), "hp:t", "hp:p")
                "xlsx" -> xlsxText(bytes)
                "hwp" -> "(예전 한글 파일(.hwp)은 아직 못 읽어. 한글에서 .hwpx나 PDF로 저장해서 보내 줘.)"
                else -> decode(bytes)
            }
        } catch (e: Throwable) { "(파일을 읽다가 문제가 생겼어: ${e.message})" }
        val clean = text.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        return Doc(name, if (clean.length > limit) clean.take(limit) + "\n…(길어서 앞부분만 읽음)" else clean)
    }

    private fun decode(b: ByteArray): String {
        val u = String(b, Charsets.UTF_8)
        return if (u.count { it == '�' } > 5) String(b, charset("EUC-KR")) else u
    }

    private fun pdfText(ctx: Context, b: ByteArray): String {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx.applicationContext)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(b).use { d ->
            val s = com.tom_roush.pdfbox.text.PDFTextStripper()
            s.endPage = minOf(d.numberOfPages, 40)
            return s.getText(d)
        }
    }

    /** zip 안 xml에서 글(tag) 뽑기, 문단(para)마다 줄바꿈 */
    private fun zipText(b: ByteArray, entry: Regex, tag: String, para: String): String {
        val parts = sortedMapOf<String, String>()
        ZipInputStream(b.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (entry.matches(e.name)) parts[e.name.padStart(40, '0')] = String(z.readBytes(), Charsets.UTF_8)
                e = z.nextEntry
            }
        }
        val t = Regex("<$tag(?:\\s[^>]*)?>([^<]*)</$tag>")
        return parts.values.joinToString("\n\n") { xml ->
            xml.split("</$para>").joinToString("\n") { p -> t.findAll(p).joinToString("") { unesc(it.groupValues[1]) } }.trim()
        }
    }

    private fun xlsxText(b: ByteArray): String {
        var shared = listOf<String>()
        val sheets = sortedMapOf<String, String>()
        ZipInputStream(b.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val s = String(z.readBytes(), Charsets.UTF_8)
                if (e.name == "xl/sharedStrings.xml") shared = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(s)
                    .map { si -> Regex("<t[^>]*>([^<]*)</t>").findAll(si.groupValues[1]).joinToString("") { unesc(it.groupValues[1]) } }.toList()
                if (e.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml"))) sheets[e.name] = s
                e = z.nextEntry
            }
        }
        return sheets.entries.joinToString("\n\n") { (n, xml) ->
            "[" + n.substringAfterLast('/').removeSuffix(".xml") + "]\n" +
                Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).take(200).joinToString("\n") { row ->
                    Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).joinToString("\t") { c ->
                        val attrs = c.groupValues[1]
                        val v = Regex("<v>([^<]*)</v>").find(c.groupValues[2])?.groupValues?.get(1)
                            ?: Regex("<t[^>]*>([^<]*)</t>").find(c.groupValues[2])?.groupValues?.get(1) ?: ""
                        if (attrs.contains("t=\"s\"")) shared.getOrElse(v.toIntOrNull() ?: -1) { v } else unesc(v)
                    }
                }
        }
    }

    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    // ───────── 만들기 ─────────

    /** 마크다운 표 → 칸 목록 (없으면 빈 목록) */
    fun table(md: String): List<List<String>> {
        val lines = md.lines().map { it.trim() }.filter { it.startsWith("|") && it.endsWith("|") }
        return lines.filterNot { it.matches(Regex("^\\|[\\s:|-]+\\|$")) }
            .map { l -> l.removePrefix("|").removeSuffix("|").split("|").map { it.trim().replace("**", "").replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n") } }
    }

    /** 마크다운 꾸밈을 걷어낸 글 */
    fun plain(md: String): String = md.replace(Regex("(?m)^#{1,6}\\s*"), "").replace("**", "").replace(Regex("(?m)^\\s*[-*]\\s+"), "• ")
        .replace("```", "").replace("`", "")

    fun bytesFor(format: String, title: String, md: String, font: Typeface, bold: Typeface): Pair<ByteArray, String> = when (format) {
        "pdf" -> pdf(title, md, font, bold) to "application/pdf"
        "docx" -> docx(title, md) to "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> xlsx(table(md).ifEmpty { md.lines().filter { it.isNotBlank() }.map { listOf(it) } }) to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "csv" -> ("﻿" + table(md).ifEmpty { md.lines().map { listOf(it) } }.joinToString("\r\n") { r -> r.joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" } }).toByteArray() to "text/csv"
        "md" -> md.toByteArray() to "text/markdown"
        else -> plain(md).toByteArray() to "text/plain"
    }

    /** A4 PDF. 제목 + 본문(문단 줄바꿈), 쪽이 넘치면 다음 쪽으로 */
    private fun pdf(title: String, md: String, font: Typeface, bold: Typeface): ByteArray {
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 50
        val body = TextPaint().apply { isAntiAlias = true; typeface = font; textSize = 11f; color = Color.rgb(30, 30, 30) }
        val head = TextPaint(body).apply { typeface = bold; textSize = 18f; color = Color.BLACK }
        val sub = TextPaint(body).apply { typeface = bold; textSize = 13.5f }
        val blocks = mutableListOf<Pair<String, TextPaint>>()
        blocks.add(title to head)
        md.replace("```", "").lines().forEach { line ->
            val l = line.trimEnd()
            when {
                l.startsWith("#") -> blocks.add(l.trimStart('#').trim().replace("**", "") to sub)
                else -> blocks.add(plain(l) to body)
            }
        }
        var page: PdfDocument.Page? = null
        var y = 0f
        var n = 0
        fun newPage() {
            page?.let { doc.finishPage(it) }
            n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create())
            y = margin.toFloat()
        }
        newPage()
        blocks.forEach { (text, paint) ->
            val t = text.ifEmpty { " " }
            val layout = StaticLayout.Builder.obtain(t, 0, t.length, paint, w - margin * 2)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.35f).build()
            var line = 0
            while (line < layout.lineCount) {
                val lh = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
                if (y + lh > h - margin) newPage()
                val c = page!!.canvas
                c.save()
                c.translate(margin.toFloat(), y - layout.getLineTop(line))
                c.clipRect(0f, layout.getLineTop(line).toFloat(), (w - margin * 2).toFloat(), layout.getLineBottom(line).toFloat())
                layout.draw(c)
                c.restore()
                y += lh
                line++
            }
            y += if (paint === body) 3f else 8f
        }
        page?.let { doc.finishPage(it) }
        val out = ByteArrayOutputStream()
        doc.writeTo(out); doc.close()
        return out.toByteArray()
    }

    private fun zip(files: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, s) -> z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray(Charsets.UTF_8)); z.closeEntry() } }
        return out.toByteArray()
    }

    /** 최소 구성 워드(.docx): 제목, 소제목(#), 굵게, 목록, 표 */
    private fun docx(title: String, md: String): ByteArray {
        fun run(t: String, b: Boolean = false, size: Int = 22) =
            "<w:r><w:rPr><w:rFonts w:ascii=\"Malgun Gothic\" w:eastAsia=\"Malgun Gothic\" w:hAnsi=\"Malgun Gothic\"/>" +
                (if (b) "<w:b/>" else "") + "<w:sz w:val=\"$size\"/></w:rPr><w:t xml:space=\"preserve\">${esc(t)}</w:t></w:r>"
        fun runs(t: String, size: Int = 22): String = t.split("**").mapIndexed { i, s -> if (s.isEmpty()) "" else run(s, i % 2 == 1, size) }.joinToString("")
        val body = StringBuilder()
        body.append("<w:p>${run(title, true, 36)}</w:p>")
        val lines = md.replace("```", "").lines()
        var i = 0
        while (i < lines.size) {
            val l = lines[i].trimEnd()
            if (l.trim().startsWith("|")) {
                val tbl = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith("|")) { tbl.add(lines[i]); i++ }
                val rows = table(tbl.joinToString("\n"))
                body.append("<w:tbl><w:tblPr><w:tblBorders>")
                listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { body.append("<w:$it w:val=\"single\" w:sz=\"4\" w:color=\"999999\"/>") }
                body.append("</w:tblBorders></w:tblPr>")
                rows.forEachIndexed { ri, r -> body.append("<w:tr>"); r.forEach { c -> body.append("<w:tc><w:p>${run(c, ri == 0)}</w:p></w:tc>") }; body.append("</w:tr>") }
                body.append("</w:tbl><w:p/>")
                continue
            }
            when {
                l.startsWith("#") -> body.append("<w:p>${run(l.trimStart('#').trim().replace("**", ""), true, 28)}</w:p>")
                Regex("^\\s*[-*]\\s+").containsMatchIn(l) -> body.append("<w:p>${runs("• " + l.replace(Regex("^\\s*[-*]\\s+"), ""))}</w:p>")
                else -> body.append("<w:p>${runs(l)}</w:p>")
            }
            i++
        }
        val document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$body" +
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        return zip(listOf(
            "[Content_Types].xml" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
            "_rels/.rels" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
            "word/document.xml" to document,
        ))
    }

    /** 최소 구성 엑셀(.xlsx): 시트 하나, 숫자는 숫자로, 나머지는 글자로 */
    private fun xlsx(rows: List<List<String>>): ByteArray {
        fun col(i: Int): String { var n = i; var s = ""; do { s = ('A' + n % 26) + s; n = n / 26 - 1 } while (n >= 0); return s }
        val cols = rows.maxOfOrNull { it.size } ?: 1
        // 칸 너비: 한글은 2칸으로 세서 가장 긴 글에 맞춘다
        fun w(s: String): Int = s.lines().maxOfOrNull { l -> l.fold(0) { acc, c -> acc + (if (c.code > 0x2E80) 2 else 1) } } ?: 0
        val widths = (0 until cols).map { c -> (rows.maxOfOrNull { r -> w(r.getOrElse(c) { "" }) } ?: 8).coerceIn(8, 60) + 2 }
        val sheet = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        sheet.append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>")
        sheet.append("<cols>")
        widths.forEachIndexed { i, wd -> sheet.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$wd\" customWidth=\"1\"/>") }
        sheet.append("</cols><sheetData>")
        rows.forEachIndexed { r, row ->
            sheet.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, v ->
                val ref = col(c) + (r + 1)
                val st = if (r == 0) " s=\"1\"" else " s=\"2\""
                val num = v.replace(",", "").toDoubleOrNull()
                if (num != null && r > 0) sheet.append("<c r=\"$ref\"$st><v>$num</v></c>")
                else sheet.append("<c r=\"$ref\" t=\"inlineStr\"$st><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData></worksheet>")
        val styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"맑은 고딕\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"맑은 고딕\"/></font></fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1E90FF\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>" +
            "<border><left style=\"thin\"><color rgb=\"FFD0D7DE\"/></left><right style=\"thin\"><color rgb=\"FFD0D7DE\"/></right><top style=\"thin\"><color rgb=\"FFD0D7DE\"/></top><bottom style=\"thin\"><color rgb=\"FFD0D7DE\"/></bottom><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
        return zip(listOf(
            "[Content_Types].xml" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>",
            "_rels/.rels" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
            "xl/workbook.xml" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"나오\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>",
            "xl/styles.xml" to styles,
            "xl/worksheets/sheet1.xml" to sheet.toString(),
        ))
    }

    /** 다운로드/나오 폴더에 저장 (권한 필요 없음). 저장된 주소를 돌려준다 */
    fun saveToDownloads(ctx: Context, name: String, mime: String, bytes: ByteArray): Uri? {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/나오")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        return uri
    }
}
