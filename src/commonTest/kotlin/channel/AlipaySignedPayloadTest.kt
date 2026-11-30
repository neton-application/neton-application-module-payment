package channel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlipaySignedPayloadTest {
    @Test
    fun preservesExactNestedJsonBytes() {
        val raw = """{ "sign": "proof", "response" : {"msg":"x\"},", "values":[{"text":"\/"}]}  }"""
        assertEquals("""{"msg":"x\"},", "values":[{"text":"\/"}]}""", signedAlipayPayload(raw, "response"))
    }

    @Test
    fun rejectsAmbiguousEnvelopeKeys() {
        assertNull(signedAlipayPayload("""{"response":{},"res\u0070onse":{},"sign":"proof"}""", "response"))
        assertNull(signedAlipayPayload("""{"response":{},"sign":"one","sign":"two"}""", "response"))
    }
}
