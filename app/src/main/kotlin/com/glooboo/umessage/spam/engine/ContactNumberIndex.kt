package com.glooboo.umessage.spam.engine

/**
 * Phone numbers (e.g. every number in the address book) mapped to a value, looked up so that two different numbers
 * never merge: when both the stored and the looked-up number have a known country they must be the same E.164
 * number, so +44 555 000 1234 does not find the contact saved as +1 555 000 1234. Only when one side's country is
 * unknown (a contact saved without a country code that does not fit the region, a short code) are the last 9 digits
 * compared, as Fossify did for every number.
 */
class ContactNumberIndex<T>(
    private val normalizer: NumberNormalizer,
    /**
     * Other countries the owner may be reading numbers in (the SIMs' and the network's, see [plausibleRegions]).
     * A number saved without a country code is also keyed in each of them, so it still matches after the default
     * region changed. Empty (the default) keeps the strict single-region reading.
     */
    otherRegions: Collection<String> = emptyList(),
    /**
     * Reader [add] uses, when a bulk load must read the region once ([NumberNormalizer.frozen]); lookups keep
     * [normalizer], so they still follow the live default region.
     */
    private val addReader: NumberNormalizer = normalizer,
) {

    private val readers: List<NumberNormalizer> = otherRegions.map { addReader.withRegion(it) }

    private class Entry<T>(val key: String, val hasCountry: Boolean, var value: T)

    private val byKey = HashMap<String, Entry<T>>()
    private val byLastDigits = HashMap<String, MutableList<Entry<T>>>()

    val isEmpty: Boolean get() = byLastDigits.isEmpty()

    /** Adds [value] for [number]. When the number is already there, [replace] decides whether the new value wins. */
    fun add(number: String, value: T, replace: (existing: T) -> Boolean = { false }) {
        add(number, value, replace, addReader)
    }

    /** Adds [value] for [number] read with [reader], for a bulk fill that must read its region once. */
    internal fun add(number: String, value: T, reader: NumberNormalizer) {
        add(number, value, { false }, reader)
    }

    private fun add(number: String, value: T, replace: (existing: T) -> Boolean, reader: NumberNormalizer) {
        val parsed = reader.parse(number) ?: return
        val key = parsed.key
        if (key.isEmpty()) return
        val existing = byKey[key]
        if (existing != null) {
            if (replace(existing.value)) existing.value = value
            return
        }
        val entry = Entry(key, parsed.countryCode != null, value)
        byKey[key] = entry
        addRegionAliases(number, key, entry, parsed, reader)
        byLastDigits.getOrPut(lastDigits(key)) { mutableListOf() }.add(entry)
    }

    /**
     * F12: a number written without a country code only got its country from the default region. In every other
     * plausible region where it is a real number it is findable by that reading too (never over a key that is taken).
     */
    private fun addRegionAliases(
        number: String,
        key: String,
        entry: Entry<T>,
        parsed: NumberNormalizer.Parsed,
        reader: NumberNormalizer,
    ) {
        if (readers.isEmpty() || parsed.countryCode == null || reader.isInternationalForm(number)) return
        for (other in readers) {
            val aliasParsed = other.parse(number)?.takeIf { it.isValidNumber } ?: continue
            val alias = aliasParsed.key
            if (alias.isNotEmpty() && alias != key) byKey.putIfAbsent(alias, entry)
        }
    }

    /** The value stored for [number], or null when no stored number is the same number. */
    fun find(number: String): T? {
        val key = normalizer.comparableKey(number)
        if (key.isEmpty()) return null
        byKey[key]?.let { return it.value }
        val candidates = byLastDigits[lastDigits(key)] ?: return null
        val match = if (normalizer.hasCountryCode(number)) {
            candidates.firstOrNull { !it.hasCountry }
        } else {
            candidates.firstOrNull()
        }
        return match?.value
    }

    fun contains(number: String): Boolean = find(number) != null

    private fun lastDigits(key: String): String {
        if (key.any { it.isLetter() }) return key
        val digits = key.filter { it in '0'..'9' }
        return digits.takeLast(COMPARED_DIGITS)
    }

    private companion object {
        const val COMPARED_DIGITS = 9
    }
}
