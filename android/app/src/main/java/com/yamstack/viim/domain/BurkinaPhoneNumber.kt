package com.yamstack.viim.domain

data class EmergencyContact(val name: String, val phoneNumber: String)

object BurkinaPhoneNumber {
    private val NANP_10 = Regex("^[2-9]\\d{2}[2-9]\\d{6}$")
    private val NANP_11 = Regex("^1[2-9]\\d{2}[2-9]\\d{6}$")

    fun normalize(value: String): String? {
        val trimmed = value.trim()
        val digits = buildString {
            trimmed.codePoints().forEach { codePoint ->
                val digit = Character.getNumericValue(codePoint)
                if (digit in 0..9) append(digit)
            }
        }
        if (digits.length == 8 && !trimmed.startsWith('+')) return "+226$digits"
        if (!trimmed.startsWith('+') && digits.length == 10 && NANP_10.matches(digits)) return "+1$digits"
        if (!trimmed.startsWith('+') && digits.length == 11 && NANP_11.matches(digits)) return "+$digits"
        if (digits.length == 11 && digits.startsWith("226")) return "+$digits"
        if (digits.length == 13 && digits.startsWith("00226")) return "+${digits.drop(2)}"
        if (trimmed.startsWith('+') && plausible(digits)) return "+$digits"
        if (digits.startsWith("00") && plausible(digits.drop(2))) return "+${digits.drop(2)}"
        return null
    }

    private fun plausible(digits: String): Boolean =
        digits.length in 8..15 && !digits.startsWith('0') &&
            (!digits.startsWith("226") || digits.length == 11)

    fun normalizedContact(contact: EmergencyContact): EmergencyContact? {
        val phone = normalize(contact.phoneNumber) ?: return null
        val name = contact.name.trim().takeIf { it.isNotEmpty() } ?: return null
        return EmergencyContact(name, phone)
    }
}
