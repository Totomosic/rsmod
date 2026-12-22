package org.rsmod.content.other.special.weapons.configs

import org.rsmod.api.combat.commons.styles.AttackStyle
import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.ObligatorVisuals
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.type.builders.obj.ObjBuilder
import org.rsmod.api.type.builders.proj.ProjAnimBuilder
import org.rsmod.api.type.builders.varobjbit.VarObjBitBuilder
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.proj.ProjAnimReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.script.dsl.ObjPluginBuilder
import org.rsmod.game.type.obj.WeaponCategory
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.synth.SynthType

object ArchiveWeaponObjs : ObjReferences() {
    val zoryas_tome = find("zoryas_tome")
    val zoryas_tome_uncharged = find("zoryas_tome_uncharged")
    val obligator = find("obligator")
    val obligator_uncharged = find("obligator_uncharged")
    val astral_rune = find("astralrune")
    val ascension_shards = find("ascension_shards")
}

object ArchiveWeaponVars : VarObjBitBuilder() {
    val charges = build("archive_weapon_charges") { bits = 0..14 }
}

internal object ArchiveWeaponSeqs : SeqReferences() {
    val native =
        if (ObligatorVisuals.enabled)
            listOf(
                    "ready",
                    "walk",
                    "back",
                    "run",
                    "smash",
                    "thrust",
                    "block",
                    "smash_1",
                    "thrust_1",
                )
                .associateWith { find("obligator_" + it) }
        else emptyMap()

    val tome =
        if (ItemAssets.enabled)
            listOf("ready", "walk", "back", "run", "cast", "flow", "defend", "cast_b", "flow_b")
                .associateWith { find("zorya_tome_$it") }
        else emptyMap()

    val cast = find("human_castwave_staff")
    val stab = find("human_dhunter_lance_attack")
    val slash = find("human_sword_slash")
    val ready = find("human_staffready")
    val turn = find("human_halberdturnonspot")
    val walk = find("human_halberdwalk_f")
    val back = find("human_halberdwalk_b")
    val left = find("human_halberdwalk_l")
    val right = find("human_halberdwalk_r")
    val run = find("human_halberdrunning")
    val staff_block = find("human_stafforb_block")
    val sword_block = find("human_blunt_block")
}

internal object ArchiveWeaponSpots : SpotanimReferences() {
    val thrust =
        if (ObligatorVisuals.enabled)
            listOf("charged_0", "uncharged_0", "charged_1", "uncharged_1").map {
                find("obligator_thrust_" + it)
            }
        else emptyList()

    val tome =
        if (ItemAssets.enabled)
            listOf("proj", "flow_proj", "hit", "flow_hit", "followup_hit", "flow_cast", "cast", "flow_cast_b", "cast_b")
                .associateWith { find("zorya_tome_$it") }
        else emptyMap()

    val cast = find("sanguinesti_staff_casting")
    val travel = find("sanguinesti_staff_travel")
    val impact = find("sanguinesti_staff_impact")
}

internal object ArchiveWeaponProjs : ProjAnimReferences() {
    val tome = find("zoryas_tome")
}

internal object ArchiveWeaponProjBuilds : ProjAnimBuilder() {
    init {
        build("zoryas_tome") {
            startHeight = if (ItemAssets.enabled) 140 else 172
            endHeight = 124
            delay = if (ItemAssets.enabled) 30 else 31
            angle = if (ItemAssets.enabled) 25 else 16
            lengthAdjustment = 5
            progress = if (ItemAssets.enabled) 75 else 64
            // Native lands at 35 + 5 * distance cycles, legacy at 36 + 5 * distance. Both give one travel tick at 1-4, two at 5-8.
            // As with Eye of Ayak, damage processing adds one queue tick.
            stepMultiplier = 5
        }
    }
}

internal object ArchiveWeaponSynths {
    val cast = synths.shadow_cast
    val stab = SynthType(2549, "synth_2549")
    val slash = SynthType(3551, "synth_3551")
    val staff_equip = SynthType(2247, "synth_2247")
    val sword_equip = SynthType(2248, "synth_2248")
}

/** Models and inventory camera values are copied from revision 233 Sang/Swift definitions. */
internal object ArchiveWeaponBuilds : ObjBuilder() {
    init {
        for (charged in listOf(false, true)) {
            build(if (charged) "zoryas_tome" else "zoryas_tome_uncharged") {
                common("Zorya's tome", charged, true)
                model = 35744
                manwear = 35372
                womanwear = 39555
                zoom2d = 2258
                xan2d = 552
                yan2d = 1558
                xof2d = -5
                yof2d = 3
                weight = (if (charged) 5000 else 4000).grams
                desc = "The book is weighed down by all the knowledge it contains."
                weaponCategory = WeaponCategory.PoweredStaff.id
                param[params.attackrate] = 3
                param[params.attackrange] = 7
                param[params.statreq1_skill] = stats.magic
                param[params.statreq1_level] = 85
                param[params.attack_magic] = 45
                param[params.magic_damage] = 150
                param[params.defence_stab] = 1
                param[params.defence_slash] = 5
                param[params.defence_crush] = 5
                param[params.defence_magic] = 10
                param[params.item_prayer_bonus] = 2
                param[params.bas_readyanim] = ArchiveWeaponSeqs.ready
                param[params.bas_turnonspot] = ArchiveWeaponSeqs.turn
                param[params.bas_walk_f] = ArchiveWeaponSeqs.walk
                param[params.bas_walk_b] = ArchiveWeaponSeqs.back
                param[params.bas_walk_l] = ArchiveWeaponSeqs.left
                param[params.bas_walk_r] = ArchiveWeaponSeqs.right
                param[params.bas_running] = ArchiveWeaponSeqs.run
                param[params.defend_anim] = ArchiveWeaponSeqs.staff_block
                param[params.equipment_sound] = ArchiveWeaponSynths.staff_equip
                if (ItemAssets.enabled) applyTomeVisuals(charged)
            }
            build(if (charged) "obligator" else "obligator_uncharged") {
                common("Obligator", charged, false)
                model = 38832
                manwear = 38829
                womanwear = 38827
                zoom2d = 1040
                xan2d = 364
                yan2d = 1255
                xof2d = 3
                yof2d = 4
                weight = 4989.grams
                desc = "A huge mace on a writhing vine."
                weaponCategory = WeaponCategory.Blunt.id
                param[params.attackrate] = 5
                param[params.attackrate_stance4] = 3
                param[params.attack_style_stance4] = AttackStyle.AggressiveMelee.id
                param[params.attackrange] = 1
                param[params.statreq1_skill] = stats.attack
                param[params.statreq1_level] = 85
                param[params.attack_stab] = 22
                param[params.attack_slash] = -8
                param[params.attack_crush] = 120
                param[params.melee_strength] = 40
                param[params.defence_slash] = 16
                param[params.defence_magic] = 3
                param[params.defence_ranged] = 8
                param[params.item_prayer_bonus] = 3
                param[params.attack_anim_stance1] = ArchiveWeaponSeqs.stab
                param[params.attack_anim_stance2] = ArchiveWeaponSeqs.stab
                param[params.attack_anim_stance4] = ArchiveWeaponSeqs.slash
                param[params.attack_sound_stance1] = ArchiveWeaponSynths.stab
                param[params.attack_sound_stance2] = ArchiveWeaponSynths.stab
                param[params.attack_sound_stance4] = ArchiveWeaponSynths.slash
                param[params.defend_anim] = ArchiveWeaponSeqs.sword_block
                param[params.equipment_sound] = ArchiveWeaponSynths.sword_equip
                if (ObligatorVisuals.enabled) applyObligatorVisuals(charged)
            }
        }
        // Vanilla revision 233 has no Ascension shard model. Preserve the original fallback unless
        // the expanded item overlay (not just the older Obligator overlay) has been prepared.
        build("ascension_shards") {
            name = "Ascension shards"
            desc = "Shards of powerful crystal."
            model = 37961
            zoom2d = 1032
            xan2d = 700
            yan2d = 54
            xof2d = -1
            yof2d = -1
            if (ItemAssets.enabled) {
                // Donor rev 243, obj 34669. Both world and inventory use this untextured model.
                model = 62111
                zoom2d = 1800
                xan2d = 414
                yan2d = 1944
                xof2d = 3
                yof2d = 0
            }
            stackable = true
            members = true
            cost = 1000
            stockmarket = true
            iop5 = "Drop"
        }
    }

    private fun ObjPluginBuilder.applyObligatorVisuals(charged: Boolean) {
        // These two local ids avoid unrelated rev-233 models at donor ids 51419/51420.
        model = if (charged) 62000 else 62001
        manwear = if (charged) 62543 else 62545
        womanwear = if (charged) 62544 else 62546
        zoom2d = 1415
        xan2d = 612
        yan2d = 2039
        xof2d = -7
        yof2d = 5
        ambient = if (charged) 30 else 0
        contrast = if (charged) 10 else 0
        val seq = ArchiveWeaponSeqs.native
        param[params.bas_readyanim] = seq.getValue("ready")
        param[params.bas_turnonspot] = seq.getValue("walk")
        param[params.bas_walk_f] = seq.getValue("walk")
        param[params.bas_walk_l] = seq.getValue("walk")
        param[params.bas_walk_r] = seq.getValue("walk")
        param[params.bas_walk_b] = seq.getValue("back")
        param[params.bas_running] = seq.getValue("run")
        param[params.attack_anim_stance1] = seq.getValue("thrust")
        param[params.attack_anim_stance2] = seq.getValue("thrust")
        param[params.attack_anim_stance4] = seq.getValue("smash")
        param[params.defend_anim] = seq.getValue("block")
    }

    private fun ObjPluginBuilder.common(title: String, charged: Boolean, tome: Boolean) {
        name = title + if (charged) "" else " (uncharged)"
        cost = 4_000_000
        members = true
        wearpos = Wearpos.RightHand
        wearpos2 = Wearpos.LeftHand
        tradeable = !charged
        stockmarket = !charged
        iop2 = "Wield"
        iop3 = "Check"
        iop5 = "Drop"
        val full = if (tome) ArchiveWeaponObjs.zoryas_tome else ArchiveWeaponObjs.obligator
        val empty =
            if (tome) ArchiveWeaponObjs.zoryas_tome_uncharged
            else ArchiveWeaponObjs.obligator_uncharged
        param[params.charged_variant] = full
        param[params.uncharged_variant] = empty
        param[params.wear_op2] = "Check"
    }
}
