package com.netprotect.app.pairing

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter

/** The QR code holds only the app name, a format version and the one-time secret. */
private const val PREFIX = "netprotect:1:"
private val SECRET = Regex("[A-Za-z0-9_-]{43}")

fun qrContent(secret: String) = PREFIX + secret

/** The secret from a scanned code, or null for any code that isn't a NetProtect one. */
fun parseQrContent(text: String): String? =
    text.removePrefix(PREFIX).takeIf { text.startsWith(PREFIX) && SECRET.matches(it) }

fun qrMatrix(content: String, size: Int = 512): BitMatrix =
    QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))

/** Reads a QR code from a camera frame's brightness plane, or null if there is none. */
fun decodeQr(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
    } catch (e: NotFoundException) {
        null
    } catch (e: ReaderException) {
        null
    }
}

enum class Job(val wireName: String, val label: String) {
    Camera("camera", "Camera"),
    Vibration("vibration", "Vibration sensor"),
}

/** Only jobs the phone's hardware can do. */
fun availableJobs(hasCamera: Boolean, hasMotionSensor: Boolean): List<Job> =
    listOfNotNull(Job.Camera.takeIf { hasCamera }, Job.Vibration.takeIf { hasMotionSensor })

val SUGGESTED_NAMES = listOf("Hallway", "Kitchen", "Front door")

/** A phone that hasn't reported for this long is shown as offline. */
const val OFFLINE_AFTER_MS = 90_000L
const val HEARTBEAT_MS = 30_000L

/** What the owner sees. A phone that stops reporting is offline whatever it last said. */
fun shownStatus(status: String?, lastSeenMs: Long?, nowMs: Long): String = when {
    lastSeenMs == null || nowMs - lastSeenMs > OFFLINE_AFTER_MS -> "offline"
    else -> status ?: "offline"
}
