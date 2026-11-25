package org.rsmod.content.other.nylocas.bots

import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid

/** A shared duo controller queues each action on the receiving bot's own client. */
internal class NylocasBotGroupInputs(private val clients: Map<Player, NylocasBotClient>) :
    NylocasBotInputs {
    override fun Player.opNpc2(npc: Npc) {
        with(clients.getValue(this)) { this@opNpc2.opNpc2(npc) }
    }

    override fun Player.moveGameClick(destination: CoordGrid) {
        with(clients.getValue(this)) { this@moveGameClick.moveGameClick(destination) }
    }

    override fun Player.ifButton(component: ComponentType, op: IfButtonOp) {
        with(clients.getValue(this)) { this@ifButton.ifButton(component, op) }
    }

    override fun Player.opHeld(slot: Int) {
        with(clients.getValue(this)) { this@opHeld.opHeld(slot) }
    }

    override fun afterCycle(action: () -> Unit) {
        clients.values.first().afterCycle(action)
    }
}
