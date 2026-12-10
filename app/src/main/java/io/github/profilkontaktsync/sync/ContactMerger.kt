package io.github.profilkontaktsync.sync

import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.MergePlan
import io.github.profilkontaktsync.model.SyncContact

object ContactMerger {

    fun buildMergePlan(
        sourceLabel: String,
        incomingContacts: List<SyncContact>,
        existingContacts: List<LocalContactRecord>
    ): MergePlan {
        val byPhoneKey = HashMap<String, LocalContactRecord>()
        val byNameKey = HashMap<String, LocalContactRecord>()

        for (record in existingContacts) {
            val nameKey = normalizeName(record.contact.displayName)
            if (nameKey.isNotBlank()) {
                byNameKey.putIfAbsent(nameKey, record)
            }
            for (phone in record.contact.phones) {
                val key = phoneMatchKey(phone.number)
                if (key.isNotBlank()) {
                    byPhoneKey.putIfAbsent(key, record)
                }
            }
        }

        val items = mutableListOf<MergeItem>()
        val seenIncomingKeys = HashSet<String>()

        incomingContacts.forEachIndexed { index, incoming ->
            val incomingPhoneKeys = incoming.phones.mapNotNull {
                phoneMatchKey(it.number).takeIf { k -> k.isNotBlank() }
            }
            val incomingNameKey = normalizeName(incoming.displayName)

            // Duplikate innerhalb der eingehenden Liste abfangen
            val dedupSignature = incomingNameKey + "|" + incomingPhoneKeys.sorted().joinToString(",")
            if (!seenIncomingKeys.add(dedupSignature)) return@forEachIndexed

            // 1. Primär-Match über Telefonnummer (zuverlässigster Schlüssel)
            val matchedByPhone = incomingPhoneKeys.firstNotNullOfOrNull { byPhoneKey[it] }
            // 2. Fallback-Match über exakten normalisierten Namen
            val matched = matchedByPhone ?: incomingNameKey.takeIf { it.isNotBlank() }?.let { byNameKey[it] }

            if (matched == null) {
                items.add(
                    MergeItem(
                        id = "new_$index",
                        incoming = incoming,
                        existing = null,
                        action = MergeAction.CREATE_NEW,
                        addedPhones = incoming.phones,
                        addedEmails = incoming.emails,
                        addedOrganization = incoming.organization.takeIf { it.isNotBlank() },
                        addedNote = incoming.note.takeIf { it.isNotBlank() },
                        selected = true
                    )
                )
            } else {
                val existingPhoneKeys = matched.contact.phones.map { phoneMatchKey(it.number) }.toSet()
                val existingEmails = matched.contact.emails.map { it.address.trim().lowercase() }.toSet()

                val missingPhones = incoming.phones.filter {
                    val key = phoneMatchKey(it.number)
                    key.isNotBlank() && key !in existingPhoneKeys
                }
                val missingEmails = incoming.emails.filter {
                    val addr = it.address.trim().lowercase()
                    addr.isNotBlank() && addr !in existingEmails
                }
                val missingOrg = incoming.organization.takeIf {
                    it.isNotBlank() && matched.contact.organization.isBlank()
                }
                val missingNote = incoming.note.takeIf {
                    it.isNotBlank() && matched.contact.note.isBlank()
                }

                val hasUpdates = missingPhones.isNotEmpty() ||
                    missingEmails.isNotEmpty() ||
                    missingOrg != null ||
                    missingNote != null

                items.add(
                    MergeItem(
                        id = "upd_${matched.contactId}_$index",
                        incoming = incoming,
                        existing = matched,
                        action = if (hasUpdates) MergeAction.UPDATE_EXISTING else MergeAction.SKIP_IDENTICAL,
                        addedPhones = missingPhones,
                        addedEmails = missingEmails,
                        addedOrganization = missingOrg,
                        addedNote = missingNote,
                        selected = hasUpdates
                    )
                )
            }
        }

        // Neu -> Ergänzen -> Identisch sortieren für klare Übersicht
        val sorted = items.sortedBy {
            when (it.action) {
                MergeAction.CREATE_NEW -> 0
                MergeAction.UPDATE_EXISTING -> 1
                MergeAction.SKIP_IDENTICAL -> 2
            }
        }
        return MergePlan(sourceLabel = sourceLabel, items = sorted)
    }

    fun normalizeName(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * Erzeugt einen robusten Vergleichsschlüssel für Telefonnummern, sodass z. B.
     * "+49 170 1234567", "00491701234567" und "0170-1234567" als derselbe Kontakt erkannt werden.
     */
    fun phoneMatchKey(rawNumber: String): String {
        val digitsOnly = rawNumber.filter { it.isDigit() }
        if (digitsOnly.isEmpty()) return ""
        val withoutIntlPrefix = when {
            digitsOnly.startsWith("00") -> digitsOnly.drop(2)
            else -> digitsOnly
        }
        return if (withoutIntlPrefix.length >= 9) {
            withoutIntlPrefix.takeLast(9)
        } else {
            withoutIntlPrefix
        }
    }
}
