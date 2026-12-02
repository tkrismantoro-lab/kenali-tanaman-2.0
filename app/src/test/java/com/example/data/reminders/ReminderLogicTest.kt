package com.example.data.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderLogicTest {
    private val today = TaskDates.epochDay(2026, 12, 2)

    @Test
    fun isoRoundTrip() {
        assertEquals("2026-12-02", TaskDates.iso(today))
        assertEquals(today + 30, TaskDates.resolve("2027-01-01", null, today))
    }

    @Test
    fun resolvesOldRelativeTextFromCreationDay() {
        val created = today - 5
        assertEquals(created, TaskDates.resolve("Hari ini", created, today))
        assertEquals(created + 1, TaskDates.resolve("Besok", created, today))
        assertEquals(created + 2, TaskDates.resolve("Lusa", created, today))
        assertEquals(created + 3, TaskDates.resolve("3 hari lagi", created, today))
        assertEquals(created + 14, TaskDates.resolve("2 minggu lagi", created, today))
        assertEquals(today, TaskDates.resolve("Hari ini", null, today))
    }

    @Test
    fun labels() {
        assertEquals("Hari ini", TaskDates.label(today, today))
        assertEquals("Besok", TaskDates.label(today + 1, today))
        assertEquals("Terlewat 3 hari", TaskDates.label(today - 3, today))
        assertEquals("Rab, 9 Des", TaskDates.label(today + 7, today))
    }

    @Test
    fun digestIncludesDueAndOverdueOnly() {
        val tasks = listOf(
            ReminderStore.TaskEntry("Siram", "Cabai", today),
            ReminderStore.TaskEntry("Pupuk", "Tomat", today - 2),
            ReminderStore.TaskEntry("Panen", "Pakcoy", today + 1),
        )
        val d = ReminderPlanner.taskDigest(tasks, today)!!
        assertEquals("2 tugas kebun menunggu (1 terlewat)", d.title)
        assertEquals(listOf("Pupuk · Tomat (terlewat)", "Siram · Cabai"), d.lines)
        assertNull(ReminderPlanner.taskDigest(tasks.drop(2), today))
    }

    @Test
    fun trialReminderWindow() {
        val day = ReminderStore.DAY_MS
        val end = 100 * day
        assertFalse(ReminderPlanner.shouldSendTrialReminder(end - 3 * day, end, false))
        assertTrue(ReminderPlanner.shouldSendTrialReminder(end - 2 * day, end, false))
        assertFalse(ReminderPlanner.shouldSendTrialReminder(end - day, end, true))
        assertFalse(ReminderPlanner.shouldSendTrialReminder(end + 1, end, false))
    }
}
