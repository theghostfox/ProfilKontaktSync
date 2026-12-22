package io.github.profilkontaktsync.model

import kotlinx.serialization.Serializable

@Serializable
data class PhoneEntry(
    val number: String,
    val type: Int = 2, // ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
    val label: String? = null
)

@Serializable
data class EmailEntry(
    val address: String,
    val type: Int = 1, // ContactsContract.CommonDataKinds.Email.TYPE_HOME
    val label: String? = null
)

@Serializable
data class PostalEntry(
    val street: String = "",
    val city: String = "",
    val region: String = "",
    val postcode: String = "",
    val country: String = "",
    val type: Int = 1, // ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME
    val label: String? = null
) {
    val isBlank: Boolean
        get() = listOf(street, city, region, postcode, country).all { it.isBlank() }
}

@Serializable
data class SyncContact(
    val displayName: String,
    val givenName: String = "",
    val familyName: String = "",
    val phones: List<PhoneEntry> = emptyList(),
    val emails: List<EmailEntry> = emptyList(),
    val organization: String = "",
    val title: String = "",
    val note: String = "",
    val addresses: List<PostalEntry> = emptyList(),
    /** "JJJJ-MM-TT" oder ohne Jahr "--MM-TT". */
    val birthday: String = "",
    /** Bilddatei als Base64; wird erst beim Exportieren geladen, da Fotos viel Speicher brauchen. */
    val photoBase64: String? = null
)

data class LocalContactRecord(
    val contactId: Long,
    /** Teil des Kontakts, in den geschrieben werden darf; null, wenn er z. B. nur aus WhatsApp stammt. */
    val writableRawContactId: Long?,
    /** Beliebiger Teil des Kontakts, um einen neuen Eintrag damit zu verknüpfen. */
    val anyRawContactId: Long,
    val hasPhoto: Boolean,
    val contact: SyncContact
)

@Serializable
data class SyncPayload(
    val version: Int = 1,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val sourceProfile: String = "Unbekannt",
    val contacts: List<SyncContact> = emptyList()
)

/** Reihenfolge entspricht der Sortierung in der Vorschau. */
enum class MergeAction {
    CREATE_NEW,
    UPDATE_EXISTING,
    SKIP_IDENTICAL
}

data class MergeItem(
    val id: String,
    val incoming: SyncContact,
    val existing: LocalContactRecord? = null,
    val action: MergeAction,
    val addedPhones: List<PhoneEntry> = emptyList(),
    val addedEmails: List<EmailEntry> = emptyList(),
    val addedAddresses: List<PostalEntry> = emptyList(),
    val addedOrganization: String? = null,
    val addedNote: String? = null,
    val addedBirthday: String? = null,
    val addedPhotoBase64: String? = null,
    /** Hinweis, warum dieser Eintrag geprüft werden sollte. */
    val hint: String? = null,
    val selected: Boolean = action != MergeAction.SKIP_IDENTICAL
)

data class MergePlan(
    val sourceLabel: String,
    val items: List<MergeItem>
) {
    val newCount: Int get() = items.count { it.action == MergeAction.CREATE_NEW }
    val updateCount: Int get() = items.count { it.action == MergeAction.UPDATE_EXISTING }
    val skipCount: Int get() = items.count { it.action == MergeAction.SKIP_IDENTICAL }
    val selectedCount: Int get() = items.count { it.selected && it.action != MergeAction.SKIP_IDENTICAL }
}

data class ApplyResult(
    val created: Int,
    val updated: Int,
    val failed: Int
)
