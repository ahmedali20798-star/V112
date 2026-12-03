package com.canon.multicampro.data.driver

import java.io.IOException

/** Test the existing PTP session after a GeneralError from PC RemoteMode.
 * Do not treat that error as success or bypass authentication. EventMode must succeed.
 * Never retry arbitrary vendor arguments or continue after access denied.
 */
internal object PtpStartup {
    enum class Mode { REMOTE_ACCEPTED, REMOTE_UNCONFIRMED }
    fun initialize(send: (Int, IntArray) -> Int): Mode {
        val remote = send(0x9114, intArrayOf(1))
        val mode = when (remote) {
            0x2001 -> Mode.REMOTE_ACCEPTED
            0x2002 -> Mode.REMOTE_UNCONFIRMED
            else -> throw IOException("SetRemoteMode rejected: 0x${remote.toString(16)}")
        }
        val event = send(0x9115, intArrayOf(1))
        if (event != 0x2001) throw IOException("SetEventMode rejected: 0x${event.toString(16)}")
        return mode
    }
    fun canProbeEvf(code: Int): Boolean = code in setOf(0x2001, 0x2002, 0x2019, 0xA102)
}
