package com.signa.perception

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bundled models must match the hashes recorded in docs/decisions/EDL-006. */
class ModelFilesTest {

    private val assets = File("src/main/assets") // working dir = android/app

    private fun sha256(f: File): String =
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun check(name: String, expected: String) {
        val f = File(assets, name)
        assertTrue("$name missing from assets", f.isFile)
        assertEquals("$name changed; update EDL-006 if intended", expected, sha256(f))
    }

    @Test
    fun handModelMatchesEdl006() =
        check(PerceptionConfig.HAND_MODEL_ASSET, "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1")

    @Test
    fun faceModelMatchesEdl006() =
        check(PerceptionConfig.FACE_MODEL_ASSET, "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff")
}
