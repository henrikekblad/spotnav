package se.sensnology.spotnav.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ha.client.PhoneNotificationsCall
import se.sensnology.spotnav.ha.heat.Heat
import se.sensnology.spotnav.testing.HaFixtures
import java.time.Instant
import java.time.ZoneId

class SafetyNoticeTest {
    private val zone = ZoneId.of("Europe/Stockholm")
    private val day = Instant.parse("2026-11-30T12:00:00Z")
    private val night = Instant.parse("2026-11-30T22:30:00Z")
    private val morning = Instant.parse("2026-12-01T06:00:00Z")

    private fun note(case: String, key: String = case, urgent: Boolean = true, message: String? = "Check it.") = Heat.Note(
        "safety", mapOf("case" to case, "key" to key, "title" to "SpotNav · Safety", "message" to message, "since" to "2026-11-30T12:00:00+00:00", "urgent" to urgent)
    )

    private val spa = SafetyCase("spa_frost", "spa_frost", "SpotNav · Safety", "Check it.", urgent = true)
    private val heater = SafetyCase("water_heater_off", "water_heater_off:switch.vv", "SpotNav · Safety", "Check it.", urgent = false)

    @Test
    fun theCasesAreReadFromTheHeatPagesNotes() {
        val notes = listOf(
            Heat.Note("water_heater_not_full", mapOf("name" to "VV")),
            note("spa_frost"),
            note("a_later_case", key = "a_later_case:x", urgent = false),
            note("sauna_on", message = null),
            Heat.Note("safety", mapOf("message" to "No case"))
        )
        assertEquals(
            listOf(spa, SafetyCase("a_later_case", "a_later_case:x", "SpotNav · Safety", "Check it.", urgent = false)),
            SafetyCase.of(notes)
        )
        assertEquals(emptyList<SafetyCase>(), SafetyCase.of(emptyList()))
    }

    @Test
    fun aCaseIsPostedOnceAndAgainAfterADay() {
        val first = SafetyNotice.step(listOf(spa), chosen = true, posted = emptyMap(), now = day, zone = zone)
        assertEquals(listOf(spa), first.post)
        val posted = mapOf(spa.key to day.toEpochMilli())
        val hour = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusSeconds(3600), zone = zone)
        assertEquals(SafetyNotice.Step(emptyList(), emptyList()), hour)
        val almost = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusMillis(SafetyNotice.REMIND_MS - 1), zone = zone)
        assertTrue(almost.post.isEmpty())
        val reminder = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusMillis(SafetyNotice.REMIND_MS), zone = zone)
        assertEquals(listOf(spa), reminder.post)
    }

    @Test
    fun itIsTakenOffWhenItIsGoneOrThePhoneTurnedTheEventOff() {
        val posted = mapOf(spa.key to day.toEpochMilli(), heater.key to day.toEpochMilli())
        val gone = SafetyNotice.step(listOf(heater), chosen = true, posted = posted, now = day.plusSeconds(900), zone = zone)
        assertEquals(SafetyNotice.Step(emptyList(), listOf(spa.key)), gone)
        val off = SafetyNotice.step(listOf(spa, heater), chosen = false, posted = posted, now = day.plusSeconds(900), zone = zone)
        assertEquals(SafetyNotice.Step(emptyList(), listOf(spa.key, heater.key)), off)
        assertEquals(SafetyNotice.Step(emptyList(), emptyList()), SafetyNotice.step(listOf(spa), chosen = false, posted = emptyMap(), now = day, zone = zone))
    }

    @Test
    fun onlyAnUrgentCaseIsPostedAtNight() {
        val atNight = SafetyNotice.step(listOf(spa, heater), chosen = true, posted = emptyMap(), now = night, zone = zone)
        assertEquals(listOf(spa), atNight.post)
        val inTheMorning = SafetyNotice.step(listOf(spa, heater), chosen = true, posted = mapOf(spa.key to night.toEpochMilli()), now = morning, zone = zone)
        assertEquals(listOf(heater), inTheMorning.post)
    }

    @Test
    fun aChargersCaseIsToldOnlyWhereThePhoneFollowsThatCharger() {
        val answer = (PhoneNotificationsCall.answer(200, HaFixtures.json("webhook/phone_notifications_success.json").toString())
            as PhoneNotificationsCall.Outcome.Read).value
        val garage = SafetyCase("charger_unread", "charger_unread:entry_a", "", "Garage: check the sensor.", urgent = false)
        val carport = SafetyCase("charger_unread", "charger_unread:entry_b", "", "Carport: check the sensor.", urgent = false)
        assertEquals(listOf(spa, garage, carport), SafetyCase.told(listOf(spa, garage, carport), answer))
        assertEquals(listOf(spa, garage), SafetyCase.told(listOf(spa, garage, carport), answer.copy(chargers = listOf("entry_a"))))
        assertTrue(answer.wants(PhoneNotificationsCall.SAFETY))
    }

    @Test
    fun whatIsPostedIsKeptAsTextAndAnythingElseReadsAsNone() {
        val posted = mapOf("spa_frost" to 1L, "relay_left:switch.a" to 2L)
        assertEquals(posted, SafetyNotifications.decode(SafetyNotifications.encode(posted)))
        assertEquals(emptyMap<String, Long>(), SafetyNotifications.decode(null))
        assertEquals(emptyMap<String, Long>(), SafetyNotifications.decode("not json"))
    }

    @Test
    fun theAppSaysItShowsTheSafetyNotices() {
        assertTrue("safety" in PhoneNotificationsSync.SHOWS)
    }
}
