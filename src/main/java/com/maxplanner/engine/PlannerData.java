package com.maxplanner.engine;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The website's data files (methods, quests, unlocks, items, gear, goals, bosses, uniques, AFK),
 * exported to planner-data.json by tools/export-data.mjs. Raw JSON is kept and prepared per mode
 * by the planner, exactly like the website does.
 */
public final class PlannerData
{
	public final List<JsonObject> methods = new ArrayList<>();
	public final List<JsonObject> quests = new ArrayList<>();
	public final List<JsonObject> unlocks = new ArrayList<>();
	public final List<JsonObject> gear = new ArrayList<>();
	public final List<JsonObject> uniques = new ArrayList<>();
	public final List<JsonObject> bosses = new ArrayList<>();
	/** Group Ironman helper jobs, in match order (data/group.js). */
	public final List<JsonObject> groupTasks = new ArrayList<>();
	/** Gear setups (display only): Slayer progression by style, recommended gear per boss. */
	public final List<JsonObject> slayerSetups = new ArrayList<>();
	public final List<JsonObject> bossSetups = new ArrayList<>();
	/** Setup item name -> the drops/gear ids it needs ("id*3" = three of that drop). */
	public JsonObject setupLinks = new JsonObject();
	public final List<Model.Item> items = new ArrayList<>();
	public final Map<String, Model.Goal> goals = new LinkedHashMap<>();
	/** method id -> [rating, seconds or null, note] */
	public final Map<String, JsonArray> afk = new LinkedHashMap<>();

	public static PlannerData load(Gson gson, InputStream in)
	{
		try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8))
		{
			return from(gson.fromJson(r, JsonObject.class));
		}
		catch (java.io.IOException e)
		{
			throw new IllegalStateException("Could not read planner data", e);
		}
	}

	public static PlannerData from(JsonObject root)
	{
		PlannerData d = new PlannerData();
		addAll(root, "methods", d.methods);
		addAll(root, "quests", d.quests);
		addAll(root, "unlocks", d.unlocks);
		addAll(root, "gear", d.gear);
		addAll(root, "uniques", d.uniques);
		addAll(root, "bosses", d.bosses);
		addAll(root, "groupTasks", d.groupTasks);
		addAll(root, "slayerSetups", d.slayerSetups);
		addAll(root, "bossSetups", d.bossSetups);
		if (root.has("setupLinks"))
		{
			d.setupLinks = root.getAsJsonObject("setupLinks");
		}
		if (root.has("items"))
		{
			for (JsonElement e : root.getAsJsonArray("items"))
			{
				JsonObject o = e.getAsJsonObject();
				Model.Item it = new Model.Item();
				it.id = str(o, "id");
				it.name = str(o, "name");
				it.price = num(o, "price", 0);
				it.untradeable = o.has("untradeable") && o.get("untradeable").getAsBoolean();
				d.items.add(it);
			}
		}
		if (root.has("goals"))
		{
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("goals").entrySet())
			{
				JsonObject o = e.getValue().getAsJsonObject();
				Model.Goal g = new Model.Goal();
				g.id = e.getKey();
				g.name = str(o, "name");
				g.all99 = bool(o, "all99");
				g.allQuests = bool(o, "allQuests");
				if (o.has("levels"))
				{
					for (Map.Entry<String, JsonElement> l : o.getAsJsonObject("levels").entrySet())
					{
						g.levels.put(l.getKey(), l.getValue().getAsInt());
					}
				}
				g.force.addAll(strings(o, "force"));
				d.goals.put(g.id, g);
			}
		}
		if (root.has("afk"))
		{
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("afk").entrySet())
			{
				d.afk.put(e.getKey(), e.getValue().getAsJsonArray());
			}
		}
		return d;
	}

	/** AFK rating of a method: {level, seconds or "", note}. Combat styles share one row. */
	public String[] afkFor(String methodId)
	{
		JsonArray a = afk.get(methodId);
		if (a == null)
		{
			a = afk.get(methodId.replaceAll("_(attack|strength|defence|ranged|magic)$", ""));
		}
		if (a == null)
		{
			return new String[]{"Unknown", "", ""};
		}
		String sec = a.size() > 1 && !a.get(1).isJsonNull() ? a.get(1).getAsString() : "";
		String note = a.size() > 2 && !a.get(2).isJsonNull() ? a.get(2).getAsString() : "";
		return new String[]{a.get(0).getAsString(), sec, note};
	}

	private static void addAll(JsonObject root, String key, List<JsonObject> out)
	{
		if (!root.has(key))
		{
			return;
		}
		for (JsonElement e : root.getAsJsonArray(key))
		{
			out.add(e.getAsJsonObject());
		}
	}

	// ---- small JSON helpers (also used by the planner) ----

	static boolean has(JsonObject o, String k)
	{
		return o.has(k) && !o.get(k).isJsonNull();
	}

	public static String str(JsonObject o, String k)
	{
		return has(o, k) ? o.get(k).getAsString() : null;
	}

	public static double num(JsonObject o, String k, double d)
	{
		return has(o, k) ? o.get(k).getAsDouble() : d;
	}

	static boolean bool(JsonObject o, String k)
	{
		return has(o, k) && o.get(k).getAsBoolean();
	}

	static List<String> strings(JsonObject o, String k)
	{
		List<String> out = new ArrayList<>();
		if (has(o, k) && o.get(k).isJsonArray())
		{
			for (JsonElement e : o.getAsJsonArray(k))
			{
				out.add(e.getAsString());
			}
		}
		return out;
	}

	static Map<String, Double> numMap(JsonObject o, String k)
	{
		Map<String, Double> out = new LinkedHashMap<>();
		if (has(o, k) && o.get(k).isJsonObject())
		{
			for (Map.Entry<String, JsonElement> e : o.getAsJsonObject(k).entrySet())
			{
				if (!e.getValue().isJsonNull())
				{
					out.put(e.getKey(), e.getValue().getAsDouble());
				}
			}
		}
		return out;
	}
}
