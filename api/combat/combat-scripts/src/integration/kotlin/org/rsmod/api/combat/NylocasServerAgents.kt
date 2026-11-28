package org.rsmod.api.combat

import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.commons.PlayerDamageRoll
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.nylocas.bots.NylocasBotController
import org.rsmod.content.other.nylocas.bots.NylocasBotDependencies
import org.rsmod.content.other.nylocas.bots.NylocasBotInputs
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.region.Region
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid

internal typealias NylocasSimulationDependencies = NylocasBotDependencies

/** The simulation changes input timing only; observations, loadouts and policies are production. */
internal class NylocasServerAgents(
    scope: GameTestScope,
    deps: NylocasSimulationDependencies,
    rangerPlayer: Player,
    magePlayer: Player,
    region: Region,
    strategy: Int,
) :
    NylocasBotController(
        SimulationInputs(scope),
        deps,
        rangerPlayer,
        magePlayer,
        region,
        utilitiesEnabled = java.lang.Boolean.getBoolean("nylo.utilities"),
        strategy = strategy,
    ) {
    init {
        scope.eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) { onHit(this) }
        scope.eventBus.subscribeUnbound(PlayerAttackTarget::class.java) { onAttack(this) }
        scope.eventBus.subscribeUnbound(PlayerDamageRoll::class.java) { onDamage(this) }
    }
}

private class SimulationInputs(private val scope: GameTestScope) : NylocasBotInputs {
    override fun Player.opNpc2(npc: Npc) {
        val actor = this
        with(scope) { actor.opNpc2(npc, controlKey = false) }
    }

    override fun Player.moveGameClick(destination: CoordGrid) {
        val actor = this
        with(scope) { actor.moveGameClick(destination, keyCombination = 0) }
    }

    override fun Player.ifButton(component: ComponentType, op: IfButtonOp) {
        val actor = this
        with(scope) { actor.ifButton(component, comsub = null, op = op) }
    }

    override fun Player.opHeld(slot: Int) {
        val actor = this
        with(scope) { actor.opHeld(slot, op = 1) }
    }

    override fun afterCycle(action: () -> Unit) {
        scope.advance()
        action()
    }
}
