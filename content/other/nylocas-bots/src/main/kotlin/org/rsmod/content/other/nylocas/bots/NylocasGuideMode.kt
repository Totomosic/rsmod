@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.nylocas.bots

import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.region.Region
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid

/** Personal guide preferences are independent of host options and bot ownership. */
internal class NylocasGuideMode(private val deps: NylocasBotDependencies) {
    private val learners = mutableMapOf<Player, Learner>()

    fun configure(player: Player, role: String, strategy: Int = 1) {
        if (role !in setOf("off", "range", "mage") || strategy !in 1..2) return
        learners.remove(player)
        player.mes("localscape:nyloguide:clear", ChatType.Console)
        if (role != "off") learners[player] = Learner(if (role == "range") 0 else 1, strategy)
    }

    fun logout(player: Player) { learners.remove(player) }
    fun clear() { learners.clear() }

    fun onAttack(event: org.rsmod.api.combat.commons.PlayerAttackTarget) {
        learners.values.forEach { it.controller?.onAttack(event) }
    }

    fun onHit(event: org.rsmod.api.npc.events.NpcHitEvents.Applied) {
        learners.values.forEach { it.controller?.onHit(event) }
    }

    fun process() {
        for ((player, learner) in learners) {
            val region = deps.regions[player.coords]
            val point = deps.regions.normalizeCoords(player.coords)
            val active = region != null && region.slot != Region.INVALID_SLOT &&
                deps.raid.isStarted(player, region) && player.vars[tob_varbits.progress_type] != 0 &&
                point.level == 0 && point.x in 3280..3311 && point.z in 4232..4254 &&
                player.hitpoints > 0 && !player.loggingOut && !player.clientDisconnected.get()
            if (!active) {
                if (learner.controller != null) player.mes("localscape:nyloguide:clear", ChatType.Console)
                learner.controller = null
                continue
            }
            val room = checkNotNull(region)
            val partner = deps.raid.members(room).filter { it !== player }.minByOrNull { it.slotId } ?: player
            if (learner.controller == null || learner.region != room.uid || learner.partner !== partner) {
                learner.region = room.uid
                learner.partner = partner
                learner.tick = 0
                learner.controller = NylocasBotController(
                    ReadOnlyInputs, deps,
                    if (learner.role == 0) player else partner,
                    if (learner.role == 1) player else partner,
                    room, controlled = emptySet(), strategy = learner.strategy, guideRole = learner.role,
                )
            }
            learner.controller?.step(learner.tick++)
        }
    }

    fun publish() {
        for ((player, learner) in learners) {
            val controller = learner.controller ?: continue
            player.mes(controller.guidance?.message(learner.role, learner.strategy)
                ?: "localscape:nyloguide:clear", ChatType.Console)
        }
    }

    fun finishCycle() { learners.values.forEach { it.controller?.finishGuideCycle() } }

    private class Learner(val role: Int, val strategy: Int) {
        var controller: NylocasBotController? = null
        var partner: Player? = null
        var region = -1
        var tick = 0
    }

    /** Fail closed if a later controller edit accidentally sends an input in guide mode. */
    private object ReadOnlyInputs : NylocasBotInputs {
        private fun forbidden(): Nothing = error("Guide mode cannot control a player")
        override fun Player.opNpc2(npc: Npc) = forbidden()
        override fun Player.moveGameClick(destination: CoordGrid) = forbidden()
        override fun Player.ifButton(component: ComponentType, op: IfButtonOp) = forbidden()
        override fun Player.opHeld(slot: Int) = forbidden()
        override fun afterCycle(action: () -> Unit) = forbidden()
        override fun Player.setVarp(type: org.rsmod.game.type.varp.VarpType, value: Int) = forbidden()
        override fun Player.setVarBit(type: org.rsmod.game.type.varbit.VarBitType, value: Int) = forbidden()
    }
}
