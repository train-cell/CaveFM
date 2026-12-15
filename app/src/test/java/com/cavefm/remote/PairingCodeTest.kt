package com.cavefm.remote

import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

class PairingCodeTest {
    // Reference matrix from node-qrcode 1.5.4, byte mode, 4-L, mask zero.
    @Test fun realQrForPhoneCamera() {
        val matrix = SimpleQrMatrix.encode("http://192.168.10.8:10881/#0123456789abcdef0123456789abcdef")
        val digest = MessageDigest.getInstance("SHA-256")
        matrix.forEach { row -> row.forEach { digest.update(if (it)1.toByte() else 0.toByte()) } }
        assertEquals(
            "acd8147a850854da4770a1d049cb3497903efad79a714a93a17c83457ab8c58c",
            digest.digest().joinToString("") { "%02x".format(it) },
        )
    }
}
