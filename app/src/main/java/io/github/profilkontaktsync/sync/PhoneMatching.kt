package io.github.profilkontaktsync.sync

/**
 * Erkennt gleiche Rufnummern in unterschiedlicher Schreibweise ("+49 641 12345", "0049641…", "0641 12345").
 *
 * Statt nur die letzten Ziffern zu vergleichen, wird die Landesvorwahl gezielt abgetrennt. Dadurch passen
 * auch kurze Festnetznummern zusammen, ohne dass verschiedene lange Nummern verwechselt werden.
 */
class PhoneNumberForms private constructor(
    /** Schreibweisen, die für sich genommen eindeutig sind. */
    private val exact: Set<String>,
    /** Nationale Form einer internationalen Nummer; gilt nur gegenüber Nummern ohne Landesvorwahl. */
    private val national: String?
) {
    val isEmpty: Boolean get() = exact.isEmpty()

    /** Stabiler Schlüssel ohne Landesvorwahl, für grobe Duplikat-Signaturen. */
    val signature: String get() = national ?: exact.firstOrNull().orEmpty()

    /** Zwei passende Nummern haben immer mindestens einen dieser Schlüssel gemeinsam. */
    val indexKeys: Set<String> get() = exact + setOfNotNull(national)

    fun matches(other: PhoneNumberForms): Boolean =
        exact.any { it in other.exact } ||
            (national != null && national in other.exact) ||
            (other.national != null && other.national in exact)

    companion object {
        private const val MIN_FULL_NUMBER_DIGITS = 9

        private val TWO_DIGIT_CALLING_CODES = setOf(
            20, 27, 30, 31, 32, 33, 34, 36, 39, 40, 41, 43, 44, 45, 46, 47, 48, 49,
            51, 52, 53, 54, 55, 56, 57, 58, 60, 61, 62, 63, 64, 65, 66,
            81, 82, 84, 86, 90, 91, 92, 93, 94, 95, 98
        )

        fun of(rawNumber: String): PhoneNumberForms {
            val digits = rawNumber.filter { it.isDigit() }
            return when {
                digits.isEmpty() -> PhoneNumberForms(emptySet(), null)
                rawNumber.any { it == '*' || it == '#' } ->
                    PhoneNumberForms(setOf("s" + rawNumber.filterNot { it.isWhitespace() }), null)
                rawNumber.trimStart().startsWith("+") -> international(digits)
                digits.startsWith("00") -> international(digits.drop(2))
                digits.startsWith("0") -> PhoneNumberForms(setOf("n" + digits.drop(1)), null)
                // Vorwahl ohne "+" oder "0" notiert: beide Lesarten zulassen
                digits.length >= MIN_FULL_NUMBER_DIGITS ->
                    PhoneNumberForms(setOf("i$digits", "n$digits"), nationalPart(digits))
                // Kurzwahlen und Ortsnummern ohne Vorwahl sind nur mit sich selbst gleich
                else -> PhoneNumberForms(setOf("s$digits"), null)
            }
        }

        private fun international(digits: String): PhoneNumberForms {
            val national = nationalPart(digits)
            // Vereinheitlicht die Schreibweise "+49 (0)170 …"
            val callingCode = digits.take(callingCodeLength(digits))
            return PhoneNumberForms(setOf("i" + callingCode + national.drop(1)), national)
        }

        private fun nationalPart(digits: String): String =
            "n" + digits.drop(callingCodeLength(digits)).removePrefix("0")

        private fun callingCodeLength(digits: String): Int = when {
            digits.startsWith("1") || digits.startsWith("7") -> 1
            digits.take(2).toIntOrNull() in TWO_DIGIT_CALLING_CODES -> 2
            else -> 3
        }
    }
}
