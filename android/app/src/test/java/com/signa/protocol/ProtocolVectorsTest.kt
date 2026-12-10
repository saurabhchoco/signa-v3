package com.signa.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Checks Protocol.kt against protocol/test-vectors/v1.txt, the same file the C test uses. */
class ProtocolVectorsTest {

    private val vectors: List<Map<String, String>> =
        File("../../protocol/test-vectors/v1.txt").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line -> line.trim().split(" ").associate { it.substringBefore("=") to it.substringAfter("=") } }

    private fun Map<String, String>.hex(key: String): ByteArray {
        val h = getValue(key)
        if (h == "-") return ByteArray(0)
        return ByteArray(h.length / 2) { h.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }

    private fun Map<String, String>.u64(key: String): Long = getValue(key).toULong().toLong()

    private fun <T> DecodeResult<T>.ok(name: String): T = when (this) {
        is DecodeResult.Ok -> value
        is DecodeResult.Error -> fail("$name: unexpected $error").let { error("unreachable") }
    }

    @Test
    fun `file has all vector kinds`() {
        assertTrue(vectors.size >= 12)
        assertEquals(setOf("header", "frame_info", "time_sync_req", "time_sync_resp"), vectors.map { it["kind"] }.toSet())
    }

    @Test
    fun headers() {
        for (v in vectors.filter { it["kind"] == "header" }) {
            val name = v.getValue("name")
            val msg = v.hex("hex")
            val result = Protocol.decodeHeader(msg)
            when (val want = v.getValue("result")) {
                "ok" -> {
                    val h = result.ok(name)
                    assertEquals(name, v.getValue("type").toInt(), h.type)
                    assertEquals(name, v.getValue("seq").toLong(), h.seq)
                    assertEquals(name, v.u64("t_us"), h.tUs)
                    assertArrayEquals(name, v.hex("payload"), h.payload)
                    assertArrayEquals(name, msg, Protocol.encodeHeader(h.type, h.seq, h.tUs, h.payload))
                }
                else -> assertEquals(name, DecodeResult.Error(DecodeError.valueOf(want.uppercase())), result)
            }
        }
    }

    @Test
    fun frameInfo() {
        for (v in vectors.filter { it["kind"] == "frame_info" }) {
            val name = v.getValue("name")
            val payload = v.hex("hex")
            val fi = Protocol.decodeFrameInfo(payload).ok(name)
            assertEquals(name, FrameInfo(v.getValue("width").toInt(), v.getValue("height").toInt(), v.getValue("format").toInt(), 5), fi)
            assertArrayEquals(name, v.hex("image"), payload.copyOfRange(fi.imageOffset, payload.size))
            assertArrayEquals(name, payload, Protocol.encodeFrameInfo(fi.width, fi.height, fi.format, v.hex("image")))
            assertEquals(DecodeResult.Error(DecodeError.SHORT), Protocol.decodeFrameInfo(payload.copyOf(4)))
        }
    }

    @Test
    fun timeSync() {
        val req = vectors.single { it["kind"] == "time_sync_req" }
        assertEquals(req.u64("app_t_us"), Protocol.decodeTimeSyncReq(req.hex("hex")).ok("req"))
        assertArrayEquals(req.hex("hex"), Protocol.encodeTimeSyncReq(req.u64("app_t_us")))
        assertEquals(DecodeResult.Error(DecodeError.SHORT), Protocol.decodeTimeSyncReq(ByteArray(7)))

        val resp = vectors.single { it["kind"] == "time_sync_resp" }
        assertEquals(TimeSyncResp(resp.u64("app_t_us"), resp.u64("dev_t_us")), Protocol.decodeTimeSyncResp(resp.hex("hex")).ok("resp"))
        assertArrayEquals(resp.hex("hex"), Protocol.encodeTimeSyncResp(resp.u64("app_t_us"), resp.u64("dev_t_us")))
        assertEquals(DecodeResult.Error(DecodeError.SHORT), Protocol.decodeTimeSyncResp(ByteArray(15)))
    }
}
