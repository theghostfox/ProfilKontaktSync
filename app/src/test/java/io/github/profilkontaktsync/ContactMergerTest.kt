package io.github.profilkontaktsync

import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.PostalEntry
import io.github.profilkontaktsync.model.SyncContact
import io.github.profilkontaktsync.sync.ContactMerger
import io.github.profilkontaktsync.sync.PhoneNumberForms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactMergerTest {

    private fun contact(name: String, vararg numbers: String) =
        SyncContact(name, phones = numbers.map { PhoneEntry(it) })

    private fun merge(incoming: List<SyncContact>, existing: List<SyncContact>, hasPhoto: Boolean = false): Map<String, MergeItem> {
        val records = existing.mapIndexed { i, c -> LocalContactRecord(i + 1L, i + 1L, i + 1L, hasPhoto, c) }
        return ContactMerger.buildMergePlan("Test", incoming, records).items.associateBy { it.incoming.displayName }
    }

    private fun same(a: String, b: String) = PhoneNumberForms.of(a).matches(PhoneNumberForms.of(b))

    private val mama = contact("Mama", "0641 1234567", "0170 1111111")
    private val papa = contact("Papa", "0641 1234567", "0171 2222222")

    @Test
    fun `people sharing a landline are never mixed up`() {
        val bothKnown = merge(listOf(mama, papa), listOf(mama, papa))
        assertTrue(bothKnown.values.all { it.action == MergeAction.SKIP_IDENTICAL })
        assertEquals("Papa", bothKnown.getValue("Papa").existing?.contact?.displayName)

        val onlyMama = merge(listOf(papa), listOf(mama)).getValue("Papa")
        assertEquals(MergeAction.CREATE_NEW, onlyMama.action)
        assertTrue(onlyMama.selected)
        assertTrue(onlyMama.hint!!.contains("Mama"))
    }

    @Test
    fun `shared surname and landline is not enough for a match`() {
        val item = merge(
            listOf(contact("Papa Müller", "0641 1234567", "0171 2222222")),
            listOf(contact("Mama Müller", "+49 641 1234567"))
        ).getValue("Papa Müller")
        assertEquals(MergeAction.CREATE_NEW, item.action)
    }

    @Test
    fun `same number with a completely different name is left to the user`() {
        val item = merge(listOf(contact("Schatz", "0170 1234567")), listOf(contact("Anna Weber", "0170 1234567")))
            .getValue("Schatz")
        assertEquals(MergeAction.CREATE_NEW, item.action)
        assertFalse(item.selected)
    }

    @Test
    fun `short form of a name matches via number`() {
        val item = merge(listOf(contact("Max", "+49 170 1234567", "0641 999")), listOf(contact("Max Mustermann", "0170 1234567")))
            .getValue("Max")
        assertEquals(MergeAction.UPDATE_EXISTING, item.action)
        assertEquals(listOf("0641 999"), item.addedPhones.map { it.number })
    }

    @Test
    fun `first name only without shared number is not preselected`() {
        val peter = merge(listOf(contact("Peter", "0171 9999999")), listOf(contact("Peter", "0172 8888888"))).getValue("Peter")
        assertFalse(peter.selected)
        val full = merge(listOf(contact("Peter Lang", "0171 9999999")), listOf(contact("Peter Lang", "0172 8888888")))
            .getValue("Peter Lang")
        assertTrue(full.selected)
    }

    @Test
    fun `duplicates inside the incoming data are removed`() {
        val anna = merge(listOf(contact("Anna", "+49 170 1234567", "0170 1234567"), contact("Anna", "0170-1234567")), emptyList())
        assertEquals(1, anna.size)
        assertEquals(1, anna.getValue("Anna").incoming.phones.size)
    }

    @Test
    fun `missing details are added but existing ones never replaced`() {
        val incoming = contact("Eva Berg", "0170 1").copy(
            addresses = listOf(PostalEntry(street = "Hauptstr. 1", postcode = "35390", city = "Gießen")),
            birthday = "1990-05-01",
            photoBase64 = "AAAA"
        )
        val added = merge(listOf(incoming), listOf(contact("Eva Berg", "0170 1"))).getValue("Eva Berg")
        assertEquals(1, added.addedAddresses.size)
        assertEquals("1990-05-01", added.addedBirthday)
        assertEquals("AAAA", added.addedPhotoBase64)

        val complete = merge(
            listOf(incoming),
            listOf(incoming.copy(addresses = listOf(PostalEntry(street = "Hauptstr. 1", postcode = "35390", city = "Gießen", country = "DE")), photoBase64 = null)),
            hasPhoto = true
        ).getValue("Eva Berg")
        assertEquals(MergeAction.SKIP_IDENTICAL, complete.action)
        assertNull(complete.addedPhotoBase64)
    }

    @Test
    fun `phone notations match regardless of length`() {
        assertTrue(same("+49 170 1234567", "0170-1234567"))
        assertTrue(same("+49 641 12345", "0641 12345"))
        assertTrue(same("0049 69 123456", "069 123456"))
        assertTrue(same("+49 (0)6151 1234", "06151 1234"))
        assertTrue(same("+49 (0)170 1234567", "+491701234567"))
        assertTrue(same("491701234567", "+49 170 1234567"))
        assertTrue(same("1701234567", "0170 1234567"))
        assertTrue(same("+43 664 1234567", "0664 1234567"))
        assertTrue(same("+353 85 1234567", "085 1234567"))
    }

    @Test
    fun `different numbers do not match`() {
        assertFalse(same("+49 664 1234567", "+43 664 1234567"))
        assertFalse(same("0641 12345", "06411 2346"))
        assertFalse(same("110", "0110"))
        assertFalse(same("12345", "0641 12345"))
        assertFalse(same("", ""))
        assertFalse(same("*100#", "100"))
    }
}
