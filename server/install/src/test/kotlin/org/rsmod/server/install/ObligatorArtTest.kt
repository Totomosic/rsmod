package org.rsmod.server.install

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.openrs2.cache.Cache
import org.openrs2.cache.DiskStore
import org.rsmod.api.config.ObligatorVisuals

/** Tiny generated test records, not extracted game assets. */
class ObligatorArtTest {
    private class Fixture : ArtInput, ArtTarget {
        val meshes = mutableMapOf<ArtKey, ByteArray>()
        val existing = mutableMapOf<ArtKey, ByteArray>()
        val occludedGroups = mutableSetOf<Pair<Int, Int>>()
        val skeleton = byteArrayOf(1, 0, 1, 0)

        init {
            val fs = ObligatorArt.frameGroups.toList()
            for (g in fs) {
                val base = if (g == 14589 || g == 14587) 2678 else 0
                meshes[ArtKey(0, g, 0)] =
                    ByteBuffer.allocate(4).putShort(base.toShort()).put(1).put(0).array()
            }
            ObligatorArt.sequences.forEachIndexed { ix, s ->
                val frame = fs[ix % fs.size]
                meshes[ArtKey(2, 12, s)] =
                    ByteBuffer.allocate(12)
                        .put(16)
                        .put(8)
                        .put(1)
                        .putShort(1)
                        .putShort(1)
                        .putShort(0)
                        .putShort(frame.toShort())
                        .put(0)
                        .array()
            }
            for (g in ObligatorArt.modelIds) {
                // One original triangle, untextured, compact signed coordinate / index deltas.
                val data = byteArrayOf(0, 1, 3, 1, 64, 65, 65, 1, 22, 80, 48, 80, 0)
                val footer =
                    ByteBuffer.allocate(26)
                        .putShort(3)
                        .putShort(1)
                        .put(ByteArray(8))
                        .putShort(2)
                        .putShort(1)
                        .putShort(0)
                        .putShort(3)
                        .putShort(0)
                        .putShort(0)
                        .put(-1)
                        .put(-3)
                        .array()
                meshes[ArtKey(7, g, 0)] = data + footer
            }
            for (id in ObligatorArt.spotIds) {
                val model = if (id % 2 == 1) 62097 else 62098
                val seq = if (id < 4425) 15125 else 15132
                meshes[ArtKey(2, 13, id)] =
                    ByteBuffer.allocate(13)
                        .put(3)
                        .putInt(model)
                        .put(2)
                        .putShort(seq.toShort())
                        .put(7)
                        .put(15)
                        .put(8)
                        .put(100)
                        .put(0)
                        .array()
            }
            meshes[ArtKey(1, 0, 0)] = skeleton
            meshes[ArtKey(1, 2678, 0)] = skeleton
            existing[ArtKey(1, 0, 0)] = skeleton.copyOf()
            // Intentionally unrelated inventory ids. Packing must not overwrite them.
            existing[ArtKey(7, 51419, 0)] = byteArrayOf(42)
            existing[ArtKey(7, 51420, 0)] = byteArrayOf(43)
        }

        val dest =
            object : ArtTarget {
                override fun has(key: ArtKey) = key in existing

                override fun hasGroup(archive: Int, group: Int) =
                    this@Fixture.hasGroup(archive, group)

                override fun read(key: ArtKey) = existing.getValue(key)
            }

        override fun listFrames(group: Int) = listOf(0)

        override fun read(key: ArtKey) = meshes.getValue(key)

        override fun has(key: ArtKey) = key in existing

        override fun hasGroup(archive: Int, group: Int) =
            archive to group in occludedGroups ||
                existing.keys.any { it.archive == archive && it.group == group }
    }

    @Test
    fun fullPlanFromLooseFiles(@TempDir root: Path) {
        val f = Fixture()
        for ((k, bytes) in f.meshes) {
            val folder = Files.createDirectories(root.resolve("${k.archive}/${k.group}"))
            Files.write(folder.resolve("${k.file}.bin"), bytes)
        }
        val plan = ObligatorArt.plan(LooseAssets(root.toRealPath()), f.dest)
        assertEquals(42, plan.size) // 8 meshes + 16 sequences + 4 FX + 13 frames + 1 new base.
        assertFalse(ArtKey(7, 51419, 0) in plan)
        assertFalse(ArtKey(1, 0, 0) in plan)
        assertTrue(ArtKey(7, 62000, 0) in plan && ArtKey(7, 62001, 0) in plan)
        assertEquals(listOf<Byte>(42), f.existing.getValue(ArtKey(7, 51419, 0)).toList())
        for (id in ObligatorArt.spotIds) {
            val k = ArtKey(2, 13, id)
            val bytes = plan.getValue(k)
            assertEquals(1, bytes[0].toInt())
            assertArrayEquals(f.read(k).copyOfRange(5, 13), bytes.copyOfRange(3, 11))
        }
    }

    @Test
    fun bodyVariantsAndFallback(@TempDir root: Path) {
        for (id in 15118..15123) {
            assertEquals(id, ObligatorVisuals.sequence(id, 0))
            assertEquals(id + 8, ObligatorVisuals.sequence(id, 1))
        }
        assertEquals(15134, ObligatorVisuals.sequence(15133, 1))
        for (id in listOf(-1, 0, 123, 15125, 15132)) assertEquals(
            id,
            ObligatorVisuals.sequence(id, 1),
        )
        assertFalse(ObligatorVisuals.active(root))
        val dir = Files.createDirectory(root.resolve(ObligatorVisuals.OVERLAY))
        assertFalse(ObligatorVisuals.active(root))
        Files.createFile(dir.resolve(ObligatorVisuals.MARKER))
        assertTrue(ObligatorVisuals.active(root))
    }

    @Test
    fun refusesCollisionAndWrongPlayerSkeleton() {
        val f = Fixture()
        f.occludedGroups += 7 to 62000
        assertThrows(IllegalArgumentException::class.java) { ObligatorArt.plan(f, f.dest) }
        f.occludedGroups.clear()
        f.existing[ArtKey(1, 0, 0)] = byteArrayOf(1, 2, 3)
        assertThrows(IllegalArgumentException::class.java) { ObligatorArt.plan(f, f.dest) }
    }

    @Test
    fun refusesMissingFramesAndWrongEffectModel() {
        val f = Fixture()
        val seq = f.meshes.getValue(ArtKey(2, 12, 15118))
        seq[8] = 1
        assertThrows(IllegalArgumentException::class.java) { ObligatorArt.plan(f, f.dest) }
        seq[8] = 0
        f.meshes.getValue(ArtKey(2, 13, 4423))[4] = 0
        assertThrows(IllegalArgumentException::class.java) { ObligatorArt.plan(f, f.dest) }
    }

    @Test
    fun diskCacheToOverlayAndReadback(@TempDir root: Path) {
        val vanilla = Files.createDirectory(root.resolve("vanilla"))
        val source = Files.createDirectory(root.resolve("author-cache"))
        val f = Fixture()
        val sentinel = byteArrayOf(1, 2, 3, 4)
        Cache.open(DiskStore.create(vanilla).also { it.create(255) }).use { cache ->
            val store = CacheAssets(cache)
            f.existing.forEach(store::write)
            store.write(ArtKey(7, 38832, 0), sentinel)
        }
        Cache.open(DiskStore.create(source).also { it.create(255) }).use { cache ->
            val store = CacheAssets(cache)
            f.meshes.forEach(store::write)
        }
        fun diskDigest(dir: Path) =
            Files.list(dir).use { paths ->
                paths.toList().associate {
                    it.fileName.toString() to sha256(Files.readAllBytes(it))
                }
            }
        val original = diskDigest(vanilla)
        val artist = diskDigest(source)
        prepareOverlay(root, source, sha256(sentinel))
        assertTrue(ObligatorVisuals.active(root))
        assertEquals(original, diskDigest(vanilla))
        assertEquals(artist, diskDigest(source))
        Cache.open(root.resolve(ObligatorVisuals.OVERLAY)).use { c ->
            val target = CacheAssets(c)
            assertArrayEquals(byteArrayOf(42), target.read(ArtKey(7, 51419, 0)))
            assertArrayEquals(f.read(ArtKey(7, 51419, 0)), target.read(ArtKey(7, 62000, 0)))
            assertArrayEquals(f.read(ArtKey(2, 12, 15131)), target.read(ArtKey(2, 12, 15131)))
            assertArrayEquals(
                ObligatorArt.spot233(4426, f.read(ArtKey(2, 13, 4426))),
                target.read(ArtKey(2, 13, 4426)),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            prepareOverlay(root, source, sha256(sentinel))
        }
    }

    @Test
    fun rejectsUnknownOpcodeAndTrailingData() {
        assertThrows(IllegalStateException::class.java) {
            ObligatorArt.frameRefs(byteArrayOf(99, 0))
        }
        val f = Fixture()
        val key = ArtKey(2, 13, 4423)
        assertThrows(IllegalArgumentException::class.java) {
            ObligatorArt.spot233(4423, f.read(key) + byteArrayOf(1))
        }
    }
}
