@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.TypeLiteral
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.api.NetworkService
import net.rsprot.protocol.game.incoming.misc.user.ClientCheat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.rsmod.api.combat.scripts.misc.DinhsBulwarkScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameCycle
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.net.rsprot.NetworkScript
import org.rsmod.api.net.rsprot.handlers.ClientCheatHandler
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.specials.SpecialAttackModule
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
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.BloatExit
import org.rsmod.content.areas.dungeons.nylocas.BloatExitRoom
import org.rsmod.content.areas.dungeons.nylocas.NylocasDeaths
import org.rsmod.content.areas.dungeons.nylocas.NylocasEncounter
import org.rsmod.content.areas.dungeons.nylocas.NylocasPillars
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.nylocas_locs
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.content.other.consumables.ConsumablesScript
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.map.xtea.XteaMap
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

class NylocasBotEntryUtilitiesTest {
    class Dependencies
    @Inject
    constructor(
        val service: NylocasBotService,
        val core: NylocasBotDependencies,
        val cycle: GameCycle,
        val cheats: ClientCheatHandler,
    )

    @ParameterizedTest
    @ValueSource(strings = ["range", "mage", "spectate"])
    fun `live bots prepare follow and attack while respecting the human role`(
        role: String,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(
            Dependencies::class,
            state.liveModules(),
            NylocasBotService::class,
            NetworkScript::class,
            BloatExit::class,
            script("org.rsmod.content.areas.city.sinhaza.VerSinhazaLobby"),
            script("org.rsmod.content.interfaces.character.creator.CharacterCreatorScript"),
            script("org.rsmod.content.other.login.LoginScript"),
            script("org.rsmod.api.stats.plugin.StatRegenScript"),
            NylocasEncounter::class,
            TheatreRaid::class,
            NylocasDeaths::class,
            NylocasPillars::class,
            NpcHitScript::class,
            PlayerHitScript::class,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            PrayerTabScript::class,
            PrayerDrainScript::class,
            DinhsBulwarkScript::class,
            AutocastScript::class,
            ConsumablesScript::class,
            HeldOpScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
            script("org.rsmod.api.combat.scripts.PvNCombatScript"),
            script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
            script("org.rsmod.api.specials.scripts.SpecialEnergyScript"),
            *nylocasUtilityScripts(),
        ) { deps ->
            deps.core.registerWeapons()
            for (x in 3280..3311) for (z in 4232..4255) {
                deps.core.areas.registerAll(
                    CoordGrid(x, z),
                    listOf(areas.multiway.id.toShort()).iterator(),
                )
            }
            val source = placeMapLoc(CoordGrid(3295, 4255), nylocas_locs.barrier)
            val passageSource = placeMapLoc(BloatExitRoom.doorstep, nylocas_locs.passage)
            val room = createRegion(BloatExitRoom.template)
            val barrier = source.copy(coords = room.normal[source.coords])
            val passage = passageSource.copy(coords = room.normal[passageSource.coords])
            player.ifClose(eventBus)
            player.telejump(room.normal[BloatExitRoom.doorstep])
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
            deps.core.raid.createLobby(player, room)
            player.inv[0] = InvObj(objs.coins, 123)
            val humanInventory = player.inv.objs.toList()
            val humanEquipment = player.worn.objs.toList()
            deps.cheats.handle(player, ClientCheat("nylobot $role"))
            val bots = deps.service.companions(player)
            assertEquals(if (role == "spectate") 2 else 1, bots.size)
            val bot = bots.first()
            deps.core.raid.startLobby(player)
            player.opLoc1(passage)
            repeat(3) { deps.tick() }
            assertEquals(bot, deps.service.companion(player))
            assertTrue(bot.ui.modals.isEmpty()) {
                "Bot login opened a modal that blocks its inputs"
            }
            var followed = 0
            while (deps.core.regions.normalizeCoords(bot.coords).z > 4275 && followed++ < 30) {
                deps.tick()
            }
            assertEquals(4258, deps.core.regions.normalizeCoords(bot.coords).z)
            var waited = 0
            if (role == "spectate") {
                while (
                    bots.any { deps.core.regions.normalizeCoords(it.coords).z > 4254 } &&
                        waited++ < 60
                ) deps.tick()
                assertTrue(bots.all { deps.core.regions.normalizeCoords(it.coords).z <= 4254 })
                assertEquals(4258, deps.core.regions.normalizeCoords(player.coords).z)
                assertFalse(player.ui.containsModal(interfaces.chatmenu))
            } else {
                player.opLoc1(barrier)
                while (!player.ui.containsModal(interfaces.chatmenu) && waited++ < 40) deps.tick()
                assertTrue(player.ui.containsModal(interfaces.chatmenu))
            }
            assertTrue(deps.core.raid.companionReady(room))
            assertEquals(118, bot.stat(stats.attack))
            assertEquals(118, bot.stat(stats.strength))
            assertEquals(118, bot.stat(stats.defence))
            assertEquals(112, bot.stat(stats.ranged))
            assertEquals(112, bot.stat(stats.magic))
            assertEquals(humanInventory, player.inv.objs.toList())
            assertEquals(humanEquipment, player.worn.objs.toList())
            if (role != "spectate") {
                player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
                repeat(3) { deps.tick() }
            }
            assertEquals(4254, deps.core.regions.normalizeCoords(bot.coords).z)
            var hits = 0
            var playerHits = 0
            val botHits = mutableSetOf<Player>()
            val bossHits = mutableSetOf<Player>()
            var humanHits = 0
            val humanHitpoints = player.stat(stats.hitpoints)
            var inside = false
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                if (
                    hit.isThrall &&
                        hit.resolvePlayerSource(deps.core.players) === bot &&
                        hit.damage > 0
                )
                    hits++
                if (hit.isFromPlayer && !hit.isThrall) {
                    val source = hit.resolvePlayerSource(deps.core.players)
                    if (source in bots && hit.damage > 0) botHits.add(checkNotNull(source))
                    if (source in bots && hit.damage > 0 && npc.visType.id in 8355..8357)
                        bossHits.add(checkNotNull(source))
                    if (source === player) humanHits++
                }
                if (
                    !hit.isThrall &&
                        hit.isFromPlayer &&
                        hit.resolvePlayerSource(deps.core.players) === bot &&
                        hit.damage > 0
                )
                    playerHits++
            }
            repeat(60) {
                deps.tick()
                inside =
                    inside ||
                        deps.core.npcs.any { npc ->
                            npc.visType.internalName ==
                                (if (role == "range") "arceuus_thrall_skeleton_greater"
                                else "arceuus_thrall_ghost_greater") &&
                                deps.core.regions.normalizeCoords(npc.coords).z <= 4254
                        }
            }
            assertTrue(inside) { "Native thrall remained outside the Nylocas barrier" }
            assertTrue(playerHits > 0) {
                "$role partner never damaged a Nylocas with its own weapon"
            }
            if (role == "mage") assertTrue(hits > 0)
            if (role == "spectate") {
                var elapsed = 60
                while (deps.service.companions(player).isNotEmpty() && elapsed++ < 1500) {
                    deps.tick()
                }
                assertEquals(bots.toSet(), bossHits)
                // The existing boss policy can die; either terminal outcome must clean both bots.
                assertTrue(
                    player.vars[tob_varbits.progress_type] == 0 ||
                        bots.any { it.stat(stats.hitpoints) == 0 }
                ) {
                    "Spectated encounter did not finish or fail within $elapsed ticks"
                }
                assertTrue(deps.service.companions(player).isEmpty())
                assertEquals(bots.toSet(), botHits)
                assertEquals(0, humanHits)
                assertEquals(humanHitpoints, player.stat(stats.hitpoints))
                assertEquals(4258, deps.core.regions.normalizeCoords(player.coords).z)
                assertEquals(humanInventory, player.inv.objs.toList())
                assertEquals(humanEquipment, player.worn.objs.toList())
            }
        }

    private fun GameTestState.liveModules() =
        object : AbstractModule() {
            override fun configure() {
                install(Modules)
                val network = BotVisibilityNetworkFactory().build()
                network.setCommunicationThread(Thread.currentThread())
                bind(object : TypeLiteral<NetworkService<Player>>() {}).toInstance(network)
                bind(XteaMap::class.java).toInstance(xteaRepository)
            }
        }

    private fun Dependencies.tick() {
        cycle.tick()
        for (member in core.players) (member.client as? CaptureClient)?.clearIncoming()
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
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        fun script(name: String) = Class.forName(name).kotlin as KClass<out PluginScript>
    }
}
