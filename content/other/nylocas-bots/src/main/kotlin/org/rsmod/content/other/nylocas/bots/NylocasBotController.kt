@file:OptIn(org.rsmod.annotations.InternalApi::class, org.rsmod.game.type.util.UncheckedType::class)

package org.rsmod.content.other.nylocas.bots

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.localscape.nylocas.NylocasFlickers
import org.localscape.nylocas.PrayerPolicy
import org.localscape.nylocas.Tile
import org.localscape.nylocas.mage.MageStrategy
import org.localscape.nylocas.ranger.RangerStrategy
import org.rsmod.api.combat.commons.PlayerAttackTarget
import org.rsmod.api.combat.commons.PlayerDamageRoll
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.clearInteractionRoute
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.worn.HeldEquipOp
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.route.BoundValidator
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.route.StepFactory
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.spells.attack.SpellAttackManager
import org.rsmod.api.spells.attack.SpellAttackRepository
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.content.areas.dungeons.nylocas.NylocasBehaviour
import org.rsmod.content.areas.dungeons.nylocas.TheatreRaid
import org.rsmod.content.areas.dungeons.nylocas.tob_varbits
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.content.other.special.attacks.melee.DinhsBulwarkSpecialAttack
import org.rsmod.content.other.special.attacks.melee.DragonClawsSpecialAttack
import org.rsmod.content.other.special.weapons.magic.EyeOfAyakWeapons
import org.rsmod.content.other.special.weapons.magic.ZoryasTomeWeapons
import org.rsmod.content.other.special.weapons.magic.ZoryasTomeBuff
import org.rsmod.content.other.special.weapons.magic.TumekensShadowWeapons
import org.rsmod.content.other.special.weapons.melee.ScytheOfViturWeapons
import org.rsmod.content.other.special.weapons.melee.SulphurBladesWeapons
import org.rsmod.content.other.special.weapons.ranged.BlackChinchompaWeapons
import org.rsmod.content.other.special.weapons.ranged.ToxicBlowpipeWeapons
import org.rsmod.content.skills.magic.spell.attacks.ancient.AncientSpells
import org.rsmod.game.MapClock
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerAvatar
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.ShuffledPlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.game.inv.InvObj
import org.rsmod.game.region.Region
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid

class NylocasBotDependencies
@Inject
constructor(
    val prayers: PrayerRepository,
    val equipment: HeldEquipOp,
    val shuffled: ShuffledPlayerList,
    val raid: TheatreRaid,
    val behaviour: NylocasBehaviour,
    val clock: MapClock,
    val regions: RegionRegistry,
    val steps: StepFactory,
    val npcs: NpcList,
    val players: PlayerList,
    val areas: AreaIndex,
    val rays: RayCastValidator,
    val bounds: BoundValidator,
    val weaponRepo: WeaponRepository,
    val weaponManager: WeaponAttackManager,
    val chins: BlackChinchompaWeapons,
    val scythe: ScytheOfViturWeapons,
    val sulphur: SulphurBladesWeapons,
    val eye: EyeOfAyakWeapons,
    val tome: ZoryasTomeWeapons,
    val tomeBuff: ZoryasTomeBuff,
    val shadow: TumekensShadowWeapons,
    val pipe: ToxicBlowpipeWeapons,
    val bulwark: DinhsBulwarkSpecialAttack,
    val claws: DragonClawsSpecialAttack,
    val specialRepo: SpecialAttackRepository,
    val specialManager: SpecialAttackManager,
    val ancients: AncientSpells,
    val spellRepo: SpellAttackRepository,
    val spellManager: SpellAttackManager,
    val spells: MagicSpellRegistry,
) {
    fun registerWeapons() {
        for (map in listOf(chins, scythe, sulphur, eye, shadow, pipe, tome)) with(map) {
            weaponRepo.register(weaponManager)
        }
        with(bulwark) { specialRepo.register(specialManager) }
        with(claws) { specialRepo.register(specialManager) }
        with(tome) { specialRepo.register(specialManager) }
        with(pipe) { specialRepo.register(specialManager) }
        with(ancients) { spellRepo.register(spellManager) }
    }
}

/** Converts authoritative server observations to the exact policy models used by RuneLite. */
open class NylocasBotController(
    val inputs: NylocasBotInputs,
    val deps: NylocasBotDependencies,
    val rangerPlayer: Player,
    val magePlayer: Player,
    val region: Region,
    private val controlled: Set<Int> = setOf(0, 1),
    private val utilitiesEnabled: Boolean = false,
    private val extraDinh25Enabled: Boolean = java.lang.Boolean.getBoolean("nylo.extraDinh25"),
    private val deferMageThrallRenewal: Boolean =
        java.lang.Boolean.getBoolean("nylo.deferMageThrallRenewal"),
    private val queuedDamageForecastEnabled: Boolean =
        System.getProperty("nylo.queuedDamageForecast", "true").toBoolean(),
    private val strategy: Int = 1,
    private val guideRole: Int? = null,
) {
    var guidance: NylocasGuidance? = null
        private set
    private var guideRanged: RangerStrategy.Decision? = null
    private var guideMagic: MageStrategy.Decision? = null

    fun finishGuideCycle() = releaseAppliedFlights()

    private val utilities =
        if (utilitiesEnabled)
            controlled.associateWith { role ->
                NylocasBotUtilities(
                    inputs,
                    deps.clock,
                    if (role == 0) rangerPlayer else magePlayer,
                    role,
                    extraDinh25Enabled,
                    deferMageThrallRenewal,
                )
            }
        else emptyMap()

    // Reuse only the read-only resource snapshot in guide mode, never utility input methods.
    private val guideBudget = guideRole?.let { role ->
        NylocasBotUtilities(inputs, deps.clock, if (role == 0) rangerPlayer else magePlayer,
            role, extraDinh25Enabled, deferMageThrallRenewal)
    }

    private var initialUtilitiesReady = utilities.isEmpty()

    fun prepareEntryUtilities(): Boolean {
        var ready = true
        for (utility in utilities.values) if (!utility.prepareEntry()) ready = false
        return ready
    }

    fun prepareUtilities(): Boolean {
        if (initialUtilitiesReady) return true
        // Only the summon belongs inside; Spellbook Swap is prepared before entry.
        if (
            utilities.keys.any { role ->
                val player = if (role == 0) rangerPlayer else magePlayer
                val tile = deps.regions.normalizeCoords(player.coords)
                deps.regions[player.coords]?.uid != region.uid ||
                    tile.level != 0 ||
                    tile.x !in 3289..3302 ||
                    tile.z !in 4242..4254
            }
        )
            return false
        var ready = true
        for (utility in utilities.values) if (!utility.prepare()) ready = false
        initialUtilitiesReady = ready
        return ready
    }

    private val ranger = RangerStrategy()
    private val mage = MageStrategy()
    private val rangedRoom = RangerStrategy.Room()
    private val magicRoom = MageStrategy.Room()
    private val nextWeaponAttack = IntArray(2)
    private val rangedCrabs = IdentityHashMap<Npc, RangerStrategy.Crab>()
    private val magicCrabs = IdentityHashMap<Npc, MageStrategy.Crab>()
    private val nextDrink = IntArray(2)
    private val nextEat = IntArray(2)
    private val offensiveStyle = intArrayOf(1, 2)
    private val traceEnabled = java.lang.Boolean.getBoolean("nylo.trace")
    private var serial = 0
    private var tick = 0
    private var observationCycle = deps.clock.cycle
    private var bossTarget: Npc? = null
    private val bossReady = IntArray(2)
    private val bossWeapons = arrayOfNulls<BossWeapon>(2)
    private var rangedPending: RangerStrategy.Decision? = null
    private var tracedTomeCast: RangerStrategy.Decision? = null
    private var magicPending: MageStrategy.Decision? = null
    val attacks = IntArray(2)
    val thrallImpacts = IntArray(2)
    val thrallDamage = IntArray(2)
    private val combatIdle = NylocasCombatIdle()
    val idle
        get() = combatIdle.idle

    val readyIdle
        get() = combatIdle.readyIdle

    val targets = IdentityHashMap<Npc, Int>()
    private val tickTargets = IdentityHashMap<Npc, Int>()
    private val attackedThisTick = BooleanArray(2)
    private val hitReleases = IdentityHashMap<Npc, Int>()
    var doubleUps = 0
    var overlappingFlights = 0
    var positiveRolls = 0
    private val barrageId =
        (1..255).first { deps.spells.getAutocastSpell(it)?.obj?.id == objs.spell_ice_barrage.id }

    init {
        require(strategy in 1..2)
        rangedRoom.configureStrategy(strategy)
        magicRoom.configureStrategy(strategy)
        require(controlled.all { it in 0..1 })
        require(if (guideRole == null) controlled.isNotEmpty() else guideRole in 0..1 && controlled.isEmpty())
        for (role in controlled) provision(if (role == 0) rangerPlayer else magePlayer, role)
    }

    fun onHit(event: NpcHitEvents.Applied) =
        with(event) {
            if (hit.isFromPlayer) {
                val source = hit.resolvePlayerSource(deps.players)
                val role = roleOf(source)
                if (traceEnabled && role >= 0)
                    println(
                        "NYLO_IMPACT\t$tick\t$role\t${rangedCrabs[npc]?.key ?: -1}\t${hit.attackId ?: -1}\t${hit.damage}\t${npc.hitpoints}\t${hit.isThrall}\t${npc.visType.id}"
                    )
                if (role >= 0 && hit.isThrall) {
                    thrallImpacts[role]++
                    thrallDamage[role] += hit.damage
                    if (traceEnabled)
                        println(
                            "NYLO_THRALL\t$tick\t$role\t${rangedCrabs[npc]?.key ?: -1}\t${hit.damage}"
                        )
                } else if (role >= 0) {
                    // Applied runs inside the NPC queue iterator. Inspect remaining splats
                    // only after that iterator finishes; a secondary hit must not release
                    // an older primary from this source that is still airborne.
                    hitReleases[npc] = (hitReleases[npc] ?: 0) or (1 shl role)
                }
            }
        }

    private fun releaseAppliedFlights() {
        val releases = hitReleases.entries.iterator()
        while (releases.hasNext()) {
            val entry = releases.next()
            var remaining = entry.value
            val pendingSources = mutableSetOf<Player>()
            val queued = entry.key.queueList.iterator()
            if (queued != null) {
                while (queued.hasNext()) {
                    val hit = queued.next().args as? Hit ?: continue
                    if (hit.isFromPlayer && !hit.isThrall)
                        hit.resolvePlayerSource(deps.players)?.let(pendingSources::add)
                }
                queued.cleanUp()
            }
            for (role in 0..1) {
                val bit = 1 shl role
                val source = if (role == 0) rangerPlayer else magePlayer
                if (remaining and bit == 0 || source in pendingSources) continue
                if (role == 0) {
                    rangedCrabs[entry.key]?.ownHitUntil = 0
                    magicCrabs[entry.key]?.claimedUntil = 0
                } else {
                    magicCrabs[entry.key]?.ownHitUntil = 0
                    rangedCrabs[entry.key]?.claimedUntil = 0
                }
                remaining = remaining and bit.inv()
            }
            if (remaining == 0) releases.remove() else entry.setValue(remaining)
        }
    }

    fun onAttack(event: PlayerAttackTarget) =
        with(event) {
            val role = roleOf(player)
            if (role < 0) return@with
            if (guideRole != null) confirmGuideAttack(role, target, player)
            if (traceEnabled) {
                val pendingKey =
                    if (role == 0) rangedPending?.target?.key else magicPending?.target?.key
                val pendingRule = if (role == 0) rangedPending?.rule else magicPending?.rule
                val worn =
                    player.worn.mapIndexedNotNull { slot, obj -> obj?.let { "$slot:${it.id}" } }
                println(
                    "NYLO_PRIMARY\t$tick\t$role\t${rangedCrabs[target]?.key ?: -1}\t${player.worn[3]?.id}\t$pendingKey\t$pendingRule\t${target.hitpoints}\t${player.magicLvl}\t${player.rangedLvl}\t${worn.joinToString(",")}"
                )
            }
            utilities[role]?.confirmedAttack(
                if (role == 0) rangedPending?.weapon?.let(rangedRoom::cooldown) ?: 0
                else magicPending?.weapon?.cooldown ?: 0
            )
            val bit = 1 shl role
            val before = tickTargets[target] ?: 0
            if (before != 0 && before and bit == 0) doubleUps++
            tickTargets[target] = before or bit
            targets[target] = (targets[target] ?: 0) or bit
            attacks[role]++
            attackedThisTick[role] = true
            if (target === bossTarget) {
                bossWeapons[role]?.let { bossReady[role] = tick + it.cooldown }
                return@with
            }
            val partnerInFlight =
                if (role == 0)
                    magicCrabs[target]?.let { it.ownHitUntil > 0 && tick <= it.ownHitUntil } == true
                else
                    rangedCrabs[target]?.let { it.ownHitUntil > 0 && tick <= it.ownHitUntil } ==
                        true
            if (partnerInFlight) overlappingFlights++
            if (role == 0) {
                rangedPending
                    ?.takeIf { rangedCrabs[target] === it.target }
                    ?.let {
                        ranger.attacked(it, tick + 1)
                        if (traceEnabled && strategy == 2 && it.weapon == RangerStrategy.Weapon.EYE &&
                            player.worn[3]?.id == rangedRoom.itemId(it.weapon)) tracedTomeCast = it
                    }
                rangedCrabs[target]?.let {
                    // The real hit-application event releases this lease, including zero hits.
                    // The bound also recovers if a target's queued hit is cancelled.
                    it.ownHitUntil = tick + 32
                    it.ownHitHp = 0
                }
                // awaitingHit includes its endpoint; partner claims exclude theirs.
                // Both therefore cover the same bounded flight through tick + 32.
                magicCrabs[target]?.let { it.claimedUntil = tick + 33 }
            } else {
                magicPending
                    ?.takeIf { magicCrabs[target] === it.target }
                    ?.let {
                        mage.attacked(it, tick + 1, tick)
                        utilities[1]?.confirmedMageAttack(it.rule)
                    }
                magicCrabs[target]?.let {
                    it.ownHitUntil = tick + 32
                    it.ownHitHp = 0
                }
                rangedCrabs[target]?.let { it.claimedUntil = tick + 33 }
            }
        }

    private class QueuedNyloHits {
        var totals = IntArray(0)
        var lastPositive: IntArray? = null

        fun add(due: Int, amount: Int) {
            if (due >= totals.size) totals = totals.copyOf(due + 1)
            if (totals[due] > 0) {
                val previous = lastPositive
                if (previous == null || due >= previous.size)
                    lastPositive = previous?.copyOf(due + 1) ?: IntArray(due + 1)
                checkNotNull(lastPositive)[due] = amount
            }
            totals[due] += amount
        }
    }

    /** Read already-rolled native hits in queue order. A positive splat after lethal shortens removal. */
    private fun queuedHits(npc: Npc): QueuedNyloHits? {
        var impacts: QueuedNyloHits? = null
        val queued = npc.queueList.iterator() ?: return null
        try {
            while (queued.hasNext()) {
                val entry = queued.next()
                val hit = entry.args as? Hit ?: continue
                if (!hit.isFromPlayer || hit.damage <= 0) continue
                val source = hit.resolvePlayerSource(deps.players)
                if (source !== rangerPlayer && source !== magePlayer) continue
                // The last bucket is beyond the planning horizon and retains the full flight total.
                val due = entry.remainingCycles.coerceIn(1, 32)
                if (impacts == null) impacts = QueuedNyloHits()
                impacts.add(due, hit.damage)
            }
        } finally {
            queued.cleanUp()
        }
        return impacts
    }

    fun onDamage(event: PlayerDamageRoll) =
        with(event) {
            if ((source === rangerPlayer || source === magePlayer) && damage > 0) positiveRolls++
            if (traceEnabled && (source === rangerPlayer || source === magePlayer)) {
                val role = if (source === rangerPlayer) 0 else 1
                val npc = target as? Npc
                println(
                    "NYLO_ROLL\t$tick\t$role\t${rangedCrabs[npc]?.key ?: -1}\t${source.worn[3]?.id}\t$damage\t${distribution.range.first}\t${distribution.range.last}\t${distribution.raiseZero}"
                )
            }
        }

    private fun roleOf(player: Player?): Int = when {
        player === rangerPlayer && player === magePlayer -> guideRole ?: 0
        player === rangerPlayer -> 0
        player === magePlayer -> 1
        else -> -1
    }

    /** Advance learning state only for native launches, including a learner's deviations. */
    private fun confirmGuideAttack(role: Int, npc: Npc, player: Player) {
        // Guide observations are published after combat. A launch can precede this cycle's snapshot.
        val at = tick + (deps.clock.cycle - observationCycle)
        val item = player.worn[3]?.id ?: return
        val special = player.vars[varps.sa_attack] == 1
        if (role == 0) {
            val weapon = RangerStrategy.Weapon.values().firstOrNull { rangedRoom.itemId(it) == item } ?: return
            nextWeaponAttack[0] = at + rangedRoom.cooldown(weapon)
            val crab = rangedCrabs[npc] ?: return
            val decision = guideRanged?.takeIf {
                it.target === crab && it.weapon == weapon && it.special == special
            } ?: RangerStrategy.Decision(crab, weapon, tile(player.coords), special, null, "Observed attack")
            ranger.attacked(decision, at + 1)
        } else {
            val weapon = MageStrategy.Weapon.values().firstOrNull { it.itemId == item } ?: return
            nextWeaponAttack[1] = at + weapon.cooldown
            val crab = magicCrabs[npc] ?: return
            val decision = guideMagic?.takeIf {
                it.target === crab && it.weapon == weapon && it.special == special
            } ?: MageStrategy.Decision(crab, weapon, tile(player.coords), special, null, "Observed attack")
            mage.attacked(decision, at + 1, at)
        }
    }

    fun step(at: Int) =
        with(inputs) {
            tick = at
            observationCycle = deps.clock.cycle
            tickTargets.clear()
            attackedThisTick.fill(false)
            tracedTomeCast = null
            // Summoning preserves attack delay and shares this cycle's movement/attack inputs.
            prepareUtilities()
            val storedTomeAttacks = if (strategy == 2) deps.tomeBuff.count(rangerPlayer) else 0
            if (strategy == 2) rangedRoom.observeTomeCharges(storedTomeAttacks)
            val boss =
                deps.npcs.firstOrNull {
                    it.visType.id in 8354..8357 && deps.regions[it.coords]?.uid == region.uid
                }
            if (boss != null) {
                if (guideRole == null) stepBoss(boss) else guidance = null
                return@with
            }
            val live =
                deps.npcs.filter {
                    it.visType.id in 8342..8353 && deps.regions[it.coords]?.uid == region.uid
                }
            val livingBefore = live.any { it.hitpoints > 0 && queues.death !in it.queueList }
            rangedCrabs.keys.retainAll(live.toSet())
            magicCrabs.keys.retainAll(live.toSet())
            hitReleases.keys.retainAll(live.toSet())
            val wave = rangerPlayer.vars[tob_varbits.progress_value].coerceIn(0, 31)
            if (wave > rangedRoom.wave) {
                rangedRoom.spawns[wave] = tick
                magicRoom.spawns[wave] = tick
            }
            rangedRoom.wave = wave
            magicRoom.wave = wave
            rangedRoom.player = tile(rangerPlayer.coords)
            magicRoom.player = tile(magePlayer.coords)
            // These delays are from actions already processed, including human attacks and food.
            val rangerReady = tick + (rangerPlayer.actionDelay - deps.clock.cycle)
            val mageReady = tick + (magePlayer.actionDelay - deps.clock.cycle)
            rangedRoom.ready = maxOf(nextWeaponAttack[0], rangerReady)
            magicRoom.ready = maxOf(nextWeaponAttack[1], mageReady)
            if (rangerPlayer !== magePlayer) {
                rangedRoom.observePartner(magicRoom.player, magicRoom.ready)
                rangedRoom.observePartnerWeapon(magePlayer.worn[3]?.id ?: -1)
                magicRoom.observePartner(rangedRoom.player, rangedRoom.ready)
            }
            rangedRoom.specialEnergy = rangerPlayer.vars[varps.sa_energy]
            magicRoom.specialEnergy = magePlayer.vars[varps.sa_energy]
            if (strategy == 2)
                (utilities[0] ?: guideBudget?.takeIf { guideRole == 0 })?.observeRangerBudget(rangedRoom, tick)
            (utilities[1] ?: guideBudget?.takeIf { guideRole == 1 })?.observeMageBudget(magicRoom, tick)
            magicRoom.observeBarrageBook(
                magePlayer.vars[varbits.spellbook],
                utilities[1]?.canPrepareBarrage(mageReady, tick) == true,
            )
            magicRoom.observeSouthElevenSwap(utilities[1]?.canPrepareBarrage(mageReady, tick) == true)
            rangedRoom.obstructed.clear()
            magicRoom.obstructed.clear()
            magicRoom.dinhObstructed.clear()
            for (npc in live) {
                val point = tile(npc.coords)
                val id = npc.visType.id - 8342
                val lane =
                    when {
                        point.x == 3281 -> 0
                        point.x in 3309..3310 -> 2
                        point.y == 4233 -> 1
                        else -> 3
                    }
                val slot =
                    if (lane == 1) {
                        if (point.x == 3295) 'W' else 'E'
                    } else if (lane != 3) {
                        if (point.y == 4249) 'N' else 'S'
                    } else 0.toChar()
                if (!rangedCrabs.containsKey(npc)) {
                    val key = ++serial
                    rangedCrabs[npc] =
                        RangerStrategy.Crab(
                            key,
                            npc.slotId,
                            tick,
                            wave,
                            RangerStrategy.Lane.values()[lane],
                            slot,
                            id % 6 >= 3,
                            RangerStrategy.Style.values()[id % 3],
                            point,
                        )
                    magicCrabs[npc] =
                        MageStrategy.Crab(
                            key,
                            npc.slotId,
                            tick,
                            wave,
                            MageStrategy.Lane.values()[lane],
                            slot,
                            id % 6 >= 3,
                            MageStrategy.Style.values()[id % 3],
                            point,
                        )
                }
                val impacts = if (queuedDamageForecastEnabled) queuedHits(npc) else null
                val pendingDamage = if (queuedDamageForecastEnabled) impacts?.totals?.sum() ?: 0 else -1
                if (traceEnabled && queuedDamageForecastEnabled)
                    println(
                        "NYLO_FORECAST\t$tick\t${rangedCrabs.getValue(npc).key}\t${npc.hitpoints}\t$pendingDamage"
                    )
                // The body leaves the observed room one cycle after its death animation delay ends.
                val removalAt =
                    if (npc.hitpoints <= 0 && npc.deathState?.animationStarted == true)
                        tick + (npc.delay - deps.clock.cycle).coerceAtLeast(0) + 1
                    else -1
                if (traceEnabled && npc.size == 2 && removalAt >= 0 && wave in 1..19)
                    println("NYLO_SPLIT_CLOCK\t$tick\t${rangedCrabs.getValue(npc).key}\t$removalAt")
                rangedCrabs.getValue(npc).also {
                    it.observePosition(point)
                    it.style = RangerStrategy.Style.values()[id % 3]
                    it.nulled = deps.behaviour.isNulled(npc, rangerPlayer)
                    it.partnerNulled = deps.behaviour.isNulled(npc, magePlayer)
                    it.hp = npc.hitpoints
                    it.pendingDamage = pendingDamage
                    it.observeIncoming(impacts?.totals, impacts?.lastPositive)
                    if (removalAt >= 0) it.observeRemovalAt(removalAt)
                    it.dying = npc.hitpoints <= 0 || queues.death in npc.queueList
                    if (
                        !deps.rays.hasLineOfSight(
                            rangerPlayer.coords,
                            npc.coords,
                            destWidth = npc.size,
                            destLength = npc.size,
                        )
                    )
                        rangedRoom.obstructed.add(it.key)
                }
                magicCrabs.getValue(npc).also {
                    it.observePosition(point)
                    it.style = MageStrategy.Style.values()[id % 3]
                    it.nulled = deps.behaviour.isNulled(npc, magePlayer)
                    it.partnerNulled = deps.behaviour.isNulled(npc, rangerPlayer)
                    it.hp = npc.hitpoints
                    it.pendingDamage = pendingDamage
                    it.observeIncoming(impacts?.totals, impacts?.lastPositive)
                    if (removalAt >= 0) it.observeRemovalAt(removalAt)
                    it.fighting = id >= 6
                    it.dying = npc.hitpoints <= 0 || queues.death in npc.queueList
                    if (
                        !deps.rays.hasLineOfSight(
                            magePlayer.coords,
                            npc.coords,
                            destWidth = npc.size,
                            destLength = npc.size,
                        )
                    )
                        magicRoom.obstructed.add(it.key)
                    // Dinh's secondary search casts to the south-west square of a big.
                    if (it.big && wave >= 21 && !deps.rays.hasLineOfSight(magePlayer.coords, npc.coords))
                        magicRoom.dinhObstructed.add(it.key)
                }
            }
            // Identity maps must not make equal-score decisions depend on JVM identity hashes.
            rangedRoom.crabs.clear()
            rangedRoom.crabs.addAll(rangedCrabs.values.sortedBy { it.key })
            magicRoom.crabs.clear()
            magicRoom.crabs.addAll(magicCrabs.values.sortedBy { it.key })
            val ready = booleanArrayOf(tick >= rangedRoom.ready, tick >= magicRoom.ready)
            // Both policies see the completed observation. Only a confirmed native launch
            // can create a partner flight claim, whether the partner is a human or a bot.
            val r = if (0 in controlled || guideRole == 0) ranger.decide(rangedRoom, tick) else null
            val m = if (1 in controlled || guideRole == 1) mage.decide(magicRoom, tick) else null
            if (guideRole != null) {
                guideRanged = r
                guideMagic = m
                guidance = if (r != null) {
                    val crab = ranger.plannedTarget(rangedRoom, r, tick)
                    NylocasGuidance(rangedCrabs.entries.firstOrNull { it.value === crab }?.key,
                        coords(r.tile), rangedRoom.itemId(r.weapon), r.special, false,
                        r.target != null && ready[0] && r.target.key !in rangedRoom.obstructed &&
                            withinOneCycle(r.target.distance(rangedRoom.player), rangedRoom.range(r.weapon)),
                        r.rule ?: r.reason)
                } else if (m != null) {
                    val crab = mage.plannedTarget(magicRoom, m, tick)
                    NylocasGuidance(magicCrabs.entries.firstOrNull { it.value === crab }?.key,
                        coords(m.tile), m.weapon.itemId, m.special, m.weapon == MageStrategy.Weapon.BARRAGE,
                        m.target != null && ready[1] && m.target.key !in magicRoom.obstructed &&
                            withinOneCycle(m.target.distance(magicRoom.player), m.weapon.range),
                        m.rule ?: m.reason)
                } else null
                // Guide controllers only observe. Never reach support, equipment or input code.
                return@with
            }
            val magicCrab = m?.target ?: m?.approach
            val magicSight = magicCrab != null && magicCrab.key !in magicRoom.obstructed
            val mageCanClick = m?.target != null && magicSight &&
                withinOneCycle(m.target.distance(magicRoom.player), m.weapon.range)
            val chargeAfterWestTwelve =
                m?.prepareChargeAfterTwelve() == true && utilities[1]?.canChargeAfterWestTwelve(mageReady, tick) == true
            if (m != null && (chargeAfterWestTwelve || m.moveBeforeSouthElevenSwap() && magicRoom.ready > tick &&
                    utilities[1]?.canPrepareBarrage(mageReady, tick) == true)
            ) {
                // Ground is queued first. The finite native SBS script owns the book,
                // runes and stall; this route can resume on its normal release cycle.
                magePlayer.clearInteractionRoute()
                with(inputs) { magePlayer.moveGameClick(coords(m.tile)) }
                if (traceEnabled) println("NYLO_INPUT\t$tick\t1\t-1\tmove\tfalse\t${m.tile}")
            }
            val magicUtilityBlocked =
                utilities[1]?.step(
                    wave,
                    tick,
                    magicRoom.ready,
                    m?.weapon == MageStrategy.Weapon.BARRAGE,
                    chargeAfterWestTwelve = chargeAfterWestTwelve,
                    prepareOptionalBarrage =
                        mageReady > tick && m?.prepareOptionalBarrage() == true,
                    ordinaryIdle =
                        m != null && m.target == null && m.approach == null && m.reason.startsWith("Clear"),
                ) ?: false
            val rangedUtilityBlocked =
                utilities[0]?.step(
                    wave,
                    tick,
                    rangedRoom.ready,
                    false,
                    ordinaryIdle =
                        r != null && r.target == null && r.approach == null && r.reason == "Reserve next packet",
                ) ?: false
            if (r?.target != null && ready[0]) offensiveStyle[0] = r.weapon.style.ordinal
            if (m?.target != null && ready[1]) offensiveStyle[1] = m.weapon.style.ordinal
            if (r != null && !rangedUtilityBlocked) {
                support(
                    rangerPlayer,
                    0,
                    offensiveStyle[0],
                    deferFood = canDeferWave24Food(r, rangedRoom, ready[0]) ||
                        canDeferSouth30Food(r, rangedRoom, ready[0]),
                    deferFoodReason = if (rangedRoom.wave == 24) r.rule ?: "Named tome special 24" else "South chin flicker 30",
                )
                rangerPlayer.clearInteractionRoute()
                equip(
                    rangerPlayer,
                    0,
                    rangedRoom.itemId(r.weapon),
                    r.weapon.stance,
                    r.weapon.style.ordinal,
                    false,
                )
            }
            if (m != null && !magicUtilityBlocked) {
                support(magePlayer, 1, offensiveStyle[1])
                magePlayer.clearInteractionRoute()
                equip(
                    magePlayer,
                    1,
                    m.weapon.itemId,
                    m.weapon.stance,
                    m.weapon.style.ordinal,
                    m.weapon == MageStrategy.Weapon.BARRAGE,
                )
            }
            rangedPending = null
            magicPending = null
            val rangedCrab = r?.target ?: r?.approach
            val rn = rangedCrabs.entries.firstOrNull { it.value === rangedCrab }?.key
            val mn = magicCrabs.entries.firstOrNull { it.value === magicCrab }?.key
            if (r != null && !rangedUtilityBlocked) {
                val inSight = rangedCrab != null && rangedCrab.key !in rangedRoom.obstructed
                val canClick = r.target != null && inSight &&
                    withinOneCycle(r.target.distance(rangedRoom.player), rangedRoom.range(r.weapon))
                if (queueWaveInput(
                    rangerPlayer, 0, rn, rangedCrab?.key, rangedRoom.range(r.weapon), r.tile, r.special,
                    click = ready[0] && canClick, inSight = inSight,
                    lead = r.approach?.takeIf { r.rule == null && rangedRoom.range(r.weapon) == 1 && !ready[0] }
                        ?.positionAt(tick, rangedRoom.ready + 1),
                    cooldown = rangedRoom.ready - tick,
                )) rangedPending = r
            }
            if (m != null && !magicUtilityBlocked) {
                if (queueWaveInput(
                    magePlayer, 1, mn, magicCrab?.key, m.weapon.range, m.tile, m.special,
                    click = ready[1] && mageCanClick, inSight = magicSight,
                    lead = m.approach?.takeIf { m.rule == null && m.weapon.range == 1 && !ready[1] }
                        ?.positionAt(tick, magicRoom.ready + 1),
                    cooldown = magicRoom.ready - tick,
                )) magicPending = m
            }
            val rangerDelay = rangerPlayer.actionDelay - deps.clock.cycle
            val mageDelay = magePlayer.actionDelay - deps.clock.cycle
            afterCycle {
                releaseAppliedFlights()
                tracedTomeCast?.let { cast ->
                    println("NYLO_TOME\t$tick\t$wave\t${cast.target.key}\t${cast.special}\t${rangedRoom.specialEnergy}\t${rangerPlayer.vars[varps.sa_energy]}\t${deps.tomeBuff.count(rangerPlayer)}\t$storedTomeAttacks")
                }
                if (traceEnabled) {
                    println(
                        "NYLO_PLAYERS\t$tick\t${rangerPlayer.hitpoints},${magePlayer.hitpoints}\t${rangerPlayer.runEnergy},${magePlayer.runEnergy}\t${rangerPlayer.prayerLvl},${magePlayer.prayerLvl}"
                    )
                    for ((role, keys) in
                        listOf(
                            0 to rangedRoom.crabs.filter { it.nulled }.map { it.key },
                            1 to magicRoom.crabs.filter { it.nulled }.map { it.key },
                        )) if (keys.isNotEmpty())
                        println("NYLO_NULL\t$tick\t$role\t${keys.joinToString(",")}")
                    val rangedSnapshot =
                        rangedRoom.crabs.joinToString(";") {
                            listOf(
                                    it.key,
                                    it.wave,
                                    tick - it.born,
                                    it.style,
                                    it.big,
                                    it.hp,
                                    it.point.x,
                                    it.point.y,
                                    it.claimedUntil,
                                    it.ownHitUntil,
                                    it.dying,
                                )
                                .joinToString(",")
                        }
                    val magicSnapshot =
                        magicRoom.crabs.joinToString(";") {
                            listOf(
                                    it.key,
                                    it.wave,
                                    tick - it.born,
                                    it.style,
                                    it.big,
                                    it.hp,
                                    it.point.x,
                                    it.point.y,
                                    it.claimedUntil,
                                    it.ownHitUntil,
                                    it.dying,
                                )
                                .joinToString(",")
                        }
                    if (r != null) println(
                        listOf(
                                "NYLO_TRACE",
                                tick,
                                0,
                                wave,
                                ready[0],
                                attackedThisTick[0],
                                rangedRoom.player,
                                when (rangedRoom.itemId(r.weapon)) {
                                    28688 -> "ASCENSION"
                                    34725 -> "TOME"
                                    else -> r.weapon.name
                                },
                                r.target?.key ?: r.approach?.key ?: -1,
                                r.rule,
                                r.reason,
                                rangedSnapshot,
                            )
                            .joinToString("\t")
                    )
                    if (m != null) println(
                        listOf(
                                "NYLO_TRACE",
                                tick,
                                1,
                                wave,
                                ready[1],
                                attackedThisTick[1],
                                magicRoom.player,
                                m.weapon,
                                m.target?.key ?: m.approach?.key ?: -1,
                                m.rule,
                                m.reason,
                                magicSnapshot,
                            )
                            .joinToString("\t")
                    )
                    println(
                        "NYLO_ENGINE\t$tick\t$rangerDelay,$mageDelay\t${rn?.hitpoints},${mn?.hitpoints}\t${tile(rangerPlayer.coords)},${tile(magePlayer.coords)}"
                    )
                }
                if (r != null && attackedThisTick[0]) nextWeaponAttack[0] = tick + rangedRoom.cooldown(r.weapon)
                if (m != null && attackedThisTick[1]) nextWeaponAttack[1] = tick + m.weapon.cooldown
                val livingAfter =
                    deps.npcs.any {
                        it.visType.id in 8342..8353 &&
                            deps.regions[it.coords]?.uid == region.uid &&
                            it.hitpoints > 0 &&
                            queues.death !in it.queueList
                    }
                combatIdle.observe(livingBefore || livingAfter, attackedThisTick, ready)
            }
        }

    private fun canDeferWave24Food(
        decision: RangerStrategy.Decision,
        room: RangerStrategy.Room,
        ready: Boolean,
    ): Boolean {
        val actionReady = rangerPlayer.actionDelay <= deps.clock.cycle
        if (!room.deferWaveTwentyFourFood(
            decision, ready, actionReady, rangerPlayer.hitpoints, rangerPlayer.prayerLvl, 0, tick,
        )) return false
        // Re-evaluate food on the next cycle; only already-rolled damage before
        // that chance to eat counts toward the existing 55-HP safety floor.
        return room.deferWaveTwentyFourFood(
            decision, ready, actionReady,
            rangerPlayer.hitpoints, rangerPlayer.prayerLvl, queuedDamageWithin(rangerPlayer, 1), tick,
        )
    }

    private fun canDeferSouth30Food(
        decision: RangerStrategy.Decision,
        room: RangerStrategy.Room,
        ready: Boolean,
    ): Boolean {
        val player = rangerPlayer
        val birth = room.spawns[30]
        if (birth < 0 || player.hitpoints !in 55..65 || player.prayerLvl <= 0) return false
        val age = tick - birth
        val target = decision.target
        val legalClick = ready && player.actionDelay <= deps.clock.cycle && target != null &&
            target.key !in room.obstructed && withinOneCycle(target.distance(room.player), room.range(decision.weapon))
        val onRoute = when (age) {
            // A manta after a late west-29 pipe adds its delay to that shot and can cover both flickers.
            in 0..2 -> room.ready <= birth + 3 &&
                room.player.distanceTo(RangerStrategy.tile(3291, 4248)) <= 2 * (3 - age) &&
                (!ready || target == null || tick + room.cooldown(decision.weapon) <= birth + 3)
            3 -> legalClick && decision.rule == "West big 30" && decision.weapon == RangerStrategy.Weapon.PIPE
            4 -> room.player.distanceTo(RangerStrategy.tile(3293, 4249)) <= 2 && room.ready <= birth + 5
            5 -> legalClick && decision.rule == "South chin flicker 30" && decision.weapon == RangerStrategy.Weapon.CHIN
            else -> false
        }
        if (!onRoute || room.crabs.none { it.born == birth && it.lane == RangerStrategy.Lane.SOUTH &&
                !it.big && !it.nulled && !it.dying && it.hp > 0 && it.pendingDamage < it.hp
            }) return false
        // Keep a health margin after already-rolled damage due before the next chance to eat.
        return player.hitpoints - queuedDamageWithin(player, 6 - age) >= 55
    }

    private fun queuedDamageWithin(player: Player, cycles: Int): Int {
        val iterator = player.queueList.iterator() ?: return 0
        var immediateDamage = 0
        try {
            while (iterator.hasNext()) {
                val queued = iterator.next()
                if (queued.remainingCycles <= cycles) immediateDamage += (queued.args as? Hit)?.damage ?: 0
            }
        } finally {
            iterator.cleanUp()
        }
        return immediateDamage
    }

    private fun support(
        player: Player,
        role: Int,
        style: Int,
        bossProtection: Int? = null,
        deferFood: Boolean = false,
        deferFoodReason: String = "South chin flicker 30",
    ) =
        with(inputs) {
            val food = foodSlot(player, role)
            if (food != null && deferFood && traceEnabled) {
                println("NYLO_FOOD_DEFER\t$tick\t$role\t${player.hitpoints}\t$deferFoodReason")
            }
            if (food != null && !deferFood) {
                // Native held-item handling consumes the manta and applies its three-tick
                // bite/attack delay. The controller never replenishes an exhausted supply.
                player.opHeld(food)
                nextEat[role] = tick + 3
            }
            if (PrayerPolicy.restore(player.prayerLvl, 99, 25, tick, nextDrink[role])) {
                val slot =
                    listOf(143, 141, 139, 2434).firstNotNullOfOrNull { id ->
                        player.inv.indices.firstOrNull { player.inv[it]?.id == id }
                    }
                if (slot != null) {
                    player.opHeld(slot)
                    nextDrink[role] = tick + 3
                }
            }
            val offensive = listOf(varbits.piety, varbits.rigour, varbits.augury)
            val protective =
                listOf(
                    varbits.protect_from_melee,
                    varbits.protect_from_missiles,
                    varbits.protect_from_magic,
                )
            var current = protective.indexOfFirst { player.vars[it] == 1 }
            val bigs = IntArray(3)
            val smalls = IntArray(3)
            for ((npc, crab) in rangedCrabs) {
                if (
                    npc.visType.id !in 8348..8353 ||
                        crab.dying ||
                        !npc.faceEntity.isPlayer ||
                        npc.faceEntity.playerSlot != player.slotId
                )
                    continue
                val distance = crab.distance(tile(player.coords))
                val kind = crab.style.ordinal
                if (
                    NylocasFlickers.passiveMelee(
                        crab.wave,
                        crab.lane.ordinal,
                        crab.slot,
                        kind,
                        tick - crab.born,
                    )
                )
                    continue
                if (kind == 0) {
                    if (!deps.bounds.touches(npc.avatar, player.avatar)) continue
                } else if (distance !in 1..2) continue
                if (
                    !deps.rays.hasLineOfSight(
                        npc.coords,
                        player.coords,
                        srcWidth = npc.size,
                        srcLength = npc.size,
                    )
                )
                    continue
                (if (crab.big) bigs else smalls)[kind]++
            }
            current = bossProtection ?: PrayerPolicy.protection(bigs, smalls, current)
            fun activate(prayer: VarBitType) {
                if (player.vars[prayer] == 0 && player.prayerLvl > 0) {
                    val component =
                        deps.prayers.prayerComponents.entries
                            .single { it.value.enabled.id == prayer.id }
                            .key
                    player.ifButton(component)
                }
            }
            if (current >= 0) activate(protective[current])
            activate(offensive[style])
        }

    private fun foodSlot(player: Player, role: Int): Int? =
        if (player.hitpoints in 1..65 && tick >= nextEat[role])
            player.inv.indices.firstOrNull { player.inv[it]?.id == 391 }
        else null

    /** Deliberately simple matching-style boss combat, using the same finite loadout and inputs. */
    private fun stepBoss(boss: Npc) =
        with(inputs) {
            bossTarget = boss
            for (role in controlled) {
                val player = if (role == 0) rangerPlayer else magePlayer
                player.clearInteractionRoute()
                val weapon = bossWeapon(role, boss.visType.id, rangedRoom)
                bossWeapons[role] = weapon
                if (weapon == null || boss.hitpoints <= 0 || queues.death in boss.queueList)
                    continue
                support(player, role, weapon.style, weapon.style)
                equip(player, role, weapon.itemId, weapon.stance, weapon.style, false)
                player.setVarp(varps.sa_attack, 0)
                if (tick >= bossReady[role]) player.opNpc2(boss)
            }
            afterCycle {}
        }

    data class BossWeapon(val itemId: Int, val style: Int, val stance: Int, val cooldown: Int)

    companion object {
        /** Native IDs are melee=8355, magic=8356, ranged=8357; 8354 is unattackable spawning. */
        fun bossWeapon(role: Int, nativeId: Int, rangerKit: RangerStrategy.Room = RangerStrategy.Room()): BossWeapon? =
            when (nativeId) {
                8355 -> if (role == 0) BossWeapon(29084, 0, 1, 4) else BossWeapon(22325, 0, 1, 5)
                8356 -> if (role == 0) {
                    val magic = RangerStrategy.Weapon.EYE
                    BossWeapon(rangerKit.itemId(magic), 2, magic.stance, rangerKit.cooldown(magic))
                } else BossWeapon(31113, 2, 3, 3)
                8357 -> if (role == 0) BossWeapon(20997, 1, 1, 5) else BossWeapon(12926, 1, 1, 2)
                else -> null
            }
    }

    // A running player and an incoming lane nylo can close three tiles in the launch cycle.
    private fun withinOneCycle(distance: Int, range: Int): Boolean = distance <= range + 3

    private fun queueWaveInput(
        player: Player,
        role: Int,
        npc: Npc?,
        key: Int?,
        range: Int,
        stage: Tile,
        special: Boolean,
        click: Boolean,
        inSight: Boolean,
        lead: Tile?,
        cooldown: Int,
    ): Boolean = with(inputs) {
        if (npc != null && click) {
            player.setVarp(varps.sa_attack, if (special) 1 else 0)
            player.opNpc2(npc)
            if (traceEnabled) println("NYLO_INPUT\t$tick\t$role\t$key\tattack\t$inSight\t${tile(npc.coords)}")
            return@with true
        }
        val destination = if (npc == null) coords(stage) else approach(player, npc, range, stage, lead, cooldown)
        player.moveGameClick(destination)
        if (traceEnabled)
            println("NYLO_INPUT\t$tick\t$role\t${key ?: -1}\tmove\t$inSight\t${tile(destination)}")
        false
    }

    private fun approach(player: Player, npc: Npc, range: Int, stage: Tile, lead: Tile?, cooldown: Int): CoordGrid {
        val start = player.coords
        val target = tile(npc.coords)
        val intercept = lead?.takeIf { it != target }
        val leadSteps = if (intercept == null) 0 else 2 * cooldown.coerceIn(0, 3)
        var interceptTile: CoordGrid? = null
        var interceptCost = Int.MAX_VALUE
        fun seesTarget(point: CoordGrid) =
            deps.rays.hasLineOfSight(point, npc.coords, destWidth = npc.size, destLength = npc.size)
        val meleePosition = if (range == 1) PlayerAvatar() else null
        val queue = ArrayDeque<Pair<CoordGrid, Int>>()
        val visited = mutableSetOf(start)
        queue.add(start to 0)
        var destination = coords(stage)
        var bestCost = Int.MAX_VALUE
        while (queue.isNotEmpty()) {
            val (point, steps) = queue.removeFirst()
            if (steps > leadSteps && steps * 100 > bestCost) break
            val normalized = tile(point)
            if (intercept != null && steps <= leadSteps) {
                val dx = maxOf(0, intercept.x - normalized.x, normalized.x - intercept.x - npc.size + 1)
                val dy = maxOf(0, intercept.y - normalized.y, normalized.y - intercept.y - npc.size + 1)
                val cost = steps * 100 + normalized.distanceTo(stage)
                if (dx + dy == 1 && cost < interceptCost &&
                    deps.rays.hasLineOfSight(point, coords(intercept), destWidth = npc.size, destLength = npc.size)
                ) {
                    interceptTile = point
                    interceptCost = cost
                }
            }
            val distance =
                maxOf(
                    target.x - normalized.x,
                    normalized.x - target.x - npc.size + 1,
                    target.y - normalized.y,
                    normalized.y - target.y - npc.size + 1,
                )
            meleePosition?.coords = point
            if (distance in 1..range && seesTarget(point) &&
                (meleePosition == null || deps.bounds.touches(meleePosition, npc.avatar))) {
                val cost = steps * 100 + normalized.distanceTo(stage)
                if (cost < bestCost) {
                    bestCost = cost
                    destination = point
                }
            }
            for (dx in -1..1) for (dy in -1..1) {
                if (dx == 0 && dy == 0) continue
                val next = point.translate(dx, dy)
                val source = tile(next)
                if (source.x !in 3280..3311 || source.y !in 4232..4254 || next in visited) continue
                if (deps.steps.validated(point, next) != next) continue
                visited += next
                queue.add(next to steps + 1)
            }
        }
        if (interceptTile != null) return interceptTile
        if (bestCost != Int.MAX_VALUE || destination in visited && seesTarget(destination)) return destination
        // The lane target can still be outside every reachable firing square. Line up as
        // close to the planned stage as the map permits while it walks toward the room.
        val nearStage = visited.sortedBy { tile(it).distanceTo(stage) }
        return nearStage.firstOrNull(::seesTarget) ?: nearStage.first()
    }

    private fun tile(coords: CoordGrid): Tile =
        deps.regions.normalizeCoords(coords).let { Tile(it.x, it.z, it.level) }

    private fun coords(tile: Tile): CoordGrid = region.normal[CoordGrid(tile.x, tile.y, tile.plane)]

    private fun armor(role: Int, style: Int): IntArray =
        when {
            role == 0 && style != 0 ->
                intArrayOf(11664, 28955, 19547, 13072, 13073, 8842, 31097, objs.lightbearer.id)
            style != 2 ->
                intArrayOf(26382, 21295, 24780, 30753, 30756, 22981, 31097, objs.lightbearer.id)
            else -> intArrayOf(21018, 21295, 12002, 21021, 21024, 31106, 31097, objs.lightbearer.id)
        }

    /** Finite encounter loadout: charge-bearing InvObjs stay in inventory/worn transactions. */
    private fun provision(player: Player, role: Int) {
        val normalHitpoints = player.hitpoints in 1..99
        for (slot in player.inv.indices) player.inv[slot] = null
        for (slot in player.worn.indices) player.worn[slot] = null
        val weapons =
            if (role == 0) RangerStrategy.Weapon.values().map(rangedRoom::itemId)
            else MageStrategy.Weapon.values().map { it.itemId }
        val armorSets = (0..2).flatMap { style -> armor(role, style).asList() }
        val equipment = (armorSets + weapons).distinct()
        var slot = 0
        for (id in equipment) {
            player.inv[slot++] =
                when (id) {
                    31113,
                    27275,
                    22325 -> InvObj(id, 1, vars = 10000)
                    11959,
                    11230 -> InvObj(id, 10000)
                    else -> InvObj(id, 1)
                }
        }
        player.inv[slot++] = InvObj(objs.dragon_arrow, 10000)
        if (role == 1)
            for (rune in
                listOf(
                    if (utilitiesEnabled) 4694 else objs.water_rune.id,
                    objs.death_rune.id,
                    objs.blood_rune.id,
                )) {
                player.inv[slot++] = InvObj(rune, 100000)
            }
        repeat(4) { player.inv[slot++] = InvObj(2434, 1) }
        check(slot <= player.inv.size) { "Nylocas loadout exceeds inventory capacity" }
        equipOwned(player, objs.dragon_arrow.id)
        equip(
            player,
            role,
            if (role == 0) 20997 else 31113,
            if (role == 0) 1 else 3,
            if (role == 0) 1 else 2,
            false,
        )
        // Initial equipment frees real inventory slots. Keep the 250 HP benchmark's
        // supplies unchanged; normal-HP partners receive five finite manta rays once.
        if (normalHitpoints) {
            repeat(5) {
                val free = checkNotNull(player.inv.indices.firstOrNull { player.inv[it] == null })
                player.inv[free] = InvObj(391, 1)
            }
        }
        if (utilitiesEnabled) NylocasBotUtilitySupplies.provision(player, role)
    }

    private fun equipOwned(player: Player, id: Int) {
        if (player.worn.any { it?.id == id }) return
        val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == id } ?: return
        deps.equipment.equip(player, slot, player.inv)
    }

    private fun equip(
        player: Player,
        role: Int,
        id: Int,
        stance: Int,
        style: Int,
        barrage: Boolean,
    ) =
        with(inputs) {
            for (item in armor(role, style)) equipOwned(player, item)
            equipOwned(player, id)
            player.setVarp(varps.com_mode, stance)
            player.setVarBit(varbits.autocast_set, if (barrage) 1 else 0)
            if (barrage) player.setVarBit(varbits.autocast_spell, barrageId)
        }
}

// Archived policies only consume the current coordinate.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Crab.observePosition(position: Tile) {
    point = position
}

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Crab.observePosition(position: Tile) {
    point = position
}

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Crab.positionAt(now: Int, at: Int): Tile = point

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Crab.positionAt(now: Int, at: Int): Tile = point

// Older external policy snapshots have no animation clock. Their planners use their own
// first-death estimate. A current policy resolves the observation to its typed Java member.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Crab.observeSplitAt(tick: Int) = Unit

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Crab.observeSplitAt(tick: Int) = Unit

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Crab.observeRemovalAt(tick: Int) {
    if (big) observeSplitAt(tick)
}

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Crab.observeRemovalAt(tick: Int) {
    if (big) observeSplitAt(tick)
}

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Crab.observeIncoming(hits: IntArray?) = Unit

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Crab.observeIncoming(hits: IntArray?) = Unit

// Archived policies can still be replayed with --policy-source. New policies receive both
// observations through their Java member; older mage policies already understood position.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Room.observePartner(position: Tile, ready: Int) = Unit

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Room.observePartner(position: Tile, ready: Int) {
    rangerPosition = position
}

// Archived policies have no optional ordinary spell or preparation request.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Room.observeBarrageBook(book: Int, canPrepare: Boolean) = Unit

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Decision.prepareOptionalBarrage(): Boolean = false

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Room.observePartnerWeapon(itemId: Int) = Unit

// Typed archive fallbacks: an old policy cannot request this preparation.
@Suppress("UNUSED_PARAMETER", "EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Room.observeSouthElevenSwap(canPrepare: Boolean) = Unit
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Decision.moveBeforeSouthElevenSwap(): Boolean = false

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Decision.prepareChargeAfterTwelve(): Boolean = false

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Crab.observeIncoming(totals: IntArray?, lastPositive: IntArray?) =
    observeIncoming(totals)

@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.Crab.observeIncoming(totals: IntArray?, lastPositive: IntArray?) =
    observeIncoming(totals)


// Archived strategy-1 snapshots predate version selection and use their original weapon constants.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Room.configureStrategy(version: Int) = require(version == 1)
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun MageStrategy.Room.configureStrategy(version: Int) = require(version == 1)
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Room.observeTomeCharges(count: Int) = Unit
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Room.itemId(weapon: RangerStrategy.Weapon) = weapon.itemId
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Room.range(weapon: RangerStrategy.Weapon) = weapon.range
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
private fun RangerStrategy.Room.cooldown(weapon: RangerStrategy.Weapon) = weapon.cooldown

// Archived policies have no separate read-only target for ground-only preparation.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.plannedTarget(room: RangerStrategy.Room, decision: RangerStrategy.Decision, tick: Int) =
    decision.target ?: decision.approach
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun MageStrategy.plannedTarget(room: MageStrategy.Room, decision: MageStrategy.Decision, tick: Int) =
    decision.target ?: decision.approach

// Historical policy snapshots retain their original food timing.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Room.deferWaveTwentyFourFood(
    decision: RangerStrategy.Decision,
    ready: Boolean,
    actionReady: Boolean,
    hp: Int,
    prayer: Int,
    immediateDamage: Int,
    tick: Int,
): Boolean = false
