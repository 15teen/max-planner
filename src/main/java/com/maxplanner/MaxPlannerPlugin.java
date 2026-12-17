package com.maxplanner;

import com.google.gson.Gson;
import com.maxplanner.engine.Model;
import com.maxplanner.engine.Planner;
import com.maxplanner.engine.PlannerData;
import com.maxplanner.engine.Xp;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Skill;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.Notifier;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageUtil;

@Slf4j
@PluginDescriptor(
	name = "Max Planner",
	description = "Plans the fastest order to 99 in every skill from your real account",
	tags = {"max", "planner", "efficiency", "ironman", "skills", "quests", "gear"}
)
public class MaxPlannerPlugin extends Plugin
{
	/** Gaps between XP drops longer than this are breaks, not training time. */
	static final long IDLE_MS = 90_000;
	/** Minimum training time before your pace is shown. */
	static final long MIN_PACE_MS = 10 * 60_000;

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private ConfigManager configManager;
	@Inject
	private ItemManager itemManager;
	@Inject
	private Notifier notifier;
	@Inject
	private Gson gson;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private MaxPlannerOverlay overlay;

	private PlannerData data;
	private Prefs prefs;
	private MaxPlannerPanel panel;
	private NavigationButton navButton;
	private ExecutorService executor;
	private final AtomicInteger generation = new AtomicInteger();

	private Map<String, Long> bankItems = new LinkedHashMap<>();
	private Map<String, Long> groupItems = new LinkedHashMap<>();
	private Map<String, Long> invItems = new LinkedHashMap<>();
	private Map<String, Long> wornItems = new LinkedHashMap<>();
	private final Map<String, Integer> levels = new HashMap<>();
	private volatile AccountReader.Snapshot snapshot;
	private boolean readPending;
	private boolean levelUpPending;

	// ---- the step being trained now, and your pace on it (client thread)
	private volatile Model.Plan lastPlan;
	private volatile String lastMode = "normal";
	private volatile double expectedNow;
	private final double[] liveXp = new double[Xp.N];
	private final double[] paceXp = new double[Xp.N];
	private final long[] paceMs = new long[Xp.N];
	private final long[] lastDrop = new long[Xp.N];

	@Override
	protected void startUp()
	{
		data = PlannerData.load(gson, MaxPlannerPlugin.class.getResourceAsStream("planner-data.json"));
		prefs = new Prefs(configManager, gson);
		executor = Executors.newSingleThreadExecutor(r ->
		{
			Thread t = new Thread(r, "max-planner");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
		panel = new MaxPlannerPanel(this, data, prefs);
		BufferedImage icon = ImageUtil.loadImageResource(MaxPlannerPlugin.class, "icon.png");
		navButton = NavigationButton.builder()
			.tooltip("Max Planner")
			.icon(icon)
			.priority(7)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		overlay.setEnabled(prefs.overlay());
		overlayManager.add(overlay);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invokeLater(this::onLogin);
		}
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navButton);
		overlayManager.remove(overlay);
		overlay.setTracker(null);
		generation.incrementAndGet();
		executor.shutdownNow();
		snapshot = null;
		lastPlan = null;
		levels.clear();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGGED_IN)
		{
			onLogin();
		}
		else if (e.getGameState() == GameState.LOGIN_SCREEN)
		{
			snapshot = null;
			lastPlan = null;
			levels.clear();
			resetPace();
			SwingUtilities.invokeLater(() -> panel.showLoggedOut());
		}
	}

	private void onLogin()
	{
		bankItems = prefs.bankItems();
		groupItems = prefs.groupItems();
		readPending = true; // read on the next tick, once quests and varbits are loaded
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		if (readPending)
		{
			readPending = false;
			readAccount();
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		String name = e.getSkill().getName();
		int sk = Xp.idx(name);
		if (sk >= 0)
		{
			double before = liveXp[sk];
			liveXp[sk] = e.getXp();
			long now = System.currentTimeMillis();
			if (before > 0 && e.getXp() > before)
			{
				// time between two XP drops counts as training unless it was a break
				if (lastDrop[sk] > 0 && now - lastDrop[sk] < IDLE_MS)
				{
					paceMs[sk] += now - lastDrop[sk];
					paceXp[sk] += e.getXp() - before;
				}
				lastDrop[sk] = now;
			}
			pushTracker();
		}
		Integer lvBefore = levels.put(name, e.getLevel());
		if (lvBefore != null && e.getLevel() > lvBefore && snapshot != null && (prefs.replanOnLevelUp() || finishesNowStep(name, e.getLevel())))
		{
			readPending = true;
			levelUpPending = true;
		}
	}

	/** Auto-advance: the level that ends the step you're on always moves the plan on. */
	private boolean finishesNowStep(String skill, int level)
	{
		Model.Plan p = lastPlan;
		if (p == null || p.steps.isEmpty())
		{
			return false;
		}
		Model.Step s = p.steps.get(0);
		Integer to = s.to.get(skill);
		return "train".equals(s.kind) && skill.equals(s.skill) && to != null && level >= to;
	}

	/** Auto-advance for quests and diaries: re-read the account when one is completed. */
	@Subscribe
	public void onChatMessage(ChatMessage e)
	{
		if (snapshot == null || (e.getType() != ChatMessageType.GAMEMESSAGE && e.getType() != ChatMessageType.SPAM))
		{
			return;
		}
		String m = e.getMessage().toLowerCase(Locale.ROOT);
		if (m.contains("quest complete") || m.contains("completed a quest") || m.contains("achievement diary"))
		{
			readPending = true;
			levelUpPending = true;
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		int id = e.getContainerId();
		if (id == InventoryID.INV_GROUP_TEMP)
		{
			// Group Ironman: the shared group storage counts as the main's supplies too
			Map<String, Long> g = items(e.getItemContainer());
			if (!g.equals(groupItems))
			{
				groupItems = g;
				prefs.groupItems(g);
			}
			return;
		}
		if (id != InventoryID.BANK && id != InventoryID.INV && id != InventoryID.WORN)
		{
			return;
		}
		Map<String, Long> items = items(e.getItemContainer());
		Set<String> before = AccountReader.ownedIds(owned(), data);
		if (id == InventoryID.BANK)
		{
			if (!items.equals(bankItems))
			{
				bankItems = items;
				prefs.bankItems(items);
			}
		}
		else if (id == InventoryID.INV)
		{
			invItems = items;
		}
		else
		{
			wornItems = items;
		}
		// only re-plan when something the planner cares about turned up
		if (snapshot != null && !before.containsAll(AccountReader.ownedIds(owned(), data)))
		{
			readPending = true;
		}
	}

	private Map<String, Long> items(ItemContainer c)
	{
		Map<String, Long> out = new LinkedHashMap<>();
		if (c == null)
		{
			return out;
		}
		for (Item it : c.getItems())
		{
			if (it.getId() <= 0 || it.getQuantity() <= 0)
			{
				continue;
			}
			ItemComposition comp = itemManager.getItemComposition(itemManager.canonicalize(it.getId()));
			if (comp.getPlaceholderTemplateId() != -1)
			{
				continue; // bank placeholder, not owned
			}
			out.merge(comp.getName().toLowerCase(Locale.ROOT), (long) it.getQuantity(), Long::sum);
		}
		return out;
	}

	private Set<String> owned()
	{
		Set<String> all = new LinkedHashSet<>(bankItems.keySet());
		all.addAll(invItems.keySet());
		all.addAll(wornItems.keySet());
		return all;
	}

	/** Bank + inventory quantities (worn items are gear, not supplies). */
	private Map<String, Long> supplies()
	{
		Map<String, Long> all = new LinkedHashMap<>(bankItems);
		invItems.forEach((k, v) -> all.merge(k, v, Long::sum));
		if (snapshot != null && snapshot.group())
		{
			groupItems.forEach((k, v) -> all.merge(k, v, Long::sum));
		}
		return all;
	}

	/** Called from the panel's Refresh button (Swing thread). */
	void refresh()
	{
		clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				readAccount();
			}
			else
			{
				SwingUtilities.invokeLater(() -> panel.showLoggedOut());
			}
		});
	}

	/** Client thread: read the account, then plan. */
	private void readAccount()
	{
		AccountReader.Snapshot s = AccountReader.read(client, owned(), data);
		snapshot = s;
		for (Skill sk : Skill.values())
		{
			levels.put(sk.getName(), client.getRealSkillLevel(sk));
		}
		for (int i = 0; i < Xp.N; i++)
		{
			liveXp[i] = s.xp[i];
		}
		boolean notify = levelUpPending;
		levelUpPending = false;
		SwingUtilities.invokeLater(() -> panel.setAccount(s, owned().isEmpty()));
		replan(notify);
	}

	AccountReader.Snapshot snapshot()
	{
		return snapshot;
	}

	/** Planner options from the account and the player's choices. */
	Planner.Options options()
	{
		AccountReader.Snapshot s = snapshot;
		Planner.Options o = new Planner.Options();
		o.data = data;
		String mode = prefs.mode();
		o.mode = "auto".equals(mode) ? (s != null && s.group() ? "gim" : s != null && s.iron() ? "iron" : "normal") : mode;
		if ("gim".equals(o.mode) && !"main".equals(prefs.groupRole()))
		{
			// a helper account plans its own levels as an Ironman; its jobs come from the main's plan
			o.mode = "iron";
		}
		o.xp = s != null ? s.xp.clone() : null;
		Set<String> done = new LinkedHashSet<>(prefs.manualDone());
		if (s != null)
		{
			done.addAll(s.autoDone);
		}
		o.doneIds = new ArrayList<>(done);
		o.settings = prefs.settings();
		o.customMethods = prefs.customMethods();
		o.disabledIds = new ArrayList<>(prefs.disabled());
		List<String> wish = new ArrayList<>(prefs.wishlist());
		wish.removeAll(done);
		o.forceIds = wish;
		o.goals = prefs.goals();
		o.customTargets = prefs.customTargets();
		o.birdhouses = prefs.birdhouses();
		if (prefs.countBank())
		{
			Map<String, Long> sup = supplies();
			o.startStock = AccountReader.resources(sup);
			o.startGp = "normal".equals(o.mode) ? AccountReader.coins(sup) : 0;
		}
		return o;
	}

	void replan()
	{
		replan(false);
	}

	/** Re-plan in the background; a newer request cancels an older one. */
	void replan(boolean notifyNextStep)
	{
		if (snapshot == null)
		{
			return;
		}
		Planner.Options o = options();
		int gen = generation.incrementAndGet();
		o.cancelled = () -> generation.get() != gen;
		SwingUtilities.invokeLater(() -> panel.showPlanning());
		executor.submit(() ->
		{
			try
			{
				long t = System.currentTimeMillis();
				Model.Plan plan = Planner.planRoute(o);
				if (generation.get() != gen)
				{
					return;
				}
				if ("gim".equals(o.mode))
				{
					// the same account played solo, to show how much the helpers save
					Planner.Options solo = o.copy();
					solo.mode = "iron";
					plan.soloHours = Planner.planRoute(solo).totalHours;
					saveGroup(plan);
				}
				List<Model.GearRank> gear = Planner.rankGear(data, o.mode, o.settings, o.customMethods, plan.steps,
					o.doneIds, plan.gearIds);
				Model.Step first = plan.steps.isEmpty() ? null : plan.steps.get(0);
				double expected = 0;
				if (first != null && "train".equals(first.kind))
				{
					Integer from = first.from.get(first.skill);
					expected = Planner.expectedXph(data, o.mode, o.settings, first.id, from == null ? 1 : from,
						new java.util.HashSet<>(o.doneIds));
				}
				Model.Plan before = lastPlan;
				lastPlan = plan;
				lastMode = o.mode;
				expectedNow = expected;
				boolean moved = before != null && first != null && !before.steps.isEmpty()
					&& !key(before.steps.get(0)).equals(key(first));
				String doneMsg = moved ? "Done: " + MaxPlannerPanel.stepTitle(before.steps.get(0)) + ". Now: " + MaxPlannerPanel.stepTitle(first) : null;
				if (notifyNextStep && moved)
				{
					notifier.notify("Max Planner: next step is " + MaxPlannerPanel.stepTitle(first)
						+ ("train".equals(first.kind) ? " (" + first.name + ")" : ""));
				}
				long ms = System.currentTimeMillis() - t;
				Map<String, Long> held = supplies();
				panel.setOwned(AccountReader.resources(held), AccountReader.coins(held));
				SwingUtilities.invokeLater(() ->
				{
					panel.showPlan(plan, gear, o, ms);
					if (doneMsg != null)
					{
						panel.setStatus(doneMsg);
					}
				});
				clientThread.invokeLater(this::pushTracker);
				if (prefs.deepSearch() && o.settings.autoQuests)
				{
					deepen(o, plan, gen);
				}
			}
			catch (RuntimeException ex)
			{
				log.warn("Max Planner failed", ex);
				SwingUtilities.invokeLater(() -> panel.showError(ex.toString()));
			}
		});
	}

	/** Same thread as the quick plan: search harder, and show the result if it is shorter. */
	private void deepen(Planner.Options quick, Model.Plan quickPlan, int gen)
	{
		SwingUtilities.invokeLater(() -> panel.setStatus("Searching for a faster route…"));
		long t = System.currentTimeMillis();
		Planner.Options o = quick.copy();
		o.deepSearch = true;
		Model.Plan deep = Planner.planRoute(o);
		if (generation.get() != gen)
		{
			return;
		}
		// then re-weigh each skill by what it really cost in that route and plan again
		SwingUtilities.invokeLater(() -> panel.setStatus("Re-weighing skills by what they really cost…"));
		Planner.Options lo = o.copy();
		lo.deepSearch = false;
		lo.disabledIds = new ArrayList<>(o.disabledIds);
		lo.disabledIds.addAll(deep.skipped);
		Model.Plan learned = Planner.learnPrices(lo, deep, 2);
		if (generation.get() != gen)
		{
			return;
		}
		boolean relearned = learned != deep;
		Model.Plan plan = relearned ? learned : deep;
		if (relearned)
		{
			plan.skipped.addAll(deep.skipped);
		}
		long ms = System.currentTimeMillis() - t;
		plan.soloHours = quickPlan.soloHours;
		if (plan.group != null && quickPlan.score - plan.score >= 0.05)
		{
			saveGroup(plan);
		}
		double saved = quickPlan.score - plan.score;
		if (saved < 0.05)
		{
			SwingUtilities.invokeLater(() -> panel.setStatus("Checked " + Math.round(ms / 1000.0) + " s more: no faster route found"));
			return;
		}
		List<Model.GearRank> gear = Planner.rankGear(data, o.mode, o.settings, o.customMethods, plan.steps, o.doneIds, plan.gearIds);
		lastPlan = plan;
		SwingUtilities.invokeLater(() ->
		{
			panel.showPlan(plan, gear, o, ms);
			String why = "";
			for (String id : plan.skipped)
			{
				for (com.google.gson.JsonObject m : data.methods)
				{
					if (id.equals(PlannerData.str(m, "id")))
					{
						why = " by skipping " + PlannerData.str(m, "name");
					}
				}
			}
			panel.setStatus(String.format(Locale.US, "Found a route %.1f h faster%s%s", saved, why, relearned ? " (skills re-weighed)" : ""));
		});
		clientThread.invokeLater(this::pushTracker);
	}

	/** Group Ironman: keep the main's helper jobs so helper accounts on this computer can show theirs. */
	private void saveGroup(Model.Plan plan)
	{
		Prefs.SavedGroup g = new Prefs.SavedGroup();
		g.savedAt = System.currentTimeMillis();
		g.totalHours = plan.totalHours;
		g.soloHours = plan.soloHours;
		g.goal = String.join(" + ", prefs.goals());
		g.group = plan.group;
		prefs.lastGroup(g);
	}

	private static String key(Model.Step s)
	{
		return s.kind + ":" + s.id;
	}

	/** "Is it worth it?" check: plans with and without one action (slower). */
	void compare(String actionId)
	{
		if (snapshot == null)
		{
			return;
		}
		Planner.Options o = options();
		executor.submit(() ->
		{
			try
			{
				Model.Compare c = Planner.compareAction(o, actionId);
				SwingUtilities.invokeLater(() -> panel.showCompare(c));
			}
			catch (RuntimeException ex)
			{
				log.warn("Max Planner compare failed", ex);
				SwingUtilities.invokeLater(() -> panel.showError(ex.toString()));
			}
		});
	}

	// ---------------------------------------------------------------- current step + pace

	/** What the panel shows about the step you are on now. */
	static final class Tracker
	{
		Model.Step step;
		double xpNow, xpFrom, xpTo;
		double expectedXph;
		double paceXph;
		long paceMs;
	}

	/** Client thread: send the current step's progress and your pace to the panel. */
	private void pushTracker()
	{
		Model.Plan p = lastPlan;
		if (p == null || p.steps.isEmpty())
		{
			return;
		}
		Tracker t = new Tracker();
		t.step = p.steps.get(0);
		t.expectedXph = expectedNow;
		if ("train".equals(t.step.kind))
		{
			int sk = Xp.idx(t.step.skill);
			Integer from = t.step.from.get(t.step.skill), to = t.step.to.get(t.step.skill);
			t.xpNow = liveXp[sk];
			t.xpFrom = Xp.xpForLevel(from == null ? 1 : from);
			t.xpTo = Xp.xpForLevel(to == null ? 99 : to);
			t.paceMs = paceMs[sk];
			t.paceXph = paceMs[sk] > 0 ? paceXp[sk] / (paceMs[sk] / 3_600_000.0) : 0;
		}
		overlay.setTracker(t);
		SwingUtilities.invokeLater(() -> panel.showTracker(t));
	}

	/** Options checkbox: show or hide the box on the game screen. */
	void showOverlay(boolean on)
	{
		prefs.overlay(on);
		overlay.setEnabled(on);
	}

	/** Panel button: save your measured pace on the current step's method, then re-plan. */
	void usePace(Tracker t)
	{
		if (t == null || t.step == null || t.expectedXph <= 0 || t.paceXph <= 0)
		{
			return;
		}
		Map<String, Double> paces = prefs.paces();
		double old = paces.getOrDefault(t.step.id, 1.0);
		double mult = Math.max(0.2, Math.min(3.0, old * t.paceXph / t.expectedXph));
		paces.put(t.step.id, Math.round(mult * 1000) / 1000.0);
		prefs.paces(paces);
		replan();
	}

	/** Panel button: forget the pace measured so far this session. */
	void resetPace()
	{
		clientThread.invokeLater(() ->
		{
			java.util.Arrays.fill(paceXp, 0);
			java.util.Arrays.fill(paceMs, 0);
			java.util.Arrays.fill(lastDrop, 0);
			pushTracker();
		});
	}
}
