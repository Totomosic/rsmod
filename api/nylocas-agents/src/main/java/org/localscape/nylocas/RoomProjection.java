package org.localscape.nylocas;

import java.util.ArrayList;
import java.util.List;
import org.localscape.nylocas.RoomPlanner.Choice;
import org.localscape.nylocas.RoomPlanner.Reservation;
import org.localscape.nylocas.RoomPlanner.Role;
import org.localscape.nylocas.RoomPlanner.Strike;
import org.localscape.nylocas.mage.MageStrategy;
import org.localscape.nylocas.ranger.RangerStrategy;

/** One private counterfactual room. Time is in the same request ticks as the two role policies. */
final class RoomProjection
{
	static final class Crab
	{
		final int key, born, wave, lane;
		final char slot;
		final boolean big;
		int x, y, style, hp, pending, killedAt = -1, removeAt = Integer.MAX_VALUE;
		int[] incoming, lastPositiveSplat;
		boolean removed, ownNull, partnerNull, unknownFlight, blocked;

		Crab(int key, int born, int wave, int lane, char slot, boolean big, int x, int y, int style)
		{
			this.key = key; this.born = born; this.wave = wave; this.lane = lane; this.slot = slot;
			this.big = big; this.x = x; this.y = y; this.style = style; this.hp = big ? 16 : 8;
		}

		Crab(Crab observed)
		{
			this(observed.key, observed.born, observed.wave, observed.lane, observed.slot, observed.big,
				observed.x, observed.y, observed.style);
			hp = observed.hp; pending = observed.pending; removeAt = observed.removeAt;
			ownNull = observed.ownNull; partnerNull = observed.partnerNull;
			unknownFlight = observed.unknownFlight; blocked = observed.blocked;
		}

		int distance(int px, int py)
		{
			int extra = big ? 1 : 0;
			return Math.max(0, Math.max(Math.max(x - px, px - x - extra), Math.max(y - py, py - y - extra)));
		}

		boolean inLane() { return x < 3290 || x > 3301 || y < 4243; }
	}

	static final class Outcome
	{
		int wave, stalls, transitionStalls, living, occupied, admitted, livingTicks, emptyCleanupTicks;
		int splits, damage, missedPackets;

		double utility()
		{
			// Admitting a whole wave can add six bodies. Subtract arrivals from the living
			// workload so a plan cannot improve its score by keeping the next wave outside.
			return wave * 6.0 - stalls * 27.0 - transitionStalls * 12.0
				- (living - admitted) * 2.0 - livingTicks * 0.20 + damage * 0.30
				+ emptyCleanupTicks * 2.0 - missedPackets * 12.0;
		}
	}

	private static final class Actor
	{
		final Role role;
		int x, y, ready, launches, destX, destY, tomeCharges;
		Crab target;
		Strike strike;
		boolean special, empowered;
		Actor(Role role, Tile position, int ready)
		{
			this.role = role; this.x = position.getX(); this.y = position.getY(); this.ready = ready;
		}
		void aim(int x, int y) { destX = x; destY = y; }
		void clear() { target = null; special = false; aim(x, y); }
		void move()
		{
			x += Math.max(-2, Math.min(2, destX - x));
			y += Math.max(-2, Math.min(2, destY - y));
		}
	}

	private static final class Impact
	{
		final int tick, damage;
		final Crab target;
		Impact(int tick, Crab target, int damage) { this.tick = tick; this.target = target; this.damage = damage; }
	}

	private final RoomPlanner<?> room;
	private final int scenario;
	private final List<Crab> crabs;
	private final List<Impact> flights = new ArrayList<>();
	private final Outcome outcome = new Outcome();
	private final Actor self, partner;
	private final boolean[] used;
	private final int[] spawns;
	private int nextWave, tick, specialEnergy;
	private int partnerApproach;

	RoomProjection(RoomPlanner<?> room, int scenario)
	{
		this.room = room; this.scenario = scenario; tick = room.now; specialEnergy = room.specialEnergy;
		self = new Actor(room.role, room.player, room.ready);
		if (room.role == Role.RANGER) self.tomeCharges = room.rangerTomeCharges;
		partner = room.partner == null ? null : new Actor(room.role == Role.RANGER ? Role.MAGE : Role.RANGER,
			room.partner, room.partnerReady);
		used = new boolean[room.reservations.size()];
		spawns = room.spawns.clone();
		outcome.wave = room.wave;
		nextWave = WaveSchedule.nextCheck(room.wave, spawns[room.wave], tick);
		crabs = new ArrayList<>(room.crabs.size() + 24);
		for (Crab observed : room.crabs)
		{
			Crab c = new Crab(observed);
			crabs.add(c);
			if (observed.incoming != null)
			{
				for (int delay = 1; delay < observed.incoming.length && delay <= RoomPlanner.HORIZON; delay++)
				{
					int total = observed.incoming[delay];
					if (total <= 0) continue;
					int last = observed.lastPositiveSplat != null && delay < observed.lastPositiveSplat.length
						? observed.lastPositiveSplat[delay] : 0;
					if (last > 0 && last < total)
					{
						flights.add(new Impact(tick + delay, c, total - last));
						total = last;
					}
					flights.add(new Impact(tick + delay, c, total));
				}
			}
			else if (c.pending > 0)
				// Observations from older adapters can contain only the rolled total.
				flights.add(new Impact(tick + 1, c, c.pending));
		}
	}

	Outcome run(Choice<?> first)
	{
		return run(first, -1);
	}

	Outcome run(Choice<?> first, int partnerApproach)
	{
		this.partnerApproach = partnerApproach;
		Crab root = null;
		Reservation staged = first == null ? null : first.followup;
		if (first != null && first.strike != null)
			for (Crab c : crabs) if (c.key == first.key) { root = c; break; }
		for (int step = 0; step < RoomPlanner.HORIZON; step++)
		{
			self.clear();
			if (first != null && first.strike == null && tick < first.at)
			{
				self.aim(first.position.getX(), first.position.getY());
			}
			else if (root != null && !root.removed && root.hp > root.pending && tick <= first.at)
			{
				self.aim(first.position.getX(), first.position.getY());
				if (tick == first.at && root.style == first.strike.style)
				{
					self.target = root; self.strike = first.strike; self.special = first.special;
				}
			}
			else if (staged == null || tick > Math.max(first.at, room.ready) + 2 || !aimAtSpawn(staged))
			{
				staged = null;
				select(self);
			}
			// Each actor chooses from the same pre-launch snapshot, including real flights.
			// The partner's continuation is an estimate of their role, never their live policy.
			if (partner != null) { partner.clear(); select(partner); }
			int launches = self.launches;
			execute(self);
			if (launches != self.launches) staged = null;
			if (partner != null) execute(partner);
			tick++;
			advance();
		}
		return outcome;
	}

	private boolean aimAtSpawn(Reservation opening)
	{
		if (spawns[opening.wave] < 0) return false;
		int reserved = nextReservation();
		if (reserved >= 0 && due(room.reservations.get(reserved)) <= tick) return false;
		for (Crab c : crabs)
		{
			if (c.born != spawns[opening.wave] || !matches(opening, c) || !canTarget(self, c)) continue;
			Tile firing = AttackTiming.attackTile(opening.stage, new Tile(c.x, c.y, opening.stage.getPlane()),
				c.big, range(self, opening.strike));
			self.aim(firing.getX(), firing.getY());
			self.target = c;
			self.strike = opening.strike;
			self.special = opening.strike == Strike.DINH;
			return true;
		}
		return false;
	}

	private void advance()
	{
		for (Crab c : crabs)
		{
			if (c.removed || c.hp <= 0) continue;
			int age = tick - c.born;
			int before = NylocasFlickers.at(c.wave, c.lane, c.slot, c.style, age - 1);
			int after = NylocasFlickers.at(c.wave, c.lane, c.slot, c.style, age);
			if (before != after) c.style = after;
			if (age >= (c.big ? 52 : 51))
			{
				c.hp = 0; c.removeAt = c.born + (c.big ? 55 : 52);
			}
			else if (c.x < 3290) c.x++;
			else if (c.x > 3301) c.x--;
			else if (c.y < 4243) c.y++;
		}
		for (int i = 0; i < flights.size();)
		{
			Impact hit = flights.get(i);
			if (hit.tick != tick) { i++; continue; }
			Crab c = hit.target;
			int damage = Math.min(c.hp, hit.damage);
			c.pending -= hit.damage;
			c.hp -= damage;
			outcome.damage += damage;
			if (damage > 0 && c.hp == 0)
			{
				c.killedAt = tick;
				c.removeAt = tick + AttackTiming.removalDelay(c.big, c.inLane(), false);
			}
			else if (hit.damage > 0 && c.killedAt == tick)
				c.removeAt = tick + AttackTiming.removalDelay(c.big, c.inLane(), true);
			flights.remove(i);
		}
		for (int i = 0, originals = crabs.size(); i < originals; i++)
		{
			Crab c = crabs.get(i);
			if (c.removed || c.removeAt > tick) continue;
			c.removed = true;
			if (c.big) split(c);
		}
		outcome.living = 0;
		outcome.occupied = 0;
		for (Crab c : crabs)
		{
			if (!c.removed) outcome.occupied++;
			if (!c.removed && c.hp > 0) outcome.living++;
		}
		if (tick == nextWave)
		{
			if (outcome.occupied >= (outcome.wave < 20 ? 12 : 24))
			{
				outcome.stalls++;
				if (outcome.wave == 19) outcome.transitionStalls++;
				nextWave += 4;
			}
			else admit();
		}
		outcome.livingTicks += outcome.living - outcome.admitted;
		if (outcome.wave == 31 && outcome.occupied == 0) outcome.emptyCleanupTicks++;
	}

	private void admit()
	{
		int wave = ++outcome.wave;
		spawns[wave] = tick;
		for (int i = 0; i < 6; i++)
		{
			char type = WaveSchedule.spawn(wave, i);
			if (type == '.') continue;
			boolean big = Character.isUpperCase(type);
			int lane = i / 2;
			char slot = WaveSchedule.slot(wave, i);
			int x = lane == 0 ? 3281 : lane == 2 ? (big ? 3309 : 3310) : slot == 'W' ? 3295 : 3296;
			int y = lane == 1 ? 4233 : slot == 'N' ? 4249 : 4248;
			crabs.add(new Crab(-1 - wave * 6 - i, tick, wave, lane, slot, big, x, y, WaveSchedule.style(type)));
			outcome.admitted++; outcome.living++; outcome.occupied++;
		}
		nextWave = wave < 31 ? tick + WaveSchedule.delayAfter(wave) : Integer.MAX_VALUE;
	}

	private void split(Crab c)
	{
		outcome.splits++;
		for (int i = 0; i < 2; i++)
		{
			int key = Integer.MIN_VALUE + (c.key & 0x1fffffff) * 2 + i;
			crabs.add(new Crab(key, tick, outcome.wave, 3, (char) 0, false, c.x + i, c.y + i,
				splitStyle(c.key, i, scenario)));
		}
	}

	static int splitStyle(int parent, int child, int scenario)
	{
		// Each child's marginal visits all three styles. The pair can be mixed or alike.
		int phase = child == 0 ? scenario : scenario / 3 + 2 * (scenario % 3);
		return (phase + Math.floorMod(mix(mix(parent) + child), 3)) % 3;
	}

	private void select(Actor actor)
	{
		int reservation = actor == self ? nextReservation() : -1;
		Reservation packet = reservation >= 0 ? room.reservations.get(reservation) : null;
		if (packet != null && due(packet) <= tick)
		{
			actor.aim(packet.stage.getX(), packet.stage.getY());
			Crab best = null;
			for (Crab c : crabs)
				if (canTarget(actor, c) && matches(packet, c) && (best == null ||
					c.distance(actor.destX, actor.destY) < best.distance(actor.destX, actor.destY))) best = c;
			if (best != null) { actor.target = best; actor.strike = packet.strike; actor.special = packet.strike == Strike.DINH; }
			return;
		}
		double best = Double.NEGATIVE_INFINITY;
		for (Crab c : crabs)
		{
			if (!canTarget(actor, c) || packet != null && packet.wave >= 0 && matches(packet, c)) continue;
			Strike strike = ordinaryWeapon(actor, c);
			if (strike == null) continue;
			int aimX = clamp(actor.x, c.x - range(actor, strike), c.x + (c.big ? 1 : 0) + range(actor, strike));
			int aimY = clamp(actor.y, c.y - range(actor, strike), c.y + (c.big ? 1 : 0) + range(actor, strike));
			aimX = clamp(aimX, 3290, 3301); aimY = clamp(aimY, 4243, 4254);
			int distance = c.distance(actor.x, actor.y);
			int travel = (Math.max(Math.abs(aimX - actor.x), Math.abs(aimY - actor.y)) + 1) / 2;
			int at = Math.max(actor.ready, tick + Math.max(0, travel - 1));
			if (packet != null)
			{
				int back = (Math.max(Math.abs(aimX - packet.stage.getX()), Math.abs(aimY - packet.stage.getY())) + 1) / 2;
				if (at + Math.max(cooldown(actor, strike), back) > due(packet)) continue;
			}
			boolean rescue = actor == self ? c.partnerNull : c.ownNull;
			boolean ownStyle = actor.role == Role.RANGER ? c.style == 1 : c.style != 1;
			double value = (rescue ? 14 : 0) + (c.big ? 9 : 0) + (ownStyle ? 5 : 0)
				+ 3.0 * (1.0 - (c.hp - c.pending) / (c.big ? 16.0 : 8.0))
				- (tick - c.born) * 0.12 - (at - tick) * 2.5 - distance * 0.16;
			if (actor == partner && c.key == partnerApproach && tick <= room.now + 2) value += 18;
			if (value > best || value == best && c.key < actor.target.key)
			{
				best = value; actor.target = c; actor.strike = strike; actor.aim(aimX, aimY);
			}
		}
		if (actor.target == null && packet != null) actor.aim(packet.stage.getX(), packet.stage.getY());
	}

	private boolean canTarget(Actor actor, Crab c)
	{
		if (c.removed || c.hp <= c.pending || tick - c.born >= 49 || (actor == self ? c.ownNull : c.partnerNull)) return false;
		if (c.unknownFlight && tick < room.now + 3 || actor == self && c.blocked && tick == room.now) return false;
		return NylocasFlickers.at(c.wave, c.lane, c.slot, c.style, tick - c.born) != c.style
			|| NylocasFlickers.at(c.wave, c.lane, c.slot, c.style, tick - c.born + 1) == c.style;
	}

	// Read the two published role rotations once. These are expectations about assignments;
	// the rollout never calls the other player's strategy or reads its chosen action.
	private static final int RANGER = 1, MAGE = 2;
	private static final int[][] BIG_OWNERS = bigOwners();
	private static int[][] bigOwners()
	{
		int[][] owners = new int[32][4];
		for (RangerStrategy.Rule r : RangerStrategy.RULES) if (r.big) owners[r.wave][r.lane.ordinal()] |= RANGER;
		for (MageStrategy.Assignment a : MageStrategy.ASSIGNMENTS) if (a.big) owners[a.wave][a.lane.ordinal()] |= MAGE;
		owners[23][1] |= MAGE; // Mage finishes a survivor of the ranger's south bow.
		owners[24][0] |= MAGE; // West switches from ranger to mage/melee recovery.
		return owners;
	}

	private Strike ordinaryWeapon(Actor actor, Crab c)
	{
		int age = tick - c.born;
		if (c.wave == 1 && c.lane == 2 && c.style == 0 || c.wave == 3 && c.lane == 0 && c.style == 0) return null;
		boolean rescue = actor == self ? c.partnerNull : c.ownNull;
		boolean required = actor.role == Role.MAGE && c.big && (c.lane == 1 && (c.wave == 20 || c.wave == 23 || c.wave == 29)
			|| c.wave == 24 && (!room.rangerStrategyTwo || c.lane == 2) || c.lane == 0 && (c.wave == 25 || c.wave == 26) || c.wave == 30 && c.lane == 2);
		if (outcome.wave == 31 && !required && !WaveSchedule.freshForCleanup(spawns[29], c.wave, c.born)) return null;
		if (c.big)
		{
			if (c.wave == 27 && c.lane == 0 || c.wave == 26 && c.lane == 1) return null;
			if (c.wave == 13 && c.lane == 2 || c.wave == 14 && c.lane == 2)
			{
				if (outcome.wave < 15) return null;
				if (outcome.wave <= 16)
					for (Crab small : crabs)
						if (small.wave == 15 && small.lane == 2 && !small.big && small.hp > small.pending) return null;
			}
			int owners = BIG_OWNERS[c.wave][c.lane];
			if (room.rangerStrategyTwo)
			{
				if (c.wave == 6 && c.lane == 2) owners = MAGE;
				if (c.wave == 11 && c.lane == 0 || c.wave == 24 && c.lane != 2) owners = RANGER;
			}
			if (!rescue && (owners & (actor.role == Role.RANGER ? RANGER : MAGE)) == 0) return null;
			if (!room.rangerStrategyTwo && c.wave == 11 && c.lane == 0 && outcome.wave < 12) return null;
		}
		if (actor.role == Role.RANGER && c.wave == 12 && !c.big && age <= 17 &&
			(c.lane == 2 || c.lane == 0 && c.slot == 'S')) return null;
		if (c.style == 2) return Strike.EYE;
		if (c.style == 1) return Strike.PIPE;
		if (actor.role == Role.MAGE) return c.big ? Strike.SCYTHE : Strike.SULPHUR;
		return rescue || c.big || c.distance(actor.x, actor.y) <= 1 ? Strike.SULPHUR : null;
	}

	private int nextReservation()
	{
		int next = -1;
		for (int i = 0; i < used.length; i++)
		{
			if (used[i]) continue;
			Reservation r = room.reservations.get(i);
			if (tick > due(r) + 2)
			{
				used[i] = true;
				for (Crab c : crabs)
					if (canTarget(self, c) && matches(r, c)) { outcome.missedPackets++; break; }
			}
			else if (next < 0 || due(r) < due(room.reservations.get(next))) next = i;
		}
		return next;
	}

	private static boolean matches(Reservation packet, Crab c)
	{
		return (packet.wave < 0 || packet.wave == c.wave) && (packet.lane < 0 || packet.lane == c.lane)
			&& (packet.slot == 0 || packet.slot == c.slot) && (packet.big == null || packet.big == c.big)
			&& c.style == packet.strike.style;
	}

	private int due(Reservation packet)
	{
		if (packet.predictedBirth < 0 || packet.predictedBirth == Integer.MAX_VALUE) return packet.due;
		int actual = spawns[packet.anchorWave];
		return packet.due + (actual >= 0 ? actual : nextWave) - packet.predictedBirth;
	}

	static int flight(Strike strike, int distance, boolean strategyTwo)
	{
		// Request tick, native travel and the damage-queue tick are separate clocks.
		if (strategyTwo && strike == Strike.PIPE) return distance >= 6 ? 4 : 3;
		if (strategyTwo && strike == Strike.EYE) return distance >= 5 ? 4 : 3;
		return strike.flight(distance);
	}

	static int tomeMaxHit(int ordinary, boolean empowered, boolean special)
	{
		return ordinary * (10 + (empowered ? 6 : 0) + (special ? 6 : 0)) / 10;
	}

	private int range(Actor actor, Strike strike)
	{
		return room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.PIPE ? 6 : strike.range;
	}

	private int cooldown(Actor actor, Strike strike)
	{
		return room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.EYE && actor.tomeCharges > 0
			? 2 : strike.cooldown;
	}

	private void execute(Actor actor)
	{
		actor.move();
		Crab c = actor.target;
		if (c == null || tick < actor.ready) return;
		// An incoming lane NPC can take a step before the native interaction. The
		// distance from the actor translated the opposite way gives the same contact.
		int px = actor.x, py = actor.y;
		if (c.x < 3290) px--; else if (c.x > 3301) px++; else if (c.y < 4243) py--;
		int distance = c.distance(px, py);
		if (distance > range(actor, actor.strike)) return;
		Strike strike = actor.strike;
		if (actor.special)
		{
			if (specialEnergy < 500) return;
			specialEnergy -= 500;
		}
		actor.empowered = room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.EYE && actor.tomeCharges > 0;
		actor.ready = tick + cooldown(actor, strike);
		if (room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.EYE && actor.tomeCharges > 0)
			actor.tomeCharges--;
		actor.launches++;
		if (actor == self)
			for (int i = 0; i < used.length; i++)
			{
				Reservation r = room.reservations.get(i);
				if (!used[i] && Math.abs(tick - due(r)) <= 2 && r.strike == strike && matches(r, c))
				{ used[i] = true; break; }
			}
		int when = tick + flight(strike, distance, room.rangerStrategyTwo && actor.role == Role.RANGER);
		launch(actor, c, when, 0);
		if (strike == Strike.SCYTHE)
		{
			int dx = c.x - actor.x, dy = c.y - actor.y;
			if (!c.big && Math.abs(dx) + Math.abs(dy) == 1)
			{
				int hits = 1;
				for (int side : SCYTHE_TILES)
					for (Crab other : crabs)
						if (other != c && !other.big && !other.removed && other.hp > 0
							&& other.x == c.x - side * dy && other.y == c.y + side * dx)
						{
							secondary(actor, other, when, hits++);
							if (hits == 3) return;
						}
			}
			return;
		}
		boolean area = strike == Strike.CHIN || strike == Strike.BARRAGE || strike == Strike.DINH && actor.special;
		if (!area) return;
		int count = 1;
		for (Crab other : crabs)
		{
			if (other == c || other.removed || other.hp <= 0) continue;
			boolean nearby = strike == Strike.DINH ? Math.max(Math.abs(other.x - actor.x), Math.abs(other.y - actor.y)) <= 5
				: other.distance(c.x, c.y) <= 1;
			if (!nearby) continue;
			secondary(actor, other, when, count++);
			if (count == (strike == Strike.DINH ? 10 : 9)) break;
		}
	}

	// Native search visits the primary square, then its left and right, taking two more smalls.
	private static final int[] SCYTHE_TILES = {0, 1, -1};

	private void secondary(Actor actor, Crab other, int when, int hit)
	{
		if (other.style != actor.strike.style)
		{
			if (actor == self) other.ownNull = true; else other.partnerNull = true;
		}
		else if (!(actor == self ? other.ownNull : other.partnerNull)) launch(actor, other, when, hit);
	}

	private void launch(Actor actor, Crab target, int when, int victim)
	{
		Strike strike = actor.strike;
		boolean mage = actor.role == Role.MAGE;
		int max;
		switch (strike)
		{
			case EYE: max = mage ? 39 : 32; break;
			case PIPE: max = mage ? 28 : 34; break;
			case BOW: max = 86; break;
			case SHADOW: max = 65; break;
			case CHIN: max = 28; break;
			case BARRAGE: max = 39; break;
			case SULPHUR: max = 21; break;
			case SCYTHE: max = 46 >> victim; break;
			case CLAWS: max = actor.special ? 54 : 31; break;
			default: max = 44;
		}
		if (room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.EYE)
			max = tomeMaxHit(max, actor.empowered, actor.special);
		int salt = (mage ? 729 : 197) + actor.launches * 43 + victim * 11;
		int damage = roll(max, salt);
		queueDamage(target, when, damage);
		if (room.rangerStrategyTwo && actor.role == Role.RANGER && strike == Strike.EYE && actor.special && damage > 0)
			actor.tomeCharges = Math.min(5, actor.tomeCharges + 3);
		if (strike == Strike.SULPHUR || strike == Strike.SCYTHE && target.big ||
			strike == Strike.DINH && actor.special && victim == 0)
		{
			int secondMax = strike == Strike.SCYTHE ? max / 2 : strike == Strike.SULPHUR ? max + 1 : max;
			queueDamage(target, when, roll(secondMax, salt + 361));
		}
	}

	private void queueDamage(Crab target, int when, int damage)
	{
		// Each splat has its own queue entry. A positive roll after lethal advances removal, even when capped to zero on impact.
		target.pending += damage;
		flights.add(new Impact(when, target, damage));
	}

	private int roll(int max, int salt)
	{
		// Common stratified samples compare alternative first moves with the same low/high
		// rolls. Their source is independent of the server, trial seed and target identity.
		int hash = mix(salt);
		int stratum = (scenario + Math.floorMod(hash, RoomPlanner.SCENARIOS)) % RoomPlanner.SCENARIOS;
		double q = (stratum + ((hash >>> 8) & 1023) / 1024.0) / RoomPlanner.SCENARIOS;
		return q < 0.04 ? 0 : Math.max(1, (int) ((q - 0.04) / 0.96 * (max + 1)));
	}

	private static int mix(int value)
	{
		value ^= value >>> 16;
		value *= 0x7feb352d;
		value ^= value >>> 15;
		return value;
	}

	private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
