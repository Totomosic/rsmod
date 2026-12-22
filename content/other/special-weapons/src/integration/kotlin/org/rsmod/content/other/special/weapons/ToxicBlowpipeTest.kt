package org.rsmod.content.other.special.weapons

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.zone.payload.MapProjAnimV2
import net.rsprot.protocol.game.outgoing.zone.payload.SoundArea
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.styles.AttackStyle
import org.rsmod.api.combat.commons.styles.RangedAttackStyle
import org.rsmod.api.combat.commons.types.AttackType
import org.rsmod.api.combat.commons.types.RangedAttackType
import org.rsmod.api.combat.formulas.accuracy.ranged.PvNRangedAccuracy
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.weapon.WeaponSpeeds
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.refs.npcs
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.config.refs.varps
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.inv.HeldUOpScript
import org.rsmod.api.player.back
import org.rsmod.api.player.bonus.WornBonuses
import org.rsmod.api.player.quiver
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.player.worn.Blowpipe
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.specials.SpecialAttackType
import org.rsmod.api.specials.weapon.SpecialAttackWeapons
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.api.weapons.WeaponRegistry
import org.rsmod.api.weapons.attack
import org.rsmod.content.other.special.weapons.scripts.charge.UnlimitedWeaponCharges
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.seq.EntitySeq
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

class ToxicBlowpipeTest {
    @ParameterizedTest
    @CsvSource("1, 1", "2, 1", "3, 1", "4, 1", "5, 1", "6, 2", "7, 2", "8, 2")
    fun `ascension and toxic blowpipe projectiles share the five tile delay boundary`(
        distance: Int,
        travelTicks: Int,
        state: GameTestState,
    ) {
        for (pipe in
            listOf(objs.toxic_blowpipe, objs.blazing_blowpipe, objs.blazing_blowpipe_uncharged)) {
            state.runBlowpipeTest { deps ->
                val npc = spawnDummy()
                player.placeAt(npc.coords.translateZ(-distance))
                equip(pipe = pipe)
                rollShot(damage = 7)
                shoot(deps, npc, RangedAttackStyle.Longrange)
                val projectile =
                    checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                        .filterIsInstance<MapProjAnimV2>()
                        .single()
                val native = ItemAssets.enabled && pipe != objs.toxic_blowpipe
                assertEquals(if (native) 4437 else 1122, projectile.id)
                if (native) {
                    assertEquals(15116, player.pendingSequence.id)
                    val view = deps.objTypes[pipe]
                    assertEquals(62123, view.model)
                    assertEquals(62547, view.manwear)
                    assertEquals(62548, view.womanwear)
                }
                assertEquals(travelTicks, projectile.endTime / 30)
                assertTrue(projectile.startTime < projectile.endTime)
                assertEquals(travelTicks + 1, npc.pendingHits().single().second)
                advance(ticks = travelTicks)
                assertEquals(200, npc.hitpoints)
                advance()
                assertEquals(193, npc.hitpoints)
            }
        }
    }

    @ParameterizedTest
    @CsvSource(
        "1000, 500, 10, true",
        "500, 0, 10, true",
        "499, 499, 10, false",
        "1000, 500, 0, true",
    )
    fun `combat deducts fifty percent energy only when the special fires`(
        initialEnergy: Int,
        remainingEnergy: Int,
        scales: Int,
        specialFires: Boolean,
        state: GameTestState,
    ) =
        state.runBlowpipeTest(combat = true) { deps ->
            val npc = spawnDummy()
            equip(scales = scales)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 50)
            allocZoneCollision(player.coords)
            allocZoneCollision(npc.coords)
            advance(ticks = 20) // Let the test player's initial combat clocks expire.
            player.specialEnergy = initialEnergy
            player.selectedSpecial = SpecialAttackType.Weapon.varValue
            rollShot(damage = 7)
            player.opNpc2(npc)
            advance()
            assertEquals(remainingEnergy, player.vars[varps.sa_energy])
            assertEquals(if (specialFires) 53 else 50, player.hitpoints)
            assertEquals(1, npc.pendingHits().size)
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
        }

    @Test
    fun GameTestState.`adjacency uses the edge of a large enemy including diagonal tiles`() {
        for (diagonal in listOf(false, true)) {
            runBlowpipeTest { deps ->
                val npc =
                    spawnNpc(
                        CoordGrid(3200, 3200),
                        npcTypeFactory.create {
                            name = "Large dummy"
                            size = 3
                            hitpoints = 200
                            defaultMode = NpcMode.None
                        },
                    )
                player.placeAt(npc.coords.translate(3, if (diagonal) 3 else 1))
                equip()
                rollShot(damage = 7)
                shoot(deps, npc)
                rollShot(damage = 7)
                assertTrue(useSpecial(deps, npc))
                val projectiles =
                    checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                        .filterIsInstance<MapProjAnimV2>()
                assertEquals(projectiles.first().endTime, projectiles.last().endTime)
                val hits = npc.pendingHits()
                assertEquals(hits.first().second, hits.last().second)
            }
        }
    }

    @Test
    fun GameTestState.`only the regular blowpipe has a fifty percent ranged special`() =
        runBlowpipeTest { deps ->
            val special = deps.specials[InvObj(objs.toxic_blowpipe)]
            assertTrue(special is SpecialAttack.Ranged)
            assertEquals(500, (special as SpecialAttack.Ranged).energyInHundreds)
            assertNull(deps.specials[InvObj(objs.blazing_blowpipe)])
            assertNull(deps.specials[InvObj(objs.blazing_blowpipe_uncharged)])
            assertEquals(0, deps.specialWeapons.getSpecialEnergy(objs.blazing_blowpipe))
            assertEquals(500, deps.specialWeapons.getSpecialEnergy(objs.toxic_blowpipe))
        }

    @ParameterizedTest
    @CsvSource("1, false", "2, false", "5, false", "7, false", "1, true", "5, true")
    fun `special projectile takes one extra tick except at adjacent range`(
        distance: Int,
        playerTarget: Boolean,
        state: GameTestState,
    ) {
        state.runBlowpipeTest { deps ->
            val target =
                if (playerTarget) {
                    registerPlayer(CoordGrid(3200, 3200)).also {
                        it.setBaseLevel(stats.hitpoints, 99)
                        it.setCurrentLevel(stats.hitpoints, 99)
                    }
                } else {
                    spawnDummy()
                }
            player.placeAt(target.coords.translateZ(-distance))
            equip()
            val style = if (distance == 7) RangedAttackStyle.Longrange else RangedAttackStyle.Rapid
            rollShot(damage = 7)
            shoot(deps, target, style)
            val normalAnimation = player.pendingSequence.id
            player.pendingSequence = EntitySeq.NULL
            val normal =
                checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                    .filterIsInstance<MapProjAnimV2>()
                    .single()
            rollShot(damage = 7)
            assertTrue(useSpecial(deps, target, style))
            assertEquals(normalAnimation, player.pendingSequence.id)
            val special =
                checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                    .filterIsInstance<MapProjAnimV2>()
                    .last()
            assertEquals(1043, special.id)
            assertTrue(normal.id != special.id)
            assertEquals(normal.endTime + if (distance > 1) 30 else 0, special.endTime)
            assertEquals(if (distance == 7) 3 else 2, player.actionDelay - player.currentMapClock)
            if (target is Npc) {
                val hits = target.pendingHits()
                assertEquals(1 + normal.endTime / 30, hits.first().second)
                assertEquals(1 + special.endTime / 30, hits.last().second)
                assertEquals(hits.first().second + if (distance > 1) 1 else 0, hits.last().second)
            }
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
            assertEquals(Blowpipe.CAPACITY, Blowpipe.scales(player.righthand))
            val sound =
                checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                    .filterIsInstance<SoundArea>()
                    .last()
            assertEquals(0, sound.delay)
            assertEquals(ZoneGrid.from(player.coords).x, sound.xInZone)
            assertEquals(ZoneGrid.from(player.coords).z, sound.zInZone)
            val initialHp =
                when (target) {
                    is Npc -> target.hitpoints
                    is Player -> target.hitpoints
                }
            val normalDelay = 1 + normal.endTime / 30
            val specialDelay = 1 + special.endTime / 30
            if (normalDelay > 1) advance(ticks = normalDelay - 1)
            assertEquals(
                initialHp,
                when (target) {
                    is Npc -> target.hitpoints
                    is Player -> target.hitpoints
                },
            )
            advance()
            assertEquals(
                initialHp - if (normalDelay == specialDelay) 14 else 7,
                when (target) {
                    is Npc -> target.hitpoints
                    is Player -> target.hitpoints
                },
            )
            if (specialDelay > normalDelay) {
                advance(ticks = specialDelay - normalDelay)
                assertEquals(
                    initialHp - 14,
                    when (target) {
                        is Npc -> target.hitpoints
                        is Player -> target.hitpoints
                    },
                )
            }
        }
    }

    @ParameterizedTest
    @CsvSource("0, 50, 50", "1, 50, 50", "7, 50, 53", "8, 50, 54", "19, 95, 99")
    fun `healing rounds down before enemy HP clamping and never overheals`(
        damage: Int,
        initialHp: Int,
        healedHp: Int,
        state: GameTestState,
    ) {
        for (playerTarget in listOf(false, true)) {
            state.runBlowpipeTest { deps ->
                val target =
                    if (playerTarget) {
                        registerPlayer(CoordGrid(3200, 3200)).also {
                            it.setBaseLevel(stats.hitpoints, 99)
                            it.setCurrentLevel(stats.hitpoints, 2)
                        }
                    } else {
                        spawnDummy().also {
                            it.hitpoints = 2
                            it.regenClock = Int.MAX_VALUE
                        }
                    }
                player.placeAt(target.coords.translateZ(-1))
                player.setBaseLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.hitpoints, initialHp)
                equip()
                random.next = if (damage == 0) 9999 else 0
                if (damage > 0) random.then = damage
                random.then = 0 // Player defend sound at impact.

                assertTrue(useSpecial(deps, target))
                assertEquals(healedHp, player.hitpoints)
                advance(ticks = 2)
                assertEquals(
                    (2 - damage).coerceAtLeast(0),
                    when (target) {
                        is Npc -> target.hitpoints
                        is Player -> target.hitpoints
                    },
                )
            }
        }
    }

    @Test
    fun GameTestState.`special doubles accuracy at the exact hit chance boundary`() {
        for (miss in listOf(false, true)) {
            runBlowpipeTest { deps ->
                val npc = spawnDummy()
                equip()
                fun chance(multiplier: Double) =
                    deps.accuracy.getHitChance(
                        player,
                        npc,
                        RangedAttackType.Light,
                        RangedAttackStyle.Rapid,
                        RangedAttackType.Light,
                        multiplier,
                    )
                val threshold = chance(2.0)
                assertTrue(threshold > chance(1.99))
                random.next = threshold - if (miss) 0 else 1
                if (!miss) random.then = 7
                random.then = 0 // Player defend sound at impact.
                assertTrue(useSpecial(deps, npc))
                assertEquals(if (miss) 0 else 7, npc.pendingHits().single().first.damage)
            }
        }
    }

    @Test
    fun GameTestState.`special boosts max hit by fifty percent with unlimited dragon darts`() =
        runBlowpipeTest { deps ->
            val npc =
                spawnNpc(
                    CoordGrid(3200, 3200),
                    npcTypeFactory.create(id = npcs.combat_dummy.id) {
                        name = "Max hit dummy"
                        hitpoints = 200
                        defaultMode = NpcMode.None
                    },
                )
            player.placeAt(npc.coords.translateZ(1))
            equip(darts = 1)
            val base =
                deps.attacks.calculateRangedMaxHit(
                    player,
                    npc,
                    RangedAttackType.Light,
                    RangedAttackStyle.Rapid,
                    1.0,
                    0,
                )
            random.next = 0 // No accuracy or damage roll on a max hit dummy.
            assertTrue(useSpecial(deps, npc))
            assertEquals(20, base)
            assertEquals(30, npc.pendingHits().single().first.damage)
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
        }

    @ParameterizedTest
    @CsvSource("1, 0", "1, 9999", "5, 0", "5, 9999")
    fun `each shot plays one sound immediately at the player tile`(
        distance: Int,
        accuracyRoll: Int,
        state: GameTestState,
    ) {
        for (pipe in listOf(objs.toxic_blowpipe, objs.blazing_blowpipe)) {
            for (playerTarget in listOf(false, true)) {
                state.runBlowpipeTest { deps ->
                    val target =
                        if (playerTarget) {
                            registerPlayer(CoordGrid(3200, 3200)).also {
                                it.setBaseLevel(stats.hitpoints, 99)
                                it.setCurrentLevel(stats.hitpoints, 99)
                            }
                        } else {
                            spawnDummy()
                        }
                    player.placeAt(target.coords.translateZ(-distance))
                    equip(pipe = pipe)
                    random.next = accuracyRoll
                    if (accuracyRoll == 0) random.then = 5 // Damage on a hit.
                    random.then = 0 // Player defend sound at impact.

                    shoot(deps, target)

                    val sound =
                        listOf(ZoneKey.from(player.coords), ZoneKey.from(target.coords))
                            .distinct()
                            .flatMap { deps.zoneUpdates[it]?.toList().orEmpty() }
                            .filterIsInstance<SoundArea>()
                            .single()
                    assertEquals(0, sound.delay)
                    val native = ItemAssets.enabled && pipe == objs.blazing_blowpipe
                    assertEquals(if (native) 12648 else synths.dart.id, sound.id)
                    if (native) assertEquals(if (playerTarget) 15115 else 15116, player.pendingSequence.id)
                    assertEquals(1, sound.loops)
                    assertEquals(ZoneGrid.from(player.coords).x, sound.xInZone)
                    assertEquals(ZoneGrid.from(player.coords).z, sound.zInZone)
                    assertTrue(
                        checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)]).any {
                            it === sound
                        }
                    )
                }
            }
        }
    }

    @Test
    fun GameTestState.`ascension alternates hands across targets without changing ammo`() =
        runBlowpipeTest { deps ->
            val first = spawnDummy()
            val second = spawnNpc(first.coords.translateX(1), dummy)
            val ammo = InvObj(objs.dragon_arrow, 37)
            player.quiver = ammo
            equip(pipe = objs.blazing_blowpipe)
            val clips = mutableListOf<Int>()
            for (target in listOf(first, second, first)) {
                // Hand the previous sequence to the client before another shot in this test.
                player.resetAnim()
                rollShot(damage = 7)
                shoot(deps, target)
                clips += player.pendingSequence.id
            }
            if (ItemAssets.enabled) assertEquals(listOf(15116, 15114, 15116), clips)
            else assertEquals(1, clips.distinct().size)
            assertEquals(ammo, player.quiver)
        }

    @Test
    fun GameTestState.`ascension crossbows use light ranged attacks with six tile range`() =
        runBlowpipeTest { deps ->
            for (pipe in listOf(objs.toxic_blowpipe, objs.blazing_blowpipe)) {
                equip(pipe = pipe)
                assertEquals(AttackType.Light, deps.types.get(player))
                assertEquals(
                    if (pipe == objs.blazing_blowpipe) 6 else 5,
                    deps.objTypes[pipe].param(params.attackrange),
                )
                assertEquals(2, deps.speeds.actual(player, AttackStyle.RapidRanged))
                assertEquals(3, deps.speeds.actual(player, AttackStyle.AccurateRanged))
                assertEquals(3, deps.speeds.actual(player, AttackStyle.LongrangeRanged))
                assertNotNull(deps.registry.getRanged(player.righthand!!))
            }
        }

    @Test
    fun GameTestState.`ascension dragon darts total 34 accuracy and 58 strength`() =
        runBlowpipeTest { deps ->
            equip(pipe = objs.blazing_blowpipe)
            player.quiver = InvObj(objs.dragon_arrow, 100)
            assertEquals("Ascension crossbows", deps.objTypes[objs.blazing_blowpipe].name)
            assertEquals(34, deps.bonuses.offensiveRangedBonus(player))
            assertEquals(58, deps.bonuses.rangedStrengthBonus(player))
        }

    @Test
    fun GameTestState.`charged quivers boost ascension stored darts without adding arrow stats`() =
        runBlowpipeTest { deps ->
            player.quiver = InvObj(objs.dragon_arrow, 100)
            for (quiver in
                listOf(
                    objs.dizanas_quiver_charged,
                    objs.dizanas_quiver_charged_trouver,
                    objs.dizanas_quiver_infinite,
                    objs.dizanas_quiver_infinite_trouver,
                    objs.dizanas_max_cape,
                    objs.dizanas_max_cape_trouver,
                )) {
                player.back = InvObj(quiver)
                val cape = deps.objTypes[quiver]
                equip(pipe = objs.blazing_blowpipe)
                assertEquals(
                    44 + cape.param(params.attack_ranged),
                    deps.bonuses.offensiveRangedBonus(player),
                )
                assertEquals(
                    59 +
                        cape.param(params.ranged_strength) +
                        cape.param(params.additive_ranged_strength),
                    deps.bonuses.rangedStrengthBonus(player),
                )
                equip()
                assertEquals(
                    30 + cape.param(params.attack_ranged),
                    deps.bonuses.offensiveRangedBonus(player),
                )
                assertEquals(
                    55 +
                        cape.param(params.ranged_strength) +
                        cape.param(params.additive_ranged_strength),
                    deps.bonuses.rangedStrengthBonus(player),
                )
            }
            player.back = InvObj(objs.dizanas_quiver_uncharged)
            val cape = deps.objTypes[objs.dizanas_quiver_uncharged]
            equip(pipe = objs.blazing_blowpipe)
            assertEquals(
                34 + cape.param(params.attack_ranged),
                deps.bonuses.offensiveRangedBonus(player),
            )
            assertEquals(
                58 +
                    cape.param(params.ranged_strength) +
                    cape.param(params.additive_ranged_strength),
                deps.bonuses.rangedStrengthBonus(player),
            )
        }

    @Test
    fun GameTestState
        .`ascension fires at six tiles with an armed special without spending energy`() =
        runBlowpipeTest(combat = true) { deps ->
            val npc = spawnDummy()
            equip(pipe = objs.blazing_blowpipe)
            val firingTile = npc.coords.translateZ(-6)
            player.placeAt(firingTile)
            player.quiver = InvObj(objs.dragon_arrow, 5)
            allocZoneCollision(player.coords)
            allocZoneCollision(npc.coords)
            advance(ticks = 20)
            player.attackMode = 1 // Rapid
            player.specialEnergy = 1000
            player.selectedSpecial = SpecialAttackType.Weapon.varValue
            rollShot(damage = 7)
            player.opNpc2(npc)
            advance()
            assertEquals(1000, player.vars[varps.sa_energy])
            assertEquals(firingTile, player.coords)
            assertEquals(7, npc.pendingHits().single().first.damage)
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
            assertEquals(Blowpipe.CAPACITY, Blowpipe.scales(player.righthand))
            assertEquals(5, player.quiver?.count)
            assertEquals(2, player.actionDelay - player.currentMapClock)
        }

    @Test
    fun GameTestState.`rapid fires a loaded dart and retains the weapon and quiver`() =
        runBlowpipeTest { deps ->
            val npc = spawnDummy()
            equip()
            player.quiver = InvObj(objs.dragon_arrow, 5)
            rollShot(damage = 7)
            shoot(deps, npc)
            val hit = npc.pendingHits().single()
            assertEquals(7, hit.first.damage)
            assertEquals(2, player.actionDelay - player.currentMapClock)
            assertEquals(Blowpipe.CAPACITY, Blowpipe.scales(player.righthand))
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
            assertTrue(player.righthand.isType(objs.toxic_blowpipe))
            assertEquals(5, player.quiver?.count)
            advance(ticks = hit.second)
            assertEquals(193, npc.hitpoints)
        }

    @Test
    fun GameTestState.`accurate and longrange attacks take three ticks`() {
        for (style in listOf(RangedAttackStyle.Accurate, RangedAttackStyle.Longrange)) {
            runBlowpipeTest { deps ->
                val npc = spawnDummy()
                equip()
                rollShot(damage = 3)
                shoot(deps, npc, style)
                assertEquals(3, player.actionDelay - player.currentMapClock)
            }
        }
    }

    @Test
    fun GameTestState.`misses preserve unlimited ammunition and scales`() =
        runBlowpipeTest { deps ->
            val npc = spawnDummy()
            equip()
            random.next = 9_999
            random.then = 0 // Player defend sound at impact.
            shoot(deps, npc)
            assertEquals(0, npc.pendingHits().single().first.damage)
            assertEquals(Blowpipe.CAPACITY, Blowpipe.scales(player.righthand))
            assertEquals(Blowpipe.CAPACITY, Blowpipe.darts(player.righthand))
        }

    @Test
    fun GameTestState.`player targets also receive ranged hits at the chosen attack speed`() =
        runBlowpipeTest { deps ->
            val target = registerPlayer(CoordGrid(0, 50, 50, 0, 0))
            target.setBaseLevel(stats.hitpoints, 99)
            target.setCurrentLevel(stats.hitpoints, 99)
            player.placeAt(target.coords.translateZ(1))
            equip()
            rollShot(damage = 5)
            shoot(deps, target)
            assertEquals(2, player.actionDelay - player.currentMapClock)
            advance(ticks = 3)
            assertEquals(94, target.hitpoints)
        }

    @Test
    fun GameTestState.`empty and previously loaded blowpipes always fire unlimited dragon darts`() {
        for (pipe in
            listOf(
                objs.toxic_blowpipe,
                objs.toxic_blowpipe_uncharged,
                objs.blazing_blowpipe,
                objs.blazing_blowpipe_uncharged,
            )) {
            for (stored in listOf(0, 12345)) runBlowpipeTest { deps ->
                val npc = spawnDummy()
                equip(pipe = pipe)
                val original = InvObj(pipe, vars = stored)
                player.righthand = original
                val quiver = InvObj(objs.bronze_arrow, 7)
                player.quiver = quiver
                assertEquals(objs.dragon_dart, Blowpipe.dartType(original))
                assertEquals(
                    if (pipe == objs.blazing_blowpipe || pipe == objs.blazing_blowpipe_uncharged) 58
                    else 55,
                    deps.bonuses.rangedStrengthBonus(player),
                )
                repeat(4) {
                    rollShot(5)
                    shoot(deps, npc)
                }
                assertEquals(original, player.righthand)
                assertEquals(quiver, player.quiver)
                assertEquals(4, npc.pendingHits().size)
                val projectiles =
                    checkNotNull(deps.zoneUpdates[ZoneKey.from(player.coords)])
                        .filterIsInstance<MapProjAnimV2>()
                val ascension = pipe == objs.blazing_blowpipe || pipe == objs.blazing_blowpipe_uncharged
                // The actual ammo stays dragon darts; only the rendered projectile is substituted.
                val visual = if (ItemAssets.enabled && ascension) 4437
                    else deps.objTypes[objs.dragon_dart].param(params.proj_travel).id
                assertEquals(List(4) { visual }, projectiles.map { it.id })
                assertEquals("Wield", deps.objTypes[pipe].iop[1])
                assertTrue(deps.objTypes[pipe].iop.none { it == "Load" || it == "Unload" })
                if (pipe == objs.toxic_blowpipe || pipe == objs.toxic_blowpipe_uncharged) {
                    assertTrue(useSpecial(deps, npc))
                }
            }
        }
    }

    @Test
    fun GameTestState.`using loading materials spends nothing and never changes the weapon`() =
        runBlowpipeTest {
            player.inv[0] = InvObj(objs.toxic_blowpipe_uncharged)
            player.inv[1] = InvObj(objs.zulrahs_scales, 100)
            player.inv[2] = InvObj(objs.bronze_dart, 100)
            val before = (0..2).map { player.inv[it] }
            player.opHeldU(1, 0)
            advance()
            player.opHeldU(2, 0)
            advance()
            assertEquals(before, (0..2).map { player.inv[it] })
        }

    private fun GameTestScope.useSpecial(
        deps: Dependencies,
        target: PathingEntity,
        style: RangedAttackStyle = RangedAttackStyle.Rapid,
    ): Boolean {
        val obj = checkNotNull(player.righthand)
        val special = checkNotNull(deps.specials[obj]) as SpecialAttack.Ranged
        val attack = CombatAttack.Ranged(obj, RangedAttackType.Light, style)
        var activated = false
        player.withProtectedAccess { activated = special.attack(this, target, attack) }
        return activated
    }

    private fun GameTestScope.rollShot(damage: Int, scaleRoll: Int = 1) {
        random.next = 0
        random.then = damage
    }

    private fun loaded(
        pipe: ObjType = objs.toxic_blowpipe,
        scales: Int = 10,
        dart: ObjType = objs.dragon_dart,
        darts: Int = 10,
    ): InvObj = InvObj(pipe)

    private fun GameTestScope.equip(
        pipe: ObjType = objs.toxic_blowpipe,
        scales: Int = 10,
        dart: ObjType = objs.dragon_dart,
        darts: Int = 10,
    ) {
        player.righthand = loaded(pipe, scales, dart, darts)
        player.stats[stats.ranged] = 99
    }

    private fun GameTestScope.spawnDummy(): Npc {
        val npc = spawnNpc(CoordGrid(0, 50, 50, 0, 0), dummy)
        player.placeAt(npc.coords.translateZ(1))
        return npc
    }

    private fun GameTestScope.shoot(
        deps: Dependencies,
        target: PathingEntity,
        style: RangedAttackStyle = RangedAttackStyle.Rapid,
    ) {
        val obj = checkNotNull(player.righthand)
        val weapon = checkNotNull(deps.registry.getRanged(obj))
        val attack = CombatAttack.Ranged(obj, RangedAttackType.Light, style)
        player.withProtectedAccess {
            val handled =
                when (target) {
                    is Npc -> weapon.attack(this, target, attack)
                    is Player -> weapon.attack(this, target, attack)
                }
            assertTrue(handled)
        }
    }

    private fun Npc.pendingHits(): List<Pair<Hit, Int>> = buildList {
        val iterator = queueList.iterator() ?: return@buildList
        while (iterator.hasNext()) {
            val queue = iterator.next()
            val hit = queue.args
            if (hit is Hit) add(hit to queue.remainingCycles)
        }
        iterator.cleanUp()
    }

    private fun GameTestState.runBlowpipeTest(
        combat: Boolean = false,
        testBody: GameTestScope.(Dependencies) -> Unit,
    ) =
        runInjectedGameTest(
            Dependencies::class,
            TestModule,
            weaponScript,
            specialAttackScript,
            NpcHitScript::class,
            PlayerHitScript::class,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            UnlimitedWeaponCharges::class,
            HeldOpScript::class,
            HeldUOpScript::class,
            *if (combat) arrayOf(pvnCombatScript) else emptyArray(),
            testBody = testBody,
        )

    class Dependencies
    @Inject
    constructor(
        val registry: WeaponRegistry,
        val objTypes: ObjTypeList,
        val bonuses: WornBonuses,
        val speeds: WeaponSpeeds,
        val types: AttackTypes,
        val attacks: PlayerAttackManager,
        val zoneUpdates: ZoneUpdateMap,
        val specials: SpecialAttackRegistry,
        val accuracy: PvNRangedAccuracy,
        val specialWeapons: SpecialAttackWeapons,
    )

    private object TestModule : AbstractModule() {
        override fun configure() {
            install(WeaponModule())
            install(SpecialAttackModule())
            install(MagicSpellModule())
            install(RangedWeaponsModule())
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        private var Player.attackMode by intVarp(varps.com_mode)
        private var Player.specialEnergy by intVarp(varps.sa_energy)
        private var Player.selectedSpecial by intVarp(varps.sa_attack)

        @Suppress("UNCHECKED_CAST")
        private val weaponScript =
            Class.forName("org.rsmod.api.weapons.scripts.WeaponScript").kotlin
                as KClass<out PluginScript>

        @Suppress("UNCHECKED_CAST")
        private val specialAttackScript =
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as KClass<out PluginScript>

        @Suppress("UNCHECKED_CAST")
        private val pvnCombatScript =
            Class.forName("org.rsmod.api.combat.scripts.PvNCombatScript").kotlin
                as KClass<out PluginScript>

        private val dummy =
            npcTypeFactory.create {
                name = "Dummy"
                size = 1
                hitpoints = 200
                defence = 50
                op[1] = "Attack"
                defaultMode = NpcMode.None
            }
    }
}
