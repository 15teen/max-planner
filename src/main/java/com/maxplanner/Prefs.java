package com.maxplanner;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.maxplanner.engine.Model;
import com.maxplanner.engine.Xp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.client.config.ConfigManager;

/**
 * The player's choices, saved in RuneLite's settings. Settings, wishlist and methods are shared
 * by all your accounts; things you tick as done and your bank's item names are saved per account.
 */
class Prefs
{
	static final String GROUP = "maxplanner";

	private final ConfigManager config;
	private final Gson gson;

	Prefs(ConfigManager config, Gson gson)
	{
		this.config = config;
		this.gson = gson;
	}

	private String get(String key, String def)
	{
		String v = config.getConfiguration(GROUP, key);
		return v == null ? def : v;
	}

	private void set(String key, String v)
	{
		config.setConfiguration(GROUP, key, v);
	}

	private String getAcc(String key)
	{
		String v = config.getRSProfileConfiguration(GROUP, key);
		return v == null ? "" : v;
	}

	private void setAcc(String key, String v)
	{
		config.setRSProfileConfiguration(GROUP, key, v);
	}

	private static Set<String> split(String s)
	{
		return s == null || s.isEmpty() ? new LinkedHashSet<>() : new LinkedHashSet<>(Arrays.asList(s.split(",")));
	}

	private static String join(Set<String> s)
	{
		return s.stream().filter(x -> !x.isEmpty()).collect(Collectors.joining(","));
	}

	/** "auto" (from the account), "normal", "iron" or "gim" (Group Ironman: main + helpers). */
	String mode()
	{
		return get("mode", "auto");
	}

	void mode(String v)
	{
		set("mode", v);
	}

	List<String> goals()
	{
		List<String> g = new ArrayList<>(split(get("goals", "max")));
		return g.isEmpty() ? new ArrayList<>(Arrays.asList("max")) : g;
	}

	void goals(List<String> v)
	{
		set("goals", String.join(",", v));
	}

	Model.Settings settings()
	{
		Model.Settings s = new Model.Settings();
		s.gpRate = num("gpRate", s.gpRate);
		s.ironGpRate = num("ironGpRate", s.ironGpRate);
		s.allowTick = Boolean.parseBoolean(get("allowTick", "false"));
		s.allowWildy = Boolean.parseBoolean(get("allowWildy", "false"));
		s.autoQuests = Boolean.parseBoolean(get("autoQuests", "true"));
		s.methodMult = paces();
		s.groupHelpers = (int) Math.max(1, Math.min(4, num("groupHelpers", 1)));
		s.helperShare = Math.max(0.25, Math.min(1, num("helperShare", 1)));
		s.afkWeight = Math.max(0, Math.min(0.8, num("afkWeight", 0)));
		return s;
	}

	void settings(Model.Settings s)
	{
		set("gpRate", String.valueOf((long) s.gpRate));
		set("ironGpRate", String.valueOf((long) s.ironGpRate));
		set("allowTick", String.valueOf(s.allowTick));
		set("allowWildy", String.valueOf(s.allowWildy));
		set("autoQuests", String.valueOf(s.autoQuests));
		set("groupHelpers", String.valueOf(s.groupHelpers));
		set("helperShare", String.valueOf(s.helperShare));
		set("afkWeight", String.valueOf(s.afkWeight));
	}

	private double num(String key, double def)
	{
		try
		{
			double v = Double.parseDouble(get(key, String.valueOf(def)));
			return v > 0 ? v : def;
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	boolean replanOnLevelUp()
	{
		return Boolean.parseBoolean(get("replanOnLevelUp", "true"));
	}

	void replanOnLevelUp(boolean v)
	{
		set("replanOnLevelUp", String.valueOf(v));
	}

	Set<String> wishlist()
	{
		return split(get("wishlist", ""));
	}

	void wishlist(Set<String> v)
	{
		set("wishlist", join(v));
	}

	/** Gear goals ticked in Gear setups that the planner has no data for (names, '|' separated). */
	Set<String> itemWish()
	{
		String s = get("itemWish", "");
		return s.isEmpty() ? new LinkedHashSet<>() : new LinkedHashSet<>(Arrays.asList(s.split("\\|")));
	}

	void itemWish(Set<String> v)
	{
		set("itemWish", String.join("|", v));
	}

	Set<String> disabled()
	{
		return split(get("disabledMethods", ""));
	}

	void disabled(Set<String> v)
	{
		set("disabledMethods", join(v));
	}

	List<JsonObject> customMethods()
	{
		List<JsonObject> out = new ArrayList<>();
		try
		{
			JsonArray a = gson.fromJson(get("customMethods", "[]"), JsonArray.class);
			for (JsonElement e : a)
			{
				out.add(e.getAsJsonObject());
			}
		}
		catch (RuntimeException e)
		{
			// bad saved value: start empty
		}
		return out;
	}

	void customMethods(List<JsonObject> v)
	{
		JsonArray a = new JsonArray();
		v.forEach(a::add);
		set("customMethods", gson.toJson(a));
	}

	/** Quests/unlocks/gear ticked by hand, for the logged-in account. */
	Set<String> manualDone()
	{
		return split(getAcc("manualDone"));
	}

	void manualDone(Set<String> v)
	{
		setAcc("manualDone", join(v));
	}

	/** Lower-case item name -> quantity last seen in the bank, for the logged-in account. */
	Map<String, Long> bankItems()
	{
		return itemsAt("bankNames");
	}

	/** Group Ironman: item name -> quantity last seen in the group storage. */
	Map<String, Long> groupItems()
	{
		return itemsAt("groupNames");
	}

	void groupItems(Map<String, Long> v)
	{
		itemsAt("groupNames", v);
	}

	private Map<String, Long> itemsAt(String key)
	{
		Map<String, Long> m = new LinkedHashMap<>();
		for (String x : getAcc(key).split("\n"))
		{
			if (x.isEmpty())
			{
				continue;
			}
			int tab = x.lastIndexOf('\t');
			long q = 1;
			if (tab > 0)
			{
				try
				{
					q = Long.parseLong(x.substring(tab + 1));
				}
				catch (NumberFormatException e)
				{
					q = 1;
				}
				x = x.substring(0, tab);
			}
			m.merge(x, q, Long::sum);
		}
		return m;
	}

	void bankItems(Map<String, Long> v)
	{
		itemsAt("bankNames", v);
	}

	private void itemsAt(String key, Map<String, Long> v)
	{
		StringBuilder b = new StringBuilder();
		v.forEach((k, q) -> b.append(k).append('\t').append(q).append('\n'));
		setAcc(key, b.toString());
	}

	/** Group Ironman, per account: "main", or "h1".."h4" for a helper account. */
	String groupRole()
	{
		String v = getAcc("groupRole");
		return v.isEmpty() ? "main" : v;
	}

	void groupRole(String v)
	{
		setAcc("groupRole", v);
	}

	/** Group Ironman: the main's last group plan (shared by all accounts on this computer). */
	static final class SavedGroup
	{
		long savedAt;
		double totalHours, soloHours;
		String goal;
		Model.Group group;
	}

	SavedGroup lastGroup()
	{
		String v = get("lastGroup", "");
		if (v.isEmpty())
		{
			return null;
		}
		try
		{
			return gson.fromJson(v, SavedGroup.class);
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	void lastGroup(SavedGroup g)
	{
		set("lastGroup", gson.toJson(g));
	}

	/** Hours played per day, for the finish date. */
	double hoursPerDay()
	{
		return Math.max(0.5, Math.min(24, num("hoursPerDay", 3)));
	}

	void hoursPerDay(double v)
	{
		set("hoursPerDay", String.valueOf(v));
	}

	/** After planning, search harder for better quest/unlock choices in the background. */
	boolean deepSearch()
	{
		return Boolean.parseBoolean(get("deepSearch", "true"));
	}

	void deepSearch(boolean v)
	{
		set("deepSearch", String.valueOf(v));
	}

	/** Box on the game screen with the current step. */
	boolean overlay()
	{
		return Boolean.parseBoolean(get("overlay", "false"));
	}

	void overlay(boolean v)
	{
		set("overlay", String.valueOf(v));
	}

	/** Bird house runs in the background while training. */
	boolean birdhouses()
	{
		return Boolean.parseBoolean(get("birdhouses", "true"));
	}

	void birdhouses(boolean v)
	{
		set("birdhouses", String.valueOf(v));
	}

	/** Use logs, fish, runes, bones and coins you already have. */
	boolean countBank()
	{
		return Boolean.parseBoolean(get("countBank", "true"));
	}

	void countBank(boolean v)
	{
		set("countBank", String.valueOf(v));
	}

	/** Your own level target per skill (Xp.SKILLS order), for the "custom" goal. */
	int[] customTargets()
	{
		int[] t = new int[Xp.N];
		Arrays.fill(t, 99);
		String[] parts = get("customTargets", "").split(",");
		for (int i = 0; i < Math.min(parts.length, Xp.N); i++)
		{
			try
			{
				t[i] = Math.max(1, Math.min(99, Integer.parseInt(parts[i].trim())));
			}
			catch (NumberFormatException e)
			{
				// keep 99
			}
		}
		return t;
	}

	void customTargets(int[] t)
	{
		set("customTargets", Arrays.stream(t).mapToObj(String::valueOf).collect(Collectors.joining(",")));
	}

	/** Your own pace per method id (1 = the planner's rate). */
	Map<String, Double> paces()
	{
		Map<String, Double> m = new LinkedHashMap<>();
		try
		{
			JsonObject o = gson.fromJson(get("paces", "{}"), JsonObject.class);
			for (Map.Entry<String, JsonElement> e : o.entrySet())
			{
				double v = e.getValue().getAsDouble();
				if (v > 0)
				{
					m.put(e.getKey(), v);
				}
			}
		}
		catch (RuntimeException e)
		{
			// bad saved value: start empty
		}
		return m;
	}

	void paces(Map<String, Double> m)
	{
		JsonObject o = new JsonObject();
		m.forEach(o::addProperty);
		set("paces", gson.toJson(o));
	}
}
