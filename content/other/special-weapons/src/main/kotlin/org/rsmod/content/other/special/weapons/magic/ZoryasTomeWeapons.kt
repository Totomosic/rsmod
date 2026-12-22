package org.rsmod.content.other.special.weapons.magic

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MagicSpecialAttack
import org.rsmod.api.weapons.MagicWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponObjs
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponProjs
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponSeqs
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponSpots
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponSynths
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.synth.SynthType

class ZoryasTomeWeapons @Inject constructor(private val combat: ZoryasTomeCombat) :
    WeaponMap, SpecialAttackMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        val weapon = Tome(combat)
        register(ArchiveWeaponObjs.zoryas_tome, weapon)
        register(ArchiveWeaponObjs.zoryas_tome_uncharged, weapon)
    }

    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val special = Flow(combat)
        registerMagic(ArchiveWeaponObjs.zoryas_tome, special)
        registerMagic(ArchiveWeaponObjs.zoryas_tome_uncharged, special)
    }

    private class Tome(private val combat: ZoryasTomeCombat) : MagicWeapon {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Staff,
        ): Boolean {
            combat.cast(this, target, attack, false)
            return true
        }

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Staff,
        ): Boolean {
            combat.cast(this, target, attack, false)
            return true
        }
    }

    private class Flow(private val combat: ZoryasTomeCombat) : MagicSpecialAttack {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Staff,
        ): Boolean = combat.cast(this, target, attack, true)

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Staff,
        ): Boolean = combat.cast(this, target, attack, true)
    }
}

@Singleton
class ZoryasTomeBuff @Inject constructor() {
    private data class Stored(val attacks: Int, val expires: Int, val teleportSerial: Int)

    private val stored = WeakHashMap<Player, Stored>()

    fun count(player: Player): Int {
        val buff = stored[player] ?: return 0
        if (
            player.currentMapClock >= buff.expires || player.teleportSerial != buff.teleportSerial
        ) {
            stored.remove(player)
            return 0
        }
        return buff.attacks
    }

    fun update(player: Player, attacks: Int) {
        if (attacks <= 0) stored.remove(player)
        else
            stored[player] =
                Stored(attacks.coerceAtMost(5), player.currentMapClock + 50, player.teleportSerial)
    }
}

class ZoryasTomeCombat
@Inject
constructor(private val manager: WeaponAttackManager, private val buffs: ZoryasTomeBuff) {
    fun cast(
        access: ProtectedAccess,
        target: PathingEntity,
        attack: CombatAttack.Staff,
        special: Boolean,
    ): Boolean =
        with(access) {
            // Powered staves cannot be used in ordinary PvP combat.
            if (target is Player) {
                mes("You can't use Zorya's tome against other players here.")
                manager.stopCombat(this)
                return false
            }
            val stored = buffs.count(player)
            val empowered = stored > 0
            val accuracy = 1.0 + (if (special) 1.5 else 0.0) + (if (empowered) 1.5 else 0.0)
            val damageMultiplier = 1.0 + (if (special) 0.6 else 0.0) + (if (empowered) 0.6 else 0.0)
            val accurate = manager.rollStaffAccuracy(this, target, attack, accuracy)
            var remaining = (stored - 1).coerceAtLeast(0)
            if (special && accurate) remaining = (remaining + 3).coerceAtMost(5)
            buffs.update(player, remaining)
            manager.setNextAttackDelay(this, if (empowered) 2 else 3)
            val native = ItemAssets.enabled
            val body = if (player.appearance.bodyType == 1) "_b" else ""
            val seqKey = (if (special) "flow" else "cast") + body
            val castKey = (if (special) "flow_cast" else "cast") + body
            anim(if (native) ArchiveWeaponSeqs.tome.getValue(seqKey) else ArchiveWeaponSeqs.cast)
            spotanim(if (native) ArchiveWeaponSpots.tome.getValue(castKey) else ArchiveWeaponSpots.cast)
            // Observed server cues target the attacker, not every nearby player. Buffed
            // ordinary casts still use the ordinary animation, sound and flying projectile.
            if (native) soundSynth(if (special) flowSound else castSound)
            val legacySound = if (native) null else ArchiveWeaponSynths.cast
            val projectile =
                manager.spawnProjectile(
                    this,
                    target,
                    if (native) ArchiveWeaponSpots.tome.getValue(if (special) "flow_proj" else "proj")
                    else ArchiveWeaponSpots.travel,
                    ArchiveWeaponProjs.tome,
                )
            val (serverDelay, clientDelay) = projectile.magicDurations
            if (!accurate) {
                manager.playSplashFx(
                    this,
                    target,
                    clientDelay,
                    legacySound,
                    soundRadius = 10,
                )
                manager.queueSplashHit(this, target, clientDelay, serverDelay)
            } else {
                val baseMax = (player.magicLvl / 3 - 10).coerceAtLeast(0)
                val damage = manager.rollStaffMaxHit(this, target, baseMax, damageMultiplier)
                manager.playMagicHitFx(
                    this,
                    target,
                    clientDelay,
                    legacySound,
                    soundRadius = 10,
                    hitSpot = if (!native) ArchiveWeaponSpots.impact else ArchiveWeaponSpots.tome.getValue(
                        when {
                            special -> "flow_hit"
                            empowered -> "followup_hit"
                            else -> "hit"
                        }
                    ),
                    hitSpotHeight = 124,
                    hitSound = null,
                )
                manager.giveCombatXp(this, target, attack, damage)
                manager.queueMagicHit(this, target, damage, clientDelay, serverDelay)
            }
            manager.continueCombat(this, target)
            true
        }
    private companion object {
        val castSound = SynthType(12662, "zorya_tome_standard_attack")
        val flowSound = SynthType(12661, "zorya_tome_special_attack")
    }

}
