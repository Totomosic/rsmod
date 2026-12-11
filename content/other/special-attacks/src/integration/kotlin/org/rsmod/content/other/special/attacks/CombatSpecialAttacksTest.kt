package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.sound.SynthSound
import net.rsprot.protocol.game.outgoing.zone.payload.MapProjAnimV2
import net.rsprot.protocol.game.outgoing.zone.payload.SoundArea
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.CombatStance
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.combat.commons.styles.RangedAttackStyle
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.commons.types.RangedAttackType
import org.rsmod.api.combat.formulas.accuracy.melee.PvNMeleeAccuracy
import org.rsmod.api.combat.formulas.accuracy.ranged.PvNRangedAccuracy
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.npcs
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.walktriggers
import org.rsmod.api.freeze.FreezeScript
import org.rsmod.api.freeze.isFreezeImmune
import org.rsmod.api.freeze.isFrozen
import org.rsmod.api.freeze.remainingFreezeCycles
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.isProtectionPrayerDisabled
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackModule as ApiSpecialAttackModule
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.capture.CaptureClient
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.other.special.attacks.configs.special_objs
import org.rsmod.content.other.special.attacks.configs.special_spots
import org.rsmod.content.other.special.attacks.ranged.EvokeVarbits
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.spot.EntitySpotanim
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.util.ParamMap
import org.rsmod.game.type.walktrig.isType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

@Execution(ExecutionMode.SAME_THREAD)
class CombatSpecialAttacksTest {
    @ParameterizedTest
    @CsvSource("0, 777, 110", "1, 246, 54", "2, 500, 110", "3, 199, 43")
    fun `Evoke rolls double accuracy and uses ruby bolts for every quiver`(
        quiver: Int,
        hp: Int,
        expected: Int,
        state: GameTestState,
    ) =
        state.runSpecialsTest { deps ->
            val npc = spawnDummy()
            npc.baseHitpointsLvl = hp
            npc.hitpoints = hp
            player.righthand = InvObj(special_objs.zaryte_crossbow)
            player.stats[stats.ranged] = 99
            player.stats[stats.hitpoints] = 89
            val ammo =
                listOf(
                    null,
                    objs.rune_arrow,
                    special_objs.ruby_bolts_e,
                    special_objs.ruby_dragon_bolts_e,
                )[quiver]
            player.quiver = ammo?.let { InvObj(it, 3) }
            fun chance(multiplier: Double) =
                deps.rangedAccuracy.getHitChance(
                    player,
                    npc,
                    RangedAttackType.Heavy,
                    RangedAttackStyle.Rapid,
                    RangedAttackType.Heavy,
                    multiplier,
                )
            val roll = chance(2.0) - 1
            assertTrue(roll >= chance(1.0))
            random.next = roll
            random.then = 999 // A single-accuracy shot would miss and fail the natural ruby roll.
            useEvoke(deps, npc)
            assertEquals(81, player.stats[stats.hitpoints])
            assertEquals(hp, npc.hitpoints)
            assertEquals(ammo?.id, player.quiver?.id)
            assertEquals(
                when (quiver) {
                    0 -> null
                    1 -> 3
                    else -> 2
                },
                player.quiver?.count,
            )
            advance(ticks = 4)
            assertEquals(hp - expected, npc.hitpoints)
        }

    @ParameterizedTest
    @CsvSource(
        "false, false, 59, true",
        "false, false, 60, false",
        "false, true, 65, true",
        "true, false, 109, true",
        "true, false, 110, false",
    )
    fun `missed Evoke shots retain the natural ruby bolt chance`(
        pvp: Boolean,
        diary: Boolean,
        roll: Int,
        proc: Boolean,
        state: GameTestState,
    ) =
        state.runSpecialsTest { deps ->
            val npc = spawnDummy()
            val victim = if (pvp) registerPlayer(npc.coords) else npc
            if (victim is Player) victim.stats[stats.hitpoints] = 90
            player.stats[stats.hitpoints] = 10
            player.setVarBit(EvokeVarbits.kandarin_hard_complete, if (diary) 1 else 0)
            random.next = MISS_ROLL
            random.then = roll
            useEvoke(deps, victim)
            assertEquals(listOf(SynthSound(2911, 1, 0)), client.filterIsInstance<SynthSound>())
            advance(ticks = 4)
            val hp = if (pvp) 90 else DUMMY_HITPOINTS
            val remaining = if (victim is Player) victim.stats[stats.hitpoints] else npc.hitpoints
            assertEquals(hp - if (proc) hp * 22 / 100 else 0, remaining)
            assertEquals(if (proc) 9 else 10, player.stats[stats.hitpoints])
        }

    @Test
    fun GameTestState.`low hitpoints use the normal ruby bolt max hit with an empty quiver`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy(combatDummy = true)
            player.righthand = InvObj(special_objs.zaryte_crossbow)
            player.stats[stats.ranged] = 99
            player.stats[stats.hitpoints] = 9
            fun maxHit() =
                deps.attacks.calculateRangedMaxHit(
                    player,
                    npc,
                    RangedAttackType.Heavy,
                    RangedAttackStyle.Rapid,
                    1.0,
                    0,
                )
            val empty = maxHit()
            player.quiver = InvObj(special_objs.ruby_bolts_e, 1)
            val withRuby = maxHit()
            assertTrue(withRuby > empty)
            player.quiver = null
            useEvoke(deps, npc)
            advance(ticks = 4)
            assertEquals(9, player.stats[stats.hitpoints])
            assertEquals(DUMMY_HITPOINTS - withRuby, npc.hitpoints)
            assertNull(player.quiver)
        }

    private fun GameTestScope.useEvoke(deps: SpecialsTestDependencies, target: PathingEntity) {
        val weapon = InvObj(special_objs.zaryte_crossbow)
        player.righthand = weapon
        val special = deps.registry[weapon] as SpecialAttack.Ranged
        val attack = CombatAttack.Ranged(weapon, RangedAttackType.Heavy, RangedAttackStyle.Rapid)
        player.withProtectedAccess { assertTrue(special.attack(this, target, attack)) }
    }

    @Test
    fun GameTestState
        .`charged crystal halberds use 30 percent energy and boost both large target hits`() =
        runSpecialsTest { deps ->
            val tile = CoordGrid(0, 10, 10, 24, 24)
            val primary =
                spawnNpc(
                    tile,
                    npcTypeFactory.create(id = npcs.combat_dummy.id) {
                        size = 2
                        hitpoints = DUMMY_HITPOINTS
                    },
                )
            val bystander = spawnNpc(tile, sweepTarget())
            player.placeAt(tile.translateZ(-2))
            player.stats[stats.strength] = 99
            markMulti(deps, listOf(player.coords, tile))

            for (weapon in
                listOf(special_objs.crystal_halberd, special_objs.crystal_halberd_2500)) {
                player.righthand = InvObj(weapon)
                val spec = deps.registry[InvObj(weapon)] as SpecialAttack.Melee
                assertEquals(300, spec.energyInHundreds)
                val normal =
                    deps.attacks.calculateMeleeMaxHit(
                        player,
                        primary,
                        MeleeAttackType.Stab,
                        MeleeAttackStyle.Accurate,
                        1.0,
                    )
                val boosted = normal * 11 / 10
                assertTrue(boosted > normal)
                val before = primary.hitpoints
                useMeleeSpecial(deps, weapon, primary, MeleeAttackType.Stab)
                advance()
                assertEquals(before - 2 * boosted, primary.hitpoints)
                assertEquals(DUMMY_HITPOINTS, bystander.hitpoints)
            }
        }

    @Test
    fun GameTestState.`large target rolls use slash defence and reduced second accuracy`() =
        runSpecialsTest { deps ->
            val primary = spawnNpc(CoordGrid(0, 10, 10, 24, 24), sweepTarget(size = 2))
            val weapon = special_objs.crystal_halberd
            player.placeAt(primary.coords.translateZ(-1))
            player.stats[stats.attack] = 99
            player.stats[stats.strength] = 99
            player.righthand = InvObj(weapon)
            fun chance(multiplier: Double) =
                deps.accuracy.getHitChance(
                    player,
                    primary,
                    MeleeAttackType.Stab,
                    MeleeAttackStyle.Accurate,
                    MeleeAttackType.Slash,
                    multiplier,
                )
            val threshold = chance(0.75)
            assertTrue(threshold in 1 until chance(1.0))
            random.next = threshold
            random.then = 7
            random.then = threshold
            useMeleeSpecial(deps, weapon, primary, MeleeAttackType.Stab)
            advance()
            assertEquals(DUMMY_HITPOINTS - 7, primary.hitpoints)

            random.next = MISS_ROLL
            random.then = threshold - 1
            random.then = 4
            useMeleeSpecial(deps, weapon, primary, MeleeAttackType.Stab)
            advance()
            assertEquals(DUMMY_HITPOINTS - 11, primary.hitpoints)
        }

    @ParameterizedTest
    @CsvSource("0, 2, true", "-2, 0, true", "0, 1, false")
    fun `small target sweeps only the three facing tiles and reserves the primary slot`(
        dx: Int,
        dz: Int,
        multi: Boolean,
        state: GameTestState,
    ) =
        state.runSpecialsTest { deps ->
            val tile = CoordGrid(0, 10, 10, 24, 24)
            val side = tile.translate(if (dx == 0) 1 else 0, if (dz == 0) 1 else 0)
            val behind = tile.translate(dx, dz)
            val type = sweepTarget()
            val others = List(12) { spawnNpc(if (it % 2 == 0) side else tile, type) }
            val primary = spawnNpc(tile, type)
            val outside = spawnNpc(behind, type)
            player.placeAt(tile.translate(-dx, -dz))
            if (multi) markMulti(deps, listOf(player.coords, tile, side, behind))
            repeat(if (multi) 10 else 1) {
                random.then = HIT_ROLL
                random.then = 1
            }
            useMeleeSpecial(deps, special_objs.crystal_halberd, primary, MeleeAttackType.Stab)
            advance()
            assertEquals(DUMMY_HITPOINTS - 1, primary.hitpoints)
            assertEquals(if (multi) 9 else 0, others.count { it.hitpoints == DUMMY_HITPOINTS - 1 })
            assertEquals(DUMMY_HITPOINTS, outside.hitpoints)
        }

    @Test
    fun GameTestState.`Wilderness sweep hits at most three players including the primary`() =
        runSpecialsTest { deps ->
            val tile = CoordGrid(3200, 3525)
            player.placeAt(tile.translateX(-1))
            val others = List(4) { registerPlayer(tile) }
            val primary = registerPlayer(tile)
            val safe = registerPlayer(tile.translateZ(-1))
            val victims = others + primary + safe + player
            for (p in victims) {
                p.setBaseLevel(stats.hitpoints, 99)
                p.setCurrentLevel(stats.hitpoints, 99)
            }
            markMulti(deps, listOf(player.coords, tile, safe.coords))
            advance() // Let the player registry index the newly logged-in targets.
            repeat(3) {
                random.then = HIT_ROLL
                random.then = 1
            }
            useMeleeSpecial(deps, special_objs.crystal_halberd, primary, MeleeAttackType.Stab)
            advance()
            assertEquals(98, primary.stats[stats.hitpoints])
            assertEquals(2, others.count { it.stats[stats.hitpoints] == 98 })
            assertEquals(99, safe.stats[stats.hitpoints])
        }

    private fun sweepTarget(size: Int = 1) =
        npcTypeFactory.create {
            this.size = size
            hitpoints = DUMMY_HITPOINTS
            defence = DUMMY_DEFENCE
            op[1] = "Attack"
            defaultMode = NpcMode.None
            val bonuses = mapOf(params.defence_slash.id to 100)
            paramMap = ParamMap(bonuses, bonuses)
        }

    @OptIn(InternalApi::class)
    private fun GameTestScope.markMulti(deps: SpecialsTestDependencies, tiles: List<CoordGrid>) {
        for (tile in tiles.distinct()) {
            allocZoneCollision(tile)
            deps.areas.registerAll(tile, listOf(areas.multiway.id.toShort()).iterator())
        }
    }

    @ParameterizedTest
    @CsvSource(
        "false, false, 1, 2, 3",
        "false, false, 3, 3, 3",
        "false, false, 9, 4, 5",
        "true, false, 1, 2, 3",
        "true, false, 3, 3, 3",
        "true, false, 9, 4, 5",
        "true, true, 1, 2, 3",
        "true, true, 3, 3, 3",
        "true, true, 9, 4, 5",
    )
    fun `bow specials apply both arrows on their respective projectile ticks`(
        darkBow: Boolean,
        dragonArrows: Boolean,
        distance: Int,
        firstTick: Int,
        secondTick: Int,
        state: GameTestState,
    ) =
        state.runSpecialsTest { deps ->
            val npc = spawnDummy()
            player.placeAt(npc.coords.translateZ(distance))
            player.stats[stats.ranged] = 99
            val weapon = if (darkBow) objs.dark_bow else special_objs.magic_shortbow
            player.righthand = InvObj(weapon)
            player.quiver = InvObj(if (dragonArrows) objs.dragon_arrow else objs.rune_arrow, 10)
            random.next = HIT_ROLL
            random.then = 5
            random.then = HIT_ROLL
            random.then = 5
            random.then = 4
            random.then = 4
            val special = deps.registry[InvObj(weapon)] as SpecialAttack.Ranged
            val attack =
                CombatAttack.Ranged(
                    InvObj(weapon),
                    RangedAttackType.Standard,
                    RangedAttackStyle.Rapid,
                )
            player.withProtectedAccess { assertTrue(special.attack(this, npc, attack)) }
            val projectiles =
                checkNotNull(deps.zones[ZoneKey.from(player.coords)])
                    .filterIsInstance<MapProjAnimV2>()
            assertEquals(
                setOf(firstTick - 1, secondTick - 1),
                projectiles.map { it.endTime / 30 }.toSet(),
            )
            val hits = mutableListOf<Pair<Hit, Int>>()
            val iterator = checkNotNull(npc.queueList.iterator())
            while (iterator.hasNext()) {
                val queue = iterator.next()
                val hit = queue.args
                if (hit is Hit) hits += hit to queue.remainingCycles
            }
            iterator.cleanUp()
            assertEquals(listOf(firstTick, secondTick), hits.map { it.second })
            assertTrue(hits.all { it.first.damage > 0 })
            for (tick in 1..secondTick) {
                advance()
                val expectedDamage = hits.filter { it.second <= tick }.sumOf { it.first.damage }
                assertEquals(DUMMY_HITPOINTS - expectedDamage, npc.hitpoints)
            }
        }

    @ParameterizedTest
    @CsvSource(
        "false, false, 0",
        "false, true, 0",
        "true, false, 0",
        "true, true, 0",
        "false, false, 9999",
        "false, true, 9999",
        "true, false, 9999",
        "true, true, 9999",
    )
    fun `only the attacker hears claw sounds with the wiki recording timing`(
        ornament: Boolean,
        playerTarget: Boolean,
        accuracyRoll: Int,
        state: GameTestState,
    ) =
        state.runSpecialsTest { deps ->
            val npc = spawnDummy()
            val target = if (playerTarget) registerPlayer(npc.coords) else npc
            val bystander = registerPlayer(player.coords)
            val weapon = if (ornament) special_objs.dragon_claws_cr else special_objs.dragon_claws
            repeat(if (accuracyRoll == MISS_ROLL) 4 else 1) { random.then = accuracyRoll }
            useMeleeSpecial(deps, weapon, target, MeleeAttackType.Slash)
            val areaSounds =
                deps.zones[ZoneKey.from(player.coords)]?.filterIsInstance<SoundArea>().orEmpty()
            assertTrue(areaSounds.isEmpty())
            // The reference onsets are approximately 0, 0.38, 0.64, and 1.00 seconds.
            assertEquals(
                listOf(
                    SynthSound(4138, 1, 0),
                    SynthSound(4140, 1, 19),
                    SynthSound(4141, 1, 32),
                    SynthSound(4141, 1, 50),
                ),
                client.filterIsInstance<SynthSound>(),
            )
            assertTrue((bystander.client as CaptureClient).hasNone<SynthSound>())
            if (target is Player) {
                assertTrue((target.client as CaptureClient).hasNone<SynthSound>())
            }
        }

    @Test
    fun GameTestState
        .`godsword specials always hit their full boosted maximum on combat dummies`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy(combatDummy = true)
            val base =
                deps.attacks.calculateMeleeMaxHit(
                    player,
                    npc,
                    MeleeAttackType.Slash,
                    MeleeAttackStyle.Accurate,
                    1.1,
                )
            val maximum = (base * 1.25).toInt()
            assertTrue(maximum > 1)
            random.next = MISS_ROLL
            useMeleeSpecial(deps, special_objs.armadyl_godsword, npc, MeleeAttackType.Slash)
            advance()
            assertEquals(DUMMY_HITPOINTS - maximum, npc.hitpoints)
        }

    @Test
    fun GameTestState.`dragon claws use the maximum accurate cascade on combat dummies`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy(combatDummy = true)
            val maximum =
                deps.attacks.calculateMeleeMaxHit(
                    player,
                    npc,
                    MeleeAttackType.Slash,
                    MeleeAttackStyle.Accurate,
                    1.0,
                )
            val first = maximum - 1
            val second = first / 2
            val third = second / 2
            assertTrue(first > 1)
            random.next = MISS_ROLL
            useMeleeSpecial(deps, special_objs.dragon_claws, npc, MeleeAttackType.Slash)
            advance()
            assertEquals(DUMMY_HITPOINTS - first - second, npc.hitpoints)
            advance()
            assertEquals(DUMMY_HITPOINTS - first - second - third - (third + 1), npc.hitpoints)
        }

    @Test
    fun GameTestState.`spec weapons are registered with their energy requirements`() =
        runSpecialsTest { deps ->
            fun assertEnergy(obj: ObjType, expected: Int) {
                val special = deps.registry[InvObj(obj)]
                assertNotNull(special)
                val energy =
                    when (special) {
                        is SpecialAttack.Melee -> special.energyInHundreds
                        is SpecialAttack.Ranged -> special.energyInHundreds
                        else -> error("Unexpected special type for $obj: $special")
                    }
                assertEquals(expected, energy)
            }

            assertEnergy(special_objs.zaryte_crossbow, 750)
            assertEnergy(special_objs.zaryte_crossbow_lms, 750)
            assertEnergy(special_objs.dragon_dagger, 250)
            assertEnergy(special_objs.dragon_dagger_p, 250)
            assertEnergy(special_objs.dragon_dagger_p_plus, 250)
            assertEnergy(special_objs.dragon_dagger_p_plus_plus, 250)
            assertEnergy(special_objs.abyssal_whip, 500)
            assertEnergy(special_objs.volcanic_abyssal_whip, 500)
            assertEnergy(special_objs.frozen_abyssal_whip, 500)
            assertEnergy(special_objs.dragon_scimitar, 550)
            assertEnergy(special_objs.dragon_scimitar_or, 550)
            assertEnergy(special_objs.dragon_mace, 250)
            assertEnergy(special_objs.armadyl_godsword, 500)
            assertEnergy(special_objs.armadyl_godsword_or, 500)
            assertEnergy(special_objs.bandos_godsword, 500)
            assertEnergy(special_objs.bandos_godsword_or, 500)
            assertEnergy(special_objs.saradomin_godsword, 500)
            assertEnergy(special_objs.saradomin_godsword_or, 500)
            assertEnergy(special_objs.zamorak_godsword, 500)
            assertEnergy(special_objs.zamorak_godsword_or, 500)
            assertEnergy(special_objs.dragon_warhammer, 500)
            assertEnergy(special_objs.dragon_warhammer_cr, 500)
            assertEnergy(special_objs.dragon_claws, 500)
            assertEnergy(special_objs.dragon_claws_cr, 500)
            assertEnergy(special_objs.magic_shortbow, 550)
            assertEnergy(special_objs.magic_shortbow_i, 500)
            assertEnergy(special_objs.dinhs_bulwark, 500)
            assertEnergy(special_objs.dinhs_blazing_bulwark, 500)
        }

    @Test
    fun GameTestState.`dragon dagger hits twice`() = runSpecialsTest { deps ->
        val npc = spawnDummy()
        random.next = HIT_ROLL
        random.then = 10
        random.then = HIT_ROLL
        random.then = 7
        useMeleeSpecial(deps, special_objs.dragon_dagger, npc, MeleeAttackType.Stab)
        advance(ticks = 1)
        assertEquals(DUMMY_HITPOINTS - 17, npc.hitpoints)
    }

    @Test
    fun GameTestState.`shared melee ranged and powered staff damage rolls clamp zero to one`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            random.next = 0
            assertEquals(
                1,
                deps.attacks.rollMeleeMaxHit(
                    player,
                    npc,
                    MeleeAttackType.Slash,
                    MeleeAttackStyle.Accurate,
                    1.0,
                ),
            )
            random.next = 0
            assertEquals(
                1,
                deps.attacks.rollRangedMaxHit(
                    player,
                    npc,
                    RangedAttackType.Standard,
                    RangedAttackStyle.Accurate,
                    1.0,
                    0,
                ),
            )
            random.next = 0
            assertEquals(
                1,
                deps.attacks.rollStaffMaxHit(player, npc, baseMaxHit = 45, multiplier = 1.0),
            )
        }

    @Test
    fun GameTestState.`dragon warhammer drains defence by 30 percent on hit`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            random.next = HIT_ROLL
            random.then = 5
            useMeleeSpecial(deps, special_objs.dragon_warhammer, npc, MeleeAttackType.Crush)
            assertEquals(DUMMY_DEFENCE - (DUMMY_DEFENCE * 30) / 100, npc.defenceLvl)
        }

    @Test
    fun GameTestState.`dragon warhammer does not drain defence on miss`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            random.next = MISS_ROLL
            useMeleeSpecial(deps, special_objs.dragon_warhammer, npc, MeleeAttackType.Crush)
            assertEquals(DUMMY_DEFENCE, npc.defenceLvl)
        }

    @Test
    fun GameTestState.`bandos godsword drains defence then strength by damage dealt`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            random.next = HIT_ROLL
            random.then = DUMMY_DEFENCE + 7
            useMeleeSpecial(deps, special_objs.bandos_godsword, npc, MeleeAttackType.Slash)
            assertEquals(0, npc.defenceLvl)
            assertEquals(DUMMY_STRENGTH - 7, npc.strengthLvl)
        }

    @Test
    fun GameTestState.`godsword accurate zero damage roll deals one and freezes`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            random.next = HIT_ROLL
            random.then = 0
            useMeleeSpecial(deps, special_objs.zamorak_godsword, npc, MeleeAttackType.Slash)
            assertTrue(npc.isFrozen())
            advance()
            assertEquals(DUMMY_HITPOINTS - 1, npc.hitpoints)
        }

    @Test
    fun GameTestState.`dragon claws cascade from the second hit`() = runSpecialsTest { deps ->
        val npc = spawnDummy()
        random.next = MISS_ROLL
        random.then = HIT_ROLL
        random.then = 20
        useMeleeSpecial(deps, special_objs.dragon_claws, npc, MeleeAttackType.Slash)
        advance(ticks = 1)
        assertEquals(DUMMY_HITPOINTS - 20, npc.hitpoints)
        advance(ticks = 1)
        // 0, 20, 10, 11
        assertEquals(DUMMY_HITPOINTS - 41, npc.hitpoints)
    }

    @Test
    fun GameTestState.`zamorak godsword freezes the target on a successful hit`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            advance()
            random.next = HIT_ROLL
            random.then = 5
            useMeleeSpecial(deps, special_objs.zamorak_godsword, npc, MeleeAttackType.Slash)
            assertTrue(npc.isFrozen())
            assertEquals(ICE_CLEAVE_FREEZE_CYCLES, npc.remainingFreezeCycles())
            val spotanims = npc.pendingSpotanims.map { EntitySpotanim(it).id }
            assertEquals(listOf(special_spots.ice_barrage_impact.id), spotanims)

            advance(ticks = ICE_CLEAVE_FREEZE_CYCLES - 1)
            assertTrue(npc.isFrozen())
            advance()
            assertFalse(npc.isFrozen())
            assertTrue(npc.isFreezeImmune())
        }

    @Test
    fun GameTestState.`zamorak godsword does not freeze on a miss`() = runSpecialsTest { deps ->
        val npc = spawnDummy()
        advance()
        random.next = MISS_ROLL
        useMeleeSpecial(deps, special_objs.zamorak_godsword_or, npc, MeleeAttackType.Slash)
        assertFalse(npc.isFrozen())
        assertTrue(npc.pendingSpotanims.isEmpty())
    }

    @Test
    fun GameTestState.`zamorak godsword does not refresh an existing freeze`() =
        runSpecialsTest { deps ->
            val npc = spawnDummy()
            advance()
            random.next = HIT_ROLL
            random.then = 5
            useMeleeSpecial(deps, special_objs.zamorak_godsword, npc, MeleeAttackType.Slash)
            advance(ticks = 10)

            random.next = HIT_ROLL
            random.then = 5
            useMeleeSpecial(deps, special_objs.zamorak_godsword, npc, MeleeAttackType.Slash)
            assertEquals(ICE_CLEAVE_FREEZE_CYCLES - 10, npc.remainingFreezeCycles())
        }

    @Test
    fun GameTestState.`zamorak godsword freeze stops a player target from walking`() =
        runSpecialsTest { deps ->
            val target = spawnPlayerTarget()
            advance()
            random.next = HIT_ROLL
            random.then = 5
            useMeleeSpecial(deps, special_objs.zamorak_godsword, target, MeleeAttackType.Slash)
            assertTrue(target.isFrozen())
            assertTrue(target.walkTrigger.isType(walktriggers.pvp_frozen))

            val start = target.coords
            target.moveGameClick(start.translateX(3))
            advance()
            assertEquals(start, target.coords)
        }

    @Test
    fun GameTestState.`dragon scimitar disables protection prayers on a successful hit`() =
        runSpecialsTest { deps ->
            val target = spawnPlayerTarget()
            target.setVarBit(varbits.protect_from_melee, 1)
            target.setVarBit(varbits.piety, 1)
            target.overheadIcon = constants.overhead_protect_from_melee
            advance()

            random.next = HIT_ROLL
            random.then = 3
            useMeleeSpecial(deps, special_objs.dragon_scimitar, target, MeleeAttackType.Slash)
            assertEquals(0, target.vars[varbits.protect_from_melee])
            assertEquals(1, target.vars[varbits.piety])
            assertNull(target.overheadIcon)
            assertTrue(target.isProtectionPrayerDisabled())

            advance(ticks = SEVER_DISABLE_CYCLES - 1)
            assertTrue(target.isProtectionPrayerDisabled())
            advance()
            assertFalse(target.isProtectionPrayerDisabled())
        }

    @Test
    fun GameTestState.`dragon scimitar does not disable protection prayers on a miss`() =
        runSpecialsTest { deps ->
            val target = spawnPlayerTarget()
            target.setVarBit(varbits.protect_from_melee, 1)
            advance()

            random.next = MISS_ROLL
            useMeleeSpecial(deps, special_objs.dragon_scimitar_or, target, MeleeAttackType.Slash)
            assertEquals(1, target.vars[varbits.protect_from_melee])
            assertFalse(target.isProtectionPrayerDisabled())
        }

    private fun GameTestScope.spawnPlayerTarget(): Player {
        val target = registerPlayer(CoordGrid(0, 50, 50, 0, 0))
        target.setBaseLevel(stats.prayer, 99)
        target.setCurrentLevel(stats.prayer, 99)
        player.placeAt(target.coords.translateZ(1))
        player.stats[stats.attack] = 99
        player.stats[stats.strength] = 99
        return target
    }

    private fun GameTestScope.spawnDummy(combatDummy: Boolean = false): Npc {
        val type =
            if (combatDummy)
                npcTypeFactory.create(id = npcs.combat_dummy.id) {
                    name = "Max hit dummy"
                    hitpoints = DUMMY_HITPOINTS
                    defence = DUMMY_DEFENCE
                    defaultMode = NpcMode.None
                }
            else dummy
        val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), type)
        player.placeAt(npc.coords.translateZ(1))
        player.stats[stats.attack] = 99
        player.stats[stats.strength] = 99
        return npc
    }

    private fun GameTestScope.useMeleeSpecial(
        deps: SpecialsTestDependencies,
        weapon: ObjType,
        target: PathingEntity,
        type: MeleeAttackType,
    ) {
        val special = deps.registry[InvObj(weapon)]
        check(special is SpecialAttack.Melee) { "Expected melee special for $weapon: $special" }
        val attack =
            CombatAttack.Melee(
                InvObj(weapon),
                type,
                MeleeAttackStyle.Accurate,
                CombatStance.Stance1,
            )
        player.withProtectedAccess { special.attack(this, target, attack) }
    }

    private fun GameTestState.runSpecialsTest(
        testBody: GameTestScope.(SpecialsTestDependencies) -> Unit
    ) =
        runInjectedGameTest(
            SpecialsTestDependencies::class,
            SpecialsTestModule,
            specialAttackScript,
            NpcHitScript::class,
            PlayerHitScript::class,
            FreezeScript::class,
            WeaponAttackStylesScript::class,
            testBody = testBody,
        )

    class SpecialsTestDependencies
    @Inject
    constructor(
        val registry: SpecialAttackRegistry,
        val areas: AreaIndex,
        val accuracy: PvNMeleeAccuracy,
        val rangedAccuracy: PvNRangedAccuracy,
        val attacks: PlayerAttackManager,
        val zones: ZoneUpdateMap,
    )

    private object SpecialsTestModule : AbstractModule() {
        override fun configure() {
            install(ApiSpecialAttackModule())
            install(SpecialAttackModule())
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** A roll of `0` always passes the accuracy check (`hitChance > roll`). */
        private const val HIT_ROLL = 0

        /** The highest possible roll, which fails any accuracy check below 100%. */
        private const val MISS_ROLL = 9_999

        private const val DUMMY_HITPOINTS = 200
        private const val DUMMY_DEFENCE = 50
        private const val DUMMY_STRENGTH = 60

        private const val ICE_CLEAVE_FREEZE_CYCLES = 32
        private const val SEVER_DISABLE_CYCLES = 8

        /** `SpecialAttackScript` is internal to `api:specials`; it registers every special map. */
        @Suppress("UNCHECKED_CAST")
        private val specialAttackScript: KClass<out PluginScript> =
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as KClass<out PluginScript>

        private val dummy =
            npcTypeFactory.create {
                name = "Dummy"
                size = 1
                hitpoints = DUMMY_HITPOINTS
                defence = DUMMY_DEFENCE
                strength = DUMMY_STRENGTH
                defaultMode = NpcMode.None
            }
    }
}
