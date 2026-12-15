package com.cavefm.remote

import com.cavefm.audio.dsp.WavCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInboxTest {
    @Test fun onlyConsentedValidNotesCanBeOfferedAndOnlyOnce() {
        val inbox = VoiceInbox()
        val audio = WavCodec.encode(ShortArray(8000 * 6), 8000)
        assertFalse(inbox.offer(audio, false))
        assertFalse(inbox.offer(ByteArray(255), true))
        assertFalse(inbox.offer(WavCodec.encode(ShortArray(8000 * 11), 8000), true))
        assertTrue(inbox.offer(audio, true))
        assertFalse(inbox.offer(audio, true))
        val pending = requireNotNull(inbox.item.value)
        inbox.clear()
        assertNull(inbox.take(pending))
        assertTrue(inbox.offer(audio, true))
        assertNull(inbox.take(pending))
    }
}
