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

	void reset() { dyingSince.clear(); confirmedAttack(); }
	void confirmedAttack() { readyFreshWaitTicks = 0; lastFreshWaitTick = -1; }

	RangerPreCapPlanner(RangerStrategy strategy) { this.strategy = strategy; }

	Decision decide(Room room, int tick, Reservation reservation)
	{
		observeDyingParents(room, tick);
		List<Candidate> choices = attacks(room, tick, reservation);
		boolean freshWait = !choices.isEmpty() && decomposeTasks(choices, room, tick);
		Candidate first = strategy.plan(room, tick, reservation, choices);
		if (first == null)
		{
			Decision westTenStage = alignWestTenChin(room, tick, reservation, null);
			if (westTenStage != null) return westTenStage;
			Decision eastStage = east15CooldownStage(room, tick, reservation, null);
			if (eastStage != null) return eastStage;
			Decision naturalStage = idleNaturalSouthChildren(room, tick, reservation);
			return naturalStage != null ? naturalStage : RangerStrategy.staging(room, reservation, "No useful pre-cap attack");
		}
		Decision westTenStage = alignWestTenChin(room, tick, reservation, first);
		if (westTenStage != null) return westTenStage;
		Decision eastStage = east15CooldownStage(room, tick, reservation, first);
		if (eastStage != null) return eastStage;
		int available = Math.max(tick, room.ready);
		if (ordinaryOldUnhit(first.decision, room) && reservation == null
			&& (tick < room.ready || readyFreshWaitTicks < 2))
		{
			Opportunity opportunity = opportunity(room, tick, available);
			if (opportunity != null && !(opportunity.due >= available + 2
				&& usefulReadyPipe(first.decision, first.at, room, tick)))
			{
				if (tick >= room.ready) spendFreshWait(tick);
				return new Decision(null, opportunity.weapon, opportunity.tile, false, null, "Prepare finite fresh opportunity @" + opportunity.due);
			}
		}
		if (freshWait && tick >= room.ready && first.at > tick) spendFreshWait(tick);
		Decision action = first.decision;
		Decision decision = new Decision(first.at <= tick && !room.obstructed.contains(action.target.key) ? action.target : null, action.weapon,
			first.position, action.special, action.rule, action.reason + " #" + action.target.index + " @" + first.at);
		if (decision.target == null) decision.approach = action.target;
		if (decision.target == null && tick < room.ready && action.weapon == Weapon.PIPE
			&& west9Parent(action.target) && !strategy.opened(action.target) && room.wave == 9
			&& (action.target.distance(room.player) > Weapon.PIPE.range || room.obstructed.contains(action.target.key)))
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
			Rule upcoming = RangerStrategy.RULES.stream().filter(rule -> rule.wave == room.wave + 1)
				.min(Comparator.comparingInt(rule -> rule.first)).orElse(null);
			int entry = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
			if (entry <= tick) entry += ((tick - entry) / 4 + 1) * 4;
			boolean returnsToLane = upcoming == null || room.spawns[room.wave] < 0
				|| first.at + (close.distanceTo(upcoming.stage) + 1) / 2 <= entry + upcoming.first;
			if (returnsToLane && travel <= room.ready - tick && (reservation == null
				|| first.at + Math.max(action.weapon.cooldown, back) <= reservation.due))
				return new Decision(null, action.weapon, close, false, null, "Close during cooldown for Eye");
		}
		return decision;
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
				|| distance(step, predicted, target.big) >= next.decision.weapon.range) return null;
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
			if (distance(step, predicted, target.big) >= weapon.range) step = horizontal;
			if (distance(step, predicted, target.big) >= weapon.range) return null;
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
			|| room.ready != tick + 1 || first.at != room.ready || current.big
			|| weapon != Weapon.PIPE && weapon != Weapon.EYE || current.pendingDamage < 0
			|| current.pendingDamage >= current.hp || room.obstructed.contains(current.key)) return null;
		Crab west = room.crabs.stream().filter(c -> c.wave == 9 && c.lane == Lane.WEST && c.big
			&& c.hp > 0 && !c.dying && !c.nulled && !c.claimed(tick) && !c.awaitingHit(tick)
			&& !strategy.opened(c)).findFirst().orElse(null);
		if (west == null) return null;
		Tile stage = RangerStrategy.tile(Math.max(3292, room.player.getX() - 2),
			Math.max(4247, Math.min(4249, room.player.getY())));
		if (stage.getX() >= room.player.getX() || room.player.distanceTo(stage) > 2
			|| distance(stage, west.point, true) >= distance(room.player, west.point, true)
			|| distance(stage, current.point, false) > weapon.range - 1) return null;
		// Only the final cooldown tick moves, with one full tile of target-motion margin.
		// Keep the already selected shot covered; a pure move avoids the adapter's zero-step approach bias.
		return stage;
	}

	private Decision idleNaturalSouthChildren(Room room, int tick, Reservation reservation)
	{
		if (room.wave < 17 || room.wave >= 20) return null;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.lane != Lane.SOUTH || parent.wave != 12 && parent.wave != 15
				|| parent.hp <= 0 || parent.dying || parent.pendingDamage < 0 || parent.pendingDamage >= parent.hp
				|| parent.point.getX() != 3292 || parent.point.getY() != 4243) continue;
			int birth = parent.born + 55;
			int service = Math.max(birth, room.ready);
			if (birth <= tick || birth > tick + 2 || service > birth + 2) continue;
			// These two fixed-anchor children appear southwest/northeast. This square touches both.
			Tile stage = RangerStrategy.tile(parent.point.getX(), parent.point.getY() + 1);
			if ((room.player.distanceTo(stage) + 1) / 2 > birth - tick) continue;
			int returnTravel = reservation == null ? 0 : (stage.distanceTo(reservation.rule.stage) + 1) / 2;
			if (reservation != null && service + Math.max(Weapon.CLAWS.cooldown, returnTravel) > reservation.due) continue;
			int nineteen = room.spawns[19] >= 0 ? room.spawns[19]
				: room.wave == 18 && room.spawns[18] >= 0 ? room.spawns[18] + 8
				: room.wave == 17 && room.spawns[17] >= 0 ? room.spawns[17] + 20 : -1;
			if (nineteen >= 0 && tick < nineteen + 3
				&& service + Math.max(Weapon.CLAWS.cooldown, (stage.distanceTo(RangerStrategy.tile(3293, 4248)) + 1) / 2) > nineteen + 3) continue;
			// No existing plan was displaced. The fixed birth leaves at most two ready staging ticks.
			return new Decision(null, Weapon.PIPE, stage, false, null, "Prepare natural South" + parent.wave + " children @" + birth);
		}
		return null;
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
		if (choices.stream().anyMatch(c -> capClearanceSmall(c, room)))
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
		else if (!newerUnhitSplitAvailable(choices, tick) && choices.stream().anyMatch(c -> strategy.committed(c.decision, tick)))
			choices.removeIf(c -> !strategy.committed(c.decision, tick));
		return freshWait;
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
			&& crab.distance(room.player) <= Weapon.PIPE.range && !room.obstructed.contains(crab.key);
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
		Opportunity(int due, Weapon weapon, Tile tile) { this.due = due; this.weapon = weapon; this.tile = tile; }
	}

	private Opportunity opportunity(Room room, int tick, int available)
	{
		Opportunity best = null;
		if (room.wave > 0 && room.wave < 19 && room.spawns[room.wave] >= 0)
		{
			int spawn = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
			if (spawn <= tick) spawn += ((tick - spawn) / 4 + 1) * 4;
			for (Rule rule : RangerStrategy.RULES)
			{
				int due = spawn + rule.first;
				if (rule.wave != room.wave + 1 || rule.first > 2 || rule.weapon == Weapon.CHIN && rule.wave != 10
					|| due < available || due > available + 2) continue;
				Tile source = rule.lane == Lane.WEST ? RangerStrategy.tile(3281, rule.slot == 'N' ? 4249 : 4248)
					: rule.lane == Lane.SOUTH ? RangerStrategy.tile(rule.slot == 'E' ? 3296 : 3295, 4233)
					: RangerStrategy.tile(rule.big ? 3309 : 3310, rule.slot == 'N' ? 4249 : 4248);
				Tile target = org.localscape.nylocas.AttackTiming.position(source, rule.lane.ordinal(), 0, rule.first + 1);
				Tile stage = attackTile(room.player, target, rule.big, rule.weapon.range);
				int travel = Math.max(0, (room.player.distanceTo(stage) + 1) / 2 - 1);
				if (tick + travel <= due && (best == null || due < best.due)) best = new Opportunity(due, rule.weapon, stage);
			}
		}
		for (Crab parent : room.crabs)
		{
			if (!parent.big) continue;
			int due = parent.hp <= 0 && parent.dying && parent.splitAt >= tick ? parent.splitAt
				: parent.hp <= 0 && parent.dying && dyingSince.containsKey(parent.key) ? dyingSince.get(parent.key) + 7
				: parent.hp > 0 && tick - parent.born >= 52 ? parent.born + 55 : -1;
			if (due < available || due > available + 2) continue;
			Tile stage = attackTile(room.player, parent.point, true, 1);
			int travel = Math.max(0, (room.player.distanceTo(stage) + 1) / 2 - 1);
			if (tick + travel <= due && (best == null || due < best.due)) best = new Opportunity(due, Weapon.PIPE, stage);
		}
		return best;
	}

	private boolean budgetedWest19Followup(Candidate shot, Room room, int tick)
	{
		if (room.wave != 19 || tick < room.ready || room.spawns[19] < 0
			|| tick < room.spawns[19] + 8 || tick > room.spawns[19] + 14) return false;
		Crab west = shot.decision.target;
		if (shot.at != tick || !west.big || west.wave != 19 || west.lane != Lane.WEST
			|| shot.decision.weapon != Weapon.EYE || !strategy.opened(west)
			|| west.pendingDamage < 0 || west.pendingDamage >= west.hp || west.hp - west.pendingDamage > 8
			|| west.distance(room.player) > Weapon.EYE.range || room.obstructed.contains(west.key)) return false;
		List<Crab> parents = room.crabs.stream().filter(c -> c.big && c.wave == 18 && c.hp > 0 && !c.dying && !c.nulled)
			.collect(Collectors.toList());
		if (parents.stream().anyMatch(c -> c.pendingDamage < 0)) return false;
		parents.removeIf(c -> c.claimed(tick) || c.awaitingHit(tick));
		if (parents.isEmpty() || parents.stream().anyMatch(strategy::opened)) return false;
		int shots = parents.stream().mapToInt(c -> Math.max(1, (c.hp - c.pendingDamage + 7) / 8)).sum();
		int deadline = Math.min(room.spawns[19] + 17, parents.stream().mapToInt(c -> c.born + 26).min().getAsInt());
		// Actual covered18 parents release one supported West19 Eye follow-up, while every
		// remaining18 work unit and the earliest20 West bow still fit. Normal rolls may need recovery.
		return tick + Weapon.EYE.cooldown + (shots - 1) * Weapon.PIPE.cooldown + 2 <= deadline;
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
		return shot.at + shot.decision.weapon.cooldown + (shots - 1) * Weapon.PIPE.cooldown + 2 <= deadline;
	}

	private int openingOrder(Decision decision)
	{
		Crab target = decision.target;
		if (target.big && target.wave == 5 && target.lane == Lane.WEST && strategy.opened(target)) return 4;
		String[] packets = {"Opening west", "Opening east", "South chin 3", "Opening scratch", "West big 5", "West small 4"};
		for (int i = 0; i < packets.length; i++) if (packets[i].equals(decision.rule)) return i;
		return Integer.MAX_VALUE;
	}

	private int serviceDeadline(Candidate shot, Room room, int tick)
	{
		Crab crab = shot.decision.target;
		int deadline = strategy.east15SmallDeadline(crab, room, tick);
		return deadline == Integer.MAX_VALUE ? strategy.bigServiceDeadline(crab, room, tick, shot.decision.weapon) : deadline;
	}

	private List<Candidate> attacks(Room room, int now, Reservation reservation)
	{
		List<Candidate> choices = new ArrayList<>();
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
					Tile destination = attackTile(room.player, target, crab.big, weapon.range);
					int travel = (room.player.distanceTo(destination) + 1) / 2;
					if (distance(destination, target, crab.big) > weapon.range || now + Math.max(0, travel - 1) > at
						|| at == now && room.obstructed.contains(crab.key)) continue;
					Rule rule = rule(crab, weapon, age);
					if (weapon == Weapon.BOW && rule == null && pipeCanFireAt(room.player, target, crab.big, now, at, reservation))
						continue;
					boolean packet = rule != null && rule.wave == 10;
					if (crab.wave == 10 && crab.lane != Lane.SPLIT && !packet
						&& RangerStrategy.RULES.stream().anyMatch(r -> r.wave == 10 && r.matches(crab)
							&& !strategy.completed(r) && age <= r.last)) continue;
					boolean openingChin = rule != null && "South chin 3".equals(rule.name);
					if (weapon == Weapon.CHIN && !packet && !openingChin && !hasChinPair(room, crab, now, at)) continue;
					if (reservation != null && reservation.rule != rule
						&& at + Math.max(weapon.cooldown, (destination.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
					Decision action = new Decision(crab, weapon, destination,
						weapon == Weapon.CLAWS && crab.big && room.specialEnergy >= 500,
						rule == null ? null : rule.name, rule == null ? "Pre-cap clearing" : rule.name);
					// These are role preferences. Predicted damage, splits, occupied slots
					// and admission retries are valued by the shared rollout.
					int score = style == Style.RANGE ? 4700 : style == Style.MAGIC ? 1800 : -2500;
					if (crab.big) score -= 2600;
					if (rule != null) score += rule.priority == 0 ? 5400 : 600;
					if (crab.partnerNulled) score += 2800;
					score += (crab.big ? 16 - crab.hp : 8 - crab.hp) * (crab.big ? 100 : 400) - age * 70;
					if (age >= 44) score -= 6000;
					if (weapon == Weapon.CHIN) score += 1700;
					if (weapon.style == Style.RANGE && predictedStyle(crab, now, at + weapon.cooldown + 1) != style)
						score += 3100;
					choices.add(new Candidate(action, score, at, destination));
					break;
				}
			}
		}
		return choices;
	}

	private static boolean pipeCanFireAt(Tile from, Tile target, boolean big, int moveFrom, int at, Reservation reservation)
	{
		Tile destination = attackTile(from, target, big, Weapon.PIPE.range);
		int travel = (from.distanceTo(destination) + 1) / 2;
		if (moveFrom + Math.max(0, travel - 1) > at || distance(destination, target, big) > Weapon.PIPE.range) return false;
		return reservation == null || at + Math.max(Weapon.PIPE.cooldown,
			(destination.distanceTo(reservation.rule.stage) + 1) / 2) <= reservation.due;
	}

	private boolean allowed(Room room, Crab crab, Weapon weapon, int age)
	{
		if (RangerStrategy.savedMagePrimary(crab, crab.born + age)) return false;
		if (weapon == Weapon.BOW && !crab.big && crab.wave > 2) return false;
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
			boolean clawAssignment = crab.wave == 6 && crab.lane == Lane.EAST && age >= 9;
			return (clawAssignment || strategy.assignedBig(crab, room, age))
				&& (weapon != Weapon.CLAWS || clawAssignment) && weapon != Weapon.CHIN;
		}
		if (weapon == Weapon.EYE) return !RangerStrategy.magePacket(crab, crab.born + age)
			&& !strategy.deferMageSmall(crab, room, age);
		// No cross-room melee chasing; melee is local fallback work.
		if (weapon == Weapon.CLAWS) return crab.distance(room.player) <= 1 || rule(crab, weapon, age) != null;
		return true;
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
		return release + (shots - 1) * Weapon.PIPE.cooldown + 2 <= deadline;
	}

	private static boolean fastTransitionHeadroomRisk(Room room, int tick, int check)
	{
		boolean south15Held = room.crabs.stream().anyMatch(c -> c.big && c.wave == 15 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp && c.born + 55 > check);
		long wave17Parents = room.crabs.stream().filter(c -> c.big && c.wave == 17 && c.lane != Lane.SPLIT
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp).count();
		if (!south15Held || wave17Parents < 3) return false;
		// Four held parents plus the six transition parents leave one spare slot.
		// West18 would consume it by splitting before the first check while an
		// uncovered older small or the imminent South12 children can still be alive.
		return room.crabs.stream().anyMatch(c -> !c.big && c.wave < 18 && c.hp > 0 && !c.dying
			&& c.pendingDamage < c.hp && c.born + 52 > check && !c.claimed(tick)
			|| c.big && c.wave == 12 && c.lane == Lane.SOUTH && (c.dying
				? c.splitAt >= tick && c.splitAt <= check : c.born + 55 <= check));
	}

	private Rule rule(Crab crab, Weapon weapon, int age)
	{
		return RangerStrategy.RULES.stream().filter(r -> !strategy.completed(r) && r.matches(crab)
			&& r.weapon == weapon && age >= r.first && age <= r.last).findFirst().orElse(null);
	}

	private static Style predictedStyle(Crab crab, int now, int at)
	{
		// A differing live color overrides the fixture until the next observation/replan.
		return RangerFlickers.at(crab, now - crab.born) != crab.style ? crab.style : RangerFlickers.at(crab, at - crab.born);
	}

	private static Tile position(Crab crab, int now, int at)
	{
		return AttackTiming.position(crab.point, crab.lane.ordinal(), now - crab.born, at - now);
	}

	private static boolean hasChinPair(Room room, Crab primary, int now, int at)
	{
		Tile centre = position(primary, now, at);
		for (Crab c : room.crabs)
		{
			if (c == primary || c.big || c.hp <= 0 || c.dying || c.nulled || c.claimed(at) || c.awaitingHit(at)
				|| c.ownHitUntil > at + 1 || at - c.born >= 49) continue;
			if (predictedStyle(c, now, at) == Style.RANGE && predictedStyle(c, now, at + 1) == Style.RANGE
				&& position(c, now, at).distanceTo(centre) <= 1) return true;
		}
		return false;
	}
}
