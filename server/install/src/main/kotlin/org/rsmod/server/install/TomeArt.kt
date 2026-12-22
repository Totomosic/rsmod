package org.rsmod.server.install

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.HexFormat

/** Unencrypted visual-only closure for the two Tome forms in rev 243 / OpenRS2 2806. */
internal object TomeArt {
    private val models = listOf(62109, 62542, 62582, 62583, 62095, 62096, 62100, 62101)
    private val spots = listOf(
        62582 to 15149, 62583 to 15149, 62095 to 15150,
        62096 to 15151, 62096 to 15151, 62100 to 15152,
        62101 to 15153, 62100 to 15154, 62101 to 15155,
    )
    private val bases = setOf(0, 2127, 2281, 2679)
    private const val DIGEST = "d5b082debaae6e02635bc0ac9b0158575fea94e6f953a2f978cc84b93b02cf5e"

    // The rev-243 definitions contain the sequence first, then a four-byte model id (opcode 3).
    // Emit the same animation, model and lighting using the rev-233 two-byte model opcode.
    internal fun spot233(id: Int, bytes: ByteArray): ByteArray {
        val (model, seq) = spots[id - 4427]
        val donor = ByteBuffer.allocate(11).put(2).putShort(seq.toShort()).put(3)
            .putInt(model).put(7).put(10).put(0).array()
        require(bytes.contentEquals(donor)) { "Unexpected Tome spot $id" }
        return ByteBuffer.allocate(9).put(2).putShort(seq.toShort()).put(1)
            .putShort(model.toShort()).put(7).put(10).put(0).array()
    }

    fun plan(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> {
        val raw = mutableMapOf<ArtKey, ByteArray>()
        fun load(k: ArtKey) = raw.getOrPut(k) { source.read(k) }
        val out = linkedMapOf<ArtKey, ByteArray>()
        fun add(k: ArtKey, bytes: ByteArray = load(k)) {
            require(!dest.has(k) && (k.archive == 2 || !dest.hasGroup(k.archive, k.group))) {
                "Occupied Tome asset $k"
            }
            check(out.put(k, bytes) == null)
        }
        for (m in models) add(ArtKey(7, m, 0))
        val frames = mutableSetOf<Pair<Int, Int>>()
        for (s in 15135..15155) {
            val k = ArtKey(2, 12, s)
            val bytes = load(k)
            frames += ObligatorArt.frameRefs(bytes)
            add(k, bytes)
        }
        for (s in 4427..4435) {
            val k = ArtKey(2, 13, s)
            add(k, spot233(s, load(k)))
        }
        val usedBases = mutableSetOf<Int>()
        val frameGroups = (14684..14695).toSet() + (14591..14594) + setOf(14585, 14586, 14698)
        require(frames.map { it.first }.toSet() == frameGroups)
        for (g in frameGroups) {
            val files = source.listFrames(g)
            require(files.size in 1..64 && files.all { it in 0..65535 })
            require(files.distinct().size == files.size && frames.filter { it.first == g }.all { it.second in files })
            for (f in files) {
                val k = ArtKey(0, g, f)
                val bytes = load(k)
                usedBases += ByteBuffer.wrap(bytes).short.toInt() and 65535
                add(k, bytes)
            }
        }
        require(usedBases == bases) { "Unexpected Tome frame skeletons" }
        for (b in usedBases) {
            val k = ArtKey(1, b, 0)
            if (b == 2679) add(k)
            else require(load(k).contentEquals(dest.read(k))) { "Incompatible skeleton $b" }
        }
        // Includes the original spot definitions, every referenced frame, and all shared bases.
        // No item config is copied into the base; the local item keeps its combat/charge semantics.
        val hash = MessageDigest.getInstance("SHA-256")
        val contentHash = MessageDigest.getInstance("SHA-256")
        for ((k, bytes) in raw.entries.sortedWith(compareBy({ it.key.archive }, { it.key.group }, { it.key.file }))) {
            hash.update("${k.archive}/${k.group}/${k.file}:".toByteArray(Charsets.US_ASCII))
            hash.update(contentHash.digest(bytes))
        }
        require(HexFormat.of().formatHex(hash.digest()) == DIGEST) { "Tome donor closure mismatch" }
        return out
    }
}
