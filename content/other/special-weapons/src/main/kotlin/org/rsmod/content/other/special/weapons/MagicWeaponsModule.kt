package org.rsmod.content.other.special.weapons

import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.content.other.special.weapons.magic.EyeOfAyakWeapons
import org.rsmod.content.other.special.weapons.magic.TumekensShadowWeapons
import org.rsmod.content.other.special.weapons.magic.ZoryasTomeWeapons
import org.rsmod.plugin.module.PluginModule

class MagicWeaponsModule : PluginModule() {
    override fun bind() {
        addSetBinding<WeaponMap>(TumekensShadowWeapons::class.java)
        addSetBinding<WeaponMap>(EyeOfAyakWeapons::class.java)
        addSetBinding<WeaponMap>(ZoryasTomeWeapons::class.java)
        addSetBinding<SpecialAttackMap>(ZoryasTomeWeapons::class.java)
    }
}
