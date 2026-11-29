package org.localscape.nylocas;

/** Short approach estimates; adapters remain responsible for collision and line of sight. */
public final class AttackTiming
{
	private AttackTiming() { }

	public static Tile position(Tile point, int lane, int age, int ticks)
	{
		int steps = Math.max(0, Math.min(ticks, 9 - age));
		return lane == 0 ? point.dx(steps) : lane == 2 ? point.dx(-steps) : lane == 1 ? point.dy(steps) : point;
	}

	/** Use the last visible step once a nylo has left its straight entrance lane. */
	public static Tile position(Tile point, Tile previous, int lane, int age, int ticks, boolean big)
	{
		if (lane != 3 && age < 9) return position(point, lane, age, ticks);
		if (ticks <= 0 || previous == null || point.equals(previous) || point.distanceTo(previous) != 1) return point;
		int dx = point.getX() - previous.getX(), dy = point.getY() - previous.getY();
		for (int i = 0; i < Math.min(ticks, big ? 1 : 2); i++)
		{
			Tile next = point.dx(dx).dy(dy);
			int x = next.getX(), y = next.getY(), extra = big ? 1 : 0;
			if (x < 3289 || x + extra > 3302 || y < 4242 || y + extra > 4255) break;
			boolean pillarX = x <= 3291 && x + extra >= 3290 || x <= 3301 && x + extra >= 3300;
			boolean pillarY = y <= 4244 && y + extra >= 4243 || y <= 4254 && y + extra >= 4253;
			if (pillarX && pillarY) break;
			point = next;
		}
		return point;
	}

	/** Assign two equally fresh children seen by both players. Minimize the longer
	 * approach first, then total travel. A physical southwest tie goes to the ranger. */
	public static Tile pairedChild(boolean ranger, Tile rangePlayer, Tile magePlayer,
		Tile first, Tile second, boolean melee)
	{
		Tile southwest = first.getX() < second.getX() ? first : second;
		Tile northeast = southwest == first ? second : first;
		int rw = splitTravel(rangePlayer, southwest, melee), re = splitTravel(rangePlayer, northeast, melee);
		int mw = splitTravel(magePlayer, southwest, melee), me = splitTravel(magePlayer, northeast, melee);
		int limit = melee ? 2 : 8;
		int west = rw <= limit && me <= limit ? 16 * Math.max(rw, me) + rw + me : Integer.MAX_VALUE;
		int east = re <= limit && mw <= limit ? 16 * Math.max(re, mw) + re + mw : Integer.MAX_VALUE;
		if (west == Integer.MAX_VALUE && east == Integer.MAX_VALUE) return null;
		return ranger == (west <= east) ? southwest : northeast;
	}

	private static int splitTravel(Tile from, Tile child, boolean melee)
	{
		int dx = Math.abs(from.getX() - child.getX()), dy = Math.abs(from.getY() - child.getY());
		if (!melee) return Math.max(dx, dy);
		if (dx == dy) return dx == 0 ? 1 : dx;
		return Math.max(dx, dy) - 1;
	}

	public static final class LethalImpact
	{
		public final int delay;
		public final boolean anotherPositiveSplat;

		private LethalImpact(int delay, boolean anotherPositiveSplat)
		{
			this.delay = delay;
			this.anotherPositiveSplat = anotherPositiveSplat;
		}
	}

	public static int removalDelay(boolean big, boolean moving, boolean extraPositiveSplat)
	{
		if (big) return moving && !extraPositiveSplat ? 7 : 6;
		return extraPositiveSplat ? 1 : 2;
	}

	/** First known lethal bucket and whether it contains another positive splat after the lethal one. */
	public static LethalImpact lethalImpact(int hp, int[] totals, int[] lastPositive)
	{
		if (hp <= 0 || totals == null) return null;
		int damage = 0;
		for (int delay = 1; delay < totals.length; delay++)
		{
			damage += totals[delay];
			if (damage < hp) continue;
			int last = lastPositive == null || delay >= lastPositive.length ? 0 : lastPositive[delay];
			return new LethalImpact(delay, last > 0 && damage - last >= hp);
		}
		return null;
	}

	public static Tile attackTile(Tile from, Tile target, boolean big, int range)
	{
		int size = big ? 2 : 1;
		int x = Math.max(target.getX() - range, Math.min(from.getX(), target.getX() + size - 1 + range));
		int y = Math.max(target.getY() - range, Math.min(from.getY(), target.getY() + size - 1 + range));
		return new Tile(Math.max(3290, Math.min(3301, x)), Math.max(4243, Math.min(4254, y)), from.getPlane());
	}

	public static int distance(Tile from, Tile target, boolean big)
	{
		int size = big ? 2 : 1;
		return Math.max(Math.max(target.getX() - from.getX(), from.getX() - target.getX() - size + 1),
			Math.max(target.getY() - from.getY(), from.getY() - target.getY() - size + 1));
	}
}
