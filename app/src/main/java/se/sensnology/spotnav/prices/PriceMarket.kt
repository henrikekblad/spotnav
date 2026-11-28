package se.sensnology.spotnav.prices

import java.time.ZoneId
import java.util.Locale

/** One selectable area, as the relay's catalogue describes it. */
data class PriceMarket(
    val id: String,
    val countries: List<String>,
    val name: String,
    val tz: String,
    val currency: String,
    val majorUnit: String,
    val minorUnit: String,
    val vatPercent: Double? = null,
    val suggestedTax: Double? = null,
    val suggestedGridFee: Double? = null,
    /**
     * The zone whose calendar day one relay day file covers (contract v2's `market_tz`); equal to [tz]
     * for every area of a v1 list. Great Britain is shown in London and published on the Paris calendar.
     */
    val marketTz: String = tz,
    /** The fiscal parts the published price already contains: locked as included, never added. */
    val included: Set<IncludedPart> = emptySet(),
    /** Where the prices come from (v2), shown under the area choice; `null` from a v1 list. */
    val source: AreaSource? = null,
    /** When tomorrow's prices are expected (v2's `publication`); 13:00 Brussels when none is stated. */
    val publication: AreaPublication = AreaPublication.DEFAULT,
    /** How to ask ENTSO-E for this area's prices; `null` when the bundled list names no route. */
    val entsoe: EntsoeRoute? = null
) {
    /** The zone this area's days are rendered in. */
    val zoneId: ZoneId get() = ZoneId.of(tz)

    /** The zone of the relay's market-day files for this area. */
    val marketZoneId: ZoneId get() = ZoneId.of(marketTz)

    /**
     * The area's name with each of its countries' English names written in [locale] ("Netherlands – Zonneplan"
     * is "Nederländerna – Zonneplan" in Swedish); the rest of the name is the catalogue's own.
     */
    fun localizedName(locale: Locale): String {
        var text = name
        for (code in countries) {
            val country = Locale("", code)
            val english = country.getDisplayCountry(Locale.ENGLISH)
            if (english.isNotEmpty() && english != code) text = text.replace(english, country.getDisplayCountry(locale))
        }
        return text
    }

    /**
     * The picker's label: `"SE4 – Malmö"` for an area whose id is a plain bidding-zone code. An id that is
     * not one (`GB-C`, `NL-ZONNEPLAN`, `IT-NORTH`) is not said at all: the name stands alone, as written in
     * [locale] (`"GB C – London"`, `"Nederländerna – Zonneplan"`).
     */
    fun selectorLabel(locale: Locale = PriceMarkets.labelLocale): String =
        if ('-' in id) localizedName(locale) else "$id – ${localizedName(locale)}"

    val selectorLabel: String get() = selectorLabel(PriceMarkets.labelLocale)

    /** Whether the published price already contains [part]. */
    fun includes(part: IncludedPart): Boolean = part in included

    /** Whether this area is in Great Britain (its countries include GB): distances are then written in miles. */
    val inGreatBritain: Boolean get() = countries.any { it.equals(GREAT_BRITAIN, ignoreCase = true) }

    /**
     * The unit of a price that has been through `WidgetSettings.apply`, which is `local major x
     * 100` plus the minor-unit tax and grid fee: the number is in the area's **minor** unit, so the
     * label is too.
     */
    val appliedPriceUnit: String get() = "$minorUnit/kWh"

    /** Whether this area covers [region] (an ISO 3166-1 alpha-2 code, case-insensitive). */
    fun covers(region: String): Boolean =
        region.isNotBlank() && countries.any { it.equals(region, ignoreCase = true) }

    /**
     * The heading this area is listed under: the local region when the area covers it, otherwise
     * the area's own first country.
     */
    fun heading(region: String): String =
        countries.firstOrNull { it.equals(region, ignoreCase = true) } ?: countries.first()

    companion object {
        /** The app's own shape for one validated catalogue entry. */
        internal fun of(area: RelayArea): PriceMarket = PriceMarket(
            id = area.id,
            countries = area.countries,
            name = area.name,
            tz = area.tz,
            currency = area.currency,
            majorUnit = area.majorUnit,
            minorUnit = area.minorUnit,
            vatPercent = area.vatPercent,
            suggestedTax = area.suggestedTax,
            suggestedGridFee = area.suggestedGridFee,
            marketTz = area.marketTz,
            included = area.included,
            source = area.source,
            publication = area.publication,
            entsoe = area.entsoe
        )

        /** The country code of the Great Britain regions (Octopus Agile). */
        const val GREAT_BRITAIN = "GB"
    }
}

/** The catalogue the app is currently using: the bundled area list, or nothing when it refused to load. */
object PriceMarkets {
    /** The language area names are written in: the app's own (set where the language is chosen). */
    @Volatile
    var labelLocale: java.util.Locale = java.util.Locale.ENGLISH
    @Volatile
    private var current: List<PriceMarket> = emptyList()

    /** Every area currently selectable, in catalogue order. */
    val all: List<PriceMarket> get() = current

    /** Replace the catalogue atomically. */
    fun replace(areas: List<PriceMarket>) {
        current = areas
    }

    /**
     * Areas a paired charger's Home Assistant named in its `price_days` answer, for an id the held list
     * lacks (design 2.3): its zone, currency and units stay known. Never consulted before the list, so
     * Home Assistant's market calendar never replaces the list's own for an area the list has.
     */
    private val fromHomeAssistant = java.util.concurrent.ConcurrentHashMap<String, PriceMarket>()

    /** Remember [area] as Home Assistant states it, for [find]. */
    fun learn(area: PriceMarket) {
        fromHomeAssistant[area.id] = area
    }

    /** The area with this id: the held list's, else one Home Assistant named; or `null`. */
    fun find(area: String): PriceMarket? = current.firstOrNull { it.id == area } ?: fromHomeAssistant[area]

    /** Forget what Home Assistant named. For tests. */
    internal fun forgetLearnedForTest() {
        fromHomeAssistant.clear()
    }
}

/**
 * How an area is chosen and listed, as pure functions of a catalogue and a region, so every rule
 * below is a JVM test rather than something only visible on a phone.
 */
internal object AreaSelection {
    /**
     * The defaults today's regions already had, each used only when that exact id exists in the
     * catalogue: a default that names an area the relay does not serve is not a default, it is the
     * bug this replaces.
     */
    private val LOCALE_DEFAULTS = mapOf("SE" to "SE4", "NO" to "NO1", "DK" to "DK1", "FI" to "FI")

    private const val FALLBACK_ID = "SE4"

    /** The area a person in [region] gets with nothing saved. */
    fun defaultArea(areas: List<PriceMarket>, region: String): String? {
        if (areas.isEmpty()) return null
        val upper = region.uppercase(Locale.ROOT)
        LOCALE_DEFAULTS[upper]?.let { preferred ->
            areas.firstOrNull { it.id == preferred }?.let { return it.id }
        }
        // An area on the market itself first: a supplier's own tariff (Tibber, easyEnergy, Zonneplan) needs Home Assistant.
        areas.firstOrNull { it.covers(upper) && it.entsoe != null }?.let { return it.id }
        areas.firstOrNull { it.covers(upper) }?.let { return it.id }
        areas.firstOrNull { it.id == FALLBACK_ID }?.let { return it.id }
        return areas.first().id
    }

    /**
     * The picker's order: areas covering the local region first, then the rest, each group in
     * catalogue order. The list is stable, so an area does not move around under a person's finger
     * when a refresh changes nothing.
     */
    fun orderedForPicker(areas: List<PriceMarket>, region: String): List<PriceMarket> {
        val (local, rest) = areas.partition { it.covers(region) }
        return local + rest
    }

    /** Headings and the areas under them, in first-appearance order over [orderedForPicker]. */
    fun grouped(areas: List<PriceMarket>, region: String): List<Pair<String, List<PriceMarket>>> =
        orderedForPicker(areas, region).groupBy { it.heading(region) }.toList()

    /** A country's name in the person's own language, from Java's locale data. */
    fun countryLabel(country: String, locale: Locale): String {
        val upper = country.uppercase(Locale.ROOT)
        val name = runCatching { Locale("", upper).getDisplayCountry(locale) }.getOrNull()
        return if (name.isNullOrBlank() || name.equals(upper, ignoreCase = true)) upper else name
    }
}
