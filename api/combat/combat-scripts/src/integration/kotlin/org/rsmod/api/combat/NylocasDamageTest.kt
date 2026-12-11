@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.api.combat

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.sound.SynthSound
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.CombatStance
import org.rsmod.api.combat.commons.PlayerAttackCheck
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.combat.commons.styles.RangedAttackStyle
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.commons.types.RangedAttackType
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.player.specialAttackType
import org.rsmod.api.combat.scripts.PvNCombatScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.freeze.isFrozen
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.clearInteractionRoute
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.SpecialAttackType
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.attack.SpellAttackManager
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.spells.attack.SpellAttackRepository
import org.rsmod.api.spells.attack.attack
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
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.api.weapons.WeaponRegistry
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.api.weapons.attack
import org.rsmod.content.areas.dungeons.nylocas.NyloMaxHit
import org.rsmod.content.areas.dungeons.nylocas.NylocasBehaviour
import org.rsmod.content.areas.dungeons.nylocas.NylocasDeaths
import org.rsmod.content.areas.dungeons.nylocas.NylocasEncounter
import org.rsmod.content.areas.dungeons.nylocas.NylocasPillar
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.NylocasSize
import org.rsmod.content.areas.dungeons.nylocas.NylocasSlot
import org.rsmod.content.areas.dungeons.nylocas.NylocasSpawn
import org.rsmod.content.areas.dungeons.nylocas.NylocasStyle
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaidOptions
import org.rsmod.content.areas.dungeons.nylocas.nylocas_locs
import org.rsmod.content.areas.dungeons.nylocas.nylocas_npcs
import org.rsmod.content.areas.dungeons.nylocas.nylocas_spots
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.other.special.attacks.configs.special_objs
import org.rsmod.content.other.special.attacks.melee.DinhsBulwarkSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.ZaryteCrossbowSpecialAttack
import org.rsmod.content.other.special.weapons.configs.special_weapon_objs
import org.rsmod.content.other.special.weapons.magic.EyeOfAyakWeapons
import org.rsmod.content.other.special.weapons.melee.ScytheOfViturWeapons
import org.rsmod.content.other.special.weapons.melee.SulphurBladesWeapons
import org.rsmod.content.other.special.weapons.ranged.BlackChinchompaWeapons
import org.rsmod.content.skills.magic.spell.attacks.ancient.AncientSpells
import org.rsmod.content.skills.magic.utility.Thralls
import org.rsmod.content.skills.magic.utility.thrall_components
import org.rsmod.game.MapClock
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.region.Region
import org.rsmod.game.spot.EntitySpotanim
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

class NylocasDamageTest {
    @ParameterizedTest
    @CsvSource("750, Ranged", "749, Ranged", "750, Magic")
    fun `empty quiver Evoke spends energy and respects the target style`(
        energy: Int,
        style: NylocasStyle,
        state: GameTestState,
    ) =
        state.runDamageTest(PvNCombatScript::class, WeaponAttackTypesScript::class) { deps, room ->
            with(deps.zaryte) { deps.specialRepo.register(deps.specialManager) }
            val target = spawnNylo(deps, room, style)
            val attackerTile = CoordGrid(3294, 4248)
            deps.areas.registerAll(attackerTile, listOf(areas.multiway.id.toShort()).iterator())
            player.telejump(room.normal[attackerTile])
            advance()
            val hp = target.hitpoints
            player.righthand = InvObj(special_objs.zaryte_crossbow)
            assertNull(player.quiver)
            VarPlayerIntMapSetter.set(player, varps.sa_energy, energy)
            player.withProtectedAccess { specialAttackType = SpecialAttackType.Weapon }
            random.next = 0
            player.opNpc2(target)
            advanceUntil({ player.vars[varps.sa_attack] == 0 }, timeoutTicks = 4) {
                client.filterIsInstance<MessageGame>().joinToString { it.message }
            }
            assertEquals(if (energy == 750) 0 else energy, player.vars[varps.sa_energy])
            assertEquals(0, player.vars[varps.sa_attack])
            val proc = energy == 750 && style == NylocasStyle.Ranged
            assertEquals(if (proc) 90 else 99, player.stats[stats.hitpoints])
            advance(ticks = 3)
            assertEquals(if (proc) hp - hp * 22 / 100 else hp, target.hitpoints)
            assertNull(player.quiver)
        }

    @ParameterizedTest
    @CsvSource("3295, 4243, false", "3296, 4244, false", "3295, 4243, true", "3296, 4244, true")
    fun `wave 4 first Ayak kill finishes its lane step before splitting`(
        x: Int,
        z: Int,
        extraHit: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest(
            PvNCombatScript::class,
            WeaponAttackTypesScript::class,
            NylocasDeaths::class,
            TheatreRaid::class,
            entryBarrier = true,
        ) { deps, room ->
            val barrier = placeMapLoc(room.normal[CoordGrid(3295, 4255)], nylocas_locs.barrier)
            player.telejump(room.normal[CoordGrid(3295, 4256)])
            advance()
            deps.raid.start(
                player,
                TheatreRaidOptions(startingWave = 4, nyloMaxHit = NyloMaxHit.AllWeapons),
            )
            player.opLoc1(barrier)
            advance()
            player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
            advanceUntil(predicate = { player.vars[tob_varbits.progress_value] == 4 })
            val parent = deps.npcs.single { it.visType.id == nylocas_npcs.big_magic.id }
            val spawnCycle = deps.clock.cycle - 1
            player.telejump(room.normal[CoordGrid(x, z)])
            advance(ticks = 2)
            val impacts = mutableListOf<Pair<Int, Int>>()
            val positions = mutableMapOf<Int, CoordGrid>()
            var removalAge = -1
            eventBus.subscribeKeyed(NpcHitEvents.Impact::class.java, parent.id.toLong()) {
                if (npc === parent) impacts += (deps.clock.cycle - spawnCycle) to hit.damage
            }
            eventBus.subscribeUnbound(GameLifecycle.NpcsProcessed::class.java) {
                if (parent.isSlotAssigned)
                    positions[deps.clock.cycle - spawnCycle] =
                        deps.regions.normalizeCoords(parent.coords)
            }
            eventBus.subscribeUnbound(NpcStateEvents.Delete::class.java) {
                if (npc === parent) removalAge = deps.clock.cycle - spawnCycle
            }
            with(deps.eye) { deps.weaponRepo.register(deps.weaponManager) }
            player.righthand = InvObj(special_weapon_objs.eye_of_ayak)
            // Native player processing casts at spawn+3, after the big has moved.
            player.opNpc2(parent)
            advance()
            assertEquals(3, deps.clock.cycle - spawnCycle - 1)
            assertEquals(1, parent.pendingHits().size)
            player.clearInteractionRoute()
            if (extraHit) parent.queueHit(player, delay = 3, HitType.Magic, damage = 1)
            advanceUntil(predicate = { !parent.isSlotAssigned }, timeoutTicks = 15)

            // Recorded first-hit kills: 99bb6fb3-029d-4aa8-baa0-aa74c4eddee4 has
            // cast/zero/final-step/splits at 19/22/23/29 (wave 4 spawns at 16).
            // 0c25e13d-045e-4362-a7e3-e4cf83f229a8 removes at 28 at y4239.
            // Raw recordings do not identify extra splats; that branch is controlled here.
            assertEquals(if (extraHit) listOf(6 to 16, 6 to 0) else listOf(6 to 16), impacts)
            assertEquals(if (extraHit) 12 else 13, removalAge)
            assertEquals(CoordGrid(3295, 4239), positions[6])
            val finalAnchor = CoordGrid(3295, if (extraHit) 4239 else 4240)
            assertEquals(finalAnchor, positions[7])
            assertEquals(finalAnchor, deps.regions.normalizeCoords(parent.coords))
            assertTrue((7 until removalAge).all { positions[it] == finalAnchor })
            for (offset in 0..1) {
                val tile = room.normal[finalAnchor.translate(offset, offset)]
                assertEquals(1, deps.npcs.count { it.size == 1 && it.coords == tile })
            }
        }

    @ParameterizedTest
    @CsvSource("false, false", "false, true", "true, false", "true, true")
    fun `bulwark hits the entering big before its southwest tile enters without voiding energy`(
        blazing: Boolean,
        blockedSight: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest(
            TheatreRaid::class,
            PvNCombatScript::class,
            WeaponAttackTypesScript::class,
            entryBarrier = true,
        ) { deps, room ->
            // The game-test area index starts empty; mirror the room's multi-combat area.
            for (x in 3280..3311) for (z in 4232..4254) {
                deps.areas.registerAll(
                    CoordGrid(x, z),
                    listOf(areas.multiway.id.toShort()).iterator(),
                )
            }
            val barrier = placeMapLoc(room.normal[CoordGrid(3295, 4255)], nylocas_locs.barrier)
            player.telejump(room.normal[CoordGrid(3295, 4256)])
            advance()
            deps.raid.start(
                player,
                TheatreRaidOptions(startingWave = 25, nyloMaxHit = NyloMaxHit.AllWeapons),
            )
            player.opLoc1(barrier)
            advance()
            player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
            advanceUntil(predicate = { player.vars[tob_varbits.progress_value] == 25 })
            val target = deps.npcs.single { it.coords == room.normal[NylocasSlot.WestSouth.source] }
            player.telejump(room.normal[CoordGrid(3291, 4249)])
            // Click just before the 2x2 footprint first reaches melee range from the room.
            advanceUntil(predicate = { target.coords == room.normal[CoordGrid(3288, 4248)] })
            if (blockedSight) {
                for (z in 4248..4249) {
                    val tile = room.normal[CoordGrid(3290, z)]
                    deps.collision.add(tile.x, tile.z, tile.level, CollisionFlag.LOC_PROJ_BLOCKER)
                }
            }
            player.righthand =
                InvObj(if (blazing) objs.dinhs_blazing_bulwark else objs.dinhs_bulwark)
            VarPlayerIntMapSetter.set(player, varps.sa_energy, 1000)
            player.withProtectedAccess { specialAttackType = SpecialAttackType.Weapon }
            var hitsWhenSpent: List<Hit>? = null
            var targetWhenSpent: CoordGrid? = null
            val damage = mutableListOf<Int>()
            for (type in listOf(target.id, nylocas_npcs.big_fighting_melee.id)) {
                eventBus.subscribeKeyed(NpcHitEvents.Impact::class.java, type.toLong()) {
                    if (npc === target) damage += hit.damage
                }
            }
            eventBus.subscribeUnbound(GameLifecycle.LateCycle::class.java) {
                if (hitsWhenSpent == null && player.vars[varps.sa_energy] == 500) {
                    hitsWhenSpent = target.pendingHits()
                    targetWhenSpent = deps.regions.normalizeCoords(target.coords)
                }
            }
            player.opNpc2(target)
            advance()
            assertEquals(room.normal[CoordGrid(3289, 4248)], target.coords)
            if (blockedSight) assertFalse(deps.rays.hasLineOfSight(player.coords, target.coords))
            assertEquals(500, player.vars[varps.sa_energy])
            assertEquals(0, player.vars[varps.sa_attack])
            val hits = checkNotNull(hitsWhenSpent) { "Special never spent energy" }
            assertEquals(CoordGrid(3289, 4248), targetWhenSpent)
            assertEquals(2, hits.size)
            assertTrue(hits.all { it.damage > 0 })
            advance(ticks = 3)
            assertEquals(2, damage.size)
            assertTrue(damage.any { it > 0 })
            assertEquals(500, player.vars[varps.sa_energy])
        }

    @ParameterizedTest
    @CsvSource("false, false", "false, true", "true, false", "true, true")
    fun `wave 21 spell then melee overkill waits for both bodies before wave 22`(
        overkill: Boolean,
        moving: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest(NylocasDeaths::class, TheatreRaid::class, entryBarrier = true) {
            deps,
            room ->
            val barrier = placeMapLoc(room.normal[CoordGrid(3295, 4255)], nylocas_locs.barrier)
            player.telejump(room.normal[CoordGrid(3295, 4256)])
            advance()
            deps.raid.start(
                player,
                TheatreRaidOptions(startingWave = 21, nyloMaxHit = NyloMaxHit.AllWeapons),
            )
            player.opLoc1(barrier)
            advance()
            player.resumePauseButton(components.chatmenu_pbutton, sub = 1)
            advanceUntil(predicate = { player.vars[tob_varbits.progress_value] == 21 })
            val spawnCycle = deps.clock.cycle - 1
            val mage = deps.npcs.single { it.coords == room.normal[NylocasSlot.WestNorth.source] }
            // A surviving small from an earlier wave, already in melee range inside the room.
            val melee =
                spawnNylo(deps, room, NylocasStyle.Melee).apply {
                    aiTimer(0)
                    baseHitpointsLvl = NylocasSize.Small.hitpoints(1)
                    hitpoints = baseHitpointsLvl
                }
            melee.telejump(room.normal[CoordGrid(3291, if (moving) 4247 else 4248)])
            player.telejump(room.normal[CoordGrid(3290, 4248)])
            // Both bodies must leave to bring the population below 24. The walking mage
            // must die by wave 22's first admission check at age 8, just like a stationary small.
            repeat(18) { spawnNylo(deps, room, NylocasStyle.Melee).aiTimer(0) }
            val attacks = mutableListOf<Pair<Int, Npc>>()
            val impacts = mutableListOf<Pair<Int, Int>>()
            var removalCycle = -1
            var mageRemovalCycle = -1
            var nextWaveCycle = -1
            var removedBeforeNextWave: Boolean? = null
            var latestReport: List<String>? = null
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                attacks += deps.clock.cycle - spawnCycle to target
            }
            eventBus.subscribeKeyed(NpcHitEvents.Impact::class.java, melee.id.toLong()) {
                if (npc === melee) {
                    assertEquals(moving, npc.hasMovedPreviousCycle)
                    impacts += deps.clock.cycle - spawnCycle to hit.damage
                }
            }
            eventBus.subscribeUnbound(GameLifecycle.EndCycle::class.java) {
                latestWaveReport()?.let { latestReport = it }
            }
            eventBus.subscribeUnbound(GameLifecycle.LateCycle::class.java) {
                val age = deps.clock.cycle - 1 - spawnCycle
                if (!melee.isSlotAssigned && removalCycle == -1) removalCycle = age
                if (!mage.isSlotAssigned && mageRemovalCycle == -1) mageRemovalCycle = age
            }
            eventBus.subscribeUnbound(NpcStateEvents.Create::class.java) {
                if (nextWaveCycle == -1) {
                    nextWaveCycle = deps.clock.cycle - spawnCycle
                    removedBeforeNextWave = !melee.isSlotAssigned
                }
            }
            val spell = checkNotNull(deps.spells.getObjSpell(objs.spell_ice_blitz))
            val hp = melee.hitpoints
            player.withProtectedAccess {
                delay(1)
                assertTrue(player.distanceTo(mage) <= 10)
                deps.combat.attack(this, mage, CombatAttack.Spell(null, spell, false))
                assertEquals(player.currentMapClock + 5, player.actionDelay)
            }
            advance(ticks = 5)
            assertTrue(deps.attacks.isAttackDelayed(player))
            player.clearInteractionRoute()
            if (moving) melee.walk(room.normal[CoordGrid(3291, 4251)])
            player.withProtectedAccess {
                delay(1)
                assertFalse(deps.attacks.isAttackDelayed(player))
                assertEquals(room.normal[CoordGrid(3291, 4248)], melee.coords)
                assertEquals(moving, melee.hasMovedThisCycle)
                assertEquals(1, player.distanceTo(melee))
                player.righthand =
                    InvObj(
                        if (overkill) special_weapon_objs.sulphur_blades else objs.scythe_of_vitur
                    )
                deps.combat.attack(this, melee, meleeAttack().copy(weapon = player.righthand))
            }
            advance(ticks = 7)
            assertEquals(listOf(1, 6), attacks.map { it.first })
            assertTrue(attacks[0].second === mage)
            assertTrue(attacks[1].second === melee)
            assertEquals(if (overkill) listOf(hp, 0) else listOf(hp), impacts.map { it.second })
            assertEquals(if (overkill) 8 else 9, removalCycle)
            assertEquals(8, mageRemovalCycle)
            assertEquals(if (overkill) 8 else 12, nextWaveCycle)
            assertEquals(true, removedBeforeNextWave)
            assertEquals(if (overkill) "1" else "0", checkNotNull(latestReport)[6])
        }

    @ParameterizedTest
    @CsvSource("false", "true")
    fun `report counts one attack kills from both scythe and sulphur blade splats`(
        sulphur: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest(TheatreRaid::class) { deps, room ->
            deps.raid.start(player, TheatreRaidOptions(nyloMaxHit = NyloMaxHit.AllWeapons))
            deps.raid.beginRoom(room)
            val size = if (sulphur) NylocasSize.Small else NylocasSize.Big
            val target = spawnNylo(deps, room, NylocasStyle.Melee, size)
            player.righthand =
                InvObj(if (sulphur) special_weapon_objs.sulphur_blades else objs.scythe_of_vitur)
            val attack = meleeAttack().copy(weapon = player.righthand)
            val maxHit =
                deps.attacks.calculateMeleeMaxHit(player, target, attack.type, attack.style, 1.0)
            val hp = (if (sulphur) maxHit else maxHit + maxHit / 2) - 1
            target.hitpoints = hp
            target.baseHitpointsLvl = hp
            var report: List<String>? = null
            eventBus.subscribeUnbound(GameLifecycle.EndCycle::class.java) {
                latestWaveReport()?.let { report = it }
            }
            random.next = 0
            player.withProtectedAccess { deps.combat.attack(this, target, attack) }
            val hits = target.pendingHits()
            assertEquals(2, hits.size)
            assertTrue(hits.first().damage < hp)
            assertEquals(hp + 1, hits.sumOf { it.damage })
            assertNotNull(hits.first().attackId)
            assertEquals(hits.first().attackId, hits.last().attackId)
            advance(ticks = 3)
            val fields = checkNotNull(report)
            val offset = if (sulphur) 8 else 10
            assertEquals(listOf("1", "1"), fields.subList(offset, offset + 2))
            val luckOffset = if (sulphur) 27 else 30
            assertEquals(listOf("1", "1", "1000000"), fields.subList(luckOffset, luckOffset + 3))
            assertEquals("500000", fields.last())
        }

    @Test
    fun GameTestState
        .`max hit mode applies to each scythe splat and matching chin splash victim`() =
        runDamageTest { deps, room ->
            deps.raid.start(player, TheatreRaidOptions(nyloMaxHit = NyloMaxHit.AllWeapons))
            val big = spawnNylo(deps, room, NylocasStyle.Melee, NylocasSize.Big)
            player.righthand = InvObj(objs.scythe_of_vitur)
            val maxHit =
                deps.attacks.calculateMeleeMaxHit(
                    player,
                    big,
                    MeleeAttackType.Crush,
                    MeleeAttackStyle.Accurate,
                    1.0,
                )
            random.next = 0
            player.withProtectedAccess {
                val weapon = checkNotNull(deps.weapons.getMelee(player.righthand))
                weapon.attack(this, big, meleeAttack())
            }
            assertEquals(listOf(maxHit, maxHit / 2), big.pendingHits().map { it.damage })
            deps.npcRepo.del(big, Int.MAX_VALUE)
            val targets = mixedGroup(deps, room)
            random.next = 9_999
            throwChin(deps, targets.getValue(NylocasStyle.Magic))
            val ranged = targets.getValue(NylocasStyle.Ranged)
            // Shared accuracy misses on the wrong-style primary; the matching victim still maxes.
            val rangedMax =
                deps.attacks.calculateRangedMaxHit(
                    player,
                    ranged,
                    RangedAttackType.Heavy,
                    RangedAttackStyle.Rapid,
                    1.0,
                    0,
                )
            assertEquals(rangedMax, ranged.pendingHits().single().damage)
            for (style in listOf(NylocasStyle.Melee, NylocasStyle.Magic)) {
                assertEquals(0, targets.getValue(style).pendingHits().single().damage)
            }
        }

    @Test
    fun GameTestState
        .`all weapons max hit correct styles without bypassing nulls or other raids`() =
        runDamageTest { deps, room ->
            deps.raid.start(player, TheatreRaidOptions(nyloMaxHit = NyloMaxHit.AllWeapons))
            for (style in NylocasStyle.entries) {
                val npc = spawnNylo(deps, room, style)
                random.next = 9_999
                when (style) {
                    NylocasStyle.Melee -> {
                        assertTrue(
                            deps.attacks.rollMeleeAccuracy(player, npc, null, null, null, 1.0)
                        )
                        random.next = 0
                        assertEquals(
                            deps.attacks.calculateMeleeMaxHit(player, npc, null, null, 1.0),
                            deps.attacks.rollMeleeMaxHit(player, npc, null, null, 1.0),
                        )
                    }
                    NylocasStyle.Ranged -> {
                        assertTrue(
                            deps.attacks.rollRangedAccuracy(player, npc, null, null, null, 1.0)
                        )
                        random.next = 0
                        assertEquals(
                            deps.attacks.calculateRangedMaxHit(player, npc, null, null, 1.0, 0),
                            deps.attacks.rollRangedMaxHit(player, npc, null, null, 1.0, 0),
                        )
                    }
                    NylocasStyle.Magic -> {
                        assertTrue(deps.attacks.rollStaffAccuracy(player, npc, null, 1.0))
                        random.next = 0
                        assertEquals(
                            deps.attacks.calculateStaffMaxHit(player, npc, 30, 1.0),
                            deps.attacks.rollStaffMaxHit(player, npc, 30, 1.0),
                        )
                        assertEquals(
                            30,
                            deps.attacks.rollSpellMaxHit(
                                player,
                                npc,
                                objs.spell_ice_barrage,
                                Spellbook.Ancients,
                                30,
                                5,
                                false,
                            ),
                        )
                    }
                }
                val wrong = if (style == NylocasStyle.Melee) HitType.Ranged else HitType.Melee
                assertFalse(deps.attacks.canDamage(player, npc, wrong))
                val correct =
                    when (style) {
                        NylocasStyle.Melee -> HitType.Melee
                        NylocasStyle.Ranged -> HitType.Ranged
                        NylocasStyle.Magic -> HitType.Magic
                    }
                assertFalse(deps.attacks.alwaysMaxHit(player, npc, correct))
            }
            val otherRoom = createRegion(NylocasRoom.template)
            val other = spawnNylo(deps, otherRoom, NylocasStyle.Melee)
            assertFalse(deps.attacks.alwaysMaxHit(player, other, HitType.Melee))
            val outsider = registerPlayer(coords = player.coords)
            val fresh = spawnNylo(deps, room, NylocasStyle.Melee)
            assertFalse(deps.attacks.alwaysMaxHit(outsider, fresh, HitType.Melee))
        }

    @Test
    fun GameTestState
        .`slow max hits use five tick boundary and rapid speed with spells at cast speed`() =
        runDamageTest { deps, room ->
            deps.raid.start(player, TheatreRaidOptions(nyloMaxHit = NyloMaxHit.SlowWeapons))
            val ranged = spawnNylo(deps, room, NylocasStyle.Ranged)
            // Seercull: five ticks on Accurate, four on Rapid.
            player.righthand = InvObj(findObjType { it.id == 6724 }.single())
            VarPlayerIntMapSetter.set(player, varps.com_mode, 0)
            assertTrue(deps.attacks.alwaysMaxHit(player, ranged, HitType.Ranged))
            random.next = 0
            assertEquals(40, deps.attacks.rollDamage(player, ranged, HitType.Ranged, 40))
            VarPlayerIntMapSetter.set(player, varps.com_mode, 1)
            assertFalse(deps.attacks.alwaysMaxHit(player, ranged, HitType.Ranged))
            random.next = 0
            assertEquals(1, deps.attacks.rollDamage(player, ranged, HitType.Ranged, 40))
            // Godswords remain eligible at six ticks.
            val melee = spawnNylo(deps, room, NylocasStyle.Melee)
            player.righthand = InvObj(findObjType { it.id == 11802 }.single())
            assertTrue(deps.attacks.alwaysMaxHit(player, melee, HitType.Melee))
            // Cast speed governs spell damage even with a faster weapon equipped.
            val magic = spawnNylo(deps, room, NylocasStyle.Magic)
            player.righthand = InvObj(objs.black_chinchompa)
            assertFalse(deps.attacks.alwaysMaxHit(player, magic, HitType.Magic))
            assertTrue(
                deps.attacks.rollSpellAccuracy(
                    player,
                    magic,
                    objs.spell_ice_barrage,
                    Spellbook.Ancients,
                    false,
                )
            )
            random.next = 0
            assertEquals(
                30,
                deps.attacks.rollSpellMaxHit(
                    player,
                    magic,
                    objs.spell_ice_barrage,
                    Spellbook.Ancients,
                    30,
                    5,
                    false,
                ),
            )
            assertEquals(
                0,
                deps.attacks.rollSpellMaxHit(
                    player,
                    magic,
                    objs.spell_ice_barrage,
                    Spellbook.Ancients,
                    30,
                    4,
                    false,
                ),
            )
        }

    @Test
    fun GameTestState
        .`every thrall style attempts every nylo style and wrong styles land zero without nulling`() =
        runDamageTest(Thralls::class) { deps, room ->
            prepareThralls()
            val hits = mutableMapOf<Npc, MutableList<Hit>>()
            for (style in NylocasStyle.entries) {
                val type = nylocas_npcs.incoming(NylocasSize.Small, style)
                eventBus.subscribeKeyed(NpcHitEvents.Impact::class.java, type.id.toLong()) {
                    hits.getOrPut(npc, ::mutableListOf).add(hit)
                }
            }
            for ((button, thrallStyle) in
                listOf(
                    thrall_components.ghost to NylocasStyle.Magic,
                    thrall_components.skeleton to NylocasStyle.Ranged,
                    thrall_components.zombie to NylocasStyle.Melee,
                )) {
                val targets =
                    NylocasStyle.entries.associateWith { style ->
                        spawnNylo(deps, room, style).apply {
                            aiTimer(0)
                            baseHitpointsLvl = 1000
                            hitpoints = 1000
                        }
                    }
                player.telejump(targets.values.first().coords.translateZ(-1))
                player.ifButton(button)
                advance()
                for ((style, target) in targets) {
                    eventBus.publish(PlayerAttackTarget(player, target))
                    if (style == thrallStyle) random.next = 3
                    advance(ticks = 6)
                    val impacts = hits.getValue(target)
                    assertTrue(impacts.isNotEmpty())
                    assertTrue(impacts.all { it.isThrall })
                    if (style == thrallStyle) assertTrue(impacts.any { it.damage > 0 })
                    else {
                        assertTrue(impacts.all { it.damage == 0 })
                        assertEquals(1000, target.hitpoints)
                        assertTrue(roll(deps, target, style) > 0)
                    }
                }
                for (target in targets.values) deps.npcRepo.del(target, Int.MAX_VALUE)
            }
        }

    @ParameterizedTest
    @CsvSource("false, false", "true, false", "true, true")
    fun `only a matching thrall hit clamped after a player kill speeds up death`(
        thrall: Boolean,
        matching: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest(Thralls::class, NylocasDeaths::class) { deps, room ->
            prepareThralls()
            val style = if (matching) NylocasStyle.Melee else NylocasStyle.Magic
            val target = spawnNylo(deps, room, style).apply { aiTimer(0) }
            player.telejump(target.coords.translateZ(-1))
            val impacts = mutableListOf<Int>()
            eventBus.subscribeKeyed(NpcHitEvents.Impact::class.java, target.id.toLong()) {
                impacts += hit.damage
            }
            val hp = target.hitpoints
            eventBus.publish(PlayerAttackTarget(player, target))
            if (thrall) player.ifButton(thrall_components.zombie)
            random.next = 3
            advance(ticks = 3)
            // Both hits land together. Only positive thrall damage can be clamped by the kill.
            target.queueHit(
                player,
                delay = 2,
                if (matching) HitType.Melee else HitType.Magic,
                damage = hp,
            )
            advance()
            if (thrall)
                assertTrue(
                    target.pendingHits().any { it.isThrall && it.damage == if (matching) 3 else 0 }
                )
            advance()
            assertEquals(0, target.hitpoints)
            assertEquals(if (thrall) listOf(hp, 0) else listOf(hp), impacts)
            assertEquals(thrall && matching, target.isDelayed)
        }

    private fun GameTestScope.prepareThralls() {
        player.setCurrentLevel(stats.prayer, 99)
        player.inv[1] = InvObj(findObjType { it.id == 25818 }.single())
        VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Arceuus.varValue)
        player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
    }

    @Test
    fun GameTestState.`thralls respect current style without nulling their owner`() =
        runDamageTest { deps, room ->
            for (style in NylocasStyle.entries) {
                val npc = spawnNylo(deps, room, style)
                val required =
                    when (style) {
                        NylocasStyle.Melee -> HitType.Melee
                        NylocasStyle.Ranged -> HitType.Ranged
                        NylocasStyle.Magic -> HitType.Magic
                    }
                for (attack in listOf(HitType.Melee, HitType.Ranged, HitType.Magic)) {
                    val check = PlayerAttackCheck(player, npc, attack, isThrall = true)
                    eventBus.publish(check)
                    assertEquals(attack == required, check.allowed)
                }
                assertTrue(roll(deps, npc, style) > 0)
            }
        }

    @ParameterizedTest
    @CsvSource("Small, false", "Small, true", "Big, false", "Big, true")
    fun `every form accepts only matching attacks and wrong styles permanently null the attacker`(
        size: NylocasSize,
        fighting: Boolean,
        state: GameTestState,
    ) =
        state.runDamageTest { deps, room ->
            val teammate = registerPlayer(player.coords)
            for (style in NylocasStyle.entries) {
                for (attack in NylocasStyle.entries) {
                    val npc = spawnNylo(deps, room, style, size, fighting)
                    assertFalse(deps.behaviour.isNulled(npc, player))
                    assertFalse(deps.behaviour.isNulled(npc, teammate))
                    val damage = roll(deps, npc, attack)
                    if (style == attack) {
                        assertTrue(damage > 0)
                        assertFalse(deps.behaviour.isNulled(npc, player))
                    } else {
                        assertEquals(0, damage)
                        assertTrue(deps.behaviour.isNulled(npc, player))
                        assertFalse(deps.behaviour.isNulled(npc, teammate))
                        assertEquals(0, roll(deps, npc, style))
                        assertTrue(roll(deps, npc, style, teammate) > 0)
                        val fresh = spawnNylo(deps, room, style, size, fighting)
                        assertFalse(deps.behaviour.isNulled(fresh, player))
                        assertTrue(roll(deps, fresh, style) > 0)
                    }
                }
            }
        }

    @ParameterizedTest
    @CsvSource("Small", "Big")
    fun `only subsequent nulled attacks play the incorrect buzzer sound`(
        size: NylocasSize,
        state: GameTestState,
    ) =
        state.runDamageTest { deps, room ->
            val npc = spawnNylo(deps, room, NylocasStyle.Melee, size)
            val teammate = registerPlayer(player.coords)
            val teammateClient = teammate.client as CaptureClient
            client.clearOutgoing()
            teammateClient.clearOutgoing()
            npc.pendingSpotanims.clear()

            // An accurate-style attack and a normal miss do not indicate immunity.
            assertTrue(roll(deps, npc, NylocasStyle.Melee) > 0)
            random.next = 9_999
            assertFalse(deps.attacks.rollMeleeAccuracy(player, npc, null, null, null, 1.0))
            assertTrue(npc.pendingSpotanims.isEmpty())
            assertTrue(client.hasNone<SynthSound>())

            // The entire attack that first nulls the target is silent, including later splats.
            assertEquals(0, roll(deps, npc, NylocasStyle.Ranged))
            assertEquals(0, roll(deps, npc, NylocasStyle.Melee))
            assertTrue(client.hasNone<SynthSound>())
            assertTrue(npc.pendingSpotanims.isEmpty())

            advance()
            client.clearOutgoing()
            npc.pendingSpotanims.clear()
            assertEquals(0, roll(deps, npc, NylocasStyle.Melee))
            assertEquals(List(2) { SynthSound(2268, 1, 0) }, client.filterIsInstance<SynthSound>())
            val orb = EntitySpotanim(npc.pendingSpotanims.single())
            assertEquals(1558, orb.id)
            assertEquals(constants.spotanim_slot_combat, orb.slot)
            assertEquals(0, orb.delay)
            assertEquals(0, orb.height)
            assertTrue(teammateClient.hasNone<SynthSound>())

            // Further splats on the same tick do not duplicate the cue or affect teammates.
            assertEquals(0, roll(deps, npc, NylocasStyle.Melee))
            assertEquals(2, client.countOf<SynthSound>())
            assertEquals(1, npc.pendingSpotanims.size)
            assertTrue(roll(deps, npc, NylocasStyle.Melee, teammate) > 0)
            assertTrue(teammateClient.hasNone<SynthSound>())

            advance()
            client.clearOutgoing()
            npc.pendingSpotanims.clear()
            assertEquals(0, roll(deps, npc, NylocasStyle.Melee))
            assertEquals(List(2) { SynthSound(2268, 1, 0) }, client.filterIsInstance<SynthSound>())
            assertEquals(1558, EntitySpotanim(npc.pendingSpotanims.single()).id)
        }

    @Test
    fun GameTestState.`a correct style miss does not null the target`() =
        runDamageTest { deps, room ->
            val npc = spawnNylo(deps, room, NylocasStyle.Melee)
            random.next = 9_999
            assertFalse(deps.attacks.rollMeleeAccuracy(player, npc, null, null, null, 1.0))
            assertTrue(roll(deps, npc, NylocasStyle.Melee) > 0)
        }

    @Test
    fun GameTestState.`powered staff and spell attacks share magic restrictions`() =
        runDamageTest { deps, room ->
            for (style in NylocasStyle.entries) {
                val npc = spawnNylo(deps, room, style)
                random.next = 0
                val expected = style == NylocasStyle.Magic
                assertEquals(expected, deps.attacks.rollStaffAccuracy(player, npc, null, 1.0))
                assertEquals(
                    expected,
                    deps.attacks.rollSpellAccuracy(
                        player,
                        npc,
                        objs.spell_ice_barrage,
                        Spellbook.Ancients,
                        false,
                    ),
                )
                if (!expected) assertEquals(0, roll(deps, npc, style))
            }
        }

    @Test
    fun GameTestState.`nulling survives a flicker for only that player and NPC`() =
        runDamageTest { deps, room ->
            val npc = spawnNylo(deps, room, NylocasStyle.Magic, nextStyle = NylocasStyle.Melee)
            assertEquals(0, roll(deps, npc, NylocasStyle.Ranged))
            advance(ticks = 6)
            assertEquals(nylocas_npcs.small_melee.id, npc.visType.id)
            assertEquals(0, roll(deps, npc, NylocasStyle.Melee))
            val teammate = registerPlayer(player.coords)
            assertTrue(roll(deps, npc, NylocasStyle.Melee, teammate) > 0)
        }

    @Test
    fun GameTestState.`chinchompa AOE damages ranged targets and nulls other styles`() =
        runDamageTest { deps, room ->
            val targets = mixedGroup(deps, room)
            val primary = targets.getValue(NylocasStyle.Magic)
            random.next = 0
            throwChin(deps, primary)
            assertAreaDamage(deps, targets, NylocasStyle.Ranged)
        }

    @Test
    fun GameTestState.`bulwark sweep damages melee targets and nulls other styles`() =
        runDamageTest { deps, room ->
            val targets = mixedGroup(deps, room)
            val primary = targets.getValue(NylocasStyle.Ranged)
            bash(deps, primary)
            assertEquals(listOf(0, 0), primary.pendingHits().map { it.damage })
            assertTrue(client.hasNone<SynthSound>())
            assertTrue(targets.values.all { it.pendingSpotanims.isEmpty() })
            assertAreaDamage(deps, targets, NylocasStyle.Melee)

            // End the first special's continued combat before scheduling the next attack.
            deps.attacks.stopCombat(player)
            player.clearInteractionRoute()
            advance()
            client.clearOutgoing()
            for (npc in targets.values) npc.pendingSpotanims.clear()
            bash(deps, primary)
            assertEquals(4, client.countOf<SynthSound> { it.id == 2268 })
            assertEquals(
                1,
                primary.pendingSpotanims.map { EntitySpotanim(it) }.count { it.id == 1558 },
            )
            assertAreaDamage(deps, targets, NylocasStyle.Melee, warnings = true)
        }

    @ParameterizedTest
    @CsvSource(
        "WestNorth, Small",
        "WestNorth, Big",
        "EastNorth, Small",
        "EastNorth, Big",
        "SouthWest, Small",
        "SouthWest, Big",
    )
    fun `bulwark hits lane nylos and preserves style nulling through room entry`(
        slot: NylocasSlot,
        size: NylocasSize,
        state: GameTestState,
    ) =
        state.runDamageTest { deps, room ->
            val lane =
                when (slot) {
                    NylocasSlot.WestNorth -> CoordGrid(3289, 4249)
                    NylocasSlot.EastNorth -> CoordGrid(3302, 4249)
                    else -> CoordGrid(3295, 4242)
                }
            val inside =
                when (slot) {
                    NylocasSlot.WestNorth -> lane.translateX(1)
                    NylocasSlot.EastNorth -> lane.translateX(-1)
                    else -> lane.translateZ(1)
                }
            player.telejump(room.normal[inside])
            val primary = spawnNylo(deps, room, NylocasStyle.Melee)
            val candidate = spawnNylo(deps, room, NylocasStyle.Magic, size)
            advance()
            primary.aiTimer(0)
            candidate.aiTimer(0)
            primary.telejump(deps.collision, room.normal[inside.translateZ(1)])
            candidate.telejump(deps.collision, room.normal[lane])
            for (tile in listOf(player.coords, primary.coords, candidate.coords)) {
                allocZoneCollision(tile)
                deps.areas.registerAll(
                    deps.regions.normalizeCoords(tile),
                    listOf(areas.multiway.id.toShort()).iterator(),
                )
            }
            bash(deps, primary)
            assertEquals(2, primary.pendingHits().size)
            assertTrue(primary.pendingHits().all { it.damage > 0 })
            assertEquals(listOf(0), candidate.pendingHits().map { it.damage })
            // A lane NPC is eligible as the primary too, but style restrictions still apply.
            bash(deps, candidate)
            assertEquals(List(3) { 0 }, candidate.pendingHits().map { it.damage })
            assertEquals(0, roll(deps, candidate, NylocasStyle.Magic))

            candidate.telejump(deps.collision, room.normal[inside])
            bash(deps, primary)
            assertEquals(List(4) { 0 }, candidate.pendingHits().map { it.damage })
            assertEquals(0, roll(deps, candidate, NylocasStyle.Magic))
        }

    @ParameterizedTest
    @CsvSource("ice", "blood")
    fun `barrage checks each style without freezing or healing from nulled targets`(
        spellName: String,
        state: GameTestState,
    ) =
        state.runDamageTest { deps, room ->
            val targets = mixedGroup(deps, room)
            // Null the matching mage as well: no target may now take damage or heal the caster.
            assertEquals(0, roll(deps, targets.getValue(NylocasStyle.Magic), NylocasStyle.Melee))
            player.setCurrentLevel(stats.hitpoints, 50)
            val spellObj =
                if (spellName == "ice") objs.spell_ice_barrage else objs.spell_blood_barrage
            cast(deps, targets.getValue(NylocasStyle.Melee), spellObj)
            assertTrue(targets.values.all { it.pendingHits().single().damage == 0 })
            assertTrue(targets.values.none { it.isFrozen() })
            assertEquals(50, player.stats[stats.hitpoints])
            for ((style, npc) in targets) assertEquals(0, roll(deps, npc, style))
        }

    @Test
    fun GameTestState.`barrage can damage a mage when the primary has the wrong style`() =
        runDamageTest { deps, room ->
            val targets = mixedGroup(deps, room)
            cast(deps, targets.getValue(NylocasStyle.Ranged), objs.spell_ice_barrage)
            assertAreaDamage(deps, targets, NylocasStyle.Magic)
        }

    @Test
    fun GameTestState.`a missed chinchompa nulls wrong styles without nulling ranged victims`() =
        runDamageTest { deps, room ->
            val targets = mixedGroup(deps, room)
            random.next = 9_999
            throwChin(deps, targets.getValue(NylocasStyle.Magic))
            for ((style, npc) in targets) {
                assertEquals(0, npc.pendingHits().single().damage)
                if (style == NylocasStyle.Ranged) assertTrue(roll(deps, npc, style) > 0)
                else assertEquals(0, roll(deps, npc, style))
            }
        }

    @Test
    fun GameTestState.`scythe sweep checks every Nylocas style`() = runDamageTest { deps, room ->
        val targets = mixedGroup(deps, room)
        player.telejump(targets.getValue(NylocasStyle.Ranged).coords.translateZ(-1))
        allocZoneCollision(player.coords)
        deps.areas.registerAll(
            deps.regions.normalizeCoords(player.coords),
            listOf(areas.multiway.id.toShort()).iterator(),
        )
        player.righthand = InvObj(objs.scythe_of_vitur)
        random.next = 0
        player.withProtectedAccess {
            val weapon = checkNotNull(deps.weapons.getMelee(player.righthand))
            weapon.attack(this, targets.getValue(NylocasStyle.Ranged), meleeAttack())
        }
        assertAreaDamage(deps, targets, NylocasStyle.Melee)
    }

    @Test
    fun GameTestState.`split children do not inherit their parent nulling`() =
        runDamageTest { deps, room ->
            val parent = spawnNylo(deps, room, NylocasStyle.Melee, NylocasSize.Big)
            assertEquals(0, roll(deps, parent, NylocasStyle.Magic))
            val before = deps.npcs.toSet()
            deps.behaviour.completeDeath(parent)
            val children = deps.npcs.filter { it !in before }
            assertEquals(2, children.size)
            for (child in children) {
                val style =
                    NylocasStyle.entries.single {
                        nylocas_npcs.incoming(NylocasSize.Small, it).id == child.visType.id
                    }
                assertTrue(roll(deps, child, style) > 0)
            }
        }

    private fun GameTestScope.bash(deps: Dependencies, target: Npc) {
        player.righthand = InvObj(objs.dinhs_bulwark)
        random.next = 0
        player.withProtectedAccess {
            val special =
                checkNotNull(deps.specials[InvObj(objs.dinhs_bulwark)]) as SpecialAttack.Melee
            special.attack(this, target, meleeAttack())
        }
    }

    private fun GameTestScope.throwChin(deps: Dependencies, target: Npc) {
        player.righthand = InvObj(objs.black_chinchompa, 20)
        player.withProtectedAccess {
            val weapon = checkNotNull(deps.weapons.getRanged(InvObj(objs.black_chinchompa)))
            weapon.attack(
                this,
                target,
                CombatAttack.Ranged(
                    checkNotNull(player.righthand),
                    RangedAttackType.Heavy,
                    RangedAttackStyle.Rapid,
                ),
            )
        }
    }

    private fun GameTestScope.cast(deps: Dependencies, target: Npc, spellObj: ObjType) {
        random.next = 0
        random.then = 10
        val spell = checkNotNull(deps.spells.getObjSpell(spellObj))
        val attack = CombatAttack.Spell(null, spell, false)
        player.withProtectedAccess {
            checkNotNull(deps.spellAttacks[spellObj]).attack(this, target, attack)
        }
    }

    private fun GameTestScope.assertAreaDamage(
        deps: Dependencies,
        targets: Map<NylocasStyle, Npc>,
        matching: NylocasStyle,
        warnings: Boolean = false,
    ) {
        for ((style, npc) in targets) {
            assertTrue(npc.pendingHits().isNotEmpty())
            if (style == matching) {
                assertTrue(npc.pendingHits().all { it.damage > 0 })
                assertTrue(
                    npc.pendingSpotanims
                        .map { EntitySpotanim(it) }
                        .none { it.id == nylocas_spots.shielded.id }
                )
            } else {
                assertTrue(npc.pendingHits().all { it.damage == 0 })
                val orbs =
                    npc.pendingSpotanims
                        .map { EntitySpotanim(it) }
                        .filter { it.id == nylocas_spots.shielded.id }
                assertEquals(if (warnings) 1 else 0, orbs.size)
                if (warnings) assertEquals(constants.spotanim_slot_combat, orbs.single().slot)
                assertEquals(0, roll(deps, npc, style))
            }
        }
    }

    private fun GameTestScope.mixedGroup(deps: Dependencies, room: Region): Map<NylocasStyle, Npc> {
        val targets = NylocasStyle.entries.associateWith { spawnNylo(deps, room, it) }
        advance()
        for (npc in targets.values) npc.aiTimer(0)
        for (tile in (targets.values.map { it.coords } + player.coords).distinct()) {
            allocZoneCollision(tile)
            deps.areas.registerAll(
                deps.regions.normalizeCoords(tile),
                listOf(areas.multiway.id.toShort()).iterator(),
            )
        }
        return targets
    }

    private fun GameTestScope.spawnNylo(
        deps: Dependencies,
        room: Region,
        style: NylocasStyle,
        size: NylocasSize = NylocasSize.Small,
        fighting: Boolean = false,
        nextStyle: NylocasStyle? = null,
    ): Npc {
        val type =
            if (fighting) nylocas_npcs.fighting(size, style) else nylocas_npcs.incoming(size, style)
        val npc = Npc(deps.npcTypes[type], room.normal[CoordGrid(3295, 4248)])
        npc.mode = NpcMode.None
        npc.setHunt(0)
        deps.behaviour.add(
            npc,
            room,
            NylocasSlot.WestNorth,
            NylocasSpawn(size, style, NylocasPillar.NorthWest, styleAt5 = nextStyle),
            1,
        )
        deps.npcRepo.add(npc, Int.MAX_VALUE)
        npc.respawns = false
        return npc
    }

    private fun GameTestScope.roll(
        deps: Dependencies,
        npc: Npc,
        style: NylocasStyle,
        source: Player = player,
    ): Int {
        source.setCurrentLevel(stats.attack, 99)
        source.setCurrentLevel(stats.strength, 99)
        source.setCurrentLevel(stats.ranged, 99)
        source.setCurrentLevel(stats.magic, 99)
        random.next = 0
        return when (style) {
            NylocasStyle.Melee -> deps.attacks.rollMeleeDamage(source, npc, meleeAttack())
            NylocasStyle.Ranged ->
                deps.attacks.rollRangedDamage(
                    source,
                    npc,
                    CombatAttack.Ranged(
                        InvObj(objs.black_chinchompa),
                        RangedAttackType.Heavy,
                        RangedAttackStyle.Rapid,
                    ),
                )
            NylocasStyle.Magic ->
                if (deps.attacks.rollStaffAccuracy(source, npc, null, 1.0))
                    deps.attacks.rollStaffMaxHit(source, npc, 30, 1.0)
                else 0
        }
    }

    private fun meleeAttack() =
        CombatAttack.Melee(
            null,
            MeleeAttackType.Crush,
            MeleeAttackStyle.Accurate,
            CombatStance.Stance1,
        )

    private fun Npc.pendingHits(): List<Hit> = buildList {
        val iterator = queueList.iterator() ?: return@buildList
        while (iterator.hasNext()) {
            val args = iterator.next().args
            if (args is Hit) add(args)
        }
        iterator.cleanUp()
    }

    private fun GameTestScope.latestWaveReport(): List<String>? {
        val messages = client.filterIsInstance<MessageGame>().map { it.message }
        messages
            .lastOrNull { it.startsWith("LNW4 ") }
            ?.let {
                return it.split(" ")
            }
        val fragments = messages.filter { it.startsWith("LNF1 ") }.map { it.split(" ", limit = 6) }
        val last = fragments.lastOrNull() ?: return null
        val snapshot = fragments.filter { it[1] == last[1] && it[2] == last[2] }
        check(snapshot.size == last[4].toInt()) { "Incomplete wave report fragments" }
        return snapshot.sortedBy { it[3].toInt() }.joinToString("") { it[5] }.split(" ")
    }

    private fun GameTestState.runDamageTest(
        vararg extraScripts: KClass<out PluginScript>,
        entryBarrier: Boolean = false,
        testBody: GameTestScope.(Dependencies, Region) -> Unit,
    ) =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            NylocasEncounter::class,
            specialAttackScript,
            NpcHitScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
            WeaponAttackStylesScript::class,
            *extraScripts,
        ) { deps ->
            with(deps.chins) { deps.weaponRepo.register(deps.weaponManager) }
            with(deps.scythe) { deps.weaponRepo.register(deps.weaponManager) }
            with(deps.sulphurBlades) { deps.weaponRepo.register(deps.weaponManager) }
            with(deps.bulwark) { deps.specialRepo.register(deps.specialManager) }
            with(deps.ancients) { deps.spellRepo.register(deps.spellManager) }
            if (entryBarrier) placeMapLoc(CoordGrid(3295, 4255), nylocas_locs.barrier)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4244)])
            for (stat in
                listOf(stats.hitpoints, stats.attack, stats.strength, stats.ranged, stats.magic)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            VarPlayerIntMapSetter.set(player, varbits.spellbook, 1)
            player.inv[0] = InvObj(objs.rune_pouch)
            testBody(deps, room)
        }

    internal class Dependencies
    @Inject
    constructor(
        val raid: TheatreRaid,
        val clock: MapClock,
        internal val combat: PvNCombat,
        val behaviour: NylocasBehaviour,
        val npcRepo: NpcRepository,
        val npcs: NpcList,
        val npcTypes: NpcTypeList,
        val attacks: PlayerAttackManager,
        val areas: AreaIndex,
        val collision: CollisionFlagMap,
        val rays: RayCastValidator,
        val regions: RegionRegistry,
        val chins: BlackChinchompaWeapons,
        val scythe: ScytheOfViturWeapons,
        val sulphurBlades: SulphurBladesWeapons,
        val eye: EyeOfAyakWeapons,
        val weapons: WeaponRegistry,
        val weaponRepo: WeaponRepository,
        val weaponManager: WeaponAttackManager,
        val bulwark: DinhsBulwarkSpecialAttack,
        val zaryte: ZaryteCrossbowSpecialAttack,
        val specials: SpecialAttackRegistry,
        val specialRepo: SpecialAttackRepository,
        val specialManager: SpecialAttackManager,
        val ancients: AncientSpells,
        val spells: MagicSpellRegistry,
        val spellAttacks: SpellAttackRegistry,
        val spellRepo: SpellAttackRepository,
        val spellManager: SpellAttackManager,
    )

    private companion object {
        @Suppress("UNCHECKED_CAST")
        val specialAttackScript =
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as KClass<out PluginScript>
    }

    private object TestModule : AbstractModule() {
        override fun configure() {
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
