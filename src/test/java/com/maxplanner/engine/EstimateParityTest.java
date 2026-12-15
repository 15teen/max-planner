package com.maxplanner.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** The What if calculator must match the website's estimateMethod. */
public class EstimateParityTest
{
	@Test
	public void estimatesMatchTheWebsite()
	{
		PlannerData data = ParityTest.data();
		JsonArray ref = ParityTest.GSON.fromJson(new InputStreamReader(
			EstimateParityTest.class.getResourceAsStream("/com/maxplanner/reference-estimates.json"), StandardCharsets.UTF_8), JsonArray.class);
		assertEquals(4, ref.size());
		for (JsonElement el : ref)
		{
			JsonObject s = el.getAsJsonObject();
			JsonObject r = s.getAsJsonObject("result");
			Planner.Options o = new Planner.Options();
			o.data = data;
			o.mode = s.get("mode").getAsString();
			String id = s.get("methodId").getAsString();
			Model.Estimate e = Planner.estimateMethod(o, id, s.get("from").getAsInt(), s.get("to").getAsInt(), ParityTest.list(s, "gearIds"));
			assertNotNull(id, e);
			assertEquals(id + " hours", r.get("hours").getAsDouble(), e.hours, 0.011);
			assertEquals(id + " gp", r.get("gp").getAsDouble(), e.gp, 1.01);
			for (Map.Entry<String, JsonElement> x : r.getAsJsonObject("xp").entrySet())
			{
				assertEquals(id + " xp " + x.getKey(), x.getValue().getAsDouble(), e.xp.get(x.getKey()), 1.01);
			}
			assertEquals(id + " xp skills", r.getAsJsonObject("xp").size(), e.xp.size());
			for (String side : new String[]{"made", "used"})
			{
				JsonObject items = r.getAsJsonObject(side);
				Map<String, Model.ItemTotal> mine = "made".equals(side) ? e.made : e.used;
				assertEquals(id + " " + side, items.size(), mine.size());
				for (Map.Entry<String, JsonElement> x : items.entrySet())
				{
					assertEquals(id + " " + side + " " + x.getKey(), x.getValue().getAsJsonObject().get("n").getAsDouble(), mine.get(x.getKey()).made, 1.01);
				}
			}
		}
	}
}
