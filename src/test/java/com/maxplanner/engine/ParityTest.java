package com.maxplanner.engine;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The Java planner must give the same plans as the website (tools/reference-plans.mjs). */
public class ParityTest
{
	static final Gson GSON = new Gson();

	static PlannerData data()
	{
		return PlannerData.load(GSON, ParityTest.class.getResourceAsStream("/com/maxplanner/planner-data.json"));
	}

	static List<String> list(JsonObject o, String k)
	{
		List<String> out = new ArrayList<>();
		if (o.has(k))
		{
			for (JsonElement e : o.getAsJsonArray(k))
			{
				out.add(e.getAsString());
			}
		}
		return out;
	}

	@Test
	public void matchesWebsite()
	{
		PlannerData data = data();
		JsonArray ref = GSON.fromJson(new InputStreamReader(ParityTest.class.getResourceAsStream("/com/maxplanner/reference-plans.json"), StandardCharsets.UTF_8), JsonArray.class);
		for (JsonElement e : ref)
		{
			JsonObject s = e.getAsJsonObject();
			Planner.Options o = new Planner.Options();
			o.data = data;
			o.mode = s.get("mode").getAsString();
			o.xp = new double[Xp.N];
			JsonObject xp = s.getAsJsonObject("xp");
			for (int i = 0; i < Xp.N; i++)
			{
				o.xp[i] = xp.get(Xp.SKILLS[i]).getAsDouble();
			}
			o.doneIds = list(s, "doneIds");
			o.forceIds = list(s, "forceIds");
			o.disabledIds = list(s, "disabledIds");
			if (s.has("goals"))
			{
				o.goals = list(s, "goals");
			}
			if (s.has("settings"))
			{
				JsonObject st = s.getAsJsonObject("settings");
				for (Map.Entry<String, JsonElement> x : st.entrySet())
				{
					switch (x.getKey())
					{
						case "allowTick": o.settings.allowTick = x.getValue().getAsBoolean(); break;
						case "allowWildy": o.settings.allowWildy = x.getValue().getAsBoolean(); break;
						case "autoQuests": o.settings.autoQuests = x.getValue().getAsBoolean(); break;
						case "gpRate": o.settings.gpRate = x.getValue().getAsDouble(); break;
						case "ironGpRate": o.settings.ironGpRate = x.getValue().getAsDouble(); break;
					}
				}
			}
			o.chainSearch = s.has("chainSearch") && s.get("chainSearch").getAsBoolean();
			long t = System.currentTimeMillis();
			Model.Plan p = Planner.planRoute(o);
			String name = s.get("name").getAsString();
			System.out.println(name + ": java " + p.totalHours + " h, website " + s.get("totalHours").getAsDouble() + " h, " + (System.currentTimeMillis() - t) + " ms");
			assertEquals(name + " chosen", new HashSet<>(list(s, "chosen")), new HashSet<>(p.chosen));
			assertEquals(name + " total", s.get("totalHours").getAsDouble(), p.totalHours, 0.02);
			JsonArray steps = s.getAsJsonArray("steps");
			assertEquals(name + " step count", steps.size(), p.steps.size());
			for (int i = 0; i < steps.size(); i++)
			{
				JsonArray st = steps.get(i).getAsJsonArray();
				assertEquals(name + " step " + i, st.get(0).getAsString(), p.steps.get(i).id);
				assertEquals(name + " step hours " + i, st.get(1).getAsDouble(), p.steps.get(i).hours, 0.02);
			}
			List<Model.GearRank> g = Planner.rankGear(data, o.mode, o.settings, null, p.steps, o.doneIds, p.gearIds);
			JsonArray rg = s.getAsJsonArray("gear");
			assertEquals(rg.size(), g.size());
			for (int i = 0; i < rg.size(); i++)
			{
				JsonArray r = rg.get(i).getAsJsonArray();
				assertEquals(name + " gear " + r.get(0), r.get(2).getAsDouble(), g.get(i).net, 0.02);
			}
			assertTrue(p.stuck.isEmpty() == (s.getAsJsonArray("stuck").size() == 0));
		}
	}
}
