@file:OptIn(org.rsmod.game.type.util.UncheckedType::class)

package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameCycle
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.nylocas_npcs
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.other.consumables.ConsumablesScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

class NylocasBotSuppliesTest {
    class Dependencies
    @Inject
    constructor(
        val core: NylocasBotDependencies,
        val handlers: NylocasBotInputHandlers,
        val cycle: GameCycle,
    )

    @Test
    fun GameTestState.`ranger switches complete melee and void sets with finite utility supplies`() =
        runInjectedGameTest(Dependencies::class, Modules, HeldOpScript::class) { deps ->
            val room = createRegion(NylocasRoom.template)
            val client = NylocasBotClient(deps.handlers)
            val ranger = registerPlayer(coords = room.normal[CoordGrid(3295, 4248)], client = client)
            prepare(ranger)
            val boss = spawnNpc(room.normal[CoordGrid(3296, 4248)], npcTypes[nylocas_npcs.boss_melee])
            val controller = NylocasBotController(client, deps.core, ranger, player, room, setOf(0), utilitiesEnabled = true)
            val shared = setOf(31097, objs.lightbearer.id, objs.dragon_arrow.id)
            val void = shared + setOf(11664, 28955, 19547, 13072, 13073, 8842)
            val melee = shared + setOf(26382, 21295, 24780, 30753, 30756, 22981)
            fun worn() = ranger.worn.filterNotNull().map { it.id }.toSet()

            assertEquals(void + 20997, worn())
            assertEquals(28, ranger.inv.occupiedSpace())
            controller.step(0)
            assertEquals(melee + 29084, worn())
            boss.transmog(npcTypes[nylocas_npcs.boss_magic], Int.MAX_VALUE)
            controller.step(1)
            assertEquals(void + 31113, worn())
            boss.transmog(npcTypes[nylocas_npcs.boss_ranged], Int.MAX_VALUE)
            controller.step(2)
            assertEquals(void + 20997, worn())
            assertEquals(1, ranger.inv.count { it?.id == 13652 })
            assertEquals(5, ranger.inv.count { it?.id == 391 })
            assertEquals(4, ranger.inv.count { it?.id == 2434 })
        }

    @ParameterizedTest
    @ValueSource(ints = [0, 1])
    fun `controller consumes finite food with native healing cooldown and attack delay`(
        role: Int,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(
            Dependencies::class,
            Modules,
            ConsumablesScript::class,
            HeldOpScript::class,
        ) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4254)])
            player.inv[0] = InvObj(objs.coins, 123)
            val humanInventory = player.inv.objs.toList()
            val humanWorn = player.worn.objs.toList()
            val client = NylocasBotClient(deps.handlers)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3296, 4254)], client = client)
            prepare(bot)
            bot.setCurrentLevel(stats.hitpoints, 60)
            deps.tick()
            val ranger = if (role == 0) bot else player
            val mage = if (role == 1) bot else player
            val controller =
                NylocasBotController(client, deps.core, ranger, mage, room, setOf(role))
            assertEquals(5, bot.inv.count { it?.id == 391 })
            bot.actionDelay = deps.core.clock.cycle + 2
            val beforeDelay = bot.actionDelay
            controller.step(0)
            deps.tick()
            client.finishCycle()
            assertEquals(82, bot.hitpoints)
            assertEquals(4, bot.inv.count { it?.id == 391 })
            assertEquals(beforeDelay + 3, bot.actionDelay)
            bot.setCurrentLevel(stats.hitpoints, 60)
            for (tick in 1..2) {
                controller.step(tick)
                deps.tick()
                client.finishCycle()
            }
            assertEquals(60, bot.hitpoints)
            assertEquals(4, bot.inv.count { it?.id == 391 })
            controller.step(3)
            deps.tick()
            client.finishCycle()
            assertEquals(82, bot.hitpoints)
            assertEquals(3, bot.inv.count { it?.id == 391 })
            for (slot in bot.inv.indices) if (bot.inv[slot]?.id == 391) bot.inv[slot] = null
            bot.setCurrentLevel(stats.hitpoints, 10)
            repeat(5) { tick ->
                controller.step(tick + 4)
                deps.tick()
                client.finishCycle()
            }
            assertEquals(10, bot.hitpoints)
            assertEquals(0, bot.inv.count { it?.id == 391 })
            assertEquals(humanInventory, player.inv.objs.toList())
            assertEquals(humanWorn, player.worn.objs.toList())
        }

    @ParameterizedTest
    @CsvSource(
        "58,0,3,true", "58,4,3,false", "55,0,4,true", "59,5,4,false",
        "65,0,5,true", "65,10,5,true", "65,11,5,false",
        "59,4,5,true", "59,5,5,false", "55,0,5,true", "54,0,5,false", "65,0,6,false",
    )
    fun `South30 food deferral protects the west to south route with sufficient HP`(
        hitpoints: Int,
        incomingDamage: Int,
        tick: Int,
        defer: Boolean,
        state: GameTestState,
    ) = state.runInjectedGameTest(
        Dependencies::class,
        Modules,
        ConsumablesScript::class,
        HeldOpScript::class,
    ) { deps ->
        val region = createRegion(NylocasRoom.template)
        player.telejump(region.normal[CoordGrid(3295, 4254)])
        val client = NylocasBotClient(deps.handlers)
        val setup = if (tick < 5) CoordGrid(3291, 4248) else CoordGrid(3295, 4244)
        val ranger = registerPlayer(coords = region.normal[setup], client = client)
        prepare(ranger)
        ranger.setVarBit(tob_varbits.progress_value, 30)
        deps.tick()
        val original = spawnNpc(
            region.normal[CoordGrid(3296, 4233)], npcTypes[nylocas_npcs.small_melee],
        ) {
            baseHitpointsLvl = 8
            this.hitpoints = 8
        }
        val west = if (tick == 3) spawnNpc(
            region.normal[CoordGrid(3281, 4248)], npcTypes[nylocas_npcs.big_ranged],
        ) else null
        val foodRequests = mutableListOf<Int>()
        val chinRequests = mutableListOf<Npc>()
        val inputs = object : NylocasBotInputs by client {
            override fun Player.opHeld(slot: Int) {
                if (inv[slot]?.id == 391) foodRequests.add(slot)
            }

            override fun Player.opNpc2(npc: Npc) {
                if (worn[3]?.id == objs.black_chinchompa.id) chinRequests.add(npc)
            }
        }
        val controller = NylocasBotController(inputs, deps.core, ranger, player, region, setOf(0))
        controller.step(0)
        west?.telejump(region.normal[CoordGrid(3284, 4248)])
        ranger.telejump(region.normal[setup])
        original.telejump(region.normal[CoordGrid(3296, 4233 + tick)])
        if (tick >= 5) original.transmog(npcTypes[nylocas_npcs.small_ranged], Int.MAX_VALUE)
        ranger.setCurrentLevel(stats.hitpoints, hitpoints)
        ranger.actionDelay = deps.core.clock.cycle
        if (incomingDamage > 0) {
            val hit = ranger.queueHit(delay = maxOf(1, 6 - tick), type = HitType.Typeless, damage = incomingDamage)
            assertEquals(incomingDamage, hit.damage)
        }
        controller.step(tick)
        assertEquals(if (defer) 0 else 1, foodRequests.size)
        if (tick == 5) assertEquals(listOf(original), chinRequests)
        if (defer) {
            controller.step(6)
            assertEquals(1, foodRequests.size)
        }
        assertEquals(hitpoints, ranger.hitpoints)
        assertEquals(5, ranger.inv.count { it?.id == 391 })
    }

    @Test
    fun GameTestState.`queued prayer restore consumes one actual dose through held bridge`() =
        runInjectedGameTest(
            Dependencies::class,
            Modules,
            ConsumablesScript::class,
            HeldOpScript::class,
        ) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4254)])
            val client = NylocasBotClient(deps.handlers)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3296, 4254)], client = client)
            prepare(bot)
            bot.setCurrentLevel(stats.prayer, 20)
            deps.tick()
            val controller = NylocasBotController(client, deps.core, player, bot, room, setOf(1))
            controller.step(0)
            deps.tick()
            client.finishCycle()
            assertEquals(51, bot.prayerLvl)
            assertEquals(1, bot.inv.count { it?.id == 139 })
            assertEquals(3, bot.inv.count { it?.id == 2434 })
        }

    @Test
    fun GameTestState.`250 HP benchmark gets no food and cannot acquire food after damage`() =
        runInjectedGameTest(
            Dependencies::class,
            Modules,
            ConsumablesScript::class,
            HeldOpScript::class,
        ) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4254)])
            val client = NylocasBotClient(deps.handlers)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3296, 4254)], client = client)
            prepare(bot)
            bot.setCurrentLevel(stats.hitpoints, 250)
            val controller = NylocasBotController(client, deps.core, player, bot, room, setOf(1))
            assertEquals(0, bot.inv.count { it?.id == 391 })
            bot.setCurrentLevel(stats.hitpoints, 60)
            controller.step(0)
            deps.tick()
            client.finishCycle()
            assertEquals(0, bot.inv.count { it?.id == 391 })
            assertEquals(60, bot.hitpoints)
        }

    private fun org.rsmod.api.testing.scope.GameTestScope.prepare(player: Player) {
        for (stat in
            listOf(
                stats.hitpoints,
                stats.attack,
                stats.strength,
                stats.defence,
                stats.ranged,
                stats.magic,
                stats.prayer,
                stats.agility,
            )) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
    }

    private fun Dependencies.tick() {
        cycle.tick()
        for (player in core.players) (player.client as? CaptureClient)?.clearIncoming()
    }

    private object Modules : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
            install(MagicSpellModule())
            install(WeaponModule())
            install(SpecialAttackModule())
            bind(SpellAttackRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }
}
