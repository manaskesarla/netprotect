package com.netprotect.app.detect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SIZE = 300
private const val PERSON = 0

data class Person(val box: Box, val score: Float)

interface PeopleFinder : AutoCloseable {
    /** The people in an upright picture, with boxes in that picture's coordinates. */
    fun find(upright: Bitmap): List<Person>
}

/** SSD MobileNet v1 trained on COCO, packaged with the app so it works offline. Not thread safe. */
class PersonModel(context: Context) : PeopleFinder {
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)
    private val scaled = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)

    init {
        val bytes = context.assets.open("detect.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    override fun find(upright: Bitmap): List<Person> {
        Canvas(scaled).drawBitmap(upright, null, Rect(0, 0, SIZE, SIZE), null)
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
            .map {
                val (top, left, bottom, right) = boxes[0][it]
                Person(Box(left, top, right, bottom), scores[0][it].coerceIn(0f, 1f))
            }
    }

    override fun close() = interpreter.close()
}
