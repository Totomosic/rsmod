package org.rsmod.content.other.special.weapons.magic

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.weapons.MagicWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.content.other.special.weapons.configs.EyeOfAyakProjs
import org.rsmod.content.other.special.weapons.configs.EyeOfAyakSeqs
import org.rsmod.content.other.special.weapons.configs.EyeOfAyakSpots
import org.rsmod.content.other.special.weapons.configs.special_weapon_objs
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player

class EyeOfAyakWeapons : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        val weapon = EyeOfAyak(manager)
        register(special_weapon_objs.eye_of_ayak, weapon)
        register(special_weapon_objs.eye_of_ayak_uncharged, weapon)
    }

    private class EyeOfAyak(private val manager: WeaponAttackManager) : MagicWeapon {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Staff,
        ): Boolean {
            cast(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Staff,
        ): Boolean {
            cast(target, attack)
            return true
        }

        private fun ProtectedAccess.cast(target: PathingEntity, attack: CombatAttack.Staff) {
            manager.setNextAttackDelay(this, 3)
            anim(EyeOfAyakSeqs.cast)
            spotanim(EyeOfAyakSpots.cast)
            val projectile =
                manager.spawnProjectile(this, target, EyeOfAyakSpots.travel, EyeOfAyakProjs.travel)
            val (serverDelay, clientDelay) = projectile.magicDurations
            // Eye uses the ancient shadow cast sound (178), not Tumeken's Shadow (6410).
            // https://oldschool.runescape.wiki/w/List_of_in-game_sound_IDs
            val castSound = synths.shadow_cast

            if (manager.rollStaffSplash(this, target, attack)) {
                manager.playSplashFx(
                    this,
                    target,
                    clientDelay,
                    castSound = castSound,
                    soundRadius = 10,
                )
                manager.queueSplashHit(this, target, clientDelay, serverDelay)
            } else {
                val baseMaxHit = (player.magicLvl / 3) - 6
                val damage = manager.rollStaffMaxHit(this, target, baseMaxHit.coerceAtLeast(0))
                manager.playMagicHitFx(
                    this,
                    target,
                    clientDelay,
                    castSound = castSound,
                    soundRadius = 10,
                    hitSpot = EyeOfAyakSpots.impact,
                    hitSpotHeight = 124,
                    hitSound = null,
                )
                manager.giveCombatXp(this, target, attack, damage)
                manager.queueMagicHit(this, target, damage, clientDelay, serverDelay)
            }

            manager.continueCombat(this, target)
        }
    }
}
