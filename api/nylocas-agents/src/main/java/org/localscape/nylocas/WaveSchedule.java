package org.localscape.nylocas;

/** Public normal-mode wave script in physical west, south and east lane slots. */
public final class WaveSchedule
{
	// Two slots per lane: west S/N, south W/E, east S/N. Capitals are bigs.
	// m = melee, r = ranged, a = magic. The native wave fixture checks this table.
	private static final String[] LANES = {
		"......", "r..a.m", ".am.r.", "m..r.a", ".rA.m.", "R..m.a", ".ar.M.", "..Ra.m",
		"A.m.r.", "Rm...a", "rrrrRr", "A.aaaa", "mmM.mm", "armrM.", "maraR.", "rmA.ra",
		".rm.a.", "A.A.A.", "R.R.R.", "A.A.A.", "M.A.M.", "aammrr", "M.arA.", "raR.A.",
		"R.A.M.", "M.R.A.", "A.M.A.", "A.M.A.", "rmamra", "rmM.ra", "R.amA.", "rmamra"
	};
	private static final int[] DELAYS = {4, 4, 4, 4, 4, 16, 4, 12, 4, 12, 8, 8, 8, 8, 8, 8,
		4, 12, 8, 12, 16, 8, 12, 8, 8, 8, 4, 8, 4, 4, 4, 0};

	private WaveSchedule() {}

	public static int delayAfter(int wave) { return DELAYS[wave]; }

	/** A split born after wave 29 arrived stays eligible, even while the counter still reads 29. */
	public static boolean freshForCleanup(int wave29Spawn, int birthWave, int born)
	{
		return wave29Spawn >= 0 ? born > wave29Spawn : birthWave > 29;
	}

	static int nextCheck(int wave, int spawn, int now)
	{
		if (wave >= 31 || spawn < 0) return Integer.MAX_VALUE;
		int first = spawn + delayAfter(wave);
		return first > now ? first : first + ((now - first) / 4 + 1) * 4;
	}

	static char spawn(int wave, int slot) { return LANES[wave].charAt(slot); }

	static int style(char spawn)
	{
		switch (Character.toLowerCase(spawn))
		{
			case 'm': return 0;
			case 'r': return 1;
			case 'a': return 2;
			default: throw new IllegalArgumentException("Empty wave slot");
		}
	}

	static char slot(int wave, int index)
	{
		// The wave-9 west melee small shares the southern physical anchor with the big.
		if (wave == 9 && index == 1) return 'S';
		if (index / 2 == 1) return index == 2 ? 'W' : 'E';
		return index % 2 == 0 ? 'S' : 'N';
	}
}
