package org.rsmod.api.config

import java.nio.file.Files
import java.nio.file.Path

/** The game is started from the server root, like DirectoryConstants.DATA_PATH. */
public object ObligatorVisuals {
    public const val OVERLAY: String = "obligator-233"
    public const val MARKER: String = ".obligator-visuals-v1"

    public fun active(root: Path): Boolean =
        Files.isRegularFile(root.resolve(OVERLAY).resolve(MARKER))

    public val enabled: Boolean by lazy { active(Path.of(".data", "cache")) }

    /** Other sequences, including sequence reset, must pass through untouched. */
    public fun sequence(id: Int, bodyType: Int): Int =
        if (bodyType != 1) id
        else
            when (id) {
                in 15118..15123 -> id + 8
                15133 -> 15134
                in 15135..15141 -> id + 7 // Tome body B idle/locomotion, attack and defend.
                else -> id
            }
}
