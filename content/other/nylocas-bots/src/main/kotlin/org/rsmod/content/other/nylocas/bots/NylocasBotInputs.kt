package org.rsmod.content.other.nylocas.bots

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid

/** Input timing is the sole difference between live play and the simulation harness. */
interface NylocasBotInputs {
    fun Player.opNpc2(npc: Npc)

    fun Player.moveGameClick(destination: CoordGrid)

    fun Player.ifButton(component: ComponentType, op: IfButtonOp = IfButtonOp.Op1)

    fun Player.opHeld(slot: Int)

    fun afterCycle(action: () -> Unit)

    fun Player.setVarp(type: VarpType, value: Int) = VarPlayerIntMapSetter.set(this, type, value)

    fun Player.setVarBit(type: VarBitType, value: Int) =
        VarPlayerIntMapSetter.set(this, type, value)
}
