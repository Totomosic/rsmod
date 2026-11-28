package org.rsmod.content.other.nylocas.bots

import org.localscape.nylocas.mage.MageStrategy
import org.localscape.nylocas.ranger.RangerStrategy
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.timers
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.clearInteractionRoute
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.content.skills.magic.utility.death_charge_components
import org.rsmod.content.skills.magic.utility.death_charge_varbits
import org.rsmod.content.skills.magic.utility.death_charge_varps
import org.rsmod.content.skills.magic.utility.spellbook_swap_components
import org.rsmod.content.skills.magic.utility.thrall_components
import org.rsmod.content.skills.magic.utility.thrall_varbits
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos

/** Native utility inputs only: spell scripts own books, runes, stalls, summons and energy. */
class NylocasBotUtilities(
    private val inputs: NylocasBotInputs,
    private val clock: MapClock,
    private val player: Player,
    private val role: Int,
    private val extraDinh25Enabled: Boolean = false,
    private val deferMageThrallRenewal: Boolean = false,
) {
    private var pendingBook = -1
    private var swapRequested = 0
    private var nextClick = 0
    private var prepared = false
    private var sawDeathCharge = false
    private var after22Dinh = false
    private var lastAttackCooldown = 0
    private var lastAttackCycle = Int.MIN_VALUE
    private var pendingWest12 = false
    private var completedWest12 = false
    private var west12Cycle = Int.MIN_VALUE
    private val trace = java.lang.Boolean.getBoolean("nylo.trace")

    fun confirmedAttack(cooldown: Int) {
        lastAttackCooldown = cooldown
        lastAttackCycle = clock.cycle
    }

    /** The three-tick spell stall fits before the next attack after a confirmed five-tick swing. */
    fun canPrepareBarrage(readyAt: Int, tick: Int): Boolean =
        role == 1 && prepared && !pendingWest12 && lastAttackCooldown == 5 &&
            clock.cycle - lastAttackCycle == 1 && readyAt - tick == 4 &&
            pendingBook == -1 && clock.cycle >= nextClick && book() == 2 &&
            player.hitpoints >= 40 && !deathChargeReady()

    fun canChargeAfterWestTwelve(readyAt: Int, tick: Int): Boolean =
        role == 1 && prepared && completedWest12 && lastAttackCycle == west12Cycle &&
            clock.cycle - west12Cycle == 1 && readyAt - tick == 4 && pendingBook == -1 &&
            clock.cycle >= nextClick && book() == 2 && player.hitpoints >= 40 && deathChargeReady()

    /** Actual server attack feedback, rather than a requested or predicted special. */
    fun confirmedMageAttack(rule: String?) {
        if (role == 1 && rule == "12 east scythe") pendingWest12 = true
        if (role == 1 && rule == "12 west Dinh") {
            pendingWest12 = false
            completedWest12 = true
            west12Cycle = clock.cycle
        }
        if (extraDinh25Enabled && role == 1 && rule == "22 south Dinh") after22Dinh = true
    }

    /** Snapshot only; spell scripts and the regeneration timer remain authoritative. */
    fun observeMageBudget(room: MageStrategy.Room, tick: Int) {
        room.extraDinh25Enabled = extraDinh25Enabled
        room.deathChargeStacks = player.vars[death_charge_varps.stacks]
        room.deathChargeExpiry =
            maxOf(0, tick + player.vars[death_charge_varps.expiry] - clock.cycle)
        room.specialRegenAt = specialRegenTick(tick)
        room.specialRegenInterval = specialRegenInterval()
    }

    fun observeRangerBudget(room: RangerStrategy.Room, tick: Int) =
        room.observeSpecialRegen(specialRegenTick(tick), specialRegenInterval())

    private fun specialRegenTick(tick: Int): Int {
        val next = specialRegenClock()
        return if (next >= 0) tick + next - clock.cycle else -1
    }

    private fun specialRegenInterval(): Int =
        if (player.worn[Wearpos.Ring.slot].isType(objs.lightbearer)) 25 else 50

    /** Pay the native Spellbook Swap stall before crossing the entrance. */
    fun prepareEntry(): Boolean {
        if (waitingForSwap()) return false
        if (book() == 3) return true
        if (clock.cycle >= nextClick && book() == 2) swap(3)
        return false
    }

    /** Initial summon after arena entry; the cast can share a cycle with movement. */
    fun prepare(): Boolean {
        if (player.vars[thrall_varbits.active] == 1 && book() == 2) {
            prepared = true
            return true
        }
        if (waitingForSwap()) return false
        if (clock.cycle < nextClick) return false
        when (book()) {
            2 -> swap(3)
            3 -> summon()
        }
        return false
    }

    /** True means an actual SBS stall or required ancient book must finish before combat input. */
    fun step(
        wave: Int,
        tick: Int,
        readyAt: Int,
        wantsBarrage: Boolean,
        ordinaryIdle: Boolean = false,
        prepareOptionalBarrage: Boolean = false,
        chargeAfterWestTwelve: Boolean = false,
    ): Boolean {
        if (trace)
            println(
                listOf(
                        "NYLO_UTILITY_STATE",
                        clock.cycle,
                        tick,
                        role,
                        wave,
                        book(),
                        player.vars[varps.sa_energy],
                        player.vars[death_charge_varps.expiry],
                        player.vars[death_charge_varps.stacks],
                        player.vars[death_charge_varbits.cooldown],
                        player.vars[thrall_varbits.active],
                        player.vars[thrall_varbits.cooldown],
                        specialRegenClock(),
                    )
                    .joinToString("\t")
            )
        if (waitingForSwap()) return true
        if (clock.cycle < nextClick) return false
        if (player.vars[death_charge_varbits.cooldown] == 1) sawDeathCharge = true
        if (!prepared && player.vars[thrall_varbits.active] == 1) prepared = true
        // The queued initial summon returns us to Lunar during input processing. Keep normal
        // movement/attacks available this cycle without requesting another utility first.
        if (!prepared) return false

        // The east scythe and west Dinh are one packet, even if wave 13
        // spawns between them. Its travel/cooldown must remain available.
        if (role == 1 && pendingWest12 && wave <= 13) return false

        if (chargeAfterWestTwelve && wave in 12..14 && canChargeAfterWestTwelve(readyAt, tick)) return swap(3)

        if (prepareOptionalBarrage && wave in 24..31 && canPrepareBarrage(readyAt, tick))
            return swap(1)

        // A barrage must use the book obtained by the normal Lunar spell, never a varbit rewrite.
        if (wantsBarrage && book() != 1) {
            if (book() == 2) swap(1)
            else if (book() == 3) {
                if (deathChargeReady()) deathCharge()
            }
            return true
        }
        if (book() == 3 && deathChargeReady()) {
            deathCharge()
            return false // Death Charge preserves normal attack cooldown and interaction.
        }
        if (book() != 2 || player.hitpoints < 40) return false
        // Food can extend the native action delay. Only time left on the confirmed
        // weapon cooldown can pay for an optional spellbook swap.
        val attackTicksLeft =
            if (lastAttackCooldown == 5) minOf(readyAt - tick, lastAttackCycle + 5 - clock.cycle)
            else 0

        // The west-12 Dinh needs its running ticks to reach West14 or South13.
        // The next five-tick swing can prepare Ancients for the west-21 barrage.
        if (role == 1 && lastAttackCycle == west12Cycle && wave in 12..16) return false
        if (
            role == 1 &&
                prepared &&
                wave in 12..19 &&
                (completedWest12 || wave >= 14) &&
                lastAttackCooldown == 5 &&
                attackTicksLeft == 4
        )
            return swap(1)

        // Jordan: only use a confirmed five-tick attack to cover SBS, never an idle
        // frame, Eye, pipe or sulphur cooldown. Expired thralls do not request swaps.
        // Named packet travel
        // intervals remain untouched; conservative phase exclusions can be refined separately.
        val canSwap =
            lastAttackCooldown == 5 &&
                attackTicksLeft >= 3 &&
                // A five-tick mage attack leaves room for its first running step
                // before the normal three-tick swap. Urgent requested barrages
                // have their own earlier branch above this optional preparation.
                !(role == 1 && attackTicksLeft > 3) &&
                !(role == 1 &&
                    (wave in setOf(10, 11, 12, 20, 21, 28, 29, 30, 31) ||
                        wave == 22 && !after22Dinh)) &&
                // Travel after the south-7 bow sets up the east-6 claw.
                !(role == 0 && wave in setOf(7, 8, 10, 20, 21, 23, 24, 28, 29, 30, 31))
        if (!canSwap) return false
        // Recorded extra-spec rooms pre-stage Arceuus after the confirmed 22 special,
        // while Death Charge is still cooling down. Casting still waits for its native gate.
        if (after22Dinh && wave in 22..25) return swap(3)
        if (deathChargeReady()) return swap(3)
        if (role == 1 && prepared && (wave < 11 || wave in 13..19 && sawDeathCharge)) {
            return swap(1)
        }
        return false
    }

    private fun deathChargeReady(): Boolean =
        player.vars[death_charge_varbits.cooldown] == 0 && player.vars[varps.sa_energy] <= 700

    private fun deathCharge() {
        with(inputs) { player.ifButton(death_charge_components.cast) }
        nextClick = clock.cycle + 2
        if (trace) println("NYLO_UTILITY\t${clock.cycle}\t$role\tDEATH_CHARGE_REQUEST")
    }

    private fun summon() {
        with(inputs) {
            player.ifButton(if (role == 1) thrall_components.ghost else thrall_components.skeleton)
        }
        nextClick = clock.cycle + 2
        if (trace) println("NYLO_UTILITY\t${clock.cycle}\t$role\tTHRALL_REQUEST")
    }

    private fun swap(destination: Int): Boolean {
        if (book() != 2) return false
        // A previous ground click resumes when the native spell stall ends. Clear an old
        // NPC interaction so it cannot produce an unplanned attack on that first free tick.
        if (player.interaction != null) player.clearInteractionRoute()
        with(inputs) {
            player.ifButton(
                spellbook_swap_components.cast,
                if (destination == 1) IfButtonOp.Op3 else IfButtonOp.Op4,
            )
        }
        pendingBook = destination
        swapRequested = clock.cycle
        nextClick = clock.cycle + 3
        if (trace) println("NYLO_UTILITY\t${clock.cycle}\t$role\tSWAP_REQUEST\t$destination")
        return true
    }

    private fun waitingForSwap(): Boolean {
        if (pendingBook == -1) return false
        if (book() == pendingBook || clock.cycle >= swapRequested + 8) {
            pendingBook = -1
            return false
        }
        return true
    }

    @OptIn(org.rsmod.annotations.InternalApi::class)
    private fun specialRegenClock(): Int =
        player.softTimerMap[timers.spec_regen.id.toShort()]?.let {
            player.softTimerMap.extractExpiry(it)
        } ?: -1

    private fun book(): Int = player.vars[varbits.spellbook]
}

// Older policy snapshots can replay their original special-attack decisions.
@Suppress("EXTENSION_SHADOWED_BY_MEMBER", "UNUSED_PARAMETER")
private fun RangerStrategy.Room.observeSpecialRegen(next: Int, interval: Int) = Unit
