package org.soulstone.tps.raw

import java.io.BufferedWriter
import java.io.File
import java.io.FilterWriter
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The motion sensors as a recording keeps them, read back the way the replay tests read it. */
class RawRecorderTest {
    @Test
    fun motionSamplesGoInAtTwentyFiveASecondAndComeBackOut() {
        val dir = Files.createTempDirectory("tps-rec").toFile()
        val start = 7_000_000_000_000L
        val recorder = RawRecorder(dir) { start }
        // Nothing is kept before a recording starts.
        recorder.accel(start - 1_000_000_000L, 0.0, 0.0, 9.81)
        recorder.start("test")
        var t = start + 3_000_000L
        while (t < start + 2_000_000_000L) {
            recorder.accel(t, 0.01, -0.02, 9.81)
            recorder.gyro(t + 1_000_000L, 0.001, 0.002, -0.003)
            t += 20_000_000L     // 50 a second
        }
        val file = recorder.stop()!!
        // Nor after it stops.
        recorder.gyro(t, 1.0, 1.0, 1.0)
        val r = RecordingFile.read(file.readLines().asSequence())
        assertEquals(50.0, r.accel.size.toDouble(), 1.0)
        assertEquals(50.0, r.gyro.size.toDouble(), 1.0)
        assertTrue(r.accel.all { it.tNs in start until start + 2_000_000_000L })
        assertEquals(9.81, r.accel.map { it.z }.average(), 1e-3)
        assertEquals(-0.003, r.gyro.map { it.z }.average(), 1e-4)
        // The recording pairs the sensors' clock with UTC.
        assertEquals(start, r.clockPair!!.first)
        dir.deleteRecursively()
    }

    /** A disk with [room] characters left. */
    private class Disk(var room: Int) {
        fun open(f: File) = BufferedWriter(object : FilterWriter(f.writer()) {
            override fun write(c: CharArray, off: Int, len: Int) {
                if (len > room) throw IOException("No space left on device")
                room -= len
                super.write(c, off, len)
            }
        })
    }

    private fun RawRecorder.shake(seconds: IntRange) {
        for (k in seconds.first * 50..seconds.last * 50) {
            accel(k * 20_000_000L, 0.0, 0.0, 9.81)
            motion(MotionReading(Motion.STILL, 0.01, 0.01))
        }
    }

    @Test
    fun aFullPhoneEndsTheRecordingAndSaysSo() {
        val dir = Files.createTempDirectory("tps-rec").toFile()
        val disk = Disk(room = 30_000)
        val recorder = RawRecorder(dir, disk::open) { 1L }
        recorder.start("test")
        assertTrue(recorder.recording)
        recorder.shake(0..60)
        assertFalse(recorder.recording)
        assertTrue(recorder.failed)
        // What it has can still be saved.
        assertTrue(recorder.stop()!!.length() > 0)
        assertTrue("still failed after the stop", recorder.failed)
        // With room again the next one works, and has nothing of the last one in it.
        disk.room = 1_000_000
        recorder.start("test")
        assertFalse(recorder.failed)
        recorder.shake(100..110)
        val again = RecordingFile.read(recorder.stop()!!.readLines().asSequence())
        assertFalse(recorder.failed)
        assertTrue(again.accel.all { it.tNs >= 100_000_000_000L })
        dir.deleteRecursively()
    }

    @Test
    fun aFullPhoneAtTheVeryEndIsNoticedToo() {
        // Everything still in the buffer when the recording stops, and no room for it.
        val dir = Files.createTempDirectory("tps-rec").toFile()
        val recorder = RawRecorder(dir, Disk(room = 0)::open) { 1L }
        recorder.start("test")
        recorder.stop()
        assertTrue(recorder.failed)
        dir.deleteRecursively()
    }

    @Test
    fun aRecordingThatCantEvenStartIsNoCrash() {
        val dir = Files.createTempDirectory("tps-rec").toFile()
        val recorder = RawRecorder(File(dir, "a file, not a folder").apply { writeText("") }) { 1L }
        recorder.start("test")
        assertFalse(recorder.recording)
        assertTrue(recorder.failed)
        assertEquals(null, recorder.file)
        dir.deleteRecursively()
    }

    @Test
    fun theLastRecordingIsStillThereAfterTheAppIsGone() {
        val dir = Files.createTempDirectory("tps-rec").toFile()
        assertEquals(null, RawRecorder(dir) { 1L }.apply { findLast() }.file)
        File(dir, "tps_raw_20261101_100000.txt").apply { writeText("older"); setLastModified(1_000_000L) }
        val newer = File(dir, "tps_raw_20261102_100000.txt").apply { writeText("newer"); setLastModified(2_000_000L) }
        val recorder = RawRecorder(dir) { 1L }
        recorder.findLast()
        assertEquals(newer, recorder.file)
        assertFalse(recorder.recording)
        dir.deleteRecursively()
    }
}
