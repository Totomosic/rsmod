package org.rsmod.content.other.special.weapons.configs

import org.rsmod.api.config.ItemAssets
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.type.builders.proj.ProjAnimBuilder
import org.rsmod.api.type.editors.obj.ObjEditor
import org.rsmod.api.type.refs.proj.ProjAnimReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.script.dsl.ObjPluginBuilder
import org.rsmod.game.type.obj.WeaponCategory
import org.rsmod.game.type.synth.SynthType

object BlowpipeSeqs : SeqReferences() {
    val attack = find("snakeboss_blowpipe_attack")
    val blazing_attack = find("snakeboss_blowpipe_attack_ornament")
}

object BlowpipeSpots : SpotanimReferences() {
    val special = find("toxic_blowpipe_specialattack")
}

object BlowpipeProjs : ProjAnimReferences() {
    val special = find("blowpipe_special")
}

/** Cosmetic only: no fabricated ammunition, charge state, bolt procs, or travel timings. */
internal object AscensionSeqs : SeqReferences() {
    val native =
        if (ItemAssets.enabled)
            listOf("ready", "walk", "run", "left", "left_pvn", "right", "right_pvn")
                .associateWith { find("ascension_" + it) }
        else emptyMap()
    val back = find("xbows_human_walk_b")
}

internal object AscensionSpots : SpotanimReferences() {
    val travel =
        if (ItemAssets.enabled)
            listOf("plain", "onyx", "diamond").map { find("ascension_bolt_" + it) }
        else emptyList()

    // Rev-233 currently uses internal darts. No equipped bolt, an unrelated quiver item or a
    // normal diamond/onyx bolt must not impersonate one of the five real Ascension bolt types.
    fun colour(ammo: Int?): Int =
        when (ammo) {
            34702, 34708 -> 1 // Onyx, onyx (e).
            34690, 34696 -> 2 // Diamond, diamond (e).
            else -> 0 // Untipped (34684) or existing implicit ammunition.
        }
}

internal val ascensionShot = SynthType(12648, "tfa_ascension_crossbow_proj_01")

internal object BlowpipeProjBuilds : ProjAnimBuilder() {
    init {
        build("blowpipe_special") {
            startHeight = 163
            endHeight = 146
            delay = 32
            angle = 15
            // One tick longer than a thrown dart; adjacent shots use the thrown timing instead.
            lengthAdjustment = 30
            progress = 11
            stepMultiplier = 5
        }
    }
}

internal object ToxicBlowpipeObjEditor : ObjEditor() {
    init {
        for (pipe in
            listOf(
                objs.toxic_blowpipe,
                objs.toxic_blowpipe_uncharged,
                objs.blazing_blowpipe,
                objs.blazing_blowpipe_uncharged,
            )) {
            edit(pipe) {
                val ascension =
                    pipe == objs.blazing_blowpipe || pipe == objs.blazing_blowpipe_uncharged
                if (ascension) {
                    name =
                        if (pipe == objs.blazing_blowpipe) "Ascension crossbows"
                        else "Ascension crossbows (empty)"
                    if (ItemAssets.enabled) applyAscensionVisuals()
                }
                category = categories.throwing_weapon.id
                weaponCategory = WeaponCategory.Thrown.id
                param[params.attackrate] = 3
                param[params.attackrange] = if (ascension) 6 else 5
                param[params.attack_ranged] = if (ascension) 34 else 30
                // Dragon darts add 35 strength, bringing Ascension crossbows to 58 total.
                param[params.ranged_strength] = if (ascension) 23 else 20
                iop2 = "Wield"
                iop3 = "Check"
                iop4 = ""
                iop5 = "Drop"
            }
        }
    }

    private fun ObjPluginBuilder.applyAscensionVisuals() {
        model = 62123
        manwear = 62547
        womanwear = 62548
        zoom2d = 1776
        xan2d = 1576
        yan2d = 1071
        zan2d = 1057
        xof2d = -4
        yof2d = -1
        // Neutralise the ornament recolour inherited from the loaded blowpipe.
        recol1s = 65306
        recol1d = 65306
        val native = AscensionSeqs.native
        param[params.bas_readyanim] = native.getValue("ready")
        param[params.bas_walk_f] = native.getValue("walk")
        param[params.bas_running] = native.getValue("run")
        param[params.bas_walk_b] = AscensionSeqs.back
        param[params.bas_walk_l] = seqs.human_walk_l
        param[params.bas_walk_r] = seqs.human_walk_r
        param[params.bas_turnonspot] = seqs.human_turnonspot
        param[params.defend_anim] = seqs.human_unarmedblock
    }
}
