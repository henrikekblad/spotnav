package se.sensnology.spotnav.app

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import se.sensnology.spotnav.ha.settings.DepartureText
import se.sensnology.spotnav.ui.charging.ChargingPhasesText

/** Short day and month names as the card writes them, without the full stop Java puts after some abbreviations. */
class ShortDatesTest {
    private val october = LocalDate.of(2026, 10, 6)
    private val swedish = Locale.forLanguageTag("sv")

    @Test fun aSwedishShortMonthHasNoFullStop() {
        assertEquals("tis 6 okt", ShortDates.format("EEE d MMM", swedish, october))
        assertEquals("6 okt", ShortDates.format("d MMM", swedish, october))
        assertEquals("okt 2026", ShortDates.format("LLL yyyy", swedish, october))
        assertEquals("tis 6 okt 14:12", ShortDates.format("EEE d MMM HH:mm", swedish, october.atTime(14, 12).atZone(ZoneId.of("Europe/Stockholm"))))
    }

    @Test fun otherLanguagesLoseTheirAbbreviationsFullStopsToo() {
        assertEquals("Tue 6 Oct", ShortDates.format("EEE d MMM", Locale.UK, october))
        assertEquals(false, ShortDates.format("EEE d MMM", Locale.forLanguageTag("da"), october).contains("."))
        assertEquals(false, ShortDates.format("EEE d MMM", Locale.forLanguageTag("nl"), october).contains("."))
    }

    @Test fun theAppsShortDatesUseIt() {
        assertEquals("tis 6 okt", DepartureText.day(october, LocalDate.of(2026, 10, 1), swedish, "idag", "imorgon"))
        assertEquals("okt", ChargingPhasesText.monthAbbreviation(october, swedish))
    }
}
