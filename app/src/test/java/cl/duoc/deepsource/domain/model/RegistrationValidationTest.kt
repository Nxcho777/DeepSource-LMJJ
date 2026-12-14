package cl.duoc.deepsource.domain.model

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class RegistrationValidationTest {
    private val friday = LocalDate.parse("2026-12-11")
    private fun dates(day: LocalDate) = RegistrationDates(Clock.fixed(Instant.parse("${day}T12:00:00Z"), ZoneOffset.UTC))

    @Test
    fun invalidValuesAreReportedOnTheirOwnFields() {
        val invalid = validateRegistration(parseRegistrationDate("2026-02-30"), "-1", "60", " ", "x".repeat(2001), dates(friday))
        assertFalse(invalid.valid)
        listOf(invalid.date, invalid.hours, invalid.minutes, invalid.task, invalid.description).forEach { assertNotNull(it) }
        assertNull(invalid.duration)
        assertFalse(validateRegistration(friday, "00", "00", "task", "", dates(friday)).valid)
        assertNotNull(validateRegistration(friday, "00", "00", "task", "", dates(friday)).duration)
        assertEquals(0, registrationDuration("999999999999", "30"))
        assertEquals(0, registrationDuration("23", "n/a"))
        assertEquals(1439, registrationDuration("23", "59"))
    }

    @Test
    fun calendarUsesBusinessDaysAndTheSameLimitsForRestoredValues() {
        val policy = dates(friday)
        assertEquals(friday, policy.defaultDate)
        assertEquals(friday, dates(friday.plusDays(1)).defaultDate)
        assertEquals(friday, dates(friday.plusDays(2)).defaultDate)
        assertEquals(LocalDate.parse("2026-11-30"), policy.earliest)
        for (day in listOf(policy.earliest, friday)) {
            assertTrue(validateRegistration(day, "0", "01", "task", "x".repeat(2000), policy).valid)
        }
        for (day in listOf(policy.earliest.minusDays(1), friday.minusDays(5), friday.plusDays(3))) {
            assertNotNull(validateRegistration(day, "0", "01", "task", "", policy).date)
        }
    }

    @Test
    fun projectAndTaskApplyTheCorrectRequiredFields() {
        val project = validateCatalogFields("", "", "", 0, 16)
        assertFalse(project.valid)
        listOf(project.name, project.client, project.description, project.hours, project.icon).forEach { assertNotNull(it) }
        assertTrue(validateCatalogFields(" Nombre ", " Cliente ", "Detalle", 100000, 15).valid)
        assertTrue(validateCatalogFields("Tarea", null, "", 1).valid)
        assertNotNull(validateCatalogFields("x".repeat(256), null, "x".repeat(4001), null).description)
        assertNotNull(profileNameError(" "))
        assertNotNull(profileNameError("x".repeat(101)))
        assertNull(profileNameError(" " + "x".repeat(100) + " "))
    }
}
