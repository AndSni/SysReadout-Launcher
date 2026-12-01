package com.asnidev.sysreadout.monitor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsReplyMatchTest {

    private fun message(id: Int, name: String, type: Int = 1, response: Boolean = false, answer: Boolean = false): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 0xFF)
        out.write(if (response) 0x81 else 0x01); out.write(if (response) 0x80 else 0x00)
        out.write(0); out.write(1) // one question
        out.write(0); out.write(if (answer) 1 else 0)
        repeat(4) { out.write(0) }
        for (label in name.split('.')) {
            out.write(label.length)
            out.write(label.toByteArray())
        }
        out.write(0)
        out.write(type shr 8); out.write(type and 0xFF)
        out.write(0); out.write(1) // class IN
        if (answer) out.write(byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 93.toByte(), 184.toByte(), 216.toByte(), 34))
        return out.toByteArray()
    }

    private val query = message(0x1234, "example.com")

    @Test fun acceptsTheMatchingReply() {
        assertTrue(matchesQuery(query, message(0x1234, "example.com", response = true, answer = true)))
    }

    @Test fun acceptsTheNameInOtherCase() {
        assertTrue(matchesQuery(query, message(0x1234, "ExAmple.COM", response = true)))
    }

    @Test fun rejectsAnotherId() {
        assertFalse(matchesQuery(query, message(0x1235, "example.com", response = true, answer = true)))
    }

    @Test fun rejectsAnotherQuestion() {
        assertFalse(matchesQuery(query, message(0x1234, "examp1e.com", response = true)))
        assertFalse(matchesQuery(query, message(0x1234, "example.co", response = true)))
        assertFalse(matchesQuery(query, message(0x1234, "example.com", type = 28, response = true)))
    }

    @Test fun rejectsAQueryInsteadOfAResponse() {
        assertFalse(matchesQuery(query, message(0x1234, "example.com")))
    }

    @Test fun rejectsShortOrGarbageReplies() {
        assertFalse(matchesQuery(query, ByteArray(0)))
        assertFalse(matchesQuery(query, byteArrayOf(0x12, 0x34, 0x81.toByte())))
        assertFalse(matchesQuery(query, query.copyOf(12).also { it[2] = 0x81.toByte() }))
        assertFalse(matchesQuery(query, message(0x1234, "example.com", response = true).copyOf(query.size - 1)))
        assertFalse(matchesQuery(query, ByteArray(512) { 0xFF.toByte() }))
    }

    @Test fun rejectsABrokenQuery() {
        val reply = message(0x1234, "example.com", response = true)
        assertFalse(matchesQuery(query.copyOf(20), reply))
        assertFalse(matchesQuery(ByteArray(4), reply))
    }
}
