package app.netlify.ringiva

import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit m-12: DialSearch index, symbol queries, dial target. */
class DialSearchIndexTest {

    private fun contact(name: String, number: String) =
        ContactEntity(name = name, primaryNumber = number)

    private fun record(name: String, number: String, uri: String = "") =
        CallRecordEntity(
            callerName = name,
            callerNumber = number,
            sipUri = uri,
            accountName = "Alliance",
            callType = "Incoming",
            timestamp = 1000L
        )

    @Test
    fun indexReusedAcrossQueries() {
        val index = DialSearch.Index(
            listOf(contact("Rumi", "9775675823")),
            emptyList()
        )
        assertEquals(1, index.findMatches("9775").size)
        assertEquals(1, index.findMatches("786").size) // T9 RUM
        assertTrue(index.findMatches("1234").isEmpty())
    }

    @Test
    fun symbolQueryMatchesSymbolsOnly() {
        val index = DialSearch.Index(
            listOf(
                contact("Service", "*123#"),
                contact("Plain", "1234567890")
            ),
            emptyList()
        )
        val results = index.findMatches("*123")
        assertEquals(1, results.size)
        assertEquals("Service", results[0].displayName)
        // Plain digit query still finds the plain number.
        assertTrue(index.findMatches("1234").any { it.displayName == "Plain" })
    }

    @Test
    fun historyDialNumberNeverRawSipUri() {
        val index = DialSearch.Index(
            emptyList(),
            listOf(record("", "", "sip:9775663225@provider.example:5060"))
        )
        val results = index.findMatches("9775")
        assertEquals(1, results.size)
        assertEquals("9775663225", results[0].dialNumber)
    }

    @Test
    fun sharedNumberDifferentNameHistoryNotSuppressed() {
        val index = DialSearch.Index(
            listOf(contact("Person A", "9775663225")),
            listOf(record("Person B", "+919775663225"))
        )
        val results = index.findMatches("9775")
        assertEquals(2, results.size)
    }

    @Test
    fun sameNumberSameNameHistorySuppressed() {
        val index = DialSearch.Index(
            listOf(contact("Rumi", "9775663225")),
            listOf(record("Rumi", "+919775663225"))
        )
        assertEquals(1, index.findMatches("9775").size)
    }
}
