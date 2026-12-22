package com.netprotect.cameratest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SIZE = 300
private const val PERSON = 0

/** SSD MobileNet v1 trained on COCO. Returns the best "person" score in a frame. */
class PersonDetector(context: Context) : AutoCloseable {
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)
    private val scaled = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)

    init {
        val bytes = context.assets.open("detect.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    fun personScore(image: ImageProxy): Float {
        val source = image.toBitmap()
        Canvas(scaled).drawBitmap(source, null, Rect(0, 0, SIZE, SIZE), null)
        source.recycle()
        scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        input.rewind()
        for (p in pixels) {
            input.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        }
        input.rewind()

        val boxes = Array(1) { Array(10) { FloatArray(4) } }
        val classes = Array(1) { FloatArray(10) }
        val scores = Array(1) { FloatArray(10) }
        val count = FloatArray(1)
        interpreter.runForMultipleInputsOutputs(arrayOf(input), mapOf(0 to boxes, 1 to classes, 2 to scores, 3 to count))
        return (0 until count[0].toInt().coerceAtMost(10))
            .filter { classes[0][it].toInt() == PERSON }
            .maxOfOrNull { scores[0][it] } ?: 0f
    }

    override fun close() = interpreter.close()
}
