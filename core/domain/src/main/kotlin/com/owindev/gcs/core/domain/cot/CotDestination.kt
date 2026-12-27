package com.owindev.gcs.core.domain.cot

/**
 * The one address the Cursor on Target output sends to (ADR 0013): a unicast IPv4 [address] and a [port]. It never
 * prints either, so no log can name them.
 */
@ConsistentCopyVisibility
data class CotDestination private constructor(val address: String, val port: Int) {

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
