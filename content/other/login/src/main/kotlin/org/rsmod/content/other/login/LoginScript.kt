package org.rsmod.content.other.login

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.client.HideLocOps
import net.rsprot.protocol.game.outgoing.misc.client.HideNpcOps
import net.rsprot.protocol.game.outgoing.misc.client.HideObjOps
import net.rsprot.protocol.game.outgoing.misc.client.MinimapToggle
import net.rsprot.protocol.game.outgoing.misc.client.ResetAnims
import net.rsprot.protocol.game.outgoing.misc.player.ChatFilterSettings
import net.rsprot.protocol.game.outgoing.varp.VarpReset
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.inv.weight.InvWeight
import org.rsmod.api.player.output.Camera
import org.rsmod.api.player.output.ChatType
import org.rsmod.api.player.output.MiscOutput
import org.rsmod.api.player.output.UpdateRun
import org.rsmod.api.player.output.UpdateStat
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.startInvTransmit
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statAdd
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.ui.PlayerInterfaceUpdates
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.boolVarBit
import org.rsmod.api.player.vars.resyncVar
import org.rsmod.api.realm.Realm
import org.rsmod.api.script.advanced.onChangeStat
import org.rsmod.api.script.onEvent
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varp.UnpackedVarpType
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

class LoginScript
@Inject
constructor(
    private val realm: Realm,
    private val mapClock: MapClock,
    private val objTypes: ObjTypeList,
    private val varpTypes: VarpTypeList,
    private val statTypes: StatTypeList,
    private val invisibleLevels: InvisibleLevels,
    private val players: PlayerList,
) : PluginScript() {
    private val logger = InlineLogger()
    private val transmitVars by lazy { transmitVars() }

    private var Player.chatboxUnlocked: Boolean by boolVarBit(varbits.has_displayname_transmitter)
    private var Player.hideRoofs by boolVarBit(varbits.option_hide_rooftops)

    override fun ScriptContext.startup() {
        onEvent<SessionStateEvent.Login> {
            logger.info {
                "Player ${player.displayName} logged in. Players online ${players.count()}."
            }
        }
        onEvent<SessionStateEvent.Delete> {
            logger.info {
                "Player ${player.displayName} logged out. Players online ${players.count()}."
            }
        }
        onEvent<SessionStateEvent.EngineLogin>(0L) { player.engineLogin() }
        onEvent<GameLifecycle.StartCycle> { maintainCombatBoosts() }
        onEvent<GameLifecycle.LateCycle> { maintainCombatBoosts() }
        for (stat in
            listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)) {
            // Timers run before these queues, which run before player combat interactions.
            onChangeStat(stat) { player.boostCombatStats() }
        }
    }

    private fun Player.engineLogin() {
        maxStats()
        boostCombatStats()
        unlockPrayers()
        sendHighPriority()
        sendLowPriority()
    }

    private fun maintainCombatBoosts() {
        for (player in players) {
            if (player.canProcess) player.boostCombatStats()
        }
    }

    private fun Player.boostCombatStats() {
        ensureBoost(stats.attack, constant = 5, percent = 15)
        ensureBoost(stats.strength, constant = 5, percent = 15)
        ensureBoost(stats.defence, constant = 5, percent = 15)
        ensureBoost(stats.ranged, constant = 4, percent = 10)
        ensureBoost(stats.magic, constant = 4, percent = 10)
    }

    private fun Player.ensureBoost(stat: StatType, constant: Int, percent: Int) {
        val base = statBase(stat)
        val target = base + constant + base * percent / 100
        val missing = target - stat(stat)
        // Restore the full deficit after drains without stacking or lowering stronger boosts.
        if (missing > 0) statAdd(stat, constant = missing, percent = 0)
    }

    private fun Player.maxStats() {
        for (stat in statTypes.values) {
            val level = stat.maxLevel
            val fineXp = PlayerSkillXPTable.getFineXPFromLevel(level)
            statMap.setFineXP(stat, maxOf(statMap.getFineXP(stat), fineXp))
            statMap.setBaseLevel(stat, level.toByte())
            statMap.setCurrentLevel(stat, level.toByte())
        }
        appearance.combatLevel = PlayerSkillXP.calculateCombatLevel(this)
        PlayerInterfaceUpdates.updateCombatLevel(this)
    }

    private fun Player.unlockPrayers() {
        VarPlayerIntMapSetter.set(this, varbits.kr_knightwaves_state, 8)
        VarPlayerIntMapSetter.set(this, varbits.preserve_unlocked, 1)
        VarPlayerIntMapSetter.set(this, varbits.rigour_unlocked, 1)
        VarPlayerIntMapSetter.set(this, varbits.augury_unlocked, 1)
        VarPlayerIntMapSetter.set(this, varbits.prayer_deadeye_unlocked, 1)
        VarPlayerIntMapSetter.set(this, varbits.prayer_mystic_vigour_unlocked, 1)
    }

    private fun Player.sendHighPriority() {
        sendChatFilters()
        sendOpVisibility()
        sendWelcomeMessage()
        sendVars()
    }

    private fun Player.sendChatFilters() {
        client.write(ChatFilterSettings(0, 0))
    }

    private fun Player.sendOpVisibility() {
        client.write(HideNpcOps(false))
        client.write(HideLocOps(false))
        client.write(HideObjOps(false))
    }

    private fun Player.sendWelcomeMessage() {
        val message = realm.config.loginMessage
        message?.let { mes(it, ChatType.Welcome) }

        val broadcast = realm.config.loginBroadcast
        broadcast?.let { mes(it, ChatType.Broadcast) }
    }

    private fun Player.sendVars() {
        client.write(VarpReset)
        chatboxUnlocked = displayName.isNotBlank()
        hideRoofs = true
        for (varp in transmitVars) {
            // Varps with a client code (e.g. the player and npc attack option settings) must be
            // sent even when 0: the client only applies their setting when it receives the varp,
            // and `VarpReset` does not do so.
            if (varp in vars || varp.clientCode > 0) {
                resyncVar(varp)
            }
        }
    }

    private fun Player.sendLowPriority() {
        sendInvs()
        runClientScript(2498, 1, 0, 0)
        resetCam()
        runClientScript(828, 1)
        runClientScript(5141)
        sendPlayerOps()
        runClientScript(876, mapClock.cycle, 0, displayName, "REGULAR")
        sendStats()
        sendRun()
        client.write(ResetAnims)
        client.write(MinimapToggle(0))
    }

    private fun Player.sendInvs() {
        startInvTransmit(inv)
        startInvTransmit(worn)
    }

    private fun Player.resetCam() {
        Camera.camReset(this)
    }

    private fun Player.sendStats() {
        for (stat in statTypes.values) {
            val currXp = statMap.getXP(stat)
            val currLvl = stat(stat)
            val hiddenLvl = currLvl + invisibleLevels.get(this, stat)
            UpdateStat.update(this, stat, currXp, currLvl, hiddenLvl)
        }
    }

    private fun Player.sendRun() {
        val weightInGrams = InvWeight.calculateWeightInGrams(this, objTypes)
        runWeight = weightInGrams
        UpdateRun.weight(this, kg = weightInGrams / 1000)
        UpdateRun.energy(this, runEnergy)
    }

    private fun Player.sendPlayerOps() {
        MiscOutput.setPlayerOp(this, slot = 2, op = null)
        MiscOutput.setPlayerOp(this, slot = 3, op = "Follow")
        MiscOutput.setPlayerOp(this, slot = 4, op = "Trade with")
        MiscOutput.setPlayerOp(this, slot = 5, op = null)
        MiscOutput.setPlayerOp(this, slot = 8, op = "Report")
    }

    private fun transmitVars(): List<UnpackedVarpType> {
        return varpTypes.filterTransmitKeys().sorted().map(varpTypes::getValue)
    }
}
