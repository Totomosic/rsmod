package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.manager.CombatSplashTargets
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.content.other.special.attacks.configs.SpecialAttackSynths
import org.rsmod.content.other.special.attacks.configs.special_objs
import org.rsmod.content.other.special.attacks.configs.special_seqs
import org.rsmod.content.other.special.attacks.configs.special_spots
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.map.CardinalDirection

class CrystalHalberdSpecialAttack
@Inject
constructor(private val targets: CombatSplashTargets, private val world: WorldRepository) :
    SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val sweep = Sweep(manager, targets, world)
        registerMelee(special_objs.crystal_halberd, sweep)
        registerMelee(special_objs.crystal_halberd_2500, sweep)
    }

    private class Sweep(
        private val manager: SpecialAttackManager,
        private val targets: CombatSplashTargets,
        private val world: WorldRepository,
    ) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee) =
            sweep(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee) =
            sweep(target, attack)

        private fun ProtectedAccess.sweep(
            primary: PathingEntity,
            attack: CombatAttack.Melee,
        ): Boolean {
            if (coords.level != primary.coords.level) {
                manager.continueCombat(this, primary)
                return false
            }

            val facing = player.calculateCardinalDirection(primary)
            val spot =
                when (facing) {
                    CardinalDirection.South -> special_spots.crystal_sweep_south
                    CardinalDirection.North -> special_spots.crystal_sweep_north
                    CardinalDirection.West -> special_spots.crystal_sweep_west
                    CardinalDirection.East -> special_spots.crystal_sweep_east
                }
            anim(special_seqs.halberd_sweep)
            world.spotanimMap(spot, coords)
            manager.soundArea(player, SpecialAttackSynths.halberdSwipe)

            if (primary is Npc && primary.size > 1) {
                hit(primary, attack, twice = true)
            } else {
                val acrossX = facing == CardinalDirection.North || facing == CardinalDirection.South
                val limit = if (primary is Player) 3 else 10
                // The splash search includes the primary first, even on a crowded tile.
                val victims =
                    targets.find(this, primary).asSequence().filter {
                        if (acrossX) it.coords.z == primary.coords.z
                        else it.coords.x == primary.coords.x
                    }
                for (victim in victims.take(limit)) hit(victim, attack)
            }
            manager.continueCombat(this, primary)
            return true
        }

        private fun ProtectedAccess.hit(
            target: PathingEntity,
            attack: CombatAttack.Melee,
            twice: Boolean = false,
        ) {
            fun rollAndQueue(accuracy: Double): Int {
                val damage =
                    manager.rollMeleeDamage(
                        this,
                        target,
                        attack,
                        accuracyMultiplier = accuracy,
                        maxHitMultiplier = 1.1,
                        blockType = MeleeAttackType.Slash,
                    )
                manager.queueMeleeHit(this, target, damage)
                return damage
            }

            val first = rollAndQueue(1.0)
            val second = if (twice) rollAndQueue(0.75) else 0
            manager.giveCombatXp(this, target, attack, first + second)
        }
    }
}
