package io.github.profilkontaktsync.data

import android.provider.ContactsContract
import io.github.profilkontaktsync.model.EmailEntry
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.SyncContact
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

object VCardCodec {

    fun encode(contacts: List<SyncContact>): String {
        val sb = StringBuilder()
        for (c in contacts) {
            sb.append("BEGIN:VCARD\r\n")
            sb.append("VERSION:3.0\r\n")

            val family = escapeVCard(c.familyName)
            val given = escapeVCard(c.givenName)
            val fn = escapeVCard(
                c.displayName.ifBlank {
                    listOf(c.givenName, c.familyName).filter { it.isNotBlank() }.joinToString(" ")
                }.ifBlank { c.phones.firstOrNull()?.number ?: "Unbekannt" }
            )

            sb.append("N:").append(family).append(";").append(given).append(";;;\r\n")
            sb.append("FN:").append(fn).append("\r\n")

            for (phone in c.phones) {
                val typeTag = when (phone.type) {
                    ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "HOME,VOICE"
                    ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "WORK,VOICE"
                    ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "CELL"
                    ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE -> "WORK,CELL"
                    else -> "VOICE"
                }
                sb.append("TEL;TYPE=").append(typeTag).append(":").append(phone.number.trim()).append("\r\n")
            }

            for (email in c.emails) {
                val typeTag = when (email.type) {
                    ContactsContract.CommonDataKinds.Email.TYPE_WORK -> "WORK"
                    ContactsContract.CommonDataKinds.Email.TYPE_HOME -> "HOME"
                    else -> "INTERNET"
                }
                sb.append("EMAIL;TYPE=").append(typeTag).append(":").append(email.address.trim()).append("\r\n")
            }

            if (c.organization.isNotBlank()) {
                sb.append("ORG:").append(escapeVCard(c.organization)).append("\r\n")
            }
            if (c.title.isNotBlank()) {
                sb.append("TITLE:").append(escapeVCard(c.title)).append("\r\n")
            }
            if (c.note.isNotBlank()) {
                sb.append("NOTE:").append(escapeVCard(c.note)).append("\r\n")
            }

            sb.append("END:VCARD\r\n")
        }
        return sb.toString()
    }

    fun decode(rawText: String): List<SyncContact> {
        val unfoldedLines = unfoldLines(rawText)
        val result = mutableListOf<SyncContact>()

        var inCard = false
        var displayName = ""
        var givenName = ""
        var familyName = ""
        val phones = mutableListOf<PhoneEntry>()
        val emails = mutableListOf<EmailEntry>()
        var org = ""
        var title = ""
        var note = ""

        for (line in unfoldedLines) {
            val trimmed = line.trim()
            if (trimmed.equals("BEGIN:VCARD", ignoreCase = true)) {
                inCard = true
                displayName = ""
                givenName = ""
                familyName = ""
                phones.clear()
                emails.clear()
                org = ""
                title = ""
                note = ""
                continue
            }
            if (trimmed.equals("END:VCARD", ignoreCase = true)) {
                if (inCard) {
                    val finalDisplay = displayName.ifBlank {
                        listOf(givenName, familyName).filter { it.isNotBlank() }.joinToString(" ")
                    }.ifBlank {
                        phones.firstOrNull()?.number ?: emails.firstOrNull()?.address ?: ""
                    }
                    if (finalDisplay.isNotBlank() || phones.isNotEmpty() || emails.isNotEmpty()) {
                        result.add(
                            SyncContact(
                                displayName = finalDisplay,
                                givenName = givenName,
                                familyName = familyName,
                                phones = phones.toList(),
                                emails = emails.toList(),
                                organization = org,
                                title = title,
                                note = note
                            )
                        )
                    }
                }
                inCard = false
                continue
            }
            if (!inCard) continue

            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue

            val leftPart = line.substring(0, colonIdx)
            val rawValue = line.substring(colonIdx + 1)

            val parts = leftPart.split(';')
            val propName = parts.first().substringAfter('.').uppercase()
            val paramsUpper = parts.drop(1).map { it.uppercase() }
            val isQuotedPrintable = paramsUpper.any { it.contains("QUOTED-PRINTABLE") }

            val decodedValue = if (isQuotedPrintable) {
                decodeQuotedPrintable(rawValue)
            } else {
                unescapeVCard(rawValue)
            }.trim()

            when (propName) {
                "FN" -> if (decodedValue.isNotBlank()) displayName = decodedValue
                "N" -> {
                    val nameParts = decodedValue.split(';')
                    if (nameParts.isNotEmpty() && familyName.isBlank()) familyName = nameParts[0].trim()
                    if (nameParts.size > 1 && givenName.isBlank()) givenName = nameParts[1].trim()
                }

                "TEL" -> {
                    if (decodedValue.isNotBlank()) {
                        val allParams = paramsUpper.joinToString(",")
                        val type = when {
                            allParams.contains("WORK") && allParams.contains("CELL") ->
                                ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE
                            allParams.contains("CELL") ->
                                ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                            allParams.contains("WORK") ->
                                ContactsContract.CommonDataKinds.Phone.TYPE_WORK
                            allParams.contains("HOME") ->
                                ContactsContract.CommonDataKinds.Phone.TYPE_HOME
                            else ->
                                ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        }
                        if (phones.none { it.number == decodedValue }) {
                            phones.add(PhoneEntry(number = decodedValue, type = type))
                        }
                    }
                }

                "EMAIL" -> {
                    if (decodedValue.isNotBlank()) {
                        val allParams = paramsUpper.joinToString(",")
                        val type = when {
                            allParams.contains("WORK") -> ContactsContract.CommonDataKinds.Email.TYPE_WORK
                            allParams.contains("HOME") -> ContactsContract.CommonDataKinds.Email.TYPE_HOME
                            else -> ContactsContract.CommonDataKinds.Email.TYPE_OTHER
                        }
                        if (emails.none { it.address.equals(decodedValue, ignoreCase = true) }) {
                            emails.add(EmailEntry(address = decodedValue, type = type))
                        }
                    }
                }

                "ORG" -> {
                    val cleanedOrg = decodedValue.split(';').filter { it.isNotBlank() }.joinToString(" - ")
                    if (cleanedOrg.isNotBlank()) org = cleanedOrg
                }

                "TITLE" -> if (decodedValue.isNotBlank()) title = decodedValue
                "NOTE" -> if (decodedValue.isNotBlank()) note = decodedValue
            }
        }
        return result
    }

    private fun unfoldLines(raw: String): List<String> {
        val rawLines = raw.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        val out = mutableListOf<String>()
        for (line in rawLines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && out.isNotEmpty()) {
                out[out.lastIndex] = out.last() + line.drop(1)
            } else if (out.isNotEmpty() && out.last().endsWith("=") && out.last().uppercase().contains("QUOTED-PRINTABLE")) {
                out[out.lastIndex] = out.last().dropLast(1) + line
            } else {
                out.add(line)
            }
        }
        return out
    }

    private fun escapeVCard(input: String): String = input
        .replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")

    private fun unescapeVCard(input: String): String = input
        .replace("\\n", "\n")
        .replace("\\N", "\n")
        .replace("\\,", ",")
        .replace("\\;", ";")
        .replace("\\\\", "\\")

    private fun decodeQuotedPrintable(input: String): String {
        val baos = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '=' && i + 2 < input.length) {
                val hex = input.substring(i + 1, i + 3)
                val byteVal = hex.toIntOrNull(16)
                if (byteVal != null) {
                    baos.write(byteVal)
                    i += 3
                    continue
                }
            }
            baos.write(ch.code)
            i++
        }
        return String(baos.toByteArray(), StandardCharsets.UTF_8)
    }
}
