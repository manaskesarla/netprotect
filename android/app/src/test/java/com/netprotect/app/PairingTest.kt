package com.netprotect.app

import com.netprotect.app.pairing.Job
import com.netprotect.app.pairing.OFFLINE_AFTER_MS
import com.netprotect.app.pairing.availableJobs
import com.netprotect.app.pairing.decodeQr
import com.netprotect.app.pairing.parseQrContent
import com.netprotect.app.pairing.qrContent
import com.netprotect.app.pairing.qrMatrix
import com.netprotect.app.pairing.shownStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTest {
    private val secret = "a".repeat(20) + "B-_9".repeat(5) + "xyz"

    @Test
    fun qrCodeHoldsOnlyTheAppVersionAndSecret() {
        assertEquals("netprotect:1:$secret", qrContent(secret))
    }

    @Test
    fun otherQrCodesAreIgnored() {
        assertEquals(secret, parseQrContent(qrContent(secret)))
        listOf("https://example.com", secret, "netprotect:2:$secret", "netprotect:1:short", "netprotect:1:$secret?x")
            .forEach { assertNull(it, parseQrContent(it)) }
    }

    @Test
    fun aDrawnCodeCanBeReadBackFromACameraFrame() {
        val matrix = qrMatrix(qrContent(secret), 300)
        // A frame with padding at the end of each row, as cameras often give.
        val stride = matrix.width + 20
        val frame = ByteArray(stride * matrix.height) { i ->
            val x = i % stride
            if (x < matrix.width && matrix.get(x, i / stride)) 0 else 255.toByte()
        }
        assertEquals(qrContent(secret), decodeQr(frame, stride, matrix.width, matrix.height))
        assertNull(decodeQr(ByteArray(stride * matrix.height) { 128.toByte() }, stride, matrix.width, matrix.height))
    }

    @Test
    fun aPhoneIsOnlyOfferedJobsItCanDo() {
        assertEquals(listOf(Job.Camera, Job.Vibration), availableJobs(hasCamera = true, hasMotionSensor = true))
        assertEquals(listOf(Job.Vibration), availableJobs(hasCamera = false, hasMotionSensor = true))
        assertEquals(emptyList<Job>(), availableJobs(hasCamera = false, hasMotionSensor = false))
    }

    @Test
    fun aQuietPhoneIsShownAsOffline() {
        assertEquals("online", shownStatus("online", 1_000, 1_000 + OFFLINE_AFTER_MS))
        assertEquals("offline", shownStatus("online", 1_000, 1_001 + OFFLINE_AFTER_MS))
        assertEquals("offline", shownStatus("online", null, 0))
    }
}
