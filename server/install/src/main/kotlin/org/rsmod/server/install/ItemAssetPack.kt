package org.rsmod.server.install

/** Each item validates its own allowlist against the same pristine base, before any writes. */
internal object ItemAssetPack {
    fun plan(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> =
        merge(
            ObligatorArt.plan(source, dest),
            ObligatorSoundArt.plan(source, dest),
            TomeArt.plan(source, dest),
            AscensionArt.plan(source, dest),
            shards(source, dest),
        )

    fun merge(vararg plans: Map<ArtKey, ByteArray>): Map<ArtKey, ByteArray> {
        val result = linkedMapOf<ArtKey, ByteArray>()
        for (plan in plans) for ((key, bytes) in plan) {
            val previous = result.putIfAbsent(key, bytes)
            require(previous == null || previous.contentEquals(bytes)) { "Conflicting item asset: $key" }
        }
        return result
    }

    // 34669: only the ground/inventory mesh. No quantity variants or external textures.
    private fun shards(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> {
        val key = ArtKey(7, 62111, 0)
        require(!dest.hasGroup(key.archive, key.group)) { "Occupied Ascension shards model: $key" }
        val data = source.read(key)
        require(sha256(data) == "ef893a724829f14947679bd6e86779a53056deba5e46a670839ec35f96da6a82") {
            "Unexpected Ascension shards model: $key"
        }
        return mapOf(key to data)
    }
}
