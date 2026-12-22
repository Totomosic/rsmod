package org.rsmod.api.config

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/** Distinct from the legacy Obligator-only marker; safe on legacy and unmodified caches. */
public object ItemAssets {
    public const val MARKER: String = ".item-assets-v1"
    public const val VERSION: String = "rev233/item-assets-v1\n"

    public fun active(root: Path): Boolean {
        val marker = root.resolve(ObligatorVisuals.OVERLAY).resolve(MARKER)
        return ObligatorVisuals.active(root) && Files.isRegularFile(marker, NOFOLLOW_LINKS) &&
            Files.size(marker) == VERSION.length.toLong() && Files.readString(marker) == VERSION
    }

    public val enabled: Boolean by lazy { active(Path.of(".data", "cache")) }
}
