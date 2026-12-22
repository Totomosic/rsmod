package org.rsmod.server.install

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.ObligatorVisuals

class ItemAssetPackTest {
    @Test
    fun conflictingOutputsFailButSharedDependenciesAreDeduplicated() {
        val key = ArtKey(1, 3000, 0)
        val one = mapOf(key to byteArrayOf(0, 4, 7))
        val same = mapOf(key to byteArrayOf(0, 4, 7))
        assertArrayEquals(one.getValue(key), ItemAssetPack.merge(one, same).getValue(key))
        val different = mapOf(key to byteArrayOf(9))
        assertThrows(IllegalArgumentException::class.java) { ItemAssetPack.merge(one, different) }
    }

    @Test
    fun fallbackOnBaseAndLegacyAndInvalidMarkers(@TempDir root: Path) {
        assertFalse(ItemAssets.active(root))
        val overlay = Files.createDirectory(root.resolve(ObligatorVisuals.OVERLAY))
        Files.writeString(overlay.resolve(ObligatorVisuals.MARKER), "rev233/obligator-v1\n")
        assertTrue(ObligatorVisuals.active(root))
        assertFalse(ItemAssets.active(root))
        Files.writeString(overlay.resolve(ItemAssets.MARKER), "unknown\n")
        assertFalse(ItemAssets.active(root))
        Files.writeString(overlay.resolve(ItemAssets.MARKER), ItemAssets.VERSION)
        assertTrue(ItemAssets.active(root))
    }
}
