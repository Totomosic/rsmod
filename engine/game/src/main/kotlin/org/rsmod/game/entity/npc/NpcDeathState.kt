package org.rsmod.game.entity.npc

/** Tracks the standard death sequence separately from unrelated NPC delays and queued hits. */
public class NpcDeathState(public val queuedCycle: Int, public val playerKill: Boolean = false) {
    /** Earliest despawn allowed by this NPC's death handler, including after an extra hit. */
    public var earliestRemovalCycle: Int = queuedCycle
    public var sequenceStarted: Boolean = false
    /** Allows the existing route to finish one step during the pre-animation arrival delay. */
    public var finishingMovement: Boolean = false
    public var animationStarted: Boolean = false
    public var accelerated: Boolean = false
}
