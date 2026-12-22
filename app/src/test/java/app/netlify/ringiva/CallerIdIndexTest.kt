package app.netlify.ringiva

import app.netlify.ringiva.data.CallerIdIndex
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit R-07/m-13: unique-only caller-ID matching. */
class CallerIdIndexTest {

    private fun entry(id: Long, name: String, number: String, fav: Boolean = false) =
        CallerIdIndex.Entry(id, name, number, isFavorite = fav)

    @Test
    fun resolvesPresentations() {
        val index = CallerIdIndex(listOf(entry(1, "Rumi", "9775675823")))
        assertEquals("Rumi", index.resolve("+919775675823")?.name)
        assertEquals("Rumi", index.resolve("09775675823")?.name)
        assertEquals("Rumi", index.resolve("sip:919775675823@provider.example")?.name)
        assertNull(index.resolve("9775675824"))
    }

    @Test
    fun ambiguousSuffixResolvesToNobody() {
        // Two different people, same last-10 (different countries).
        val index = CallerIdIndex(listOf(
            entry(1, "India Person", "+919775675823"),
            entry(2, "Other Person", "+449775675823")
        ))
        // Exact full digits still resolve each person.
        assertEquals("India Person", index.resolve("+919775675823")?.name)
        assertEquals("Other Person", index.resolve("+449775675823")?.name)
        // Bare last-10 is ambiguous: nobody, never the first indexed.
        assertNull(index.resolve("9775675823"))
    }

    @Test
    fun sharedNumberFavouriteException() {
        val index = CallerIdIndex(listOf(
            entry(1, "Family A", "9775675823", fav = false),
            entry(2, "Family B", "+919775675823", fav = true)
        ))
        assertTrue(index.anyFavoriteMatch("09775675823"))
        assertFalse(CallerIdIndex(listOf(entry(1, "A", "9775675823")))
            .anyFavoriteMatch("9775675823"))
    }

    @Test
    fun last7OnlyForLocalForm() {
        val index = CallerIdIndex(listOf(entry(1, "Landline", "03312345678")))
        assertEquals("Landline", index.resolve("2345678")?.name)
        // Full international number with same last-7 but different
        // last-10 must not fall through to the landline.
        assertNull(index.resolve("+4499992345678"))
    }

    @Test
    fun resolveExactRejectsPartialDial() {
        val index = CallerIdIndex(listOf(entry(1, "Rumi", "9775675823")))
        assertNull(index.resolveExact("9775"))
        assertEquals("Rumi", index.resolveExact("+919775675823")?.name)
        assertEquals("Rumi", index.resolveExact("09775675823")?.name)
    }

    @Test
    fun sipUriExactOnly() {
        val index = CallerIdIndex(listOf(
            CallerIdIndex.Entry(1, "Alice", "1001", sipUri = "sip:alice@example.com")
        ))
        assertEquals("Alice", index.resolveExact("sip:alice@example.com")?.name)
        assertNull(index.resolveExact("sip:alice@other.example"))
    }
}
