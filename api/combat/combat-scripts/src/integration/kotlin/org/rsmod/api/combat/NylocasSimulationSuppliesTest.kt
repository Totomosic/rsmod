package org.rsmod.api.combat

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.consumables.configs.consumable_objs
import org.rsmod.game.inv.InvObj

/**
 * Regression at the simulation script-list seam: a loaded consumable alone cannot receive clicks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NylocasSimulationSuppliesTest {
    @Test
    fun GameTestState.`live world profile keeps the same native boosts after a drain`() =
        runGameTest(*nylocasWorldScripts(serverBoosts = true)) {
            for (stat in
                listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            advance()
            assertEquals(112, player.stat(stats.magic))
            assertEquals(118, player.stat(stats.attack))
            player.setCurrentLevel(stats.magic, 0)
            advance()
            assertEquals(112, player.stat(stats.magic))
            advance(105)
            assertEquals(112, player.stat(stats.magic))
            assertEquals(118, player.stat(stats.attack))
        }

    @Test
    fun GameTestState.`simulation supply scripts restore prayer and consume an actual dose`() =
        runGameTest(*nylocasSupplyScripts()) {
            player.stats[stats.prayer] = 99
            player.setCurrentLevel(stats.prayer, 20)
            player.inv[0] = InvObj(consumable_objs.prayer_potion4, 1)
            advance()
            player.opHeld(0)
            advance()
            assertEquals(51, player.prayerLvl)
            assertEquals(consumable_objs.prayer_potion3.id, player.inv[0]?.id)
        }

    @Test
    fun GameTestState.`simulation prep scripts produce their stated native combat boosts`() =
        runGameTest(*nylocasSupplyScripts()) {
            val cases =
                listOf(
                    Triple(consumable_objs.super_attack4, stats.attack, 118),
                    Triple(consumable_objs.super_strength4, stats.strength, 118),
                    Triple(consumable_objs.super_defence4, stats.defence, 118),
                    Triple(consumable_objs.ranging_potion4, stats.ranged, 112),
                    Triple(consumable_objs.magic_potion4, stats.magic, 103),
                )
            advance()
            for ((potion, stat, expected) in cases) {
                player.stats[stat] = 99
                player.inv[0] = InvObj(potion, 1)
                player.opHeld(0)
                advance(3)
                assertTrue(player.inv[0]?.id != potion.id)
                assertEquals(expected, player.stat(stat))
            }
        }
}
