package tools.automatis.aiagentdashboard.notification

import org.junit.Assert.assertEquals
import org.junit.Test

/** When the sound that stands in for a held-back balloon is played: only when the choice of the group is on. */
class IdeSuppressedSoundTest {
    private var beeps = 0

    private fun sound(on: () -> Boolean?) = IdeSuppressedSound(on) { beeps++ }

    @Test
    fun itBeepsOnceWhenTheChoiceOfTheGroupIsOn() {
        sound { true }.play()

        assertEquals(1, beeps)
    }

    @Test
    fun itIsSilentWhenTheChoiceIsOffOrCannotBeRead() {
        sound { false }.play()
        sound { null }.play()

        assertEquals(0, beeps)
    }

    @Test
    fun anIdeWithoutTheSettingGivesNoSoundAndNoFailure() {
        val previous = GroupSound.access
        GroupSound.access =
            object : GroupSound.Access {
                override fun isPlaySound(groupId: String): Boolean = throw NoSuchMethodError("isPlaySound")

                override fun setPlaySound(
                    groupId: String,
                    on: Boolean,
                ) = Unit
            }
        try {
            IdeSuppressedSound("any.group", { beeps++ }).play()
        } finally {
            GroupSound.access = previous
        }

        assertEquals(0, beeps)
    }

    @Test
    fun theChoiceOfTheGroupIsReadFromTheIdeSettingEachTime() {
        val previous = GroupSound.access
        var on = false
        GroupSound.access =
            object : GroupSound.Access {
                override fun isPlaySound(groupId: String): Boolean = on && groupId == "the.group"

                override fun setPlaySound(
                    groupId: String,
                    on: Boolean,
                ) = Unit
            }
        try {
            val sound = IdeSuppressedSound("the.group", { beeps++ })
            sound.play()
            on = true
            sound.play()
        } finally {
            GroupSound.access = previous
        }

        assertEquals(1, beeps)
    }

    @Test
    fun aFailingBeepIsLoggedAndSwallowed() {
        IdeSuppressedSound({ true }) { error("no audio") }.play()
    }
}
