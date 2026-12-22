package org.rsmod.content.other.special.weapons.melee

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.area.checker.WildernessArea
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.CombatStance
import org.rsmod.api.combat.commons.rollDamage
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.hunt.NpcSearch
import org.rsmod.api.hunt.PlayerSearch
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.player.bonus.WornBonuses
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.weapons.MeleeWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponObjs
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponSeqs
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponSpots
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.synth.SynthType
import org.rsmod.game.type.hunt.HuntVis
import org.rsmod.map.CoordGrid

class ObligatorWeapons
@Inject
constructor(
    private val damageRandom: GameRandom,
    private val search: NpcSearch,
    private val players: PlayerSearch,
    private val bonuses: WornBonuses,
) : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        val weapon = Obligator(manager, damageRandom, search, players, bonuses)
        register(ArchiveWeaponObjs.obligator, weapon)
        register(ArchiveWeaponObjs.obligator_uncharged, weapon)
    }

    private class Obligator(
        private val manager: WeaponAttackManager,
        private val damageRandom: GameRandom,
        private val search: NpcSearch,
        private val players: PlayerSearch,
        private val bonuses: WornBonuses,
    ) : MeleeWeapon {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Melee,
        ): Boolean {
            val smash = attack.stance == CombatStance.Stance4
            val thrust = !smash
            val line = if (smash) emptyList() else attackLine(coords, target)
            val victims = if (smash) listOf(target) else lineTargets(target, line)
            for (npc in victims) {
                val tiles = if (thrust) line.count { covers(npc, it) }.coerceIn(1, 3) else 1
                hit(npc, attack, thrust, tiles)
            }
            manager.setNextAttackDelay(this, if (smash) 3 else 5)
            playObligatorFx(attack, thrust)
            manager.continueCombat(this, target)
            return true
        }

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Melee,
        ): Boolean {
            val smash = attack.stance == CombatStance.Stance4
            val thrust = !smash
            val victims = mutableListOf(target)
            if (
                !smash &&
                    target.vars[varbits.protect_from_melee] == 0 &&
                    mapMultiway() &&
                    inArea(areas.multiway, target.coords)
            ) {
                val line = attackLine(coords, target.coords, 1)
                victims +=
                    players
                        .findAll(coords, maxDistance = 3, vis = HuntVis.LineOfSight)
                        .filter {
                            it !== player &&
                                it !== target &&
                                it.isValidTarget() &&
                                it.coords in line &&
                                inArea(areas.multiway, it.coords) &&
                                canPiercePlayer(it)
                        }
                        .take(2)
                        .toList()
            }
            for (victim in victims) hit(victim, attack, thrust, tiles = 1)
            manager.setNextAttackDelay(this, if (attack.stance == CombatStance.Stance4) 3 else 5)
            playObligatorFx(attack, thrust)
            manager.continueCombat(this, target)
            return true
        }

        private fun ProtectedAccess.playObligatorFx(attack: CombatAttack.Melee, thrust: Boolean) {
            val style = if (thrust) "thrust" else "smash"
            val bodyStyle = if (player.appearance.bodyType == 1) "${style}_1" else style
            if (ItemAssets.enabled) {
                // These are private server cues, not area sounds or per-victim hit effects.
                anim(ArchiveWeaponSeqs.native.getValue(bodyStyle))
                val cues = if (thrust) thrustSounds else smashSounds
                for ((synth, delay) in cues) soundSynth(synth, delay = delay)
            } else {
                // A visuals-only or vanilla cache does not contain the new synths.
                manager.playWeaponFx(this, attack, ArchiveWeaponSeqs.native[bodyStyle])
            }
            if (!thrust || ArchiveWeaponSpots.thrust.isEmpty()) return
            val chargeOffset = if (attack.weapon?.id == ArchiveWeaponObjs.obligator.id) 0 else 1
            val bodyOffset = if (player.appearance.bodyType == 1) 2 else 0
            spotanim(ArchiveWeaponSpots.thrust[bodyOffset + chargeOffset])
        }

        private fun ProtectedAccess.lineTargets(primary: Npc, line: List<CoordGrid>): List<Npc> {
            if (
                line.isEmpty() ||
                    protectsMelee(primary) ||
                    !mapMultiway() ||
                    !inArea(areas.multiway, primary.coords)
            )
                return listOf(primary)
            val others =
                search
                    .findAllAny(coords, distance = 3, vis = HuntVis.LineOfSight)
                    .filter {
                        it !== primary &&
                            it.isValidTarget() &&
                            it.visType.hasOp(InteractionOp.Op2) &&
                            inArea(areas.multiway, it.coords) &&
                            line.any { tile -> covers(it, tile) }
                    }
                    .toList()
                    .sortedBy { npc -> line.indexOfFirst { covers(npc, it) } }
                    .take(2)
            return listOf(primary) + others
        }

        private fun ProtectedAccess.canPiercePlayer(target: Player): Boolean {
            if (!WildernessArea.contains(coords) || !WildernessArea.contains(target.coords))
                return false
            val difference = abs(player.combatLevel - target.combatLevel)
            return difference <=
                minOf(WildernessArea.level(coords), WildernessArea.level(target.coords))
        }

        private fun protectsMelee(npc: Npc): Boolean =
            npc.visType.headIconIndex.indices.any {
                npc.visType.headIconGraphic[it] == 440 &&
                    npc.visType.headIconIndex[it] in setOf(0, 7, 8)
            }

        private fun damageRollCount(target: PathingEntity): Int {
            val (stab, slash, crush) =
                when (target) {
                    is Npc ->
                        Triple(
                            target.visType.param(params.defence_stab),
                            target.visType.param(params.defence_slash),
                            target.visType.param(params.defence_crush),
                        )
                    is Player ->
                        Triple(
                            bonuses.defensiveStabBonus(target),
                            bonuses.defensiveSlashBonus(target),
                            bonuses.defensiveCrushBonus(target),
                        )
                }
            return 2 + (if (stab > crush) 1 else 0) + (if (slash > crush) 1 else 0)
        }

        private fun ProtectedAccess.hit(
            target: PathingEntity,
            attack: CombatAttack.Melee,
            thrust: Boolean,
            tiles: Int,
        ) {
            val crushAttack = attack.copy(type = MeleeAttackType.Crush)
            val accurate =
                manager.rollMeleeAccuracy(
                    this,
                    target,
                    MeleeAttackType.Crush,
                    attack.style,
                    MeleeAttackType.Crush,
                    1.0,
                )
            val damage =
                if (!accurate) 0
                else {
                    val max =
                        manager.calculateMeleeMaxHit(
                            this,
                            target,
                            MeleeAttackType.Crush,
                            attack.style,
                            1.0,
                        )
                    val rolls = if (thrust) damageRollCount(target) else 1
                    val forced = manager.alwaysMaxHit(this, target, HitType.Melee)
                    val rolled =
                        if (forced) max
                        else (1..rolls).maxOf { damageRandom.rollDamage(max, target) }
                    rolled * (100 + (tiles - 1) * 20) / 100
                }
            manager.giveCombatXp(this, target, crushAttack, damage)
            manager.queueMeleeHit(this, target, damage)
        }
    }

    companion object {
        // Delays are client cycles, not game ticks. Captured timings are documented in
        // https://github.com/scimgg/scimgg/blob/main/docs/research/fractured-archive-weapons.md#obligator
        private val thrustSounds =
            listOf(
                SynthType(12657, "tfa_obligator_multihit_prep_01") to 11,
                SynthType(12654, "tfa_obligator_multihit_magic_stretch_01") to 26,
                SynthType(12655, "tfa_obligator_multihit_metal_impact_01") to 30,
            )
        private val smashSounds =
            listOf(
                SynthType(12652, "tfa_obligator_attack_prep_02") to 6,
                SynthType(12653, "tfa_obligator_attack_whoosh_01") to 30,
            )

        /** The first tile is the nearest tile of the selected NPC, followed by two behind it. */
        internal fun attackLine(source: CoordGrid, target: Npc): List<CoordGrid> =
            attackLine(source, target.coords, target.size)

        private fun attackLine(source: CoordGrid, target: CoordGrid, size: Int): List<CoordGrid> {
            if (source.level != target.level) return emptyList()
            val x = source.x.coerceIn(target.x, target.x + size - 1)
            val z = source.z.coerceIn(target.z, target.z + size - 1)
            val dx = x - source.x
            val dz = z - source.z
            if (abs(dx) + abs(dz) != 1) return emptyList()
            return (1..3).map { source.translate(dx * it, dz * it) }
        }

        private fun covers(npc: Npc, tile: CoordGrid): Boolean =
            tile.level == npc.coords.level &&
                tile.x in npc.coords.x until npc.coords.x + npc.size &&
                tile.z in npc.coords.z until npc.coords.z + npc.size
    }
}
