package dev.hyperears.protocol.shokz

/**
 * Wire codec for the Shokz OpenFit 2+ private RFCOMM/SPP protocol.
 *
 * Verified against a full Android HCI snoop capture of the official Shokz app (`5.9.2`) connected
 * to `OpenFit 2+ by Shokz` (`UCSPLUS_EU_V_03_20250612`) over Bluetooth SIG 16-bit UUID `0xFEF0`
 * (`0000fef0-0000-1000-8000-00805f9b34fb`, SDP ServiceName `"SHOKZ SPP"`, RFCOMM channel 28;
 * 68/68 frames validated with CRC-16/MAXIM).
 *
 * Warning: do NOT connect to `66666666-6666-6666-6666-666666666666` (SDP resolves it to RFCOMM
 * channel 13 on OpenFit 2+, which does not speak the `A5 5A` protocol and triggers an ACL drop and
 * reconnect loop when closed after handshake timeout).
 */
object ShokzSppWireCodec {
    /** Vendor-specific RFCOMM/SPP service UUID (`0xFEF0`, `"SHOKZ SPP"`, channel 28). */
    const val SPP_UUID = "0000fef0-0000-1000-8000-00805f9b34fb"

    private const val MAGIC_0: Byte = 0xA5.toByte()
    private const val MAGIC_1: Byte = 0x5A.toByte()
    const val PROTOCOL_VERSION = 0x01

    /** Frame direction flag carried at header byte 5. */
    const val DIRECTION_HOST_TO_DEVICE = 0x00
    const val DIRECTION_DEVICE_TO_HOST = 0x01

    private const val HEADER_SIZE = 12
    private const val BODY_LENGTH_PREFIX_SIZE = 8
    private const val OUTER_TLV_HEADER_SIZE = 8
    private const val INNER_TLV_FIXED_SIZE = 24
    private const val MAX_BODY_LENGTH = 1024

    private const val TLV_OUTER = 1
    private const val TLV_OP = 2
    private const val TLV_COMMAND = 3
    private const val TLV_VALUE = 4

    /** Inner operation type carried in TLV tag 2. */
    const val OP_SET = 1
    const val OP_GET = 2
    const val OP_NOTIFY = 3

    /** Bit set by the headset on command responses (GET/SET replies); unset on NOTIFY pushes. */
    const val RESPONSE_FLAG = 0x8000

    /** Reads the null-terminated firmware version string (e.g. `UCSPLUS_EU_V_03_20250612`). */
    const val CMD_FIRMWARE_VERSION = 0x0002

    /**
     * Left and right earbud battery steps (`0..9 -> (v + 1) * 10%`, `0xFF -> unavailable`).
     * GET response `0x8003` has a leading `0x00` status byte; NOTIFY `0x0003` omits status.
     */
    const val CMD_EARBUD_BATTERY = 0x0003

    /** Unsolicited playback state notification (`0xFF` playing, `0x00` paused/idle). */
    const val CMD_PLAYBACK_STATUS = 0x0006

    /**
     * Charging case battery percentage (`0..100`, `0xFF -> unavailable`).
     * GET response `0x800B` has a leading `0x00` status byte; NOTIFY `0x000B` omits status.
     */
    const val CMD_CASE_BATTERY = 0x000B

    /** Charging status query/response (`0x000D` / `0x800D`); field mapping remains unverified. */
    const val CMD_CHARGING_STATUS = 0x000D

    /** Per-ear connection state (`0` disconnected, `1` connected). */
    const val CMD_CONNECTION_STATUS = 0x0010

    /** Dolby Audio state and toggle (`[enabled, supported]` after optional `0x00` GET status). */
    const val CMD_DOLBY_AUDIO = 0x002B

    /** Notifies the headset whether the connected phone supports Dolby Audio. */
    const val CMD_DOLBY_SUPPORT_NOTIFY = 0x0031

    private const val STATUS_OK: Byte = 0x00
    private const val VALUE_UNAVAILABLE = 0xFF
    private const val MAX_EARBUD_STEP = 9
    private const val MAX_PERCENT = 100

    val queryFirmwareVersion: ByteArray get() = encodeFrame(OP_GET, CMD_FIRMWARE_VERSION)
    val queryEarbudBattery: ByteArray get() = encodeFrame(OP_GET, CMD_EARBUD_BATTERY)
    val queryCaseBattery: ByteArray get() = encodeFrame(OP_GET, CMD_CASE_BATTERY)
    val queryChargingStatus: ByteArray get() = encodeFrame(OP_GET, CMD_CHARGING_STATUS)
    val queryConnectionStatus: ByteArray get() = encodeFrame(OP_GET, CMD_CONNECTION_STATUS)
    val queryDolbyAudio: ByteArray get() = encodeFrame(OP_GET, CMD_DOLBY_AUDIO)

    fun setDolbyAudio(enabled: Boolean): ByteArray = encodeFrame(
        op = OP_SET,
        commandId = CMD_DOLBY_AUDIO,
        payload = byteArrayOf(if (enabled) 1 else 0, 0, 0, 0),
    )

    fun notifyPhoneDolbySupported(supported: Boolean): ByteArray = encodeFrame(
        op = OP_SET,
        commandId = CMD_DOLBY_SUPPORT_NOTIFY,
        payload = byteArrayOf(if (supported) 1 else 0, 0, 0, 0),
    )

    /** Encodes a single `A5 5A` TLV frame protected by CRC-16/MAXIM. */
    fun encodeFrame(
        op: Int,
        commandId: Int,
        payload: ByteArray = ByteArray(0),
        direction: Int = DIRECTION_HOST_TO_DEVICE,
    ): ByteArray {
        val innerLen = INNER_TLV_FIXED_SIZE + 8 + payload.size
        val outerTlvLen = OUTER_TLV_HEADER_SIZE + innerLen
        val bodyLen = 4 + outerTlvLen
        require(bodyLen <= MAX_BODY_LENGTH) { "Shokz frame body exceeds $MAX_BODY_LENGTH bytes: $bodyLen" }

        val frame = ByteArray(BODY_LENGTH_PREFIX_SIZE + bodyLen)
        frame[0] = MAGIC_0
        frame[1] = MAGIC_1
        writeU16Le(frame, 2, bodyLen)
        frame[4] = PROTOCOL_VERSION.toByte()
        frame[5] = direction.toByte()
        frame[6] = 0
        frame[7] = 0
        writeU16Le(frame, 8, outerTlvLen)

        var pos = HEADER_SIZE
        writeU32Le(frame, pos, TLV_OUTER)
        writeU32Le(frame, pos + 4, innerLen)
        pos += 8

        writeU32Le(frame, pos, TLV_OP)
        writeU32Le(frame, pos + 4, 4)
        writeU32Le(frame, pos + 8, op)
        pos += 12

        writeU32Le(frame, pos, TLV_COMMAND)
        writeU32Le(frame, pos + 4, 4)
        writeU32Le(frame, pos + 8, commandId)
        pos += 12

        writeU32Le(frame, pos, TLV_VALUE)
        writeU32Le(frame, pos + 4, payload.size)
        payload.copyInto(frame, destinationOffset = pos + 8)

        val crc = crc16Maxim(frame, offset = HEADER_SIZE, length = outerTlvLen)
        writeU16Le(frame, 10, crc)
        return frame
    }

    /**
     * Computes CRC-16/MAXIM (`poly = 0x8005` reflected `0xA001`, `init = 0x0000`, `xorOut = 0xFFFF`).
     */
    fun crc16Maxim(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ): Int {
        var crc = 0x0000
        for (i in offset until offset + length) {
            crc = crc xor (bytes[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return (crc xor 0xFFFF) and 0xFFFF
    }

    fun parseFirmwareVersion(frame: ShokzSppFrame): String? {
        if (frame.op != OP_GET || !frame.isResponse || frame.baseCommandId != CMD_FIRMWARE_VERSION) {
            return null
        }
        if (frame.payload.size < 2 || frame.payload[0] != STATUS_OK) return null
        val sb = StringBuilder()
        for (i in 1 until frame.payload.size) {
            val b = frame.payload[i].toInt() and 0xFF
            if (b == 0) break
            if (b !in 0x20..0x7E) return null
            sb.append(b.toChar())
        }
        return sb.toString().trim().takeIf(String::isNotEmpty)
    }

    data class EarbudBatteryReport(
        val left: Int?,
        val right: Int?,
    )

    fun parseEarbudBattery(frame: ShokzSppFrame): EarbudBatteryReport? {
        if (frame.baseCommandId != CMD_EARBUD_BATTERY) return null
        val start = payloadDataOffset(frame, minDataBytes = 2) ?: return null
        val left = decodeEarbudStep(frame.payload[start].toInt() and 0xFF) ?: return null
        val right = decodeEarbudStep(frame.payload[start + 1].toInt() and 0xFF) ?: return null
        return EarbudBatteryReport(
            left = left.takeUnless { it == UNAVAILABLE_MARKER },
            right = right.takeUnless { it == UNAVAILABLE_MARKER },
        )
    }

    data class CaseBatteryReport(
        val percent: Int?,
    )

    fun parseCaseBattery(frame: ShokzSppFrame): CaseBatteryReport? {
        if (frame.baseCommandId != CMD_CASE_BATTERY) return null
        val start = payloadDataOffset(frame, minDataBytes = 1) ?: return null
        val raw = frame.payload[start].toInt() and 0xFF
        return when (raw) {
            in 0..MAX_PERCENT -> CaseBatteryReport(raw)
            VALUE_UNAVAILABLE -> CaseBatteryReport(null)
            else -> null
        }
    }

    data class ConnectionStatusReport(
        val leftConnected: Boolean,
        val rightConnected: Boolean,
    )

    fun parseConnectionStatus(frame: ShokzSppFrame): ConnectionStatusReport? {
        if (frame.baseCommandId != CMD_CONNECTION_STATUS) return null
        val start = payloadDataOffset(frame, minDataBytes = 2) ?: return null
        val left = decodeBool(frame.payload[start].toInt() and 0xFF) ?: return null
        val right = decodeBool(frame.payload[start + 1].toInt() and 0xFF) ?: return null
        return ConnectionStatusReport(leftConnected = left, rightConnected = right)
    }

    data class DolbyAudioState(
        val enabled: Boolean,
        val supported: Boolean,
    )

    fun parseDolbyAudioState(frame: ShokzSppFrame): DolbyAudioState? {
        if (frame.baseCommandId != CMD_DOLBY_AUDIO) return null
        val start = payloadDataOffset(frame, minDataBytes = 2) ?: return null
        val enabled = decodeBool(frame.payload[start].toInt() and 0xFF) ?: return null
        val supported = decodeBool(frame.payload[start + 1].toInt() and 0xFF) ?: return null
        return DolbyAudioState(enabled = enabled, supported = supported)
    }

    fun isAckOk(frame: ShokzSppFrame, baseCommandId: Int): Boolean =
        frame.op == OP_SET &&
            frame.isResponse &&
            frame.baseCommandId == baseCommandId &&
            frame.payload.isNotEmpty() &&
            frame.payload[0] == STATUS_OK

    private const val UNAVAILABLE_MARKER = -1

    private fun decodeEarbudStep(raw: Int): Int? = when (raw) {
        in 0..MAX_EARBUD_STEP -> (raw + 1) * 10
        VALUE_UNAVAILABLE -> UNAVAILABLE_MARKER
        else -> null
    }

    private fun decodeBool(raw: Int): Boolean? = when (raw) {
        0 -> false
        1 -> true
        else -> null
    }

    private fun payloadDataOffset(frame: ShokzSppFrame, minDataBytes: Int): Int? = when {
        frame.op == OP_GET && frame.isResponse ->
            if (frame.payload.size >= 1 + minDataBytes && frame.payload[0] == STATUS_OK) 1 else null
        frame.isNotify ->
            if (frame.payload.size >= minDataBytes) 0 else null
        else -> null
    }

    internal fun parseOuterTlv(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): Triple<Int, Int, ByteArray>? {
        if (length < OUTER_TLV_HEADER_SIZE) return null
        val outerType = readU32Le(bytes, offset)
        val innerLen = readU32Le(bytes, offset + 4)
        if (outerType != TLV_OUTER || innerLen < 0) return null
        if (OUTER_TLV_HEADER_SIZE.toLong() + innerLen.toLong() != length.toLong()) return null

        var pos = offset + OUTER_TLV_HEADER_SIZE
        val end = pos + innerLen
        var op: Int? = null
        var cmd: Int? = null
        var value: ByteArray? = null

        while (pos < end) {
            if (end - pos < 8) return null
            val tag = readU32Le(bytes, pos)
            val len = readU32Le(bytes, pos + 4)
            pos += 8
            if (len < 0 || len.toLong() > (end - pos).toLong()) return null
            when (tag) {
                TLV_OP -> {
                    if (len != 4) return null
                    op = readU32Le(bytes, pos)
                }
                TLV_COMMAND -> {
                    if (len != 4) return null
                    cmd = readU32Le(bytes, pos)
                }
                TLV_VALUE -> value = bytes.copyOfRange(pos, pos + len)
            }
            pos += len
        }
        val parsedOp = op ?: return null
        val parsedCmd = cmd ?: return null
        val parsedValue = value ?: return null
        return Triple(parsedOp, parsedCmd, parsedValue)
    }

    internal fun readU16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeU16Le(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeU32Le(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    internal fun isMagic(first: Byte, second: Byte): Boolean = first == MAGIC_0 && second == MAGIC_1
    internal fun isFirstMagic(byte: Byte): Boolean = byte == MAGIC_0
    internal fun isValidHeader(bodyLen: Int, version: Int, direction: Int, outerTlvLen: Int): Boolean =
        bodyLen in 4..MAX_BODY_LENGTH &&
            version == PROTOCOL_VERSION &&
            (direction == DIRECTION_HOST_TO_DEVICE || direction == DIRECTION_DEVICE_TO_HOST) &&
            outerTlvLen == bodyLen - 4

    internal const val FRAME_HEADER_SIZE = HEADER_SIZE
    internal const val FRAME_LENGTH_PREFIX_SIZE = BODY_LENGTH_PREFIX_SIZE
    internal const val MAX_BUFFER_BYTES = (BODY_LENGTH_PREFIX_SIZE + MAX_BODY_LENGTH) * 4
}

/** One decoded Shokz SPP TLV frame. */
data class ShokzSppFrame(
    val direction: Int,
    val op: Int,
    val commandId: Int,
    val payload: ByteArray,
) {
    val baseCommandId: Int get() = commandId and 0x7FFF
    val isResponse: Boolean get() = (commandId and ShokzSppWireCodec.RESPONSE_FLAG) != 0
    val isNotify: Boolean get() = op == ShokzSppWireCodec.OP_NOTIFY && !isResponse

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShokzSppFrame) return false
        return direction == other.direction &&
            op == other.op &&
            commandId == other.commandId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = direction
        result = 31 * result + op
        result = 31 * result + commandId
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/** Reassembles arbitrary RFCOMM chunks into CRC-verified [ShokzSppFrame] instances. */
class ShokzSppFrameReader {
    private var buffer = ByteArray(0)

    fun offer(chunk: ByteArray): List<ShokzSppFrame> {
        if (chunk.isEmpty()) return emptyList()
        buffer = if (buffer.isEmpty()) chunk.copyOf() else buffer + chunk
        if (buffer.size > ShokzSppWireCodec.MAX_BUFFER_BYTES) {
            buffer = buffer.copyOfRange(buffer.size - ShokzSppWireCodec.MAX_BUFFER_BYTES, buffer.size)
        }

        val frames = mutableListOf<ShokzSppFrame>()
        var offset = 0
        while (offset + 1 < buffer.size) {
            if (!ShokzSppWireCodec.isMagic(buffer[offset], buffer[offset + 1])) {
                offset++
                continue
            }
            if (buffer.size - offset < ShokzSppWireCodec.FRAME_HEADER_SIZE) {
                break
            }

            val bodyLen = ShokzSppWireCodec.readU16Le(buffer, offset + 2)
            val version = buffer[offset + 4].toInt() and 0xFF
            val direction = buffer[offset + 5].toInt() and 0xFF
            val outerTlvLen = ShokzSppWireCodec.readU16Le(buffer, offset + 8)
            val expectedCrc = ShokzSppWireCodec.readU16Le(buffer, offset + 10)

            if (!ShokzSppWireCodec.isValidHeader(bodyLen, version, direction, outerTlvLen)) {
                offset++
                continue
            }

            val totalLen = ShokzSppWireCodec.FRAME_LENGTH_PREFIX_SIZE + bodyLen
            if (buffer.size - offset < totalLen) {
                break
            }

            val actualCrc = ShokzSppWireCodec.crc16Maxim(
                bytes = buffer,
                offset = offset + ShokzSppWireCodec.FRAME_HEADER_SIZE,
                length = outerTlvLen,
            )
            if (actualCrc != expectedCrc) {
                offset++
                continue
            }

            val parsed = ShokzSppWireCodec.parseOuterTlv(
                bytes = buffer,
                offset = offset + ShokzSppWireCodec.FRAME_HEADER_SIZE,
                length = outerTlvLen,
            )
            if (parsed == null) {
                offset++
                continue
            }

            val (op, cmd, payload) = parsed
            frames += ShokzSppFrame(
                direction = direction,
                op = op,
                commandId = cmd,
                payload = payload,
            )
            offset += totalLen
        }

        // Preserve a lone trailing 0xA5 in case the next chunk begins with 0x5A.
        if (offset == buffer.size - 1 && !ShokzSppWireCodec.isFirstMagic(buffer[offset])) {
            offset = buffer.size
        }
        buffer = if (offset >= buffer.size) ByteArray(0) else buffer.copyOfRange(offset, buffer.size)
        return frames
    }

    fun reset() {
        buffer = ByteArray(0)
    }
}
