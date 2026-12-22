package org.rsmod.server.install

import io.netty.buffer.Unpooled
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import org.openrs2.cache.Cache
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.ObligatorVisuals
import org.rsmod.server.shared.DirectoryConstants

/**
 * Offline and opt-in. This task does not fetch assets, touch network config, or replace vanilla.
 */
fun main(args: Array<String>) {
    val full = args.size == 2 && args[0] == "--item-assets"
    require(args.size == 1 || full) { "Supply a local asset pack you have permission to use." }
    prepareOverlay(DirectoryConstants.CACHE_PATH, Path.of(args.last()), full = full)
}

internal fun prepareOverlay(
    root: Path,
    supplied: Path,
    expectedBaseDigest: String = "f8082e70441afd764931331d6cd1b93eb34c1398d383036d3ed9ba97ec670b34",
    full: Boolean = false,
) {
    val base = root.resolve("vanilla")
    val source = supplied.toRealPath()
    val output = root.resolve(ObligatorVisuals.OVERLAY)
    require(!Files.exists(output, NOFOLLOW_LINKS)) {
        "Move the existing overlay aside first: $output"
    }
    require(Files.isDirectory(base) && Files.isDirectory(source))
    val stage = Files.createTempDirectory(root, ".obligator-stage-")
    try {
        copyDiskCache(base, stage)
        val expected =
            Cache.open(stage).use { cache ->
                val target = CacheAssets(cache)
                check(sha256(target.read(ArtKey(7, 38832, 0))) == expectedBaseDigest) {
                    "Unrecognised base cache: expected the pinned rev-233 base"
                }
                val planner = if (full) ItemAssetPack::plan else ObligatorArt::plan
                val plan =
                    if (
                        Files.isRegularFile(source.resolve("main_file_cache.dat2"), NOFOLLOW_LINKS)
                    ) {
                        // The library opens disk stores read/write. Open a disposable copy, never
                        // the user's input.
                        val scratch = Files.createTempDirectory(root, ".obligator-input-")
                        try {
                            copyDiskCache(source, scratch, if (full) setOf(0, 1, 2, 4, 7, 255) else setOf(0, 1, 2, 7, 255))
                            Cache.open(scratch).use { donor ->
                                planner(CacheAssets(donor), target)
                            }
                        } finally {
                            @OptIn(ExperimentalPathApi::class) scratch.deleteRecursively()
                        }
                    } else planner(LooseAssets(source), target)
                plan.forEach { (key, bytes) -> target.write(key, bytes) }
                plan.mapValues { sha256(it.value) }
            }
        Cache.open(stage).use { cache ->
            val target = CacheAssets(cache)
            expected.forEach { (key, digest) ->
                check(sha256(target.read(key)) == digest) { "Readback failed: $key" }
            }
        }
        Files.writeString(stage.resolve(ObligatorVisuals.MARKER), "rev233/obligator-v1\n")
        if (full) Files.writeString(stage.resolve(ItemAssets.MARKER), ItemAssets.VERSION)
        Files.move(stage, output, ATOMIC_MOVE)
        println(
            "Verified " +
                expected.size +
                " files. Stop the server, then run packCache before restarting."
        )
    } finally {
        @OptIn(ExperimentalPathApi::class) if (Files.exists(stage)) stage.deleteRecursively()
    }
}

internal fun sha256(bytes: ByteArray): String =
    java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun copyDiskCache(from: Path, to: Path, archives: Set<Int>? = null) {
    Files.newDirectoryStream(from).use { files ->
        for (file in files) {
            val name = file.fileName.toString()
            val archive = name.removePrefix("main_file_cache.idx").toIntOrNull()
            if (
                name == "main_file_cache.dat2" ||
                    (name.startsWith("main_file_cache.idx") &&
                        archive != null &&
                        archive in 0..255 &&
                        (archives == null || archive in archives))
            ) {
                require(Files.isRegularFile(file, NOFOLLOW_LINKS))
                Files.copy(file, to.resolve(name))
            }
        }
    }
}

internal class CacheAssets(private val cache: Cache) : ArtTarget, ArtInput {
    override fun listFrames(group: Int): List<Int> =
        cache.list(0, group).asSequence().map { it.id }.sorted().toList()

    override fun has(key: ArtKey) = cache.exists(key.archive, key.group, key.file)

    override fun hasGroup(archive: Int, group: Int) = cache.exists(archive, group)

    override fun read(key: ArtKey): ByteArray {
        val buffer = cache.read(key.archive, key.group, key.file)
        return try {
            ByteArray(buffer.readableBytes()).also { buffer.readBytes(it) }
        } finally {
            buffer.release()
        }
    }

    fun write(key: ArtKey, bytes: ByteArray) {
        val buffer = Unpooled.wrappedBuffer(bytes)
        try {
            cache.write(key.archive, key.group, key.file, buffer)
        } finally {
            buffer.release()
        }
    }
}
