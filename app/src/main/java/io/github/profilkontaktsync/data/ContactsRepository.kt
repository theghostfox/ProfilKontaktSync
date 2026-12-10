package io.github.profilkontaktsync.data

import android.content.ContentProviderOperation
import android.content.Context
import android.provider.ContactsContract
import io.github.profilkontaktsync.model.ApplyResult
import io.github.profilkontaktsync.model.EmailEntry
import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.SyncContact

class ContactsRepository(private val context: Context) {

    fun loadAllLocalContacts(): List<LocalContactRecord> {
        val resolver = context.contentResolver
        val builders = linkedMapOf<Long, MutableContactBuilder>()

        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.Data.RAW_CONTACT_ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DISPLAY_NAME_PRIMARY,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4
        )

        val cursor = resolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.Data.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC"
        ) ?: return emptyList()

        cursor.use { c ->
            val idxContactId = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
            val idxRawId = c.getColumnIndexOrThrow(ContactsContract.Data.RAW_CONTACT_ID)
            val idxMime = c.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
            val idxDisplay = c.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
            val idxData1 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
            val idxData2 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA2)
            val idxData3 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA3)
            val idxData4 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA4)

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
                    MutableContactBuilder(contactId, rawContactId)
                }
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
                            updateExistingContact(target.rawContactId, item)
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

    private fun insertNewContact(contact: SyncContact) {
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

        context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    private fun updateExistingContact(rawContactId: Long, item: MergeItem) {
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

        if (ops.isNotEmpty()) {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        }
    }

    private class MutableContactBuilder(
        val contactId: Long,
        val rawContactId: Long
    ) {
        var displayName: String = ""
        var givenName: String = ""
        var familyName: String = ""
        val phones = mutableListOf<PhoneEntry>()
        val emails = mutableListOf<EmailEntry>()
        var organization: String = ""
        var title: String = ""
        var note: String = ""

        fun build(): LocalContactRecord = LocalContactRecord(
            contactId = contactId,
            rawContactId = rawContactId,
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
                note = note
            )
        )
    }
}
