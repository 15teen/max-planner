package com.maxplanner.engine;

import java.util.HashMap;
import java.util.Map;

/** OSRS experience table and skill list (same as the website's js/xp.js). */
public final class Xp
{
	/** Hiscores order (minus Overall). Sailing is the 24th skill. */
	public static final String[] SKILLS = {
		"Attack", "Defence", "Strength", "Hitpoints", "Ranged", "Prayer", "Magic",
		"Cooking", "Woodcutting", "Fletching", "Fishing", "Firemaking", "Crafting",
		"Smithing", "Mining", "Herblore", "Agility", "Thieving", "Slayer", "Farming",
		"Runecraft", "Hunter", "Construction", "Sailing",
	};
	public static final int N = SKILLS.length;
	public static final int MAX_LEVEL = 99;
	private static final long[] TABLE = new long[128];
	private static final Map<String, Integer> INDEX = new HashMap<>();

	static
	{
		long points = 0;
		for (int l = 1; l < 127; l++)
		{
			points += (long) Math.floor(l + 300 * Math.pow(2, l / 7.0));
			TABLE[l + 1] = points / 4;
		}
		for (int i = 0; i < N; i++)
		{
			INDEX.put(SKILLS[i], i);
		}
	}

	private Xp()
	{
	}

	/** Index of a skill name, or -1. */
	public static int idx(String skill)
	{
		Integer i = INDEX.get(skill);
		return i == null ? -1 : i;
	}

	public static double xpForLevel(double level)
	{
		int l = (int) Math.max(1, Math.min(127, Math.floor(level)));
		return TABLE[l];
	}

	/** Real level (capped at 99) for an XP total. */
	public static int levelForXp(double xp)
	{
		int lo = 1;
		int hi = MAX_LEVEL;
		while (lo < hi)
		{
			int mid = (lo + hi + 1) >> 1;
			if (TABLE[mid] <= xp)
			{
				lo = mid;
			}
			else
			{
				hi = mid - 1;
			}
		}
		return lo;
	}

	public static double[] freshXp()
	{
		double[] xp = new double[N];
		for (int i = 0; i < N; i++)
		{
			xp[i] = xpForLevel(SKILLS[i].equals("Hitpoints") ? 10 : 1);
		}
		return xp;
	}
}
