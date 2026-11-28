@file:OptIn(org.rsmod.annotations.InternalApi::class, org.rsmod.game.type.util.UncheckedType::class)

package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.game.process.GameCycle
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.skills.magic.utility.death_charge_varbits
import org.rsmod.content.skills.magic.utility.death_charge_varps
import org.rsmod.content.skills.magic.utility.thrall_varbits
import org.rsmod.map.CoordGrid

class NylocasBotUtilitiesTest {
    class Dependencies
    @Inject
    constructor(
        val core: NylocasBotDependencies,
        val handlers: NylocasBotInputHandlers,
        val cycle: GameCycle,
    )

    @ParameterizedTest
    @CsvSource("0,false,false", "1,false,false", "1,true,false", "1,false,true")
    fun `native preparation summons role thrall and real kill restores Death Charge energy`(
        role: Int,
        deferRenewal: Boolean,
        stageAncients: Boolean,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(
            Dependencies::class,
            Modules,
            NpcHitScript::class,
            PlayerHitScript::class,
            Class.forName("org.rsmod.api.combat.scripts.PvNCombatScript").kotlin
                as kotlin.reflect.KClass<out org.rsmod.plugin.scripts.PluginScript>,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as kotlin.reflect.KClass<out org.rsmod.plugin.scripts.PluginScript>,
            *nylocasUtilityScripts(),
        ) { deps ->
            deps.core.registerWeapons()
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4254)])
            val client = NylocasBotClient(deps.handlers)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3296, 4256)], client = client)
            bot.observerUUID = bot.uuid
            for (stat in
                listOf(
                    stats.hitpoints,
                    stats.attack,
                    stats.strength,
                    stats.defence,
                    stats.ranged,
                    stats.magic,
                    stats.prayer,
                )) {
                bot.setBaseLevel(stat, 99)
                bot.setCurrentLevel(stat, 99)
            }
            bot.setVarBit(varbits.spellbook, 2)
            bot.setVarp(varps.sa_energy, 1000)
            bot.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
            val ranger = if (role == 0) bot else player
            val mage = if (role == 1) bot else player
            val controller =
                NylocasBotController(
                    client,
                    deps.core,
                    ranger,
                    mage,
                    room,
                    setOf(role),
                    utilitiesEnabled = true,
                    deferMageThrallRenewal = deferRenewal,
                )
            deps.tick(client)
            var entryReady = false
            repeat(10) {
                if (!entryReady) entryReady = controller.prepareEntryUtilities()
                assertFalse(controller.prepareUtilities())
                deps.tick(client)
            }
            assertTrue(entryReady)
            assertEquals(3, bot.vars[varbits.spellbook])
            assertEquals(0, bot.vars[thrall_varbits.active])
            val cosmicBefore = bot.inv.filterNotNull().sumOf { if (it.id == 564) it.count else 0 }
            bot.telejump(room.normal[CoordGrid(3296, 4254)])
            val origin = bot.coords
            val delayBefore = bot.actionDelay
            assertFalse(controller.prepareUtilities())
            with(client) { bot.moveGameClick(origin.translateZ(-2)) }
            deps.tick(client)
            assertEquals(1, bot.vars[thrall_varbits.active])
            assertNotEquals(origin, bot.coords)
            assertEquals(delayBefore, bot.actionDelay)
            var prepared = false
            repeat(16) {
                if (!prepared) prepared = controller.prepareUtilities()
                deps.tick(client)
            }
            assertTrue(prepared)
            assertEquals(1, bot.vars[thrall_varbits.active])
            assertEquals(2, bot.vars[varbits.spellbook])
            assertEquals(93, bot.stats[stats.prayer])
            assertEquals(
                cosmicBefore - 1,
                bot.inv.filterNotNull().sumOf { if (it.id == 564) it.count else 0 },
            )
            val thrallName =
                if (role == 1) "arceuus_thrall_ghost_greater" else "arceuus_thrall_skeleton_greater"
            assertTrue(deps.core.npcs.any { it.visType.internalName == thrallName })

            // Initial state is spent energy, not a scripted grant; the spell itself restores
            // nothing.
            bot.setVarp(varps.sa_energy, 500)
            val soulBefore = bot.inv.filterNotNull().sumOf { if (it.id == 566) it.count else 0 }
            val utility =
                NylocasBotUtilities(
                    client,
                    deps.core.clock,
                    bot,
                    role,
                    extraDinh25Enabled = true,
                    deferMageThrallRenewal = deferRenewal,
                )
            utility.confirmedAttack(4)
            assertFalse(utility.step(13, 0, 4, false))
            deps.tick(client)
            assertEquals(2, bot.vars[varbits.spellbook])
            utility.confirmedAttack(5)
            if (stageAncients) {
                utility.confirmedMageAttack("12 east scythe")
                assertFalse(utility.step(13, 0, 5, false))
                deps.tick(client)
                assertEquals(2, bot.vars[varbits.spellbook])
                utility.confirmedMageAttack("12 west Dinh")
                utility.confirmedAttack(5)
                repeat(5) { tick ->
                    assertFalse(utility.step(13, tick, 5, false))
                    deps.tick(client)
                }
                assertEquals(2, bot.vars[varbits.spellbook])
                utility.confirmedAttack(5)
                utility.confirmedMageAttack("Deferred east big 13")
                repeat(6) { tick ->
                    val swapped = utility.step(16, tick, 5, false)
                    if (tick == 1) assertTrue(swapped)
                    deps.tick(client)
                }
                assertEquals(1, bot.vars[varbits.spellbook])
                assertEquals(500, bot.vars[varps.sa_energy])
                assertEquals(0, bot.vars[death_charge_varbits.active])
                assertEquals(
                    soulBefore,
                    bot.inv.filterNotNull().sumOf { if (it.id == 566) it.count else 0 },
                )
                return@runInjectedGameTest
            }
            repeat(12) { tick ->
                if (bot.vars[death_charge_varbits.cooldown] == 0)
                    utility.step(25, tick, 5, false)
                deps.tick(client)
            }
            assertEquals(1, bot.vars[death_charge_varbits.active])
            assertEquals(2, bot.vars[death_charge_varps.stacks])
            assertEquals(500, bot.vars[varps.sa_energy])
            assertEquals(2, bot.vars[varbits.spellbook])
            assertTrue(
                bot.inv.filterNotNull().sumOf { if (it.id == 566) it.count else 0 } < soulBefore
            )

            val targetType =
                npcTypeFactory.create {
                    name = "Native utility combat target"
                    hitpoints = 30
                    defence = 1
                    magic = 1
                    op[1] = "Attack"
                }
            val target = spawnNpc(bot.coords.translateZ(-2), targetType)
            var thrallHits = 0
            var realKill = false
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                controller.onHit(this)
                if (npc === target && hit.isThrall && hit.damage > 0) thrallHits++
            }
            eventBus.subscribeUnbound(NpcHitEvents.Kill::class.java) {
                if (npc === target && killer === bot) realKill = true
            }
            random.next = 3
            with(client) { bot.opNpc2(target) }
            repeat(48) { deps.tick(client) }
            assertTrue(thrallHits > 0)
            assertTrue(controller.thrallDamage[role] > 0)
            assertTrue(realKill)
            assertEquals(1, bot.vars[death_charge_varps.stacks])
            assertEquals(650, bot.vars[varps.sa_energy])

            // The first native summon expires on its normal Magic-level duration. A ready
            // attack or hard-packet hold cannot be replaced by a renewal stall.
            repeat(220) { deps.tick(client) }
            assertEquals(0, bot.vars[thrall_varbits.active])
            // Jordan: an expired thrall must never cause an SBS. Full energy isolates
            // that rule from an independently eligible Death Charge swap.
            bot.setVarp(varps.sa_energy, 1000)
            val renewalCosmic = bot.inv.filterNotNull().sumOf { if (it.id == 564) it.count else 0 }
            val renewalPrayer = bot.stats[stats.prayer]
            assertFalse(utility.step(31, 300, 300, false))
            deps.tick(client)
            assertEquals(2, bot.vars[varbits.spellbook])
            repeat(12) { tick ->
                if (bot.vars[thrall_varbits.active] == 0) {
                    utility.step(31, 301 + tick, 301 + tick, false, ordinaryIdle = true)
                }
                deps.tick(client)
            }
            assertEquals(0, bot.vars[thrall_varbits.active])
            assertEquals(2, bot.vars[varbits.spellbook])
            assertEquals(renewalPrayer, bot.stats[stats.prayer])
            assertEquals(
                renewalCosmic,
                bot.inv.filterNotNull().sumOf { if (it.id == 564) it.count else 0 },
            )
        }

    private fun Dependencies.tick(client: NylocasBotClient) {
        cycle.tick()
        for (member in core.players) (member.client as? CaptureClient)?.clearIncoming()
        client.finishCycle()
    }

    private object Modules : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
            install(MagicSpellModule())
            install(WeaponModule())
            install(SpecialAttackModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(SpellAttackRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }
}
