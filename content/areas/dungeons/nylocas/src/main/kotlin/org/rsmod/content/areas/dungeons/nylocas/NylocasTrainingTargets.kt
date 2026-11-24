package org.rsmod.content.areas.dungeons.nylocas

import org.rsmod.api.type.builders.npc.NpcBuilder
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.movement.MoveRestrict
import org.rsmod.game.type.util.CompactableIntArray

/**
 * Ordinary combat targets: footprint size changes without forcing maximum damage rolls.
 * NPC symbols must stay within revision 233's 14-bit type ID range (0..16383).
 */
internal object NylocasTrainingTargets : NpcBuilder() {
    init {
        for (footprint in 1..3) {
            build("nylo_training_target_$footprint") {
                name = "Training target (${footprint}x$footprint)"
                size = footprint
                if (footprint == 1) {
                    models =
                        CompactableIntArray(
                            intArrayOf(24433, 24443, 24450, 24464, 24476, 24484, 24502, 24506)
                        )
                    readyAnim = 6181
                    walkAnim = 6180
                } else {
                    models = CompactableIntArray(intArrayOf(17463, 17446, 17430, 17466, 17460))
                    readyAnim = 4650
                    walkAnim = 4649
                    resizeH = footprint * 64
                    resizeV = footprint * 64
                }
                op[1] = "Attack"
                hitpoints = 65535
                defence = 1
                defaultMode = NpcMode.None
                moveRestrict = MoveRestrict.NoMove
                wanderRange = 0
                giveChase = false
            }
        }
    }
}
