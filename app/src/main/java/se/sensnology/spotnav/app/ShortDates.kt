package se.sensnology.spotnav.app

import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

/**
 * Dates with short day and month names, as the card writes them: "tis 6 okt", not Java's "tis 6 okt.". Some
 * languages' abbreviations carry a full stop (Swedish, Danish, Norwegian, Dutch, French, Spanish); the card leaves it
 * out, so these patterns hold no other full stop.
 */
object ShortDates {
    /** [value] in [pattern] ("EEE d MMM", "LLL yyyy") and [locale], without the abbreviations' full stops. */
    fun format(pattern: String, locale: Locale, value: TemporalAccessor): String =
        format(DateTimeFormatter.ofPattern(pattern, locale), value)

    /** [value] by [formatter], without the abbreviations' full stops. */
    fun format(formatter: DateTimeFormatter, value: TemporalAccessor): String = clean(formatter.format(value))

    /** [text] without full stops ("okt." is "okt"); only for text whose pattern has no full stop of its own. */
    fun clean(text: String): String = text.replace(".", "")
}
