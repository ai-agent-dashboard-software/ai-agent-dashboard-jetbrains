package tools.automatis.aiagentdashboard

import com.intellij.ide.dnd.DnDEvent
import com.intellij.ui.awt.RelativeRectangle
import java.awt.Point
import java.lang.reflect.Proxy

/** A drag event that records what the drag and drop tells the platform; it answers only what the code asks. */
internal class FakeDragEvent(
    attached: Any?,
    point: Point,
) {
    var dropPossible: Boolean? = null
    var highlighted: RelativeRectangle? = null
    var highlightingType: Int? = null
    var highlighterHidden = false
    val event: DnDEvent =
        Proxy.newProxyInstance(DnDEvent::class.java.classLoader, arrayOf(DnDEvent::class.java)) { _, method, args ->
            when (method.name) {
                "getAttachedObject" -> {
                    attached
                }

                "getPointOn" -> {
                    point
                }

                "setDropPossible" -> {
                    dropPossible = args[0] as Boolean
                    null
                }

                "setHighlighting" -> {
                    highlighted = args[0] as RelativeRectangle
                    highlightingType = args[1] as Int
                    null
                }

                "hideHighlighter" -> {
                    highlighterHidden = true
                    null
                }

                else -> {
                    throw UnsupportedOperationException(method.name)
                }
            }
        } as DnDEvent
}
