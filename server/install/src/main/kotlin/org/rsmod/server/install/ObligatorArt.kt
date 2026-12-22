package org.rsmod.server.install

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal data class ArtKey(val archive: Int, val group: Int, val file: Int)

internal interface ArtTarget {
    fun has(key: ArtKey): Boolean

    fun hasGroup(archive: Int, group: Int): Boolean

    fun read(key: ArtKey): ByteArray
}

internal interface ArtInput {
    fun read(key: ArtKey): ByteArray

    fun listFrames(group: Int): List<Int>
}

/**
 * Locally supplied files only: no cache download, decryption, remote URL or arbitrary output ids.
 */
internal class LooseAssets(private val root: Path) : ArtInput {
    private fun group(a: Int, g: Int): Path {
        val dir = root.resolve(a.toString()).resolve(g.toString())
        require(Files.isDirectory(dir, NOFOLLOW_LINKS) && dir.toRealPath().startsWith(root))
        return dir
    }

    override fun read(key: ArtKey): ByteArray {
        val file = group(key.archive, key.group).resolve("${key.file}.bin")
        require(Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) in 1L..1048576L) {
            "Invalid asset $key"
        }
        return Files.readAllBytes(file)
    }

    override fun listFrames(group: Int): List<Int> =
        Files.newDirectoryStream(group(0, group), "*.bin").use { files ->
            files.map { it.fileName.toString().removeSuffix(".bin").toInt() }.sorted()
        }
}

internal object ObligatorArt {
    private val inventoryModelMap = mapOf(51419 to 62000, 51420 to 62001)
    val modelIds = listOf(51419, 51420, 62543, 62544, 62545, 62546, 62097, 62098)
    val sequences = (15118..15123) + (15125..15134)
    val frameGroups = (14668..14678).toSet() + setOf(14589, 14587)
    val spotIds = 4423..4426

    /**
     * Only legacy, frame-based art. Reject unsupported opcodes instead of copying newer config
     * formats blindly.
     */
    fun frameRefs(bytes: ByteArray): List<Pair<Int, Int>> {
        val b = ByteBuffer.wrap(bytes)
        fun u8() = b.get().toInt() and 255
        fun u16() = b.short.toInt() and 65535
        val refs = mutableListOf<Pair<Int, Int>>()
        while (true) {
            when (val op = u8()) {
                0 -> {
                    require(!b.hasRemaining() && refs.isNotEmpty())
                    return refs
                }
                1 -> {
                    val n = u16()
                    require(n in 1..4096)
                    repeat(n) { u16() }
                    val files = List(n) { u16() }
                    for (file in files) refs += u16() to file
                }
                2 -> u16()
                3 -> repeat(u8()) { u8() }
                4 -> Unit
                5,
                8,
                9,
                10,
                11,
                16 -> u8()
                6,
                7 -> {
                    val held = u16()
                    require(held == 0 || held == 65535)
                }
                else -> error("Unsupported Obligator sequence opcode $op")
            }
        }
    }

    fun spot233(id: Int, bytes: ByteArray): ByteArray {
        // Validate every byte that is forwarded: model, sequence and optional lighting.
        val b = ByteBuffer.wrap(bytes)
        require(b.get().toInt() == 3)
        val model = b.int
        val expectedModel = if ((id - 4423) % 2 == 0) 62097 else 62098
        require(model == expectedModel && b.get().toInt() == 2)
        val seq = b.short.toInt() and 65535
        require(seq == if (id < 4425) 15125 else 15132)
        while (true) {
            when (val op = b.get().toInt()) {
                0 -> {
                    require(!b.hasRemaining())
                    break
                }
                7,
                8 -> b.get()
                else -> error("Unsupported spot opcode $op")
            }
        }
        return byteArrayOf(1, (model ushr 8).toByte(), model.toByte()) +
            bytes.copyOfRange(5, bytes.size)
    }

    fun plan(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> {
        val out = linkedMapOf<ArtKey, ByteArray>()
        fun add(k: ArtKey, bytes: ByteArray) {
            require(!dest.has(k) && out.put(k, bytes) == null) { "Occupied asset: $k" }
        }
        for (model in modelIds) {
            val to = inventoryModelMap[model] ?: model
            require(!dest.hasGroup(7, to))
            val data = source.read(ArtKey(7, model, 0))
            // Type-3 mesh, nonempty geometry, no external texture dependencies.
            require(data.size >= 26 && data.takeLast(2) == listOf((-1).toByte(), (-3).toByte()))
            val footer = ByteBuffer.wrap(data, data.size - 26, 5)
            val vertices = footer.short.toInt() and 65535
            val faces = footer.short.toInt() and 65535
            require(vertices > 0 && faces > 0 && footer.get().toInt() == 0)
            require(data[data.size - 17].toInt() == 0) {
                "External face textures unsupported: $model"
            }
            add(ArtKey(7, to, 0), data)
        }
        val needed = mutableSetOf<Pair<Int, Int>>()
        for (id in sequences) {
            val k = ArtKey(2, 12, id)
            val bytes = source.read(k)
            needed += frameRefs(bytes)
            add(k, bytes)
        }
        require(needed.map { it.first }.toSet() == frameGroups) { "Unexpected frame dependencies" }
        for (id in spotIds) {
            val k = ArtKey(2, 13, id)
            add(k, spot233(id, source.read(k)))
        }
        val bases = mutableSetOf<Int>()
        for (group in frameGroups) {
            require(!dest.hasGroup(0, group))
            val files = source.listFrames(group)
            require(
                files.size in 1..512 &&
                    files.all { it in 0..65535 } &&
                    files.distinct().size == files.size
            )
            require(needed.filter { it.first == group }.all { it.second in files })
            for (file in files) {
                val k = ArtKey(0, group, file)
                val bytes = source.read(k)
                require(bytes.size >= 3)
                bases += ByteBuffer.wrap(bytes).short.toInt() and 65535
                add(k, bytes)
            }
        }
        require(bases == setOf(0, 2678))
        val playerSkeleton = ArtKey(1, 0, 0)
        require(source.read(playerSkeleton).contentEquals(dest.read(playerSkeleton))) {
            "Player skeleton mismatch"
        }
        require(!dest.hasGroup(1, 2678))
        val fxSkeleton = ArtKey(1, 2678, 0)
        add(fxSkeleton, source.read(fxSkeleton))
        return out
    }
}
