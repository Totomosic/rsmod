@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.api.combat

import org.rsmod.api.config.refs.areas
import org.rsmod.game.area.AreaIndex
import org.rsmod.map.CoordGrid

/** AreaChecker normalizes instance coordinates, so its index must contain source-room tiles. */
internal fun registerNylocasSimulationMultiway(index: AreaIndex) {
    for (x in 3280..3311) for (z in 4232..4255) {
        index.registerAll(CoordGrid(x, z), listOf(areas.multiway.id.toShort()).iterator())
    }
}
