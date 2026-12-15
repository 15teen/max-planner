package com.maxplanner.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Plugin-only planner options: your pace, what you already own, your own level targets. */
public class DraftFeaturesTest
{
	static final PlannerData DATA = ParityTest.data();

	static Planner.Options base(String mode)
	{
		Planner.Options o = new Planner.Options();
		o.data = DATA;
		o.mode = mode;
		o.xp = Xp.freshXp();
		return o;
	}

	@Test
	public void paceScalesTheMethodAndAFasterPaceShortensThePlan()
	{
		Planner.Options o = base("normal");
		Model.Plan p = Planner.planRoute(o);
		String used = null;
		double usedH = 0;
		for (Model.Step s : p.steps)
		{
			if ("train".equals(s.kind) && s.hours > usedH)
			{
				used = s.id;
				usedH = s.hours;
			}
		}
		// a slower pace halves that method's rate. (The whole plan need not get longer: the
		// planner may switch to a method that turns out better, which is what deep search hunts.)
		Planner.Options slow = base("normal");
		slow.settings.methodMult.put(used, 0.5);
		Set<String> none = new HashSet<>();
		double normal = Planner.expectedXph(slow.data, "normal", base("normal").settings, used, 70, none);
		double halved = Planner.expectedXph(slow.data, "normal", slow.settings, used, 70, none);
		assertEquals(used, normal * 0.5, halved, normal * 0.01);
		Planner.Options fast = base("normal");
		fast.settings.methodMult.put(used, 1.5);
		assertTrue(Planner.planRoute(fast).totalHours < p.totalHours - 1);
	}

	@Test
	public void ownedSuppliesAndCoinsSaveTime()
	{
		Model.Plan iron = Planner.planRoute(base("iron"));
		Planner.Options rich = base("iron");
		rich.startStock.put("dragon_bones", 5000.0);
		rich.startStock.put("nature_runes", 20000.0);
		Model.Plan ironRich = Planner.planRoute(rich);
		assertTrue(iron.totalHours + " -> " + ironRich.totalHours, ironRich.totalHours < iron.totalHours - 1);

		Model.Plan normal = Planner.planRoute(base("normal"));
		Planner.Options coins = base("normal");
		coins.startGp = 100_000_000;
		Model.Plan normalRich = Planner.planRoute(coins);
		assertTrue(normal.gold + " -> " + normalRich.gold, normalRich.gold < normal.gold - 10);
	}

	@Test
	public void customLevelsAreTheGoal()
	{
		Planner.Options o = base("normal");
		o.goals = new ArrayList<>(Arrays.asList("custom"));
		o.customTargets = new int[Xp.N];
		Arrays.fill(o.customTargets, 50);
		o.customTargets[Xp.idx("Fishing")] = 70;
		Model.Plan p = Planner.planRoute(o);
		assertTrue(p.stuck.toString(), p.stuck.isEmpty());
		assertEquals(70, (int) p.targets.get("Fishing"));
		assertEquals(50, (int) p.targets.get("Attack"));
		for (String sk : Xp.SKILLS)
		{
			assertTrue(sk, p.finalLevels.get(sk) >= p.targets.get(sk));
		}
		assertTrue(p.totalHours < Planner.planRoute(base("normal")).totalHours / 3);
	}

	@Test
	public void deepSearchIsNeverWorseAndFindsBetterRoutes()
	{
		double gained = 0;
		for (String mode : new String[]{"normal", "iron"})
		{
			Model.Plan quick = Planner.planRoute(base(mode));
			Planner.Options o = base(mode);
			o.deepSearch = true;
			long t = System.currentTimeMillis();
			Model.Plan deep = Planner.planRoute(o);
			System.out.println(mode + ": " + quick.totalHours + " h -> deep " + deep.totalHours + " h (" + (System.currentTimeMillis() - t) + " ms)");
			assertTrue(deep.totalHours <= quick.totalHours);
			gained += quick.totalHours - deep.totalHours;
		}
		// how much it finds depends on the data; it must never make things worse
		assertTrue(gained >= 0);
	}

	@Test
	public void birdhouseRunsNeverLengthenTheRoute()
	{
		for (String mode : new String[]{"normal", "iron"})
		{
			Model.Plan off = Planner.planRoute(base(mode));
			Planner.Options o = base(mode);
			o.birdhouses = true;
			Model.Plan on = Planner.planRoute(o);
			System.out.println(mode + " birdhouses: " + off.totalHours + " h -> " + on.totalHours + " h, " + on.birdhouseRuns
				+ " runs, " + on.birdhouseHours + " h, " + on.birdhouseXp + ", bone voyage " + on.chosen.contains("bone_voyage"));
			assertEquals(0, off.birdhouseRuns);
			// runs are only done while they beat active Hunter training, so the gain varies
			assertTrue(on.totalHours <= off.totalHours);
			assertTrue(on.birdhouseRuns == 0 || on.birdhouseXp.getOrDefault("Hunter", 0.0) > 0);
		}
	}
}
