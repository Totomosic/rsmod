@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.nylocas.bots

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.specials.SpecialAttackModule
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.attack.SpellAttackRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.nylocas_npcs
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.content.other.consumables.ConsumablesScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

class NylocasBotFlightTest {
    class Dependencies @Inject constructor(val core: NylocasBotDependencies)

    @ParameterizedTest
    @CsvSource(
        "secondary",
        "trailing-splat",
        "owner-thrall",
        "partner-thrall",
        "other-source",
        "cancelled",
    )
    fun `unknown forecast flight release follows all source impacts and excludes thralls`(
        scenario: String,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4243)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4243)])
            prepare(player, 1, deps.core)
            prepare(mage, 1, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3296, 4233)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val rangerPlayer = player
            val controller =
                NylocasBotController(
                    Inputs(this),
                    deps.core,
                    rangerPlayer,
                    mage,
                    room,
                    queuedDamageForecastEnabled = false,
                )
            var tick = 0
            var launchTick: Int? = null
            var shadow: Hit? = null
            var shadowImpact: Int? = null
            var extra: Hit? = null
            var extraImpact: Int? = null
            val rangerLaunches = mutableListOf<Int>()
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === target) {
                    if (this.player === mage && launchTick == null) {
                        launchTick = tick
                        assertEquals(27275, mage.worn[3]?.id)
                    }
                    if (this.player === rangerPlayer) rangerLaunches.add(tick)
                }
            }
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                controller.onHit(this)
                if (npc === target) {
                    if (hit === shadow) shadowImpact = tick
                    if (hit === extra) extraImpact = tick
                }
            }
            random.next = 9999
            player.actionDelay = deps.core.clock.cycle + 7
            while (launchTick == null && tick < 5) controller.step(tick++)
            assertTrue(launchTick != null)
            // Queue inspection is outside native NPC queue processing; that iterator is shared.
            shadow = target.pendingHits().single { !it.isThrall }
            target.telejump(room.normal[CoordGrid(3296, 4239)])
            player.setVarBit(tob_varbits.progress_value, 2)
            mage.setVarBit(tob_varbits.progress_value, 2)
            mage.actionDelay = deps.core.clock.cycle + 100
            player.actionDelay = deps.core.clock.cycle
            if (scenario == "cancelled") {
                val iterator = checkNotNull(target.queueList.iterator())
                while (iterator.hasNext()) if (iterator.next().args is Hit) iterator.remove()
                iterator.cleanUp()
            } else {
                // Extra queued hits reproduce native side effects at the controller boundary.
                // A secondary of a later attack must not release an older Shadow flight;
                // a later splat must keep that source's lease until every splat has applied.
                val source =
                    if (scenario in setOf("partner-thrall", "other-source")) player else mage
                val thrall = scenario.endsWith("thrall")
                extra =
                    target.queueHit(
                        source = source,
                        delay = if (scenario == "trailing-splat") 12 else 1,
                        type = HitType.Magic,
                        damage = 0,
                        modifier = NpcHitModifier { isThrall = thrall },
                    )
                if (thrall) {
                    // A still-airborne thrall must not extend the primary claim after Shadow.
                    target.queueHit(mage, 30, HitType.Magic, 0, NpcHitModifier { isThrall = true })
                }
            }
            while (rangerLaunches.isEmpty() && tick < 45) controller.step(tick++)
            assertTrue(rangerLaunches.isNotEmpty())
            assertEquals(8, target.hitpoints)
            if (scenario == "cancelled") {
                assertEquals(null, shadowImpact)
                assertTrue(rangerLaunches.first() >= checkNotNull(launchTick) + 32)
            } else {
                assertTrue(shadowImpact != null)
                assertTrue(extraImpact != null)
                val releasedAt =
                    if (scenario == "trailing-splat") checkNotNull(extraImpact)
                    else checkNotNull(shadowImpact)
                assertTrue(rangerLaunches.first() > releasedAt)
                if (scenario == "trailing-splat")
                    assertTrue(checkNotNull(extraImpact) > checkNotNull(shadowImpact))
                if (scenario != "trailing-splat")
                    assertTrue(checkNotNull(extraImpact) < checkNotNull(shadowImpact))
                if (scenario.endsWith("thrall")) {
                    assertTrue(tick < 30)
                    assertEquals(1, controller.thrallImpacts.sum())
                }
            }
        }

    @ParameterizedTest
    @CsvSource(
        "0,true,false,false",
        "3,true,false,false",
        "8,false,false,false",
        "8,false,true,false",
        "8,true,false,true",
    )
    fun `rolled queued damage permits only useful airborne followups`(
        pendingDamage: Int,
        expectEarlyFollowup: Boolean,
        thrall: Boolean,
        cancelled: Boolean,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class, Modules, *scripts()) { deps ->
            deps.core.registerWeapons()
            multiway(deps.core)
            val room = createRegion(NylocasRoom.template)
            player.telejump(room.normal[CoordGrid(3295, 4243)])
            val mage = registerPlayer(coords = room.normal[CoordGrid(3296, 4243)])
            prepare(player, 1, deps.core)
            prepare(mage, 1, deps.core)
            advance()
            val target =
                spawnNpc(room.normal[CoordGrid(3296, 4233)], npcTypes[nylocas_npcs.small_magic]) {
                    baseHitpointsLvl = 8
                    hitpoints = 8
                }
            val rangerPlayer = player
            val controller =
                NylocasBotController(
                    Inputs(this),
                    deps.core,
                    rangerPlayer,
                    mage,
                    room,
                    queuedDamageForecastEnabled = true,
                )
            var tick = 0
            var launchTick: Int? = null
            var shadow: Hit? = null
            var shadowImpact: Int? = null
            val rangerLaunches = mutableListOf<Int>()
            var appliedByRanger = 0
            var appliedByMage = 0
            eventBus.subscribeUnbound(PlayerAttackTarget::class.java) {
                controller.onAttack(this)
                if (this.target === target) {
                    if (this.player === mage && launchTick == null) launchTick = tick
                    if (this.player === rangerPlayer) rangerLaunches.add(tick)
                }
            }
            eventBus.subscribeUnbound(NpcHitEvents.Applied::class.java) {
                controller.onHit(this)
                if (npc === target && hit === shadow) shadowImpact = tick
                if (npc === target && hit.isFromPlayer) {
                    when (hit.resolvePlayerSource(deps.core.players)) {
                        rangerPlayer -> appliedByRanger += hit.damage
                        mage -> appliedByMage += hit.damage
                    }
                }
            }
            random.next = 9999 // The real opening Shadow queues a zero hit.
            rangerPlayer.actionDelay = deps.core.clock.cycle + 7
            while (launchTick == null && tick < 5) controller.step(tick++)
            assertTrue(launchTick != null)
            shadow = target.pendingHits().single { !it.isThrall }
            assertEquals(0, shadow.damage)
            // A real native queue also covers trailing splats from the same source.
            val extra =
                target.queueHit(
                    mage,
                    12,
                    HitType.Magic,
                    pendingDamage,
                    NpcHitModifier { isThrall = thrall },
                )
            if (cancelled) {
                val iterator = checkNotNull(target.queueList.iterator())
                while (iterator.hasNext()) if (iterator.next().args === extra) iterator.remove()
                iterator.cleanUp()
            }
            target.telejump(room.normal[CoordGrid(3296, 4239)])
            rangerPlayer.setVarBit(tob_varbits.progress_value, 2)
            mage.setVarBit(tob_varbits.progress_value, 2)
            mage.actionDelay = deps.core.clock.cycle + 100
            rangerPlayer.actionDelay = deps.core.clock.cycle
            while (tick < 20) controller.step(tick++)
            assertTrue(shadowImpact != null)
            assertEquals(
                expectEarlyFollowup,
                rangerLaunches.any { it < checkNotNull(shadowImpact) },
            )
            if (!expectEarlyFollowup) assertTrue(rangerLaunches.isEmpty())
            // Useful ranger follow-ups retain their normal randomized damage.
            // Account for their applied splats rather than assuming they also miss.
            assertEquals(8 - appliedByRanger - appliedByMage, target.hitpoints)
            if (!expectEarlyFollowup) {
                assertEquals(0, appliedByRanger)
                assertEquals(8, appliedByMage)
            }
            if (cancelled) assertEquals(0, appliedByMage)
        }

    private fun Npc.pendingHits(): List<Hit> = buildList {
        val iterator = queueList.iterator() ?: return@buildList
        while (iterator.hasNext()) (iterator.next().args as? Hit)?.let(::add)
        iterator.cleanUp()
    }

    private fun GameTestScope.prepare(member: Player, wave: Int, deps: NylocasBotDependencies) {
        for (stat in
            listOf(
                stats.hitpoints,
                stats.attack,
                stats.strength,
                stats.defence,
                stats.ranged,
                stats.magic,
                stats.prayer,
            )) {
            member.setBaseLevel(stat, 99)
            member.setCurrentLevel(stat, 99)
        }
        member.setVarBit(tob_varbits.progress_value, wave)
        for (prayer in deps.prayers.prayerList) prayer.unlocked?.let {
            member.setVarBit(it, prayer.unlockState)
        }
        member.setVarBit(varbits.spellbook, 1)
        member.setVarp(varps.sa_energy, 1000)
        member.ifOpenOverlay(interfaces.prayerbook, components.toplevel_target_side5)
    }

    private fun multiway(deps: NylocasBotDependencies) {
        // AreaChecker normalizes instances before querying AreaIndex, as in the actual ToB map.
        for (x in 3280..3311) for (z in 4232..4255) {
            deps.areas.registerAll(CoordGrid(x, z), listOf(areas.multiway.id.toShort()).iterator())
        }
    }

    private class Inputs(private val scope: GameTestScope) : NylocasBotInputs {
        override fun Player.opNpc2(npc: Npc) {
            val actor = this
            with(scope) { actor.opNpc2(npc, false) }
        }

        override fun Player.moveGameClick(destination: CoordGrid) {
            val actor = this
            with(scope) { actor.moveGameClick(destination, 0) }
        }

        override fun Player.ifButton(component: ComponentType, op: IfButtonOp) {
            val actor = this
            with(scope) { actor.ifButton(component, comsub = null, op = op) }
        }

        override fun Player.opHeld(slot: Int) {
            val actor = this
            with(scope) { actor.opHeld(slot, 1) }
        }

        override fun afterCycle(action: () -> Unit) {
            scope.advance()
            action()
        }
    }

    private object Modules : AbstractModule() {
        override fun configure() {
            install(PrayerModule())
            install(MagicSpellModule())
            install(WeaponModule())
            install(SpecialAttackModule())
            bind(SpellAttackRegistry::class.java).`in`(Scopes.SINGLETON)
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<kotlin.reflect.KClass<out PluginScript>> =
        arrayOf(
            NpcHitScript::class,
            PlayerHitScript::class,
            WeaponAttackStylesScript::class,
            WeaponAttackTypesScript::class,
            PrayerTabScript::class,
            ConsumablesScript::class,
            HeldOpScript::class,
            Class.forName("org.rsmod.api.specials.scripts.SpecialAttackScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>,
            Class.forName("org.rsmod.api.combat.scripts.PvNCombatScript").kotlin
                as kotlin.reflect.KClass<out PluginScript>,
        )
}
