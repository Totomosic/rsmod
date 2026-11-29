package org.rsmod.api.death

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varns
import org.rsmod.api.config.refs.varps
import org.rsmod.api.drop.table.NpcDropTables
import org.rsmod.api.freeze.clearFreeze
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.ironman.isIronman
import org.rsmod.api.player.output.soundSynth
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.player.vars.typeNpcUidVarp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcUid
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid

@Singleton
public class NpcDeath
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val seqTypes: SeqTypeList,
    private val players: PlayerList,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val dropTables: NpcDropTables,
    private val random: GameRandom,
) {
    public suspend fun deathNoDrops(
        access: StandardNpcAccess,
        animation: SeqType = access.param(params.death_anim),
        animationTicks: Int = seqTypes[animation].tickDuration,
        delayIfMoving: Boolean = true,
        finishMovement: Boolean = false,
    ) {
        access.death(
            npcRepo,
            seqTypes,
            players,
            animation,
            animationTicks,
            delayIfMoving,
            finishMovement,
        )
    }

    public suspend fun deathWithDrops(
        access: StandardNpcAccess,
        dropCoords: CoordGrid = access.coords,
    ) {
        access.death(npcRepo, seqTypes, players)
        access.npc.spawnDeathDrops(dropCoords)
    }

    private fun Npc.spawnDeathDrops(dropCoords: CoordGrid) {
        val hero = findHero(players) ?: return
        if (hero.isIronman && heroPoints.toMutableList().any { it.uuid != hero.uuid }) {
            // Ironmen get no loot whatsoever if another player has attacked the npc.
            return
        }
        val duration = hero.lootDropDuration ?: constants.lootdrop_duration

        val table = dropTables[type]
        if (table == null) {
            // TODO: Remove fallback once every npc has its drop table defined.
            objRepo.add(objs.bones, dropCoords, duration, hero)
            return
        }

        for ((obj, count) in dropTables.roll(table, random)) {
            if (objTypes[obj].stackable) {
                objRepo.add(obj, dropCoords, duration, hero, count)
                continue
            }
            repeat(count) { objRepo.add(obj, dropCoords, duration, hero) }
        }
    }

    // Note: We may be able to have `Npc` as the arg instead of `StandardNpcAccess`, however we
    // will need to wait and see how [spawnDeathDrops] ends up once it handles everything it needs
    // to.
    public fun spawnDrops(access: StandardNpcAccess, dropCoords: CoordGrid = access.coords) {
        access.npc.spawnDeathDrops(dropCoords)
    }
}

private var Player.lastCombat: Int by intVarp(varps.lastcombat)
private var Player.aggressiveNpc: NpcUid? by typeNpcUidVarp(varps.aggressive_npc)
private var Npc.aggressivePlayer by typePlayerUidVarn(varns.aggressive_player)

/**
 * Handles the death sequence of this [StandardNpcAccess.npc], including clearing interactions and
 * removing (or hiding, if it respawns) the npc from the world.
 *
 * **Notes:**
 * - This is **not** the way to "kill" a npc. This "death sequence" occurs after the npc has already
 *   been deemed dead and its death queue is being processed.
 * - To queue a npc's death, use [StandardNpcAccess.queueDeath] or [org.rsmod.api.npc.queueDeath]
 *   instead.
 * - This function **does not** spawn any drop table objs for the npc.
 * - Drop table spawns are handled via [NpcDeath.deathWithDrops], which is **automatically called**
 *   for queued deaths by default. However, if you override death queues for specific npc types
 *   (`onNpcQueue(npc_type, queues.death)`), you must explicitly handle drop spawns in the script by
 *   injecting `NpcDeath` and calling either [NpcDeath.deathWithDrops] or [NpcDeath.spawnDrops].
 */
public suspend fun StandardNpcAccess.death(
    npcRepo: NpcRepository,
    seqTypes: SeqTypeList,
    players: PlayerList,
    animation: SeqType = param(params.death_anim),
    animationTicks: Int = seqTypes[animation].tickDuration,
    delayIfMoving: Boolean = true,
    finishMovement: Boolean = false,
) {
    require(animationTicks > 0) { "Death animation duration must be positive: $animationTicks" }
    npc.deathState?.sequenceStarted = true
    hideAllOps()
    if (finishMovement && delayIfMoving && npc.hasMovedPreviousCycle) {
        val state = checkNotNull(npc.deathState) { "Finishing movement requires a queued death" }
        state.finishingMovement = true
        try {
            arriveDelay()
        } finally {
            state.finishingMovement = false
        }
    }
    walk(coords)
    noneMode()
    if (delayIfMoving && !finishMovement) arriveDelay()

    val aggressivePlayer = npc.aggressivePlayer
    if (aggressivePlayer != null) {
        val player = aggressivePlayer.resolve(players)

        val deathSound = paramOrNull(params.death_sound)
        if (deathSound != null && player != null) {
            player.soundSynth(deathSound)
        }

        // TODO(combat): Should we assert that npc.uid will always match player.aggressiveNpc at
        // this point?

        if (player != null && player.aggressiveNpc == npc.uid) {
            player.lastCombat = 0
        }
    }

    val death = npc.deathState
    if (death != null) {
        val wait = death.earliestRemovalCycle - animationTicks - mapClock
        if (wait > 0) delay(wait)
        death.animationStarted = true
    }
    anim(animation)
    delay(animationTicks)

    npc.deathState = null
    npc.clearFreeze()

    if (npc.respawns) {
        npcRepo.despawn(npc, npc.type.respawnRate)
        return
    }

    npcRepo.del(npc, Int.MAX_VALUE)
}
