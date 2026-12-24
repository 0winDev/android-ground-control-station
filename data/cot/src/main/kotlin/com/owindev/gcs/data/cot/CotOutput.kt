package com.owindev.gcs.data.cot

/** The Cursor on Target output's one job, run by the app for as long as it lives, whatever screen is open. */
interface CotOutput {

    /** Sends the active vehicle's position while the output is on (REQ-070), until cancelled. */
    suspend fun run()
}
