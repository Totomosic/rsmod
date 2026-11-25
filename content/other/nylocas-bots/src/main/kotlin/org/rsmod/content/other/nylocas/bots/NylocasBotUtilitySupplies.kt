@file:OptIn(org.rsmod.game.type.util.UncheckedType::class)

package org.rsmod.content.other.nylocas.bots

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.rsmod.content.skills.magic.utility.DeathCharge
import org.rsmod.content.skills.magic.utility.SpellbookSwap
import org.rsmod.content.skills.magic.utility.Thralls
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.plugin.scripts.PluginScript

/** Explicitly injectable so native live utilities do not silently alter unrelated test fixtures. */
class NylocasBotFeatures(val utilitiesEnabled: Boolean) {
    @Inject constructor() : this(true)
}

/**
 * Finite ordinary inventory stacks; rune pouches are deliberately excluded because they are
 * unlimited.
 */
object NylocasBotUtilitySupplies {
    fun provision(player: Player, role: Int) {
        val items =
            if (role == 0) listOf(554, 565, 560, 564, 566, 9075, 563)
            else listOf(564, 566, 9075, 563)
        add(player, 25818, 1) // Book of the dead: native greater-thrall requirement.
        for (rune in items) add(player, rune, 100)
    }

    private fun add(player: Player, id: Int, count: Int) {
        val slot =
            checkNotNull(player.inv.indices.firstOrNull { player.inv[it] == null }) {
                "Native Nylocas utility supplies exceed the normal inventory capacity"
            }
        player.inv[slot] = InvObj(id, count)
    }
}

/** Also used by simulation fixtures, ensuring the native spell handlers really receive clicks. */
fun nylocasUtilityScripts(): Array<KClass<out PluginScript>> =
    arrayOf(SpellbookSwap::class, Thralls::class, DeathCharge::class)
