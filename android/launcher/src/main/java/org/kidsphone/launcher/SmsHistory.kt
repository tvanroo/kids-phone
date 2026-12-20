package org.kidsphone.launcher

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Row numbers may be reused. Bind a grant to the exact content, direction, date and phone identity. */
internal fun smsFingerprint(id: Long, date: Long, address: String, canonical: String,
                            body: String, outgoing: Boolean): String {
    val hash = MessageDigest.getInstance("SHA-256")
    hash.update(ByteBuffer.allocate(17).putLong(id).putLong(date).put(if (outgoing) 1.toByte() else 0.toByte()).array())
    for (field in listOf(address, canonical, body)) {
        val bytes = field.toByteArray()
        hash.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        hash.update(bytes)
    }
    return buildString(64) {
        for (byte in hash.digest()) {
            val n = byte.toInt() and 255
            append((n ushr 4).digitToChar(16))
            append((n and 15).digitToChar(16))
        }
    }
}

internal fun matchesGrant(binding: String?, current: Long, fingerprint: String): Boolean =
    current > 0 && binding == "$current/$fingerprint"

internal enum class SendState { PENDING, SENT, FAILED }

internal data class Submission(val remaining: Set<Int>, val state: SendState = SendState.PENDING) {
    fun result(part: Int, success: Boolean): Submission {
        if (state != SendState.PENDING || part !in remaining) return this
        if (!success) return Submission(emptySet(), SendState.FAILED)
        val next = remaining - part
        return Submission(next, if (next.isEmpty()) SendState.SENT else SendState.PENDING)
    }
}
