package org.rsmod.content.other.special.weapons.scripts.charge

import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.righthand
import org.rsmod.api.player.worn.Blowpipe
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpWorn2
import org.rsmod.content.other.special.weapons.configs.ArchiveWeaponObjs
import org.rsmod.content.other.special.weapons.configs.special_weapon_objs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

class UnlimitedWeaponCharges : PluginScript() {
    override fun ScriptContext.startup() {
        for (weapon in
            listOf(
                objs.tumekens_shadow,
                objs.tumekens_shadow_uncharged,
                special_weapon_objs.tonalztics_of_ralos_charged,
                special_weapon_objs.tonalztics_of_ralos_uncharged,
                special_weapon_objs.scythe_of_vitur,
                special_weapon_objs.scythe_of_vitur_uncharged,
                special_weapon_objs.holy_scythe_of_vitur,
                special_weapon_objs.holy_scythe_of_vitur_uncharged,
                special_weapon_objs.sanguine_scythe_of_vitur,
                special_weapon_objs.sanguine_scythe_of_vitur_uncharged,
                special_weapon_objs.blighted_scythe_of_vitur,
                special_weapon_objs.blighted_scythe_of_vitur_uncharged,
                special_weapon_objs.eye_of_ayak,
                special_weapon_objs.eye_of_ayak_uncharged,
                ArchiveWeaponObjs.zoryas_tome,
                ArchiveWeaponObjs.zoryas_tome_uncharged,
                ArchiveWeaponObjs.obligator,
                ArchiveWeaponObjs.obligator_uncharged,
                objs.toxic_blowpipe,
                objs.toxic_blowpipe_uncharged,
                objs.blazing_blowpipe,
                objs.blazing_blowpipe_uncharged,
            )) {
            onOpHeld3(weapon) {
                mes(
                    if (Blowpipe.isLoaded(it.inventory[it.slot]))
                        "Your weapon has unlimited scales and dragon darts."
                    else "Your weapon is always fully charged."
                )
            }
            onOpWorn2(weapon) {
                mes(
                    if (Blowpipe.isLoaded(player.righthand))
                        "Your weapon has unlimited scales and dragon darts."
                    else "Your weapon is always fully charged."
                )
            }
        }
    }
}
