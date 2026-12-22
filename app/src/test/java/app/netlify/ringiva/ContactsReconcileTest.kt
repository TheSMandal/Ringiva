package app.netlify.ringiva

import app.netlify.ringiva.data.ContactsReconcile
import app.netlify.ringiva.data.entity.ContactEntity
import org.junit.Assert.*
import org.junit.Test

/** v1.1.25 audit R-08: contacts reconcile keying + safety rules. */
class ContactsReconcileTest {

    private fun device(
        name: String,
        number: String,
        lookup: String? = "lookup-$number",
        secondary: String? = null,
        contactId: Long = 100L
    ) = ContactEntity(
        name = name,
        primaryNumber = number,
        secondaryNumber = secondary,
        isDeviceContact = true,
        deviceContactId = contactId,
        deviceLookupKey = lookup
    )

    private fun stored(
        id: Long,
        name: String,
        number: String,
        lookup: String? = "lookup-$number",
        favourite: Boolean = false,
        deviceContact: Boolean = true
    ) = ContactEntity(
        id = id,
        name = name,
        primaryNumber = number,
        isFavorite = favourite,
        isDeviceContact = deviceContact,
        deviceContactId = if (deviceContact) 100L else null,
        deviceLookupKey = if (deviceContact) lookup else null
    )

    @Test
    fun renameAndRenumberPropagateFavouriteSurvives() {
        val existing = listOf(
            stored(1, "Old Name", "9775663225", lookup = "lk1", favourite = true)
        )
        val device = listOf(device("New Name", "8001274049", lookup = "lk1"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertTrue(plan.toInsert.isEmpty())
        assertTrue(plan.toDeleteIds.isEmpty())
        assertEquals(1, plan.toUpdate.size)
        assertEquals("New Name", plan.toUpdate[0].name)
        assertEquals("8001274049", plan.toUpdate[0].primaryNumber)
        assertTrue(plan.toUpdate[0].isFavorite)
        assertEquals(1L, plan.toUpdate[0].id)
    }

    @Test
    fun formatVariantDoesNotDuplicate() {
        val existing = listOf(stored(1, "Rumi", "9775663225", lookup = null))
        val device = listOf(device("Rumi", "+91 97756 63225", lookup = "lk9"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertTrue(plan.toInsert.isEmpty())
        assertEquals(1, plan.toUpdate.size)
        assertEquals("lk9", plan.toUpdate[0].deviceLookupKey)
    }

    @Test
    fun secondaryNumberMatches() {
        val existing = listOf(
            stored(1, "Rumi", "1111111111", lookup = null)
                .copy(secondaryNumber = "9775663225")
        )
        val device = listOf(device("Rumi", "+919775663225", lookup = "lk2"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertTrue(plan.toInsert.isEmpty())
    }

    @Test
    fun phoneBookDeletionPropagatesRingivaOnlyKept() {
        val existing = listOf(
            stored(1, "Device Gone", "9775663225", lookup = "lk1"),
            stored(2, "Ringiva Only", "8001274049", deviceContact = false),
            stored(3, "Still There", "9000000001", lookup = "lk3")
        )
        val device = listOf(device("Still There", "9000000001", lookup = "lk3"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertEquals(listOf(1L), plan.toDeleteIds)
    }

    @Test
    fun failedOrEmptyReadDeletesNothing() {
        val existing = listOf(stored(1, "A", "9775663225", lookup = "lk1"))
        val failed = ContactsReconcile.reconcile(existing, emptyList(), emptySet(), false)
        assertTrue(failed.toDeleteIds.isEmpty())
        val empty = ContactsReconcile.reconcile(existing, emptyList(), emptySet(), true)
        assertTrue(empty.toDeleteIds.isEmpty())
    }

    @Test
    fun tombstonePreventsResurrection() {
        val device = listOf(device("Deleted In Ringiva", "9775663225", lookup = "lk1"))
        val tombstones = ContactsReconcile.tombstoneKeysFor(device[0])
        val plan = ContactsReconcile.reconcile(emptyList(), device, tombstones, true)
        assertTrue(plan.toInsert.isEmpty())
        assertEquals(1, plan.skippedTombstoned)
    }

    @Test
    fun duplicatesMergeFavourite() {
        val existing = listOf(
            stored(1, "Rumi", "9775663225", lookup = "lk1", favourite = false),
            stored(2, "Rumi", "+919775663225", lookup = "lk1", favourite = true)
        )
        val device = listOf(device("Rumi", "9775663225", lookup = "lk1"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertEquals(listOf(1L), plan.toDeleteIds)
        assertEquals(1, plan.toUpdate.size)
        assertEquals(2L, plan.toUpdate[0].id)
        assertTrue(plan.toUpdate[0].isFavorite)
    }

    @Test
    fun sharedNumberSecondPersonInserts() {
        val existing = listOf(stored(1, "Person A", "9775663225", lookup = "lkA"))
        val device = listOf(
            device("Person A", "9775663225", lookup = "lkA", contactId = 100L),
            device("Person B", "9775663225", lookup = "lkB", contactId = 200L)
        )
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertEquals(1, plan.toInsert.size)
        assertEquals("Person B", plan.toInsert[0].name)
        assertTrue(plan.toDeleteIds.isEmpty())
    }

    @Test
    fun ringivaOnlyLinksByNumberPreservingFields() {
        val existing = listOf(
            stored(1, "My Name For Rumi", "9775663225",
                favourite = true, deviceContact = false)
        )
        val device = listOf(device("Rumi", "+919775663225", lookup = "lk1"))
        val plan = ContactsReconcile.reconcile(existing, device, emptySet(), true)
        assertTrue(plan.toInsert.isEmpty())
        assertEquals(1, plan.toUpdate.size)
        assertTrue(plan.toUpdate[0].isDeviceContact)
        assertTrue(plan.toUpdate[0].isFavorite)
        assertEquals("lk1", plan.toUpdate[0].deviceLookupKey)
    }
}
