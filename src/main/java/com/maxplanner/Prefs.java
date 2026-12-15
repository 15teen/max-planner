package com.maxplanner;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.maxplanner.engine.Model;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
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

	/** "auto" (from the account), "normal" or "iron". */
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
		return s;
	}

	void settings(Model.Settings s)
	{
		set("gpRate", String.valueOf((long) s.gpRate));
		set("ironGpRate", String.valueOf((long) s.ironGpRate));
		set("allowTick", String.valueOf(s.allowTick));
		set("allowWildy", String.valueOf(s.allowWildy));
		set("autoQuests", String.valueOf(s.autoQuests));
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

	/** Lower-case item names last seen in the bank, for the logged-in account. */
	Set<String> bankNames()
	{
		Set<String> s = new LinkedHashSet<>();
		for (String x : getAcc("bankNames").split("\n"))
		{
			if (!x.isEmpty())
			{
				s.add(x);
			}
		}
		return s;
	}

	void bankNames(Set<String> v)
	{
		setAcc("bankNames", String.join("\n", v));
	}
}
