package app.netlify.ringiva

import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.1.26 audit m-12: Bengali-script names in T9 live search.
 * Bengali is transliterated to the Latin spelling a user writes
 * (রুমি → "rumi"), then the ordinary T9 map applies — so typing
 * 7864 finds রুমি exactly like "Rumi". ASCII behaviour is locked
 * unchanged by the regression cases at the bottom.
 */
class DialSearchBengaliTest {

    private fun contact(name: String, number: String) =
        ContactEntity(name = name, primaryNumber = number)

    @Test
    fun bengaliNamesTransliterateToExpectedT9() {
        assertEquals("7864", DialSearch.t9DigitsOfName("রুমি").first)
        assertEquals("72646", DialSearch.t9DigitsOfName("সামিম").first)
        assertEquals("4274585", DialSearch.t9DigitsOfName("হাপিজুল").first)
        assertEquals("226452", DialSearch.t9DigitsOfName("বাংলা").first)
        assertEquals("52625", DialSearch.t9DigitsOfName("কামাল").first)
        assertEquals("47526", DialSearch.t9DigitsOfName("ইসলাম").first)
    }

    @Test
    fun bengaliContactMatchesByT9Digits() {
        val contacts = listOf(
            contact("রুমি", "9775675823"),
            contact("সামিম", "9775663225"),
            contact("হাপিজুল", "9000000001")
        )
        assertEquals(
            "রুমি",
            DialSearch.findMatches("7864", contacts, emptyList())
                .single().displayName
        )
        assertEquals(
            "সামিম",
            DialSearch.findMatches("72646", contacts, emptyList())
                .single().displayName
        )
        assertEquals(
            "হাপিজুল",
            DialSearch.findMatches("4274585", contacts, emptyList())
                .single().displayName
        )
        // Partial T9 still matches, like Latin names.
        assertEquals(1, DialSearch.findMatches("786", contacts, emptyList()).size)
    }

    @Test
    fun bengaliHistoryNameMatchesByT9() {
        val history = listOf(
            CallRecordEntity(
                callerName = "রুমি",
                callerNumber = "9775675823",
                sipUri = "",
                accountName = "Alliance",
                callType = "Incoming",
                timestamp = 1000L
            )
        )
        val results = DialSearch.findMatches("7864", emptyList(), history)
        assertEquals(1, results.size)
        assertEquals("রুমি", results[0].displayName)
        assertEquals("রুমি", results[0].callName)
    }

    @Test
    fun bengaliHighlightCoversMatchedLetters() {
        // রুমি: র(0) ু(1) ম(2) ি(3) — "786" is রু ম, and the
        // highlight expands over ম's matra ি so the grapheme মি
        // is never split (v1.1.27; this expectation was 0..2
        // before the grapheme fix).
        assertEquals(
            listOf(0..3),
            DialSearch.t9NameHighlight("রুমি", "786")
        )
        // খালেদ: খ(0) া(1) ল(2) ে(3) দ(4); খ → "kh" is two T9
        // digits on ONE char, so "542" (kha) highlights খা as one
        // merged range, never a duplicated single-char range.
        assertEquals("542533", DialSearch.t9DigitsOfName("খালেদ").first)
        assertEquals(
            listOf(0..1),
            DialSearch.t9NameHighlight("খালেদ", "542")
        )
    }

    @Test
    fun conjunctsAndVirama() {
        // বিদ্যা "bidya": য-ফলা after virama is "y".
        assertEquals("24392", DialSearch.t9DigitsOfName("বিদ্যা").first)
        // বিশ্ব "bishw": ব-ফলা after virama is "w".
        assertEquals("24749", DialSearch.t9DigitsOfName("বিশ্ব").first)
        // আব্দুল "abdul", কৃষ্ণ "krishn" (ৃ → "ri", ষ → "sh").
        assertEquals("22385", DialSearch.t9DigitsOfName("আব্দুল").first)
        assertEquals("574746", DialSearch.t9DigitsOfName("কৃষ্ণ").first)
    }

    @Test
    fun nuktaPrecomposedAndDecomposedAgree() {
        // বাড়ি "bari": ড় precomposed (U+09DC) and ড + ় decomposed
        // (real contact lists carry both) must give the same T9.
        assertEquals("2274", DialSearch.t9DigitsOfName("বা\u09DCি").first)
        assertEquals("2274", DialSearch.t9DigitsOfName("বা\u09A1\u09BCি").first)
        // ইয়াসিন skeleton "iyasin" contains "yasin" (92746).
        assertEquals("492746", DialSearch.t9DigitsOfName("ইয়াসিন").first)
        assertEquals(
            "492746",
            DialSearch.t9DigitsOfName("ই\u09AF\u09BCাসিন").first
        )
        // আষাঢ় "ashar": ঢ় → "r" in both spellings.
        assertEquals("27427", DialSearch.t9DigitsOfName("আষা\u09DD").first)
        assertEquals("27427", DialSearch.t9DigitsOfName("আষা\u09A2\u09BC").first)
    }

    @Test
    fun decomposedVowelSignsAgree() {
        // কো "ko": ো precomposed (U+09CB) vs ে + া decomposed.
        assertEquals("56", DialSearch.t9DigitsOfName("কো").first)
        assertEquals("56", DialSearch.t9DigitsOfName("কে\u09BE").first)
        // কৌ "kou": ৌ precomposed (U+09CC) vs ে + ৗ decomposed.
        assertEquals("568", DialSearch.t9DigitsOfName("কৌ").first)
        assertEquals("568", DialSearch.t9DigitsOfName("কে\u09D7").first)
    }

    @Test
    fun anusvaraChandrabinduAndOiOu() {
        // চাঁদ "chand" (ঁ → "n"), বৈশাখ "boishakh" (ৈ → "oi").
        assertEquals("24263", DialSearch.t9DigitsOfName("চাঁদ").first)
        assertEquals("26474254", DialSearch.t9DigitsOfName("বৈশাখ").first)
        // ঢাকা "dhaka", ফারুক "faruk", শাকিল "shakil".
        assertEquals("34252", DialSearch.t9DigitsOfName("ঢাকা").first)
        assertEquals("32785", DialSearch.t9DigitsOfName("ফারুক").first)
        assertEquals("742545", DialSearch.t9DigitsOfName("শাকিল").first)
    }

    @Test
    fun bengaliDigitsInNames() {
        // ০-৯ emit their ASCII digit into the T9 sequence.
        assertEquals("78642", DialSearch.t9DigitsOfName("রুমি ২").first)
        assertEquals("78640", DialSearch.t9DigitsOfName("রুমি ০").first)
        val contacts = listOf(contact("রুমি ২", "9775675823"))
        assertEquals(1, DialSearch.findMatches("78642", contacts, emptyList()).size)
    }

    @Test
    fun mixedBengaliAndLatinNames() {
        assertEquals("78647864", DialSearch.t9DigitsOfName("রুমি Rumi").first)
        val contacts = listOf(contact("সামিম Mandal", "9775663225"))
        // Bengali half by its transliteration, Latin half as before.
        assertEquals(1, DialSearch.findMatches("72646", contacts, emptyList()).size)
        assertEquals(1, DialSearch.findMatches("626325", contacts, emptyList()).size)
    }

    @Test
    fun inherentVowelLimitationIsTheDocumentedSkeleton() {
        // No dictionary guessing: নজরুল transliterates to its
        // consonant+matra skeleton "njrul". This locks the
        // documented behaviour so it can only change deliberately.
        assertEquals("65785", DialSearch.t9DigitsOfName("নজরুল").first)
    }

    @Test
    fun asciiBehaviourUnchanged() {
        assertEquals("7864", DialSearch.t9DigitsOfName("Rumi").first)
        assertEquals("2648", DialSearch.t9DigitsOfName("Amit").first)
        assertEquals(
            "2287834264",
            DialSearch.t9DigitsOfName("Abu Sufian G").first
        )
        // ASCII digits in a name are still skipped (only Bengali
        // digits emit), punctuation/space still skipped.
        assertEquals("7864", DialSearch.t9DigitsOfName("Rumi2").first)
        assertEquals("72646", DialSearch.t9DigitsOfName("S-a-m-i-m").first)
        // Non-Bengali non-Latin letters still skipped, as before.
        assertEquals("6453", DialSearch.t9DigitsOfName("Émile").first)
        assertEquals(
            listOf(0..1),
            DialSearch.t9NameHighlight("Amit", "26")
        )
    }
}
