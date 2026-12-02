package tools.automatis.aiagentdashboard

import com.intellij.ui.JBColor
import com.intellij.ui.scale.JBUIScale
import tools.automatis.aiagentdashboard.harness.Harness
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import javax.swing.Icon
import javax.swing.JComponent
import kotlin.math.ceil
import kotlin.math.pow

/**
 * The mark that a terminal row shows for its harness: two letters drawn with separate square dots, like a dot-matrix print, in
 * grey. The letters alone tell the harnesses apart, so no two harnesses share them. The plugin draws the mark itself; it uses no
 * logo and no glyph of a vendor.
 *
 * Each letter is a grid of 5 columns and 7 rows, the second letter follows after one empty column, so a mark is 11 columns and 7
 * rows of cells. In the design a dot is 1 pixel and the pitch of the cells 1.5 pixels, which makes the mark 16 by 10 pixels; on a
 * screen with a scale of 2 that is exactly a dot of 2 by 2 device pixels and a pitch of 3. The rule for every other scale is that
 * the dots are a whole number of device pixels, a dot and a pitch that stay apart ([grid]), because dots that are blurred are not
 * readable: at a scale of 1 the dot is 1 pixel and the pitch 2 pixels, and the mark is 21 by 13. They are on the pixels of the screen
 * when the graphics that paints has the scale that the mark was sized for.
 *
 * The size of a mark depends on the scale of the screen that its row is on, which the caller asks the platform for, for the
 * component of the row. One such scale sizes the mark for a row, for the room that the row keeps free for it and for the paint,
 * so a mark never leaves its box. The grids, and the dots of each icon, are kept for the last few scales, so that two screens with
 * different scales do not make each other build them again.
 *
 * This is the one place that maps a harness to its mark: the columns, the tooltip and the tests ask it.
 */
internal object HarnessMarks {
    /**
     * The grey of the letters in a light theme. It is the lightest grey of this hue that keeps a contrast of 4.5 to 1 on the
     * background of a row, a hovered row and the row that is marked as the focused terminal in the default light theme, and on a few
     * darker greys that a light theme can give them. The grey of the secondary text of the platform is lighter and gives less than
     * 4.5 to 1 on them. Another background is the business of [inkOn].
     */
    const val INK_LIGHT = 0x565A66

    /** The grey of the letters in a dark theme: the dimmest grey that keeps 4.5 to 1 on the same backgrounds of the default dark theme. */
    const val INK_DARK = 0xB8BCC4

    /** The grey of the letters, which follows the theme at the moment of the paint. */
    @JvmField
    val INK: JBColor = JBColor(INK_LIGHT, INK_DARK)

    /** The contrast ratio that the mark aims at against the background that it is painted on, see [inkOn]. */
    const val MINIMUM_CONTRAST = 4.5f

    /** The columns of the cells of a letter. */
    const val LETTER_COLUMNS = 5

    /** The rows of the cells of a letter. */
    const val LETTER_ROWS = 7

    /** The columns of the cells of a mark: two letters and an empty column between them. */
    const val MARK_COLUMNS = 2 * LETTER_COLUMNS + 1

    /** How many scales, as pairs of the scale of the IDE and the scale of a screen, have their grids kept. */
    internal const val KEPT_SCALES = 4

    // The letters of the table as grids of cells, row by row from the top, `#` being a dot. `?` stands for a harness that the table
    // does not know.
    private val BITMAPS =
        mapOf(
            'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
            'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."),
            'X' to listOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
            'M' to listOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
            'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
            'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
            '?' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".....", "..#.."),
        )

    // The mark of each harness of the catalogue by its stable id, made once, so that a paint creates nothing: the one table of the marks.
    private val marks =
        mapOf(
            "claude-code" to HarnessMark("CC"),
            "codex" to HarnessMark("CX"),
            "gemini-cli" to HarnessMark("GM"),
            "grok" to HarnessMark("GK"),
            "kimi-code" to HarnessMark("KM"),
            "antigravity-cli" to HarnessMark("AG"),
        )

    // The mark of a harness that the table does not know, which the catalogue never gives: two question marks.
    private val UNKNOWN = HarnessMark("??")

    /**
     * The size of the dots and of the cells of a mark at one scale, in whole device pixels.
     *
     * @property userScale the scale of the user interface of the IDE
     * @property systemScale the scale of the screen, which is 2 on a Retina screen
     * @property dot the side of a dot, in device pixels
     * @property pitch the distance from a dot to the next one, in device pixels, always more than the dot, so that the dots stay apart
     */
    internal class Grid(
        val userScale: Float,
        val systemScale: Float,
        val dot: Int,
        val pitch: Int,
    ) {
        /** The width of the mark in device pixels. */
        val deviceWidth: Int = (MARK_COLUMNS - 1) * pitch + dot

        /** The height of the mark in device pixels. */
        val deviceHeight: Int = (LETTER_ROWS - 1) * pitch + dot

        /** The width of the mark in the pixels of the user space, which is the width of its icon. */
        val width: Int = ceil(deviceWidth / systemScale).toInt()

        /** The height of the mark in the pixels of the user space, which is the height of its icon. */
        val height: Int = ceil(deviceHeight / systemScale).toInt()

        // The dots of each mark at this grid, made when a mark is painted with it for the first time. They live as long as the grid does,
        // so the one policy that keeps the last scales keeps the dots too, and a grid that is dropped drops its dots.
        private val paths = HashMap<HarnessMark, Path2D.Float>()

        /**
         * The distance from the top of a box that is [boxHeight] pixels of the user space high to the top of the mark that is centred in
         * it, in pixels of the user space: a whole number of device pixels, rounded down, so that the dots stay on the pixels of the
         * screen. It is 0 when the mark fills the box or is higher.
         */
        fun topInset(boxHeight: Int): Float {
            val boxDevice = Math.round(boxHeight * systemScale)
            return maxOf(0, (boxDevice - deviceHeight) / 2) / systemScale
        }

        /** The dots of [mark] in pixels of the user space: the same object for the same mark as long as this grid is kept. */
        fun dots(mark: HarnessMark): Path2D.Float = paths.getOrPut(mark) { dotsOf(mark) }

        private fun dotsOf(mark: HarnessMark): Path2D.Float {
            val path = Path2D.Float(Path2D.WIND_NON_ZERO)
            val dotSize = dot / systemScale
            mark.letters.forEachIndexed { index, letter ->
                for (row in 0 until LETTER_ROWS) {
                    for (column in 0 until LETTER_COLUMNS) {
                        if (!lit(letter, column, row)) continue
                        val left = ((index * (LETTER_COLUMNS + 1) + column) * pitch) / systemScale
                        val top = (row * pitch) / systemScale
                        path.moveTo(left, top)
                        path.lineTo(left + dotSize, top)
                        path.lineTo(left + dotSize, top + dotSize)
                        path.lineTo(left, top + dotSize)
                        path.closePath()
                    }
                }
            }
            return path
        }
    }

    // The grids of the last [KEPT_SCALES] scales, in the order of their making; the oldest is replaced, with its dots. A session has the
    // scale of the IDE and the scales of one to three screens, so a lookup finds its grid, and the painting finds its dots, without any
    // work. It is used on the event thread only.
    private val grids = arrayOfNulls<Grid>(KEPT_SCALES)
    private var oldestGrid = 0

    /**
     * The grid of the marks for a screen with the scale [systemScale] and the scale of the IDE of this moment. With S, the pixels of
     * the screen for one pixel of the design, the dot is S rounded down a little (S less a quarter, at least 1) and the pitch is 1.5 S
     * rounded (at least one more than the dot): a scale of 2 gives 2 and 3, as designed, a scale of 1 gives 1 and 2, a scale of 3
     * gives 3 and 5. A grid is made once for a pair of scales, as long as it is among the last [KEPT_SCALES].
     */
    internal fun grid(systemScale: Float): Grid {
        val userScale = JBUIScale.scale(1f)
        for (kept in grids) {
            if (kept != null && kept.userScale == userScale && kept.systemScale == systemScale) return kept
        }
        val scale = userScale * systemScale
        val dot = maxOf(1, Math.round(scale - 0.25f))
        val pitch = maxOf(dot + 1, Math.round(1.5f * scale))
        val created = Grid(userScale, systemScale, dot, pitch)
        grids[oldestGrid] = created
        oldestGrid = (oldestGrid + 1) % KEPT_SCALES
        return created
    }

    /** The mark of [harness]: always the same object for the same harness. A harness that is not in the table gets the mark `??`. */
    fun icon(harness: Harness): HarnessMark = marks[harness.id] ?: UNKNOWN

    /**
     * The width of every mark on a screen with the scale [systemScale], which is the room that a row keeps free for it whether it
     * shows one or not. The scale is the one that the caller measured the row with, and that it paints with; it is the one of the
     * default screen when none is given.
     */
    fun width(systemScale: Float = JBUIScale.sysScale()): Int = grid(systemScale).width

    /** The height of every mark on a screen with the scale [systemScale], see [width]. */
    fun height(systemScale: Float = JBUIScale.sysScale()): Int = grid(systemScale).height

    /** The cell of [letter] at [column] and [row]: whether there is a dot. */
    internal fun lit(
        letter: Char,
        column: Int,
        row: Int,
    ): Boolean = BITMAPS.getValue(letter)[row][column] == '#'

    // The value of each channel of a colour in the linear light of the sRGB standard, so that a contrast is a few multiplications.
    private val LINEAR =
        FloatArray(256) { channel ->
            (channel / 255f).let {
                if (it <=
                    0.04045f
                ) {
                    it / 12.92f
                } else {
                    ((it + 0.055f) / 1.055f).pow(2.4f)
                }
            }
        }

    private fun luminance(rgb: Int): Float =
        0.2126f * LINEAR[rgb shr 16 and 0xFF] + 0.7152f * LINEAR[rgb shr 8 and 0xFF] + 0.0722f * LINEAR[rgb and 0xFF]

    /** The contrast ratio of two colours, the one of the WCAG: 1 for equal colours, 21 for black on white. It allocates nothing. */
    internal fun contrast(
        first: Int,
        second: Int,
    ): Float {
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    /**
     * The colour that is on the screen where [front], as alpha, red, green and blue in one number, is painted over [back], whose alpha is
     * ignored: it is taken as painted on an opaque parent, as Swing paints a view. It is [front] itself when that is opaque, and a mix
     * of the two by the alpha of [front] otherwise, as red, green and blue in one number. Whole numbers decide it, and nothing is
     * allocated.
     */
    internal fun composite(
        front: Int,
        back: Int,
    ): Int {
        val alpha = front ushr 24
        if (alpha == 0xFF) return front and 0xFFFFFF
        return mix(front shr 16, back shr 16, alpha) shl 16 or (mix(front shr 8, back shr 8, alpha) shl 8) or mix(front, back, alpha)
    }

    // One channel of the front colour over the back one, rounded: the two numbers are the low bytes of the arguments.
    private fun mix(
        front: Int,
        back: Int,
        alpha: Int,
    ): Int = ((front and 0xFF) * alpha + (back and 0xFF) * (0xFF - alpha) + 0x7F) / 0xFF

    /**
     * The colour to paint the letters with, from the colours as they are painted, each of which may be translucent: the [preferred]
     * grey, the [foreground] that the name of the row was painted with, the [highlight] of the row (a hover, a mark or a selection, null
     * for none), and the [base], the colour that is on the screen behind the row as red, green and blue in one number, which
     * [paintedBackground] gives. The background is the highlight composed over the base, each candidate is composed over that
     * background, in the order of painting, and the result is [preferred] when its painted contrast is at least [MINIMUM_CONTRAST],
     * otherwise the candidate with the better painted contrast, [preferred] on a tie. It returns the colour that was given, so that
     * painting composes it as the decision assumed. It is inline and allocates nothing, and [foreground] is a function that is called
     * once, and only when [preferred] is not enough, so the caller looks up the colour of the name only then; a row that has no colour
     * for its name (the platform gives none to a component that is not in a window and has no foreground) keeps [preferred].
     */
    inline fun inkOn(
        foreground: () -> Color?,
        highlight: Color?,
        base: Int,
        preferred: Color = INK,
    ): Color {
        val background = if (highlight == null) base else composite(highlight.rgb, base)
        val own = contrast(composite(preferred.rgb, background), background)
        if (own >= MINIMUM_CONTRAST) return preferred
        val name = foreground() ?: return preferred
        return if (contrast(composite(name.rgb, background), background) > own) name else preferred
    }

    /** How many components, from the one that is asked about up, are looked at to find the colour that is behind a row. */
    internal const val MAX_ANCESTORS = 16

    // The colour of no component: no component up to the limit paints a background, so there is nothing behind. It is not a colour that
    // [composite] gives, whose results have no alpha.
    private const val NOTHING = -1

    /**
     * The colour that is on the screen where the background of the first component at or above [from] that paints one is painted, as
     * red, green and blue in one number. A component paints a background when it is opaque, and one that is not a Swing component does
     * (the AWT paints it); an opaque component with no background of its own is an unknown base, where the walk ends as it does when
     * nothing is behind, and one that is not opaque paints nothing and is passed over. A background that is
     * translucent is painted over the colour that is behind that component, which is found the same way, one component up, at most
     * [MAX_ANCESTORS] components in all. Where nothing is behind, in a test or in an image that is painted off the screen, or the limit
     * is reached, the translucent colour is taken as if it were opaque, which is what a view of a
     * theme that has no alpha there would be and the only information there is. Whole numbers decide it, and nothing is allocated.
     */
    fun paintedBackground(from: Component): Int {
        val painted = paintedBy(from, MAX_ANCESTORS)
        return if (painted == NOTHING) (from.background?.rgb ?: 0xFFFFFF) and 0xFFFFFF else painted
    }

    private fun paintedBy(
        from: Component,
        limit: Int,
    ): Int {
        var component: Component? = from
        var left = limit
        while (component != null && !paintsBackground(component)) {
            component = component.parent
            if (--left < 0) return NOTHING
        }
        if (component == null) return NOTHING
        val own = (component.background ?: return NOTHING).rgb
        if (own ushr 24 == 0xFF) return own and 0xFFFFFF
        val parent = component.parent
        val behind = if (parent == null || left == 0) NOTHING else paintedBy(parent, left - 1)
        return if (behind == NOTHING) own and 0xFFFFFF else composite(own, behind)
    }

    private fun paintsBackground(component: Component): Boolean = (component as? JComponent)?.isOpaque ?: true
}

/**
 * The mark of one harness: its two letters, which are painted as dots. The dots are made for each scale by the grid of that scale, see
 * [HarnessMarks.Grid.dots], so a paint creates nothing. The mark is sized and painted for the scale of the screen that the caller gives,
 * which is the scale that it measured its row with, see [HarnessMarks.width] and [paintWith]. It is painted and not a file because the
 * dots must be put on the device pixel grid of the screen, which a file cannot do.
 */
internal class HarnessMark(
    /** The two letters of the mark, drawn with the grids of [HarnessMarks]. */
    val letters: String,
) {
    /**
     * Paints the mark in [ink] with its top left corner at [x] and [y], sized for a screen with the scale [systemScale], which is the
     * scale that the row was measured with. When the graphics has another scale, for example an image that is not on a screen, the mark
     * is still the size of its box and in it, and only the dots are not on whole pixels of that graphics. [top] moves the mark down
     * inside a box that is higher than the mark, see [HarnessMarks.Grid.topInset].
     */
    fun paintWith(
        g: Graphics2D,
        x: Int,
        y: Int,
        systemScale: Float,
        ink: Color = HarnessMarks.INK,
        top: Float = 0f,
    ) {
        val path = HarnessMarks.grid(systemScale).dots(this)
        val oldAntialiasing = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING)
        val oldColor = g.color
        // A dot that is a whole number of device pixels, at a whole pixel, is exact without smoothing, and smoothing would blur it
        // where the screen has a scale that the grid does not follow.
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
        g.translate(x.toDouble(), y + top.toDouble())
        try {
            g.color = ink
            g.fill(path)
        } finally {
            g.translate(-x.toDouble(), -(y + top.toDouble()))
            g.color = oldColor
            if (oldAntialiasing != null) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, oldAntialiasing)
        }
    }
}

/**
 * The mark of a harness as an [Icon], for a place that wants an icon, such as a notification: it paints the mark of the rows, with
 * the grey of the theme, in the width that [HarnessMarks.width] gives for the scale of the screen. The box is as high as a standard
 * icon, [STANDARD_HEIGHT] pixels, and the mark is painted at the left edge of it and centred vertically: the balloon of a notification
 * puts the top of its icon at the top of the line of its title, which is as high as a standard icon, so a box that is as high as the
 * mark would put the mark above the middle of the title. Two icons of the same mark are equal.
 */
internal class HarnessMarkIcon(
    val mark: HarnessMark,
) : Icon {
    override fun getIconWidth(): Int = HarnessMarks.width()

    override fun getIconHeight(): Int = maxOf(JBUIScale.scale(STANDARD_HEIGHT), HarnessMarks.height())

    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) {
        val scale = if (c != null) JBUIScale.sysScale(c) else JBUIScale.sysScale()
        val graphics = g.create() as Graphics2D
        try {
            val top = HarnessMarks.grid(scale).topInset(iconHeight)
            mark.paintWith(graphics, x, y, scale, top = top)
        } finally {
            graphics.dispose()
        }
    }

    override fun equals(other: Any?): Boolean = other is HarnessMarkIcon && other.mark.letters == mark.letters

    override fun hashCode(): Int = mark.letters.hashCode()

    companion object {
        /** The height of a standard icon of the platform, before the scale of the IDE: the one of the default icons of a notification. */
        const val STANDARD_HEIGHT = 16
    }
}
