package org.rsmod.server.install

/** Standalone rev-233 synth definitions, not music samples, streams, or sequence frame events. */
internal object ObligatorSoundArt {
    // Hash the decompressed file (4, sound id, 0), independently of JS5 container compression.
    // Keep only the layers actually observed in attacks, not every similarly named sound.
    private val digests =
        mapOf(
            12652 to "419eb849c5ff81941acc05e26a407ff3b336cc4c8469ad3b11fc78d9adcf57b4",
            12653 to "67e06f3bafac4749416e9792d4ba8574f842f2c088ed1cacb275bf9b2d733993",
            12654 to "c211b3ad7296995099763defdc6df60cadf36481c0a0aac4f7d21f1c7bae3421",
            12655 to "d5051a21b551d80032540e6fdb277015e07c8768928ca4f35e366a14d558cdcb",
            12657 to "74045f2a5c136ad63ae8ba1cf2f719113a96295c0352cb5ac2f914d7ec6d2fea",
            12661 to "aac8b014a1a109452baf0dfe9bce6c78eacc51192b0f7d432808eb9a6fe1da81",
            12662 to "57ad412e4197ef2baf476efd99e0d90f89b62e8ba6c82ab85119308bbf21f5dc",
        )

    fun plan(source: ArtInput, dest: ArtTarget): Map<ArtKey, ByteArray> =
        digests.entries.associate { (sound, digest) ->
            val key = ArtKey(4, sound, 0)
            require(!dest.hasGroup(key.archive, sound)) { "Occupied synth group: $sound" }
            val data = source.read(key)
            require(sha256(data) == digest) { "Wrong donor synth: $sound" }
            key to data
        }
}
