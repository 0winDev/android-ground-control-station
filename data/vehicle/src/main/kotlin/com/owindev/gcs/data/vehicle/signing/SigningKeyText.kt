package com.owindev.gcs.data.vehicle.signing

import java.security.MessageDigest
import java.security.SecureRandom

/** The text the operator types in Mission Planner, and the key it stands for. */
internal object SigningKeyText {

    // RFC 4648's base 32: no 0, 1, 8 or 9 to take for O, I or B.
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val GROUPS = 13
    private const val GROUP_LENGTH = 4

    /** 52 random characters of 5 bits each, 260 bits, in groups of 4 joined by hyphens. */
    fun random(random: SecureRandom): String = List(GROUPS * GROUP_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] }
        .chunked(GROUP_LENGTH) { it.joinToString(separator = "") }
        .joinToString(separator = "-")

    /**
     * SHA-256 of [text] as typed, hyphens included, as Mission Planner's `MAVAuthKeys.AddKey` does
     * (https://github.com/ArduPilot/MissionPlanner/blob/master/ExtLibs/ArduPilot/Mavlink/MAVAuthKeys.cs).
     */
    fun keyOf(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
}
