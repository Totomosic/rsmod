package org.rsmod.server.install

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ObligatorSoundArtTest {
    private class TestArt(val occupied: Boolean) : ArtInput, ArtTarget {
        val requested = mutableListOf<ArtKey>()

        override fun read(key: ArtKey): ByteArray {
            requested += key
            return byteArrayOf(4, 5)
        }

        override fun listFrames(group: Int): List<Int> = error("Not a frame")
        override fun has(key: ArtKey) = false // File 0 can be free in an occupied group.
        override fun hasGroup(archive: Int, group: Int) = occupied
    }

    @Test
    fun rejectsOccupiedGroupBeforeReadingSource() {
        val store = TestArt(occupied = true)
        val error = assertThrows(IllegalArgumentException::class.java) {
            ObligatorSoundArt.plan(store, store)
        }
        assertEquals("Occupied synth group: 12652", error.message)
        assertEquals(emptyList<ArtKey>(), store.requested)
    }

    @Test
    fun rejectsWrongSoundAtTheRightId() {
        val store = TestArt(occupied = false)
        val error = assertThrows(IllegalArgumentException::class.java) {
            ObligatorSoundArt.plan(store, store)
        }
        assertEquals("Wrong donor synth: 12652", error.message)
        assertEquals(listOf(ArtKey(4, 12652, 0)), store.requested)
    }
}
