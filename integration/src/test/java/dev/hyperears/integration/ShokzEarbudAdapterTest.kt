package dev.hyperears.integration

import dev.hyperears.protocol.shokz.ShokzSppWireCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShokzEarbudAdapterTest {
    @Test
    fun matchesOpenFit2PlusExactlyWithoutCapturingOpenFit2OrOpenMove() {
        val exactNames = listOf(
            "OpenFit 2+ by Shokz",
            "Shokz OpenFit 2+",
            "OpenFit 2+",
            "OpenFit 2 Plus by Shokz",
        )
        for (name in exactNames) {
            val adapter = requireNotNull(EarbudAdapterRegistry.resolve(EarbudIdentity(name, true)))
            assertEquals(name, ShokzOpenFit2PlusAdapter.ID, adapter.id)
            assertEquals(AdapterResolution.EXACT_MATCH, adapter.resolution)
            assertEquals(HeadsetFormFactor.TWS, adapter.formFactor)
            assertEquals(listOf(ControlAppCatalog.shokz), adapter.controlApps)
        }

        for (familyName in listOf("OpenFit 2 by Shokz", "OpenMove by Shokz", "AfterShokz Aeropex")) {
            val adapter = requireNotNull(EarbudAdapterRegistry.resolve(EarbudIdentity(familyName, true)))
            assertEquals(familyName, ShokzEarbudAdapter.ID, adapter.id)
            assertFalse(adapter.privateProtocolRequired)
            assertEquals(listOf(ControlAppCatalog.shokz), adapter.controlApps)
        }

        val le = EarbudAdapterRegistry.resolve(EarbudIdentity("LE_OpenFit 2+ by Shokz", true))
        assertEquals(StandardEarbudAdapter.ID, le?.id)

        assertNull(
            EarbudAdapterRegistry.resolve(
                EarbudIdentity("OpenFit 2+ by Shokz", standardHeadset = true, nativeSystemEarbud = true),
            ),
        )
    }

    @Test
    fun startsCapabilityLockedWithCustomArtworkAndSppTransport() {
        val adapter = ShokzOpenFit2PlusAdapter()
        assertTrue(adapter.canStartProbe())
        assertTrue(adapter.privateProtocolRequired)
        assertEquals(BatterySource.SYSTEM_AGGREGATE, adapter.effectiveBatterySource())
        assertFalse(adapter.effectiveCapabilities().spatialAudio)
        assertFalse(adapter.effectiveCapabilities().noiseControl)
        assertNull(adapter.snapshot().presentationId)
        assertEquals(
            HeadsetArtwork(
                headset = HeadsetArtworkId("headset_shokz_openfit_2_plus_earbuds"),
                chargingCase = HeadsetArtworkId("headset_shokz_openfit_2_plus_case"),
            ),
            adapter.artwork,
        )
        assertEquals(
            adapter.artwork,
            HeadsetArtworkTransport.decode(HeadsetArtworkTransport.encode(adapter.snapshot().artwork)),
        )
        val transport = adapter.transports.single() as RfcommEndpointSpec.ServiceUuid
        assertEquals("0000fef0-0000-1000-8000-00805f9b34fb", transport.uuid)
        assertEquals(ShokzSppWireCodec.SPP_UUID, transport.uuid)
    }

    @Test
    fun handshakeUnlocksThreeWayBatteryAndDolbyAudioWithoutUnknownAuxiliaryFrames() {
        val adapter = ShokzOpenFit2PlusAdapter()
        val start = adapter.beginHandshake()
        assertEquals(HandshakeResult.AwaitingEvidence, start.handshake)
        assertEquals(1, start.commands.size)
        assertArrayEquals(ShokzSppWireCodec.queryFirmwareVersion, start.commands.single())

        val fwReply = rxFrame(
            ShokzSppWireCodec.OP_GET,
            ShokzSppWireCodec.CMD_FIRMWARE_VERSION or ShokzSppWireCodec.RESPONSE_FLAG,
            byteArrayOf(0x00) + "UCSPLUS_EU_V_03_20250612\u0000".toByteArray(),
        )
        val accepted = adapter.receive(fwReply)
        assertEquals(HandshakeResult.Ready, accepted.handshake)
        assertEquals(5, accepted.commands.size)
        assertArrayEquals(ShokzSppWireCodec.notifyPhoneDolbySupported(true), accepted.commands[0])

        val ackDolbySupport = adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_SET,
                ShokzSppWireCodec.CMD_DOLBY_SUPPORT_NOTIFY or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x00, 0x00, 0x00),
            ),
        )
        assertTrue(ackDolbySupport.unknownFrames.isEmpty())

        val earbuds = adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_EARBUD_BATTERY or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x09, 0x08, 0x00),
            ),
        )
        assertTrue(earbuds.stateChanged)
        assertEquals(BatterySource.PRIVATE_PROTOCOL, adapter.effectiveBatterySource())
        assertEquals(ShokzOpenFit2PlusAdapter.PRESENTATION_ID, adapter.snapshot().presentationId)
        assertEquals(100, adapter.runtimeState().battery.left.percent)
        assertEquals(90, adapter.runtimeState().battery.right.percent)
        assertNull(adapter.runtimeState().battery.overall.percent)

        val caseBattery = adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_CASE_BATTERY or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x46, 0x00, 0x00),
            ),
        )
        assertTrue(caseBattery.stateChanged)
        assertEquals(70, adapter.runtimeState().battery.case.percent)

        // Unsolicited battery notification updates both ears while preserving case.
        adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_NOTIFY,
                ShokzSppWireCodec.CMD_EARBUD_BATTERY,
                byteArrayOf(0x08, 0x08, 0x00, 0x00),
            ),
        )
        assertEquals(90, adapter.runtimeState().battery.left.percent)
        assertEquals(90, adapter.runtimeState().battery.right.percent)
        assertEquals(70, adapter.runtimeState().battery.case.percent)

        // Single-ear disconnect clears only the disconnected side.
        adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_CONNECTION_STATUS or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x00, 0x01, 0x00),
            ),
        )
        assertNull(adapter.runtimeState().battery.left.percent)
        assertEquals(90, adapter.runtimeState().battery.right.percent)

        // Auxiliary charging & playback frames produce no unknown frames.
        assertTrue(
            adapter.receive(
                rxFrame(
                    ShokzSppWireCodec.OP_GET,
                    ShokzSppWireCodec.CMD_CHARGING_STATUS or ShokzSppWireCodec.RESPONSE_FLAG,
                    byteArrayOf(0x00, 0x00, 0x00, 0x00),
                ),
            ).unknownFrames.isEmpty(),
        )
        assertTrue(
            adapter.receive(
                rxFrame(
                    ShokzSppWireCodec.OP_NOTIFY,
                    ShokzSppWireCodec.CMD_PLAYBACK_STATUS,
                    byteArrayOf(0xFF.toByte(), 0x00, 0x00, 0x00),
                ),
            ).unknownFrames.isEmpty(),
        )

        // Dolby supported = 1 unlocks spatial audio and accepts SetSpatialAudio with readback.
        adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_DOLBY_AUDIO or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x01, 0x01, 0x00),
            ),
        )
        assertTrue(adapter.effectiveCapabilities().spatialAudio)
        assertEquals(true, adapter.runtimeState().features.get<SpatialAudioFeatureState>()?.enabled)

        val setOff = adapter.executeControl(StandardControlRequest.SetSpatialAudio(enabled = false))
        assertTrue(setOff.accepted)
        assertArrayEquals(ShokzSppWireCodec.setDolbyAudio(false), setOff.commands.single())
        assertArrayEquals(ShokzSppWireCodec.queryDolbyAudio, setOff.readback.single())
        assertEquals(false, adapter.runtimeState().features.get<SpatialAudioFeatureState>()?.enabled)

        adapter.resetProtocolSession()
        assertEquals(BatterySource.SYSTEM_AGGREGATE, adapter.effectiveBatterySource())
        assertFalse(adapter.effectiveCapabilities().spatialAudio)
        assertNull(adapter.snapshot().presentationId)
        assertNull(adapter.runtimeState().features.get<SpatialAudioFeatureState>())
    }

    @Test
    fun rejectsBadHandshakeAndKeepsSpatialAudioLockedWhenUnsupported() {
        val adapter = ShokzOpenFit2PlusAdapter()
        adapter.beginHandshake()
        val rejected = adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_FIRMWARE_VERSION or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x01, 0x00, 0x00, 0x00),
            ),
        )
        assertEquals(HandshakeResult.Rejected, rejected.handshake)

        adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_FIRMWARE_VERSION or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00) + "UCSPLUS_TEST\u0000".toByteArray(),
            ),
        )
        adapter.receive(
            rxFrame(
                ShokzSppWireCodec.OP_GET,
                ShokzSppWireCodec.CMD_DOLBY_AUDIO or ShokzSppWireCodec.RESPONSE_FLAG,
                byteArrayOf(0x00, 0x00, 0x00, 0x00),
            ),
        )
        assertFalse(adapter.effectiveCapabilities().spatialAudio)
        assertFalse(adapter.executeControl(StandardControlRequest.SetSpatialAudio(true)).accepted)
    }

    private fun rxFrame(op: Int, commandId: Int, payload: ByteArray): ByteArray =
        ShokzSppWireCodec.encodeFrame(
            op = op,
            commandId = commandId,
            payload = payload,
            direction = ShokzSppWireCodec.DIRECTION_DEVICE_TO_HOST,
        )
}
