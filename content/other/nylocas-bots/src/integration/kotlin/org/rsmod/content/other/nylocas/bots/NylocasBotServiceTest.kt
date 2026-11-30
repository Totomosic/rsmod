package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.TypeLiteral
import io.netty.buffer.Unpooled
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.api.NetworkService
import net.rsprot.protocol.common.client.OldSchoolClientType
import net.rsprot.protocol.game.incoming.misc.user.ClientCheat
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.game.hit.HitType
import org.rsmod.content.areas.dungeons.nylocas.nylocas_npcs
import org.localscape.nylocas.ranger.RangerStrategy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameCycle
import org.rsmod.api.game.process.player.PlayerLogoutProcessor
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.net.rsprot.NetworkScript
import org.rsmod.api.net.rsprot.handlers.ClientCheatHandler
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.BloatExitRoom
import org.rsmod.content.areas.dungeons.nylocas.NylocasBoss
import org.rsmod.content.areas.dungeons.nylocas.NylocasEncounter
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.nylocas_locs
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.mod.ModLevelTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

class NylocasBotServiceTest {
    @Test
    fun GameTestState.`guide command works without a bot and clears on exit and off`() =
        runInjectedGameTest(Dependencies::class, TestModule, NylocasBotService::class, TheatreRaid::class) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.modLevel = deps.mods[modlevels.player]
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            deps.raid.createLobby(player, room)
            deps.raid.startLobby(player)
            deps.handlers.handle(player, ClientCheat("nyloguide range 2"))
            player.telejump(room.normal[CoordGrid(3295, 4248)])
            player.setVarBit(tob_varbits.progress_type, 2)
            player.setVarBit(tob_varbits.progress_value, 31)
            val target = spawnNpc(room.normal[CoordGrid(3295, 4249)], npcTypes[nylocas_npcs.small_ranged])
            val client = player.client as CaptureClient
            fun messages() = client.filterIsInstance<MessageGame>().map { it.message }
            client.clearOutgoing()
            eventBus.publish(GameLifecycle.StartCycle)
            eventBus.publish(GameLifecycle.LateCycle)
            assertTrue(messages().any { it.startsWith("localscape:nyloguide:0:2:") && ":28688:" in it })
            assertTrue(deps.service.companions(player).isEmpty())
            assertTrue(player.inv.isEmpty())
            assertTrue(player.worn.isEmpty())

            // The launch's own update must already show the following weapon and target.
            val next = spawnNpc(room.normal[CoordGrid(3296, 4249)], npcTypes[nylocas_npcs.small_magic])
            player.worn[3] = InvObj(checkNotNull(objTypes[28688]))
            client.clearOutgoing()
            eventBus.publish(GameLifecycle.StartCycle)
            eventBus.publish(PlayerAttackTarget(player, target))
            target.queueHit(player, 2, HitType.Ranged, target.hitpoints, NpcHitModifier { })
            eventBus.publish(GameLifecycle.LateCycle)
            val preview = messages().single { it.startsWith("localscape:nyloguide:0:2:") }
            assertTrue(preview.startsWith("localscape:nyloguide:0:2:${next.slotId}:")) { preview }
            assertTrue(":34725:" in preview)
            assertEquals("0", preview.split(':')[14])

            client.clearOutgoing()
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            eventBus.publish(GameLifecycle.StartCycle)
            eventBus.publish(GameLifecycle.LateCycle)
            assertTrue("localscape:nyloguide:clear" in messages())

            deps.handlers.handle(player, ClientCheat("nyloguide off"))
            client.clearOutgoing()
            player.telejump(room.normal[CoordGrid(3295, 4248)])
            eventBus.publish(GameLifecycle.StartCycle)
            eventBus.publish(GameLifecycle.LateCycle)
            assertTrue(messages().none { it.startsWith("localscape:nyloguide:") })
        }

    class VisibilityDependencies
    @Inject
    constructor(val game: Dependencies, val network: NetworkService<Player>)

    class Dependencies
    @Inject
    constructor(
        val service: NylocasBotService,
        val raid: TheatreRaid,
        val handlers: ClientCheatHandler,
        val mods: ModLevelTypeList,
        val registry: PlayerRegistry,
        val players: PlayerList,
        val regions: RegionRegistry,
        val logout: PlayerLogoutProcessor,
        val controller: NylocasBotDependencies,
        val inputs: NylocasBotInputHandlers,
        val boss: NylocasBoss,
        val cycle: GameCycle,
    )


    @Test
    fun GameTestState.`bot ranged flights report final per-target damage once before impact`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            TheatreRaid::class,
        ) { deps ->
            val room = createRegion(BloatExitRoom.template)
            player.telejump(room.normal[BloatExitRoom.doorstep])
            deps.raid.createLobby(player, room)
            val bot = checkNotNull(deps.service.add(player, "range"))
            val other = registerPlayer(coords = player.coords)
            val target = spawnNpc(player.coords, npcTypes[nylocas_npcs.small_ranged]) {
                baseHitpointsLvl = 8
                hitpoints = 8
            }
            val splash = spawnNpc(player.coords.translateX(1), npcTypes[nylocas_npcs.small_ranged]) {
                baseHitpointsLvl = 8
                hitpoints = 8
            }
            val unchanged = NpcHitModifier { }
            target.queueHit(bot, 5, HitType.Ranged, 8, NpcHitModifier { damage = 4 })
            // Equal-valued hits are distinct flights and must both be sent.
            target.queueHit(bot, 5, HitType.Ranged, 4, unchanged)
            splash.queueHit(bot, 5, HitType.Ranged, 8, unchanged)
            target.queueHit(player, 5, HitType.Ranged, 8, unchanged)
            target.queueHit(other, 5, HitType.Ranged, 8, unchanged)
            target.queueHit(bot, 5, HitType.Ranged, 0, unchanged)
            target.queueHit(bot, 5, HitType.Ranged, 8, NpcHitModifier { isThrall = true })
            target.queueHit(bot, 5, HitType.Magic, 8, unchanged)
            val client = player.client as CaptureClient
            client.clearOutgoing()
            eventBus.publish(GameLifecycle.LateCycle)
            val messages = client.filterIsInstance<MessageGame>().map { it.message }
            assertEquals(3, messages.size)
            assertTrue(messages.all { it.startsWith("localscape:nylohit:") })
            assertEquals(listOf("4", "4", "8"), messages.map { it.substringAfterLast(':') })
            assertEquals(8, target.hitpoints)
            assertEquals(8, splash.hitpoints)
            client.clearOutgoing()
            eventBus.publish(GameLifecycle.LateCycle)
            assertTrue(client.isEmpty)
            // A later flight adds one notification, rather than resending airborne hits.
            target.queueHit(bot, 5, HitType.Ranged, 1, unchanged)
            eventBus.publish(GameLifecycle.LateCycle)
            assertEquals(1, client.filterIsInstance<MessageGame>().size)
            assertEquals(8, target.hitpoints)
        }

    @ParameterizedTest
    @ValueSource(strings = ["nylobot spectate", "nylobot spectate 1", "nylobot spectate 2"])
    fun `spectator command equips the selected duo and starts without human arena entry`(
        command: String,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            NylocasEncounter::class,
            TheatreRaid::class,
        ) { deps ->
            val source = placeMapLoc(CoordGrid(3295, 4255), nylocas_locs.barrier)
            val room = createRegion(BloatExitRoom.template)
            val barrier = source.copy(coords = room.normal[source.coords])
            player.modLevel = deps.mods[modlevels.player]
            player.telejump(room.normal[BloatExitRoom.doorstep])
            deps.raid.createLobby(player, room)
            player.inv[0] = InvObj(objs.coins, 123)
            val inventory = player.inv.objs.toList()
            val worn = player.worn.objs.toList()
            deps.handlers.handle(player, ClientCheat(command))
            val bots = deps.service.companions(player)
            assertEquals(2, bots.size)
            assertTrue(bots.all { !it.saveAccountOnLogout })
            deps.handlers.handle(player, ClientCheat("nylobot spectate"))
            deps.handlers.handle(player, ClientCheat("nylobot mage"))
            assertEquals(bots, deps.service.companions(player))
            val guest = registerPlayer()
            assertNull(deps.raid.joinLobby(guest, player.displayName))
            deps.raid.startLobby(player)
            repeat(3) { deps.tick() }
            assertEquals(0, player.vars[tob_varbits.progress_type])
            assertEquals((bots + player).toSet(), deps.raid.members(room).toSet())
            assertEquals(2, deps.raid.teamSize(room))
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            var watchTile = player.coords
            repeat(6) { deps.tick() }
            assertEquals(watchTile, player.coords)
            assertEquals(2, player.vars[tob_varbits.progress_type])
            assertTrue(bots.all { deps.regions.normalizeCoords(it.coords).z <= 4254 })
            assertTrue(bots.all { it.worn.any { obj -> obj != null } })
            fun equipment(bot: Player) =
                (bot.inv.objs + bot.worn.objs).mapNotNull { it?.id }.toSet()
            val rangerKit = equipment(bots.first())
            val mageKit = equipment(bots.last())
            val second = command.endsWith(" 2")
            assertTrue((if (second) 28688 else 12926) in rangerKit)
            assertTrue((if (second) 34725 else 31113) in rangerKit)
            assertFalse((if (second) 12926 else 28688) in rangerKit)
            assertFalse((if (second) 31113 else 34725) in rangerKit)
            assertTrue(12926 in mageKit && 31113 in mageKit)
            player.opLoc1(barrier)
            repeat(3) { deps.tick() }
            assertTrue(deps.regions.normalizeCoords(player.coords).z >= 4256)
            watchTile = player.coords
            assertFalse(player.ui.containsModal(interfaces.chatmenu))
            assertEquals(inventory, player.inv.objs.toList())
            assertEquals(worn, player.worn.objs.toList())
            // Boss completion removes both transient players while leaving the viewer outside.
            deps.boss.spawn(room, deps.raid.teamSize(room), deps.controller.clock.cycle)
            deps.tick()
            deps.raid.completeRoom(room, 500)
            deps.tick()
            assertTrue(deps.service.companions(player).isEmpty())
            assertTrue(bots.all { deps.players[it.slotId] !== it })
            assertEquals(watchTile, player.coords)
        }

    @ParameterizedTest
    @ValueSource(strings = ["host leaves", "bot dies", "bot logs out"])
    fun `spectator sessions remove both bots when a participant leaves`(
        reason: String,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            NylocasEncounter::class,
            TheatreRaid::class,
        ) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            deps.raid.createLobby(player, room)
            deps.service.add(player, "spectate")
            val bots = deps.service.companions(player)
            deps.raid.startLobby(player)
            repeat(4) { deps.tick() }
            when (reason) {
                "host leaves" -> player.telejump(CoordGrid(3200, 3200))
                "bot dies" -> bots.last().setCurrentLevel(stats.hitpoints, 0)
                "bot logs out" -> deps.logout.process(bots.last())
            }
            deps.tick()
            assertTrue(deps.service.companions(player).isEmpty())
            assertTrue(bots.all { deps.players[it.slotId] !== it })
        }

    @Test
    fun GameTestState.`spectator mode rejects absent shared and started lobbies`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            TheatreRaid::class,
        ) { deps ->
            deps.handlers.handle(player, ClientCheat("nylobot spectate"))
            assertTrue(deps.service.companions(player).isEmpty())
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            deps.raid.createLobby(player, room)
            val guest = registerPlayer(coords = player.coords)
            deps.handlers.handle(player, ClientCheat("nylobot spectate"))
            assertTrue(deps.service.companions(player).isEmpty())
            guest.telejump(CoordGrid(3200, 3200))
            deps.raid.startLobby(player)
            deps.handlers.handle(player, ClientCheat("nylobot spectate"))
            assertTrue(deps.service.companions(player).isEmpty())
            assertEquals(2, deps.players.count())
        }

    @Test
    fun GameTestState.`ranger is visible to the host through the live player info protocol`() =
        runInjectedGameTest(
            VisibilityDependencies::class,
            visibilityModule(),
            NylocasBotService::class,
            TheatreRaid::class,
            NetworkScript::class,
        ) { deps ->
            val game = deps.game
            deps.network.setCommunicationThread(Thread.currentThread())
            val protocol = deps.network.playerInfoProtocol
            val room = createRegion(BloatExitRoom.template)
            player.telejump(room.normal[BloatExitRoom.doorstep])
            game.raid.createLobby(player, room)
            val viewer = protocol.alloc(player.slotId, OldSchoolClientType.DESKTOP)
            try {
                viewer.updateCoord(player.level, player.x, player.z)
                viewer.updateRenderCoord(-1, player.level, player.x, player.z)
                viewer.updateBuildArea(-1, (player.x shr 3) - 6, (player.z shr 3) - 6)
                val login = Unpooled.buffer(5000)
                try {
                    viewer.handleAbsolutePlayerPositions(login)
                } finally {
                    login.release()
                }
                game.handlers.handle(player, ClientCheat("nylobot range"))
                val bot = checkNotNull(game.service.companion(player))
                val slot = bot.slotId
                game.raid.startLobby(player)
                fun tickNetwork() {
                    game.tick()
                    val packet = viewer.toPacket()
                    packet.markConsumed()
                    packet.safeRelease()
                }
                repeat(3) { tickNetwork() }
                assertEquals(setOf(player, bot), game.raid.members(room).toSet())
                assertTrue(
                    bot.slotId in viewer.getHighResolutionIndices(),
                    { "The host's player info must include the ranger after starting the raid" },
                )

                player.telejump(room.normal[NylocasRoom.bridge])
                viewer.updateCoord(player.level, player.x, player.z)
                viewer.updateRenderCoord(-1, player.level, player.x, player.z)
                viewer.updateBuildArea(-1, (player.x shr 3) - 6, (player.z shr 3) - 6)
                repeat(3) { tickNetwork() }
                assertEquals(
                    NylocasRoom.combatDummy.translateX(-1),
                    game.regions.normalizeCoords(bot.coords),
                )
                assertTrue(slot in viewer.getHighResolutionIndices())

                game.logout.process(bot)
                tickNetwork()
                assertFalse(slot in viewer.getHighResolutionIndices())
                assertNull(game.service.companion(player))
                // A later login must be able to reuse both released protocol slots.
                val replacement = protocol.alloc(slot, OldSchoolClientType.DESKTOP)
                val npcProtocol = deps.network.npcInfoProtocol
                val npcReplacement = npcProtocol.alloc(slot, OldSchoolClientType.DESKTOP)
                protocol.dealloc(replacement)
                npcProtocol.dealloc(npcReplacement)
            } finally {
                protocol.dealloc(viewer)
            }
        }

    @Test
    fun GameTestState.`ranger remains in lobby across game cycles and joins the started raid`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            TheatreRaid::class,
            script("org.rsmod.content.areas.city.sinhaza.VerSinhazaLobby"),
        ) { deps ->
            val room = createRegion(BloatExitRoom.template)
            player.telejump(room.normal[BloatExitRoom.doorstep])
            deps.raid.createLobby(player, room)
            deps.handlers.handle(player, ClientCheat("nylobot range 2"))
            val bot = checkNotNull(deps.service.companion(player))
            assertEquals(player.coords, bot.coords)
            repeat(5) { deps.tick() }
            assertEquals(bot, deps.service.companion(player))
            assertEquals(bot, deps.players[bot.slotId])
            deps.raid.startLobby(player)
            repeat(5) { deps.tick() }
            assertEquals(setOf(player, bot), deps.raid.members(room).toSet())
            assertEquals(bot, deps.service.companion(player))
        }

    @Test
    fun GameTestState.`command requires an unstarted solo hosted lobby and reserves the duo`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            TheatreRaid::class,
        ) { deps ->
            player.modLevel = deps.mods[modlevels.player]
            deps.handlers.handle(player, ClientCheat("nylobot mage"))
            assertNull(deps.service.companion(player))
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            deps.raid.createLobby(player, room)
            player.inv[0] = InvObj(objs.coins, 123)
            val humanInventory = player.inv.objs.toList()
            val humanWorn = player.worn.objs.toList()
            for (invalid in listOf("nylobot wrong", "nylobot range 0", "nylobot range 3", "nylobot mage x", "nylobot spectate 2 extra")) {
                deps.handlers.handle(player, ClientCheat(invalid))
                assertNull(deps.service.companion(player))
            }
            deps.handlers.handle(player, ClientCheat("nylobot mage 2"))
            val bot = checkNotNull(deps.service.companion(player))
            assertFalse(bot.saveAccountOnLogout)
            assertTrue(player.saveAccountOnLogout)
            assertEquals(bot, deps.players[bot.slotId])
            deps.handlers.handle(player, ClientCheat("nylobot range"))
            assertEquals(bot, deps.service.companion(player))
            assertEquals(2, deps.players.count())
            val outsider = registerPlayer()
            assertNull(deps.raid.joinLobby(outsider, player.displayName))
            deps.raid.startLobby(player)
            assertEquals(setOf(player, bot), deps.raid.members(room).toSet())
            assertEquals(humanInventory, player.inv.objs.toList())
            assertEquals(humanWorn, player.worn.objs.toList())
        }

    @Test
    fun GameTestState
        .`temporary logout deletes immediately without account persistence and host departure cleans sessions`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            TheatreRaid::class,
        ) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4258)])
            deps.raid.createLobby(player, room)
            val bot = checkNotNull(deps.service.add(player, "range"))
            val slot = bot.slotId
            deps.logout.process(bot)
            assertNull(deps.players[slot])
            deps.tick()
            assertNull(deps.service.companion(player))
            assertEquals(1, deps.players.count())
            val second = checkNotNull(deps.service.add(player, "mage"))
            val secondSlot = second.slotId
            player.telejump(CoordGrid(3222, 3218))
            deps.tick()
            assertNull(deps.players[secondSlot])
            assertNull(deps.service.companion(player))
        }

    @Test
    fun GameTestState
        .`shared controller provisions only controlled role and retains finite inventory`() =
        runInjectedGameTest(Dependencies::class, TestModule) { deps ->
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4254)])
            player.inv[0] = InvObj(objs.coins, 123)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3296, 4254)])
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
            val inv = player.inv.objs.toList()
            val worn = player.worn.objs.toList()
            val client = NylocasBotClient(deps.inputs)
            val controller =
                NylocasBotController(client, deps.controller, player, bot, room, setOf(1))
            val initial =
                (bot.inv.filterNotNull() + bot.worn.filterNotNull()).associate { it.id to it.count }
            repeat(5) {
                controller.step(it)
                client.finishCycle()
            }
            val after =
                (bot.inv.filterNotNull() + bot.worn.filterNotNull()).associate { it.id to it.count }
            assertEquals(initial, after)
            assertEquals(inv, player.inv.objs.toList())
            assertEquals(worn, player.worn.objs.toList())
            assertTrue(bot.inv.occupiedSpace() <= 28)
        }

    @Test
    fun `boss form selects a matching ordinary weapon and spawning form has no attack`() {
        for (role in 0..1) {
            org.junit.jupiter.api.Assertions.assertNull(NylocasBotController.bossWeapon(role, 8354))
            org.junit.jupiter.api.Assertions.assertEquals(
                0,
                NylocasBotController.bossWeapon(role, 8355)?.style,
            )
            org.junit.jupiter.api.Assertions.assertEquals(
                2,
                NylocasBotController.bossWeapon(role, 8356)?.style,
            )
            org.junit.jupiter.api.Assertions.assertEquals(
                1,
                NylocasBotController.bossWeapon(role, 8357)?.style,
            )
        }
    }

    @Test
    fun `strategy two ranger uses its equipped tome and stored cadence for the magic boss`() {
        val kit = RangerStrategy.Room().apply { configureStrategy(2) }
        val standard = NylocasBotController.bossWeapon(0, 8356, kit)
        org.junit.jupiter.api.Assertions.assertEquals(34725, standard?.itemId)
        org.junit.jupiter.api.Assertions.assertEquals(3, standard?.cooldown)
        kit.observeTomeCharges(1)
        org.junit.jupiter.api.Assertions.assertEquals(2, NylocasBotController.bossWeapon(0, 8356, kit)?.cooldown)
        org.junit.jupiter.api.Assertions.assertEquals(31113, NylocasBotController.bossWeapon(1, 8356, kit)?.itemId)
    }

    @Test
    fun GameTestState.`bot follows confirmed human barrier entry and equips only itself`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasBotService::class,
            NylocasEncounter::class,
            TheatreRaid::class,
        ) { deps ->
            val source = placeMapLoc(CoordGrid(3295, 4255), nylocas_locs.barrier)
            val room = createRegion(NylocasRoom.template)
            val barrier = source.copy(coords = room.normal[source.coords])
            player.telejump(room.normal[CoordGrid(3295, 4256)])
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
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            deps.raid.createLobby(player, room)
            player.inv[0] = InvObj(objs.coins, 123)
            val humanInventory = player.inv.objs.toList()
            val humanWorn = player.worn.objs.toList()
            val bot = checkNotNull(deps.service.add(player, "mage"))
            deps.raid.startLobby(player)
            player.opLoc1(barrier)
            deps.tick()
            assertTrue(player.ui.containsModal(interfaces.chatmenu))
            player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
            repeat(3) { deps.tick() }
            assertEquals(4254, deps.regions.normalizeCoords(bot.coords).z)
            assertEquals(humanInventory, player.inv.objs.toList())
            assertEquals(humanWorn, player.worn.objs.toList())
            assertTrue(bot.worn.any { it?.id == 21018 })
            assertTrue(bot.worn.any { it?.id == 21021 })
            assertTrue(bot.inv.occupiedSpace() <= 28)
        }

    @Test
    fun GameTestState
        .`production queued inputs confirm a valid boss attack without controlling human`() =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasEncounter::class,
            TheatreRaid::class,
            NpcHitScript::class,
            PlayerHitScript::class,
            script("org.rsmod.api.combat.scripts.PvNCombatScript"),
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            PrayerTabScript::class,
            script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
        ) { deps ->
            deps.controller.registerWeapons()
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3293, 4245)])
            val client = NylocasBotClient(deps.inputs)
            val bot = registerPlayer(coords = room.normal[CoordGrid(3293, 4246)], client = client)
            for (member in listOf(player, bot)) for (stat in
                listOf(
                    stats.hitpoints,
                    stats.attack,
                    stats.strength,
                    stats.defence,
                    stats.ranged,
                    stats.magic,
                    stats.prayer,
                )) {
                member.setBaseLevel(stat, 99)
                member.setCurrentLevel(stat, 99)
            }
            bot.ifOpenOverlay(interfaces.prayerbook, components.toplevel_target_side5)
            deps.tick()
            deps.raid.start(player)
            val boss = deps.boss.spawn(room, 2, deps.controller.clock.cycle)
            val controller =
                NylocasBotController(client, deps.controller, player, bot, room, setOf(1))
            var confirmed = 0
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.player === bot && target === boss) confirmed++
            }
            val humanInventory = player.inv.objs.toList()
            val humanWorn = player.worn.objs.toList()
            repeat(10) {
                controller.step(it)
                deps.tick()
                client.finishCycle()
            }
            assertTrue(confirmed > 0)
            assertEquals(humanInventory, player.inv.objs.toList())
            assertEquals(humanWorn, player.worn.objs.toList())
        }

    private object TestModule : AbstractModule() {
        override fun configure() {
            bind(NylocasBotFeatures::class.java).toInstance(NylocasBotFeatures(false))
            install(PrayerModule())
            install(MagicSpellModule())
            install(WeaponModule())
            install(SpecialAttackModule())
            bind(SpellAttackRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private fun GameTestState.visibilityModule() =
        object : AbstractModule() {
            override fun configure() {
                install(TestModule)
                bind(object : TypeLiteral<NetworkService<Player>>() {})
                    .toInstance(BotVisibilityNetworkFactory().build())
                bind(org.rsmod.game.map.xtea.XteaMap::class.java).toInstance(xteaRepository)
            }
        }

    /**
     * CaptureClient queues are one-shot in GameTestScope.advance; preserve that with headless bots.
     */
    private fun Dependencies.tick() {
        cycle.tick()
        for (player in players) (player.client as? CaptureClient)?.clearIncoming()
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        fun script(name: String) = Class.forName(name).kotlin as KClass<out PluginScript>
    }
}
