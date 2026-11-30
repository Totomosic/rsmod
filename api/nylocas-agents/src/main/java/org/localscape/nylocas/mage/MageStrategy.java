package org.localscape.nylocas.mage;

import java.util.ArrayDeque;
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
import org.localscape.nylocas.CleanupMelee;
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
		public final Set<Integer> obstructed = new HashSet<>();
		// Dinh's hunt checks only the NPC's lower-left square, unlike attack LOS.
		public final Set<Integer> dinhObstructed = new HashSet<>();
		public final int[] spawns = new int[32];
		public int wave, ready, specialEnergy;
		private int strategyVersion = 1;
		public void configureStrategy(int version)
		{
			if (version != 1 && version != 2) throw new IllegalArgumentException("Unsupported strategy: " + version);
			strategyVersion = version;
		}
		public boolean strategyTwo() { return strategyVersion == 2; }
		public Tile player = tile(3296, 4244);
		public Tile rangerPosition, previousRangerPosition;
		public boolean shadowOpening = true;
		private boolean barrageBookAvailable, barragePreparationAvailable;
		public void observeBarrageBook(int book, boolean canPrepare)
		{
			barrageBookAvailable = book == 1;
			barragePreparationAvailable = book == 2 && canPrepare;
		}
		private boolean southElevenSwap;
		public void observeSouthElevenSwap(boolean canPrepare) { southElevenSwap = canPrepare; }
		// Read-only native utility observations; the optional packet never credits an uncast spell.
		public boolean extraDinh25Enabled;
		// Absolute next attack tick inferred from the partner’s observed action delay.
		public int partnerReady;
		public void observePartner(Tile position, int ready)
		{
			previousRangerPosition = rangerPosition;
			rangerPosition = position;
			partnerReady = ready;
		}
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
		private boolean prepareBarrage;
		public boolean prepareOptionalBarrage() { return prepareBarrage; }
		private int dinh22AfterClear = -1;
		private int prepareUntil = -1;
		private boolean chargeAfterTwelve;
		public boolean prepareChargeAfterTwelve() { return chargeAfterTwelve; }
		private boolean southElevenSwapMove;
		public boolean moveBeforeSouthElevenSwap() { return southElevenSwapMove; }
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

	private static final List<Assignment> V2_ASSIGNMENTS = new ArrayList<>();
	static
	{
		for (Assignment assignment : ASSIGNMENTS)
			if (!assignment.name.equals("West magic 6") && !assignment.name.equals("South magic 7")
				&& !assignment.name.equals("West big 11") && !assignment.name.equals("South big 24"))
				V2_ASSIGNMENTS.add(assignment);
		V2_ASSIGNMENTS.add(new Assignment("East melee big 6", 6, Lane.EAST, (char) 0, true,
			Weapon.SCYTHE, 7, 30, 3301, 4248));
		V2_ASSIGNMENTS.add(new Assignment("South east magic 11", 11, Lane.SOUTH, 'E', false,
			Weapon.EYE, 5, 20, 3297, 4245));
	}

	private static List<Assignment> assignments(Room room)
	{
		return room.strategyVersion == 2 ? V2_ASSIGNMENTS : ASSIGNMENTS;
	}

	private final Set<Integer> westFiveChildren = new HashSet<>();
	private boolean westFiveSplitHit;
	private final Set<String> completed = new HashSet<>();
	private final Set<Integer> opened = new HashSet<>();
	private final AttackIntent<Weapon> intent = new AttackIntent<>();
	private int south26Sweep = -1, scythe12 = -1, barrage21 = -1, dinh22DeferredUntil = -1;
	private final Map<Integer, Integer> parentDeathSeen = new HashMap<>();
	private final Map<Integer, Integer> firstRangeOpportunity = new HashMap<>();
	private int freshWaitUntil = -1;
	private int west6PreparedAt = -1;
	private int east15PreparedAt = -1;
	private int eastBarrage11Tick = -1;
	private int westDinh12Tick = -1, east24ScytheTick = -1;
	private boolean south11GroundPrepared;
	private boolean eastThirtySeen, eastThirtyDead, postEastThirtyMagic, earlyCleanupHandoff;
	private int staged22ContactKey = -1, staged22ContactAt = -1, unsafe22ContactAt = -1;
	private static final class EarlySplit
	{
		final int parent, born;
		final boolean southFour, westFive;
		final Tile point, stage;
		EarlySplit(Crab c)
		{
			parent = c.key; born = c.splitAt; point = c.point;
			southFour = c.wave == 4 && c.lane == Lane.SOUTH;
			westFive = c.wave == 5 && c.lane == Lane.WEST;
			stage = c.point.getX() < 3290 ? tile(3291, Math.max(4243, Math.min(4252, c.point.getY() + 1)))
				: c.point.getY() < 4243 ? tile(Math.max(3292, Math.min(3299, c.point.getX() + 1)), 4243)
				: tile(Math.max(3292, Math.min(3299, c.point.getX() - 1)), Math.max(4245, Math.min(4252, c.point.getY() + 1)));
		}
	}
	private final Map<Integer, EarlySplit> earlySplits = new HashMap<>();
	private final Set<Integer> earlyChildren = new HashSet<>();
	private final Set<Integer> southFourChildren = new HashSet<>();
	private int southFourPacketAt = -1;
	private EarlySplit earlyPlan;


	public void reset()
	{
		completed.clear();
		westFiveChildren.clear(); westFiveSplitHit = false;
		earlySplits.clear(); earlyChildren.clear(); southFourChildren.clear(); earlyPlan = null; southFourPacketAt = -1;
		westDinh12Tick = east24ScytheTick = -1;
		south11GroundPrepared = false;
		eastThirtySeen = eastThirtyDead = postEastThirtyMagic = earlyCleanupHandoff = false;
		staged22ContactKey = staged22ContactAt = unsafe22ContactAt = -1;
		opened.clear();
		intent.clear();
		south26Sweep = scythe12 = barrage21 = dinh22DeferredUntil = -1;
		parentDeathSeen.clear();
		firstRangeOpportunity.clear();
		freshWaitUntil = west6PreparedAt = east15PreparedAt = eastBarrage11Tick = -1;
	}

	public void attacked(Decision decision, int observationTick)
	{
		attacked(decision, observationTick, observationTick - 1);
	}

	public void attacked(Decision decision, int observationTick, int requestTick)
	{
		intent.clear();
		if (eastThirtyDead && decision.weapon.style == Style.MAGIC) postEastThirtyMagic = true;
		if (westFiveChildren.contains(decision.target.key)) westFiveSplitHit = true;
		if (earlyChildren.contains(decision.target.key)) earlyPlan = null;
		if ("South4 red intercept".equals(decision.rule)) southFourPacketAt = requestTick;
		if ("West magic 6".equals(decision.rule)) southFourPacketAt = -1;
		if (decision.dinh22AfterClear >= 0) dinh22DeferredUntil = decision.dinh22AfterClear;
		freshWaitUntil = west6PreparedAt = east15PreparedAt = -1;
		if (decision.rule != null) completed.add(decision.rule);
		if ("21 South20 scythe".equals(decision.rule)) completed.add("21 north sulphur");
		opened.add(decision.target.key);
		// AnimationChanged can precede the next GameTick counter increment.
		// Never move a follow-up earlier than five ticks after the real request.
		int anchor = Math.max(requestTick, observationTick - 1);
		if ("12 west Dinh".equals(decision.rule)) westDinh12Tick = anchor;
		if ("East barrage 11".equals(decision.rule)) eastBarrage11Tick = anchor;
		if ("12 east scythe".equals(decision.rule)) { scythe12 = anchor; south11GroundPrepared = false; }
		if ("26 Dinh on 28".equals(decision.rule)) south26Sweep = anchor;
		if ("29 south Dinh".equals(decision.rule))
		{
			completed.add("26 Dinh on 28"); completed.add("South big 29");
		}
		if ("21 west barrage".equals(decision.rule)) barrage21 = anchor;
		if (decision.weapon == Weapon.SCYTHE && decision.target.big && decision.target.wave == 24
			&& decision.target.lane == Lane.EAST) east24ScytheTick = anchor;
		decision.target.ownHitUntil = observationTick + (decision.weapon.style == Style.MELEE ? 1 : 2);
		decision.target.ownHitHp = decision.target.hp;
	}

	static boolean eligible(Room room, Crab c, int tick)
	{
		return !v2RangerOwned(room, c) && c.hp > 0 && !c.dying && !c.nulled && optionalWest27Allowed(room, c, tick)
			&& (!c.claimed(tick) || cleanupCooperation(room, c)) && !c.awaitingHit(tick) && tick - c.born < 49
			&& (room.wave - c.wave <= MAX_WAVE_AGE || assignedPostcapBig(c) || room.wave == 18 && east13(c))
			&& (cleanupCooperation(room, c) || (!rangerOwned(c) || room.strategyVersion == 2 && c.wave == 11 && c.lane == Lane.SOUTH
				|| pillarEastBlocker(room, c, tick)) && !rangerPacket(c, tick))
			&& !dimmed(room, c);
	}

	private static boolean freshCleanup(Room room, Crab crab)
	{
		return WaveSchedule.freshForCleanup(room.spawns[29], crab.wave, crab.born);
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
		EAST_6("East melee big 6", 6, Lane.EAST, '\0', true, Weapon.SCYTHE, 3301, 4248),
		WEST_8("West big 8", 8, Lane.WEST, '\0', true, Weapon.EYE, 3290, 4249),
		EAST_11("East barrage 11", 11, Lane.EAST, '\0', false, Weapon.BARRAGE, 3301, 4249),
		EAST_12("12 east scythe", 12, Lane.EAST, '\0', false, Weapon.SCYTHE, 3301, 4248),
		WEST_12("12 west Dinh", 12, Lane.WEST, 'S', false, Weapon.DINH, 3293, 4249),
		WEST_21("21 west barrage", 21, Lane.WEST, '\0', false, Weapon.BARRAGE, 3290, 4249),
		NORTH_21("21 north sulphur", -1, null, '\0', false, Weapon.SULPHUR, 3291, 4251),
		SOUTH_22("22 south Dinh", 22, Lane.SOUTH, 'W', false, Weapon.DINH, 3295, 4244),
		SOUTH_26("26 Dinh on 28", 26, Lane.SOUTH, '\0', true, Weapon.DINH, 3293, 4245),
		SOUTH_29_DINH("29 south Dinh", 29, Lane.SOUTH, '\0', true, Weapon.DINH, 3295, 4243),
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
		int s6 = spawn(room, 6, tick), s8 = spawn(room, 8, tick);
		// Reserve the entry swing and its travel while still clearing the observed west-five children.
		if (room.strategyVersion == 2 && s6 >= 0 && room.wave >= 5 && room.wave <= 7)
			result.add(new Window(Packet.EAST_6, 6, s6 + 7, s6 + 8));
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
		if (s22 >= 0 && room.wave < 29) result.add(new Window(Packet.SOUTH_22, 22,
			Math.max(s22 + (room.strategyVersion == 2 ? 13 : 9), dinh22DeferredUntil),
			s22 + (room.strategyVersion == 2 ? 19 : dinh22DeferredUntil >= 0 ? 15 : 19)));
		if (s28 >= 0 && room.wave < 31 && !insta29(room)) result.add(new Window(Packet.SOUTH_26, 28, s28 + 8, s28 + 10));
		// The south parent reaches the doorway at age seven, even if either later wave stalls.
		if ((room.wave == 29 || room.wave == 30) && room.spawns[29] >= 0
			&& room.crabs.stream().anyMatch(c -> c.wave == 29 && c.lane == Lane.SOUTH && c.big
				&& c.hp > 0 && eligible(room, c, tick)))
			result.add(new Window(insta29(room) && room.specialEnergy >= 500 ? Packet.SOUTH_29_DINH : Packet.SOUTH_29,
				29, room.spawns[29] + 7, room.spawns[29] + 8));
		if (room.wave == 30 && room.spawns[30] >= 0 && room.crabs.stream().anyMatch(c ->
			c.wave == 29 && c.lane == Lane.SOUTH && c.big && !c.dying && !c.nulled && tick - c.born < 49))
			result.add(new Window(Packet.SOUTH_29, 30, room.spawns[30] + 3, room.spawns[30] + 3));
		result.removeIf(w -> completed.contains(w.packet.label) || tick > w.last || w.packet.weapon == Weapon.DINH && room.specialEnergy < 500
			|| onlyNulledPrimaries(room, w, tick) || w.packet == Packet.SOUTH_22
				&& (tick == unsafe22ContactAt || unsafeV2East22(room, tick)));
		result.sort(Comparator.comparingInt(w -> w.due));
		return result;
	}

	private boolean unsafeV2East22(Room room, int tick)
	{
		if (room.strategyVersion != 2 || room.spawns[22] < 0 || tick < room.spawns[22] + 13) return false;
		Crab anchor = late22Anchor(room, tick);
		return anchor != null && anchor.distance(room.player) <= 3
			&& !sweep22(room, dinh22Contact(room.player, anchor, 0), anchor, tick, 0).vulnerable.isEmpty();
	}

	private boolean onlyNulledPrimaries(Room room, Window window, int tick)
	{
		boolean found = false;
		for (Crab c : room.crabs)
		{
			if (c.dying || tick - c.born >= 49 || room.wave - c.wave > MAX_WAVE_AGE) continue;
			if (!matchesPacket(room, window, c)) continue;
			if (!c.nulled) return false;
			found = true;
		}
		// No observed identity may simply mean that the reserved wave has not spawned yet.
		return found;
	}

	private boolean matchesPacket(Room room, Window window, Crab crab)
	{
		if (room.strategyVersion == 2 && window.packet == Packet.SOUTH_22)
			return crab.wave == 22 && crab.lane == Lane.EAST && crab.big && crab.fighting;
		return window.packet.matches(room, crab) || window.packet == Packet.SOUTH_22 && dinh22DeferredUntil >= 0
			&& crab.wave == 22 && crab.lane == Lane.WEST && crab.big;
	}

	private Crab packetTarget(Room room, Window window, int tick)
	{
		Crab normal = room.crabs.stream().filter(c -> eligible(room, c, tick) && matchesNext(c, window.packet.weapon.style, tick))
			.filter(c -> matchesPacket(room, window, c))
			.filter(c -> window.packet != Packet.SOUTH_22 || (c.big
				? c.distance(room.player) <= (room.strategyVersion == 2 || dinh22DeferredUntil >= 0 && c.lane == Lane.WEST ? 3 : 1)
				: tick - c.born <= (dinh22DeferredUntil >= 0 ? 15 : 13)))
			.filter(c -> window.packet != Packet.SOUTH_22 || dinh22DeferredUntil < 0
				|| !room.obstructed.contains(c.key) && c.distance(room.player) <= 3)
			.filter(c -> window.packet != Packet.SOUTH_26 || lateGeometry(room, c, tick))
			.min(Comparator.comparingInt((Crab c) -> window.packet == Packet.EAST_12 ? (c.slot == 'S' ? 0 : 100)
				: window.packet == Packet.SOUTH_22 ? (c.big ? 100 : 0)
				: window.packet == Packet.NORTH_21 && c.point.getY() >= 4250 && c.distance(room.player) <= 3 ? -1 : 0)
				.thenComparingInt(c -> c.distance(room.player)).thenComparingInt(c -> -c.born).thenComparingInt(c -> c.key)).orElse(null);
		if (room.strategyVersion == 2 && window.packet == Packet.SOUTH_22 && normal != null
			&& (!cardinal22Contact(room.player, normal.point)
				&& (room.player.distanceTo(dinh22Contact(room.player, normal, 0)) > 2 || room.obstructed.contains(normal.key))
				|| !sweep22(room, dinh22Contact(room.player, normal, 0), normal, tick, 0).vulnerable.isEmpty())) return null;
		if (window.packet == Packet.SOUTH_29_DINH && normal != null
			&& !sweep22(room, dinh22Contact(room.player, normal, 0), normal, tick, 0).vulnerable.isEmpty()) return null;
		if (window.packet == Packet.SOUTH_22 && dinh22DeferredUntil >= 0 && tick >= window.due && normal != null && !normal.big)
		{
			Crab alternative = nearby22Big(room, normal, tick, tick);
			if (alternative != null) return alternative;
		}
		return normal;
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
		boolean normal = big.point.getX() <= 3294 && big.point.getY() <= 4245 && big.distance(room.player) <= 1;
		if (!normal && (!clearMeleeContact(room, big) || south26Contact(room, big, tick, tick) == null)) return false;
		boolean west = false;
		for (Crab c : room.crabs)
		{
			if (c.wave != 28 || c.big || c.dying) continue;
			if (c.lane == Lane.WEST && c.point.getX() >= 3289) west = true;
			if (c.lane == Lane.SOUTH && c.point.getY() >= 4242) return false;
		}
		return west;
	}

	/** North and east faces cover different W28 smalls when the south parent settles. */
	private static Tile south26Contact(Room room, Crab parent, int tick, int launch)
	{
		Tile point = parent.positionAt(tick, launch);
		Tile best = null;
		double bestValue = Double.NEGATIVE_INFINITY;
		for (int side = 0; side < 2; side++)
		{
			for (int offset = 0; offset < 2; offset++)
			{
				Tile contact = side == 0 ? point.dx(offset).dy(2) : point.dx(2).dy(offset);
				if (!cleanupTile(contact)) continue;
				int distance = room.player.distanceTo(contact);
				if (distance > 2 * Math.max(1, launch - tick)) continue;
				double melee = 0;
				int inHunt = 0;
				boolean west = false;
				for (Crab other : room.crabs)
				{
					if (other.dying || other.hp <= 0) continue;
					Tile victim = other.positionAt(tick, launch + 1);
					if (victim.distanceTo(contact) > 5) continue;
					inHunt++;
					if (other.wave == 28 && other.lane == Lane.WEST && !other.big) west = true;
					if (other == parent || other.awaitingHit(tick) || other.nulled) continue;
					if (other.big && (other.wave == 27 && other.lane == Lane.WEST || assignedPostcapBig(other))
						&& cleanupStyle(other, tick, launch) != Style.MELEE.ordinal())
					{ melee = Double.NEGATIVE_INFINITY; break; }
					if (!other.big && cleanupStyle(other, tick, launch) == Style.MELEE.ordinal()
						&& cleanupRay(room, contact, victim, other))
						melee += dinh22KillChance(Math.max(1, other.hp - Math.max(0, other.pendingDamage)), false);
				}
				if (!west || !Double.isFinite(melee)) continue;
				double score = melee * Math.min(1, 9.0 / Math.max(1, inHunt - 1))
					- 0.08 * distance - 0.05 * contact.distanceTo(Packet.SOUTH_26.stage);
				if (score > bestValue) { bestValue = score; best = contact; }
			}
		}
		return best;
	}

	private Decision preCapSweep(Room room, int tick, Window next)
	{
		if (room.wave < 6 || room.wave > 10 || room.specialEnergy < 1000 || completed.contains("Pre-cap melee sweep")) return null;
		int launch = Math.max(tick, room.ready);
		if (room.crabs.stream().anyMatch(c -> c.big && c.wave == 6 && c.lane == Lane.EAST
			&& !c.dying && c.hp > 0 && !c.awaitingHit(tick))) return null;
		int earliest22 = room.spawns[room.wave] + 9;
		for (int wave = room.wave; wave < 22; wave++) earliest22 += WaveSchedule.delayAfter(wave);
		if (room.specialRegenInterval <= 0 || room.specialRegenAt <= tick) return null;
		int regens = Math.max(0, 1 + Math.floorDiv(earliest22 - room.specialRegenAt, room.specialRegenInterval));
		// Two further named sweeps must be affordable even with zero admission stalls.
		if (room.specialEnergy - 500 + regens * 100 < 1000) return null;
		if (next != null && launch + Weapon.DINH.cooldown > next.due) return null;
		if (room.wave == 8 && room.crabs.stream().anyMatch(c -> west8(c) && eligible(room, c, tick))) return null;
		// A wounded west-eight parent can step into the native hunt on its impact tick.
		// Preserve its ordinary finishing cast before spending a spare pre-cap sweep.
		if (room.strategyVersion == 2 && room.crabs.stream().anyMatch(c -> west8(c)
			&& c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick))) return null;
		Crab target = null;
		Tile stage = null;
		int best = 0;
		for (Crab c : room.crabs)
		{
			if (c.big || !eligible(room, c, tick) || c.claimed(tick) || c.style != Style.MELEE ||
				c.wave < 4 || c.born + 44 < launch || protectedTarget(room, c, tick)) continue;
			Tile center = c.positionAt(tick, launch);
			for (int i = 0; i < 4; i++)
			{
				Tile tile = i == 0 ? center.dx(1) : i == 1 ? center.dx(-1) : i == 2 ? center.dy(1) : center.dy(-1);
				if (tile.getX() < 3290 || tile.getX() > 3301 || tile.getY() < 4243 || tile.getY() > 4254) continue;
				int steps = (room.player.distanceTo(tile) + 1) / 2;
				if (steps > launch - tick || steps > 3 || steps == 0 && room.obstructed.contains(c.key)) continue;
				int melee = 0, magic = 0;
				boolean safe = true;
				for (Crab other : room.crabs)
				{
					if (other.dying || other.hp <= 0 || other.nulled || other.awaitingHit(tick)
						|| other.positionAt(tick, launch).distanceTo(tile) > 5
						|| steps == 0 && room.obstructed.contains(other.key)) continue;
					if (other.wave == 1 && other.lane == Lane.EAST || other.wave == 3 && other.lane == Lane.WEST
						|| other.big && other.wave == 6 && other.lane == Lane.EAST)
					{ safe = false; break; }
					if (other.style != Style.MELEE)
					{
						if (other.partnerNulled || other.big && (west8(other) || other.wave == 4 || other.wave == 11))
						{ safe = false; break; }
						if (other.style == Style.MAGIC && tick - other.born < 40) magic++;
					}
					else if (other.wave >= 4 && launch - other.born < 38 && !other.claimed(tick)) melee++;
				}
				if (!safe || melee < 3 || magic > melee - 1) continue;
				int score = 10 * melee - 4 * magic - 2 * steps + (c.hp == 8 ? 1 : 0);
				if (score > best) { best = score; target = c; stage = tile; }
			}
		}
		if (target == null) return null;
		if (tick < room.ready) return stage(Weapon.DINH, stage, "Prepare Dinh for the early melee group");
		return new Decision(target, Weapon.DINH, stage, true, "Pre-cap melee sweep", "Pre-cap melee sweep");
	}

	private static final class CleanupDinh
	{
		final Crab primary;
		final Tile contact;
		final double value;
		final int steps;
		CleanupDinh(Crab primary, Tile contact, double value, int steps)
		{ this.primary = primary; this.contact = contact; this.value = value; this.steps = steps; }
	}

	private Decision cleanupSweep(Room room, int tick)
	{
		if (room.wave != 31 || room.specialEnergy < 500 || cleanupMagicPhase(room, tick)) return null;
		if (room.crabs.stream().anyMatch(c -> assignedPostcapBig(c) && c.hp > 0 && eligible(room, c, tick))) return null;
		int launch = Math.max(tick, room.ready), budget = 2 * (launch - tick + (launch == tick ? 1 : 0));
		Map<Tile, Integer> routes = cleanupRoutes(room.player);
		CleanupDinh best = null;
		for (Crab primary : room.crabs)
		{
			if (primary.big || !freshCleanup(room, primary) || !eligible(room, primary, tick) || primary.claimed(tick)
				|| protectedTarget(room, primary, tick) || rangerPacket(primary, launch) || launch + 1 - primary.born >= 49
				|| cleanupStyle(primary, tick, launch) != Style.MELEE.ordinal()
				|| launch == tick && room.obstructed.contains(primary.key)) continue;
			Tile target = primary.positionAt(tick, launch + 1);
			List<Tile> contacts = List.of(target.dy(1), target.dx(-1), target.dx(1), target.dy(-1));
			int nearest = contacts.stream().mapToInt(t -> routes.getOrDefault(t, Integer.MAX_VALUE)).min().orElse(Integer.MAX_VALUE);
			CleanupDinh choice = null;
			boolean unsafeNearest = false;
			for (Tile contact : contacts)
			{
				int steps = routes.getOrDefault(contact, Integer.MAX_VALUE);
				if (steps > budget || launch == tick && steps != nearest) continue;
				double value = cleanupDinhValue(room, primary, contact, tick, launch);
				if (!Double.isFinite(value)) { if (launch == tick) unsafeNearest = true; continue; }
				// A ready NPC click may select any nearest cardinal contact. Every
				// tied contact must be safe and useful; a cooldown ground route is explicit.
				if (choice == null || (launch == tick ? value < choice.value : value > choice.value)
					|| value == choice.value && steps < choice.steps) choice = new CleanupDinh(primary, contact, value, steps);
			}
			if (unsafeNearest || choice == null) continue;
			if (best == null || choice.value > best.value || choice.value == best.value && choice.steps < best.steps) best = choice;
		}
		if (best == null) return null;
		if (tick < room.ready) return stage(Weapon.DINH, best.contact, "Prepare cleanup Dinh during cooldown");
		return new Decision(best.primary, Weapon.DINH, best.contact, true, "Cleanup Dinh", "Dinh on clustered cleanup melee");
	}

	private static int cleanupStyle(Crab c, int tick, int launch)
	{
		int now = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick - c.born);
		return now != c.style.ordinal() ? c.style.ordinal()
			: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), launch + 1 - c.born);
	}

	private double cleanupDinhValue(Room room, Crab primary, Tile contact, int tick, int launch)
	{
		int population = 0, melees = 0, blues = 0;
		double value = 0;
		for (Crab c : room.crabs)
		{
			if (c.hp <= 0 || c.dying || !cleanupHuntVisible(c, launch)
				|| c != primary && c.positionAt(tick, launch + 1).distanceTo(contact) > 5) continue;
			population++;
		}
		double secondary = Math.min(1, 9.0 / Math.max(1, population - 1));
		for (Crab c : room.crabs)
		{
			Tile point = c.positionAt(tick, launch + 1);
			if (c.hp <= 0 || c.dying || !cleanupHuntVisible(c, launch) || c != primary && point.distanceTo(contact) > 5) continue;
			// This optional parent stays unopened even after the actual dim.
			if (c.big && c.wave == 27 && c.lane == Lane.WEST) return Double.NEGATIVE_INFINITY;
			if (c.nulled || c.awaitingHit(tick)) continue;
			if (c.big && (assignedPostcapBig(c) || c.wave == 30 && c.lane == Lane.WEST)
				|| c.wave == 30 && c.lane == Lane.SOUTH && launch + 1 - c.born < 8
				|| rangerPacket(c, launch)) return Double.NEGATIVE_INFINITY;
			int style = cleanupStyle(c, tick, launch);
			// A matching big may die and make two fresh children; dim is never
			// permission to pop it. Wrong style NULL is checked before accuracy.
			if (c.big && style == Style.MELEE.ordinal()) return Double.NEGATIVE_INFINITY;
			if (style != Style.MELEE.ordinal())
			{
				if (c.partnerNulled) return Double.NEGATIVE_INFINITY;
				// Only the observed actual29 timestamp releases old collateral.
				// It still occupies a Hunt slot, but neither policy can target it
				// after31 and this wrong-style attack cannot damage or split it.
				if (room.spawns[29] >= 0 && c.born <= room.spawns[29]
					&& (!c.big || c.style != Style.MELEE)) continue;
				if (c.big) return Double.NEGATIVE_INFINITY;
				if (style == Style.MAGIC.ordinal() && (++blues > 1 || !cleanupBlueHandoff(room, c, tick, launch)))
					return Double.NEGATIVE_INFINITY;
				continue;
			}
			if (c.big || !freshCleanup(room, c) || !eligible(room, c, tick) || c.claimed(tick)
				|| launch + 1 - c.born >= 49 || !cleanupRay(room, contact, point, c)) continue;
			melees++;
			value += (c == primary ? 1 : secondary) * dinh22KillChance(Math.max(1, c.hp - Math.max(0, c.pendingDamage)), c == primary);
		}
		return melees >= 2 ? value : Double.NEGATIVE_INFINITY;
	}

	private static boolean cleanupHuntVisible(Crab c, int launch)
	{
		// Native expiry hides Op2 at small51 / big52. Give the observed birth
		// clock one conservative cycle before excluding an untargetable body.
		// These bodies remain present for the actual room cap until removal.
		return launch - c.born < (c.big ? 53 : 52);
	}

	private static boolean cleanupBlueHandoff(Room room, Crab blue, int tick, int launch)
	{
		// The ranger is already cooling down: it cannot spend this launch cycle
		// on a competing claw before the Dinh NULL is visible next observation.
		if (launch != tick || room.rangerPosition == null || room.partnerReady <= tick || room.partnerReady > tick + 2
			|| blue.big || blue.lane != Lane.SPLIT || !freshCleanup(room, blue) || blue.nulled || blue.partnerNulled
			|| blue.claimed(tick) || blue.pendingDamage < 0 || blue.pendingDamage >= blue.hp
			|| room.partnerReady + 1 - blue.born >= 49) return false;
		Tile at = blue.positionAt(tick, room.partnerReady + 1);
		if (at.distanceTo(room.rangerPosition) > Weapon.EYE.range
			|| !cleanupRay(room, room.rangerPosition, at, blue)
			|| cleanupStyle(blue, tick, room.partnerReady) != Style.MAGIC.ordinal()) return false;
		for (Crab c : room.crabs)
		{
			if (c == blue || c.hp <= 0 || c.dying || c.awaitingHit(tick) || c.claimed(tick)) continue;
			// Named green packets and allocated West30 outrank partner-NULL rescue.
			if (c.big && c.wave == 30 && c.lane == Lane.WEST && !c.partnerNulled && tick - c.born < 49
				|| c.wave == 30 && c.lane == Lane.SOUTH && tick - c.born < 8 && !c.partnerNulled
				|| rangerPacket(c, room.partnerReady)) return false;
			if (!freshCleanup(room, c) || c.partnerNulled || tick - c.born >= 49) continue;
			int style = cleanupStyle(c, tick, room.partnerReady);
			if (style == Style.RANGE.ordinal() || c.nulled && style == Style.MAGIC.ordinal()) return false;
		}
		return true;
	}

	private static boolean cleanupRay(Room room, Tile contact, Tile target, Crab c)
	{
		return contact.equals(room.player) && !room.obstructed.contains(c.key) && !room.dinhObstructed.contains(c.key)
			|| contact.getY() >= 4245 && contact.getY() <= 4252 && target.getY() >= 4245 && target.getY() <= 4252
			|| contact.getX() >= 3292 && contact.getX() <= 3299 && target.getX() >= 3292 && target.getX() <= 3299;
	}

	private static boolean cleanupTile(Tile t)
	{
		int x = t.getX(), y = t.getY();
		return x >= 3290 && x <= 3301 && y >= 4243 && y <= 4254
			&& !((x <= 3291 || x >= 3300) && (y <= 4244 || y >= 4253));
	}

	private static Map<Tile, Integer> cleanupRoutes(Tile start)
	{
		Map<Tile, Integer> distances = new HashMap<>();
		ArrayDeque<Tile> pending = new ArrayDeque<>();
		distances.put(start, 0); pending.add(start);
		while (!pending.isEmpty())
		{
			Tile from = pending.remove();
			for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++)
			{
				if (x == 0 && y == 0) continue;
				Tile to = from.dx(x).dy(y);
				if (distances.containsKey(to) || !cleanupTile(to)
					|| x != 0 && y != 0 && (!cleanupTile(from.dx(x)) || !cleanupTile(from.dy(y)))) continue;
				distances.put(to, distances.get(from) + 1); pending.add(to);
			}
		}
		return distances;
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

	private Decision finishSeparateMelee(Room room, int tick, Decision normal)
	{
		if (cleanupMagicPhase(room, tick) && normal.weapon.style == Style.MAGIC) return normal;
		if (room.wave != 31 || room.spawns[31] < 0 || tick < room.spawns[31] + 9 || normal.rule != null || normal.special
			|| normal.target != null && normal.weapon != Weapon.SULPHUR) return normal;
		CleanupMelee plan = CleanupMelee.choose(RoomPlanner.mage(room, tick));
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
		if (room.wave > 19 || tick < room.ready || room.rangerPosition == null || room.partnerReady > tick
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
			Tile preferred = AttackTiming.pairedChild(false, room.rangerPosition, room.player, first.point, other.point, shot.weapon.range == 1);
			if (preferred == null || !other.point.equals(preferred)) return shot;
			return new Decision(other, shot.weapon, shot.weapon.range == 1 ? other.point : room.player, false, null,
				"Take the other fresh child within reach of both players");
		}
		return shot;
	}

	private Crab plannedAttackTarget;
	private Weapon plannedAttackWeapon;

	public Decision decide(Room room, int tick)
	{
		plannedAttackTarget = null;
		plannedAttackWeapon = null;
		observeCleanupPhase(room, tick);
		if (tick == staged22ContactAt && room.spawns[22] >= 0 && tick == room.spawns[22] + 15
			&& room.wave < 24 && tick >= room.ready && room.specialEnergy >= 500
			&& !completed.contains("22 south Dinh") && dinh22DeferredUntil >= 0)
		{
			Crab big = room.crabs.stream().filter(c -> c.key == staged22ContactKey).findFirst().orElse(null);
			if (big != null && eligible(room, big, tick) && !big.awaitingHit(tick) && !big.claimed(tick)
				&& matchesNext(big, Style.MELEE, tick) && !room.obstructed.contains(big.key)
				&& cardinal22Contact(room.player, big.point) && contact22ReturnFits(room, tick, room.player))
			{
				if (room.crabs.stream().anyMatch(c -> dinhThreatensRequiredMagic(room, c, tick))
					|| !sweep22(room, room.player, big, tick, 0).vulnerable.isEmpty()) unsafe22ContactAt = tick;
				else return new Decision(big, Weapon.DINH, room.player, true, "22 south Dinh", "Use the prepared 22 big contact");
			}
		}
		if (south11GroundPrepared && completed.contains("South magic 11") && room.player.getY() >= 4249)
			south11GroundPrepared = false;
		Decision d = decideNext(room, tick);
		Decision westReturn = westTwentyFiveReturn(room, tick, d);
		if (westReturn != null) return westReturn;
		d = separateFreshPair(room, tick, d);
		d = finishSeparateMelee(room, tick, d);
		Decision spare = finishBeforeLane(room, tick, d);
		if (spare != null) return spare;
		if (room.wave >= 12 && room.wave <= 14 && tick == westDinh12Tick + 1 && room.ready - tick == 4
			&& d.target == null && d.tile.distanceTo(room.player) <= 4
			&& d.tile.getX() >= 3290 && d.tile.getX() <= 3301 && d.tile.getY() >= 4243 && d.tile.getY() <= 4254)
			d.chargeAfterTwelve = true;
		Decision sweep = midRoomSweep(room, tick, d);
		if (sweep != null) return sweep;
		if (room.wave >= 24 && room.barragePreparationAvailable && room.ready - tick >= 3
			&& d.target == null && (d.approach == null || d.approach.distance(room.player) <= 2)
			&& windows(room, tick).stream().noneMatch(w -> w.due < room.ready + Weapon.BARRAGE.cooldown)
			&& room.crabs.stream().noneMatch(c -> assignedPostcapBig(c) && eligible(room, c, tick))
			&& room.crabs.stream().anyMatch(c -> !c.big && eligible(room, c, tick) && !room.obstructed.contains(c.key)
				&& c.distance(room.player) <= Weapon.BARRAGE.range && lateBarrageValue(room, c, tick, room.ready + 1) >= 2))
			d.prepareBarrage = true;

		if (south11GroundPrepared && tick >= eastBarrage11Tick + Weapon.BARRAGE.cooldown && northTwelveSetup(room, tick)
			&& tick < room.ready && room.player.getY() < 4249)
			return stage(Weapon.EYE, tile(Math.max(3292, Math.min(3299, room.player.getX())), 4249),
				"Restore north line after south11 barrage during cooldown");
		// Reach the west aperture with the first free step after the north Dinh.
		// A direct ground route to (3290,4249) spends that step on row4250,
		// where the lane wall still blocks the next Eye during a utility stall.
		if (completed.contains("12 west Dinh") && room.wave >= 13 && room.wave <= 14
			&& tick < room.ready && d.target == null && d.weapon == Weapon.EYE
			&& d.tile.getX() <= 3291 && d.tile.getY() == 4249
			&& room.player.getX() >= 3291 && room.player.getX() <= 3294
			&& room.player.getY() > 4249 && room.player.getY() <= 4251)
		{
			Tile entry = tile(Math.max(3291, room.player.getX() - 1), 4249);
			return stage(d.weapon, entry, "Reach west aperture during cooldown: " + d.reason);
		}
		return d;
	}

	private Decision westTwentyFiveReturn(Room room, int tick, Decision normal)
	{
		if (room.strategyVersion != 2 || room.wave != 24 || room.ready - tick != 4
			|| tick != east24ScytheTick + 1 || normal.target != null || normal.special) return null;
		Crab east = room.crabs.stream().filter(c -> c.big && c.wave == 24 && c.lane == Lane.EAST)
			.findFirst().orElse(null);
		if (east == null || !(east.hp <= 0 && east.dying || east.hp > 0 && east.pendingDamage >= east.hp)) return null;
		// Keep every remaining owned parent and an immediately useful melee
		// clearance. Otherwise spend the first free running tick on the west return,
		// before an optional native spellbook swap can pause that ground route.
		if (room.crabs.stream().anyMatch(c -> c != east && assignedPostcapBig(c) && eligible(room, c, tick)
			|| !c.big && c.style == Style.MELEE && eligible(room, c, tick) && clearMeleeContact(room, c))) return null;
		return stage(Weapon.SCYTHE, tile(3291, 4248), "Return west25 during the lethal east24 flight");
	}

	/** Use an attack-ready slot on the return only after the ranger's lane opener. */
	private Decision finishBeforeLane(Room room, int tick, Decision reserved)
	{
		if (room.ready > tick || room.rangerPosition == null || reserved.target != null || reserved.approach != null
			|| room.wave != 7 && room.wave != 10 && room.wave != 12 || room.spawns[room.wave] < 0) return null;
		Packet packet = room.wave == 7 ? Packet.WEST_8 : room.wave == 10 ? Packet.EAST_11 : Packet.EAST_12;
		if (reserved.weapon != packet.weapon || completed.contains(packet.label)) return null;
		int due = room.wave == 12 ? room.spawns[12] + 7 : spawn(room, room.wave + 1, tick);
		int run = (room.player.distanceTo(packet.stage) + 1) / 2;
		if (due < tick + 2 || run > 0 && tick + run + 1 > due) return null;
		Crab best = null;
		Weapon bestWeapon = null;
		int bestScore = Integer.MIN_VALUE;
		for (Crab c : room.crabs)
		{
			if (c.big || c.dying || c.nulled || c.hp <= 0 || c.pendingDamage < 0 || c.awaitingHit(tick)
				|| c.claimed(tick) || room.obstructed.contains(c.key) || c.born + 45 <= tick) continue;
			boolean woundedSix = room.wave == 7 && c.wave == 6 && c.lane == Lane.SOUTH && c.hp < 8;
			boolean eastTen = room.wave == 10 && c.wave == 10 && c.lane == Lane.EAST && tick - c.born >= 6;
			boolean blue = (room.wave == 10 && c.lane == Lane.SPLIT && c.wave >= 8
				|| room.wave == 12 && c.wave == 11 && c.lane == Lane.SOUTH) && c.style == Style.MAGIC;
			if (!woundedSix && !eastTen && !blue) continue;
			Weapon weapon = blue ? Weapon.EYE : Weapon.PIPE;
			if (tick + weapon.cooldown > due || !matchesNext(c, weapon.style, tick) || c.distance(room.player) > weapon.range) continue;
			if (!c.partnerNulled && room.partnerReady <= tick && c.distance(room.rangerPosition) <= (blue ? 5 : 3)) continue;
			if (eastTen && c.hp == 8 && tick - c.born < 8 && room.rangerPosition.getX() >= 3300) continue;
			int value = (c.partnerNulled ? 20 : 0) + (8 - c.hp + c.pendingDamage) * 2 + c.born - c.distance(room.player);
			if (value > bestScore) { bestScore = value; best = c; bestWeapon = weapon; }
		}
		return best == null ? null : new Decision(best, bestWeapon, room.player, false, null, "Clear the uncovered small on the lane return");
	}

	private Decision midRoomSweep(Room room, int tick, Decision original)
	{
		Crab primary = original.target;
		if (room.wave < 14 || room.wave > 17 || !completed.contains("12 west Dinh")
			|| completed.contains("Mid-room Dinh") || tick < room.ready || primary == null
			|| original.weapon.style != Style.MELEE || original.special || primary.big && !east13(primary)
			|| !clearMeleeContact(room, primary) || room.specialEnergy < 700 || room.specialRegenAt <= tick
			|| room.specialRegenInterval < 1 || room.spawns[room.wave] < 0) return null;
		int earliest22 = room.spawns[room.wave] + 9;
		for (int wave = room.wave; wave < 22; wave++) earliest22 += WaveSchedule.delayAfter(wave);
		int regens = Math.max(0, 1 + Math.floorDiv(earliest22 - room.specialRegenAt, room.specialRegenInterval));
		if (room.specialEnergy - 500 + 100 * regens < 500) return null;
		int reds = 0, blues = 0, bodies = 0;
		for (Crab c : room.crabs)
		{
			if (c.dying || c.hp <= 0 || c.point.distanceTo(room.player) > 5 || room.dinhObstructed.contains(c.key)) continue;
			bodies++;
			if (c.awaitingHit(tick) || c.nulled) continue;
			int style = projectedStyle(c, tick, tick + 1);
			if (c != primary && c.big && (c.wave == 12 && c.lane == Lane.SOUTH || style == Style.MELEE.ordinal()
				|| c.wave == 13 || c.wave == 14)) return null;
			if (style != Style.MELEE.ordinal() && (c.partnerNulled || c.wave == 15 && c.lane == Lane.EAST)) return null;
			if (!c.big && style == Style.MAGIC.ordinal()) blues++;
			if (style == Style.MELEE.ordinal() && tick - c.born < 43) reds++;
		}
		if (bodies > 10 || reds < (primary.big ? 2 : 3) || blues >= reds) return null;
		return new Decision(primary, Weapon.DINH, room.player, true, "Mid-room Dinh", "Sweep around the planned mid-room melee");
	}

	/** Read-only target for the guide, including attacks prepared during a weapon cooldown. */
	public Crab plannedTarget(Room room, Decision decision, int tick)
	{
		return decision.target != null ? decision.target : decision.approach != null ? decision.approach
			: plannedAttackWeapon == decision.weapon ? plannedAttackTarget : null;
	}

	private Decision decideNext(Room room, int tick)
	{
		observeEarlySplits(room, tick);
		for (Crab c : room.crabs) if (c.big && c.dying && c.hp <= 0) parentDeathSeen.putIfAbsent(c.key, tick);
		parentDeathSeen.keySet().removeIf(k -> room.crabs.stream().noneMatch(c -> c.key == k));
		if (room.wave == 0) return stage(room.shadowOpening ? Weapon.SHADOW : Weapon.EYE, tile(3296, 4244), "Opening south setup");
		if (room.wave == 1 && room.spawns[1] >= 0 && tick < room.spawns[1] + 1)
			return stage(room.shadowOpening ? Weapon.SHADOW : Weapon.EYE, tile(3296, 4244), "Opening south setup");
		// The confirmed south cast owns its flight. Cross west immediately rather
		// than following that projectile south or waiting for wave two to appear.
		if (room.wave <= 3 && completed.contains("Opening south") && !completed.contains("West magic 2"))
		{
			Decision west = openingEye(room, tick, 2, Lane.WEST, 'N', tile(3293, 4248), "West magic 2");
			if (west != null) return west;
		}
		if (room.wave >= 2 && room.wave <= 4 && completed.contains("West magic 2") && !completed.contains("East magic 3"))
		{
			Decision east = openingEye(room, tick, 3, Lane.EAST, 'N', tile(3299, 4248), "East magic 3");
			if (east != null) return east;
		}
		if (room.wave >= 3 && room.wave <= 5 && completed.contains("East magic 3") && !completed.contains("South big 4"))
		{
			Decision south = openingEye(room, tick, 4, Lane.SOUTH, 'W', tile(3295, 4243), "South big 4");
			if (south != null) return south;
		}
		if (room.strategyVersion == 1 && southFourPacketAt >= 0 && tick > southFourPacketAt && tick <= southFourPacketAt + 8
			&& tick < room.ready && room.wave <= 6 && !completed.contains("West magic 6"))
			return stage(Weapon.EYE, tile(3292, 4249), "Return west during South4 intercept cooldown");
		List<Window> windows = windows(room, tick);
		Window next = windows.isEmpty() ? null : windows.get(0);
		if (next != null && next.packet == Packet.EAST_12 && room.spawns[12] >= 0 && tick < next.due
			&& room.ready >= next.due && !room.player.equals(next.packet.stage))
			return stage(Weapon.SCYTHE, next.packet.stage, "Line up the south east-12 scythe");
		Decision westEleven = room.strategyVersion == 2 ? null : approachElevenPair(room, tick, next);
		if (westEleven != null) return westEleven;
		Decision southSwap = room.strategyVersion == 2 ? null : prepareSouthElevenSwap(room, tick, next);
		if (southSwap != null) return southSwap;
		Decision beforeSouth = clearBeforeSouth29(room, tick, next);
		if (beforeSouth != null) return beforeSouth;
		Decision east28 = east28AfterSweep(room, tick, next);
		if (east28 != null) return east28;
		Decision packet = nextPacketAction(room, tick, windows, next);
		if (packet != null)
		{
			intent.clear();
			return packet;
		}

		List<Candidate> candidates = actions(room, tick, next);
		Decision optionalSeventeen = earlySeventeen(room, tick, next, candidates);
		if (optionalSeventeen != null) return optionalSeventeen;
		Decision opening = southFourFollowthrough(room, tick, candidates);
		if (opening != null) return opening;
		Candidate best = selectTask(room, tick, windows, candidates);
		Decision afterSweep = finishBesideSouth22(room, tick, best);
		if (afterSweep != null) return afterSweep;
		best = readyPreTenMagic(room, tick, next, best, candidates);
		Decision share = next == null ? openEast15North(room, tick, best) : null;
		if (share != null) return share;
		Decision southFour = southFourRedAction(room, tick, next, best, candidates);
		if (southFour != null) return southFour;
		Decision early = earlySplitAction(room, tick, next, best, candidates);
		if (early != null) return early;
		if (next == null)
		{
			Decision contact = prepareEast13Contact(room, best, tick);
			if (contact == null) contact = prepareEast15North(room, best, tick);
			if (contact != null) { intent.clear(); return contact; }
		}
		if (best == null)
		{
			Decision forecast = anticipateFresh(room, tick, null, next, candidates);
			return forecast == null ? stageNext(room, tick, next) : forecast;
		}
		int previousWaitUntil = freshWaitUntil;
		Decision prepare = prepareForBirth(room, tick, next, best, candidates);
		if (prepare != null && prepare.prepareUntil > tick && tick >= room.ready && best.at <= tick
			&& room.crabs.size() >= 12 && staleOrdinary(room, best, tick)
			&& !preferPreparation(room, tick, windows, best, prepare))
		{
			freshWaitUntil = previousWaitUntil;
			prepare = null;
		}
		if (prepare != null) { intent.clear(); return prepare; }
		return execute(room, tick, next, best);
	}

	private Decision southFourFollowthrough(Room room, int tick, List<Candidate> candidates)
	{
		if (room.wave < 4 || room.wave > 5 || !completed.contains("South big 4")
			|| room.wave == 5 && tick - room.spawns[5] >= 14) return null;
		int ready = Math.max(room.ready, tick);
		Candidate best = null;
		int bestRank = Integer.MAX_VALUE;
		for (Candidate candidate : candidates)
		{
			Decision d = candidate.decision;
			String label = d.rule;
			if (label == null || d.target.claimed(tick) || candidate.at > ready + 1) continue;
			int rank;
			if ("South big 4".equals(label)) rank = 0;
			else if ("East magic 5".equals(label) && !completed.contains(label)) rank = 1;
			else if ("East magic 3".equals(label) && candidate.at == ready
				&& !completed.contains("East magic 5") && room.wave == 5) rank = 2;
			else if ("East melee 4".equals(label) && !completed.contains(label)) rank = 3;
			else if ("South melee 5".equals(label) && !completed.contains(label)
				&& (completed.contains("East melee 4") || tick >= room.spawns[5] + 8)) rank = 4;
			else continue;
			int ordered = candidate.at * 5 + rank;
			if (ordered < bestRank) { bestRank = ordered; best = candidate; }
		}
		if (best != null) return execute(room, tick, null, best);
		if (room.wave == 4 && tick < room.ready)
			return stage(Weapon.EYE, tile(3300, 4248), "Cross for east 5 and the east 4 melee");
		return null;
	}

	private Decision openingEye(Room room, int tick, int wave, Lane lane, char slot, Tile stage, String label)
	{
		int birth = room.spawns[wave];
		if (birth < 0)
			return room.wave == wave - 1 && tick < room.ready ? stage(Weapon.EYE, stage, "Cross for " + label) : null;
		if (tick - birth > 7) return null;
		for (Crab c : room.crabs)
		{
			if (c.wave != wave || c.lane != lane || c.slot != slot || !eligible(room, c, tick)) continue;
			if (tick < room.ready || room.obstructed.contains(c.key) || AttackTiming.distance(room.player, c.positionAt(tick, tick + 1), c.big) > Weapon.EYE.range + 2)
				return stage(Weapon.EYE, stage, "Cross for " + label);
			return new Decision(c, Weapon.EYE, stage, false, label, label);
		}
		return null;
	}

	private Decision approachElevenPair(Room room, int tick, Window next)
	{
		if (eastBarrage11Tick < 0 || room.spawns[11] < 0 || room.wave < 11 || room.wave > 12
			|| next == null || next.packet != Packet.EAST_12) return null;
		if (!completed.contains("South magic 11") && rangerHasSouthEleven(room, tick))
		{
			// Cast from an open south ray on the first ready tick, then run north
			// during the Eye cooldown to reach the west parent's return ray.
			for (Crab c : room.crabs)
			{
				if (c.wave != 11 || c.lane != Lane.SOUTH || c.slot != 'W' || !eligible(room, c, tick)
					|| !matchesNext(c, Style.MAGIC, tick)) continue;
				if (tick < room.ready)
					return stage(Weapon.EYE, tile(3297, 4246), "Approach the west south-11 small during east barrage cooldown");
				if (!room.obstructed.contains(c.key) && c.distance(room.player) <= Weapon.EYE.range)
					return new Decision(c, Weapon.EYE, room.player, false, "South magic 11", "South Eye before the west 11 split");
			}
			return null;
		}
		if (!completed.contains("South magic 11") || completed.contains("West big 11")) return null;
		int twelve = spawn(room, 12, tick);
		if (twelve < 0 || tick > twelve + 4) return null;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.wave != 11 || parent.lane != Lane.WEST || !eligible(room, parent, tick)
				|| !matchesNext(parent, Style.MAGIC, tick) || parent.claimed(tick)) continue;
			Tile ray = tile(3297, 4249);
			if (room.wave == 11 && tick >= room.ready) return null;
			if (tick < room.ready)
				return stage(Weapon.EYE, ray, "Cross north for west 11 before the east 12 scythe");
			boolean full = projectedAdmissionCount(room, tick, twelve + WaveSchedule.delayAfter(12)) >= 12;
			int flight = parent.distance(room.player) >= 3 ? 4 : 3;
			int earliest = twelve + WaveSchedule.delayAfter(12) + (full ? 3 : 1) - flight - 5;
			if (tick < earliest || room.obstructed.contains(parent.key) || parent.distance(room.player) > Weapon.EYE.range
				|| tick + Math.max(Weapon.EYE.cooldown, (room.player.distanceTo(next.packet.stage) + 1) / 2 + 1) > next.due) return null;
			return new Decision(parent, Weapon.EYE, room.player, false, "West big 11", "Time the west 11 children for west 12 Dinh");
		}
		return null;
	}

	private static int projectedAdmissionCount(Room room, int tick, int check)
	{
		int population = room.crabs.size();
		for (Crab c : room.crabs)
		{
			int removal = c.removalAt;
			if (removal < tick && c.hp > 0 && !c.dying)
			{
				removal = c.born + (c.big ? 55 : 52);
				AttackTiming.LethalImpact impact = AttackTiming.lethalImpact(c.hp, c.incomingHits, c.lastPositiveSplat);
				if (impact != null)
					removal = Math.min(removal, tick + impact.delay + AttackTiming.removalDelay(c.big, false, impact.anotherPositiveSplat));
			}
			if (removal >= tick && removal <= check) population += c.big ? 1 : -1;
		}
		return population;
	}

	private boolean rangerHasSouthEleven(Room room, int tick)
	{
		if (room.wave != 11 || room.spawns[11] < 0 || room.rangerPosition == null
			|| room.rangerPosition.getX() < 3292 || room.rangerPosition.getX() > 3299
			|| room.partnerReady > room.spawns[11] + 7) return false;
		// East ten takes the ranger's next slot if its big is still uncovered.
		if (room.crabs.stream().anyMatch(c -> c.big && c.wave == 10 && c.lane == Lane.EAST
			&& !c.dying && c.hp > 0 && !c.awaitingHit(tick))) return false;
		int launch = Math.max(room.spawns[11] + 4, Math.max(tick, room.partnerReady));
		for (Crab c : room.crabs)
			if (c.wave == 11 && c.lane == Lane.SOUTH && c.slot == 'E' && !c.big && !c.dying && c.hp > 0
				&& !c.partnerNulled && AttackTiming.distance(room.rangerPosition, c.positionAt(tick, launch + 1), false)
					<= Weapon.EYE.range + 1) return true;
		return false;
	}

	private Decision prepareSouthElevenSwap(Room room, int tick, Window next)
	{
		if (!room.southElevenSwap || room.wave != 11 || rangerHasSouthEleven(room, tick) || eastBarrage11Tick < 0
			|| tick != eastBarrage11Tick + 1 || room.ready != eastBarrage11Tick + Weapon.BARRAGE.cooldown
			|| completed.contains("South magic 11") || next == null || next.packet != Packet.EAST_12) return null;
		int twelve = spawn(room, 12, tick);
		// A possible one-tick late launch still leaves a free return move before12.
		if (twelve < room.ready + 3 || room.ready + 1 + Weapon.BARRAGE.cooldown > next.due) return null;
		Crab west = null, east = null;
		for (Crab c : room.crabs)
		{
			if (c.wave != 11 || c.big || c.lane != Lane.SOUTH || c.style != Style.MAGIC
				|| c.hp <= 0 || c.dying || c.nulled || c.awaitingHit(tick) || c.claimed(tick)
				|| !matchesNext(c, Style.MAGIC, tick)) continue;
			if (c.slot == 'W') west = c;
			if (c.slot == 'E') east = c;
		}
		if (west == null || east == null || west.point.distanceTo(east.point) > 1) return null;
		// Queue an ordinary ground route before the already-needed SBS input.
		// Its first release step improves the south ray; after the cast, one
		// free run restores the northern row before the earliest12 admission.
		Tile firing = tile(3297, 4247);
		Decision prepare = stage(Weapon.BARRAGE, firing, "Prepare south11 ground route before spellbook swap");
		prepare.southElevenSwapMove = true;
		south11GroundPrepared = true;
		return prepare;
	}

	private Decision nextPacketAction(Room room, int tick, List<Window> windows, Window next)
	{
		if (tick >= room.ready)
		{
			for (Window w : windows)
			{
				if (w.packet == Packet.SOUTH_22 && room.strategyVersion == 1)
				{
					Decision clear = clearSouthBeforeDinh22(room, tick);
					if (clear != null) return clear;
				}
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
					if (w.packet == Packet.SOUTH_22)
					{
						Decision contact = stageMoving22Contact(room, target, tick);
						if (contact != null) return contact;
					}
					Tile firing = room.strategyVersion == 2 && w.packet == Packet.SOUTH_22
						? dinh22Contact(room.player, target, 0) : w.packet == Packet.WEST_12 && northTwelveRoute(room, tick) ? tile(3293, 4250) : w.packet.stage;
					return new Decision(target, w.packet.weapon, firing, w.packet.weapon == Weapon.DINH, w.packet.label, w.packet.label);
				}
			}
		}
		Decision approach = prepareSouth29(room, next, tick);
		if (approach != null) return approach;
		if (next == null)
		{
			Decision sweep = cleanupSweep(room, tick);
			if (sweep != null) return sweep;
		}
		Decision early = preCapSweep(room, tick, next);
		if (early != null) return early;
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
			addLateBarrage(room, tick, next, c, candidates);
			addAssignments(room, tick, next, c, candidates);
			addSouthNineteenRecovery(room, tick, next, c, candidates);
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

	private void addLateBarrage(Room room, int tick, Window next, Crab primary, List<Candidate> candidates)
	{
		if (!room.barrageBookAvailable || room.wave < 26 || room.wave > 31 || primary.big) return;
		int ready = Math.max(tick, room.ready);
		for (int at = ready; at <= ready + 2; at++)
		{
			int matching = lateBarrageValue(room, primary, tick, at + 1);
			if (matching < 2) continue;
			Decision barrage = new Decision(primary, Weapon.BARRAGE, primary.point, false, null, "Barrage fresh late magic clump");
			add(candidates, room, next, barrage, 13 + matching * 2 - (at - primary.born) / 6.0,
				tick, at, at);
			return;
		}
	}

	private int lateBarrageValue(Room room, Crab primary, int tick, int launch)
	{
		if (projectedStyle(primary, tick, launch) != Style.MAGIC.ordinal()) return 0;
		Tile centre = primary.positionAt(tick, launch);
		int matching = 0, wrong = 0;
		for (Crab c : room.crabs)
		{
			if (c.hp <= 0 || c.dying || c.nulled || c.awaitingHit(tick) || c.claimed(tick)
				|| launch - c.born >= 49 || dimmed(room, c)) continue;
			Tile point = c.positionAt(tick, launch);
			if (AttackTiming.distance(centre, point, c.big) > 1) continue;
			// Do not pop an unassigned parent or null a required future melee packet.
			if (c.big && !assignedPostcapBig(c) || protectedTarget(room, c, tick)) return 0;
			if (projectedStyle(c, tick, launch) == Style.MAGIC.ordinal())
			{
				if (room.wave < 29 || freshCleanup(room, c)) matching++;
			}
			else
			{
				if (c.big || c.partnerNulled) return 0;
				wrong++;
			}
		}
		return wrong > 0 && matching < wrong * 3 ? 0 : matching;
	}

	private static int projectedStyle(Crab c, int tick, int future)
	{
		int now = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick - c.born);
		return now != c.style.ordinal() ? c.style.ordinal()
			: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), future - c.born);
	}

	private void addAssignments(Room room, int tick, Window next, Crab c, List<Candidate> candidates)
	{
		int age = tick - c.born;
		for (Assignment a : assignments(room))
		{
			if (!a.matches(c) || age > a.last) continue;
			if (room.strategyVersion == 2 && c.wave == 6 && c.lane == Lane.EAST && c.big
				&& !westFiveSplitHit && tick < c.born + 7
				&& room.crabs.stream().anyMatch(child -> westFiveChildren.contains(child.key) && eligible(room, child, tick))) continue;
			Weapon weapon = a.weapon == Weapon.SHADOW && (!room.shadowOpening || completed.contains(a.name)) ? Weapon.EYE : a.weapon;
			// The original south pair shares one splash. Spend the otherwise idle
			// two ticks before West11's opening on covering its other small too.
			if (room.strategyVersion == 1 && a.name.equals("South magic 11") && !completed.contains(a.name) && !rangerHasSouthEleven(room, tick)
				&& room.crabs.stream().anyMatch(other -> other != c && other.wave == 11 && other.lane == Lane.SOUTH
					&& !other.big && other.born == c.born && other.style == Style.MAGIC
					&& other.point.distanceTo(c.point) <= 1 && other.hp > 0 && !other.dying && !other.nulled
					&& !other.awaitingHit(tick) && !other.claimed(tick) && matchesNext(other, Style.MAGIC, tick)))
				weapon = Weapon.BARRAGE;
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
				if (room.spawns[12] >= 0 && completed.contains("South magic 11") && room.wave == 12)
				{
					int check = room.spawns[12] + WaveSchedule.delayAfter(12);
					int population = projectedAdmissionCount(room, tick, check);
					// A single Eye and the parent's death animation must extend past the first 13 check.
					int flight = c.distance(room.player) >= 3 ? 4 : 3;
					if (population < 12) release = Math.max(room.spawns[12], check + 1 - flight - 5);
				}
				first = Math.max(first, Math.min(c.born + a.last, release));
			}
			// An unopened east/south19 parent keeps one cap slot until its first age3 request.
			if (c.wave == 19 && c.big && !opened.contains(c.key) && (c.lane == Lane.EAST || c.lane == Lane.SOUTH))
				first = Math.max(first, c.born + 3);
			int last = c.born + a.last;
			if (room.strategyVersion == 2 && c.wave == 6 && c.big) first = Math.max(first, c.born + 7);
			if (east13(c) && room.wave == 18)
			{
				int nineteen = spawn(room, 19, tick);
				if (nineteen >= 0) last = Math.min(last, nineteen + 3 - weapon.cooldown);
			}
			add(candidates, room, next, d, score, tick, first, last);
		}
	}

	private void addSouthNineteenRecovery(Room room, int tick, Window next, Crab c, List<Candidate> candidates)
	{
		if (room.strategyVersion != 2 || room.wave < 21 || room.wave > 23 || !c.big
			|| c.wave != 19 || c.lane != Lane.SOUTH || c.style != Style.MELEE || tick - c.born < 26) return;
		if (room.crabs.stream().anyMatch(other -> south20(other) && other.hp > 0 && !other.dying
			&& !other.nulled && !other.awaitingHit(tick) && !other.claimed(tick))) return;
		// Reorder an ordinary split cast's cooldown movement, without starting
		// a long ready chase or spending the next reserved barrage/Dinh request.
		List<Candidate> recovery = new ArrayList<>();
		Decision finish = new Decision(c, Weapon.SCYTHE, c.point, false, "South19 melee recovery",
			"Finish the south19 survivor during its permanent melee phase");
		add(recovery, room, next, finish, 27, tick, tick, c.born + 48);
		for (Candidate option : recovery)
			if (option.at <= Math.max(tick, room.ready) + 1) candidates.add(option);
	}

	private void addClearing(Room room, int tick, Window next, Crab c,
		List<Candidate> candidates, List<Candidate> idleRange)
	{
		int age = tick - c.born;
		// Plan the assigned melee follow-up during its two-tick range phase,
		// while attack cooldown can already cover movement. The first legal
		// request remains age7; this candidate never attacks the range phase.
		if (room.strategyVersion == 2 && south20(c) && c.style == Style.RANGE && age == 5
			&& c.pendingDamage >= 0 && c.pendingDamage < c.hp && matchesNext(c, Style.RANGE, tick))
		{
			// The opening Eye's nonlethal remainder can use the brief ranged
			// phase. A request at five is ready again for the normal age-seven
			// Scythe if the native pipe roll does not finish it.
			Decision ranged = new Decision(c, Weapon.PIPE, c.point, false, "South20 range recovery",
				"Use the ranged phase before the reserved South20 melee follow-up");
			add(candidates, room, next, ranged, 28 - age * 0.12, tick, c.born + 5, c.born + 5);
		}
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
		boolean westFiveSplit = room.strategyVersion == 2 && !westFiveSplitHit && room.wave <= 6
			&& westFiveChildren.contains(c.key);
		if (c.big && !finishBig(c, room, tick) && !cooperate
			|| c.style == Style.RANGE && (c.big || !c.partnerNulled) && !cooperate && !westFiveSplit && !pillarEastBlocker(room, c, tick) && !(south20(c) && age >= 26)) return;
		// Lane assignments own their opening offset and weapon. Generic cleanup
		// must not bypass the rotation while that assignment is still pending.
		if (!cooperate && assignments(room).stream().anyMatch(a -> a.matches(c) && !completed.contains(a.name) && age <= a.last)) return;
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
		if ((room.wave < 20 || room.wave >= 29) && tick < room.ready && !c.big && c.style == Style.MELEE)
		{
			Tile firing = cleaveFiringTile(room, c, tick);
			if (firing != null)
			{
				Decision cleave = new Decision(c, Weapon.SCYTHE, firing, false, null, "Prepare perpendicular melee cleave");
				add(candidates, room, next, cleave, score + 4, tick, tick, c.born + 48, firing);
			}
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
		if (room.wave >= 13 && room.wave <= 16 && room.rangerPosition != null)
		{
			addSharedMiddleMagic(room, tick, next, candidates);
			return;
		}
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

	private void addSharedMiddleMagic(Room room, int tick, Window next, List<Candidate> candidates)
	{
		int ready = Math.max(tick, room.ready);
		for (Crab c : room.crabs)
		{
			if (c.big || c.hp <= 0 || c.dying || c.nulled || c.pendingDamage < 0 || c.pendingDamage >= c.hp
				|| c.claimed(tick) || c.awaitingHit(tick) || c.style != Style.MAGIC
				|| !(c.wave == 13 && c.lane == Lane.WEST || c.wave == 14 && c.lane == Lane.SOUTH
					|| c.wave == 16 && c.lane == Lane.EAST) || tick - c.born >= 39
				|| !sharedBluePartnerBusy(room, c, tick, ready)) continue;
			if (tick >= room.ready && (room.obstructed.contains(c.key) || c.distance(room.player) > Weapon.EYE.range + 2)) continue;
			List<Candidate> service = new ArrayList<>();
			Decision help = new Decision(c, Weapon.EYE, c.point, false, null, "Shared middle-room lane magic");
			add(service, room, next, help, 13, tick, ready, Math.min(c.born + 38,
				c.wave == 16 ? c.born + 3 : ready + (tick < room.ready ? 1 : 0)));
			for (Candidate option : service)
			{
				Candidate firing = sharedBlueFiring(room, tick, next, option, candidates);
				if (firing != null) candidates.add(firing);
			}
		}
	}

	private Candidate sharedBlueFiring(Room room, int tick, Window next, Candidate blue, List<Candidate> own)
	{
		Tile target = blue.decision.target.positionAt(tick, blue.at + 1);
		if (precapFiringTile(blue.position) && (tick >= room.ready || sharedLaneStrip(blue.position, target)
			|| blue.position.equals(room.player) && !room.obstructed.contains(blue.decision.target.key)))
			return sharedBlueBudget(room, tick, blue, own) ? blue : null;
		Candidate best = null;
		int cost = Integer.MAX_VALUE;
		for (int x = 3290; x <= 3301; x++) for (int y = 4243; y <= 4254; y++)
		{
			Tile firing = tile(x, y);
			if (northTwelveSetup(room, tick) && y < 4249) continue;
			if (!precapFiringTile(firing) || !sharedLaneStrip(firing, target) || firing.distanceTo(target) > Weapon.EYE.range) continue;
			int travel = room.player.distanceTo(firing), score = travel * 100 + firing.distanceTo(target);
			if (score >= cost || (travel + 1) / 2 > blue.at - tick) continue;
			List<Candidate> legal = new ArrayList<>();
			add(legal, room, next, blue.decision, blue.roleValue, tick, blue.at, blue.at, firing);
			if (legal.isEmpty() || !sharedBlueBudget(room, tick, legal.get(0), own)) continue;
			best = legal.get(0); cost = score;
		}
		return best;
	}

	private static boolean sharedBluePartnerBusy(Room room, Crab blue, int tick, int launch)
	{
		Tile ranger = room.rangerPosition;
		if (blue.partnerNulled || room.partnerReady > launch
			|| blue.positionAt(tick, launch + 1).distanceTo(ranger) > Weapon.EYE.range) return true;
		for (Crab green : room.crabs)
		{
			if (green.big || green.wave < 13 || green.wave > 15 || green.lane == Lane.SPLIT
				|| green.hp <= 0 || green.dying || green.partnerNulled || green.awaitingHit(tick)
				|| green.claimed(tick) || tick - green.born >= 49
				|| projectedStyle(green, tick, launch + 1) != Style.RANGE.ordinal()) continue;
			Tile at = green.positionAt(tick, launch + 1);
			if (ranger.distanceTo(at) <= Weapon.PIPE.range && sharedLaneStrip(ranger, at)) return true;
		}
		return false;
	}

	private boolean sharedBlueBudget(Room room, int tick, Candidate blue, List<Candidate> own)
	{
		int launch = blue.at;
		if (launch > Math.max(tick, room.ready) && own.stream().anyMatch(c -> c.at <= Math.max(tick, room.ready))) return false;
		for (Candidate other : own)
		{
			if ("Shared middle-room lane magic".equals(other.decision.reason)) continue;
			Decision d = other.decision;
			Crab c = d.target;
			int back = Math.max(0, (blue.position.distanceTo(other.position) + 1) / 2 - 1);
			boolean finish = c.big || c.hp < (c.big ? 16 : 8) || opened.contains(c.key) || c.partnerNulled;
			boolean cheapMelee = d.weapon.style == Style.MELEE && c.distance(room.player) < 4;
			if ((finish || cheapMelee || d.weapon == Weapon.SCYTHE
				|| "West magic 14".equals(d.rule)) && launch + Weapon.EYE.cooldown + back > other.at) return false;
			if (d.rule != null)
			{
				int last = assignments(room).stream().filter(a -> a.name.equals(d.rule)).mapToInt(a -> c.born + a.last).min().orElse(c.born + 48);
				if (launch + Weapon.EYE.cooldown + back + d.weapon.cooldown > last) return false;
			}
		}
		int fourteen = spawn(room, 14, tick);
		boolean west = room.crabs.stream().anyMatch(c -> c.wave == 14 && c.lane == Lane.WEST && c.slot == 'N'
			&& c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick));
		if (room.wave == 13 || room.wave == 14 && west)
		{
			int back = (blue.position.distanceTo(tile(3292, 4249)) + 1) / 2;
			if (fourteen >= 0 && launch + Math.max(Weapon.EYE.cooldown, back) > fourteen + 3) return false;
		}
		int fifteen = spawn(room, 15, tick);
		if (room.wave >= 14 && room.wave <= 15 && (rangerWestForEast15(room) || east15PreparedAt >= 0)
			&& fifteen >= 0 && tick <= fifteen + 3
			&& launch + Math.max(Weapon.EYE.cooldown, (blue.position.distanceTo(tile(3301, 4249)) + 1) / 2) > fifteen + 3) return false;
		int seventeen = spawn(room, 17, tick);
		if (room.wave == 16 && seventeen >= 0)
		{
			for (Crab c : room.crabs)
				if (east13(c) && !opened.contains(c.key) && c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick)
					&& launch + Math.max(Weapon.EYE.cooldown, (blue.position.distanceTo(east13Contact(blue.position, c.point)) + 1) / 2) > seventeen) return false;
		}
		return true;
	}

	private static boolean sharedLaneStrip(Tile from, Tile target)
	{
		return from.getY() >= 4245 && from.getY() <= 4252 && target.getY() >= 4245 && target.getY() <= 4252
			|| from.getX() >= 3292 && from.getX() <= 3299 && target.getX() >= 3292 && target.getX() <= 3299;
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
			if (assignments(room).stream().anyMatch(a -> a.matches(c))) continue;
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
		RESCUE_PARTNER, LAST_PARENT_ATTACKS, FINISH_PARENT, PILLAR_CONTACT, PROTECT_BEFORE_DINH, ASSIGNED_PARENT, TAKE_OVER_PARENT, LANE_MAGIC, EAST_ELEVEN_MELEE, BEFORE_ELEVEN_FINISH, BEFORE_ELEVEN, EARLY_FOLLOWUP, FRESH_SPLIT, CLEAR, WAIT_FOR_OPENING
	}

	private Task task(Room room, int tick, Window next, Decision action, int first, int launch, Tile position)
	{
		Crab crab = action.target;
		int age = tick - crab.born;
		// The unopened 19s can only be hit from age three. Keep clearing during the
		// wait and start their approach when nothing else can be serviced.
		if (crab.big && crab.wave == 19 && first > Math.max(tick, room.ready))
			return Task.WAIT_FOR_OPENING;
		if (cleanupRescue(room, crab)) return Task.RESCUE_PARTNER;
		if ("South19 melee recovery".equals(action.rule)) return Task.FINISH_PARENT;
		if ("Shared middle-room lane magic".equals(action.reason)) return Task.LANE_MAGIC;
		if (eastElevenMelee(room, crab, tick) && action.weapon.style == Style.MELEE
			&& launch <= Math.max(tick, room.ready) + 1) return Task.EAST_ELEVEN_MELEE;
		if (pillarEastBlocker(room, crab, tick) && !transientTenPillarContact(room, crab, tick)
			&& !room.obstructed.contains(crab.key)
			&& (action.weapon.style == Style.MELEE ? clearMeleeContact(room, crab) : crab.distance(room.player) <= action.weapon.range))
			return Task.PILLAR_CONTACT;
		if (room.strategyVersion == 2 && crab.big && crab.wave == 6 && crab.lane == Lane.EAST)
			return first > Math.max(tick, room.ready) ? Task.WAIT_FOR_OPENING : Task.ASSIGNED_PARENT;
		if (east13(crab)) return Task.ASSIGNED_PARENT;
		if (crab.big && crab.wave == 19 && room.wave == 19) return Task.ASSIGNED_PARENT;
		if (room.wave >= 20 && assignedPostcapBig(crab))
		{
			// A younger wounded big can wait if this parent has only two swings left.
			if (launch + 2 * action.weapon.cooldown > crab.born + 48)
				return Task.LAST_PARENT_ATTACKS;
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
		if (room.wave >= 4 && room.wave <= 10 && !crab.big)
		{
			int ready = Math.max(tick, room.ready);
			if (action.weapon == Weapon.EYE && crab.wave == room.wave && age <= 6 && launch <= ready + 1
				&& (crab.wave == 6 && crab.lane == Lane.WEST || crab.wave == 7 && crab.lane == Lane.SOUTH)) return Task.LANE_MAGIC;
			if (room.wave == 10 && room.crabs.size() >= 12 && next != null && next.packet == Packet.EAST_11 && launch <= ready
				&& action.weapon.style != Style.RANGE && (action.weapon.style != Style.MELEE || clearMeleeContact(room, crab)
					|| (crab.hp < 8 || opened.contains(crab.key)) && crab.distance(room.player) <= 3))
			{
				int distance = AttackTiming.distance(position, crab.positionAt(tick, launch + 1), false);
				int flight = action.weapon == Weapon.EYE ? (distance >= 9 ? 5 : distance >= 3 ? 4 : 3) : 2;
				if (launch + flight + 2 < next.due)
					return crab.hp < 8 || opened.contains(crab.key) ? Task.BEFORE_ELEVEN_FINISH : Task.BEFORE_ELEVEN;
			}
			boolean early = earlyChildren.contains(crab.key) && tick - crab.born <= 12;
			if (room.crabs.stream().anyMatch(c -> c.big && eligible(room, c, tick))) return Task.CLEAR;
			if (crab.hp < 8 || opened.contains(crab.key)) return Task.EARLY_FOLLOWUP;
			if (preTenMagic(room, crab, tick) && launch <= ready) return Task.FRESH_SPLIT;
			int allowance = freshWaitUntil < 0 || tick < room.ready ? 2 : Math.max(0, freshWaitUntil - tick + 1);
			if (room.strategyVersion == 2 && westFiveChildren.contains(crab.key) && !westFiveSplitHit
				&& launch <= ready && room.wave <= 6) return Task.FRESH_SPLIT;
			if (early && crab.style != Style.RANGE && launch <= ready + allowance)
				return early && opened.contains(crab.key) ? Task.EARLY_FOLLOWUP : Task.FRESH_SPLIT;
		}
		return Task.CLEAR;
	}

	private Candidate selectTask(Room room, int tick, List<Window> windows, List<Candidate> candidates)
	{
		if (candidates.isEmpty()) return null;
		candidates = cleanupChoices(room, tick, candidates);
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

	private void observeCleanupPhase(Room room, int tick)
	{
		if (room.strategyVersion != 2 || room.wave < 30) return;
		Crab east = room.crabs.stream().filter(c -> c.big && c.wave == 30 && c.lane == Lane.EAST)
			.findFirst().orElse(null);
		if (east != null)
		{
			eastThirtySeen = true;
			// A lethal projectile still owns its flight; the short magic phase
			// begins with the observed death, including a human partner's kill.
			if (east.hp <= 0 || east.dying) eastThirtyDead = true;
		}
		else if (eastThirtySeen || room.spawns[30] >= 0 && tick > room.spawns[30])
			eastThirtyDead = true;
	}

	private boolean cleanupMagicPhase(Room room, int tick)
	{
		return room.strategyVersion == 2 && room.wave >= 30 && eastThirtyDead && !earlyCleanupHandoff
			&& cleanupMagicBeforeExpiry(room, Math.max(tick, room.ready));
	}

	private static boolean cleanupMagicBeforeExpiry(Room room, int at)
	{
		int birth = room.spawns[28];
		if (birth < 0)
			birth = room.crabs.stream().filter(c -> c.wave == 28 && c.lane != Lane.SPLIT)
				.mapToInt(c -> c.born).min().orElse(-1);
		// Native small expiry starts at age51, one tick before removal. Use
		// the actual wave clock even if every wave28 small was killed early.
		// Without an observed clock, continue useful melee instead of waiting.
		return birth >= 0 && at < birth + 51;
	}

	private List<Candidate> cleanupChoices(Room room, int tick, List<Candidate> candidates)
	{
		if (room.strategyVersion != 2 || room.wave < 30) return candidates;
		// Reserve the final two Sulphur cycles for a competing melee backlog.
		// Earlier cleanup keeps its ordinary magic phase, including during30.
		if (room.wave == 31 && cleanupMagicPhase(room, tick)
			&& !cleanupMagicBeforeExpiry(room, Math.max(tick, room.ready) + 8))
		{
			Set<Integer> melees = new HashSet<>(), mages = new HashSet<>();
			for (Candidate candidate : candidates)
			{
				Crab c = candidate.decision.target;
				if (c.big || !freshCleanup(room, c)) continue;
				if (candidate.decision.weapon.style == Style.MELEE) melees.add(c.key);
				else if (candidate.decision.weapon.style == Style.MAGIC && cleanupMagicBeforeExpiry(room, candidate.at))
					mages.add(c.key);
			}
			// Keep one confirmed post-East30 cast when magic is available. A gap
			// before31 may clear melee now without abandoning its upcoming magic.
			if (melees.size() >= 2 && mages.size() <= 1
				&& (postEastThirtyMagic || mages.isEmpty() && room.wave == 31)) earlyCleanupHandoff = true;
		}
		// Required lane rotations and their nonlethal recoveries remain ahead
		// of ordinary cleanup, including East31's short magic window.
		List<Candidate> required = new ArrayList<>();
		for (Candidate candidate : candidates)
		{
			Decision d = candidate.decision;
			if ("East magic 31".equals(d.rule) || d.target.big && assignedPostcapBig(d.target)) required.add(candidate);
		}
		if (!required.isEmpty()) return required;
		List<Candidate> route = singleMeleeMagicRoute(room, tick, candidates);
		if (!route.isEmpty()) candidates = route;
		boolean magicPhase = cleanupMagicPhase(room, tick) && candidates.stream().anyMatch(c ->
			c.decision.weapon.style == Style.MAGIC && cleanupMagicBeforeExpiry(room, c.at));
		int order = candidates.stream().mapToInt(c -> cleanupOrder(c.decision.weapon.style, magicPhase)).min().getAsInt();
		List<Candidate> preferred = new ArrayList<>();
		// An absent, NULL, covered or unreachable preferred style never blocks
		// useful work in the other style. Colour is the legal attack at launch,
		// including a lane flicker, rather than just its current observation.
		for (Candidate candidate : candidates)
			if (cleanupOrder(candidate.decision.weapon.style, magicPhase) == order) preferred.add(candidate);
		if (preferred.stream().allMatch(c -> c.decision.weapon.style == Style.MAGIC))
		{
			int earliest = preferred.stream().mapToInt(c -> c.at).min().orElse(tick);
			preferred.removeIf(c -> c.at != earliest);
			// Share the room's southern half with the ranger's northern preference.
			// Keep normal value/flight planning among equally available southern mages.
			if (preferred.stream().anyMatch(c -> c.decision.target.point.getY() <= 4248))
				preferred.removeIf(c -> c.decision.target.point.getY() > 4248);
		}
		return preferred;
	}

	private List<Candidate> singleMeleeMagicRoute(Room room, int tick, List<Candidate> candidates)
	{
		List<Candidate> magic = new ArrayList<>();
		if (room.wave != 31 || cleanupMagicPhase(room, tick)) return magic;
		Crab last = null;
		for (Crab c : room.crabs)
		{
			if (!freshCleanup(room, c)) continue;
			// A dying parent still has children to release. Unknown/nonlethal
			// flights and personal NULL do not make another living red disappear.
			if (c.big) return magic;
			if (c.hp <= 0 || c.dying || c.style != Style.MELEE
				|| c.pendingDamage >= 0 && c.pendingDamage >= c.hp) continue;
			if (last != null) return magic;
			last = c;
		}
		if (last == null || last.distance(room.player) <= 1) return magic;
		int contact = Integer.MAX_VALUE;
		for (Candidate candidate : candidates)
			if (candidate.decision.target == last && candidate.decision.weapon.style == Style.MELEE)
				contact = Math.min(contact, candidate.at);
		if (contact == Integer.MAX_VALUE) return magic;
		int ready = Math.max(tick, room.ready);
		// A ready cast saves travel even if running melee could launch this cycle.
		// During cooldown that movement is free; magic must launch before contact.
		for (Candidate candidate : candidates)
		{
			Decision d = candidate.decision;
			if (d.target.big || d.rule != null || d.weapon.style != Style.MAGIC || candidate.at > ready
				|| tick < room.ready && candidate.at >= contact || room.obstructed.contains(d.target.key)
				|| AttackTiming.distance(room.player, d.target.positionAt(tick, candidate.at + 1), false) > d.weapon.range) continue;
			magic.add(candidate);
		}
		return magic;
	}

	private static int cleanupOrder(Style style, boolean magicPhase)
	{
		if (style == Style.RANGE) return 2;
		return style == (magicPhase ? Style.MAGIC : Style.MELEE) ? 0 : 1;
	}

	private double preference(Room room, int tick, Candidate candidate)
	{
		Decision d = candidate.decision;
		Crab c = d.target;
		int distance = c.distance(room.player);
		int age = tick - c.born;
		double value = candidate.roleValue - 6 * Math.max(0, candidate.at - Math.max(tick, room.ready));
		if (c.partnerNulled && !c.big) value += 12;
		if (room.strategyVersion == 2 && !westFiveSplitHit && westFiveChildren.contains(c.key)) value += 20;
		if (room.wave == 19 && c.wave == 19 && c.lane == Lane.WEST && age >= 5 && age <= 7
			&& c.claimedUntil <= tick && c.pendingDamage <= 0 && !opened.contains(c.key)) value += 3;
		if (intent.matches(c.key, d.weapon, tick) && !west19Handoff(c, tick)
			&& (room.wave != 31 || freshCleanup(room, c))) value += 4;
		if (c.hp < (c.big ? 16 : 8)) value += d.rule != null || opened.contains(c.key) ? 8 : 3;
		if (room.wave == 31 && c.big && !freshCleanup(room, c)) value -= 4;
		if (c.big) return value;
		if ((room.wave == 29 || room.wave == 30) && freshCleanup(room, c)) value += 30;
		if (room.wave == 31 && d.weapon.style == Style.MELEE && clearMeleeContact(room, c)) value += 7;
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
		if (room.wave == 8 && d.weapon == Weapon.EYE && preTenMagic(room, c, tick)
			&& distance < Weapon.EYE.range) value += 10;
		if (d.rule != null && d.weapon.style == Style.MELEE && distance == 1) value += 4;
		return value;
	}

	private boolean preTenMagic(Room room, Crab c, int tick)
	{
		return room.wave >= 8 && room.wave <= 9 && completed.contains("West big 8")
			&& !c.big && c.lane == Lane.SPLIT && c.wave >= 8 && c.style == Style.MAGIC
			&& tick - c.born <= 10;
	}

	private Candidate readyPreTenMagic(Room room, int tick, Window next, Candidate best, List<Candidate> candidates)
	{
		if (next != null || best == null || best.decision.target.big || best.task.ordinal() < Task.EARLY_FOLLOWUP.ordinal()
			|| best.decision.weapon.style != Style.MELEE || best.decision.target.hp < 8
			|| opened.contains(best.decision.target.key) || clearMeleeContact(room, best.decision.target)) return best;
		List<Candidate> blue = new ArrayList<>();
		for (Candidate candidate : candidates)
		{
			Crab c = candidate.decision.target;
			if (!preTenMagic(room, c, tick) || candidate.decision.weapon != Weapon.EYE
				|| c.born < best.decision.target.born - 2 || candidate.at > Math.max(tick, room.ready)
				|| room.obstructed.contains(c.key) || tick >= room.ready && c.distance(room.player) > Weapon.EYE.range) continue;
			blue.add(candidate);
		}
		Candidate fresh = selectTask(room, tick, List.of(), blue);
		return fresh == null ? best : fresh;
	}

	private void observeEarlySplits(Room room, int tick)
	{
		for (Crab c : room.crabs)
		{
			if (c.big && c.dying && c.hp <= 0 && c.splitAt >= tick &&
				(c.wave == 4 && c.lane == Lane.SOUTH || c.wave == 5 && c.lane == Lane.WEST
					|| c.wave == 6 && c.lane == Lane.EAST || c.wave == 7 && c.lane == Lane.SOUTH))
				earlySplits.put(c.key, new EarlySplit(c));
			if (c.big || c.lane != Lane.SPLIT) continue;
			if (c.wave == 5 || c.wave == 8) earlyChildren.add(c.key);
			for (EarlySplit split : earlySplits.values())
				if (c.born == split.born && (c.point.equals(split.point) || c.point.equals(split.point.dx(1).dy(1))))
				{
					earlyChildren.add(c.key);
					if (split.westFive) westFiveChildren.add(c.key);
					if (split.southFour && c.born == tick) southFourChildren.add(c.key);
				}
		}
		earlySplits.values().removeIf(split -> tick > split.born + 8);
		earlyChildren.removeIf(key -> room.crabs.stream().noneMatch(c -> c.key == key));
		southFourChildren.removeIf(key -> room.crabs.stream().noneMatch(c -> c.key == key));
		if (earlyPlan != null && tick > earlyPlan.born + 6) earlyPlan = null;
	}

	private Decision southFourRedAction(Room room, int tick, Window next, Candidate best, List<Candidate> candidates)
	{
		if (room.wave != 5 || next != null || southFourChildren.isEmpty()) return null;
		if (room.crabs.stream().anyMatch(c -> !c.big && (c.wave == 4 && c.lane == Lane.EAST && c.slot == 'S'
			|| c.wave == 5 && (c.lane == Lane.SOUTH && c.slot == 'E' || c.lane == Lane.EAST && c.slot == 'N'))
			&& c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick))) return null;
		if (best != null && !southFourChildren.contains(best.decision.target.key)
			&& (best.decision.target.big || best.task == Task.LANE_MAGIC || best.decision.target.partnerNulled
				|| best.decision.target.hp < 8 || opened.contains(best.decision.target.key)
				|| best.decision.weapon.style == Style.MELEE && best.at <= Math.max(tick, room.ready))) return null;
		List<Crab> reds = new ArrayList<>();
		for (Crab c : room.crabs)
			if (southFourChildren.contains(c.key) && c.style == Style.MELEE && eligible(room, c, tick)
				&& !c.claimed(tick) && tick - c.born <= 8) reds.add(c);
		if (reds.isEmpty()) return null;
		int six = spawn(room, 6, tick), ready = Math.max(tick, room.ready);
		int ordinary = best == null ? ready : best.at + best.decision.weapon.cooldown;
		int bound = six < 0 ? ready + 5 : Math.min(six + 2, Math.max(six + 1, ordinary));
		if (ready + Weapon.SULPHUR.cooldown > bound) return null;
		if (tick < room.ready)
		{
			Tile firing = tile(3294, 4244);
			if (cleanupRoutes(room.player).getOrDefault(firing, 99) > 2 * (room.ready - tick)) return null;
			// Hold beside the two observed south entry columns. A newer west
			// forecast cannot drag this first-ready red hit across the room.
			return stage(Weapon.SULPHUR, firing, "Intercept observed South4 red during cooldown");
		}
		List<Candidate> shots = new ArrayList<>();
		boolean rangerFinish = room.rangerPosition != null && room.partnerReady <= tick + Weapon.SULPHUR.cooldown
			&& reds.stream().anyMatch(c -> c.hp < 8 && !opened.contains(c.key) && !c.partnerNulled
				&& c.distance(room.rangerPosition) <= 2);
		boolean ownFinish = reds.stream().anyMatch(c -> c.hp < 8 && opened.contains(c.key));
		for (Candidate candidate : candidates)
		{
			Crab c = candidate.decision.target;
			if (!reds.contains(c) || candidate.at > tick || room.obstructed.contains(c.key)
				|| rangerFinish && !ownFinish && c.hp < 8 && reds.stream().anyMatch(other -> other.hp >= 8)) continue;
			boolean cleave = candidate.decision.weapon == Weapon.SCYTHE && cluster(room, c, tick) >= 2
				&& Math.abs(c.point.getX() - room.player.getX()) + Math.abs(c.point.getY() - room.player.getY()) == 1;
			if (candidate.decision.weapon != Weapon.SULPHUR && !cleave
				|| tick + candidate.decision.weapon.cooldown > bound) continue;
			shots.add(candidate);
		}
		Candidate hit = selectTask(room, tick, List.of(), shots);
		return hit == null ? null : new Decision(hit.decision.target, hit.decision.weapon, room.player, false,
			"South4 red intercept", "Clear observed South4 red before West6");
	}

	private Decision earlySplitAction(Room room, int tick, Window next, Candidate best, List<Candidate> candidates)
	{
		boolean beforeEastSix = room.strategyVersion == 2 && next != null && next.packet == Packet.EAST_6;
		if (room.wave < 4 || room.wave > 10 || next != null && !beforeEastSix || best != null &&
			(best.decision.target.big && !(beforeEastSix && best.task == Task.WAIT_FOR_OPENING)
				|| best.task == Task.LANE_MAGIC || best.decision.target.partnerNulled)) return null;
		if (best != null && best.decision.weapon == Weapon.EYE && preTenMagic(room, best.decision.target, tick)
			&& best.at <= Math.max(tick, room.ready)) return null;
		if (earlyPlan == null && tick < room.ready)
		{
			for (EarlySplit split : earlySplits.values())
			{
				if (beforeEastSix && Math.max(room.ready, split.born) + Math.max(Weapon.SCYTHE.cooldown,
					(room.player.distanceTo(split.stage) + split.stage.distanceTo(next.packet.stage) + 1) / 2 + 1) > next.due) continue;
				if (split.born < tick - 2 || split.born > room.ready + 2 || best != null &&
					(opened.contains(best.decision.target.key) || best.decision.target.hp < 8 || best.decision.target.born >= split.born)
					|| Math.max(0, (room.player.distanceTo(split.stage) + 1) / 2 - 1) > room.ready - tick + 2) continue;
				if (earlyPlan == null || split.born > earlyPlan.born) earlyPlan = split;
			}
		}
		if (earlyPlan == null) return null;
		if (best != null && (best.decision.target.hp < 8 || opened.contains(best.decision.target.key))
			&& (!earlyChildren.contains(best.decision.target.key) || best.decision.target.born != earlyPlan.born)) return null;
		List<Crab> children = new ArrayList<>();
		for (Crab c : room.crabs)
			if (!c.big && c.born == earlyPlan.born && earlyChildren.contains(c.key) && eligible(room, c, tick)
				&& (c.style != Style.RANGE || beforeEastSix && earlyPlan.westFive)) children.add(c);
		if (tick >= earlyPlan.born && children.isEmpty()) { earlyPlan = null; return null; }
		List<Candidate> shots = new ArrayList<>();
		for (Candidate candidate : candidates)
			if (children.contains(candidate.decision.target) && candidate.at <= Math.max(tick, room.ready) + 2
				&& (candidate.decision.weapon == Weapon.EYE || candidate.decision.weapon == Weapon.SULPHUR
					|| candidate.decision.weapon == Weapon.SCYTHE
					|| beforeEastSix && earlyPlan.westFive && candidate.decision.weapon == Weapon.PIPE)) shots.add(candidate);
		Candidate child = selectTask(room, tick, List.of(), shots);
		if (child != null)
		{
			if (tick >= room.ready && child.at > tick)
			{
				Decision wait = waitForFresh(room.ready, "early child:" + child.decision.target.key, child.at, tick,
					child.decision.weapon, child.position);
				if (wait == null) { earlyPlan = null; return null; }
				wait.approach = child.decision.target;
				return wait;
			}
			return execute(room, tick, next, child);
		}
		if (tick >= room.ready && best != null && best.at <= tick)
		{
			Decision wait = waitForFresh(room.ready, "early parent:" + earlyPlan.parent, Math.max(tick + 1, earlyPlan.born), tick,
				Weapon.EYE, earlyPlan.stage);
			if (wait == null) { earlyPlan = null; return null; }
			return wait;
		}
		Decision stage = stage(children.isEmpty() ? Weapon.EYE : children.get(0).style == Style.MAGIC ? Weapon.EYE : children.get(0).style == Style.RANGE ? Weapon.PIPE : Weapon.SULPHUR,
			earlyPlan.stage, "Approach observed early split entry");
		if (!children.isEmpty()) stage.approach = children.get(0);
		return stage;
	}

	private Decision prepareForBirth(Room room, int tick, Window next, Candidate best, List<Candidate> candidates)
	{
		Decision upcoming = prepareUpcomingMagicLane(room, tick, next, best);
		if (upcoming != null) return upcoming;
		Decision action = best.decision;
		if (room.strategyVersion == 1 && room.wave == 5 && tick < room.ready && room.ready - tick <= 3 && next == null
			&& spawn(room, 6, tick) == room.ready && action.rule == null && !action.target.big
			&& action.target.hp >= 8 && !action.target.partnerNulled && !opened.contains(action.target.key))
		{
			west6PreparedAt = room.ready;
			return stage(Weapon.EYE, tile(3290, 4249), "Prepare West magic 6 during cooldown");
		}
		Decision follow = room.strategyVersion == 2 ? null : followPreparedWest6(room, tick, best, next, candidates);
		if (follow != null) return follow;
		return anticipateFresh(room, tick, best, next, candidates);
	}

	private Decision prepareUpcomingMagicLane(Room room, int tick, Window next, Candidate best)
	{
		Crab old = best.decision.target;
		if (room.wave < 5 || room.wave >= 16 || tick >= room.ready || next != null || best.task != Task.CLEAR
			|| best.decision.weapon.style != Style.MELEE || old.big || old.hp < 8 || old.partnerNulled
			|| opened.contains(old.key) || old.distance(room.player) <= 2) return null;
		int born = spawn(room, room.wave + 1, tick);
		if (born <= tick || born > room.ready) return null;
		for (Assignment assignment : assignments(room))
		{
			if (assignment.wave != room.wave + 1 || assignment.weapon != Weapon.EYE || assignment.big
				|| (room.player.distanceTo(assignment.stage) + 1) / 2 > room.ready - tick) continue;
			Decision prepare = stage(Weapon.EYE, assignment.stage, "Prepare upcoming " + assignment.name + " during cooldown");
			prepare.prepareUntil = born;
			RoomPlanner<Decision> planner = RoomPlanner.mage(room, tick);
			Decision attack = best.decision;
			planner.offer(attack, old.key, attack.weapon.strike(), best.at, best.position, attack.special, 0);
			planner.prepareSpawn(prepare, born, assignment.stage, 2, Weapon.EYE.strike(), assignment.wave,
				assignment.lane.ordinal(), assignment.slot, false);
			if (planner.choose() == prepare) return prepare;
		}
		return null;
	}

	private boolean preferPreparation(Room room, int tick, List<Window> windows, Candidate immediate, Decision prepare)
	{
		RoomPlanner<Decision> planner = RoomPlanner.mage(room, tick);
		for (Window window : windows)
		{
			Packet packet = window.packet;
			planner.reserve(window.due, packet.stage, packet.weapon.strike(), packet.wave,
				packet.lane == null ? -1 : packet.lane.ordinal(), packet.slot, packet.big, window.anchorWave);
		}
		Decision attack = immediate.decision;
		planner.offer(attack, attack.target.key, attack.weapon.strike(), immediate.at, immediate.position, attack.special, 0);
		planner.prepare(prepare, prepare.prepareUntil, prepare.tile, 0);
		return planner.choose() == prepare;
	}

	private Decision execute(Room room, int tick, Window next, Candidate best)
	{
		Decision action = best.decision;
		plannedAttackTarget = action.target;
		plannedAttackWeapon = action.weapon;
		intent.select(action.target.key, action.weapon, tick);
		if ("Shared middle-room lane magic".equals(action.reason))
			return best.at > tick ? stage(Weapon.EYE, best.position, "Stage shared middle-room Eye during cooldown")
				: new Decision(action.target, Weapon.EYE, best.position, false, null, action.reason);
		if (tick < best.first)
		{
			if (south20(action.target) && action.target.style == Style.RANGE && action.weapon == Weapon.SCYTHE)
			{
				Decision prepare = stage(action.weapon, best.position, "Prepare " + action.reason);
				prepare.approach = action.target;
				return prepare;
			}
			return stage(action.weapon, northTwelveSetup(room, tick) ? best.position : action.tile, "Prepare " + action.reason);
		}
		if (next != null && next.packet == Packet.WEST_21 && room.wave == 20 && tick < room.ready
			&& best.at == room.ready && best.at + Weapon.EYE.cooldown <= next.due && next.due - best.at <= 7
			&& action.weapon == Weapon.EYE && !action.target.big && action.rule == null
			&& room.player.getY() <= 4247)
		{
			// Keep the same southern split in Eye range while moving onto the lane for the west barrage.
			Tile victim = action.target.positionAt(tick, best.at + 1);
			Tile aperture = tile(3291, 4248);
			Tile bestRay = room.player;
			int bestCost = room.player.distanceTo(aperture);
			for (int x = Math.max(3292, room.player.getX() - 2); x <= Math.min(3299, room.player.getX() + 2); x++)
			{
				for (int y = room.player.getY(); y <= Math.min(4248, room.player.getY() + 2); y++)
				{
					Tile ray = tile(x, y);
					int cost = ray.distanceTo(aperture);
					if (cost >= bestCost || ray.distanceTo(victim) > Weapon.EYE.range || !cleanupRay(room, ray, victim, action.target)
						|| !cleanupTile(ray) || ray.distanceTo(victim) > 2 && room.player.distanceTo(victim) <= 2) continue;
					bestRay = ray;
					bestCost = cost;
				}
			}
			if (!bestRay.equals(room.player)) return stage(Weapon.EYE, bestRay, "Aim the split Eye from the west 21 return");
		}
		Decision splitFiring = cleanupSplitFiring(room, tick, next, best);
		if (splitFiring != null) return splitFiring;
		// While cooldown already prevents an attack, use spare movement to
		// shorten the next projectile. Reserved packets and blocked rays retain
		// their existing collision-aware approach; no ready attack is delayed.
		if (tick < room.ready && next != null && next.packet == Packet.WEST_8
			&& action.weapon.style != Style.MELEE && !room.obstructed.contains(action.target.key)
			&& action.target.distance(next.packet.stage) <= action.weapon.range
			&& AttackTiming.distance(next.packet.stage, AttackTiming.position(action.target.point, action.target.lane.ordinal(),
				tick - action.target.born, room.ready + 1 - tick), action.target.big) <= action.weapon.range)
			return stage(action.weapon, next.packet.stage, "Prepare West big 8 during cooldown: " + action.reason);
		if (tick < room.ready && room.wave >= 8 && room.wave <= 10 && action.weapon == Weapon.EYE
			&& !action.target.big && action.target.lane == Lane.SPLIT && !room.obstructed.contains(action.target.key))
		{
			Tile target = action.target.positionAt(tick, room.ready + 1);
			Tile near = List.of(target.dx(-1), target.dx(1), target.dy(-1), target.dy(1),
				target.dx(-2), target.dx(2), target.dy(-2), target.dy(2)).stream()
				.filter(MageStrategy::precapFiringTile)
				.filter(t -> (room.player.distanceTo(t) + 1) / 2 <= room.ready - tick)
				.min(Comparator.comparingInt(target::distanceTo).thenComparingInt(room.player::distanceTo)).orElse(room.player);
			if (!near.equals(room.player) && (room.player.distanceTo(near) + 1) / 2 <= room.ready - tick
				&& (next == null || room.ready + Math.max(Weapon.EYE.cooldown, returnTravel(near, next)) <= next.due))
				return stage(Weapon.EYE, near, "Stage beside observed pre-ten magic during cooldown");
		}
		if (tick < room.ready && next == null && !northTwelveSetup(room, tick) && action.weapon.style != Style.MELEE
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

	private Decision cleanupSplitFiring(Room room, int tick, Window next, Candidate planned)
	{
		Decision action = planned.decision;
		Crab target = action.target;
		if (room.wave != 31 || room.spawns[29] < 0 || tick >= room.ready || room.ready - tick > 3
			|| planned.at != room.ready || next != null || action.rule != null || target.big || target.fighting
			|| tick - target.born < 2 || !target.positionAt(tick, planned.at + 1).equals(target.point)
			|| action.weapon != Weapon.EYE && action.weapon != Weapon.PIPE || !freshCleanup(room, target)
			|| target.hp <= 0 || target.dying || target.nulled || target.pendingDamage < 0 || target.awaitingHit(tick)
			|| target.claimed(tick) || room.obstructed.contains(target.key)) return null;
		if (room.crabs.stream().anyMatch(c -> !c.big && c.wave == 30 && c.lane == Lane.SOUTH
			&& c.hp > 0 && !c.dying && !c.awaitingHit(tick) && tick - c.born < 8)) return null;
		Tile usual = planned.position;
		if (target.distance(room.player) > 2)
		{
			Tile close = AttackTiming.attackTile(room.player, target.point, false, 2);
			if (!close.equals(room.player) && (room.player.distanceTo(close) + 1) / 2 <= room.ready - tick) usual = close;
		}
		if (!cleanupTile(usual)) return null;
		Tile shot = target.positionAt(tick, planned.at + 1);
		int flightRange = action.weapon == Weapon.EYE && usual.distanceTo(shot) <= 2 ? 2 : action.weapon.range;
		Map<Tile, Integer> reach = cleanupRoutes(room.player), base = cleanupRoutes(usual);
		Map<Tile, Integer> partner = room.rangerPosition != null && cleanupTile(room.rangerPosition)
			? cleanupRoutes(room.rangerPosition) : null;
		Tile best = null;
		Crab arriving = null;
		int arrival = -1, bestValue = Integer.MIN_VALUE;
		for (Crab parent : room.crabs)
		{
			if (!parent.big || parent.lane == Lane.SPLIT || !(parent.wave == 26 && parent.lane == Lane.EAST
				|| parent.wave == 27 && (parent.lane == Lane.WEST || parent.lane == Lane.EAST)
				|| parent.wave == 30 && (parent.lane == Lane.WEST || parent.lane == Lane.EAST))) continue;
			int birth = parent.splitAt;
			if (birth > tick && (!parent.dying || parent.hp > 0)) continue;
			if (birth <= tick)
			{
				if (parent.wave == 30 || tick - parent.born < 49 || opened.contains(parent.key)
					|| parent.hp < 16 || parent.dying || parent.pendingDamage != 0 || parent.claimed(tick)) continue;
				birth = parent.born + 55;
			}
			if (birth <= tick || birth > planned.at + 3 || birth <= room.spawns[29]
				|| !parent.positionAt(tick, birth).equals(parent.point)) continue;
			int mate = partner != null && room.partnerReady <= birth + 2 ? cleanupSplitContact(partner, parent.point) : 99;
			int before = Math.min(cleanupSplitContact(base, parent.point), mate);
			for (Map.Entry<Tile, Integer> step : reach.entrySet())
			{
				Tile firing = step.getKey();
				int range = firing.distanceTo(shot);
				if (step.getValue() > 2 * (room.ready - tick) || range < 1 || range > flightRange
					|| !sharedLaneStrip(firing, shot)) continue;
				Map<Tile, Integer> afterRoutes = cleanupRoutes(firing);
				int after = Math.min(cleanupSplitContact(afterRoutes, parent.point), mate);
				if (before - after < 2 || !preservesVisibleCleanup(room, tick, target, usual, firing, base, afterRoutes)) continue;
				int value = (before - after) * 100 - after * 5 - (birth - tick) - step.getValue();
				if (value > bestValue || value == bestValue && (best == null || firing.getX() < best.getX()
					|| firing.getX() == best.getX() && firing.getY() < best.getY()))
				{ best = firing; bestValue = value; arriving = parent; arrival = birth; }
			}
		}
		return best == null ? null : stage(action.weapon, best, "Stage cleanup split; " + action.weapon + " #" + target.index
			+ " @" + planned.at + "; children of #" + arriving.index + " @" + arrival);
	}

	private static int cleanupContact(Map<Tile, Integer> routes, Tile point)
	{
		return Math.min(Math.min(routes.getOrDefault(point.dx(-1), 99), routes.getOrDefault(point.dx(1), 99)),
			Math.min(routes.getOrDefault(point.dy(-1), 99), routes.getOrDefault(point.dy(1), 99)));
	}

	private static int cleanupSplitContact(Map<Tile, Integer> routes, Tile anchor)
	{
		return Math.max(cleanupContact(routes, anchor), cleanupContact(routes, anchor.dx(1).dy(1)));
	}

	private boolean preservesVisibleCleanup(Room room, int tick, Crab shot, Tile usual, Tile firing,
		Map<Tile, Integer> before, Map<Tile, Integer> after)
	{
		for (Crab c : room.crabs)
		{
			if (c == shot || c.big || !freshCleanup(room, c) || !eligible(room, c, tick) || c.claimed(tick)) continue;
			if (c.style == Style.MELEE && cleanupContact(after, c.point) > cleanupContact(before, c.point)) return false;
			if (c.style == Style.RANGE && c.partnerNulled && (firing.distanceTo(c.point) > usual.distanceTo(c.point)
				|| usual.distanceTo(c.point) <= Weapon.PIPE.range && !sharedLaneStrip(firing, c.point))) return false;
		}
		return true;
	}

	private static boolean transientTenPillarContact(Room room, Crab c, int tick)
	{
		if (room.wave != 10 || c.lane != Lane.SPLIT) return false;
		// A moving split crossing the SW face is not a settled obstruction.
		// Its two visible projected steps already leave before the12 setup.
		Tile after = c.positionAt(tick, tick + 2);
		return after.getX() < 3292 || after.getX() > 3293 || after.getY() < 4242 || after.getY() > 4245;
	}

	private static boolean precapFiringTile(Tile t)
	{
		int x = t.getX(), y = t.getY();
		return x >= 3290 && x <= 3301 && y >= 4243 && y <= 4254
			&& !((x <= 3291 || x >= 3300) && (y <= 4244 || y >= 4253));
	}

	private boolean northTwelveSetup(Room room, int tick)
	{
		return completed.contains("East barrage 11") && !completed.contains("12 west Dinh")
			&& room.wave >= 11 && room.wave <= 14 && (room.spawns[12] < 0 || tick <= room.spawns[12] + 18);
	}

	private static boolean pillarEastBlocker(Room room, Crab c, int tick)
	{
		// The southwest pillar occupies x3290..3291/y4243..4244. A big's
		// east-face contacts use x3292..3293 across these four rows.
		return room.wave >= 8 && room.wave <= 12 && (room.spawns[12] < 0 || tick < room.spawns[12] + 7)
			&& !c.big && c.hp > 0 && !c.dying && !c.nulled && !c.awaitingHit(tick)
			&& c.point.getX() >= 3292 && c.point.getX() <= 3293
			&& c.point.getY() >= 4242 && c.point.getY() <= 4245
			&& !(c.wave == 10 && c.lane == Lane.SOUTH && tick - c.born <= 11);
	}

	private boolean northTwelveRoute(Room room, int tick)
	{
		return scythe12 >= 0 && !completed.contains("12 west Dinh") && room.crabs.size() >= 12
			&& room.crabs.stream().anyMatch(c -> c.wave == 12 && c.lane == Lane.SOUTH && c.big
				&& c.hp > 0 && !c.dying && !c.awaitingHit(tick));
	}

	/** A moving two-tile primary can cover the tile that native melee would approach.
	 * Spend only the remaining age14 ground cycle, then validate actual age15 contact. */
	private Decision stageMoving22Contact(Room room, Crab big, int tick)
	{
		int born = room.spawns[22];
		if (born < 0 || tick != born + 14 || dinh22DeferredUntil < 0 || tick < room.ready
			|| !big.big || big.wave != 22 || big.lane != Lane.EAST || !big.fighting
			|| cardinal22Contact(room.player, big.point) || big.awaitingHit(tick) || big.claimed(tick)) return null;
		Tile next = big.positionAt(tick, tick + 1);
		if (next.equals(big.point)) return null;
		Map<Tile, Integer> routes = cleanupRoutes(room.player);
		List<Tile> current = cardinal22Contacts(big.point);
		int nearest = current.stream().mapToInt(t -> routes.getOrDefault(t, 99)).min().orElse(99);
		if (nearest > 2 || current.stream().anyMatch(t -> routes.getOrDefault(t, 99) == nearest && !inside22Big(t, next))) return null;
		Tile firing = cardinal22Contacts(next).stream().filter(t -> routes.getOrDefault(t, 99) <= 2
			&& !inside22Big(t, big.point) && t.distanceTo(Packet.SOUTH_22.stage) <= 3)
			.min(Comparator.comparingInt((Tile t) -> routes.getOrDefault(t, 99))
				.thenComparingInt(t -> t.getX() == next.getX() - 1 ? 0 : 1)
				.thenComparingInt(t -> t.distanceTo(Packet.SOUTH_22.stage))).orElse(null);
		if (firing == null || firing.equals(room.player) || !contact22ReturnFits(room, tick + 1, firing)
			|| !sweep22(room, firing, big, tick, 1).vulnerable.isEmpty()) return null;
		staged22ContactKey = big.key; staged22ContactAt = tick + 1;
		return stage(Weapon.DINH, firing, "Meet the moving 22 big on its west face");
	}

	private static boolean cardinal22Contact(Tile player, Tile southwest)
	{
		int dx = Math.max(0, Math.max(southwest.getX() - player.getX(), player.getX() - southwest.getX() - 1));
		int dy = Math.max(0, Math.max(southwest.getY() - player.getY(), player.getY() - southwest.getY() - 1));
		return dx + dy == 1;
	}

	private static boolean inside22Big(Tile tile, Tile southwest)
	{
		return tile.getX() >= southwest.getX() && tile.getX() <= southwest.getX() + 1
			&& tile.getY() >= southwest.getY() && tile.getY() <= southwest.getY() + 1;
	}

	private static List<Tile> cardinal22Contacts(Tile southwest)
	{
		List<Tile> result = new ArrayList<>();
		for (int side = 0; side < 2; side++)
		{
			result.add(southwest.dx(-1).dy(side)); result.add(southwest.dx(2).dy(side));
			result.add(southwest.dx(side).dy(-1)); result.add(southwest.dx(side).dy(2));
		}
		result.removeIf(t -> !cleanupTile(t));
		return result;
	}

	private static boolean contact22ReturnFits(Room room, int launch, Tile firing)
	{
		if (room.wave >= 24 || room.specialEnergy < 500) return false;
		int twentyFour = room.spawns[24] >= 0 ? room.spawns[24]
			: room.spawns[23] >= 0 ? room.spawns[23] + WaveSchedule.delayAfter(23)
			: room.spawns[22] + WaveSchedule.delayAfter(22) + WaveSchedule.delayAfter(23);
		// The fixed south staff tile to east24 stage is five steps, within an Eye's six run steps.
		return launch + Weapon.DINH.cooldown <= twentyFour
			&& cleanupRoutes(firing).getOrDefault(tile(3295, 4243), 99) <= 2 * Weapon.DINH.cooldown;
	}

	private Crab late22Anchor(Room room, int tick)
	{
		if (room.strategyVersion == 2)
			return room.crabs.stream().filter(c -> c.wave == 22 && c.lane == Lane.EAST && c.big && c.fighting
				&& eligible(room, c, tick) && matchesNext(c, Style.MELEE, tick))
				.min(Comparator.comparingInt(c -> c.distance(room.player))).orElse(null);
		if (dinh22DeferredUntil < 0) return null;
		int launch = Math.max(tick + 1, room.ready);
		Crab normal = reliable22Anchor(room, tick, launch, false);
		if (normal == null || normal.big) return normal;
		Crab big = nearby22Big(room, normal, tick, launch);
		return big == null ? normal : big;
	}

	/** A wounded big beside the Dinh tile can fit a four-tick finish before south 23 needs the mage. */
	private Decision finishBesideSouth22(Room room, int tick, Candidate own)
	{
		if (room.wave < 22 || room.wave > 23 || !completed.contains("22 south Dinh") || room.spawns[22] < 0) return null;
		int launch = Math.max(tick, room.ready);
		int age = launch - room.spawns[22];
		if (age < 13 || age > 24) return null;
		if (own != null && (own.decision.rule != null || own.decision.weapon == Weapon.SCYTHE && !own.decision.target.big
			|| own.decision.target.partnerNulled || own.decision.target.big && own.decision.target.wave != 22)) return null;
		int south = spawn(room, 23, tick);
		if (south < 0) return null;
		if (launch + Weapon.SULPHUR.cooldown > south + 7 && (room.wave < 23 || room.crabs.stream().anyMatch(c ->
			c.wave == 23 && c.big && c.lane == Lane.SOUTH && c.hp > 0 && !c.dying && !c.awaitingHit(tick)))) return null;
		if (room.crabs.stream().anyMatch(c -> c.wave < 22 && assignedPostcapBig(c) && eligible(room, c, tick))) return null;
		Crab chosen = null;
		Tile stand = null;
		int bestCost = Integer.MAX_VALUE;
		for (Crab c : room.crabs)
		{
			int hp = c.hp - Math.max(0, c.pendingDamage);
			if (!c.big || c.wave != 22 || c.lane != Lane.WEST && c.lane != Lane.EAST || hp < 1 || hp > 10
				|| c.pendingDamage < 0 || !eligible(room, c, tick) || c.style != Style.MELEE
				|| projectedStyle(c, tick, launch + 1) != Style.MELEE.ordinal() || room.obstructed.contains(c.key)) continue;
			Tile pos = dinh22Contact(room.player, c, launch - tick);
			if (!cleanupTile(pos) || pos.distanceTo(room.player) > 2 * (launch - tick + 1)) continue;
			if (own != null && !own.decision.target.big && own.decision.target.hp < 8 && own.at <= launch) continue;
			int cost = hp + pos.distanceTo(room.player);
			if (cost < bestCost) { bestCost = cost; chosen = c; stand = pos; }
		}
		if (chosen == null) return null;
		if (tick < launch) return stage(Weapon.SULPHUR, stand, "Meet the wounded 22 big during the Dinh cooldown");
		return new Decision(chosen, Weapon.SULPHUR, stand, false, null, "Finish the wounded 22 big before south 23");
	}

	private Crab nearby22Big(Room room, Crab small, int tick, int launch)
	{
		int future = Math.max(0, launch - tick);
		Tile fallback = dinh22Contact(room.player, small, future);
		Sweep22 baseline = sweep22(room, fallback, small, tick, future);
		Set<Integer> allowedVulnerable = baseline.vulnerable;
		Crab best = null;
		for (Crab big : room.crabs)
		{
			if (big.wave != 22 || !big.big || big.lane != Lane.WEST && !(big.lane == Lane.EAST && big.fighting)
				|| !eligible(room, big, tick) || big.claimed(tick) || !matchesNext(big, Style.MELEE, tick)
				|| room.obstructed.contains(big.key)) continue;
			Tile contact = dinh22Contact(room.player, big, future);
			if (contact.distanceTo(fallback) > 3 || room.player.distanceTo(contact) > 2 * (future + 1)
				|| future == 0 && big.distance(room.player) > 3) continue;
			Sweep22 value = sweep22(room, contact, big, tick, future);
			if (!allowedVulnerable.containsAll(value.vulnerable) || value.value < baseline.value
				|| best != null && value.value == baseline.value) continue;
			baseline = value; best = big;
		}
		return best;
	}

	private static final class Sweep22
	{
		final Set<Integer> vulnerable = new HashSet<>();
		double value;
	}

	private static Sweep22 sweep22(Room room, Tile contact, Crab primary, int tick, int future)
	{
		Sweep22 sweep = new Sweep22();
		List<Crab> population = new ArrayList<>();
		for (Crab c : room.crabs)
		{
			if (c.hp <= 0 || c.dying || c != primary && (c.positionAt(tick, tick + future).distanceTo(contact) > 5
				|| room.dinhObstructed.contains(c.key))) continue;
			// Already NULL or lethal-flight bodies still occupy native Hunt slots.
			population.add(c);
		}
		// Native reserves the primary's second splat and selects nine others.
		double secondary = Math.min(1, 9.0 / Math.max(1, population.size() - 1));
		for (Crab c : population)
		{
			if (c.nulled || c.awaitingHit(tick)) continue;
			double chance = c == primary ? 1 : secondary;
			int now = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick - c.born);
			int style = now != c.style.ordinal() ? c.style.ordinal()
				: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick + future + 1 - c.born);
			if (style == Style.MELEE.ordinal())
			{
				int hp = Math.max(1, c.hp - Math.max(0, c.pendingDamage));
				sweep.value += chance * dinh22KillChance(hp, c == primary);
			}
			else
			{
				if (c.partnerNulled || assignedPostcapBig(c)) sweep.vulnerable.add(c.key);
				sweep.value -= 0.35 * chance;
			}
		}
		return sweep;
	}

	private static double dinh22KillChance(int hp, boolean primary)
	{
		// The finite mage loadout's Dinh max is44. This is expected useful
		// kills under uniform damage, not a promise of accuracy or a lethal roll.
		if (!primary) return Math.max(0, Math.min(1, (45 - hp) / 45.0));
		int failed = 0;
		for (int first = 0; first <= 44; first++) failed += Math.max(0, Math.min(45, hp - first));
		return 1 - failed / (45.0 * 45);
	}

	private Crab reliable22Anchor(Room room, int tick, int launch, boolean beforeClear)
	{
		if (room.spawns[22] < 0 || launch > room.spawns[22] + 15) return null;
		return room.crabs.stream().filter(c -> c.wave == 22 && eligible(room, c, tick)
			&& matchesNext(c, Style.MELEE, tick) && !room.obstructed.contains(c.key)
			&& (c.big && c.lane == Lane.WEST || !c.big && c.lane == Lane.SOUTH && c.slot == 'W'))
			.filter(c -> (room.player.distanceTo(dinh22Contact(room.player, c, Math.max(0, launch - tick))) + 1) / 2
				<= Math.max(0, launch - tick - (beforeClear ? 1 : 0)))
			.min(Comparator.comparingInt((Crab c) -> c.big ? 1 : 0).thenComparingInt(c -> c.key)).orElse(null);
	}

	private static Tile dinh22Contact(Tile player, Crab crab, int future)
	{
		int x = crab.point.getX(), y = crab.point.getY(), size = crab.big ? 2 : 1;
		if (crab.lane == Lane.SOUTH)
		{
			int north = Math.min(future, Math.max(0, 4243 - y));
			y += north;
			x -= Math.min(future - north, Math.max(0, x - 3292));
		}
		else if (crab.lane == Lane.WEST && x < 3292)
		{
			int east = Math.min(future, Math.max(0, 3290 - x));
			x += east;
			y -= Math.min(future - east, Math.max(0, y - 4245));
		}
		int nearestX = Math.max(x, Math.min(player.getX(), x + size - 1));
		int nearestY = Math.max(y, Math.min(player.getY(), y + size - 1));
		return List.of(tile(nearestX, y + size), tile(x - 1, nearestY), tile(x + size, nearestY), tile(nearestX, y - 1))
			.stream().filter(t -> t.getX() >= 3290 && t.getX() <= 3301 && t.getY() >= 4243 && t.getY() <= 4254)
			.min(Comparator.comparingInt(player::distanceTo).thenComparingInt(t ->
				Math.abs(t.getX() - player.getX()) + Math.abs(t.getY() - player.getY())))
			.orElse(player);
	}

	private Decision clearSouthBeforeDinh22(Room room, int tick)
	{
		int born = room.spawns[22];
		if (born < 0 || tick < born + 7 || tick > born + 12 || tick < room.ready || room.specialEnergy < 500
			|| completed.contains("22 south Dinh") || room.wave >= 24) return null;
		if (room.crabs.stream().anyMatch(c -> assignedPostcapBig(c) && eligible(room, c, tick))) return null;
		Tile firing = tile(3295, 4244);
		int melee = 0;
		boolean anchor = false;
		for (Crab c : room.crabs)
		{
			if (c.hp <= 0 || c.dying || c.nulled || c.awaitingHit(tick) || c.point.distanceTo(firing) > 5
				|| room.dinhObstructed.contains(c.key) || !matchesNext(c, Style.MELEE, tick)) continue;
			melee++;
			if (c.wave == 22 && (c.big && (c.lane == Lane.WEST || c.lane == Lane.EAST && c.fighting)
				|| !c.big && c.lane == Lane.SOUTH && c.slot == 'W' && tick - c.born <= 13)) anchor = true;
		}
		if (!anchor || melee < 2) return null;
		Crab clear = room.crabs.stream().filter(c -> !c.big && c.style == Style.MAGIC && c.point.getY() <= 4247
			&& c.point.distanceTo(firing) <= 5 && eligible(room, c, tick) && matchesNext(c, Style.MAGIC, tick)
			&& !room.obstructed.contains(c.key) && c.distance(room.player) <= Weapon.EYE.range)
			.min(Comparator.comparingInt((Crab c) -> -c.born).thenComparingInt(c -> c.hp).thenComparingInt(c -> c.key)).orElse(null);
		if (clear == null) return null;
		int due = tick + Weapon.EYE.cooldown;
		Crab anchorAfterEye = reliable22Anchor(room, tick, due, true);
		if (anchorAfterEye == null) return null;
		if (tick < born + 9)
		{
			// The south small is still entering; close to its future contact during the first Eye cooldown.
			// A second visible blue may use the next Eye as long as the same return check still passes.
			Tile contact = dinh22Contact(room.player, anchorAfterEye, due - tick);
			if (!cleanupTile(contact) || room.player.distanceTo(contact) > 4
				|| projectedStyle(anchorAfterEye, tick, due + 1) != Style.MELEE.ordinal()) return null;
		}
		int twentyFour = room.spawns[24] >= 0 ? room.spawns[24]
			: born + WaveSchedule.delayAfter(22) + WaveSchedule.delayAfter(23);
		if (due > born + 15 || due + Weapon.DINH.cooldown > twentyFour) return null;
		Decision decision = new Decision(clear, Weapon.EYE, room.player, false, null, "Clear south magic before 22 Dinh");
		decision.dinh22AfterClear = due;
		return decision;
	}

	private Decision stageNext(Room room, int tick, Window next)
	{
		intent.clear();
		if (next != null)
		{
			plannedAttackTarget = packetTarget(room, next, tick);
			plannedAttackWeapon = next.packet.weapon;
			if (next.packet == Packet.SOUTH_26 && room.wave >= 28 && next.due - tick <= 3)
			{
				for (Crab c : room.crabs)
				{
					if (!next.packet.matches(room, c) || !eligible(room, c, tick)
						|| cleanupStyle(c, tick, Math.max(tick, next.due)) != Style.MELEE.ordinal()) continue;
					Tile contact = south26Contact(room, c, tick, Math.max(tick, next.due));
					if (contact != null) return stage(Weapon.DINH, contact, "Approach the south 26 Dinh contact");
				}
			}
			if (next.packet == Packet.SOUTH_22 && (room.strategyVersion == 2 || dinh22DeferredUntil >= 0))
			{
				Crab anchor = late22Anchor(room, tick);
				if (anchor != null)
				{
					Decision prepare = stage(Weapon.DINH, dinh22Contact(room.player, anchor, 0), "Prepare delayed 22 Dinh anchor");
					prepare.approach = anchor;
					return prepare;
				}
			}
			if (next.packet == Packet.WEST_12 && northTwelveRoute(room, tick))
			{
				Tile north = room.player.getX() > 3299 && room.player.getY() < 4250
					? tile(3299, 4250) : tile(3293, 4250);
				return stage(Weapon.DINH, north, "North path for 12 west Dinh");
			}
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
			if (next.packet == Packet.EAST_11 && room.wave == 10 && tick < next.due
				&& room.player.getX() >= 3294 && room.player.getX() <= 3299 && room.player.getY() >= 4250)
			{
				// Reach the horizontal casting lane before the eastern pillar forces a diagonal return.
				Tile ray = tile(Math.min(3301, room.player.getX() + 2), Math.max(4249, room.player.getY() - 2));
				return stage(Weapon.BARRAGE, ray, "Enter the east 11 casting row");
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
		Assignment upcoming = assignments(room).stream().filter(a -> a.wave == room.wave + 1)
			.min(Comparator.comparingInt(a -> a.first)).orElse(null);
		if (upcoming != null) return stage(upcoming.weapon, upcoming.stage, "Prepare " + upcoming.name);
		return stage(Weapon.EYE, room.wave >= 29 ? tile(3297, 4249) : tile(3295, 4248),
			room.wave == 31 ? "Clear wave 30 and 31 survivors" : "Clear complete; stage");
	}

	private Decision prepareEast15North(Room room, Candidate ordinary, int tick)
	{
		// This service already preserved the physical return in sharedBlueBudget.
		if (ordinary != null && "Shared middle-room lane magic".equals(ordinary.decision.reason)
			&& ordinary.at <= Math.max(tick, room.ready)) return null;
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
		Decision prepare = stage(Weapon.EYE, east, "Prepare East 15 north");
		if (ordinary != null)
		{
			RoomPlanner<Decision> planner = RoomPlanner.mage(room, tick);
			Decision attack = ordinary.decision;
			planner.offer(attack, attack.target.key, attack.weapon.strike(), ordinary.at, ordinary.position, attack.special, 0);
			planner.prepareSpawn(prepare, birth, east, 0, Weapon.EYE.strike(), 15, Lane.EAST.ordinal(), 'N', false);
			if (planner.choose() != prepare) return null;
		}
		east15PreparedAt = birth;
		return prepare;
	}

	private Decision prepareEast13Contact(Room room, Candidate ordinary, int tick)
	{
		// This service already preserved the physical return in sharedBlueBudget.
		if (ordinary != null && "Shared middle-room lane magic".equals(ordinary.decision.reason)
			&& ordinary.at <= Math.max(tick, room.ready)) return null;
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

	private Decision openEast15North(Room room, int tick, Candidate ordinary)
	{
		int birth = room.spawns[15];
		if (room.wave != 15 || birth < 0 || tick > birth + 4 || west14NeedsMage(room, tick)
			|| !rangerWestForEast15(room) && east15PreparedAt != birth) return null;
		if (ordinary != null)
		{
			Crab current = ordinary.decision.target;
			if (current.big || current.hp < 8 || opened.contains(current.key) || current.partnerNulled
				|| tick >= room.ready && ordinary.at <= tick) return null;
		}
		Tile stage = tile(3301, 4249);
		for (Crab c : room.crabs)
		{
			if (c.born != birth || c.wave != 15 || c.big || c.lane != Lane.EAST || c.slot != 'N'
				|| c.style != Style.MAGIC || c.hp <= 0 || c.dying || c.nulled || c.pendingDamage > 0
				|| c.claimed(tick) || c.awaitingHit(tick) || opened.contains(c.key)) continue;
			Tile next = c.positionAt(tick, tick + 1);
			if (tick >= room.ready && !room.obstructed.contains(c.key) && next.distanceTo(room.player) <= Weapon.EYE.range)
				return new Decision(c, Weapon.EYE, stage, false, null, "Early East 15 north share");
			if (east15PreparedAt == birth && tick < birth + 3 && !stage.equals(room.player))
			{
				if (ordinary == null || tick < room.ready) return stage(Weapon.EYE, stage, "Approach East 15 north");
				return waitForFresh(room.ready, "East 15 north", tick + 1, tick, Weapon.EYE, stage);
			}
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
		if (room.wave >= 20 || old != null && !staleOrdinary(room, old, tick)
			|| next != null && next.due <= Math.max(tick, room.ready) + 2) return null;
		Crab target = old == null ? null : old.decision.target;
		int horizon = Math.max(tick, room.ready) + 2;
		// An observed fresh target can justify a bounded approach, never a fabricated attack.
		for (Candidate fresh : candidates)
		{
			Crab c = fresh.decision.target;
			if (c.born < tick - 2 || target != null && c.wave <= target.wave || fresh.at <= tick || fresh.at > horizon) continue;
			Decision wait = waitForFresh(room.ready, "seen:" + c.key, fresh.at, tick, fresh.decision.weapon, fresh.position);
			if (wait != null) { wait.approach = c; return wait; }
		}
		int upcoming = room.wave + 1, born = spawn(room, upcoming, tick);
		if (born >= tick && born <= horizon)
		{
			for (Assignment a : assignments(room))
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

	private boolean staleOrdinary(Room room, Candidate old, int tick)
	{
		Crab target = old.decision.target;
		int wavesOld = room.wave - target.wave;
		// A never-hit two-wave-old filler can wait for a concrete near-term
		// spawn or split. Confirmed survivors keep their follow-up until the
		// existing four-wave threshold, and named work never yields here.
		return room.wave < 20 && !pillarEastBlocker(room, target, tick)
			&& !target.big && old.decision.rule == null && !target.partnerNulled
			&& (wavesOld >= 4 || wavesOld >= 2 && target.hp >= 8 && !opened.contains(target.key));
	}

	private Decision waitForFresh(int ready, String key, int at, int tick, Weapon weapon, Tile position)
	{
		// Cooldown movement costs no ready tick. Actual attacks reset the
		// ready allowance; changing wave, parent or child identity never does.
		if (tick < ready) return stage(weapon, position, "Approach fresh during cooldown: " + key);
		if (freshWaitUntil < 0) freshWaitUntil = Math.min(tick + 1, at - 1);
		if (tick > freshWaitUntil) return null;
		Decision prepare = stage(weapon, position, "Wait for fresh crab: " + key);
		prepare.prepareUntil = at;
		return prepare;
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

	private Decision clearBeforeSouth29(Room room, int tick, Window next)
	{
		if (room.wave != 29 || next == null || (next.packet != Packet.SOUTH_29 && next.packet != Packet.SOUTH_29_DINH)
			|| next.due != room.spawns[29] + 7 || tick >= next.due) return null;
		Tile doorway = next.packet.stage;
		int left = next.due - tick;
		int travel = south29Return(room.player, doorway);
		if (completed.contains("Small before south 29") && (travel >= left - 1 || room.ready >= next.due - 1))
			return stage(next.packet.weapon, south29Waypoint(room.player, doorway), room.strategyVersion == 2 ? "Return for the south 29 doorway" : "Return for the south 29 scythe");
		if (room.crabs.size() < 23 || tick < room.ready || travel + 1 > left || room.crabs.stream().anyMatch(
			c -> c.wave != 29 && assignedPostcapBig(c) && eligible(room, c, tick))) return null;

		Crab best = null;
		Weapon bestWeapon = null;
		int bestScore = Integer.MIN_VALUE;
		for (Crab c : room.crabs)
		{
			if (c.big || c.hp <= 0 || c.nulled || c.dying || tick - c.born > 45
				|| c.claimed(tick) || c.awaitingHit(tick) || rangerPacket(c, tick) || protectedTarget(room, c, tick)
				|| room.obstructed.contains(c.key)) continue;
			Weapon weapon = c.style == Style.MAGIC ? Weapon.EYE : c.style == Style.RANGE ? Weapon.PIPE : Weapon.SULPHUR;
			if (weapon.cooldown > left || !matchesNext(c, weapon.style, tick)
				|| c.distance(room.player) > weapon.range
				|| AttackTiming.distance(room.player, c.positionAt(tick, tick + 1), false) > weapon.range
				|| weapon == Weapon.SULPHUR && !clearMeleeContact(room, c)) continue;
			int score = (8 - c.hp) * 2 - c.distance(room.player) + (freshCleanup(room, c) ? 6 : 0);
			if (weapon == Weapon.PIPE) score += 2;
			if (room.rangerPosition != null && room.partnerReady <= tick && c.distance(room.rangerPosition) <= 5)
				score -= 4;
			if (score > bestScore) { bestScore = score; best = c; bestWeapon = weapon; }
		}
		return best == null ? null : new Decision(best, bestWeapon, room.player, false, "Small before south 29",
			"Clear a local small while south 29 walks to its doorway");
	}

	private Decision east28AfterSweep(Room room, int tick, Window next)
	{
		if (south26Sweep < 0 || room.wave < 28 || room.wave > 29 || tick <= south26Sweep
			|| tick > south26Sweep + Weapon.DINH.cooldown + 1 || next != null && (next.packet != Packet.SOUTH_29 && next.packet != Packet.SOUTH_29_DINH)) return null;
		int launch = Math.max(room.ready, tick);
		int doorway = room.spawns[29] >= 0 ? room.spawns[29] + 7 : spawn(room, 29, tick) + 7;
		if (launch + Weapon.SULPHUR.cooldown > doorway) return null;
		for (Crab c : room.crabs)
			if (c.wave < 29 && assignedPostcapBig(c) && eligible(room, c, tick)) return null;
		for (Crab c : room.crabs)
		{
			if (c.wave != 28 || c.lane != Lane.EAST || c.slot != 'S' || c.big || opened.contains(c.key)
				|| !eligible(room, c, tick) || !matchesNext(c, Style.MELEE, tick)) continue;
			Tile point = c.positionAt(tick, launch + 1);
			// Approach the west face of the small at the southeast pillar. The return
			// to South 29 can run during the four ticks of the Sulphur attack.
			Tile contact = tile(Math.min(3300, point.getX() - 1), Math.max(4245, point.getY()));
			int travel = (room.player.distanceTo(contact) + 1) / 2;
			if (travel > launch - tick + 1 || launch + south29Return(contact, Packet.SOUTH_29.stage) + 1 > doorway) continue;
			if (tick < room.ready) return stage(Weapon.SULPHUR, contact, "Cross to East 28 after the south sweep");
			if (room.obstructed.contains(c.key) || c.distance(room.player) > 3) return null;
			return new Decision(c, Weapon.SULPHUR, contact, false, null, "East 28 before the South 29 doorway");
		}
		return null;
	}

	private Decision prepareSouth29(Room room, Window next, int tick)
	{
		if (next == null || (next.packet != Packet.SOUTH_29 && next.packet != Packet.SOUTH_29_DINH) || next.due != room.spawns[29] + 7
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
		// The filler owns its request cycle. These lane openings must start
		// their birth cycle already in sight, before an NPC click is legal.
		// Return moves use only the cycles between the two requests.
		if ((next.packet == Packet.WEST_8 || next.packet == Packet.EAST_11) && ticks > 0) ticks++;
		return ticks;
	}

	private void add(List<Candidate> candidates, Room room, Window next, Decision d, double roleValue, int tick, int first, int last)
	{
		add(candidates, room, next, d, roleValue, tick, first, last, null);
	}

	private void add(List<Candidate> candidates, Room room, Window next, Decision d, double roleValue, int tick, int first, int last, Tile firing)
	{
		Crab c = d.target;
		for (int at = Math.max(first, Math.max(tick, room.ready)); at <= Math.min(tick + RoomPlanner.HORIZON - 1, Math.min(last, c.born + 48)); at++)
		{
			int age = tick - c.born;
			int model = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), age);
			int color = model != c.style.ordinal() ? c.style.ordinal()
				: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), at + 1 - c.born);
			if (color != d.weapon.style.ordinal()) continue;
			Tile target = c.positionAt(tick, at + 1);
			Tile position = firing == null ? AttackTiming.attackTile(room.player, target, c.big, d.weapon.range) : firing;
			if (firing == null && northTwelveSetup(room, tick))
			{
				Tile north = tile(position.getX(), Math.max(4249, position.getY()));
				int northTravel = Math.max(0, (room.player.distanceTo(north) + 1) / 2 - 1);
				if (AttackTiming.distance(north, target, c.big) <= d.weapon.range && tick + northTravel <= at)
					position = north;
				else if (tick < room.ready && room.player.getY() < 4249)
				{
					int budget = Math.min(room.ready, at) - tick;
					for (int y = 4248; y >= Math.max(room.player.getY() + 1, position.getY()); y--)
					{
						Tile partial = tile(position.getX(), y);
						if (AttackTiming.distance(partial, target, c.big) > d.weapon.range
							|| (room.player.distanceTo(partial) + 1) / 2 > budget) continue;
						position = partial;
						break;
					}
				}
			}
			// Native processing can run two tiles and attack in the request's own cycle.
			int travel = Math.max(0, (room.player.distanceTo(position) + 1) / 2 - (firing == null ? 1 : 0));
			// A currently blocked ray still requires an observed reposition before attacking.
			if (room.obstructed.contains(c.key)) travel = Math.max(1, travel);
			if (tick + travel > at || AttackTiming.distance(position, target, c.big) > d.weapon.range) continue;
			// Travel during cooldown overlaps it, both on approach and on return to a packet.
			int returnTravel = next == null ? 0 : returnTravel(position, next);
			// Native melee contact can finish farther east than its geometric
			// estimate, including originals on the NE pillar face. The packet
			// needs a full physical return before its first birth-cycle ray.
			if (next != null && next.packet == Packet.WEST_8 && position.getX() >= 3298
				&& d.weapon.style == Style.MELEE) returnTravel++;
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
			if (next != null && (next.packet == Packet.SOUTH_29 || next.packet == Packet.SOUTH_29_DINH))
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
			candidates.add(new Candidate(d, task(room, tick, next, d, first, at, position), roleValue, first, at, position));
			return;
		}
	}

	private boolean protectedTarget(Room room, Crab c, int tick)
	{
		if (west19CoveredByRanger(room, c, tick)) return true;
		if (room.strategyVersion == 2 && c.big && c.wave == 29 && c.lane == Lane.SOUTH && insta29(room)
			&& room.specialEnergy >= 500 && !completed.contains("29 south Dinh") && tick <= c.born + 8) return true;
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
		Tile atLaunch = c.positionAt(tick, due + 1);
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

	private static boolean v2RangerOwned(Room room, Crab c)
	{
		if (room.strategyVersion != 2 || c.partnerNulled) return false;
		return c.wave == 6 && c.lane == Lane.WEST && !c.big
			|| c.wave == 7 && c.lane == Lane.SOUTH && !c.big
			|| c.wave == 11 && c.lane == Lane.WEST && c.big
			|| c.wave == 24 && c.big && (c.lane == Lane.WEST || c.lane == Lane.SOUTH);
	}

	private static boolean insta29(Room room)
	{
		return room.strategyVersion == 2 && room.spawns[28] >= 0 && room.spawns[29] >= 0
			&& room.spawns[29] - room.spawns[28] == WaveSchedule.delayAfter(28);
	}

	private static boolean ahead(Room room, int tick)
	{
		return room.crabs.stream().filter(c -> c.hp > 0 && !c.dying).count() <= 6
			&& room.crabs.stream().noneMatch(c -> c.big && c.hp > 0 && !c.dying && !c.nulled
				&& !c.awaitingHit(tick) && !c.claimed(tick) && !v2RangerOwned(room, c)
				&& (c.wave == 4 || c.wave == 8 || c.wave == 19));
	}

	private Decision earlySeventeen(Room room, int tick, Window next, List<Candidate> ordinary)
	{
		if (room.strategyVersion != 2 || room.wave != 17 || room.spawns[17] < 0
			|| tick - room.spawns[17] > 6 || tick < room.ready || !ahead(room, tick)
			|| completed.contains("Early magic 17") || !ordinary.isEmpty()
			|| next != null && tick + Weapon.EYE.cooldown > next.due) return null;
		Crab target = room.crabs.stream().filter(c -> c.wave == 17 && c.big && eligible(room, c, tick)
			&& !opened.contains(c.key) && matchesNext(c, Style.MAGIC, tick)
			&& !room.obstructed.contains(c.key) && c.distance(room.player) <= Weapon.EYE.range
			&& (c.lane == Lane.EAST && c.point.getX() >= 3302 || c.lane == Lane.WEST && c.point.getX() <= 3288
				|| c.lane == Lane.SOUTH && c.point.getY() <= 4240))
			.min(Comparator.comparingInt(c -> c.distance(room.player))).orElse(null);
		return target == null ? null : new Decision(target, Weapon.EYE, room.player, false,
			"Early magic 17", "One convenient lane cast while ahead");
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

	private static boolean eastElevenMelee(Room room, Crab c, int tick)
	{
		if (room.strategyVersion != 2 || room.wave < 11 || room.wave > 12 || room.spawns[11] < 0
			|| c.big || c.style != Style.MELEE) return false;
		if (c.lane == Lane.EAST && c.wave >= 11) return true;
		// East-ten's real children retain SPLIT ownership, including a young pair
		// born just before eleven. Their observed age and local position own this opening.
		return c.lane == Lane.SPLIT && c.born <= tick && tick - c.born <= 6
			&& c.point.getX() >= 3298 && c.point.getY() >= 4245 && c.point.getY() <= 4252;
	}

	private boolean guidanceDeferred(Room room, Crab c, int tick)
	{
		// Jordan never targets the original wave-1 melee, and leaves wave-3 lane melee for expiry.
		if (!c.big && (c.wave == 1 || c.wave == 3) && c.lane != Lane.SPLIT && c.style == Style.MELEE) return true;
		if (room.strategyVersion == 2)
		{
			if (c.big && c.wave == 17 && !opened.contains(c.key)) return true;
			if (c.wave == 11 && c.lane == Lane.SOUTH && c.style == Style.MAGIC && !c.big)
			{
				if (!completed.contains("East barrage 11")) return true;
				if (c.slot == 'E' && room.crabs.stream().anyMatch(west -> west.wave == 11 && west.lane == Lane.SOUTH
					&& west.slot == 'W' && !west.big && eligible(room, west, tick))) return true;
			}
			if (!c.big && c.wave == 7 && c.lane == Lane.EAST && c.style == Style.MELEE
				&& !ahead(room, tick)) return true;
		}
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
		if (room.strategyVersion == 2 && room.wave >= 13 && room.wave < 17
			&& !opened.contains(parent.key) && parent.hp == 16 && tick - parent.born < 35)
			return ahead(room, tick) && parent.style == Style.MELEE && !room.obstructed.contains(parent.key);
		if (room.wave < 15) return false;
		int age = tick - parent.born;
		boolean followup = opened.contains(parent.key) || parent.hp < 16;
		if (room.wave == 18)
		{
			// Preserve an opened survivor through wave 18, subject to the next
			// wave-19 cooldown budget. Only open a missed parent at clear contact.
			return followup || parent.distance(room.player) == 1 && !room.obstructed.contains(parent.key);
		}
		// Keep pursuing a confirmed survivor. If East 15 gets behind, release the
		// parent with enough time for a combat kill before the wave-19 check.
		// Vetted first openings are usually in actual17. In a crowded15/16,
		// spend a practical small attack first, while age35 still leaves three
		// full Scythe request windows before the assigned age48 recovery edge.
		if (!followup && avoidParentBeforeCheck(room, parent, tick)) return false;
		if (followup || age >= 35) return true;
		int fifteen = room.spawns[15];
		if (fifteen < 0) return age >= 29;
		if (room.crabs.stream().anyMatch(crab -> east15Uncovered(crab, fifteen))) return age >= 31;
		if (room.wave >= 17) return true;
		long smalls = room.crabs.stream().filter(c -> !c.big && c.wave >= 12 && c.wave <= 15
			&& c.hp > 0 && !c.dying && c.pendingDamage < c.hp).count();
		if (smalls > 2 && canClearBeforeEast13(room, parent, tick)) return false;
		return true;
	}

	/** An unopened big adds a body at its split. A small can free the same admission. */
	private boolean avoidParentBeforeCheck(Room room, Crab parent, int tick)
	{
		int ready = Math.max(tick, room.ready);
		if (room.wave < 15 || room.wave > 17 || room.spawns[room.wave] < 0 || ready - parent.born >= 34
			|| room.crabs.size() < 10) return false;
		int check = room.spawns[room.wave] + WaveSchedule.delayAfter(room.wave);
		while (check <= tick) check += 4;
		if (check < ready + 6 || check > ready + 12) return false;
		if (projectedAdmissionCount(room, tick, check) < 11) return false;
		for (Crab c : room.crabs)
		{
			if (c.big || c.wave < 12 || !eligible(room, c, tick) || protectedTarget(room, c, tick)
				|| room.obstructed.contains(c.key) || c.style == Style.RANGE && !c.partnerNulled) continue;
			Weapon weapon = c.style == Style.MELEE ? Weapon.SULPHUR : c.style == Style.MAGIC ? Weapon.EYE : Weapon.PIPE;
			if (cleanupStyle(c, tick, ready) != weapon.style.ordinal() || c.distance(room.player) > weapon.range
				|| weapon == Weapon.SULPHUR && !clearMeleeContact(room, c)) continue;
			int flight = weapon == Weapon.EYE ? (c.distance(room.player) >= 3 ? 4 : 3) : weapon == Weapon.PIPE ? 3 : 2;
			if (ready + flight + 2 <= check && ready + Math.max(weapon.cooldown,
				(room.player.distanceTo(east13Contact(room.player, parent.point)) + 1) / 2) <= parent.born + 37)
				return true;
		}
		return false;
	}

	private boolean canClearBeforeEast13(Room room, Crab parent, int tick)
	{
		int ready = Math.max(tick, room.ready);
		for (Crab small : room.crabs)
		{
			if (small.big || small.wave < 12 || small.wave > 15 || !eligible(room, small, tick)
				|| protectedTarget(room, small, tick) || room.obstructed.contains(small.key)) continue;
			Weapon weapon = small.style == Style.MAGIC ? Weapon.EYE : small.style == Style.MELEE ? Weapon.SULPHUR : Weapon.PIPE;
			for (int at = ready; at <= ready + 2 && at + weapon.cooldown <= parent.born + 35; at++)
			{
				int model = NylocasFlickers.at(small.wave, small.lane.ordinal(), small.slot, small.style.ordinal(), tick - small.born);
				int style = model != small.style.ordinal() ? small.style.ordinal()
					: NylocasFlickers.at(small.wave, small.lane.ordinal(), small.slot, small.style.ordinal(), at + 1 - small.born);
				if (style != weapon.style.ordinal()) continue;
				Tile target = small.positionAt(tick, at + 1);
				Tile firing = AttackTiming.attackTile(room.player, target, false, weapon.range);
				int travel = Math.max(0, (room.player.distanceTo(firing) + 1) / 2 - 1);
				if (tick + travel <= at) return true;
			}
		}
		return false;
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
		if (opened.contains(c.key) && assignments(room).stream().anyMatch(a -> a.big && a.matches(c))
			&& (room.wave < 21 || c.wave >= 20 || age < 26)) return true;
		// Post-Dinh recovery: the east wave-22 fighting big, or west melee big,
		// and a south wave-23 survivor after the ranger opening (including a zero hit). Never open generic magic bigs.
		return room.wave >= 23 && room.wave <= 24 && c.wave == 22 && c.style == Style.MELEE
			|| c.wave == 23 && c.lane == Lane.SOUTH && c.style == Style.MELEE && age >= 5
			|| c.wave == 24 && c.lane == Lane.WEST && age >= 7 && (c.style == Style.MAGIC || c.style == Style.MELEE);
	}

	private static Tile cleaveFiringTile(Room room, Crab target, int tick)
	{
		int launch = Math.max(tick, room.ready) + 1;
		Tile primary = room.wave >= 29 ? target.positionAt(tick, launch) : target.point;
		Tile selected = null;
		int bestTravel = Integer.MAX_VALUE;
		for (int[] direction : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
		{
			int dx = direction[0], dy = direction[1];
			Tile firing = tile(primary.getX() - dx, primary.getY() - dy);
			if (firing.getX() < 3290 || firing.getX() > 3301 || firing.getY() < 4243 || firing.getY() > 4254) continue;
			int travel = (room.player.distanceTo(firing) + 1) / 2;
			if (travel == 0 || tick + travel > room.ready || travel >= bestTravel) continue;
			int useful = 0;
			boolean unsafe = false;
			for (Crab other : room.crabs)
			{
				if (other.big || other.hp <= 0 || other.dying || other.nulled || other.awaitingHit(tick)) continue;
				Tile position = room.wave >= 29 ? other.positionAt(tick, launch) : other.point;
				int ox = position.getX() - primary.getX(), oy = position.getY() - primary.getY();
				if (!(ox == 0 && oy == 0 || ox == -dy && oy == dx || ox == dy && oy == -dx)) continue;
				if (room.wave >= 29 ? projectedStyle(other, tick, launch) != Style.MELEE.ordinal() : other.style != Style.MELEE) { unsafe = true; break; }
				if (eligible(room, other, tick) && matchesNext(other, Style.MELEE, tick)) useful++;
			}
			if (unsafe || useful < 2) continue;
			selected = firing;
			bestTravel = travel;
		}
		return selected;
	}

	private static int cluster(Room room, Crab target, int tick)
	{
		if (room.wave >= 5 && room.wave <= 16 || room.wave >= 29)
		{
			int launch = Math.max(tick, room.ready) + 1;
			Tile point = target.positionAt(tick, launch);
			int dx = point.getX() - room.player.getX(), dy = point.getY() - room.player.getY();
			if (Math.abs(dx) + Math.abs(dy) != 1) return 0;
			int matching = 0;
			for (Crab c : room.crabs)
			{
				if (c.big || !eligible(room, c, tick) || room.obstructed.contains(c.key) || launch - c.born >= 49) continue;
				int now = NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), tick - c.born);
				int style = now != c.style.ordinal() ? c.style.ordinal()
					: NylocasFlickers.at(c.wave, c.lane.ordinal(), c.slot, c.style.ordinal(), launch - c.born);
				if (style != Style.MELEE.ordinal()) continue;
				Tile other = c.positionAt(tick, launch);
				int ox = other.getX() - point.getX(), oy = other.getY() - point.getY();
				if (ox == 0 && oy == 0 || ox == -dy && oy == dx || ox == dy && oy == -dx) matching++;
			}
			return matching;
		}
		return (int) room.crabs.stream().filter(c -> !c.big && eligible(room, c, tick) && matchesNext(c, Style.MELEE, tick)
			&& c.distance(room.player) <= 1 && c.point.distanceTo(target.point) <= 1).count();
	}

	private static Decision stage(Weapon weapon, Tile tile, String reason) { return new Decision(null, weapon, tile, false, null, reason); }
	public static Tile tile(int x, int y) { return new Tile(x, y, 0); }
}
