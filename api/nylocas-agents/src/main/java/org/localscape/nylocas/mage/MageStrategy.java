package org.localscape.nylocas.mage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import org.localscape.nylocas.RoomPlanner;
import org.localscape.nylocas.WaveSchedule;
import org.localscape.nylocas.Tile;
import org.localscape.nylocas.NylocasFlickers;
import org.localscape.nylocas.AttackIntent;
import org.localscape.nylocas.AttackTiming;
import org.localscape.nylocas.ranger.RangerStrategy;

/** Mage-only policy. Offsets are request ticks, one before the Blert animation observations. */
public final class MageStrategy
{
	public static final int MAX_WAVE_AGE = 4;
	public enum Style { MELEE, RANGE, MAGIC }
	public enum Lane { WEST, SOUTH, EAST, SPLIT }
	public enum Weapon
	{
		EYE(31113, Style.MAGIC, 3, 8, 3),
		SHADOW(27275, Style.MAGIC, 5, 10, 3),
		// Spell casts already reach ten tiles; an ordinary staff has no longrange stance.
		BARRAGE(27624, Style.MAGIC, 5, 10, 0),
		SCYTHE(22325, Style.MELEE, 5, 1, 1),
		SULPHUR(29084, Style.MELEE, 4, 1, 1),
		// Pummel is Dinh's only attacking stance; Block cannot launch the special.
		DINH(21015, Style.MELEE, 5, 1, 0),
		PIPE(12926, Style.RANGE, 2, 5, 1);

		public final int itemId;
		public final Style style;
		public final int cooldown;
		public final int range;
		public final int stance;
		private RoomPlanner.Strike strike() { return RoomPlanner.Strike.valueOf(name()); }
		Weapon(int itemId, Style style, int cooldown, int range, int stance)
		{
			this.itemId = itemId; this.style = style; this.cooldown = cooldown; this.range = range; this.stance = stance;
		}
	}

	public static final class Crab
	{
		public final int key, index, born, wave;
		public final Lane lane;
		public final char slot;
		public final boolean big;
		public Tile point;
		public Style style;
		public boolean fighting, dying, nulled, partnerNulled;
		public int hp, claimedUntil, ownHitUntil, ownHitHp;
		public Crab(int key, int index, int born, int wave, Lane lane, char slot, boolean big, Style style, Tile point)
		{
			this.key = key; this.index = index; this.born = born; this.wave = wave;
			this.lane = lane; this.slot = slot; this.big = big; this.style = style; this.point = point;
			hp = big ? 16 : 8;
		}
		public int distance(Tile from)
		{
			int size = big ? 2 : 1;
			return Math.max(Math.max(point.getX() - from.getX(), from.getX() - point.getX() - size + 1),
				Math.max(point.getY() - from.getY(), from.getY() - point.getY() - size + 1));
		}
		// A negative value means damage is unknown. Confirmed flights keep a short claim.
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
		public final Set<Integer> obstructed = new HashSet<>();
		// Dinh's hunt checks only the NPC's lower-left square, unlike attack LOS.
		public final Set<Integer> dinhObstructed = new HashSet<>();
		public final int[] spawns = new int[32];
		public int wave, ready, specialEnergy;
		public Tile player = tile(3296, 4244);
		public Tile rangerPosition;
		public boolean shadowOpening = true;
		// Read-only native utility observations; the optional packet never credits an uncast spell.
		public boolean extraDinh25Enabled;
		// Absolute next attack tick inferred from the partner’s observed action delay.
		public int partnerReady;
		public void observePartner(Tile position, int ready) { rangerPosition = position; partnerReady = ready; }
		public int deathChargeStacks, deathChargeExpiry;
		public int specialRegenAt = -1, specialRegenInterval = 25;
		public Room() { Arrays.fill(spawns, -1); }
	}

	public static final class Decision
	{
		public final Crab target;
		public final Weapon weapon;
		public final Tile tile;
		public final boolean special;
		public final String rule, reason;
		public Crab approach;
		public boolean pathToTarget;
		public Decision(Crab target, Weapon weapon, Tile tile, boolean special, String rule, String reason)
		{
			this.target = target; this.weapon = weapon; this.tile = tile; this.special = special;
			this.rule = rule; this.reason = reason;
		}
	}

	public static final class Assignment
	{
		public final String name;
		public final int wave, first, last;
		public final Lane lane;
		public final char slot;
		public final boolean big;
		public final Weapon weapon;
		public final Tile stage;
		public Assignment(String name, int wave, Lane lane, char slot, boolean big, Weapon weapon, int first, int last, int x, int y)
		{
			this.name = name; this.wave = wave; this.lane = lane; this.slot = slot; this.big = big;
			this.weapon = weapon; this.first = first; this.last = last; stage = tile(x, y);
		}
		boolean matches(Crab c) { return c.wave == wave && c.lane == lane && c.big == big && (slot == 0 || slot == c.slot); }
	}

	public static final List<Assignment> ASSIGNMENTS = Arrays.asList(
		new Assignment("Opening south", 1, Lane.SOUTH, 'E', false, Weapon.SHADOW, 1, 10, 3296, 4244),
		new Assignment("West magic 2", 2, Lane.WEST, 'N', false, Weapon.EYE, 3, 15, 3292, 4249),
		new Assignment("East magic 3", 3, Lane.EAST, 'N', false, Weapon.EYE, 2, 14, 3298, 4249),
		new Assignment("South big 4", 4, Lane.SOUTH, (char) 0, true, Weapon.EYE, 1, 25, 3295, 4243),
		new Assignment("East magic 5", 5, Lane.EAST, 'N', false, Weapon.EYE, 1, 19, 3301, 4249),
		new Assignment("East melee 4", 4, Lane.EAST, 'S', false, Weapon.SULPHUR, 8, 24, 3300, 4248),
		new Assignment("South melee 5", 5, Lane.SOUTH, 'E', false, Weapon.SULPHUR, 8, 24, 3296, 4243),
		new Assignment("West magic 6", 6, Lane.WEST, 'N', false, Weapon.EYE, 1, 19, 3290, 4249),
		new Assignment("South magic 7", 7, Lane.SOUTH, 'E', false, Weapon.EYE, 2, 19, 3295, 4244),
		new Assignment("West big 8", 8, Lane.WEST, (char) 0, true, Weapon.EYE, 0, 30, 3290, 4249),
		new Assignment("South melee 8", 8, Lane.SOUTH, 'W', false, Weapon.SULPHUR, 8, 24, 3295, 4243),
		new Assignment("West melee 9", 9, Lane.WEST, 'S', false, Weapon.SULPHUR, 10, 27, 3293, 4249),
		new Assignment("East barrage 11", 11, Lane.EAST, (char) 0, false, Weapon.BARRAGE, 0, 2, 3301, 4249),
		new Assignment("South magic 11", 11, Lane.SOUTH, 'W', false, Weapon.EYE, 5, 20, 3297, 4245),
		new Assignment("West big 11", 11, Lane.WEST, (char) 0, true, Weapon.EYE, 8, 25, 3298, 4247),
		new Assignment("West magic 14", 14, Lane.WEST, 'N', false, Weapon.EYE, 0, 19, 3290, 4249),
		new Assignment("South melee 13", 13, Lane.SOUTH, 'W', false, Weapon.SULPHUR, 11, 29, 3292, 4245),
		new Assignment("West melee 14", 14, Lane.WEST, 'S', false, Weapon.SULPHUR, 8, 24, 3291, 4248),
		new Assignment("West melee 15", 15, Lane.WEST, 'N', false, Weapon.SULPHUR, 7, 24, 3290, 4249),
		new Assignment("West ranged 15", 15, Lane.WEST, 'S', false, Weapon.PIPE, 6, 24, 3291, 4248),
		new Assignment("Deferred east big 13", 13, Lane.EAST, (char) 0, true, Weapon.SCYTHE, 29, 48, 3294, 4249),
		new Assignment("West big 19", 19, Lane.WEST, (char) 0, true, Weapon.EYE, 0, 25, 3291, 4248),
		new Assignment("East big 19", 19, Lane.EAST, (char) 0, true, Weapon.EYE, 3, 25, 3296, 4248),
		new Assignment("South big 19", 19, Lane.SOUTH, (char) 0, true, Weapon.EYE, 8, 25, 3296, 4246),
		new Assignment("South opener 20", 20, Lane.SOUTH, (char) 0, true, Weapon.EYE, 1, 3, 3296, 4243),
		new Assignment("South big 24", 24, Lane.SOUTH, (char) 0, true, Weapon.EYE, 0, 18, 3295, 4243),
		new Assignment("East melee big 24", 24, Lane.EAST, (char) 0, true, Weapon.SCYTHE, 6, 20, 3299, 4248),
		new Assignment("West melee big 25", 25, Lane.WEST, (char) 0, true, Weapon.SCYTHE, 6, 20, 3291, 4248),
		new Assignment("West big 26", 26, Lane.WEST, (char) 0, true, Weapon.EYE, 2, 25, 3291, 4248),
		new Assignment("West big 27", 27, Lane.WEST, (char) 0, true, Weapon.EYE, 1, 25, 3292, 4248),
		// Its actual-wave-30 deadline, rather than a stale predicted spawn or entry offset, controls this target.
		new Assignment("South big 29", 29, Lane.SOUTH, (char) 0, true, Weapon.SCYTHE, 0, 48, 3295, 4243),
		new Assignment("East big 30", 30, Lane.EAST, (char) 0, true, Weapon.EYE, 1, 25, 3297, 4249),
		new Assignment("East magic 31", 31, Lane.EAST, 'N', false, Weapon.EYE, 1, 25, 3300, 4249)
	);

	private final Set<String> completed = new HashSet<>();
	private final Set<Integer> opened = new HashSet<>();
	private final AttackIntent<Weapon> intent = new AttackIntent<>();
	private int scythe12 = -1, barrage21 = -1;
	private final Map<Integer, Integer> parentDeathSeen = new HashMap<>();
	private final Map<Integer, Integer> firstRangeOpportunity = new HashMap<>();
	private int freshWaitUntil = -1;
	private int west6PreparedAt = -1;
	private int east15PreparedAt = -1;

	public void reset()
	{
		completed.clear();
		opened.clear();
		intent.clear();
		scythe12 = barrage21 = -1;
		parentDeathSeen.clear();
		firstRangeOpportunity.clear();
		freshWaitUntil = west6PreparedAt = east15PreparedAt = -1;
	}

	public void attacked(Decision decision, int observationTick)
	{
		attacked(decision, observationTick, observationTick - 1);
	}

	public void attacked(Decision decision, int observationTick, int requestTick)
	{
		intent.clear();
		freshWaitUntil = west6PreparedAt = east15PreparedAt = -1;
		if (decision.rule != null) completed.add(decision.rule);
		if ("21 South20 scythe".equals(decision.rule)) completed.add("21 north sulphur");
		opened.add(decision.target.key);
		// AnimationChanged can precede the next GameTick counter increment.
		// Never move a follow-up earlier than five ticks after the real request.
		int anchor = Math.max(requestTick, observationTick - 1);
		if ("12 east scythe".equals(decision.rule)) scythe12 = anchor;
		if ("21 west barrage".equals(decision.rule)) barrage21 = anchor;
		decision.target.ownHitUntil = observationTick + (decision.weapon.style == Style.MELEE ? 1 : 2);
		decision.target.ownHitHp = decision.target.hp;
	}

	static boolean eligible(Room room, Crab c, int tick)
	{
		return c.hp > 0 && !c.dying && !c.nulled && optionalWest27Allowed(room, c, tick)
			&& (!c.claimed(tick) || cleanupCooperation(room, c)) && !c.awaitingHit(tick) && tick - c.born < 49
			&& (room.wave - c.wave <= MAX_WAVE_AGE || assignedPostcapBig(c) || room.wave == 18 && east13(c))
			&& (cleanupCooperation(room, c) || !rangerOwned(c) && !rangerPacket(c, tick))
			&& !dimmed(room, c);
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
		// Mandatory parents retain a narrow recovery after the final wave.
		// Ordinary targets still use the inclusive birth-time cutoff.
		return room.wave == 31 && !assignedPostcapBig(crab) && !freshCleanup(room, crab);
	}

	public static boolean matchesNext(Crab c, Style style, int tick)
	{
		int age = tick - c.born;
		int now = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), age);
		int next = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), age + 1);
		return c.style == style && (now != c.style.ordinal() || next == style.ordinal());
	}

	public static boolean passiveMelee(Crab c, int tick)
	{
		return NylocasFlickers.passiveMelee(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick - c.born);
	}

	private enum Packet
	{
		WEST_8("West big 8", 8, Lane.WEST, '\0', true, Weapon.EYE, 3290, 4249),
		EAST_11("East barrage 11", 11, Lane.EAST, '\0', false, Weapon.BARRAGE, 3301, 4249),
		EAST_12("12 east scythe", 12, Lane.EAST, '\0', false, Weapon.SCYTHE, 3301, 4249),
		WEST_12("12 west Dinh", 12, Lane.WEST, 'S', false, Weapon.DINH, 3293, 4249),
		WEST_21("21 west barrage", 21, Lane.WEST, '\0', false, Weapon.BARRAGE, 3290, 4249),
		NORTH_21("21 north sulphur", -1, null, '\0', false, Weapon.SULPHUR, 3291, 4251),
		SOUTH_22("22 south Dinh", 22, Lane.SOUTH, 'W', false, Weapon.DINH, 3295, 4244),
		SOUTH_26("26 Dinh on 28", 26, Lane.SOUTH, '\0', true, Weapon.DINH, 3293, 4245),
		SOUTH_29("South big 29", 29, Lane.SOUTH, '\0', true, Weapon.SCYTHE, 3295, 4243);

		final String label;
		final int wave;
		final Lane lane;
		final char slot;
		final boolean big;
		final Weapon weapon;
		final Tile stage;

		Packet(String label, int wave, Lane lane, char slot, boolean big, Weapon weapon, int x, int y)
		{
			this.label = label;
			this.wave = wave;
			this.lane = lane;
			this.slot = slot;
			this.big = big;
			this.weapon = weapon;
			stage = tile(x, y);
		}

		boolean matches(Room room, Crab c)
		{
			if (this == NORTH_21) return c.style == Style.MELEE && nearNorthBarrage(room, c);
			// The southwest small can be lost. The East fighting parent is the
			// alternate primary once it reaches the mage.
			if (this == SOUTH_22 && c.wave == 22 && c.lane == Lane.EAST && c.big && c.fighting) return true;
			return c.wave == wave && c.lane == lane && c.big == big && (slot == 0 || c.slot == slot);
		}
	}

	private static final class Window
	{
		final Packet packet;
		final int anchorWave, due, last;

		Window(Packet packet, int anchorWave, int due, int last)
		{
			this.packet = packet;
			this.anchorWave = anchorWave;
			this.due = due;
			this.last = last;
		}
	}

	private int spawn(Room room, int wave, int tick)
	{
		if (room.spawns[wave] >= 0) return room.spawns[wave];
		if (room.wave != wave - 1 || room.spawns[room.wave] < 0) return -1;
		int due = room.spawns[room.wave] + WaveSchedule.delayAfter(room.wave);
		// Predictions reserve cooldown, but never fabricate a spawned wave during a retry.
		int next = due >= tick ? due : due + ((tick - due + 3) / 4) * 4;
		// The current observation still shows the old wave after its full-room check.
		// The earliest remaining admission is the next four-tick retry.
		if (next == tick && room.crabs.size() >= (room.wave < 20 ? 12 : 24)) return tick + 4;
		return next;
	}

	private List<Window> windows(Room room, int tick)
	{
		List<Window> result = new ArrayList<>();
		int s8 = spawn(room, 8, tick);
		int s11 = spawn(room, 11, tick), s12 = spawn(room, 12, tick), s21 = spawn(room, 21, tick), s22 = spawn(room, 22, tick), s28 = spawn(room, 28, tick);
		// Reserve the return and cooldown during wave 7 for the parent at the west lane mouth.
		if (s8 >= 0 && (room.wave == 7 || room.wave == 8 && room.crabs.stream().anyMatch(c ->
			west8(c) && !opened.contains(c.key) && eligible(room, c, tick))))
			result.add(new Window(Packet.WEST_8, 8, s8, s8 + 2));
		if (s11 >= 0 && room.wave < 29) result.add(new Window(Packet.EAST_11, 11, s11, s11 + 1));
		if (s12 >= 0 && room.wave < 29)
		{
			// One adjacent east small can still be scythed on the first tick after food.
			boolean lateEast = tick == s12 + 10 && room.crabs.stream().anyMatch(c -> c.wave == 12
				&& c.lane == Lane.EAST && !c.big && c.hp > 0 && eligible(room, c, tick)
				&& matchesNext(c, Style.MELEE, tick) && c.distance(room.player) == 1);
			result.add(new Window(Packet.EAST_12, 12, s12 + 7, s12 + (lateEast ? 10 : 9)));
			int due = scythe12 < 0 ? s12 + 12 : scythe12 + 5;
			result.add(new Window(Packet.WEST_12, 12, due, Math.min(s12 + 17, due + 3)));
		}
		if (s21 >= 0 && room.wave < 29)
		{
			result.add(new Window(Packet.WEST_21, 21, s21, s21 + 3));
			int due = barrage21 < 0 ? s21 + 5 : barrage21 + 5;
			result.add(new Window(Packet.NORTH_21, 21, due, due + 1));
		}
		if (s22 >= 0 && room.wave < 29) result.add(new Window(Packet.SOUTH_22, 22, s22 + 9, s22 + 19));
		if (s28 >= 0 && room.wave < 31) result.add(new Window(Packet.SOUTH_26, 28, s28 + 8, s28 + 10));
		// The south parent reaches the doorway at age seven, even if either later wave stalls.
		if ((room.wave == 29 || room.wave == 30) && room.spawns[29] >= 0
			&& room.crabs.stream().anyMatch(c -> c.wave == 29 && c.lane == Lane.SOUTH && c.big
				&& c.hp > 0 && eligible(room, c, tick)))
			result.add(new Window(Packet.SOUTH_29, 29, room.spawns[29] + 7, room.spawns[29] + 8));
		if (room.wave == 30 && room.spawns[30] >= 0 && room.crabs.stream().anyMatch(c ->
			c.wave == 29 && c.lane == Lane.SOUTH && c.big && !c.dying && !c.nulled && tick - c.born < 49))
			result.add(new Window(Packet.SOUTH_29, 30, room.spawns[30] + 3, room.spawns[30] + 3));
		result.removeIf(w -> completed.contains(w.packet.label) || tick > w.last || w.packet.weapon == Weapon.DINH && room.specialEnergy < 500
			|| onlyNulledPrimaries(room, w, tick));
		result.sort(Comparator.comparingInt(w -> w.due));
		return result;
	}

	private static boolean onlyNulledPrimaries(Room room, Window window, int tick)
	{
		boolean found = false;
		for (Crab c : room.crabs)
		{
			if (c.dying || tick - c.born >= 49 || room.wave - c.wave > MAX_WAVE_AGE) continue;
			if (!window.packet.matches(room, c)) continue;
			if (!c.nulled) return false;
			found = true;
		}
		// No observed identity may simply mean that the reserved wave has not spawned yet.
		return found;
	}

	private Crab packetTarget(Room room, Window window, int tick)
	{
		return room.crabs.stream().filter(c -> eligible(room, c, tick) && matchesNext(c, window.packet.weapon.style, tick))
			.filter(c -> window.packet.matches(room, c))
			.filter(c -> window.packet != Packet.SOUTH_22 || (c.big ? c.distance(room.player) <= 1 : tick - c.born <= 13))
			.filter(c -> window.packet != Packet.SOUTH_26 || lateGeometry(room, c, tick))
			.min(Comparator.comparingInt((Crab c) -> window.packet == Packet.EAST_12 ? (c.slot == 'S' ? 0 : 100)
				: window.packet == Packet.SOUTH_22 ? (c.big ? 100 : 0)
				: window.packet == Packet.NORTH_21 && c.point.getY() >= 4250 && c.distance(room.player) <= 3 ? -1 : 0)
				.thenComparingInt(c -> c.distance(room.player)).thenComparingInt(c -> -c.born).thenComparingInt(c -> c.key)).orElse(null);
	}

	private static boolean nearNorthBarrage(Room room, Crab c)
	{
		return !c.big && (c.point.getY() >= 4250 || c.point.getY() >= 4248
			&& c.point.getX() <= 3295 && c.distance(room.player) <= 2);
	}

	private static boolean west8(Crab c)
	{
		return c.wave == 8 && c.lane == Lane.WEST && c.big;
	}

	private static boolean lateGeometry(Room room, Crab big, int tick)
	{
		// Match the recorded doorway timing: next tick west is inside while south
		// remains in its lane. This is not a complete AoE victim prediction.
		if (big.point.getX() > 3294 || big.point.getY() > 4245 || big.distance(room.player) > 1) return false;
		boolean west = false;
		for (Crab c : room.crabs)
		{
			if (c.wave != 28 || c.big || c.dying) continue;
			if (c.lane == Lane.WEST && c.point.getX() >= 3289) west = true;
			if (c.lane == Lane.SOUTH && c.point.getY() >= 4242) return false;
		}
		return west;
	}

	private Decision cleanupSweep(Room room, int tick)
	{
		if (room.wave != 31 || room.specialEnergy < 500 || tick < room.ready || completed.contains("Cleanup Dinh")) return null;
		if (room.crabs.stream().anyMatch(c -> assignedPostcapBig(c) && c.hp > 0 && eligible(room, c, tick))) return null;
		Crab primary = null;
		int melees = 0;
		for (Crab crab : room.crabs)
		{
			if (crab.hp <= 0 || crab.dying || crab.nulled || crab.awaitingHit(tick)
				|| !freshCleanup(room, crab) || crab.distance(room.player) > 5
				|| room.obstructed.contains(crab.key)) continue;
			if (!matchesNext(crab, Style.MELEE, tick))
			{
				if (crab.big || crab.partnerNulled || crab.wave == 30 && crab.lane == Lane.SOUTH
					&& tick - crab.born < 8) return null;
				if (crab.style == Style.MAGIC && !crab.claimed(tick))
				{
					return null;
				}
				continue;
			}
			if (!eligible(room, crab, tick) || crab.claimed(tick) || protectedTarget(room, crab, tick)) continue;
			melees++;
			int size = crab.big ? 2 : 1;
			int dx = Math.max(0, Math.max(crab.point.getX() - room.player.getX(), room.player.getX() - crab.point.getX() - size + 1));
			int dy = Math.max(0, Math.max(crab.point.getY() - room.player.getY(), room.player.getY() - crab.point.getY() - size + 1));
			if (dx + dy == 1 && (primary == null || crab.big && !primary.big
				|| crab.big == primary.big && crab.hp > primary.hp)) primary = crab;
		}
		if (primary == null || melees < 2) return null;
		return new Decision(primary, Weapon.DINH, room.player, true, "Cleanup Dinh", "Dinh on clustered cleanup melee");
	}

	private Decision extraDinh25(Room room, int tick)
	{
		if (!room.extraDinh25Enabled || completed.contains("25 west extra Dinh") || room.wave < 25 || room.wave > 26
			|| room.spawns[25] < 0 || tick < room.ready || room.specialEnergy < 500) return null;
		if (room.crabs.stream().anyMatch(c -> dinhThreatensRequiredMagic(room, c, tick))) return null;
		int age = tick - room.spawns[25];
		if (age < 6 || age > 9 || room.player.getX() < 3290 || room.player.getX() > 3292
			|| room.player.getY() < 4247 || room.player.getY() > 4249) return null;
		Crab target = room.crabs.stream().filter(c -> c.wave == 25 && c.lane == Lane.WEST && c.big
			&& eligible(room, c, tick) && matchesNext(c, Style.MELEE, tick) && c.distance(room.player) <= 1)
			.min(Comparator.comparingInt(c -> c.key)).orElse(null);
		if (target == null) return null;
		List<Crab> nearby = new ArrayList<>();
		for (Crab c : room.crabs)
			if (eligible(room, c, tick) && matchesNext(c, Style.MELEE, tick)
				&& c.distance(room.player) <= 5 && !room.obstructed.contains(c.key)) nearby.add(c);
		if (nearby.size() < 3) return null;
		// Earliest possible wave-28 last request, without assuming any cap stalls.
		int lateLast = room.spawns[25] + WaveSchedule.delayAfter(25) + WaveSchedule.delayAfter(26) + WaveSchedule.delayAfter(27) + 10;
		int regens = room.specialRegenAt > tick && room.specialRegenAt <= lateLast
			&& room.specialRegenInterval > 0 ? 1 + (lateLast - room.specialRegenAt) / room.specialRegenInterval : 0;
		// Only already-cast native stacks count. Their recovery still depends on actual
		// kills: the cluster is a forecast, never an energy grant or a guaranteed hit.
		int smalls = (int) nearby.stream().filter(c -> !c.big && c.hp <= 8).count();
		int charges = room.deathChargeExpiry > tick + 2 ? Math.min(2, Math.min(room.deathChargeStacks, smalls)) : 0;
		if (room.specialEnergy - 500 + regens * 100 + charges * 150 < 500) return null;
		return new Decision(target, Weapon.DINH, tile(3291, 4248), true, "25 west extra Dinh", "25 west extra Dinh");
	}

	public Decision decide(Room room, int tick)
	{
		for (Crab c : room.crabs) if (c.big && c.dying && c.hp <= 0) parentDeathSeen.putIfAbsent(c.key, tick);
		parentDeathSeen.keySet().removeIf(k -> room.crabs.stream().noneMatch(c -> c.key == k));
		if (room.wave == 0) return stage(room.shadowOpening ? Weapon.SHADOW : Weapon.EYE, tile(3296, 4244), "Opening south setup");
		if (room.wave == 1 && room.spawns[1] >= 0 && tick < room.spawns[1] + 1)
			return stage(room.shadowOpening ? Weapon.SHADOW : Weapon.EYE, tile(3296, 4244), "Opening south setup");
		List<Window> windows = windows(room, tick);
		Window next = windows.isEmpty() ? null : windows.get(0);
		Decision packet = nextPacketAction(room, tick, windows, next);
		if (packet != null)
		{
			intent.clear();
			return packet;
		}

		List<Candidate> candidates = actions(room, tick, next);
		Candidate best = selectTask(room, tick, windows, candidates);
		if (next == null)
		{
			Decision contact = prepareEast13Contact(room, best, tick);
			if (contact == null) contact = prepareEast15North(room, best, tick);
			if (contact != null) { intent.clear(); return contact; }
		}
		if (best == null) return stageNext(room, tick, next);
		Decision prepare = prepareForBirth(room, tick, next, best, candidates);
		if (prepare != null) { intent.clear(); return prepare; }
		return execute(room, tick, next, best);
	}

	private Decision nextPacketAction(Room room, int tick, List<Window> windows, Window next)
	{
		if (tick >= room.ready)
		{
			for (Window w : windows)
			{
				if (tick < w.due) continue;
				if (w.packet.weapon == Weapon.DINH && room.specialEnergy < 500) continue;
				if (w.packet.weapon == Weapon.DINH && room.crabs.stream().anyMatch(c -> dinhThreatensRequiredMagic(room, c, tick))) continue;
				if (w.packet == Packet.NORTH_21)
				{
					Decision recovery = south20AfterBarrage(room, windows, tick);
					if (recovery != null) return recovery;
				}
				Crab target = packetTarget(room, w, tick);
				if (target != null)
				{
					return new Decision(target, w.packet.weapon, w.packet.stage, w.packet.weapon == Weapon.DINH, w.packet.label, w.packet.label);
				}
			}
		}
		Decision approach = prepareSouth29(room, next, tick);
		if (approach != null) return approach;
		if (next == null)
		{
			Decision sweep = cleanupSweep(room, tick);
			if (sweep != null) return sweep;
			Decision share = openEast15North(room, tick);
			if (share != null) return share;
		}
		return extraDinh25(room, tick);
	}

	private List<Candidate> actions(Room room, int tick, Window next)
	{
		List<Candidate> candidates = new ArrayList<>();
		List<Candidate> idleRange = new ArrayList<>();
		for (Crab c : room.crabs)
		{
			if (!eligible(room, c, tick) || !cleanupCooperation(room, c) && protectedTarget(room, c, tick)
				|| guidanceDeferred(room, c, tick)) continue;
			addAssignments(room, tick, next, c, candidates);
			if (!east13(c)) addClearing(room, tick, next, c, candidates, idleRange);
		}
		addSharedLane(room, tick, next, candidates);
		addOverdueRangerParents(room, tick, next, candidates);
		if (room.wave == 25 || room.wave == 26) orderMeleeOpenings(candidates, Math.max(tick, room.ready));
		if (candidates.isEmpty()) addAssistance(room, tick, next, candidates, idleRange);
		leaveRangerOpening(room, tick, candidates);
		return candidates;
	}

	private void orderMeleeOpenings(List<Candidate> candidates, int ready)
	{
		// Finish the east visit before opening the younger west parent. Travel can
		// overlap cooldown, and the later west-26 magic assignment is on the return route.
		boolean eastInTime = false;
		for (Candidate option : candidates)
		{
			Crab c = option.decision.target;
			if (!c.big || c.wave != 24) continue;
			if (c.lane == Lane.WEST) return;
			if (c.lane == Lane.EAST && option.at == ready) eastInTime = true;
		}
		if (eastInTime) candidates.removeIf(option -> {
			Crab c = option.decision.target;
			return c.big && c.wave == 25 && c.lane == Lane.WEST && c.hp == 16
				&& c.pendingDamage <= 0 && !opened.contains(c.key);
		});
	}

	private void leaveRangerOpening(Room room, int tick, List<Candidate> candidates)
	{
		if (room.rangerPosition == null || room.partnerReady > tick || room.ready > tick) return;
		// Give the observed ranger one request on its closest ordinary green small.
		// Other spare targets stay available. The same lifetime can only be held once.
		Crab nearRanger = candidates.stream().filter(c -> c.at == tick && c.decision.rule == null
			&& c.decision.weapon == Weapon.PIPE).map(c -> c.decision.target)
			.filter(c -> !c.big && !c.partnerNulled && !opened.contains(c.key) && !finalLivingCleanup(room, c)
				&& c.claimedUntil <= tick && c.pendingDamage <= 0 && c.distance(room.rangerPosition) <= Weapon.PIPE.range)
			.min(Comparator.comparingInt((Crab c) -> c.distance(room.rangerPosition))
				.thenComparingInt(c -> -c.born).thenComparingInt(c -> c.key)).orElse(null);
		if (nearRanger != null && firstRangeOpportunity.computeIfAbsent(nearRanger.key, k -> tick) == tick)
			candidates.removeIf(c -> c.decision.target == nearRanger && c.decision.rule == null && c.decision.weapon == Weapon.PIPE);
	}

	private void addAssignments(Room room, int tick, Window next, Crab c, List<Candidate> candidates)
	{
		int age = tick - c.born;
		for (Assignment a : ASSIGNMENTS)
		{
			if (!a.matches(c) || age > a.last) continue;
			Weapon weapon = a.weapon == Weapon.SHADOW && !room.shadowOpening ? Weapon.EYE : a.weapon;
			// One cast covers a lane group; surviving magic is reconsidered with Ayak.
			if (weapon == Weapon.BARRAGE && completed.contains(a.name)) weapon = Weapon.EYE;
			if (!matchesNext(c, weapon.style, tick)) continue;
			double score = 20 - age * 0.11 + (opened.contains(c.key) && c.big ? 1 : 0);
			if (c.big && (c.wave == 4 || c.wave == 8 || c.wave == 11 || c.wave == 19)) score += 10;
			if (west19Handoff(c, tick)) score -= 20;
			if (a.name.equals("South opener 20")) score += 17;
			if (a.name.equals("South big 29") && room.wave == 30) score += 10;
			Decision d = new Decision(c, weapon, a.stage, false, a.name, a.name);
			// Most ordinary offsets are observations, not reasons to lose a ready tick.
			int first = tick;
			// Keep the unopened west11 parent intact while 12 admission moves.
			// A small offset after actual12 matches the recorded entry sequence;
			// the existing finite opening deadline and confirmed follow-ups remain.
			if (a.name.equals("West big 11") && !opened.contains(c.key))
			{
				int twelve = spawn(room, 12, tick);
				int release = Math.max(c.born + 9, twelve < 0 ? c.born + 9 : twelve + 2);
				first = Math.max(first, Math.min(c.born + a.last, release));
			}
			// An unopened east/south19 parent keeps one cap slot until its first age3 request.
			if (c.wave == 19 && c.big && !opened.contains(c.key) && (c.lane == Lane.EAST || c.lane == Lane.SOUTH))
				first = Math.max(first, c.born + 3);
			int last = c.born + a.last;
			if (east13(c) && room.wave == 18)
			{
				int nineteen = spawn(room, 19, tick);
				if (nineteen >= 0) last = Math.min(last, nineteen + 3 - weapon.cooldown);
			}
			add(candidates, room, next, d, score, tick, first, last);
		}
	}

	private void addClearing(Room room, int tick, Window next, Crab c,
		List<Candidate> candidates, List<Candidate> idleRange)
	{
		int age = tick - c.born;
		// Plan the assigned melee follow-up during its two-tick range phase,
		// while attack cooldown can already cover movement. The first legal
		// request remains age7; this candidate never attacks the range phase.
		if (south20(c) && c.style == Style.RANGE && age >= 5 && age <= 6)
		{
			Decision followup = new Decision(c, Weapon.SCYTHE, c.point, false, null, "South20 melee follow-up");
			add(candidates, room, next, followup, 27 - age * 0.12, tick, c.born + 7, c.born + 48);
		}
		Weapon weapon = c.style == Style.MAGIC ? Weapon.EYE : c.style == Style.MELEE ? Weapon.SULPHUR : Weapon.PIPE;
		if (!matchesNext(c, weapon.style, tick)) return;
		// A fresh split can use a genuinely idle ready tick, without claiming a lane
		// assignment, displacing an own-role approach, or spending a packet's budget.
		if (room.wave < 20 && !c.big && c.lane == Lane.SPLIT && c.style == Style.RANGE
			&& age <= 4 && !c.partnerNulled && tick >= room.ready && !room.obstructed.contains(c.key)
			&& c.distance(room.player) <= Weapon.PIPE.range)
		{
			Decision fallback = new Decision(c, Weapon.PIPE, c.point, false, null, "Idle ranged split support");
			add(idleRange, room, next, fallback, 1 - age / 6.0, tick, tick, tick);
		}
		boolean cooperate = cleanupCooperation(room, c);
		if (c.big && !finishBig(c, room, tick) && !cooperate
			|| c.style == Style.RANGE && (c.big || !c.partnerNulled) && !cooperate && !(south20(c) && age >= 26)) return;
		// Lane assignments own their opening offset and weapon. Generic cleanup
		// must not bypass the rotation while that assignment is still pending.
		if (!cooperate && ASSIGNMENTS.stream().anyMatch(a -> a.matches(c) && !completed.contains(a.name) && age <= a.last)) return;
		double score = (c.style == Style.MELEE ? 15 : c.style == Style.MAGIC ? 11 : 1) - age / 6.0;
		if (c.big) score = 17 - age * 0.12;
		// Preserve the named parent's finish priority after its opening window.
		// Otherwise an injured 24 can lose every ready tick to fresh smalls
		// until the required late Dinh nulls its surviving magic phase.
		if (requiredBig(c) || south20(c)) score += 10;
		if (c.style == Style.MAGIC && !c.big && room.wave >= 20 && room.wave <= 22 && c.point.getY() <= 4247) score += 8;
		if (c.style == Style.MELEE && c.big) weapon = Weapon.SCYTHE;
		if (!c.big) score += Math.max(0, 8 - c.hp) / 15.0;
		if (room.wave == 31 && freshCleanup(room, c) && c.lane == Lane.SPLIT && !c.big && c.style == Style.MAGIC && c.partnerNulled) score += 8;
		Decision d = new Decision(c, weapon, c.point, false, null, "Fresh " + c.style + (c.big ? " assigned big" : " small"));
		add(candidates, room, next, d, score, tick, tick, c.born + 48);
		if (!c.big && c.style == Style.MELEE && cluster(room, c, tick) >= 2)
		{
			Decision cleave = new Decision(c, Weapon.SCYTHE, c.point, false, null, "Cleave adjacent melee smalls");
			add(candidates, room, next, cleave, score + 4, tick, tick, c.born + 48);
		}
		// A normal Sulphur can recover the opened20South survivor in the
		// final four-tick slot where another Scythe would miss timed21.
		int recoveryAt = Math.max(tick, room.ready);
		if (south20(c) && c.style == Style.MELEE && c.hp > 0 && recoveryAt - c.born >= 12 && opened.contains(c.key)
			&& (tick < room.ready || c.distance(room.player) <= 1 || c.distance(room.player) == 2
				&& (room.player.getX() >= c.point.getX() && room.player.getX() <= c.point.getX() + 1
					|| room.player.getY() >= c.point.getY() && room.player.getY() <= c.point.getY() + 1))
			&& !room.obstructed.contains(c.key)
			&& next != null && next.packet == Packet.WEST_21
			&& recoveryAt + Weapon.SCYTHE.cooldown > next.due && recoveryAt + Weapon.SULPHUR.cooldown <= next.due)
		{
			Decision recovery = new Decision(c, Weapon.SULPHUR, c.point, false, null, "South20 short cooldown recovery");
			add(candidates, room, next, recovery, score, tick, tick, recoveryAt);
		}
	}

	private void addSharedLane(Room room, int tick, Window next, List<Candidate> candidates)
	{
		if ((room.wave != 9 && room.wave != 10 && room.wave != 13 && room.wave != 14) || tick < room.ready) return;
		// These two lanes are shared in the recorded duos. Cover them while the alternatives
		// are distant ordinary melee chases and no actual projectile is serving the lane.
		int newestChase = -1;
		for (Candidate current : candidates)
		{
			Decision d = current.decision;
			if (d.rule != null || d.weapon != Weapon.SULPHUR || d.target.big || d.target.hp < 8
				|| d.target.partnerNulled || opened.contains(d.target.key) || d.target.distance(room.player) < 4) return;
			newestChase = Math.max(newestChase, d.target.born);
		}
		for (Crab c : room.crabs)
		{
			if (c.big || c.style != Style.MAGIC || c.hp <= 0 || c.dying || c.nulled
				|| !(c.wave == 9 && c.lane == Lane.EAST || c.wave == 13 && c.lane == Lane.WEST)
				|| tick - c.born < 2 || tick - c.born > 16 || c.pendingDamage != 0
				|| c.claimedUntil > tick || c.ownHitUntil > tick || room.obstructed.contains(c.key)
				|| c.distance(room.player) >= Weapon.EYE.range || !matchesNext(c, Style.MAGIC, tick)
				|| c.born <= newestChase) continue;
			Decision help = new Decision(c, Weapon.EYE, c.point, false, null, "Shared pre-cap lane magic");
			add(candidates, room, next, help, 13, tick, tick, tick);
		}
	}

	private void addAssistance(Room room, int tick, Window next, List<Candidate> candidates, List<Candidate> idleRange)
	{
		// A surviving partner-owned melee parent can still be killed normally.
		// Begin its approach only after all own candidates and packets are clear.
		if (candidates.isEmpty() && next == null && room.wave == 31)
		{
			for (Crab c : room.crabs)
			{
				if (!c.big || c.hp <= 0 || c.style != Style.MELEE
					|| !eligible(room, c, tick) || !matchesNext(c, Style.MELEE, tick)) continue;
				Decision help = new Decision(c, Weapon.SCYTHE, c.point, false, null, "Idle fresh melee parent support");
				add(candidates, room, null, help, 17 - (tick - c.born) * 0.12, tick, tick, c.born + 48);
			}
		}
		// With no own attack or approach pending, help a fresh ranged cleanup
		// target using the normal loadout. Real queued-lethal hits and saved
		// partner packets remain protected; old births keep the actual31 cutoff.
		if (candidates.isEmpty() && next == null && room.wave == 31 && tick >= room.ready)
		{
			for (Crab c : room.crabs)
			{
				if (dimmed(room, c) || c.style != Style.RANGE || c.hp <= 0 || c.dying || c.nulled
					|| c.claimed(tick) || c.awaitingHit(tick) || tick - c.born >= 49
					|| rangerPacket(c, tick) || protectedTarget(room, c, tick) || !matchesNext(c, Style.RANGE, tick)) continue;
				Decision help = new Decision(c, Weapon.PIPE, c.point, false, null, "Idle fresh ranged cleanup support");
				add(candidates, room, null, help, 1 - (tick - c.born) / 6.0
					+ Math.max(0, 8 - c.hp) / 15.0, tick, tick, c.born + 48);
			}
		}
		if (candidates.isEmpty()) candidates.addAll(idleRange);
		// A failed10 admission leaves a real retry interval before11. Use an
		// otherwise empty ready shot on local smalls, retaining the three chins.
		if (candidates.isEmpty() && room.wave == 10 && room.spawns[10] >= 0
			&& tick > room.spawns[10] + 8 && tick >= room.ready)
		{
			for (Crab c : room.crabs)
			{
				int age = tick - c.born;
				if (c.big || c.style != Style.RANGE || c.hp <= 0 || c.dying || c.nulled
					|| c.claimed(tick) || c.awaitingHit(tick) || age >= 49
					|| room.wave - c.wave > MAX_WAVE_AGE || rangerPacket(c, tick) || protectedTarget(room, c, tick)
					|| c.wave == 10 && c.lane != Lane.SPLIT && age <= (c.lane == Lane.WEST ? 4 : c.lane == Lane.EAST ? 7 : 11)
					|| !matchesNext(c, Style.RANGE, tick) || room.obstructed.contains(c.key)
					|| c.distance(room.player) > Weapon.PIPE.range) continue;
				Decision help = new Decision(c, Weapon.PIPE, c.point, false, null, "Idle pre-eleven cap small support");
				add(candidates, room, next, help, 1 - age / 6.0 + Math.max(0, 8 - c.hp) / 15.0,
					tick, tick, tick);
			}
		}
		// With own attacks and approaches clear, remove small cap bodies rather
		// than idling for 18/19. Ordinary partner ownership and the split's age4
		// support window may yield, while real flights, NULL and packets do not.
		if (candidates.isEmpty() && room.wave >= 16 && room.wave <= 19 && tick >= room.ready)
		{
			for (Crab c : room.crabs)
			{
				if (c.big || c.hp <= 0 || c.dying || c.nulled || c.style == Style.MELEE
					|| c.claimed(tick) || c.awaitingHit(tick) || tick - c.born >= 49
					|| room.wave - c.wave > MAX_WAVE_AGE || rangerPacket(c, tick) || protectedTarget(room, c, tick)) continue;
				Weapon weapon = c.style == Style.MAGIC ? Weapon.EYE : Weapon.PIPE;
				if (!matchesNext(c, weapon.style, tick) || c.distance(room.player) > weapon.range
					|| room.obstructed.contains(c.key)) continue;
				Decision help = new Decision(c, weapon, c.point, false, null, "Idle pre-cap " + c.style + " small support");
				add(candidates, room, next, help, 1 - (tick - c.born) / 6.0
					+ Math.max(0, 8 - c.hp) / 15.0 + (c.partnerNulled ? 17 : 0), tick, tick, c.born + 48);
			}
		}
	}

	private void addOverdueRangerParents(Room room, int tick, Window next, List<Candidate> candidates)
	{
		if (room.wave >= 20 || tick < room.ready) return;
		boolean spare = candidates.isEmpty();
		for (Crab c : room.crabs)
		{
			if (!c.big || !spare && !c.partnerNulled || !eligible(room, c, tick)
				|| protectedTarget(room, c, tick) || room.obstructed.contains(c.key)) continue;
			if (ASSIGNMENTS.stream().anyMatch(a -> a.matches(c))) continue;
			// Positive HP plus an observed low roll (or the partner's personal NULL) is
			// evidence the assignment needs backup. Healthy, unserved parents stay closed.
			if (!c.partnerNulled && c.hp >= 16 && !(c.claimedUntil > tick && c.pendingDamage >= 0)) continue;
			int last = -1;
			for (RangerStrategy.Rule rule : RangerStrategy.RULES)
			{
				if (rule.big && rule.wave == c.wave && rule.lane.ordinal() == c.lane.ordinal())
					last = Math.max(last, rule.last);
			}
			if (last < 0 || tick <= c.born + last) continue;
			Weapon weapon = c.style == Style.MAGIC ? Weapon.EYE : c.style == Style.MELEE ? Weapon.SCYTHE : Weapon.PIPE;
			if (c.distance(room.player) > weapon.range || !matchesNext(c, weapon.style, tick)) continue;
			Decision help = new Decision(c, weapon, room.player, false, null, "Finish overdue ranger parent");
			add(candidates, room, next, help, 8, tick, tick, tick);
		}
	}

	// A room goal decomposes into a protected rotation step, service on an assigned
	// parent, ordinary clearing, or spare partner work. The first feasible task
	// supplies its legal attacks and approaches to the sixteen-tick room model.
	private enum Task
	{
		RESCUE_PARTNER, FINISH_PARENT, PROTECT_BEFORE_DINH, ASSIGNED_PARENT, TAKE_OVER_PARENT, CLEAR, WAIT_FOR_OPENING
	}

	private Task task(Room room, int tick, Window next, Decision action, int first)
	{
		Crab crab = action.target;
		int age = tick - crab.born;
		// The unopened 19s can only be hit from age three. Keep clearing during the
		// wait and start their approach when nothing else can be serviced.
		if (crab.big && crab.wave == 19 && first > Math.max(tick, room.ready))
			return Task.WAIT_FOR_OPENING;
		if (cleanupRescue(room, crab)) return Task.RESCUE_PARTNER;
		if (east13(crab)) return Task.ASSIGNED_PARENT;
		if (crab.big && crab.wave == 19 && room.wave == 19) return Task.ASSIGNED_PARENT;
		if (room.wave >= 20 && assignedPostcapBig(crab))
		{
			// Preserve two useful Scythe slots before expiry. A wounded parent is
			// a more immediate finish than opening its younger replacement.
			if (age >= 38 || action.weapon == Weapon.SCYTHE
				&& (crab.hp <= 8 || opened.contains(crab.key) && crab.hp < 16))
				return Task.FINISH_PARENT;
			if (next != null && next.packet == Packet.SOUTH_26)
			{
				// If East 24 needs both remaining Scythes before the sweep, delaying
				// its first one would forfeit the recovery.
				if (crab.wave == 24 && crab.lane == Lane.EAST && next.due + 6 > crab.born + 43)
					return Task.FINISH_PARENT;
				if (dinhThreatensRequiredMagic(room, crab, tick) && crab.point.distanceTo(next.packet.stage) <= 5)
					return Task.PROTECT_BEFORE_DINH;
			}
			return Task.ASSIGNED_PARENT;
		}
		if (west30MeleeTakeover(room, crab, tick)) return Task.TAKE_OVER_PARENT;
		if (crab.big && (crab.wave == 4 || crab.wave == 8) && opened.contains(crab.key))
			return Task.FINISH_PARENT;
		return Task.CLEAR;
	}

	private Candidate selectTask(Room room, int tick, List<Window> windows, List<Candidate> candidates)
	{
		if (candidates.isEmpty()) return null;
		Task active = Task.WAIT_FOR_OPENING;
		for (Candidate candidate : candidates)
		{
			if (candidate.task.ordinal() < active.ordinal()) active = candidate.task;
		}
		RoomPlanner<Candidate> planner = RoomPlanner.mage(room, tick);
		Set<Packet> reserved = EnumSet.noneOf(Packet.class);
		for (Window window : windows)
		{
			if (window.due >= tick + RoomPlanner.HORIZON) break;
			Packet packet = window.packet;
			if (window.due >= tick && reserved.add(packet))
				planner.reserve(window.due, packet.stage, packet.weapon.strike(), packet.wave,
					packet.lane == null ? -1 : packet.lane.ordinal(), packet.slot, packet.big, window.anchorWave);
		}
		for (Candidate candidate : candidates)
		{
			if (candidate.task != active) continue;
			Decision d = candidate.decision;
			planner.offer(candidate, d.target.key, d.weapon.strike(),
				candidate.at, candidate.position, d.special, preference(room, tick, candidate));
		}
		return planner.choose();
	}

	private double preference(Room room, int tick, Candidate candidate)
	{
		Decision d = candidate.decision;
		Crab c = d.target;
		int distance = c.distance(room.player);
		int age = tick - c.born;
		double value = candidate.roleValue - 6 * Math.max(0, candidate.at - Math.max(tick, room.ready));
		if (c.partnerNulled && !c.big) value += 12;
		if (room.wave == 19 && c.wave == 19 && c.lane == Lane.WEST && age >= 5 && age <= 7
			&& c.claimedUntil <= tick && c.pendingDamage <= 0 && !opened.contains(c.key)) value += 3;
		if (intent.matches(c.key, d.weapon, tick) && !west19Handoff(c, tick)
			&& (room.wave != 31 || freshCleanup(room, c))) value += 4;
		if (c.hp < (c.big ? 16 : 8)) value += d.rule != null || opened.contains(c.key) ? 8 : 3;
		if (room.wave == 31 && c.big && !freshCleanup(room, c)) value -= 4;
		if (c.big) return value;
		if (room.wave == 31 && d.weapon.style == Style.MELEE && distance == 1) value += 3;
		if (room.wave < 20 && c.lane == Lane.SPLIT && age <= 2) value += 5;
		if (d.weapon.style == Style.MELEE && distance > 1)
		{
			// An interaction with a moving split can miss its contact cycle, even
			// when the native two-tile run makes its geometric ETA look immediate.
			boolean diagonal = c.point.getX() != room.player.getX() && c.point.getY() != room.player.getY();
			if (c.lane == Lane.SPLIT) value -= diagonal || room.wave == 31 ? 8 : 3;
		}
		if (d.weapon.style == Style.MELEE && clearMeleeContact(room, c)
			&& room.wave >= 9 && room.wave <= 12 && room.crabs.size() >= (room.wave == 9 ? 10 : 12))
		{
			int untilCheck = spawn(room, room.wave + 1, tick) - Math.max(tick, room.ready);
			if (untilCheck >= 3 && untilCheck <= 8) value += 9;
		}
		if (room.wave == 9 && d.weapon == Weapon.EYE && c.lane == Lane.SPLIT && age <= 7
			&& distance < Weapon.EYE.range) value += 10;
		if (d.rule != null && d.weapon.style == Style.MELEE && distance == 1) value += 4;
		return value;
	}

	private Decision prepareForBirth(Room room, int tick, Window next, Candidate best, List<Candidate> candidates)
	{
		Decision action = best.decision;
		if (room.wave == 5 && tick < room.ready && room.ready - tick <= 3 && next == null
			&& spawn(room, 6, tick) == room.ready && action.rule == null && !action.target.big
			&& action.target.hp >= 8 && !action.target.partnerNulled && !opened.contains(action.target.key))
		{
			west6PreparedAt = room.ready;
			return stage(Weapon.EYE, tile(3290, 4249), "Prepare West magic 6 during cooldown");
		}
		Decision follow = followPreparedWest6(room, tick, best, next, candidates);
		if (follow != null) return follow;
		return anticipateFresh(room, tick, best, next, candidates);
	}

	private Decision execute(Room room, int tick, Window next, Candidate best)
	{
		Decision action = best.decision;
		intent.select(action.target.key, action.weapon, tick);
		if (tick < best.first)
		{
			if (south20(action.target) && action.target.style == Style.RANGE && action.weapon == Weapon.SCYTHE)
			{
				Decision prepare = stage(action.weapon, best.position, "Prepare " + action.reason);
				prepare.approach = action.target;
				return prepare;
			}
			return stage(action.weapon, action.tile, "Prepare " + action.reason);
		}
		// While cooldown already prevents an attack, use spare movement to
		// shorten the next projectile. Reserved packets and blocked rays retain
		// their existing collision-aware approach; no ready attack is delayed.
		if (tick < room.ready && next != null && next.packet == Packet.WEST_8
			&& action.weapon.style != Style.MELEE && !room.obstructed.contains(action.target.key)
			&& action.target.distance(next.packet.stage) <= action.weapon.range
			&& AttackTiming.distance(next.packet.stage, AttackTiming.position(action.target.point, action.target.lane.ordinal(),
				tick - action.target.born, room.ready + 1 - tick), action.target.big) <= action.weapon.range)
			return stage(action.weapon, next.packet.stage, "Prepare West big 8 during cooldown: " + action.reason);
		if (tick < room.ready && next == null && action.weapon.style != Style.MELEE
			&& !room.obstructed.contains(action.target.key) && action.target.distance(room.player) > 2)
		{
			Tile close = AttackTiming.attackTile(room.player, action.target.point, action.target.big, 2);
			if (room.player.distanceTo(close) > 0 && (room.player.distanceTo(close) + 1) / 2 <= room.ready - tick)
				return stage(action.weapon, close, "Close during cooldown: " + action.reason);
		}
		// A future attack estimate is an explicit move, never an NPC click
		// that lets interaction pathing drag us through a far lane.
		if (best.at > tick)
		{
			Decision d = stage(action.weapon, best.position, "Plan " + action.weapon + " #" + action.target.index
				+ " @" + best.at + ": " + action.reason);
			d.approach = action.target;
			return d;
		}
		return action;
	}

	private Decision stageNext(Room room, int tick, Window next)
	{
		intent.clear();
		if (next != null)
		{
			// The northern overkill small is a moving survivor, not a fixed lane
			// spawn. Track its real position during the barrage cooldown.
			if (next.packet == Packet.NORTH_21)
			{
				Crab target = packetTarget(room, next, tick);
				if (target != null)
				{
					Decision d = stage(next.packet.weapon, next.packet.stage, "Approach " + next.packet.label);
					d.approach = target;
					return d;
				}
			}
			return stage(next.packet.weapon, next.packet.stage, "Reserve " + next.packet.label);
		}
		if (room.wave >= 16 && room.wave <= 18)
		{
			for (Crab parent : room.crabs)
			{
				int birth = parent.born + 55;
				if (parent.wave != 12 || parent.lane != Lane.SOUTH || !parent.big || parent.dying
					|| parent.hp <= 0 || parent.pendingDamage >= parent.hp || birth <= tick || birth > tick + 2) continue;
				int nineteen = spawn(room, 19, tick);
				if (nineteen >= 0 && nineteen <= birth) continue;
				// The children appear on opposite corners of the observed parent.
				// Use free movement and keep the next West 19 request one move away.
				Tile position = tile(parent.point.getX(), parent.point.getY() + 1);
				if (nineteen >= 0 && nineteen <= birth + 2)
					position = tile(Math.max(3289, Math.min(3293, position.getX())),
						Math.max(4246, Math.min(4250, position.getY())));
				if (position.equals(room.player) || parent.distance(position) < parent.distance(room.player))
					return stage(Weapon.SULPHUR, position, "Stage for South 12 split");
			}
		}
		Assignment upcoming = ASSIGNMENTS.stream().filter(a -> a.wave == room.wave + 1)
			.min(Comparator.comparingInt(a -> a.first)).orElse(null);
		if (upcoming != null) return stage(upcoming.weapon, upcoming.stage, "Prepare " + upcoming.name);
		return stage(Weapon.EYE, room.wave >= 29 ? tile(3297, 4249) : tile(3295, 4248),
			room.wave == 31 ? "Clear wave 30 and 31 survivors" : "Clear complete; stage");
	}

	private Decision prepareEast15North(Room room, Candidate ordinary, int tick)
	{
		if (room.wave != 14 || !rangerWestForEast15(room) || west14NeedsMage(room, tick)) return null;
		int birth = spawn(room, 15, tick);
		Tile east = tile(3301, 4249);
		int travel = (room.player.distanceTo(east) + 1) / 2;
		if (birth <= tick || birth > tick + 6 || travel > birth - tick + 2) return null;
		if (ordinary != null)
		{
			Crab target = ordinary.decision.target;
			if (target.big || target.hp < 8 || target.partnerNulled || opened.contains(target.key)
				|| ordinary.decision.rule != null && !"West melee 14".equals(ordinary.decision.rule)) return null;
			if (tick >= room.ready)
			{
				if (birth > tick + 2 || ordinary.at <= tick && target.distance(room.player) <= ordinary.decision.weapon.range
					&& !room.obstructed.contains(target.key)) return null;
				Decision wait = waitForFresh(room.ready, "East 15 north", birth, tick, Weapon.EYE, east);
				if (wait == null) return null;
				east15PreparedAt = birth;
				return wait;
			}
		}
		east15PreparedAt = birth;
		return stage(Weapon.EYE, east, "Prepare East 15 north");
	}

	private Decision prepareEast13Contact(Room room, Candidate ordinary, int tick)
	{
		int fifteen = room.spawns[15];
		Tile ranger = room.rangerPosition;
		if (room.wave < 15 || room.wave > 16 || fifteen < 0
			|| tick >= room.ready || room.ready - tick > 3 || ranger == null || ranger.getX() < 3297
			|| west14NeedsMage(room, tick)) return null;
		if (ordinary != null)
		{
			Crab current = ordinary.decision.target;
			if (current.big || current.hp < 8 || current.partnerNulled || opened.contains(current.key)) return null;
		}
		Crab parent = null, lastSmall = null;
		for (Crab c : room.crabs)
		{
			if (east13(c) && c.style == Style.MELEE && eligible(room, c, tick) && !east13Window(room, c, tick)) parent = c;
			if (!east15Uncovered(c, fifteen)) continue;
			if (c.slot != 'S' || c.style != Style.RANGE || c.partnerNulled || c.distance(ranger) > Weapon.PIPE.range) return null;
			lastSmall = c;
		}
		if (parent == null || lastSmall == null) return null;
		// The ranger is positioned to cover the only remaining small. Use
		// cooldown movement to reach the parent without releasing its attack.
		return stage(Weapon.SCYTHE, east13Contact(room.player, parent.point), "Approach East 13 during East 15 coverage");
	}

	private static Tile east13Contact(Tile player, Tile parent)
	{
		int x = parent.getX(), y = parent.getY();
		int nearestX = Math.max(x, Math.min(player.getX(), x + 1));
		int nearestY = Math.max(y, Math.min(player.getY(), y + 1));
		return List.of(tile(nearestX, y + 2), tile(x - 1, nearestY), tile(x + 2, nearestY), tile(nearestX, y - 1))
			.stream().filter(t -> t.getX() >= 3290 && t.getX() <= 3301 && t.getY() >= 4243 && t.getY() <= 4254)
			.min(Comparator.comparingInt(player::distanceTo).thenComparingInt(t ->
				Math.abs(t.getX() - player.getX()) + Math.abs(t.getY() - player.getY())))
			.orElse(player);
	}

	private Decision openEast15North(Room room, int tick)
	{
		int birth = room.spawns[15];
		if (room.wave != 15 || birth < 0 || tick > birth + 4 || west14NeedsMage(room, tick)
			|| !rangerWestForEast15(room) && east15PreparedAt != birth) return null;
		Tile stage = tile(3301, 4249);
		for (Crab c : room.crabs)
		{
			if (c.born != birth || c.wave != 15 || c.big || c.lane != Lane.EAST || c.slot != 'N'
				|| c.style != Style.MAGIC || c.hp <= 0 || c.dying || c.nulled || c.pendingDamage > 0
				|| c.claimed(tick) || c.awaitingHit(tick) || opened.contains(c.key)) continue;
			Tile next = AttackTiming.position(c.point, c.lane.ordinal(), tick - birth, 1);
			if (tick >= room.ready && !room.obstructed.contains(c.key) && next.distanceTo(room.player) <= Weapon.EYE.range)
				return new Decision(c, Weapon.EYE, stage, false, null, "Early East 15 north share");
			if (east15PreparedAt == birth && tick < birth + 3 && !stage.equals(room.player))
				return stage(Weapon.EYE, stage, "Approach East 15 north");
		}
		return null;
	}

	private static boolean rangerWestForEast15(Room room)
	{
		return room.rangerPosition != null && room.rangerPosition.getX() <= 3295;
	}

	private static boolean west14NeedsMage(Room room, int tick)
	{
		return room.crabs.stream().anyMatch(c -> c.wave == 14 && c.lane == Lane.WEST && !c.big
			&& c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick)
			&& (c.style == Style.MAGIC || c.style == Style.MELEE && (c.hp < 8 || c.distance(room.player) <= 1)));
	}

	private Decision followPreparedWest6(Room room, int tick, Candidate old, Window next, List<Candidate> candidates)
	{
		Crab ordinary = old.decision.target;
		if (room.wave != 6 || west6PreparedAt != room.spawns[6] || tick > west6PreparedAt + 1
			|| tick < room.ready || next != null || old.decision.rule != null || ordinary.big
			|| ordinary.hp < 8 || ordinary.partnerNulled || opened.contains(ordinary.key)) return null;
		for (Candidate fresh : candidates)
		{
			Crab c = fresh.decision.target;
			if (c.wave != 6 || c.lane != Lane.WEST || c.slot != 'N' || c.big || c.born != west6PreparedAt
				|| fresh.decision.weapon != Weapon.EYE || fresh.first > tick || fresh.at <= tick || fresh.at > tick + 2) continue;
			// The cooldown preparation may need one final movement tick. It shares
			// the general continuous allowance; changing targets cannot extend it.
			if (freshWaitUntil < 0) freshWaitUntil = tick + 1;
			Decision wait = waitForFresh(room.ready, "prepared West6:" + c.key, fresh.at, tick, Weapon.EYE, fresh.position);
			if (wait != null) { wait.approach = c; return wait; }
		}
		return null;
	}

	private Decision anticipateFresh(Room room, int tick, Candidate old, Window next, List<Candidate> candidates)
	{
		Crab target = old.decision.target;
		if (!staleOrdinary(room, old) || room.ready > tick + 2 || next != null && next.due <= tick + 2) return null;
		int horizon = Math.max(tick, room.ready) + 2;
		// An observed fresh target can justify a bounded approach, never a fabricated attack.
		for (Candidate fresh : candidates)
		{
			Crab c = fresh.decision.target;
			if (c.born < tick - 2 || c.wave <= target.wave || fresh.at <= tick || fresh.at > horizon) continue;
			Decision wait = waitForFresh(room.ready, "seen:" + c.key, fresh.at, tick, fresh.decision.weapon, fresh.position);
			if (wait != null) { wait.approach = c; return wait; }
		}
		int upcoming = room.wave + 1, born = spawn(room, upcoming, tick);
		if (born >= tick && born <= tick + 2)
		{
			for (Assignment a : ASSIGNMENTS)
			{
				if (a.wave != upcoming) continue;
				Tile origin = a.lane == Lane.WEST ? tile(3281, a.big || a.slot == 'S' ? 4248 : 4249)
					: a.lane == Lane.EAST ? tile(a.big ? 3309 : 3310, a.big || a.slot == 'S' ? 4248 : 4249)
					: tile(a.big || a.slot == 'W' ? 3295 : 3296, 4233);
				for (int at = Math.max(room.ready, Math.max(tick, born)); at <= horizon; at++)
				{
					Tile point = AttackTiming.position(origin, a.lane.ordinal(), 0, at + 1 - born);
					Tile position = AttackTiming.attackTile(room.player, point, a.big, a.weapon.range);
					int travel = Math.max(0, (room.player.distanceTo(position) + 1) / 2 - 1);
					int back = next == null ? 0 : returnTravel(position, next);
					if (tick + travel > at || AttackTiming.distance(position, point, a.big) > a.weapon.range
						|| next != null && at + Math.max(a.weapon.cooldown, back) > next.due) continue;
					Decision wait = waitForFresh(room.ready, "lane:" + upcoming, Math.max(tick + 1, at), tick, a.weapon, a.stage);
					if (wait != null) return wait;
					break;
				}
			}
		}
		// Big combat death is five animation ticks, plus up to three moving ticks.
		// Predict only the observed late body interval; a missed forecast releases in two ticks.
		for (Crab parent : room.crabs)
		{
			Integer seen = parentDeathSeen.get(parent.key);
			int birth = parent.dying && parent.hp <= 0 && parent.splitAt >= tick ? parent.splitAt
				: seen != null ? seen + 7 : parent.big && !parent.dying && parent.hp > 0
				&& tick - parent.born >= 52 ? parent.born + 55 : -1;
			if (birth <= tick || birth > horizon) continue;
			Tile position = AttackTiming.attackTile(room.player, parent.point, true, 1);
			if (next != null && birth + Math.max(Weapon.EYE.cooldown, returnTravel(position, next)) > next.due) continue;
			Decision wait = waitForFresh(room.ready, "parent:" + parent.key, birth, tick, Weapon.EYE, position);
			if (wait != null) return wait;
		}
		return null;
	}

	private boolean staleOrdinary(Room room, Candidate old)
	{
		Crab target = old.decision.target;
		int wavesOld = room.wave - target.wave;
		// A never-hit two-wave-old filler can wait for a concrete near-term
		// spawn or split. Confirmed survivors keep their follow-up until the
		// existing four-wave threshold, and named work never yields here.
		return room.wave < 20 && !target.big && old.decision.rule == null && !target.partnerNulled
			&& (wavesOld >= 4 || wavesOld >= 2 && target.hp >= 8 && !opened.contains(target.key));
	}

	private Decision waitForFresh(int ready, String key, int at, int tick, Weapon weapon, Tile position)
	{
		// Cooldown movement costs no ready tick. Actual attacks reset the
		// ready allowance; changing wave, parent or child identity never does.
		if (tick < ready) return stage(weapon, position, "Approach fresh during cooldown: " + key);
		if (freshWaitUntil < 0) freshWaitUntil = Math.min(tick + 1, at - 1);
		if (tick > freshWaitUntil) return null;
		return stage(weapon, position, "Wait for fresh crab: " + key);
	}

	private static final class Candidate
	{
		final Decision decision;
		final double roleValue;
		final int first, at;
		final Task task;
		final Tile position;
		Candidate(Decision decision, Task task, double roleValue, int first, int at, Tile position)
		{
			this.decision = decision; this.task = task; this.roleValue = roleValue;
			this.first = first; this.at = at; this.position = position;
		}
	}

	private static boolean clearMeleeContact(Room room, Crab target)
	{
		if (room.obstructed.contains(target.key)) return false;
		int distance = target.distance(room.player);
		return distance == 1 || distance == 2
			&& (target.point.getX() == room.player.getX() || target.point.getY() == room.player.getY());
	}

	private Decision prepareSouth29(Room room, Window next, int tick)
	{
		if (next == null || next.packet != Packet.SOUTH_29 || next.due != room.spawns[29] + 7
			|| tick < room.spawns[29] + 1 || tick >= next.due || Math.abs(room.player.getX() - next.packet.stage.getX()) < 2
			|| room.player.getY() <= 4245) return null;
		if (south29Return(room.player, next.packet.stage) < next.due - Math.max(tick, room.ready)
			|| packetTarget(room, next, tick) == null) return null;
		// Cross toward the middle before following the south doorway. A
		// moving melee interaction can otherwise stay on the side corridor.
		return stage(next.packet.weapon, south29Waypoint(room.player, next.packet.stage), "Prepare South big 29 doorway");
	}

	private static Tile south29Waypoint(Tile from, Tile doorway)
	{
		if (from.getY() < 4247) return doorway;
		int dx = from.getX() - doorway.getX();
		if (Math.abs(dx) < 3) return doorway;
		return tile(doorway.getX() + 2 * Integer.signum(dx), Math.min(4249, from.getY()));
	}

	private static int south29Return(Tile from, Tile doorway)
	{
		Tile turn = south29Waypoint(from, doorway);
		return (from.distanceTo(turn) + 1) / 2 + (turn.distanceTo(doorway) + 1) / 2;
	}

	private static int returnTravel(Tile position, Window next)
	{
		int ticks = (position.distanceTo(next.packet.stage) + 1) / 2;
		// The filler owns its request cycle and West8 must start its birth
		// cycle already in sight. Return moves use only the cycles between.
		if (next.packet == Packet.WEST_8 && ticks > 0) ticks++;
		return ticks;
	}

	private void add(List<Candidate> candidates, Room room, Window next, Decision d, double roleValue, int tick, int first, int last)
	{
		Crab c = d.target;
		for (int at = Math.max(first, Math.max(tick, room.ready)); at <= Math.min(tick + RoomPlanner.HORIZON - 1, Math.min(last, c.born + 48)); at++)
		{
			int age = tick - c.born;
			int model = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), age);
			int color = model != c.style.ordinal() ? c.style.ordinal()
				: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), at + 1 - c.born);
			if (color != d.weapon.style.ordinal()) continue;
			Tile target = AttackTiming.position(c.point, c.lane.ordinal(), age, at + 1 - tick);
			Tile position = AttackTiming.attackTile(room.player, target, c.big, d.weapon.range);
			// Native processing can run two tiles and attack in the request's own cycle.
			int travel = Math.max(0, (room.player.distanceTo(position) + 1) / 2 - 1);
			// A currently blocked ray still requires an observed reposition before attacking.
			if (room.obstructed.contains(c.key)) travel = Math.max(1, travel);
			if (tick + travel > at || AttackTiming.distance(position, target, c.big) > d.weapon.range) continue;
			// Travel during cooldown overlaps it, both on approach and on return to a packet.
			int returnTravel = next == null ? 0 : returnTravel(position, next);
			// A diagonal melee interaction near the far side can run one tile
			// east of the estimate before attacking. Leave room to reach West 8 at birth.
			if (next != null && next.packet == Packet.WEST_8 && position.getX() >= 3298
				&& d.weapon.style == Style.MELEE && (c.fighting || c.lane == Lane.SPLIT)) returnTravel++;
			// Leave a native movement tick when a fighting melee filler can move before impact.
			if (next != null && next.packet == Packet.SOUTH_22 && d.weapon.style == Style.MELEE
				&& (c.fighting || c.lane == Lane.SPLIT))
				returnTravel++;
			// The final projectile uses its request cycle. Only subsequent moves can
			// put the mage beside South 26 before the West 28 entry observation.
			if (next != null && next.packet == Packet.SOUTH_26 && returnTravel >= 2)
				returnTravel++;
			// A moving north-side filler can end a tile beyond its planned melee contact.
			// Budget the extra return step before the south 29 doorway Scythe.
			if (next != null && next.packet == Packet.SOUTH_29)
			{
				returnTravel = Math.max(returnTravel, south29Return(position, next.packet.stage));
				if (d.rule == null && d.weapon.style == Style.MELEE && position.getY() >= 4249) returnTravel++;
			}
			// Use the late sweep's spare ticks on an uncovered assigned mage.
			// If low rolls exhaust that window, preserve the parent rather than
			// permanently NULL it with the wrong-style special.
			boolean magicRecovery = next != null && next.packet.weapon == Weapon.DINH && d.weapon == Weapon.EYE
				&& dinhThreatensRequiredMagic(room, c, tick);
			if (next != null && !next.packet.label.equals(d.rule) && !magicRecovery && !(next.packet == Packet.SOUTH_22 && tick > next.due + 1)
				&& at + Math.max(d.weapon.cooldown, returnTravel) > next.due) return;
			candidates.add(new Candidate(d, task(room, tick, next, d, first), roleValue, first, at, position));
			return;
		}
	}

	private boolean protectedTarget(Room room, Crab c, int tick)
	{
		if (west19CoveredByRanger(room, c, tick)) return true;
		if (c.wave == 26 && c.lane == Lane.SOUTH && c.big && room.wave < 29) return true;
		if (c.wave == 12 && !c.big && (c.lane == Lane.EAST && !completed.contains("12 east scythe") && tick - c.born <= 9
			|| c.lane == Lane.WEST && c.slot == 'S' && !completed.contains("12 west Dinh") && tick - c.born <= (scythe12 < 0 ? 15 : Math.min(17, scythe12 + 8 - c.born)))) return true;
		if (c.wave == 21 && c.lane == Lane.WEST && !c.big && !completed.contains("21 west barrage") && tick - c.born < 3) return true;
		if (c.wave == 22 && c.lane == Lane.SOUTH && c.slot == 'W' && !c.big && !completed.contains("22 south Dinh") && tick - c.born <= 10) return true;
		return false;
	}

	private static boolean rangerPacket(Crab c, int tick)
	{
		int age = tick - c.born;
		// Preserve the primary identity through the partner's upcoming flicker,
		// including an earlier magic color whose projectile would claim that tick.
		if (c.big) return c.wave == 24 && c.lane == Lane.WEST && age <= 6
			|| c.wave == 27 && c.lane == Lane.SOUTH && age <= 12
			|| c.wave == 30 && c.lane == Lane.WEST && age <= 14;
		return c.wave == 23 && c.lane == Lane.WEST && age <= 10
			|| c.wave == 28 && c.lane == Lane.SOUTH && age <= 9
			|| c.wave == 29 && c.lane == Lane.WEST && age <= 10
			|| c.wave == 30 && c.lane == Lane.SOUTH && c.slot == 'E' && age <= 6
			|| c.wave == 31 && (c.lane == Lane.WEST && age <= 10
				|| c.lane == Lane.SOUTH && age <= 11 || c.lane == Lane.EAST && c.slot == 'S' && age <= 20);
	}

	// Give an observable ranger positioned for the West 19 rotation its age-three shot.
	// A confirmed nonlethal flight, a NULL, or a missed deadline releases the fallback.
	private static boolean west19CoveredByRanger(Room room, Crab c, int tick)
	{
		int due = c.born + 3;
		if (room.wave != 19 || c.wave != 19 || c.lane != Lane.WEST || !c.big
			|| c.partnerNulled || c.claimedUntil > tick || tick > due || room.partnerReady > due
			|| room.rangerPosition == null || room.rangerPosition.getX() > 3295) return false;
		Tile atLaunch = AttackTiming.position(c.point, c.lane.ordinal(), tick - c.born, due + 1 - tick);
		return AttackTiming.distance(room.rangerPosition, atLaunch, true) <= Weapon.EYE.range;
	}

	private static boolean west19Handoff(Crab c, int tick)
	{
		// Ranger's recorded Eye request is age 3 (4 is the recovery edge). Other
		// equally early work wins here; this never suppresses the only ready target.
		return c.wave == 19 && c.lane == Lane.WEST && c.big && tick - c.born <= 4 && !c.partnerNulled;
	}

	private static boolean rangerMagic(Crab c)
	{
		return c.lane != Lane.SPLIT && (c.wave == 16 || c.wave == 9 && c.lane == Lane.EAST
			|| c.wave == 11 && c.lane == Lane.SOUTH && c.slot == 'E'
			|| c.wave == 13 && c.lane == Lane.WEST || c.wave == 14 && c.lane == Lane.SOUTH
			|| c.wave == 15 && c.lane == Lane.EAST);
	}

	private static boolean rangerOwned(Crab c)
	{
		// Ordinary ownership can yield when the partner can never damage this lifetime.
		// Saved packet identities remain protected independently by rangerPacket.
		if (c.partnerNulled) return false;
		if (c.big || c.lane == Lane.SPLIT) return false;
		return c.wave == 16 || c.wave == 2 && c.lane == Lane.SOUTH && c.slot == 'W'
			|| c.style == Style.MAGIC && rangerMagic(c)
			|| c.style == Style.RANGE && !(c.wave == 15 && c.lane == Lane.WEST && c.slot == 'S');
	}

	private boolean guidanceDeferred(Room room, Crab c, int tick)
	{
		// Jordan never targets the original wave-1 melee, and leaves wave-3 lane melee for expiry.
		if (!c.big && (c.wave == 1 || c.wave == 3) && c.lane != Lane.SPLIT && c.style == Style.MELEE) return true;
		if (east13(c) && !east13Window(room, c, tick)) return true;
		// One south-11 Ayak precedes opening west-11, leaving that parent's
		// children until the wave-13 admission. A NULL/claimed south can yield.
		if (c.big && c.wave == 11 && c.lane == Lane.WEST && !completed.contains("South magic 11")
			&& room.crabs.stream().anyMatch(south -> !south.big && south.wave == 11 && south.lane == Lane.SOUTH
				&& south.slot == 'W' && eligible(room, south, tick) && tick - south.born <= 20)) return true;
		// The east fighting parent is the first mage-19 opening. Do not let
		// a shorter south ray or NPC allocation order reverse that assignment.
		if (c.big && c.wave == 19 && c.lane == Lane.SOUTH
			&& room.crabs.stream().anyMatch(east -> east.big && east.wave == 19 && east.lane == Lane.EAST
				&& !opened.contains(east.key) && eligible(room, east, tick))) return true;
		return false;
	}

	private static boolean optionalWest27Allowed(Room room, Crab c, int tick)
	{
		if (!c.big || c.wave != 27 || c.lane != Lane.WEST) return true;
		// This optional parent is a last-body luxury, including on a retry or
		// confirmed follow-up. Queued lethal damage, NULL and ownership never
		// make another positive-HP body already dead.
		return tick - c.born <= 9 && c.point.getX() <= 3291 && !c.fighting
			&& (c.point.getY() == 4248 || c.point.getX() >= 3290 && Math.abs(c.point.getY() - 4248) <= 1)
			&& room.crabs.stream().noneMatch(other -> other.key != c.key && other.hp > 0 && !other.dying);
	}

	private static boolean east13(Crab c)
	{
		return c.big && c.wave == 13 && c.lane == Lane.EAST;
	}

	private static boolean east15Uncovered(Crab c, int birth)
	{
		return c.born == birth && c.wave == 15 && c.lane == Lane.EAST && !c.big
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp;
	}

	private boolean east13Window(Room room, Crab parent, int tick)
	{
		if (room.wave < 15) return false;
		int age = tick - parent.born;
		boolean followup = opened.contains(parent.key);
		if (room.wave == 18)
		{
			// Preserve an opened survivor through wave 18, subject to the next
			// wave-19 cooldown budget. Only open a missed parent at clear contact.
			return followup || parent.distance(room.player) == 1 && !room.obstructed.contains(parent.key);
		}
		// Keep pursuing a confirmed survivor. If East 15 gets behind, release the
		// parent with enough time for a combat kill before the wave-19 check.
		if (followup || age >= 31) return true;
		int fifteen = room.spawns[15];
		if (fifteen < 0) return age >= 29;
		return room.crabs.stream().noneMatch(crab -> east15Uncovered(crab, fifteen));
	}

	private static boolean cleanupRescue(Room room, Crab target)
	{
		return room.wave >= 30 && (target.wave >= 30 || freshCleanup(room, target))
			&& !dimmed(room, target) && target.partnerNulled && target.hp > 0 && !target.dying;
	}

	private static boolean finalLivingCleanup(Room room, Crab target)
	{
		return room.wave == 31 && target.hp > 0 && !target.dying
			&& room.crabs.stream().noneMatch(other -> other.key != target.key && other.hp > 0 && !other.dying);
	}

	private static boolean cleanupCooperation(Room room, Crab target)
	{
		return cleanupRescue(room, target) || finalLivingCleanup(room, target);
	}

	private static boolean requiredBig(Crab c)
	{
		return c.big && (c.wave == 23 && c.lane == Lane.SOUTH || c.wave == 24 && (c.lane == Lane.SOUTH || c.lane == Lane.EAST || c.lane == Lane.WEST)
			|| (c.wave == 25 || c.wave == 26) && c.lane == Lane.WEST);
	}

	private static boolean assignedPostcapBig(Crab c)
	{
		return south20(c) || requiredBig(c) || c.big && (c.wave == 29 && c.lane == Lane.SOUTH
			|| c.wave == 30 && c.lane == Lane.EAST);
	}

	private static boolean dinhThreatensRequiredMagic(Room room, Crab c, int tick)
	{
		// Native Hunt uses the lower-left square for both its five-tile radius
		// and its singleton ray. A large footprint alone is not in the sweep.
		return assignedPostcapBig(c) && c.style == Style.MAGIC && c.hp > 0 && !c.dying && !c.nulled
			&& tick - c.born < 49 && !c.awaitingHit(tick) && matchesNext(c, Style.MAGIC, tick)
			&& c.point.distanceTo(room.player) <= 5 && !room.dinhObstructed.contains(c.key);
	}

	private static boolean south20(Crab c)
	{
		return c.big && c.wave == 20 && c.lane == Lane.SOUTH;
	}

	private Decision south20AfterBarrage(Room room, List<Window> windows, int tick)
	{
		if (!completed.contains("21 west barrage")) return null;
		for (Crab c : room.crabs)
		{
			if (!south20(c) || c.hp <= 0 || !eligible(room, c, tick) || !matchesNext(c, Style.MELEE, tick)
				|| !clearMeleeContact(room, c)) continue;
			Tile position = AttackTiming.attackTile(room.player, c.point, true, 1);
			Window dinh = windows.stream().filter(w -> w.packet == Packet.SOUTH_22).findFirst().orElse(null);
			if (dinh != null && tick + Math.max(Weapon.SCYTHE.cooldown, returnTravel(position, dinh) + 1) > dinh.due) continue;
			return new Decision(c, Weapon.SCYTHE, position, false, "21 South20 scythe", "21 South20 scythe");
		}
		return null;
	}

	private static boolean west30MeleeTakeover(Room room, Crab target, int tick)
	{
		int age = tick - target.born;
		if (room.wave != 31 || target.wave != 30 || target.lane != Lane.WEST || !target.big
			|| target.style != Style.MELEE || age < 26 || age >= 49) return false;
		// The partner's complete range window has ended. Finish a surviving
		// parent before it expires and creates another late pair, while keeping
		// serviceable own east30/31 work and all partner-NULL rescue ahead.
		return room.crabs.stream().noneMatch(own -> own.lane == Lane.EAST
			&& (own.wave == 30 && own.big || own.wave == 31 && !own.big && own.slot == 'N')
			&& own.style == Style.MAGIC && own.hp > 0 && !own.dying && !own.nulled
			&& !dimmed(room, own) && tick - own.born < 49 && own.pendingDamage < own.hp);
	}

	private boolean finishBig(Crab c, Room room, int tick)
	{
		int age = tick - c.born;
		if (west30MeleeTakeover(room, c, tick)) return true;
		// These parents remain assigned after their initial rotation window.
		// Bad damage, travel or a blocked packet must not abandon an unopened big.
		if (assignedPostcapBig(c) && (c.wave != 23 || age >= 7)) return true;
		if (south20(c) && age >= 7) return true;
		if (opened.contains(c.key) && ASSIGNMENTS.stream().anyMatch(a -> a.big && a.matches(c))
			&& (room.wave < 21 || c.wave >= 20 || age < 26)) return true;
		// Post-Dinh recovery: the east wave-22 fighting big, or west melee big,
		// and a south wave-23 survivor after the ranger opening (including a zero hit). Never open generic magic bigs.
		return room.wave >= 23 && room.wave <= 24 && c.wave == 22 && c.style == Style.MELEE
			|| c.wave == 23 && c.lane == Lane.SOUTH && c.style == Style.MELEE && age >= 5
			|| c.wave == 24 && c.lane == Lane.WEST && age >= 7 && (c.style == Style.MAGIC || c.style == Style.MELEE);
	}

	private static int cluster(Room room, Crab target, int tick)
	{
		return (int) room.crabs.stream().filter(c -> !c.big && eligible(room, c, tick) && matchesNext(c, Style.MELEE, tick)
			&& c.distance(room.player) <= 1 && c.point.distanceTo(target.point) <= 1).count();
	}

	private static Decision stage(Weapon weapon, Tile tile, String reason) { return new Decision(null, weapon, tile, false, null, reason); }
	public static Tile tile(int x, int y) { return new Tile(x, y, 0); }
}
