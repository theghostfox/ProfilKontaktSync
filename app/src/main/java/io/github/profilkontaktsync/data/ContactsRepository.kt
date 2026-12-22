package io.github.profilkontaktsync.data

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.util.Base64
import io.github.profilkontaktsync.model.ApplyResult
import io.github.profilkontaktsync.model.EmailEntry
import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.PostalEntry
import io.github.profilkontaktsync.model.SyncContact
import java.io.ByteArrayOutputStream

class ContactsRepository(private val context: Context) {

    fun loadAllLocalContacts(): List<LocalContactRecord> {
        val resolver = context.contentResolver
        val writableRawContacts = loadWritableRawContacts()
        val builders = linkedMapOf<Long, MutableContactBuilder>()

        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.RAW_CONTACT_ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DISPLAY_NAME_PRIMARY,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4,
            StructuredPostal.CITY,
            StructuredPostal.REGION,
            StructuredPostal.POSTCODE,
            StructuredPostal.COUNTRY,
            ContactsContract.Data.PHOTO_ID
        )

        val cursor = resolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.Data.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC"
        ) ?: error("Kontakte konnten nicht gelesen werden.")

        cursor.use { c ->
            val idxContactId = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
            val idxRawId = c.getColumnIndexOrThrow(ContactsContract.Data.RAW_CONTACT_ID)
            val idxMime = c.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
            val idxDisplay = c.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
            val idxData1 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
            val idxData2 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA2)
            val idxData3 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA3)
            val idxData4 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA4)
            val idxCity = c.getColumnIndexOrThrow(StructuredPostal.CITY)
            val idxRegion = c.getColumnIndexOrThrow(StructuredPostal.REGION)
            val idxPostcode = c.getColumnIndexOrThrow(StructuredPostal.POSTCODE)
            val idxCountry = c.getColumnIndexOrThrow(StructuredPostal.COUNTRY)
            val idxPhotoId = c.getColumnIndexOrThrow(ContactsContract.Data.PHOTO_ID)

            while (c.moveToNext()) {
                val contactId = c.getLong(idxContactId)
                val rawContactId = c.getLong(idxRawId)
                val mime = c.getString(idxMime) ?: continue
                val displayName = c.getString(idxDisplay)?.trim().orEmpty()
                val data1 = c.getString(idxData1)?.trim().orEmpty()
                val data2 = c.getString(idxData2)?.trim().orEmpty()
                val data3 = c.getString(idxData3)?.trim().orEmpty()
                val data4 = c.getString(idxData4)?.trim().orEmpty()

                val builder = builders.getOrPut(contactId) {
                    MutableContactBuilder(contactId, writableRawContacts[contactId], rawContactId)
                }
                if (!c.isNull(idxPhotoId)) builder.hasPhoto = true
                if (builder.displayName.isBlank() && displayName.isNotBlank()) {
                    builder.displayName = displayName
                }

                when (mime) {
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {
                        if (data1.isNotBlank() && builder.displayName.isBlank()) {
                            builder.displayName = data1
                        }
                        if (data2.isNotBlank() && builder.givenName.isBlank()) {
                            builder.givenName = data2
                        }
                        if (data3.isNotBlank() && builder.familyName.isBlank()) {
                            builder.familyName = data3
                        }
                    }

                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                        if (data1.isNotBlank()) {
                            val type = data2.toIntOrNull()
                                ?: ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                            val label = if (type == ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM) {
                                data3.ifBlank { null }
                            } else {
                                null
                            }
                            if (builder.phones.none { it.number == data1 }) {
                                builder.phones.add(PhoneEntry(number = data1, type = type, label = label))
                            }
                        }
                    }

                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> {
                        if (data1.isNotBlank()) {
                            val type = data2.toIntOrNull()
                                ?: ContactsContract.CommonDataKinds.Email.TYPE_HOME
                            val label = if (type == ContactsContract.CommonDataKinds.Email.TYPE_CUSTOM) {
                                data3.ifBlank { null }
                            } else {
                                null
                            }
                            if (builder.emails.none { it.address.equals(data1, ignoreCase = true) }) {
                                builder.emails.add(EmailEntry(address = data1, type = type, label = label))
                            }
                        }
                    }

                    StructuredPostal.CONTENT_ITEM_TYPE -> {
                        val type = data2.toIntOrNull() ?: StructuredPostal.TYPE_HOME
                        val address = PostalEntry(
                            street = data4,
                            city = c.getString(idxCity)?.trim().orEmpty(),
                            region = c.getString(idxRegion)?.trim().orEmpty(),
                            postcode = c.getString(idxPostcode)?.trim().orEmpty(),
                            country = c.getString(idxCountry)?.trim().orEmpty(),
                            type = type,
                            label = data3.takeIf { type == StructuredPostal.TYPE_CUSTOM && it.isNotBlank() }
                        ).let {
                            // Manche Apps speichern nur die zusammengesetzte Anschrift
                            if (it.isBlank) it.copy(street = data1) else it
                        }
                        if (!address.isBlank && address !in builder.addresses) builder.addresses.add(address)
                    }

                    Event.CONTENT_ITEM_TYPE -> {
                        if (data2.toIntOrNull() == Event.TYPE_BIRTHDAY && builder.birthday.isBlank()) {
                            builder.birthday = data1
                        }
                    }

                    ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> {
                        if (data1.isNotBlank() && builder.organization.isBlank()) {
                            builder.organization = data1
                        }
                        if (data4.isNotBlank() && builder.title.isBlank()) {
                            builder.title = data4
                        }
                    }

                    ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
                        if (data1.isNotBlank() && builder.note.isBlank()) {
                            builder.note = data1
                        }
                    }
                }
            }
        }

        return builders.values
            .filter {
                it.displayName.isNotBlank() || it.phones.isNotEmpty() || it.emails.isNotEmpty()
            }
            .map { it.build() }
    }

    /**
     * Ordnet jedem Kontakt den Teil zu, der ergänzt werden darf. Ein Kontakt besteht oft aus mehreren Teilen
     * (Telefonbuch, WhatsApp, Signal …). Was in den Teil eines Messengers geschrieben wird, ist in der
     * Kontakte-App nicht bearbeitbar und verschwindet beim nächsten Abgleich dieses Messengers.
     */
    private fun loadWritableRawContacts(): Map<Long, Long> {
        val readOnlyAccountTypes = ContentResolver.getSyncAdapterTypes()
            .filter { it.authority == ContactsContract.AUTHORITY && !it.supportsUploading() }
            .map { it.accountType }
            .toSet()
        val result = HashMap<Long, Long>()
        val contactsWithLocalPart = HashSet<Long>()

        context.contentResolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(
                ContactsContract.RawContacts._ID,
                ContactsContract.RawContacts.CONTACT_ID,
                ContactsContract.RawContacts.ACCOUNT_TYPE
            ),
            "${ContactsContract.RawContacts.DELETED} = 0",
            null,
            ContactsContract.RawContacts._ID
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.isNull(1)) continue
                val rawContactId = c.getLong(0)
                val contactId = c.getLong(1)
                val accountType: String? = c.getString(2)
                val isMessenger = accountType != null &&
                    MESSENGER_ACCOUNT_PREFIXES.any { accountType.startsWith(it) }
                if (isMessenger || accountType in readOnlyAccountTypes) continue

                // Lokales Gerätekonto bevorzugen, sonst den ältesten beschreibbaren Teil nehmen
                if (accountType == null && contactsWithLocalPart.add(contactId)) {
                    result[contactId] = rawContactId
                } else {
                    result.putIfAbsent(contactId, rawContactId)
                }
            }
        }
        return result
    }

    /** Lädt das Foto nach. Getrennt von [loadAllLocalContacts], weil die Liste sonst zu viel Speicher bräuchte. */
    fun withPhoto(record: LocalContactRecord): SyncContact {
        if (!record.hasPhoto) return record.contact
        val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, record.contactId)
        val bytes = runCatching {
            ContactsContract.Contacts
                .openContactPhotoInputStream(context.contentResolver, contactUri, /* preferHighres = */ true)
                ?.use { it.readBytes() }
        }.getOrNull()
        val photo = bytes?.let(::shrinkPhoto) ?: return record.contact
        return record.contact.copy(photoBase64 = Base64.encodeToString(photo, Base64.NO_WRAP))
    }

    private fun decodePhoto(base64: String?): ByteArray? {
        if (base64.isNullOrBlank()) return null
        return runCatching { shrinkPhoto(Base64.decode(base64, Base64.DEFAULT)) }.getOrNull()
    }

    /** Verkleinert auf [MAX_PHOTO_PX]; null, wenn die Daten kein lesbares Bild sind. */
    private fun shrinkPhoto(bytes: ByteArray): ByteArray? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val longestSide = maxOf(options.outWidth, options.outHeight)
        if (longestSide <= 0) return null

        options.inJustDecodeBounds = false
        options.inSampleSize = Integer.highestOneBit((longestSide / MAX_PHOTO_PX).coerceAtLeast(1))
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scale = MAX_PHOTO_PX.toFloat() / maxOf(decoded.width, decoded.height)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            decoded
        }
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }

    fun applyMergeItems(items: List<MergeItem>): ApplyResult {
        var created = 0
        var updated = 0
        var failed = 0

        for (item in items) {
            if (!item.selected || item.action == MergeAction.SKIP_IDENTICAL) continue
            try {
                when (item.action) {
                    MergeAction.CREATE_NEW -> {
                        insertNewContact(item.incoming)
                        created++
                    }

                    MergeAction.UPDATE_EXISTING -> {
                        val target = item.existing
                        if (target != null) {
                            updateExistingContact(target, item)
                            updated++
                        } else {
                            insertNewContact(item.incoming)
                            created++
                        }
                    }

                    MergeAction.SKIP_IDENTICAL -> Unit
                }
            } catch (_: Exception) {
                failed++
            }
        }

        return ApplyResult(created = created, updated = updated, failed = failed)
    }

    private fun insertNewContact(contact: SyncContact, linkToRawContactId: Long? = null) {
        val ops = ArrayList<ContentProviderOperation>()

        // Lokales Geräte-Konto (Standard auf GrapheneOS ohne Cloud-Bindung)
        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build()
        )

        val effectiveName = contact.displayName.ifBlank {
            listOf(contact.givenName, contact.familyName).filter { it.isNotBlank() }.joinToString(" ")
        }.ifBlank {
            contact.phones.firstOrNull()?.number ?: contact.emails.firstOrNull()?.address ?: "Unbekannt"
        }

        val nameBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
            .withValue(
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
            )
            .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, effectiveName)

        if (contact.givenName.isNotBlank()) {
            nameBuilder.withValue(
                ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME,
                contact.givenName
            )
        }
        if (contact.familyName.isNotBlank()) {
            nameBuilder.withValue(
                ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME,
                contact.familyName
            )
        }
        ops.add(nameBuilder.build())

        for (phone in contact.phones) {
            val phoneOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                )
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone.number)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phone.type)
            if (phone.type == ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM && !phone.label.isNullOrBlank()) {
                phoneOp.withValue(ContactsContract.CommonDataKinds.Phone.LABEL, phone.label)
            }
            ops.add(phoneOp.build())
        }

        for (email in contact.emails) {
            val emailOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE
                )
                .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email.address)
                .withValue(ContactsContract.CommonDataKinds.Email.TYPE, email.type)
            if (email.type == ContactsContract.CommonDataKinds.Email.TYPE_CUSTOM && !email.label.isNullOrBlank()) {
                emailOp.withValue(ContactsContract.CommonDataKinds.Email.LABEL, email.label)
            }
            ops.add(emailOp.build())
        }

        if (contact.organization.isNotBlank() || contact.title.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, contact.organization)
                    .withValue(ContactsContract.CommonDataKinds.Organization.TITLE, contact.title)
                    .withValue(
                        ContactsContract.CommonDataKinds.Organization.TYPE,
                        ContactsContract.CommonDataKinds.Organization.TYPE_WORK
                    )
                    .build()
            )
        }

        if (contact.note.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Note.NOTE, contact.note)
                    .build()
            )
        }

        addExtendedData(ops, contact.addresses, contact.birthday, contact.photoBase64) {
            it.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
        }

        if (linkToRawContactId != null) {
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.AggregationExceptions.CONTENT_URI)
                    .withValue(
                        ContactsContract.AggregationExceptions.TYPE,
                        ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER
                    )
                    .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, linkToRawContactId)
                    .withValueBackReference(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, 0)
                    .build()
            )
        }

        context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    /** Adresse, Geburtstag und Foto; [linkToContact] setzt den Bezug auf den neuen oder vorhandenen Eintrag. */
    private fun addExtendedData(
        ops: MutableList<ContentProviderOperation>,
        addresses: List<PostalEntry>,
        birthday: String?,
        photoBase64: String?,
        linkToContact: (ContentProviderOperation.Builder) -> ContentProviderOperation.Builder
    ) {
        fun newData(mimeType: String) =
            linkToContact(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI))
                .withValue(ContactsContract.Data.MIMETYPE, mimeType)

        for (address in addresses.filterNot { it.isBlank }) {
            val builder = newData(StructuredPostal.CONTENT_ITEM_TYPE)
                .withValue(StructuredPostal.STREET, address.street)
                .withValue(StructuredPostal.CITY, address.city)
                .withValue(StructuredPostal.REGION, address.region)
                .withValue(StructuredPostal.POSTCODE, address.postcode)
                .withValue(StructuredPostal.COUNTRY, address.country)
                .withValue(StructuredPostal.TYPE, address.type)
            if (address.type == StructuredPostal.TYPE_CUSTOM && !address.label.isNullOrBlank()) {
                builder.withValue(StructuredPostal.LABEL, address.label)
            }
            ops += builder.build()
        }
        if (!birthday.isNullOrBlank()) {
            ops += newData(Event.CONTENT_ITEM_TYPE)
                .withValue(Event.START_DATE, birthday)
                .withValue(Event.TYPE, Event.TYPE_BIRTHDAY)
                .build()
        }
        decodePhoto(photoBase64)?.let { bytes ->
            ops += newData(Photo.CONTENT_ITEM_TYPE)
                .withValue(Photo.PHOTO, bytes)
                .build()
        }
    }

    private fun updateExistingContact(target: LocalContactRecord, item: MergeItem) {
        val rawContactId = target.writableRawContactId
        if (rawContactId == null) {
            insertLinkedContact(target, item)
            return
        }
        val ops = ArrayList<ContentProviderOperation>()

        for (phone in item.addedPhones) {
            val phoneOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                )
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone.number)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phone.type)
            if (phone.type == ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM && !phone.label.isNullOrBlank()) {
                phoneOp.withValue(ContactsContract.CommonDataKinds.Phone.LABEL, phone.label)
            }
            ops.add(phoneOp.build())
        }

        for (email in item.addedEmails) {
            val emailOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE
                )
                .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email.address)
                .withValue(ContactsContract.CommonDataKinds.Email.TYPE, email.type)
            if (email.type == ContactsContract.CommonDataKinds.Email.TYPE_CUSTOM && !email.label.isNullOrBlank()) {
                emailOp.withValue(ContactsContract.CommonDataKinds.Email.LABEL, email.label)
            }
            ops.add(emailOp.build())
        }

        if (!item.addedOrganization.isNullOrBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, item.addedOrganization)
                    .withValue(ContactsContract.CommonDataKinds.Organization.TITLE, item.incoming.title)
                    .withValue(
                        ContactsContract.CommonDataKinds.Organization.TYPE,
                        ContactsContract.CommonDataKinds.Organization.TYPE_WORK
                    )
                    .build()
            )
        }

        if (!item.addedNote.isNullOrBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Note.NOTE, item.addedNote)
                    .build()
            )
        }

        addExtendedData(ops, item.addedAddresses, item.addedBirthday, item.addedPhotoBase64) {
            it.withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
        }

        if (ops.isNotEmpty()) {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        }
    }

    /** Kontakt existiert nur in einem Messenger: eigenen Eintrag anlegen und mit ihm zusammenführen. */
    private fun insertLinkedContact(target: LocalContactRecord, item: MergeItem) {
        insertNewContact(
            SyncContact(
                displayName = target.contact.displayName,
                givenName = target.contact.givenName,
                familyName = target.contact.familyName,
                phones = item.addedPhones,
                emails = item.addedEmails,
                organization = item.addedOrganization.orEmpty(),
                title = if (item.addedOrganization != null) item.incoming.title else "",
                note = item.addedNote.orEmpty(),
                addresses = item.addedAddresses,
                birthday = item.addedBirthday.orEmpty(),
                photoBase64 = item.addedPhotoBase64
            ),
            linkToRawContactId = target.anyRawContactId
        )
    }

    private class MutableContactBuilder(
        val contactId: Long,
        val writableRawContactId: Long?,
        val anyRawContactId: Long
    ) {
        var displayName: String = ""
        var givenName: String = ""
        var familyName: String = ""
        val phones = mutableListOf<PhoneEntry>()
        val emails = mutableListOf<EmailEntry>()
        var organization: String = ""
        var title: String = ""
        var note: String = ""
        val addresses = mutableListOf<PostalEntry>()
        var birthday: String = ""
        var hasPhoto: Boolean = false

        fun build(): LocalContactRecord = LocalContactRecord(
            contactId = contactId,
            writableRawContactId = writableRawContactId,
            anyRawContactId = anyRawContactId,
            hasPhoto = hasPhoto,
            contact = SyncContact(
                displayName = displayName.ifBlank {
                    listOf(givenName, familyName).filter { it.isNotBlank() }.joinToString(" ")
                },
                givenName = givenName,
                familyName = familyName,
                phones = phones.toList(),
                emails = emails.toList(),
                organization = organization,
                title = title,
                note = note,
                addresses = addresses.toList(),
                birthday = birthday
            )
        )
    }

    private companion object {
        const val MAX_PHOTO_PX = 480

        /** Messenger, deren Kontaktteile nicht dauerhaft beschreibbar sind. */
        val MESSENGER_ACCOUNT_PREFIXES = listOf(
            "com.whatsapp",
            "org.thoughtcrime.securesms",
            "org.telegram",
            "com.viber",
            "ch.threema"
        )
    }
}
