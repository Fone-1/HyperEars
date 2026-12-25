package dev.hyperears.protocol.shokz

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShokzSppWireCodecTest {
    @Test
    fun encodesCapturedHostCommandsByteForByte() {
        assertArrayEquals(hex(TX_QUERY_FW), ShokzSppWireCodec.queryFirmwareVersion)
        assertArrayEquals(hex(TX_QUERY_EARBUD_BATTERY), ShokzSppWireCodec.queryEarbudBattery)
        assertArrayEquals(hex(TX_QUERY_CASE_BATTERY), ShokzSppWireCodec.queryCaseBattery)
        assertArrayEquals(hex(TX_QUERY_CONNECTION_STATUS), ShokzSppWireCodec.queryConnectionStatus)
        assertArrayEquals(hex(TX_QUERY_DOLBY), ShokzSppWireCodec.queryDolbyAudio)
        assertArrayEquals(hex(TX_SET_DOLBY_OFF), ShokzSppWireCodec.setDolbyAudio(enabled = false))
        assertArrayEquals(hex(TX_SET_DOLBY_ON), ShokzSppWireCodec.setDolbyAudio(enabled = true))
        assertArrayEquals(hex(TX_NOTIFY_PHONE_DOLBY), ShokzSppWireCodec.notifyPhoneDolbySupported(true))
    }

    @Test
    fun decodesCapturedFirmwareBatteryCaseConnectionDolbyAndPlaybackFrames() {
        val reader = ShokzSppFrameReader()

        val fw = reader.offer(hex(RX_FW_VERSION)).single()
        assertEquals("UCSPLUS_EU_V_03_20250612", ShokzSppWireCodec.parseFirmwareVersion(fw))

        val batteryRsp = reader.offer(hex(RX_EARBUD_BATTERY_100_90)).single()
        assertEquals(
            ShokzSppWireCodec.EarbudBatteryReport(left = 100, right = 90),
            ShokzSppWireCodec.parseEarbudBattery(batteryRsp),
        )

        val batteryNtf = reader.offer(hex(RX_EARBUD_BATTERY_NTF_90_90)).single()
        assertTrue(batteryNtf.isNotify)
        assertEquals(
            ShokzSppWireCodec.EarbudBatteryReport(left = 90, right = 90),
            ShokzSppWireCodec.parseEarbudBattery(batteryNtf),
        )

        val caseRsp = reader.offer(hex(RX_CASE_BATTERY_70)).single()
        assertEquals(
            ShokzSppWireCodec.CaseBatteryReport(percent = 70),
            ShokzSppWireCodec.parseCaseBattery(caseRsp),
        )

        val connRsp = reader.offer(hex(RX_CONNECTION_BOTH)).single()
        assertEquals(
            ShokzSppWireCodec.ConnectionStatusReport(leftConnected = true, rightConnected = true),
            ShokzSppWireCodec.parseConnectionStatus(connRsp),
        )

        val dolbyOn = reader.offer(hex(RX_DOLBY_ON)).single()
        assertEquals(
            ShokzSppWireCodec.DolbyAudioState(enabled = true, supported = true),
            ShokzSppWireCodec.parseDolbyAudioState(dolbyOn),
        )

        val dolbyOff = reader.offer(hex(RX_DOLBY_OFF)).single()
        assertEquals(
            ShokzSppWireCodec.DolbyAudioState(enabled = false, supported = true),
            ShokzSppWireCodec.parseDolbyAudioState(dolbyOff),
        )

        val ack = reader.offer(hex(RX_SET_DOLBY_ACK)).single()
        assertTrue(ShokzSppWireCodec.isAckOk(ack, ShokzSppWireCodec.CMD_DOLBY_AUDIO))

        val playback = reader.offer(hex(RX_PLAYBACK_PLAYING)).single()
        assertTrue(playback.isNotify)
        assertEquals(ShokzSppWireCodec.CMD_PLAYBACK_STATUS, playback.baseCommandId)
    }

    @Test
    fun rejectsInvalidStatusesAndOutOfRangeValuesWhileAllowingUnavailableSentinel() {
        val unavailableEarbuds = ShokzSppFrame(
            direction = ShokzSppWireCodec.DIRECTION_DEVICE_TO_HOST,
            op = ShokzSppWireCodec.OP_GET,
            commandId = ShokzSppWireCodec.CMD_EARBUD_BATTERY or ShokzSppWireCodec.RESPONSE_FLAG,
            payload = byteArrayOf(0x00, 0xFF.toByte(), 0x05, 0x00),
        )
        assertEquals(
            ShokzSppWireCodec.EarbudBatteryReport(left = null, right = 60),
            ShokzSppWireCodec.parseEarbudBattery(unavailableEarbuds),
        )

        val invalidStep = unavailableEarbuds.copy(payload = byteArrayOf(0x00, 10, 0x05, 0x00))
        assertNull(ShokzSppWireCodec.parseEarbudBattery(invalidStep))

        val badStatus = unavailableEarbuds.copy(payload = byteArrayOf(0x01, 0x08, 0x08, 0x00))
        assertNull(ShokzSppWireCodec.parseEarbudBattery(badStatus))

        val unavailableCase = ShokzSppFrame(
            direction = ShokzSppWireCodec.DIRECTION_DEVICE_TO_HOST,
            op = ShokzSppWireCodec.OP_GET,
            commandId = ShokzSppWireCodec.CMD_CASE_BATTERY or ShokzSppWireCodec.RESPONSE_FLAG,
            payload = byteArrayOf(0x00, 0xFF.toByte(), 0x00, 0x00),
        )
        assertEquals(
            ShokzSppWireCodec.CaseBatteryReport(percent = null),
            ShokzSppWireCodec.parseCaseBattery(unavailableCase),
        )
        assertNull(
            ShokzSppWireCodec.parseCaseBattery(
                unavailableCase.copy(payload = byteArrayOf(0x00, 101, 0x00, 0x00)),
            ),
        )

        val badDolby = ShokzSppFrame(
            direction = ShokzSppWireCodec.DIRECTION_DEVICE_TO_HOST,
            op = ShokzSppWireCodec.OP_GET,
            commandId = ShokzSppWireCodec.CMD_DOLBY_AUDIO or ShokzSppWireCodec.RESPONSE_FLAG,
            payload = byteArrayOf(0x00, 2, 1, 0),
        )
        assertNull(ShokzSppWireCodec.parseDolbyAudioState(badDolby))
        assertFalse(ShokzSppWireCodec.isAckOk(badDolby, ShokzSppWireCodec.CMD_DOLBY_AUDIO))
    }

    @Test
    fun reassemblesSplitConcatenatedNoisyAndCorruptedStreams() {
        val reader = ShokzSppFrameReader()
        val good1 = hex(RX_EARBUD_BATTERY_100_90)
        val good2 = hex(RX_CASE_BATTERY_70)
        val corrupted = good1.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        val stream = byteArrayOf(0x00, 0xA5.toByte(), 0x01) + corrupted + good1 + good2

        val collected = mutableListOf<ShokzSppFrame>()
        val split = 1
        var i = 0
        while (i < stream.size) {
            val end = minOf(stream.size, i + split)
            collected += reader.offer(stream.copyOfRange(i, end))
            i = end
        }
        assertEquals(2, collected.size)
        assertEquals(ShokzSppWireCodec.CMD_EARBUD_BATTERY, collected[0].baseCommandId)
        assertEquals(ShokzSppWireCodec.CMD_CASE_BATTERY, collected[1].baseCommandId)

        // Concatenated single-chunk read
        val both = reader.offer(good1 + good2)
        assertEquals(2, both.size)
    }

    @Test
    fun verifiesMaximCrcOnCapturedFrame() {
        val frame = hex(RX_CASE_BATTERY_70)
        val expected = (frame[10].toInt() and 0xFF) or ((frame[11].toInt() and 0xFF) shl 8)
        assertEquals(expected, ShokzSppWireCodec.crc16Maxim(frame, offset = 12, length = frame.size - 12))
    }

    private fun hex(text: String): ByteArray =
        text.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val TX_NOTIFY_PHONE_DOLBY =
            "A5 5A 30 00 01 00 00 00 2C 00 BE D5 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 01 00 00 00 03 00 00 00 04 00 00 00 31 00 00 00 " +
                "04 00 00 00 04 00 00 00 01 00 00 00"
        const val TX_QUERY_FW =
            "A5 5A 2C 00 01 00 00 00 28 00 5A B7 01 00 00 00 20 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 02 00 00 00 " +
                "04 00 00 00 00 00 00 00"
        const val TX_QUERY_EARBUD_BATTERY =
            "A5 5A 2C 00 01 00 00 00 28 00 A7 74 01 00 00 00 20 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 03 00 00 00 " +
                "04 00 00 00 00 00 00 00"
        const val TX_QUERY_CASE_BATTERY =
            "A5 5A 2C 00 01 00 00 00 28 00 46 AB 01 00 00 00 20 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 0B 00 00 00 " +
                "04 00 00 00 00 00 00 00"
        const val TX_QUERY_CONNECTION_STATUS =
            "A5 5A 2C 00 01 00 00 00 28 00 62 8F 01 00 00 00 20 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 10 00 00 00 " +
                "04 00 00 00 00 00 00 00"
        const val TX_QUERY_DOLBY =
            "A5 5A 2C 00 01 00 00 00 28 00 C7 14 01 00 00 00 20 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 2B 00 00 00 " +
                "04 00 00 00 00 00 00 00"
        const val TX_SET_DOLBY_OFF =
            "A5 5A 30 00 01 00 00 00 2C 00 34 42 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 01 00 00 00 03 00 00 00 04 00 00 00 2B 00 00 00 " +
                "04 00 00 00 04 00 00 00 00 00 00 00"
        const val TX_SET_DOLBY_ON =
            "A5 5A 30 00 01 00 00 00 2C 00 35 BE 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 01 00 00 00 03 00 00 00 04 00 00 00 2B 00 00 00 " +
                "04 00 00 00 04 00 00 00 01 00 00 00"
        const val RX_FW_VERSION =
            "A5 5A 50 00 01 01 00 00 4C 00 EA 7E 01 00 00 00 44 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 02 80 00 00 " +
                "04 00 00 00 24 00 00 00 00 55 43 53 50 4C 55 53 5F 45 55 5F 56 5F 30 33 " +
                "5F 32 30 32 35 30 36 31 32 00 00 00 00 00 00 00 00 00 00 00"
        const val RX_EARBUD_BATTERY_100_90 =
            "A5 5A 30 00 01 01 00 00 2C 00 7B 3E 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 03 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 09 08 00"
        const val RX_EARBUD_BATTERY_NTF_90_90 =
            "A5 5A 30 00 01 01 00 00 2C 00 AC BE 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 03 00 00 00 03 00 00 00 04 00 00 00 03 00 00 00 " +
                "04 00 00 00 04 00 00 00 08 08 00 00"
        const val RX_CASE_BATTERY_70 =
            "A5 5A 30 00 01 01 00 00 2C 00 4A EF 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 0B 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 46 00 00"
        const val RX_CONNECTION_BOTH =
            "A5 5A 30 00 01 01 00 00 2C 00 B1 91 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 10 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 01 01 00"
        const val RX_DOLBY_ON =
            "A5 5A 30 00 01 01 00 00 2C 00 E2 B2 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 2B 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 01 01 00"
        const val RX_DOLBY_OFF =
            "A5 5A 30 00 01 01 00 00 2C 00 B3 72 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 02 00 00 00 03 00 00 00 04 00 00 00 2B 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 00 01 00"
        const val RX_SET_DOLBY_ACK =
            "A5 5A 30 00 01 01 00 00 2C 00 B4 22 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 01 00 00 00 03 00 00 00 04 00 00 00 2B 80 00 00 " +
                "04 00 00 00 04 00 00 00 00 00 00 00"
        const val RX_PLAYBACK_PLAYING =
            "A5 5A 30 00 01 01 00 00 2C 00 DC 5B 01 00 00 00 24 00 00 00 " +
                "02 00 00 00 04 00 00 00 03 00 00 00 03 00 00 00 04 00 00 00 06 00 00 00 " +
                "04 00 00 00 04 00 00 00 FF 00 00 00"
    }
}
