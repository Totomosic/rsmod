package org.rsmod.content.other.nylocas.bots

import java.util.Collections
import java.util.IdentityHashMap
import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.output.mes
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.region.Region

/** Observes native flights before network flush; never changes damage, queues, or NPC lifetime. */
internal class NylocasBotDeathIndicators(private val session: Long) {
    private val reported = Collections.newSetFromMap(IdentityHashMap<Hit, Boolean>())
    private val births = IdentityHashMap<Npc, Long>()
    private var nextBirth = 0L
    private var sequence = 0L

    fun publish(
        host: Player,
        bots: Set<Player>,
        region: Region,
        npcs: NpcList,
        players: PlayerList,
        regions: RegionRegistry,
    ) {
        val pending = Collections.newSetFromMap(IdentityHashMap<Hit, Boolean>())
        val live = Collections.newSetFromMap(IdentityHashMap<Npc, Boolean>())
        for (npc in npcs) {
            // Small/big normal-mode nylos only. Boss form changes invalidate damage predictions.
            if (npc.visType.id !in 8342..8353 || npc.hitpoints <= 0) continue
            if (regions[npc.coords]?.uid != region.uid) continue
            live.add(npc)
            val birth = births.getOrPut(npc) { ++nextBirth }
            val queue = npc.queueList.iterator() ?: continue
            try {
                while (queue.hasNext()) {
                    val hit = queue.next().args as? Hit ?: continue
                    if (!hit.isFromPlayer || hit.isThrall || hit.type != HitType.Ranged) continue
                    if (hit.damage <= 0 || hit.resolvePlayerSource(players) !in bots) continue
                    pending.add(hit)
                    if (!reported.add(hit)) continue
                    host.mes(
                        "localscape:nylohit:$session:${++sequence}:$birth:${npc.slotId}:" +
                            "${npc.visType.id}:${npc.coords.x}:${npc.coords.z}:${hit.damage}",
                        ChatType.Console,
                    )
                }
            } finally {
                queue.cleanUp()
            }
        }
        reported.retainAll(pending)
        births.keys.retainAll(live)
    }
}
