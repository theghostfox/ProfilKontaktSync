package io.github.profilkontaktsync

import io.github.profilkontaktsync.data.VCardCodec
import io.github.profilkontaktsync.model.EmailEntry
import io.github.profilkontaktsync.model.PhoneEntry
import io.github.profilkontaktsync.model.PostalEntry
import io.github.profilkontaktsync.model.SyncContact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VCardCodecTest {

    private fun decodeOne(vararg lines: String) =
        VCardCodec.decode((listOf("BEGIN:VCARD") + lines + "END:VCARD").joinToString("\r\n")).single()

    @Test
    fun `backup keeps every supported field`() {
        val contacts = listOf(
            SyncContact(
                displayName = "Dr. Eva Berg-Süß",
                givenName = "Eva",
                familyName = "Berg;Süß",
                phones = listOf(
                    PhoneEntry("+49 170 1234567", 2),
                    PhoneEntry("0641 12345", 0, "Ferienhaus; Küche"),
                    PhoneEntry("0641 1", 7),
                    PhoneEntry("0641 2", 4),
                    PhoneEntry("0641 3", 17)
                ),
                emails = listOf(EmailEntry("eva@example.org", 1), EmailEntry("e@example.org", 0, "Verein")),
                organization = "A; B, C",
                title = "Ärztin",
                note = "Pfad C:\\neu\nZeile 2, mit; Zeichen",
                addresses = listOf(PostalEntry("Hauptstr. 1\nHinterhaus", "Gießen", "Hessen", "35390", "Deutschland", 1)),
                birthday = "--05-01",
                photoBase64 = "QUJD".repeat(20_000)
            ),
            SyncContact("Zweiter", phones = listOf(PhoneEntry("110")))
        )
        assertEquals(contacts, VCardCodec.decode(VCardCodec.encode(contacts)))
    }

    @Test
    fun `vCard 4 phone uri and data photo`() {
        val c = decodeOne(
            "VERSION:4.0", "FN:V4",
            "TEL;VALUE=uri;TYPE=\"voice,cell\":tel:+49-170-1234567",
            "BDAY:19900501", "PHOTO:data:image/jpeg;base64,QUJD"
        )
        assertEquals(PhoneEntry("+49-170-1234567", 2), c.phones.single())
        assertEquals("1990-05-01", c.birthday)
        assertEquals("QUJD", c.photoBase64)
    }

    @Test
    fun `vCard 2_1 with quoted printable, soft breaks and base64 photo`() {
        val c = decodeOne(
            "VERSION:2.1",
            "N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:M=C3=BCller;J=C3=B6rg;;;",
            "FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:J=C3=B6rg =", "M=C3=BCller",
            "TEL;CELL:01701234567",
            "PHOTO;ENCODING=BASE64;JPEG:QUJD", " REVG", ""
        )
        assertEquals("Jörg Müller", c.displayName)
        assertEquals("Müller", c.familyName)
        assertEquals("Jörg", c.givenName)
        assertEquals("QUJDREVG", c.photoBase64)
    }

    @Test
    fun `iOS standard labels are unwrapped and remote photos ignored`() {
        val c = decodeOne(
            "FN:iOS", "item1.TEL:0170 1", "item1.X-ABLabel:_\$!<Other>!\$_",
            "PHOTO;VALUE=URI:https://example.org/x.jpg"
        )
        assertEquals("Other", c.phones.single().label)
        assertEquals(null, c.photoBase64)
    }

    @Test
    fun `contacts without any usable data are skipped`() {
        assertTrue(VCardCodec.decode("BEGIN:VCARD\nVERSION:3.0\nN:;;;;\nEND:VCARD\n").isEmpty())
    }
}
