package dev.hyperears.widget

import dev.hyperears.integration.BatteryReading
import dev.hyperears.integration.BatterySource
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetFormFactor
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
internal enum class WidgetSlotKind {
    LEFT_EARBUD,
    RIGHT_EARBUD,
    CHARGING_CASE,
    HEADSET,
}

@Serializable
internal data class WidgetBatterySlot(
    val kind: WidgetSlotKind,
    val percent: Int?,
    val charging: Boolean = false,
    val cached: Boolean = false,
)

@Serializable
internal data class EarbudBatteryWidgetState(
    val address: String? = null,
    val deviceName: String? = null,
    val connected: Boolean = false,
    val slots: List<WidgetBatterySlot> = defaultDisconnectedSlots(),
    val revision: Long = 0,
    val sessionToken: String = "",
    val updatedAtMillis: Long = 0,
) {
    companion object {
        fun defaultDisconnectedSlots(): List<WidgetBatterySlot> = listOf(
            WidgetBatterySlot(WidgetSlotKind.LEFT_EARBUD, percent = null),
            WidgetBatterySlot(WidgetSlotKind.RIGHT_EARBUD, percent = null),
            WidgetBatterySlot(WidgetSlotKind.CHARGING_CASE, percent = null),
        )
    }
}

internal object EarbudBatteryWidgetProjection {
    fun from(
        state: EarbudState,
        sessionToken: String,
        updatedAtMillis: Long,
    ): EarbudBatteryWidgetState {
        val adapter = state.adapter
        val battery = state.batteryForDisplay
        val cachedCase = !state.battery.case.available && state.retainedCasePercent != null
        val headphones = adapter?.formFactor == HeadsetFormFactor.HEADPHONES
        val aggregate = headphones || battery.overall.available ||
            adapter?.batterySource == BatterySource.SYSTEM_AGGREGATE &&
            !battery.left.available && !battery.right.available
        val slots = if (aggregate) {
            val reading = battery.overall.takeIf(BatteryReading::available)
                ?: if (headphones) {
                    battery.left.takeIf(BatteryReading::available)
                        ?: battery.right.takeIf(BatteryReading::available)
                        ?: battery.overall
                } else {
                    battery.overall
                }
            buildList {
                add(reading.toSlot(WidgetSlotKind.HEADSET))
                if (!headphones && battery.case.available) {
                    add(battery.case.toSlot(WidgetSlotKind.CHARGING_CASE, cached = cachedCase))
                }
            }
        } else {
            listOf(
                battery.left.toSlot(WidgetSlotKind.LEFT_EARBUD),
                battery.right.toSlot(WidgetSlotKind.RIGHT_EARBUD),
                battery.case.toSlot(WidgetSlotKind.CHARGING_CASE, cached = cachedCase),
            )
        }
        return EarbudBatteryWidgetState(
            address = state.address?.uppercase(Locale.ROOT),
            deviceName = state.deviceName?.takeIf(String::isNotBlank) ?: adapter?.displayName,
            connected = state.sessionActive,
            slots = slots,
            revision = state.revision,
            sessionToken = sessionToken,
            updatedAtMillis = updatedAtMillis,
        )
    }

    private fun BatteryReading.toSlot(
        kind: WidgetSlotKind,
        cached: Boolean = false,
    ): WidgetBatterySlot = WidgetBatterySlot(
        kind = kind,
        percent = percent?.coerceIn(0, 100),
        charging = available && charging && !cached,
        cached = available && cached,
    )
}

internal object EarbudBatteryWidgetReducer {
    fun reduce(
        sessions: Map<String, EarbudBatteryWidgetState>,
        incoming: EarbudState,
        sessionToken: String,
        nowMillis: Long,
    ): Map<String, EarbudBatteryWidgetState> {
        val rawAddress = incoming.address?.takeIf(String::isNotBlank)
        if (rawAddress == null) {
            return if (!incoming.sessionActive) emptyMap() else sessions
        }
        val key = rawAddress.uppercase(Locale.ROOT)
        if (!incoming.sessionActive) {
            return if (key in sessions) sessions - key else sessions
        }
        val existing = sessions[key]
        if (existing != null && existing.sessionToken == sessionToken && incoming.revision < existing.revision) {
            return sessions
        }
        val projected = EarbudBatteryWidgetProjection.from(incoming, sessionToken, nowMillis)
        return sessions + (key to projected)
    }

    fun primary(sessions: Map<String, EarbudBatteryWidgetState>): EarbudBatteryWidgetState =
        sessions.values
            .filter(EarbudBatteryWidgetState::connected)
            .maxWithOrNull(compareBy<EarbudBatteryWidgetState>({ it.updatedAtMillis }, { it.address.orEmpty() }))
            ?: EarbudBatteryWidgetState()

    fun visuallyEquals(
        a: EarbudBatteryWidgetState,
        b: EarbudBatteryWidgetState,
    ): Boolean = a.deviceName == b.deviceName &&
        a.connected == b.connected &&
        a.slots == b.slots
}
