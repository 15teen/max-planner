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
			if (s.has("customTargets"))
			{
				JsonObject ct = s.getAsJsonObject("customTargets");
				o.customTargets = new int[Xp.N];
				for (int i = 0; i < Xp.N; i++)
				{
					o.customTargets[i] = ct.has(Xp.SKILLS[i]) ? ct.get(Xp.SKILLS[i]).getAsInt() : 1;
				}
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
						case "groupHelpers": o.settings.groupHelpers = x.getValue().getAsInt(); break;
						case "helperShare": o.settings.helperShare = x.getValue().getAsDouble(); break;
						case "afkWeight": o.settings.afkWeight = x.getValue().getAsDouble(); break;
						case "birdhouses": o.birdhouses = x.getValue().getAsBoolean(); break;
						case "priceMult":
							for (Map.Entry<String, JsonElement> pm : x.getValue().getAsJsonObject().entrySet())
							{
								o.settings.priceMult.put(pm.getKey(), pm.getValue().getAsDouble());
							}
							break;
					}
				}
			}
			o.chainSearch = s.has("chainSearch") && s.get("chainSearch").getAsBoolean();
			long t = System.currentTimeMillis();
			Model.Plan p = Planner.planRoute(o);
			if (s.has("learn"))
			{
				p = Planner.learnPrices(o, p, s.get("learn").getAsInt());
			}
			String name = s.get("name").getAsString();
			System.out.println(name + ": java " + p.totalHours + " h, website " + s.get("totalHours").getAsDouble() + " h, " + (System.currentTimeMillis() - t) + " ms");
			assertEquals(name + " chosen", new HashSet<>(list(s, "chosen")), new HashSet<>(p.chosen));
			assertEquals(name + " total", s.get("totalHours").getAsDouble(), p.totalHours, 0.02);
			assertEquals(name + " score", s.get("score").getAsDouble(), p.score, 0.02);
			JsonArray ms = s.getAsJsonArray("milestones");
			assertEquals(name + " milestones", ms.size(), p.milestones.size());
			for (int i = 0; i < ms.size(); i++)
			{
				JsonObject m = ms.get(i).getAsJsonObject();
				assertEquals(name + " milestone " + i, m.get("label").getAsString(), p.milestones.get(i).label);
				assertEquals(name + " milestone hours " + i, m.get("hours").getAsDouble(), p.milestones.get(i).hours, 0.05);
			}
			assertEquals(name + " bird house runs", s.get("birdhouseRuns").getAsLong(), p.birdhouseRuns);
			assertEquals(name + " herb runs", s.get("herbRuns").getAsLong(), p.herbRuns);
			for (Map.Entry<String, JsonElement> a : s.getAsJsonObject("gatherXp").entrySet())
			{
				assertEquals(name + " gather xp " + a.getKey(), a.getValue().getAsDouble(), p.gatherXp.getOrDefault(a.getKey(), 0.0), 1);
			}
			assertEquals(name + " gather xp skills", s.getAsJsonObject("gatherXp").size(), p.gatherXp.size());
			for (Map.Entry<String, JsonElement> a : s.getAsJsonObject("birdhouseXp").entrySet())
			{
				assertEquals(name + " bird house xp " + a.getKey(), a.getValue().getAsDouble(), p.birdhouseXp.getOrDefault(a.getKey(), 0.0), 1);
			}
			for (Map.Entry<String, JsonElement> a : s.getAsJsonObject("afk").entrySet())
			{
				assertEquals(name + " afk " + a.getKey(), a.getValue().getAsDouble(), p.afk.getOrDefault(a.getKey(), 0.0), 0.02);
			}
			JsonArray steps = s.getAsJsonArray("steps");
			assertEquals(name + " step count", steps.size(), p.steps.size());
			for (int i = 0; i < steps.size(); i++)
			{
				JsonArray st = steps.get(i).getAsJsonArray();
				assertEquals(name + " step " + i, st.get(0).getAsString(), p.steps.get(i).id);
				assertEquals(name + " step hours " + i, st.get(1).getAsDouble(), p.steps.get(i).hours, 0.02);
				// what you hold after the step: coins and the stockpile (rounding can differ by one)
				double bank = st.get(2).getAsDouble();
				assertEquals(name + " bank after step " + i, bank, p.steps.get(i).bankAfter, Math.max(2, Math.abs(bank) * 1e-6));
				double net = st.get(4).getAsDouble();
				assertEquals(name + " gp of step " + i, net, p.steps.get(i).netGp, Math.max(2, Math.abs(net) * 1e-6));
				JsonObject held = st.get(3).getAsJsonObject();
				for (Map.Entry<String, JsonElement> h : held.entrySet())
				{
					Long got = p.steps.get(i).stockAfter.get(h.getKey());
					double want = h.getValue().getAsDouble();
					if (got == null)
					{
						assertTrue(name + " stock " + h.getKey() + " after step " + i, want <= 1);
						continue;
					}
					assertEquals(name + " stock " + h.getKey() + " after step " + i, want, got, Math.max(1, want * 1e-6));
				}
				for (Map.Entry<String, Long> h : p.steps.get(i).stockAfter.entrySet())
				{
					assertTrue(name + " extra stock " + h.getKey() + " after step " + i, held.has(h.getKey()) || h.getValue() <= 1);
				}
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
			if (s.has("group") && !s.get("group").isJsonNull())
			{
				JsonObject gr = s.getAsJsonObject("group");
				assertTrue(name + " group", p.group != null);
				assertEquals(name + " helper hours", gr.get("helperHours").getAsDouble(), p.group.helperHours, 0.02);
				assertEquals(name + " main supply hours", gr.get("mainSupplyHours").getAsDouble(), p.group.mainSupplyHours, 0.02);
				JsonArray acc = gr.getAsJsonArray("accounts");
				assertEquals(name + " helpers", acc.size(), p.group.accounts.size());
				for (int i = 0; i < acc.size(); i++)
				{
					assertEquals(name + " helper " + i, acc.get(i).getAsDouble(), p.group.accounts.get(i).hours, 0.02);
				}
				JsonArray jobs = gr.getAsJsonArray("jobs");
				assertEquals(name + " jobs", jobs.size(), p.group.jobs.size());
				for (int i = 0; i < jobs.size(); i++)
				{
					assertEquals(name + " job " + i, jobs.get(i).getAsJsonArray().get(0).getAsString(), p.group.jobs.get(i).id);
					assertEquals(name + " job hours " + i, jobs.get(i).getAsJsonArray().get(1).getAsDouble(), p.group.jobs.get(i).hours, 0.02);
					JsonObject items = jobs.get(i).getAsJsonArray().get(2).getAsJsonObject();
					assertEquals(name + " job items " + i, items.size(), p.group.jobs.get(i).items.size());
					for (Map.Entry<String, com.google.gson.JsonElement> it : items.entrySet())
					{
						assertEquals(name + " item " + it.getKey(), it.getValue().getAsDouble(), p.group.jobs.get(i).items.getOrDefault(it.getKey(), -9.0), 1.01);
					}
					JsonObject jx = jobs.get(i).getAsJsonArray().get(3).getAsJsonObject();
					assertEquals(name + " job xp " + i, jx.size(), p.group.jobs.get(i).xp.size());
					for (Map.Entry<String, com.google.gson.JsonElement> it : jx.entrySet())
					{
						assertEquals(name + " job xp " + it.getKey(), it.getValue().getAsDouble(), p.group.jobs.get(i).xp.getOrDefault(it.getKey(), -9.0), 1.01);
					}
				}
			}
		}
	}
}
