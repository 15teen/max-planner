package com.maxplanner.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain data classes shared by the planner and the panel. */
public final class Model
{
	private Model()
	{
	}

	/** Requirements: skill levels plus quests/unlocks that must be owned. */
	public static final class Req
	{
		public final Map<String, Integer> skills = new LinkedHashMap<>();
		public final List<String> quests = new ArrayList<>();
		public final List<String> unlocks = new ArrayList<>();
		/** skills as parallel index arrays, filled by freeze() */
		int[] sk = new int[0];
		int[] lvl = new int[0];

		void freeze()
		{
			sk = new int[skills.size()];
			lvl = new int[skills.size()];
			int i = 0;
			for (Map.Entry<String, Integer> e : skills.entrySet())
			{
				sk[i] = Xp.idx(e.getKey());
				lvl[i] = e.getValue();
				i++;
			}
		}
	}

	/** Side XP of a method. */
	public static final class Also
	{
		public String skill;
		int sk;
		public Curve xph;
		public boolean bySelf;
	}

	/** An item flowing in or out of a method, per hour. */
	public static final class Flow
	{
		public String item;
		public Curve v;
	}

	/** A training method (data/methods.js row, prepared for one mode). */
	public static final class Method
	{
		public String id, skill, name, note, conf, src, gear;
		int sk;
		public int lo = 1, hi = Xp.MAX_LEVEL;
		public Curve xph = Curve.ZERO, gph = Curve.ZERO;
		public final List<Also> also = new ArrayList<>();
		public final Req req = new Req();
		public double gpRate;
		public final List<Flow> yields = new ArrayList<>();
		public final List<Flow> consumes = new ArrayList<>();
		public final List<String> tags = new ArrayList<>();
		public boolean slayer, yieldsInGph, custom;
		/** Route style: AFK rating and how heavy an hour of it counts (1 = plain hours). */
		public String afkLevel = "Unknown";
		public double effort = 1;
		/** Ironman: XP per hour of gathering this method's supplies yourself (skill -> XP). */
		public final Map<String, Double> gatherXp = new LinkedHashMap<>();
	}

	/** A skilling/combat gear boost. */
	public static final class Boost
	{
		public final List<String> skills = new ArrayList<>();
		public final List<String> methods = new ArrayList<>();
		public String kind = "rate";
		public double mult = 1;
	}

	/** A quest, unlock, gear piece or boss unique, prepared for one mode. */
	public static final class Action
	{
		public String id, kind, name, note, conf, src, tier, slot, linkId, boss, bossName;
		public double hours, gp, mult = 1;
		/** Group Ironman: the part of the hours a helper account can do instead (supplies, tradeable gear). */
		public double supplyH;
		public final Map<String, Double> xp = new LinkedHashMap<>();
		public final Req req = new Req();
		public final List<String> styles = new ArrayList<>();
		public final List<Boost> boosts = new ArrayList<>();
		public boolean slayerOnly, trophy;
	}

	public static final class Item
	{
		public String id, name;
		public double price;
		/** Can't be bought on the GE (made from something else). */
		public boolean untradeable;
	}

	public static final class Goal
	{
		public String id, name;
		public boolean all99, allQuests;
		public final Map<String, Integer> levels = new LinkedHashMap<>();
		public final List<String> force = new ArrayList<>();
	}

	/** Planner settings (same defaults as the website). */
	public static final class Settings
	{
		public double gpRate = 1_500_000;
		public double ironGpRate = 500_000;
		public boolean allowTick = false;
		public boolean allowWildy = false;
		public boolean autoQuests = true;
		/**
		 * Plugin only: the player's own pace per method id (1 = the data's rate). Scales every
		 * per-hour figure of that method (XP, items, gp). Empty = same plans as the website.
		 */
		public Map<String, Double> methodMult = new LinkedHashMap<>();
		/** Group Ironman: helper accounts supporting the main (1-4). */
		public int groupHelpers = 1;
		/** Group Ironman: how much each helper plays, as a share of the main's time. */
		public double helperShare = 1;
		/** Group Ironman, internal: how much cheaper supplies look when ranking methods (null = all helpers). */
		public Double gimRank;
		/** Route style: 0 = fastest; 0.3 / 0.5 = an hour of High-AFK training counts 30% / 50% lighter. */
		public double afkWeight = 0;
		/** Learned skill prices (internal): scales the planner's value of an XP in each skill. */
		public Map<String, Double> priceMult = new LinkedHashMap<>();

		public Settings copy()
		{
			Settings o = new Settings();
			o.gpRate = gpRate;
			o.ironGpRate = ironGpRate;
			o.allowTick = allowTick;
			o.allowWildy = allowWildy;
			o.autoQuests = autoQuests;
			o.methodMult = methodMult;
			o.groupHelpers = groupHelpers;
			o.helperShare = helperShare;
			o.gimRank = gimRank;
			o.afkWeight = afkWeight;
			o.priceMult = priceMult;
			return o;
		}
	}

	/** One line of the finished plan. */
	public static final class Step
	{
		public String kind, id, name, skill, note, conf, src;
		public double hours, goldHours, gph, bonusHours;
		/** Group Ironman: hours of this step's supplies/gear that a helper does, and which job. */
		public double helperHours;
		public String helperTask;
		public final Map<String, Double> gains = new LinkedHashMap<>();
		public final Map<String, Integer> from = new LinkedHashMap<>();
		public final Map<String, Integer> to = new LinkedHashMap<>();
		public final Map<String, Double> used = new LinkedHashMap<>();
		public final Map<String, Double> made = new LinkedHashMap<>();
		/** Items used beyond the stockpile (gathered or bought separately). */
		public final Map<String, Double> shortfall = new LinkedHashMap<>();
		/** What you hold once this step is done: whole items in the stockpile, and coins in the bank. */
		public Map<String, Long> stockAfter = new LinkedHashMap<>();
		public long bankAfter;
		/** gp the step made (positive) or cost (negative); Normal only means real coins. */
		public double netGp;
		public List<String> tags = new ArrayList<>();
		public boolean custom, required;
	}

	public static final class ItemTotal
	{
		public String name;
		public long made, used, sold, left;
	}

	public static final class Plan
	{
		public String mode;
		public double totalHours, training, quests, unlocks, gear, gold;
		/** What the search minimises: effort hours with an AFK preference, else the same as totalHours. */
		public double score;
		/** Training hours by AFK rating: High, Medium, Low, Unknown. */
		public final Map<String, Double> afk = new LinkedHashMap<>();
		public final Map<String, ItemTotal> items = new LinkedHashMap<>();
		public final List<String> gearIds = new ArrayList<>();
		public final Map<String, Double> bySkill = new LinkedHashMap<>();
		public final List<Step> steps = new ArrayList<>();
		public List<String> stuck = new ArrayList<>();
		public final Map<String, Integer> finalLevels = new LinkedHashMap<>();
		public final Map<String, Integer> targets = new LinkedHashMap<>();
		public final List<String> chosen = new ArrayList<>();
		/** Deep search only: training methods left out because the route is faster without them. */
		public final List<String> skipped = new ArrayList<>();
		/** Bird house runs done in the background (plugin option): hours, runs and XP by skill. */
		public double birdhouseHours;
		public long birdhouseRuns;
		/** Herb runs in the daily loop (with bird houses). */
		public long herbRuns;
		public final Map<String, Double> birdhouseXp = new LinkedHashMap<>();
		/** Ironman: XP from gathering supplies yourself (method gatherXp), by skill. */
		public final Map<String, Double> gatherXp = new LinkedHashMap<>();
		public double[] price;
		/** Group Ironman only (null otherwise): what the helpers do. */
		public Group group;
		/** Milestones along the route (first 99, total level, base level), in order. */
		public final List<Milestone> milestones = new ArrayList<>();
		/** Plugin, Group Ironman: the same account played solo as an Ironman (-1 = not worked out). */
		public double soloHours = -1;
	}

	/** Group Ironman: the helpers' work. */
	public static final class Group
	{
		public int helpers;
		public double share, helperHours, supplyHours, mainSupplyHours, saved;
		public final List<Job> jobs = new ArrayList<>();
		public final List<HelperAccount> accounts = new ArrayList<>();
	}

	/** One kind of helper work (e.g. "Bones for Prayer"), summed over the plan. */
	public static final class Job
	{
		public String id, name, detail;
		public List<String> helperSkills = new ArrayList<>();
		public double hours;
		/** Main account hours when this is first needed. */
		public double neededAt;
		public final List<String> forSteps = new ArrayList<>();
		/** Items to hand over (item id -> count), where the data knows them. */
		public final Map<String, Double> items = new LinkedHashMap<>();
		/** XP the helpers get from this gathering (method gatherXp, estimates): skill -> XP. */
		public final Map<String, Double> xp = new LinkedHashMap<>();
	}

	/** One helper account and its share of the jobs. */
	public static final class HelperAccount
	{
		public int n;
		public double hours;
		public final List<JobShare> jobs = new ArrayList<>();
	}

	public static final class JobShare
	{
		public String id, name;
		public double hours;
	}

	/** One row of the gear progression ranking. */
	public static final class Milestone
	{
		public String label;
		public double hours;

		Milestone(String label, double hours)
		{
			this.label = label;
			this.hours = hours;
		}
	}

	public static final class GearRank
	{
		public String id, name, tier, conf, note, src;
		public double cost, gp, saves, net;
		public List<String> helps = new ArrayList<>();
		public boolean owned, inPlan;
	}

	/** "Is X worth it?" result. */
	public static final class Compare
	{
		public String actionId, name, kind;
		public boolean owned, required;
		public double withHours, withoutHours, saves, costHours, gp;
	}

	/** "What if I train X from level A to B?" result (the website's What if tab). */
	public static final class Estimate
	{
		public String id, name, skill;
		public int from, to;
		public double hours, gp, gearMult;
		public final Map<String, Long> xp = new LinkedHashMap<>();
		public final Map<String, ItemTotal> made = new LinkedHashMap<>();
		public final Map<String, ItemTotal> used = new LinkedHashMap<>();
		/** value in coins of the made / used items, by item id */
		public final Map<String, Long> madeValue = new LinkedHashMap<>();
		public final Map<String, Long> usedValue = new LinkedHashMap<>();
	}

	/** A method as shown in pickers. */
	public static final class MethodInfo
	{
		public String id, name, skill;
		public int lo, hi;
	}
}
