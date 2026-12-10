package com.signa.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SIGNĀ glasses ↔ app protocol v1: message header and binary payloads.
 * Spec: docs/protocols/glasses-app.md. C twin: protocol/c/signa_protocol/.
 * Tests on both sides use protocol/test-vectors/v1.txt.
 *
 * `seq` and `t_us` are unsigned on the wire; they're held in [Long] with the same bits
 * (`seq` is always non-negative; a `t_us` above 2^63 would read negative, which esp_timer never produces).
 */
object Protocol {
    const val VERSION = 1
    const val HEADER_LEN = 16
    const val FRAME_INFO_LEN = 5
    const val TIME_SYNC_REQ_LEN = 8
    const val TIME_SYNC_RESP_LEN = 16
    const val FORMAT_JPEG = 1

    fun encodeHeader(type: Int, seq: Long, tUs: Long, payload: ByteArray = EMPTY): ByteArray {
        val b = le(HEADER_LEN + payload.size)
        b.put('S'.code.toByte()).put('G'.code.toByte()).put(VERSION.toByte()).put(type.toByte())
        b.putInt(seq.toInt()).putLong(tUs).put(payload)
        return b.array()
    }

    fun decodeHeader(msg: ByteArray): DecodeResult<Header> {
        if (msg.size < HEADER_LEN) return DecodeResult.Error(DecodeError.SHORT)
        if (msg[0] != 'S'.code.toByte() || msg[1] != 'G'.code.toByte()) return DecodeResult.Error(DecodeError.MAGIC)
        if (msg[2].toInt() != VERSION) return DecodeResult.Error(DecodeError.VERSION)
        val b = ByteBuffer.wrap(msg).order(ByteOrder.LITTLE_ENDIAN)
        return DecodeResult.Ok(
            Header(
                version = msg[2].toInt() and 0xFF,
                type = msg[3].toInt() and 0xFF,
                seq = b.getInt(4).toLong() and 0xFFFF_FFFFL,
                tUs = b.getLong(8),
                payload = msg.copyOfRange(HEADER_LEN, msg.size),
            ),
        )
    }

    fun encodeFrameInfo(width: Int, height: Int, format: Int, image: ByteArray): ByteArray =
        le(FRAME_INFO_LEN + image.size).putShort(width.toShort()).putShort(height.toShort())
            .put(format.toByte()).put(image).array()

    fun decodeFrameInfo(payload: ByteArray): DecodeResult<FrameInfo> {
        if (payload.size < FRAME_INFO_LEN) return DecodeResult.Error(DecodeError.SHORT)
        val b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return DecodeResult.Ok(
            FrameInfo(
                width = b.getShort(0).toInt() and 0xFFFF,
                height = b.getShort(2).toInt() and 0xFFFF,
                format = payload[4].toInt() and 0xFF,
                imageOffset = FRAME_INFO_LEN,
            ),
        )
    }

    fun encodeTimeSyncReq(appTUs: Long): ByteArray = le(TIME_SYNC_REQ_LEN).putLong(appTUs).array()

    fun decodeTimeSyncReq(payload: ByteArray): DecodeResult<Long> =
        if (payload.size < TIME_SYNC_REQ_LEN) DecodeResult.Error(DecodeError.SHORT)
        else DecodeResult.Ok(ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).getLong(0))

    fun encodeTimeSyncResp(appTUs: Long, devTUs: Long): ByteArray =
        le(TIME_SYNC_RESP_LEN).putLong(appTUs).putLong(devTUs).array()

    fun decodeTimeSyncResp(payload: ByteArray): DecodeResult<TimeSyncResp> {
        if (payload.size < TIME_SYNC_RESP_LEN) return DecodeResult.Error(DecodeError.SHORT)
        val b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return DecodeResult.Ok(TimeSyncResp(appTUs = b.getLong(0), devTUs = b.getLong(8)))
    }

    private val EMPTY = ByteArray(0)
    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
}

object MessageType {
    const val HELLO = 0x01
    const val HELLO_ACK = 0x02
    const val FRAME = 0x10
    const val HEARTBEAT = 0x20
    const val STATUS = 0x21
    const val CONFIG = 0x30
    const val CONFIG_ACK = 0x31
    const val TIME_SYNC_REQ = 0x40
    const val TIME_SYNC_RESP = 0x41
    const val HUD_FRAME = 0x50 // reserved, phase 2
    const val ERROR = 0x7F
}

/** A decoded message. [type] may be unknown to this build: callers ignore it, never fail (spec §4). */
class Header(val version: Int, val type: Int, val seq: Long, val tUs: Long, val payload: ByteArray)

/** FRAME payload prefix. The image starts at [imageOffset] in the payload. */
data class FrameInfo(val width: Int, val height: Int, val format: Int, val imageOffset: Int)

data class TimeSyncResp(val appTUs: Long, val devTUs: Long)

enum class DecodeError { SHORT, MAGIC, VERSION }

sealed interface DecodeResult<out T> {
    data class Ok<T>(val value: T) : DecodeResult<T>
    data class Error(val error: DecodeError) : DecodeResult<Nothing>
}
