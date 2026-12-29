package com.owindev.gcs.core.domain.cot

import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute

/**
 * The one address the Cursor on Target output sends to (ADR 0013): a unicast IPv4 [address] and a [port]. It never
 * prints either, so no log can name them.
 */
@ConsistentCopyVisibility
data class CotDestination private constructor(val address: String, val port: Int) {

    /**
     * Whether it is an address the vehicle is heard from on [route], port included (ADR 0013): ArduPilot's UDP server
     * could then answer this output instead of the app. Another port of the same host may be a TAK client's.
     */
    fun isOn(route: VehicleRoute): Boolean = RouteAddress(address, port).let { it == route.pinned || it in route.heard }

    override fun toString(): String = "CotDestination(hidden)"

    companion object {
        /** Where ATAK listens for Cursor on Target over UDP by default. */
        const val DEFAULT_PORT = 4242

        private val PORTS = 1..65_535

        /** 0.x.x.x is "this network"; from 224.0.0.0 on come multicast, the reserved addresses and broadcast. */
        private val UNICAST_FIRST_OCTETS = 1..223
        private val OCTETS = 0..255

        /** No leading zeros, which some parsers read as octal. */
        private val IPV4 = Regex("""(0|[1-9][0-9]{0,2})(\.(0|[1-9][0-9]{0,2})){3}""")

        /**
         * `null` for anything but a unicast IPv4 address in digits and a valid port; a host name is never looked up. A
         * subnet's own broadcast address cannot be told from the address alone: the socket refuses it.
         */
        fun of(address: String, port: Int): CotDestination? =
            if (isUnicastIpv4(address) && port in PORTS) CotDestination(address, port) else null

        private fun isUnicastIpv4(address: String): Boolean {
            if (!IPV4.matches(address)) return false
            val octets = address.split('.').map(String::toInt)
            return octets.first() in UNICAST_FIRST_OCTETS && octets.all { it in OCTETS }
        }
    }
}
