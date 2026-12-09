package tools.automatis.aiagentdashboard

import com.intellij.ui.SimpleTextAttributes
import java.text.BreakIterator

/**
 * A piece of the text line of a row: the name first, then the grey texts after it.
 *
 * @property compact the shorter text that stands for the piece when the full text would leave the name too little room, or
 * null when the piece has none
 * @property yieldsToName whether the piece takes only the room that is left when the whole name is shown: the full text when that
 * fits, else the compact text, else nothing, and it never makes the name shorter
 */
internal class TextPart(
    val text: String,
    val attributes: SimpleTextAttributes,
    val compact: String?,
    val yieldsToName: Boolean = false,
)

/**
 * The compact form of the grey text of a fragment, carried as the tag of the fragment. A text that [yieldsToName] never makes the
 * name shorter, see [TextPart.yieldsToName].
 */
internal class CompactText(
    val text: String,
    val yieldsToName: Boolean = false,
)

private const val ELLIPSIS = "…"

// Characters of the name, a character being what the user sees as one: a letter with its combining marks, an emoji, a flag.
private const val NAME_BEFORE_COMPACT = 8
private const val NAME_MINIMUM = 3

/**
 * The most UTF-16 units of a name for which the question "does the whole name fit" is asked. The question costs one linear
 * measure of a text of at most this many units, made at most once for each [fitText] and used by all its passes; a longer
 * name is never measured and never shown whole. This bound belongs to that question only: no slice, no characters and no
 * cut depend on it, see [MAX_SCAN_UNITS] for the search of a cut.
 */
internal const val MAX_WHOLE_NAME_UNITS = 1024

/**
 * The most UTF-16 units of a name that are searched for a cut, whatever the length of the name. The widest column is 320
 * pixels, scaled with the IDE, and a glyph that takes room is at least about 2 pixels, scaled in the same way, so no more than
 * 160 characters can be shown, and a cut of a name of more than 256 units is found in its first 256 in any column. A cut that
 * does not fit costs one measure of a prefix for each unit, so a pass measures at most 256 prefixes of at most 256 units
 * and the ellipsis, less than 256 * 257 = 65792 units, and a row of four texts has at most seven passes. This bound belongs
 * to the search of a cut only: it does not know whether the whole name was measured, see [MAX_WHOLE_NAME_UNITS].
 */
internal const val MAX_SCAN_UNITS = 256

/**
 * The texts that a row paints for its [parts] in [room] pixels, one for each part that is painted, in order. [widthOf] gives
 * the width of a text in the attributes of its part.
 *
 * - When all the parts fit, they are painted as they are. The name is measured once, and only when it has at most
 *   [MAX_WHOLE_NAME_UNITS] units; a longer name does not fit, whatever its width. The same measure answers the question
 *   whether the whole name fits in every later pass.
 * - Else the grey parts after the name stay and the name is cut at its end, between two characters, and closed with an
 *   ellipsis, so the grey parts follow the cut name and end before the room ends. The cut is searched in the first
 *   [MAX_SCAN_UNITS] units of the name; when the name is longer than that, the last character of them is not used, because it
 *   can go on in the rest of the name.
 * - A part with a compact form shows it when the full text would leave fewer than [NAME_BEFORE_COMPACT] characters of the
 *   name. A name that is shorter than that is compared with its own length.
 * - A part that yields to the name, see [TextPart.yieldsToName], is shown only beside the whole name: in full when that fits, else in
 *   its compact form, else it is dropped (with the parts after it, as the others). It never makes the name shorter: when the name
 *   alone does not fit, it is cut as without the part.
 * - The name keeps at least [NAME_MINIMUM] characters. When the grey parts leave it less, they are dropped from the end, one
 *   by one, until it does. With none of them left the name takes all the room, and nothing is painted where not even the
 *   ellipsis fits.
 */
internal fun fitText(
    parts: List<TextPart>,
    room: Int,
    widthOf: (String, SimpleTextAttributes) -> Int,
): List<String> {
    val full = parts.map { it.text }
    val name = full.first()
    // The whole name: the one question that depends on MAX_WHOLE_NAME_UNITS, answered once.
    val nameWidth = if (name.length <= MAX_WHOLE_NAME_UNITS) widthOf(name, parts[0].attributes) else null
    if (nameWidth != null && nameWidth + (1 until parts.size).sumOf { widthOf(full[it], parts[it].attributes) } <= room) return full
    val compact = parts.map { it.compact ?: it.text }
    // The cuts: the one search that depends on MAX_SCAN_UNITS, which knows nothing of the measure of the whole name.
    val cuts = CutPrefixes(name)
    val nameWidthOf = { text: String -> widthOf(text, parts[0].attributes) }

    // The name for [space] pixels that keeps at least [wanted] characters when it is cut: whole when it fits, else its longest cut.
    fun nameIn(
        space: Int,
        wanted: Int,
    ): String? = if (nameWidth != null && nameWidth <= space) name else cuts.longestFit(space, wanted, nameWidthOf)

    // The name for the grey parts [texts] up to the part [kept], or null when it keeps fewer than [wanted] characters.
    fun fitWith(
        texts: List<String>,
        kept: Int,
        wanted: Int,
    ): List<String>? {
        val grey = (1..kept).sumOf { widthOf(texts[it], parts[it].attributes) }
        return nameIn(room - grey, wanted)?.let { listOf(it) + texts.subList(1, kept + 1) }
    }

    // The whole name with the grey parts [texts] up to the part [kept], or null when they do not fit together.
    fun fitWholeWith(
        texts: List<String>,
        kept: Int,
    ): List<String>? {
        val grey = (1..kept).sumOf { widthOf(texts[it], parts[it].attributes) }
        return if (nameWidth != null && nameWidth + grey <= room) listOf(name) + texts.subList(1, kept + 1) else null
    }
    for (kept in parts.size - 1 downTo 1) {
        if ((1..kept).any { parts[it].yieldsToName }) {
            // The name wins: both forms are tried only with the whole name.
            fitWholeWith(full, kept)?.let { return it }
            fitWholeWith(compact, kept)?.let { return it }
            continue
        }
        // Without a compact form among the kept parts both texts are the same, and the second test is the weaker one.
        if ((1..kept).any { parts[it].compact != null }) fitWith(full, kept, NAME_BEFORE_COMPACT)?.let { return it }
        fitWith(compact, kept, NAME_MINIMUM)?.let { return it }
    }
    return listOf(nameIn(room, 0) ?: "")
}

/** The fewest characters of the name of a project that a row of the Queue block shows when it cuts the name; with fewer it shows none. */
private const val PLACE_MINIMUM = 3

/**
 * What a row of the Queue block paints: the [texts] of its parts, one for each part (the name of the project, the second part, is empty when it is dropped), and whether
 * the [iconShown] of the project stands between the name of the terminal and the name of the project.
 */
internal class QueueFit(
    val texts: List<String>,
    val iconShown: Boolean,
)

/**
 * What a row of the Queue block paints for its [parts] in [room] pixels: the name of the terminal, the name of its project (the second part), and the parts after them, with
 * the icon of the project between the first two. The icon takes [iconWidth] pixels (with the small gap before it), and the name of the project starts [textGap] pixels after
 * the icon. Fitting goes from what is least needed:
 * - everything fits: all as it is, with the icon;
 * - the name of the terminal fits whole with the icon: the name of the project is cut at its end and closed with an ellipsis; it shows at least [PLACE_MINIMUM] characters,
 *   and with fewer it is dropped and the icon stays alone;
 * - the name of the terminal does not fit whole even with the icon: the icon and the name of the project are dropped, and the name of the terminal is cut as [fitText] cuts it.
 * The parts after the project name are kept as [fitText] keeps them without it. The result has the place of the project name always, empty when it is dropped, so a text is
 * painted with its own part.
 */
internal fun fitQueueRow(
    parts: List<TextPart>,
    room: Int,
    iconWidth: Int,
    textGap: Int,
    widthOf: (String, SimpleTextAttributes) -> Int,
): QueueFit {
    if (parts.size < 2) return QueueFit(fitText(parts, room, widthOf), false)
    if (parts.indices.sumOf { widthOf(parts[it].text, parts[it].attributes) } + iconWidth + textGap <= room) {
        return QueueFit(parts.map { it.text }, true)
    }
    val place = parts[1]
    val others = parts.filterIndexed { index, _ -> index != 1 }
    val withIcon = fitText(others, room - iconWidth, widthOf)
    if (withIcon[0] == parts[0].text) {
        val placeRoom = room - iconWidth - textGap - withIcon.indices.sumOf { widthOf(withIcon[it], others[it].attributes) }
        val cut = fitText(listOf(place), placeRoom, widthOf).first()
        val shown = if (cut.removeSuffix(ELLIPSIS).trim().length >= PLACE_MINIMUM) cut else ""
        return QueueFit(listOf(withIcon[0], shown) + withIcon.drop(1), true)
    }
    val bare = fitText(others, room, widthOf)
    return QueueFit(listOf(bare[0], "") + bare.drop(1), false)
}

/**
 * Whether a name that a row paints as [shown] is still readable, for the room that an optional text took: the whole [name] is shown, or
 * its first [NAME_BEFORE_COMPACT] characters or more are, a character being what the user sees as one. The ellipsis that closes a cut is
 * no character of the name. A row paints the time of a wait only when this holds for the room that the time leaves, see [fitText].
 */
internal fun nameStaysReadable(
    shown: String,
    name: String,
): Boolean {
    if (shown == name) return true
    val kept = shown.removeSuffix(ELLIPSIS)
    if (kept.length < NAME_BEFORE_COMPACT) return false
    val iterator = BreakIterator.getCharacterInstance()
    iterator.setText(kept)
    var characters = 0
    while (iterator.next() != BreakIterator.DONE) {
        if (++characters >= NAME_BEFORE_COMPACT) return true
    }
    return false
}

/**
 * The cuts of a name, between its characters, the extended grapheme clusters of the JDK. They are found once, in the first
 * [MAX_SCAN_UNITS] units of the name, so the work and the array do not depend on its length.
 */
private class CutPrefixes(
    private val text: String,
) {
    // The offset in [text] of the start of each character of the slice that is searched, from the first: the end of a cut
    // that can be used. The end of the slice is no cut, so the whole name and the last character of a slice are not here.
    private val boundaries: IntArray

    // The index in [boundaries] of the longest cut.
    private val lastCut: Int

    // Whether the name goes on after the slice, so that the characters of the slice are not all the characters of the name.
    private val oversized = text.length > MAX_SCAN_UNITS

    init {
        // The slice does not end between the two units of a pair, which no boundary of the slice could tell from a whole one.
        val end =
            when {
                !oversized -> text.length
                text[MAX_SCAN_UNITS - 1].isHighSurrogate() && text[MAX_SCAN_UNITS].isLowSurrogate() -> MAX_SCAN_UNITS - 1
                else -> MAX_SCAN_UNITS
            }
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text.substring(0, end))
        // A boundary before the end of the slice is the one of the whole name, because it depends on the characters on both
        // its sides, which are in the slice.
        boundaries = IntArray(end)
        var count = 0
        var at = iterator.first()
        while (at < end) {
            boundaries[count++] = at
            at = iterator.next()
        }
        lastCut = count - 1
    }

    /**
     * The first characters of the name, the most that keep at least [wanted] of them, closed with an ellipsis, that fit in
     * [room]. Null when none does. The prefixes are measured from the longest down and the first that fits is taken, because
     * the width of a prefix does not always grow with its length: the shaping of a font can join the last two letters into
     * one narrower glyph. This costs at most one measure for each unit of the slice, and none below [wanted]. When the name
     * goes on after the slice and the slice has fewer usable characters than [wanted], the rest of the name may have more,
     * so the longest cut is tried.
     */
    fun longestFit(
        room: Int,
        wanted: Int,
        widthOf: (String) -> Int,
    ): String? {
        for (characters in lastCut downTo if (oversized) minOf(wanted, lastCut) else wanted) {
            val shown = text.substring(0, boundaries[characters]) + ELLIPSIS
            if (widthOf(shown) <= room) return shown
        }
        return null
    }
}
