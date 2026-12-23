package app.netlify.ringiva

import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.1.27 T9/history minors: trimmed-name highlight indexes,
 * grapheme-safe Bengali highlights, matchable Bengali ০/১,
 * ZWJ য-ফলা spelling, and the bounded history index.
 * ASCII behaviour is locked unchanged by the cases at the bottom
 * (and by DialSearchTest / DialSearchBengaliTest).
 */
class DialSearchMinorsTest {

    private fun contact(name: String, number: String) =
        ContactEntity(name = name, primaryNumber = number)

    private fun record(name: String, number: String, timestamp: Long) =
        CallRecordEntity(
            callerName = name,
            callerNumber = number,
            sipUri = "",
            accountName = "Alliance",
            callType = "Incoming",
            timestamp = timestamp
        )

    @Test
    fun highlightIndexesAreOverTheTrimmedDisplayName() {
        // Leading/trailing spaces in the stored name used to shift
        // every highlight index past the displayed letters.
        val contacts = listOf(contact("  Amit  ", "9876543210"))
        val result = DialSearch.findMatches("26", contacts, emptyList())
            .single()
        assertEquals("Amit", result.displayName)
        assertEquals(listOf(0..1), result.nameHighlight)

        val bengali = listOf(contact("  রুমি ", "9775675823"))
        val bengaliResult =
            DialSearch.findMatches("7864", bengali, emptyList()).single()
        assertEquals("রুমি", bengaliResult.displayName)
        assertEquals(listOf(0..3), bengaliResult.nameHighlight)
    }

    @Test
    fun highlightNeverSplitsABengaliGrapheme() {
        // Matching only the matra ি (4) in রুমি highlights its
        // base ম too — মি is one grapheme.
        assertEquals(
            listOf(2..3),
            DialSearch.t9NameHighlight("রুমি", "4")
        )
        // Matching য-ফলা alone in বিদ্যা highlights the whole
        // দ্যা conjunct cluster: ব(0) ি(1) দ(2) ্(3) য(4) া(5).
        assertEquals(
            listOf(2..5),
            DialSearch.t9NameHighlight("বিদ্যা", "9")
        )
        // A match ending on a consonant takes its matra with it:
        // কামাল "526" is কা ম, expanded over া of মা.
        // ক(0) া(1) ম(2) া(3) ল(4)
        assertEquals(
            listOf(0..3),
            DialSearch.t9NameHighlight("কামাল", "526")
        )
    }

    @Test
    fun bengaliZeroAndOneInNamesAreMatchable() {
        // ০/১ emit real 0/1 digits; queries containing them used
        // to be rejected from name matching entirely.
        assertEquals("78640", DialSearch.t9DigitsOfName("রুমি ০").first)
        assertEquals("78641", DialSearch.t9DigitsOfName("রুমি ১").first)
        val zero = listOf(contact("রুমি ০", "9775675823"))
        assertEquals(
            1,
            DialSearch.findMatches("78640", zero, emptyList()).size
        )
        val one = listOf(contact("রুমি ১", "9775675823"))
        assertEquals(
            1,
            DialSearch.findMatches("78641", one, emptyList()).size
        )
        // The ০ itself highlights.
        assertEquals(
            listOf(5..5),
            DialSearch.t9NameHighlight("রুমি ০", "0")
        )
    }

    @Test
    fun zwjYaPhalaSpellingMatchesPlainConjunct() {
        // বিদ্যা typed with a ZWJ: দ + ্ + ZWJ + য + া.
        val zwjSpelling = "বি\u09A6\u09CD\u200D\u09AF\u09BE"
        assertEquals(
            DialSearch.t9DigitsOfName("বিদ্যা").first,
            DialSearch.t9DigitsOfName(zwjSpelling).first
        )
        assertEquals("24392", DialSearch.t9DigitsOfName(zwjSpelling).first)
        val contacts = listOf(contact(zwjSpelling, "9000000001"))
        assertEquals(
            1,
            DialSearch.findMatches("24392", contacts, emptyList()).size
        )
        // ZWNJ explicitly breaks the conjunct: য stays a full "j"
        // (5), never য-ফলা "y" (9).
        val zwnjSpelling = "বি\u09A6\u09CD\u200C\u09AF\u09BE"
        assertEquals(
            "24352",
            DialSearch.t9DigitsOfName(zwnjSpelling).first
        )
    }

    @Test
    fun historyIndexIsBoundedToMostRecentRows() {
        // More rows than the bound: the oldest fall out of live
        // search, the most recent still match. (History itself is
        // never deleted — only this index is bounded.)
        val total = DialSearch.MAX_HISTORY_ENTRIES + 5
        val history = (0 until total).map { i ->
            // Most recent first, like the DAO flow. Only the very
            // oldest row carries the searched name/number.
            if (i == total - 1) {
                record("Oldest Caller", "9000000001", 1L)
            } else {
                record("Caller $i", "9100000%03d".format(i % 1000), 1000L + i)
            }
        }
        assertTrue(
            DialSearch.findMatches("9000000001", emptyList(), history)
                .isEmpty()
        )
        // A recent row inside the bound still matches by number.
        val recentNumber = history[0].callerNumber
        assertEquals(
            1,
            DialSearch.findMatches(recentNumber, emptyList(), history).size
        )
    }

    @Test
    fun asciiBehaviourUnchangedByMinors() {
        // 0/1 queries still cannot match a Latin name (its T9
        // sequence contains no 0/1); only the number can match.
        val contacts = listOf(contact("Amit", "9876501234"))
        val result = DialSearch.findMatches("01", contacts, emptyList())
            .single()
        assertTrue(result.nameHighlight.isEmpty())
        assertEquals(listOf(6..7), result.numberHighlight)
        // Plain ASCII highlight ranges are untouched by grapheme
        // expansion (no combining marks to expand over).
        assertEquals(
            listOf(0..1),
            DialSearch.t9NameHighlight("Amit", "26")
        )
        assertEquals(
            listOf(0..3),
            DialSearch.t9NameHighlight("Samim", "7264")
        )
    }
}
