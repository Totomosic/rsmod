package org.rsmod.content.other.special.weapons.configs

import org.rsmod.api.config.refs.objs
import org.rsmod.api.type.editors.enums.EnumEditor
import org.rsmod.api.type.refs.enums.EnumReferences
import org.rsmod.game.type.obj.ObjType

internal object AscensionCrossbowEnums : EnumReferences() {
    val descriptions = find<ObjType, String>("sa_descriptions")
    val energy_requirements = find<ObjType, Int>("sa_energy_requirements")
}

/** The native combat tab and special orb both resolve energy through this transmitted enum. */
internal object AscensionCrossbowEnumEdits : EnumEditor() {
    init {
        edit(AscensionCrossbowEnums.energy_requirements) {
            transmit = true
            this[objs.blazing_blowpipe] = 0
            this[ArchiveWeaponObjs.zoryas_tome] = 500
            this[ArchiveWeaponObjs.zoryas_tome_uncharged] = 500
            this[objs.toxic_blowpipe_uncharged] = 500
        }
        edit(AscensionCrossbowEnums.descriptions) {
            transmit = true
            this[ArchiveWeaponObjs.zoryas_tome] =
                "Zorya's flow: increased accuracy and damage; a successful hit empowers three faster casts."
        }
    }
}
