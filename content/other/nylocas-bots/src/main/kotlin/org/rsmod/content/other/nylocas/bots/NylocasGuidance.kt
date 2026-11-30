package org.rsmod.content.other.nylocas.bots

import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/** A suggestion only: the learner still owns every input. Coordinates use the live instance. */
data class NylocasGuidance(
    val target: Npc?,
    val tile: CoordGrid,
    val weapon: Int,
    val special: Boolean,
    val barrage: Boolean,
    val ready: Boolean,
    val reason: String,
) {
    fun message(role: Int, strategy: Int): String {
        val npc = target
        return "localscape:nyloguide:$role:$strategy:${npc?.slotId ?: -1}:" +
            "${npc?.visType?.id ?: -1}:${npc?.coords?.x ?: 0}:${npc?.coords?.z ?: 0}:" +
            "${tile.x}:${tile.z}:${tile.level}:$weapon:${if (special) 1 else 0}:" +
            "${if (barrage) 1 else 0}:${if (ready) 1 else 0}:${reason.replace(':', ' ')}"
    }
}
