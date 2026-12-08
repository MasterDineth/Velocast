package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.launcher.adb.AdbShellResult
import java.time.Instant
import java.util.Locale

/**
 * Parses `adb shell content query` output and exports standard vCard 3.0 (`.vcf`),
 * SMS JSON, and Call Log CSV payloads (`S18A`).
 */
internal object ContentQueryParser {
    private val ROW_START_REGEX = Regex("^Row:\\s*\\d+\\s+(.*)$")
    private val KEY_ASSIGN_REGEX = Regex("(?:^|, )([A-Za-z_][A-Za-z0-9_]*)=")
    private val RESTRICTED_KEYWORDS = listOf(
        "permission denial",
        "securityexception",
        "requires android.permission",
        "requires permission",
        "not allowed",
        "access denied",
        "unknown authority",
        "not exported"
    )

    fun isPermissionRestricted(result: AdbShellResult): Boolean {
        val combined = "${result.stdout}\n${result.stderr}".lowercase(Locale.ROOT)
        val hasKeyword = RESTRICTED_KEYWORDS.any { combined.contains(it) }
        return hasKeyword || (result.exitCode != 0 && !combined.contains("no result found"))
    }

    fun parseRows(stdout: String): List<Map<String, String>> {
        val rowBlocks = splitIntoRowBlocks(stdout)
        return rowBlocks.mapNotNull { block ->
            val parsed = parseRowFields(block)
            parsed.takeIf { it.isNotEmpty() }
        }
    }

    private fun splitIntoRowBlocks(stdout: String): List<String> {
        val blocks = ArrayList<String>()
        var current: StringBuilder? = null
        for (line in stdout.lineSequence()) {
            val match = ROW_START_REGEX.matchEntire(line)
            if (match != null) {
                current?.let { blocks += it.toString() }
                current = StringBuilder(match.groupValues[1])
            } else if (current != null && line.isNotBlank()) {
                current.append('\n').append(line)
            }
        }
        current?.let { blocks += it.toString() }
        return blocks
    }

    private fun parseRowFields(rowBody: String): Map<String, String> {
        val matches = KEY_ASSIGN_REGEX.findAll(rowBody).toList()
        if (matches.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, String>(matches.size)
        for (i in matches.indices) {
            val key = matches[i].groupValues[1]
            val valueStart = matches[i].range.last + 1
            val valueEnd = if (i + 1 < matches.size) matches[i + 1].range.first else rowBody.length
            val raw = rowBody.substring(valueStart, valueEnd).trimEnd()
            map[key] = if (raw == "NULL") "" else raw
        }
        return map
    }
}

internal object VCardExporter {
    private const val MIME_NAME = "vnd.android.cursor.item/name"
    private const val MIME_PHONE = "vnd.android.cursor.item/phone_v2"
    private const val MIME_EMAIL = "vnd.android.cursor.item/email_v2"
    private const val MIME_ORG = "vnd.android.cursor.item/organization"
    private const val MIME_NOTE = "vnd.android.cursor.item/note"

    private data class MutableContact(
        var displayName: String = "",
        var givenName: String = "",
        var familyName: String = "",
        val phones: LinkedHashSet<Pair<String, String>> = LinkedHashSet(),
        val emails: LinkedHashSet<Pair<String, String>> = LinkedHashSet(),
        var organization: String = "",
        var title: String = "",
        var note: String = ""
    )

    fun buildVCard30(rows: List<Map<String, String>>): Pair<String, Int> {
        val grouped = LinkedHashMap<String, MutableContact>()
        for (row in rows) {
            val contactId = row["contact_id"].orEmpty().trim()
            val displayName = row["display_name"].orEmpty().trim()
            val key = when {
                contactId.isNotEmpty() -> "id:$contactId"
                displayName.isNotEmpty() -> "dn:$displayName"
                else -> null
            }
            if (key != null) {
                val contact = grouped.getOrPut(key) { MutableContact(displayName = displayName) }
                if (contact.displayName.isEmpty() && displayName.isNotEmpty()) {
                    contact.displayName = displayName
                }
                applyRowToContact(contact, row)
            }
        }
        val builder = StringBuilder()
        var exportedCount = 0
        for (contact in grouped.values) {
            val hasIdentity = contact.displayName.isNotBlank() ||
                contact.phones.isNotEmpty() ||
                contact.emails.isNotEmpty()
            if (hasIdentity) {
                appendVCard(builder, contact)
                exportedCount += 1
            }
        }
        return builder.toString() to exportedCount
    }

    private fun applyRowToContact(contact: MutableContact, row: Map<String, String>) {
        val mime = row["mimetype"].orEmpty().trim()
        val data1 = row["data1"].orEmpty().trim()
        when (mime) {
            MIME_NAME -> applyNameRow(contact, data1, row)

            MIME_PHONE -> if (data1.isNotEmpty()) {
                contact.phones += data1 to phoneTypeLabel(row["data2"].orEmpty().trim())
            }

            MIME_EMAIL -> if (data1.isNotEmpty()) {
                contact.emails += data1 to emailTypeLabel(row["data2"].orEmpty().trim())
            }

            MIME_ORG -> {
                if (contact.organization.isEmpty()) contact.organization = data1
                if (contact.title.isEmpty()) contact.title = row["data4"].orEmpty().trim()
            }

            MIME_NOTE -> if (contact.note.isEmpty()) contact.note = data1
        }
    }

    private fun applyNameRow(contact: MutableContact, data1: String, row: Map<String, String>) {
        if (contact.displayName.isEmpty() && data1.isNotEmpty()) contact.displayName = data1
        if (contact.givenName.isEmpty()) contact.givenName = row["data2"].orEmpty().trim()
        if (contact.familyName.isEmpty()) contact.familyName = row["data3"].orEmpty().trim()
    }

    private fun appendVCard(sb: StringBuilder, contact: MutableContact) {
        val fn = contact.displayName.ifBlank {
            listOf(contact.givenName, contact.familyName)
                .filter(String::isNotBlank)
                .joinToString(" ")
                .ifBlank { contact.phones.firstOrNull()?.first.orEmpty() }
        }
        sb.append("BEGIN:VCARD\r\n")
        sb.append("VERSION:3.0\r\n")
        sb.append("FN:").append(escapeVCard(fn)).append("\r\n")
        sb.append("N:")
            .append(escapeVCard(contact.familyName)).append(';')
            .append(escapeVCard(contact.givenName)).append(";;;\r\n")
        for ((number, type) in contact.phones) {
            sb.append("TEL;TYPE=").append(type).append(':').append(number).append("\r\n")
        }
        for ((email, type) in contact.emails) {
            sb.append("EMAIL;TYPE=").append(type).append(':').append(escapeVCard(email))
                .append("\r\n")
        }
        if (contact.organization.isNotBlank()) {
            sb.append("ORG:").append(escapeVCard(contact.organization)).append("\r\n")
        }
        if (contact.title.isNotBlank()) {
            sb.append("TITLE:").append(escapeVCard(contact.title)).append("\r\n")
        }
        if (contact.note.isNotBlank()) {
            sb.append("NOTE:").append(escapeVCard(contact.note)).append("\r\n")
        }
        sb.append("END:VCARD\r\n")
    }

    private fun phoneTypeLabel(code: String): String = when (code) {
        "1" -> "HOME"
        "2" -> "CELL"
        "3" -> "WORK"
        else -> "VOICE"
    }

    private fun emailTypeLabel(code: String): String = when (code) {
        "1" -> "HOME"
        "2" -> "WORK"
        else -> "INTERNET"
    }

    private fun escapeVCard(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")
}

internal object SmsCallLogExporter {
    fun buildSmsJson(rows: List<Map<String, String>>): Pair<String, Int> {
        val sb = StringBuilder()
        sb.append("[\n")
        rows.forEachIndexed { idx, row ->
            val id = row["_id"].orEmpty()
            val address = row["address"].orEmpty()
            val timestampMs = row["date"].orEmpty().toLongOrNull() ?: 0L
            val dateIso = formatIsoMillis(timestampMs)
            val direction = smsDirectionLabel(row["type"].orEmpty())
            val body = row["body"].orEmpty()
            if (idx > 0) sb.append(",\n")
            sb.append("  {")
            sb.append("\"id\":").append(quoteJson(id)).append(',')
            sb.append("\"address\":").append(quoteJson(address)).append(',')
            sb.append("\"timestamp_ms\":").append(timestampMs).append(',')
            sb.append("\"date_iso\":").append(quoteJson(dateIso)).append(',')
            sb.append("\"direction\":").append(quoteJson(direction)).append(',')
            sb.append("\"body\":").append(quoteJson(body))
            sb.append('}')
        }
        sb.append("\n]\n")
        return sb.toString() to rows.size
    }

    fun buildCallLogCsv(rows: List<Map<String, String>>): Pair<String, Int> {
        val sb = StringBuilder()
        sb.append("id,date_iso,direction,number,name,duration_seconds\n")
        for (row in rows) {
            val id = row["_id"].orEmpty()
            val timestampMs = row["date"].orEmpty().toLongOrNull() ?: 0L
            val dateIso = formatIsoMillis(timestampMs)
            val direction = callTypeLabel(row["type"].orEmpty())
            val number = row["number"].orEmpty()
            val name = row["name"].orEmpty()
            val duration = row["duration"].orEmpty().toLongOrNull()?.toString() ?: "0"
            sb.append(escapeCsv(id)).append(',')
                .append(escapeCsv(dateIso)).append(',')
                .append(escapeCsv(direction)).append(',')
                .append(escapeCsv(number)).append(',')
                .append(escapeCsv(name)).append(',')
                .append(escapeCsv(duration)).append('\n')
        }
        return sb.toString() to rows.size
    }

    private fun smsDirectionLabel(code: String): String = when (code) {
        "1" -> "received"
        "2" -> "sent"
        "3" -> "draft"
        "4" -> "outbox"
        else -> "other"
    }

    private fun callTypeLabel(code: String): String = when (code) {
        "1" -> "incoming"
        "2" -> "outgoing"
        "3" -> "missed"
        "4" -> "voicemail"
        "5" -> "rejected"
        "6" -> "blocked"
        else -> "unknown"
    }

    private fun formatIsoMillis(millis: Long): String =
        if (millis > 0L) Instant.ofEpochMilli(millis).toString() else ""

    private fun quoteJson(value: String): String {
        val out = StringBuilder(value.length + 2).append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")

                '\\' -> out.append("\\\\")

                '\b' -> out.append("\\b")

                '\u000C' -> out.append("\\f")

                '\n' -> out.append("\\n")

                '\r' -> out.append("\\r")

                '\t' -> out.append("\\t")

                else -> if (ch < ' ') {
                    out.append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                } else {
                    out.append(ch)
                }
            }
        }
        return out.append('"').toString()
    }

    private fun escapeCsv(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }
}
