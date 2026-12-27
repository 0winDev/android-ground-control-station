package com.owindev.gcs.data.vehicle.di

import android.content.Context
import com.owindev.gcs.core.domain.alert.AlertRepository
import com.owindev.gcs.core.domain.alert.AlertRule
import com.owindev.gcs.core.domain.alert.GcsEnergyThresholds
import com.owindev.gcs.core.domain.attention.FlightAttentionRule
import com.owindev.gcs.core.domain.background.BackgroundLinkRule
import com.owindev.gcs.core.domain.battery.BatteryThresholdRepository
import com.owindev.gcs.core.domain.link.LinkRepository
import com.owindev.gcs.core.domain.link.LocalNetworkAccess
import com.owindev.gcs.core.domain.link.UplinkRepository
import com.owindev.gcs.core.domain.link.UplinkRule
import com.owindev.gcs.core.domain.message.MessageRepository
import com.owindev.gcs.core.domain.message.PreArmRule
import com.owindev.gcs.core.domain.message.ShownMessageRule
import com.owindev.gcs.core.domain.preflight.PreflightRepository
import com.owindev.gcs.core.domain.preflight.PreflightRule
import com.owindev.gcs.core.domain.recording.ImportRule
import com.owindev.gcs.core.domain.recording.RecordingRepository
import com.owindev.gcs.core.domain.recording.RecordingRule
import com.owindev.gcs.core.domain.replay.ReplayRepository
import com.owindev.gcs.core.domain.replay.ReplayRule
import com.owindev.gcs.core.domain.route.FlightRouteJudge
import com.owindev.gcs.core.domain.route.RouteProgressRule
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.signing.KeyChangeHoldRepository
import com.owindev.gcs.core.domain.signing.KeyChangeRule
import com.owindev.gcs.core.domain.signing.LinkSecurityRepository
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.telemetry.GroundPositionRule
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.TrailRule
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReader
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.core.domain.vehicle.command.TakeOffAltitudeRule
import com.owindev.gcs.core.transport.DatagramSource
import com.owindev.gcs.core.transport.UdpTransport
import com.owindev.gcs.data.vehicle.alert.DefaultAlertRepository
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoutes
import com.owindev.gcs.data.vehicle.command.DefaultCommandRepository
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.command.PreflightGate
import com.owindev.gcs.data.vehicle.command.PreflightVeto
import com.owindev.gcs.data.vehicle.command.UploadAdmission
import com.owindev.gcs.data.vehicle.link.AndroidLocalNetworkAccess
import com.owindev.gcs.data.vehicle.link.DefaultLinkRepository
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.message.DefaultMessageRepository
import com.owindev.gcs.data.vehicle.message.MessageStore
import com.owindev.gcs.data.vehicle.mission.DefaultMissionReadRepository
import com.owindev.gcs.data.vehicle.mission.DefaultRouteUploadRepository
import com.owindev.gcs.data.vehicle.mission.MissionReadRunner
import com.owindev.gcs.data.vehicle.mission.MissionReads
import com.owindev.gcs.data.vehicle.mission.MissionUploadRunner
import com.owindev.gcs.data.vehicle.parameter.DefaultBatteryThresholdRepository
import com.owindev.gcs.data.vehicle.recording.DefaultRecordingRepository
import com.owindev.gcs.data.vehicle.recording.FlightRecorder
import com.owindev.gcs.data.vehicle.recording.RECORDINGS_FOLDER
import com.owindev.gcs.data.vehicle.recording.RecordingsFolder
import com.owindev.gcs.data.vehicle.replay.DefaultReplayRepository
import com.owindev.gcs.data.vehicle.replay.PipelineClock
import com.owindev.gcs.data.vehicle.replay.TlogDatagramSource
import com.owindev.gcs.data.vehicle.signing.DefaultKeyChangeHoldRepository
import com.owindev.gcs.data.vehicle.signing.DefaultLinkSecurityRepository
import com.owindev.gcs.data.vehicle.signing.DefaultSigningKeyRepository
import com.owindev.gcs.data.vehicle.signing.FrameTally
import com.owindev.gcs.data.vehicle.signing.FrameTimes
import com.owindev.gcs.data.vehicle.signing.HoldGatedSigningKeyRepository
import com.owindev.gcs.data.vehicle.signing.KeystoreSealer
import com.owindev.gcs.data.vehicle.signing.LinkGate
import com.owindev.gcs.data.vehicle.signing.LinkSigning
import com.owindev.gcs.data.vehicle.signing.SIGNING_FOLDER
import com.owindev.gcs.data.vehicle.signing.SigningClock
import com.owindev.gcs.data.vehicle.signing.SigningKeyFile
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import com.owindev.gcs.data.vehicle.state.DefaultVehicleRepository
import com.owindev.gcs.data.vehicle.state.LiveActiveVehicleReader
import com.owindev.gcs.data.vehicle.telemetry.DefaultTelemetryRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.security.SecureRandom
import java.time.Clock
import javax.inject.Singleton
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.plus

// One binding per contract this module implements; splitting them would scatter one module's wiring.
@Suppress("TooManyFunctions")
@Module
@InstallIn(SingletonComponent::class)
abstract class VehicleDataModule {

    @Binds
    internal abstract fun bindLinkRepository(impl: DefaultLinkRepository): LinkRepository

    @Binds
    internal abstract fun bindVehicleRepository(impl: DefaultVehicleRepository): VehicleRepository

    @Binds
    internal abstract fun bindActiveVehicleReader(impl: LiveActiveVehicleReader): ActiveVehicleReader

    @Binds
    internal abstract fun bindCommandRepository(impl: DefaultCommandRepository): CommandRepository

    @Binds
    internal abstract fun bindCommandRoutes(impl: DefaultVehicleRepository): CommandRoutes

    @Binds
    internal abstract fun bindCommandKeys(impl: DefaultVehicleRepository): CommandKeys

    @Binds
    internal abstract fun bindCommandRouteRepository(impl: DefaultVehicleRepository): CommandRouteRepository

    @Binds
    internal abstract fun bindPreflightVeto(impl: PreflightGate): PreflightVeto

    @Binds
    internal abstract fun bindPreflightRepository(impl: PreflightGate): PreflightRepository

    @Binds
    internal abstract fun bindTelemetryRepository(impl: DefaultTelemetryRepository): TelemetryRepository

    @Binds
    internal abstract fun bindMessageRepository(impl: DefaultMessageRepository): MessageRepository

    @Binds
    internal abstract fun bindBatteryThresholdRepository(
        impl: DefaultBatteryThresholdRepository,
    ): BatteryThresholdRepository

    @Binds
    internal abstract fun bindAlertRepository(impl: DefaultAlertRepository): AlertRepository

    @Binds
    internal abstract fun bindUplinkRepository(impl: DefaultUplinkRepository): UplinkRepository

    @Binds
    internal abstract fun bindLiveSource(transport: UdpTransport): DatagramSource

    @Binds
    internal abstract fun bindLocalNetworkAccess(impl: AndroidLocalNetworkAccess): LocalNetworkAccess

    @Binds
    internal abstract fun bindRouteUploadRepository(impl: DefaultRouteUploadRepository): RouteUploadRepository

    @Binds
    internal abstract fun bindUploadAdmission(impl: DefaultCommandRepository): UploadAdmission

    @Binds
    internal abstract fun bindKeyActionAdmission(impl: DefaultCommandRepository): KeyActionAdmission

    @Binds
    internal abstract fun bindKeyChangeHoldRepository(impl: DefaultKeyChangeHoldRepository): KeyChangeHoldRepository

    @Binds
    internal abstract fun bindMissionReadRepository(impl: DefaultMissionReadRepository): MissionReadRepository

    @Binds
    internal abstract fun bindMissionReads(impl: DefaultMissionReadRepository): MissionReads

    @Binds
    internal abstract fun bindSigningKeyRepository(impl: HoldGatedSigningKeyRepository): SigningKeyRepository

    @Binds
    internal abstract fun bindLinkSecurityRepository(impl: DefaultLinkSecurityRepository): LinkSecurityRepository

    @Binds
    internal abstract fun bindTimeSource(clock: PipelineClock): TimeSource.WithComparableMarks

    // One provider per object of a pure Kotlin module, each where its configuration is decided.
    @Suppress("TooManyFunctions")
    companion object {

        /** One transport for the whole app: there is one vehicle link. */
        @Provides
        @Singleton
        fun provideUdpTransport(): UdpTransport = UdpTransport(port = UdpTransport.DEFAULT_PORT)

        /** A failure in one app-wide job must not cancel the others, hence the [SupervisorJob]. */
        @Provides
        @Singleton
        @ApplicationScope
        fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /**
         * One clock for the whole pipeline: the device's, monotonic and counting through sleep, never wall-clock time
         * (see [ElapsedRealtimeTimeSource]), or a replay's while one plays (REQ-037).
         */
        @Provides
        @Singleton
        internal fun providePipelineClock(): PipelineClock = PipelineClock(device = ElapsedRealtimeTimeSource)

        /** The device's own time, for what a paused replay must not stop (REQ-037). */
        @Provides
        fun provideDeviceClock(): DeviceClock = DeviceClock(ElapsedRealtimeTimeSource)

        /**
         * On the pipeline's clock, the one home's arrival is marked on, so a verdict's judgedAt and home's mark compare
         * (REQ-055, ADR 0010).
         */
        @Provides
        fun provideRouteValidator(timeSource: TimeSource.WithComparableMarks): RouteValidator =
            RouteValidator(timeSource)

        /** The upload's waits on the dispatcher's clock, monotonic as delay is (ADR 0010). */
        @Provides
        internal fun provideMissionUploadRunner(): MissionUploadRunner = MissionUploadRunner(TimeSource.Monotonic)

        @Provides
        fun provideMissionComparator(): MissionComparator = MissionComparator()

        @Provides
        fun provideRouteProgressRule(): RouteProgressRule = RouteProgressRule()

        @Provides
        fun provideFlightRouteJudge(
            comparator: MissionComparator,
            rule: RouteProgressRule,
            linkLoss: LinkLossRule,
        ): FlightRouteJudge = FlightRouteJudge(comparator, rule, linkLoss)

        @Provides
        internal fun provideMissionReadRunner(): MissionReadRunner = MissionReadRunner(TimeSource.Monotonic)

        /** REQ-017's default timeout (3 s); change it here to configure the link-loss watchdog. */
        @Provides
        fun provideLinkLossRule(): LinkLossRule = LinkLossRule()

        /** REQ-044's take off range (2–30 m) and default (10 m); change them here. */
        @Provides
        fun provideTakeOffAltitudeRule(): TakeOffAltitudeRule = TakeOffAltitudeRule()

        @Provides
        fun provideFlightAttentionRule(linkLossRule: LinkLossRule): FlightAttentionRule =
            FlightAttentionRule(linkLossRule)

        @Provides
        fun provideKeyChangeRule(linkLossRule: LinkLossRule): KeyChangeRule = KeyChangeRule(linkLossRule)

        /** The staleness thresholds decided in #39 (REQ-026); change them here. */
        @Provides
        fun provideStalenessRule(): StalenessRule = StalenessRule()

        /** On the ground only on an ON_GROUND younger than 0.5 s (REQ-052, #112); change it here. */
        @Provides
        fun provideLandedRule(): LandedRule = LandedRule()

        /** The vehicle may not be hearing this GCS after 3 failed HEARTBEAT periods (REQ-045); change it here. */
        @Provides
        fun provideUplinkRule(): UplinkRule = UplinkRule()

        @Provides
        fun provideLinkSecurityRule(): LinkSecurityRule = LinkSecurityRule()

        /** A take off's second ground check (REQ-044): a position under 0.5 s old, 1 m above home, 0.5 m/s at most. */
        @Provides
        fun provideGroundPositionRule(): GroundPositionRule = GroundPositionRule()

        /** The battery thresholds decided in #41 (REQ-028), judging staleness as the rest of the app does. */
        @Provides
        fun provideAlertRule(staleness: StalenessRule, timeSource: TimeSource.WithComparableMarks): AlertRule =
            AlertRule(staleness = staleness, timeSource = timeSource)

        /** The trail limits decided for v0.3 (REQ-035: 2 m, 5 000 points), trusting positions as the HUD does. */
        @Provides
        fun provideTrailRule(staleness: StalenessRule): TrailRule = TrailRule(staleness)

        /** A pre-arm reason current for 35 s (REQ-047), as QGroundControl reads it. */
        @Provides
        fun providePreArmRule(): PreArmRule = PreArmRule()

        /** The flight screen's message holds decided in #107 (REQ-047): 5 s, 30 s for an emergency. */
        @Provides
        fun provideShownMessageRule(): ShownMessageRule = ShownMessageRule(listCapacity = MessageStore.MAX_MESSAGES)

        /** With the alerts' own energy thresholds, so the check and the alerts judge the battery alike (REQ-048). */
        @Provides
        fun providePreflightRule(
            linkLoss: LinkLossRule,
            staleness: StalenessRule,
            preArm: PreArmRule,
            uplink: UplinkRule,
            background: BackgroundLinkRule,
        ): PreflightRule = PreflightRule(linkLoss, staleness, preArm, uplink, background, GcsEnergyThresholds())

        /** The recording thresholds decided for v0.3 (REQ-049, REQ-039: 10 min, 256 MiB); change them here. */
        @Provides
        fun provideRecordingRule(): RecordingRule = RecordingRule()

        /** The background link ends with the recording, 10 min after the link is lost (REQ-046, REQ-049). */
        @Provides
        fun provideBackgroundLinkRule(linkLossRule: LinkLossRule, recordingRule: RecordingRule): BackgroundLinkRule =
            BackgroundLinkRule(linkLossRule, recordingRule)

        /** Flight logs in the app's private files (S-5), one folder for the recorder, the replay and the list. */
        @Provides
        @Singleton
        internal fun provideRecordingsFolder(
            @ApplicationContext context: Context,
            rule: RecordingRule,
        ): RecordingsFolder = RecordingsFolder(directory = File(context.filesDir, RECORDINGS_FOLDER), rule = rule)

        /**
         * Flight logs written on `Dispatchers.IO`, stamped with the wall clock. Only the live link is recorded, so its
         * link loss is timed on the device clock, never a replay's.
         */
        @Provides
        @Singleton
        internal fun provideFlightRecorder(
            folder: RecordingsFolder,
            rule: RecordingRule,
            activeVehicle: ActiveVehicle,
            @ApplicationScope scope: CoroutineScope,
        ): FlightRecorder = FlightRecorder(
            folder = folder,
            rule = rule,
            activeVehicle = activeVehicle,
            timeSource = ElapsedRealtimeTimeSource,
            clock = Clock.systemDefaultZone(),
            scope = scope + Dispatchers.IO,
        )

        /** The link's signing key, encrypted in the app's private files under a Keystore key (S-1). */
        @Provides
        @Singleton
        internal fun provideSigningKeyRepository(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): DefaultSigningKeyRepository = DefaultSigningKeyRepository(
            file = SigningKeyFile(File(context.filesDir, SIGNING_FOLDER), KeystoreSealer(alias = "link-signing")),
            random = SecureRandom(),
            ioDispatcher = Dispatchers.IO,
            scope = scope,
        )

        /** The signing time is kept beside the keys, out of backup too; it is no secret. */
        @Provides
        @Singleton
        internal fun provideSigningClock(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
        ): SigningClock = SigningClock(
            directory = File(context.filesDir, SIGNING_FOLDER),
            clock = Clock.systemUTC(),
            scope = scope + Dispatchers.IO,
        )

        @Provides
        @Singleton
        internal fun provideLinkSigning(keys: DefaultSigningKeyRepository, clock: SigningClock): LinkSigning =
            LinkSigning(keys.keys, clock)

        // One parameter per collaborator of the gate, as its constructor has.
        @Suppress("LongParameterList")
        @Provides
        @Singleton
        internal fun provideLinkGate(
            keys: DefaultSigningKeyRepository,
            clock: SigningClock,
            activeVehicle: ActiveVehicle,
            tally: FrameTally,
            times: FrameTimes,
            @ApplicationScope scope: CoroutineScope,
        ): LinkGate = LinkGate(keys.keys, clock, activeVehicle, tally, times, scope, activate = keys::activate)

        /** Imports are held to the recordings limit (REQ-038, REQ-039), whatever their source declares. */
        @Provides
        fun provideImportRule(recordingRule: RecordingRule): ImportRule =
            ImportRule(maxBytes = recordingRule.maxTotalBytes)

        @Provides
        @Singleton
        internal fun provideRecordingRepository(
            folder: RecordingsFolder,
            recorder: FlightRecorder,
            replay: ReplayRepository,
            rule: ImportRule,
        ): RecordingRepository = DefaultRecordingRepository(
            folder = folder,
            recorder = recorder,
            replay = replay,
            rule = rule,
            ioDispatcher = Dispatchers.IO,
        )

        // One parameter per collaborator of the repository, as its constructor has.
        @Suppress("LongParameterList")
        @Provides
        @Singleton
        internal fun provideReplayRepository(
            session: LinkSession,
            vehicleRepository: VehicleRepository,
            clock: PipelineClock,
            folder: RecordingsFolder,
            linkLossRule: LinkLossRule,
            @ApplicationScope scope: CoroutineScope,
        ): ReplayRepository = DefaultReplayRepository(
            session = session,
            vehicleRepository = vehicleRepository,
            clock = clock,
            folder = folder,
            rule = ReplayRule(linkLossRule),
            replaySource = { recording, replayClock, onGap ->
                TlogDatagramSource(recording, replayClock, ioDispatcher = Dispatchers.IO, onGap = onGap)
            },
            scope = scope,
        )
    }
}
