package org.rsmod.content.areas.dungeons.nylocas

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.output.UpdateRun
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statAdd
import org.rsmod.api.player.stat.statRestoreAll
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.region.Region
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

@Singleton
class TheatreRaid
@Inject
constructor(
    private val regions: RegionRegistry,
    private val players: PlayerList,
    private val eventBus: EventBus,
    private val statTypes: StatTypeList,
) : PluginScript() {
    private val raids = mutableMapOf<Int, Raid>()
    private val lobbies = mutableMapOf<Int, Lobby>()
    private var Player.specialAttackEnergy by intVarp(varps.sa_energy)

    fun createLobby(player: Player, region: Region) {
        process()
        lobbies[region.uid] = Lobby(region, player)
        player.restoreResources()
        player.mes("Lobby created. Friends can join using your name. Enter the Bloat passage when ready to start.")
    }

    fun joinLobby(player: Player, hostName: String): CoordGrid? {
        process()
        val name = hostName.trim().replace('_', ' ')
        val lobby =
            lobbies.values.firstOrNull {
                it.host.displayName.ifBlank { it.host.username }.equals(name, ignoreCase = true)
            }
        if (lobby == null) {
            player.mes("No open lobby found for that player.")
            return null
        }
        if (raids.containsKey(lobby.region.uid)) {
            player.mes("That raid has already started.")
            return null
        }
        if (lobby.companions.isNotEmpty() && player !== lobby.host && player !in lobby.companions) {
            player.mes("This lobby is reserved for a Nylocas bot duo.")
            return null
        }
        val occupants = players.filter { regions[it.coords]?.uid == lobby.region.uid }
        if (player !in occupants && occupants.size >= PARTY_SIZE) {
            player.mes("That lobby is full. The Theatre supports up to five players.")
            return null
        }
        player.restoreResources()
        player.mes("Joined the lobby. Wait for the host to enter the Bloat passage.")
        return lobby.region.normal[BloatExitRoom.doorstep]
    }

    private fun Player.restoreResources() {
        statRestoreAll(statTypes.values)
        specialAttackEnergy = constants.sa_max_energy
        runEnergy = constants.run_max_energy
        UpdateRun.energy(this, runEnergy)
    }

    fun startLobby(player: Player, options: TheatreRaidOptions = TheatreRaidOptions()) {
        process()
        val lobby = regions[player.coords]?.let { lobbies[it.uid] }
        if (lobby == null || lobby.host !== player) {
            player.mes("Only the lobby host can start the raid. Create a lobby to host your own.")
            return
        }
        start(player, options)
    }

    /** Panel edits are lobby settings; guests and already-started raids cannot change them. */
    fun configureLobby(player: Player, options: TheatreRaidOptions) {
        val region = regions[player.coords] ?: return
        val lobby = lobbies[region.uid] ?: return
        if (lobby.host !== player || region.uid in raids) return
        lobby.options = options
    }

    fun startFromPassage(player: Player) {
        val lobby = regions[player.coords]?.let { lobbies[it.uid] }
        start(player, lobby?.options ?: TheatreRaidOptions())
    }

    override fun ScriptContext.startup() {
        onEvent<GameLifecycle.EndCycle> { process() }
        onPlayerLogin { clear(player) }
        onPlayerLogout { leave(player) }
    }

    fun start(player: Player, options: TheatreRaidOptions = TheatreRaidOptions()) {
        // Clear an old room's state before starting again after a development teleport.
        process()
        val region = regions[player.coords]
        val source = regions.normalizeCoords(player.coords)
        if (region == null || MapSquareKey.from(source).id !in setOf(13122, 13125)) {
            player.mes("Teleport to the Bloat exit or Nylocas bridge before starting the raid.")
            return
        }
        val lobby = lobbies[region.uid]
        if (lobby != null && lobby.host !== player) {
            player.mes("Only the lobby host can start the raid.")
            return
        }
        val existing = raids[region.uid]
        if (existing != null) {
            player.mes("This raid has already started. Use a fresh instance for a new raid.")
            return
        }
        val members = players.filter { regions[it.coords]?.uid == region.uid }.toMutableList()
        if (members.size > PARTY_SIZE) {
            player.mes("The Theatre of Blood supports up to five players per raid.")
            return
        }
        val raid = Raid(region, members, options, spectator = lobby?.spectator)
        raids[region.uid] = raid
        if (options.startingHitpoints250) {
            for (member in members) {
                val delta = 250 - member.hitpoints
                if (delta >= 0) member.statAdd(stats.hitpoints, delta, 0)
                else member.statSub(stats.hitpoints, -delta, 0)
            }
        }
        for (member in members) {
            setZeal(member, options.zeal)
        }
        sync(raid)
        for (member in members) {
            member.mes(
                "Raid started. Pass the Nylocas barrier to begin at wave ${options.startingWave}."
            )
        }
    }

    fun isStarted(player: Player, region: Region): Boolean =
        raids[region.uid]?.members?.contains(player) == true

    /** A companion can be added only by the sole occupant of an unstarted hosted lobby. */
    fun soloLobby(host: Player): Region? {
        process()
        val lobby = lobbies.values.firstOrNull { it.host === host } ?: return null
        if (raids.containsKey(lobby.region.uid) || lobby.companions.isNotEmpty()) return null
        val occupants = players.filter { regions[it.coords]?.uid == lobby.region.uid }
        return lobby.region.takeIf { occupants.size == 1 && occupants.single() === host }
    }

    fun reserveDuoLobby(host: Player, companion: Player, ready: Boolean = true) {
        reserveBotLobby(host, listOf(companion), ready, spectating = false)
    }

    fun reserveSpectatorLobby(host: Player, companions: List<Player>, ready: Boolean = true) {
        require(companions.size == 2 && companions.toSet().size == 2 && host !in companions)
        reserveBotLobby(host, companions, ready, spectating = true)
    }

    private fun reserveBotLobby(
        host: Player,
        companions: List<Player>,
        ready: Boolean,
        spectating: Boolean,
    ) {
        val lobby = checkNotNull(lobbies.values.firstOrNull { it.host === host })
        check(lobby.companions.isEmpty() && !raids.containsKey(lobby.region.uid))
        lobby.companions.addAll(companions)
        if (ready) lobby.readyCompanions.addAll(companions)
        lobby.spectator = host.takeIf { spectating }
    }

    fun setCompanionReady(host: Player, companion: Player, ready: Boolean = true) {
        val lobby =
            lobbies.values.firstOrNull { it.host === host && companion in it.companions } ?: return
        if (ready) lobby.readyCompanions.add(companion) else lobby.readyCompanions.remove(companion)
    }

    fun companionReady(region: Region): Boolean =
        lobbies[region.uid]?.let { it.readyCompanions.containsAll(it.companions) } ?: true

    fun isSpectator(player: Player, region: Region): Boolean =
        raids[region.uid]?.spectator === player || lobbies[region.uid]?.spectator === player

    fun releaseDuoLobby(host: Player, companion: Player) {
        val lobby =
            lobbies.values.firstOrNull { it.host === host && companion in it.companions } ?: return
        lobby.companions.remove(companion)
        lobby.readyCompanions.remove(companion)
        if (lobby.companions.isEmpty()) lobby.spectator = null
    }

    fun members(region: Region): List<Player> = raids[region.uid]?.members?.toList().orEmpty()

    fun teamSize(region: Region): Int =
        checkNotNull(raids[region.uid]) { "Raid has not started: ${region.uid}" }.teamSize

    internal fun reportMembers(region: Region): List<Player> =
        raids[region.uid]?.members?.toList().orEmpty()

    fun options(region: Region): TheatreRaidOptions =
        checkNotNull(raids[region.uid]) { "Raid has not started: ${region.uid}" }.options

    fun beginRoom(region: Region) {
        val raid = raids[region.uid] ?: return
        if (raid.progressType != 0) return
        // ToB QoL observes room status 1 during the countdown before the first wave.
        raid.progressType = 1
        sync(raid)
        eventBus.publish(NylocasRoomStart(region))
    }

    fun waveSpawned(region: Region, wave: Int = 1) {
        val raid = raids[region.uid] ?: return
        raid.progressType = 2
        raid.progressValue = wave
        sync(raid)
    }

    fun sendWaveReport(region: Region, payload: String) {
        val raid = raids[region.uid] ?: return
        val messages = NylocasReportMessages.encode(payload)
        for (member in raid.members) {
            if (regions[member.coords]?.uid != region.uid) continue
            for (message in messages) member.mes(message, ChatType.Console)
        }
    }

    fun bossHealth(region: Region, hitpoints: Int, maximum: Int) {
        val raid = raids[region.uid] ?: return
        raid.progressType = 1
        // Native boss-health protocol is a fraction out of 1000, also read by Blert.
        raid.progressValue = hitpoints * 1000 / maximum
        raid.progressMax = 1000
        sync(raid)
    }

    fun completeRoom(region: Region, ticks: Int) {
        val raid = raids[region.uid] ?: return
        raid.progressType = 0
        raid.progressValue = 0
        raid.progressMax = 0
        val tenths = ticks * 6
        val time =
            "${tenths / 600}:${(tenths / 10 % 60).toString().padStart(2, '0')}.${tenths % 10}"
        raid.members.forEach { it.mes("Wave 'The Nylocas' ($time) complete!") }
        sync(raid)
    }

    private fun process() {
        lobbies.values.removeAll {
            it.region.slot == Region.INVALID_SLOT ||
                players[it.host.slotId] !== it.host ||
                regions[it.host.coords]?.uid != it.region.uid
        }
        val iterator = raids.values.iterator()
        while (iterator.hasNext()) {
            val raid = iterator.next()
            val departed =
                raid.members.filter {
                    players[it.slotId] !== it || regions[it.coords]?.uid != raid.region.uid
                }
            for (member in departed) {
                clear(member)
                raid.members.remove(member)
            }
            if (raid.region.slot == Region.INVALID_SLOT) {
                raid.members.forEach(::clear)
                iterator.remove()
            } else {
                sync(raid)
            }
        }
    }

    private fun leave(player: Player) {
        lobbies.values.removeAll { it.host === player }
        for (raid in raids.values) {
            if (raid.members.remove(player)) {
                sync(raid)
            }
        }
        clear(player)
    }

    private fun sync(raid: Raid) {
        val names = raid.members.map { it.displayName.ifBlank { it.username } }
        val namesChanged = raid.names != names
        raid.names = names
        for ((slot, viewer) in raid.members.withIndex()) {
            if (namesChanged) {
                // Native script 2301 sets party varc strings 330..334 for the HUD and plugins.
                viewer.runClientScript(2301, List(PARTY_SIZE) { names.getOrElse(it) { "" } })
            }
            viewer.set(tob_varbits.party_status, 2)
            viewer.set(tob_varbits.party_slot, slot + 1)
            for (index in 0 until PARTY_SIZE) {
                val member = raid.members.getOrNull(index)
                val hp = if (member == null) 0 else orbHealth(member)
                viewer.set(tob_varbits.party_hp[index], hp)
            }
            viewer.set(tob_varbits.progress_type, raid.progressType)
            viewer.set(tob_varbits.progress_value, raid.progressValue)
            viewer.set(tob_varbits.progress_max, raid.progressMax)
            if (!viewer.ui.containsOverlay(tob_interfaces.hud)) {
                viewer.ifOpenOverlay(
                    tob_interfaces.hud,
                    components.toplevel_target_overlay_hud,
                    eventBus,
                )
            }
        }
    }

    private fun setZeal(player: Player, enabled: Boolean) {
        VarPlayerIntMapSetter.set(player, varps.zeal, if (enabled) 1 else 0)
        // The custom client uses console messages for local-only display state.
        player.mes("localscape:zeal:${if (enabled) 1 else 0}", ChatType.Console)
    }

    private fun clear(player: Player) {
        setZeal(player, false)
        player.set(tob_varbits.party_status, 0)
        player.set(tob_varbits.party_slot, 0)
        tob_varbits.party_hp.forEach { player.set(it, 0) }
        player.set(tob_varbits.progress_type, 0)
        player.set(tob_varbits.progress_value, 0)
        player.set(tob_varbits.progress_max, 0)
        player.runClientScript(2301, List(PARTY_SIZE) { "" })
        player.ifCloseOverlay(tob_interfaces.hud, eventBus)
    }

    private fun Player.set(type: VarBitType, value: Int) {
        if (vars[type] != value) {
            VarPlayerIntMapSetter.set(this, type, value)
        }
    }

    private fun orbHealth(player: Player): Int {
        val base = player.baseHitpointsLvl.coerceAtLeast(1)
        val hp = player.hitpoints.coerceIn(0, base)
        // The native HUD hides 0, treats 1 as zero HP, and renders 1..27 as 0..26 pixels.
        return 1 + (hp * 26 + base - 1) / base
    }

    private class Lobby(val region: Region, val host: Player) {
        var options = TheatreRaidOptions()
        val companions = mutableListOf<Player>()
        val readyCompanions = mutableSetOf<Player>()
        var spectator: Player? = null
    }

    private class Raid(
        val region: Region,
        val members: MutableList<Player>,
        val options: TheatreRaidOptions,
        val spectator: Player? = null,
        var names: List<String>? = null,
        var progressType: Int = 0,
        var progressValue: Int = 0,
        var progressMax: Int = 31,
    ) {
        // Spectators share the HUD/report roster without increasing encounter scaling.
        // Keep scaling stable if a member disconnects or leaves the instance.
        val teamSize: Int = members.count { it !== spectator }
    }

    private companion object {
        const val PARTY_SIZE = 5
    }
}
