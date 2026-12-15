package tools.automatis.aiagentdashboard

import com.intellij.ide.ProjectWindowCustomizerService
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Color
import java.awt.KeyboardFocusManager
import java.awt.RenderingHints
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.image.BufferedImage
import java.beans.PropertyChangeListener
import java.util.concurrent.TimeUnit
import javax.swing.Icon
import javax.swing.JComponent
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The tint of the card of the project of the window: the background of the panel with a light touch of the colour of its project, so that the
 * card alone says which project window it is.
 *
 * The tint is made in the OKLab colour space from the hue of the project colour, and not by mixing the two colours, which would make the
 * yellow and green hues of the palette pale and the blue ones strong. Its relative luminance and its chroma are fixed, so every hue has about the
 * same strength and every text colour has the same contrast on every hue:
 * - on a light background the tint keeps 94% of the contrast of any text colour, so grey text, which has 2.7:1 on the panel of the light theme,
 *   has 2.5:1 on the tint, and the name has 14.6:1; its chroma is at most 0.03, and the weakest hues (blue, purple) have less because the sRGB
 *   gamut has less of them at that luminance;
 * - on a dark background the tint has the luminance of the background, so no text colour changes its contrast; its chroma is at most 0.04.
 *
 * A project colour without chroma, a grey, gives no tint. Chroma that the sRGB gamut does not have at that luminance is lowered.
 */
internal object PanelTints {
    private const val LIGHT_CONTRAST_KEPT = 0.94
    private const val SELECTION_CHROMA = 1.6
    private const val HOVER_CHROMA = 1.25
    private const val LIGHT_CHROMA = 0.03
    private const val DARK_SATURATION = 0.42
    private const val DARK_CHROMA_MIN = 0.034
    private const val DARK_CHROMA_MAX = 0.06
    private const val DARK_LIFT = 1.25
    private const val DARK_SELECTION_STEP = 1.25
    private const val DARK_SELECTION_CHROMA = 1.15
    private const val DARK_HOVER_CHROMA = 1.05
    private const val NAME_CONTRAST = 7.15
    private const val DARK_BELOW_LUMINANCE = 0.18
    private const val FULL_STRENGTH_FROM_CHROMA = 0.04
    private const val GAMUT_TOLERANCE = 1e-4
    private const val HUE_BUCKETS = 24
    private const val COLOURED_FROM_CHROMA = 0.04
    private const val COLOURED_SHARE = 0.08
    private const val OPAQUE_FROM = 230
    private const val START_SIDE = 0.3
    private const val ALPHA_SHIFT = 24
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8
    private const val BYTE = 0xFF

    /** The colour of the card for the [background] of the panel of the theme, for a project whose icon has the colour [project]. */
    fun tint(
        background: Color,
        project: Color,
    ): Color {
        val bg = linear(background)
        val luminance = luminanceOf(bg)
        val dark = luminance < DARK_BELOW_LUMINANCE
        val (_, a, b) = oklabOf(linear(project))
        val strength = min(1.0, hypot(a, b) / FULL_STRENGTH_FROM_CHROMA)
        if (strength <= 0.0) return background
        val hue = atan2(b, a)
        val goal = if (dark) (luminance + 0.05) * DARK_LIFT - 0.05 else (luminance + 0.05) * LIGHT_CONTRAST_KEPT - 0.05
        val targetLuminance = luminance + (goal - luminance) * strength
        val chroma = fittingChroma(targetLuminance, (if (dark) darkChroma(targetLuminance, hue) else LIGHT_CHROMA) * strength, hue)
        val rgb = withLuminance(targetLuminance, chroma, hue)
        return Color(srgbByte(rgb[0]), srgbByte(rgb[1]), srgbByte(rgb[2]))
    }

    // The chroma of a dark card: half of what the gamut has at that luminance and hue, but not less than DARK_CHROMA_MIN and not more than
    // DARK_CHROMA_MAX, so that every hue has about the same saturation and the blue and purple, which the gamut has plenty of in the dark, are no
    // stronger than the yellow and the teal, which it has little of.
    private fun darkChroma(
        luminance: Double,
        hue: Double,
    ): Double = (DARK_SATURATION * fittingChroma(luminance, 1.0, hue)).coerceIn(DARK_CHROMA_MIN, DARK_CHROMA_MAX)

    /**
     * The fill of the selected row on the [card], with the hue of the card and more chroma. On a light card it has the luminance of the [platform] fill of a
     * selected row of the theme, which is grey, so every text colour has on it the contrast that it has on the fill of the platform. On a dark card it is a step
     * lighter than the card, as light as the name of the row, in the [foreground], still has 7:1 on it; the platform fill is not used there, because it is about as
     * light as the card.
     */
    fun selection(
        card: Color,
        platform: Color,
        foreground: Color,
    ): Color {
        val luminance = luminanceOf(linear(card))
        if (luminance >= DARK_BELOW_LUMINANCE) return withHueOf(card, luminanceOf(linear(platform)), SELECTION_CHROMA)
        // A dark card: a step lighter than the card, and not lighter than the name of the row still has NAME_CONTRAST on.
        val lightest = (luminanceOf(linear(foreground)) + 0.05) / NAME_CONTRAST - 0.05
        val goal = min((luminance + 0.05) * DARK_SELECTION_STEP - 0.05, max(lightest, luminance))
        return withHueOf(card, goal, DARK_SELECTION_CHROMA)
    }

    /** The fill of the row under the pointer on the [card]: halfway in luminance from the card to [selection], with less chroma than it. */
    fun hover(
        card: Color,
        selection: Color,
    ): Color {
        val luminance = luminanceOf(linear(card))
        val chroma = if (luminance < DARK_BELOW_LUMINANCE) DARK_HOVER_CHROMA else HOVER_CHROMA
        return withHueOf(card, (luminance + luminanceOf(linear(selection))) / 2, chroma)
    }

    // The colour with the hue of [card] and its chroma times [chromaBoost], as far as the gamut has it, whose relative luminance is [luminance].
    private fun withHueOf(
        card: Color,
        luminance: Double,
        chromaBoost: Double,
    ): Color {
        val (_, a, b) = oklabOf(linear(card))
        val hue = atan2(b, a)
        val result = withLuminance(luminance, fittingChroma(luminance, hypot(a, b) * chromaBoost, hue), hue)
        return Color(srgbByte(result[0]), srgbByte(result[1]), srgbByte(result[2]))
    }

    /**
     * The colour of the fill of an icon, from its [pixels] (alpha, red, green and blue in one number, [width] to a row), or null when the icon has no colour.
     * The icon of a project is a gradient from the colour of the project in its top right corner to a second colour in its bottom left corner, with white
     * letters and transparent corners. So the colour is looked for in the part of the icon at the top right first, where it is the colour of the project,
     * and in the whole icon when that part has none, which is the case of an icon of the project's own.
     */
    fun fillColour(
        pixels: IntArray,
        width: Int,
    ): Color? {
        val height = pixels.size / width
        return dominantColour(pixels, width) { x, y -> x * height - y * width >= START_SIDE * width * height }
            ?: dominantColour(pixels, width) { _, _ -> true }
    }

    // The dominant colour among the opaque pixels at the places that [counts] accepts, see [fillColour]: the pixels that have colour are counted by
    // hue, in [HUE_BUCKETS] steps of the circle each with its two neighbours, and the pixels of the strongest step give the lightness, the hue and the
    // chroma that they have on average. The white of the letters and the grey have no colour, so they neither decide the hue nor turn the average grey;
    // a pixel on the edge of a letter has the hue of the fill, only paler. An icon of two colours gives the one that has more of it.
    private fun dominantColour(
        pixels: IntArray,
        width: Int,
        counts: (x: Int, y: Int) -> Boolean,
    ): Color? {
        val lightness = DoubleArray(pixels.size)
        val a = DoubleArray(pixels.size)
        val b = DoubleArray(pixels.size)
        val weight = DoubleArray(HUE_BUCKETS)
        var considered = 0
        var counted = 0
        for ((index, pixel) in pixels.withIndex()) {
            if (!counts(index % width, index / width)) continue
            if (pixel ushr ALPHA_SHIFT < OPAQUE_FROM) continue
            considered++
            val lab =
                oklabOf(
                    doubleArrayOf(
                        linear(pixel shr RED_SHIFT and BYTE),
                        linear(pixel shr GREEN_SHIFT and BYTE),
                        linear(pixel and BYTE),
                    ),
                )
            val chroma = hypot(lab.second, lab.third)
            if (chroma < COLOURED_FROM_CHROMA) continue
            lightness[counted] = lab.first
            a[counted] = lab.second
            b[counted] = lab.third
            weight[bucketOf(lab.second, lab.third)] += chroma
            counted++
        }
        if (counted == 0 || counted < considered * COLOURED_SHARE) return null
        val best =
            (0 until HUE_BUCKETS).maxBy {
                weight[it] + weight[(it + 1) % HUE_BUCKETS] + weight[(it + HUE_BUCKETS - 1) % HUE_BUCKETS]
            }
        var count = 0
        var l = 0.0
        var sumA = 0.0
        var sumB = 0.0
        for (index in 0 until counted) {
            val step = (bucketOf(a[index], b[index]) - best + HUE_BUCKETS) % HUE_BUCKETS
            if (step > 1 && step < HUE_BUCKETS - 1) continue
            count++
            l += lightness[index]
            sumA += a[index]
            sumB += b[index]
        }
        val rgb = rgbOf(l / count, hypot(sumA, sumB) / count, atan2(sumB, sumA))
        return Color(srgbByte(rgb[0]), srgbByte(rgb[1]), srgbByte(rgb[2]))
    }

    private fun bucketOf(
        a: Double,
        b: Double,
    ): Int = (((atan2(b, a) + 2 * PI) % (2 * PI)) / (2 * PI) * HUE_BUCKETS).toInt() % HUE_BUCKETS

    // The largest chroma up to the wanted one that the sRGB gamut has at that luminance and hue.
    private fun fittingChroma(
        luminance: Double,
        wanted: Double,
        hue: Double,
    ): Double {
        if (fits(withLuminance(luminance, wanted, hue))) return wanted
        var low = 0.0
        var high = wanted
        repeat(BISECTIONS) {
            val middle = (low + high) / 2
            if (fits(withLuminance(luminance, middle, hue))) low = middle else high = middle
        }
        return low
    }

    // The colour with that chroma and hue whose relative luminance is [luminance], in linear sRGB. The luminance rises with the lightness.
    private fun withLuminance(
        luminance: Double,
        chroma: Double,
        hue: Double,
    ): DoubleArray {
        var low = 0.0
        var high = 1.0
        repeat(BISECTIONS) {
            val middle = (low + high) / 2
            if (luminanceOf(rgbOf(middle, chroma, hue)) < luminance) low = middle else high = middle
        }
        return rgbOf((low + high) / 2, chroma, hue)
    }

    private fun fits(rgb: DoubleArray): Boolean = rgb.all { it >= -GAMUT_TOLERANCE && it <= 1 + GAMUT_TOLERANCE }

    private fun luminanceOf(rgb: DoubleArray): Double = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]

    private fun rgbOf(
        lightness: Double,
        chroma: Double,
        hue: Double,
    ): DoubleArray {
        val a = chroma * cos(hue)
        val b = chroma * sin(hue)
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun oklabOf(rgb: DoubleArray): Triple<Double, Double, Double> {
        val l = cbrt(0.4122214708 * rgb[0] + 0.5363325363 * rgb[1] + 0.0514459929 * rgb[2])
        val m = cbrt(0.2119034982 * rgb[0] + 0.6806995451 * rgb[1] + 0.1073969566 * rgb[2])
        val s = cbrt(0.0883024619 * rgb[0] + 0.2817188376 * rgb[1] + 0.6299787005 * rgb[2])
        return Triple(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    private fun linear(color: Color): DoubleArray = doubleArrayOf(linear(color.red), linear(color.green), linear(color.blue))

    private fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun srgbByte(linear: Double): Int {
        val c = linear.coerceIn(0.0, 1.0)
        val encoded = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055
        return (encoded * 255).roundToInt().coerceIn(0, 255)
    }

    private const val BISECTIONS = 40
}

/**
 * The colour of a project in the IDE, taken from the icon that the IDE shows for it in the main toolbar, which RowPresentation draws in the rows of the
 * Queue as well: the colour of its fill, see [PanelTints.fillColour]. The icon is the public [ProjectWindowCustomizerService.getProjectIcon]; the colour that
 * the service keeps for the icon is not public API, so it is not read. A project with an icon of its own, for example `.idea/icon.svg`, gives the dominant
 * colour of that icon, and a grey or empty icon gives none.
 *
 * ProjectWindowCustomizerService is a class of a platform implementation module. If a later IDE moves or changes it, the call throws LinkageError, and
 * then there is no colour and so no tint; only the first failure is logged.
 */
internal object ProjectIconColour {
    private val LOG = logger<ProjectIconColour>()
    private var failureLogged = false

    // The icon is painted in this many pixels for each of its own, so that the edges of the letters are a small part of what is counted.
    private const val SCALE = 4
    private const val MAX_SIZE = 128

    /** The colour of [project], or null when its icon has none or this IDE does not give the icon. Call it on the event dispatch thread. */
    fun of(project: Project): Color? =
        try {
            fromIcon(ProjectWindowCustomizerService.getInstance().getProjectIcon(project))
        } catch (e: LinkageError) {
            if (!failureLogged) {
                failureLogged = true
                LOG.warn("The project icon is not available in this IDE, so the panel gets no colour of the project", e)
            }
            null
        }

    /** The colour of the fill of [icon], or null when it has none. The icon is painted into an image, which is cheap and which nothing keeps. */
    fun fromIcon(icon: Icon): Color? {
        val width = icon.iconWidth
        val height = icon.iconHeight
        if (width <= 0 || height <= 0 || width > MAX_SIZE || height > MAX_SIZE) return null
        val image = BufferedImage(width * SCALE, height * SCALE, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.scale(SCALE.toDouble(), SCALE.toDouble())
            icon.paintIcon(null, graphics, 0, 0)
        } finally {
            graphics.dispose()
        }
        return PanelTints.fillColour(image.getRGB(0, 0, image.width, image.height, null, 0, image.width), image.width)
    }
}

/**
 * Gives the card of the project of the window its tint, or none: it asks [colour] for the colour of the project and gives [apply] the tint of it on the
 * panel background of the theme, which is read each time. [colour] is not asked while the option is off.
 *
 * It looks again at the moments that cost nothing and that follow a change that the user makes: after a change of the theme, of the option, when the
 * [panel] is shown, when another window of the IDE becomes the active one, and when the keyboard focus moves, which is where the user comes back to after he
 * changed the colour of the project: the popup of the toolbar that changes it does not change the active window. The IDE has no public notice of a change
 * of the colour of a project, and the icon of the project is the same object after it (the action that changes the colour does not drop the icon, which paints the
 * new colour at once), so the icon is sampled at every look: one small painted image, and a tint that did not change repaints nothing. The look is made once
 * for any number of changes, on the event dispatch thread. A colour that the user chose in the menu "Change Project Color" of a project is told by
 * [ProjectColourWatcher], and the panel is painted again then, because the rows show the icons of their projects.
 *
 * @param panel the content of the tool window, whose showing is a moment to look
 * @param colour the colour of the project, or null for none
 * @param apply gives the card the tint; it is called on the event dispatch thread
 */
internal class PanelTint(
    parent: Disposable,
    private val panel: JComponent,
    private val colour: () -> Color?,
    private val apply: (Color?) -> Unit,
) : Disposable {
    private val lock = Any()
    private var disposed = false
    private var updatePending = false
    private var retries = 0
    private val somethingMoved = PropertyChangeListener { refreshLater() }
    private val shown =
        HierarchyListener { change ->
            if (change.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L &&
                panel.isShowing
            ) {
                refreshLater()
            }
        }

    init {
        Disposer.register(parent, this)
    }

    /** Subscribes to the changes and applies the tint now. Call it on the event dispatch thread. */
    fun start() {
        ApplicationManager
            .getApplication()
            .messageBus
            .connect(this)
            .subscribe(LafManagerListener.TOPIC, LafManagerListener { refreshLater() })
        service<AiAgentDashboardSettings>().onChanged(this) { refreshLater() }
        // The colour that the user chose in the menu of a project: the card looks at it again, and the rows paint the icons of their projects again.
        service<ProjectColourWatcher>().onChanged(this) {
            refreshLater()
            panel.repaint()
        }
        val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        focus.addPropertyChangeListener(ACTIVE_WINDOW, somethingMoved)
        focus.addPropertyChangeListener(FOCUS_OWNER, somethingMoved)
        panel.addHierarchyListener(shown)
        refresh()
    }

    /** Gives the card the tint as it is now. Call it on the event dispatch thread. */
    fun refresh() {
        if (synchronized(lock) { disposed }) return
        val enabled = service<AiAgentDashboardSettings>().currentProjectColour
        val projectColour = if (enabled) colour() else null
        // The IDE makes the icon of a project in the background, and until it is made the icon has no colour: the card stays as it is and the
        // look is made again soon, a few times. Then no colour means no card.
        if (projectColour == null && enabled && retries < MAX_RETRIES) {
            retries++
            AppExecutorUtil.getAppScheduledExecutorService().schedule({ refreshLater() }, RETRY_MILLIS, TimeUnit.MILLISECONDS)
            return
        }
        if (projectColour != null) retries = 0
        apply(projectColour?.let { PanelTints.tint(opaqueBase(), it) })
    }

    // The background of the panel of the theme as it is on the screen: a translucent one is composed over what is behind the panel.
    private fun opaqueBase(): Color {
        val base = JBUI.CurrentTheme.Tree.BACKGROUND
        if (base.alpha == OPAQUE_ALPHA) return base
        return Color(HarnessMarks.composite(base.rgb, HarnessMarks.paintedBackground(panel)))
    }

    /** Does [refresh] on the event dispatch thread after the current event, once for any number of calls. Call it on any thread. */
    fun refreshLater() {
        synchronized(lock) {
            if (disposed || updatePending) return
            updatePending = true
        }
        ApplicationManager.getApplication().invokeLater({
            synchronized(lock) { updatePending = false }
            refresh()
        }, ModalityState.any())
    }

    override fun dispose() {
        synchronized(lock) { disposed = true }
        val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        focus.removePropertyChangeListener(ACTIVE_WINDOW, somethingMoved)
        focus.removePropertyChangeListener(FOCUS_OWNER, somethingMoved)
        panel.removeHierarchyListener(shown)
    }

    private companion object {
        const val ACTIVE_WINDOW = "activeWindow"
        const val FOCUS_OWNER = "permanentFocusOwner"
        const val OPAQUE_ALPHA = 0xFF
        const val MAX_RETRIES = 8
        const val RETRY_MILLIS = 400L
    }
}
