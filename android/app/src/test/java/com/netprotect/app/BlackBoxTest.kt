package com.netprotect.app

import com.netprotect.app.blackbox.Action
import com.netprotect.app.blackbox.CameraWatch
import com.netprotect.app.blackbox.Frame
import com.netprotect.app.blackbox.Piece
import com.netprotect.app.blackbox.Reason
import com.netprotect.app.blackbox.Rolling
import com.netprotect.app.blackbox.Sealed
import com.netprotect.app.blackbox.Session
import com.netprotect.app.blackbox.TamperSense
import com.netprotect.app.blackbox.VideoSetup
import com.netprotect.app.blackbox.pack
import com.netprotect.app.blackbox.unpack
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

private val setup = VideoSetup(640, 480, 90, byteArrayOf(1, 2), byteArrayOf(3))
private fun piece(n: Int) = Piece(setup, listOf(Frame(n * 1_000_000L, true, ByteArray(100) { n.toByte() })))

class BlackBoxTest {
    @Test fun onlyTheKeyOpensAPieceAndAChangedByteFails() {
        val session = Session.create()
        val sealed = session.seal(7, 1_000, piece(5))
        val opened = session.open(sealed)
        assertArrayEquals(piece(5).frames[0].data, opened.frames[0].data)
        assertEquals(90, opened.setup.rotation)
        assertThrows(Exception::class.java) { Session(session.id, Session.create().key).open(sealed) }
        val changed = sealed.bytes.clone().also { it[10] = (it[10] + 1).toByte() }
        assertThrows(Exception::class.java) { session.open(Sealed(7, 1_000, changed)) }
        // A piece can't be moved to another place or session.
        assertThrows(Exception::class.java) { session.open(Sealed(8, 1_000, sealed.bytes)) }
        assertThrows(Exception::class.java) { Session(Session.create().id, session.key).open(sealed) }
        assertNotEquals(session.id, Session.create().id)
    }

    @Test fun thirtySecondsAreKeptAndRepeatsIgnored() {
        val buffer = Rolling()
        for (n in 0L until 50) buffer.add(Sealed(n, n * 1_000, byteArrayOf()))
        buffer.add(Sealed(10, 50_000, byteArrayOf()))
        assertEquals((20L..49L).toList(), buffer.copy().map { it.sequence })
    }

    @Test fun theSavedFileReadsBack() {
        val session = Session.create()
        val (id, pieces) = unpack(pack(session.id, (1L..3L).map { session.seal(it, it, piece(it.toInt())) }))
        assertEquals(session.id, id)
        assertEquals(listOf(1L, 2L, 3L), pieces.map { it.sequence })
        assertEquals(3, pieces.map(session::open).size)
    }

    private val lockAndAlert = listOf(Action.Save(Reason.Gone))

    @Test fun aCameraThatVanishesIsLockedThenReported() {
        val watch = CameraWatch(0)
        assertEquals(emptyList<Action>(), watch.tick(2_900, false))
        assertEquals(listOf(Action.Lock), watch.tick(3_000, false))
        assertEquals(emptyList<Action>(), watch.tick(14_000, false))
        assertEquals(lockAndAlert, watch.tick(15_000, false))
        assertEquals(emptyList<Action>(), watch.tick(60_000, false))
    }

    @Test fun aCameraThatReturnsInTimeAlertsNobody() {
        val watch = CameraWatch(0)
        watch.tick(3_000, false)
        watch.heard(10_000)
        for (t in 11_000L..600_000L step 1_000) {
            watch.heard(t)
            assertEquals(if (t == 603_000L) listOf(Action.Forget) else emptyList<Action>(), watch.tick(t, false))
        }
        watch.heard(603_000)
        assertEquals(listOf(Action.Forget), watch.tick(603_000, false))
    }

    @Test fun aNormalStopIsNotAnAlarm() {
        val watch = CameraWatch(0)
        watch.stopped()
        assertEquals(emptyList<Action>(), watch.tick(60_000, false))
    }

    @Test fun whenTheNetworkFailsTheCopyIsSavedQuietly() {
        val watch = CameraWatch(0)
        watch.tick(3_000, true)
        assertEquals(listOf(Action.Save(null)), watch.tick(15_000, true))
    }

    @Test fun anAlarmSavesAtOnceAndIsToldOnce() {
        val watch = CameraWatch(0)
        assertEquals(listOf(Action.Lock, Action.Save(Reason.Moved)), watch.alarm(Reason.Moved, 1_000))
        assertEquals(emptyList<Action>(), watch.alarm(Reason.Moved, 2_000))
        // Then it is switched off: the newer copy is saved, without a second alert.
        watch.heard(2_000)
        assertEquals(listOf(Action.Save(null)), watch.tick(20_000, false))
    }

    @Test fun aPowerCutAloneIsNotTampering() {
        val sense = TamperSense()
        assertNull(sense.power(true, 80, 0))
        assertNull(sense.power(false, 80, 1_000))
        assertEquals(Reason.Unplugged, sense.motion(3.0, 0.0, 4_000))
        val later = TamperSense()
        later.power(true, 80, 0)
        later.power(false, 80, 1_000)
        assertEquals(Reason.Moved, later.motion(3.0, 0.0, 9_000))
        assertNull(later.motion(0.3, 2.0, 10_000))
        assertEquals(Reason.Battery, later.power(false, 3, 11_000))
        assertNull(later.power(false, 2, 12_000))
    }

    @Test fun aCoveredLensCountsAndALampTurningOffDoesNot() {
        fun after(mean: Double, spread: Double): List<Reason> {
            val sense = TamperSense()
            sense.picture(120.0, 40.0, 0)
            return (1..10).mapNotNull { sense.picture(mean, spread, it * 500L) }
        }
        assertEquals(listOf(Reason.Covered), after(8.0, 1.5))
        assertEquals(emptyList<Reason>(), after(30.0, 12.0)) // Dimmer, with shapes.
        val dark = TamperSense()
        assertEquals(emptyList<Reason>(), (0..20).mapNotNull { dark.picture(5.0, 1.0, it * 500L) })
    }
}
