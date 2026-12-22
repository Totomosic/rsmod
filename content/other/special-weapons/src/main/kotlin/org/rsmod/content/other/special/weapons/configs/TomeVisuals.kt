package org.rsmod.content.other.special.weapons.configs

import org.rsmod.api.config.refs.params
import org.rsmod.api.type.script.dsl.ObjPluginBuilder

/** Visual fields only, from 243's 34725/34727; item ids and server stats remain local. */
internal fun ObjPluginBuilder.applyTomeVisuals(charged: Boolean) {
    model = 62109
    manwear = 62542
    womanwear = 62542
    zoom2d = 1941
    xan2d = 303
    yan2d = 216
    zan2d = if (charged) 34 else 0
    xof2d = 0
    yof2d = 15
    if (!charged) {
        ambient = -35
        // Keep order and duplicate source colours: the client applies these in sequence.
        recol1s = 5669
        recol1d = 5532
        recol2s = 5532
        recol2d = 5532
        recol3s = 26262
        recol3d = 25886
        recol4s = 26273
        recol4d = 25886
        recol5s = 26273
        recol5d = 7733
        recol6s = 7733
        recol6d = 7735
    }
    val seqs = ArchiveWeaponSeqs.tome
    param[params.bas_readyanim] = seqs.getValue("ready")
    param[params.bas_turnonspot] = seqs.getValue("walk")
    param[params.bas_walk_f] = seqs.getValue("walk")
    param[params.bas_walk_l] = seqs.getValue("walk")
    param[params.bas_walk_r] = seqs.getValue("walk")
    param[params.bas_walk_b] = seqs.getValue("back")
    param[params.bas_running] = seqs.getValue("run")
    param[params.defend_anim] = seqs.getValue("defend")
}
