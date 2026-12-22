package org.rsmod.server.install

import java.nio.ByteBuffer
import java.security.MessageDigest

/** The unencrypted, pinned rev-243 Ascension art closure. No gameplay item or bolt is added. */
internal object AscensionArt {
    private val models = listOf(62123, 62547, 62548, 62549, 62550)
    private val seqs = 15110..15116
    private val spots = 4437..4439
    private val groups = 14660..14664
    private const val HELD_OBJ = 34714
    private const val DONOR_DIGEST = "34cb14d42da87ff58e53764bc4973fcfad3e80e4f3426d667d105c88976491d9"

    fun plan(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> {
        val src = sortedMapOf<ArtKey, ByteArray>(compareBy({ it.archive }, { it.group }, { it.file }))
        val out = linkedMapOf<ArtKey, ByteArray>()
        fun read(k: ArtKey) = src.getOrPut(k) { source.read(k) }
        fun add(k: ArtKey, bytes: ByteArray = read(k)) {
            require(!dest.has(k) && out.put(k, bytes) == null) { "Occupied Ascension asset: $k" }
        }
        fun single(a: Int, g: Int) {
            require(!dest.hasGroup(a, g)) { "Occupied archive $a group $g" }
            add(ArtKey(a, g, 0))
        }
        // Both local weapon slots share the same donor art (34681). Its cert and placeholder are
        // bank representations, not an "empty" item. Do not replace either local gameplay identity.
        read(ArtKey(2, 10, 34681))
        models.forEach { single(7, it) }
        val held = ArtKey(2, 10, HELD_OBJ)
        read(held)
        // The attack sequence hides the off-hand and equips a different two-weapon mesh. Build
        // that unnamed, non-wearable animation prop with only rev-233 model opcodes.
        val prop = ByteBuffer.allocate(12).apply {
            put(1).putShort(62123.toShort())
            put(23).putShort(62549.toShort()).put(0)
            put(25).putShort(62550.toShort()).put(0)
            put(0)
        }
        add(held, prop.array())

        val needed = mutableSetOf<Pair<Int, Int>>()
        for (id in seqs) {
            val key = ArtKey(2, 12, id)
            val clip = read(key)
            val forValidation =
                if (id < 15113) clip else clip.clone().apply {
                    // In these four pinned clips op7 overrides the right hand with obj+512.
                    // Validate that edge, then use the shared parser to follow the frame edges.
                    require(this[44] == 6.toByte() && this[47] == 7.toByte())
                    require((ByteBuffer.wrap(this).getShort(48).toInt() and 65535) == HELD_OBJ + 512)
                    this[48] = 0
                    this[49] = 0
                }
            needed += ObligatorArt.frameRefs(forValidation)
            add(key, clip)
        }
        require(needed.map { it.first }.toSet() == groups.toSet())
        for (g in groups) {
            require(!dest.hasGroup(0, g)) { "Occupied frame group $g" }
            val files = source.listFrames(g)
            require(files.size in 1..128 && files.toSet().size == files.size)
            require(needed.filter { it.first == g }.all { it.second in files })
            for (f in files) {
                val k = ArtKey(0, g, f)
                val frame = read(k)
                require(frame.size >= 3 && frame[0] == 0.toByte() && frame[1] == 0.toByte())
                add(k, frame)
            }
        }

        // All three colours use the same legacy mesh, already byte-identical in rev 233.
        for (k in listOf(ArtKey(1, 0, 0), ArtKey(7, 3135, 0))) {
            require(dest.has(k) && dest.read(k).contentEquals(read(k))) { "Base differs: $k" }
        }
        for (id in spots) {
            val k = ArtKey(2, 13, id)
            val spot = read(k)
            val data = ByteBuffer.wrap(spot)
            require(data.get().toInt() == 3 && data.int == 3135)
            require(data.get().toInt() == 40 && data.get().toInt() == 3 && data.remaining() == 13)
            // Convert wide model to rev-233 short; preserve all three recolour pairs exactly.
            add(k, byteArrayOf(1, 12, 63) + spot.copyOfRange(5, spot.size))
        }
        single(4, 12648)

        // Pin the reviewed closure, including refs/models/sound and donor item data. Reject
        // different revisions rather than silently assigning a plausible but wrong asset.
        val digest = MessageDigest.getInstance("SHA-256")
        for ((key, bytes) in src) {
            digest.update("${key.archive}/${key.group}/${key.file}:${bytes.size}:".toByteArray())
            digest.update(bytes)
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == DONOR_DIGEST) {
            "Unrecognised Ascension assets: expected the rev-243 OpenRS2 2806 donor"
        }
        return out
    }
}
