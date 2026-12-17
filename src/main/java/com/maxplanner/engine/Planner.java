package com.maxplanner.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.maxplanner.engine.Model.Action;
import com.maxplanner.engine.Model.Also;
import com.maxplanner.engine.Model.Boost;
import com.maxplanner.engine.Model.Flow;
import com.maxplanner.engine.Model.Item;
import com.maxplanner.engine.Model.Method;
import com.maxplanner.engine.Model.Settings;
import com.maxplanner.engine.Model.Step;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

import static com.maxplanner.engine.PlannerData.bool;
import static com.maxplanner.engine.PlannerData.has;
import static com.maxplanner.engine.PlannerData.num;
import static com.maxplanner.engine.PlannerData.numMap;
import static com.maxplanner.engine.PlannerData.str;
import static com.maxplanner.engine.PlannerData.strings;

/**
 * Java port of the website's js/planner.js: a greedy simulation with hill-climbing over
 * quests/unlocks/gear. Keep the two in step: the parity test compares hours with the website.
 *
 * Every skill gets a PRICE = average hours per XP over its remaining journey with the best method.
 * A method's VALUE = sum(rate * price) / cost multiplier, so side XP counts. The simulator keeps
 * picking the highest-value method, runs it to the next breakpoint level, and repeats.
 */
public final class Planner
{
	static final double GATE_BOOST = 1.5;
	static final double FALLBACK_RATE = 4000;
	static final double MIN_IMPROVEMENT = 0.05;
	static final double GE_TAX = 0.98;
	/** Group Ironman: helpers get gear that takes up to this many hours (not the long raid grinds). */
	static final double HELPER_GEAR_MAX = 100;
	static final String[] BOX = {"rate", "xp", "yield", "cost"};

	private Planner()
	{
	}

	/** Everything planRoute needs. Same names as the website's planRoute options. */
	public static final class Options
	{
		public PlannerData data;
		public String mode = "normal";
		/** XP per skill in Xp.SKILLS order */
		public double[] xp;
		public Collection<String> doneIds = new ArrayList<>();
		public Settings settings = new Settings();
		public List<JsonObject> customMethods = new ArrayList<>();
		public Collection<String> disabledIds = new ArrayList<>();
		public List<String> forceIds = new ArrayList<>();
		public List<String> banIds = new ArrayList<>();
		public List<String> goals = new ArrayList<>(Collections.singletonList("max"));
		public int maxPasses = 8;
		/**
		 * Plugin only: after the normal search, also try forcing each of the most promising quests
		 * or unlocks and re-optimising around it. Finds better routes the hill-climb misses; slower.
		 */
		public boolean deepSearch = false;
		/** Website "refine" step (and deep search): re-plan around each long quest chain. */
		public boolean chainSearch = false;
		/** Plugin only: items already owned (planner item id -> count), used before gathering more. */
		public Map<String, Double> startStock = new LinkedHashMap<>();
		/**
		 * Plugin only: do a bird house run (4 houses on Fossil Island) about once an hour while
		 * training anything else, once Bone Voyage is done. Adds Hunter and Crafting XP for about
		 * 80 seconds per run.
		 */
		public boolean birdhouses = false;
		/** With bird houses: get Fossil Island early and leave Hunter for last (tried both ways). */
		boolean birdhouseOrder = true;
		/** Extra starting plans for the hill-climb (ids of actions); the best result wins. */
		public List<Set<String>> seedPlans = new ArrayList<>();
		/** Plugin only: coins already owned (Normal mode pays costs from these first). */
		public double startGp = 0;
		/** Plugin only: level targets for the "custom" goal, in Xp.SKILLS order (null = none). */
		public int[] customTargets;
		/** Optional: return true to stop early (the plan so far is returned). */
		public BooleanSupplier cancelled;
		/** Group Ironman, internal: plan with settings, but report the route as scored with these. */
		Settings scoreSettings;

		public Options copy()
		{
			Options o = new Options();
			o.data = data;
			o.mode = mode;
			o.xp = xp == null ? null : xp.clone();
			o.doneIds = new ArrayList<>(doneIds);
			o.settings = settings;
			o.customMethods = customMethods;
			o.disabledIds = disabledIds;
			o.forceIds = new ArrayList<>(forceIds);
			o.banIds = new ArrayList<>(banIds);
			o.goals = goals;
			o.maxPasses = maxPasses;
			o.deepSearch = deepSearch;
			o.chainSearch = chainSearch;
			o.startStock = startStock;
			o.startGp = startGp;
			o.birdhouses = birdhouses;
			o.birdhouseOrder = birdhouseOrder;
			o.seedPlans = new ArrayList<>(seedPlans);
			o.customTargets = customTargets;
			o.cancelled = cancelled;
			o.scoreSettings = scoreSettings;
			return o;
		}
	}

	// ---------------------------------------------------------------- context

	static final class Consumer
	{
		Method m;
		@SuppressWarnings("unchecked")
		Map<String, Double>[] cum = new Map[Xp.MAX_LEVEL + 1];
	}

	/** Planner state for one mode + settings (the website's buildContext result). */
	public static final class Ctx
	{
		String mode;
		Settings s;
		final List<Method> methods = new ArrayList<>();
		final List<Action> actions = new ArrayList<>();
		final Map<String, Action> actionById = new HashMap<>();
		final List<Action> gear = new ArrayList<>();
		final Map<String, Item> items = new HashMap<>();
		int[][] breakpoints = new int[Xp.N][];
		final int[] target = new int[Xp.N];
		double rate;
		@SuppressWarnings("unchecked")
		final List<Method>[] bySkill = new List[Xp.N];
		final double[] alsoMax = new double[Xp.N];
		List<Consumer> consumers;
		Map<String, Double> startStock = new HashMap<>();
		double startGp;
		boolean birdhouses;
		/** Actions whose skill requirements are trained before anything else (bird house access). */
		Set<String> early = new HashSet<>();
		/** Group Ironman (null otherwise): helpers and their jobs. */
		Gim gim;
		final List<GroupTask> groupTasks = new ArrayList<>();

		boolean iron()
		{
			return "iron".equals(mode);
		}

		double price(String item)
		{
			Item it = items.get(item);
			return it == null ? 0 : it.price;
		}

		public Action action(String id)
		{
			return actionById.get(id);
		}

		public List<Method> methods()
		{
			return methods;
		}

		public List<Action> actions()
		{
			return actions;
		}
	}

	/** Group Ironman: plan the main as an Ironman whose supply gathering is shared with helpers. */
	static final class Gim
	{
		int helpers;
		double share;
	}

	static final class GroupTask
	{
		String id, name, detail;
		List<String> skills, helperSkills;
		java.util.regex.Pattern re;
	}

	public static Gim groupOf(String mode, Settings s)
	{
		if (!"gim".equals(mode))
		{
			return null;
		}
		Gim g = new Gim();
		g.helpers = Math.max(1, Math.min(4, s.groupHelpers));
		double sh = Double.isFinite(s.helperShare) ? s.helperShare : 1;
		g.share = Math.max(0.1, Math.min(1, sh));
		return g;
	}

	static double gimRank(Gim g, Settings s)
	{
		return s.gimRank != null ? s.gimRank : 1 + g.helpers * g.share;
	}

	static boolean allowed(JsonObject m, String mode, Settings s)
	{
		if (has(m, "modes") && !strings(m, "modes").contains(mode))
		{
			return false;
		}
		if ("iron".equals(mode) && has(m, "ironOk") && !m.get("ironOk").getAsBoolean())
		{
			return false;
		}
		List<String> tags = strings(m, "tags");
		if (!s.allowTick && tags.contains("tick"))
		{
			return false;
		}
		return s.allowWildy || !tags.contains("wildy");
	}

	/** A player-made method made safe (bad input never crashes the planner). Null if unusable. */
	public static JsonObject sanitizeCustom(JsonObject c, int i)
	{
		if (c == null || !has(c, "skill") || Xp.idx(str(c, "skill")) < 0)
		{
			return null;
		}
		String skill = str(c, "skill");
		int lo = Math.min(98, lvl(c, "lo", 1));
		int hi = Math.max(lo + 1, lvl(c, "hi", 99));
		double xph = Math.max(0, safeNum(c, "xph", 0));
		if (!(xph > 0))
		{
			return null;
		}
		JsonObject out = new JsonObject();
		String id = str(c, "id");
		out.addProperty("id", id != null && id.matches("^custom_[\\w-]{1,40}$") ? id : "custom_" + i);
		out.addProperty("skill", skill);
		String name = has(c, "name") ? str(c, "name") : "Custom method";
		out.addProperty("name", name.length() > 80 ? name.substring(0, 80) : name);
		out.addProperty("lo", lo);
		out.addProperty("hi", hi);
		out.addProperty("xph", xph);
		JsonObject also = new JsonObject();
		for (Map.Entry<String, Double> e : numMap(c, "also").entrySet())
		{
			if (Xp.idx(e.getKey()) >= 0 && !e.getKey().equals(skill) && e.getValue() > 0)
			{
				also.addProperty(e.getKey(), e.getValue());
			}
		}
		out.add("also", also);
		JsonObject req = new JsonObject();
		JsonObject skills = new JsonObject();
		if (has(c, "req") && c.get("req").isJsonObject())
		{
			for (Map.Entry<String, Double> e : numMap(c.getAsJsonObject("req"), "skills").entrySet())
			{
				if (Xp.idx(e.getKey()) >= 0 && e.getValue() > 1)
				{
					skills.addProperty(e.getKey(), (int) Math.max(1, Math.min(99, Math.round(e.getValue()))));
				}
			}
		}
		req.add("skills", skills);
		out.add("req", req);
		out.addProperty("gph", safeNum(c, "gph", 0));
		out.addProperty("ironOk", !has(c, "ironOk") || c.get("ironOk").getAsBoolean());
		out.addProperty("custom", true);
		out.addProperty("conf", "custom");
		out.addProperty("note", "Your own method.");
		return out;
	}

	private static double safeNum(JsonObject o, String k, double d)
	{
		try
		{
			double v = has(o, k) ? o.get(k).getAsDouble() : d;
			return Double.isFinite(v) ? v : d;
		}
		catch (RuntimeException e)
		{
			return d;
		}
	}

	private static int lvl(JsonObject o, String k, int d)
	{
		return (int) Math.max(1, Math.min(99, Math.round(safeNum(o, k, d))));
	}

	static final Map<String, Double> AFK_SCORE = new HashMap<>();
	static
	{
		AFK_SCORE.put("High", 1.0);
		AFK_SCORE.put("Medium", 0.5);
		AFK_SCORE.put("Low", 0.0);
	}

	/** How AFK a method is: its own rating (your methods), else data/afk.js. Same as the website. */
	static String afkLevel(JsonObject m, PlannerData data)
	{
		if (has(m, "afk") && m.get("afk").isJsonObject())
		{
			String l = str(m.getAsJsonObject("afk"), "level");
			if (AFK_SCORE.containsKey(l))
			{
				return l;
			}
		}
		return data.afkFor(str(m, "id"))[0];
	}

	static Method prepMethod(JsonObject m, String mode, Settings s)
	{
		boolean iron = "iron".equals(mode);
		Method x = new Method();
		x.id = str(m, "id");
		x.skill = str(m, "skill");
		x.sk = Xp.idx(x.skill);
		x.name = str(m, "name");
		x.note = str(m, "note");
		x.conf = str(m, "conf");
		x.src = str(m, "src");
		x.gear = str(m, "gear");
		x.lo = has(m, "lo") ? m.get("lo").getAsInt() : 1;
		x.hi = has(m, "hi") ? m.get("hi").getAsInt() : Xp.MAX_LEVEL;
		x.xph = Curve.of(m.get("xph"));
		Curve gph = Curve.of(m.get("gph"));
		if (iron)
		{
			gph = m.has("ironGph") ? Curve.of(m.get("ironGph")) : gph.capAtZero();
		}
		x.gph = gph;
		if (has(m, "gatherXp") && m.get("gatherXp").isJsonObject())
		{
			for (Map.Entry<String, JsonElement> e : m.getAsJsonObject("gatherXp").entrySet())
			{
				x.gatherXp.put(e.getKey(), e.getValue().getAsDouble());
			}
		}
		if (has(m, "also"))
		{
			for (Map.Entry<String, JsonElement> e : m.getAsJsonObject("also").entrySet())
			{
				Also a = new Also();
				a.skill = e.getKey();
				a.sk = Xp.idx(a.skill);
				if (a.sk < 0)
				{
					continue;
				}
				JsonElement v = e.getValue();
				if (v.isJsonObject())
				{
					a.xph = Curve.of(v.getAsJsonObject().get("xph"));
					a.bySelf = "self".equals(str(v.getAsJsonObject(), "by"));
				}
				else
				{
					a.xph = Curve.of(v);
				}
				x.also.add(a);
			}
		}
		if (has(m, "req"))
		{
			JsonObject r = m.getAsJsonObject("req");
			for (Map.Entry<String, Double> e : numMap(r, "skills").entrySet())
			{
				x.req.skills.put(e.getKey(), (int) Math.round(e.getValue()));
			}
			x.req.quests.addAll(strings(r, "quests"));
			x.req.unlocks.addAll(strings(r, "unlocks"));
		}
		x.req.freeze();
		x.gpRate = iron ? s.ironGpRate : s.gpRate;
		x.yields.addAll(flows(m, "yields"));
		x.consumes.addAll(flows(m, "consumes"));
		x.tags.addAll(strings(m, "tags"));
		x.slayer = bool(m, "slayer");
		x.yieldsInGph = bool(m, "yieldsInGph");
		x.custom = bool(m, "custom");
		return x;
	}

	private static List<Flow> flows(JsonObject m, String k)
	{
		List<Flow> out = new ArrayList<>();
		if (has(m, k))
		{
			for (Map.Entry<String, JsonElement> e : m.getAsJsonObject(k).entrySet())
			{
				Flow f = new Flow();
				f.item = e.getKey();
				f.v = Curve.of(e.getValue());
				out.add(f);
			}
		}
		return out;
	}

	static Action prepAction(JsonObject a, String kind, String mode, Settings s)
	{
		boolean iron = "iron".equals(mode);
		double rate = iron ? s.ironGpRate : s.gpRate;
		Action x = new Action();
		x.id = str(a, "id");
		x.kind = kind;
		x.name = str(a, "name");
		x.note = str(a, "note");
		x.conf = str(a, "conf");
		x.src = str(a, "src");
		x.tier = str(a, "tier");
		x.slot = str(a, "slot");
		x.linkId = str(a, "linkId");
		x.boss = str(a, "boss");
		x.bossName = str(a, "bossName");
		double hours = num(a, "hours", 0);
		double gp = 0;
		if ("gear".equals(kind))
		{
			hours = iron ? num(a, "ironHours", 1) : num(a, "hours", 0.1);
		}
		double supplyH = 0;
		if (iron)
		{
			if (!has(a, "ironHours") && !"gear".equals(kind))
			{
				supplyH = num(a, "gp", 0) / rate;
			}
			hours = has(a, "ironHours") ? a.get("ironHours").getAsDouble() : hours + num(a, "gp", 0) / rate;
			// Group Ironman: tradeable gear (it has a price) can be got by a helper and handed over
			if ("gear".equals(kind) && num(a, "gp", 0) > 0 && hours <= HELPER_GEAR_MAX)
			{
				supplyH = Math.max(0, hours - num(a, "hours", 0.1));
			}
		}
		else
		{
			gp = num(a, "gp", 0);
		}
		x.hours = hours;
		x.supplyH = supplyH;
		x.gp = gp;
		for (Map.Entry<String, Double> e : numMap(a, "reqSkills").entrySet())
		{
			x.req.skills.put(e.getKey(), (int) Math.round(e.getValue()));
		}
		if (iron)
		{
			for (Map.Entry<String, Double> e : numMap(a, "ironReqSkills").entrySet())
			{
				x.req.skills.merge(e.getKey(), (int) Math.round(e.getValue()), Math::max);
			}
		}
		x.req.quests.addAll(strings(a, "reqQuests"));
		x.req.unlocks.addAll(strings(a, "reqUnlocks"));
		x.req.freeze();
		x.xp.putAll(iron && has(a, "ironXp") ? numMap(a, "ironXp") : numMap(a, "xp"));
		x.styles.addAll(strings(a, "styles"));
		x.mult = has(a, "mult") && a.get("mult").getAsDouble() != 0 ? a.get("mult").getAsDouble() : 1;
		x.slayerOnly = bool(a, "slayerOnly");
		x.trophy = bool(a, "trophy");
		if (has(a, "boosts"))
		{
			for (JsonElement e : a.getAsJsonArray("boosts"))
			{
				JsonObject o = e.getAsJsonObject();
				Boost b = new Boost();
				b.skills.addAll(strings(o, "skills"));
				b.methods.addAll(strings(o, "methods"));
				b.kind = has(o, "kind") ? str(o, "kind") : "rate";
				b.mult = num(o, "mult", 1);
				x.boosts.add(b);
			}
		}
		return x;
	}

	public static Ctx buildContext(PlannerData data, String mode, Settings s, List<JsonObject> customMethods,
		Collection<String> disabledIds, int[] targets, Collection<String> uniqueIds)
	{
		Ctx ctx = new Ctx();
		Gim gim = groupOf(mode, s);
		if (gim != null)
		{
			mode = "iron";
			ctx.gim = gim;
			for (JsonObject t : data.groupTasks)
			{
				GroupTask g = new GroupTask();
				g.id = str(t, "id");
				g.name = str(t, "name");
				g.detail = str(t, "detail");
				g.skills = strings(t, "skills");
				g.helperSkills = strings(t, "helperSkills");
				g.re = java.util.regex.Pattern.compile(str(t, "match"));
				ctx.groupTasks.add(g);
			}
		}
		ctx.mode = mode;
		ctx.s = s;
		boolean iron = "iron".equals(mode);
		Set<String> off = new HashSet<>(disabledIds == null ? Collections.emptyList() : disabledIds);
		Set<String> wantU = new HashSet<>(uniqueIds == null ? Collections.emptyList() : uniqueIds);
		List<JsonObject> all = new ArrayList<>(data.methods);
		double afkW = Math.max(0, Math.min(0.8, Double.isFinite(s.afkWeight) ? s.afkWeight : 0));
		if (customMethods != null)
		{
			for (int i = 0; i < customMethods.size(); i++)
			{
				JsonObject c = sanitizeCustom(customMethods.get(i), i);
				if (c != null)
				{
					all.add(c);
				}
			}
		}
		for (JsonObject m : all)
		{
			if (!off.contains(str(m, "id")) && allowed(m, mode, s))
			{
				Method pm = prepMethod(m, mode, s);
				if (gim != null)
				{
					pm.gpRate = s.ironGpRate * gimRank(gim, s);
				}
				Double k = s.methodMult == null ? null : s.methodMult.get(pm.id);
				if (k != null && k > 0 && k != 1)
				{
					scaleMethod(pm, k);
				}
				pm.afkLevel = afkLevel(m, data);
				pm.effort = 1 - afkW * AFK_SCORE.getOrDefault(pm.afkLevel, 0.5);
				ctx.methods.add(pm);
			}
		}
		for (JsonObject q : data.quests)
		{
			ctx.actions.add(prepAction(q, "quest", mode, s));
		}
		for (JsonObject u : data.unlocks)
		{
			if (!(iron && has(u, "ironOk") && !u.get("ironOk").getAsBoolean()))
			{
				ctx.actions.add(prepAction(u, "unlock", mode, s));
			}
		}
		for (JsonObject g : data.gear)
		{
			ctx.actions.add(prepAction(g, "gear", mode, s));
		}
		for (JsonObject u : data.uniques)
		{
			if (wantU.contains(str(u, "id")))
			{
				ctx.actions.add(prepAction(u, "gear", mode, s));
			}
		}
		for (Item it : data.items)
		{
			ctx.items.put(it.id, it);
		}
		for (Action a : ctx.actions)
		{
			if ("gear".equals(a.kind))
			{
				ctx.gear.add(a);
			}
			ctx.actionById.put(a.id, a);
		}

		List<TreeSet<Integer>> bp = new ArrayList<>();
		for (int i = 0; i < Xp.N; i++)
		{
			TreeSet<Integer> t = new TreeSet<>();
			t.add(99);
			for (int l = 5; l < 99; l += 5)
			{
				t.add(l);
			}
			bp.add(t);
		}
		for (Method m : ctx.methods)
		{
			if (m.sk >= 0)
			{
				if (m.lo > 1)
				{
					bp.get(m.sk).add(m.lo);
				}
				if (m.hi < 99)
				{
					bp.get(m.sk).add(m.hi);
				}
			}
			addReqBp(bp, m.req);
		}
		for (Action a : ctx.actions)
		{
			addReqBp(bp, a.req);
		}
		for (int i = 0; i < Xp.N; i++)
		{
			int t = targets == null ? Xp.MAX_LEVEL : targets[i];
			ctx.target[i] = Math.max(1, Math.min(Xp.MAX_LEVEL, t));
			if (ctx.target[i] > 1)
			{
				bp.get(i).add(ctx.target[i]);
			}
			ctx.breakpoints[i] = bp.get(i).stream().filter(l -> l >= 2).mapToInt(Integer::intValue).toArray();
		}
		ctx.rate = iron ? s.ironGpRate : s.gpRate;

		for (Method m : ctx.methods)
		{
			if (m.sk < 0)
			{
				continue;
			}
			if (ctx.bySkill[m.sk] == null)
			{
				ctx.bySkill[m.sk] = new ArrayList<>();
			}
			ctx.bySkill[m.sk].add(m);
		}
		for (Method m : ctx.methods)
		{
			for (Also a : m.also)
			{
				ctx.alsoMax[a.sk] = Math.max(ctx.alsoMax[a.sk], a.xph.peak());
			}
		}
		return ctx;
	}

	/** The player's own pace: every per-hour figure of the method times k. */
	static void scaleMethod(Method m, double k)
	{
		m.xph = m.xph.scale(k);
		m.gph = m.gph.scale(k);
		for (Also a : m.also)
		{
			a.xph = a.xph.scale(k);
		}
		for (Flow f : m.yields)
		{
			f.v = f.v.scale(k);
		}
		for (Flow f : m.consumes)
		{
			f.v = f.v.scale(k);
		}
	}

	private static void addReqBp(List<TreeSet<Integer>> bp, Model.Req req)
	{
		for (int i = 0; i < req.sk.length; i++)
		{
			if (req.sk[i] >= 0)
			{
				bp.get(req.sk[i]).add(req.lvl[i]);
			}
		}
	}

	static int nextBreakpoint(int[] list, int level)
	{
		for (int l : list)
		{
			if (l > level)
			{
				return l;
			}
		}
		return 99;
	}

	// ---------------------------------------------------------------- prices

	static double multFor(double gph, double rate)
	{
		if (gph < 0)
		{
			return 1 + -gph / rate;
		}
		if (gph > 0)
		{
			return 1 - Math.min(0.3, gph / rate);
		}
		return 1;
	}

	static double[] computePrices(Ctx ctx, double[] xp)
	{
		double[] price = new double[Xp.N];
		for (int sk = 0; sk < Xp.N; sk++)
		{
			int l0 = Xp.levelForXp(xp[sk]);
			int T = ctx.target[sk];
			if (l0 >= T)
			{
				price[sk] = 0;
				continue;
			}
			List<Method> prim = ctx.bySkill[sk];
			double hours = 0;
			for (int L = l0; L < T; L++)
			{
				double span = Xp.xpForLevel(L + 1) - Math.max(xp[sk], Xp.xpForLevel(L));
				double best = 0;
				if (prim != null)
				{
					for (Method m : prim)
					{
						if (L < m.lo || L >= m.hi)
						{
							continue;
						}
						best = Math.max(best, m.xph.at(L) / multFor(m.gph.at(L), m.gpRate) / m.effort);
					}
					if (best == 0)
					{
						best = FALLBACK_RATE;
					}
				}
				else
				{
					best = ctx.alsoMax[sk] != 0 ? ctx.alsoMax[sk] : FALLBACK_RATE;
				}
				hours += span / best;
			}
			price[sk] = hours / (Xp.xpForLevel(T) - xp[sk]);
		}
		return price;
	}

	static List<Consumer> consumerTables(Ctx ctx)
	{
		if (ctx.consumers != null)
		{
			return ctx.consumers;
		}
		List<Consumer> out = new ArrayList<>();
		for (Method m : ctx.methods)
		{
			if (m.consumes.isEmpty())
			{
				continue;
			}
			Consumer c = new Consumer();
			c.m = m;
			Map<String, Double> acc = new HashMap<>();
			c.cum[Math.min(m.hi, Xp.MAX_LEVEL)] = new HashMap<>();
			for (int L = m.hi - 1; L >= m.lo; L--)
			{
				double r = m.xph.at(L);
				double hrs = r > 0 ? (Xp.xpForLevel(L + 1) - Xp.xpForLevel(L)) / r : 0;
				acc = new HashMap<>(acc);
				for (Flow f : m.consumes)
				{
					acc.merge(f.item, hrs * Math.max(0, f.v.at(L)), Double::sum);
				}
				c.cum[L] = acc;
			}
			out.add(c);
		}
		ctx.consumers = out;
		return out;
	}

	static Map<String, Double> computeDemand(Ctx ctx, double[] xp)
	{
		Map<String, Double> demand = new HashMap<>();
		for (Consumer c : consumerTables(ctx))
		{
			int l0 = Math.max(c.m.lo, Xp.levelForXp(xp[c.m.sk]));
			Map<String, Double> need = l0 < c.m.hi ? c.cum[l0] : null;
			if (need == null)
			{
				continue;
			}
			for (Map.Entry<String, Double> e : need.entrySet())
			{
				demand.merge(e.getKey(), e.getValue(), Math::max);
			}
		}
		return demand;
	}

	// ---------------------------------------------------------------- gear

	/** Gear effects: combat style multipliers on/off task, and skilling boxes per skill / method. */
	static final class GearMults
	{
		final Map<String, Double> task = new HashMap<>();
		final Map<String, Double> off = new HashMap<>();
		final Map<String, double[]> sk = new HashMap<>();
		final Map<String, double[]> me = new HashMap<>();

		GearMults()
		{
			for (String st : new String[]{"melee", "ranged", "magic"})
			{
				task.put(st, 1.0);
				off.put(st, 1.0);
			}
		}
	}

	static final class Bst
	{
		final double g, rate, xp, yield, cost;

		Bst(double g, double rate, double xp, double yield, double cost)
		{
			this.g = g;
			this.rate = rate;
			this.xp = xp;
			this.yield = yield;
			this.cost = cost;
		}
	}

	static final Bst NO_BOOST = new Bst(1, 1, 1, 1, 1);

	static GearMults gearMults(Ctx ctx, Set<String> have)
	{
		Map<String, Double> best = new LinkedHashMap<>();
		for (Action g : ctx.gear)
		{
			if (!have.contains(g.id))
			{
				continue;
			}
			for (String st : g.styles)
			{
				String k = st + "|" + g.slot;
				best.put(k, Math.max(best.getOrDefault(k, 1.0), g.mult));
			}
		}
		GearMults out = new GearMults();
		Map<String, Double> sb = new LinkedHashMap<>();
		for (Action g : ctx.gear)
		{
			if (!have.contains(g.id))
			{
				continue;
			}
			for (Boost b : g.boosts)
			{
				List<String> targets = new ArrayList<>();
				for (String x : b.skills)
				{
					targets.add("sk:" + x);
				}
				for (String x : b.methods)
				{
					targets.add("me:" + x);
				}
				for (String t : targets)
				{
					String k = t + "|" + b.kind + "|" + (g.slot != null ? g.slot : g.id);
					double cur = sb.getOrDefault(k, 1.0);
					sb.put(k, "cost".equals(b.kind) ? Math.min(cur, b.mult) : Math.max(cur, b.mult));
				}
			}
		}
		for (Map.Entry<String, Double> e : sb.entrySet())
		{
			String[] parts = e.getKey().split("\\|");
			String t = parts[0];
			String kind = parts[1];
			String type = t.substring(0, 2);
			String id = t.substring(3);
			Map<String, double[]> m = "sk".equals(type) ? out.sk : out.me;
			double[] box = m.computeIfAbsent(id, z -> new double[]{1, 1, 1, 1});
			for (int i = 0; i < BOX.length; i++)
			{
				if (BOX[i].equals(kind))
				{
					box[i] *= e.getValue();
				}
			}
		}
		for (Map.Entry<String, Double> e : best.entrySet())
		{
			String[] parts = e.getKey().split("\\|", 2);
			String st = parts[0];
			String slot = parts[1];
			out.task.merge(st, e.getValue(), (a, b) -> a * b);
			if (!slotTaskOnly(ctx, st, slot, have))
			{
				out.off.merge(st, e.getValue(), (a, b) -> a * b);
			}
		}
		return out;
	}

	static boolean slotTaskOnly(Ctx ctx, String st, String slot, Set<String> have)
	{
		for (Action g : ctx.gear)
		{
			if (have.contains(g.id) && String.valueOf(g.slot).equals(slot) && g.styles.contains(st) && !g.slayerOnly)
			{
				return false;
			}
		}
		return true;
	}

	static Bst boostFor(Method m, GearMults gm)
	{
		if (gm == null)
		{
			return NO_BOOST;
		}
		double g = 1;
		if (m.gear != null)
		{
			Double v0 = (m.slayer ? gm.task : gm.off).get(m.gear);
			double v = v0 == null || v0 == 0 ? 1 : v0;
			g = m.slayer ? v : 1 + (v - 1) * 0.5;
		}
		double[] a = gm.sk.get(m.skill);
		double[] b = gm.me.get(m.id);
		if (a == null && b == null && g == 1)
		{
			return NO_BOOST;
		}
		double[] k = new double[4];
		for (int i = 0; i < 4; i++)
		{
			k[i] = (a != null ? a[i] : 1) * (b != null ? b[i] : 1);
		}
		return new Bst(g, k[0], k[1], k[2], k[3]);
	}

	static double gphAt(Method m, double L, Bst b)
	{
		double v = m.gph.at(L);
		return v < 0 ? v * b.cost : v * b.yield;
	}

	static double flowGph(Ctx ctx, Method m, int L, Map<String, Double> stock, Map<String, Double> demand, Bst b)
	{
		double gph = gphAt(m, L, b);
		double refund = 0;
		for (Flow c : m.consumes)
		{
			double r = c.v.at(L);
			if (!(r > 0))
			{
				continue;
			}
			refund += Math.min(1, stock.getOrDefault(c.item, 0.0) / r) * r * ctx.price(c.item);
		}
		if (gph < 0)
		{
			gph = Math.min(0, gph + refund);
		}
		for (Flow y : m.yields)
		{
			double r = y.v.at(L) * b.yield;
			if (!(r > 0))
			{
				continue;
			}
			if (m.yieldsInGph && !ctx.iron())
			{
				continue;
			}
			double room = demand.getOrDefault(y.item, 0.0) - stock.getOrDefault(y.item, 0.0);
			double keep = Math.max(0, Math.min(r, room));
			double price = ctx.price(y.item);
			gph += keep * price;
			if (!ctx.iron())
			{
				gph += (r - keep) * price * GE_TAX;
			}
		}
		return gph;
	}

	// ---------------------------------------------------------------- simulation

	static boolean meetsReqs(Model.Req req, int[] lv, Set<String> have)
	{
		for (int i = 0; i < req.sk.length; i++)
		{
			if (req.sk[i] >= 0 && lv[req.sk[i]] < req.lvl[i])
			{
				return false;
			}
		}
		for (String q : req.quests)
		{
			if (!have.contains(q))
			{
				return false;
			}
		}
		for (String u : req.unlocks)
		{
			if (!have.contains(u))
			{
				return false;
			}
		}
		return true;
	}

	static final class Eval
	{
		Method m;
		int n;
		final int[] sk;
		final double[] r;
		double value;

		Eval(int cap)
		{
			sk = new int[cap];
			r = new double[cap];
		}
	}

	static Eval evalMethod(Ctx ctx, Method m, int[] lv, Set<String> have, double[] price, int[] want,
		Map<String, Double> stock, Map<String, Double> demand, GearMults gm)
	{
		if (m.sk < 0)
		{
			return null;
		}
		int L = lv[m.sk];
		if (L < m.lo || L >= m.hi)
		{
			return null;
		}
		if (!meetsReqs(m.req, lv, have))
		{
			return null;
		}
		Bst b = boostFor(m, gm);
		double g = b.g * b.rate;
		double p = m.xph.at(L) * g * b.xp;
		if (p <= 0)
		{
			return null;
		}
		Eval e = new Eval(m.also.size() + 1);
		e.m = m;
		e.sk[0] = m.sk;
		e.r[0] = p;
		e.n = 1;
		for (Also a : m.also)
		{
			double r = a.xph.at(a.bySelf ? lv[a.sk] : L) * g;
			if (r > 0)
			{
				int j = 0;
				while (j < e.n && e.sk[j] != a.sk)
				{
					j++;
				}
				if (j == e.n)
				{
					e.sk[j] = a.sk;
					e.r[j] = 0;
					e.n++;
				}
				e.r[j] += r;
			}
		}
		double mult = multFor(flowGph(ctx, m, L, stock, demand, b), m.gpRate);
		double value = 0;
		for (int j = 0; j < e.n; j++)
		{
			int sk = e.sk[j];
			if (lv[sk] >= ctx.target[sk])
			{
				continue;
			}
			value += e.r[j] * price[sk] * (want[sk] > 0 && lv[sk] < want[sk] ? GATE_BOOST : 1);
		}
		if (value <= 0)
		{
			return null;
		}
		e.value = value / mult / e.m.effort;
		return e;
	}

	static final class LogEntry
	{
		String type, id;
		double hours, goldHours, gph, helperHours;
		final Map<String, Double> gains = new LinkedHashMap<>();
		final Map<String, Integer> from = new LinkedHashMap<>();
		final Map<String, Integer> to = new LinkedHashMap<>();
		final Map<String, Double> used = new LinkedHashMap<>();
		final Map<String, Double> made = new LinkedHashMap<>();
		/** Items used beyond the stockpile (gathered or bought separately). */
		final Map<String, Double> shortfall = new LinkedHashMap<>();
		/** What you hold after this step: whole items in the stockpile, and coins in the bank. */
		Map<String, Long> stock = new LinkedHashMap<>();
		long bank;
		/** gp this step made (positive) or cost (negative), after using the stockpile and selling surplus. */
		double net;
	}

	static final class Sim
	{
		double time, hours, trainH, actionH, goldH, birdH, birdRuns, herbRuns, helperH, supplyH;
		double[] birdXp = new double[Xp.N];
		double[] gatherXp = new double[Xp.N];
		List<LogEntry> log;
		double[] xp;
		Set<String> have;
		List<String> stuck;
		double[] price;
		Map<String, Double> stock, made, sold;
	}

	static Sim simulate(Ctx ctx, double[] initXp, Set<String> initHave, Set<String> plan, boolean collect)
	{
		final double[] xp = initXp.clone();
		final int[] lv = new int[Xp.N];
		for (int i = 0; i < Xp.N; i++)
		{
			lv[i] = Xp.levelForXp(xp[i]);
		}
		Set<String> have = new HashSet<>(initHave);
		double[] price = computePrices(ctx, xp);
		if (!ctx.s.priceMult.isEmpty())
		{
			for (int i = 0; i < Xp.N; i++)
			{
				price[i] *= ctx.s.priceMult.getOrDefault(Xp.SKILLS[i], 1.0);
			}
		}
		double rate = ctx.rate;
		double[] bank = {ctx.startGp};
		double trainH = 0, actionH = 0, goldH = 0, birdH = 0, birdRuns = 0, herbRuns = 0, effortH = 0;
		// Group Ironman: helpers gather supplies while the main plays (helpers x share x main hours
		// so far); whatever they can't cover in time the main gathers itself
		double helperH = 0, supplyH = 0;
		double[] birdXp = new double[Xp.N];
		double[] gatherXp = new double[Xp.N];
		Map<String, Double> stock = new LinkedHashMap<>(ctx.startStock), made = new LinkedHashMap<>(), soldTotal = new LinkedHashMap<>();
		Map<String, Double> demand;
		GearMults gm = gearMults(ctx, have);
		List<LogEntry> log = new ArrayList<>();
		int guard = 0;
		Set<String> stuck = new LinkedHashSet<>();
		int[] want = new int[Xp.N];

		while (guard++ < 4000)
		{
			// 1. perform planned actions whose requirements are met
			boolean acted = true;
			while (acted)
			{
				acted = false;
				for (String id : plan)
				{
					if (have.contains(id))
					{
						continue;
					}
					Action a = ctx.actionById.get(id);
					if (a == null || !meetsReqs(a.req, lv, have))
					{
						continue;
					}
					have.add(id);
					if ("gear".equals(a.kind))
					{
						gm = gearMults(ctx, have);
					}
					double own = a.hours - (ctx.gim != null ? a.supplyH : 0);
					double needA = ctx.gim != null ? a.supplyH : 0, helpA = 0;
					if (needA > 0)
					{
						supplyH += needA;
						double cap = ctx.gim.helpers * ctx.gim.share * (trainH + actionH + goldH + birdH + own);
						helpA = Math.min(needA, Math.max(0, cap - helperH));
						helperH += helpA;
					}
					actionH += own + (needA - helpA);
					double gh = a.gp != 0 ? spend(bank, a.gp, rate) : 0;
					goldH += gh;
					LogEntry le = collect ? new LogEntry() : null;
					for (Map.Entry<String, Double> e : a.xp.entrySet())
					{
						int sk = Xp.idx(e.getKey());
						if (sk < 0)
						{
							continue;
						}
						if (le != null)
						{
							le.from.put(e.getKey(), lv[sk]);
							le.gains.put(e.getKey(), e.getValue());
						}
						xp[sk] += e.getValue();
						lv[sk] = Xp.levelForXp(xp[sk]);
					}
					if (le != null)
					{
						le.type = a.kind;
						le.id = id;
						le.hours = own + (needA - helpA);
						le.goldHours = gh;
						le.helperHours = helpA;
						for (String k : le.gains.keySet())
						{
							le.to.put(k, lv[Xp.idx(k)]);
						}
						log.add(le);
					}
					acted = true;
				}
			}
			boolean done = true;
			for (int i = 0; i < Xp.N; i++)
			{
				if (lv[i] < ctx.target[i])
				{
					done = false;
					break;
				}
			}
			if (done)
			{
				break;
			}

			// 2. skills that gate planned actions get a priority boost
			java.util.Arrays.fill(want, 0);
			for (String id : plan)
			{
				if (have.contains(id))
				{
					continue;
				}
				Action a = ctx.actionById.get(id);
				if (a == null)
				{
					continue;
				}
				for (int i = 0; i < a.req.sk.length; i++)
				{
					int sk = a.req.sk[i];
					if (sk >= 0 && lv[sk] < a.req.lvl[i])
					{
						want[sk] = Math.max(want[sk], a.req.lvl[i]);
					}
				}
			}

			// 2b. bird houses: reach the levels for Bone Voyage and its quests first
			boolean[] first = null;
			for (String id : ctx.early)
			{
				Action a = plan.contains(id) && !have.contains(id) ? ctx.actionById.get(id) : null;
				for (int i = 0; a != null && i < a.req.sk.length; i++)
				{
					int sk = a.req.sk[i];
					if (sk >= 0 && lv[sk] < a.req.lvl[i])
					{
						if (first == null)
						{
							first = new boolean[Xp.N];
						}
						first[sk] = true;
					}
				}
			}

			if (!ctx.early.isEmpty() && plan.contains("bone_voyage"))
			{
				// and the levels to build and place the first bird house
				for (String k : new String[]{"Hunter", "Crafting"})
				{
					int sk = Xp.idx(k);
					if (lv[sk] < 5 && ctx.target[sk] >= 5)
					{
						if (first == null)
						{
							first = new boolean[Xp.N];
						}
						first[sk] = true;
					}
				}
			}

			// 3. choose the best available method
			demand = computeDemand(ctx, xp);
			Eval best = null;
			// with bird houses running, leave Hunter training for last: every hour spent on other
			// skills fills the houses for free (unless a planned action needs a Hunter level now)
			int hunter = Xp.idx("Hunter");
			int[] tierNow = birdhouseTier(lv[hunter], lv[Xp.idx("Crafting")]);
			boolean holdHunter = !ctx.early.isEmpty() && have.contains("bone_voyage") && want[hunter] <= lv[hunter]
				&& tierNow != null && birdhouseWorthIt(ctx, tierNow, lv[hunter]);
			for (int pick = first == null ? 1 : 0; pick < 3 && best == null; pick++)
			for (Method m : ctx.methods)
			{
				if (pick == 0 && !first[m.sk] || pick == 1 && holdHunter && m.sk == hunter)
				{
					continue;
				}
				Eval e = evalMethod(ctx, m, lv, have, price, want, stock, demand, gm);
				if (e != null && (best == null || e.value > best.value))
				{
					best = e;
				}
			}
			if (best == null)
			{
				for (int i = 0; i < Xp.N; i++)
				{
					if (lv[i] < ctx.target[i])
					{
						stuck.add(Xp.SKILLS[i]);
					}
				}
				break;
			}

			// 4. run it until the first skill hits a breakpoint
			Method m = best.m;
			double h = Double.POSITIVE_INFINITY;
			for (int j = 0; j < best.n; j++)
			{
				int sk = best.sk[j];
				if (lv[sk] >= ctx.target[sk])
				{
					continue;
				}
				double tgt = Xp.xpForLevel(Math.min(ctx.target[sk], nextBreakpoint(ctx.breakpoints[sk], lv[sk])));
				h = Math.min(h, (tgt - xp[sk]) / best.r[j]);
			}
			if (!(h > 0) || Double.isInfinite(h))
			{
				h = 0.01;
			}
			int L = lv[m.sk];
			Bst bst = boostFor(m, gm);
			double gph = gphAt(m, L, bst);
			double refund = 0;
			Map<String, Double> used = new LinkedHashMap<>(), got = new LinkedHashMap<>(), shortfall = new LinkedHashMap<>();
			for (Flow c : m.consumes)
			{
				double need = Math.max(0, c.v.at(L)) * h;
				if (need == 0)
				{
					continue;
				}
				double take = Math.min(stock.getOrDefault(c.item, 0.0), need);
				if (need - take > 0)
				{
					shortfall.put(c.item, need - take);
				}
				if (take > 0)
				{
					stock.put(c.item, stock.get(c.item) - take);
					used.put(c.item, take);
					refund += take * ctx.price(c.item);
				}
			}
			refund = Math.min(refund, Math.max(0, -gph * h));
			double sold = 0;
			for (Flow y : m.yields)
			{
				double n = Math.max(0, y.v.at(L)) * bst.yield * h;
				if (!(n > 0))
				{
					continue;
				}
				got.put(y.item, n);
				made.merge(y.item, n, Double::sum);
				double room = demand.getOrDefault(y.item, 0.0) - stock.getOrDefault(y.item, 0.0);
				double keep = ctx.iron() ? n : m.yieldsInGph ? 0 : Math.max(0, Math.min(n, room));
				stock.merge(y.item, keep, Double::sum);
				if (n > keep)
				{
					soldTotal.merge(y.item, n - keep, Double::sum);
					if (!m.yieldsInGph)
					{
						sold += (n - keep) * ctx.price(y.item) * GE_TAX;
					}
				}
			}
			double gh = spend(bank, -gph * h - refund - sold, rate);
			double helpT = 0;
			if (ctx.gim != null && gh > 0)
			{
				supplyH += gh;
				double cap = ctx.gim.helpers * ctx.gim.share * (trainH + actionH + goldH + birdH + h);
				helpT = Math.min(gh, Math.max(0, cap - helperH));
				helperH += helpT;
				gh -= helpT;
			}
			trainH += h;
			effortH += h * best.m.effort;
			goldH += gh;
			LogEntry le = collect ? new LogEntry() : null;
			double[] gains = new double[best.n];
			boolean[] gain = new boolean[best.n];
			for (int j = 0; j < best.n; j++)
			{
				int sk = best.sk[j];
				if (lv[sk] >= ctx.target[sk])
				{
					continue;
				}
				gain[j] = true;
				gains[j] = best.r[j] * h;
				if (le != null)
				{
					le.from.put(Xp.SKILLS[sk], lv[sk]);
					le.gains.put(Xp.SKILLS[sk], gains[j]);
				}
			}
			for (int j = 0; j < best.n; j++)
			{
				if (gain[j])
				{
					int sk = best.sk[j];
					xp[sk] += gains[j];
					lv[sk] = Xp.levelForXp(xp[sk]);
				}
			}
			// 4b. Ironman: gathering this method's supplies yourself trains other skills too
			// (helpers' hours don't count for the main). Same as the website.
			if (ctx.iron() && gh > 0 && !m.gatherXp.isEmpty())
			{
				for (Map.Entry<String, Double> e : m.gatherXp.entrySet())
				{
					int sk = Xp.idx(e.getKey());
					if (sk < 0 || !(e.getValue() > 0) || lv[sk] >= ctx.target[sk])
					{
						continue;
					}
					double g = e.getValue() * gh;
					if (le != null)
					{
						le.from.putIfAbsent(e.getKey(), lv[sk]);
						le.gains.merge(e.getKey(), g, Double::sum);
					}
					gatherXp[sk] += g;
					xp[sk] += g;
					lv[sk] = Xp.levelForXp(xp[sk]);
				}
			}
			// 5. bird house runs in the background while this trains
			if (ctx.birdhouses && have.contains("bone_voyage"))
			{
				int hu = Xp.idx("Hunter"), cr = Xp.idx("Crafting");
				int[] tier = birdhouseTier(lv[hu], lv[cr]);
				if (tier != null && lv[hu] < ctx.target[hu] && birdhouseWorthIt(ctx, tier, lv[hu]))
				{
					double runs = h * BIRD_RUNS_PER_HOUR;
					birdRuns += runs;
					birdH += runs * BIRD_RUN_HOURS;
					double hx = runs * 4 * tier[2], cx = runs * 4 * tier[3];
					xp[hu] += hx;
					birdXp[hu] += hx;
					lv[hu] = Xp.levelForXp(xp[hu]);
					if (lv[cr] < ctx.target[cr])
					{
						xp[cr] += cx;
						birdXp[cr] += cx;
						lv[cr] = Xp.levelForXp(xp[cr]);
					}
				}
			}
			// 5b. herb runs in the same daily loop: Farming XP, and herbs for Herblore
			if (ctx.birdhouses)
			{
				int fa = Xp.idx("Farming");
				int[] ht = null;
				for (int[] t : HERB_TIERS)
				{
					if (lv[fa] >= t[0])
					{
						ht = t;
						break;
					}
				}
				if (ht != null && (lv[fa] < ctx.target[fa] || demand.getOrDefault("herbs", 0.0) > stock.getOrDefault("herbs", 0.0)))
				{
					double runs = h * HERB_RUNS_PER_HOUR;
					herbRuns += runs;
					birdH += runs * HERB_RUN_HOURS;
					if (!ctx.iron())
					{
						goldH += spend(bank, runs * HERB_RUN_GP, rate);
					}
					stock.merge("herbs", runs * HERBS_PER_RUN, Double::sum);
					made.merge("herbs", runs * HERBS_PER_RUN, Double::sum);
					if (lv[fa] < ctx.target[fa])
					{
						double fx = runs * ht[1];
						xp[fa] += fx;
						birdXp[fa] += fx;
						lv[fa] = Xp.levelForXp(xp[fa]);
					}
				}
			}
			if (le != null)
			{
				le.type = "train";
				le.id = m.id;
				le.hours = h;
				le.goldHours = gh;
				le.helperHours = helpT;
				le.gph = gph;
				le.used.putAll(used);
				le.shortfall.putAll(shortfall);
				le.made.putAll(got);
				for (Map.Entry<String, Double> e : stock.entrySet())
				{
					if (e.getValue() >= 0.5)
					{
						le.stock.put(e.getKey(), Math.round(e.getValue()));
					}
				}
				le.bank = Math.round(bank[0]);
				le.net = gph * h + refund + sold;
				for (String k : le.gains.keySet())
				{
					le.to.put(k, lv[Xp.idx(k)]);
				}
				log.add(le);
			}
		}
		// Normal mode: leftovers are sold at the end, which replaces money-making hours.
		if (!ctx.iron())
		{
			double value = 0;
			for (Map.Entry<String, Double> e : stock.entrySet())
			{
				double n = e.getValue();
				if (!(n > 0))
				{
					continue;
				}
				value += n * ctx.price(e.getKey()) * GE_TAX;
				soldTotal.merge(e.getKey(), n, Double::sum);
				e.setValue(0.0);
			}
			goldH = Math.max(0, goldH - value / rate);
		}
		Sim r = new Sim();
		r.time = effortH + actionH + goldH + birdH;
		r.hours = trainH + actionH + goldH + birdH;
		r.birdH = birdH;
		r.birdRuns = birdRuns;
		r.herbRuns = herbRuns;
		r.birdXp = birdXp;
		r.gatherXp = gatherXp;
		r.trainH = trainH;
		r.actionH = actionH;
		r.goldH = goldH;
		r.helperH = helperH;
		r.supplyH = supplyH;
		r.log = log;
		r.xp = xp;
		r.have = have;
		r.stuck = new ArrayList<>(stuck);
		r.price = price;
		r.stock = stock;
		r.made = made;
		r.sold = soldTotal;
		return r;
	}

	/** One run an hour (houses fill in about 50 minutes), about 80 seconds each (wiki). */
	static final double BIRD_RUNS_PER_HOUR = 1.0;
	static final double BIRD_RUN_HOURS = 80 / 3600.0;
	/** Herb runs (daily loop): [Farming level, Farming XP per run], best first. Same as the website. */
	static final int[][] HERB_TIERS = {{62, 5250}, {38, 2290}, {32, 1630}};
	static final double HERB_RUNS_PER_HOUR = 1 / 1.5;
	static final double HERB_RUN_HOURS = 5 / 60.0;
	static final double HERBS_PER_RUN = 48;
	static final double HERB_RUN_GP = 25000;
	/**
	 * Bird houses from the wiki (after the 19 August 2026 change): Hunter level to place, Crafting
	 * level to build, Hunter XP and Crafting XP per house.
	 */
	static final int[][] BIRDHOUSES = {
		{89, 90, 1200, 55}, {74, 75, 969, 50}, {59, 60, 612, 45}, {49, 50, 480, 40}, {44, 45, 369, 35},
		{34, 35, 280, 30}, {24, 25, 224, 25}, {14, 15, 168, 20}, {5, 5, 112, 15},
	};

	/**
	 * Bird house XP comes before your own Hunter training, so it replaces the Hunter levels you are
	 * on now. Worth it when a run beats the best Hunter method at this level, hour for hour.
	 */
	static boolean birdhouseWorthIt(Ctx ctx, int[] tier, int hunterLevel)
	{
		double runRate = 4 * tier[2] / BIRD_RUN_HOURS;
		List<Method> prim = ctx.bySkill[Xp.idx("Hunter")];
		double best = 0;
		if (prim != null)
		{
			for (Method m : prim)
			{
				if (hunterLevel >= m.lo && hunterLevel < m.hi)
				{
					best = Math.max(best, m.xph.at(hunterLevel) / multFor(m.gph.at(hunterLevel), m.gpRate) / m.effort);
				}
			}
		}
		return runRate > best;
	}

	static int[] birdhouseTier(int hunter, int crafting)
	{
		for (int[] t : BIRDHOUSES)
		{
			if (hunter >= t[0] && crafting >= t[1])
			{
				return t;
			}
		}
		return null;
	}

	/** Pay gp from the bank; returns the hours needed to earn any deficit. Negative gp = profit. */
	private static double spend(double[] bank, double gp, double rate)
	{
		bank[0] -= gp;
		if (bank[0] < 0)
		{
			double h = -bank[0] / rate;
			bank[0] = 0;
			return h;
		}
		return 0;
	}

	// ---------------------------------------------------------------- plan search

	static Set<String> closure(Ctx ctx, String id, Set<String> have, Set<String> out)
	{
		if (have.contains(id) || out.contains(id))
		{
			return out;
		}
		Action a = ctx.actionById.get(id);
		if (a == null)
		{
			return out;
		}
		out.add(id);
		for (String q : a.req.quests)
		{
			closure(ctx, q, have, out);
		}
		for (String u : a.req.unlocks)
		{
			closure(ctx, u, have, out);
		}
		return out;
	}

	static Set<String> closure(Ctx ctx, String id, Set<String> have)
	{
		return closure(ctx, id, have, new LinkedHashSet<>());
	}

	static Set<String> mandatoryActions(Ctx ctx, double[] xp, Set<String> have)
	{
		Set<String> mand = new LinkedHashSet<>();
		for (int sk = 0; sk < Xp.N; sk++)
		{
			List<Method> ms = ctx.bySkill[sk] == null ? Collections.emptyList() : ctx.bySkill[sk];
			for (int L = Xp.levelForXp(xp[sk]); L < ctx.target[sk]; L++)
			{
				List<Method> cover = new ArrayList<>();
				for (Method m : ms)
				{
					if (L >= m.lo && L < m.hi)
					{
						cover.add(m);
					}
				}
				boolean free = false;
				for (Method m : cover)
				{
					if (have.containsAll(m.req.quests) && have.containsAll(m.req.unlocks))
					{
						free = true;
						break;
					}
				}
				if (free || cover.isEmpty())
				{
					continue;
				}
				Set<String> bestSet = null;
				double bestH = Double.POSITIVE_INFINITY;
				for (Method m : cover)
				{
					Set<String> set = new LinkedHashSet<>();
					for (String id : m.req.quests)
					{
						closure(ctx, id, have, set);
					}
					for (String id : m.req.unlocks)
					{
						closure(ctx, id, have, set);
					}
					double h = 0;
					for (String id : set)
					{
						h += ctx.actionById.get(id).hours;
					}
					if (h < bestH)
					{
						bestH = h;
						bestSet = set;
					}
				}
				if (bestSet != null)
				{
					mand.addAll(bestSet);
				}
			}
		}
		return mand;
	}

	static Set<String> dependents(Ctx ctx, String id, Set<String> plan)
	{
		Set<String> out = new LinkedHashSet<>();
		out.add(id);
		boolean grew = true;
		while (grew)
		{
			grew = false;
			for (String p : plan)
			{
				if (out.contains(p))
				{
					continue;
				}
				Action a = ctx.actionById.get(p);
				if (a == null)
				{
					continue;
				}
				boolean dep = false;
				for (String r : a.req.quests)
				{
					dep |= out.contains(r);
				}
				for (String r : a.req.unlocks)
				{
					dep |= out.contains(r);
				}
				if (dep)
				{
					out.add(p);
					grew = true;
				}
			}
		}
		return out;
	}

	static void raiseTargets(Ctx ctx, String id)
	{
		Action a = ctx.actionById.get(id);
		if (a == null)
		{
			return;
		}
		for (int i = 0; i < a.req.sk.length; i++)
		{
			int sk = a.req.sk[i];
			int l = a.req.lvl[i];
			if (sk < 0 || l <= ctx.target[sk])
			{
				continue;
			}
			ctx.target[sk] = Math.min(Xp.MAX_LEVEL, l);
			boolean has = false;
			for (int b : ctx.breakpoints[sk])
			{
				has |= b == l;
			}
			if (!has)
			{
				int[] nb = java.util.Arrays.copyOf(ctx.breakpoints[sk], ctx.breakpoints[sk].length + 1);
				nb[nb.length - 1] = l;
				java.util.Arrays.sort(nb);
				ctx.breakpoints[sk] = nb;
			}
		}
	}

	/** Level targets and must-do actions for a mix of goals (max, quest cape, diary cape). */
	public static final class GoalSetup
	{
		public final int[] targets = new int[Xp.N];
		public final List<String> force = new ArrayList<>();
	}

	public static GoalSetup goalSetup(PlannerData data, List<String> goals)
	{
		List<Model.Goal> list = new ArrayList<>();
		if (goals != null)
		{
			for (String g : goals)
			{
				if (data.goals.containsKey(g))
				{
					list.add(data.goals.get(g));
				}
			}
		}
		if (list.isEmpty())
		{
			Model.Goal max = data.goals.get("max");
			if (max == null)
			{
				max = new Model.Goal();
				max.all99 = true;
			}
			list.add(max);
		}
		GoalSetup out = new GoalSetup();
		Set<String> force = new LinkedHashSet<>();
		java.util.Arrays.fill(out.targets, 1);
		for (Model.Goal g : list)
		{
			for (int sk = 0; sk < Xp.N; sk++)
			{
				Integer l = g.levels.get(Xp.SKILLS[sk]);
				out.targets[sk] = Math.max(out.targets[sk], l != null ? l : (g.all99 ? 99 : 1));
			}
			force.addAll(g.force);
			if (g.allQuests)
			{
				for (JsonObject q : data.quests)
				{
					force.add(str(q, "id"));
				}
			}
		}
		out.force.addAll(force);
		return out;
	}

	private static final class Climb
	{
		Set<String> plan;
		Sim best;
	}

	/**
	 * Learned skill prices: compare the hours each skill really took in a plan (training plus the
	 * gold or gathering for it) with what the starting prices assumed, and plan again with prices
	 * scaled by that ratio. Keeps the best plan. Same as the website's learnPrices.
	 */
	public static Model.Plan learnPrices(Options o, Model.Plan base, int rounds)
	{
		Ctx ctx = buildContext(o.data, o.mode, o.settings, o.customMethods, o.disabledIds, null, new ArrayList<>());
		double[] init = o.xp.clone();
		double[] p0 = computePrices(ctx, init);
		Model.Plan best = base, cur = base;
		Map<String, Double> mult = new LinkedHashMap<>(o.settings.priceMult);
		for (int r = 0; r < rounds; r++)
		{
			Map<String, Double> actual = new HashMap<>();
			for (Model.Step s : cur.steps)
			{
				if ("train".equals(s.kind))
				{
					actual.merge(s.skill, s.hours + s.goldHours + s.helperHours - s.bonusHours, Double::sum);
				}
			}
			Map<String, Double> next = new LinkedHashMap<>();
			for (int i = 0; i < Xp.N; i++)
			{
				String sk = Xp.SKILLS[i];
				double m = mult.getOrDefault(sk, 1.0);
				double assumed = p0[i] * Math.max(0, Xp.xpForLevel(ctx.target[i]) - init[i]) * m;
				Double a = actual.get(sk);
				if (!(assumed > 0) || a == null || !(a > 0))
				{
					continue;
				}
				next.put(sk, Math.max(0.5, Math.min(2, m * Math.sqrt(a / assumed))));
			}
			mult = next;
			Options q = o.copy();
			q.settings = o.settings.copy();
			q.settings.priceMult = mult;
			cur = planRoute(q);
			if (cur.stuck.size() <= best.stuck.size() && cur.score < best.score)
			{
				best = cur;
			}
		}
		return best;
	}

	public static Model.Plan planRoute(Options o)
	{
		Model.Plan plainPlan = null;
		if (o.birdhouses && o.settings.autoQuests)
		{
			// bird houses shift what pays off only a little: start the search from the route
			// without them too, so it is never worse than ignoring them
			Options plain = o.copy();
			plain.birdhouses = false;
			plainPlan = planRouteOnce(plain);
			o = o.copy();
			o.seedPlans.add(new LinkedHashSet<>(plainPlan.chosen));
		}
		Model.Plan base = planRouteOnce(o);
		if (o.birdhouses && o.settings.autoQuests)
		{
			// the reordering usually pays, but not always: also plan with the runs alone
			Options loose = o.copy();
			loose.birdhouseOrder = false;
			Model.Plan alt = planRouteOnce(loose);
			if (alt.stuck.size() <= base.stuck.size() && alt.score < base.score)
			{
				base = alt;
				o = loose;
			}
			if (plainPlan.stuck.size() <= base.stuck.size() && plainPlan.score < base.score)
			{
				// the planner found no way to make the runs pay on this route
				base = plainPlan;
				o = o.copy();
				o.birdhouses = false;
			}
		}
		if (!o.deepSearch || !o.settings.autoQuests)
		{
			return base;
		}
		return trySkipping(o, base);
	}

	static final int SKIP_TOP = 6;

	/**
	 * Threads for the deep search: at most half the cores (and never more than 4), low priority and
	 * daemon, so the game keeps running smoothly and nothing is left behind when the client closes.
	 */
	private static final java.util.concurrent.ForkJoinPool POOL = new java.util.concurrent.ForkJoinPool(
		Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
		pool ->
		{
			java.util.concurrent.ForkJoinWorkerThread t =
				java.util.concurrent.ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
			t.setName("max-planner-search-" + t.getPoolIndex());
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		},
		null, false);

	/** Runs f on every item in parallel; results come back in the same order as the items. */
	static <T, R> List<R> parallelMap(List<T> items, java.util.function.Function<T, R> f)
	{
		List<java.util.concurrent.ForkJoinTask<R>> tasks = new ArrayList<>();
		for (T t : items)
		{
			tasks.add(POOL.submit(() -> f.apply(t)));
		}
		List<R> out = new ArrayList<>();
		for (java.util.concurrent.ForkJoinTask<R> t : tasks)
		{
			out.add(t.join());
		}
		return out;
	}

	/**
	 * Deep search, second half: the step-by-step pick can lock onto a method that looks best at the
	 * time but costs more later (Lava runes instead of Guardians of the Rift, which also pays for
	 * other skills). Plan again without each of the biggest training methods and keep the best.
	 */
	private static Model.Plan trySkipping(Options o, Model.Plan base)
	{
		Map<String, Double> hoursBy = new LinkedHashMap<>();
		for (Model.Step st : base.steps)
		{
			if ("train".equals(st.kind))
			{
				hoursBy.merge(st.id, st.hours, Double::sum);
			}
		}
		List<String> top = new ArrayList<>(hoursBy.keySet());
		top.sort(Comparator.comparingDouble(id -> -hoursBy.get(id)));
		List<String> tops = top.subList(0, Math.min(SKIP_TOP, top.size()));
		List<Model.Plan> plans = parallelMap(tops, id ->
		{
			if (o.cancelled != null && o.cancelled.getAsBoolean())
			{
				return null;
			}
			Options q = o.copy();
			q.deepSearch = false;
			List<String> off = new ArrayList<>(o.disabledIds == null ? Collections.emptyList() : o.disabledIds);
			off.add(id);
			q.disabledIds = off;
			return planRouteOnce(q);
		});
		Model.Plan best = base;
		String bestSkip = null;
		for (int i = 0; i < plans.size(); i++)
		{
			Model.Plan p = plans.get(i);
			if (p != null && p.stuck.size() <= best.stuck.size() && p.score < best.score - MIN_IMPROVEMENT)
			{
				best = p;
				bestSkip = tops.get(i);
			}
		}
		if (bestSkip == null)
		{
			return base;
		}
		// polish the winner with the quest search too
		Options q = o.copy();
		List<String> off = new ArrayList<>(o.disabledIds == null ? Collections.emptyList() : o.disabledIds);
		off.add(bestSkip);
		q.disabledIds = off;
		Model.Plan p = planRouteOnce(q);
		if (p.stuck.size() <= best.stuck.size() && p.score < best.score)
		{
			best = p;
		}
		best.skipped.add(bestSkip);
		return best;
	}

	/**
	 * Group Ironman: plan with a few views of how cheap supplies are for the main (from "one
	 * helper", "two helpers"... up to all helpers, each planned as with that many helpers and scored with all; with chain or deep search every step from "solo Ironman" up) and
	 * keep the shortest. Every view is scored the same way (main account hours, helpers sharing
	 * supplies), so more helpers never makes it worse. Same as the website's planRoute.
	 */
	private static Model.Plan planRouteOnce(Options o)
	{
		Gim g = groupOf(o.mode, o.settings);
		if (g == null)
		{
			return planRouteCore(o);
		}
		double full = 1 + g.helpers * g.share;
		boolean deep = o.chainSearch || o.deepSearch;
		List<Integer> is = new ArrayList<>();
		List<Double> ks = new ArrayList<>();
		for (int i = deep ? 0 : 1; i <= g.helpers; i++)
		{
			is.add(i);
			ks.add(1 + i * g.share);
		}
		// view i is planned exactly as with i helpers, then scored with all of them
		List<Model.Plan> views = parallelMap(is, i ->
		{
			double k = 1 + i * g.share;
			Options q = o.copy();
			q.chainSearch = false;
			q.deepSearch = false;
			q.settings = o.settings.copy();
			q.settings.groupHelpers = Math.max(1, i);
			q.settings.gimRank = k;
			q.scoreSettings = o.settings.copy();
			q.scoreSettings.gimRank = k;
			return planRouteCore(q);
		});
		Model.Plan best = null;
		double bestK = full;
		for (int i = 0; i < views.size(); i++)
		{
			Model.Plan r = views.get(i);
			if (best == null || r.stuck.size() < best.stuck.size() || (r.stuck.size() == best.stuck.size() && r.score < best.score))
			{
				best = r;
				bestK = ks.get(i);
			}
		}
		if (deep)
		{
			Options q = o.copy();
			q.settings = o.settings.copy();
			q.settings.gimRank = bestK;
			Model.Plan r = planRouteCore(q);
			if (r.stuck.size() <= best.stuck.size() && r.score < best.score)
			{
				best = r;
			}
		}
		return best;
	}

	/** The planner context for one run (planRouteCore), with the given settings. */
	private static Ctx coreCtx(Options o, Settings st, GoalSetup goal, List<String> forceIds, List<String> uniq, Set<String> have)
	{
		Ctx ctx = buildContext(o.data, o.mode, st, o.customMethods, o.disabledIds, goal.targets, uniq);
		if (o.startStock != null)
		{
			for (Map.Entry<String, Double> e : o.startStock.entrySet())
			{
				if (ctx.items.containsKey(e.getKey()) && e.getValue() > 0)
				{
					ctx.startStock.put(e.getKey(), e.getValue());
				}
			}
		}
		ctx.startGp = Math.max(0, o.startGp);
		ctx.birdhouses = o.birdhouses;
		if (o.birdhouses && o.birdhouseOrder && ctx.actionById.containsKey("bone_voyage"))
		{
			ctx.early.addAll(closure(ctx, "bone_voyage", have));
		}
		for (String id : forceIds)
		{
			for (String c : closure(ctx, id, have))
			{
				raiseTargets(ctx, c);
			}
		}
		return ctx;
	}

	private static Model.Plan planRouteCore(Options o)
	{
		GoalSetup goal = goalSetup(o.data, o.goals);
		if (o.customTargets != null && o.goals != null && o.goals.contains("custom"))
		{
			boolean only = o.goals.size() == 1;
			for (int i = 0; i < Xp.N; i++)
			{
				int t = Math.max(1, Math.min(Xp.MAX_LEVEL, o.customTargets[i]));
				goal.targets[i] = only ? t : Math.max(goal.targets[i], t);
			}
		}
		LinkedHashSet<String> fs = new LinkedHashSet<>(goal.force);
		fs.addAll(o.forceIds);
		fs.removeAll(o.banIds);
		List<String> forceIds = new ArrayList<>(fs);
		List<String> uniq = new ArrayList<>(forceIds);
		uniq.addAll(o.doneIds);
		double[] initXp = o.xp != null ? o.xp.clone() : Xp.freshXp();
		Set<String> have = new HashSet<>(o.doneIds);
		Ctx ctx = coreCtx(o, o.settings, goal, forceIds, uniq, have);
		Set<String> mandatory = mandatoryActions(ctx, initXp, have);
		for (String id : forceIds)
		{
			mandatory.addAll(closure(ctx, id, have));
		}
		Set<String> ban = new HashSet<>(o.banIds);
		List<Action> candidates = new ArrayList<>();
		for (Action a : ctx.actions)
		{
			if (a.trophy || have.contains(a.id))
			{
				continue;
			}
			boolean banned = false;
			for (String c : closure(ctx, a.id, have))
			{
				banned |= ban.contains(c);
			}
			if (!banned)
			{
				candidates.add(a);
			}
		}
		candidates.sort(Comparator.comparingDouble(a -> a.hours));

		Climb winner;
		if (o.settings.autoQuests)
		{
			winner = climb(ctx, initXp, have, mandatory, candidates, mandatory, o);
			Set<String> everything = new LinkedHashSet<>(mandatory);
			for (Action c : candidates)
			{
				everything.add(c.id);
			}
			Climb alt = climb(ctx, initXp, have, everything, candidates, mandatory, o);
			if (alt.best.stuck.size() <= winner.best.stuck.size() && alt.best.time < winner.best.time)
			{
				winner = alt;
			}
			if (o.chainSearch || o.deepSearch)
			{
				winner = chainSearch(ctx, initXp, have, winner, candidates, mandatory, o);
			}
			for (Set<String> seed : o.seedPlans)
			{
				Set<String> start = new LinkedHashSet<>(mandatory);
				for (String id : seed)
				{
					if (ctx.actionById.containsKey(id) && !have.contains(id))
					{
						start.add(id);
					}
				}
				Climb seeded = climb(ctx, initXp, have, start, candidates, mandatory, o);
				if (seeded.best.stuck.size() <= winner.best.stuck.size() && seeded.best.time < winner.best.time)
				{
					winner = seeded;
				}
			}
		}
		else
		{
			winner = new Climb();
			winner.plan = new LinkedHashSet<>(mandatory);
			winner.best = simulate(ctx, initXp, have, winner.plan, false);
		}
		if (o.deepSearch && o.settings.autoQuests)
		{
			winner = deepen(ctx, initXp, have, winner, candidates, mandatory, o);
		}
		Ctx score = o.scoreSettings != null ? coreCtx(o, o.scoreSettings, goal, forceIds, uniq, have) : ctx;
		return finalizePlan(score, initXp, have, winner.plan, mandatory);
	}

	static final int DEEP_TOP = 4;

	/**
	 * Some actions only pay off once the rest of the route is rebuilt around them (Monkey Madness II
	 * for an Ironman, for example). Take the actions whose single addition hurts least, force each in
	 * turn, re-optimise, and keep the best route found.
	 */
	static final int CHAIN_MIN = 3;
	static final int CHAIN_PASSES = 2;

	/**
	 * Same as the website's chainSearch: long quest chains that open a training method only pay off
	 * once the route is rebuilt around them. Lock each chain in (cheapest-looking first), re-climb,
	 * and keep any improvement.
	 */
	private static Climb chainSearch(Ctx ctx, double[] xp, Set<String> have, Climb winner, List<Action> candidates,
		Set<String> mandatory, Options o)
	{
		Set<String> unlockers = new HashSet<>();
		for (Method m : ctx.methods)
		{
			unlockers.addAll(m.req.quests);
			unlockers.addAll(m.req.unlocks);
		}
		List<Set<String>> chains = new ArrayList<>();
		List<Double> quick = new ArrayList<>();
		for (Action c : candidates)
		{
			if (!unlockers.contains(c.id) || winner.plan.contains(c.id))
			{
				continue;
			}
			Set<String> chain = closure(ctx, c.id, have);
			if (chain.size() < CHAIN_MIN)
			{
				continue;
			}
			Set<String> trial = new LinkedHashSet<>(winner.plan);
			trial.addAll(chain);
			chains.add(chain);
			quick.add(simulate(ctx, xp, have, trial, false).time);
		}
		Integer[] order = new Integer[chains.size()];
		for (int i = 0; i < order.length; i++)
		{
			order[i] = i;
		}
		// stable sort, like Array.prototype.sort in the website
		java.util.Arrays.sort(order, Comparator.comparingDouble(quick::get));
		for (int i : order)
		{
			if (o.cancelled != null && o.cancelled.getAsBoolean())
			{
				break;
			}
			Set<String> chain = chains.get(i);
			if (winner.plan.containsAll(chain))
			{
				continue;
			}
			Set<String> start = new LinkedHashSet<>(winner.plan);
			start.addAll(chain);
			Set<String> lock = new LinkedHashSet<>(mandatory);
			lock.addAll(chain);
			Climb r = climb(ctx, xp, have, start, candidates, lock, o, CHAIN_PASSES);
			if (r.best.stuck.size() <= winner.best.stuck.size() && r.best.time < winner.best.time - MIN_IMPROVEMENT)
			{
				winner = r;
			}
		}
		return winner;
	}

	static final int DEEP_ROUNDS = 4;

	/**
	 * Rounds of {@link #deepenOnce}: each round starts from the best route so far, so two chains
	 * that only pay off together (Monkey Madness II and the Myreque quests, say) are found too.
	 */
	private static Climb deepen(Ctx ctx, double[] xp, Set<String> have, Climb winner, List<Action> candidates,
		Set<String> mandatory, Options o)
	{
		Climb best = winner;
		for (int round = 0; round < DEEP_ROUNDS; round++)
		{
			if (o.cancelled != null && o.cancelled.getAsBoolean())
			{
				break;
			}
			Climb next = deepenOnce(ctx, xp, have, best, candidates, mandatory, o, round == 0);
			if (next == best)
			{
				break;
			}
			best = next;
		}
		return best;
	}

	private static Climb deepenOnce(Ctx ctx, double[] xp, Set<String> have, Climb winner, List<Action> candidates,
		Set<String> mandatory, Options o, boolean fromEverything)
	{
		// rank by what the action (with its prerequisites) is worth on paper: XP at today's skill
		// prices minus its own hours. Big-XP quests deep in a chain score high even when adding
		// them alone to the current route does not pay off yet.
		double[] price = computePrices(ctx, xp);
		List<Object[]> scored = new ArrayList<>();
		for (Action c : candidates)
		{
			if (winner.plan.contains(c.id))
			{
				continue;
			}
			double value = 0;
			for (String id : closure(ctx, c.id, have))
			{
				if (winner.plan.contains(id))
				{
					continue;
				}
				Action a = ctx.actionById.get(id);
				for (Map.Entry<String, Double> e : a.xp.entrySet())
				{
					int sk = Xp.idx(e.getKey());
					if (sk >= 0)
					{
						value += e.getValue() * price[sk];
					}
				}
				value -= a.hours;
			}
			if (value > 0)
			{
				scored.add(new Object[]{c.id, -value});
			}
		}
		scored.sort(Comparator.comparingDouble(x -> (Double) x[1]));
		// actions that unlock a training method are worth trying whatever they score on paper
		Set<String> unlockers = new HashSet<>();
		for (Method m : ctx.methods)
		{
			unlockers.addAll(m.req.quests);
			unlockers.addAll(m.req.unlocks);
		}
		List<String> tryIds = new ArrayList<>();
		for (Action c : candidates)
		{
			if (!winner.plan.contains(c.id) && unlockers.contains(c.id))
			{
				tryIds.add(c.id);
			}
		}
		for (int i = 0; i < scored.size() && i < DEEP_TOP; i++)
		{
			if (!tryIds.contains((String) scored.get(i)[0]))
			{
				tryIds.add((String) scored.get(i)[0]);
			}
		}
		consumerTables(ctx); // build the shared cache before the threads start
		List<Climb> found = parallelMap(tryIds, id ->
		{
			if (o.cancelled != null && o.cancelled.getAsBoolean())
			{
				return null;
			}
			Set<String> lock = new LinkedHashSet<>(mandatory);
			lock.addAll(closure(ctx, id, have));
			Set<String> start = new LinkedHashSet<>(winner.plan);
			start.addAll(lock);
			Climb alt = climb(ctx, xp, have, start, candidates, lock, o);
			if (!fromEverything)
			{
				return alt;
			}
			// also from "everything", as planRoute does: bundles of quests are found from above
			Set<String> all = new LinkedHashSet<>(lock);
			for (Action c : candidates)
			{
				all.add(c.id);
			}
			Climb alt2 = climb(ctx, xp, have, all, candidates, lock, o);
			return alt2.best.stuck.size() <= alt.best.stuck.size() && alt2.best.time < alt.best.time ? alt2 : alt;
		});
		Climb best = winner;
		for (Climb alt : found)
		{
			if (alt != null && alt.best.stuck.size() <= best.best.stuck.size() && alt.best.time < best.best.time - MIN_IMPROVEMENT)
			{
				best = alt;
			}
		}
		return best;
	}

	private static Climb climb(Ctx ctx, double[] xp, Set<String> have, Set<String> start, List<Action> candidates,
		Set<String> mandatory, Options o)
	{
		return climb(ctx, xp, have, start, candidates, mandatory, o, o.maxPasses);
	}

	private static Climb climb(Ctx ctx, double[] xp, Set<String> have, Set<String> start, List<Action> candidates,
		Set<String> mandatory, Options o, int passes)
	{
		Set<String> plan = new LinkedHashSet<>(start);
		Sim best = simulate(ctx, xp, have, plan, false);
		for (int pass = 0; pass < passes; pass++)
		{
			boolean improved = false;
			for (Action c : candidates)
			{
				if (plan.contains(c.id))
				{
					continue;
				}
				if (o.cancelled != null && o.cancelled.getAsBoolean())
				{
					break;
				}
				Set<String> next = new LinkedHashSet<>(plan);
				next.addAll(closure(ctx, c.id, have));
				Sim r = simulate(ctx, xp, have, next, false);
				if (r.stuck.size() <= best.stuck.size() && r.time < best.time - MIN_IMPROVEMENT)
				{
					plan = next;
					best = r;
					improved = true;
				}
			}
			for (String id : new ArrayList<>(plan))
			{
				if (mandatory.contains(id) || !plan.contains(id))
				{
					continue;
				}
				if (o.cancelled != null && o.cancelled.getAsBoolean())
				{
					break;
				}
				Set<String> next = new LinkedHashSet<>(plan);
				for (String d : dependents(ctx, id, plan))
				{
					if (!mandatory.contains(d))
					{
						next.remove(d);
					}
				}
				Sim r = simulate(ctx, xp, have, next, false);
				if (r.stuck.size() <= best.stuck.size() && r.time <= best.time - MIN_IMPROVEMENT)
				{
					plan = next;
					best = r;
					improved = true;
				}
			}
			if (!improved)
			{
				break;
			}
		}
		Climb c = new Climb();
		c.plan = plan;
		c.best = best;
		return c;
	}

	/** "Is X worth it?": plan once with X forced in and once with X ruled out. */
	public static Model.Compare compareAction(Options o, String actionId)
	{
		Model.Compare out = new Model.Compare();
		out.actionId = actionId;
		if (o.doneIds.contains(actionId))
		{
			out.owned = true;
			return out;
		}
		List<String> others = new ArrayList<>(o.forceIds);
		others.remove(actionId);
		Options w = o.copy();
		w.forceIds = new ArrayList<>(others);
		w.forceIds.add(actionId);
		Model.Plan withIt = planRoute(w);
		Options wo = o.copy();
		wo.forceIds = new ArrayList<>(others);
		wo.banIds = new ArrayList<>(Collections.singletonList(actionId));
		Model.Plan without = planRoute(wo);
		Ctx ctx = buildContext(o.data, o.mode, o.settings, o.customMethods, o.disabledIds, null, Collections.singletonList(actionId));
		Action a = ctx.actionById.get(actionId);
		out.name = a != null ? a.name : actionId;
		out.kind = a != null ? a.kind : null;
		out.required = without.chosen.contains(actionId);
		out.withHours = withIt.totalHours;
		out.withoutHours = without.totalHours;
		out.saves = round2(without.totalHours - withIt.totalHours);
		for (Step s : withIt.steps)
		{
			if (actionId.equals(s.id))
			{
				out.costHours = round2(s.hours + s.goldHours);
				break;
			}
		}
		out.gp = a != null ? a.gp : 0;
		return out;
	}

	// ---------------------------------------------------------------- output

	static Model.Plan finalizePlan(Ctx ctx, double[] initXp, Set<String> have, Set<String> plan, Set<String> mandatory)
	{
		Sim run = simulate(ctx, initXp, have, plan, true);
		Map<String, Method> methodById = new HashMap<>();
		for (Method m : ctx.methods)
		{
			methodById.put(m.id, m);
		}
		double[] price = run.price;
		Model.Plan out = new Model.Plan();
		List<Step> steps = out.steps;
		for (LogEntry e : run.log)
		{
			Step last = steps.isEmpty() ? null : steps.get(steps.size() - 1);
			if ("train".equals(e.type) && last != null && "train".equals(last.kind) && last.id.equals(e.id))
			{
				last.hours += e.hours;
				last.goldHours += e.goldHours;
				last.helperHours += e.helperHours;
				e.used.forEach((k, v) -> last.used.merge(k, v, Double::sum));
				e.made.forEach((k, v) -> last.made.merge(k, v, Double::sum));
				e.shortfall.forEach((k, v) -> last.shortfall.merge(k, v, Double::sum));
				for (Map.Entry<String, Double> g : e.gains.entrySet())
				{
					last.gains.merge(g.getKey(), g.getValue(), Double::sum);
					last.from.putIfAbsent(g.getKey(), e.from.get(g.getKey()));
				}
				last.to.putAll(e.to);
				last.stockAfter = e.stock;
				last.bankAfter = e.bank;
				last.netGp += e.net;
				continue;
			}
			Step s = new Step();
			s.kind = e.type;
			s.id = e.id;
			s.hours = e.hours;
			s.goldHours = e.goldHours;
			s.helperHours = e.helperHours;
			s.gains.putAll(e.gains);
			s.from.putAll(e.from);
			s.to.putAll(e.to);
			if ("train".equals(e.type))
			{
				Method m = methodById.get(e.id);
				s.name = m.name;
				s.skill = m.skill;
				s.gph = e.gph;
				s.note = m.note;
				s.conf = m.conf;
				s.src = m.src;
				s.tags = new ArrayList<>(m.tags);
				s.used.putAll(e.used);
				s.shortfall.putAll(e.shortfall);
				s.made.putAll(e.made);
				s.custom = m.custom;
				s.stockAfter = e.stock;
				s.bankAfter = e.bank;
				s.netGp = e.net;
			}
			else
			{
				Action a = ctx.actionById.get(e.id);
				s.name = a.name;
				s.note = a.note;
				s.conf = a.conf;
				s.src = a.src;
				s.required = mandatory.contains(e.id);
			}
			steps.add(s);
		}
		reorderGear(ctx, steps, methodById);
		// quests, unlocks and gear don't change the stockpile: they show what the last training step left
		Map<String, Long> held = new LinkedHashMap<>();
		long coins = 0;
		for (Step s : steps)
		{
			if ("train".equals(s.kind))
			{
				held = s.stockAfter;
				coins = s.bankAfter;
			}
			else
			{
				s.stockAfter = held;
				s.bankAfter = coins;
			}
		}
		out.group = ctx.gim != null ? groupPlan(ctx, steps, run) : null;
		for (Step s : steps)
		{
			s.hours = round2(s.hours);
			s.goldHours = round2(s.goldHours);
			s.helperHours = round2(s.helperHours);
			if ("train".equals(s.kind))
			{
				double b = 0;
				for (Map.Entry<String, Double> g : s.gains.entrySet())
				{
					if (!g.getKey().equals(s.skill))
					{
						b += g.getValue() * price[Xp.idx(g.getKey())];
					}
				}
				s.bonusHours = round2(b);
			}
		}
		double questH = 0, unlockH = 0, gearH = 0, gold = 0;
		for (String l : new String[]{"High", "Medium", "Low", "Unknown"})
		{
			out.afk.put(l, 0.0);
		}
		for (Step s : steps)
		{
			gold += s.goldHours;
			if ("train".equals(s.kind))
			{
				out.bySkill.merge(s.skill, s.hours, Double::sum);
				Method am = methodById.get(s.id);
				out.afk.merge(am != null ? am.afkLevel : "Unknown", s.hours, Double::sum);
			}
			else if ("quest".equals(s.kind))
			{
				questH += s.hours;
			}
			else if ("gear".equals(s.kind))
			{
				gearH += s.hours;
				out.gearIds.add(s.id);
			}
			else
			{
				unlockH += s.hours;
			}
		}
		out.bySkill.replaceAll((k, v) -> round2(v));
		for (Map.Entry<String, Double> e : run.made.entrySet())
		{
			double left = run.stock.getOrDefault(e.getKey(), 0.0);
			double sold = run.sold.getOrDefault(e.getKey(), 0.0);
			Model.ItemTotal t = new Model.ItemTotal();
			Item it = ctx.items.get(e.getKey());
			t.name = it != null ? it.name : e.getKey();
			t.made = Math.round(e.getValue());
			t.used = Math.round(e.getValue() - left - sold);
			t.sold = Math.round(sold);
			t.left = Math.round(left);
			out.items.put(e.getKey(), t);
		}
		for (int i = 0; i < Xp.N; i++)
		{
			out.finalLevels.put(Xp.SKILLS[i], Xp.levelForXp(run.xp[i]));
			out.targets.put(Xp.SKILLS[i], ctx.target[i]);
		}
		out.mode = ctx.gim != null ? "gim" : ctx.mode;
		out.totalHours = round2(run.hours);
		out.score = round2(run.time);
		out.milestones.addAll(milestones(initXp, steps, run.xp, out.totalHours));
		out.training = round2(run.trainH);
		out.birdhouseHours = round2(run.birdH);
		out.birdhouseRuns = Math.round(run.birdRuns);
		out.herbRuns = Math.round(run.herbRuns);
		for (int i = 0; i < Xp.N; i++)
		{
			if (run.gatherXp[i] > 0)
			{
				out.gatherXp.put(Xp.SKILLS[i], (double) Math.round(run.gatherXp[i]));
			}
			if (run.birdXp[i] > 0)
			{
				out.birdhouseXp.put(Xp.SKILLS[i], (double) Math.round(run.birdXp[i]));
			}
		}
		out.afk.replaceAll((k, v) -> round2(v));
		out.quests = round2(questH);
		out.unlocks = round2(unlockH);
		out.gear = round2(gearH);
		out.gold = round2(gold);
		out.stuck = run.stuck;
		out.chosen.addAll(plan);
		out.price = price;
		return out;
	}

	static final int[] TOTAL_MARKS = {1000, 1250, 1500, 1750, 2000, 2100, 2200};
	static final int[] BASE_MARKS = {50, 60, 70, 80, 90};

	/**
	 * Milestones along the route: first 99, total level and base level marks. Hours are counted
	 * step by step (training + gold); anything only reached by bird house XP counts at the end.
	 * Same as the website.
	 */
	static List<Model.Milestone> milestones(double[] initXp, List<Step> steps, double[] finalXp, double totalHours)
	{
		int[] lv = new int[Xp.N];
		int[] fin = new int[Xp.N];
		for (int i = 0; i < Xp.N; i++)
		{
			lv[i] = Xp.levelForXp(initXp[i]);
			fin[i] = Xp.levelForXp(finalXp[i]);
		}
		List<Object[]> todo = new ArrayList<>();
		int t0 = sum(lv), b0 = min(lv), ft = sum(fin), fb = min(fin);
		for (int m : TOTAL_MARKS)
		{
			if (m > t0 && m <= ft)
			{
				todo.add(new Object[]{"total", m, "Total level " + m});
			}
		}
		for (int m : BASE_MARKS)
		{
			if (m > b0 && m <= fb)
			{
				todo.add(new Object[]{"base", m, "All skills " + m + "+"});
			}
		}
		boolean got99 = !(first99(lv) < 0 && first99(fin) >= 0);
		List<Model.Milestone> out = new ArrayList<>();
		double clock = 0;
		for (Step s : steps)
		{
			clock = Math.min(totalHours, clock + s.hours + s.goldHours);
			for (Map.Entry<String, Integer> e : s.to.entrySet())
			{
				int k = Xp.idx(e.getKey());
				if (k >= 0 && e.getValue() > lv[k])
				{
					lv[k] = e.getValue();
				}
			}
			if (!got99 && first99(lv) >= 0)
			{
				got99 = true;
				out.add(new Model.Milestone("First 99: " + Xp.SKILLS[first99(lv)], round2(clock)));
			}
			int t = sum(lv), b = min(lv);
			Object[] baseHit = null; // several base marks in one step: keep only the highest
			for (Iterator<Object[]> it = todo.iterator(); it.hasNext(); )
			{
				Object[] m = it.next();
				if (("total".equals(m[0]) ? t : b) < (int) m[1])
				{
					continue;
				}
				if ("base".equals(m[0]))
				{
					baseHit = m;
				}
				else
				{
					out.add(new Model.Milestone((String) m[2], round2(clock)));
				}
				it.remove();
			}
			if (baseHit != null)
			{
				out.add(new Model.Milestone((String) baseHit[2], round2(clock)));
			}
		}
		if (!got99)
		{
			out.add(new Model.Milestone("First 99: " + Xp.SKILLS[first99(fin)], totalHours));
		}
		Object[] lastBase = null;
		for (Object[] m : todo)
		{
			if ("base".equals(m[0]))
			{
				lastBase = m;
			}
		}
		for (Object[] m : todo)
		{
			if ("total".equals(m[0]) || m == lastBase)
			{
				out.add(new Model.Milestone((String) m[2], totalHours));
			}
		}
		return out;
	}

	private static int first99(int[] lv)
	{
		for (int i = 0; i < lv.length; i++)
		{
			if (lv[i] >= 99)
			{
				return i;
			}
		}
		return -1;
	}

	private static int sum(int[] a)
	{
		int t = 0;
		for (int v : a)
		{
			t += v;
		}
		return t;
	}

	private static int min(int[] a)
	{
		int m = Integer.MAX_VALUE;
		for (int v : a)
		{
			m = Math.min(m, v);
		}
		return m;
	}

	/**
	 * The simulation gets gear as soon as it can, but a fresh account buying an Amulet of torture
	 * before anything else reads oddly. Gear gives no XP, so show each piece just before the first
	 * step it speeds up (never after something that needs it). Totals don't change. Same as the website.
	 */
	static void reorderGear(Ctx ctx, List<Step> steps, Map<String, Method> methodById)
	{
		int n = steps.size();
		double[] key = new double[n];
		Map<String, Integer> pos = new HashMap<>();
		for (int i = 0; i < n; i++)
		{
			key[i] = i;
			pos.put(steps.get(i).id, i);
		}
		for (int i = 0; i < n; i++)
		{
			Step s = steps.get(i);
			if (!"gear".equals(s.kind))
			{
				continue;
			}
			Action g = ctx.actionById.get(s.id);
			if (g == null || (g.styles.isEmpty() && g.boosts.isEmpty()))
			{
				continue;
			}
			int t = -1;
			for (int j = i + 1; j < n && t < 0; j++)
			{
				Step o = steps.get(j);
				if (!"train".equals(o.kind))
				{
					if ("gear".equals(o.kind))
					{
						continue;
					}
					Action a = ctx.actionById.get(o.id);
					if (a != null && (a.req.unlocks.contains(s.id) || a.req.quests.contains(s.id)))
					{
						t = j;
					}
					continue;
				}
				Method m = methodById.get(o.id);
				if (m != null && gearHelps(g, m))
				{
					t = j;
				}
			}
			if (t < 0)
			{
				continue;
			}
			double k = t - 0.5 + i * 1e-6;
			for (String r : g.req.unlocks)
			{
				Integer p = pos.get(r);
				if (p != null)
				{
					k = Math.max(k, key[p] + 1e-7);
				}
			}
			key[i] = k;
		}
		List<Integer> idx = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			idx.add(i);
		}
		idx.sort((a, b) -> key[a] != key[b] ? Double.compare(key[a], key[b]) : Integer.compare(a, b));
		List<Step> order = new ArrayList<>();
		for (int i : idx)
		{
			order.add(steps.get(i));
		}
		steps.clear();
		steps.addAll(order);
	}

	private static boolean gearHelps(Action g, Method m)
	{
		if (m.gear != null && g.styles.contains(m.gear) && (!g.slayerOnly || m.slayer))
		{
			return true;
		}
		for (Model.Boost b : g.boosts)
		{
			if (b.skills.contains(m.skill) || b.methods.contains(m.id))
			{
				return true;
			}
		}
		return false;
	}

	/** Group Ironman: which helper job covers each step's supplies, and who does which job. */
	static GroupTask groupTaskFor(Ctx ctx, Step s)
	{
		String want = "gear".equals(s.kind) ? "gear" : !"train".equals(s.kind) ? "items" : null;
		if (want == null)
		{
			for (GroupTask t : ctx.groupTasks)
			{
				if (t.re.matcher(s.id).find())
				{
					return t;
				}
			}
			for (GroupTask t : ctx.groupTasks)
			{
				if (t.skills.contains(s.skill))
				{
					return t;
				}
			}
			want = "general";
		}
		for (GroupTask t : ctx.groupTasks)
		{
			if (t.id.equals(want))
			{
				return t;
			}
		}
		return null;
	}

	static Model.Group groupPlan(Ctx ctx, List<Step> steps, Sim run)
	{
		int helpers = ctx.gim.helpers;
		Map<String, Method> methodById = new HashMap<>();
		for (Method m : ctx.methods)
		{
			methodById.put(m.id, m);
		}
		Map<String, Model.Job> jobs = new LinkedHashMap<>();
		double clock = 0; // main account hours at the start of each step
		for (Step s : steps)
		{
			if (s.helperHours > 0)
			{
				GroupTask t = groupTaskFor(ctx, s);
				if (t != null)
				{
					s.helperTask = t.id;
					Model.Job j = jobs.get(t.id);
					if (j == null)
					{
						j = new Model.Job();
						j.id = t.id;
						j.name = t.name;
						j.detail = t.detail;
						j.helperSkills = new ArrayList<>(t.helperSkills);
						j.neededAt = clock;
						jobs.put(t.id, j);
					}
					j.hours += s.helperHours;
					// items the helpers hand over: what this step uses beyond the stockpile, in the
					// helpers' share of its supply gathering
					double f = s.helperHours / (s.helperHours + s.goldHours);
					for (Map.Entry<String, Double> it : s.shortfall.entrySet())
					{
						j.items.merge(it.getKey(), it.getValue() * f, Double::sum);
					}
					Method gm = "train".equals(s.kind) ? methodById.get(s.id) : null;
					if (gm != null)
					{
						for (Map.Entry<String, Double> e : gm.gatherXp.entrySet())
						{
							if (e.getValue() > 0)
							{
								j.xp.merge(e.getKey(), e.getValue() * s.helperHours, Double::sum);
							}
						}
					}
					if (!j.forSteps.contains(s.name))
					{
						j.forSteps.add(s.name);
					}
				}
			}
			clock += s.hours + s.goldHours;
		}
		List<Model.Job> list = new ArrayList<>(jobs.values());
		list.sort((a, b) -> Double.compare(b.hours, a.hours)); // stable, like the website's sort
		double total = 0;
		for (Model.Job j : list)
		{
			total += j.hours;
		}
		double fair = total / helpers;
		Model.Group g = new Model.Group();
		g.helpers = helpers;
		g.share = ctx.gim.share;
		for (int i = 0; i < helpers; i++)
		{
			Model.HelperAccount a = new Model.HelperAccount();
			a.n = i + 1;
			g.accounts.add(a);
		}
		for (Model.Job j : list)
		{
			double left = j.hours;
			while (left > 0.005)
			{
				Model.HelperAccount a = g.accounts.get(0);
				for (Model.HelperAccount x : g.accounts)
				{
					if (x.hours < a.hours)
					{
						a = x;
					}
				}
				double room = fair - a.hours;
				double give = a.hours + left <= fair + 1e-6 || room < 1 ? left : room;
				Model.JobShare have = null;
				for (Model.JobShare x : a.jobs)
				{
					if (x.id.equals(j.id))
					{
						have = x;
					}
				}
				if (have != null)
				{
					have.hours += give;
				}
				else
				{
					have = new Model.JobShare();
					have.id = j.id;
					have.name = j.name;
					have.hours = give;
					a.jobs.add(have);
				}
				a.hours += give;
				left -= give;
			}
		}
		// each helper's list in the order the main needs it
		Map<String, Double> at = new HashMap<>();
		for (Model.Job j : list)
		{
			at.put(j.id, j.neededAt);
		}
		for (Model.HelperAccount a : g.accounts)
		{
			a.jobs.sort(Comparator.comparingDouble(x -> at.get(x.id)));
			a.hours = round2(a.hours);
			for (Model.JobShare x : a.jobs)
			{
				x.hours = round2(x.hours);
			}
		}
		g.helperHours = round2(run.helperH);
		g.supplyHours = round2(run.supplyH);
		g.mainSupplyHours = round2(run.supplyH - run.helperH);
		g.saved = round2(run.helperH);
		for (Model.Job j : list)
		{
			j.hours = round2(j.hours);
			j.neededAt = round2(j.neededAt);
			j.items.entrySet().removeIf(e -> e.getValue() < 1);
			j.items.replaceAll((k, v) -> (double) Math.round(v));
			j.xp.entrySet().removeIf(e -> e.getValue() < 1);
			j.xp.replaceAll((k, v) -> (double) Math.round(v));
			g.jobs.add(j);
		}
		return g;
	}

	public static double round2(double n)
	{
		return Math.round(n * 100) / 100.0;
	}

	/**
	 * Quick "is this gear worth it" ranking from a finished plan: hours each piece would save on
	 * that plan's training steps (all else equal), minus the hours it takes to get.
	 */
	public static List<Model.GearRank> rankGear(PlannerData data, String mode, Settings s, List<JsonObject> custom,
		List<Step> steps, Collection<String> owned, Collection<String> chosen)
	{
		Ctx ctx = buildContext(data, mode, s, custom, null, null, null);
		Map<String, Method> byId = new HashMap<>();
		for (Method m : ctx.methods)
		{
			byId.put(m.id, m);
		}
		List<Model.GearRank> out = new ArrayList<>();
		for (Action g : ctx.gear)
		{
			Set<String> base = new HashSet<>(owned);
			base.addAll(chosen);
			base.remove(g.id);
			Set<String> withIt = new HashSet<>(base);
			withIt.add(g.id);
			GearMults gb = gearMults(ctx, base), gw = gearMults(ctx, withIt);
			double saves = 0;
			Set<String> helped = new LinkedHashSet<>();
			for (Step st : steps)
			{
				if (!"train".equals(st.kind))
				{
					continue;
				}
				Method m = byId.get(st.id);
				if (m == null)
				{
					continue;
				}
				Bst bb = boostFor(m, gb), bw = boostFor(m, gw);
				double f = 1 - (bb.g * bb.rate * bb.xp) / (bw.g * bw.rate * bw.xp);
				double sv = st.hours * f;
				double gph = m.gph.at(m.lo);
				if (bw.yield != bb.yield && gph > 0)
				{
					sv += st.hours * gph * (bw.yield - bb.yield) / ctx.rate;
				}
				if (bw.yield != bb.yield && !m.yieldsInGph)
				{
					double v = 0;
					for (Flow y : m.yields)
					{
						v += y.v.at(m.lo) * ctx.price(y.item);
					}
					sv += st.hours * v * (bw.yield - bb.yield) / ctx.rate;
				}
				if (bw.cost != bb.cost && st.goldHours > 0)
				{
					sv += st.goldHours * (1 - bw.cost / bb.cost);
				}
				if (sv > 0.01)
				{
					saves += sv;
					helped.add(m.skill);
				}
			}
			double cost = g.hours + g.gp / ctx.rate;
			Model.GearRank r = new Model.GearRank();
			r.id = g.id;
			r.name = g.name;
			r.tier = g.tier != null ? g.tier : "mid";
			r.conf = g.conf;
			r.note = g.note;
			r.src = g.src;
			r.cost = round2(cost);
			r.gp = g.gp;
			r.saves = round2(saves);
			r.net = round2(saves - cost);
			r.helps = new ArrayList<>(helped);
			r.owned = owned.contains(g.id);
			r.inPlan = chosen.contains(g.id);
			out.add(r);
		}
		return out;
	}

	/**
	 * XP per hour the data expects for a method at a level, with the player's gear and pace.
	 * 0 if the method is unknown or not usable in this mode.
	 */
	public static double expectedXph(PlannerData data, String mode, Settings s, String methodId, int level, Set<String> have)
	{
		Ctx ctx = buildContext(data, mode, s, null, null, null, null);
		for (Method m : ctx.methods)
		{
			if (m.id.equals(methodId))
			{
				Bst b = boostFor(m, gearMults(ctx, have));
				return m.xph.at(Math.max(m.lo, Math.min(m.hi - 1, level))) * b.g * b.rate * b.xp;
			}
		}
		return 0;
	}

	/** Every action (quest, unlock, gear, boss unique) prepared for a mode, for pickers in the UI. */
	public static Ctx contextForLists(PlannerData data, String mode, Settings s)
	{
		List<String> all = new ArrayList<>();
		for (JsonObject u : data.uniques)
		{
			all.add(str(u, "id"));
		}
		return buildContext(data, mode, s, null, null, null, all);
	}

	/** Methods usable in a mode (built-in and the player's own), for the What if picker. */
	public static List<Model.MethodInfo> methodChoices(Options o)
	{
		Ctx ctx = buildContext(o.data, o.mode, o.settings, o.customMethods, null, null, null);
		List<Model.MethodInfo> out = new ArrayList<>();
		for (Method m : ctx.methods)
		{
			Model.MethodInfo i = new Model.MethodInfo();
			i.id = m.id;
			i.name = m.name;
			i.skill = m.skill;
			i.lo = m.lo;
			i.hi = m.hi;
			out.add(i);
		}
		return out;
	}

	/**
	 * Port of the website's estimateMethod: hours, XP (main and side), items made and used, and
	 * coins for training one method from a level to another, with the gear in gearIds.
	 */
	public static Model.Estimate estimateMethod(Options o, String methodId, int from, int to, Collection<String> gearIds)
	{
		Ctx ctx = buildContext(o.data, o.mode, o.settings, o.customMethods, null, null, null);
		Method m = null;
		for (Method x : ctx.methods)
		{
			if (x.id.equals(methodId))
			{
				m = x;
			}
		}
		if (m == null)
		{
			return null;
		}
		int a = Math.max(m.lo, Math.min(98, from));
		int b = Math.min(m.hi, Math.max(a + 1, to));
		Bst bst = boostFor(m, gearMults(ctx, new HashSet<>(gearIds == null ? Collections.emptyList() : gearIds)));
		double g = bst.g * bst.rate;
		Model.Estimate e = new Model.Estimate();
		e.id = m.id;
		e.name = m.name;
		e.skill = m.skill;
		e.from = a;
		e.to = b;
		e.gearMult = g * bst.xp;
		Map<String, Double> xp = new LinkedHashMap<>(), made = new LinkedHashMap<>(), used = new LinkedHashMap<>();
		double hours = 0, gp = 0;
		for (int L = a; L < b; L++)
		{
			double rate = m.xph.at(L) * g * bst.xp;
			if (!(rate > 0))
			{
				continue;
			}
			double span = Xp.xpForLevel(L + 1) - Xp.xpForLevel(L);
			double h = span / rate;
			hours += h;
			xp.merge(m.skill, span, Double::sum);
			for (Also al : m.also)
			{
				xp.merge(al.skill, al.xph.at(L) * g * h, Double::sum);
			}
			for (Flow y : m.yields)
			{
				made.merge(y.item, Math.max(0, y.v.at(L)) * bst.yield * h, Double::sum);
			}
			for (Flow c : m.consumes)
			{
				used.merge(c.item, Math.max(0, c.v.at(L)) * h, Double::sum);
			}
			gp += gphAt(m, L, bst) * h;
		}
		e.hours = round2(hours);
		e.gp = Math.round(gp);
		for (Map.Entry<String, Double> x : xp.entrySet())
		{
			e.xp.put(x.getKey(), Math.round(x.getValue()));
		}
		fillItems(ctx, made, e.made, e.madeValue);
		fillItems(ctx, used, e.used, e.usedValue);
		return e;
	}

	private static void fillItems(Ctx ctx, Map<String, Double> in, Map<String, Model.ItemTotal> out, Map<String, Long> value)
	{
		for (Map.Entry<String, Double> x : in.entrySet())
		{
			Item it = ctx.items.get(x.getKey());
			Model.ItemTotal t = new Model.ItemTotal();
			t.name = it != null ? it.name : x.getKey();
			t.made = Math.round(x.getValue());
			out.put(x.getKey(), t);
			value.put(x.getKey(), Math.round(x.getValue() * (it != null ? it.price : 0)));
		}
	}
}
