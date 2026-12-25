package com.netprotect.app

import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.sensor.Baseline
import com.netprotect.app.sensor.Calibrator
import com.netprotect.app.sensor.Cleaner
import com.netprotect.app.sensor.Detected
import com.netprotect.app.sensor.Detector
import com.netprotect.app.sensor.Kind
import com.netprotect.app.sensor.Sample
import com.netprotect.app.sensor.Trial
import com.netprotect.app.sensor.suggest
import com.netprotect.app.sensor.tilt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sin

private const val G = 9.81f

/** A sample recording (gravity removed), as a phone lying flat would have read it. */
private fun recording(name: String, gravity: Triple<Float, Float, Float> = Triple(0f, 0f, G)): List<Sample> {
    val text = File("../../sample-data/vibrations/$name.json").readText()
    val rows = Regex("\\[(-?[0-9.e-]+),(-?[0-9.e-]+),(-?[0-9.e-]+)]").findAll(text)
    return rows.mapIndexed { i, row ->
        val (x, y, z) = row.destructured
        Sample(i * 10L, x.toFloat() + gravity.first, y.toFloat() + gravity.second, z.toFloat() + gravity.third)
    }.toList()
}

private val still = Baseline(0.05, 0.02, listOf(0.0, 0.0, G.toDouble()))

private fun run(samples: List<Sample>, detector: Detector = Detector(still)): List<Detected> {
    val cleaner = Cleaner()
    return samples.mapNotNull { detector.add(it, cleaner.strength(it)) }
}

/** [seconds] of a phone at rest, with [move] added along x. */
private fun made(seconds: Double, from: Long = 0, turn: (Double) -> Float = { 0f }, move: (Double) -> Float = { 0f }) =
    (0 until (seconds * 100).toInt()).map { Sample(from + it * 10L, move(it / 100.0), 0f, G, turn(it / 100.0)) }

private fun knockAt(vararg times: Double): (Double) -> Float = { t ->
    times.firstOrNull { t >= it && t < it + 0.05 }?.let { (3 * sin((t - it) * 200)).toFloat() } ?: 0f
}

class VibrationTest {
    @Test fun eachSampleRecordingGivesItsEvent() {
        assertEquals(emptyList<Detected>(), run(recording("still")))
        assertEquals(listOf(Kind.Knock), run(recording("knock")).map { it.kind })
        assertEquals(listOf(Kind.Opened), run(recording("door-opening")).map { it.kind })
        assertEquals(listOf(Kind.ForcedEntry), run(recording("hard-impact")).map { it.kind })
    }

    @Test fun theSameRecordingAlwaysMeasuresTheSame() {
        val first = run(recording("knock")).single()
        assertEquals(first, run(recording("knock")).single())
        assertEquals(3, first.features.impacts)
        assertTrue(first.features.spacingMs in 300..400)
    }

    @Test fun howThePhoneIsHeldMakesLittleDifference() {
        for (down in listOf(Triple(G, 0f, 0f), Triple(0f, -G, 0f), Triple(5.66f, 5.66f, 5.66f))) {
            assertEquals(listOf(Kind.Knock), run(recording("knock", down)).map { it.kind })
            assertEquals(emptyList<Detected>(), run(recording("still", down)))
        }
    }

    @Test fun turningWithHardlyAnyShakingIsOpening() {
        val swing = made(5.0, turn = { if (it in 1.0..2.5) 0.6f else 0f })
        assertEquals(listOf(Kind.Opened), run(swing).map { it.kind })
    }

    @Test fun aSlowOrFastPhoneReadsTheSame() {
        val half = recording("knock").filterIndexed { i, _ -> i % 2 == 0 }
        assertEquals(listOf(Kind.Knock), run(half).map { it.kind })
    }

    @Test fun theSameKindWaitsThreeSeconds() {
        val detector = Detector(still)
        assertEquals(1, run(made(2.5, move = knockAt(0.5)), detector).size)
        assertEquals(0, run(made(2.5, from = 2_500, move = knockAt(0.1)), detector).size)
        assertEquals(1, run(made(2.5, from = 6_000, move = knockAt(0.5)), detector).size)
    }

    @Test fun aLowSettingIgnoresAGentleTap() {
        val tap: (Double) -> Float = { if (it >= 1.0 && it < 1.03) 0.5f else 0f }
        assertEquals(1, run(made(3.0, move = tap)).size)
        val low = Detector(still).apply { sensitivity = Sensitivity.Low }
        assertEquals(0, run(made(3.0, move = tap), low).size)
    }

    private fun calibrate(samples: List<Sample>, calibrator: Calibrator): Baseline? {
        val cleaner = Cleaner()
        return samples.firstNotNullOfOrNull { calibrator.add(it, cleaner.strength(it), cleaner.down()) }
    }

    @Test fun calibrationStartsAgainAfterAKnock() {
        val quiet = Calibrator(3_000)
        assertNotNull(calibrate(made(4.0), quiet))
        assertEquals(0, quiet.restarts)
        val disturbed = Calibrator(3_000)
        assertNull(calibrate(made(4.0, move = knockAt(2.0)), disturbed))
        assertTrue(disturbed.restarts > 0)
        assertNotNull(calibrate(made(4.0, from = 4_000), disturbed))
    }

    @Test fun aPhoneThatSlippedIsTilted() {
        assertEquals(0.0, tilt(listOf(0.0, 0.0, 9.8), listOf(0.0, 0.0, 9.7)), 0.01)
        assertEquals(90.0, tilt(listOf(0.0, 0.0, 9.8), listOf(9.8, 0.0, 0.0)), 0.01)
    }

    @Test fun setupSuggestsMoreSensitivityAfterAMiss() {
        val knock = run(recording("knock")).single()
        assertEquals(Sensitivity.Low, suggest(listOf(Trial(Kind.Knock, listOf(knock, knock, knock), 3)), Sensitivity.Normal))
        assertEquals(Sensitivity.High, suggest(listOf(Trial(Kind.Knock, listOf(knock), 3)), Sensitivity.Normal))
        assertEquals(Sensitivity.High, suggest(listOf(Trial(Kind.Knock, emptyList(), 3)), Sensitivity.Normal))
    }
}
