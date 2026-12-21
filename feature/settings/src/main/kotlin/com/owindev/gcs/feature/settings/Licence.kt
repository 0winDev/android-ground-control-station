package com.owindev.gcs.feature.settings

import androidx.annotation.StringRes

internal class Licence(@StringRes val name: Int, @StringRes val terms: Int, val url: String)

/** The map data, tiles and style, the fonts and the icons the app shows (ADR 0005). */
internal val LICENCES = listOf(
    Licence(
        R.string.settings_licence_osm,
        R.string.settings_licence_osm_terms,
        "https://www.openstreetmap.org/copyright",
    ),
    Licence(
        R.string.settings_licence_openmaptiles,
        R.string.settings_licence_openmaptiles_terms,
        "https://openmaptiles.org/",
    ),
    Licence(
        R.string.settings_licence_openfreemap,
        R.string.settings_licence_openfreemap_terms,
        "https://openfreemap.org/",
    ),
    Licence(
        R.string.settings_licence_osm_liberty,
        R.string.settings_licence_osm_liberty_terms,
        "https://github.com/maputnik/osm-liberty",
    ),
    Licence(
        R.string.settings_licence_fonts,
        R.string.settings_licence_fonts_terms,
        "https://openfontlicense.org/",
    ),
    Licence(
        R.string.settings_licence_material_symbols,
        R.string.settings_licence_material_symbols_terms,
        "https://www.apache.org/licenses/LICENSE-2.0",
    ),
)
