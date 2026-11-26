package org.localscape.nylocas.ranger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.stream.Collectors;
import org.localscape.nylocas.Tile;
import org.localscape.nylocas.ranger.RangerStrategy.Crab;
import org.localscape.nylocas.ranger.RangerStrategy.Decision;
import org.localscape.nylocas.ranger.RangerStrategy.Lane;
import org.localscape.nylocas.ranger.RangerStrategy.Reservation;
import org.localscape.nylocas.ranger.RangerStrategy.Room;
import org.localscape.nylocas.ranger.RangerStrategy.Rule;
import org.localscape.nylocas.ranger.RangerStrategy.Style;
import org.localscape.nylocas.ranger.RangerStrategy.Weapon;

/** A short, receding plan: spend ready ticks on kills and use cooldown to approach the next hit. */
final class RangerPreCapPlanner
{
	private static final int HORIZON = 12;
	private static final int WIDTH = 6;
	private static final int SHOTS = 3;
	private static final Tile EAST15_STAGE = RangerStrategy.tile(3300, 4249);
	private final RangerStrategy strategy;
	private final Map<Integer, Integer> dyingSince = new HashMap<>();
	private int readyFreshWaitTicks, lastFreshWaitTick = -1;

	void reset() { dyingSince.clear(); confirmedAttack(); }
	void confirmedAttack() { readyFreshWaitTicks = 0; lastFreshWaitTick = -1; }

	RangerPreCapPlanner(RangerStrategy strategy) { this.strategy = strategy; }

	private static final class Shot
	{
		final Decision decision;
		final int tick;
		final Tile position;

		Shot(Decision decision, int tick, Tile position)
		{
			this.decision = decision;
			this.tick = tick;
			this.position = position;
		}
	}

	private static final class Plan
	{
		final List<Shot> shots = new ArrayList<>();
		final int[] hp;
		double value;
		boolean freshWait;

		Plan(int[] hp) { this.hp = hp; }
	}

	Decision decide(Room room, int tick, Reservation reservation)
	{
		observeDyingParents(room, tick);
		int[] hp = room.crabs.stream().mapToInt(c -> c.hp).toArray();
		int admission = threatenedAdmission(room, tick);
		List<Plan> beam = new ArrayList<>();
		beam.add(new Plan(hp));
		Plan best = null;
		for (int depth = 0; depth < SHOTS; depth++)
		{
			List<Plan> choices = new ArrayList<>();
			for (Plan plan : beam)
			{
				List<Plan> extensions = extend(room, tick, reservation, plan, admission);
				if (!extensions.isEmpty())
				{
					Shot previous = plan.shots.isEmpty() ? null : plan.shots.get(plan.shots.size() - 1);
					prioritize(extensions, room, previous == null ? tick : previous.tick + 1,
						previous == null ? room.ready : previous.tick + previous.decision.weapon.cooldown);
					// Real survivor feedback takes precedence over an approach selected before impact.
					if (previous == null && extensions.stream().anyMatch(p -> strategy.confirmedFollowup(last(p), tick)))
						extensions.removeIf(p -> !strategy.confirmedFollowup(last(p), tick));
					else if (previous == null && !newerUnhitSplitAvailable(extensions, tick)
						&& extensions.stream().anyMatch(p -> strategy.committed(last(p), tick)))
						extensions.removeIf(p -> !strategy.committed(last(p), tick));
				}
				// A short plan that clears the work must not lose to a longer, less useful one.
				if (extensions.isEmpty() && !plan.shots.isEmpty()) choices.add(plan);
				else choices.addAll(extensions);
			}
			if (choices.isEmpty()) break;
			choices.sort(Comparator.comparingDouble((Plan p) -> p.value).reversed());
			beam = new ArrayList<>(choices.subList(0, Math.min(WIDTH, choices.size())));
			best = beam.get(0);
		}
		if (best == null)
		{
			Decision westTenStage = alignWestTenChin(room, tick, reservation, null);
			if (westTenStage != null) return westTenStage;
			Decision eastStage = east15CooldownStage(room, tick, reservation, null);
			if (eastStage != null) return eastStage;
			Decision naturalStage = idleNaturalSouthChildren(room, tick, reservation);
			return naturalStage != null ? naturalStage : RangerStrategy.staging(room, reservation, "No useful pre-cap attack");
		}
		Shot first = best.shots.get(0);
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
				&& usefulReadyPipe(first.decision, first.tick, room, tick)))
			{
				if (tick >= room.ready) spendFreshWait(tick);
				return new Decision(null, opportunity.weapon, opportunity.tile, false, null, "Prepare finite fresh opportunity @" + opportunity.due);
			}
		}
		if (best.freshWait && tick >= room.ready && first.tick > tick) spendFreshWait(tick);
		String sequence = best.shots.stream().map(s -> s.decision.weapon + " #" + s.decision.target.index
			+ " @" + s.tick).collect(Collectors.joining(" → "));
		Decision action = first.decision;
		Decision decision = new Decision(first.tick <= tick && !room.obstructed.contains(action.target.key) ? action.target : null, action.weapon,
			first.position, action.special, action.rule, "Pre-cap plan: " + sequence);
		if (decision.target == null) decision.approach = action.target;
		if (decision.target == null && tick < room.ready && action.weapon == Weapon.PIPE
			&& west9Parent(action.target) && !strategy.opened(action.target) && room.wave == 9
			&& (action.target.distance(room.player) > Weapon.PIPE.range || room.obstructed.contains(action.target.key)))
		{
			Tile stage = RangerStrategy.tile(3293, 4248);
			int travel = (room.player.distanceTo(stage) + 1) / 2;
			int age = first.tick - action.target.born;
			if (travel > 0 && tick + travel <= first.tick && age >= 6 && age <= 9)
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
				|| first.tick + (close.distanceTo(upcoming.stage) + 1) / 2 <= entry + upcoming.first;
			if (returnsToLane && travel <= room.ready - tick && (reservation == null
				|| first.tick + Math.max(action.weapon.cooldown, back) <= reservation.due))
				return new Decision(null, action.weapon, close, false, null, "Close during cooldown for Eye");
		}
		return decision;
	}

	private Decision alignWestTenChin(Room room, int tick, Reservation reservation, Shot next)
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
			Tile predicted = position(target, tick, next.tick + 1);
			if (room.obstructed.contains(target.key)
				|| distance(step, predicted, target.big) >= next.decision.weapon.range) return null;
		}
		// A far destination runs west along the wrong row first. Finish this
		// short step on the clear row before the West10 pair becomes visible.
		return new Decision(null, next == null ? Weapon.CHIN : next.decision.weapon, step,
			false, null, "Align the West10 chin ray");
	}

	private Decision east15CooldownStage(Room room, int tick, Reservation reservation, Shot next)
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
		if (next != null && next.tick <= due)
		{
			Crab target = next.decision.target;
			Weapon weapon = next.decision.weapon;
			if (room.obstructed.contains(target.key)) return null;
			Tile predicted = position(target, tick, next.tick + 1);
			// Keep a whole tile of range for a move that occurs before the selected shot.
			if (distance(step, predicted, target.big) >= weapon.range) step = horizontal;
			if (distance(step, predicted, target.big) >= weapon.range) return null;
		}
		Weapon equip = next != null && next.tick < due ? next.decision.weapon : Weapon.EYE;
		return new Decision(null, equip, step, false, null, "Stage east during cooldown for East15");
	}

	private boolean newerUnhitSplitAvailable(List<Plan> choices, int tick)
	{
		return choices.stream().anyMatch(old -> strategy.committed(last(old), tick)
			&& !last(old).target.big && !strategy.opened(last(old).target)
			&& choices.stream().anyMatch(fresh -> !last(fresh).target.big && last(fresh).target.lane == Lane.SPLIT
				&& last(fresh).target.born > last(old).target.born
				&& last(fresh).weapon.style == last(old).weapon.style
				&& fresh.shots.get(0).tick <= old.shots.get(0).tick));
	}

	private Tile coveredWest9CooldownStage(Room room, int tick, Shot first)
	{
		Crab current = first.decision.target;
		Weapon weapon = first.decision.weapon;
		if (room.wave != 9 || room.spawns[9] < 0 || tick - room.spawns[9] > 6
			|| room.ready != tick + 1 || first.tick != room.ready || current.big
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

	private static void keepEarliest(List<Plan> choices)
	{
		int earliest = choices.stream().mapToInt(p -> p.shots.get(p.shots.size() - 1).tick).min().getAsInt();
		choices.removeIf(p -> p.shots.get(p.shots.size() - 1).tick != earliest);
	}

	private void prioritize(List<Plan> choices, Room room, int tick, int ready)
	{
		// Preserve the explicit opening order, including its one-tick scratch approach.
		int opening = choices.stream().mapToInt(p -> openingOrder(last(p))).min().getAsInt();
		if (opening != Integer.MAX_VALUE) choices.removeIf(p -> openingOrder(last(p)) != opening);
		preferFreshWithinTwo(choices, room, tick, ready);
		// Keep attacking while ready; use cooldown to reach a big that needs service.
		if (tick >= ready) keepEarliest(choices);
		// Spend the first feasible opening bow tick before ordinary clearing.
		if (choices.stream().anyMatch(p -> openingBow(last(p))))
			choices.removeIf(p -> !openingBow(last(p)));
		int serviceTick = Math.max(tick, ready);
		if (choices.stream().anyMatch(p -> capClearanceSmall(p, room)))
			choices.removeIf(p -> !capClearanceSmall(p, room));
		else if (choices.stream().noneMatch(p -> strategy.confirmedFollowup(last(p), serviceTick))
			&& choices.stream().anyMatch(p -> budgetedWest19Followup(p, room, serviceTick)))
			choices.removeIf(p -> !budgetedWest19Followup(p, room, serviceTick));
		else if (RangerStrategy.wave18Released(room, serviceTick) && choices.stream()
			.anyMatch(p -> last(p).target.big && last(p).target.wave == 18))
			choices.removeIf(p -> !last(p).target.big || last(p).target.wave != 18);
		int deadline = choices.stream().mapToInt(p -> serviceDeadline(p, room, serviceTick)).min().getAsInt();
		if (deadline != Integer.MAX_VALUE) choices.removeIf(p -> serviceDeadline(p, room, serviceTick) != deadline);
		if (tick < ready) keepEarliest(choices);
		int lane = choices.stream().mapToInt(p -> RangerStrategy.transitionLane(last(p).target)).min().getAsInt();
		if (lane != Integer.MAX_VALUE) choices.removeIf(p -> RangerStrategy.transitionLane(last(p).target) != Integer.MAX_VALUE
			&& RangerStrategy.transitionLane(last(p).target) > lane);
	}

	private void preferFreshWithinTwo(List<Plan> choices, Room room, int tick, int ready)
	{
		// Freshness chooses the actual first attack, never the tail of a multi-shot plan.
		if (choices.stream().anyMatch(p -> p.shots.size() != 1)) return;
		int earliest = choices.stream().mapToInt(p -> p.shots.get(0).tick).min().getAsInt();
		// First20 cap relief is protected work, not ordinary old clearing.
		if (choices.stream().anyMatch(p -> p.shots.get(0).tick == earliest && capClearanceSmall(p, room))) return;
		if (choices.stream().noneMatch(p -> p.shots.get(0).tick == earliest && ordinaryOldUnhit(last(p), room))) return;
		if (choices.stream().anyMatch(p -> p.shots.get(0).tick == earliest && last(p).target.wave < room.wave - 1
			&& !ordinaryOldUnhit(last(p), room))) return;
		if (choices.stream().anyMatch(p -> p.shots.get(0).tick <= earliest + 2 && last(p).target.wave < room.wave - 1
			&& (last(p).rule != null || last(p).target.big))) return;
		List<Plan> fresh = choices.stream().filter(p -> p.shots.get(0).tick <= earliest + 2 && last(p).target.wave >= room.wave - 1)
			.filter(p -> !(last(p).weapon == Weapon.BOW && last(p).rule == null && choices.stream().anyMatch(f ->
				last(f).target.key == last(p).target.key && last(f).weapon == Weapon.PIPE && last(f).rule != null
					&& f.shots.get(0).tick <= earliest + 2))).collect(Collectors.toList());
		if (fresh.isEmpty()) return;
		boolean wait = fresh.stream().mapToInt(p -> p.shots.get(0).tick).min().getAsInt() > earliest;
		// Two ticks are a whole Pipe cycle. Keep that useful ready shot when fresh
		// work is still two ticks away; one-tick freshness remains worth preparing for.
		int freshAt = fresh.stream().mapToInt(p -> p.shots.get(0).tick).min().getAsInt();
		if (wait && freshAt >= earliest + 2 && choices.stream()
			.anyMatch(p -> usefulReadyPipe(p.shots.get(0).decision, p.shots.get(0).tick, room, tick))) return;
		if (wait && tick >= ready && readyFreshWaitTicks >= 2) return;
		choices.retainAll(fresh);
		if (wait) choices.forEach(p -> p.freshWait = true);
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

	private int threatenedAdmission(Room room, int tick)
	{
		if (room.wave < 8 || room.wave > 18 || room.spawns[room.wave] < 0) return -1;
		int due = room.spawns[room.wave] + RangerStrategy.naturalDelayAfter(room.wave);
		if (due <= tick) due += ((tick - due) / 4 + 1) * 4;
		if (due > tick + 7) return -1;
		int bodies = 0;
		for (Crab crab : room.crabs)
		{
			if (crab.big)
			{
				int split = crab.dying ? crab.splitAt : crab.born + 55;
				bodies += split >= 0 && split <= due ? 2 : 1;
			}
			else if (crab.hp > 0 && !crab.dying && crab.born + 52 > due)
			{
				bodies++;
			}
		}
		return bodies >= 12 && bodies <= 14 ? due : -1;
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

	private boolean budgetedWest19Followup(Plan plan, Room room, int tick)
	{
		if (plan.shots.size() != 1 || room.wave != 19 || tick < room.ready || room.spawns[19] < 0
			|| tick < room.spawns[19] + 8 || tick > room.spawns[19] + 14) return false;
		Shot shot = plan.shots.get(0);
		Crab west = shot.decision.target;
		if (shot.tick != tick || !west.big || west.wave != 19 || west.lane != Lane.WEST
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

	private boolean capClearanceSmall(Plan plan, Room room)
	{
		Shot shot = plan.shots.get(plan.shots.size() - 1);
		Crab small = shot.decision.target;
		if (room.wave != 19 || room.spawns[19] < 0 || room.spawns[18] < 0 || room.crabs.size() < 11
			|| shot.tick < room.spawns[19] + 5 || shot.tick > room.spawns[19] + 8
			|| small.big || small.born + 49 <= room.spawns[19] + 12
			|| shot.decision.weapon.style == Style.MELEE || small.pendingDamage < 0
			|| small.pendingDamage >= small.hp) return false;
		List<Crab> parents = room.crabs.stream().filter(c -> c.big && c.wave == 18
			&& c.hp > 0 && !c.dying && !c.nulled && !c.claimed(shot.tick) && !c.awaitingHit(shot.tick))
			.collect(Collectors.toList());
		// Real parent survivor feedback keeps its existing priority. Defer unopened work only.
		if (parents.isEmpty() || parents.stream().anyMatch(strategy::opened)) return false;
		int shots = parents.stream().mapToInt(c -> Math.max(1, (c.hp - Math.max(0, c.pendingDamage) + 7) / 8)).sum();
		int deadline = parents.stream().mapToInt(c -> c.born + 26).min().getAsInt();
		// This is a service budget using the planner's existing eight-HP work estimate,
		// not a promise that a normal roll kills. Keep time for all remaining parents.
		return shot.tick + shot.decision.weapon.cooldown + (shots - 1) * Weapon.PIPE.cooldown + 2 <= deadline;
	}

	private int openingOrder(Decision decision)
	{
		Crab target = decision.target;
		if (target.big && target.wave == 5 && target.lane == Lane.WEST && strategy.opened(target)) return 4;
		String[] packets = {"Opening west", "Opening east", "South chin 3", "Opening scratch", "West big 5", "West small 4"};
		for (int i = 0; i < packets.length; i++) if (packets[i].equals(decision.rule)) return i;
		return Integer.MAX_VALUE;
	}

	private static boolean openingBow(Decision decision)
	{
		return "Opening west".equals(decision.rule) || "Opening east".equals(decision.rule);
	}

	private static Decision last(Plan plan) { return plan.shots.get(plan.shots.size() - 1).decision; }

	private int serviceDeadline(Plan plan, Room room, int tick)
	{
		int last = plan.shots.size() - 1;
		Decision candidate = plan.shots.get(last).decision;
		int east15Deadline = strategy.east15SmallDeadline(candidate.target, room, tick);
		if (east15Deadline != Integer.MAX_VALUE) return east15Deadline;
		if (!candidate.target.claimed(tick) && plan.shots.subList(0, last).stream()
			.anyMatch(s -> s.decision.target == candidate.target))
			return strategy.bigCompletionDeadline(candidate.target);
		return strategy.bigServiceDeadline(candidate.target, room, tick, candidate.weapon);
	}

	private List<Plan> extend(Room room, int now, Reservation reservation, Plan plan, int admission)
	{
		List<Plan> choices = new ArrayList<>();
		Shot previous = plan.shots.isEmpty() ? null : plan.shots.get(plan.shots.size() - 1);
		int moveFrom = previous == null ? now : previous.tick + 1;
		int ready = previous == null ? Math.max(now, room.ready) : previous.tick + previous.decision.weapon.cooldown;
		Tile from = previous == null ? room.player : previous.position;
		for (int i = 0; i < room.crabs.size(); i++)
		{
			Crab crab = room.crabs.get(i);
			if (crab.dying || crab.nulled || RangerStrategy.avoidedOriginalMelee(crab)
				|| RangerStrategy.optionalWest27(crab) || plan.hp[i] <= 0) continue;
			for (Weapon weapon : Weapon.values())
			{
				for (int at = ready; at <= now + HORIZON; at++)
				{
					int age = at - crab.born;
					if (age < 0 || age >= 49 || crab.claimed(at) || crab.awaitingHit(at)) continue;
					Style style = predictedStyle(crab, now, at);
					if (style != weapon.style || predictedStyle(crab, now, at + 1) != style
						|| !allowed(room, crab, weapon, age)) continue;
					Tile target = position(crab, now, at + 1);
					Tile destination = attackTile(from, target, crab.big, weapon.range);
					if (distance(destination, target, crab.big) > weapon.range) continue;
					int travel = (from.distanceTo(destination) + 1) / 2;
					// Native running can reach range and launch on the same cycle, including the first step.
					if (moveFrom + Math.max(0, travel - 1) > at
						|| previous == null && at == now && room.obstructed.contains(crab.key)) continue;
					Rule rule = rule(crab, weapon, age);
					// Keep deliberate bow packets and range advantages; otherwise spend two ticks, not five.
					if (weapon == Weapon.BOW && rule == null
						&& pipeCanFireAt(from, target, crab.big, moveFrom, at, reservation)) continue;
					boolean hard = rule != null && rule.wave == 10;
					// Wave-10 primaries/pairs are the one protected early packet.
					if (crab.wave == 10 && crab.lane != Lane.SPLIT && !hard
						&& RangerStrategy.RULES.stream().anyMatch(r -> r.wave == 10 && r.matches(crab)
							&& !strategy.completed(r) && age <= r.last)) continue;
					// All 40 vetted south-3 witnesses chin one matching ranged victim in this opening window.
					boolean singleSouthOpening = rule != null && "South chin 3".equals(rule.name);
					if (weapon == Weapon.CHIN && !hard && !singleSouthOpening
						&& victims(room, plan, crab, weapon, now, at).size() < 2) continue;
					Decision action = new Decision(crab, weapon, destination,
						weapon == Weapon.CLAWS && crab.big && room.specialEnergy >= 500,
						rule == null ? null : rule.name, "Pre-cap clearing");
					if (reservation != null && !reservation.rule.name.equals(action.rule)
						&& at + Math.max(weapon.cooldown, (destination.distanceTo(reservation.rule.stage) + 1) / 2) > reservation.due) continue;
					Plan next = new Plan(plan.hp.clone());
					next.freshWait = plan.freshWait;
					next.shots.addAll(plan.shots);
					next.shots.add(new Shot(action, at, destination));
					double gain = hard ? 10000 : 0;
					int release = admission < 0 ? Integer.MAX_VALUE
						: at + projectileDelay(weapon, distance(destination, target, crab.big)) + 3;
					for (int victim : victims(room, plan, crab, weapon, now, at))
					{
						Crab c = room.crabs.get(victim);
						int remaining = plan.hp[victim];
						// Approximate work estimates, not damage rolls or gear max hits.
						int work = weapon == Weapon.BOW || action.special ? 12 : 8;
						// Credit a crab's HP only once across the simulated sequence.
						double progress = (double) Math.min(work, remaining) / Math.max(1, c.hp);
						double value = (c.big ? 500 : 1500) * progress;
						if (style == Style.RANGE) value *= 1.2;
						if (style == Style.MELEE && !c.big) value *= 0.4;
						if (c.hp < (c.big ? 16 : 8)) value *= 1.25 + (c.big ? 16 - c.hp : 8 - c.hp) * 0.03;
						if (strategy.opened(c)) value *= 1.15;
						value *= 1 - Math.max(0, at - c.born) * 0.003;
						if (at - c.born >= 44) value *= 0.25;
						// Big deaths produce two children; they are not immediate cap relief.
						if (c.big && room.crabs.size() >= 10) value *= 0.5;
						if (!c.big && release <= admission && c.born + 52 > admission
							&& c.pendingDamage < c.hp && work >= remaining)
							value += 1400 + (8 - Math.min(8, remaining)) * 40;
						gain += value;
						next.hp[victim] = Math.max(0, remaining - work);
					}
					// Equivalent splashes still use the better finish/younger primary target.
					gain += Math.max(0, (crab.big ? 16 : 8) - crab.hp) + (49 - age) * 0.01;
					next.value = plan.value + (gain - weapon.cooldown * 15) * Math.pow(0.8, (at - now) / 2.0);
					choices.add(next);
					break;
				}
			}
		}
		return choices;
	}

	private static int projectileDelay(Weapon weapon, int distance)
	{
		switch (weapon)
		{
			case CLAWS: return 1;
			case PIPE: return 2;
			case EYE: return distance <= 2 ? 2 : 3;
			case CHIN: return distance <= 6 ? 2 : 3;
			default: return distance <= 9 ? 3 : 4;
		}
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
		if (weapon == Weapon.EYE) return !RangerStrategy.magePacket(crab, crab.born + age);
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
		if (crab.lane == Lane.SPLIT) return crab.point;
		int steps = Math.max(0, Math.min(at - now, 9 - (now - crab.born)));
		return crab.lane == Lane.WEST ? crab.point.dx(steps) : crab.lane == Lane.EAST ? crab.point.dx(-steps) : crab.point.dy(steps);
	}

	private static Tile attackTile(Tile from, Tile target, boolean big, int range)
	{
		int size = big ? 2 : 1;
		int x = Math.max(target.getX() - range, Math.min(from.getX(), target.getX() + size - 1 + range));
		int y = Math.max(target.getY() - range, Math.min(from.getY(), target.getY() + size - 1 + range));
		return RangerStrategy.tile(Math.max(3290, Math.min(3301, x)), Math.max(4243, Math.min(4254, y)));
	}

	private static int distance(Tile from, Tile target, boolean big)
	{
		int size = big ? 2 : 1;
		return Math.max(Math.max(target.getX() - from.getX(), from.getX() - target.getX() - size + 1),
			Math.max(target.getY() - from.getY(), from.getY() - target.getY() - size + 1));
	}

	private static List<Integer> victims(Room room, Plan plan, Crab primary, Weapon weapon, int now, int at)
	{
		List<Integer> result = new ArrayList<>();
		for (int i = 0; i < room.crabs.size(); i++)
		{
			Crab c = room.crabs.get(i);
			if (c == primary || weapon == Weapon.CHIN && !c.big && !c.dying && !c.nulled && plan.hp[i] > 0
				&& !c.claimed(at) && c.ownHitUntil <= at + 1 && at - c.born < 49
				&& predictedStyle(c, now, at) == Style.RANGE && predictedStyle(c, now, at + 1) == Style.RANGE
				&& position(c, now, at).distanceTo(position(primary, now, at)) <= 1) result.add(i);
		}
		return result;
	}
}
