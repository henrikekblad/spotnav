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
        val posted = mapOf(spa.key to day.toEpochMilli().toString())
        val hour = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusSeconds(3600), zone = zone)
        assertEquals(SafetyNotice.Step(emptyList(), emptyList()), hour)
        val almost = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusMillis(SafetyNotice.REMIND_MS - 1), zone = zone)
        assertTrue(almost.post.isEmpty())
        val reminder = SafetyNotice.step(listOf(spa), chosen = true, posted = posted, now = day.plusMillis(SafetyNotice.REMIND_MS), zone = zone)
        assertEquals(listOf(spa), reminder.post)
    }

    @Test
    fun itIsTakenOffWhenItIsGoneOrThePhoneTurnedTheEventOff() {
        val posted = mapOf(spa.key to day.toEpochMilli().toString(), heater.key to day.toEpochMilli().toString())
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
        val inTheMorning = SafetyNotice.step(listOf(spa, heater), chosen = true, posted = mapOf(spa.key to night.toEpochMilli().toString()), now = morning, zone = zone)
        assertEquals(listOf(heater), inTheMorning.post)
    }

    @Test
    fun aChargersCaseIsToldOnlyWhereThePhoneFollowsThatCharger() {
        val answer = (PhoneNotificationsCall.answer(200, HaFixtures.json("webhook/phone_notifications_success.json").toString())
            as PhoneNotificationsCall.Outcome.Read).value
        val garageCase = SafetyCase("charger_unread", "charger_unread:entry_a", "", "Garage: check the sensor.", urgent = false)
        val carportCase = SafetyCase("charger_unread", "charger_unread:entry_b", "", "Carport: check the sensor.", urgent = false)
        val garage = garageCase.copy(event = "charger_unread")
        val carport = carportCase.copy(event = "charger_unread")
        assertEquals(listOf(spa, garage, carport), SafetyCase.told(listOf(spa, garage, carport), answer))
        assertEquals(listOf(spa, garage), SafetyCase.told(listOf(spa, garage, carport), answer.copy(chargers = listOf("entry_a"))))
        // The charger's unread current is the charger's own event: heard by that switch, not by Safety.
        assertEquals(listOf(spa), SafetyCase.told(listOf(spa, garage), answer.copy(events = listOf("safety"))))
        assertEquals(listOf(garage), SafetyCase.told(listOf(spa, garage), answer.copy(events = listOf("charger_unread"))))
        assertTrue(answer.wants(PhoneNotificationsCall.SAFETY) && answer.wants(PhoneNotificationsCall.CHARGER_UNREAD))
        // A Home Assistant that does not say the event: by the case.
        assertEquals("charger_unread", SafetyCase.of(listOf(Heat.Note("safety", mapOf("case" to "charger_unread", "message" to "x")))).single().event)
    }

    @Test
    fun whatIsPostedIsKeptAsTextAndAnythingElseReadsAsNone() {
        val posted = mapOf("spa_frost" to "spa_frost@2026-11-30T12:00:00+00:00", "relay_left:switch.a" to "2")
        assertEquals(posted, SafetyNotifications.decode(SafetyNotifications.encode(posted)))
        // What the first version of this kept (a number) still reads.
        assertEquals(mapOf("spa_frost" to "17"), SafetyNotifications.decode("{\"spa_frost\": 17}"))
        assertEquals(emptyMap<String, String>(), SafetyNotifications.decode(null))
        assertEquals(emptyMap<String, String>(), SafetyNotifications.decode("not json"))
    }

    @Test
    fun theDailyReminderFollowsHomeAssistantsOwnTelling() {
        val first = "2026-11-30T12:00:00+00:00"
        val told = spa.copy(toldAt = first)
        val posted = mapOf(spa.key to SafetyNotice.mark(told, day))
        // The same telling, however long ago this phone posted it: nothing; Home Assistant told it again: posted again.
        assertTrue(SafetyNotice.step(listOf(told), true, posted, day.plusMillis(3 * SafetyNotice.REMIND_MS), zone).post.isEmpty())
        val again = spa.copy(toldAt = "2026-12-01T12:00:00+00:00")
        assertEquals(listOf(again), SafetyNotice.step(listOf(again), true, posted, day.plusSeconds(86_400), zone).post)
        // Never at night, an urgent one neither: at the first check in the daytime.
        assertTrue(SafetyNotice.step(listOf(again), true, posted, night, zone).post.isEmpty())
        assertEquals(listOf(again), SafetyNotice.step(listOf(again), true, posted, morning, zone).post)
        // The words changed within one occurrence (the battery's): told again, under the same key.
        val stop = SafetyCase("battery_stop", "battery", "", "Stop it.", urgent = true, toldAt = first)
        val contact = mapOf("battery" to SafetyNotice.mark(stop.copy(case = "battery_contact"), day))
        assertEquals(listOf(stop), SafetyNotice.step(listOf(stop), true, contact, day.plusSeconds(600), zone).post)
        // Posted on the wake-up before Home Assistant said when it told: that telling is this one, not a second.
        val early = mapOf(spa.key to day.toEpochMilli().toString())
        assertTrue(SafetyNotice.step(listOf(told), true, early, day.plusSeconds(60), zone).post.isEmpty())
    }

    @Test
    fun aChangedCodeIsPostedAsAFirstTellingAlsoAtNight() {
        val contact = SafetyCase("battery_contact", "battery", "SpotNav · Safety", "Lost contact.", urgent = true, toldAt = "2026-11-30T21:00:00+00:00")
        val stop = SafetyCase("battery_stop", "battery", "SpotNav · Safety", "Cannot stop.", urgent = true, toldAt = "2026-11-30T21:00:00+00:00")
        val posted = mapOf("battery" to SafetyNotice.mark(contact, night))
        assertEquals(listOf(stop), SafetyNotice.step(listOf(stop), chosen = true, posted = posted, now = night, zone = zone).post)
        assertTrue(SafetyNotice.step(listOf(contact), chosen = true, posted = posted, now = night, zone = zone).post.isEmpty())
    }

    @Test
    fun theAppSaysItShowsTheSafetyNoticesAndTheChargersUnreadCurrent() {
        assertTrue("safety" in PhoneNotificationsSync.SHOWS && "charger_unread" in PhoneNotificationsSync.SHOWS)
    }

    @Test
    fun theHousePageReadsTheWarningsAndAnOlderHomeAssistantHasNone() {
        val list = org.json.JSONArray("[{\"case\": \"spa_frost\", \"message\": \"Check the spa.\"}, {\"case\": \"later\"}, 7]")
        assertEquals(listOf("Check the spa."), se.sensnology.spotnav.ha.house.HouseRead.safetyLines(list))
        assertEquals(emptyList<String>(), se.sensnology.spotnav.ha.house.HouseRead.safetyLines(null))
    }
}
