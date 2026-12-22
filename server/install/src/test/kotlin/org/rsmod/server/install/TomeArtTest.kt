package org.rsmod.server.install

import java.nio.ByteBuffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TomeArtTest {
    @Test
    fun `both projectiles keep distinct models and share the projectile animation`() {
        for ((id, model) in listOf(4427 to 62582, 4428 to 62583)) {
            val donor = ByteBuffer.allocate(11).put(2).putShort(15149).put(3)
                .putInt(model).put(7).put(10).put(0).array()
            val expected = ByteBuffer.allocate(9).put(2).putShort(15149).put(1)
                .putShort(model.toShort()).put(7).put(10).put(0).array()
            assertArrayEquals(expected, TomeArt.spot233(id, donor))
            assertThrows(IllegalArgumentException::class.java) { TomeArt.spot233(id, donor + 0) }
            val other = if (id == 4427) 4428 else 4427
            assertThrows(IllegalArgumentException::class.java) { TomeArt.spot233(other, donor) }
        }
    }
}
