@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.special.weapons

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.sound.SynthSound
import net.rsprot.protocol.game.outgoing.zone.payload.MapProjAnimV2
import net.rsprot.protocol.game.outgoing.zone.payload.SoundArea
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.CombatStance
import org.rsmod.api.combat.commons.styles.AttackStyle
import org.rsmod.api.combat.commons.styles.MagicAttackStyle
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.combat.weapon.WeaponSpeeds
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.ObligatorVisuals
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.npcs
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.hunt.NpcSearch
import org.rsmod.api.hunt.PlayerSearch
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.inv.HeldUOpScript
import org.rsmod.api.player.bonus.WornBonuses
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.specials.SpecialAttack
import org.rsmod.api.specials.SpecialAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.api.weapons.WeaponRegistry
import org.rsmod.api.weapons.attack
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponObjs as items
import org.rsmod.content.other.special.weapons.configs.special_weapon_objs
import org.rsmod.content.other.special.weapons.magic.ZoryasTomeBuff
import org.rsmod.content.other.special.weapons.melee.ObligatorWeapons
import org.rsmod.content.other.special.weapons.scripts.charge.UnlimitedWeaponCharges
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.spot.EntitySpotanim
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.util.ParamMapBuilder
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

class ArchiveWeaponsTest {
    @Test
    fun GameTestState.`shard graphics follow the expanded pack without changing the item`() =
        runArchive { d ->
            val shard = d.types[items.ascension_shards]
            val appearance =
                listOf(shard.model, shard.zoom2d, shard.xan2d, shard.yan2d, shard.xof2d, shard.yof2d)
            val expected =
                if (ItemAssets.enabled) listOf(62111, 1800, 414, 1944, 3, 0)
                else listOf(37961, 1032, 700, 54, -1, -1)
            assertEquals(expected, appearance)
            assertEquals("Ascension shards", shard.name)
            assertTrue(shard.stackable)
            assertEquals(1000, shard.cost)
        }

    @ParameterizedTest
    @CsvSource("1, 1", "2, 1", "3, 1", "4, 1", "5, 2", "6, 2", "7, 2", "8, 2")
    fun `tome projectiles take one tick through four tiles and two ticks beyond`(
        distance: Int,
        travelTicks: Int,
        state: GameTestState,
    ) {
        for (mode in listOf("normal", "special", "empowered")) state.runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            player.placeAt(npc.coords.translateZ(-distance))
            if (mode == "empowered") d.buff.update(player, 3)
            random.next = 0
            random.then = 5
            cast(d, npc, special = mode == "special")
            val projectile =
                checkNotNull(d.zoneUpdates[ZoneKey.from(player.coords)])
                    .filterIsInstance<MapProjAnimV2>()
                    .single()
            if (ItemAssets.enabled) {
                assertEquals(if (mode == "special") 4428 else 4427, projectile.id)
                assertEquals(30, projectile.startTime)
                assertEquals(35 + 5 * distance, projectile.endTime)
                assertEquals(140, projectile.startHeight)
                assertEquals(124, projectile.endHeight)
                assertEquals(25, projectile.angle)
                assertEquals(75, projectile.progress)
                val impact = when (mode) {
                    "special" -> 4430
                    "empowered" -> 4431
                    else -> 4429
                }
                assertEquals(listOf(impact), npc.pendingSpotanims.toLongArray().map { EntitySpotanim(it).id })
            }
            assertEquals(travelTicks, projectile.endTime / 30)
            assertTrue(projectile.startTime < projectile.endTime)
            advance(ticks = travelTicks)
            assertEquals(1000, npc.hitpoints)
            advance()
            assertEquals(995, npc.hitpoints)
        }
    }

    @ParameterizedTest
    @CsvSource("0, true, false", "0, false, true", "1, true, true", "1, false, false")
    fun `Tome uses its own body and form visuals when enabled`(
        body: Int, charged: Boolean, special: Boolean, state: GameTestState,
    ) = state.runArchive { d ->
        val npc = dummy()
        val item = if (charged) items.zoryas_tome else items.zoryas_tome_uncharged
        equip(item)
        player.appearance.bodyType = body
        random.next = 0
        random.then = 5
        cast(d, npc, special)
        val native = ItemAssets.enabled
        val type = d.types[item]
        assertEquals(if (native) 62109 else 35744, type.model)
        assertEquals(if (native) 62542 else 35372, type.manwear)
        assertEquals(if (native) 62542 else 39555, type.womanwear)
        if (native) {
            assertEquals(if (charged) 34 else 0, type.zan2d)
            assertEquals(if (charged) 0 else -35, type.ambient)
            val anim = (if (special) 15140 else 15139) + 7 * body
            val fx = (if (special) 4432 else 4433) + 2 * body
            assertEquals(anim, player.pendingSequence.id)
            assertEquals(listOf(fx), player.pendingSpotanims.toLongArray().map { EntitySpotanim(it).id })
            assertEquals(15135 + 7 * body, ObligatorVisuals.sequence(type.param(params.bas_readyanim).id, body))
        }
    }

    @Test
    fun GameTestState.`both tome forms reach one tile farther than Eye of Ayak`() = runArchive { d ->
        val eyeRange = d.types[special_weapon_objs.eye_of_ayak].param(params.attackrange)
        assertEquals(6, eyeRange)
        for (tome in listOf(items.zoryas_tome, items.zoryas_tome_uncharged)) {
            assertEquals(eyeRange + 1, d.types[tome].param(params.attackrange))
            assertEquals(AttackStyle.LongrangeMagic, d.styles.resolve(d.types[tome], 3))
        }
    }

    @ParameterizedTest
    @CsvSource("85, 20", "99, 26", "102, 27")
    fun `tome uses current magic and its innate fifteen percent damage`(
        level: Int,
        expected: Int,
        state: GameTestState,
    ) =
        state.runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            player.setCurrentLevel(stats.magic, level)
            random.next = 0
            random.then = expected
            cast(d, npc)
            assertEquals(expected, player.vars[varps.com_maxhit])
            assertEquals(expected, npc.hits().single())
            assertEquals(3, player.actionDelay - player.currentMapClock)
        }

    @Test
    fun GameTestState.`successful tome special empowers exactly three faster attacks`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            random.next = 0
            random.then = 5
            cast(d, npc, special = true)
            assertEquals(3, d.buff.count(player))
            assertEquals(41, player.vars[varps.com_maxhit])
            assertEquals(3, player.actionDelay - player.currentMapClock)
            for (left in 2 downTo 0) {
                random.next = 0
                random.then = 5
                cast(d, npc)
                assertEquals(left, d.buff.count(player))
                assertEquals(41, player.vars[varps.com_maxhit])
                assertEquals(2, player.actionDelay - player.currentMapClock)
            }
            random.next = 0
            random.then = 5
            cast(d, npc)
            assertEquals(26, player.vars[varps.com_maxhit])
            assertEquals(3, player.actionDelay - player.currentMapClock)
        }

    @Test
    fun GameTestState.`back to back specials stack bonuses and cap stored attacks at five`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            repeat(2) {
                random.next = 0
                random.then = 5
                cast(d, npc, special = true)
            }
            assertEquals(5, d.buff.count(player))
            assertEquals(57, player.vars[varps.com_maxhit])
            val special = d.specials[InvObj(items.zoryas_tome)] as SpecialAttack.Magic
            assertEquals(500, special.energyInHundreds)
        }

    @Test
    fun GameTestState.`missed special does not grant a buff`() = runArchive { d ->
        val npc = dummy()
        equip(items.zoryas_tome_uncharged)
        random.next = 9999
        cast(d, npc, special = true)
        assertEquals(0, d.buff.count(player))
        assertEquals(listOf(0), npc.hits())
        assertEquals(3, player.actionDelay - player.currentMapClock)
    }

    @Test
    fun GameTestState.`empowered splash consumes a buff charge`() = runArchive { d ->
        val npc = dummy()
        equip(items.zoryas_tome_uncharged)
        d.buff.update(player, 3)
        random.next = 9999
        cast(d, npc)
        assertEquals(2, d.buff.count(player))
        assertEquals(2, player.actionDelay - player.currentMapClock)
    }

    @Test
    fun GameTestState.`buff survives switches refreshes its timer and expires after fifty ticks`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            val tome = player.worn[3]
            random.next = 0
            random.then = 5
            cast(d, npc, special = true)
            player.clearInteraction()
            player.worn[3] = InvObj(objs.dragon_longsword)
            advance(ticks = 49)
            assertEquals(3, d.buff.count(player))
            player.worn[3] = tome
            random.next = 0
            random.then = 5
            cast(d, npc)
            player.clearInteraction()
            advance(ticks = 49)
            assertEquals(2, d.buff.count(player))
            advance()
            assertEquals(0, d.buff.count(player))
        }

    @Test
    fun GameTestState.`unused special attacks expire fifty ticks after casting while switched`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome)
            random.next = 0
            random.then = 5
            cast(d, npc, special = true)
            player.clearInteraction()
            advance(ticks = 25)
            equip(objs.dragon_longsword)
            advance(ticks = 24)
            assertEquals(3, d.buff.count(player))
            advance()
            equip(items.zoryas_tome)
            assertEquals(0, d.buff.count(player))
            random.next = 0
            random.then = 5
            cast(d, npc)
            assertEquals(3, player.actionDelay - player.currentMapClock)
            assertEquals(26, player.vars[varps.com_maxhit])
        }

    @Test
    fun GameTestState.`both teleport APIs clear stored tome buffs`() {
        for (jump in listOf(false, true)) runArchive { d ->
            dummy()
            d.buff.update(player, 3)
            player.withProtectedAccess {
                if (jump) telejump(coords.translateZ(1)) else teleport(coords.translateZ(1))
            }
            assertEquals(0, d.buff.count(player))
        }
    }

    @Test
    fun GameTestState.`combat dummy grants all three empowered tome casts`() = runArchive { d ->
        val npc = dummy(combatDummy = true)
        equip(items.zoryas_tome_uncharged)
        cast(d, npc, special = true)
        assertEquals(3, d.buff.count(player))
        repeat(3) { index ->
            cast(d, npc)
            assertEquals(2 - index, d.buff.count(player))
            assertEquals(2, player.actionDelay - player.currentMapClock)
            assertEquals(41, npc.hits().last())
        }
    }

    @ParameterizedTest
    @CsvSource("0, 0, 2", "1, 0, 3", "0, 1, 3", "1, 1, 4", "-1, -1, 2")
    fun `charged thrust rolls damage two to four times and picks highest`(
        stab: Int,
        slash: Int,
        rolls: Int,
        state: GameTestState,
    ) {
        val damage = SequenceDamage()
        state.runArchive(damage) { d ->
            val npc = dummy(stab = stab, slash = slash)
            equip(items.obligator_uncharged)
            random.next = 0
            melee(d, npc)
            assertEquals(rolls, damage.calls)
            assertEquals(listOf(rolls), npc.hits())
            assertEquals(5, player.actionDelay - player.currentMapClock)
        }
    }

    @Test
    fun GameTestState.`smash is one damage roll at three ticks and consumes no charge`() {
        val damage = SequenceDamage()
        runArchive(damage) { d ->
            val npc = dummy(stab = 100, slash = 100)
            equip(items.obligator_uncharged)
            multi(d, listOf(player.coords, npc.coords))
            val other = spawnNpc(npc.coords, npc.type)
            random.next = 0
            melee(d, npc, smash = true)
            assertEquals(1, damage.calls)
            assertEquals(listOf(1), npc.hits())
            assertTrue(other.hits().isEmpty())
            assertEquals(3, player.actionDelay - player.currentMapClock)
        }
    }

    @Test
    fun GameTestState
        .`thrust line works in all directions excludes sides and caps targets at three`() {
        for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) runArchive { d ->
            val primary = dummy()
            player.placeAt(primary.coords.translate(-dx, -dz))
            equip(items.obligator_uncharged)
            val behind = spawnNpc(primary.coords.translate(dx, dz), primary.type)
            val end = spawnNpc(primary.coords.translate(dx * 2, dz * 2), primary.type)
            val outside = spawnNpc(primary.coords.translate(dx * 3, dz * 3), primary.type)
            val side = spawnNpc(primary.coords.translate(dz, dx), primary.type)
            multi(
                d,
                listOf(
                    player.coords,
                    primary.coords,
                    behind.coords,
                    end.coords,
                    outside.coords,
                    side.coords,
                ),
            )
            repeat(3) {
                random.next = 0
                random.then = 5
                random.then = 6
            }
            melee(d, primary)
            assertEquals(1, primary.hits().size)
            assertEquals(1, behind.hits().size)
            assertEquals(1, end.hits().size)
            assertTrue(outside.hits().isEmpty())
            assertTrue(side.hits().isEmpty())
        }
    }

    @Test
    fun GameTestState.`thrust supports stacked targets and still caps at three`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.obligator_uncharged)
            val stack = List(4) { spawnNpc(npc.coords, npc.type) }
            multi(d, listOf(player.coords, npc.coords))
            repeat(3) {
                random.next = 0
                random.then = 5
                random.then = 6
            }
            melee(d, npc)
            assertEquals(1, npc.hits().size)
            assertEquals(2, stack.count { it.hits().isNotEmpty() })
        }

    @ParameterizedTest
    @CsvSource("1, false, 10", "2, false, 12", "3, false, 14", "5, false, 14", "3, true, 14")
    fun `size bonus counts actual tiles intersected by thrust`(
        size: Int,
        corner: Boolean,
        expected: Int,
        state: GameTestState,
    ) {
        state.runArchive(ConstantDamage(10)) { d ->
            val npc = dummy(size = size)
            if (corner) player.placeAt(npc.coords.translate(size, size - 1))
            equip(items.obligator_uncharged)
            random.next = 0
            melee(d, npc)
            assertEquals(listOf(expected), npc.hits())
        }
    }

    @Test
    fun GameTestState.`combat styles and speeds agree with the selectable stances`() =
        runArchive { d ->
            for ((stance, style, speed) in
                listOf(
                    Triple(0, AttackStyle.AccurateMelee, 5),
                    Triple(1, AttackStyle.AggressiveMelee, 5),
                    Triple(3, AttackStyle.AggressiveMelee, 3),
                )) {
                player.worn[3] = InvObj(items.obligator)
                VarPlayerIntMapSetter.set(player, varps.com_mode, stance)
                assertEquals(style, d.styles.get(player))
                assertEquals(speed, d.speeds.actual(player))
            }
            for (item in
                listOf(
                    items.obligator,
                    items.obligator_uncharged,
                    items.zoryas_tome,
                    items.zoryas_tome_uncharged,
                )) {
                assertEquals(Wearpos.LeftHand.slot, d.types[item].wearpos2)
                assertEquals(85, d.types[item].param(params.statreq1_level))
            }
            assertEquals(34715, items.obligator.id)
            assertEquals(34725, items.zoryas_tome.id)
            val type = d.types[items.obligator]
            val native = ObligatorVisuals.enabled
            assertEquals(if (native) 15123 else 8288, type.param(params.attack_anim_stance1).id)
            assertEquals(if (native) 15123 else 8288, type.param(params.attack_anim_stance2).id)
            assertEquals(if (native) 15122 else 390, type.param(params.attack_anim_stance4).id)
        }

    @ParameterizedTest
    @CsvSource(
        "0, true, false", "0, false, false", "1, true, false", "1, false, false",
        "0, true, true", "0, false, true", "1, true, true", "1, false, true",
    )
    fun `equipped model and actual attack outputs match active pack and player body`(
        body: Int,
        charged: Boolean,
        smash: Boolean,
        state: GameTestState,
    ) = state.runArchive(ConstantDamage(1)) { d ->
        val item = if (charged) items.obligator else items.obligator_uncharged
        equip(item)
        player.appearance.bodyType = body
        val type = d.types[item]
        val native = ObligatorVisuals.enabled
        val variant = if (charged) 0 else 1
        assertEquals(if (native) 62000 + variant else 38832, type.model)
        assertEquals(if (native) 62543 + variant * 2 else 38829, type.manwear)
        assertEquals(if (native) 62544 + variant * 2 else 38827, type.womanwear)
        val npc = dummy()
        random.next = 0
        melee(d, npc, smash)
        val privateSounds = client.mapOf<SynthSound, Pair<Int, Int>> { it.id to it.delay }
        val areaSounds =
            d.zoneUpdates[ZoneKey.from(player.coords)]?.filterIsInstance<SoundArea>().orEmpty()
        if (ItemAssets.enabled) {
            val expected =
                if (smash) listOf(12652 to 6, 12653 to 30)
                else listOf(12657 to 11, 12654 to 26, 12655 to 30)
            assertEquals(expected, privateSounds)
            assertTrue(areaSounds.isEmpty())
        } else {
            assertTrue(privateSounds.isEmpty())
            assertEquals(listOf(if (smash) 3551 else 2549), areaSounds.map { it.id })
        }
        val anim = if (native) (if (smash) 15122 else 15123) + body * 8 else if (smash) 390 else 8288
        assertEquals(anim, player.pendingSequence.id)
        val effects = player.pendingSpotanims.toLongArray().map { EntitySpotanim(it).id }
        val expectedEffects = if (native && !smash) listOf(4423 + body * 2 + variant) else emptyList()
        assertEquals(expectedEffects, effects)
        assertEquals(if (smash) 3 else 5, player.actionDelay - player.currentMapClock)
    }

    @Test
    fun GameTestState.`special and empowered casts gain one hundred fifty percent accuracy`() =
        runArchive { d ->
            val npc = dummy()
            equip(items.zoryas_tome_uncharged)
            val normalChance =
                d.accuracy.getStaffHitChance(player, npc, MagicAttackStyle.Accurate, 1.0)
            val boostedChance =
                d.accuracy.getStaffHitChance(player, npc, MagicAttackStyle.Accurate, 2.5)
            assertTrue(boostedChance > normalChance)
            random.next = normalChance
            cast(d, npc)
            assertEquals(listOf(0), npc.hits())
            random.next = normalChance
            random.then = 5
            cast(d, npc, special = true)
            assertEquals(3, d.buff.count(player))
            random.next = normalChance
            random.then = 5
            cast(d, npc)
            assertEquals(listOf(0, 5, 5), npc.hits())
        }

    @Test
    fun GameTestState.`secondary large targets gain bonuses only for tiles inside the line`() =
        runArchive(ConstantDamage(10)) { d ->
            val primary = dummy()
            equip(items.obligator_uncharged)
            val largeType =
                npcTypeFactory.create {
                    name = "Large target"
                    size = 3
                    hitpoints = 1000
                    op[1] = "Attack"
                    defaultMode = NpcMode.None
                }
            val secondary = spawnNpc(primary.coords.translateZ(2), largeType)
            multi(d, listOf(player.coords, primary.coords, secondary.coords))
            repeat(2) { random.next = 0 }
            melee(d, primary)
            assertEquals(listOf(10), primary.hits())
            assertEquals(listOf(10), secondary.hits())
        }

    @Test
    fun GameTestState.`single combat never pierces a secondary target`() = runArchive { d ->
        val primary = dummy(position = CoordGrid(3215, 3215))
        player.placeAt(primary.coords.translateZ(-1))
        equip(items.obligator_uncharged)
        val other = spawnNpc(primary.coords.translateZ(1), primary.type)
        random.next = 0
        random.then = 5
        random.then = 6
        melee(d, primary)
        assertEquals(1, primary.hits().size)
        assertTrue(other.hits().isEmpty())
    }

    @Test
    fun GameTestState.`all archive weapon forms work immediately and preserve saved charge bits`() {
        for (item in
            listOf(
                items.zoryas_tome,
                items.zoryas_tome_uncharged,
                items.obligator,
                items.obligator_uncharged,
            )) {
            runArchive { d ->
                val npc = dummy()
                equip(item)
                player.worn[3] = InvObj(item, vars = 1)
                repeat(4) {
                    random.next = 0
                    random.then = 5
                    random.then = 6
                    if (item == items.zoryas_tome || item == items.zoryas_tome_uncharged)
                        cast(d, npc)
                    else melee(d, npc)
                }
                assertEquals(4, npc.hits().size)
                assertEquals(InvObj(item, vars = 1), player.worn[3])
                if (item == items.zoryas_tome || item == items.zoryas_tome_uncharged) {
                    assertTrue(d.specials[InvObj(item)] is SpecialAttack.Magic)
                    assertEquals(
                        500,
                        (d.specials[InvObj(item)] as SpecialAttack.Magic).energyInHundreds,
                    )
                }
                val type = d.types[item]
                assertEquals("Wield", type.iop[1])
                assertEquals("Check", type.iop[2])
                assertTrue(type.iop.none { it == "Charge" || it == "Uncharge" })
            }
        }
    }

    private fun GameTestScope.dummy(
        size: Int = 1,
        stab: Int = 0,
        slash: Int = 0,
        combatDummy: Boolean = false,
        position: CoordGrid = CoordGrid(3200, 3200),
    ): Npc {
        val type =
            npcTypeFactory.create(id = if (combatDummy) npcs.combat_dummy.id else 0) {
                name = "Archive weapon target"
                this.size = size
                hitpoints = 1000
                defence = 50
                magic = 50
                paramMap =
                    ParamMapBuilder()
                        .apply {
                            this[params.defence_stab] = stab
                            this[params.defence_slash] = slash
                        }
                        .toParamMap()
                op[1] = "Attack"
                defaultMode = NpcMode.None
            }
        val npc = spawnNpc(position, type)
        player.placeAt(npc.coords.translateZ(-1))
        return npc
    }

    private fun GameTestScope.equip(empty: ObjType) {
        player.worn[3] = InvObj(empty)
        for (stat in listOf(stats.attack, stats.strength, stats.magic)) player.stats[stat] = 99
    }

    private fun GameTestScope.cast(
        d: Dependencies,
        npc: Npc,
        special: Boolean = false,
        expected: Boolean = true,
    ) {
        val obj = checkNotNull(player.worn[3])
        val attack = CombatAttack.Staff(obj, MagicAttackStyle.Accurate)
        player.withProtectedAccess {
            if (special)
                assertEquals(
                    expected,
                    (d.specials[InvObj(items.zoryas_tome)] as SpecialAttack.Magic).attack(
                        this,
                        npc,
                        attack,
                    ),
                )
            else checkNotNull(d.weapons.getMagic(obj)).attack(this, npc, attack)
        }
    }

    private fun GameTestScope.melee(d: Dependencies, npc: Npc, smash: Boolean = false) {
        val obj = checkNotNull(player.worn[3])
        val attack =
            CombatAttack.Melee(
                obj,
                MeleeAttackType.Crush,
                if (smash) MeleeAttackStyle.Aggressive else MeleeAttackStyle.Accurate,
                if (smash) CombatStance.Stance4 else CombatStance.Stance1,
            )
        player.withProtectedAccess {
            checkNotNull(d.weapons.getMelee(obj)).attack(this, npc, attack)
        }
    }

    private fun Npc.hits(): List<Int> = buildList {
        val iterator = queueList.iterator() ?: return@buildList
        while (iterator.hasNext()) {
            val args = iterator.next().args
            if (args is Hit) add(args.damage)
        }
        iterator.cleanUp()
    }

    private fun multi(d: Dependencies, coords: List<CoordGrid>) {
        for (coord in coords) d.areas.registerAll(
            coord,
            listOf(areas.multiway.id.toShort()).iterator(),
        )
    }

    private fun GameTestState.runArchive(
        damage: GameRandom? = null,
        body: GameTestScope.(Dependencies) -> Unit,
    ) =
        runInjectedGameTest(
            Dependencies::class,
            TestModule(damage),
            weaponScript,
            specialScript,
            NpcHitScript::class,
            PlayerHitScript::class,
            WeaponAttackStylesScript::class,
            UnlimitedWeaponCharges::class,
            HeldOpScript::class,
            HeldUOpScript::class,
            testBody = body,
        )

    class Dependencies
    @Inject
    constructor(
        val weapons: WeaponRegistry,
        val specials: SpecialAttackRegistry,
        val manager: WeaponAttackManager,
        val buff: ZoryasTomeBuff,
        val areas: AreaIndex,
        val types: ObjTypeList,
        val styles: AttackStyles,
        val speeds: WeaponSpeeds,
        val accuracy: AccuracyFormulae,
        val zoneUpdates: ZoneUpdateMap,
    )

    private class TestModule(private val damage: GameRandom?) : AbstractModule() {
        override fun configure() {
            install(WeaponModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            install(MagicWeaponsModule())
            install(MeleeWeaponsModule())
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
        }

        @Provides
        fun obligator(
            random: GameRandom,
            search: NpcSearch,
            players: PlayerSearch,
            bonuses: WornBonuses,
        ): ObligatorWeapons = ObligatorWeapons(damage ?: random, search, players, bonuses)
    }

    private class SequenceDamage : GameRandom {
        var calls = 0

        override fun of(minInclusive: Int, maxInclusive: Int): Int =
            (++calls).coerceAtMost(maxInclusive)

        override fun of(maxExclusive: Int): Int = error("Unexpected damage call")

        override fun randomDouble(): Double = error("Unexpected damage call")
    }

    private class ConstantDamage(private val value: Int) : GameRandom {
        override fun of(minInclusive: Int, maxInclusive: Int): Int =
            value.coerceIn(minInclusive, maxInclusive)

        override fun of(maxExclusive: Int): Int = error("Unexpected damage call")

        override fun randomDouble(): Double = error("Unexpected damage call")
    }

    private companion object {
        @Suppress("UNCHECKED_CAST")
        private val weaponScript =
            Class.forName("org.rsmod.api.weapons.scripts.WeaponScript").kotlin
                as KClass<out PluginScript>
        @Suppress("UNCHECKED_CAST")
        private val specialScript =
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as KClass<out PluginScript>
    }
}
