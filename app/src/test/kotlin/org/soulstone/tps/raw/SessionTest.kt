package org.soulstone.tps.raw

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.soulstone.tps.gnss.Constellation

/**
 * Leaving TPS and coming back. The app keeps one super position for as long as its process lives
 * and starts the integrity checks afresh each time it comes on screen, so what happened last time
 * mustn't be told again as news, and a GNSS clock that started over meanwhile mustn't read as a
 * jump. Also what a restart of that clock does in the middle of a session.
 */
class SessionTest {

    /** What one round looked like: the second it came at, the fix, the checks and the truth. */
    private class Seen(val t: Int, val fix: FusedFix?, val report: IntegrityReport, val truth: Ecef) {
        fun check(c: Check) = report.checks.first { it.check == c }
        val errorM: Double get() = Solver.offset(Geo.toGeodetic(truth), fix!!.ecef).let { hypot(it[0], it[1]) }
    }

    /**
     * Runs [sky] for the seconds in each of [sessions], as the app does: one filter throughout, the
     * monitor reset at the start of each. [clock] changes what the chip's clock says.
     */
    private fun run(
        sky: Sky, vararg sessions: IntRange, motion: (Int) -> Motion = { Motion.UNKNOWN },
        clock: (Int, RawClock) -> RawClock = { _, c -> c },
    ): List<List<Seen>> {
        val filter = SuperPosition()
        val monitor = IntegrityMonitor()
        val rounds = SyntheticSky.rounds(sky, sessions.maxOf { it.last } + 1)
        return sessions.map { session ->
            monitor.reset()
            monitor.startSession(null)
            session.map { k ->
                val r = rounds[k]
                val c = clock(k, r.clock).copy(elapsedRealtimeNanos = BOOT_NS + k * 1_000_000_000L)
                val f = filter.step(c, r.observations, SyntheticSky.start, null, r.tow, motion = motion(k))
                val report = monitor.update(
                    IntegrityInput(
                        elapsedS = c.elapsedRealtimeNanos!! * 1e-9, signals = r.signals, fused = f,
                        chip = Geo.toGeodetic(r.truth), chipAccuracyM = 5.0, gnssMinusElapsedMs = r.gnssMinusElapsedMs, motion = motion(k),
                    )
                )
                Seen(k, f, report, r.truth)
            }
        }
    }

    /** The chip's clock starting over from a second or so at [second], GPS time running on: its count goes up. */
    private fun startsOver(second: Int): (Int, RawClock) -> RawClock = { k, c ->
        if (k < second) {
            c
        } else {
            val back = 5_000_000_000_000L + second * 1_000_000_000L - 1_000_000_000L
            c.copy(timeNanos = c.timeNanos - back, fullBiasNanos = c.fullBiasNanos!! - back, discontinuityCount = c.discontinuityCount + 1)
        }
    }

    private fun raised(session: List<Seen>) = session.firstOrNull { it.report.level != Severity.OK }
        ?.let { "at ${it.t}: ${it.report.headline?.text}" }

    @Test
    fun aClockJumpLastTimeIsntNewsThisTime() {
        val (first, second) = run(Sky(steered = false, clockStep = { t -> if (t == 20) 600.0 else 0.0 }), 0 until 60, 900 until 930)
        assertEquals(Severity.CAUTION, first[20].check(Check.CLOCK).severity)
        assertEquals(null, raised(second))
    }

    @Test
    fun aHoldThatEndedLastTimeIsntNewsThisTime() {
        // A 5 km takeover, followed once it could have been reached: a caution then, not every time after.
        val (first, second) = run(Sky(spoof = { t, _ -> if (t in 60 until 300) 5_000.0 to 0.0 else null }), 0 until 240, 1_500 until 1_530)
        assertEquals(1, first.last().fix!!.released)
        assertEquals(null, raised(second))
    }

    @Test
    fun aGnssClockThatStartedOverWhileAwayIsNoJump() {
        // Many chips count from zero each time the receiver powers up.
        val (_, second) = run(Sky(), 0 until 60, 660 until 700, clock = startsOver(660))
        assertEquals(null, raised(second))
        assertTrue(second.last().fix!!.usable)
    }

    @Test
    fun aGnssClockThatStartsOverMidSessionKeepsThePosition() {
        // The same in the middle of a session: a reset of the chip's clock, not of where the phone is.
        val seen = run(Sky(path = Path { t -> 10.0 * t to 0.0 }), 0 until 90, clock = startsOver(45)).single()
        assertEquals(null, raised(seen))
        assertTrue("restarted", seen.drop(45).all { it.fix!!.restarts == 0 && it.fix.usable })
        val worst = seen.drop(45).maxOf { it.errorM }
        assertTrue("worst $worst m", worst < 5.0)
    }

    @Test
    fun aClockResetTheChipReportsIsntCalledUnreported() {
        // The count goes up and the chip's first guess at the time is 10 ms (3 000 km) out.
        val seen = run(Sky(steered = false, discontinuityAt = 45, clockStep = { t -> if (t == 45) 3.0e6 else 0.0 }), 0 until 90).single()
        assertEquals(null, raised(seen))
        assertTrue("restarted", seen.drop(45).all { it.fix!!.restarts == 0 && it.fix.usable })
        assertTrue(seen.drop(45).maxOf { it.errorM } < 3.0)
        // The same jump unreported is worth a word.
        val silent = run(Sky(steered = false, clockStep = { t -> if (t == 45) 3.0e6 else 0.0 }), 0 until 90).single()
        assertEquals(Severity.CAUTION, silent[45].check(Check.CLOCK).severity)
    }

    @Test
    fun aLateStartThatCantBeSolvedLeavesTheFilterRunning() {
        // Started cold; then the chip has a good fix in a round with only two satellites.
        val filter = SuperPosition()
        val two = SyntheticSky.rounds(Sky(), 1).single().observations.take(2).map { it.constellation to it.svid }
        val rounds = SyntheticSky.rounds(Sky(keep = { t, c, svid -> t < 6 || c to svid in two }), 12)
        val fixes = rounds.mapIndexed { k, r -> filter.step(r.clock, r.observations, if (k < 6) null else r.truth, null, r.tow, startAccuracyM = if (k < 6) null else 8.0) }
        assertEquals(2, rounds[6].observations.size)
        assertTrue(fixes.drop(1).all { it != null })
        assertTrue(fixes.last()!!.updates > 8)
    }

    @Test
    fun aHoldDoesntOutliveALongAbsence() {
        // Holding against a takeover when TPS leaves the screen; back an hour later under an honest
        // sky. An hour on, the phone may be anywhere: nothing to hold on to, and nothing to report.
        val (first, second) = run(Sky(path = Path { t -> 1.4 * t to 0.0 }, spoof = { t, _ -> if (t in 60 until 90) 5_000.0 to 0.0 else null }), 0 until 80, 3_700 until 3_730)
        assertEquals(Suspect.OUT_OF_REACH, first.last().fix!!.suspect)
        assertEquals(null, raised(second))
        assertTrue(second.last().fix!!.usable && second.last().errorM < 5.0)
    }

    @Test
    fun aQuickLookAwayKeepsThePosition() {
        // Ten seconds in another app: still the same position, no settling again.
        val (_, second) = run(Sky(), 0 until 60, 70 until 90)
        assertTrue(second.all { it.fix!!.usable && it.fix.restarts == 0 })
        assertEquals(null, raised(second))
    }

    // ---------------------------------------------------------------- one round's evidence

    @Test
    fun aRoundWithoutMeasurementsIsNoEvidence() {
        // One round of GPS that doesn't fit, then nothing at all (into a tunnel): one odd round,
        // not three.
        val sky = Sky(spoof = { t, c -> if (t == 60 && c == Constellation.GPS) 0.0 to 2_000.0 else null }, keep = { t, _, _ -> t <= 60 })
        val seen = run(sky, 0 until 75).single()
        assertTrue(seen[60].fix!!.rejectedBySystem.getValue(Constellation.GPS) >= 2)
        val alert = seen.firstOrNull { it.check(Check.SYSTEMS).severity != Severity.OK }
        assertEquals(null, alert?.let { "at ${it.t}: ${it.check(Check.SYSTEMS).text}" })
        assertEquals(0, seen[62].fix!!.rejectedBySystem.size + seen[62].fix!!.acceptedBySystem.size)
    }

    // ---------------------------------------------------------------- holds

    @Test
    fun signalsThatAgreeAgainEndAHoldQuietly() {
        // Walking, no motion sensors: a 5 km takeover for 15 s, then the honest sky again. Nothing
        // was followed, so nothing "may be false".
        val seen = run(Sky(path = Path { t -> 1.4 * t to 0.0 }, spoof = { t, _ -> if (t in 60 until 75) 5_000.0 to 0.0 else null }), 0 until 130).single()
        assertEquals(Suspect.OUT_OF_REACH, seen[70].fix!!.suspect)
        val last = seen.last()
        assertEquals(null, last.fix!!.suspect)
        assertEquals("holds ended by following", 0, last.fix.released)
        assertEquals("restarts", 0, last.fix.restarts)
        assertTrue("off by ${last.errorM} m", last.errorM < 3.0)
        assertEquals(null, last.report.headline?.text)
    }

    @Test
    fun aColdStartIsNoWayRoundTheReachCheck() {
        // TPS starts before the chip has a fix, settles, and loses the sky for 40 s. Then false
        // signals 20 km away, which the chip follows: TPS must hold, as it does when it began
        // from the chip's fix.
        for (chipAtStart in listOf(true, false)) {
            val sky = Sky(keep = { t, _, _ -> t !in 60 until 100 }, spoof = { t, _ -> if (t >= 100) 20_000.0 to 0.0 else null })
            val filter = SuperPosition()
            val fixes = SyntheticSky.rounds(sky, 110).mapIndexed { k, r ->
                val fake = SyntheticSky.position(sky.path, r.t, 20_000.0 to 0.0)
                val chip = if (k >= 100) fake else SyntheticSky.start
                filter.step(r.clock, r.observations, chip, null, r.tow, startAccuracyM = if (k >= 100 || chipAtStart) 8.0 else null)
            }
            assertTrue(fixes[59]!!.usable)
            assertEquals("chip's fix at the start: $chipAtStart", Suspect.OUT_OF_REACH, fixes[100]?.suspect)
        }
    }

    @Test
    fun aColdStartIsStillRedoneFromTheChipsFirstGoodFix() {
        // What the late start is for: a weak snapshot, and the chip a few seconds later.
        val filter = SuperPosition()
        val rounds = SyntheticSky.rounds(Sky(codeNoise = 25.0, codeSigma = 40.0), 8)
        val before = rounds.take(5).map { r -> filter.step(r.clock, r.observations, null, null, r.tow) }.last()
        assertNotNull(before)
        val r = rounds[5]
        val after = filter.step(r.clock, r.observations, r.truth, null, r.tow, startAccuracyM = 5.0)!!
        assertEquals(0, after.updates)
        assertEquals(0.0, (after.ecef - r.truth).norm(), 1e-6)
    }

    // ---------------------------------------------------------------- hours on screen

    /** The time check alone, over [hours] of rounds, with GNSS time against the phone's clock as [offsetMs] has it. */
    private fun timeCheck(hours: Double, offsetMs: (Double) -> Double): List<CheckResult> {
        val monitor = IntegrityMonitor()
        return List((hours * 3_600).toInt()) { k ->
            val input = IntegrityInput(elapsedS = k.toDouble(), signals = emptyList(), gnssMinusElapsedMs = 1_700_000_000_000L + Math.round(offsetMs(k.toDouble())))
            monitor.update(input).checks.first { it.check == Check.TIME }
        }
    }

    @Test
    fun aPhoneClockThatRunsALittleFastIsNoTimeJump() {
        // 40 parts per million, an ordinary crystal: half a second after three and a half hours.
        val results = timeCheck(6.0) { t -> 0.04 * t }
        assertEquals(null, results.firstOrNull { it.severity != Severity.OK }?.text)
    }

    @Test
    fun aTimeJumpAfterHoursIsStillCaughtAndSoIsOneThatCreepsIn() {
        val jump = timeCheck(2.0) { t -> 0.04 * t + if (t >= 7_000) 800.0 else 0.0 }
        assertEquals(7_000, jump.indexOfFirst { it.severity == Severity.ALERT })
        // Pulled along at 5 ms a second, far beyond any crystal.
        val creep = timeCheck(0.5) { t -> if (t < 600) 0.0 else 5.0 * (t - 600) }
        val at = creep.indexOfFirst { it.severity == Severity.ALERT }
        assertTrue("caught at $at", at in 700..720)
    }

    private companion object {
        /** The phone's monotonic clock at second 0. */
        const val BOOT_NS = 50_000_000_000_000L
    }
}
