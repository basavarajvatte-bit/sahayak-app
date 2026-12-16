package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleLogicTest {
    private val day = 1_800_000_000_000L

    private fun person(name: String, at: Long = day, now: Long = 1L) =
        PeopleLogic.create(PeopleLogic.PERSON, name, "likes chai", "Tuljapur temple", at, now)

    private fun place(name: String, at: Long = day, now: Long = 1L) =
        PeopleLogic.create(PeopleLogic.PLACE, name, "", "Solapur", at, now)

    @Test fun roundTripKeepsEverything() {
        val list = listOf(person("Atul"), place("Fort"))
        assertEquals(list, PeopleLogic.decode(PeopleLogic.encode(list)))
    }

    @Test fun badTextGivesEmptyList() {
        assertTrue(PeopleLogic.decode("not json").isEmpty())
        assertTrue(PeopleLogic.decode("[{\"id\":\"\",\"name\":\"x\",\"kind\":\"person\"}]").isEmpty())
    }

    @Test fun newerChangeWinsOnMerge() {
        val old = person("Atul", now = 10)
        val renamed = PeopleLogic.edit(old, "Atul Patil", "", "", 20)
        val merged = PeopleLogic.merge(listOf(old), listOf(renamed))
        assertEquals(1, merged.size)
        assertEquals("Atul Patil", merged[0].name)
        assertEquals("Atul Patil", PeopleLogic.merge(listOf(renamed), listOf(old))[0].name)
    }

    @Test fun deleteSpreadsToOtherPhone() {
        val old = person("Atul", now = 10)
        val gone = PeopleLogic.remove(old, 20)
        val merged = PeopleLogic.merge(listOf(old), listOf(gone))
        assertTrue(PeopleLogic.visible(merged, null, "").isEmpty())
    }

    @Test fun entriesFromBothSidesAreKept() {
        val merged = PeopleLogic.merge(listOf(person("A")), listOf(place("B")))
        assertEquals(2, merged.size)
    }

    @Test fun filtersByKindAndSearchNewestFirst() {
        val list = listOf(person("Atul", at = 100), person("Ravi", at = 300), place("Atul Fort", at = 200))
        assertEquals(listOf("Ravi", "Atul"), PeopleLogic.visible(list, PeopleLogic.PERSON, "").map { it.name })
        assertEquals(listOf("Atul Fort"), PeopleLogic.visible(list, PeopleLogic.PLACE, "").map { it.name })
        assertEquals(listOf("Atul Fort", "Atul"), PeopleLogic.visible(list, null, "ATUL").map { it.name })
        assertEquals(3, PeopleLogic.visible(list, null, "").size)
        assertEquals(2, PeopleLogic.visible(list, null, "temple").size)
    }

    @Test fun markdownListsBothSections() {
        val text = PeopleLogic.markdown(listOf(person("Atul"), place("Fort")))
        assertTrue(text.contains("## People I met (1)"))
        assertTrue(text.contains("## Places I visited (1)"))
        assertTrue(text.contains("**Atul** - Tuljapur temple"))
        assertTrue(text.contains("2027"))
    }
}
