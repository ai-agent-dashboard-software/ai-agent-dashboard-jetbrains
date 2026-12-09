package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.net.URL
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineEvent

/** Plays the sound at a place. The seam of [QueueSoundPlayer], so that a test hears nothing. It throws when it cannot play. */
internal fun interface SoundOutput {
    fun play(sound: URL)
}

/**
 * The sound of a file through `javax.sound.sampled`: a clip that is opened, started, and closed with its stream when it stops, so that nothing stays
 * open after the sound.
 */
internal object ClipOutput : SoundOutput {
    override fun play(sound: URL) {
        val stream = AudioSystem.getAudioInputStream(sound)
        try {
            val clip = AudioSystem.getClip()
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP) {
                    clip.close()
                    stream.close()
                }
            }
            try {
                clip.open(stream)
                clip.start()
            } catch (e: Throwable) {
                clip.close()
                throw e
            }
        } catch (e: Throwable) {
            stream.close()
            throw e
        }
    }
}

/**
 * Plays the sound that the running IDE plays for the balloon of an information, which the Queue plays in place of the balloon that it holds back:
 * the resource [RESOURCE] of the platform, read through the class loader of the platform, so it is the file of the running IDE. The IDEs that have none
 * (the first two supported lines) play the system beep for a balloon, and so does this: [beep] plays when the resource is missing. Any failure of the
 * output (no audio device, a file that cannot be read, a format that the system does not play) falls back to the beep too, and a failure of that is logged and
 * goes no further: a sound never breaks what called it. It plays in a task off the event dispatch thread.
 *
 * The IDE has no public call that tells which file it plays for a balloon, so a sound that the user chose in the settings of the IDE, where there are such
 * settings, is not followed.
 *
 * @param resource the sound of the running IDE, or null when it has none
 * @param output plays a sound
 * @param beep plays the system beep
 * @param background runs a task off the event dispatch thread; the tests run it at once
 */
internal class QueueSoundPlayer(
    private val resource: () -> URL? = ::ideNotificationSound,
    private val output: SoundOutput = ClipOutput,
    private val beep: () -> Unit = ::systemBeep,
    private val background: (Runnable) -> Unit = { ApplicationManager.getApplication().executeOnPooledThread(it) },
) {
    /** Plays the sound once, in a task of its own. */
    fun play() {
        try {
            background(Runnable { playNow() })
        } catch (e: Exception) {
            LOG.warn("The sound of the queue could not be started", e)
        }
    }

    private fun playNow() {
        val sound =
            try {
                resource()
            } catch (e: Exception) {
                LOG.debug("The sound of the IDE cannot be looked up", e)
                null
            }
        if (sound == null) {
            alert()
            return
        }
        try {
            output.play(sound)
        } catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            LOG.debug("The sound $sound cannot be played, the system beep plays instead", e)
            alert()
        }
    }

    private fun alert() {
        try {
            beep()
        } catch (e: Exception) {
            LOG.warn("The system beep failed", e)
        }
    }

    companion object {
        /** The sound of the balloon of an information in the platform, which the IDEs of the 263 line carry. */
        const val RESOURCE = "sounds/notification_info.wav"

        private val LOG = logger<QueueSoundPlayer>()

        /** The player of the IDE. */
        val ide: QueueSoundPlayer by lazy { QueueSoundPlayer() }
    }
}

// The resource is looked up in the class loader of the platform, which holds the modules of the IDE, and not in the one of the plugin.
private fun ideNotificationSound(): URL? = Application::class.java.classLoader.getResource(QueueSoundPlayer.RESOURCE)

// A headless environment has nothing to play on.
private fun systemBeep() {
    if (!GraphicsEnvironment.isHeadless()) Toolkit.getDefaultToolkit().beep()
}
