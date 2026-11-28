package org.localscape.nylocas;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.localscape.nylocas.mage.MageStrategy;
import org.localscape.nylocas.ranger.RangerStrategy;

/** Evaluates the feasible first actions of one role task against the same sampled futures. */
public final class RoomPlanner<T>
{
	public static final int HORIZON = 16;
	static final int SCENARIOS = 6;
	private static final int MAX_CHOICES = 8;

	enum Role { RANGER, MAGE }

	public enum Strike
	{
		BOW(RangerStrategy.Weapon.BOW), PIPE(RangerStrategy.Weapon.PIPE), CHIN(RangerStrategy.Weapon.CHIN),
		EYE(RangerStrategy.Weapon.EYE), CLAWS(RangerStrategy.Weapon.CLAWS), SHADOW(MageStrategy.Weapon.SHADOW),
		BARRAGE(MageStrategy.Weapon.BARRAGE), SCYTHE(MageStrategy.Weapon.SCYTHE),
		SULPHUR(MageStrategy.Weapon.SULPHUR), DINH(MageStrategy.Weapon.DINH);

		final int style, range, cooldown;
		Strike(RangerStrategy.Weapon w) { style = w.style.ordinal(); range = w.range; cooldown = w.cooldown; }
		Strike(MageStrategy.Weapon w) { style = w.style.ordinal(); range = w.range; cooldown = w.cooldown; }

		// Request to the next room observation that contains the impact.
		int flight(int distance)
		{
			switch (this)
			{
				case BOW: return distance >= 9 ? 5 : 4;
				case PIPE: return 3;
				case CHIN: return distance >= 6 ? 4 : 3;
				case EYE: return distance >= 9 ? 5 : distance >= 3 ? 4 : 3;
				case SHADOW: return 4 + (distance + 1) / 3;
				case BARRAGE: return 3 + (distance + 1) / 3;
				default: return 2;
			}
		}
	}

	static final class Choice<T>
	{
		final T action;
		final int key, at;
		final Tile position;
		final Strike strike;
		final boolean special;
		final double preference;
		final Reservation followup;
		Choice(T action, int key, Strike strike, int at, Tile position, boolean special, double preference)
		{
			this(action, key, strike, at, position, special, preference, null);
		}
		Choice(T action, int key, Strike strike, int at, Tile position, boolean special, double preference,
			Reservation followup)
		{
			this.action = action; this.key = key; this.strike = strike; this.at = at;
			this.position = position; this.special = special; this.preference = preference;
			this.followup = followup;
		}
	}

	static final class Reservation
	{
		final int due, wave, lane, anchorWave, predictedBirth;
		final char slot;
		final Boolean big;
		final Tile stage;
		final Strike strike;
		Reservation(int due, Tile stage, Strike strike, int wave, int lane,
			char slot, Boolean big, int anchorWave, int predictedBirth)
		{
			this.due = due; this.stage = stage; this.strike = strike; this.wave = wave; this.lane = lane;
			this.slot = slot; this.big = big; this.anchorWave = anchorWave; this.predictedBirth = predictedBirth;
		}
	}

	boolean rangerStrategyTwo;
	int rangerTomeCharges;
	final Role role;
	final int now, wave, ready, specialEnergy, partnerReady;
	final int[] spawns;
	final Tile player, partner, previousPartner;
	final List<RoomProjection.Crab> crabs = new ArrayList<>();
	final List<Reservation> reservations = new ArrayList<>();
	private final List<Choice<T>> choices = new ArrayList<>();

	private RoomPlanner(Role role, int now, int wave, int[] spawns, Tile player, int ready, int specialEnergy,
		Tile partner, Tile previousPartner, int partnerReady)
	{
		this.role = role; this.now = now; this.wave = wave; this.spawns = spawns;
		this.player = player; this.ready = ready; this.specialEnergy = specialEnergy;
		this.partner = partner; this.previousPartner = previousPartner; this.partnerReady = partnerReady;
	}

	public static <T> RoomPlanner<T> ranger(RangerStrategy.Room room, int tick)
	{
		RoomPlanner<T> planner = new RoomPlanner<>(Role.RANGER, tick, room.wave, room.spawns,
			room.player, room.ready, room.specialEnergy, room.magePosition, room.previousMagePosition, room.mageReady);
		planner.rangerStrategyTwo = room.strategyTwo();
		planner.rangerTomeCharges = room.tomeCharges();
		for (RangerStrategy.Crab c : room.crabs)
			planner.observe(c.key, c.born, c.wave, c.lane.ordinal(), c.slot, c.big, c.point, c.style.ordinal(),
				c.hp, c.dying, Math.max(c.removalAt, c.splitAt), c.pendingDamage, c.incomingHits, c.lastPositiveSplat, c.nulled, c.partnerNulled,
				room.obstructed.contains(c.key), c.claimedUntil, c.ownHitUntil);
		return planner;
	}

	public static <T> RoomPlanner<T> mage(MageStrategy.Room room, int tick)
	{
		RoomPlanner<T> planner = new RoomPlanner<>(Role.MAGE, tick, room.wave, room.spawns,
			room.player, room.ready, room.specialEnergy, room.rangerPosition, room.previousRangerPosition, room.partnerReady);
		planner.rangerStrategyTwo = room.strategyTwo();
		for (MageStrategy.Crab c : room.crabs)
			planner.observe(c.key, c.born, c.wave, c.lane.ordinal(), c.slot, c.big, c.point, c.style.ordinal(),
				c.hp, c.dying, Math.max(c.removalAt, c.splitAt), c.pendingDamage, c.incomingHits, c.lastPositiveSplat, c.nulled, c.partnerNulled,
				room.obstructed.contains(c.key), c.claimedUntil, c.ownHitUntil);
		return planner;
	}

	private void observe(int key, int born, int wave, int lane, char slot, boolean big, Tile point,
		int style, int hp, boolean dying, int removalAt, int pending, int[] incoming, int[] lastPositiveSplat, boolean ownNull, boolean partnerNull,
		boolean blocked, int claimedUntil, int ownHitUntil)
	{
		RoomProjection.Crab c = new RoomProjection.Crab(key, born, wave, lane, slot, big,
			point.getX(), point.getY(), style);
		c.hp = dying ? 0 : hp;
		if (c.hp <= 0)
			c.removeAt = removalAt >= now ? removalAt : now + (big ? 6 : 2);
		c.pending = Math.max(0, pending);
		c.incoming = incoming;
		c.lastPositiveSplat = lastPositiveSplat;
		if (pending < 0 && (claimedUntil > now || ownHitUntil > 0 && ownHitUntil >= now))
			c.unknownFlight = true;
		c.ownNull = ownNull; c.partnerNull = partnerNull; c.blocked = blocked;
		crabs.add(c);
	}

	/** Earliest feasible launch, including any movement that fits during cooldown. */
	public void offer(T action, int key, Strike strike, int at, Tile position, boolean special, double preference)
	{
		if (at < now + HORIZON)
			choices.add(new Choice<>(action, key, strike, Math.max(now, at), position, special, preference));
	}

	/** Move during cooldown or hold a ready attack until the anticipated birth. */
	public void prepare(T action, int birthTick, Tile position, double preference)
	{
		if (birthTick > now && birthTick < now + HORIZON)
			choices.add(new Choice<>(action, 0, null, birthTick, position, false, preference));
	}

	/** Evaluate staging and its intended first shot once that lane is actually admitted. */
	public void prepareSpawn(T action, int birthTick, Tile position, double preference, Strike strike,
		int wave, int lane, char slot, boolean big)
	{
		if (birthTick <= now || birthTick >= now + HORIZON) return;
		Reservation next = new Reservation(birthTick, position, strike, wave, lane, slot, big, wave, -1);
		choices.add(new Choice<>(action, 0, null, birthTick, position, false, preference, next));
	}

	public void reserve(int due, Tile stage, Strike strike, int wave, int lane)
	{
		reserve(due, stage, strike, wave, lane, (char) 0, null, wave);
	}

	/** A future wave's retry shifts its packet, even when the primary was born in an earlier wave. */
	public void reserve(int due, Tile stage, Strike strike, int targetWave, int lane,
		char slot, Boolean big, int anchorWave)
	{
		if (due < now - 2 || due >= now + HORIZON) return;
		int birth = anchorWave == wave + 1 ? WaveSchedule.nextCheck(wave, spawns[wave], now) : -1;
		reservations.add(new Reservation(due, stage, strike, targetWave, lane, slot, big, anchorWave, birth));
	}

	public T choose()
	{
		if (choices.isEmpty()) return null;
		if (choices.size() == 1) return choices.get(0).action;
		choices.sort(Comparator.comparingDouble((Choice<T> c) -> c.at - now - c.preference)
			.thenComparingInt(c -> c.at).thenComparingInt(c -> c.key)
			.thenComparing(c -> c.strike, Comparator.nullsLast(Comparator.naturalOrder())));
		int partnerApproach = approachedSplit();
		double best = Double.NEGATIVE_INFINITY;
		Choice<T> selected = null;
		for (int i = 0, tried = 0; i < choices.size() && tried < MAX_CHOICES; i++)
		{
			Choice<T> choice = choices.get(i);
			// A named assignment and an ordinary follow-up can be the same physical action.
			boolean duplicate = false;
			for (int j = 0; j < i; j++)
			{
				Choice<T> other = choices.get(j);
				if (other.key == choice.key && other.strike == choice.strike && other.at == choice.at
					&& other.special == choice.special && other.position.equals(choice.position)
					&& other.followup == choice.followup) { duplicate = true; break; }
			}
			if (duplicate) continue;
			tried++;
			double total = 0;
			for (int scenario = 0; scenario < SCENARIOS; scenario++)
				total += new RoomProjection(this, scenario).run(choice, partnerApproach).utility();
			double utility = choice.preference + total / SCENARIOS;
			if (choice.key == partnerApproach && choice.at >= partnerReady && choice.at <= now + 2) utility -= 8;
			if (utility > best) { best = utility; selected = choice; }
		}
		return selected.action;
	}

	/** Last tick's visible run can distinguish which nearby split the partner is approaching. */
	private int approachedSplit()
	{
		if (partner == null || previousPartner == null || partnerReady > now + 2
			|| partner.equals(previousPartner) || partner.distanceTo(previousPartner) > 2) return -1;
		RoomProjection.Crab best = null;
		int closest = Integer.MAX_VALUE;
		for (RoomProjection.Crab c : crabs)
		{
			if (c.lane != 3 || c.big || c.partnerNull || c.ownNull || c.unknownFlight || c.hp <= c.pending) continue;
			if (wave == 31 && !WaveSchedule.freshForCleanup(spawns[29], c.wave, c.born)) continue;
			int range = role == Role.RANGER ? (c.style == 0 ? 2 : c.style == 2 ? 4 : 0)
				: c.style == 1 ? 5 : c.style == 2 ? 3 : 0;
			int after = c.distance(partner.getX(), partner.getY());
			if (range == 0 || after > range || after >= c.distance(previousPartner.getX(), previousPartner.getY())) continue;
			if (after < closest || after == closest && best != null && c.born > best.born)
			{
				best = c;
				closest = after;
			}
		}
		return best == null ? -1 : best.key;
	}
}
