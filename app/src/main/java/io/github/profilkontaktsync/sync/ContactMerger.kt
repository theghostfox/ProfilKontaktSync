package io.github.profilkontaktsync.sync

import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.MergePlan
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.PostalEntry
import io.github.profilkontaktsync.model.SyncContact

object ContactMerger {

    private class IndexedRecord(val record: LocalContactRecord) {
        val nameKey = normalizeName(record.contact.displayName)
        val phones = record.contact.phones.map { PhoneNumberForms.of(it.number) }.filterNot { it.isEmpty }
    }

    /** Ergebnis der Zuordnung: Zielkontakt (oder null = neu), Hinweis für die Vorschau und Vorauswahl. */
    private class Match(val target: LocalContactRecord?, val hint: String? = null, val preselect: Boolean = true)

    fun buildMergePlan(
        sourceLabel: String,
        incomingContacts: List<SyncContact>,
        existingContacts: List<LocalContactRecord>
    ): MergePlan {
        val index = ExistingIndex(existingContacts.map(::IndexedRecord))
        val items = mutableListOf<MergeItem>()
        val seenIncomingKeys = HashSet<String>()

        incomingContacts.forEachIndexed { position, rawIncoming ->
            // Dieselbe Nummer steht oft doppelt im Kontakt ("+49 170 …" und "0170 …")
            val incoming = rawIncoming.copy(phones = distinctPhones(rawIncoming.phones))
            val phoneForms = incoming.phones.map { PhoneNumberForms.of(it.number) }.filterNot { it.isEmpty }
            val nameKey = normalizeName(incoming.displayName)

            // Duplikate innerhalb der eingehenden Liste abfangen
            val signature = nameKey + "|" + phoneForms.map { it.signature }.sorted().joinToString(",")
            if (!seenIncomingKeys.add(signature)) return@forEachIndexed

            val match = findMatch(nameKey, phoneForms, index)
            items += if (match.target == null) {
                MergeItem(
                    id = "new_$position",
                    incoming = incoming,
                    action = MergeAction.CREATE_NEW,
                    hint = match.hint,
                    selected = match.preselect
                )
            } else {
                buildUpdateItem("upd_${match.target.contactId}_$position", incoming, match.target, match)
            }
        }

        // Neu -> Ergänzen -> Identisch sortieren für klare Übersicht
        return MergePlan(sourceLabel = sourceLabel, items = items.sortedBy { it.action.ordinal })
    }

    private class ExistingIndex(private val records: List<IndexedRecord>) {
        private val byName = records.groupBy { it.nameKey }
        private val byPhoneKey = HashMap<String, MutableList<IndexedRecord>>().apply {
            for (record in records) {
                record.phones.flatMap { it.indexKeys }.forEach { getOrPut(it) { mutableListOf() }.add(record) }
            }
        }

        fun withName(nameKey: String): List<IndexedRecord> =
            if (nameKey.isBlank()) emptyList() else byName[nameKey].orEmpty()

        fun sharingPhone(forms: List<PhoneNumberForms>): List<IndexedRecord> = forms
            .flatMap { form ->
                form.indexKeys
                    .flatMap { byPhoneKey[it].orEmpty() }
                    .filter { record -> record.phones.any(form::matches) }
            }
            .distinct()
    }

    private fun findMatch(nameKey: String, phones: List<PhoneNumberForms>, index: ExistingIndex): Match {
        val sameName = index.withName(nameKey)
        val samePhone = index.sharingPhone(phones)

        // 1. Name und Nummer stimmen: eindeutig, auch wenn sich mehrere Personen einen Festnetzanschluss teilen
        samePhone.firstOrNull { it.nameKey == nameKey }?.let { return Match(it.record) }

        // 2. Gleicher Name, aber keine gemeinsame Nummer
        if (sameName.isNotEmpty()) {
            val target = sameName.first()
            val isCertain = phones.isEmpty() || target.phones.isEmpty() ||
                (sameName.size == 1 && nameKey.contains(' '))
            return if (isCertain) {
                Match(target.record)
            } else {
                Match(target.record, hint = "Nur der Name ist gleich – bitte prüfen", preselect = false)
            }
        }

        // 3. Gleiche Nummer, ähnlicher Name ("Max" / "Max Mustermann")
        samePhone.firstOrNull { namesAreCompatible(it.nameKey, nameKey) }?.let { return Match(it.record) }

        // 4. Gleiche Nummer, anderer Name: nie automatisch vermischen (z. B. Mama und Papa mit einem Festnetz)
        samePhone.firstOrNull()?.let { other ->
            val hasOwnNumber = phones.any { form -> other.phones.none(form::matches) }
            return Match(
                target = null,
                hint = "Teilt sich eine Nummer mit „${other.record.contact.displayName}“",
                preselect = hasOwnNumber
            )
        }

        return Match(null)
    }

    private fun buildUpdateItem(
        id: String,
        incoming: SyncContact,
        target: LocalContactRecord,
        match: Match
    ): MergeItem {
        val existing = target.contact
        val existingPhones = existing.phones.map { PhoneNumberForms.of(it.number) }
        val existingEmails = existing.emails.map { it.address.trim().lowercase() }.toSet()
        val existingAddresses = existing.addresses.map(::addressKey)

        val missingPhones = incoming.phones.filter { phone ->
            val form = PhoneNumberForms.of(phone.number)
            !form.isEmpty && existingPhones.none(form::matches)
        }
        val missingEmails = incoming.emails.filter {
            val address = it.address.trim().lowercase()
            address.isNotBlank() && address !in existingEmails
        }
        val missingAddresses = incoming.addresses.filter { address ->
            val key = addressKey(address)
            key.isNotBlank() && key !in existingAddresses
        }
        val missingOrg = incoming.organization.takeIf { it.isNotBlank() && existing.organization.isBlank() }
        val missingNote = incoming.note.takeIf { it.isNotBlank() && existing.note.isBlank() }
        val missingBirthday = incoming.birthday.takeIf { it.isNotBlank() && existing.birthday.isBlank() }
        val missingPhoto = incoming.photoBase64.takeIf { !it.isNullOrBlank() && !target.hasPhoto }

        val hasUpdates = missingPhones.isNotEmpty() || missingEmails.isNotEmpty() ||
            missingAddresses.isNotEmpty() || missingOrg != null || missingNote != null ||
            missingBirthday != null || missingPhoto != null

        return MergeItem(
            id = id,
            incoming = incoming,
            existing = target,
            action = if (hasUpdates) MergeAction.UPDATE_EXISTING else MergeAction.SKIP_IDENTICAL,
            addedPhones = missingPhones,
            addedEmails = missingEmails,
            addedAddresses = missingAddresses,
            addedOrganization = missingOrg,
            addedNote = missingNote,
            addedBirthday = missingBirthday,
            addedPhotoBase64 = missingPhoto,
            hint = match.hint,
            selected = hasUpdates && match.preselect
        )
    }

    private fun distinctPhones(phones: List<PhoneEntry>): List<PhoneEntry> {
        val kept = mutableListOf<Pair<PhoneEntry, PhoneNumberForms>>()
        for (phone in phones) {
            val form = PhoneNumberForms.of(phone.number)
            if (form.isEmpty || kept.none { it.second.matches(form) }) kept += phone to form
        }
        return kept.map { it.first }
    }

    fun normalizeName(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * Gleiche Person, wenn ein Name fehlt, nur aus einer Nummer besteht oder im anderen ganz enthalten ist.
     * Ein gemeinsamer Nachname allein reicht nicht: „Mama Müller“ und „Papa Müller“ bleiben getrennt.
     */
    private fun namesAreCompatible(a: String, b: String): Boolean {
        val tokensA = nameTokens(a)
        val tokensB = nameTokens(b)
        return tokensB.containsAll(tokensA) || tokensA.containsAll(tokensB)
    }

    private fun nameTokens(nameKey: String): Set<String> =
        nameKey.split(Regex("[^\\p{L}]+")).filter { it.length >= 2 }.toSet()

    private fun addressKey(address: PostalEntry): String =
        listOf(address.street, address.postcode, address.city)
            .joinToString("")
            .lowercase()
            .filter { it.isLetterOrDigit() }
}
