package org.localscape.nylocas.ranger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.localscape.nylocas.RoomPlanner;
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
		CLAWS(13652, Style.MELEE, 4, 1, 1);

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
		public int[] incomingHits;
		public void observeIncoming(int[] hits) { incomingHits = hits; }
		// End of the observed big death animation in the room clock.
		public int splitAt = -1;
		public void observeSplitAt(int tick) { splitAt = tick; }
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
		public boolean cleanup;
		public Tile player;
		public Tile magePosition;
		public int mageReady;
		public void observePartner(Tile position, int ready) { magePosition = position; mageReady = ready; }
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
		rule("Opening scratch", 2, Lane.SOUTH, 'W', false, Weapon.CLAWS, 9, 13, 0, 3295, 4244),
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
	private int westTenChinConfirmed = -1;
	private final RangerPreCapPlanner preCap = new RangerPreCapPlanner(this);
	private final AttackIntent<Weapon> intent = new AttackIntent<>();

	public void reset()
	{
		completed.clear();
		opened.clear();
		latestAttack = -1;
		westTenChinConfirmed = -1;
		intent.clear();
		preCap.reset();
	}

	public void attacked(Decision decision, int tick)
	{
		preCap.confirmedAttack();
		intent.clear();
		if (decision.rule != null) completed.add(decision.rule);
		if ("West chin 10".equals(decision.rule)) westTenChinConfirmed = tick;
		opened.add(decision.target.key);
		latestAttack = decision.target.key;
		// Wait for a small's projectile/HP update before deciding whether another hit is useful.
		decision.target.ownHitUntil = tick + (decision.weapon == Weapon.CLAWS ? 1 : decision.weapon == Weapon.BOW ? 3 : 2);
		decision.target.ownHitHp = decision.target.hp;
	}

	public Decision decide(Room room, int tick)
	{
		Decision decision = choose(room, tick);
		Crab target = decision.target != null ? decision.target : decision.approach;
		if (target == null) intent.clear();
		else intent.select(target.key, decision.weapon, tick);
		return decision;
	}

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
		if (room.wave == 31 && finalPacketFinished(room, tick)) room.cleanup = true;
		Decision sparePipe = spareWaveTenPipe(room, tick);
		if (sparePipe != null) return sparePipe;
		Decision east21Pipe = east21SurvivorPipe(room, tick);
		if (east21Pipe != null) return east21Pipe;
		Decision west30 = finishOriginalWest30(room, tick);
		if (west30 != null) return west30;
		Reservation next = reservation(room, tick);
		if (room.wave < 20) return preCap.decide(room, tick, next);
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
			for (Rule rule : RULES)
			{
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
			else if (crab.big && (recoverEast14 || assignedBig(crab, room, age)))
			{
				weapon = crab.style == Style.RANGE ? Weapon.PIPE : crab.style == Style.MAGIC ? Weapon.EYE
					: crab.wave == 6 || room.wave == 20 && crab.wave == 20 && crab.lane == Lane.WEST
						&& completed.contains("West bow flicker 20") && opened.contains(crab.key)
						&& age >= 7 && age <= 12 && crab.pendingDamage >= 0
						&& room.ready <= crab.born + 12
						&& crab.distance(room.player) <= 3 + 2 * Math.min(3, Math.max(0, room.ready - tick))
						&& !room.obstructed.contains(crab.key) ? Weapon.CLAWS : null;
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
			else if (!crab.big && crab.style == Style.MELEE && crab.distance(room.player) <= 1)
			{
				weapon = Weapon.CLAWS;
				score = 1500 - age * 80;
			}
			if (weapon == null || !RangerFlickers.matchesNext(crab, weapon.style, tick)) continue;
			Decision filler = new Decision(crab, weapon, CENTER, false, null, "Recent " + crab.style + (crab.big ? " big" : " small"));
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
					|| room.obstructed.contains(crab.key) || crab.distance(room.player) > Weapon.PIPE.range) continue;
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
				: lastLiving.style == Style.MAGIC ? Weapon.EYE : Weapon.CLAWS;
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
				Decision helper = new Decision(crab, Weapon.CLAWS, CENTER, false, null, "Idle melee cleanup helper");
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
					: crab.style == Style.MAGIC ? Weapon.EYE : Weapon.CLAWS;
				if (!RangerFlickers.matchesNext(crab, weapon.style, tick)) continue;
				Decision rescue = new Decision(crab, weapon, rule == null ? CENTER : rule.stage, false,
					rule == null ? null : rule.name, "Partner NULL cleanup rescue");
				add(candidates, room, next, rescue, 25000 - age * 40, tick, crab.born + 48);
			}
			prioritizeCleanupRescue(candidates, room);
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
		if (best == null) return staging(room, next, "Reserve next packet");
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
		for (Weapon weapon : new Weapon[] {Weapon.PIPE, Weapon.EYE, Weapon.CLAWS})
			add(choices, room, null, new Decision(parent, weapon, WEST_PIPE_30.stage, false,
				null, "Finish original West30 after the south chin"), 30000, tick, parent.born + 48, true);
		Candidate best = choices.stream().min(Comparator.comparingInt((Candidate c) -> c.at)
			.thenComparingInt(c -> c.decision.weapon.cooldown)).orElse(null);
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
		// Wave dims are birth-time anchors, not entire labelled wave intervals.
		if (room.spawns[29] >= 0 ? crab.born <= room.spawns[29] : crab.wave <= 29) return false;
		if (room.spawns[28] >= 0 && crab.born <= room.spawns[28] + 16) return false;
		return true;
	}

	private static boolean dimmed(Room room, Crab crab)
	{
		return room.wave == 31 && !freshCleanup(room, crab);
	}

	private static boolean scheduledTarget(Rule rule, Room room, Crab crab)
	{
		if (!rule.matches(crab)) return false;
		// A fast wave 30 can be born on the dim boundary before its south pair flickers.
		if (rule == SOUTH_CHIN_30) return crab.hp > 0 && crab.pendingDamage < crab.hp;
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
			|| remaining.distance(room.player) > weapon.range;
	}

	private boolean east14Released(Crab parent, Room room, int tick)
	{
		return room.wave >= 15 && (opened(parent) || east14WaitEnded(parent, room, tick)
			|| room.crabs.stream().noneMatch(RangerStrategy::livingEast15Small));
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
				|| c.distance(room.player) > Weapon.EYE.range || room.obstructed.contains(c.key)) return false;
			int at = c.born + age;
			if (room.mageReady <= at + 1 && c.distance(room.magePosition) <= Weapon.EYE.range + 2) return false;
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
			int finishBudget = Math.max(1, (crab.hp + 7) / 8) * Weapon.PIPE.cooldown + 2;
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
		int cooldown = weapon.style == Style.RANGE ? Weapon.PIPE.cooldown : weapon.cooldown;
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
			&& c.distance(room.magePosition) <= Weapon.EYE.range;
	}

	boolean deferMageSmall(Crab c, Room room, int age)
	{
		if (c.partnerNulled || opened(c) || c.slot != 'N') return false;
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

	private Reservation reservation(Room room, int tick)
	{
		List<Reservation> reservations = new ArrayList<>();
		for (Rule rule : RULES)
		{
			if ("West magic big 19".equals(rule.name))
			{
				if (room.wave != 19 || completed.contains(rule.name)) continue;
				Crab crab = room.crabs.stream().filter(c -> rule.matches(c) && !c.dying && !c.nulled
					&& !c.claimed(tick) && !c.awaitingHit(tick)).findFirst().orElse(null);
				if (crab == null) continue;
				int at = crab.born + 3;
				if (at < Math.max(tick, room.ready) || !RangerFlickers.matchesNext(crab, Style.MAGIC, at)) continue;
				Tile target = AttackTiming.position(crab.point, crab.lane.ordinal(), tick - crab.born, at + 1 - tick);
				Tile position = AttackTiming.attackTile(room.player, target, true, Weapon.EYE.range);
				int travel = Math.max(0, (room.player.distanceTo(position) + 1) / 2 - 1);
				if (room.obstructed.contains(crab.key)) travel = Math.max(1, travel);
				if (tick + travel <= at && AttackTiming.distance(position, target, true) <= Weapon.EYE.range)
					reservations.add(new Reservation(rule, at));
				continue;
			}
			if (room.wave == 31 && rule.wave <= 29) continue;
			if (rule.priority != 0 || completed.contains(rule.name)
				|| room.wave < 20 && rule.wave != 10 && rule.wave != 20) continue;
			// A late west23 pipe must leave cooldown for west24's last safe range request.
			if ("West south flicker 23".equals(rule.name) && room.spawns[24] >= 0
				&& tick + Weapon.PIPE.cooldown > room.spawns[24] + 3 && !completed.contains("West big 24")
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
	private enum Task { PACKET, FINAL_RANGERS, TRANSITION_18, RECOVER_PARENT, RESCUE, CLEAR }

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
		if (!freshRange && requiredMageBackup(crab, room, c.at - crab.born)
			|| south20NullRescue(crab, room, c.at) || crab.partnerNulled && room.wave >= 30
			&& freshCleanup(room, crab)) return Task.RESCUE;
		return Task.CLEAR;
	}

	private Candidate choosePostCapTask(Room room, int tick, Reservation next, List<Candidate> choices)
	{
		if (choices.isEmpty()) return null;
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
				// The plan can abandon ordinary work for an adjacent younger child.
				boolean freshAlternative = room.wave == 31 && crab.lane == Lane.SPLIT && !crab.big
					&& d.weapon == Weapon.EYE && !opened(crab) && !crab.partnerNulled
					&& choices.stream().anyMatch(f -> f.decision.weapon == Weapon.EYE
						&& f.decision.target.lane == Lane.SPLIT && f.decision.target.born > crab.born
						&& f.decision.target.distance(room.player) <= 1);
				if (freshAlternative) preference -= 6;
				else if (committed(d, tick)) preference += 8;
				if (!crab.big && room.wave >= 28 && c.at == tick && d.weapon == Weapon.EYE
					&& crab.distance(room.player) < Weapon.EYE.range
					&& (room.wave == 31 || crab.lane == Lane.SPLIT && tick - crab.born <= 12)
					&& choices.stream().anyMatch(other -> other.decision.rule == null
						&& other.decision.weapon == Weapon.PIPE && !other.decision.target.big
						&& !other.decision.target.partnerNulled && !opened(other.decision.target)
						&& other.decision.target.hp >= 8 && other.decision.target.born <= crab.born - 4
						&& (room.wave < 31 || tick - other.decision.target.born >= 36))) preference += 8;
			}
			planner.offer(c, d.target.key, RoomPlanner.Strike.valueOf(d.weapon.name()), c.at, c.position, d.special, preference);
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
			Tile target = AttackTiming.position(crab.point, crab.lane.ordinal(), tick - crab.born, at + 1 - tick);
			// Native chins include big NPCs in the same 3x3 square. Prevent damaging
			// optional-parent splash; its normal permanent Magic color is immune.
			final int launch = at;
			if (action.weapon == Weapon.CHIN && room.crabs.stream().anyMatch(c -> optionalWest27(c)
				&& c.hp > 0 && !c.dying && !c.nulled && c.style == Style.RANGE
				&& AttackTiming.position(c.point, c.lane.ordinal(), tick - c.born, launch + 1 - tick).distanceTo(target) <= 1)) continue;
			Tile position = AttackTiming.attackTile(room.player, target, crab.big, action.weapon.range);
			int travel = (room.player.distanceTo(position) + 1) / 2;
			int approachCycles = Math.max(0, travel - 1);
			if (room.obstructed.contains(crab.key)) approachCycles = Math.max(1, approachCycles);
			if (tick + approachCycles > at || AttackTiming.distance(position, target, crab.big) > action.weapon.range) continue;
			if (next != null && !next.rule.name.equals(action.rule))
			{
				int stageTravel = (position.distanceTo(next.rule.stage) + 1) / 2;
				// Filler from off the west tile can pull us a run step past it on the pipe shot.
				// During wave 30's opening, take spare shots only once staged and standing still.
				if ((next.rule == WEST_PIPE_30 || next.rule == WEST_PIPE_24)
					&& room.wave == next.rule.wave && next.due == room.spawns[room.wave] + next.rule.first
					&& (!room.player.equals(next.rule.stage) || stageTravel > 0
						|| next.rule == WEST_PIPE_24 && crab.distance(room.player) >= action.weapon.range)) return;
				if (at + Math.max(action.weapon.cooldown, stageTravel) > next.due) return;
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
				&& (c.distance(room.player) > Weapon.PIPE.range || room.obstructed.contains(c.key)));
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
		int birth = room.spawns[10];
		if (room.wave != 10 || birth < 0 || tick != birth + 3 || room.ready > tick
			|| westTenChinConfirmed != birth + 1 || room.player.distanceTo(EAST_CHIN_10.stage) > 4) return null;
		int check = birth + 8;
		long bodies = room.crabs.stream().filter(c -> c.big || c.hp > 0 && !c.dying
			&& c.pendingDamage < c.hp && c.born + 52 > check).count();
		if (bodies < 11) return null;
		Crab target = room.crabs.stream().filter(c -> !c.big && c.hp > 0 && !c.dying && !c.nulled
			&& c.pendingDamage >= 0 && !c.awaitingHit(tick) && !c.claimed(tick)
			&& c.distance(room.player) <= Weapon.PIPE.range && !room.obstructed.contains(c.key)
			&& room.player.distanceTo(AttackTiming.position(c.point, c.lane.ordinal(), tick - c.born, 1)) <= Weapon.PIPE.range
			&& c.born + 52 > check && RangerFlickers.matchesNext(c, Style.RANGE, tick))
			.min(Comparator.comparing((Crab c) -> c.distance(room.player) == Weapon.PIPE.range)
				.thenComparingInt(c -> c.hp - c.pendingDamage)
				.thenComparingInt(c -> c.distance(room.player)).thenComparingInt(c -> -c.born)).orElse(null);
		// This close two-tick projectile can free a slot for the next check.
		// Its cooldown leaves the East and South chins at +5 and +8.
		return target == null ? null
			: new Decision(target, Weapon.PIPE, room.player, false, null, "Pipe before the next wave10 chin");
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
		if (room.player.distanceTo(nextTile) > Weapon.PIPE.range) return null;
		return new Decision(survivor, Weapon.PIPE, room.player, false, null, "Pipe the uncovered East21 survivor");
	}

	boolean completed(Rule rule) { return completed.contains(rule.name); }
	boolean opened(Crab crab) { return opened.contains(crab.key); }

	public static Tile tile(int x, int y) { return new Tile(x, y, 0); }
}
