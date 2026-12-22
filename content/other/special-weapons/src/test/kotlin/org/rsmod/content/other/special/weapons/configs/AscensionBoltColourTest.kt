package org.rsmod.content.other.special.weapons.configs

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AscensionBoltColourTest {
    @Test
    fun `only actual Ascension bolt ids select gem colours`() {
        assertEquals(0, AscensionSpots.colour(null))
        assertEquals(0, AscensionSpots.colour(34684))
        assertEquals(0, AscensionSpots.colour(9243)) // Ordinary enchanted diamond bolts, not Ascension.
        assertEquals(1, AscensionSpots.colour(34702))
        assertEquals(1, AscensionSpots.colour(34708))
        assertEquals(2, AscensionSpots.colour(34690))
        assertEquals(2, AscensionSpots.colour(34696))
    }
}
