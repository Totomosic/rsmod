package org.rsmod.api.game.process.npc

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.movement.MoveRestrict
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.map.CoordGrid

class NpcQueueProcessorTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `ordinary NPC deaths still stop movement before the arrival delay`(
        extraHit: Boolean,
        state: GameTestState,
    ) =
        state.runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            npc.moveRestrict = MoveRestrict.Normal
            npc.defaultMoveSpeed = MoveSpeed.Walk
            npc.setHunt(0)
            npc.aiTimer(0)
            for (x in 0..12) allocZoneCollision(npc.coords.translateX(x))
            player.placeAt(npc.coords.translateZ(1))
            advance(ticks = 2)
            npc.walk(npc.coords.translateX(10))
            advance()
            assertTrue(npc.hasMovedThisCycle)
            val beforeImpact = npc.coords
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)
            if (extraHit) npc.queueHit(player, delay = 1, HitType.Melee, damage = 1)
            advanceUntil(predicate = { !npc.isSlotAssigned }, timeoutTicks = 15)
            assertEquals(beforeImpact.translateX(if (extraHit) 0 else 1), npc.coords)
        }

    @Test
    fun GameTestState.`no death queue speed-up if last hit kills npc`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))

            npc.queueCombatRetaliate(player, delay = 1)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 5)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)

            // Though the npc has 0 hitpoints in this upcoming cycle, the death script is queued for
            // the cycle after it. This means the npc is not yet delayed from the death sequence.
            advance(ticks = 1)
            check(npc.hitpoints == 0)
            assertFalse(npc.isDelayed)

            // The death sequence will be invoked during this cycle; the npc should be delayed.
            advance(ticks = 1)
            assertTrue(npc.isDelayed)

            advanceUntil(npc::isNotDelayed)
            assertEquals(NpcMode.None, npc.mode)
            assertFalse(npc.isSlotAssigned)
        }

    @Test
    fun GameTestState.`trigger death queue speed-up if first hit kills npc`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))

            npc.queueCombatRetaliate(player, delay = 1)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 5)

            // On the next cycle (advance by 1), both hits (7 and 5 damage) are processed.
            // The 7 damage hit reduces the npc's hitpoints to 0 and queues the death sequence.
            // The second positive hit is clamped to zero after the player kill. This explicitly
            // permits the death queue to run in the lethal tick.
            advance(ticks = 1)
            check(npc.hitpoints == 0)
            check(!npc.hasMovedPreviousCycle)

            // The death queue script was triggered, so the npc should now be delayed.
            assertTrue(npc.isDelayed)
            assertEquals(NpcMode.None, npc.mode)
        }

    @Test
    fun GameTestState.`a future hit does not trigger death queue speed-up`() =
        runGameTest(NpcHitScript::class, NpcDeathScript::class) {
            val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), man)
            player.placeAt(npc.coords.translateZ(1))
            npc.queueHit(player, delay = 1, HitType.Melee, damage = 7)
            npc.queueHit(player, delay = 20, HitType.Melee, damage = 5)
            advance()
            assertEquals(0, npc.hitpoints)
            assertFalse(npc.isDelayed)
            advance()
            assertTrue(npc.isDelayed)
            advanceUntil(predicate = { !npc.isSlotAssigned }, timeoutTicks = 15)
        }

    private companion object {
        private val man =
            npcTypeFactory.create {
                name = "Man"
                op[1] = "Attack"
                size = 1
                hitpoints = 7
                defaultMode = NpcMode.None
            }
    }
}
