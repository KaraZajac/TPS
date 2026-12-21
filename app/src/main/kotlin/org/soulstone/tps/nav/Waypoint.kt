package org.soulstone.tps.nav

import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

data class Waypoint(val id: Long, val label: String, val latitude: Double, val longitude: Double)

/**
 * Reads waypoints from text people paste or type, one per line: a label and a position,
 * in either order. Positions can be decimal degrees (`44.46044, -110.82814`, or with
 * hemisphere letters), degrees and minutes, with seconds or without
 * (`44°27'37.6"N 110°49'41.3"W`), or a geohash (`9xchyjc2v`). The letters go behind the
 * numbers, or in front of them as GPS receivers and geocaches have it
 * (`N 44° 27.626 W 110° 49.688`). A line starting with `#` and a space is a comment.
 *
 * A line that can be read two ways is reported, not guessed at: a wrong place is worse than none.
 */
object WaypointText {

    data class Parsed(val label: String?, val latitude: Double, val longitude: Double)

    /** [unread]: the lines no position was found in; [errors] says so for each. */
    data class Result(val waypoints: List<Parsed>, val errors: List<String>, val unread: List<String> = emptyList())

    fun parse(text: String): Result {
        val waypoints = mutableListOf<Parsed>()
        val errors = mutableListOf<String>()
        val unread = mutableListOf<String>()
        text.lines().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("# ")) return@forEachIndexed
            val parsed = parseLine(line)
            if (parsed != null) {
                waypoints += parsed
            } else if (!line.startsWith("#")) {     // "#1 Camp, 44.46, -110.83" is a waypoint, "#notes" a comment
                errors += "line ${i + 1}: no coordinates or geohash in “${line.take(40)}”"
                unread += line
            }
        }
        return Result(waypoints, errors, unread)
    }

    fun parseLine(line: String): Parsed? {
        // Character for character, so that what's found is at the same place in the line itself.
        val text = String(CharArray(line.length) { plain(line[it]) })
        val found = lettered(text) ?: dms(text) ?: decimal(text) ?: geohash(text)
        if (found == null || found === UNSURE) return null
        return Parsed(label(line, found.start, found.end), found.latitude, found.longitude)
    }

    /** A web page's minus sign and spaces, and other scripts' digits, as the keyboard has them. */
    private fun plain(c: Char): Char = when {
        c == '\u2212' -> '-'
        c.isWhitespace() -> ' '
        c.isDigit() -> '0' + c.digitToInt()
        else -> c
    }

    /** A position, and the part of the line it takes up. */
    private class Found(val latitude: Double, val longitude: Double, val start: Int, val end: Int)

    /** The line can be read two ways, so it isn't. */
    private val UNSURE = Found(Double.NaN, Double.NaN, 0, 0)

    private fun String.isNorthSouth() = this == "N" || this == "S"
    private fun String.isEastWest() = this == "E" || this == "W"

    // ------------------------------------------------------------ a letter with each angle

    private const val LETTER = "([NnSsEeWw])"
    private const val APART = "[ ,;/]*"

    /**
     * An angle in one, two or three numbers, of which only the last can have decimals; a space
     * does where a mark is left out. Degrees alone need decimals or their sign: the "5 N" in a
     * label is no latitude.
     */
    private val ANGLES = listOf(
        """([0-9]{1,3}\.[0-9]+|[0-9]{1,3}(?= *°)) *°?""",
        """([0-9]{1,3})(?: *° *| +)([0-9]{1,2}(?:\.[0-9]+)?) *['′’]?""",
        """([0-9]{1,3})(?: *° *| +)([0-9]{1,2})(?: *['′’] *| +)([0-9]{1,2}(?:\.[0-9]+)?) *(?:["″”]|'')?""",
    )
    private val LETTERS_BEHIND = ANGLES.map { Regex("""(?<![\w.+-])$it *$LETTER$APART$it *$LETTER(?!\w)""") }
    private val LETTERS_IN_FRONT = ANGLES.map { Regex("""(?<![\w.'’])$LETTER *$it$APART$LETTER *$it(?!\w|\.[0-9])""") }
    private val WHOLE_NUMBER_AT_THE_END = Regex("""(?<![\w.])[0-9]{1,3} +$""")
    private val NUMBER_AT_THE_START = Regex("""^ *[0-9]""")

    private fun lettered(line: String): Found? {
        for (n in ANGLES.size downTo 1) {
            val behind = LETTERS_BEHIND[n - 1].findAll(line).firstNotNullOfOrNull { m ->
                val g = m.groupValues
                angles(m.range, g.subList(1, n + 1), g[n + 1], g.subList(n + 2, 2 * n + 2), g[2 * n + 2])
            }
            val inFront = LETTERS_IN_FRONT[n - 1].findAll(line).firstNotNullOfOrNull { m ->
                val g = m.groupValues
                angles(m.range, g.subList(2, n + 2), g[1], g.subList(n + 3, 2 * n + 3), g[n + 2])
            }
            if (behind == null && inFront == null) continue
            // "44.46044 N 80.82814 W 3.5 km" and "Mile 1.25 N 44.46044 W 80.82814": the label's
            // number has fewer decimals. "N 44.46 W 80.83 N side" could be either.
            val byFront = (inFront?.precision ?: -1) - (behind?.precision ?: -1)
            if (byFront == 0) return UNSURE
            if (byFront > 0) {
                // "W 74 2 40.2": its seconds rather than the label's number, had the other angle any.
                val open = n < 3 && inFront!!.lastIsWhole && NUMBER_AT_THE_START.containsMatchIn(line.substring(inFront.found.end))
                return if (open) UNSURE else inFront!!.found
            }
            // "40 41 21.1 N 74 02.67 W": a label's number before the degrees, or the degrees themselves?
            val cut = n == 2 && '°' !in line && WHOLE_NUMBER_AT_THE_END.containsMatchIn(line.substring(0, behind!!.found.start))
            return if (cut) UNSURE else behind!!.found
        }
        return null
    }

    /** Two angles that make a position. [precision]: the fewer decimals of the two; [lastIsWhole]: the second has none. */
    private class Angles(val found: Found, val precision: Int, val lastIsWhole: Boolean)

    private fun angles(range: IntRange, a: List<String>, letterA: String, b: List<String>, letterB: String): Angles? {
        val found = pair(range.first, range.last + 1, a, letterA, b, letterB) ?: return null
        return Angles(found, min(decimals(a.last()), decimals(b.last())), decimals(b.last()) == 0)
    }

    private fun decimals(number: String) = number.substringAfter('.', "").length

    /** The position two angles make, one north or south and the other east or west; null if they don't. */
    private fun pair(start: Int, end: Int, a: List<String>, letterA: String, b: List<String>, letterB: String): Found? {
        val la = letterA.uppercase()
        val lb = letterB.uppercase()
        val first = degrees(a, la) ?: return null
        val second = degrees(b, lb) ?: return null
        val (lat, lon) = when {
            la.isNorthSouth() && lb.isEastWest() -> first to second
            la.isEastWest() && lb.isNorthSouth() -> second to first
            else -> return null
        }
        if (abs(lat) > 90 || abs(lon) > 180) return null
        return Found(lat, lon, start, end)
    }

    /** Degrees, and minutes and seconds where there are any; null when those reach 60. */
    private fun degrees(parts: List<String>, letter: String): Double? {
        val v = parts.map { it.toDoubleOrNull() ?: 0.0 }
        if (v.drop(1).any { it >= 60 }) return null
        val d = v[0] + (v.getOrNull(1) ?: 0.0) / 60 + (v.getOrNull(2) ?: 0.0) / 3600
        return if (letter == "S" || letter == "W") -d else d
    }

    /** One angle with its marks: for pairs where only one has minutes, or seconds. */
    private val DMS = Regex(
        """([0-9]{1,3}(?:\.[0-9]+)?) *° *(?:([0-9]{1,2}(?:\.[0-9]+)?) *['′’] *(?:([0-9]{1,2}(?:\.[0-9]+)?) *(?:["″”]|''))?)? *$LETTER(?![A-Za-z])"""
    )
    private val LETTER_AT_THE_END = Regex("""(?<!\w)$LETTER *$""")

    private fun dms(line: String): Found? {
        for ((a, b) in DMS.findAll(line).toList().zipWithNext()) {
            if (!line.substring(a.range.last + 1, b.range.first).isSeparator()) continue
            val found = pair(a.range.first, b.range.last + 1, a.groupValues.subList(1, 4), a.groupValues[4], b.groupValues.subList(1, 4), b.groupValues[4]) ?: continue
            // With a letter in front as well, each may belong to the angle after it.
            return if (LETTER_AT_THE_END.containsMatchIn(line.substring(0, found.start))) UNSURE else found
        }
        return null
    }

    // ------------------------------------------------------------ decimal degrees

    /** A number, optionally with a degree sign and a hemisphere letter. */
    private val NUMBER = Regex("""(?<![\w.])([-+]?[0-9]{1,3}(?:\.[0-9]+)?) *(°)? *$LETTER?(?!\w|\.[0-9])""")

    private class Number(private val text: String, val degreeSign: Boolean, val letter: String, val start: Int, val end: Int, private val endWithoutLetter: Int) {
        constructor(m: MatchResult) : this(
            m.groupValues[1], m.groupValues[2].isNotEmpty(), m.groupValues[3].uppercase(), m.range.first, m.range.last + 1,
            (m.groups[2] ?: m.groups[1]!!).range.last + 1,
        )

        val decimals = decimals(text)
        val signed = text[0] == '-' || text[0] == '+'
        val hasLetter = letter.isNotEmpty()
        /** A sign and a letter that say the opposite: "-74.04 E". */
        val contradictory = if (text[0] == '-') letter == "N" || letter == "E" else signed && (letter == "S" || letter == "W")
        val value = text.toDouble().let { if (letter == "S" || letter == "W") -abs(it) else it }

        /** The letter left to the label. */
        fun withoutLetter() = Number(text, degreeSign, "", start, endWithoutLetter, endWithoutLetter)
    }

    /** Two numbers read as a position. [score]: how much they look like one; [precision]: the fewer decimals of the two. */
    private class Reading(val found: Found, val score: Int, val precision: Int) : Comparable<Reading> {
        override fun compareTo(other: Reading) = compareValuesBy(this, other, { it.score }, { it.precision })
    }

    private fun decimal(line: String): Found? {
        val numbers = NUMBER.findAll(line).map(::Number).toList()
        val letters = numbers.any { it.hasLetter }
        var best: Reading? = null
        var from = 0
        while (from < numbers.size) {
            // A run of numbers with only separators between them.
            var to = from
            while (to + 1 < numbers.size && line.substring(numbers[to].end, numbers[to + 1].start).isSeparator()) to++
            val run = numbers.subList(from, to + 1)
            val readings = run.zipWithNext().mapNotNull { (a, b) -> reading(line, a, b, run.size, letters) }
            val top = readings.maxOrNull()
            if (top != null) {
                // As good as each other: in "40.68920, -74.04450, 85.50000" the last is an elevation,
                // in "Mile 1.25 40.69 -74.04" the first is the label's, which hardly has more decimals.
                val before = line.substring(0, run[0].start).trimEnd()
                val alone = before.isEmpty() || before.last() in SEPARATORS + ":|"
                val equals = readings.filter { it.compareTo(top) == 0 }
                val pick = if (alone || top.precision >= 3) equals.first() else equals.last()
                // Among runs, the later one.
                if (best == null || pick >= best) best = pick
            }
            from = to + 1
        }
        return best?.found
    }

    /**
     * [a] and [next], beside each other in a run of [inRun] numbers, as a position; null when they
     * can't be one, or may be parts of one. [letters]: some number in the line has a letter.
     */
    private fun reading(line: String, a: Number, next: Number, inRun: Int, letters: Boolean): Reading? {
        if (a.contradictory) return null
        // "40.68920, -74.04450 E gate": the letter is the label's.
        val b = if (next.contradictory) next.withoutLetter() else next
        val (lat, lon) = position(a, b) ?: return null
        if (a.hasLetter != b.hasLetter) {
            // "41.352 W 77": minutes, and the next degrees.
            val bare = if (a.hasLetter) b else a
            if (bare.decimals == 0 && !bare.signed) return null
            // "40.68920, 74.04450 N side": its letter or the label's? Alone at the end its own, unless
            // there are signs as well.
            val other = if (b.hasLetter) position(a, b.withoutLetter()) else null
            if (other != null && other != lat to lon && (a.signed || b.signed || line.startsWith(" ", b.end))) return null
        } else if (!a.hasLetter && (a.decimals == 0 || b.decimals == 0)) {
            // Whole degrees, unless there are letters about, or numbers enough for minutes ("40 41.4 -74 2.7")
            // or decimal commas ("40,69 -74,04").
            if (letters || inRun >= 4) return null
        }
        // "40° 41.352": degrees and their minutes.
        if (!(a.hasLetter && b.hasLetter) && a.degreeSign != b.degreeSign && (if (a.degreeSign) a else b).decimals == 0) return null
        // Decimals or a letter make it a coordinate rather than a number in a label, a letter each more so.
        val score = listOf(a, b).count { it.decimals > 0 || it.hasLetter } + if (a.hasLetter && b.hasLetter) 1 else 0
        return Reading(Found(lat, lon, a.start, b.end), score, min(a.decimals, b.decimals))
    }

    /** Latitude and longitude: in that order unless a letter says otherwise. */
    private fun position(a: Number, b: Number): Pair<Double, Double>? {
        if (a.letter.isNorthSouth() && b.letter.isNorthSouth() || a.letter.isEastWest() && b.letter.isEastWest()) return null
        val swapped = a.letter.isEastWest() || b.letter.isNorthSouth()
        val at = if (swapped) b.value to a.value else a.value to b.value
        return at.takeIf { (lat, lon) -> abs(lat) <= 90 && abs(lon) <= 180 }
    }

    // ------------------------------------------------------------ geohash

    /** Not the parts of a Plus Code (`87G7MXQ4+M6`), which use much the same letters. */
    private val TOKEN = Regex("""(?<![\w+])[0-9A-Za-z]+(?![\w+])""")

    private fun geohash(line: String): Found? {
        // Degree signs mean coordinates that couldn't be read, whatever stands beside them.
        if ('°' in line) return null
        val candidates = TOKEN.findAll(line)
            .filter { it.value.length in 5..12 && Geohash.isValid(it.value) && it.value.any(Char::isLetter) }
        // Real geohashes almost always contain a digit; a long all-letter one still counts, but a
        // short all-letter word in a label ("dense") doesn't. Of two, the longer ("bench2" is a
        // label) if it has a digit; a longer word of letters, or two as long, could be either.
        val (withDigits, words) = candidates.partition { t -> t.value.any(Char::isDigit) }
        val word = words.filter { it.value.length >= 7 }.maxByOrNull { it.value.length }
        val longest = withDigits.maxByOrNull { it.value.length }
        val pick = longest ?: word ?: return null
        if (longest != null && word != null && word.value.length > longest.value.length) return UNSURE
        if ((if (longest != null) withDigits else words).count { it.value.length == pick.value.length } > 1) return UNSURE
        val cell = Geohash.decode(pick.value) ?: return null
        return Found(cell.latitude, cell.longitude, pick.range.first, pick.range.last + 1)
    }

    // ------------------------------------------------------------ helpers

    private const val SEPARATORS = ",;/"

    private fun String.isSeparator() = all { it.isWhitespace() || it in SEPARATORS }

    /** What's left of the line once the position is cut out, without stray separators or the brackets it stood in. */
    private fun label(line: String, start: Int, end: Int): String? {
        fun stray(c: Char) = c.isWhitespace() || c in ",;:|-–—"
        val before = line.substring(0, start).trimStart(::stray).trimEnd { stray(it) || it in "([" }
        val after = line.substring(end).trimStart { stray(it) || it in ")]." }.trimEnd(::stray)
        return "$before $after".trim().replace(Regex("""\s+"""), " ").ifEmpty { null }
    }

    // ------------------------------------------------------------ storage and export

    /** Storage format: one waypoint per line, tab-separated id, label, latitude, longitude. */
    fun serialize(waypoints: List<Waypoint>): String = waypoints.joinToString("\n") {
        listOf(it.id.toString(), it.label.replace(Regex("""[\t\r\n]"""), " "), it.latitude.toString(), it.longitude.toString())
            .joinToString("\t")
    }

    fun deserialize(text: String): List<Waypoint> = text.lines().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size != 4) return@mapNotNull null
        val id = f[0].toLongOrNull() ?: return@mapNotNull null
        val lat = f[2].toDoubleOrNull() ?: return@mapNotNull null
        val lon = f[3].toDoubleOrNull() ?: return@mapNotNull null
        Waypoint(id, f[1], lat, lon)
    }

    /** One `label, latitude, longitude` line per waypoint, which [parse] reads back. */
    fun export(waypoints: List<Waypoint>): String = waypoints.joinToString("\n") {
        val position = String.format(Locale.ROOT, "%.6f, %.6f", it.latitude, it.longitude)
        // A line that starts with # is a comment, so a label that does goes behind.
        if (it.label.startsWith("#")) "$position, ${it.label}" else "${it.label}, $position"
    }
}
