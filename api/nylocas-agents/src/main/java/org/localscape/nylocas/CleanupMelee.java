package org.localscape.nylocas;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Assigns the remaining fresh melee children from the two players' visible positions and cooldowns. */
public final class CleanupMelee
{
	private static final int WEST = 3290, SOUTH = 4243, WIDTH = 12;
	private static final int UNREACHABLE = 99;
	private static final int[][] CONTACT_OFFSETS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
	private static final int[][] DISTANCE = distances();

	public final int key, steps;
	public final Tile contact;

	private CleanupMelee(int key, int steps, Tile contact)
	{
		this.key = key;
		this.steps = steps;
		this.contact = contact;
	}

	private static int index(int x, int y)
	{
		if (x < WEST || x >= WEST + WIDTH || y < SOUTH || y >= SOUTH + WIDTH) return -1;
		if ((x <= 3291 || x >= 3300) && (y <= 4244 || y >= 4253)) return -1;
		return (y - SOUTH) * WIDTH + x - WEST;
	}

	private static int[][] distances()
	{
		int size = WIDTH * WIDTH;
		int[][] result = new int[size][size];
		for (int start = 0; start < size; start++)
		{
			int[] length = result[start];
			Arrays.fill(length, UNREACHABLE);
			if (index(WEST + start % WIDTH, SOUTH + start / WIDTH) < 0) continue;
			ArrayDeque<Integer> pending = new ArrayDeque<>();
			pending.add(start);
			length[start] = 0;
			while (!pending.isEmpty())
			{
				int current = pending.remove();
				int x = WEST + current % WIDTH, y = SOUTH + current / WIDTH;
				for (int dx = -1; dx <= 1; dx++)
				{
					for (int dy = -1; dy <= 1; dy++)
					{
						int next = index(x + dx, y + dy);
						if (next < 0 || length[next] != UNREACHABLE) continue;
						if (dx != 0 && dy != 0 && (index(x + dx, y) < 0 || index(x, y + dy) < 0)) continue;
						length[next] = length[current] + 1;
						pending.add(next);
					}
				}
			}
		}
		return result;
	}

	private static CleanupMelee contact(Tile from, RoomProjection.Crab crab)
	{
		int origin = index(from.getX(), from.getY());
		if (origin < 0) return null;
		CleanupMelee best = null;
		for (int[] offset : CONTACT_OFFSETS)
		{
			int x = crab.x + offset[0], y = crab.y + offset[1];
			int end = index(x, y);
			if (end < 0) continue;
			int steps = DISTANCE[origin][end];
			if (steps < UNREACHABLE && (best == null || steps < best.steps))
				best = new CleanupMelee(crab.key, steps, new Tile(x, y, from.getPlane()));
		}
		return best;
	}

	private int attackDelay(int cooldown)
	{
		// The final two running steps can happen on the attacking interaction.
		return Math.max(cooldown, (steps + 1) / 2 - 1);
	}

	public static CleanupMelee choose(RoomPlanner<?> room)
	{
		if (room.wave != 31 || room.spawns[29] < 0 || room.partner == null) return null;
		boolean ranger = room.role == RoomPlanner.Role.RANGER;
		Tile rangePosition = ranger ? room.player : room.partner;
		Tile magePosition = ranger ? room.partner : room.player;
		int rangeDelay = Math.max(0, (ranger ? room.ready : room.partnerReady) - room.now);
		int mageDelay = Math.max(0, (ranger ? room.partnerReady : room.ready) - room.now);

		List<RoomProjection.Crab> work = new ArrayList<>();
		for (RoomProjection.Crab crab : room.crabs)
		{
			if (crab.big) return null;
			if (!WaveSchedule.freshForCleanup(room.spawns[29], crab.wave, crab.born) || crab.hp <= crab.pending) continue;
			int age = room.now - crab.born;
			if (crab.lane != 3 || crab.style != 0 || crab.ownNull || crab.partnerNull || crab.unknownFlight
				|| age < 2 || age >= 46) return null;
			work.add(crab);
		}
		if (work.size() < 2 || work.size() > 5) return null;
		work.sort(Comparator.comparingInt(crab -> crab.key));

		int bestScore = Integer.MAX_VALUE;
		CleanupMelee chosen = null;
		for (RoomProjection.Crab rangeTarget : work)
		{
			CleanupMelee range = contact(rangePosition, rangeTarget);
			if (range == null) continue;
			int rangeAt = range.attackDelay(rangeDelay);
			for (RoomProjection.Crab mageTarget : work)
			{
				if (rangeTarget == mageTarget) continue;
				CleanupMelee mage = contact(magePosition, mageTarget);
				if (mage == null) continue;
				int mageAt = mage.attackDelay(mageDelay);
				int score = 100 * Math.max(rangeAt, mageAt) + 16 * (rangeAt + mageAt) + range.steps + mage.steps;
				if (score < bestScore)
				{
					bestScore = score;
					chosen = ranger ? range : mage;
				}
			}
		}
		return chosen;
	}
}
