package com.yamstack.viim.parity

import com.yamstack.viim.domain.BurkinaPhoneNumber
import com.yamstack.viim.domain.EmergencyContact
import org.junit.Assert.*
import org.junit.Test

class BurkinaPhoneNumberTests {
    @Test fun normalizesSpacedE164PhoneNumber() = assertEquals("+22670000000", BurkinaPhoneNumber.normalize("+226 70 00 00 00"))
    @Test fun normalizesLocalPhoneNumber() = assertEquals("+22670000000", BurkinaPhoneNumber.normalize("70 00 00 00"))
    @Test fun normalizesInternationalPrefixPhoneNumber() = assertEquals("+22670000000", BurkinaPhoneNumber.normalize("00226 70 00 00 00"))
    @Test fun acceptsInternationalPhoneNumbers() {
        assertEquals("+2250700000000", BurkinaPhoneNumber.normalize("+2250700000000"))
        assertEquals("+15141234567", BurkinaPhoneNumber.normalize("+1 514 123 4567"))
        assertEquals("+33612345678", BurkinaPhoneNumber.normalize("+33 6 12 34 56 78"))
        assertEquals("+15141234567", BurkinaPhoneNumber.normalize("001 514 123 4567"))
    }
    @Test fun normalizesLocalCanadianPhoneNumbers() {
        assertEquals("+14185550199", BurkinaPhoneNumber.normalize("418 555 0199"))
        assertEquals("+15145550199", BurkinaPhoneNumber.normalize("1 (514) 555-0199"))
    }
    @Test fun rejectsIncompleteBurkinaPhoneNumber() = assertNull(BurkinaPhoneNumber.normalize("+2267000000"))
    @Test fun rejectsImplausibleNumbers() {
        listOf("", "1234", "+0 123 456 789", "bonjour", "+1234567890123456").forEach { assertNull(BurkinaPhoneNumber.normalize(it)) }
    }
    @Test fun normalizedContactTrimsNameAndFixesNumber() {
        assertEquals(EmergencyContact("Awa", "+22670123456"), BurkinaPhoneNumber.normalizedContact(EmergencyContact("  Awa  ", "70 12 34 56")))
        assertNull(BurkinaPhoneNumber.normalizedContact(EmergencyContact("   ", "70 12 34 56")))
    }
}
