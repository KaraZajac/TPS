package org.soulstone.tps.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WaypointTextTest {

    private fun line(text: String) = WaypointText.parseLine(text)

    private fun assertAt(lat: Double, lon: Double, label: String?, p: WaypointText.Parsed?, tolerance: Double = 1e-9) {
        requireNotNull(p) { "nothing parsed" }
        assertEquals("latitude", lat, p.latitude, tolerance)
        assertEquals("longitude", lon, p.longitude, tolerance)
        assertEquals("label", label, p.label)
    }

    @Test
    fun labelThenDecimal() = assertAt(44.46044, -110.82814, "Trailhead", line("Trailhead, 44.46044, -110.82814"))

    @Test
    fun decimalThenLabel() = assertAt(44.46044, -110.82814, "Camp 2", line("44.46044 -110.82814 Camp 2"))

    @Test
    fun noLabel() = assertAt(44.46044, -110.82814, null, line("44.46044,-110.82814"))

    @Test
    fun hemisphereLetters() {
        assertAt(44.46044, -110.82814, "Car", line("Car: 44.46044 N, 110.82814 W"))
        assertAt(-33.86785, 151.20732, "Opera House", line("Opera House 33.86785S 151.20732E"))
        // Longitude first, but the letters say so.
        assertAt(44.46044, -110.82814, null, line("110.82814 W 44.46044 N"))
    }

    @Test
    fun strayNumbersInTheLabelDontWin() =
        assertAt(44.1, -110.2, "Gate 12", line("Gate 12, 44.1, -110.2"))

    @Test
    fun degreesMinutesSeconds() {
        val p = line("44°27'37.6\"N 110°49'41.3\"W Camp")
        assertAt(44 + 27 / 60.0 + 37.6 / 3600, -(110 + 49 / 60.0 + 41.3 / 3600), "Camp", p, 1e-9)
    }

    @Test
    fun degreesAndDecimalMinutes() =
        assertAt(44 + 27.626 / 60, -(110 + 49.688 / 60), "Ridge", line("Ridge 44° 27.626' N, 110° 49.688' W"))

    @Test
    fun geohash() {
        val cell = Geohash.decode("9xchyjc2v")!!
        assertAt(cell.latitude, cell.longitude, "Car", line("Car 9xchyjc2v"))
        assertAt(cell.latitude, cell.longitude, "Car", line("9XCHYJC2V Car"))
    }

    @Test
    fun aWordMadeOfGeohashLettersIsntAGeohash() {
        val cell = Geohash.decode("9xchyjc2v")!!
        assertAt(cell.latitude, cell.longitude, "dense camp", line("9xchyjc2v dense camp"))
        assertNull(line("dense camp"))
    }

    @Test
    fun hemisphereLettersInFront() {
        assertAt(40.6892, -74.0445, null, line("N 40.6892 W 74.0445"))
        assertAt(40.6892, -74.0445, "Liberty", line("Liberty N40.6892, W74.0445"))
        assertAt(40.6892, -74.0445, "Route 5", line("Route 5 N 40.6892° W 74.0445°"))
        assertAt(-33.86785, 151.20732, "Opera House", line("S 33.86785 E 151.20732 Opera House"))
        assertAt(40.6892, -74.0445, "3 trees", line("W 74.0445 N 40.6892 3 trees"))
        // A letter behind the last number belongs to the label only if it can't belong to the number.
        assertAt(40.6892, -74.0445, "E gate", line("N 40.6892 W 74.0445 E gate"))
    }

    @Test
    fun degreesAndMinutesAsReceiversAndGeocachesWriteThem() {
        val lat = 40 + 41.352 / 60
        val lon = -(74 + 2.670 / 60)
        for (text in listOf(
            "N 40° 41.352 W 074° 02.670", "N 40° 41.352' W 074° 02.670'", "N40 41.352 W74 02.670", "40° 41.352 N 074° 02.670 W",
            "40° 41.352' N 74° 02.670' W", "W 074° 02.670 N 40° 41.352",
        )) {
            assertAt(lat, lon, null, line(text))
            assertAt(lat, lon, "Oak 7", line("Oak 7 $text"))
            assertAt(lat, lon, "2 steps", line("$text 2 steps"))
        }
        // Without any marks, a number right before the degrees could be the degrees.
        assertAt(lat, lon, "Oak 7", line("Oak 7, 40 41.352 N, 74 02.670 W"))
        assertNull(line("Oak 7 40 41.352 N, 74 02.670 W"))
    }

    @Test
    fun degreesMinutesSecondsEitherWay() {
        val lat = 40 + 41 / 60.0 + 21.1 / 3600
        val lon = -(74 + 2 / 60.0 + 40.2 / 3600)
        for (text in listOf(
            "N 40° 41' 21.1\" W 74° 2' 40.2\"", "N40°41'21.1\" W74°02'40.2\"", "40 41 21.1 N 74 02 40.2 W", "N 40 41 21.1 W 74 02 40.2",
            "40°41′21.1″ N, 74°2′40.2″ W", "40°41'21.1''N 74°02'40.2''W",
        )) {
            assertAt(lat, lon, null, line(text))
            assertAt(lat, lon, "Car", line("$text Car"))
        }
        // One with seconds, one without.
        assertAt(40.5, lon, null, line("40°30'N 74°02'40.2\"W"))
    }

    @Test
    fun oneLetterIsEnoughToSayWhichIsTheLatitude() {
        assertAt(40.6892, -74.0445, null, line("40.6892 N, -74.0445"))
        assertAt(44.46044, -110.82814, null, line("-110.82814, 44.46044 N"))
        assertAt(44.46, 10.5, null, line("10.5, 44.46 N"))
        assertAt(40.6892, -74.0445, "Pier", line("Pier 40.6892, 74.0445 W"))
        // Behind a sign that says the opposite, or before a word it may start, it's no hemisphere for sure.
        assertAt(40.6892, -74.0445, "E gate", line("40.6892, -74.0445 E gate"))
        assertAt(-1.5, -13.5, "N side", line("-1.5, -13.5 N side"))
        assertNull(line("1.5, 13.5 N side"))
        assertNull(line("1.5, 13.5 W side"))
        assertNull(line("-8.7, 70.4 S"))
    }

    @Test
    fun aLabelsNumberIsNotTheCoordinates() {
        assertAt(-76.18933, 117.01627, "Mile 1.25", line("Mile 1.25 S 76.18933 E 117.01627"))
        assertAt(44.46044, -80.82814, "3.5 km", line("44.46044 N 80.82814 W 3.5 km"))
    }

    @Test
    fun anElevationBehindThePositionIsNoLongitude() {
        assertAt(40.6892, -74.0445, "Trailhead 85.5", line("Trailhead, 40.6892, -74.0445, 85.5"))
        assertAt(40.6892, -74.0445, "85.000000", line("40.689200,-74.044500,85.000000"))
        assertAt(40.6892, -74.0445, "85.5", line("40.6892 N, 74.0445 W, 85.5"))
        assertAt(79.253724, -22.559218, "Gate 12 17.322460", line("Gate 12, 79.253724,-22.559218,17.322460"))
        assertAt(79.253724, -22.559218, "Camp 17.322460", line("Camp 79.253724,-22.559218,17.322460"))
        // In front it's the label's.
        assertAt(40.69, -74.04, "Mile 1.25", line("Mile 1.25 40.69 -74.04"))
        assertAt(40.6892, -74.0445, "Site 1.2", line("Site 1.2, 40.6892, -74.0445"))
    }

    @Test
    fun aMinusSignFromAWebPageAndAFullStop() {
        assertAt(40.6892, -74.0445, null, line("40.6892, \u221274.0445"))
        assertAt(40.6892, -74.0445, "Tor", line("Tor\u00a040.6892\u00a0N, 74.0445\u00a0W"))
        // Other scripts' digits; the label keeps its own.
        assertAt(40.6892, 74.0445, "\u0663", line("\u0663: \u0664\u0660.\u0666\u0668\u0669\u0662, \u0667\u0664.\u0660\u0664\u0664\u0665"))
        assertAt(40.6892, -74.0445, "Meet at", line("Meet at 40.6892, -74.0445."))
    }

    @Test
    fun whatCantBeReadForSureIsReportedNotGuessed() {
        for (text in listOf(
            // Minutes and seconds past 59.
            "40°75'21.1\"N 74°02'40.2\"W", "N 40° 72.352 W 074° 02.670", "N 40 72.352 W 74 02.670",
            // Letters that fit in front of the numbers and behind them, with different answers.
            "N 40.6892 W 74.0445 N side", "N 40 41.352 W 74 02.670 N side",
            // Degrees and minutes in one, seconds too in the other, and the letters in front.
            "N 40 41.352 W 74 2 40.2", "N40°41'21\" W74°2'", "40 41 21.1 N 74 02.67 W", "N 40° 41.5' W 74° 2' 40.2\"", "40 41.352, -74 02.670",
            // Decimal commas; two latitudes; a Plus Code, which is no geohash.
            "40,69 -74,04", "52,5200 13,4050", "40.6892 N 74.0445 N", "Pier 87G7MXQ4+M6",
        )) assertNull(text, line(text))
        // Nor is a geocache's code beside such a position its geohash.
        assertNull(line("GC7B2KE N 40° 72.352 W 074° 02.670"))
    }

    @Test
    fun theLongerGeohashWins() {
        val cell = Geohash.decode("9xchyjc2v")!!
        assertAt(cell.latitude, cell.longitude, "bench2", line("9xchyjc2v bench2"))
        assertAt(cell.latitude, cell.longitude, "bench2", line("bench2 9xchyjc2v"))
        assertAt(cell.latitude, cell.longitude, "Reference", line("Reference 9xchyjc2v"))
        // A word, or a geohash that happens to have no digit? Two of a length? Not for TPS to say.
        assertNull(line("kuhjtbuwj bench2"))
        assertNull(line("9xchyjc2v 9xchyjc2w"))
        val wordy = Geohash.decode("kuhjtbuwj")!!
        assertAt(wordy.latitude, wordy.longitude, "Camp", line("Camp kuhjtbuwj"))
    }

    @Test
    fun aLabelKeepsItsOwnBrackets() {
        assertAt(44.46044, -110.82814, "Camp (north)", line("Camp (north) 44.46044, -110.82814"))
        assertAt(44.46044, -110.82814, "Camp", line("Camp (44.46044, -110.82814)"))
        assertAt(44.46044, -110.82814, "Camp [old]", line("(44.46044, -110.82814) Camp [old]"))
    }

    @Test
    fun aNumberSignCanStartALabel() {
        val r = WaypointText.parse("# my places, 44.1, -110.2\n#1 Camp, 44.46044, -110.82814\n#\n#notes")
        assertEquals(listOf("#1 Camp"), r.waypoints.map { it.label })
        assertEquals(emptyList<String>(), r.errors)
        // Exported and read back, whatever the label starts with.
        val list = listOf(Waypoint(1, "# 5", 44.46044, -110.82814), Waypoint(2, "#1 Camp", -33.86785, 151.20732), Waypoint(3, "Mile 1.25", 40.69, -74.04))
        val again = WaypointText.parse(WaypointText.export(list)).waypoints
        assertEquals(list.map { it.label }, again.map { it.label })
        assertEquals(list.map { it.latitude }, again.map { it.latitude })
    }

    @Test
    fun theLinesThatDidntReadComeBack() {
        val r = WaypointText.parse("Camp, 44.46044, -110.82814\nnot a place\n\nCar 9xchyjc2v\n  44.1  ")
        assertEquals(2, r.waypoints.size)
        assertEquals(listOf("not a place", "44.1"), r.unread)
        assertEquals(2, r.errors.size)
    }

    @Test
    fun outOfRangeIsRejected() {
        assertNull(line("Nowhere, 95.0, 10.0"))
        assertNull(line("Nowhere, 10.0, 190.0"))
    }

    @Test
    fun nothingToRead() {
        assertNull(line("just a note"))
        assertNull(line("44.46044"))
    }

    @Test
    fun aWholeList() {
        val r = WaypointText.parse(
            """
            # my places
            Trailhead, 44.46044, -110.82814

            Car 9xchyjc2v
            not a place
            44°27'37.6"N 110°49'41.3"W
            """.trimIndent()
        )
        assertEquals(listOf("Trailhead", "Car", null), r.waypoints.map { it.label })
        assertEquals(1, r.errors.size)
        assertEquals(true, r.errors.single().startsWith("line 5:"))
    }

    @Test
    fun storageRoundTrip() {
        val list = listOf(
            Waypoint(1, "Trailhead", 44.46044, -110.82814),
            Waypoint(7, "Tab\tin\nlabel", -33.86785, 151.20732),
        )
        val back = WaypointText.deserialize(WaypointText.serialize(list))
        assertEquals(listOf(1L, 7L), back.map { it.id })
        assertEquals("Tab in label", back[1].label)
        assertEquals(list[0], back[0])
        assertEquals(emptyList<Waypoint>(), WaypointText.deserialize(""))
    }

    @Test
    fun exportReadsBack() {
        val list = listOf(Waypoint(1, "Smith's, 2nd gate", 44.46044, -110.82814))
        val again = WaypointText.parse(WaypointText.export(list)).waypoints.single()
        assertAt(44.46044, -110.82814, "Smith's, 2nd gate", again)
    }
}
