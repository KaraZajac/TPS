package org.soulstone.tps.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.soulstone.tps.data.Settings.Units
import org.soulstone.tps.gnss.Constellation
import org.soulstone.tps.gnss.FixSource
import org.soulstone.tps.gnss.FixType
import org.soulstone.tps.gnss.GnssEngine
import org.soulstone.tps.gnss.Signal
import org.soulstone.tps.gnss.SkySnapshot
import org.soulstone.tps.raw.FusedFix
import org.soulstone.tps.raw.Geo
import org.soulstone.tps.raw.OwnFixReport
import org.soulstone.tps.raw.RawState
import org.soulstone.tps.raw.Suspect
import org.soulstone.tps.raw.SyntheticSky

/** What the main screen and the OWN FIXES card say about the super position. */
class FusedTextTest {
    private fun fix(usable: Boolean, updates: Int = 60, accuracy: Double = 4.2, since: Double = 0.0, suspect: Suspect? = null) = FusedFix(
        position = SyntheticSky.home, ecef = Geo.toEcef(SyntheticSky.home), velocityEast = 0.0, velocityNorth = 0.0, velocityUp = 0.0,
        horizontalAccuracyM = accuracy, verticalAccuracyM = 6.0, satellites = 12, systems = setOf(Constellation.GPS), rejected = 0,
        reference = Constellation.GPS, interSystemBiases = emptyMap(), clockDriftMps = 0.0, sinceUpdateS = since, updates = updates,
        usable = usable, suspect = suspect, suspectForS = 8.4,
    )

    /** The main screen while TPS's own position is on it, three GPS satellites in view. */
    private fun shown(f: FusedFix) = GnssEngine.State(
        wanted = true, status = GnssEngine.Status.RUNNING, fixValid = true, fixSource = FixSource.TPS, usedSatellites = f.satellites,
        sky = SkySnapshot.of(List(3) { Signal(Constellation.GPS, it + 1, 30f, 40f, 100f * it, usedInFix = false) }),
        raw = RawState(report = OwnFixReport(emptyList(), null, emptyMap(), emptyMap(), 0, 0, fused = f)),
    )

    @Test
    fun theMainScreenSaysWhenItsHolding() {
        assertEquals("TPS fix  •  12 of 3 sats", fixHeadline(shown(fix(usable = true))))
        // Into a tunnel, or against signals it doesn't believe: the satellites of its last update aren't in it any more.
        assertEquals("TPS holding  •  3 sats in view", fixHeadline(shown(fix(usable = true, since = 8.0))))
        assertEquals("TPS holding  •  3 sats in view", fixHeadline(shown(fix(usable = true, suspect = Suspect.DRAGGED))))
        assertEquals("searching  •  3 sats in view", fixHeadline(shown(fix(usable = true)).copy(fixValid = false)))
        // The chip's fix is on show, whatever TPS's filter is doing.
        assertEquals("3D fix  •  5 of 3 sats", fixHeadline(shown(fix(usable = false, since = 40.0)).copy(fixSource = FixSource.CHIP, fixType = FixType.THREE_D, usedSatellites = 5)))
    }

    private fun text(f: FusedFix?) = fusedText(f, "3.1 m NE", Units.METRIC, measured = 2)

    @Test
    fun onScreen() {
        assertEquals("12 sats  3.1 m NE  ±4.2 m", text(fix(usable = true)))
        assertEquals("holding: signals suspect (8 s)  ±4.2 m", text(fix(usable = true, suspect = Suspect.DRAGGED)))
    }

    @Test
    fun offScreenItSaysWhy() {
        assertEquals("needs 4 satellites measured at once (2 now)", text(null))
        assertEquals("settling (4 of 10)", text(fix(usable = false, updates = 4)))
        assertEquals("lost the satellites 31 s ago", text(fix(usable = false, since = 31.0, accuracy = 80.0)))
        assertEquals("not following suspect signals (8 s)", text(fix(usable = false, accuracy = 140.0, suspect = Suspect.OUT_OF_REACH)))
        // Indoors: satellites every second, only too weak to be sure of the place.
        val unsure = text(fix(usable = false, accuracy = 21.4))
        assertTrue(unsure, !unsure.contains("lost") && unsure.contains("±21 m") && unsure.contains("±15 m"))
    }
}
