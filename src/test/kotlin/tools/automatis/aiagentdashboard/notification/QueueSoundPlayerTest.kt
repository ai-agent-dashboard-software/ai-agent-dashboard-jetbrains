package tools.automatis.aiagentdashboard.notification

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URL

/** Which sound the player plays, and what it does when the sound is missing or fails: no real audio. */
class QueueSoundPlayerTest {
    private val sound = URL("file:///ide/sounds/notification_info.wav")
    private val played = mutableListOf<URL>()
    private var beeps = 0

    private fun player(
        resource: () -> URL? = { sound },
        output: SoundOutput = SoundOutput { played.add(it) },
        beep: () -> Unit = { beeps++ },
    ) = QueueSoundPlayer(resource, output, beep) { it.run() }

    @Test
    fun theSoundOfTheIdePlaysAndNotTheBeep() {
        player().play()

        assertEquals(listOf(sound), played)
        assertEquals(0, beeps)
    }

    @Test
    fun anIdeWithoutTheSoundPlaysTheBeep() {
        player(resource = { null }).play()

        assertEquals(emptyList<URL>(), played)
        assertEquals(1, beeps)
    }

    @Test
    fun aLookupThatFailsPlaysTheBeep() {
        player(resource = { throw IllegalStateException("no class loader") }).play()

        assertEquals(1, beeps)
    }

    @Test
    fun aFailureOfTheOutputFallsBackToTheBeep() {
        player(output = { throw IllegalStateException("no audio device") }).play()
        player(output = { throw LinkageError("no javax.sound") }).play()

        assertEquals(2, beeps)
    }

    @Test
    fun aFailureOfTheBeepIsSwallowed() {
        player(resource = { null }, beep = { error("no audio") }).play()
        player(output = { error("no audio") }, beep = { error("no audio") }).play()
    }

    @Test
    fun theSoundIsStartedInATaskOfItsOwnAndNotInTheCaller() {
        val tasks = mutableListOf<Runnable>()
        QueueSoundPlayer({ sound }, { played.add(it) }, { beeps++ }) { tasks += it }.play()

        assertEquals("nothing plays before the task runs", emptyList<URL>(), played)
        tasks.single().run()
        assertEquals(listOf(sound), played)
    }

    @Test
    fun aBackgroundThatFailsToStartIsSwallowed() {
        QueueSoundPlayer({ sound }, { played.add(it) }, { beeps++ }) { error("no pool") }.play()

        assertEquals(emptyList<URL>(), played)
    }

    @Test
    fun theResourceIsTheNotificationSoundOfThePlatform() {
        assertEquals("sounds/notification_info.wav", QueueSoundPlayer.RESOURCE)
    }
}
