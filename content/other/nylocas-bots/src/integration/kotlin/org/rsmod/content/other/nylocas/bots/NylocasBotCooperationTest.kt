@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.localscape.nylocas.Tile
import org.localscape.nylocas.mage.MageStrategy
import org.localscape.nylocas.ranger.RangerStrategy
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.nylocas_npcs
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.content.other.consumables.ConsumablesScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey
import org.rsmod.plugin.scripts.PluginScript

class NylocasBotCooperationTest {
    class Dependencies @Inject constructor(val core: NylocasBotDependencies)

    @ParameterizedTest
    @CsvSource("0,1,12926", "0,2,28688", "1,1,29084", "1,2,29084")
    @OptIn(org.rsmod.game.type.util.UncheckedType::class)
    fun `guide uses the role strategy without provisioning or issuing inputs`(
        role: Int, strategy: Int, expectedWeapon: Int, state: GameTestState,
    ) = state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
        val room = createRegion(NylocasRoom.template)
        player.telejump(room.normal[CoordGrid(3295, 4248)])
        prepare(player, 31, deps.core)
        val target = spawnNpc(room.normal[CoordGrid(3295, 4249)],
            npcTypes[if (role == 0) nylocas_npcs.small_ranged else nylocas_npcs.small_melee])
        val inventory = player.inv.toList()
        val equipment = player.worn.toList()
        val coords = player.coords
        val energy = player.vars[varps.sa_energy]
        val inputs = object : NylocasBotInputs {
            override fun Player.opNpc2(npc: Npc): Unit = error("Guide attacked")
            override fun Player.moveGameClick(destination: CoordGrid): Unit = error("Guide moved")
            override fun Player.ifButton(component: ComponentType, op: IfButtonOp): Unit = error("Guide prayed")
            override fun Player.opHeld(slot: Int): Unit = error("Guide used inventory")
            override fun afterCycle(action: () -> Unit): Unit = error("Guide queued input")
        }
        val controller = NylocasBotController(inputs, deps.core, player, player, room,
            controlled = emptySet(), strategy = strategy, guideRole = role)
        controller.step(0)
        val suggestion = checkNotNull(controller.guidance)
        assertTrue(suggestion.target === target)
        assertEquals(expectedWeapon, suggestion.weapon)
        assertEquals(inventory, player.inv.toList())
        assertEquals(equipment, player.worn.toList())
        assertEquals(coords, player.coords)
        assertEquals(energy, player.vars[varps.sa_energy])
        assertEquals(0, controller.attacks.sum())
        controller.step(1)
        assertTrue(checkNotNull(controller.guidance).target === target)
        assertEquals(0, controller.attacks.sum())

        // A real human attack, rather than displaying the suggestion, creates the flight claim.
        player.worn[3] = org.rsmod.game.inv.InvObj(expectedWeapon, 1)
        controller.onAttack(PlayerAttackTarget(player, target))
        assertEquals(1, controller.attacks[role])
        controller.step(2)
        assertFalse(checkNotNull(controller.guidance).ready)

        spawnNpc(room.normal[CoordGrid(3295, 4245)], npcTypes[nylocas_npcs.boss_spawning])
        controller.step(3)
        assertEquals(null, controller.guidance)
    }

    @ParameterizedTest
    @CsvSource("0,3293,4248,false", "1,3293,4248,false", "0,3296,4253,true", "1,3296,4253,true")
    fun `each role walks to a firing tile before targeting a distant or hidden nylo`(
        role: Int,
        x: Int,
        z: Int,
        visibleAtStart: Boolean,
        state: GameTestState,
    ) = state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
        deps.core.registerWeapons()
        multiway(deps.core)
        copyMapLocs(state, MapSquareKey.from(NylocasRoom.arena), level = 0)
        val room = createRegion(NylocasRoom.template)
        val start = room.normal[CoordGrid(x, z)]
        player.telejump(start)
        val mage = registerPlayer(coords = start)
        val actor = if (role == 0) player else mage
        prepare(player, 31, deps.core)
        prepare(mage, 31, deps.core)
        advance()
        val target = spawnNpc(room.normal[CoordGrid(3296, 4238)], npcTypes[nylocas_npcs.small_magic])
        assertEquals(visibleAtStart, deps.core.rays.hasLineOfSight(start, target.coords))
        val groundClicks = mutableListOf<CoordGrid>()
        val npcClicks = mutableListOf<CoordGrid>()
        val inputs = Inputs(this, onMove = { _, dest -> groundClicks.add(dest) },
            onNpc = { source, npc ->
                assertTrue(target === npc)
                assertTrue(deps.core.rays.hasLineOfSight(source.coords, npc.coords))
                npcClicks.add(source.coords)
            })
        val controller = NylocasBotController(inputs, deps.core, player, mage, room, setOf(role))
        eventBus.subscribeUnbound(PlayerAttackTarget::class.java) { controller.onAttack(this) }
        controller.step(0)
        assertTrue(npcClicks.isEmpty())
        assertEquals(1, groundClicks.size)
        assertTrue(deps.core.rays.hasLineOfSight(groundClicks.single(), target.coords))
        assertTrue(start != actor.coords)
        for (tick in 1..12) {
            if (controller.attacks[role] > 0) break
            controller.step(tick)
        }
        assertTrue(npcClicks.isNotEmpty())
        assertEquals(1, controller.attacks[role])
    }

    @Test
    fun GameTestState.`ranger can hit an adjacent split while mage is still outside melee reach`() =
        runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3292, 4253)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3295, 4249)])
            prepare(player, 29, deps.core)
            prepare(mage, 29, deps.core)
            advance()
            // The dimmed body still counts towards the number of living nylocas.
            spawnNpc(room.normal[CoordGrid(3300, 4244)], npcTypes[nylocas_npcs.small_melee])
            val controller = NylocasBotController(Inputs(this), deps.core, player, mage, room)
            player.actionDelay = deps.core.clock.cycle + 4
            mage.actionDelay = deps.core.clock.cycle + 4
            controller.step(0)

            player.setVarBit(tob_varbits.progress_value, 31)
            mage.setVarBit(tob_varbits.progress_value, 31)
            player.telejump(room.normal[CoordGrid(3292, 4253)])
            mage.telejump(room.normal[CoordGrid(3295, 4249)])
            player.actionDelay = deps.core.clock.cycle
            mage.actionDelay = deps.core.clock.cycle
            val split =
                spawnNpc(room.normal[CoordGrid(3292, 4254)], npcTypes[nylocas_npcs.small_melee]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val launched = IntArray(2)
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === split) launched[if (this.player === mage) 1 else 0]++
            }
            controller.step(1)
            assertEquals(1, launched[0])
            assertEquals(0, launched[1])
        }

    @Test
    fun GameTestState
        .`partner can attack the shared target while mage eats instead of claiming it`() =
        runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4248)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4248)])
            prepare(player, 9, deps.core)
            prepare(mage, 9, deps.core)
            mage.setCurrentLevel(stats.hitpoints, 60)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3300, 4250)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val controller = NylocasBotController(Inputs(this), deps.core, player, mage, room)
            val launched = IntArray(2)
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === target) launched[if (this.player === mage) 1 else 0]++
            }
            controller.step(0)
            assertEquals(1, launched[0])
            assertEquals(0, launched[1])
            assertEquals(82, mage.hitpoints)
            assertEquals(4, mage.inv.count { it?.id == 391 })
            assertEquals(0, controller.doubleUps)
        }

    @Test
    fun GameTestState.`independent policies can share the final fresh primary on the same tick`() =
        runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4248)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4248)])
            prepare(player, 31, deps.core)
            prepare(mage, 31, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3300, 4250)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            // A proposed click is private. The same room and observed partner position
            // must produce the same inputs when these independent policies play together.
            val rangedCrab =
                RangerStrategy.Crab(
                        1,
                        target.slotId,
                        0,
                        31,
                        RangerStrategy.Lane.SPLIT,
                        0.toChar(),
                        false,
                        RangerStrategy.Style.MAGIC,
                        Tile(3300, 4250, 0),
                    )
                    .apply { hp = 8 }
            val magicCrab =
                MageStrategy.Crab(
                        1,
                        target.slotId,
                        0,
                        31,
                        MageStrategy.Lane.SPLIT,
                        0.toChar(),
                        false,
                        MageStrategy.Style.MAGIC,
                        Tile(3300, 4250, 0),
                    )
                    .apply { hp = 8 }
            val rangedRoom =
                RangerStrategy.Room().apply {
                    wave = 31
                    this.player = Tile(3295, 4248, 0)
                    spawns[31] = 0
                    observePartner(Tile(3296, 4248, 0), 0)
                    crabs.add(rangedCrab)
                }
            val magicRoom =
                MageStrategy.Room().apply {
                    wave = 31
                    this.player = Tile(3296, 4248, 0)
                    spawns[31] = 0
                    observePartner(Tile(3295, 4248, 0), 0)
                    crabs.add(magicCrab)
                }
            assertEquals(rangedCrab, RangerStrategy().decide(rangedRoom, 0).target)
            assertEquals(magicCrab, MageStrategy().decide(magicRoom, 0).target)
            val controller = NylocasBotController(Inputs(this), deps.core, player, mage, room)
            var primaries = 0
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === target) primaries++
            }
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) { controller.onHit(this) }
            controller.step(0)
            assertEquals(2, primaries)
            assertEquals(1, controller.doubleUps)
        }

    @Test
    fun GameTestState
        .`unknown forecast long flight waits for real zero hit then releases without an HP change`() =
        runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4243)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4243)])
            prepare(player, 1, deps.core)
            prepare(mage, 1, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3296, 4233)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val controller =
                NylocasBotController(
                    Inputs(this),
                    deps.core,
                    player,
                    mage,
                    room,
                    setOf(1),
                    queuedDamageForecastEnabled = false,
                )
            var impact = false
            var firstImpactDamage: Int? = null
            var beforeImpact = 0
            var afterImpact = 0
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.player === mage && this.target === target) {
                    if (impact) afterImpact++ else beforeImpact++
                }
            }
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                controller.onHit(this)
                if (npc === target && hit.resolvePlayerSource(deps.core.players) === mage) {
                    if (!impact) firstImpactDamage = hit.damage
                    impact = true
                }
            }
            random.next = 9999
            var tick = 0
            while (!impact && tick < 25) controller.step(tick++)
            assertTrue(impact)
            assertEquals(0, firstImpactDamage)
            assertEquals(1, beforeImpact)
            assertEquals(8, target.hitpoints)
            // The real lane target advances into ordinary Eye range after its opening hit.
            target.telejump(room.normal[CoordGrid(3296, 4239)])
            player.setVarBit(tob_varbits.progress_value, 2)
            mage.setVarBit(tob_varbits.progress_value, 2)
            repeat(8) { controller.step(tick++) }
            assertTrue(afterImpact > 0)
        }

    @ParameterizedTest
    @CsvSource("9999,0", "1,1")
    fun `unknown forecast partner waits past five cycles for real Shadow impact then follows up`(
        roll: Int,
        damage: Int,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4243)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4243)])
            prepare(player, 1, deps.core)
            prepare(mage, 1, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3296, 4233)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val controller =
                NylocasBotController(
                    Inputs(this),
                    deps.core,
                    player,
                    mage,
                    room,
                    queuedDamageForecastEnabled = false,
                )
            var tick = 0
            val rangerPlayer = player
            var launchTick: Int? = null
            var impactTick: Int? = null
            var impactDamage: Int? = null
            var rangerBeforeImpact = 0
            val rangerLaunches = mutableListOf<Int>()
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === target) {
                    if (this.player === mage && launchTick == null) {
                        launchTick = tick
                        assertEquals(27275, mage.worn[3]?.id)
                    }
                    if (this.player === rangerPlayer) {
                        rangerLaunches.add(tick)
                        if (impactTick == null) rangerBeforeImpact++
                    }
                }
            }
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                controller.onHit(this)
                if (npc === target && hit.resolvePlayerSource(deps.core.players) === mage) {
                    impactTick = tick
                    impactDamage = hit.damage
                }
            }
            random.next = roll
            if (damage > 0) random.then = damage
            player.actionDelay = deps.core.clock.cycle + 6
            while (launchTick == null && tick < 5) {
                controller.step(tick)
                tick++
            }
            assertTrue(launchTick != null)
            // Make the shared primary available to the real ranger planner while Shadow
            // is still airborne. Keep mage unavailable so arbitration cannot mask release.
            target.telejump(room.normal[CoordGrid(3296, 4239)])
            player.setVarBit(tob_varbits.progress_value, 2)
            mage.setVarBit(tob_varbits.progress_value, 2)
            mage.actionDelay = deps.core.clock.cycle + 100
            while (impactTick == null && tick < 25) {
                controller.step(tick)
                tick++
            }
            assertTrue(impactTick != null)
            assertTrue(checkNotNull(impactTick) - checkNotNull(launchTick) > 5)
            assertEquals(damage, impactDamage)
            assertEquals(8 - damage, target.hitpoints)
            assertEquals(0, rangerBeforeImpact)
            assertTrue(
                rangerLaunches.none { it < checkNotNull(impactTick) },
                { "ranger launches $rangerLaunches before Shadow impact $impactTick" },
            )
            repeat(8) { controller.step(tick++) }
            assertTrue(rangerLaunches.any { it > checkNotNull(impactTick) })
            assertEquals(0, controller.overlappingFlights)
        }

    @ParameterizedTest
    @CsvSource(
        "available,0,99,true,0",
        "food,0,60,true,0",
        "delayed,10,99,true,1",
        "human ready,0,99,false,0",
        "human recovering,10,99,false,1",
    )
    fun `west19 uses observed ranger position and cooldown for bots and humans`(
        scenario: String,
        nativeDelay: Int,
        rangerHp: Int,
        controlsRanger: Boolean,
        expectedMageLaunches: Int,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3290, 4248)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3290, 4249)])
            prepare(player, 19, deps.core)
            prepare(mage, 19, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3281, 4248)], npcTypes[nylocas_npcs.big_magic]) {
                    baseHitpointsLvl = 16
                    hitpoints = 16
                }
            val controller =
                NylocasBotController(
                    Inputs(this),
                    deps.core,
                    player,
                    mage,
                    room,
                    if (controlsRanger) setOf(0, 1) else setOf(1),
                )
            player.setCurrentLevel(stats.hitpoints, rangerHp)
            player.actionDelay = deps.core.clock.cycle + nativeDelay
            var mageLaunches = 0
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.player === mage && this.target === target) mageLaunches++
            }
            controller.step(0)
            assertEquals(expectedMageLaunches, mageLaunches)
            if (rangerHp == 60) assertEquals(82, player.hitpoints)
        }

    private fun GameTestScope.prepare(member: Player, wave: Int, deps: NylocasBotDependencies) {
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
            member.setBaseLevel(stat, 99)
            member.setCurrentLevel(stat, 99)
        }
        member.setVarBit(tob_varbits.progress_value, wave)
        for (prayer in deps.prayers.prayerList) prayer.unlocked?.let {
            member.setVarBit(it, prayer.unlockState)
        }
        member.setVarBit(varbits.spellbook, 1)
        member.setVarp(varps.sa_energy, 1000)
        member.ifOpenOverlay(interfaces.prayerbook, components.toplevel_target_side5)
    }

    private fun multiway(deps: NylocasBotDependencies) {
        // AreaChecker normalizes instances before querying AreaIndex, as in the actual ToB map.
        for (x in 3280..3311) for (z in 4232..4255) {
            deps.areas.registerAll(CoordGrid(x, z), listOf(areas.multiway.id.toShort()).iterator())
        }
    }

    private class Inputs(
        private val scope: GameTestScope,
        private val onMove: (Player, CoordGrid) -> Unit = { _, _ -> },
        private val onNpc: (Player, Npc) -> Unit = { _, _ -> },
    ) : NylocasBotInputs {
        override fun Player.opNpc2(npc: Npc) {
            val actor = this
            onNpc(actor, npc)
            with(scope) { actor.opNpc2(npc, false) }
        }

        override fun Player.moveGameClick(destination: CoordGrid) {
            val actor = this
            onMove(actor, destination)
            with(scope) { actor.moveGameClick(destination, 0) }
        }

        override fun Player.ifButton(component: ComponentType, op: IfButtonOp) {
            val actor = this
            with(scope) { actor.ifButton(component, comsub = null, op = op) }
        }

        override fun Player.opHeld(slot: Int) {
            val actor = this
            with(scope) { actor.opHeld(slot, 1) }
        }

        override fun afterCycle(action: () -> Unit) {
            scope.advance()
            action()
        }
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

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<kotlin.reflect.KClass<out PluginScript>> =
        arrayOf(
            NpcHitScript::class,
            PlayerHitScript::class,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            PrayerTabScript::class,
            ConsumablesScript::class,
            HeldOpScript::class,
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>,
            Class.forName("org.rsmod.api.combat.scripts.PvNCombatScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>,
        )
}
