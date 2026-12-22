package io.github.profilkontaktsync.data

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import io.github.profilkontaktsync.model.EmailEntry
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.PostalEntry
import io.github.profilkontaktsync.model.SyncContact
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/** Liest vCard 2.1, 3.0 und 4.0, schreibt vCard 3.0. */
object VCardCodec {

    private const val PHOTO_LINE_LENGTH = 74

    // ---------------------------------------------------------------------------------------------
    // Schreiben
    // ---------------------------------------------------------------------------------------------

    fun encode(contacts: List<SyncContact>): String = buildString {
        contacts.forEach { encodeTo(this, it) }
    }

    /** Schreibt einen einzelnen Kontakt, damit beim Export nie alle Fotos gleichzeitig im Speicher liegen. */
    fun encodeTo(out: Appendable, c: SyncContact) {
        fun line(text: String) {
            out.append(text).append("\r\n")
        }

        // Eigene Bezeichnungen ("Ferienhaus") stehen als gruppiertes X-ABLabel, das auch iOS und Google verstehen
        var groupCounter = 0
        fun labeled(property: String, isCustom: Boolean, label: String?) {
            if (isCustom && !label.isNullOrBlank()) {
                val group = "item${++groupCounter}"
                line("$group.$property")
                line("$group.X-ABLabel:${escape(label)}")
            } else {
                line(property)
            }
        }

        val fullName = c.displayName
            .ifBlank { listOf(c.givenName, c.familyName).filter { it.isNotBlank() }.joinToString(" ") }
            .ifBlank { c.phones.firstOrNull()?.number ?: "Unbekannt" }

        line("BEGIN:VCARD")
        line("VERSION:3.0")
        line("N:${escape(c.familyName)};${escape(c.givenName)};;;")
        line("FN:${escape(fullName)}")

        for (phone in c.phones) {
            val type = when (phone.type) {
                Phone.TYPE_HOME -> "HOME,VOICE"
                Phone.TYPE_WORK -> "WORK,VOICE"
                Phone.TYPE_MOBILE -> "CELL"
                Phone.TYPE_WORK_MOBILE -> "WORK,CELL"
                Phone.TYPE_FAX_HOME -> "HOME,FAX"
                Phone.TYPE_FAX_WORK -> "WORK,FAX"
                else -> "VOICE"
            }
            labeled("TEL;TYPE=$type:${phone.number.trim()}", phone.type == Phone.TYPE_CUSTOM, phone.label)
        }
        for (email in c.emails) {
            val type = when (email.type) {
                Email.TYPE_WORK -> "WORK"
                Email.TYPE_HOME -> "HOME"
                else -> "INTERNET"
            }
            labeled("EMAIL;TYPE=$type:${email.address.trim()}", email.type == Email.TYPE_CUSTOM, email.label)
        }
        for (address in c.addresses.filterNot { it.isBlank }) {
            val type = when (address.type) {
                StructuredPostal.TYPE_HOME -> ";TYPE=HOME"
                StructuredPostal.TYPE_WORK -> ";TYPE=WORK"
                else -> ""
            }
            val value = listOf("", "", address.street, address.city, address.region, address.postcode, address.country)
                .joinToString(";") { escape(it) }
            labeled("ADR$type:$value", address.type == StructuredPostal.TYPE_CUSTOM, address.label)
        }
        if (c.organization.isNotBlank()) line("ORG:${escape(c.organization)}")
        if (c.title.isNotBlank()) line("TITLE:${escape(c.title)}")
        if (c.birthday.isNotBlank()) line("BDAY:${c.birthday}")
        if (c.note.isNotBlank()) line("NOTE:${escape(c.note)}")
        if (!c.photoBase64.isNullOrBlank()) {
            line("PHOTO;ENCODING=b;TYPE=JPEG:")
            c.photoBase64.chunkedSequence(PHOTO_LINE_LENGTH).forEach { line(" $it") }
        }
        line("END:VCARD")
    }

    // ---------------------------------------------------------------------------------------------
    // Lesen
    // ---------------------------------------------------------------------------------------------

    fun decode(rawText: String): List<SyncContact> = decode(rawText.lineSequence())

    fun decode(lines: Sequence<String>): List<SyncContact> {
        val result = mutableListOf<SyncContact>()
        var card: CardBuilder? = null
        for (line in unfold(lines)) {
            when (line.trim().uppercase().takeIf { it.length <= 12 }) {
                "BEGIN:VCARD" -> card = CardBuilder()
                "END:VCARD" -> {
                    card?.build()?.let(result::add)
                    card = null
                }
                else -> card?.addLine(line)
            }
        }
        return result
    }

    private class CardBuilder {
        private var displayName = ""
        private var givenName = ""
        private var familyName = ""
        private val phones = mutableListOf<Pair<String?, PhoneEntry>>()
        private val emails = mutableListOf<Pair<String?, EmailEntry>>()
        private val addresses = mutableListOf<Pair<String?, PostalEntry>>()
        private val labels = HashMap<String, String>()
        private var organization = ""
        private var title = ""
        private var note = ""
        private var birthday = ""
        private var photoBase64: String? = null

        fun addLine(line: String) {
            val colon = indexOfValueSeparator(line)
            if (colon <= 0) return

            val head = line.substring(0, colon).split(';')
            val group = head.first().substringBefore('.', "").uppercase().ifEmpty { null }
            val property = head.first().substringAfter('.').uppercase()
            val params = head.drop(1).joinToString(",").uppercase()
            val rawValue = line.substring(colon + 1).let {
                if (params.contains("QUOTED-PRINTABLE")) decodeQuotedPrintable(it) else it
            }.trim()
            if (rawValue.isEmpty()) return

            when (property) {
                "FN" -> displayName = unescape(rawValue)
                "N" -> {
                    val parts = splitStructured(rawValue)
                    familyName = parts.getOrElse(0) { "" }
                    givenName = parts.getOrElse(1) { "" }
                }
                "TEL" -> {
                    // vCard 4.0 notiert Nummern als "tel:+49-170-…"
                    val number = unescape(rawValue).let {
                        if (it.startsWith("tel:", ignoreCase = true)) it.drop(4).substringBefore(';') else it
                    }
                    if (number.isNotBlank() && phones.none { it.second.number == number }) {
                        phones += group to PhoneEntry(number, phoneType(params))
                    }
                }
                "EMAIL" -> {
                    val address = unescape(rawValue)
                    if (emails.none { it.second.address.equals(address, ignoreCase = true) }) {
                        val type = when {
                            params.contains("WORK") -> Email.TYPE_WORK
                            params.contains("HOME") -> Email.TYPE_HOME
                            else -> Email.TYPE_OTHER
                        }
                        emails += group to EmailEntry(address, type)
                    }
                }
                "ADR" -> {
                    val parts = splitStructured(rawValue)
                    fun part(index: Int) = parts.getOrElse(index) { "" }
                    val address = PostalEntry(
                        // Postfach und Adresszusatz haben kein eigenes Feld und bleiben so erhalten
                        street = listOf(part(2), part(1), part(0)).filter { it.isNotBlank() }.joinToString("\n"),
                        city = part(3),
                        region = part(4),
                        postcode = part(5),
                        country = part(6),
                        type = when {
                            params.contains("WORK") -> StructuredPostal.TYPE_WORK
                            params.contains("HOME") -> StructuredPostal.TYPE_HOME
                            else -> StructuredPostal.TYPE_OTHER
                        }
                    )
                    if (!address.isBlank) addresses += group to address
                }
                "ORG" -> organization = splitStructured(rawValue).filter { it.isNotBlank() }.joinToString(" - ")
                "TITLE" -> title = unescape(rawValue)
                "NOTE" -> note = unescape(rawValue)
                "BDAY" -> birthday = normalizeBirthday(rawValue)
                "PHOTO" -> photoBase64 = extractPhoto(rawValue, params) ?: photoBase64
                "X-ABLABEL" -> if (group != null) {
                    // iOS verpackt Standardbezeichnungen als _$!<Home>!$_
                    labels[group] = unescape(rawValue).removePrefix("_\$!<").removeSuffix(">!\$_")
                }
            }
        }

        fun build(): SyncContact? {
            fun labelOf(group: String?) = group?.let { labels[it] }?.takeIf { it.isNotBlank() }

            val phoneList = phones.map { (group, entry) ->
                labelOf(group)?.let { entry.copy(type = Phone.TYPE_CUSTOM, label = it) } ?: entry
            }
            val emailList = emails.map { (group, entry) ->
                labelOf(group)?.let { entry.copy(type = Email.TYPE_CUSTOM, label = it) } ?: entry
            }
            val addressList = addresses.map { (group, entry) ->
                labelOf(group)?.let { entry.copy(type = StructuredPostal.TYPE_CUSTOM, label = it) } ?: entry
            }
            val name = displayName
                .ifBlank { listOf(givenName, familyName).filter { it.isNotBlank() }.joinToString(" ") }
                .ifBlank { phoneList.firstOrNull()?.number ?: emailList.firstOrNull()?.address ?: "" }
            if (name.isBlank()) return null

            return SyncContact(
                displayName = name,
                givenName = givenName,
                familyName = familyName,
                phones = phoneList,
                emails = emailList,
                organization = organization,
                title = title,
                note = note,
                addresses = addressList,
                birthday = birthday,
                photoBase64 = photoBase64
            )
        }
    }

    private fun phoneType(params: String): Int {
        val isWork = params.contains("WORK")
        val isHome = params.contains("HOME")
        return when {
            params.contains("FAX") -> if (isWork) Phone.TYPE_FAX_WORK else Phone.TYPE_FAX_HOME
            params.contains("CELL") -> if (isWork) Phone.TYPE_WORK_MOBILE else Phone.TYPE_MOBILE
            isWork -> Phone.TYPE_WORK
            isHome -> Phone.TYPE_HOME
            params.contains("VOICE") -> Phone.TYPE_OTHER
            else -> Phone.TYPE_MOBILE
        }
    }

    private fun extractPhoto(value: String, params: String): String? = when {
        value.startsWith("data:", ignoreCase = true) ->
            value.substringAfter("base64,", "").ifBlank { null }
        // Verweise auf Bilder im Internet werden bewusst nicht geladen
        params.contains("URI") || params.contains("URL") -> null
        params.contains("ENCODING=B") || params.contains("BASE64") -> value.filterNot { it.isWhitespace() }
        else -> null
    }

    /** Akzeptiert 1990-05-01, 19900501, --05-01, --0501 sowie angehängte Uhrzeiten. */
    private fun normalizeBirthday(value: String): String {
        val date = value.substringBefore('T').substringBefore(' ')
        val digits = date.filter { it.isDigit() }
        return when {
            date.startsWith("--") && digits.length == 4 -> "--${digits.take(2)}-${digits.drop(2)}"
            digits.length == 8 -> "${digits.take(4)}-${digits.substring(4, 6)}-${digits.drop(6)}"
            else -> ""
        }
    }

    /** Fügt umbrochene Zeilen zusammen. Mit StringBuilder, da ein Foto aus Hunderten Zeilen besteht. */
    private fun unfold(lines: Sequence<String>): Sequence<String> = sequence {
        val current = StringBuilder()
        var hasLine = false
        var isQuotedPrintable = false
        for (rawLine in lines) {
            val line = rawLine.removeSuffix("\r")
            when {
                hasLine && isQuotedPrintable && current.endsWith("=") -> {
                    current.setLength(current.length - 1)
                    current.append(line)
                }
                hasLine && (line.startsWith(" ") || line.startsWith("\t")) -> current.append(line, 1, line.length)
                else -> {
                    if (hasLine) yield(current.toString())
                    current.setLength(0)
                    current.append(line)
                    hasLine = true
                    isQuotedPrintable = line.substringBefore(':').contains("QUOTED-PRINTABLE", ignoreCase = true)
                }
            }
        }
        if (hasLine) yield(current.toString())
    }

    /** Erster Doppelpunkt außerhalb von Anführungszeichen (Parameter dürfen selbst einen enthalten). */
    private fun indexOfValueSeparator(line: String): Int {
        var isQuoted = false
        line.forEachIndexed { index, ch ->
            if (ch == '"') isQuoted = !isQuoted
            if (ch == ':' && !isQuoted) return index
        }
        return -1
    }

    private fun escape(input: String): String = input
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")

    private fun unescape(input: String): String = splitUnescaped(input, separator = null).single()

    /** Zerlegt Werte wie "Nachname;Vorname" an nicht maskierten Semikolons. */
    private fun splitStructured(input: String): List<String> = splitUnescaped(input, separator = ';')

    private fun splitUnescaped(input: String, separator: Char?): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val next = input.getOrNull(i + 1)
            when {
                ch == '\\' && (next == 'n' || next == 'N') -> { current.append('\n'); i++ }
                ch == '\\' && next != null && next in "\\;,:" -> { current.append(next); i++ }
                ch == separator -> { parts += current.toString().trim(); current.setLength(0) }
                else -> current.append(ch)
            }
            i++
        }
        parts += current.toString().trim()
        return parts
    }

    private fun decodeQuotedPrintable(input: String): String {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val hex = if (input[i] == '=' && i + 2 < input.length) {
                input.substring(i + 1, i + 3).toIntOrNull(16)
            } else {
                null
            }
            if (hex != null) {
                bytes.write(hex)
                i += 3
            } else {
                bytes.write(input[i].toString().toByteArray(StandardCharsets.UTF_8))
                i++
            }
        }
        return String(bytes.toByteArray(), StandardCharsets.UTF_8)
    }
}
