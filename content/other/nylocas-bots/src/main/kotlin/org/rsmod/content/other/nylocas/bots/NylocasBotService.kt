@file:OptIn(org.rsmod.annotations.InternalApi::class)

package org.rsmod.content.other.nylocas.bots

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.commons.PlayerDamageRoll
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.modlevels
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.inv.map.InvMapInit
import org.rsmod.api.net.rsprot.player.HeadlessSessionStart
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.clearInteractionRoute
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.player.PlayerRegistryResult
import org.rsmod.api.script.onCommand
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.areas.dungeons.nylocas.NylocasEncounter
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.other.consumables.configs.consumable_objs
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.region.Region
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.game.type.mod.ModLevelTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** One world-scoped dispatcher; sessions never register their own event subscriptions. */
@Singleton
class NylocasBotService
@Inject
constructor(
    private val deps: NylocasBotDependencies,
    private val handlers: NylocasBotInputHandlers,
    private val registry: PlayerRegistry,
    private val inventories: InvMapInit,
    private val events: EventBus,
    private val modTypes: ModLevelTypeList,
    private val protectedAccess: ProtectedAccessLauncher,
    private val encounter: NylocasEncounter,
    private val features: NylocasBotFeatures,
) : PluginScript() {
    private val sessions = mutableMapOf<Player, Session>()
    private val guides = NylocasGuideMode(deps)
    private var nextIndicatorSession = 0L
    private val raid: TheatreRaid
        get() = deps.raid

    override fun ScriptContext.startup() {
        onCommand("nyloguide") {
            desc = "Show Nylocas target and weapon suggestions for range or mage"
            modLevel = null
            cheat {
                val role = args.firstOrNull()
                val strategy = args.getOrElse(1) { "1" }
                if (role !in setOf("off", "range", "mage") || strategy !in setOf("1", "2") || args.size > 2) {
                    player.mes("Use ::nyloguide off, ::nyloguide range [1|2] or ::nyloguide mage [1|2].")
                } else guides.configure(player, checkNotNull(role), strategy.toInt())
            }
        }
        onCommand("nylobot") {
            desc = "Add a Nylocas partner or spectate two bots in your solo Theatre lobby"
            modLevel = null
            cheat {
                val role = args.firstOrNull()
                val strategy = args.getOrElse(1) { "1" }
                if (
                    role == null || role !in setOf("range", "mage", "spectate") ||
                        args.size > 2 || strategy !in setOf("1", "2")
                ) {
                    player.mes(
                        "Use ::nylobot range, ::nylobot mage or ::nylobot spectate. Add 1 or 2 to select the strategy."
                    )
                } else add(player, role, strategy.toInt())
            }
        }
        onEvent<GameLifecycle.StartCycle> {
            process()
        }
        onEvent<GameLifecycle.LateCycle> {
            // Plan after the learner's launch, so this update already labels the following attack.
            guides.process()
            guides.publish()
            for (session in sessions.values) {
                if (!invalid(session)) {
                    session.deathIndicators.publish(
                        session.host,
                        session.partners.map { it.bot }.toSet(),
                        session.region,
                        deps.npcs,
                        deps.players,
                        deps.regions,
                    )
                }
            }
        }
        onEvent<GameLifecycle.EndCycle> {
            guides.finishCycle()
            for (session in sessions.values.toList()) {
                session.partners.forEach { it.client.finishCycle() }
                if (invalid(session)) dispose(session)
            }
        }
        onEvent<GameLifecycle.Shutdown> {
            guides.clear()
            sessions.values.toList().forEach(::dispose)
        }
        onPlayerLogout {
            guides.logout(player)
            // Defer list removal until the end of this engine cycle.
            sessions.values
                .filter {
                    it.host === player || it.partners.any { partner -> partner.bot === player }
                }
                .forEach { it.stopping = true }
        }
        onEvent<PlayerAttackTarget> {
            guides.onAttack(this)
            sessions.values.forEach { it.controller?.onAttack(this) }
        }
        onEvent<PlayerDamageRoll> { sessions.values.forEach { it.controller?.onDamage(this) } }
        onEvent<NpcHitEvents.Applied> {
            guides.onHit(this)
            sessions.values.forEach { it.controller?.onHit(this) }
        }
    }

    fun companion(host: Player): Player? = sessions[host]?.partners?.firstOrNull()?.bot

    fun companions(host: Player): List<Player> = sessions[host]?.partners?.map { it.bot }.orEmpty()

    fun add(host: Player, role: String, strategy: Int = 1): Player? {
        if (role !in setOf("range", "mage", "spectate") || strategy !in 1..2) return null
        if (host in sessions) {
            host.mes("You already have Nylocas bots in your lobby.")
            return null
        }
        val room = raid.soloLobby(host)
        if (room == null) {
            host.mes("Create a solo Theatre lobby first and add the bots before starting.")
            return null
        }
        val partners = mutableListOf<Partner>()
        val spectating = role == "spectate"
        try {
            for (botRole in if (spectating) listOf("range", "mage") else listOf(role)) {
                val slot = registry.nextFreeSlot()
                if (slot == null) {
                    partners.forEach(::removeBot)
                    host.mes("No player slot is available for the bots.")
                    return null
                }
                partners.add(createBot(host, botRole, slot))
            }
            val session = Session(host, room, partners, spectating, strategy, ++nextIndicatorSession)
            session.entryReady = !features.utilitiesEnabled
            if (spectating) {
                raid.reserveSpectatorLobby(host, partners.map { it.bot }, session.entryReady)
            } else {
                raid.reserveDuoLobby(host, partners.single().bot, session.entryReady)
            }
            sessions[host] = session
            host.mes(
                if (spectating)
                    "Range and mage bots joined with strategy $strategy. Start the raid, pass the Bloat exit and stay outside the Nylocas barrier to watch."
                else
                    "${partners.single().bot.displayName} joined as your $role partner with strategy $strategy. Start the raid and enter normally."
            )
            return partners.first().bot
        } catch (error: Exception) {
            sessions.remove(host)
            partners.forEach {
                raid.releaseDuoLobby(host, it.bot)
                removeBot(it)
            }
            throw error
        }
    }

    private fun createBot(host: Player, role: String, slot: Int): Partner {
        val client = NylocasBotClient(handlers)
        val bot =
            Player(client = client).apply {
                slotId = slot
                coords = host.coords
                uuid = -1L - slot
                observerUUID = uuid
                userId = -1L - slot
                accountId = -1 - slot
                characterId = accountId
                accountHash = userId
                username = "nylo_${role}_$slot"
                displayName = "Nylo ${if (role == "range") "R" else "M"} $slot"
                modLevel = modTypes[modlevels.player]
                saveAccountOnLogout = false
                runEnergy = constants.run_max_energy
                varMoveSpeed = MoveSpeed.Run
            }
        check(registry.add(bot) is PlayerRegistryResult.Add.Success)
        try {
            events.publish(HeadlessSessionStart(bot))
            inventories.init(bot)
            for (stat in
                listOf(
                    stats.hitpoints,
                    stats.attack,
                    stats.strength,
                    stats.defence,
                    stats.ranged,
                    stats.magic,
                    stats.prayer,
                    stats.agility,
                )) {
                bot.statMap.setBaseLevel(stat, 99)
                bot.statMap.setCurrentLevel(stat, 99)
                bot.statMap.setFineXP(stat, PlayerSkillXPTable.getFineXPFromLevel(99))
            }
            bot.appearance.combatLevel = 126
            events.publish(SessionStateEvent.Login(bot))
            events.publish(SessionStateEvent.EngineLogin(bot))
            bot.ifOpenOverlay(interfaces.prayerbook, components.toplevel_target_side5, events)
            for (prayer in deps.prayers.prayerList) prayer.unlocked?.let {
                VarPlayerIntMapSetter.set(bot, it, prayer.unlockState)
            }
            VarPlayerIntMapSetter.set(bot, varps.sa_energy, constants.sa_max_energy)
            VarPlayerIntMapSetter.set(
                bot,
                varbits.spellbook,
                if (features.utilitiesEnabled) Spellbook.Lunars.varValue
                else Spellbook.Ancients.varValue,
            )
            if (features.utilitiesEnabled) {
                bot.ifOpenOverlay(
                    interfaces.magic_spellbook,
                    components.toplevel_target_side6,
                    events,
                )
            }
            val partner = Partner(bot, if (role == "range") 0 else 1, client)
            if (features.utilitiesEnabled) {
                for ((slot, potion) in PREP_POTIONS.withIndex()) bot.inv[slot] = InvObj(potion, 1)
            }
            return partner
        } catch (error: Exception) {
            removeBot(Partner(bot, if (role == "range") 0 else 1, client))
            throw error
        }
    }

    private fun invalid(s: Session): Boolean =
        s.stopping ||
            s.region.slot == Region.INVALID_SLOT ||
            deps.players[s.host.slotId] !== s.host ||
            deps.regions[s.host.coords]?.uid != s.region.uid ||
            s.host.hitpoints <= 0 ||
            s.host.loggingOut ||
            s.host.clientDisconnected.get() ||
            s.partners.any { partner ->
                val bot = partner.bot
                deps.players[bot.slotId] !== bot ||
                    deps.regions[bot.coords]?.uid != s.region.uid ||
                    bot.hitpoints <= 0 ||
                    bot.loggingOut ||
                    bot.forceDisconnect ||
                    bot.pendingShutdown ||
                    bot.pendingLogout ||
                    bot.manualLogout
            }

    private fun controller(s: Session): NylocasBotController {
        return s.controller
            ?: run {
                val ranger = s.partners.firstOrNull { it.role == 0 }?.bot ?: s.host
                val mage = s.partners.firstOrNull { it.role == 1 }?.bot ?: s.host
                NylocasBotController(
                        NylocasBotGroupInputs(s.partners.associate { it.bot to it.client }),
                        deps,
                        ranger,
                        mage,
                        s.region,
                        s.partners.map { it.role }.toSet(),
                        utilitiesEnabled = features.utilitiesEnabled,
                        strategy = s.strategy,
                    )
                    .also { s.controller = it }
            }
    }

    private fun process() {
        for (s in sessions.values.toList()) {
            if (invalid(s)) {
                dispose(s)
                continue
            }
            if (!raid.isStarted(s.host, s.region)) continue
            if (raid.members(s.region).toSet() != (s.partners.map { it.bot } + s.host).toSet()) {
                s.host.mes("The Nylocas bot roster changed; the bots have left.")
                dispose(s)
                continue
            }
            // Advance each bot's native potion inputs independently before provisioning gear.
            if (features.utilitiesEnabled) {
                val prepared = s.partners.map { preparePotions(it) }.all { it }
                if (!prepared) continue
                controller(s)
            }
            val hostTile = deps.regions.normalizeCoords(s.host.coords)
            if (
                s.entered &&
                    ((!s.spectating && hostTile.z > 4254) ||
                        (s.spectating && hostTile.z !in 4256..4275))
            ) {
                dispose(s)
                continue
            }
            // Follow the Bloat exit's normal room transfer once the host has used it.
            var following = false
            for (partner in s.partners) {
                val botTile = deps.regions.normalizeCoords(partner.bot.coords)
                if (hostTile.z in 4254..4275 && botTile.z in 4400..4500) {
                    protectedAccess.launch(partner.bot) {
                        telejump(s.region.normal[NylocasRoom.combatDummy.translateX(-1)])
                    }
                    following = true
                }
            }
            if (following) continue
            if (
                features.utilitiesEnabled &&
                    !s.entered &&
                    s.partners.all { deps.regions.normalizeCoords(it.bot.coords).z in 4256..4258 }
            ) {
                s.entryReady = controller(s).prepareEntryUtilities()
                s.partners.forEach { raid.setCompanionReady(s.host, it.bot, s.entryReady) }
                if (!s.entryReady) continue
            }
            val roomStarted = s.host.vars[tob_varbits.progress_type] != 0
            if (s.waveComplete) {
                if (!roomStarted) dispose(s) else controller(s).step(s.tick++)
                continue
            }
            if (!roomStarted) {
                if (s.spectating && s.entryReady && !s.entered) {
                    encounter.enterSpectatorCompanions(s.host, s.partners.map { it.bot }, s.region)
                }
                continue
            }
            var entering = false
            for (partner in s.partners) {
                if (deps.regions.normalizeCoords(partner.bot.coords).z > 4254) {
                    encounter.enterCompanion(partner.bot, s.region)
                    entering = true
                }
            }
            if (entering) continue
            s.entered = true
            if (
                deps.npcs.any {
                    it.visType.id in 8354..8357 && deps.regions[it.coords]?.uid == s.region.uid
                }
            ) {
                s.host.mes(
                    "Your Nylocas bots finished the waves and will continue with matching-style boss combat."
                )
                s.waveComplete = true
                s.partners.forEach {
                    it.client.close()
                    it.bot.clearInteractionRoute()
                }
            }
            controller(s).step(s.tick++)
        }
    }

    private fun dispose(s: Session) {
        if (sessions.remove(s.host) !== s) return
        s.partners.forEach {
            raid.releaseDuoLobby(s.host, it.bot)
            removeBot(it)
        }
        s.controller = null
    }

    private fun removeBot(partner: Partner) {
        val bot = partner.bot
        partner.client.close()
        bot.clearInteractionRoute()
        if (deps.players[bot.slotId] === bot) {
            events.publish(SessionStateEvent.Logout(bot))
            registry.del(bot)
        }
    }

    /** Before equipment/room entry, consume one finite native prep dose every three cycles. */
    private fun preparePotions(s: Partner): Boolean {
        if (s.potionPending) {
            val original = PREP_POTIONS[s.potionIndex]
            if (s.bot.inv[s.potionIndex]?.id == original.id) {
                if (deps.clock.cycle >= s.nextPotion) {
                    with(s.client) { s.bot.opHeld(s.potionIndex) }
                    s.nextPotion = deps.clock.cycle + 3
                }
                return false
            }
            s.potionPending = false
            s.potionIndex++
        }
        if (s.potionIndex >= PREP_POTIONS.size) return true
        if (deps.clock.cycle < s.nextPotion) return false
        with(s.client) { s.bot.opHeld(s.potionIndex) }
        s.potionPending = true
        s.nextPotion = deps.clock.cycle + 3
        return false
    }

    private class Session(
        val host: Player,
        val region: Region,
        val partners: List<Partner>,
        val spectating: Boolean,
        val strategy: Int,
        indicatorSession: Long,
    ) {
        val deathIndicators = NylocasBotDeathIndicators(indicatorSession)
        var tick = 0
        var controller: NylocasBotController? = null
        var stopping = false
        var waveComplete = false
        var entered = false
        var entryReady = true
    }

    private class Partner(val bot: Player, val role: Int, val client: NylocasBotClient) {
        var potionIndex = 0
        var potionPending = false
        var nextPotion = 0
    }

    private companion object {
        val PREP_POTIONS =
            listOf(
                consumable_objs.super_attack4,
                consumable_objs.super_strength4,
                consumable_objs.super_defence4,
                consumable_objs.ranging_potion4,
                consumable_objs.magic_potion4,
            )
    }
}
