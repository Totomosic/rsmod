package org.rsmod.content.other.special.attacks.ranged

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.manager.RangedAmmoManager
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.quiver
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.RangedSpecialAttack
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.special.attacks.configs.SpecialAttackSynths
import org.rsmod.content.other.special.attacks.configs.special_objs
import org.rsmod.content.other.special.attacks.configs.special_seqs
import org.rsmod.content.other.special.attacks.configs.special_spots
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.DamageRoll
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjTypeList

class ZaryteCrossbowSpecialAttack
@Inject
constructor(
    private val combat: PlayerAttackManager,
    private val ammunition: RangedAmmoManager,
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
) : SpecialAttackMap, RangedSpecialAttack {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerRanged(special_objs.zaryte_crossbow, this@ZaryteCrossbowSpecialAttack)
        registerRanged(special_objs.zaryte_crossbow_lms, this@ZaryteCrossbowSpecialAttack)
    }

    override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged) =
        evoke(target, attack)

    override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged) =
        evoke(target, attack)

    private fun ProtectedAccess.evoke(target: PathingEntity, attack: CombatAttack.Ranged): Boolean {
        val bolt =
            if (player.quiver?.id == special_objs.ruby_dragon_bolts_e.id)
                special_objs.ruby_dragon_bolts_e
            else special_objs.ruby_bolts_e
        anim(special_seqs.evoke)
        soundSynth(SpecialAttackSynths.evoke)
        val projectile =
            combat.spawnProjectile(player, target, special_spots.evoke_travel, projanims.bolt)
        val damage = rollShot(target, attack, InvObj(bolt), projectile.clientCycles)
        combat.giveCombatXp(player, target, attack, damage)
        if (player.quiver?.id == bolt.id) {
            ammunition.useQuiverAmmo(
                player,
                objTypes[bolt],
                target.coords,
                projectile.rangedServerCycles,
            )
        }
        combat.queueRangedHit(
            player,
            target,
            bolt,
            damage,
            projectile.clientCycles,
            projectile.rangedServerCycles,
        )
        combat.continueCombat(player, target)
        return true
    }

    private fun ProtectedAccess.rollShot(
        target: PathingEntity,
        attack: CombatAttack.Ranged,
        bolt: InvObj,
        clientDelay: Int,
    ): Int {
        if (!combat.canDamage(player, target, HitType.Ranged)) return 0
        val accurate =
            combat.alwaysMaxHit(player, target, HitType.Ranged) ||
                combat.rollRangedAccuracy(
                    player,
                    target,
                    attack.type,
                    attack.style,
                    attack.type,
                    multiplier = 2.0,
                    checkDamageRestrictions = false,
                )
        val cost = player.hitpoints / 10
        if (cost > 0 && (accurate || naturalRubyProc(target))) {
            val hp =
                when (target) {
                    is Npc -> target.hitpoints
                    is Player -> target.hitpoints
                }
            val cap =
                if (target is Npc && target.visType.id == EvokeNpcs.gemstone_crab.id) 66 else 110
            val damage = minOf(hp * 22 / 100, cap)
            takeInstantHit(HitType.Typeless, cost)
            target.spotanim(special_spots.blood_forfeit, delay = clientDelay)
            soundSynth(SpecialAttackSynths.bloodForfeit, delay = clientDelay)
            combat.recordDamageRoll(player, target, damage, DamageRoll(damage..damage))
            return damage
        }
        if (!accurate) return 0
        return combat.rollRangedMaxHit(
            player,
            target,
            attack.type,
            attack.style,
            multiplier = 1.0,
            boltSpecDamage = 0,
            quiver = bolt,
        )
    }

    // Blood Forfeit can also activate independently of Evoke's doubled accuracy roll.
    private fun ProtectedAccess.naturalRubyProc(target: PathingEntity): Boolean {
        val percent = if (target is Player) 11 else 6
        val diaryMultiplier = if (player.vars[EvokeVarbits.kandarin_hard_complete] != 0) 11 else 10
        return random.of(1000) < percent * diaryMultiplier
    }
}

object EvokeVarbits : VarBitReferences() {
    val kandarin_hard_complete = find("kandarin_diary_hard_complete")
}

internal object EvokeNpcs : NpcReferences() {
    val gemstone_crab = find("gemstone_crab")
}
