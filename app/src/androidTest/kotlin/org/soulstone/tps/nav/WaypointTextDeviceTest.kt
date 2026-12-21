package org.soulstone.tps.nav

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The waypoint parser on Android's own regular expressions, which aren't the JVM's that the unit
 * tests run on: they take every script's digits for digits, for one, and other spaces for spaces.
 */
@RunWith(AndroidJUnit4::class)
class WaypointTextDeviceTest {
    private fun assertAt(lat: Double, lon: Double, label: String?, text: String) {
        val p = requireNotNull(WaypointText.parseLine(text)) { "nothing read in: $text" }
        assertEquals(text, lat, p.latitude, 1e-9)
        assertEquals(text, lon, p.longitude, 1e-9)
        assertEquals(text, label, p.label)
    }

    @Test
    fun theSameAnswersAsOnTheJvm() {
        val lat = 40 + 41.352 / 60
        val lon = -(74 + 2.670 / 60)
        assertAt(44.46044, -110.82814, "Trailhead", "Trailhead, 44.46044, -110.82814")
        assertAt(40.6892, -74.0445, "Route 5", "Route 5 N 40.6892 W 74.0445")
        assertAt(lat, lon, "Oak 7", "Oak 7 N 40° 41.352 W 074° 02.670")
        assertAt(lat, lon, "2 steps", "40° 41.352' N, 74° 02.670' W 2 steps")
        assertAt(40 + 41 / 60.0 + 21.1 / 3600, -(74 + 2 / 60.0 + 40.2 / 3600), "Car", "40°41′21.1″N 74°02′40.2″W Car")
        assertAt(40.6892, -74.0445, "Trailhead 85.5", "Trailhead, 40.6892, -74.0445, 85.5")
        assertAt(44.46044, -110.82814, "#1 Camp", "#1 Camp, 44.46044, -110.82814")
        val cell = Geohash.decode("9xchyjc2v")!!
        assertAt(cell.latitude, cell.longitude, "bench2", "bench2 9xchyjc2v")
        for (text in listOf("N 40° 72.352 W 074° 02.670", "N 40.6892 W 74.0445 N side", "40,69 -74,04", "Pier 87G7MXQ4+M6", "just a note")) {
            assertNull(text, WaypointText.parseLine(text))
        }
    }

    @Test
    fun otherScriptsDigitsAndSpaces() {
        // Arabic-Indic digits: Android's \d takes them, and String.toDouble() then throws.
        assertAt(40.6892, 74.0445, null, "\u0664\u0660.\u0666\u0668\u0669\u0662, \u0667\u0664.\u0660\u0664\u0664\u0665")
        assertAt(40.6892, -74.0445, "Tor", "Tor\u00a040.6892\u00a0N, 74.0445\u00a0W")
        assertAt(40.6892, -74.0445, null, "40.6892, \u221274.0445")
    }
}
