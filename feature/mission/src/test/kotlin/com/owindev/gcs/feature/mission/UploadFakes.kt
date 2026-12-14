package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

/** No vehicle and no upload, for tests of the rest of the editor. */
internal fun noUploads(): UploadSources {
    val uploads: RouteUploadRepository = mockk()
    val commands: CommandRepository = mockk()
    val reads: MissionReadRepository = mockk()
    every { uploads.state } returns MutableStateFlow(null)
    every { commands.commandKey } returns MutableStateFlow(null)
    every { reads.read } returns MutableStateFlow(MissionRead.Unknown(UnknownReason.NotRead))
    return UploadSources(uploads, commands, reads, MissionComparator())
}
