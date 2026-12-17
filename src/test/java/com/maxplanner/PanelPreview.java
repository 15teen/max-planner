package com.maxplanner;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.maxplanner.engine.Model;
import com.maxplanner.engine.Planner;
import com.maxplanner.engine.PlannerData;
import com.maxplanner.engine.Xp;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** Renders the side panel with a sample account to PNG files (no game client needed). */
public class PanelPreview
{
	static class FakePrefs extends Prefs
	{
		Set<String> wish = new LinkedHashSet<>(Arrays.asList("g_bowfa"));
		Set<String> done = new LinkedHashSet<>();
		Set<String> off = new LinkedHashSet<>();
		List<JsonObject> custom = new ArrayList<>();

		FakePrefs()
		{
			super(null, new Gson());
		}

		String mode() { return "auto"; }
		void mode(String v) { }
		List<String> goals() { return new ArrayList<>(Arrays.asList("max")); }
		void goals(List<String> v) { }
		Model.Settings settings() { return new Model.Settings(); }
		void settings(Model.Settings s) { }
		boolean replanOnLevelUp() { return true; }
		void replanOnLevelUp(boolean v) { }
		Set<String> wishlist() { return new LinkedHashSet<>(wish); }
		void wishlist(Set<String> v) { wish = v; }
		Set<String> disabled() { return new LinkedHashSet<>(off); }
		void disabled(Set<String> v) { off = v; }
		List<JsonObject> customMethods() { return new ArrayList<>(custom); }
		void customMethods(List<JsonObject> v) { custom = v; }
		Set<String> manualDone() { return new LinkedHashSet<>(done); }
		void manualDone(Set<String> v) { done = v; }
		Set<String> items = new LinkedHashSet<>(Arrays.asList("Abyssal whip"));
		Set<String> itemWish() { return new LinkedHashSet<>(items); }
		void itemWish(Set<String> v) { items = v; }
		boolean countBank() { return true; }
		boolean deepSearch() { return true; }
		boolean birdhouses() { return true; }
		boolean overlay() { return true; }
		void overlay(boolean v) { }
		void birdhouses(boolean v) { }
		void deepSearch(boolean v) { }
		void countBank(boolean v) { }
		int[] customTargets() { int[] t = new int[Xp.N]; Arrays.fill(t, 70); return t; }
		void customTargets(int[] t) { }
		java.util.Map<String, Double> paces() { java.util.Map<String, Double> m = new java.util.LinkedHashMap<>(); m.put("fi_barb", 0.85); return m; }
		void paces(java.util.Map<String, Double> m) { }
		String role = "main";
		SavedGroup saved;
		String groupRole() { return role; }
		void groupRole(String v) { role = v; }
		SavedGroup lastGroup() { return saved; }
		void lastGroup(SavedGroup g) { saved = g; }
		double hoursPerDay() { return 3; }
		void hoursPerDay(double v) { }
	}

	public static void main(String[] args) throws Exception
	{
		UIManager.setLookAndFeel("javax.swing.plaf.metal.MetalLookAndFeel");
		PlannerData data = PlannerData.load(new Gson(), PanelPreview.class.getResourceAsStream("/com/maxplanner/planner-data.json"));
		FakePrefs prefs = new FakePrefs();
		AccountReader.Snapshot snap = new AccountReader.Snapshot();
		int[] lv = {60, 55, 62, 61, 58, 43, 64, 65, 60, 55, 62, 50, 52, 40, 50, 38, 48, 53, 55, 45, 35, 40, 50, 20};
		for (int i = 0; i < Xp.N; i++)
		{
			snap.xp[i] = Xp.xpForLevel(lv[i]);
			snap.totalLevel += lv[i];
		}
		snap.accountType = 1;
		snap.autoDone.addAll(Arrays.asList("druidic_ritual", "waterfall", "g_abyssal_whip", "pandemonium"));
		Planner.Options o = new Planner.Options();
		o.data = data;
		o.mode = "iron";
		o.xp = snap.xp;
		o.doneIds = new ArrayList<>(snap.autoDone);
		o.forceIds = new ArrayList<>(prefs.wish);
		o.startGp = 0;
		o.startStock.put("dragon_bones", 1200.0);
		o.startStock.put("nature_runes", 3000.0);
		o.birdhouses = true;
		Model.Plan plan = Planner.planRoute(o);
		List<Model.GearRank> gear = Planner.rankGear(data, o.mode, o.settings, null, plan.steps, o.doneIds, plan.gearIds);
		SwingUtilities.invokeAndWait(() ->
		{
			MaxPlannerPanel p = new MaxPlannerPanel(null, data, prefs);
			p.setAccount(snap, false);
			p.setOwned(o.startStock, 0);
			p.showPlan(plan, gear, o, 1234);
			MaxPlannerPlugin.Tracker tr = new MaxPlannerPlugin.Tracker();
			for (Model.Step st : plan.steps)
			{
				if ("train".equals(st.kind))
				{
					tr.step = st;
					break;
				}
			}
			Integer f = tr.step.from.get(tr.step.skill), to = tr.step.to.get(tr.step.skill);
			tr.xpFrom = Xp.xpForLevel(f);
			tr.xpTo = Xp.xpForLevel(to);
			tr.xpNow = tr.xpFrom + (tr.xpTo - tr.xpFrom) * 0.63;
			tr.expectedXph = 60000;
			tr.paceXph = 51000;
			tr.paceMs = 22 * 60_000;
			p.showTracker(tr);
			clickButton(p, "Work it out");
			MaxPlannerOverlay ov = new MaxPlannerOverlay();
			ov.setEnabled(true);
			ov.setTracker(tr);
			BufferedImage oi = new BufferedImage(240, 120, BufferedImage.TYPE_INT_RGB);
			java.awt.Graphics2D og = oi.createGraphics();
			og.setColor(new java.awt.Color(60, 52, 40));
			og.fillRect(0, 0, 240, 120);
			og.setFont(net.runelite.client.ui.FontManager.getRunescapeFont());
			ov.render(og);
			try
			{
				ImageIO.write(oi, "png", new File(args[0] + "/overlay.png"));
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
			JTabbedPane tabs = find(p, JTabbedPane.class);
			for (int t = 0; t < tabs.getTabCount(); t++)
			{
				tabs.setSelectedIndex(t);
				p.setSize(242, 900);
				layout(p);
				BufferedImage img = new BufferedImage(242, 900, BufferedImage.TYPE_INT_RGB);
				p.paint(img.getGraphics());
				try
				{
					ImageIO.write(img, "png", new File(args[0] + "/tab-" + t + ".png"));
				}
				catch (Exception e)
				{
					throw new RuntimeException(e);
				}
			}
			// the whole Gear tab, tall, to show the gear setups
			tabs.setSelectedIndex(1);
			p.setSize(242, 4000);
			layout(p);
			BufferedImage gt = new BufferedImage(242, 4000, BufferedImage.TYPE_INT_RGB);
			p.paint(gt.getGraphics());
			try
			{
				ImageIO.write(gt, "png", new File(args[0] + "/gear-tall.png"));
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
			// the whole plan tab, tall, to show the step cards
			tabs.setSelectedIndex(0);
			p.setSize(242, 5000);
			layout(p);
			BufferedImage tall = new BufferedImage(242, 5000, BufferedImage.TYPE_INT_RGB);
			p.paint(tall.getGraphics());
			try
			{
				ImageIO.write(tall, "png", new File(args[0] + "/plan-tall.png"));
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
		});
		System.out.println("Plan " + plan.totalHours + " h, " + plan.steps.size() + " steps");

		// Group Ironman: a fresh main with two helpers
		Planner.Options g = new Planner.Options();
		g.data = data;
		g.mode = "gim";
		g.settings.groupHelpers = 2;
		Model.Plan gp = Planner.planRoute(g);
		Planner.Options solo = g.copy();
		solo.mode = "iron";
		gp.soloHours = Planner.planRoute(solo).totalHours;
		AccountReader.Snapshot gsnap = new AccountReader.Snapshot();
		gsnap.xp = Xp.freshXp();
		gsnap.totalLevel = 33;
		gsnap.accountType = 4;
		SwingUtilities.invokeAndWait(() ->
		{
			MaxPlannerPanel p = new MaxPlannerPanel(null, data, prefs);
			p.setAccount(gsnap, false);
			p.showPlan(gp, new ArrayList<>(), g, 2345);
			p.setSize(242, 1400);
			layout(p);
			BufferedImage img = new BufferedImage(242, 1400, BufferedImage.TYPE_INT_RGB);
			p.paint(img.getGraphics());
			try
			{
				ImageIO.write(img, "png", new File(args[0] + "/group.png"));
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
		});
		System.out.println("Group plan " + gp.totalHours + " h (solo " + gp.soloHours + " h)");

		// the same group, seen from Helper 2's account
		Prefs.SavedGroup sg = new Prefs.SavedGroup();
		sg.savedAt = System.currentTimeMillis();
		sg.totalHours = gp.totalHours;
		sg.soloHours = gp.soloHours;
		sg.goal = "max";
		sg.group = gp.group;
		prefs.saved = new Gson().fromJson(new Gson().toJson(sg), Prefs.SavedGroup.class);
		prefs.role = "h2";
		Planner.Options hg = new Planner.Options();
		hg.data = data;
		hg.mode = "iron";
		Model.Plan hp = Planner.planRoute(hg);
		SwingUtilities.invokeAndWait(() ->
		{
			MaxPlannerPanel p = new MaxPlannerPanel(null, data, prefs);
			p.setAccount(gsnap, false);
			p.showPlan(hp, new ArrayList<>(), hg, 1500);
			p.setSize(242, 1200);
			layout(p);
			BufferedImage img = new BufferedImage(242, 1200, BufferedImage.TYPE_INT_RGB);
			p.paint(img.getGraphics());
			try
			{
				ImageIO.write(img, "png", new File(args[0] + "/helper.png"));
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
		});
	}

	static void layout(Component c)
	{
		c.doLayout();
		if (c instanceof Container)
		{
			for (Component k : ((Container) c).getComponents())
			{
				layout(k);
			}
		}
	}

	static void clickButton(Container c, String label)
	{
		for (Component k : c.getComponents())
		{
			if (k instanceof javax.swing.JButton && label.equals(((javax.swing.JButton) k).getText()))
			{
				((javax.swing.JButton) k).doClick();
				return;
			}
			if (k instanceof Container)
			{
				clickButton((Container) k, label);
			}
		}
	}

	static <T> T find(Container c, Class<T> type)
	{
		for (Component k : c.getComponents())
		{
			if (type.isInstance(k))
			{
				return type.cast(k);
			}
			if (k instanceof Container)
			{
				T t = find((Container) k, type);
				if (t != null)
				{
					return t;
				}
			}
		}
		return null;
	}
}
