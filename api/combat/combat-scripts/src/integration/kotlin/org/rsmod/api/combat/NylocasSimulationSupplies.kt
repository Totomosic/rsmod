package org.rsmod.api.combat

import kotlin.reflect.KClass
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.stats.plugin.StatRegenScript
import org.rsmod.content.other.consumables.ConsumablesScript
import org.rsmod.content.other.login.LoginScript
import org.rsmod.plugin.scripts.PluginScript

/** The actual batch fixture and its contract tests must use the same inventory-input bridge. */
internal fun nylocasSupplyScripts(): Array<KClass<out PluginScript>> =
    arrayOf(ConsumablesScript::class, HeldOpScript::class)

/** Optional parity profile for the live world's pre-existing combat boosts and regeneration. */
internal fun nylocasWorldScripts(serverBoosts: Boolean): Array<KClass<out PluginScript>> =
    if (serverBoosts) arrayOf(LoginScript::class, StatRegenScript::class) else emptyArray()
