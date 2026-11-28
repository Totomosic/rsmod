@file:OptIn(org.rsmod.annotations.InternalApi::class, org.rsmod.game.type.util.UncheckedType::class)

package org.rsmod.api.combat

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.scripts.PvNCombatScript
import org.rsmod.api.combat.scripts.misc.DinhsBulwarkScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.spells.autocast.scripts.AutocastScript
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
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.NyloMaxHit
import org.rsmod.content.areas.dungeons.nylocas.NylocasDeaths
import org.rsmod.content.areas.dungeons.nylocas.NylocasEncounter
import org.rsmod.content.areas.dungeons.nylocas.NylocasPillars
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaidOptions
import org.rsmod.content.areas.dungeons.nylocas.nylocas_locs
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.content.other.consumables.configs.consumable_objs
import org.rsmod.content.other.nylocas.bots.nylocasUtilityScripts
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey
import org.rsmod.plugin.scripts.PluginScript

/** Explicit offline batch job hosted by the real, unpaced game-cycle harness. */
@EnabledIfSystemProperty(named = "nylo.simulation", matches = "true")
class NylocasSimulationTest {
    @Test
    fun runTrials(state: GameTestState) {
        val strategy = System.getProperty("nylo.strategy", "1").toInt()
        require(strategy in 1..2)
        val trials = System.getProperty("nylo.trials", "100").toInt()
        val seed = System.getProperty("nylo.seed", "1").toLong()
        val maxTicks = System.getProperty("nylo.maxTicks", "2000").toInt()
        val startingHitpoints = System.getProperty("nylo.hitpoints", "250").toInt()
        val utilitiesEnabled = java.lang.Boolean.getBoolean("nylo.utilities")
        val serverBoosts = java.lang.Boolean.getBoolean("nylo.serverBoosts")
        require(trials > 0 && maxTicks > 0)
        require(startingHitpoints == 99 || startingHitpoints == 250)
        val output = Path.of(System.getProperty("nylo.output", "build/nylo-trials.csv"))
        output.toAbsolutePath().parent.let(Files::createDirectories)
        Files.newBufferedWriter(output).use { writer ->
            writer.appendLine(
                "trial,seed,status,ticks,ranger_attacks,mage_attacks,ranger_idle_ticks,mage_idle_ticks,ranger_ready_idle_ticks,mage_ready_idle_ticks,same_tick_double_ups,overlapping_primary_flights,shared_targets,positive_damage_rolls,ranger_thrall_impacts,mage_thrall_impacts,ranger_thrall_damage,mage_thrall_damage,pre_cap_stalls,post_cap_stalls,pre_29_stalls,wave_29_stalls,stalls_by_last_spawned_wave,ranger_final_hp,mage_final_hp,ranger_final_energy,mage_final_energy,ranger_food_remaining,mage_food_remaining,ranger_final_magic,mage_final_magic,wall_seconds,strategy"
            )
            repeat(trials) { trial ->
                val started = System.nanoTime()
                state.runInjectedGameTest(
                    NylocasSimulationDependencies::class,
                    SimulationModule,
                    NylocasEncounter::class,
                    NylocasDeaths::class,
                    NylocasPillars::class,
                    TheatreRaid::class,
                    NpcHitScript::class,
                    PlayerHitScript::class,
                    PvNCombatScript::class,
                    DinhsBulwarkScript::class,
                    WeaponAttackStylesScript::class,
                    WeaponAttackTypesScript::class,
                    PrayerTabScript::class,
                    PrayerDrainScript::class,
                    *nylocasSupplyScripts(),
                    *nylocasWorldScripts(serverBoosts),
                    *(if (utilitiesEnabled) nylocasUtilityScripts() else emptyArray()),
                    AutocastScript::class,
                    script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                    script("org.rsmod.api.specials.scripts.SpecialEnergyScript"),
                    ComboRuneScript::class,
                    CompactRuneScript::class,
                    FakeRuneScript::class,
                    StaffSubstituteScript::class,
                    RuneSubstituteScript::class,
                    UnlimitedRuneScript::class,
                    coreRandom = DefaultGameRandom(seed + trial),
                ) { deps ->
                    random.reseed(seed + trial)
                    deps.shuffled.reseed(seed + trial)
                    deps.registerWeapons()
                    copyMapLocs(state, MapSquareKey.from(NylocasRoom.arena), level = 0)
                    val sourceBarrier = placeMapLoc(CoordGrid(3295, 4255), nylocas_locs.barrier)
                    val eastSource = placeMapLoc(CoordGrid(3296, 4255), nylocas_locs.barrier)
                    val room = createRegion(NylocasRoom.template)
                    val barrier = sourceBarrier.copy(coords = room.normal[sourceBarrier.coords])
                    val eastBarrier = eastSource.copy(coords = room.normal[eastSource.coords])
                    player.telejump(room.normal[CoordGrid(3295, 4256)])
                    val magePlayer = registerPlayer(coords = room.normal[CoordGrid(3296, 4256)])
                    for ((index, member) in listOf(player, magePlayer).withIndex()) {
                        member.observerUUID = index.toLong() + 1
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
                            member.setBaseLevel(stat, 99)
                            member.setCurrentLevel(stat, 99)
                        }
                        member.runEnergy = constants.run_max_energy
                        member.enableRun()
                        member.ifOpenOverlay(
                            interfaces.prayerbook,
                            components.toplevel_target_side5,
                        )
                        for (prayer in deps.prayers.prayerList) prayer.unlocked?.let {
                            member.setVarBit(it, prayer.unlockState)
                        }
                        member.setVarBit(varbits.prayer_drain_resistance, 60)
                        for (slot in 3..6) member.inv[slot] = InvObj(2434, 1)
                        member.setVarp(varps.sa_energy, 1000)
                        member.setVarBit(
                            varbits.spellbook,
                            if (utilitiesEnabled) Spellbook.Lunars.varValue
                            else Spellbook.Ancients.varValue,
                        )
                        if (utilitiesEnabled)
                            member.ifOpenOverlay(
                                interfaces.magic_spellbook,
                                components.toplevel_target_side6,
                            )
                        member.inv[0] = InvObj(objs.water_rune, 100000)
                        member.inv[1] = InvObj(objs.death_rune, 100000)
                        member.inv[2] = InvObj(objs.blood_rune, 100000)
                    }
                    if (java.lang.Boolean.getBoolean("nylo.prepot")) {
                        advance() // Login protection must finish before the first native item
                        // click.
                        // Prep outside the timed room using the same held-item handlers as players.
                        val potions =
                            listOf(
                                consumable_objs.super_attack4,
                                consumable_objs.super_strength4,
                                consumable_objs.super_defence4,
                                consumable_objs.ranging_potion4,
                                consumable_objs.magic_potion4,
                            )
                        for ((index, potion) in potions.withIndex()) {
                            for (member in listOf(player, magePlayer)) {
                                member.inv[7 + index] = InvObj(potion, 1)
                                member.opHeld(7 + index)
                            }
                            advance(3)
                            for (member in listOf(player, magePlayer)) {
                                check(member.inv[7 + index]?.id != potion.id) {
                                    "Pre-room potion was not consumed"
                                }
                            }
                        }
                        for (member in listOf(player, magePlayer)) {
                            check(
                                member.stats[stats.attack] == 118 &&
                                    member.stats[stats.strength] == 118 &&
                                    member.stats[stats.defence] == 118 &&
                                    member.stats[stats.ranged] == 112 &&
                                    member.stats[stats.magic] == if (serverBoosts) 112 else 103
                            ) {
                                "Pre-room stats do not match the selected native profile"
                            }
                        }
                    }
                    advance()
                    registerNylocasSimulationMultiway(deps.areas)
                    deps.raid.start(
                        player,
                        TheatreRaidOptions(
                            startingHitpoints250 = startingHitpoints == 250,
                            nyloMaxHit =
                                if (java.lang.Boolean.getBoolean("nylo.maxHitDiagnostic"))
                                    NyloMaxHit.AllWeapons
                                else NyloMaxHit.Off,
                        ),
                    )
                    if (utilitiesEnabled) {
                        val summons = mutableSetOf<String>()
                        val expected =
                            setOf("arceuus_thrall_ghost_greater", "arceuus_thrall_skeleton_greater")
                        eventBus.subscribeUnbound(GameLifecycle.LateCycle::class.java) {
                            if (summons.size < expected.size)
                                for (npc in deps.npcs) {
                                    val name = npc.visType.internalName ?: continue
                                    if (name !in expected || name in summons) continue
                                    val tile = deps.regions.normalizeCoords(npc.coords)
                                    check(
                                        deps.regions[npc.coords]?.uid == room.uid &&
                                            tile.level == 0 &&
                                            tile.x in 3289..3302 &&
                                            tile.z in 4242..4254
                                    ) {
                                        "Initial $name was summoned outside the arena at $tile"
                                    }
                                    summons.add(name)
                                }
                        }
                    }
                    val provisionedAgents =
                        if (utilitiesEnabled) {
                            NylocasServerAgents(this, deps, player, magePlayer, room, strategy).also { agents
                                ->
                                var preparationTicks = 0
                                while (
                                    !agents.prepareEntryUtilities() && preparationTicks++ < 40
                                ) advance()
                                check(agents.prepareEntryUtilities()) {
                                    "Native pre-entry Spellbook Swap failed"
                                }
                            }
                        } else null
                    player.opLoc1(barrier)
                    magePlayer.opLoc1(eastBarrier)
                    advance()
                    check(player.ui.containsModal(interfaces.chatmenu)) {
                        "Entry dialogue did not open"
                    }
                    player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
                    advance()
                    check(deps.regions.normalizeCoords(player.coords).z == 4254) {
                        "Ranger did not enter"
                    }
                    check(deps.regions.normalizeCoords(magePlayer.coords).z == 4254) {
                        "Mage did not enter"
                    }
                    val agents =
                        provisionedAgents
                            ?: NylocasServerAgents(this, deps, player, magePlayer, room, strategy)
                    val stalls = NylocasSimulationStalls()
                    eventBus.subscribeUnbound(GameLifecycle.EndCycle::class.java) {
                        client.filterIsInstance<MessageGame>().forEach {
                            stalls.observe(it.message)
                        }
                    }
                    var tick = 0
                    val firstAgentCycle = deps.clock.cycle
                    var status = "timeout"
                    while (tick < maxTicks) {
                        if (deps.npcs.any { it.visType.id in 8354..8357 }) {
                            status = "completed"
                            break
                        }
                        if (player.hitpoints <= 0 || magePlayer.hitpoints <= 0) {
                            status = "death"
                            break
                        }
                        agents.step(tick)
                        tick++
                    }
                    check(deps.clock.cycle - firstAgentCycle == tick) {
                        "Every agent preparation/combat cycle must count toward room time"
                    }
                    if (deps.npcs.any { it.visType.id in 8354..8357 }) status = "completed"
                    else if (player.hitpoints <= 0 || magePlayer.hitpoints <= 0) status = "death"
                    val elapsed = (System.nanoTime() - started) / 1e9
                    writer.appendLine(
                        listOf(
                                trial,
                                seed + trial,
                                status,
                                tick,
                                agents.attacks[0],
                                agents.attacks[1],
                                agents.idle[0],
                                agents.idle[1],
                                agents.readyIdle[0],
                                agents.readyIdle[1],
                                agents.doubleUps,
                                agents.overlappingFlights,
                                agents.targets.values.count { it == 3 },
                                agents.positiveRolls,
                                agents.thrallImpacts[0],
                                agents.thrallImpacts[1],
                                agents.thrallDamage[0],
                                agents.thrallDamage[1],
                                stalls.preCap,
                                stalls.postCap,
                                stalls.pre29,
                                stalls.wave29,
                                stalls.byLastSpawned,
                                player.hitpoints,
                                magePlayer.hitpoints,
                                player.runEnergy,
                                magePlayer.runEnergy,
                                player.inv.filterNotNull().sumOf {
                                    if (it.id == 391) it.count else 0
                                },
                                magePlayer.inv.filterNotNull().sumOf {
                                    if (it.id == 391) it.count else 0
                                },
                                player.stats[stats.magic],
                                magePlayer.stats[stats.magic],
                                elapsed,
                                strategy,
                            )
                            .joinToString(",")
                    )
                    writer.flush()
                    if ((trial + 1) % 10 == 0 || trial == trials - 1)
                        println("Nylocas: ${trial + 1}/$trials trials; last=$status ${tick} ticks")
                }
            }
        }
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        fun script(name: String) = Class.forName(name).kotlin as KClass<out PluginScript>
    }

    private object SimulationModule : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
            install(MagicSpellModule())
            install(WeaponModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            bind(SpellAttackRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }
}
