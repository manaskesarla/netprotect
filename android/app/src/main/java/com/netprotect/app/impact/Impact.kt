package com.netprotect.app.impact

/** Every number the estimate is worked out from. All can be changed on the screen. */
data class Assumptions(
    val cameraPrice: Double = 35.98,
    val accessoriesPerPhone: Double = 12.0,
    val wattsPerDevice: Double = 3.0,
    val centsPerKwh: Double = 18.64,
    val cloudPerMonth: Double = 0.0,
    val months: Int = 12,
)

/** Where each starting number comes from. */
val SOURCES = listOf(
    "Camera price: Wyze Cam v4 with a 32 GB card, US dollars, as listed in a web search on 25 December 2026. " +
        "Wyze's page itself could not be opened, so check it. wyze.com/products/wyze-cam-v4",
    "Electricity: US home average for October 2026, preliminary, released 22 December 2026. " +
        "EIA table 5.6.A, eia.gov/electricity/monthly",
    "Cloud: nothing, if use stays inside Firebase's free allowances (for storage 5 GB kept and 100 GB downloaded " +
        "a month, US regions). Read 25 December 2026. firebase.google.com/pricing",
    "Mount and charger (12 dollars a phone) and power use (3 watts a device): our guesses, not from a source. " +
        "A plug-in power meter would replace the second.",
)

data class Estimate(
    val electricityPerDevice: Double,
    /** Keeping the old phones: mounts and chargers, electricity and cloud. */
    val reuse: Double,
    /** Buying as many basic cameras and powering them. */
    val buying: Double,
)

fun estimate(phones: Int, with: Assumptions): Estimate {
    val hours = with.months * 730.0
    val electricity = with.wattsPerDevice / 1000 * hours * with.centsPerKwh / 100
    return Estimate(
        electricity,
        reuse = phones * (with.accessoriesPerPhone + electricity) + with.cloudPerMonth * with.months,
        buying = phones * (with.cameraPrice + electricity),
    )
}
