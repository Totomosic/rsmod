package org.localscape.nylocas.ranger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.localscape.nylocas.AttackTiming;
import org.localscape.nylocas.RoomPlanner;
import org.localscape.nylocas.Tile;
import org.localscape.nylocas.ranger.RangerStrategy.Candidate;
import org.localscape.nylocas.ranger.RangerStrategy.Crab;
import org.localscape.nylocas.ranger.RangerStrategy.Decision;
import org.localscape.nylocas.ranger.RangerStrategy.Lane;
import org.localscape.nylocas.ranger.RangerStrategy.Reservation;
import org.localscape.nylocas.ranger.RangerStrategy.Room;
import org.localscape.nylocas.ranger.RangerStrategy.Rule;
import org.localscape.nylocas.ranger.RangerStrategy.Style;
import org.localscape.nylocas.ranger.RangerStrategy.Weapon;

import static org.localscape.nylocas.AttackTiming.attackTile;
import static org.localscape.nylocas.AttackTiming.distance;

/** Decomposes the early rotation into legal opening, parent-service, cap-clearance and support actions. */
final class RangerPreCapPlanner
{
	private static final Tile EAST15_STAGE = RangerStrategy.tile(3300, 4249);
	private final RangerStrategy strategy;
	private final Map<Integer, Integer> dyingSince = new HashMap<>();
	private int readyFreshWaitTicks, lastFreshWaitTick = -1;
	private int earlyGreenShots;

	void reset() { dyingSince.clear(); earlyGreenShots = 0; confirmedAttack(); }
	void confirmedAttack() { readyFreshWaitTicks = 0; lastFreshWaitTick = -1; }
	void confirmedAttack(Decision decision)
	{
		confirmedAttack();
		if ("Split green before East 8".equals(decision.rule)) earlyGreenShots++;
	}

	RangerPreCapPlanner(RangerStrategy strategy) { this.strategy = strategy; }

	Decision decide(Room room, int tick, Reservation reservation)
	{
		observeDyingParents(room, tick);
		Decision east = eastSevenAndNine(room, tick);
		if (east != null) return east;
		List<Candidate> choices = attacks(room, tick, reservation);
		List<Candidate> clearances = readyClearances(room, tick, choices);
		List<Candidate> arrivingEast15 = room.wave >= 15 && room.wave <= 17
			? choices.stream().filter(c -> c.at == tick + 1 && !c.decision.target.big
				&& c.decision.target.wave == 15 && c.decision.target.lane == Lane.EAST
				&& strategy.east15SmallDeadline(c.decision.target, room, c.at) != Integer.MAX_VALUE)
				.collect(Collectors.toList()) : new ArrayList<>();
		boolean freshWait = !choices.isEmpty() && decomposeTasks(choices, room, tick);
		Candidate planned = strategy.plan(room, tick, reservation, choices);
		Candidate first = compareArrivingEast15(room, tick, reservation, planned, arrivingEast15);
		first = compareReadyClearance(room, tick, reservation, first, clearances);
		Decision southChain = southSixSevenChain(room, tick, reservation, first);
		if (southChain != null) return southChain;
		Decision southSixteen = southSixteenCooldownStage(room, tick, reservation, first);
		if (southSixteen != null) return southSixteen;
		Decision southSix = southSixCooldownStage(room, tick, reservation, first);
		if (southSix != null) return southSix;
		Decision westThirteen = westThirteenCooldownStage(room, tick, reservation, first);
		if (westThirteen != null) return westThirteen;
		Decision northTwelve = northTwelveCooldownStage(room, tick, reservation, first);
		if (northTwelve != null) return northTwelve;
		Decision westNineteen = westNineteenCooldownRay(room, tick, first);
		if (westNineteen != null) return westNineteen;
		Decision localMelee = transitionMeleeStage(room, tick, reservation, first);
		if (localMelee != null) return localMelee;
		if (first != null)
		{
			Decision naturalStage = idleNaturalSouthChildren(room, tick, reservation, first);
			if (naturalStage != null) return naturalStage;
		}
		if (first == null)
		{
			Decision westTenStage = alignWestTenChin(room, tick, reservation, null);
			if (westTenStage != null) return westTenStage;
			Decision eastStage = east15CooldownStage(room, tick, reservation, null);
			if (eastStage != null) return eastStage;
			Decision naturalStage = idleNaturalSouthChildren(room, tick, reservation, null);
			if (naturalStage != null) return naturalStage;
			Decision freshStage = prepareOpportunity(room, tick, reservation, null);
			return freshStage != null ? freshStage : RangerStrategy.staging(room, reservation, "No useful pre-cap attack");
		}
		Decision westTenStage = alignWestTenChin(room, tick, reservation, first);
		if (westTenStage != null) return westTenStage;
		Decision eastStage = east15CooldownStage(room, tick, reservation, first);
		if (eastStage != null) return eastStage;
		Decision freshStage = prepareOpportunity(room, tick, reservation, first);
		if (freshStage != null) return freshStage;
		if ((freshWait || first != planned) && tick >= room.ready && first.at > tick) spendFreshWait(tick);
		Decision action = first.decision;
		Decision decision = new Decision(first.at <= tick && !room.obstructed.contains(action.target.key) ? action.target : null, action.weapon,
			first.position, action.special, action.rule, action.reason + " #" + action.target.index + " @" + first.at);
		if (decision.target == null) decision.approach = action.target;
		if (decision.target == null && tick < room.ready && action.weapon == Weapon.PIPE
			&& west9Parent(action.target) && !strategy.opened(action.target) && room.wave == 9
			&& (action.target.distance(room.player) > room.range(Weapon.PIPE) || room.obstructed.contains(action.target.key)))
		{
			Tile stage = RangerStrategy.tile(3293, 4248);
			int travel = (room.player.distanceTo(stage) + 1) / 2;
			int age = first.at - action.target.born;
			if (travel > 0 && tick + travel <= first.at && age >= 6 && age <= 9)
				return new Decision(null, Weapon.PIPE, stage, false, null, "Use the west ray for West9");
		}
		Tile westStage = coveredWest9CooldownStage(room, tick, first);
		if (decision.target == null && westStage != null)
			return new Decision(null, action.weapon, westStage, false, null, "Stage West9 while covering the next small shot");
		// Spend existing cooldown shortening a visible Eye projectile. Keep the legal
		// next attack and enough movement to return for a reserved packet.
		if (decision.target == null && tick < room.ready && action.weapon == Weapon.EYE
			&& action.rule == null && action.target.lane == Lane.SPLIT && !action.target.big && !room.obstructed.contains(action.target.key)
			&& action.target.distance(room.player) > 3)
		{
			Tile close = attackTile(room.player, action.target.point, false, 2);
			int travel = (room.player.distanceTo(close) + 1) / 2;
			int back = reservation == null ? 0 : (close.distanceTo(reservation.rule.stage) + 1) / 2;
			Rule upcoming = RangerStrategy.rules(room).stream().filter(rule -> rule.wave == room.wave + 1)
				.min(Comparator.comparingInt(rule -> rule.first)).orElse(null);
			int entry = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
			if (entry <= tick) entry += ((tick - entry) / 4 + 1) * 4;
			boolean returnsToLane = upcoming == null || room.spawns[room.wave] < 0
				|| first.at + (close.distanceTo(upcoming.stage) + 1) / 2 <= entry + upcoming.first;
			if (returnsToLane && travel <= room.ready - tick && (reservation == null
				|| first.at + Math.max(room.cooldown(action.weapon), back) <= reservation.due))
				return new Decision(null, action.weapon, close, false, null, "Close during cooldown for Eye");
		}
		return decision;
	}

	private Decision eastSevenAndNine(Room room, int tick)
	{
		if (room.strategyTwo() || room.wave < 7 || room.wave > 9 || room.spawns[7] < 0) return null;
		int launch = Math.max(room.ready, tick);
		int eight = room.spawns[8] >= 0 ? room.spawns[8] : room.spawns[7] + RangerStrategy.naturalDelayAfter(7);
		for (Crab c : room.crabs)
		{
			if (c.hp <= 0 || c.dying || c.awaitingHit(tick)) continue;
			if (c.big && (c.wave == 7 && c.lane == Lane.SOUTH || c.wave == 6 && c.lane == Lane.EAST)) return null;
		}
		Decision splitGreen = beforeEastEightGreen(room, tick, launch, eight);
		if (splitGreen != null) return splitGreen;
		if (room.wave <= 8 && launch <= eight)
		{
			for (Crab c : room.crabs)
			{
				if (c.big || c.wave != 7 || c.lane != Lane.EAST || c.nulled || c.dying || c.hp <= 0
					|| c.claimed(tick) || c.awaitingHit(tick) || c.style != Style.MELEE) continue;
				Tile target = c.positionAt(tick, launch + 1);
				Tile contact = meleeTile(room.player, target, false);
				if (contact == null || (room.player.distanceTo(contact) + 1) / 2 > launch - tick + 1) continue;
				if (tick < room.ready)
					return new Decision(null, Weapon.SULPHUR, contact, false, null, "Meet the east 7 small after the claw special");
				if (room.obstructed.contains(c.key) || c.distance(room.player) > 3) continue;
				return new Decision(c, Weapon.SULPHUR, contact, false, "East 7 scratch", "Scratch east 7 before the east 8 shot");
			}
		}
		if (room.wave == 7 && strategy.scratchedEastSeven() && tick < room.ready && launch >= eight)
			return new Decision(null, Weapon.CHIN, RangerStrategy.tile(3301, 4248), false, null, "Move from east 7 to the east 8 ray");
		if (room.wave == 8 && launch <= eight + 4)
		{
			for (Crab c : room.crabs)
			{
				if (c.wave != 8 || c.lane != Lane.EAST || c.big || c.nulled || c.dying || c.hp <= 0
					|| c.claimed(tick) || c.awaitingHit(tick) || c.style != Style.RANGE) continue;
				Tile aperture = RangerStrategy.tile(3301, 4248);
				Tile target = c.positionAt(tick, launch + 1);
				Weapon weapon = distance(aperture, target, false) <= room.range(Weapon.PIPE) ? Weapon.PIPE : Weapon.CHIN;
				if (weapon == Weapon.CHIN && !chinSplashSafe(room, c, tick, launch)) continue;
				if (tick < room.ready)
					return new Decision(null, weapon, aperture, false, null, "Set up east 8 before east 9");
				if (room.obstructed.contains(c.key) || c.distance(room.player) > room.range(weapon) + 2
					|| distance(aperture, target, false) > room.range(weapon)) continue;
				return new Decision(c, weapon, aperture, false, weapon == Weapon.CHIN ? "East chin 8" : null, "Clear the incoming east 8 before the east 9 Eye");
			}
		}
		Decision handoff = eastEightHandoff(room, tick, launch);
		if (handoff != null) return handoff;
		if (room.wave != 9 || room.spawns[9] < 0 || launch > room.spawns[9] + 4) return null;
		for (Crab c : room.crabs)
		{
			if (c.big || c.wave != 9 || c.lane != Lane.EAST || c.style != Style.MAGIC || c.nulled || c.dying
				|| c.hp <= 0 || c.claimed(tick) || c.awaitingHit(tick)) continue;
			Tile target = c.positionAt(tick, launch + 1);
			Tile aperture = RangerStrategy.tile(3300, 4249);
			if (room.player.distanceTo(aperture) > 4 || distance(aperture, target, false) > room.range(Weapon.EYE) + 1) continue;
			if (tick < room.ready)
				return new Decision(null, Weapon.EYE, aperture, false, null, "Keep the east ray for the wave 9 Eye");
			if (room.obstructed.contains(c.key) || c.distance(room.player) > room.range(Weapon.EYE) + 2
				|| distance(room.player, target, false) > room.range(Weapon.EYE) + 1) continue;
			return new Decision(c, Weapon.EYE, aperture, false, "East magic 9", "Eye east 9 before crossing for west 9");
		}
		return null;
	}

	private Decision eastEightHandoff(Room room, int tick, int launch)
	{
		if (room.wave != 9 || room.spawns[9] < 0) return null;
		int nine = room.spawns[9];
		Crab west = room.crabs.stream().filter(c -> c.big && c.wave == 9 && c.lane == Lane.WEST
			&& c.hp > 0 && !c.dying).findFirst().orElse(null);
		if (west != null && strategy.opened(west)) return null;
		Crab green = room.crabs.stream().filter(c -> !c.big && c.wave == 8 && c.lane == Lane.EAST && c.slot == 'S'
			&& c.hp > 0 && !c.dying && !c.nulled && c.pendingDamage >= 0 && !c.awaitingHit(launch)
			&& !c.claimed(launch) && c.style == Style.RANGE && RangerFlickers.matchesNext(c, Style.RANGE, launch))
			.findFirst().orElse(null);
		if (green == null || room.obstructed.contains(green.key)) return null;
		boolean eyeNeeded = room.crabs.stream().anyMatch(c -> !c.big && c.wave == 9 && c.lane == Lane.EAST
			&& c.style == Style.MAGIC && c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(launch));
		Tile eye = RangerStrategy.tile(3300, 4249), westRay = RangerStrategy.tile(3293, 4248);
		Weapon selected = null;
		Tile best = null;
		int bestCost = Integer.MAX_VALUE;
		for (Weapon weapon : new Weapon[] {Weapon.PIPE, Weapon.CHIN})
		{
			if (weapon == Weapon.CHIN && (strategy.opened(green) || launch - green.born > 4
				|| !chinSplashSafe(room, green, tick, launch))) continue;
			Tile target = position(green, tick, launch + 1);
			Tile nearest = attackTile(room.player, target, false, room.range(weapon));
			for (int x = 3293; x <= 3301; x++) for (int y = 4247; y <= 4251; y++)
			{
				Tile stand = RangerStrategy.tile(x, y);
				if (distance(stand, target, false) > room.range(weapon)) continue;
				if (tick < room.ready && room.player.distanceTo(stand) > 2 * (launch - tick)
					|| tick >= room.ready && (!stand.equals(nearest) || room.player.distanceTo(stand) > 2)) continue;
				int firstWest;
				if (eyeNeeded)
				{
					int atEye = launch + Math.max(room.cooldown(weapon), (stand.distanceTo(eye) + 1) / 2);
					if (atEye > nine + 4) continue;
					firstWest = Math.max(nine + 5, atEye + Math.max(room.cooldown(Weapon.EYE),
						Math.max(0, (eye.distanceTo(westRay) + 1) / 2 - 1)));
				}
				else firstWest = Math.max(nine + 5, launch + Math.max(room.cooldown(weapon),
					Math.max(0, (stand.distanceTo(westRay) + 1) / 2 - 1)));
				// Keep the existing two ordinary eight-HP units and projectile buffer for West9.
				if (firstWest + 2 * room.cooldown(Weapon.PIPE) + 2 > nine + 13) continue;
				int cost = firstWest * 100 + x * 3 + Math.abs(y - 4249) * 5 + room.player.distanceTo(stand);
				if (cost < bestCost) { selected = weapon; best = stand; bestCost = cost; }
			}
			if (best != null) break;
		}
		if (best == null) return null;
		if (tick < room.ready)
			return new Decision(null, selected, best, false, null, "Keep the East8 handoff ray @" + launch);
		return new Decision(green, selected, best, false, selected == Weapon.CHIN ? "East chin 8" : null,
			"Service East8 before the West9 crossing");
	}

	private Decision beforeEastEightGreen(Room room, int tick, int launch, int eight)
	{
		if (room.wave > 8 || earlyGreenShots >= 2 || launch > eight + 2
			|| RangerStrategy.rules(room).stream().anyMatch(r -> "East chin 8".equals(r.name) && strategy.completed(r))) return null;
		Tile east = RangerStrategy.tile(3301, 4248);
		Crab best = null;
		Tile firing = null;
		int bestValue = Integer.MIN_VALUE;
		for (Crab c : room.crabs)
		{
			if (c.big || c.lane != Lane.SPLIT || c.hp <= 0 || c.dying || c.nulled || c.pendingDamage < 0
				|| c.claimed(launch) || c.awaitingHit(launch) || launch - c.born >= 44
				|| c.style != Style.RANGE || !RangerFlickers.matchesNext(c, Style.RANGE, launch)) continue;
			Tile target = position(c, tick, launch + 1);
			Tile stand = attackTile(room.player, target, false, room.range(Weapon.PIPE));
			int travel = (room.player.distanceTo(stand) + 1) / 2;
			if (tick + Math.max(0, travel - 1) > launch || distance(stand, target, false) > room.range(Weapon.PIPE)
				|| tick >= room.ready && (room.obstructed.contains(c.key) || c.distance(room.player) > room.range(Weapon.PIPE) + 2)
				|| launch + Math.max(room.cooldown(Weapon.PIPE), (stand.distanceTo(east) + 1) / 2) > eight + 4) continue;
			int value = (c.partnerNulled ? 1000 : 0) - (c.hp - c.pendingDamage) * 30 - (launch - c.born) * 3
				- room.player.distanceTo(stand) * 5;
			if (value > bestValue) { best = c; firing = stand; bestValue = value; }
		}
		if (best == null) return null;
		if (tick < room.ready)
			return new Decision(null, Weapon.PIPE, firing, false, null, "Meet a split green before East8 @" + launch);
		return new Decision(best, Weapon.PIPE, firing, false, "Split green before East 8",
			"Clear a split green before the East8 opening");
	}

	Decision beforeEastSixSplit(Room room, int tick, Decision planned)
	{
		Crab east = planned.target;
		if (room.wave < 7 || room.wave > 8 || east == null || !east.big || east.wave != 6 || east.lane != Lane.EAST
			|| planned.weapon.style != Style.MELEE || strategy.opened(east) || room.spawns[7] < 0
			|| strategy.completedBeforeEastSix()) return planned;
		int nine = (room.spawns[8] >= 0 ? room.spawns[8] : room.spawns[7] + RangerStrategy.naturalDelayAfter(7))
			+ RangerStrategy.naturalDelayAfter(8);
		// Native claw splats can release two children six ticks after the request.
		if (tick + 6 > nine || tick - east.born > 14) return planned;
		int bodies = room.crabs.size() + (room.wave == 7 ? 3 : 0); // One original in each wave-8 lane.
		for (Crab c : room.crabs)
		{
			if (c.big && splitBirth(c, tick) >= tick && splitBirth(c, tick) <= nine) bodies++;
			if (!c.big && c.removalAt >= tick && c.removalAt <= nine) bodies--;
		}
		if (bodies < 13) return planned;
		Crab selected = null;
		Weapon chosen = null;
		double best = Double.NEGATIVE_INFINITY;
		for (Crab c : room.crabs)
		{
			if (c.big || c.hp <= 0 || c.dying || c.nulled || c.pendingDamage < 0 || c.pendingDamage >= c.hp
				|| c.claimed(tick) || room.obstructed.contains(c.key) || RangerStrategy.avoidedOriginalMelee(c)
				|| c.wave == 3 && c.lane == Lane.WEST || tick - c.born >= 44 || RangerStrategy.savedMagePrimary(c, tick)) continue;
			Weapon w = c.style == Style.RANGE ? Weapon.PIPE : c.style == Style.MAGIC ? Weapon.EYE : Weapon.SULPHUR;
			if (!RangerFlickers.matchesNext(c, w.style, tick)) continue;
			Tile point = position(c, tick, tick + 1);
			int range = distance(room.player, point, false);
			if (range > room.range(w) + 2 || w == Weapon.SULPHUR && range > 1
				|| w == Weapon.EYE && room.magePosition != null && c.distance(room.magePosition) <= 2
				|| w == Weapon.SULPHUR && c.point.getX() != room.player.getX() && c.point.getY() != room.player.getY()) continue;
			Tile firing = attackTile(room.player, point, false, room.range(w));
			if ((distance(firing, position(east, tick, tick + room.cooldown(w)), true) + 1) / 2 > room.cooldown(w)) continue;
			double value = (w == Weapon.PIPE ? 8 : w == Weapon.EYE ? 3 : 2)
				- (c.hp - c.pendingDamage) * 0.5 - Math.min(40, tick - c.born) * 0.10;
			if (value > best) { best = value; selected = c; chosen = w; }
		}
		return selected == null ? planned : new Decision(selected, chosen, selected.point, false,
			"Clear before East 6 split", "Clear a small before the East 6 children join the wave-9 check");
	}

	private Decision southSixteenCooldownStage(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave < 15 || room.wave > 17 || tick >= room.ready || next != null && next.at <= tick) return null;
		int birth = room.spawns[16];
		if (birth < 0)
		{
			if (room.spawns[15] < 0) return null;
			birth = room.spawns[15] + RangerStrategy.naturalDelayAfter(15);
			if (birth <= tick) birth += ((tick - birth) / 4 + 1) * 4;
		}
		if (birth > tick + 6 || tick > birth + 6) return null;
		Crab south = room.crabs.stream().filter(c -> !c.big && c.wave == 16 && c.lane == Lane.SOUTH
			&& c.slot == 'W' && c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick)).findFirst().orElse(null);
		if (room.wave >= 16 && south == null) return null;
		// A failed East14 roll keeps its normal next Pipe. Advance only where
		// that same attack remains available; never leave an uncovered parent behind.
		boolean eastParent = room.crabs.stream().anyMatch(c -> c.big && c.wave == 14 && c.lane == Lane.EAST
			&& c.hp > 0 && !c.dying && !c.awaitingHit(tick)
			&& (next == null || next.decision.target != c));
		if (eastParent || next != null && next.decision.weapon != Weapon.PIPE && next.decision.weapon != Weapon.EYE) return null;
		Tile goal = RangerStrategy.tile(3295, 4244);
		Tile best = null;
		int bestDistance = room.player.distanceTo(goal), bestAxes = Integer.MAX_VALUE;
		Tile target = next == null ? null : position(next.decision.target, tick, next.at + 1);
		for (int x = Math.max(3290, room.player.getX() - 2); x <= Math.min(3301, room.player.getX() + 2); x++)
			for (int y = Math.max(4243, room.player.getY() - 2); y <= Math.min(4254, room.player.getY() + 2); y++)
			{
				Tile step = RangerStrategy.tile(x, y);
				int distance = step.distanceTo(goal), axes = Math.abs(x - goal.getX()) + Math.abs(y - goal.getY());
				if (distance > bestDistance || distance == bestDistance && axes >= bestAxes) continue;
				if (next != null && (room.obstructed.contains(next.decision.target.key)
					|| distance(step, target, next.decision.target.big) >= room.range(next.decision.weapon))) continue;
				if (reservation != null && next != null && !reservation.rule.name.equals(next.decision.rule)
					&& next.at + Math.max(room.cooldown(next.decision.weapon), (step.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
				best = step; bestDistance = distance; bestAxes = axes;
			}
		if (best == null || best.equals(room.player) || best.distanceTo(goal) >= room.player.distanceTo(goal)) return null;
		return new Decision(null, next == null ? Weapon.PIPE : next.decision.weapon, best, false,
			next == null ? null : next.decision.rule, "Stage South16 while keeping the next shot"
				+ (next == null ? " @" + birth : "; #" + next.decision.target.index + " @" + next.at));
	}

	private Decision southSixSevenChain(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave < 5 || room.wave > 6 || reservation != null || next == null
			|| next.at != Math.max(tick, room.ready) || next.decision.rule != null
			|| next.decision.weapon != Weapon.EYE && next.decision.weapon != Weapon.SULPHUR) return null;
		Crab ordinary = next.decision.target;
		if (ordinary.big || ordinary.hp < 8 || ordinary.dying || ordinary.nulled || ordinary.partnerNulled
			|| ordinary.pendingDamage != 0 || ordinary.claimed(tick) || ordinary.awaitingHit(tick)
			|| strategy.opened(ordinary)) return null;
		boolean westFive = RangerStrategy.rules(room).stream().anyMatch(r -> "West big 5".equals(r.name) && strategy.completed(r));
		boolean westFour = RangerStrategy.rules(room).stream().anyMatch(r -> "West small 4".equals(r.name) && strategy.completed(r));
		if (!westFive || !westFour || room.crabs.stream().anyMatch(c -> c.big && c.wave == 5 && c.lane == Lane.WEST
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp)) return null;
		int six = room.spawns[6] >= 0 ? room.spawns[6]
			: room.wave == 5 && room.spawns[5] >= 0 ? room.spawns[5] + RangerStrategy.naturalDelayAfter(5) : -1;
		if (six < 0 || room.wave == 5 && six <= tick) return null;
		boolean chinDone = RangerStrategy.rules(room).stream().anyMatch(r -> "South chin 6".equals(r.name) && strategy.completed(r));
		if (chinDone && room.crabs.stream().anyMatch(c -> !c.big && c.wave == 6 && c.lane == Lane.SOUTH
			&& c.slot == 'W' && c.hp > 0 && !c.dying && c.pendingDamage < c.hp)) return null;
		if (!chinDone && room.wave == 6 && room.crabs.stream().noneMatch(c -> !c.big && c.wave == 6
			&& c.lane == Lane.SOUTH && c.slot == 'W' && c.hp > 0 && !c.dying && !c.nulled
			&& c.pendingDamage >= 0 && c.pendingDamage < c.hp && !c.claimed(tick) && !c.awaitingHit(tick))) return null;
		int birth = chinDone ? six + RangerStrategy.naturalDelayAfter(6) : six;
		int last = chinDone ? birth : birth + 1;
		int available = Math.max(tick, room.ready);
		if (chinDone && (room.wave != 6 || birth <= tick) || available > last
			|| available < birth - 2 || next.at + room.cooldown(next.decision.weapon) <= last) return null;
		Tile ray = RangerStrategy.tile(3295, 4243);
		int travel = (room.player.distanceTo(ray) + 1) / 2;
		if (tick + travel > last || tick >= room.ready && (birth - tick > 2 || readyFreshWaitTicks >= 2)) return null;
		if (tick >= room.ready) spendFreshWait(tick);
		return new Decision(null, chinDone ? Weapon.BOW : Weapon.CHIN, ray, false, null,
			"Prepare South6 -> South7 chain @" + birth);
	}

	private Decision southSixCooldownStage(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave < 5 || room.wave > 6 || next != null && next.at <= tick
			|| room.crabs.stream().anyMatch(c -> c.big && c.wave == 5 && c.lane == Lane.WEST
				&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp)) return null;
		int birth = room.spawns[6];
		if (birth < 0)
		{
			if (room.spawns[5] < 0) return null;
			birth = room.spawns[5] + RangerStrategy.naturalDelayAfter(5);
			if (birth <= tick) birth += ((tick - birth) / 4 + 1) * 4;
		}
		if (birth > tick + 5 || tick > birth + 6) return null;
		if (room.wave == 6 && room.crabs.stream().noneMatch(c -> !c.big && c.wave == 6 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying && !c.nulled && !strategy.opened(c) && c.pendingDamage < c.hp)) return null;
		if (next != null && (next.decision.weapon.style == Style.MELEE || room.obstructed.contains(next.decision.target.key))) return null;
		Tile goal = RangerStrategy.tile(3295, 4243);
		int bestDistance = room.player.distanceTo(goal), bestAxes = Integer.MAX_VALUE;
		Tile best = null;
		int movement = next == null ? 2 : 2 * (next.at - tick);
		Tile target = next == null ? null : position(next.decision.target, tick, next.at + 1);
		for (int x = Math.max(3290, room.player.getX() - movement); x <= Math.min(3301, room.player.getX() + movement); x++)
			for (int y = Math.max(4243, room.player.getY() - movement); y <= Math.min(4254, room.player.getY() + movement); y++)
			{
				Tile step = RangerStrategy.tile(x, y);
				int distance = step.distanceTo(goal), axes = Math.abs(x - goal.getX()) + Math.abs(y - goal.getY());
				if (distance > bestDistance || distance == bestDistance && axes >= bestAxes) continue;
				if (next != null && distance(step, target, next.decision.target.big) >= room.range(next.decision.weapon)) continue;
				if (reservation != null && next != null && !reservation.rule.name.equals(next.decision.rule)
					&& next.at + Math.max(room.cooldown(next.decision.weapon), (step.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
				best = step; bestDistance = distance; bestAxes = axes;
			}
		if (best == null || best.equals(room.player) || best.distanceTo(goal) >= room.player.distanceTo(goal)) return null;
		return new Decision(null, next == null ? Weapon.CHIN : next.decision.weapon, best, false,
			next == null ? null : next.decision.rule, "Stage South6 after West5"
				+ (next == null ? " @" + birth : "; keep #" + next.decision.target.index + " @" + next.at));
	}

	private Decision westThirteenCooldownStage(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave != 12 || room.spawns[12] < 0 || room.player.getX() <= 3291
			|| next != null && tick >= room.ready) return null;
		int birth = room.spawns[12] + RangerStrategy.naturalDelayAfter(12);
		if (birth <= tick) birth += ((tick - birth) / 4 + 1) * 4;
		if (birth > tick + 3) return null;
		Tile stage = RangerStrategy.tile(Math.max(3291, room.player.getX() - 2), Math.max(4249, room.player.getY()));
		int travel = (room.player.distanceTo(stage) + 1) / 2;
		if (tick + travel > birth) return null;
		if (next != null)
		{
			Tile target = position(next.decision.target, tick, next.at + 1);
			if (room.obstructed.contains(next.decision.target.key) || tick + travel > next.at
				|| distance(stage, target, next.decision.target.big) >= room.range(next.decision.weapon)) return null;
			if (next.decision.weapon.style == Style.MELEE) return null;
			if (reservation != null && !reservation.rule.name.equals(next.decision.rule)
				&& next.at + Math.max(room.cooldown(next.decision.weapon),
					(stage.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) return null;
		}
		return new Decision(null, next == null ? Weapon.EYE : next.decision.weapon, stage, false,
			next == null ? null : next.decision.rule, "Stage West13 on the northern lane"
				+ (next == null ? " @" + birth : "; keep #" + next.decision.target.index + " @" + next.at));
	}

	private boolean northTwelveSetup(Room room, int tick)
	{
		if (room.wave < 10 || room.wave > 14) return false;
		int birth = room.spawns[12];
		if (birth < 0) return RangerStrategy.rules(room).stream().anyMatch(r -> "South chin 10".equals(r.name) && strategy.completed(r));
		if (tick >= birth + 18 || room.crabs.stream().noneMatch(c -> c.big && c.wave == 12 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying)) return false;
		// This original is reserved for the mage's Dinh. Its observed primary
		// claim also releases the stance after a zero roll, without guessing a cast time.
		return room.crabs.stream().anyMatch(c -> !c.big && c.wave == 12 && c.lane == Lane.WEST && c.slot == 'S'
			&& c.hp > 0 && !c.dying && c.claimedUntil == 0);
	}

	private Decision northTwelveCooldownStage(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (!northTwelveSetup(room, tick) || next != null && tick >= room.ready) return null;
		if (next == null)
			return new Decision(null, Weapon.PIPE, RangerStrategy.tile(room.player.getX(), Math.max(4249, room.player.getY())),
				false, null, "North lane setup for the 12 Dinh");
		Decision action = next.decision;
		Tile target = position(action.target, tick, next.at + 1);
		Tile stage = attackTile(room.player, target, action.target.big, room.range(action.weapon));
		stage = RangerStrategy.tile(stage.getX(), Math.max(4249, stage.getY()));
		int travel = (room.player.distanceTo(stage) + 1) / 2;
		if (travel > next.at - tick || distance(stage, target, action.target.big) > room.range(action.weapon)) return null;
		if (action.weapon.style == Style.MELEE)
		{
			Tile cardinal = meleeTile(stage, target, action.target.big);
			if (cardinal == null || !cardinal.equals(stage)) return null;
		}
		if (reservation != null && !reservation.rule.name.equals(action.rule)
			&& next.at + Math.max(room.cooldown(action.weapon), (stage.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) return null;
		// A ground click keeps the northern row; the nearest-NPC approach can
		// otherwise choose a southern ray even when the planned shot stays reachable.
		return new Decision(null, action.weapon, stage, false, action.rule,
			"North lane setup for the 12 Dinh; " + action.weapon + " #" + action.target.index + " @" + next.at);
	}

	private List<Candidate> readyClearances(Room room, int tick, List<Candidate> choices)
	{
		if (room.wave < 12 || room.wave > 17 || tick < room.ready) return new ArrayList<>();
		boolean sixteenReleased = room.crabs.stream().noneMatch(c -> c.big && c.wave == 14 && c.lane == Lane.EAST
			&& c.hp > 0 && !c.dying && !c.awaitingHit(tick));
		return choices.stream().filter(c -> c.at <= tick && !c.decision.target.big
			&& c.decision.target.pendingDamage >= 0 && tick - c.decision.target.born < 44
			&& (room.wave <= 16 || c.decision.target.wave == 16 && c.decision.weapon == Weapon.PIPE)
			&& (c.decision.target.wave != 16 || sixteenReleased)
			&& (c.decision.weapon == Weapon.PIPE && originalClearanceGreen(c.decision.target)
				|| c.decision.weapon == Weapon.EYE && c.decision.target.partnerNulled
					&& c.decision.target.distance(room.player) <= room.range(Weapon.EYE)))
			.collect(Collectors.toList());
	}

	private static boolean originalClearanceGreen(Crab crab)
	{
		return crab.wave == 13 && (crab.lane == Lane.WEST && crab.slot == 'N' || crab.lane == Lane.SOUTH && crab.slot == 'E')
			|| crab.wave == 14 && crab.lane == Lane.SOUTH && crab.slot == 'W'
			|| crab.wave == 15 && (crab.lane == Lane.WEST || crab.lane == Lane.EAST) && crab.slot == 'S'
			|| crab.wave == 16 && (crab.lane == Lane.SOUTH && crab.slot == 'W'
				|| crab.lane == Lane.EAST && crab.slot == 'S' || crab.lane == Lane.WEST && crab.slot == 'N');
	}

	private Candidate compareReadyClearance(Room room, int tick, Reservation reservation, Candidate first, List<Candidate> clearances)
	{
		if (first == null || first.at > tick || tick < room.ready || clearances.isEmpty()) return first;
		Decision action = first.decision;
		Crab target = action.target;
		if (target.big || target.partnerNulled || action.weapon != Weapon.EYE && action.weapon != Weapon.SULPHUR
			|| action.rule != null && RangerStrategy.rules(room).stream().anyMatch(r -> r.name.equals(action.rule) && r.priority == 0)
			|| target.wave == 11 && target.lane == Lane.SOUTH && target.slot == 'E' && !strategy.opened(target)) return first;
		List<Candidate> alternatives = new ArrayList<>();
		alternatives.add(first);
		for (Candidate candidate : clearances)
		{
			if (candidate.decision.target == target && candidate.decision.weapon == action.weapon) continue;
			if (candidate.decision.weapon == Weapon.PIPE)
			{
				int followup = tick + room.cooldown(Weapon.PIPE);
				if (followup - target.born >= 44 || followup > strategy.east15SmallDeadline(target, room, tick)) continue;
				if (action.weapon == Weapon.EYE)
				{
					if (predictedStyle(target, tick, followup) != Style.MAGIC || predictedStyle(target, tick, followup + 1) != Style.MAGIC) continue;
					Tile eye = attackTile(candidate.position, position(target, tick, followup + 1), false, room.range(Weapon.EYE));
					// Leave a run of margin for the native NPC interaction, while
					// keeping the same blue available on the Pipe's next ready tick.
					if (candidate.position.distanceTo(eye) > 2) continue;
				}
			}
			alternatives.add(candidate);
		}
		// Do not let remembered ordinary-small intent hide a ready two-tick
		// clearance or a nearby blue that the mage can no longer damage.
		return alternatives.size() == 1 ? first : strategy.plan(room, tick, reservation, alternatives);
	}

	private Candidate compareArrivingEast15(Room room, int tick, Reservation reservation, Candidate first, List<Candidate> arriving)
	{
		if (first == null || first.at > tick || tick < room.ready || readyFreshWaitTicks >= 2 || arriving.isEmpty()) return first;
		Decision action = first.decision;
		Crab target = action.target;
		if (target.big || strategy.opened(target) || target.partnerNulled || target.wave >= 15
			|| action.rule != null && RangerStrategy.rules(room).stream().anyMatch(r -> r.name.equals(action.rule) && r.priority == 0)) return first;
		List<Candidate> alternatives = new ArrayList<>(arriving);
		alternatives.add(first);
		// Keep both real launches in the same rollout. A local clearance can beat
		// a one-tick approach when only its death queue fits the next admission.
		return strategy.plan(room, tick, reservation, alternatives);
	}

	private Decision transitionMeleeStage(Room room, int tick, Reservation reservation, Candidate first)
	{
		if (room.wave < 18 || room.wave > 19 || first == null || first.at <= tick
			|| !first.decision.target.big || first.decision.target.wave != 18
			|| room.obstructed.contains(first.decision.target.key)) return null;
		Tile selected = position(first.decision.target, tick, first.at + 1);
		Tile best = null;
		int bestTravel = Integer.MAX_VALUE;
		for (Crab small : room.crabs)
		{
			if (small.big || small.hp <= 0 || small.dying || small.nulled || small.style != Style.MELEE
				|| small.pendingDamage < 0 || small.claimed(tick) || small.awaitingHit(tick)
				|| RangerStrategy.avoidedOriginalMelee(small) || tick - small.born >= 44) continue;
			Tile adjacent = meleeTile(room.player, small.point, false);
			if (adjacent == null || room.player.distanceTo(adjacent) > 6) continue;
			Tile step = RangerStrategy.tile(Math.max(room.player.getX() - 2, Math.min(room.player.getX() + 2, adjacent.getX())),
				Math.max(room.player.getY() - 2, Math.min(room.player.getY() + 2, adjacent.getY())));
			if (step.equals(room.player) || distance(step, selected, true) >= room.range(first.decision.weapon)) continue;
			if (reservation != null && !reservation.rule.name.equals(first.decision.rule)
				&& first.at + Math.max(room.cooldown(first.decision.weapon),
					(step.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
			int travel = step.distanceTo(adjacent);
			if (travel < bestTravel) { best = step; bestTravel = travel; }
		}
		if (best == null) return null;
		return new Decision(null, first.decision.weapon, best, false, first.decision.rule,
			"Stage local melee while keeping the 18 parent #" + first.decision.target.index + " @" + first.at);
	}

	private boolean transitionClawFits(Room room, int tick)
	{
		if (room.wave < 18 || room.wave > 19) return true;
		int shots = 0, deadline = Integer.MAX_VALUE;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.wave != 18 || parent.hp <= 0 || parent.dying || parent.nulled
				|| parent.pendingDamage >= parent.hp || tick >= parent.born + 26) continue;
			shots += Math.max(1, (parent.hp - Math.max(0, parent.pendingDamage) + 7) / 8);
			deadline = Math.min(deadline, parent.born + 26);
		}
		return shots == 0 || tick + room.cooldown(Weapon.SULPHUR) + (shots - 1) * room.cooldown(Weapon.PIPE) + 2 <= deadline;
	}

	private Decision prepareOpportunity(Room room, int tick, Reservation reservation, Candidate first)
	{
		if (reservation != null && (first == null || tick < room.ready)
			|| tick >= room.ready && readyFreshWaitTicks >= 2) return null;
		if (first != null)
		{
			Crab target = first.decision.target;
			// A packet, a parent, a rolled survivor and a NULL rescue keep their work.
			// Ordinary unhit smalls two waves old can yield one ready tick for a birth.
			if (first.decision.rule != null || target.big || strategy.opened(target)
				|| target.partnerNulled || (room.wave - target.wave < 2
				&& !earlyWestFiveSplitBeforeMelee(room, tick, first))) return null;
		}
		int available = Math.max(tick, room.ready);
		Opportunity opportunity = opportunity(room, tick, available);
		if (opportunity == null || first != null && opportunity.due >= available + 2
			&& usefulReadyPipe(first.decision, first.at, room, tick)) return null;
		if (reservation != null && opportunity.due + Math.max(room.cooldown(Weapon.SULPHUR),
			(opportunity.tile.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) return null;
		if (first != null && tick >= room.ready && !preparationPreferred(room, tick, reservation, first, opportunity)) return null;
		if (tick >= room.ready) spendFreshWait(tick);
		return new Decision(null, opportunity.weapon, opportunity.tile, false, null,
			"Prepare finite fresh opportunity @" + opportunity.due + ": " + opportunity.reason);
	}

	private boolean earlyWestFiveSplitBeforeMelee(Room room, int tick, Candidate first)
	{
		if (room.wave < 5 || room.wave > 6 || tick < room.ready
			|| first.decision.weapon != Weapon.SULPHUR || first.decision.target.big) return false;
		return room.crabs.stream().anyMatch(parent -> parent.big && parent.wave == 5 && parent.lane == Lane.WEST
			&& splitBirth(parent, tick) >= tick && splitBirth(parent, tick) <= tick + 2);
	}

	private boolean preparationPreferred(Room room, int tick, Reservation reservation, Candidate first, Opportunity opportunity)
	{
		RoomPlanner<Boolean> planner = RoomPlanner.ranger(room, tick);
		if (reservation != null) planner.reserve(reservation.due, reservation.rule.stage,
			RoomPlanner.Strike.valueOf(reservation.rule.weapon.name()), reservation.rule.wave,
			reservation.rule.lane.ordinal(), reservation.rule.slot, reservation.rule.big, reservation.rule.wave);
		Decision action = first.decision;
		planner.offer(Boolean.FALSE, action.target.key, RoomPlanner.Strike.valueOf(action.weapon.name()),
			first.at, first.position, action.special, first.score / 700.0);
		planner.prepare(Boolean.TRUE, opportunity.due, opportunity.tile, 0);
		return Boolean.TRUE.equals(planner.choose());
	}

	private Decision alignWestTenChin(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave != 9 || reservation == null || reservation.rule.wave != 10
			|| reservation.rule.lane != Lane.WEST || reservation.due <= tick || reservation.due > tick + 3) return null;
		int x = room.player.getX();
		int y = room.player.getY();
		int firingRow = reservation.rule.stage.getY();
		if (x < 3290 || x > 3297 || y == firingRow || Math.abs(y - firingRow) > 2) return null;
		int stepX = Math.min(x, Math.max(reservation.rule.stage.getX(), x - 2));
		Tile step = RangerStrategy.tile(stepX, firingRow);
		if (next != null)
		{
			if (tick >= room.ready) return null;
			Crab target = next.decision.target;
			Tile predicted = position(target, tick, next.at + 1);
			if (room.obstructed.contains(target.key)
				|| distance(step, predicted, target.big) >= room.range(next.decision.weapon)) return null;
		}
		// A far destination runs west along the wrong row first. Finish this
		// short step on the clear row before the West10 pair becomes visible.
		return new Decision(null, next == null ? Weapon.CHIN : next.decision.weapon, step,
			false, null, "Align the West10 chin ray");
	}

	private Decision east15CooldownStage(Room room, int tick, Reservation reservation, Candidate next)
	{
		if (room.wave != 14 || room.spawns[14] < 0 || room.ready <= tick || reservation != null) return null;
		int due = room.spawns[14] + RangerStrategy.naturalDelayAfter(14);
		if (due <= tick) due += ((tick - due) / 4 + 1) * 4;
		if (due > tick + 4 || room.player.getX() >= EAST15_STAGE.getX()) return null;
		if (room.crabs.stream().noneMatch(c -> c.big && c.wave == 14 && c.lane == Lane.EAST
			&& c.hp > 0 && !c.dying && !c.nulled && c.pendingDamage < c.hp)) return null;
		int x = Math.min(EAST15_STAGE.getX(), room.player.getX() + 2);
		int y = Math.max(room.player.getY() - 2, Math.min(room.player.getY() + 2, EAST15_STAGE.getY()));
		Tile step = RangerStrategy.tile(x, y);
		Tile horizontal = RangerStrategy.tile(x, room.player.getY());
		if (next != null && next.at <= due)
		{
			Crab target = next.decision.target;
			Weapon weapon = next.decision.weapon;
			if (room.obstructed.contains(target.key)) return null;
			Tile predicted = position(target, tick, next.at + 1);
			// Keep a whole tile of range for a move that occurs before the selected shot.
			if (distance(step, predicted, target.big) >= room.range(weapon)) step = horizontal;
			if (distance(step, predicted, target.big) >= room.range(weapon)) return null;
		}
		Weapon equip = next != null && next.at < due ? next.decision.weapon : Weapon.EYE;
		return new Decision(null, equip, step, false, null, "Stage east during cooldown for East15");
	}

	private boolean newerUnhitSplitAvailable(List<Candidate> choices, int tick)
	{
		return choices.stream().anyMatch(old -> strategy.committed(old.decision, tick)
			&& !old.decision.target.big && !strategy.opened(old.decision.target)
			&& choices.stream().anyMatch(fresh -> !fresh.decision.target.big && fresh.decision.target.lane == Lane.SPLIT
				&& fresh.decision.target.born > old.decision.target.born
				&& fresh.decision.weapon.style == old.decision.weapon.style && fresh.at <= old.at));
	}

	private Tile coveredWest9CooldownStage(Room room, int tick, Candidate first)
	{
		Crab current = first.decision.target;
		Weapon weapon = first.decision.weapon;
		if (room.wave != 9 || room.spawns[9] < 0 || tick - room.spawns[9] > 6
			|| room.ready <= tick || first.at != room.ready || current.big
			|| weapon != Weapon.PIPE && weapon != Weapon.EYE || current.pendingDamage < 0
			|| current.pendingDamage >= current.hp || room.obstructed.contains(current.key)) return null;
		Crab west = room.crabs.stream().filter(c -> c.wave == 9 && c.lane == Lane.WEST && c.big
			&& c.hp > 0 && !c.dying && !c.nulled && !c.claimed(tick) && !c.awaitingHit(tick)
			&& !strategy.opened(c)).findFirst().orElse(null);
		if (west == null) return null;
		Tile stage = RangerStrategy.tile(Math.max(3292, room.player.getX() - 2),
			Math.max(4247, Math.min(4249, room.player.getY())));
		Tile firingTarget = position(current, tick, first.at + 1);
		if (stage.getX() < room.player.getX() && room.player.distanceTo(stage) <= 2
			&& distance(stage, west.point, true) < distance(room.player, west.point, true)
			&& distance(stage, firingTarget, false) <= room.range(weapon) - 1) return stage;
		// An inward walking small can enter the held ray before the shot is ready.
		// Keep the westward progress instead of approaching its older observed tile.
		if (distance(room.player, current.point, false) > room.range(weapon)
			&& distance(room.player, firingTarget, false) <= room.range(weapon) - 1) return room.player;
		return null;
	}

	private Decision idleNaturalSouthChildren(Room room, int tick, Reservation reservation, Candidate first)
	{
		if (room.wave < 17 || room.wave >= 20) return null;
		boolean heldEighteen = first != null && first.at > tick && first.decision.target.big
			&& first.decision.target.wave == 18;
		if (first != null && !heldEighteen) return null;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.lane != Lane.SOUTH || parent.wave != 12 && parent.wave != 15
				|| parent.hp <= 0 || parent.dying || parent.pendingDamage < 0 || parent.pendingDamage >= parent.hp
				|| parent.point.getX() != 3292 || parent.point.getY() != 4243) continue;
			int birth = parent.born + 55;
			int service = Math.max(birth, room.ready);
			if (birth <= tick || birth > tick + (heldEighteen ? 4 : 2) || service > birth + 2) continue;
			// These two fixed-anchor children appear southwest/northeast. This square touches both.
			Tile stage = RangerStrategy.tile(parent.point.getX(), parent.point.getY() + 1);
			if ((room.player.distanceTo(stage) + 1) / 2 > birth - tick) continue;
			int returnTravel = reservation == null ? 0 : (stage.distanceTo(reservation.rule.stage) + 1) / 2;
			if (heldEighteen && service + Math.max(room.cooldown(Weapon.SULPHUR),
				(stage.distanceTo(first.position) + 1) / 2) > first.at) continue;
			if (reservation != null && service + Math.max(room.cooldown(Weapon.SULPHUR), returnTravel) > reservation.due) continue;
			int nineteen = room.spawns[19] >= 0 ? room.spawns[19]
				: room.wave == 18 && room.spawns[18] >= 0 ? room.spawns[18] + 8
				: room.wave == 17 && room.spawns[17] >= 0 ? room.spawns[17] + 20 : -1;
			if (nineteen >= 0 && tick < nineteen + 3
				&& service + Math.max(room.cooldown(Weapon.SULPHUR), (stage.distanceTo(RangerStrategy.tile(3293, 4248)) + 1) / 2) > nineteen + 3) continue;
			// No ready attack is displaced. A held18 parent retains its launch and the19 return ray.
			return new Decision(null, Weapon.PIPE, stage, false, null, "Prepare natural South" + parent.wave + " children @" + birth);
		}
		return null;
	}

	private Decision westNineteenCooldownRay(Room room, int tick, Candidate first)
	{
		if (room.wave != 19 || tick >= room.ready || first == null || first.at != room.ready
			|| !"West magic big 19".equals(first.decision.rule) || room.spawns[19] < 0
			|| first.at != room.spawns[19] + 3 || !room.obstructed.contains(first.decision.target.key)) return null;
		Tile ray = RangerStrategy.tile(3293, 4248);
		if (room.player.distanceTo(ray) > 2 * (room.ready - tick)) return null;
		return new Decision(null, Weapon.EYE, ray, false, first.decision.rule,
			"Return to the west19 ray during cooldown");
	}

	private static void keepEarliest(List<Candidate> choices)
	{
		int earliest = choices.stream().mapToInt(c -> c.at).min().getAsInt();
		choices.removeIf(c -> c.at != earliest);
	}

	/** A named opening and an overdue assignment constrain the next action. All
	 * legal alternatives for the active task go to the room simulation. */
	private boolean decomposeTasks(List<Candidate> choices, Room room, int tick)
	{
		int opening = choices.stream().mapToInt(c -> openingOrder(c.decision)).min().getAsInt();
		if (opening != Integer.MAX_VALUE) choices.removeIf(c -> openingOrder(c.decision) != opening);
		boolean freshWait = preferFreshWithinTwo(choices, room, tick);
		if (tick >= room.ready) keepEarliest(choices);
		int serviceTick = Math.max(tick, room.ready);
		if (recoverFirstNineteenCheck(room, tick, choices))
			choices.removeIf(c -> !smallBeforeNineteenRetry(room, tick, c));
		else if (choices.stream().anyMatch(c -> capClearanceSmall(c, room)))
			choices.removeIf(c -> !capClearanceSmall(c, room));
		else if (choices.stream().noneMatch(c -> strategy.confirmedFollowup(c.decision, serviceTick))
			&& choices.stream().anyMatch(c -> budgetedWest19Followup(c, room, serviceTick)))
			choices.removeIf(c -> !budgetedWest19Followup(c, room, serviceTick));
		else if (RangerStrategy.wave18Released(room, serviceTick)
			&& choices.stream().anyMatch(c -> c.decision.target.big && c.decision.target.wave == 18))
			choices.removeIf(c -> !c.decision.target.big || c.decision.target.wave != 18);
		int deadline = choices.stream().mapToInt(c -> serviceDeadline(c, room, serviceTick)).min().getAsInt();
		if (deadline != Integer.MAX_VALUE) choices.removeIf(c -> serviceDeadline(c, room, serviceTick) != deadline);
		if (tick < room.ready) keepEarliest(choices);
		RangerStrategy.preferTransitionLane(choices);
		if (choices.stream().anyMatch(c -> strategy.confirmedFollowup(c.decision, tick)))
			choices.removeIf(c -> !strategy.confirmedFollowup(c.decision, tick));
		else
		{
			preferReadyCrossbowOverOrdinaryTome(choices, room, tick);
			if (!newerUnhitSplitAvailable(choices, tick) && choices.stream().anyMatch(c -> strategy.committed(c.decision, tick)))
				choices.removeIf(c -> !strategy.committed(c.decision, tick));
		}
		return freshWait;
	}

	private void preferReadyCrossbowOverOrdinaryTome(List<Candidate> choices, Room room, int tick)
	{
		if (!room.strategyTwo() || room.tomeCharges() > 0 || tick < room.ready) return;
		// Task deadlines and confirmed follow-ups were resolved above. A ready two-tick
		// clearance can precede ordinary uncharged support without abandoning the blue.
		List<Candidate> crossbows = choices.stream().filter(c -> c.at == tick && c.decision.weapon == Weapon.PIPE
			&& !c.decision.target.big && c.decision.target.pendingDamage >= 0
			&& tick - c.decision.target.born < 44 && !room.obstructed.contains(c.decision.target.key)
			&& c.decision.target.distance(room.player) <= room.range(Weapon.PIPE)).collect(Collectors.toList());
		if (crossbows.isEmpty()) return;
		choices.removeIf(c ->
		{
			Decision action = c.decision;
			Crab target = action.target;
			if (action.weapon != Weapon.EYE || action.special || action.rule != null || target.big || target.partnerNulled
				|| strategy.opened(target) || target.hp < 8 || target.pendingDamage != 0
				|| strategy.tomeSpecialAvailable(room, action, tick)) return false;
			int followup = tick + room.cooldown(Weapon.PIPE);
			if (followup - target.born >= 44 || predictedStyle(target, tick, followup) != Style.MAGIC
				|| predictedStyle(target, tick, followup + 1) != Style.MAGIC) return false;
			return crossbows.stream().anyMatch(pipe -> pipe.decision.target.born >= target.born - 2
				&& pipe.position.distanceTo(attackTile(pipe.position, position(target, tick, followup + 1),
					false, room.range(Weapon.EYE))) <= 2);
		});
	}

	/** After a failed wave-19 check, cover a small if known removals still leave the next check full. */
	private boolean recoverFirstNineteenCheck(Room room, int tick, List<Candidate> choices)
	{
		if (room.wave != 19 || room.spawns[19] < 0 || tick < room.ready || room.crabs.size() < 12) return false;
		int first = room.spawns[19] + RangerStrategy.naturalDelayAfter(19);
		if (tick < first || tick >= first + 4
			|| choices.stream().noneMatch(c -> c.at == tick && c.decision.target.big
				&& (c.decision.target.wave == 18 || c.decision.target.wave == 19))
			|| choices.stream().noneMatch(c -> smallBeforeNineteenRetry(room, tick, c))) return false;
		int population = room.crabs.size(), next = first + 4;
		for (Crab c : room.crabs)
		{
			int removal = c.removalAt;
			if (removal < tick && c.hp > 0 && !c.dying)
			{
				if (c.big) removal = splitBirth(c, tick);
				else
				{
					removal = c.born + 52;
					AttackTiming.LethalImpact hit = AttackTiming.lethalImpact(c.hp, c.incomingHits, c.lastPositiveSplat);
					if (hit != null) removal = Math.min(removal, tick + hit.delay + (hit.anotherPositiveSplat ? 1 : 2));
				}
			}
			if (removal >= tick && removal <= next) population += c.big ? 1 : -1;
		}
		return population >= 12;
	}

	private boolean smallBeforeNineteenRetry(Room room, int tick, Candidate shot)
	{
		Crab c = shot.decision.target;
		if (shot.at != tick || c.big || c.lane != Lane.SPLIT || c.hp <= c.pendingDamage || c.pendingDamage < 0
			|| tick - c.born > 40 || shot.decision.rule != null || shot.decision.special || c.nulled) return false;
		Weapon weapon = shot.decision.weapon;
		if (weapon == Weapon.PIPE || weapon == Weapon.CHIN) return c.style == Style.RANGE;
		if (weapon != Weapon.EYE && weapon != Weapon.SULPHUR) return false;
		return c.partnerNulled || room.magePosition == null || room.mageReady > tick + 1
			|| c.distance(room.magePosition) > (weapon == Weapon.EYE ? 3 : 2);
	}

	private boolean preferFreshWithinTwo(List<Candidate> choices, Room room, int tick)
	{
		int earliest = choices.stream().mapToInt(c -> c.at).min().getAsInt();
		if (choices.stream().anyMatch(c -> c.at == earliest && capClearanceSmall(c, room))) return false;
		if (choices.stream().noneMatch(c -> c.at == earliest && ordinaryOldUnhit(c.decision, room))) return false;
		if (choices.stream().anyMatch(c -> c.at == earliest && c.decision.target.wave < room.wave - 1
			&& !ordinaryOldUnhit(c.decision, room))) return false;
		if (choices.stream().anyMatch(c -> c.at <= earliest + 2 && c.decision.target.wave < room.wave - 1
			&& (c.decision.rule != null || c.decision.target.big))) return false;
		List<Candidate> fresh = choices.stream().filter(c -> c.at <= earliest + 2 && c.decision.target.wave >= room.wave - 1)
			.filter(c -> !(c.decision.weapon == Weapon.BOW && c.decision.rule == null && choices.stream().anyMatch(f ->
				f.decision.target.key == c.decision.target.key && f.decision.weapon == Weapon.PIPE && f.decision.rule != null
					&& f.at <= earliest + 2))).collect(Collectors.toList());
		if (fresh.isEmpty()) return false;
		int freshAt = fresh.stream().mapToInt(c -> c.at).min().getAsInt();
		if (freshAt >= earliest + 2 && choices.stream().anyMatch(c -> usefulReadyPipe(c.decision, c.at, room, tick))) return false;
		boolean wait = freshAt > earliest;
		if (wait && tick >= room.ready && readyFreshWaitTicks >= 2) return false;
		choices.retainAll(fresh);
		return wait;
	}

	private static boolean usefulReadyPipe(Decision decision, int at, Room room, int tick)
	{
		Crab crab = decision.target;
		return tick >= room.ready && at <= tick && decision.weapon == Weapon.PIPE
			&& tick - crab.born < 44 && crab.pendingDamage < crab.hp
			&& crab.distance(room.player) <= room.range(Weapon.PIPE) && !room.obstructed.contains(crab.key);
	}

	private boolean ordinaryOldUnhit(Decision decision, Room room)
	{
		Crab c = decision.target;
		return decision.rule == null && !c.big && room.wave - c.wave >= 4 && !strategy.opened(c) && !c.partnerNulled;
	}

	private void spendFreshWait(int tick)
	{
		if (lastFreshWaitTick != tick) { readyFreshWaitTicks++; lastFreshWaitTick = tick; }
	}

	private void observeDyingParents(Room room, int tick)
	{
		dyingSince.keySet().removeIf(key -> room.crabs.stream().noneMatch(c -> c.key == key));
		for (Crab c : room.crabs) if (c.big && c.hp <= 0 && c.dying) dyingSince.putIfAbsent(c.key, tick);
	}

	private static final class Opportunity
	{
		final int due;
		final Weapon weapon;
		final Tile tile;
		final String reason;
		Opportunity(int due, Weapon weapon, Tile tile, String reason)
		{
			this.due = due; this.weapon = weapon; this.tile = tile; this.reason = reason;
		}
	}

	private Opportunity opportunity(Room room, int tick, int available)
	{
		Opportunity best = null;
		if (room.wave > 0 && room.wave < 19 && room.spawns[room.wave] >= 0)
		{
			int spawn = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
			if (spawn <= tick) spawn += ((tick - spawn) / 4 + 1) * 4;
			for (Rule rule : RangerStrategy.rules(room))
			{
				int due = spawn + rule.first;
				if (rule.wave != room.wave + 1 || rule.first > 2 || rule.weapon == Weapon.CHIN && rule.wave != 10
					|| due < available || due > available + 2) continue;
				Tile source = rule.lane == Lane.WEST ? RangerStrategy.tile(3281, rule.slot == 'N' ? 4249 : 4248)
					: rule.lane == Lane.SOUTH ? RangerStrategy.tile(rule.slot == 'E' ? 3296 : 3295, 4233)
					: RangerStrategy.tile(rule.big ? 3309 : 3310, rule.slot == 'N' ? 4249 : 4248);
				Tile target = org.localscape.nylocas.AttackTiming.position(source, rule.lane.ordinal(), 0, rule.first + 1);
				Tile stage = attackTile(room.player, target, rule.big, room.range(rule.weapon));
				int travel = Math.max(0, (room.player.distanceTo(stage) + 1) / 2 - 1);
				if (tick + travel <= due && (best == null || due < best.due))
					best = new Opportunity(due, rule.weapon, stage, rule.name);
			}
		}
		for (Crab parent : room.crabs)
		{
			if (!parent.big) continue;
			int due = splitBirth(parent, tick);
			if (due < available || due > available + 2) continue;
			// Native children occupy the anchor and its northeast diagonal. Either
			// off-diagonal tile touches both, including a possible melee child.
			AttackTiming.LethalImpact impact = AttackTiming.lethalImpact(parent.hp, parent.incomingHits, parent.lastPositiveSplat);
			Tile anchor = parent.hp <= 0 ? parent.point
				: position(parent, tick, impact != null ? tick + impact.delay : due);
			Tile west = RangerStrategy.tile(anchor.getX(), anchor.getY() + 1);
			Tile east = RangerStrategy.tile(anchor.getX() + 1, anchor.getY());
			Tile stage = room.player.distanceTo(west) <= room.player.distanceTo(east) ? west : east;
			stage = RangerStrategy.tile(Math.max(3290, Math.min(3301, stage.getX())),
				Math.max(4243, Math.min(4254, stage.getY())));
			int movement = 2 * (due - tick);
			stage = RangerStrategy.tile(Math.max(room.player.getX() - movement, Math.min(room.player.getX() + movement, stage.getX())),
				Math.max(room.player.getY() - movement, Math.min(room.player.getY() + movement, stage.getY())));
			if (stage.getX() < 3290 || stage.getX() > 3301 || stage.getY() < 4243 || stage.getY() > 4254) continue;
			if (distance(stage, anchor, false) > room.range(Weapon.PIPE)
				|| distance(stage, anchor.dx(1).dy(1), false) > room.range(Weapon.PIPE)) continue;
			int travel = (room.player.distanceTo(stage) + 1) / 2;
			// This is a ground click before birth, so its travel cannot borrow the launch cycle.
			if (tick + travel <= due && (best == null || due < best.due))
				best = new Opportunity(due, Weapon.PIPE, stage, "children of #" + parent.index);
		}
		return best;
	}

	private int splitBirth(Crab parent, int tick)
	{
		if (parent.hp <= 0 && parent.dying)
			return parent.splitAt >= tick ? parent.splitAt
				: dyingSince.containsKey(parent.key) ? dyingSince.get(parent.key) + 7 : -1;
		if (parent.hp > 0 && tick - parent.born >= 52) return parent.born + 55;
		// A rolled total alone has no impact clock. Only the observed impact
		// sequence establishes when lethal damage and the death animation finish.
		AttackTiming.LethalImpact lethal = AttackTiming.lethalImpact(parent.hp, parent.incomingHits, parent.lastPositiveSplat);
		if (lethal == null) return -1;
		Tile impact = position(parent, tick, tick + lethal.delay);
		boolean lane = impact.getX() < 3290 || impact.getX() > 3301 || impact.getY() < 4243;
		return tick + lethal.delay + AttackTiming.removalDelay(true, lane, lethal.anotherPositiveSplat);
	}

	private boolean budgetedWest19Followup(Candidate shot, Room room, int tick)
	{
		if (room.wave != 19 || tick < room.ready || room.spawns[19] < 0
			|| tick < room.spawns[19] + 8 || tick > room.spawns[19] + 14) return false;
		Crab west = shot.decision.target;
		if (shot.at != tick || !west.big || west.wave != 19 || west.lane != Lane.WEST
			|| shot.decision.weapon != Weapon.EYE || !strategy.opened(west)
			|| west.pendingDamage < 0 || west.pendingDamage >= west.hp || west.hp - west.pendingDamage > 8
			|| west.distance(room.player) > room.range(Weapon.EYE) || room.obstructed.contains(west.key)) return false;
		List<Crab> parents = room.crabs.stream().filter(c -> c.big && c.wave == 18 && c.hp > 0 && !c.dying && !c.nulled)
			.collect(Collectors.toList());
		if (parents.stream().anyMatch(c -> c.pendingDamage < 0)) return false;
		parents.removeIf(c -> c.claimed(tick) || c.awaitingHit(tick));
		if (parents.isEmpty() || parents.stream().anyMatch(strategy::opened)) return false;
		int shots = parents.stream().mapToInt(c -> Math.max(1, (c.hp - c.pendingDamage + 7) / 8)).sum();
		int deadline = Math.min(room.spawns[19] + 17, parents.stream().mapToInt(c -> c.born + 26).min().getAsInt());
		// Actual covered18 parents release one supported West19 Eye follow-up, while every
		// remaining18 work unit and the earliest20 West bow still fit. Normal rolls may need recovery.
		return tick + room.cooldown(Weapon.EYE) + (shots - 1) * room.cooldown(Weapon.PIPE) + 2 <= deadline;
	}

	private boolean capClearanceSmall(Candidate shot, Room room)
	{
		Crab small = shot.decision.target;
		if (room.wave != 19 || room.spawns[19] < 0 || room.spawns[18] < 0 || room.crabs.size() < 11
			|| shot.at < room.spawns[19] + 5 || shot.at > room.spawns[19] + 8
			|| small.big || small.born + 49 <= room.spawns[19] + 12
			|| shot.decision.weapon.style == Style.MELEE || small.pendingDamage < 0
			|| small.pendingDamage >= small.hp) return false;
		List<Crab> parents = room.crabs.stream().filter(c -> c.big && c.wave == 18
			&& c.hp > 0 && !c.dying && !c.nulled && !c.claimed(shot.at) && !c.awaitingHit(shot.at))
			.collect(Collectors.toList());
		// Real parent survivor feedback keeps its existing priority. Defer unopened work only.
		if (parents.isEmpty() || parents.stream().anyMatch(strategy::opened)) return false;
		int shots = parents.stream().mapToInt(c -> Math.max(1, (c.hp - Math.max(0, c.pendingDamage) + 7) / 8)).sum();
		int deadline = parents.stream().mapToInt(c -> c.born + 26).min().getAsInt();
		// This is a service budget using the planner's existing eight-HP work estimate,
		// not a promise that a normal roll kills. Keep time for all remaining parents.
		return shot.at + room.cooldown(shot.decision.weapon) + (shots - 1) * room.cooldown(Weapon.PIPE) + 2 <= deadline;
	}

	private int openingOrder(Decision decision)
	{
		Crab target = decision.target;
		if (target.big && target.wave == 5 && target.lane == Lane.WEST && strategy.opened(target)) return 4;
		String[] packets = {"Opening west", "Opening east", "South chin 3", "Opening scratch", "West big 5", "West small 4"};
		if ("South crossbows 3".equals(decision.rule)) return 2;
		for (int i = 0; i < packets.length; i++) if (packets[i].equals(decision.rule)) return i;
		return Integer.MAX_VALUE;
	}

	private int serviceDeadline(Candidate shot, Room room, int tick)
	{
		Crab crab = shot.decision.target;
		int southSix = southSixFirstDeadline(shot, room, tick);
		if (southSix != Integer.MAX_VALUE) return southSix;
		if (crab.big && crab.wave == 10 && crab.lane == Lane.EAST && !strategy.opened(crab)
			&& east10AdmissionClearanceAvailable(room, crab, tick)) return Integer.MAX_VALUE;
		int deadline = strategy.east15SmallDeadline(crab, room, tick);
		return deadline == Integer.MAX_VALUE ? strategy.bigServiceDeadline(crab, room, tick, shot.decision.weapon) : deadline;
	}

	private int southSixFirstDeadline(Candidate shot, Room room, int tick)
	{
		Crab small = shot.decision.target;
		if (small.big || small.wave != 6 || small.lane != Lane.SOUTH || strategy.opened(small)
			|| shot.decision.weapon != Weapon.PIPE && shot.decision.weapon != Weapon.CHIN
			|| shot.at > small.born + 6 || room.wave < 6 || room.wave > 7
			|| RangerStrategy.rules(room).stream().anyMatch(r -> "South bow 7".equals(r.name) && strategy.completed(r))) return Integer.MAX_VALUE;
		int seven = room.spawns[7];
		if (seven < 0)
		{
			seven = small.born + RangerStrategy.naturalDelayAfter(6);
			if (seven <= tick) seven += ((tick - seven) / 4 + 1) * 4;
		}
		int bow = Math.max(seven, shot.at + room.cooldown(shot.decision.weapon));
		return bow <= seven + 4 && bow + room.cooldown(Weapon.BOW) <= small.born + 15 ? small.born + 6 : Integer.MAX_VALUE;
	}

	private boolean east10AdmissionClearanceAvailable(Room room, Crab parent, int tick)
	{
		if (room.wave < 10 || room.wave > 11 || room.spawns[room.wave] < 0) return false;
		int check = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
		if (check <= tick) check += ((tick - check) / 4 + 1) * 4;
		int following = check + RangerStrategy.naturalDelayAfter(room.wave + 1);
		int split = tick + 3 + (RangerStrategy.enteredRoom(parent) ? 6 : 7);
		if (split > following) return false;
		int shots = Math.max(1, (parent.hp - Math.max(0, parent.pendingDamage) + 7) / 8);
		for (Crab small : room.crabs)
		{
			if (small.big || small.hp <= 0 || small.dying || small.nulled || small.pendingDamage < 0
				|| small.claimed(tick) || small.awaitingHit(tick) || tick - small.born >= 44
				|| room.obstructed.contains(small.key)) continue;
			Weapon[] weapons = small.style == Style.RANGE ? new Weapon[] {Weapon.PIPE, Weapon.CHIN}
				: new Weapon[] {small.style == Style.MAGIC ? Weapon.EYE : Weapon.SULPHUR};
			for (Weapon weapon : weapons)
			{
				if (split + room.cooldown(weapon) <= following || tick + room.cooldown(weapon)
					+ (shots - 1) * room.cooldown(Weapon.PIPE) + 3 > parent.born + 26
					|| !RangerFlickers.matchesNext(small, weapon.style, tick)
					|| !allowed(room, small, weapon, tick - small.born)) continue;
				if (weapon == Weapon.CHIN && (!hasChinPair(room, small, tick, tick) || !chinSplashSafe(room, small, tick, tick))) continue;
				Tile target = position(small, tick, tick + 1);
				Tile stage = weapon == Weapon.SULPHUR ? meleeTile(room.player, target, false)
					: attackTile(room.player, target, false, room.range(weapon));
				if (stage != null && room.player.distanceTo(stage) <= 2 && distance(stage, target, false) <= room.range(weapon)) return true;
			}
		}
		return false;
	}

	boolean east14ClearanceAvailable(Room room, Crab parent, int tick)
	{
		int shots = Math.max(1, (parent.hp - Math.max(0, parent.pendingDamage) + 7) / 8);
		for (Crab small : room.crabs)
		{
			if (small.big || small.wave < 12 || small.wave > 15 || small.hp <= 0 || small.dying || small.nulled
				|| small.pendingDamage < 0 || small.claimed(tick) || small.awaitingHit(tick)
				|| tick - small.born >= 44 || room.obstructed.contains(small.key)) continue;
			Weapon weapon = small.style == Style.RANGE ? Weapon.PIPE : small.style == Style.MAGIC ? Weapon.EYE : Weapon.SULPHUR;
			if (small.distance(room.player) > room.range(weapon) || !RangerFlickers.matchesNext(small, weapon.style, tick)
				|| !allowed(room, small, weapon, tick - small.born)) continue;
			// Make room with an actual local shot, leaving normal parent work and a projectile buffer.
			if (tick + room.cooldown(weapon) + shots * room.cooldown(Weapon.PIPE) + 2 <= parent.born + 26) return true;
		}
		return false;
	}

	boolean localEast10Clearance(Crab small, Room room, int tick)
	{
		return !small.big && small.hp > 0 && !small.dying && !small.nulled && !small.claimed(tick)
			&& small.pendingDamage >= 0 && !small.awaitingHit(tick) && tick - small.born < 44
			&& small.style == Style.RANGE && RangerFlickers.matchesNext(small, Style.RANGE, tick)
			&& small.distance(room.player) <= room.range(Weapon.PIPE) && !room.obstructed.contains(small.key);
	}

	boolean east10ClearanceAvailable(Room room, int tick)
	{
		return room.crabs.stream().anyMatch(c -> localEast10Clearance(c, room, tick));
	}

	private boolean east10ChinCoversClearance(Crab parent, Room room, int tick)
	{
		return parent.wave == 10 && parent.lane == Lane.EAST && room.crabs.stream()
			.filter(c -> localEast10Clearance(c, room, tick)).allMatch(c -> c.point.distanceTo(parent.point) <= 1);
	}

	private List<Candidate> attacks(Room room, int now, Reservation reservation)
	{
		List<Candidate> choices = new ArrayList<>();
		boolean clearSouthwest = northTwelveSetup(room, now) && room.crabs.stream().noneMatch(c -> c.big
			&& c.wave == 12 && c.lane == Lane.SOUTH && c.point.getX() == 3292
			&& c.point.getY() >= 4242 && c.point.getY() <= 4244);
		for (Crab crab : room.crabs)
		{
			if (crab.dying || crab.nulled || crab.hp <= 0 || RangerStrategy.avoidedOriginalMelee(crab)
				|| RangerStrategy.optionalWest27(crab)) continue;
			for (Weapon weapon : Weapon.values())
			{
				for (int at = Math.max(now, room.ready); at < now + RoomPlanner.HORIZON; at++)
				{
					int age = at - crab.born;
					if (age < 0 || age >= 49 || crab.claimed(at) || crab.awaitingHit(at)) continue;
					Style style = predictedStyle(crab, now, at);
					if (style != weapon.style || predictedStyle(crab, now, at + 1) != style
						|| !allowed(room, crab, weapon, age)) continue;
					Tile target = position(crab, now, at + 1);
					Tile destination = weapon.style == Style.MELEE ? meleeTile(room.player, target, crab.big)
						: attackTile(room.player, target, crab.big, room.range(weapon));
					if (destination == null) continue;
					int travel = (room.player.distanceTo(destination) + 1) / 2;
					if (distance(destination, target, crab.big) > room.range(weapon) || now + Math.max(0, travel - 1) > at
						|| at == now && room.obstructed.contains(crab.key)) continue;
					Rule rule = rule(room, crab, weapon, age);
					if (yieldOrdinaryMagicToMage(room, crab, weapon, rule, now)) continue;
					if (weapon == Weapon.BOW && rule == null && pipeCanFireAt(room, room.player, target, crab.big, now, at, reservation))
						continue;
					boolean packet = rule != null && rule.wave == 10;
					if (crab.wave == 10 && crab.lane != Lane.SPLIT && !packet
						&& RangerStrategy.rules(room).stream().anyMatch(r -> r.wave == 10 && r.matches(crab)
							&& !strategy.completed(r) && age <= r.last)) continue;
					boolean openingChin = rule != null && "South chin 3".equals(rule.name);
					boolean namedSingleChin = rule != null && ("South chin 6".equals(rule.name) || "East chin 8".equals(rule.name));
					boolean chinPair = weapon == Weapon.CHIN && hasChinPair(room, crab, now, at);
					boolean earlyChin = weapon == Weapon.CHIN && !packet && !openingChin && !chinPair
						&& earlyChinUseful(room, crab, now, at, reservation);
					if (weapon == Weapon.CHIN && !packet && !openingChin
						&& (!namedSingleChin && !chinPair && !earlyChin || !chinSplashSafe(room, crab, now, at))) continue;
					if (namedSingleChin && !chinPair && pipeCanFireAt(room, room.player, target, crab.big, now, at, reservation)) continue;
					if (reservation != null && reservation.rule != rule
						&& at + Math.max(room.cooldown(weapon), (destination.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
					Decision action = new Decision(crab, weapon, destination,
						weapon == Weapon.CLAWS && crab.big && room.specialEnergy >= 500,
						rule == null ? null : rule.name, earlyChin ? "Early chin before the Pipe angle"
							: rule == null ? "Pre-cap clearing" : rule.name);
					// These are role preferences. Predicted damage, splits, occupied slots
					// and admission retries are valued by the shared rollout.
					int score = style == Style.RANGE ? 4700 : style == Style.MAGIC ? 1800 : -2500;
					if (crab.big) score -= 2600;
					if (rule != null) score += rule.priority == 0 ? 5400 : 600;
					if (crab.partnerNulled) score += 2800;
					score += (crab.big ? 16 - crab.hp : 8 - crab.hp) * (crab.big ? 100 : 400) - age * 70;
					if (age >= 44) score -= 6000;
					if (weapon == Weapon.CHIN && !earlyChin) score += 1700;
					if (weapon.style == Style.RANGE && predictedStyle(crab, now, at + room.cooldown(weapon) + 1) != style)
						score += 3100;
					if (clearSouthwest && !crab.big && crab.pendingDamage >= 0 && !room.obstructed.contains(crab.key)
						&& crab.point.getX() >= 3292 && crab.point.getX() <= 3293
						&& crab.point.getY() >= 4242 && crab.point.getY() <= 4245 && at == Math.max(now, room.ready))
					{
						// Prefer a useful shot already due on the southwest pillar's east face.
						// Opening packets, parent service and confirmed follow-ups still constrain it.
						score += 1400;
						action = new Decision(crab, weapon, destination, action.special, action.rule,
							"Clear southwest face for the 12 Dinh: " + action.reason);
					}
					choices.add(new Candidate(action, score, at, destination));
					break;
				}
			}
		}
		return choices;
	}

	private boolean yieldOrdinaryMagicToMage(Room room, Crab crab, Weapon weapon, Rule rule, int now)
	{
		if (!room.strategyTwo() || weapon != Weapon.EYE || room.tomeCharges() > 0 || rule != null
			|| crab.big || crab.partnerNulled || strategy.opened(crab) || room.magePosition == null) return false;
		// Named lane duties remain ours even after a bad roll or a missed packet window.
		if (crab.wave == 6 && crab.lane == Lane.WEST || crab.wave == 7 && crab.lane == Lane.SOUTH
			|| RangerStrategy.rules(room).stream().anyMatch(r -> r.weapon == Weapon.EYE && r.matches(crab))) return false;
		Decision cast = new Decision(crab, weapon, room.player, false, null, "Ordinary magic support");
		if (strategy.tomeSpecialAvailable(room, cast, now)) return false;
		int occupied = room.crabs.size();
		for (Crab parent : room.crabs)
			if (parent.big && splitBirth(parent, now) >= now && splitBirth(parent, now) <= now + 4) occupied++;
		if (occupied > 8) return false; // Leave four cap slots, including imminent children.
		// During the named11 handoff, south magic already owns the mage's cycle;
		// preserve the ranger's other fresh blue rather than assigning both to the mate.
		if (room.wave == 11 && room.crabs.stream().anyMatch(other -> other != crab && !other.big
			&& other.wave == 11 && other.lane == Lane.SOUTH && other.style == Style.MAGIC
			&& other.hp > 0 && !other.dying && !other.partnerNulled && other.pendingDamage < other.hp
			&& !other.awaitingHit(now))) return false;
		int wait = Math.max(0, room.mageReady - now);
		if (wait > 3 || predictedStyle(crab, now, now + wait + 1) != Style.MAGIC) return false;
		Tile target = position(crab, now, now + wait + 1);
		if (distance(room.magePosition, target, false) > room.range(Weapon.EYE) + 2 * wait) return false;
		// A central strip gives an unobstructed ray around all four pillars. Movement
		// toward the blue can fit in the mate's observed cooldown; recheck next tick.
		return room.magePosition.getY() >= 4245 && room.magePosition.getY() <= 4252
			&& target.getY() >= 4245 && target.getY() <= 4252
			|| room.magePosition.getX() >= 3292 && room.magePosition.getX() <= 3299
			&& target.getX() >= 3292 && target.getX() <= 3299;
	}

	private static boolean pipeCanFireAt(Room room, Tile from, Tile target, boolean big, int moveFrom, int at, Reservation reservation)
	{
		Tile destination = attackTile(from, target, big, room.range(Weapon.PIPE));
		int travel = (from.distanceTo(destination) + 1) / 2;
		if (moveFrom + Math.max(0, travel - 1) > at || distance(destination, target, big) > room.range(Weapon.PIPE)) return false;
		return reservation == null || at + Math.max(room.cooldown(Weapon.PIPE),
			(destination.distanceTo(reservation.rule.stage) + 1) / 2) <= reservation.due;
	}

	private boolean allowed(Room room, Crab crab, Weapon weapon, int age)
	{
		if (RangerStrategy.savedMagePrimary(crab, crab.born + age)) return false;
		if (weapon == Weapon.BOW && !crab.big && (crab.wave > 2 || room.wave > 3)) return false;
		if (crab.big)
		{
			// The early opening should be a two-tick Pipe. The last safe bow slot
			// remains available if the west ray still cannot be reached.
			if (west9Parent(crab) && weapon == Weapon.BOW && age < 7 && !strategy.opened(crab)) return false;
			if (crab.wave == 18) return !deferWest18ForCap(room, crab, crab.born + age)
				&& (weapon.style == Style.RANGE || weapon == Weapon.EYE && crab.lane == Lane.WEST
					&& age == 5 && room.wave == 18 && room.crabs.size() + 4 < 12)
				&& weapon != Weapon.CHIN
				&& RangerStrategy.wave18Available(crab, room, crab.born + age);
			if (room.strategyTwo() && crab.wave == 6 && crab.lane == Lane.EAST) return false;
			boolean clawAssignment = crab.wave == 6 && crab.lane == Lane.EAST && age >= 9;
			// The required first charged east6 swing is a weapon swap. Once it
			// lands, or if energy is unavailable, finish with ordinary sulphur.
			boolean chargedClaw = clawAssignment && !strategy.opened(crab) && room.specialEnergy >= 500;
			if (chargedClaw) return weapon == Weapon.CLAWS;
			if (weapon == Weapon.CLAWS) return false;
			// East10 recovery can anchor a useful two-body chin without displacing
			// a named opening or changing the held East14/18 split timing.
			boolean east10Chin = weapon == Weapon.CHIN && crab.wave == 10 && crab.lane == Lane.EAST
				&& age >= 7 && east10ChinCoversClearance(crab, room, crab.born + age);
			return (clawAssignment || east10Chin || strategy.assignedBig(crab, room, age))
				&& (weapon != Weapon.SULPHUR || clawAssignment)
				&& (weapon != Weapon.CHIN || crab.wave == 10 && crab.lane == Lane.EAST && !reservedBigPacket(room, crab, age));
		}
		if (weapon == Weapon.CLAWS) return false;
		if (weapon == Weapon.EYE) return !RangerStrategy.magePacket(crab, crab.born + age)
			&& !strategy.deferMageSmall(crab, room, age);
		// A nearby melee can use an otherwise idle cycle. Cardinal reach is
		// checked separately, including any final approach during this cycle.
		if (weapon == Weapon.SULPHUR) return (crab.distance(room.player) <= 3 || rule(room, crab, weapon, age) != null)
			&& transitionClawFits(room, crab.born + age);
		return true;
	}

	private static Tile meleeTile(Tile from, Tile target, boolean big)
	{
		int size = big ? 2 : 1;
		int x = Math.max(target.getX(), Math.min(from.getX(), target.getX() + size - 1));
		int y = Math.max(target.getY(), Math.min(from.getY(), target.getY() + size - 1));
		Tile[] edges = {RangerStrategy.tile(target.getX() - 1, y), RangerStrategy.tile(target.getX() + size, y),
			RangerStrategy.tile(x, target.getY() - 1), RangerStrategy.tile(x, target.getY() + size)};
		return java.util.Arrays.stream(edges).filter(p -> p.getX() >= 3290 && p.getX() <= 3301
			&& p.getY() >= 4243 && p.getY() <= 4254)
			.min(Comparator.comparingInt(from::distanceTo)).orElse(null);
	}

	private static boolean west9Parent(Crab crab)
	{
		return crab.big && crab.wave == 9 && crab.lane == Lane.WEST;
	}

	private boolean deferWest18ForCap(Room room, Crab crab, int at)
	{
		if (room.wave < 18 || room.wave > 19 || room.spawns[18] < 0 || crab.lane != Lane.WEST
			|| crab.hp != 16 || crab.pendingDamage != 0 || strategy.opened(crab)) return false;
		int earliest20 = room.spawns[18] + 20;
		boolean expiryRisk = room.crabs.stream().anyMatch(c -> c.big && c.wave == 15 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying && c.pendingDamage >= 0 && c.pendingDamage < c.hp
			&& c.born + 55 <= earliest20);
		if (!expiryRisk && !fastTransitionHeadroomRisk(room, at, earliest20)) return false;
		int release = room.spawns[19] >= 0 ? room.spawns[19] + 6 : room.spawns[18] + 14;
		if (at >= release || room.ready > release) return false;
		// A real failed18 admission can require this parent now. Do not turn timing into a cap deadlock.
		if (room.wave == 18 && at >= room.spawns[18] + 8 && room.crabs.size() >= 12) return false;
		List<Crab> parents = room.crabs.stream().filter(c -> c.big && c.wave == 18 && c.hp > 0 && !c.dying)
			.collect(Collectors.toList());
		if (parents.size() != 3 || parents.stream().anyMatch(c -> c.nulled || c.claimed(at)
			|| c.awaitingHit(at) || c.pendingDamage < 0 || strategy.opened(c))) return false;
		int shots = parents.stream().mapToInt(c -> Math.max(1, (c.hp - c.pendingDamage + 7) / 8)).sum();
		int deadline = parents.stream().mapToInt(c -> c.born + 26).min().getAsInt();
		// Six ordinary eight-HP work units still fit from19+6 through the range window.
		// This is a finite work budget, not guaranteed normal-roll damage or a kill promise.
		return release + (shots - 1) * room.cooldown(Weapon.PIPE) + 2 <= deadline;
	}

	private boolean fastTransitionHeadroomRisk(Room room, int tick, int check)
	{
		boolean south15Held = room.crabs.stream().anyMatch(c -> c.big && c.wave == 15 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp && c.born + 55 > check);
		long wave17Parents = room.crabs.stream().filter(c -> c.big && c.wave == 17 && c.lane != Lane.SPLIT
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp).count();
		if (!south15Held || wave17Parents < 3) return false;
		// Four held parents plus the six transition parents leave one spare slot.
		// West18 would consume it by splitting before the first check while an
		// uncovered small, including a child born during18, or a confirmed upcoming
		// older split can still be alive. Wave18 has no original smalls.
		return room.crabs.stream().anyMatch(c -> !c.big && c.wave <= 18 && c.hp > 0 && !c.dying
			&& c.pendingDamage < c.hp && c.born + 52 > check && !c.claimed(tick)
			|| c.big && c.wave < 18 && splitBirth(c, tick) >= tick && splitBirth(c, tick) <= check
			|| c.big && c.wave == 12 && c.lane == Lane.SOUTH && (c.dying
				? c.splitAt >= tick && c.splitAt <= check : c.born + 55 <= check));
	}

	private Rule rule(Room room, Crab crab, Weapon weapon, int age)
	{
		return RangerStrategy.rules(room).stream().filter(r -> !strategy.completed(r) && r.matches(crab)
			&& r.weapon == weapon && age >= r.first && age <= r.last).findFirst().orElse(null);
	}

	private static Style predictedStyle(Crab crab, int now, int at)
	{
		// A differing live color overrides the fixture until the next observation/replan.
		return RangerFlickers.at(crab, now - crab.born) != crab.style ? crab.style : RangerFlickers.at(crab, at - crab.born);
	}

	private static Tile position(Crab crab, int now, int at)
	{
		return crab.positionAt(now, at);
	}

	private boolean reservedBigPacket(Room room, Crab crab, int age)
	{
		return RangerStrategy.rules(room).stream().anyMatch(r -> r.priority == 0 && r.matches(crab)
			&& !strategy.completed(r) && age >= r.first && age <= r.last);
	}

	private boolean earlyChinUseful(Room room, Crab primary, int now, int at, Reservation reservation)
	{
		if (room.wave < 9 || room.wave > 16 || primary.big || at != Math.max(now, room.ready)
			|| at - primary.born >= 44 || room.obstructed.contains(primary.key)) return false;
		// A far chin takes one extra flight tick. Require two saved launch ticks
		// so this is an earlier removal opportunity, not just a more expensive single shot.
		if (pipeCanFireAt(room, room.player, position(primary, now, at + 1), false, now, at, reservation)) return false;
		if (predictedStyle(primary, now, at + 1) == Style.RANGE && predictedStyle(primary, now, at + 2) == Style.RANGE
			&& pipeCanFireAt(room, room.player, position(primary, now, at + 2), false, now, at + 1, reservation)) return false;
		Tile centre = position(primary, now, at);
		for (Crab crab : room.crabs)
		{
			if (crab == primary || crab.big || crab.hp <= 0 || crab.dying || crab.nulled || crab.awaitingHit(at)
				|| position(crab, now, at).distanceTo(centre) > 1 || predictedStyle(crab, now, at) == Style.RANGE) continue;
			int mageRange = predictedStyle(crab, now, at) == Style.MAGIC ? 8 : 3;
			if (crab.partnerNulled || room.magePosition == null || room.mageReady > at + 2
				|| crab.distance(room.magePosition) > mageRange) return false;
		}
		return true;
	}

	private boolean chinSplashSafe(Room room, Crab primary, int now, int at)
	{
		Tile centre = position(primary, now, at);
		for (Crab crab : room.crabs)
		{
			if (crab == primary || crab.hp <= 0 || crab.dying || crab.nulled
				|| distance(centre, position(crab, now, at), crab.big) > 1) continue;
			if (RangerStrategy.avoidedOriginalMelee(crab) || RangerStrategy.savedMagePrimary(crab, at)) return false;
			if (crab.big && (predictedStyle(crab, now, at) != Style.RANGE
				|| predictedStyle(crab, now, at + 1) != Style.RANGE
				|| !allowed(room, crab, Weapon.PIPE, at - crab.born) && !east10ChinCoversClearance(crab, room, at)
				|| reservedBigPacket(room, crab, at - crab.born))) return false;
		}
		return true;
	}

	private boolean hasChinPair(Room room, Crab primary, int now, int at)
	{
		Tile centre = position(primary, now, at);
		for (Crab c : room.crabs)
		{
			if (c == primary || c.hp <= 0 || c.dying || c.nulled || c.claimed(at) || c.awaitingHit(at)
				|| c.ownHitUntil > at + 1 || at - c.born >= 49) continue;
			if (c.big && (c.wave != 10 || c.lane != Lane.EAST
				|| !allowed(room, c, Weapon.PIPE, at - c.born) && !east10ChinCoversClearance(c, room, at)
				|| reservedBigPacket(room, c, at - c.born))) continue;
			// Native splash search uses southwest anchors, including for 2x2 parents.
			if (predictedStyle(c, now, at) == Style.RANGE && predictedStyle(c, now, at + 1) == Style.RANGE
				&& centre.distanceTo(position(c, now, at)) <= 1) return true;
		}
		return false;
	}
}
