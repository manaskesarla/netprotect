package com.netprotect.cameratest

import androidx.camera.core.ImageProxy
import org.webrtc.JavaI420Buffer
import java.nio.ByteBuffer

/** Copies a camera frame into the I420 layout WebRTC expects. */
fun ImageProxy.toI420(): JavaI420Buffer {
    val out = JavaI420Buffer.allocate(width, height)
    copy(planes[0], width, height, out.dataY, out.strideY)
    copy(planes[1], (width + 1) / 2, (height + 1) / 2, out.dataU, out.strideU)
    copy(planes[2], (width + 1) / 2, (height + 1) / 2, out.dataV, out.strideV)
    return out
}

private fun copy(plane: ImageProxy.PlaneProxy, width: Int, height: Int, to: ByteBuffer, toStride: Int) {
    val from = plane.buffer
    for (y in 0 until height) {
        for (x in 0 until width) {
            to.put(y * toStride + x, from.get(y * plane.rowStride + x * plane.pixelStride))
        }
    }
}
