package org.rsmod.content.other.nylocas.bots

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.buttons.If3Button
import net.rsprot.protocol.game.incoming.misc.user.MoveGameClick
import net.rsprot.protocol.game.incoming.npcs.OpNpc
import net.rsprot.protocol.util.CombinedId
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.net.rsprot.handlers.If3ButtonHandler
import org.rsmod.api.net.rsprot.handlers.MoveGameClickHandler
import org.rsmod.api.net.rsprot.handlers.OpNpcHandler
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.events.EventBus
import org.rsmod.game.client.Client
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.map.CoordGrid

class NylocasBotInputHandlers
@Inject
constructor(
    val npc: OpNpcHandler,
    val move: MoveGameClickHandler,
    val button: If3ButtonHandler,
    val eventBus: EventBus,
)

/** Runs queued normal packet handlers only when the engine reads this player's input. */
class NylocasBotClient(private val handlers: NylocasBotInputHandlers) :
    Client<Any, Any>, NylocasBotInputs {
    private val input = ArrayDeque<(Player) -> Unit>()
    private val completed = ArrayDeque<() -> Unit>()

    override fun write(message: Any) {}

    override fun flush() {}

    override fun flushHighPriority() {}

    override fun unregister(service: Any, player: Player) {}

    override fun close() {
        input.clear()
        completed.clear()
    }

    override fun read(player: Player) {
        while (input.isNotEmpty()) input.removeFirst()(player)
    }

    override fun Player.opNpc2(npc: Npc) {
        val expected = this
        val nativeId = npc.visType.id
        input.add {
            if (
                it === expected &&
                    npc.isSlotAssigned &&
                    npc.visType.id == nativeId &&
                    npc.hitpoints > 0
            ) {
                handlers.npc.handle(it, OpNpc(npc.slotId, false, op = 2))
            }
        }
    }

    override fun Player.moveGameClick(destination: CoordGrid) {
        input.add { handlers.move.handle(it, MoveGameClick(destination.x, destination.z, 0)) }
    }

    override fun Player.ifButton(component: ComponentType, op: IfButtonOp) {
        val id = CombinedId(component.interfaceId, component.component)
        input.add { handlers.button.handle(it, If3Button(id, -1, obj = -1, op = op.slot)) }
    }

    override fun Player.opHeld(slot: Int) {
        val obj = inv[slot] ?: return
        if (!ui.containsOverlay(interfaces.inventory)) {
            ifOpenOverlay(interfaces.inventory, components.toplevel_target_side3, handlers.eventBus)
        }
        ifSetEvents(
            components.inv_items,
            inv.indices,
            IfEvent.Op2,
            IfEvent.Op3,
            IfEvent.Op4,
            IfEvent.Op6,
            IfEvent.Op7,
        )
        val id = CombinedId(components.inv_items.interfaceId, components.inv_items.component)
        input.add { handlers.button.handle(it, If3Button(id, slot, obj.id, 2)) }
    }

    override fun afterCycle(action: () -> Unit) {
        completed.add(action)
    }

    fun finishCycle() {
        while (completed.isNotEmpty()) completed.removeFirst()()
    }
}
