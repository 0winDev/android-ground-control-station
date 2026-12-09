package com.owindev.gcs.core.domain.route.saved

import com.owindev.gcs.core.domain.route.Route

/** A route kept on the device (REQ-059): data, not a judged route, so it is validated again before any upload. */
data class SavedRoute(val id: RouteId, val name: RouteName, val route: Route)

/** The storage's identity of a [SavedRoute], stable across restarts. */
@JvmInline
value class RouteId(val value: Long)

/** An operator's name for a route: trimmed, never blank, at most [MAX_LENGTH] characters. */
@ConsistentCopyVisibility
data class RouteName private constructor(val text: String) {

    companion object {

        /** Fits one line of the route list on a phone in landscape. */
        const val MAX_LENGTH = 64

        /** [text] trimmed as a name, or null when it is blank or longer than [MAX_LENGTH]. */
        fun of(text: String): RouteName? {
            val trimmed = text.trim()
            return if (trimmed.isNotEmpty() && trimmed.length <= MAX_LENGTH) RouteName(trimmed) else null
        }
    }
}
