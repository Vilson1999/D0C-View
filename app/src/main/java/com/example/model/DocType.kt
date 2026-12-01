package com.example.model

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.DocPillColor
import com.example.ui.theme.DocPillTintDark
import com.example.ui.theme.DocPillTintLight
import com.example.ui.theme.PdfPillColor
import com.example.ui.theme.PdfPillTintDark
import com.example.ui.theme.PdfPillTintLight
import com.example.ui.theme.PptPillColor
import com.example.ui.theme.PptPillTintDark
import com.example.ui.theme.PptPillTintLight
import com.example.ui.theme.TextPillColor
import com.example.ui.theme.TextPillTintDark
import com.example.ui.theme.TextPillTintLight
import com.example.ui.theme.ExcelPillColor
import com.example.ui.theme.ExcelPillTintDark
import com.example.ui.theme.ExcelPillTintLight

enum class DocType(
    val label: String,
    val extensions: Set<String>,
    val mimeTypes: Set<String>,
    val pillColor: Color,
    val tintLight: Color,
    val tintDark: Color
) {
    PDF(
        label = "PDF",
        extensions = setOf("pdf"),
        mimeTypes = setOf("application/pdf", "application/x-pdf"),
        pillColor = PdfPillColor,
        tintLight = PdfPillTintLight,
        tintDark = PdfPillTintDark
    ),
    DOC(
        label = "DOC",
        extensions = setOf("doc", "docx", "docm", "dotx", "dot", "rtf"),
        mimeTypes = setOf(
            "application/msword",
            "application/x-msword",
            "application/vnd.ms-word",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-word.document.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/rtf",
            "application/x-rtf",
            "text/rtf",
            "application/wps-office.doc",
            "application/wps-office.docx"
        ),
        pillColor = DocPillColor,
        tintLight = DocPillTintLight,
        tintDark = DocPillTintDark
    ),
    EXCEL(
        label = "EXCEL",
        extensions = setOf("xlsx", "xlsm", "xls", "xltx", "xlt", "xltm"),
        mimeTypes = setOf(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/ms-excel",
            "application/msexcel",
            "application/x-msexcel",
            "application/x-excel",
            "application/vnd.ms-excel.sheet.macroenabled.12",
            "application/vnd.ms-excel.sheet.binary.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.ms-excel.template.macroenabled.12",
            "application/wps-office.xls",
            "application/wps-office.xlsx"
        ),
        pillColor = ExcelPillColor,
        tintLight = ExcelPillTintLight,
        tintDark = ExcelPillTintDark
    ),
    PPT(
        label = "PPT",
        extensions = setOf("ppt", "pptx", "pptm", "potx", "ppsx", "pps"),
        mimeTypes = setOf(
            "application/vnd.ms-powerpoint",
            "application/ms-powerpoint",
            "application/mspowerpoint",
            "application/x-mspowerpoint",
            "application/powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-powerpoint.presentation.macroenabled.12",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
            "application/wps-office.ppt",
            "application/wps-office.pptx"
        ),
        pillColor = PptPillColor,
        tintLight = PptPillTintLight,
        tintDark = PptPillTintDark
    ),
    TEXT(
        label = "TEXT",
        extensions = setOf("txt", "log", "md", "csv", "tsv", "json", "ini", "cfg", "conf", "yaml", "yml", "properties"),
        mimeTypes = setOf(
            "text/plain",
            "text/csv",
            "application/csv",
            "text/tab-separated-values",
            "text/comma-separated-values",
            "text/markdown",
            "text/x-markdown",
            "text/x-log",
            "text/x-ini",
            "text/yaml",
            "application/x-yaml",
            "application/json"
        ),
        pillColor = TextPillColor,
        tintLight = TextPillTintLight,
        tintDark = TextPillTintDark
    );

    companion object {
        fun fromExtension(ext: String): DocType? {
            val clean = ext.lowercase().trimStart('.')
            return entries.firstOrNull { clean in it.extensions }
        }

        fun fromFileName(name: String): DocType? {
            val dotIdx = name.lastIndexOf('.')
            if (dotIdx < 0 || dotIdx == name.length - 1) return null
            return fromExtension(name.substring(dotIdx + 1))
        }

        fun fromMimeType(mime: String?): DocType? {
            if (mime.isNullOrBlank()) return null
            val lower = mime.substringBefore(';').trim().lowercase()
            return entries.firstOrNull { lower in it.mimeTypes }
                ?: if (lower.startsWith("text/") && lower != "text/html") TEXT else null
        }
    }
}
