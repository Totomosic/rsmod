package org.localscape.nylocas.ranger;

import org.localscape.nylocas.ranger.RangerStrategy.Crab;
import org.localscape.nylocas.ranger.RangerStrategy.Decision;
import org.localscape.nylocas.ranger.RangerStrategy.Lane;
import org.localscape.nylocas.ranger.RangerStrategy.Room;
import org.localscape.nylocas.ranger.RangerStrategy.Style;
import org.localscape.nylocas.ranger.RangerStrategy.Weapon;

/** One-cycle food deferral for a ready, named wave24 tome special. */
public final class RangerFoodPolicy
{
    private RangerFoodPolicy() {}

    public static boolean deferWaveTwentyFour(Room room, Decision decision, boolean ready,
        boolean actionReady, int hp, int prayer, int immediateDamage, int tick)
    {
        Crab c = decision.target;
        return room.strategyTwo() && room.wave == 24 && ready && actionReady
            && hp >= 55 && hp <= 65 && prayer > 0 && hp - immediateDamage >= 55
            && decision.special && decision.weapon == Weapon.EYE && room.specialEnergy >= 500
            && ("West tome big 24".equals(decision.rule) || "South tome big 24".equals(decision.rule)
                || "West big magic fallback 24".equals(decision.rule))
            && c != null && c.wave == 24 && c.big && (c.lane == Lane.WEST || c.lane == Lane.SOUTH)
            && c.style == Style.MAGIC && c.hp > 0 && !c.dying && !c.nulled
            && !c.claimed(tick) && !c.awaitingHit(tick) && !room.obstructed.contains(c.key)
            && c.distance(room.player) <= room.range(decision.weapon) + 3;
    }
}
