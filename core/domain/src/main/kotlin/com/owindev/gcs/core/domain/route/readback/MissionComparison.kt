package com.owindev.gcs.core.domain.route.readback

/** What [MissionComparator] says of a route and the vehicle's mission (REQ-058): only [Matches] lets a route start. */
sealed interface MissionComparison {

    /** The vehicle's mission is not known on the current key. */
    data object Unknown : MissionComparison

    data object Matches : MissionComparison

    /** Every difference found, never empty. */
    data class Differs(val differences: List<MissionDifference>) : MissionComparison
}

/** An `item` is the index in `Route.items`; the vehicle holds it as seq `item + 1`, after home. */
sealed interface MissionDifference {

    /** The local route has no items, so nothing can match it. */
    data object EmptyRoute : MissionDifference

    /** Both counts are without home. */
    data class ItemCount(val route: Int, val vehicle: Int) : MissionDifference

    data class Kind(val item: Int) : MissionDifference

    data class Position(val item: Int) : MissionDifference

    data class Altitude(val item: Int) : MissionDifference

    data class Hold(val item: Int) : MissionDifference
}
