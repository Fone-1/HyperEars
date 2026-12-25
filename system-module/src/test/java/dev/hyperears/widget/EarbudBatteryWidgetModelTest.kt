package dev.hyperears.widget

import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.AdapterSnapshot
import dev.hyperears.integration.BatteryFeatureState
import dev.hyperears.integration.BatteryReading
import dev.hyperears.integration.BatterySource
import dev.hyperears.integration.DeviceLifecycle
import dev.hyperears.integration.EarbudBattery
import dev.hyperears.integration.EarbudCapabilities
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetFormFactor
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.NoiseModeFeatureState
import dev.hyperears.integration.PrivateTransportState
import dev.hyperears.integration.ProtocolHandshakeState
import dev.hyperears.integration.SystemProfileState
import dev.hyperears.integration.withFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarbudBatteryWidgetModelTest {
    @Test
    fun projectsTwsThreeWayBatteryWithChargingAndCachedCase() {
        val state = activeTwsState(
            address = "80:c3:ba:00:00:01",
            name = "MOMENTUM TW 5",
            left = BatteryReading(95, charging = true),
            right = BatteryReading(null, charging = false),
            case = BatteryReading(null, charging = false),
            retainedCasePercent = 80,
            revision = 3,
        )

        val widget = EarbudBatteryWidgetProjection.from(state, "tok-1", 1000L)

        assertEquals("80:C3:BA:00:00:01", widget.address)
        assertEquals("MOMENTUM TW 5", widget.deviceName)
        assertTrue(widget.connected)
        assertEquals(
            listOf(
                WidgetBatterySlot(WidgetSlotKind.LEFT_EARBUD, percent = 95, charging = true, cached = false),
                WidgetBatterySlot(WidgetSlotKind.RIGHT_EARBUD, percent = null, charging = false, cached = false),
                WidgetBatterySlot(WidgetSlotKind.CHARGING_CASE, percent = 80, charging = false, cached = true),
            ),
            widget.slots,
        )
    }

    @Test
    fun projectsOverEarHeadphonesAsSingleHeadsetSlot() {
        val state = EarbudState(
            adapter = AdapterSnapshot(
                id = "sennheiser-momentum-4",
                displayName = "Sennheiser MOMENTUM 4",
                resolution = AdapterResolution.EXACT_MATCH,
                privateProtocolRequired = true,
                batterySource = BatterySource.PRIVATE_PROTOCOL,
                formFactor = HeadsetFormFactor.HEADPHONES,
                capabilities = EarbudCapabilities(battery = true, audioHandoff = true),
                supportedNoiseModes = setOf(NoiseMode.ANC, NoiseMode.OFF),
                presentationId = null,
                transportKinds = emptySet(),
            ),
            deviceName = "MOMENTUM 4",
            address = "80:C3:BA:00:00:02",
            lifecycle = DeviceLifecycle(
                SystemProfileState.CONNECTED,
                PrivateTransportState.CONNECTED,
                ProtocolHandshakeState.CONFIRMED,
            ),
            revision = 2,
        ).withFeature(BatteryFeatureState(EarbudBattery(overall = BatteryReading(67, charging = false))))

        val widget = EarbudBatteryWidgetProjection.from(state, "tok-2", 2000L)

        assertEquals(
            listOf(WidgetBatterySlot(WidgetSlotKind.HEADSET, percent = 67, charging = false, cached = false)),
            widget.slots,
        )
    }

    @Test
    fun reducerHandlesUpdatesStaleRevisionsMultiDeviceAndDisconnects() {
        val s1 = activeTwsState(
            address = "80:C3:BA:00:00:01",
            name = "MTW5",
            left = BatteryReading(90, false),
            right = BatteryReading(85, false),
            case = BatteryReading(100, false),
            revision = 5,
        )
        var map = EarbudBatteryWidgetReducer.reduce(emptyMap(), s1, "tok-a", 100L)
        assertEquals("MTW5", EarbudBatteryWidgetReducer.primary(map).deviceName)

        // Stale revision within the same session token is ignored.
        val stale = s1.copy(revision = 4)
            .withFeature(BatteryFeatureState(EarbudBattery(left = BatteryReading(10, false))))
        map = EarbudBatteryWidgetReducer.reduce(map, stale, "tok-a", 200L)
        assertEquals(90, EarbudBatteryWidgetReducer.primary(map).slots[0].percent)

        // Noise-only revision keeps visual equality true.
        val noiseOnly = s1.copy(revision = 6).withFeature(NoiseModeFeatureState(NoiseMode.ANC))
        val prevPrimary = EarbudBatteryWidgetReducer.primary(map)
        map = EarbudBatteryWidgetReducer.reduce(map, noiseOnly, "tok-a", 300L)
        assertTrue(EarbudBatteryWidgetReducer.visuallyEquals(prevPrimary, EarbudBatteryWidgetReducer.primary(map)))

        // Newer second device becomes primary.
        val s2 = activeTwsState(
            address = "80:C3:BA:00:00:02",
            name = "Buds 2",
            left = BatteryReading(50, false),
            right = BatteryReading(55, false),
            case = BatteryReading(70, false),
            revision = 1,
        )
        map = EarbudBatteryWidgetReducer.reduce(map, s2, "tok-b", 400L)
        assertEquals("Buds 2", EarbudBatteryWidgetReducer.primary(map).deviceName)

        // Disconnecting second device falls back to first.
        val disconnectedS2 = s2.copy(
            lifecycle = DeviceLifecycle(
                SystemProfileState.DISCONNECTED,
                PrivateTransportState.IDLE,
                ProtocolHandshakeState.PENDING,
            ),
        )
        map = EarbudBatteryWidgetReducer.reduce(map, disconnectedS2, "tok-b", 500L)
        assertEquals("MTW5", EarbudBatteryWidgetReducer.primary(map).deviceName)

        // Empty disconnected broadcast clears all sessions.
        map = EarbudBatteryWidgetReducer.reduce(map, EarbudState(), "", 600L)
        val idle = EarbudBatteryWidgetReducer.primary(map)
        assertFalse(idle.connected)
        assertNull(idle.address)
        assertEquals(3, idle.slots.size)
        assertTrue(idle.slots.all { it.percent == null })
    }

    private fun activeTwsState(
        address: String,
        name: String,
        left: BatteryReading,
        right: BatteryReading,
        case: BatteryReading,
        retainedCasePercent: Int? = null,
        revision: Long,
    ): EarbudState = EarbudState(
        adapter = AdapterSnapshot(
            id = "sennheiser-momentum-tw-5",
            displayName = "Sennheiser MOMENTUM TW 5",
            resolution = AdapterResolution.EXACT_MATCH,
            privateProtocolRequired = true,
            batterySource = BatterySource.PRIVATE_PROTOCOL,
            formFactor = HeadsetFormFactor.TWS,
            capabilities = EarbudCapabilities(battery = true, audioHandoff = true),
            supportedNoiseModes = setOf(NoiseMode.ANC, NoiseMode.OFF, NoiseMode.TRANSPARENCY),
            presentationId = null,
            transportKinds = emptySet(),
        ),
        deviceName = name,
        address = address,
        lifecycle = DeviceLifecycle(
            SystemProfileState.CONNECTED,
            PrivateTransportState.CONNECTED,
            ProtocolHandshakeState.CONFIRMED,
        ),
        revision = revision,
        retainedCasePercent = retainedCasePercent,
    ).withFeature(BatteryFeatureState(EarbudBattery(left = left, right = right, case = case)))
}
