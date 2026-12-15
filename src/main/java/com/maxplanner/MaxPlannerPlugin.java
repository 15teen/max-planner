package com.maxplanner;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.maxplanner.engine.Model;
import com.maxplanner.engine.Planner;
import com.maxplanner.engine.PlannerData;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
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
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;

@Slf4j
@PluginDescriptor(
	name = "Max Planner",
	description = "Plans the fastest order to 99 in every skill from your real account",
	tags = {"max", "planner", "efficiency", "ironman", "skills", "quests", "gear"}
)
public class MaxPlannerPlugin extends Plugin
{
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
	private Gson gson;

	private PlannerData data;
	private Prefs prefs;
	private MaxPlannerPanel panel;
	private NavigationButton navButton;
	private ExecutorService executor;
	private final AtomicInteger generation = new AtomicInteger();

	private Set<String> bankNames = new LinkedHashSet<>();
	private Set<String> invNames = new LinkedHashSet<>();
	private Set<String> wornNames = new LinkedHashSet<>();
	private final Map<String, Integer> levels = new HashMap<>();
	private volatile AccountReader.Snapshot snapshot;
	private boolean readPending;

	@Override
	protected void startUp()
	{
		data = PlannerData.load(gson, MaxPlannerPlugin.class.getResourceAsStream("planner-data.json"));
		prefs = new Prefs(configManager, gson);
		executor = Executors.newSingleThreadExecutor(r ->
		{
			Thread t = new Thread(r, "max-planner");
			t.setDaemon(true);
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
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invokeLater(this::onLogin);
		}
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navButton);
		generation.incrementAndGet();
		executor.shutdownNow();
		snapshot = null;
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
			levels.clear();
			SwingUtilities.invokeLater(() -> panel.showLoggedOut());
		}
	}

	private void onLogin()
	{
		bankNames = prefs.bankNames();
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
		Integer before = levels.put(name, e.getLevel());
		if (before != null && e.getLevel() > before && snapshot != null && prefs.replanOnLevelUp())
		{
			readPending = true;
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		int id = e.getContainerId();
		if (id != InventoryID.BANK && id != InventoryID.INV && id != InventoryID.WORN)
		{
			return;
		}
		Set<String> names = names(e.getItemContainer());
		Set<String> before = AccountReader.ownedIds(owned(), data);
		if (id == InventoryID.BANK)
		{
			if (!names.equals(bankNames))
			{
				bankNames = names;
				prefs.bankNames(names);
			}
		}
		else if (id == InventoryID.INV)
		{
			invNames = names;
		}
		else
		{
			wornNames = names;
		}
		// only re-plan when something the planner cares about turned up
		if (snapshot != null && !before.containsAll(AccountReader.ownedIds(owned(), data)))
		{
			readPending = true;
		}
	}

	private Set<String> names(ItemContainer c)
	{
		Set<String> out = new LinkedHashSet<>();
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
			out.add(comp.getName().toLowerCase(Locale.ROOT));
		}
		return out;
	}

	private Set<String> owned()
	{
		Set<String> all = new LinkedHashSet<>(bankNames);
		all.addAll(invNames);
		all.addAll(wornNames);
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
		for (net.runelite.api.Skill sk : net.runelite.api.Skill.values())
		{
			levels.put(sk.getName(), client.getRealSkillLevel(sk));
		}
		SwingUtilities.invokeLater(() -> panel.setAccount(s, owned().isEmpty()));
		replan();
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
		o.mode = "auto".equals(mode) ? (s != null && s.iron() ? "iron" : "normal") : mode;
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
		return o;
	}

	/** Re-plan in the background; a newer request cancels an older one. */
	void replan()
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
				List<Model.GearRank> gear = Planner.rankGear(data, o.mode, o.settings, o.customMethods, plan.steps,
					o.doneIds, plan.gearIds);
				long ms = System.currentTimeMillis() - t;
				SwingUtilities.invokeLater(() -> panel.showPlan(plan, gear, o, ms));
			}
			catch (RuntimeException ex)
			{
				log.warn("Max Planner failed", ex);
				SwingUtilities.invokeLater(() -> panel.showError(ex.toString()));
			}
		});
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

}
