package com.glooboo.umessage.spam.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

private const val CORPUS_SEED = 20261130L
private const val BENCH_SEED = 8112026L
private const val STORED_BASES = 1800

private val REGIONS = listOf("GB", "US", "DE", "IT", "AR", "MX", "BR", "CN", "AU", "IN", "TR", "AE")

private val COUNTRY_CODE = mapOf(
    "GB" to "44", "US" to "1", "DE" to "49", "IT" to "39", "AR" to "54", "MX" to "52",
    "BR" to "55", "CN" to "86", "AU" to "61", "IN" to "91", "TR" to "90", "AE" to "971",
)

private val COUNTRY_CODES: List<String> = COUNTRY_CODE.values.distinct()

private val REGION_PAIRS = listOf(
    "GB" to listOf("US", "DE"),
    "IT" to listOf("AR", "MX"),
    "BR" to listOf("CN", "AU"),
    "IN" to listOf("TR", "AE"),
    "US" to listOf("GB", "DE"),
    "AR" to listOf("MX", "BR"),
)

private val SPECIAL_STORED = listOf(
    "HOMETEL", "MyBank", "ACME", "BANK123", "1-800-FLOWERS",
    "30001234", "12345", "5555", "+3000 1234", "*123#", "#123#",
    "123456789012345678901234567890",
    "+123456789012345678901234567890",
    "۰۷۰۰۰۰۰۰۰۱۲", "+۴۴ ۷۷۰۰ ۹۰۰۱۲۳",
    "٠٧٠٠٠٠٠٠١٢٣", "+٤٤ ٧٧٠٠ ٩٠٠١٢٣",
    "abc", "   ", "",
)

private val NOISE_LOOKUPS = listOf(
    "", "   ", "()", "--", ".", "..", "ext. 12", "x12", ",12", ";12", "#12", "*",
    "abc", "hello world", "ACME", "aCme", "MyBank", "HOMETEL", "HomeTel", "BANK123",
    "1-800-FLOWERS", "1-800-flowers", "0800-MYBANK",
    "+", "00", "++44", "0", "0000", "12345", "5555", "30001234", "*123#", "#123#",
    "+44 3000 1234", "+91 30001234",
    "+44 7123 456789 ext. 12", "+44 7123 456789x12", "+44 7123 456789,12",
    "+44 7123 456789;12", "+44 7123 456789#12", "+44 7123 456789*",
    "123456789012345678901234567890", "+123456789012345678901234567890",
    "999999999999999999999999999999999999",
    "۰۷۰۰۰۰۰۰۰۱۲", "+۴۴ ۷۷۰۰ ۹۰۰۱۲۳,12",
    "١٢٣٤٥٦٧٨٩٠", "+٤٤ ٧٧٠٠ ٩٠٠١٢٣",
)

private class BaseNumber(
    val countryCode: String,
    /** Digits after the country code in E.164 form. */
    val internationalDigits: String,
    /** How the number is dialled nationally (may keep a leading trunk zero). */
    val national: String,
)

private class Corpus(val stored: List<String>, val lookups: List<String>)

@Suppress("TooManyFunctions") // The corpus builders and the comparisons of one oracle.
class ContactNumberIndexEquivalenceTest {

    @Test fun equivalentAcrossRegionPairs() {
        val corpus = buildCorpus()
        assertTrue("corpus needs a few thousand stored numbers", corpus.stored.size >= 2000)
        assertTrue("corpus needs a few thousand lookups", corpus.lookups.size >= 2000)
        for ((default, others) in REGION_PAIRS) {
            assertEquivalent("$default with $others", default, others, corpus)
        }
    }

    @Test fun equivalenceHoldsForKnownForms() {
        val normalizer = NumberNormalizer { "GB" }
        val index = ContactNumberIndex<String>(normalizer, listOf("US", "DE"))
        val reference = ReferenceContactNumberIndex<String>(normalizer, listOf("US", "DE"))
        val contacts = listOf(
            "+44 712 345 6789" to "Mom",
            "+91 712 345 6789" to "Uncle",
            "0712 345 6790" to "Sister",
            "30001234" to "Bank",
            "HOMETEL" to "Operator",
            "+54 9 11 5555 0123" to "AR mobile",
            "011 15 5555 0124" to "AR national",
            "+39 06 5555 0126" to "IT landline",
        )
        for ((number, name) in contacts) {
            index.add(number, name)
            reference.add(number, name)
        }
        val cases = listOf(
            "+44 7123 456789" to "Mom",
            "00447123456789" to "Mom",
            "447123456789" to "Mom",
            "07123456789" to "Mom",
            "۰۷۱۲۳۴۵۶۷۸۹" to "Mom",
            "07123456790" to "Sister",
            "+91 7123 456789" to "Uncle",
            "00917123456789" to "Uncle",
            "+44 3000 1234" to "Bank",
            "30001234" to "Bank",
            "30001235" to null,
            "HomeTel" to "Operator",
            "MCI" to null,
            "" to null,
            "+54 9 11 5555 0123" to "AR mobile",
            "011 15 5555 0124" to "AR national",
            "+39 06 5555 0126" to "IT landline",
        )
        for ((lookup, expected) in cases) {
            assertEquals("ContactNumberIndex find($lookup)", expected, index.find(lookup))
            assertEquals("ReferenceContactNumberIndex find($lookup)", expected, reference.find(lookup))
        }
    }

    @Test fun duplicatesAndLateAddsKeepTheSameWinner() {
        val normalizer = NumberNormalizer { "GB" }
        val others = listOf("US", "DE")
        val index = ContactNumberIndex<String>(normalizer, others)
        val reference = ReferenceContactNumberIndex<String>(normalizer, others)

        fun add(number: String, value: String, replace: (String) -> Boolean = { false }) {
            index.add(number, value, replace)
            reference.add(number, value, replace)
        }

        fun sameFind(number: String) {
            assertEquals("find($number)", reference.find(number), index.find(number))
        }

        add("+44 7123 456789", "first")
        sameFind("07123456789")
        add("07123456789", "second")
        sameFind("+447123456789")
        add("0044 712 345 6789", "third") { it == "first" }
        sameFind("+447123456789")
        add("+447123456789", "fourth") { true }
        sameFind("447123456789")
        add("+447123456789", "fifth") { false }
        sameFind("+447123456789")
        add("07700 900123", "national")
        sameFind("07700900123")
        add("+44 7700 900123", "international")
        sameFind("+447700900123")
        add("30001234", "bank one")
        add("+44 3000 1234", "bank two") { true }
        sameFind("30001234")
        add("HomeTel", "operator one")
        add("hometel", "operator two") { it == "operator one" }
        sameFind("HOMETEL")
        add("", "blank")
        sameFind("")

        val rnd = Random(CORPUS_SEED + 1)
        val late = ArrayList<String>(800)
        repeat(400) { round ->
            val nsn = "7" + digits(rnd, 9)
            val international = "+44 $nsn"
            val national = "0$nsn"
            late += international
            late += national
            add(international, "late$round") { old -> old.startsWith("late") && round % 5 == 0 }
            add(national, "late-again$round") { old -> old.startsWith("first") }
        }
        late.forEach { sameFind(it) }
    }

    @Test fun benchmark() {
        val stored = benchmarkStored(3000)
        val probe = stored[stored.size / 2]

        var indexCalls = 0
        val indexNormalizer = NumberNormalizer { indexCalls++; "GB" }
        val indexStart = System.nanoTime()
        val index = ContactNumberIndex<String>(indexNormalizer, listOf("US"))
        stored.forEachIndexed { i, number -> index.add(number, "c$i") }
        val indexHit = index.find(probe)
        val indexMillis = (System.nanoTime() - indexStart) / 1_000_000.0

        var referenceCalls = 0
        val referenceNormalizer = NumberNormalizer { referenceCalls++; "GB" }
        val referenceStart = System.nanoTime()
        val reference = ReferenceContactNumberIndex<String>(referenceNormalizer, listOf("US"))
        stored.forEachIndexed { i, number -> reference.add(number, "c$i") }
        val referenceHit = reference.find(probe)
        val referenceMillis = (System.nanoTime() - referenceStart) / 1_000_000.0

        println(
            "BENCH ContactNumberIndex stored=${stored.size} ms=$indexMillis " +
                "regionProviderCalls=$indexCalls find=$indexHit"
        )
        println(
            "BENCH ReferenceContactNumberIndex stored=${stored.size} ms=$referenceMillis " +
                "regionProviderCalls=$referenceCalls find=$referenceHit"
        )
        assertEquals("benchmark find result", referenceHit, indexHit)
    }

    private fun assertEquivalent(label: String, default: String, others: List<String>, corpus: Corpus) {
        val normalizer = NumberNormalizer { default }
        val index = ContactNumberIndex<String>(normalizer, others)
        val reference = ReferenceContactNumberIndex<String>(normalizer, others)

        corpus.stored.forEachIndexed { i, number ->
            val value = "v$i"
            val replace: (String) -> Boolean = if (i % 13 == 0) {
                { old -> old.endsWith("3") }
            } else {
                { _ -> false }
            }
            index.add(number, value, replace)
            reference.add(number, value, replace)
        }

        repeat(8) { round ->
            val probe = corpus.lookups[(round * 709) % corpus.lookups.size]
            assertEquals("$label: find after build", reference.find(probe), index.find(probe))
            val number = corpus.stored[(round * 311) % corpus.stored.size]
            val replace: (String) -> Boolean = if (round % 2 == 0) {
                { old -> old.startsWith("v") }
            } else {
                { _ -> false }
            }
            index.add(number, "late$round", replace)
            reference.add(number, "late$round", replace)
        }

        val differences = ArrayList<String>(10)
        var different = 0
        for (lookup in corpus.lookups) {
            val expected = reference.find(lookup)
            val actual = index.find(lookup)
            if (expected != actual) {
                different++
                if (differences.size < 10) {
                    differences += "[${escape(lookup)}] reference=$expected index=$actual"
                }
            }
        }
        if (different != 0) {
            fail("$label: $different lookup(s) differ (first ${differences.size}):\n" + differences.joinToString("\n"))
        }
    }

    private fun buildCorpus(): Corpus {
        val rnd = Random(CORPUS_SEED)
        val bases = ArrayList<BaseNumber>(STORED_BASES + 32)
        repeat(STORED_BASES) { bases += randomBase(rnd) }
        bases += handBases()

        val stored = ArrayList<String>(bases.size + SPECIAL_STORED.size)
        val lookups = ArrayList<String>(bases.size * 5 + NOISE_LOOKUPS.size)
        bases.forEachIndexed { i, base ->
            val forms = writtenForms(base, rnd)
            stored += forms[0]
            if (i % 5 == 0 && forms.size > 1) stored += forms[1]
            lookups += forms[1 % forms.size]
            lookups += forms[2 % forms.size]
            lookups += lookAlikes(base, rnd)
            if (i % 3 == 0) lookups += extensionForms(base, rnd)
        }
        stored += SPECIAL_STORED
        lookups += SPECIAL_STORED
        lookups += NOISE_LOOKUPS
        return Corpus(stored, lookups)
    }

    private fun benchmarkStored(count: Int): List<String> {
        val rnd = Random(BENCH_SEED)
        val list = ArrayList<String>(count)
        repeat(count) {
            val nsn = "7" + digits(rnd, 9)
            val base = BaseNumber("44", nsn, "0$nsn")
            val forms = writtenForms(base, rnd)
            list += forms[rnd.nextInt(forms.size)]
        }
        return list
    }

    @Suppress("CyclomaticComplexMethod") // One branch per supported region.
    private fun randomBase(rnd: Random): BaseNumber {
        val region = REGIONS[rnd.nextInt(REGIONS.size)]
        val countryCode = COUNTRY_CODE.getValue(region)
        val (international, national) = when (region) {
            "GB" -> {
                val nsn = "7" + digits(rnd, 9)
                nsn to "0$nsn"
            }
            "US" -> {
                val nsn = areaCode(rnd) + "555" + digits(rnd, 4)
                nsn to nsn
            }
            "DE" -> {
                val nsn = "15" + digits(rnd, 8)
                nsn to "0$nsn"
            }
            "IT" -> {
                val nsn = "0" + digits(rnd, 9)
                nsn to nsn
            }
            "AR" -> {
                val local = digits(rnd, 8)
                if (rnd.nextBoolean()) {
                    "911$local" to "01115$local"
                } else {
                    "11$local" to "011$local"
                }
            }
            "MX" -> {
                val local = digits(rnd, 8)
                if (rnd.nextBoolean()) {
                    "155$local" to "04555$local"
                } else {
                    "55$local" to "55$local"
                }
            }
            "BR" -> {
                val nsn = "119" + digits(rnd, 8)
                nsn to "0$nsn"
            }
            "CN" -> {
                val nsn = "1" + (3 + rnd.nextInt(7)) + digits(rnd, 9)
                nsn to nsn
            }
            "AU" -> {
                val nsn = "4" + digits(rnd, 8)
                nsn to "0$nsn"
            }
            "IN" -> {
                val nsn = "9" + digits(rnd, 9)
                nsn to nsn
            }
            "TR" -> {
                val nsn = "5" + digits(rnd, 9)
                nsn to "0$nsn"
            }
            else -> {
                val nsn = "5" + digits(rnd, 8)
                nsn to "0$nsn"
            }
        }
        return BaseNumber(countryCode, international, national)
    }

    private fun handBases(): List<BaseNumber> = listOf(
        BaseNumber("44", "7700900123", "07700900123"),
        BaseNumber("44", "7123456789", "07123456789"),
        BaseNumber("1", "2025550188", "2025550188"),
        BaseNumber("49", "1512345678", "01512345678"),
        BaseNumber("39", "0655550123", "0655550123"),
        BaseNumber("54", "91155550123", "0111555550123"),
        BaseNumber("52", "15555550124", "0455555550124"),
        BaseNumber("52", "5555550125", "5555550125"),
        BaseNumber("55", "11955550126", "011955550126"),
        BaseNumber("86", "13855550127", "13855550127"),
        BaseNumber("61", "455555012", "0455555012"),
        BaseNumber("91", "9555500128", "9555500128"),
        BaseNumber("90", "5555550129", "05555550129"),
        BaseNumber("971", "555550130", "0555550130"),
    )

    private fun writtenForms(base: BaseNumber, rnd: Random): List<String> {
        val plus = "+" + base.countryCode + base.internationalDigits
        val dialled = "00" + base.countryCode + base.internationalDigits
        val bare = base.countryCode + base.internationalDigits
        return listOf(
            plus,
            decorate(plus, rnd),
            dialled,
            bare,
            decorate(bare, rnd),
            base.national,
            decorate(base.national, rnd),
            base.internationalDigits,
            toPersian(decorate(plus, rnd)),
            toArabicIndic(decorate(base.national, rnd)),
        ).distinct()
    }

    private fun lookAlikes(base: BaseNumber, rnd: Random): List<String> {
        val digits = base.internationalDigits.filter { it in '0'..'9' }
        val keep = (7 + rnd.nextInt(4)).coerceAtMost(digits.length)
        val tail = digits.takeLast(keep)
        val otherCodes = COUNTRY_CODES.filter { it != base.countryCode }
        val countryCode = otherCodes[rnd.nextInt(otherCodes.size)]
        return listOf("+$countryCode$tail", "00$countryCode$tail")
    }

    private fun extensionForms(base: BaseNumber, rnd: Random): List<String> {
        val form = "+" + base.countryCode + base.internationalDigits
        val suffixes = listOf(" ext. 12", "x12", ",12", ";12", "#12", "*")
        return listOf(
            form + suffixes[rnd.nextInt(suffixes.size)],
            form + " ext. ${10 + rnd.nextInt(90)}",
        )
    }

    private fun decorate(value: String, rnd: Random): String {
        val plus = value.startsWith("+")
        val body = if (plus) value.drop(1) else value
        val separators = listOf(' ', '-', '.', '(', ')')
        return buildString {
            if (plus) append('+')
            body.forEachIndexed { index, c ->
                if (index > 0 && rnd.nextInt(5) == 0) append(separators[rnd.nextInt(separators.size)])
                append(c)
            }
        }
    }

    private fun toPersian(value: String): String = translateDigits(value, '\u06F0')

    private fun toArabicIndic(value: String): String = translateDigits(value, '\u0660')

    private fun translateDigits(value: String, zero: Char): String = buildString {
        for (c in value) append(if (c in '0'..'9') zero + (c - '0') else c)
    }

    private fun digits(rnd: Random, count: Int): String = buildString(count) {
        repeat(count) { append('0' + rnd.nextInt(10)) }
    }

    private fun areaCode(rnd: Random): String = (2 + rnd.nextInt(8)).toString() + digits(rnd, 2)

    private fun escape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }
}
