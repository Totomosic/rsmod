package org.localscape.nylocas.ranger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.localscape.nylocas.RoomPlanner;
import org.localscape.nylocas.CleanupMelee;
import org.localscape.nylocas.Tile;
import org.localscape.nylocas.WaveSchedule;
import org.localscape.nylocas.AttackIntent;
import org.localscape.nylocas.AttackTiming;

/** Client-independent decision policy. Times are request ticks, one before Blert attack observations. */
public final class RangerStrategy
{
	public enum Style { MELEE, RANGE, MAGIC }
	public enum Lane { WEST, SOUTH, EAST, SPLIT }
	public enum Weapon
	{
		BOW(20997, Style.RANGE, 5, 10, 1),
		PIPE(12926, Style.RANGE, 2, 5, 1),
		CHIN(11959, Style.RANGE, 3, 9, 1),
		EYE(31113, Style.MAGIC, 3, 8, 3),
		CLAWS(13652, Style.MELEE, 4, 1, 1),
		SULPHUR(29084, Style.MELEE, 4, 1, 1);

		public final int itemId;
		public final Style style;
		public final int cooldown;
		public final int range;
		public final int stance;

		Weapon(int itemId, Style style, int cooldown, int range, int stance)
		{
			this.itemId = itemId;
			this.style = style;
			this.cooldown = cooldown;
			this.range = range;
			this.stance = stance;
		}
	}

	public static final class Crab
	{
		public final int key;
		public final int index;
		public final int born;
		public final int wave;
		public final Lane lane;
		public final char slot;
		public final boolean big;
		public Tile point;
		private Tile previousPoint;
		public void observePosition(Tile position)
		{
			previousPoint = point;
			point = position;
		}
		public Tile positionAt(int now, int at)
		{
			return AttackTiming.position(point, previousPoint, lane.ordinal(), now - born, at - now, big);
		}
		public Style style;
		public boolean dying;
		public boolean nulled;
		public boolean partnerNulled;
		public int claimedUntil;
		public int ownHitUntil;
		public int ownHitHp;
		public int hp;

		public Crab(int key, int index, int born, int wave, Lane lane, char slot, boolean big, Style style, Tile point)
		{
			this.key = key;
			this.index = index;
			this.born = born;
			this.wave = wave;
			this.lane = lane;
			this.slot = slot;
			this.big = big;
			this.style = style;
			this.point = point;
			this.hp = big ? 16 : 8;
		}

		public int distance(Tile from)
		{
			int size = big ? 2 : 1;
			return Math.max(Math.max(point.getX() - from.getX(), from.getX() - point.getX() - size + 1),
				Math.max(point.getY() - from.getY(), from.getY() - point.getY() - size + 1));
		}
		// An unobserved damage roll leaves the confirmed flight lease active.
		public int pendingDamage = -1;
		public int[] incomingHits, lastPositiveSplat;
		public void observeIncoming(int[] hits) { observeIncoming(hits, null); }
		public void observeIncoming(int[] totals, int[] last)
		{
			incomingHits = totals;
			lastPositiveSplat = last;
		}
		// End of the observed big death animation in the room clock.
		public int splitAt = -1;
		public void observeSplitAt(int tick) { splitAt = tick; }
		public int removalAt = -1;
		public void observeRemovalAt(int tick)
		{
			removalAt = tick;
			if (big) observeSplitAt(tick);
		}
		public boolean claimed(int tick) { return claimedUntil > tick && pendingDamage < 0; }
		public boolean awaitingHit(int tick)
		{
			if (pendingDamage >= 0) return hp > 0 && pendingDamage >= hp;
			return ownHitUntil > 0 && tick <= ownHitUntil && hp >= ownHitHp;
		}
	}

	public static final class Room
	{
		public final List<Crab> crabs = new ArrayList<>();
		public final int[] spawns = new int[32];
		public int wave;
		public int ready;
		public int specialEnergy;
		public int specialRegenAt = -1, specialRegenInterval = 25;
		public void observeSpecialRegen(int next, int interval)
		{
			specialRegenAt = next;
			specialRegenInterval = interval;
		}
		private int strategyVersion = 1;
		private int tomeCharges;
		public void configureStrategy(int version)
		{
			if (version != 1 && version != 2) throw new IllegalArgumentException("Unknown strategy: " + version);
			strategyVersion = version;
		}
		public boolean strategyTwo() { return strategyVersion == 2; }
		public boolean deferWaveTwentyFourFood(Decision decision, boolean ready, boolean actionReady,
			int hp, int prayer, int immediateDamage, int tick)
		{
			return RangerFoodPolicy.deferWaveTwentyFour(this, decision, ready, actionReady, hp, prayer, immediateDamage, tick);
		}
		public void observeTomeCharges(int count) { tomeCharges = Math.max(0, count); }
		public int range(Weapon weapon) { return strategyTwo() && weapon == Weapon.PIPE ? 6 : weapon.range; }
		public int cooldown(Weapon weapon)
		{
			return strategyTwo() && weapon == Weapon.EYE && tomeCharges > 0 ? 2 : weapon.cooldown;
		}
		public int itemId(Weapon weapon)
		{
			return strategyTwo() && weapon == Weapon.PIPE ? 28688
				: strategyTwo() && weapon == Weapon.EYE ? 34725 : weapon.itemId;
		}
		public int tomeCharges() { return tomeCharges; }
		public boolean cleanup;
		public Tile player;
		public Tile magePosition, previousMagePosition;
		public int mageReady;
		public int mageWeaponId = -1;
		public void observePartnerWeapon(int itemId) { mageWeaponId = itemId; }
		public void observePartner(Tile position, int ready)
		{
			previousMagePosition = magePosition;
			magePosition = position;
			mageReady = ready;
		}
		public final Set<Integer> obstructed = new HashSet<>();

		public Room() { Arrays.fill(spawns, -1); }
	}

	public static final class Decision
	{
		public final Crab target;
		public final Weapon weapon;
		public final Tile tile;
		public final boolean special;
		public final String rule;
		public final String reason;
		public Crab approach;
		public boolean pathToTarget;
		private int strategyVersion = 1, roomWave;

		public Decision(Crab target, Weapon weapon, Tile tile, boolean special, String rule, String reason)
		{
			this.target = target;
			this.weapon = weapon;
			this.tile = tile;
			this.special = special;
			this.rule = rule;
			this.reason = reason;
		}
	}

	private static final Tile CENTER = tile(3295, 4248);
	// Service windows are policy goals, not hard prefires or proof of a successful kill.
	private enum BigAssignment
	{
		WEST_5(5, Lane.WEST, 2, 8),
		EAST_6(6, Lane.EAST, 9, 15),
		SOUTH_7(7, Lane.SOUTH, 0, 6),
		WEST_9(9, Lane.WEST, 5, 11),
		EAST_10(10, Lane.EAST, 7, 15),
		EAST_14(14, Lane.EAST, 8, 26);

		final int wave;
		final Lane lane;
		final int first;
		final int due;

		BigAssignment(int wave, Lane lane, int first, int due)
		{
			this.wave = wave;
			this.lane = lane;
			this.first = first;
			this.due = due;
		}

		static BigAssignment of(Crab crab)
		{
			if (crab.big)
				for (BigAssignment assignment : values())
					if (assignment.wave == crab.wave && assignment.lane == crab.lane) return assignment;
			return null;
		}
	}

	public static final class Rule
	{
		public final String name;
		public final int wave;
		public final Lane lane;
		public final char slot;
		public final boolean big;
		public final Weapon weapon;
		public final int first;
		public final int last;
		public final int priority;
		public final Tile stage;
		public final boolean special;

		public Rule(String name, int wave, Lane lane, char slot, boolean big, Weapon weapon,
			int first, int last, int priority, int x, int y, boolean special)
		{
			this.name = name;
			this.wave = wave;
			this.lane = lane;
			this.slot = slot;
			this.big = big;
			this.weapon = weapon;
			this.first = first;
			this.last = last;
			this.priority = priority;
			this.stage = tile(x, y);
			this.special = special;
		}

		boolean matches(Crab crab)
		{
			return crab.wave == wave && crab.lane == lane && crab.big == big && (slot == 0 || crab.slot == slot);
		}
	}

	private static Rule rule(String name, int wave, Lane lane, char slot, boolean big, Weapon weapon,
		int first, int last, int priority, int x, int y)
	{
		return new Rule(name, wave, lane, slot, big, weapon, first, last, priority, x, y, false);
	}

	private static final Rule WEST_PIPE_24 =
		rule("West big 24", 24, Lane.WEST, (char) 0, true, Weapon.PIPE, 3, 4, 0, 3291, 4248);
	private static final Rule WEST_PIPE_5 =
		rule("West big 5", 5, Lane.WEST, (char) 0, true, Weapon.PIPE, 2, 7, 0, 3290, 4248);
	private static final Rule EAST_CHIN_10 =
		rule("East chin 10", 10, Lane.EAST, (char) 0, false, Weapon.CHIN, 3, 7, 0, 3297, 4248);
	private static final Rule WEST_PIPE_30 =
		rule("West big 30", 30, Lane.WEST, (char) 0, true, Weapon.PIPE, 3, 14, 0, 3291, 4248);
	// One run from the west blowpipe gives a clear ray to the east small on its green tick.
	private static final Rule SOUTH_CHIN_30 =
		rule("South chin flicker 30", 30, Lane.SOUTH, (char) 0, false, Weapon.CHIN, 5, 6, 0, 3293, 4249);

	// Priority 0: reserved windows; 1: paired lane assignments; 2: conditional/deferred work.
	public static final List<Rule> RULES = Arrays.asList(
		rule("Opening west", 1, Lane.WEST, 'S', false, Weapon.BOW, 0, 2, 0, 3292, 4249),
		rule("Opening east", 2, Lane.EAST, 'S', false, Weapon.BOW, 0, 4, 0, 3298, 4249),
		rule("South chin 3", 3, Lane.SOUTH, 'E', false, Weapon.CHIN, 2, 4, 0, 3296, 4244),
		rule("Opening scratch", 2, Lane.SOUTH, 'W', false, Weapon.SULPHUR, 9, 13, 0, 3295, 4244),
		WEST_PIPE_5,
		rule("West small 4", 4, Lane.WEST, 'N', false, Weapon.PIPE, 8, 18, 1, 3293, 4248),
		rule("South chin 6", 6, Lane.SOUTH, 'W', false, Weapon.CHIN, 0, 5, 1, 3295, 4243),
		rule("South bow 7", 7, Lane.SOUTH, (char) 0, true, Weapon.BOW, 0, 4, 0, 3295, 4243),
		new Rule("East big claw special", 6, Lane.EAST, (char) 0, true, Weapon.CLAWS, 9, 15, 0, 3300, 4245, true),
		rule("East chin 8", 8, Lane.EAST, 'S', false, Weapon.CHIN, 0, 4, 1, 3301, 4248),
		rule("East magic 9", 9, Lane.EAST, 'N', false, Weapon.EYE, 0, 7, 2, 3299, 4248),
		rule("West big 9", 9, Lane.WEST, (char) 0, true, Weapon.PIPE, 5, 13, 0, 3293, 4248),
		rule("West chin 10", 10, Lane.WEST, (char) 0, false, Weapon.CHIN, 0, 4, 0, 3291, 4248),
		EAST_CHIN_10,
		rule("South chin 10", 10, Lane.SOUTH, (char) 0, false, Weapon.CHIN, 6, 11, 0, 3295, 4247),
		rule("South magic 11", 11, Lane.SOUTH, 'E', false, Weapon.EYE, 6, 20, 1, 3295, 4248),
		rule("West magic 13", 13, Lane.WEST, 'S', false, Weapon.EYE, 2, 9, 1, 3292, 4249),
		rule("West range 13", 13, Lane.WEST, 'N', false, Weapon.PIPE, 4, 15, 1, 3293, 4249),
		rule("South range 13", 13, Lane.SOUTH, 'E', false, Weapon.PIPE, 8, 20, 1, 3296, 4245),
		rule("South range 14", 14, Lane.SOUTH, 'W', false, Weapon.PIPE, 4, 17, 1, 3295, 4244),
		rule("South magic 14", 14, Lane.SOUTH, 'E', false, Weapon.EYE, 2, 16, 1, 3295, 4245),
		rule("East magic 15", 15, Lane.EAST, 'N', false, Weapon.EYE, 1, 13, 1, 3300, 4248),
		rule("East range 15", 15, Lane.EAST, 'S', false, Weapon.PIPE, 3, 14, 1, 3300, 4248),
		rule("West range 15", 15, Lane.WEST, 'S', false, Weapon.PIPE, 8, 24, 2, 3295, 4248),
		rule("Deferred east big 14", 14, Lane.EAST, (char) 0, true, Weapon.PIPE, 8, 33, 2, 3297, 4248),
		rule("East range flicker 16", 16, Lane.EAST, 'S', false, Weapon.PIPE, 6, 24, 1, 3298, 4248),
		rule("South range flicker 16", 16, Lane.SOUTH, 'W', false, Weapon.PIPE, 6, 24, 1, 3295, 4248),
		rule("West range flicker 16", 16, Lane.WEST, 'N', false, Weapon.PIPE, 6, 24, 1, 3293, 4248),
		rule("West big 18", 18, Lane.WEST, (char) 0, true, Weapon.PIPE, 7, 25, 2, 3293, 4248),
		rule("South big 18", 18, Lane.SOUTH, (char) 0, true, Weapon.PIPE, 11, 25, 2, 3293, 4248),
		rule("East big 18", 18, Lane.EAST, (char) 0, true, Weapon.PIPE, 13, 25, 2, 3293, 4248),
		rule("West magic big 19", 19, Lane.WEST, (char) 0, true, Weapon.EYE, 3, 3, 0, 3293, 4248),
		rule("West bow flicker 20", 20, Lane.WEST, (char) 0, true, Weapon.BOW, 5, 6, 0, 3293, 4248),
		rule("East chin 21", 21, Lane.EAST, (char) 0, false, Weapon.CHIN, 0, 2, 0, 3301, 4248),
		rule("South bow 23", 23, Lane.SOUTH, (char) 0, true, Weapon.BOW, 0, 3, 0, 3295, 4244),
		rule("West north flicker 23", 23, Lane.WEST, 'N', false, Weapon.PIPE, 5, 6, 0, 3291, 4248),
		rule("West south flicker 23", 23, Lane.WEST, 'S', false, Weapon.PIPE, 7, 10, 0, 3291, 4248),
		WEST_PIPE_24,
		rule("West big magic fallback 24", 24, Lane.WEST, (char) 0, true, Weapon.EYE, 5, 6, 1, 3291, 4248),
		rule("South big 25", 25, Lane.SOUTH, (char) 0, true, Weapon.PIPE, 5, 25, 2, 3295, 4247),
		rule("South big flicker 27", 27, Lane.SOUTH, (char) 0, true, Weapon.PIPE, 7, 12, 0, 3296, 4246),
		rule("South east flicker 28", 28, Lane.SOUTH, 'E', false, Weapon.PIPE, 5, 6, 0, 3296, 4244),
		rule("South west flicker 28", 28, Lane.SOUTH, 'W', false, Weapon.PIPE, 7, 9, 0, 3296, 4246),
		rule("West south early 29", 29, Lane.WEST, 'S', false, Weapon.PIPE, 3, 4, 0, 3291, 4248),
		rule("West north flicker 29", 29, Lane.WEST, 'N', false, Weapon.PIPE, 5, 6, 0, 3291, 4248),
		rule("West south late 29", 29, Lane.WEST, 'S', false, Weapon.PIPE, 7, 10, 1, 3291, 4248),
		WEST_PIPE_30,
		SOUTH_CHIN_30,
		rule("West south early 31", 31, Lane.WEST, 'S', false, Weapon.PIPE, 3, 4, 0, 3291, 4248),
		rule("West north flicker 31", 31, Lane.WEST, 'N', false, Weapon.PIPE, 5, 6, 0, 3291, 4248),
		rule("West south late 31", 31, Lane.WEST, 'S', false, Weapon.PIPE, 7, 10, 0, 3291, 4248),
		rule("South chin 31", 31, Lane.SOUTH, (char) 0, false, Weapon.CHIN, 7, 11, 0, 3295, 4248),
		rule("East range 31", 31, Lane.EAST, 'S', false, Weapon.PIPE, 10, 20, 1, 3295, 4248)
	);

	private final Set<String> completed = new HashSet<>();
	private final Set<Integer> opened = new HashSet<>();
	private int latestAttack = -1;
	private int preCapTomeSpecials;
	private boolean westElevenTomeSpecial, waveTwentyFourTomeSpecial;
	private int westTenChinConfirmed = -1;
	private final RangerPreCapPlanner preCap = new RangerPreCapPlanner(this);
	private final AttackIntent<Weapon> intent = new AttackIntent<>();
	private Crab groundPlanTarget;

	public void reset()
	{
		completed.clear();
		opened.clear();
		latestAttack = -1;
		preCapTomeSpecials = 0;
		westElevenTomeSpecial = false;
		waveTwentyFourTomeSpecial = false;
		westTenChinConfirmed = -1;
		intent.clear();
		groundPlanTarget = null;
		preCap.reset();
	}

	public void attacked(Decision decision, int tick)
	{
		preCap.confirmedAttack(decision);
		// The adapter calls this only after native combat confirms a launched attack.
		if (decision.strategyVersion == 2 && decision.weapon == Weapon.EYE && decision.special)
		{
			if (decision.roomWave < 20) preCapTomeSpecials++;
			if (decision.target.wave == 11 && decision.target.big && decision.target.lane == Lane.WEST)
				westElevenTomeSpecial = true;
			if (decision.roomWave >= 24) waveTwentyFourTomeSpecial = true;
		}
		intent.clear();
		if (decision.rule != null) completed.add(decision.rule);
		if (!decision.target.big && (decision.weapon == Weapon.PIPE || decision.weapon == Weapon.CHIN))
		{
			if (decision.target.wave == 6 && decision.target.lane == Lane.SOUTH) completed.add("South chin 6");
			if (decision.target.wave == 8 && decision.target.lane == Lane.EAST && decision.target.slot == 'S') completed.add("East chin 8");
		}
		if ("West chin 10".equals(decision.rule)) westTenChinConfirmed = tick;
		opened.add(decision.target.key);
		latestAttack = decision.target.key;
		// Wait for a small's projectile/HP update before deciding whether another hit is useful.
		decision.target.ownHitUntil = tick + (decision.weapon.style == Style.MELEE ? 1 : decision.weapon == Weapon.BOW ? 3 : 2);
		decision.target.ownHitHp = decision.target.hp;
	}

	private Decision finishSeparateMelee(Room room, int tick, Decision normal)
	{
		if (strategyTwoCleanup(room) && normal.weapon != Weapon.SULPHUR
			&& (normal.target != null || normal.approach != null)) return normal;
		if (room.wave != 31 || room.spawns[31] < 0 || tick < room.spawns[31] + 9 || normal.rule != null || normal.special
			|| normal.target != null && normal.weapon != Weapon.SULPHUR) return normal;
		CleanupMelee plan = CleanupMelee.choose(RoomPlanner.ranger(room, tick));
		if (plan == null) return normal;
		for (Crab c : room.crabs)
		{
			if (c.key != plan.key || !c.positionAt(tick, tick + 1).equals(c.point)) continue;
			if (tick >= room.ready && plan.steps <= 2 && !room.obstructed.contains(c.key))
				return new Decision(c, Weapon.SULPHUR, plan.contact, false, null, "Finish the separate red split");
			Decision move = new Decision(null, Weapon.SULPHUR, plan.contact, false, null, "Approach the separate red split");
			move.approach = c;
			return move;
		}
		return normal;
	}

	private Decision separateFreshPair(Room room, int tick, Decision shot)
	{
		Crab first = shot.target;
		if (room.wave > 19 || tick < room.ready || room.magePosition == null || room.mageReady > tick
			|| first == null || shot.rule != null || shot.special || first.lane != Lane.SPLIT || first.big
			|| first.born < tick - 1 || first.hp != 8 || first.pendingDamage != 0 || first.partnerNulled
			|| shot.weapon != Weapon.EYE && shot.weapon != Weapon.SULPHUR) return shot;
		for (Crab other : room.crabs)
		{
			if (other == first || other.big || other.lane != Lane.SPLIT || other.born != first.born
				|| Math.abs(other.key - first.key) != 1 || other.style != first.style || other.hp != 8 || other.dying
				|| other.nulled || other.partnerNulled || other.pendingDamage != 0 || room.obstructed.contains(other.key)) continue;
			int dx = other.point.getX() - first.point.getX(), dy = other.point.getY() - first.point.getY();
			if (dx != dy || Math.abs(dx) != 1) continue;
			Tile preferred = AttackTiming.pairedChild(true, room.player, room.magePosition, first.point, other.point, room.range(shot.weapon) == 1);
			if (preferred == null || !other.point.equals(preferred)) return shot;
			return new Decision(other, shot.weapon, room.range(shot.weapon) == 1 ? other.point : room.player, false, null,
				"Take the other fresh child within reach of both players");
		}
		return shot;
	}

	public Decision decide(Room room, int tick)
	{
		groundPlanTarget = null;
		Decision decision = choose(room, tick);
		decision = separateFreshPair(room, tick, decision);
		decision = finishSeparateMelee(room, tick, decision);
		if (!room.strategyTwo() && useSpareSpecial(room, decision))
			decision = new Decision(decision.target, decision.weapon == Weapon.SULPHUR ? Weapon.CLAWS : decision.weapon,
				decision.tile, true, decision.rule, decision.reason);
		if (room.strategyTwo() && tomeSpecialAvailable(room, decision, tick))
			decision = new Decision(decision.target, decision.weapon, decision.tile, true, decision.rule, decision.reason);
		decision.strategyVersion = room.strategyVersion;
		decision.roomWave = room.wave;
		Crab target = decision.target != null ? decision.target : decision.approach != null ? decision.approach : groundPlanTarget;
		if (target == null) intent.clear();
		else intent.select(target.key, decision.weapon, tick);
		return decision;
	}

	/** The next planned attack can remain a ground instruction while its cooldown runs. */
	public Crab plannedTarget(Room room, Decision decision, int tick)
	{
		return decision.target != null ? decision.target : decision.approach != null ? decision.approach : groundPlanTarget;
	}

	private boolean useSpareSpecial(Room room, Decision action)
	{
		Crab crab = action.target;
		if (crab == null || action.special || room.specialEnergy < 500) return false;
		int remaining = crab.hp - Math.max(0, crab.pendingDamage);
		if (action.weapon == Weapon.SULPHUR)
			return room.wave >= 29 && !crab.big && remaining >= 4 && freshCleanup(room, crab);
		if (action.weapon != Weapon.PIPE || !crab.big) return false;
		if (crab.wave == 5 && crab.lane == Lane.WEST) return room.specialEnergy == 1000;
		if (room.wave < 8 || room.wave > 20 || remaining < 12) return false;
		return room.specialEnergy == 1000 || room.crabs.stream().noneMatch(east -> east.wave == 6
			&& east.lane == Lane.EAST && east.big && east.hp > 0 && !east.dying && east.pendingDamage < east.hp);
	}

	private static final List<Rule> STRATEGY_TWO_RULES = strategyTwoRules();

	private static List<Rule> strategyTwoRules()
	{
		List<Rule> rules = new ArrayList<>();
		for (Rule r : RULES)
		{
			if ("East big claw special".equals(r.name)) continue;
			if ("South chin 3".equals(r.name))
				r = new Rule("South crossbows 3", r.wave, r.lane, r.slot, r.big, Weapon.PIPE, r.first, r.last,
					r.priority, r.stage.getX(), r.stage.getY(), false);
			rules.add(r);
		}
		return Collections.unmodifiableList(rules);
	}

	static List<Rule> rules(Room room) { return room.strategyTwo() ? STRATEGY_TWO_RULES : RULES; }

	boolean tomeSpecialAvailable(Room room, Decision action, int tick)
	{
		if (action.target == null || action.weapon != Weapon.EYE || action.special || room.specialEnergy < 500) return false;
		Crab c = action.target;
		if (room.wave >= 24 && c.wave == 24 && c.big && (c.lane == Lane.WEST || c.lane == Lane.SOUTH))
			return !waveTwentyFourTomeSpecial;
		if (room.wave < 7 || room.wave >= 20 || preCapTomeSpecials >= 2) return false;
		// The named west11 special is spent even when it misses. Ordinary follow-ups
		// finish this parent; the flexible special belongs to another target.
		if (c.wave == 11 && c.big && c.lane == Lane.WEST) return !westElevenTomeSpecial;
		// Keep one full special for west11. Prefer consuming its stored attacks before
		// the flexible special, but do not carry that quota past the final pre-cap mage work.
		if (!westElevenTomeSpecial && (preCapTomeSpecials >= 1 || room.specialEnergy < 1000)) return false;
		if (room.tomeCharges > 0 && (!westElevenTomeSpecial || room.wave < 17)) return false;
		if (room.tomeCharges > 0 && !reservesWaveTwentyFour(room, tick)) return false;
		long magic = room.crabs.stream().filter(target -> target.hp > 0 && !target.dying && !target.nulled
			&& target.style == Style.MAGIC && !target.awaitingHit(Math.max(room.ready, target.born))
			&& target.pendingDamage < target.hp).count();
		return magic >= (westElevenTomeSpecial ? 2 : 3);
	}


	private boolean reservesWaveTwentyFour(Room room, int now)
	{
		if (room.specialEnergy >= 1000) return true;
		int tick = Math.max(now, room.ready);
		int spawn = room.spawns[room.wave];
		if (spawn < 0 || room.specialRegenInterval <= 0) return false;
		// Future population retries can only postpone wave24. Reserve against its
		// earliest possible admission, without assuming Death Charge or future kills.
		int earliest = spawn + WaveSchedule.delayAfter(room.wave);
		if (earliest < tick) earliest += ((tick - earliest + 3) / 4) * 4;
		for (int wave = room.wave + 1; wave < 24; wave++) earliest += WaveSchedule.delayAfter(wave);
		int restores = room.specialRegenAt > tick
			? Math.max(0, 1 + Math.floorDiv(earliest - room.specialRegenAt, room.specialRegenInterval))
			: Math.max(0, (earliest - tick) / room.specialRegenInterval);
		return room.specialEnergy - 500 + restores * 100 >= 500;
	}

	private Decision strategyTwoPriority(Room room, int tick)
	{
		// Preserve the opening order while taking the south3 shot with the six-tile crossbows.
		if (room.wave >= 3 && room.wave <= 4 && completed.contains("Opening east") && !completed.contains("South crossbows 3"))
			for (Crab c : room.crabs)
				if (c.wave == 3 && c.lane == Lane.SOUTH && c.slot == 'E' && !c.big)
				{
					Decision shot = strategyTwoAttack(room, tick, c, Weapon.PIPE, "South crossbows 3", 4);
					if (shot != null) return shot;
				}
		// Keep the existing south7 bow before spending its five-tick window on magic support.
		if (room.wave == 7 && !completed.contains("South bow 7"))
			for (Crab c : room.crabs)
				if (c.big && c.wave == 7 && c.lane == Lane.SOUTH && c.style == Style.RANGE)
				{
					Decision bow = strategyTwoAttack(room, tick, c, Weapon.BOW, "South bow 7", 4);
					if (bow != null) return bow;
				}
		if (room.wave >= 7 && room.wave <= 9)
			for (int wave : new int[] {7, 6})
				for (Crab c : room.crabs)
					if (!c.big && c.wave == wave && c.style == Style.MAGIC
						&& (wave == 7 && c.lane == Lane.SOUTH || wave == 6 && c.lane == Lane.WEST))
					{
						Decision shot = strategyTwoAttack(room, tick, c, Weapon.EYE, "Tome " + c.lane + " " + wave, 48);
						if (shot != null) return shot;
					}
		if (room.wave >= 11 && room.wave < 20)
			for (Crab c : room.crabs)
				if (c.big && c.wave == 11 && c.lane == Lane.WEST && c.style == Style.MAGIC)
				{
					Decision shot = strategyTwoAttack(room, tick, c, Weapon.EYE, "West tome big 11", 48);
					if (shot != null) return shot;
				}
		if (room.wave >= 24 && room.wave < 30)
		{
			for (Lane lane : new Lane[] {Lane.WEST, Lane.SOUTH})
				for (Crab c : room.crabs)
					if (c.big && c.wave == 24 && c.lane == lane)
					{
						Weapon weapon = c.style == Style.RANGE && lane == Lane.WEST ? Weapon.PIPE
							: c.style == Style.MAGIC ? Weapon.EYE : null;
						if (weapon == null) continue;
						Decision shot = strategyTwoAttack(room, tick, c, weapon, lane == Lane.WEST
							? weapon == Weapon.PIPE ? "West big 24" : "West tome big 24" : "South tome big 24", 48);
						if (shot != null) return shot;
					}
		}
		return null;
	}

	private Decision strategyTwoAttack(Room room, int tick, Crab crab, Weapon weapon, String rule, int lastAge)
	{
		if (crab.hp <= 0 || crab.dying || crab.nulled || crab.awaitingHit(tick) || crab.claimed(tick)
			|| tick - crab.born > lastAge) return null;
		List<Candidate> options = new ArrayList<>();
		add(options, room, null, new Decision(crab, weapon, room.player, false, rule, rule), 20000, tick, crab.born + lastAge);
		if (options.isEmpty()) return null;
		Candidate first = options.get(0);
		Decision shot = first.decision;
		if (first.at <= tick && !room.obstructed.contains(crab.key))
			return new Decision(crab, weapon, first.position, false, rule, rule);
		Decision move = new Decision(null, weapon, first.position, false, null, "Prepare " + rule + " @" + first.at);
		move.approach = crab;
		return move;
	}

	boolean scratchedEastSeven() { return completed.contains("East 7 scratch"); }

	boolean completedBeforeEastSix() { return completed.contains("Clear before East 6 split"); }

	boolean committed(Decision decision, int tick) { return intent.matches(decision.target.key, decision.weapon, tick); }

	boolean confirmedFollowup(Decision decision, int tick)
	{
		Crab crab = decision.target;
		return crab.key == latestAttack && crab.hp > 0 && !crab.dying && !crab.nulled
			&& !crab.claimed(tick) && !crab.awaitingHit(tick)
			&& (crab.pendingDamage >= 0 || crab.ownHitUntil <= tick);
	}

	private Decision choose(Room room, int tick)
	{
		if (room.wave == 0) return prepare(Weapon.BOW, tile(3292, 4249), "Opening setup");
		if (room.wave == 1 && completed.contains("Opening west"))
			return staging(room, null, "Cross east after the west bow");
		Decision westFiveStage = openingWestFiveStage(room, tick);
		if (westFiveStage != null) return westFiveStage;
		if (room.strategyTwo() && room.wave >= 30) room.cleanup = finalPacketFinished(room, tick);
		else if (room.wave == 31 && finalPacketFinished(room, tick)) room.cleanup = true;
		Decision changed = room.strategyTwo() ? strategyTwoPriority(room, tick) : null;
		if (changed != null) return changed;
		Decision sparePipe = spareWaveTenPipe(room, tick);
		if (sparePipe != null) return sparePipe;
		Decision east21Pipe = east21SurvivorPipe(room, tick);
		if (east21Pipe != null) return east21Pipe;
		Decision west30 = finishOriginalWest30(room, tick);
		if (west30 != null) return west30;
		Reservation next = reservation(room, tick);
		if (room.wave < 20)
		{
			Decision planned = preCap.decide(room, tick, next);
			return preCap.beforeEastSixSplit(room, tick, planned);
		}
		Crab lastLiving = room.wave == 31 ? lastLiving(room) : null;
		List<Candidate> candidates = new ArrayList<>();
		boolean afterWest20Bow = room.wave == 20 && completed.contains("West bow flicker 20");
		int uncoveredRangers = room.wave == 25 || room.wave == 26 ? uncoveredRangers(room, tick) : 0;
		for (Crab crab : room.crabs)
		{
			int age = tick - crab.born;
			boolean recoverEast14 = east14Recovery(crab, room, age);
			if (crab.hp <= 0 || crab.dying || crab.nulled || avoidedOriginalMelee(crab) || savedMagePrimary(crab, tick)
				|| crab != lastLiving && crab.claimed(tick) || crab.awaitingHit(tick)
				|| age >= 49 || crab.big && crab.wave < 20 && room.wave < 29
					&& !(room.wave == 20 && (crab.wave == 18 || crab.wave == 19)) && !recoverEast14) continue;
			if (southPrepParent(crab, 25) && (age < 5 || !opened(crab) && room.wave < 27
				&& (uncoveredRangers < 2 || uncoveredRangers > 3))) continue;
			for (Rule rule : rules(room))
			{
				if (rule.wave == 29 && freshSplitInReach(room, tick)) continue;
				if (completed.contains(rule.name) || !scheduledTarget(rule, room, crab) || age < rule.first || age > rule.last
					|| !RangerFlickers.matchesNext(crab, rule.weapon.style, tick)) continue;
				// Optional/deferred packets do not outrank fresh ranged smalls.
				int score = (rule.priority == 0 ? 20000 : rule.priority == 1 ? 13000 : 7000)
					- (crab.born + rule.last - tick) * 25 - age;
				// The final east ranger keeps its urgency while its named packet protects it.
				if ("East range 31".equals(rule.name)) score += 10000;
				// Either south small can center the explosion. Keep east when both are equally early.
				if (rule == SOUTH_CHIN_30 && crab.slot == 'E') score++;
				Decision action = new Decision(crab, rule.weapon, rule.stage,
					rule.special && room.specialEnergy >= 500, rule.name, rule.name);
				add(candidates, room, next, action, score, tick, crab.born + rule.last);
			}
			// A scheduled identity must not be killed prematurely as generic filler.
			if (dimmed(room, crab) || protectedPacket(crab, tick)) continue;
			Weapon weapon = null;
			int score = 0;
			boolean localCleanupMelee = false;
			if (!crab.big && crab.style == Style.RANGE)
			{
				weapon = Weapon.PIPE;
				score = 9000 - age * 90 + (8 - Math.min(8, crab.hp)) * 8;
				// Finish final-wave lane rangers before their permanent melee flicker.
				if (room.wave == 31 && crab.wave == 31 && crab.lane != Lane.SPLIT && age < 26) score += 10000;
				long cluster = room.crabs.stream().filter(c -> !c.big && !c.dying && !c.nulled && c.style == Style.RANGE
					&& !c.claimed(tick) && !dimmed(room, c)
					&& (!afterWest20Bow || !c.awaitingHit(tick))
					&& c.point.distanceTo(crab.point) <= 1).count();
				boolean savedSplash = room.crabs.stream().anyMatch(c -> !c.dying && !c.nulled
					&& c.style == Style.RANGE && (savedMagePrimary(c, tick) || optionalWest27(c))
					&& c.point.distanceTo(crab.point) <= 1);
				if (cluster >= 2 && age < 18 && !savedSplash) { weapon = Weapon.CHIN; score += (int) cluster * 180; }
			}
			else if (crab.big && (recoverEast14 || assignedBig(crab, room, age)
				|| strategyTwoCleanup(room) && crab.style != Style.MELEE))
			{
				weapon = crab.style == Style.RANGE ? Weapon.PIPE : crab.style == Style.MAGIC ? Weapon.EYE
					: crab.wave == 6 || room.wave == 20 && crab.wave == 20 && crab.lane == Lane.WEST
						&& completed.contains("West bow flicker 20") && opened.contains(crab.key)
						&& age >= 7 && age <= 12 && crab.pendingDamage >= 0
						&& room.ready <= crab.born + 12
						&& crab.distance(room.player) <= 3 + 2 * Math.min(3, Math.max(0, room.ready - tick))
						&& !room.obstructed.contains(crab.key) ? Weapon.SULPHUR : null;
				score = (room.wave == 20 && crab.wave == 19 ? 14000
					: requiredMageBackup(crab, room, age) ? 8000 : partnerMagicBig(crab, room, age) ? 1200 : room.wave == 20 && crab.wave == 18 ? 18000
					: room.cleanup && crab.wave >= 30 ? 16000 : opened.contains(crab.key) && age < 14 ? 14000
					: recoverEast14 ? 12500 : 6800) - age * 40;
				if (southPrepParent(crab, 25) || southPrepParent(crab, 27) && age >= 7)
					score = (opened(crab) ? 15600 : 14200) - age * 40;
				if (south20NullRescue(crab, room, tick)) score = 12000 - age * 10;
			}
			else if (!crab.big && crab.style == Style.MAGIC && !magePacket(crab, tick))
			{
				weapon = Weapon.EYE;
				score = 5500 - age * 85;
			}
			else if (!crab.big && crab.style == Style.MELEE)
			{
				localCleanupMelee = next == null && localCleanupMelee(room, crab, tick);
				if (crab.distance(room.player) <= 1 || localCleanupMelee)
				{
					weapon = Weapon.SULPHUR;
					// Equal the ordinary Eye preference when the observed mage can cover it.
					score = 1500 - age * 80 + (localCleanupMelee ? 4000 : 0);
				}
			}
			if (weapon == null || !RangerFlickers.matchesNext(crab, weapon.style, tick)) continue;
			Decision filler = new Decision(crab, weapon, CENTER, false, null, localCleanupMelee ? "Local red while the mage can Eye"
				: "Recent " + crab.style + (crab.big ? " big" : " small"));
			add(candidates, room, next, filler, score, tick, crab.born + 48);
		}
		if (candidates.isEmpty() && (room.wave == 21 || room.wave == 22) && tick >= room.ready)
		{
			// Mage can no longer damage South20 after its permanent range change.
			// Only a literal spare, immediately local Pipe fits; existing work and packets stay first.
			for (Crab crab : room.crabs)
			{
				int age = tick - crab.born;
				if (!crab.big || crab.wave != 20 || crab.lane != Lane.SOUTH || age < 26 || age >= 49
					|| crab.style != Style.RANGE || crab.hp <= 0 || crab.dying || crab.nulled
					|| crab.claimed(tick) || crab.pendingDamage < 0 || crab.awaitingHit(tick)
					|| room.obstructed.contains(crab.key) || crab.distance(room.player) > room.range(Weapon.PIPE)) continue;
				long replacements = room.crabs.stream().filter(c -> c != crab && c.big
					&& (c.dying || c.hp <= 0 || c.pendingDamage >= c.hp && c.hp > 0)).count();
				// One parent becomes two children; allow known other deaths within the raised cap.
				if (room.crabs.size() + 1 + replacements >= 24) continue;
				Decision backup = new Decision(crab, Weapon.PIPE, room.player, false, null, "Idle permanent-range South20 backup");
				add(candidates, room, next, backup, 100, tick, tick);
			}
		}

		if (candidates.isEmpty() && room.wave >= 20 && room.wave < 29)
		{
			// Keep the lane assignments first; spare cooldown can finish an older big.
			for (Crab crab : room.crabs)
			{
				if (!crab.big || crab.wave >= 20 || crab.dying || crab.nulled || crab.claimed(tick)
					|| crab.awaitingHit(tick) || tick - crab.born >= 49 || crab.style == Style.MELEE) continue;
				if (crab.wave == 18 && (crab.style != Style.RANGE && !(room.wave == 20 && crab.style == Style.MAGIC
					&& tick - crab.born >= 26) || !wave18Available(crab, room, tick))) continue;
				Weapon weapon = crab.style == Style.RANGE ? Weapon.PIPE : Weapon.EYE;
				if (!RangerFlickers.matchesNext(crab, weapon.style, tick)) continue;
				Decision action = new Decision(crab, weapon, CENTER, false, null, "Spare time on old big");
				add(candidates, room, next, action, 100, tick, crab.born + 48);
			}
		}
		if (candidates.isEmpty() && lastLiving != null && !dimmed(room, lastLiving)
			&& !lastLiving.nulled && !lastLiving.awaitingHit(tick) && tick - lastLiving.born < 49)
		{
			Weapon weapon = lastLiving.style == Style.RANGE ? Weapon.PIPE
				: lastLiving.style == Style.MAGIC ? Weapon.EYE : Weapon.SULPHUR;
			if (RangerFlickers.matchesNext(lastLiving, weapon.style, tick))
			{
				Decision helper = new Decision(lastLiving, weapon, CENTER, false, null, "Last living cleanup target");
				add(candidates, room, next, helper, 1500, tick, lastLiving.born + 48);
			}
		}

		if (candidates.isEmpty() && room.wave == 31 && next == null)
		{
			// Spend otherwise idle cleanup time helping the partner with fresh melee.
			for (Crab crab : room.crabs)
			{
				int age = tick - crab.born;
				if (dimmed(room, crab) || crab.hp <= 0 || crab.dying || crab.nulled || age >= 49
					|| crab.claimed(tick) || crab.awaitingHit(tick)
					|| !RangerFlickers.matchesNext(crab, Style.MELEE, tick)) continue;
				Decision helper = new Decision(crab, Weapon.SULPHUR, CENTER, false, null, "Idle melee cleanup helper");
				add(candidates, room, next, helper, 1500 - age * 80, tick, crab.born + 48);
			}
		}

		if (room.wave >= 30)
		{
			for (Crab crab : room.crabs)
			{
				int age = tick - crab.born;
				if (!freshCleanup(room, crab) || !crab.partnerNulled || crab.hp <= 0 || crab.dying || crab.nulled
					|| age >= 49 || crab.awaitingHit(tick)) continue;
				Rule rule = RULES.stream().filter(r -> !completed.contains(r.name) && r.matches(crab)
					&& age >= r.first && age <= r.last && r.weapon.style == crab.style)
					.min(Comparator.comparingInt(r -> r.priority)).orElse(null);
				Weapon weapon = rule != null ? rule.weapon : crab.style == Style.RANGE ? Weapon.PIPE
					: crab.style == Style.MAGIC ? Weapon.EYE : Weapon.SULPHUR;
				if (!RangerFlickers.matchesNext(crab, weapon.style, tick)) continue;
				Decision rescue = new Decision(crab, weapon, rule == null ? CENTER : rule.stage, false,
					rule == null ? null : rule.name, "Partner NULL cleanup rescue");
				add(candidates, room, next, rescue, 25000 - age * 40, tick, crab.born + 48);
			}
			if (!strategyTwoCleanup(room)) prioritizeCleanupRescue(candidates, room);
		}

		if (candidates.isEmpty() && (room.wave == 27 || room.wave == 28))
		{
			// Vetted rangers spend otherwise spare pipe ticks on this late ranged parent.
			for (Crab crab : room.crabs)
			{
				int age = tick - crab.born;
				if (crab.wave != 23 || crab.lane != Lane.EAST || !crab.big || age < 26 || age >= 49
					|| crab.hp <= 0 || crab.dying || crab.nulled || crab.claimed(tick) || crab.awaitingHit(tick)
					|| !RangerFlickers.matchesNext(crab, Style.RANGE, tick)) continue;
				Decision optional = new Decision(crab, Weapon.PIPE, CENTER, false, null, "Spare pipe on east23 parent");
				add(candidates, room, next, optional, 100, tick, crab.born + 48);
			}
		}

		Candidate best = choosePostCapTask(room, tick, next, candidates);
		if (best == null)
		{
			Decision eastRow = prepareEast21Row(room, tick, next, null);
			return eastRow != null ? eastRow : staging(room, next, "Reserve next packet");
		}
		Decision eastRow = prepareEast21Row(room, tick, next, best);
		if (eastRow != null) return eastRow;
		Decision eastFollowup = prepareEast21Followup(room, tick, best);
		if (eastFollowup != null) return eastFollowup;
		Decision close = closeCleanupEye(room, tick, next, best);
		Decision splitStage = cleanupSplitFiringStage(room, tick, next, best, close == null ? best.position : close.tile);
		if (splitStage != null) return splitStage;
		Decision redStage = cleanupRedFiringStage(room, tick, next, best, close == null ? best.position : close.tile);
		if (redStage != null) return redStage;
		if (close != null) return close;
		if (best.at <= tick && !room.obstructed.contains(best.decision.target.key))
		{
			return best.decision;
		}
		Decision action = best.decision;
		Decision approach = prepare(action.weapon, best.position,
			"Plan " + action.weapon + " #" + action.target.index + " @" + best.at + ": " + action.reason);
		approach.approach = action.target;
		return approach;
	}

	private static List<Tile> packetRunTiles(Tile from)
	{
		List<Tile> tiles = new ArrayList<>();
		Set<Tile> seen = new HashSet<>();
		tiles.add(from); seen.add(from);
		for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++)
		{
			Tile step = from.dx(dx).dy(dy);
			if (!cleanupStep(from, step)) continue;
			if (seen.add(step)) tiles.add(step);
			for (int sx = -1; sx <= 1; sx++) for (int sy = -1; sy <= 1; sy++)
			{
				Tile end = step.dx(sx).dy(sy);
				if (cleanupStep(step, end) && seen.add(end)) tiles.add(end);
			}
		}
		return tiles;
	}

	private static int east21Progress(Tile tile)
	{
		return Math.abs(tile.getY() - 4248) * 100 + Math.abs(3301 - tile.getX());
	}

	private Decision prepareEast21Row(Room room, int tick, Reservation next, Candidate planned)
	{
		if (room.wave != 20 || next == null || !"East chin 21".equals(next.rule.name) || tick >= next.due) return null;
		if (planned != null && (tick >= room.ready || planned.at != room.ready || planned.decision.weapon != Weapon.PIPE
			|| room.obstructed.contains(planned.decision.target.key))) return null;
		if (planned != null && room.crabs.stream().anyMatch(c -> c != planned.decision.target && c.big
			&& c.hp > 0 && !c.dying && !c.nulled && (c.pendingDamage < 0 || c.pendingDamage < c.hp)
			&& (c.wave == 18 || c.wave == 19 || c.wave == 20 && c.lane == Lane.WEST && tick <= c.born + 12))) return null;
		Tile target = planned == null ? null : planned.decision.target.positionAt(tick, planned.at + 1);
		Tile best = room.player;
		int score = east21Progress(best);
		for (Tile tile : packetRunTiles(room.player))
		{
			if (tile.getX() < room.player.getX() || east21Progress(tile) >= score) continue;
			if (planned != null && (AttackTiming.distance(tile, target, planned.decision.target.big) > room.range(Weapon.PIPE)
				|| !clearPartnerEyeStrip(tile, target)
				|| planned.at + Math.max(room.cooldown(Weapon.PIPE), (tile.distanceTo(next.rule.stage) + 1) / 2) > next.due)) continue;
			best = tile; score = east21Progress(tile);
		}
		if (best.equals(room.player)) return null;
		if (planned == null) return prepare(Weapon.CHIN, best, "Enter the East21 lane row before @" + next.due);
		groundPlanTarget = planned.decision.target;
		return prepare(Weapon.PIPE, best, "Stage East21 while keeping PIPE #" + groundPlanTarget.index + " @" + planned.at);
	}

	private Decision prepareEast21Followup(Room room, int tick, Candidate next)
	{
		int birth = room.spawns[21];
		Crab target = next.decision.target;
		if (room.wave != 21 || birth < 0 || tick >= room.ready || room.ready > birth + 3 || next.at != room.ready
			|| !completed.contains("East chin 21") || target.big || target.wave != 21 || target.lane != Lane.EAST
			|| next.decision.weapon != Weapon.PIPE && next.decision.weapon != Weapon.CHIN
			|| room.obstructed.contains(target.key)) return null;
		Tile barrier = tile(3301, Math.max(4248, Math.min(4249, room.player.getY())));
		Tile atShot = target.positionAt(tick, next.at + 1);
		if (barrier.equals(room.player) || !packetRunTiles(room.player).contains(barrier)
			|| AttackTiming.distance(barrier, atShot, false) > room.range(next.decision.weapon)) return null;
		groundPlanTarget = target;
		return prepare(next.decision.weapon, barrier,
			"Barrier for the East21 follow-up #" + target.index + " @" + next.at);
	}

	private static int cardinalSteps(Tile from, Tile target)
	{
		int best = Integer.MAX_VALUE;
		Tile[] edges = {target.dx(-1), target.dx(1), target.dy(-1), target.dy(1)};
		for (Tile edge : edges)
			if (edge.getX() >= 3290 && edge.getX() <= 3301 && edge.getY() >= 4243 && edge.getY() <= 4254)
				best = Math.min(best, from.distanceTo(edge));
		return best;
	}

	private static boolean cleanupWalkable(Tile tile)
	{
		int x = tile.getX(), y = tile.getY();
		return x >= 3290 && x <= 3301 && y >= 4243 && y <= 4254
			&& !((x <= 3291 || x >= 3300) && (y <= 4244 || y >= 4253));
	}

	private static boolean cleanupStep(Tile from, Tile to)
	{
		return cleanupWalkable(to) && (from.getX() == to.getX() || from.getY() == to.getY()
			|| cleanupWalkable(tile(from.getX(), to.getY())) && cleanupWalkable(tile(to.getX(), from.getY())));
	}

	private static boolean meleeRunFits(Tile from, Tile target)
	{
		if (Math.abs(from.getX() - target.getX()) + Math.abs(from.getY() - target.getY()) == 1) return true;
		for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++)
		{
			Tile step = from.dx(dx).dy(dy);
			if (!cleanupStep(from, step)) continue;
			if (Math.abs(step.getX() - target.getX()) + Math.abs(step.getY() - target.getY()) == 1) return true;
			for (int sx = -1; sx <= 1; sx++) for (int sy = -1; sy <= 1; sy++)
			{
				Tile end = step.dx(sx).dy(sy);
				if (cleanupStep(step, end) && Math.abs(end.getX() - target.getX()) + Math.abs(end.getY() - target.getY()) == 1) return true;
			}
		}
		return false;
	}

	private static boolean clearPartnerEyeStrip(Tile from, Tile target)
	{
		// Both endpoints in a central strip keep the entire ray away from all four pillars.
		return from.getY() >= 4245 && from.getY() <= 4252 && target.getY() >= 4245 && target.getY() <= 4252
			|| from.getX() >= 3292 && from.getX() <= 3299 && target.getX() >= 3292 && target.getX() <= 3299;
	}

	private boolean localCleanupMelee(Room room, Crab red, int tick)
	{
		if (!room.cleanup || room.wave != 31 || tick < room.ready || room.magePosition == null || room.mageReady > tick
			|| room.mageWeaponId != 31113 && room.mageWeaponId != 27275
			|| !freshCleanup(room, red) || red.pendingDamage < 0 || red.pendingDamage >= red.hp
			|| !meleeRunFits(room.player, red.point) || cardinalSteps(room.magePosition, red.point) < 5
			|| !red.positionAt(tick, tick + 1).equals(red.point) || room.obstructed.contains(red.key)) return false;
		return room.crabs.stream().anyMatch(blue -> blue != red && !blue.big && blue.hp > 0 && !blue.dying
			&& !blue.nulled && !blue.partnerNulled && freshCleanup(room, blue) && blue.pendingDamage >= 0
			&& blue.pendingDamage < blue.hp && !blue.claimed(tick) && !blue.awaitingHit(tick)
			&& RangerFlickers.matchesNext(blue, Style.MAGIC, tick) && !room.obstructed.contains(blue.key)
			&& blue.distance(room.player) <= room.range(Weapon.EYE) + 2 && blue.distance(room.magePosition) <= room.range(Weapon.EYE)
			&& clearPartnerEyeStrip(room.magePosition, blue.point));
	}

	private Decision cleanupSplitFiringStage(Room room, int tick, Reservation next, Candidate planned, Tile usual)
	{
		Decision action = planned.decision;
		Crab target = action.target;
		if (room.wave != 31 || room.spawns[29] < 0 || tick >= room.ready || planned.at != room.ready
			|| room.ready - tick > 3 || next != null && !next.rule.name.equals(action.rule)
			|| target.big || !freshCleanup(room, target)
			|| action.weapon != Weapon.PIPE && action.weapon != Weapon.EYE
			|| target.pendingDamage < 0 || target.pendingDamage >= target.hp || room.obstructed.contains(target.key)) return null;
		Tile firingTarget = target.positionAt(tick, planned.at + 1);
		int flightRange = action.weapon == Weapon.EYE && usual.distanceTo(firingTarget) <= 2 ? 2 : room.range(action.weapon);
		List<Tile> reachable = new ArrayList<>();
		Set<Tile> seen = new HashSet<>();
		reachable.add(room.player); seen.add(room.player);
		int begin = 0, end = 1;
		for (int step = 0; step < 2 * (room.ready - tick); step++)
		{
			for (int i = begin; i < end; i++)
				for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++)
				{
					Tile from = reachable.get(i), to = from.dx(dx).dy(dy);
					if (cleanupStep(from, to) && seen.add(to)) reachable.add(to);
				}
			begin = end; end = reachable.size();
		}
		Tile best = null;
		Crab arriving = null;
		int arrival = -1, bestValue = Integer.MIN_VALUE;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.lane == Lane.SPLIT || !(parent.wave == 26 && parent.lane == Lane.EAST
				|| parent.wave == 27 && (parent.lane == Lane.WEST || parent.lane == Lane.EAST)
				|| parent.wave == 30 && (parent.lane == Lane.WEST || parent.lane == Lane.EAST))) continue;
			int birth = parent.splitAt;
			if (birth <= tick)
			{
				// The untouched optional parents are beyond every attack window.
				// Their fixed expiry is observable without predicting a damage roll.
				if (parent.wave == 30 || tick - parent.born < 49 || opened(parent) || parent.hp <= 0 || parent.dying
					|| parent.pendingDamage != 0 || parent.claimed(tick)
					|| !parent.positionAt(tick, tick + 1).equals(parent.point)) continue;
				birth = parent.born + 55;
			}
			if (birth <= tick || birth > planned.at + 3 || birth <= room.spawns[29]) continue;
			int partner = room.magePosition != null && room.mageReady <= birth + 2
				? splitDistance(room.magePosition, parent.point) : Integer.MAX_VALUE;
			int before = Math.min(splitDistance(usual, parent.point), partner);
			for (Tile tile : reachable)
			{
				if (!clearPartnerEyeStrip(tile, firingTarget) || tile.distanceTo(firingTarget) > flightRange) continue;
				int after = Math.min(splitDistance(tile, parent.point), partner);
				if (before - after < 2) continue;
				int value = (before - after) * 100 - after * 5 - (birth - tick) - room.player.distanceTo(tile);
				if (value > bestValue) { bestValue = value; best = tile; arriving = parent; arrival = birth; }
			}
		}
		if (best == null) return null;
		groundPlanTarget = target;
		return prepare(action.weapon, best, "Stage for cleanup split; " + action.weapon + " #" + target.index
			+ " @" + planned.at + "; children of #" + arriving.index + " @" + arrival);
	}

	private static int splitDistance(Tile from, Tile anchor)
	{
		return Math.max(from.distanceTo(anchor), from.distanceTo(anchor.dx(1).dy(1)));
	}

	private Decision cleanupRedFiringStage(Room room, int tick, Reservation next, Candidate planned, Tile usual)
	{
		Decision action = planned.decision;
		Crab target = action.target;
		if (room.wave != 31 || room.spawns[29] < 0 || tick >= room.ready || planned.at != room.ready
			|| room.ready - tick > 3 || next != null && !next.rule.name.equals(action.rule)
			|| target.big || !freshCleanup(room, target)
			|| action.weapon != Weapon.PIPE && action.weapon != Weapon.EYE
			|| target.pendingDamage < 0 || target.pendingDamage >= target.hp || room.obstructed.contains(target.key)) return null;
		Tile firingTarget = target.positionAt(tick, planned.at + 1);
		int flightRange = action.weapon == Weapon.EYE && usual.distanceTo(firingTarget) <= 2 ? 2 : room.range(action.weapon);
		List<Tile> reachable = new ArrayList<>();
		Set<Tile> seen = new HashSet<>();
		reachable.add(room.player); seen.add(room.player);
		int begin = 0, end = 1;
		for (int step = 0; step < 2 * (room.ready - tick); step++)
		{
			for (int i = begin; i < end; i++)
				for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++)
				{
					Tile from = reachable.get(i), to = from.dx(dx).dy(dy);
					if (cleanupStep(from, to) && seen.add(to)) reachable.add(to);
				}
			begin = end; end = reachable.size();
		}
		Tile best = null;
		Crab stagedRed = null;
		int bestValue = Integer.MIN_VALUE;
		for (Crab red : room.crabs)
		{
			if (red.big || red.lane != Lane.SPLIT || red.hp <= 0 || red.dying || red.nulled
				|| !freshCleanup(room, red) || red.pendingDamage < 0 || red.pendingDamage >= red.hp
				|| red.claimed(tick) || red.awaitingHit(tick) || tick - red.born >= 44
				|| !RangerFlickers.matchesNext(red, Style.MELEE, tick)
				|| !red.positionAt(tick, tick + 1).equals(red.point)) continue;
			int partner = !red.partnerNulled && room.magePosition != null && room.mageReady <= planned.at + room.cooldown(action.weapon)
				? cleanupContactDistance(room.magePosition, red.point) : Integer.MAX_VALUE;
			int before = Math.min(cleanupContactDistance(usual, red.point), partner);
			// Ordinary post-shot cooldown can already cover this many ground steps.
			if (before <= 2 * room.cooldown(action.weapon)) continue;
			for (Tile tile : reachable)
			{
				if (!clearPartnerEyeStrip(tile, firingTarget) || tile.distanceTo(firingTarget) > flightRange
					|| !clearPartnerEyeStrip(tile, red.point)) continue;
				int after = Math.min(cleanupContactDistance(tile, red.point), partner);
				if (after > 2 || before - after < 2) continue;
				int value = (before - after) * 20 - after * 40 - room.player.distanceTo(tile);
				if (value > bestValue) { bestValue = value; best = tile; stagedRed = red; }
			}
		}
		if (best == null) return null;
		groundPlanTarget = target;
		return prepare(action.weapon, best, "Stage beside cleanup red; " + action.weapon + " #" + target.index
			+ " @" + planned.at + "; red #" + stagedRed.index);
	}

	private static int cleanupContactDistance(Tile from, Tile target)
	{
		return java.util.Arrays.stream(new Tile[] {target.dx(-1), target.dx(1), target.dy(-1), target.dy(1)})
			.filter(RangerStrategy::cleanupWalkable).mapToInt(from::distanceTo).min().orElse(100);
	}

	private Decision closeCleanupEye(Room room, int tick, Reservation next, Candidate planned)
	{
		Crab target = planned.decision.target;
		if (!room.cleanup || room.wave != 31 || next != null || tick >= room.ready || planned.at != room.ready
			|| planned.decision.weapon != Weapon.EYE || target.big || target.lane != Lane.SPLIT
			|| room.obstructed.contains(target.key) || target.distance(room.player) <= 2) return null;
		Tile close = AttackTiming.attackTile(room.player, target.point, false, 2);
		if ((room.player.distanceTo(close) + 1) / 2 > room.ready - tick) return null;
		// Keep the same ready tick and use a ground click so the adapter does not
		// replace this shorter projectile position with its nearest legal Eye square.
		groundPlanTarget = target;
		return prepare(Weapon.EYE, close, "Close during cleanup cooldown for Eye #" + target.index + " @" + planned.at);
	}

	private Decision finishOriginalWest30(Room room, int tick)
	{
		if (room.wave < 30) return null;
		// Reserve the first-green south throw even if wave 31 has already started.
		if (!completed(SOUTH_CHIN_30) && room.crabs.stream().anyMatch(c -> SOUTH_CHIN_30.matches(c)
			&& c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick) && tick <= c.born + SOUTH_CHIN_30.last)) return null;
		Crab parent = room.crabs.stream().filter(c -> c.big && c.wave == 30 && c.lane == Lane.WEST
			&& c.hp > 0 && !c.dying && !c.nulled && !c.claimed(tick) && !c.awaitingHit(tick)
			&& tick - c.born < 49 && (completed(SOUTH_CHIN_30) || tick - c.born >= 7))
			.findFirst().orElse(null);
		if (parent == null) return null;
		// This original parent is required after the south chin, including across the dim.
		// Its RMRM flicker returns to range at age 7 and becomes melee at age 26.
		List<Candidate> choices = new ArrayList<>();
		for (Weapon weapon : new Weapon[] {Weapon.PIPE, Weapon.EYE, Weapon.SULPHUR})
			add(choices, room, null, new Decision(parent, weapon, WEST_PIPE_30.stage, false,
				null, "Finish original West30 after the south chin"), 30000, tick, parent.born + 48, true);
		Candidate best = choices.stream().min(Comparator.comparingInt((Candidate c) -> c.at)
			.thenComparingInt(c -> room.cooldown(c.decision.weapon))).orElse(null);
		if (best == null) return null;
		if (best.at <= tick && !room.obstructed.contains(parent.key)) return best.decision;
		Decision approach = prepare(best.decision.weapon, best.position, "Prepare original West30 finish @" + best.at);
		approach.approach = parent;
		return approach;
	}

	private static Crab lastLiving(Room room)
	{
		Crab last = null;
		for (Crab crab : room.crabs)
		{
			if (crab.hp <= 0 || crab.dying) continue;
			if (last != null) return null;
			last = crab;
		}
		return last;
	}

	private static void prioritizeCleanupRescue(List<Candidate> candidates, Room room)
	{
		int earliest = candidates.stream().mapToInt(c -> c.at).min().orElse(Integer.MAX_VALUE);
		if (candidates.stream().noneMatch(c -> c.at == earliest && freshCleanup(room, c.decision.target) && c.decision.target.partnerNulled)) return;
		boolean protectedWork = candidates.stream().anyMatch(c -> c.at == earliest && protectedCleanupWork(c));
		candidates.removeIf(c -> c.at == earliest && (protectedWork ? !protectedCleanupWork(c) : !freshCleanup(room, c.decision.target) || !c.decision.target.partnerNulled));
	}

	private static boolean protectedCleanupWork(Candidate candidate)
	{
		Decision decision = candidate.decision;
		if (decision.rule != null && RULES.stream().anyMatch(r -> r.priority <= 1 && r.name.equals(decision.rule))) return true;
		Crab crab = decision.target;
		return !crab.big && crab.wave == 31 && crab.lane != Lane.SPLIT
			&& decision.weapon.style == Style.RANGE && candidate.at - crab.born < 26;
	}

	private boolean protectedPacket(Crab crab, int tick)
	{
		return RULES.stream().anyMatch(r -> r.priority <= 1 && !completed.contains(r.name)
			&& r.matches(crab) && tick - crab.born <= r.last);
	}

	private static boolean freshCleanup(Room room, Crab crab)
	{
		return WaveSchedule.freshForCleanup(room.spawns[29], crab.wave, crab.born);
	}

	private static boolean dimmed(Room room, Crab crab)
	{
		return room.wave == 31 && !freshCleanup(room, crab);
	}

	private static boolean scheduledTarget(Rule rule, Room room, Crab crab)
	{
		if (!rule.matches(crab) || crab.hp <= 0 || crab.pendingDamage >= crab.hp) return false;
		// Reserve the original south pair through the wave-counter change.
		if (rule == SOUTH_CHIN_30) return true;
		return !dimmed(room, crab);
	}

	private boolean finalPacketFinished(Room room, int tick)
	{
		return RULES.stream().filter(r -> r.wave >= 30).allMatch(r -> completed.contains(r.name)
			|| tick > room.spawns[r.wave] + r.last || room.crabs.stream().noneMatch(c -> scheduledTarget(r, room, c) && !c.dying && !c.nulled));
	}

	boolean assignedBig(Crab c, Room room, int age)
	{
		if (optionalWest27(c)) return false;
		if (room.strategyTwo() && c.wave == 6 && c.lane == Lane.EAST) return false;
		if (room.strategyTwo() && c.big && (c.wave == 11 && c.lane == Lane.WEST
			|| c.wave == 24 && (c.lane == Lane.WEST || c.lane == Lane.SOUTH))) return true;
		if (south20NullRescue(c, room, c.born + age)) return true;
		if (room.wave >= 29 && c.style == Style.RANGE) return true;
		if (room.wave == 20 && c.wave == 18)
			return (c.style == Style.RANGE || c.style == Style.MAGIC && age >= 26)
				&& wave18Available(c, room, c.born + age);
		if (room.wave == 20 && c.wave == 19) return c.style == Style.MAGIC && age < 26;
		if (room.wave >= 20 && c.wave < 20) return false;
		// Give the mage its west11 opening. A nearby mage coming off cooldown
		// can still open on actual12+3/+4 before moving for the east scythe.
		// Real survivor/flight feedback and partner NULL release the hold early.
		int at = c.born + age;
		if (waveTwelveBackup(c, room, at) && room.spawns[12] >= 0
			&& !c.partnerNulled && !opened(c) && c.hp >= 16 && c.pendingDamage <= 0 && c.claimedUntil <= at)
		{
			int sinceTwelve = at - room.spawns[12];
			if (sinceTwelve < 3 || sinceTwelve <= 4 && mageCanService(c, room, at)) return false;
		}
		if (waveTwelveBackup(c, room, c.born + age) || partnerMagicBig(c, room, age)) return true;
		BigAssignment assignment = BigAssignment.of(c);
		// Clear the surviving packet smalls first, then retain the age-15 parent service budget.
		// Admission-aware clearance in the planner can still spend the later shot on a small.
		if (assignment == BigAssignment.EAST_10 && !opened(c)
			&& (age < 12 || room.crabs.stream().anyMatch(small -> small.key == latestAttack
				&& small.hp < small.ownHitHp && preCap.localEast10Clearance(small, room, at)))
			&& at + Math.max(1, (c.hp - Math.max(0, c.pendingDamage) + 7) / 8) * room.cooldown(Weapon.PIPE) + 2 < c.born + 26
			&& preCap.east10ClearanceAvailable(room, at)) return false;
		if (assignment == BigAssignment.EAST_14 && !east14Released(c, room, c.born + age)) return false;
		if (assignment != null) return age >= assignment.first && (c.wave != 19 || c.style == Style.MAGIC);
		if (c.wave == 18) return wave18Available(c, room, c.born + age);
		if (c.wave == 19) return c.lane == Lane.WEST && c.style == Style.MAGIC && age >= 3;
		if (c.wave == 24 || c.wave == 30) return c.lane == Lane.WEST;
		if (c.wave == 25 || c.wave == 27) return c.lane == Lane.SOUTH;
		if (c.wave == 20) return c.lane == Lane.WEST && (opened.contains(c.key) || age >= 7);
		return c.wave == 23 && c.lane == Lane.SOUTH;
	}

	private static boolean south20NullRescue(Crab crab, Room room, int tick)
	{
		// South20 belongs to mage. Its permanent range phase becomes ranger work
		// only when the mage is actually NULL and the rolled flight is nonlethal.
		int age = tick - crab.born;
		return room.wave >= 21 && room.wave < 31 && crab.big && crab.wave == 20 && crab.lane == Lane.SOUTH
			&& age >= 26 && age < 49 && crab.style == Style.RANGE && crab.partnerNulled
			&& crab.pendingDamage >= 0 && crab.pendingDamage < crab.hp;
	}

	private static boolean east15Small(Crab crab)
	{
		return !crab.big && crab.wave == 15 && crab.lane == Lane.EAST;
	}

	private static boolean livingEast15Small(Crab crab)
	{
		return east15Small(crab) && crab.hp > 0 && !crab.dying && crab.pendingDamage < crab.hp;
	}

	private static boolean east14WaitEnded(Crab parent, Room room, int tick)
	{
		int east15Born = room.spawns[15];
		if (room.wave < 17 && (east15Born < 0 || tick < east15Born + 10)) return false;
		int latestSmallShot = Math.min(east15Born + 15, parent.born + 26);
		if (east15Born < 0 || room.wave >= 18 || Math.max(tick, room.ready) >= latestSmallShot) return true;
		Crab remaining = null;
		for (Crab small : room.crabs)
		{
			if (!livingEast15Small(small)) continue;
			if (remaining != null) return true;
			remaining = small;
		}
		// A single locally hittable survivor can use the remaining budget.
		// Release East14 if the ray, NULL state or another miss would push it into transition.
		if (remaining == null || remaining.nulled || room.obstructed.contains(remaining.key)) return true;
		Weapon weapon = remaining.style == Style.RANGE ? Weapon.PIPE : Weapon.EYE;
		return !RangerFlickers.matchesNext(remaining, weapon.style, tick)
			|| remaining.distance(room.player) > room.range(weapon);
	}

	private boolean east14Released(Crab parent, Room room, int tick)
	{
		return room.wave >= 15 && (opened(parent) || east14WaitEnded(parent, room, tick)
			|| room.crabs.stream().noneMatch(RangerStrategy::livingEast15Small)
				&& (parent.hp < 16 || room.crabs.stream().filter(c -> !c.big && c.wave >= 12 && c.wave <= 15
					&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp).count() <= 3
					|| !preCap.east14ClearanceAvailable(room, parent, tick)));
	}

	int east15SmallDeadline(Crab crab, Room room, int tick)
	{
		if (!east15Small(crab) || !room.crabs.stream().anyMatch(c ->
			BigAssignment.of(c) == BigAssignment.EAST_14 && c.hp > 0 && !c.dying && !c.nulled
				&& c.pendingDamage < c.hp && !opened(c) && !east14WaitEnded(c, room, tick))) return Integer.MAX_VALUE;
		return crab.born + 10;
	}

	private static boolean east14Recovery(Crab crab, Room room, int age)
	{
		return room.wave >= 20 && crab.big && crab.wave == 14 && crab.lane == Lane.EAST
			&& age < 49 && crab.style == Style.RANGE;
	}

	private static boolean southPrepParent(Crab crab, int wave)
	{
		return crab.big && crab.wave == wave && crab.lane == Lane.SOUTH;
	}

	private static int uncoveredRangers(Room room, int tick)
	{
		int total = 0;
		for (Crab crab : room.crabs)
		{
			if (!crab.big && crab.style == Style.RANGE && crab.hp > 0 && !crab.dying && !crab.nulled
				&& crab.pendingDamage < crab.hp && !crab.claimed(tick) && !dimmed(room, crab)) total++;
		}
		return total;
	}

	static boolean waveTwelveBackup(Crab c, Room room, int tick)
	{
		boolean duringPacket = room.wave == 12 || room.wave > 12 && room.wave < 20
			&& room.spawns[12] >= 0 && (tick <= room.spawns[12] + 15 || c.partnerNulled);
		return duringPacket && c.big && c.wave == 11 && c.lane == Lane.WEST && c.style == Style.MAGIC;
	}

	private static boolean requiredMageBackup(Crab c, Room room, int age)
	{
		if (!c.partnerNulled || !c.big || c.style != Style.MAGIC || age < 0 || age >= 49
			|| c.wave > room.wave || room.wave >= 31) return false;
		return c.wave == 24 && c.lane == Lane.SOUTH || c.wave == 26 && c.lane == Lane.WEST;
	}

	private static boolean partnerMagicBig(Crab c, Room room, int age)
	{
		if (requiredMageBackup(c, room, age)) return true;
		if (!c.big || c.style != Style.MAGIC || age >= 26 || c.wave > room.wave
			|| room.wave - c.wave > 4 || room.wave >= 20 && c.wave < 20) return false;
		if (!c.partnerNulled)
		{
			// A wounded assigned parent can be backed up before the mage is free to hit again.
			// Use visible recovery, range and rolled damage. The mate's intended target is unknown.
			if (room.magePosition == null || age < 10 || c.pendingDamage < 0
				|| c.hp - c.pendingDamage <= 0 || c.hp - c.pendingDamage > 8
				|| c.distance(room.player) > room.range(Weapon.EYE) || room.obstructed.contains(c.key)) return false;
			int at = c.born + age;
			if (room.mageReady <= at + 1 && c.distance(room.magePosition) <= room.range(Weapon.EYE) + 2) return false;
		}
		// Only known mage assignments: saved east-13/south-26 bigs and old parents stay untouched.
		return c.wave == 4 && c.lane == Lane.SOUTH || c.wave == 8 && c.lane == Lane.WEST
			|| c.wave == 11 && c.lane == Lane.WEST || c.wave == 19
			|| c.wave == 20 && c.lane == Lane.SOUTH || c.wave == 24 && c.lane == Lane.SOUTH
			|| c.wave == 26 && c.lane == Lane.WEST
			|| c.wave == 30 && c.lane == Lane.EAST;
	}

	int bigServiceDeadline(Crab crab, Room room, int tick, Weapon weapon)
	{
		if (room.wave >= 20) return Integer.MAX_VALUE;
		if (waveTwelveBackup(crab, room, tick)) return room.spawns[12];
		if (crab.big && crab.wave == 18 && wave18Available(crab, room, tick))
		{
			int deadline = crab.born + 26;
			int finishBudget = Math.max(1, (crab.hp + 7) / 8) * room.cooldown(Weapon.PIPE) + 2;
			// West is an early opportunity, not a reason to replace useful small clearing with a bow.
			if (crab.lane == Lane.WEST && !wave18Released(room, tick) && !opened.contains(crab.key)
				&& tick + finishBudget < deadline) return Integer.MAX_VALUE;
			return deadline;
		}
		BigAssignment assignment = BigAssignment.of(crab);
		if (assignment == null || tick - crab.born < assignment.first || crab.claimed(tick))
			return Integer.MAX_VALUE;
		if (assignment == BigAssignment.EAST_14 && east14Released(crab, room, tick))
			return crab.born + assignment.due;
		int attacks = Math.max(1, (crab.hp + 7) / 8);
		int cooldown = weapon.style == Style.RANGE ? room.cooldown(Weapon.PIPE) : room.cooldown(weapon);
		int deadline = crab.born + assignment.due;
		return opened.contains(crab.key) || tick + attacks * cooldown + 2 >= deadline
			? deadline : Integer.MAX_VALUE;
	}

	static boolean enteredRoom(Crab crab)
	{
		// Use the observed southwest anchor, never a projected incoming step or model centre.
		return crab.point.getX() >= 3290 && crab.point.getX() <= 3301
			&& crab.point.getY() >= 4243 && crab.point.getY() <= 4254;
	}

	static boolean wave18Released(Room room, int tick)
	{
		// Actual wave-19 birth includes stalls. Its age-five melee flicker is the timing guide.
		return room.wave >= 19 && room.wave <= 20 && room.spawns[19] >= 0 && tick >= room.spawns[19] + 5;
	}

	static boolean wave18Available(Crab crab, Room room, int tick)
	{
		if (room.wave >= 21) return false;
		if (tick - crab.born >= 26) return room.wave == 20 && crab.style == Style.MAGIC && tick - crab.born < 49;
		// Vetted rooms prefire west even with living smalls; south/east retain the late entry guide.
		return crab.lane == Lane.WEST || enteredRoom(crab) && wave18Released(room, tick);
	}

	// Bounded by the mate's last observed cooldown. A human who stays ready and
	// does something else releases the opportunity after two ticks.
	private static boolean mageCanService(Crab c, Room room, int at)
	{
		return room.magePosition != null && room.mageReady <= at + 1 && at <= room.mageReady + 2
			&& c.distance(room.magePosition) <= room.range(Weapon.EYE);
	}

	boolean deferMageSmall(Crab c, Room room, int age)
	{
		if (room.strategyTwo() && c.wave == 11 && c.lane == Lane.SOUTH && !c.big
			&& !c.partnerNulled && !opened(c) && mageCanService(c, room, c.born + age))
		{
			// Mage owns west first. When west is covered, their next ready shot owns east;
			// take another ranger/mage until observed cooldown or movement releases this one.
			boolean westAvailable = room.crabs.stream().anyMatch(other -> other != c && !other.big
				&& other.wave == 11 && other.lane == Lane.SOUTH && other.slot == 'W'
				&& other.hp > 0 && !other.dying && !other.partnerNulled && other.style == Style.MAGIC
				&& other.pendingDamage < other.hp && !other.awaitingHit(c.born + age)
				&& other.distance(room.magePosition) <= Weapon.EYE.range);
			if (c.slot == 'W' || !westAvailable) return true;
		}
		if (c.partnerNulled || opened(c) || c.slot != 'N' || room.strategyTwo() && c.wave == 6 && c.lane == Lane.WEST) return false;
		boolean assigned = c.wave == 5 && c.lane == Lane.EAST && age <= 15
			|| c.wave == 6 && c.lane == Lane.WEST && age <= 7;
		return assigned && mageCanService(c, room, c.born + age);
	}

	static boolean magePacket(Crab c, int tick)
	{
		return !c.big && (c.wave == 11 && c.lane == Lane.EAST && tick - c.born <= 2
			|| c.wave == 11 && c.lane == Lane.SOUTH && c.slot == 'W' && !c.partnerNulled && tick - c.born <= 8
			|| c.wave == 21 && c.lane == Lane.WEST && tick - c.born <= 2);
	}

	static int naturalDelayAfter(int wave) { return WaveSchedule.delayAfter(wave); }

	static boolean avoidedOriginalMelee(Crab crab)
	{
		return crab.wave == 1 && !crab.big && crab.lane == Lane.EAST && crab.slot == 'N';
	}

	static boolean optionalWest27(Crab crab)
	{
		return crab.big && crab.wave == 27 && crab.lane == Lane.WEST;
	}

	static boolean savedMagePrimary(Crab crab, int tick)
	{
		int age = tick - crab.born;
		if (crab.big || crab.partnerNulled || age < 0) return false;
		return crab.wave == 12 && crab.lane == Lane.WEST && crab.slot == 'S' && age <= 17
			|| crab.wave == 22 && crab.lane == Lane.SOUTH && crab.slot == 'W' && age <= 13;
	}

	public static final class Reservation
	{
		final Rule rule;
		final int due;
		Reservation(Rule rule, int due) { this.rule = rule; this.due = due; }
	}

	private static boolean freshSplitInReach(Room room, int tick)
	{
		if (room.wave < 29 || room.wave > 30 || room.spawns[29] < 0) return false;
		for (Crab c : room.crabs)
		{
			if (c.lane != Lane.SPLIT || c.big || !freshCleanup(room, c) || c.dying || c.nulled || c.hp <= 0
				|| c.claimed(tick) || c.awaitingHit(tick) || room.obstructed.contains(c.key)) continue;
			int reach = c.style == Style.RANGE ? room.range(Weapon.PIPE) : c.style == Style.MAGIC ? room.range(Weapon.EYE) : 1;
			if (c.distance(room.player) <= reach) return true;
		}
		return false;
	}

	private Reservation reservation(Room room, int tick)
	{
		List<Reservation> reservations = new ArrayList<>();
		for (Rule rule : rules(room))
		{
			if ("West magic big 19".equals(rule.name))
			{
				if (room.wave != 19 || completed.contains(rule.name)) continue;
				Crab crab = room.crabs.stream().filter(c -> rule.matches(c) && !c.dying && !c.nulled
					&& !c.claimed(tick) && !c.awaitingHit(tick)).findFirst().orElse(null);
				if (crab == null) continue;
				int at = crab.born + 3;
				if (at < Math.max(tick, room.ready) || !RangerFlickers.matchesNext(crab, Style.MAGIC, at)) continue;
				Tile target = crab.positionAt(tick, at + 1);
				Tile position = AttackTiming.attackTile(room.player, target, true, room.range(Weapon.EYE));
				int travel = Math.max(0, (room.player.distanceTo(position) + 1) / 2 - 1);
				if (room.obstructed.contains(crab.key)) travel = Math.max(1, travel);
				if (tick + travel <= at && AttackTiming.distance(position, target, true) <= room.range(Weapon.EYE))
					reservations.add(new Reservation(rule, at));
				continue;
			}
			if (room.wave == 31 && rule.wave <= 29) continue;
			if (rule.wave == 29 && freshSplitInReach(room, tick)) continue;
			if (rule.priority != 0 || completed.contains(rule.name)
				|| room.wave < 20 && rule.wave != 10 && rule.wave != 20) continue;
			// A late west23 pipe must leave cooldown for west24's last safe range request.
			if ("West south flicker 23".equals(rule.name) && room.spawns[24] >= 0
				&& tick + room.cooldown(Weapon.PIPE) > room.spawns[24] + 3 && !completed.contains("West big 24")
				&& room.crabs.stream().anyMatch(c -> c.wave == 24 && c.big && c.lane == Lane.WEST
					&& !c.dying && !c.nulled && !c.claimed(tick) && !c.awaitingHit(tick))) continue;
			if (rule.wave <= room.wave)
			{
				Crab crab = room.crabs.stream().filter(c -> scheduledTarget(rule, room, c) && !c.dying && !c.nulled).findFirst().orElse(null);
				if (crab == null || tick > crab.born + rule.last) continue;
				// A missed west-30 pipe cannot reserve its melee flicker over the south chin.
				if (rule == WEST_PIPE_30 && !RangerFlickers.matchesNext(crab, rule.weapon.style,
					Math.max(room.ready, Math.max(tick, crab.born + rule.first)))) continue;
				reservations.add(new Reservation(rule, Math.max(tick, crab.born + rule.first)));
			}
			else if (rule.wave == room.wave + 1 && room.wave < 31)
			{
				int spawn = room.spawns[room.wave] + naturalDelayAfter(room.wave);
				if (spawn <= tick) spawn += ((tick - spawn) / 4 + 1) * 4;
				reservations.add(new Reservation(rule, spawn + rule.first));
			}
		}
		return reservations.stream().min(Comparator.comparingInt(r -> r.due)).orElse(null);
	}

	static final class Candidate
	{
		final Decision decision;
		final int score, at;
		final Tile position;
		Candidate(Decision decision, int score, int at, Tile position)
		{
			this.decision = decision; this.score = score; this.at = at; this.position = position;
		}
	}

	// A due packet or assigned recovery defines the task. Clearing has multiple
	// legal methods (including helping): rank those by their simulated room outcomes.
	private enum Task { PACKET, FINAL_RANGERS, TRANSITION_18, RECOVER_PARENT, WEST_20_RECOVERY, RESCUE, CLEAR }

	private Task postCapTask(Room room, Candidate c, boolean freshRange)
	{
		Decision d = c.decision;
		Crab crab = d.target;
		if (d.rule != null && RULES.stream().anyMatch(r -> r.name.equals(d.rule)
			&& (r.priority == 0 || "West big magic fallback 24".equals(r.name)))) return Task.PACKET;
		if (!crab.big && crab.wave == 31 && crab.lane != Lane.SPLIT && c.at - crab.born < 26
			&& d.weapon.style == Style.RANGE) return Task.FINAL_RANGERS;
		if (room.wave == 20 && crab.wave == 18 && crab.big) return Task.TRANSITION_18;
		if (room.wave == 20 && crab.wave == 19 && crab.big || east14Recovery(crab, room, c.at - crab.born)
			|| southPrepParent(crab, 25) || southPrepParent(crab, 27)) return Task.RECOVER_PARENT;
		// A confirmed low west20 bow leaves one safe local melee recovery window.
		// Existing18/19 recovery and the East21 return reservation stay ahead of it.
		if (room.strategyTwo() && room.wave == 20 && crab.big && crab.wave == 20 && crab.lane == Lane.WEST
			&& d.weapon == Weapon.SULPHUR && completed.contains("West bow flicker 20") && opened(crab))
			return Task.WEST_20_RECOVERY;
		if (!freshRange && requiredMageBackup(crab, room, c.at - crab.born)
			|| south20NullRescue(crab, room, c.at) || crab.partnerNulled && room.wave >= 30
			&& freshCleanup(room, crab)) return Task.RESCUE;
		return Task.CLEAR;
	}

	private Candidate choosePostCapTask(Room room, int tick, Reservation next, List<Candidate> choices)
	{
		if (choices.isEmpty()) return null;
		if (strategyTwoCleanup(room))
		{
			// The ranger finishes its own colour before sharing the remaining magic.
			// Apply this before launch time, so walking to a ranger remains its duty.
			int style = choices.stream().mapToInt(c -> cleanupStyle(c.decision.weapon.style)).min().getAsInt();
			choices.removeIf(c -> cleanupStyle(c.decision.weapon.style) != style);
			int earliest = choices.stream().mapToInt(c -> c.at).min().getAsInt();
			choices.removeIf(c -> c.at != earliest);
			// North is a preference among equally serviceable magic, never a reason
			// to wait while a south target can already be attacked.
			if (style == 1 && choices.stream().anyMatch(c -> c.decision.target.point.getY() > CENTER.getY()))
				choices.removeIf(c -> c.decision.target.point.getY() <= CENTER.getY());
			return plan(room, tick, next, choices);
		}
		preferTransitionLane(choices);
		int earliest = choices.stream().mapToInt(c -> c.at).min().getAsInt();
		choices.removeIf(c -> c.at != earliest);
		boolean freshRange = choices.stream().anyMatch(c -> !c.decision.target.big && c.decision.weapon.style == Style.RANGE
			&& c.at - c.decision.target.born <= 12);
		Task active = Task.CLEAR;
		for (Candidate c : choices)
		{
			Task task = postCapTask(room, c, freshRange);
			if (task.ordinal() < active.ordinal()) active = task;
		}
		Task selected = active;
		choices.removeIf(c -> postCapTask(room, c, freshRange) != selected);
		return plan(room, tick, next, choices);
	}

	private static boolean strategyTwoCleanup(Room room)
	{
		return room.strategyTwo() && room.wave >= 30 && room.cleanup;
	}

	private static int cleanupStyle(Style style)
	{
		return style == Style.RANGE ? 0 : style == Style.MAGIC ? 1 : 2;
	}

	Candidate plan(Room room, int tick, Reservation next, List<Candidate> choices)
	{
		if (choices.isEmpty()) return null;
		RoomPlanner<Candidate> planner = RoomPlanner.ranger(room, tick);
		if (next != null) planner.reserve(next.due, next.rule.stage, RoomPlanner.Strike.valueOf(next.rule.weapon.name()),
			next.rule.wave, next.rule.lane.ordinal(), next.rule.slot, next.rule.big, next.rule.wave);
		for (Candidate c : choices)
		{
			Decision d = c.decision;
			double preference = c.score / 700.0;
			if (room.wave >= 20)
			{
				Crab crab = d.target;
				if (room.wave == 29 || room.wave == 30)
				{
					if (!crab.big && freshCleanup(room, crab)) preference += 30;
					else if (crab.big && d.rule == null && !opened(crab) && !crab.partnerNulled) preference -= 20;
				}
				// The plan can abandon ordinary work for an adjacent younger child.
				boolean freshAlternative = room.wave == 31 && crab.lane == Lane.SPLIT && !crab.big
					&& d.weapon == Weapon.EYE && !opened(crab) && !crab.partnerNulled
					&& choices.stream().anyMatch(f -> f.decision.weapon == Weapon.EYE
						&& f.decision.target.lane == Lane.SPLIT && f.decision.target.born > crab.born
						&& f.decision.target.distance(room.player) <= 1);
				if (freshAlternative) preference -= 6;
				else if (committed(d, tick)) preference += 8;
				if (!crab.big && room.wave >= 28 && c.at == tick && d.weapon == Weapon.EYE
					&& crab.distance(room.player) < room.range(Weapon.EYE)
					&& (room.wave == 31 || crab.lane == Lane.SPLIT && tick - crab.born <= 12)
					&& choices.stream().anyMatch(other -> other.decision.rule == null
						&& other.decision.weapon == Weapon.PIPE && !other.decision.target.big
						&& !other.decision.target.partnerNulled && !opened(other.decision.target)
						&& other.decision.target.hp >= 8 && other.decision.target.born <= crab.born - 4
						&& (room.wave < 31 || tick - other.decision.target.born >= 36))) preference += 8;
			}
			planner.offer(c, d.target.key, RoomPlanner.Strike.valueOf(d.weapon.name()), c.at, c.position, d.special || room.strategyTwo() && tomeSpecialAvailable(room, d, tick), preference);
		}
		return planner.choose();
	}

	static int transitionLane(Crab crab)
	{
		return crab.big && crab.wave == 18 ? crab.lane.ordinal() : Integer.MAX_VALUE;
	}

	static void preferTransitionLane(List<Candidate> candidates)
	{
		int earliest = candidates.stream().mapToInt(c -> c.at).min().orElse(Integer.MAX_VALUE);
		int lane = candidates.stream().filter(c -> c.at == earliest)
			.mapToInt(c -> transitionLane(c.decision.target)).min().orElse(Integer.MAX_VALUE);
		if (lane == Integer.MAX_VALUE) return;
		candidates.removeIf(c -> c.at == earliest && transitionLane(c.decision.target) != Integer.MAX_VALUE
			&& transitionLane(c.decision.target) > lane);
	}

	private static void add(List<Candidate> candidates, Room room, Reservation next, Decision action, int score, int tick, int last)
	{
		add(candidates, room, next, action, score, tick, last, false);
	}

	private static void add(List<Candidate> candidates, Room room, Reservation next, Decision action, int score, int tick,
		int last, boolean requireCurrentStyle)
	{
		Crab crab = action.target;
		// West27 is optional mage work; ranger never opens it, including last-living cleanup.
		if (optionalWest27(crab)) return;
		for (int at = Math.max(tick, room.ready); at <= Math.min(tick + RoomPlanner.HORIZON - 1, Math.min(last, crab.born + 48)); at++)
		{
			Style color = RangerFlickers.at(crab, tick - crab.born) != crab.style ? crab.style : RangerFlickers.at(crab, at + 1 - crab.born);
			if (color != action.weapon.style) continue;
			// Only the all-style West30 follow-up needs this filter. Ordinary named
			// packets retain their established request-before-flicker timing.
			if (requireCurrentStyle && (RangerFlickers.at(crab, tick - crab.born) != crab.style ? crab.style
				: RangerFlickers.at(crab, at - crab.born)) != action.weapon.style) continue;
			Tile target = crab.positionAt(tick, at + 1);
			// Native chins include big NPCs in the same 3x3 square. Prevent damaging
			// optional-parent splash; its normal permanent Magic color is immune.
			final int launch = at;
			if (action.weapon == Weapon.CHIN && room.crabs.stream().anyMatch(c -> optionalWest27(c)
				&& c.hp > 0 && !c.dying && !c.nulled && c.style == Style.RANGE
				&& c.positionAt(tick, launch + 1).distanceTo(target) <= 1)) continue;
			Tile position = AttackTiming.attackTile(room.player, target, crab.big, room.range(action.weapon));
			int travel = (room.player.distanceTo(position) + 1) / 2;
			int approachCycles = Math.max(0, travel - 1);
			if (room.obstructed.contains(crab.key)) approachCycles = Math.max(1, approachCycles);
			if (tick + approachCycles > at || AttackTiming.distance(position, target, crab.big) > room.range(action.weapon)) continue;
			if (next != null && !next.rule.name.equals(action.rule))
			{
				int stageTravel = (position.distanceTo(next.rule.stage) + 1) / 2;
				// Filler from off the west tile can pull us a run step past it on the pipe shot.
				// During wave 30's opening, take spare shots only once staged and standing still.
				if ((next.rule == WEST_PIPE_30 || next.rule == WEST_PIPE_24)
					&& room.wave == next.rule.wave && next.due == room.spawns[room.wave] + next.rule.first
					&& (!room.player.equals(next.rule.stage) || stageTravel > 0
						|| next.rule == WEST_PIPE_24 && crab.distance(room.player) >= room.range(action.weapon))) return;
				if (at + Math.max(room.cooldown(action.weapon), stageTravel) > next.due) return;
			}
			candidates.add(new Candidate(action, score, at, position));
			return;
		}
	}

	private Decision openingWestFiveStage(Room room, int tick)
	{
		if (room.wave < 4 || room.wave > 5 || !completed.contains("Opening scratch") || completed(WEST_PIPE_5)
			|| room.player.distanceTo(WEST_PIPE_5.stage) == 0) return null;
		if (room.wave == 5)
		{
			boolean needsApproach = room.crabs.stream().anyMatch(c -> WEST_PIPE_5.matches(c)
				&& tick <= c.born + WEST_PIPE_5.last && c.hp > 0 && !c.dying && !c.nulled
				&& !c.claimed(tick) && !c.awaitingHit(tick) && !opened(c)
				&& (c.distance(room.player) > room.range(Weapon.PIPE) || room.obstructed.contains(c.key)));
			if (!needsApproach) return null;
		}
		else if (tick >= room.ready) return null;
		// The direct route reaches the west ray during the scratch cooldown.
		// Chasing the nearer West4 small instead approaches the lane from behind its pillar.
		return prepare(Weapon.PIPE, WEST_PIPE_5.stage, "Stage West5 after the opening scratch");
	}

	static Decision staging(Room room, Reservation next, String reason)
	{
		if (next != null) return prepare(next.rule.weapon, next.rule.stage, reason + ": " + next.rule.name);
		if (room.wave < 20)
		{
			Rule upcoming = RULES.stream().filter(r -> r.wave == room.wave + 1)
				.min(Comparator.comparingInt(r -> r.first)).orElse(null);
			if (upcoming != null) return prepare(upcoming.weapon, upcoming.stage, reason + ": prepare " + upcoming.name);
		}
		Tile stage = room.wave >= 18 && room.wave <= 20 || room.wave >= 29 ? tile(3293, 4248) : CENTER;
		return prepare(Weapon.PIPE, stage, reason);
	}

	private static Decision prepare(Weapon weapon, Tile tile, String reason)
	{
		return new Decision(null, weapon, tile, false, null, reason);
	}

	private Decision spareWaveTenPipe(Room room, int tick)
	{
		int birth = room.spawns[10], due = birth + 3;
		// V2 must finish West -> East -> South before the west11 tome opening.
		// This optional two-tick shot otherwise pushes South onto wave11's spawn.
		if (room.strategyTwo() || room.wave != 10 || birth < 0 || tick < birth + 1 || tick > due || room.ready > due
			|| westTenChinConfirmed != birth + 1 || tick < due && room.ready <= tick) return null;
		Crab east = room.crabs.stream().filter(c -> EAST_CHIN_10.matches(c) && c.hp > 0 && !c.dying).findFirst().orElse(null);
		Crab south = room.crabs.stream().filter(c -> c.wave == 10 && c.lane == Lane.SOUTH && !c.big
			&& c.hp > 0 && !c.dying).findFirst().orElse(null);
		Candidate best = null;
		int bestCost = Integer.MAX_VALUE;
		for (Crab crab : room.crabs)
		{
			if (crab.big || crab.hp <= 0 || crab.dying || crab.nulled || crab.pendingDamage < 0 || crab.awaitingHit(due)
				|| crab.claimed(due) || protectedPacket(crab, due) || room.obstructed.contains(crab.key) || crab.born + 52 <= birth + 8
				|| !RangerFlickers.matchesNext(crab, Style.RANGE, due)) continue;
			Tile atPipe = crab.positionAt(tick, due + 1), beforePipe = crab.positionAt(tick, due);
			for (int x = 3293; x <= 3297; x++) for (int y = 4247; y <= 4250; y++)
			{
				Tile stand = tile(x, y);
				if (room.player.distanceTo(stand) > 2 * (due - tick) || stand.distanceTo(beforePipe) > room.range(Weapon.PIPE) + 3) continue;
				Tile fire = AttackTiming.attackTile(stand, atPipe, false, room.range(Weapon.PIPE));
				if (stand.distanceTo(fire) > 2 || AttackTiming.distance(fire, atPipe, false) > room.range(Weapon.PIPE)) continue;
				Tile eastTarget = east == null ? EAST_CHIN_10.stage.dx(room.range(Weapon.CHIN))
					: east.positionAt(tick, birth + 6);
				Tile eastFire = AttackTiming.attackTile(fire, eastTarget, false, room.range(Weapon.CHIN));
				// The Pipe may walk this cycle; the cooldown plus East's launch cycle
				// still cover at most two runs. South then has its normal three cycles.
				if (fire.distanceTo(eastFire) > 2 * room.cooldown(Weapon.PIPE)) continue;
				if (south != null)
				{
					Tile southFire = AttackTiming.attackTile(eastFire, south.positionAt(tick, birth + 9), false, room.range(Weapon.CHIN));
					if (eastFire.distanceTo(southFire) > 2 * room.cooldown(Weapon.CHIN)) continue;
				}
				int cost = (stand.distanceTo(atPipe) >= room.range(Weapon.PIPE) ? 1000 : 0)
					+ (crab.hp - crab.pendingDamage) * 30 + stand.distanceTo(fire) * 40
					+ stand.distanceTo(tile(3295, 4248)) * 5 + room.player.distanceTo(stand) + stand.distanceTo(atPipe);
				if (cost >= bestCost) continue;
				bestCost = cost;
				Decision shot = new Decision(crab, Weapon.PIPE, fire, false, null, "Pipe before the next wave10 chin");
				best = new Candidate(shot, -cost, due, stand);
			}
		}
		if (best == null) return null;
		if (tick == due) return best.decision;
		groundPlanTarget = best.decision.target;
		return prepare(Weapon.PIPE, best.position, "Prepare spare Pipe #" + groundPlanTarget.index + " @" + due + " before the wave10 chins");
	}

	private Decision east21SurvivorPipe(Room room, int tick)
	{
		int birth = room.spawns[21];
		if (room.wave != 21 || birth < 0 || tick != birth + 3 || room.ready > tick
			|| !completed.contains("East chin 21") || room.player.getX() != 3301
			|| Math.abs(room.player.getY() - 4248) > 1) return null;
		Crab survivor = null;
		for (Crab crab : room.crabs)
		{
			if (crab.big || crab.wave != 21 || crab.lane != Lane.EAST || crab.hp <= 0 || crab.dying
				|| crab.awaitingHit(tick)) continue;
			if (survivor != null) return null;
			survivor = crab;
		}
		if (survivor == null || survivor.nulled || survivor.claimed(tick) || survivor.pendingDamage < 0
			|| room.obstructed.contains(survivor.key) || !RangerFlickers.matchesNext(survivor, Style.RANGE, tick)) return null;
		// After walking one tile the survivor is in Pipe range from the east barrier.
		// A lethal first throw on its neighbour leaves no second target for a rechin.
		Tile nextTile = AttackTiming.position(survivor.point, Lane.EAST.ordinal(), tick - survivor.born, 1);
		if (room.player.distanceTo(nextTile) > room.range(Weapon.PIPE)) return null;
		return new Decision(survivor, Weapon.PIPE, room.player, false, null, "Pipe the uncovered East21 survivor");
	}

	boolean completed(Rule rule) { return completed.contains(rule.name); }
	boolean opened(Crab crab) { return opened.contains(crab.key); }

	public static Tile tile(int x, int y) { return new Tile(x, y, 0); }
}
