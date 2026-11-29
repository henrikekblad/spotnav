package se.sensnology.spotnav.ui.settings

import se.sensnology.spotnav.R
import se.sensnology.spotnav.ha.dashboard.DashboardPriceProvider

/**
 * What a paired phone's Electricity price card says about Home Assistant's `prices.provider` (design 5.4): the
 * source line ("Prices from Nord Pool (via Home Assistant)"), and Home Assistant's notice when the area has no
 * source of its own, in the card's words. The notice's one action here is to open Home Assistant: the fix (an
 * integration, the ENTSO-E key) is made there, where it lives. Pure: the card hands in the block and the area.
 */
internal object HaPriceProviderText {
    /** One sentence: a string resource and its arguments, in order. */
    data class Sentence(val text: Int, val args: List<String> = emptyList())

    private val LINES = mapOf(
        "nordpool" to R.string.ha_price_provider_nordpool,
        "entsoe" to R.string.ha_price_provider_entsoe,
        "pvpc" to R.string.ha_price_provider_pvpc,
        "octopus" to R.string.ha_price_provider_octopus,
        "zonneplan" to R.string.ha_price_provider_zonneplan,
        "omie" to R.string.ha_price_provider_omie,
        "energyzero" to R.string.ha_price_provider_energyzero,
        "easyenergy" to R.string.ha_price_provider_easyenergy,
        "tibber" to R.string.ha_price_provider_tibber,
        "price_sensor" to R.string.ha_price_provider_price_sensor,
        "relay" to R.string.ha_price_provider_relay
    )

    /** The source line, or `null` for no source or one this app has no words for. */
    fun line(provider: DashboardPriceProvider?): Int? = provider?.key?.let(LINES::get)

    /**
     * Home Assistant's notice in words, with [area] (the area as the card names it) filled in, or `null` for no
     * notice or a code this app has no words for (the card shows none for it either).
     */
    fun notice(provider: DashboardPriceProvider?, area: String): Sentence? {
        val notice = provider?.notice ?: return null
        val region = notice.params["region"].orEmpty()
        val integration = notice.params["integration"].orEmpty()
        return when (notice.code) {
            "add_nordpool" -> Sentence(R.string.ha_price_notice_add_nordpool, listOf(area))
            "nordpool_not_loaded" -> Sentence(R.string.ha_price_notice_nordpool_not_loaded)
            "nordpool_custom" -> Sentence(R.string.ha_price_notice_nordpool_custom)
            "add_entsoe_key" -> Sentence(R.string.ha_price_notice_add_entsoe_key, listOf(area))
            "entsoe_key_rejected" -> Sentence(R.string.ha_price_notice_entsoe_key_rejected)
            "add_pvpc" -> Sentence(R.string.ha_price_notice_add_pvpc)
            "pvpc_not_loaded" -> Sentence(R.string.ha_price_notice_pvpc_not_loaded)
            "add_octopus" -> Sentence(R.string.ha_price_notice_add_octopus, listOf(area))
            "octopus_not_loaded" -> Sentence(R.string.ha_price_notice_octopus_not_loaded)
            "octopus_no_agile" -> Sentence(R.string.ha_price_notice_octopus_no_agile, listOf(area))
            "octopus_region_mismatch" -> Sentence(R.string.ha_price_notice_octopus_region_mismatch, listOf(region, area))
            "add_zonneplan" -> Sentence(R.string.ha_price_notice_add_zonneplan, listOf(area))
            "zonneplan_not_loaded" -> Sentence(R.string.ha_price_notice_zonneplan_not_loaded)
            "zonneplan_no_tariff" -> Sentence(R.string.ha_price_notice_zonneplan_no_tariff, listOf(area))
            "zonneplan_area" -> Sentence(R.string.ha_price_notice_zonneplan_area)
            "add_supplier" -> Sentence(R.string.ha_price_notice_add_supplier, listOf(area, integration))
            "supplier_not_ready" -> Sentence(R.string.ha_price_notice_supplier_not_ready, listOf(integration))
            "source_missing" -> Sentence(R.string.ha_price_notice_source_missing, listOf(area))
            else -> null
        }
    }
}
