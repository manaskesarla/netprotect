package com.netprotect.app.live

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
    val row = ByteArray((width - 1) * plane.pixelStride + 1)
    val packed = if (plane.pixelStride == 1) row else ByteArray(width)
    for (y in 0 until height) {
        from.position(y * plane.rowStride)
        from.get(row)
        if (packed !== row) for (x in 0 until width) packed[x] = row[x * plane.pixelStride]
        to.position(y * toStride)
        to.put(packed, 0, width)
    }
    from.rewind()
    to.rewind()
}
