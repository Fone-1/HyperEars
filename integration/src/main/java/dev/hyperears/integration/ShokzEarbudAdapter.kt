package dev.hyperears.integration

import dev.hyperears.protocol.shokz.ShokzSppFrame
import dev.hyperears.protocol.shokz.ShokzSppFrameReader
import dev.hyperears.protocol.shokz.ShokzSppWireCodec

/**
 * Standard Bluetooth fallback for Shokz headsets outside a confirmed private-protocol model.
 *
 * Name matching alone never unlocks private battery or Dolby Audio controls; the exact model
 * adapter must confirm the Shokz SPP protocol before exposing private capabilities.
 */
open class ShokzEarbudAdapter : StandardEarbudAdapter() {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val resolution: AdapterResolution = AdapterResolution.FAMILY_MATCH
    override val controlApps: List<ControlAppSpec> = listOf(ControlAppCatalog.shokz)

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "shokz-family"

        internal val definition = AdapterDefinition(
            ID, "Shokz headset", AdapterResolution.FAMILY_MATCH, ::ShokzEarbudAdapter,
        ) { identity ->
            identity.isEligibleShokzHeadset() && identity.hasShokzName()
        }
    }
}

/**
 * Concrete adapter for `OpenFit 2+ by Shokz` (`UCSPLUS`).
 *
 * Verified on real hardware (`HyperOS 4.0.10.0 / Android 17`, firmware `UCSPLUS_EU_V_03_20250612`):
 * - Connects over Shokz private RFCOMM/SPP UUID `0000fef0-0000-1000-8000-00805f9b34fb` (`0xFEF0`,
 *   SDP ServiceName `"SHOKZ SPP"`, channel 28);
 * - Reports stepped left/right earbud battery (`0x0003`: `0..9 -> (v + 1) * 10%`) and charging
 *   case battery (`0x000B`: `0..100%`), plus per-ear connection status (`0x0010`);
 * - Exposes Dolby Audio toggle (`0x002B`) through MiLink's native spatial-audio switch once the
 *   headset confirms support (`supported = 1`).
 */
class ShokzOpenFit2PlusAdapter : ShokzEarbudAdapter() {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val resolution: AdapterResolution = AdapterResolution.EXACT_MATCH
    override val privateProtocolRequired: Boolean = true
    override val transportReadiness: TransportReadiness = TransportReadiness.PROTOCOL_HANDSHAKE
    override val batterySource: BatterySource = BatterySource.SYSTEM_AGGREGATE
    override val formFactor: HeadsetFormFactor = HeadsetFormFactor.TWS
    override val artwork: HeadsetArtwork = ARTWORK
    override val miLinkCardPresentationId: MiLinkCardPresentationId?
        get() = PRESENTATION_ID.takeIf {
            effectiveBatterySource() == BatterySource.PRIVATE_PROTOCOL ||
                effectiveCapabilities().spatialAudio
        }
    override val capabilities: EarbudCapabilities = EarbudCapabilities(
        battery = true,
        audioHandoff = true,
    )
    override val transports: List<EarbudTransportSpec> = listOf(
        RfcommEndpointSpec.ServiceUuid(
            uuid = ShokzSppWireCodec.SPP_UUID,
            id = "shokz-spp",
        ),
    )

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    override fun createProtocolSession(): ProtocolSession = ShokzOpenFit2PlusProtocolSession()

    override fun controlPolicy(request: ControlRequest): ControlExecutionPolicy =
        super.controlPolicy(request).let { policy ->
            when (request) {
                is StandardControlRequest.SetSpatialAudio ->
                    policy.copy(confirmation = ControlConfirmationPolicy.PUBLISH_AFTER_WRITE_THEN_REFRESH)

                else -> policy
            }
        }

    companion object {
        const val ID = "shokz-openfit-2-plus"
        val PRESENTATION_ID = MiLinkCardPresentationId(ID)
        val ARTWORK = HeadsetArtwork(
            headset = HeadsetArtworkId("headset_shokz_openfit_2_plus_earbuds"),
            chargingCase = HeadsetArtworkId("headset_shokz_openfit_2_plus_case"),
        )

        /**
         * Preserves `+` so `OpenFit 2 by Shokz` never collides with `OpenFit 2+ by Shokz`.
         */
        private val EXACT_NAMES = setOf(
            "openfit2+byshokz",
            "shokzopenfit2+",
            "openfit2+",
            "openfit2plusbyshokz",
            "shokzopenfit2plus",
            "openfit2plus",
        )

        internal val definition = AdapterDefinition(
            ID, "Shokz OpenFit 2+", AdapterResolution.EXACT_MATCH, ::ShokzOpenFit2PlusAdapter,
        ) { identity ->
            identity.isEligibleShokzHeadset() && identity.normalizedShokzName() in EXACT_NAMES
        }
    }
}

private class ShokzOpenFit2PlusProtocolSession : ProtocolSession {
    private val reader = ShokzSppFrameReader()
    private var handshakePublished = false
    private var batteryPublished = false
    private var spatialAudioPublished = false
    private var battery = EarbudBattery()

    override fun initialReadCommands(): List<ByteArray> = listOf(
        ShokzSppWireCodec.queryFirmwareVersion,
    )

    override fun followUpCommands(event: ProtocolEvent): List<ByteArray> = when (event) {
        ProtocolEvent.HandshakeAccepted -> listOf(
            ShokzSppWireCodec.notifyPhoneDolbySupported(true),
        ) + telemetryQueries()

        else -> emptyList()
    }

    override fun encode(request: ControlRequest): List<ByteArray> = when (request) {
        StandardControlRequest.Refresh -> telemetryQueries()
        is StandardControlRequest.SetSpatialAudio ->
            listOf(ShokzSppWireCodec.setDolbyAudio(request.enabled))

        else -> emptyList()
    }

    override fun readback(request: ControlRequest): List<ByteArray> = when (request) {
        is StandardControlRequest.SetSpatialAudio -> listOf(ShokzSppWireCodec.queryDolbyAudio)
        else -> emptyList()
    }

    override fun query(request: TelemetryQuery): List<ByteArray> = when (request) {
        TelemetryQuery.RefreshAll -> telemetryQueries()
        is TelemetryQuery.RefreshFeature -> when (request.featureId) {
            BatteryFeatureState.FEATURE_ID -> listOf(
                ShokzSppWireCodec.queryEarbudBattery,
                ShokzSppWireCodec.queryCaseBattery,
            )

            SpatialAudioFeatureState.FEATURE_ID -> listOf(ShokzSppWireCodec.queryDolbyAudio)
            else -> emptyList()
        }
    }

    override fun offer(bytes: ByteArray): List<ProtocolEvent> = buildList {
        for (frame in reader.offer(bytes)) {
            if (frame.direction != ShokzSppWireCodec.DIRECTION_DEVICE_TO_HOST) continue

            if (!handshakePublished) {
                if (frame.baseCommandId == ShokzSppWireCodec.CMD_FIRMWARE_VERSION) {
                    if (ShokzSppWireCodec.parseFirmwareVersion(frame) != null) {
                        handshakePublished = true
                        add(ProtocolEvent.HandshakeAccepted)
                    } else if (frame.op == ShokzSppWireCodec.OP_GET && frame.isResponse) {
                        add(ProtocolEvent.HandshakeRejected)
                    } else {
                        add(unknownFrame(frame))
                    }
                } else {
                    add(unknownFrame(frame))
                }
                continue
            }

            when (frame.baseCommandId) {
                ShokzSppWireCodec.CMD_EARBUD_BATTERY -> {
                    val report = ShokzSppWireCodec.parseEarbudBattery(frame)
                    if (report == null) {
                        add(unknownFrame(frame))
                    } else {
                        // Keep overall unavailable so TWS consumers project Left / Right / Case.
                        battery = battery.copy(
                            overall = BatteryReading(null, charging = false),
                            left = BatteryReading(report.left, charging = false),
                            right = BatteryReading(report.right, charging = false),
                        )
                        val observed = EarbudBattery(
                            left = BatteryReading(report.left, charging = false),
                            right = BatteryReading(report.right, charging = false),
                        )
                        val hasReading = battery.left.available ||
                            battery.right.available ||
                            battery.case.available
                        if (!batteryPublished && hasReading) {
                            batteryPublished = true
                            add(ProtocolEvent.CapabilitiesIdentified(battery = true))
                        }
                        if (batteryPublished) {
                            add(
                                ProtocolEvent.FeatureStateChanged(
                                    BatteryFeatureState(battery),
                                    observedBattery = observed,
                                ),
                            )
                        }
                    }
                }

                ShokzSppWireCodec.CMD_CASE_BATTERY -> {
                    val report = ShokzSppWireCodec.parseCaseBattery(frame)
                    if (report == null) {
                        add(unknownFrame(frame))
                    } else {
                        battery = battery.copy(
                            overall = BatteryReading(null, charging = false),
                            case = BatteryReading(report.percent, charging = false),
                        )
                        val observed = EarbudBattery(
                            case = BatteryReading(report.percent, charging = false),
                        )
                        if (!batteryPublished && report.percent != null) {
                            batteryPublished = true
                            add(ProtocolEvent.CapabilitiesIdentified(battery = true))
                        }
                        if (batteryPublished) {
                            add(
                                ProtocolEvent.FeatureStateChanged(
                                    BatteryFeatureState(battery),
                                    observedBattery = observed,
                                ),
                            )
                        }
                    }
                }

                ShokzSppWireCodec.CMD_CONNECTION_STATUS -> {
                    val status = ShokzSppWireCodec.parseConnectionStatus(frame)
                    if (status == null) {
                        add(unknownFrame(frame))
                    } else if (batteryPublished) {
                        val next = battery.copy(
                            left = if (status.leftConnected) battery.left else BatteryReading(null, charging = false),
                            right = if (status.rightConnected) battery.right else BatteryReading(null, charging = false),
                        )
                        if (next != battery) {
                            battery = next
                            add(
                                ProtocolEvent.FeatureStateChanged(
                                    BatteryFeatureState(battery),
                                    observedBattery = null,
                                ),
                            )
                        }
                    }
                }

                ShokzSppWireCodec.CMD_DOLBY_AUDIO -> {
                    when {
                        ShokzSppWireCodec.isAckOk(frame, ShokzSppWireCodec.CMD_DOLBY_AUDIO) -> Unit
                        else -> {
                            val state = ShokzSppWireCodec.parseDolbyAudioState(frame)
                            if (state == null) {
                                add(unknownFrame(frame))
                            } else if (state.supported) {
                                if (!spatialAudioPublished) {
                                    spatialAudioPublished = true
                                    add(
                                        ProtocolEvent.CapabilitiesIdentified(
                                            battery = false,
                                            spatialAudio = true,
                                        ),
                                    )
                                }
                                add(
                                    ProtocolEvent.FeatureStateChanged(
                                        SpatialAudioFeatureState(enabled = state.enabled),
                                    ),
                                )
                            }
                        }
                    }
                }

                ShokzSppWireCodec.CMD_DOLBY_SUPPORT_NOTIFY -> {
                    if (!ShokzSppWireCodec.isAckOk(frame, ShokzSppWireCodec.CMD_DOLBY_SUPPORT_NOTIFY)) {
                        add(unknownFrame(frame))
                    }
                }

                ShokzSppWireCodec.CMD_PLAYBACK_STATUS,
                ShokzSppWireCodec.CMD_CHARGING_STATUS,
                -> Unit

                ShokzSppWireCodec.CMD_FIRMWARE_VERSION -> {
                    if (ShokzSppWireCodec.parseFirmwareVersion(frame) == null) {
                        add(unknownFrame(frame))
                    }
                }

                else -> add(unknownFrame(frame))
            }
        }
    }

    override fun reset() {
        reader.reset()
        handshakePublished = false
        batteryPublished = false
        spatialAudioPublished = false
        battery = EarbudBattery()
    }

    private fun telemetryQueries(): List<ByteArray> = listOf(
        ShokzSppWireCodec.queryEarbudBattery,
        ShokzSppWireCodec.queryCaseBattery,
        ShokzSppWireCodec.queryConnectionStatus,
        ShokzSppWireCodec.queryDolbyAudio,
    )

    private fun unknownFrame(frame: ShokzSppFrame): ProtocolEvent.UnknownFrame =
        ProtocolEvent.UnknownFrame(
            version = ShokzSppWireCodec.PROTOCOL_VERSION,
            vendor = 0,
            command = frame.commandId,
            payloadSize = frame.payload.size,
        )
}

private fun EarbudIdentity.isEligibleShokzHeadset(): Boolean =
    standardHeadset && !nativeSystemEarbud && !deviceName.orEmpty().startsWith("LE_", ignoreCase = true)

private fun EarbudIdentity.normalizedShokzName(): String =
    deviceName.orEmpty().lowercase().filter { it.isLetterOrDigit() || it == '+' }

private fun EarbudIdentity.hasShokzName(): Boolean =
    normalizedName.let { name ->
        "shokz" in name || "aftershokz" in name
    }
