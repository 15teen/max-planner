package com.maxplanner;

import com.google.gson.JsonObject;
import com.maxplanner.engine.Model;
import com.maxplanner.engine.Planner;
import com.maxplanner.engine.PlannerData;
import com.maxplanner.engine.Xp;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.text.NumberFormat;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * Side panel: Plan (the route), Gear (what is worth getting), Wishlist, Done (what you have)
 * and Options (mode, goals, settings, methods). Everything here runs on the Swing thread.
 */
class MaxPlannerPanel extends PluginPanel
{
	private static final int TEXT_W = 158;
	private static final Color GOOD = new Color(110, 200, 110);
	private static final Color BAD = new Color(230, 110, 100);
	private static final Color MUTED = ColorScheme.LIGHT_GRAY_COLOR;
	private static final int MAX_ROWS = 150;

	private final MaxPlannerPlugin plugin;
	private final PlannerData data;
	private final Prefs prefs;

	private final JLabel account = new JLabel();
	private final JLabel status = new JLabel();
	private final JPanel planBox = column();
	private final JPanel gearBox = column();
	private final JPanel wishBox = column();
	private final JPanel doneBox = column();
	private final JPanel optionsBox = column();
	private final JLabel compareLabel = new JLabel();

	private AccountReader.Snapshot snapshot;
	private Model.Plan plan;
	private List<Model.GearRank> gearRanks = new ArrayList<>();
	private Planner.Ctx lists;
	private String wishFilter = "";
	private String doneFilter = "";
	private String methodSkill = "All skills";

	MaxPlannerPanel(MaxPlannerPlugin plugin, PlannerData data, Prefs prefs)
	{
		super(false);
		this.plugin = plugin;
		this.data = data;
		this.prefs = prefs;
		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel head = column();
		head.setBorder(BorderFactory.createEmptyBorder(8, 8, 6, 8));
		JLabel title = new JLabel("Max Planner");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		head.add(title);
		account.setForeground(MUTED);
		head.add(account);
		status.setForeground(MUTED);
		head.add(status);
		JButton refresh = new JButton("Refresh from my account");
		refresh.setToolTipText("Read your levels, quests, diaries and items again, then re-plan");
		refresh.addActionListener(e -> plugin.refresh());
		head.add(Box.createVerticalStrut(4));
		head.add(refresh);
		add(head, BorderLayout.NORTH);

		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("Plan", scroll(planBox));
		tabs.addTab("Gear", scroll(gearBox));
		tabs.addTab("Wish", scroll(wishBox));
		tabs.addTab("Done", scroll(doneBox));
		tabs.addTab("Options", scroll(optionsBox));
		tabs.setToolTipTextAt(2, "Wishlist: things the plan must include");
		tabs.setToolTipTextAt(3, "Quests, diaries and items you already have");
		add(tabs, BorderLayout.CENTER);

		showLoggedOut();
		buildOptions();
	}

	// ------------------------------------------------------------ small Swing helpers

	private static JPanel column()
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setBackground(ColorScheme.DARK_GRAY_COLOR);
		return p;
	}

	private static JScrollPane scroll(JPanel inner)
	{
		JPanel wrap = new JPanel(new BorderLayout());
		wrap.setBackground(ColorScheme.DARK_GRAY_COLOR);
		inner.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
		wrap.add(inner, BorderLayout.NORTH);
		JScrollPane sp = new JScrollPane(wrap);
		sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		sp.getVerticalScrollBar().setUnitIncrement(16);
		sp.setBorder(null);
		return sp;
	}

	private static String esc(String s)
	{
		return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** A wrapping text label. */
	private static JLabel text(String html, Color c)
	{
		JLabel l = new JLabel("<html><div style='width:" + TEXT_W + "px'>" + html + "</div></html>");
		l.setForeground(c);
		l.setAlignmentX(Component.LEFT_ALIGNMENT);
		return l;
	}

	private static JLabel heading(String s)
	{
		JLabel l = new JLabel(s);
		l.setFont(FontManager.getRunescapeBoldFont());
		l.setForeground(Color.WHITE);
		l.setBorder(BorderFactory.createEmptyBorder(8, 0, 3, 0));
		l.setAlignmentX(Component.LEFT_ALIGNMENT);
		return l;
	}

	private static JPanel card()
	{
		JPanel p = column();
		p.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		p.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 6));
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		return p;
	}

	private static void gap(JPanel p)
	{
		p.add(Box.createVerticalStrut(4));
	}

	private static String h(double hours)
	{
		if (Math.abs(hours) < 0.05)
		{
			return hours == 0 ? "0 h" : "under 5 min";
		}
		if (Math.abs(hours) < 10)
		{
			return String.format(Locale.US, "%.1f h", hours);
		}
		return NumberFormat.getIntegerInstance(Locale.US).format(Math.round(hours)) + " h";
	}

	private static String n(double v)
	{
		return NumberFormat.getIntegerInstance(Locale.US).format(Math.round(v));
	}

	private static String gp(double v)
	{
		double a = Math.abs(v);
		String s = a >= 1e6 ? String.format(Locale.US, "%.1fM", a / 1e6) : a >= 1e3 ? String.format(Locale.US, "%.0fk", a / 1e3) : n(a);
		return (v < 0 ? "-" : "") + s;
	}

	private static JTextField search(String initial, Consumer<String> onChange)
	{
		JTextField f = new JTextField(initial);
		f.setToolTipText("Type to filter");
		f.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		f.setAlignmentX(Component.LEFT_ALIGNMENT);
		f.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e)
			{
				onChange.accept(f.getText());
			}

			public void removeUpdate(DocumentEvent e)
			{
				onChange.accept(f.getText());
			}

			public void changedUpdate(DocumentEvent e)
			{
				onChange.accept(f.getText());
			}
		});
		return f;
	}

	private Planner.Ctx lists()
	{
		String mode = plan != null ? plan.mode : "normal";
		if (lists == null || !mode.equals(listsMode))
		{
			lists = Planner.contextForLists(data, mode, prefs.settings());
			listsMode = mode;
		}
		return lists;
	}

	private String listsMode;

	private String actionName(String id)
	{
		Model.Action a = lists().action(id);
		if (a == null)
		{
			return id;
		}
		return a.bossName != null ? a.name + " (" + a.bossName + ")" : a.name;
	}

	// ------------------------------------------------------------ states

	void showLoggedOut()
	{
		snapshot = null;
		account.setText("Not logged in");
		status.setText("Log in to plan from your account.");
		planBox.removeAll();
		planBox.add(text("Log in and this panel reads your levels, quests, diaries and items, then plans the fastest route to your goal. Open your bank once so it can see your gear.", MUTED));
		gearBox.removeAll();
		wishBox.removeAll();
		doneBox.removeAll();
		revalidate();
		repaint();
	}

	void setAccount(AccountReader.Snapshot s, boolean noItemsSeen)
	{
		snapshot = s;
		account.setText(s.typeName() + " · total level " + s.totalLevel);
		if (noItemsSeen)
		{
			status.setText("Open your bank once so gear counts.");
		}
	}

	void showPlanning()
	{
		status.setText("Planning…");
	}

	void showError(String msg)
	{
		status.setText("Something went wrong");
		planBox.add(text("Error: " + esc(msg), BAD), 0);
		revalidate();
	}

	void showPlan(Model.Plan p, List<Model.GearRank> gear, Planner.Options o, long ms)
	{
		plan = p;
		gearRanks = gear;
		status.setText("Planned at " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + " (" + String.format(Locale.US, "%.1f", ms / 1000.0) + " s)");
		buildPlan(o);
		buildGear();
		buildWish();
		buildDone();
		revalidate();
		repaint();
	}

	void showCompare(Model.Compare c)
	{
		String msg;
		if (c.owned)
		{
			msg = "You already have " + esc(actionName(c.actionId)) + ".";
		}
		else
		{
			String verdict = c.saves > 0 ? "<font color='#6ec86e'>Worth it</font>" : "<font color='#e66e64'>Not worth it</font>";
			msg = "<b>" + esc(c.name) + "</b>: " + verdict + "<br>With it: " + h(c.withHours) + ", without: " + h(c.withoutHours)
				+ "<br>Getting it costs " + h(c.costHours) + "; the whole route is " + h(Math.abs(c.saves)) + (c.saves >= 0 ? " shorter." : " longer.")
				+ (c.required ? "<br>Your goal needs it anyway." : "");
		}
		compareLabel.setText("<html><div style='width:" + TEXT_W + "px'>" + msg + "</div></html>");
		revalidate();
	}

	// ------------------------------------------------------------ Plan tab

	private void buildPlan(Planner.Options o)
	{
		planBox.removeAll();
		JPanel sum = card();
		String goal = String.join(" + ", goalNames());
		sum.add(text("<b>" + esc(goal) + "</b> · " + ("iron".equals(o.mode) ? "Ironman" : "Normal") + " mode", Color.WHITE));
		sum.add(text("<font size='5'>" + h(plan.totalHours) + "</font> to go", Color.WHITE));
		sum.add(text("Training " + h(plan.training) + " · Quests " + h(plan.quests) + " · Unlocks " + h(plan.unlocks)
			+ " · Gear " + h(plan.gear) + " · " + ("iron".equals(o.mode) ? "Gathering supplies " : "Gold ") + h(plan.gold), MUTED));
		planBox.add(sum);
		if (!plan.stuck.isEmpty())
		{
			gap(planBox);
			planBox.add(text("No method left for: " + esc(String.join(", ", plan.stuck)) + ". Turn some methods back on under Options.", BAD));
		}
		if (plan.steps.isEmpty())
		{
			gap(planBox);
			planBox.add(text("Nothing left to do for this goal. Congratulations!", GOOD));
			return;
		}
		planBox.add(heading("Route (" + plan.steps.size() + " steps)"));
		int i = 0;
		for (Model.Step s : plan.steps)
		{
			i++;
			if (i > MAX_ROWS)
			{
				planBox.add(text("…and " + (plan.steps.size() - MAX_ROWS) + " more steps.", MUTED));
				break;
			}
			planBox.add(stepRow(i, s, i == 1));
			gap(planBox);
		}
		planBox.add(heading("Hours per skill"));
		JPanel grid = new JPanel(new GridLayout(0, 2, 4, 1));
		grid.setBackground(ColorScheme.DARK_GRAY_COLOR);
		grid.setAlignmentX(Component.LEFT_ALIGNMENT);
		plan.bySkill.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).forEach(e ->
		{
			JLabel l = new JLabel(e.getKey() + " " + h(e.getValue()));
			l.setForeground(MUTED);
			l.setFont(FontManager.getRunescapeSmallFont());
			grid.add(l);
		});
		planBox.add(grid);
		if (!plan.items.isEmpty())
		{
			planBox.add(heading("Resources"));
			for (Model.ItemTotal t : plan.items.values())
			{
				planBox.add(text(esc(t.name) + ": made " + n(t.made) + ", used " + n(t.used)
					+ (t.sold > 0 ? ", sold " + n(t.sold) : "") + (t.left > 0 ? ", left " + n(t.left) : ""), MUTED));
			}
		}
	}

	private JPanel stepRow(int i, Model.Step s, boolean next)
	{
		JPanel c = card();
		if (next)
		{
			c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, ColorScheme.BRAND_ORANGE),
				BorderFactory.createEmptyBorder(5, 5, 5, 6)));
		}
		String title;
		if ("train".equals(s.kind))
		{
			Integer from = s.from.get(s.skill), to = s.to.get(s.skill);
			title = esc(s.skill) + (from != null && to != null ? " " + from + " → " + to : "");
		}
		else
		{
			String kind = "quest".equals(s.kind) ? "Quest" : "gear".equals(s.kind) ? "Get" : "Unlock";
			title = kind + ": " + esc(s.name);
		}
		c.add(text((next ? "<font color='#ff981f'>Next</font> " : i + ". ") + "<b>" + title + "</b>", Color.WHITE));
		if ("train".equals(s.kind))
		{
			c.add(text(esc(s.name), MUTED));
		}
		StringBuilder line = new StringBuilder(h(s.hours));
		if (s.goldHours > 0.05)
		{
			line.append(" + ").append(h(s.goldHours)).append(" for supplies");
		}
		List<String> side = new ArrayList<>();
		for (Map.Entry<String, Double> g : s.gains.entrySet())
		{
			if (!g.getKey().equals(s.skill) && g.getValue() >= 1)
			{
				Integer f = s.from.get(g.getKey()), t = s.to.get(g.getKey());
				side.add(g.getKey() + (f != null && t != null && t > f ? " " + f + "→" + t : ""));
			}
		}
		if (!side.isEmpty())
		{
			line.append("<br>Also: ").append(esc(String.join(", ", side)));
		}
		if (!s.made.isEmpty())
		{
			List<String> m = new ArrayList<>();
			s.made.forEach((k, v) -> m.add(n(v) + " " + itemName(k)));
			line.append("<br>Makes ").append(esc(String.join(", ", m)));
		}
		if (!s.used.isEmpty())
		{
			List<String> m = new ArrayList<>();
			s.used.forEach((k, v) -> m.add(n(v) + " " + itemName(k)));
			line.append("<br>Uses ").append(esc(String.join(", ", m)));
		}
		c.add(text(line.toString(), MUTED));
		StringBuilder tip = new StringBuilder("<html><div style='width:260px'>");
		if (s.note != null)
		{
			tip.append(esc(s.note)).append("<br>");
		}
		if ("train".equals(s.kind))
		{
			String[] afk = data.afkFor(s.id);
			tip.append("AFK: ").append(afk[0]).append(afk[1].isEmpty() ? "" : " (~" + afk[1] + " s between clicks)").append("<br>");
			if (s.gph != 0)
			{
				tip.append("gp/hr at start: ").append(gp(s.gph)).append("<br>");
			}
		}
		if (s.conf != null)
		{
			tip.append("Data: ").append("est".equals(s.conf) ? "estimate, verify on the wiki" : esc(s.conf)).append("<br>");
		}
		if (s.src != null)
		{
			tip.append(esc(s.src));
		}
		tip.append("</div></html>");
		c.setToolTipText(tip.toString());
		return c;
	}

	private String itemName(String id)
	{
		for (Model.Item it : data.items)
		{
			if (it.id.equals(id))
			{
				return it.name;
			}
		}
		return id;
	}

	private List<String> goalNames()
	{
		List<String> out = new ArrayList<>();
		for (String g : prefs.goals())
		{
			Model.Goal goal = data.goals.get(g);
			if (goal != null)
			{
				out.add(goal.name.replaceAll(" \\(.*\\)", ""));
			}
		}
		return out.isEmpty() ? List.of("Max cape") : out;
	}

	// ------------------------------------------------------------ Gear tab

	private void buildGear()
	{
		gearBox.removeAll();
		gearBox.add(text("How many hours each piece saves on your current route, minus the hours to get it. "
			+ "<b>Check</b> re-plans with and without it for an exact answer (a few seconds).", MUTED));
		gap(gearBox);
		compareLabel.setForeground(Color.WHITE);
		compareLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
		gearBox.add(compareLabel);
		Set<String> wish = prefs.wishlist();
		String[][] tiers = {{"early", "Early game"}, {"mid", "Mid game"}, {"end", "End game"}};
		for (String[] t : tiers)
		{
			List<Model.GearRank> rows = new ArrayList<>();
			for (Model.GearRank g : gearRanks)
			{
				if (t[0].equals(g.tier))
				{
					rows.add(g);
				}
			}
			if (rows.isEmpty())
			{
				continue;
			}
			rows.sort(Comparator.comparingDouble((Model.GearRank g) -> -g.net));
			gearBox.add(heading(t[1]));
			for (Model.GearRank g : rows)
			{
				JPanel c = card();
				String state = g.owned ? "<font color='#6ec86e'>Owned</font>" : g.inPlan ? "<font color='#ff981f'>In your plan</font>"
					: g.net > 0 ? "<font color='#6ec86e'>Worth it</font>" : "<font color='#9a9a9a'>Not worth it yet</font>";
				c.add(text("<b>" + esc(g.name) + "</b> · " + state, Color.WHITE));
				if (!g.owned)
				{
					c.add(text("Saves " + h(g.saves) + ", costs " + h(g.cost) + (g.gp > 0 ? " (" + gp(g.gp) + " gp)" : "")
						+ " · net " + (g.net >= 0.05 ? "+" : g.net <= -0.05 ? "-" : "") + h(Math.abs(g.net))
						+ (g.helps.isEmpty() ? "" : "<br>Helps " + esc(String.join(", ", g.helps))), MUTED));
					JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
					btns.setBackground(ColorScheme.DARKER_GRAY_COLOR);
					btns.setAlignmentX(Component.LEFT_ALIGNMENT);
					JButton check = new JButton("Check");
					check.addActionListener(e ->
					{
						compareLabel.setText("<html><div style='width:" + TEXT_W + "px'>Checking " + esc(g.name) + "…</div></html>");
						plugin.compare(g.id);
					});
					JCheckBox want = new JCheckBox("Wishlist", wish.contains(g.id));
					want.setBackground(ColorScheme.DARKER_GRAY_COLOR);
					want.setForeground(Color.WHITE);
					want.addActionListener(e -> toggleWish(g.id, want.isSelected()));
					btns.add(check);
					btns.add(Box.createHorizontalStrut(6));
					btns.add(want);
					c.add(btns);
				}
				c.setToolTipText(g.note == null ? null : "<html><div style='width:260px'>" + esc(g.note) + "</div></html>");
				gearBox.add(c);
				gap(gearBox);
			}
		}
	}

	private void toggleWish(String id, boolean on)
	{
		Set<String> w = prefs.wishlist();
		if (on)
		{
			w.add(id);
		}
		else
		{
			w.remove(id);
		}
		prefs.wishlist(w);
		plugin.replan();
	}

	// ------------------------------------------------------------ Wishlist tab

	private void buildWish()
	{
		wishBox.removeAll();
		wishBox.add(text("Tick anything you want, even if it does not speed up maxing (a boss unique, a quest, a gear piece). "
			+ "The plan always includes it and shows the time it costs.", MUTED));
		gap(wishBox);
		Set<String> wish = prefs.wishlist();
		if (!wish.isEmpty())
		{
			wishBox.add(heading("On your wishlist"));
			for (String id : wish)
			{
				wishBox.add(check(actionName(id), true, true, on -> toggleWish(id, on)));
			}
		}
		wishBox.add(heading("Add"));
		JTextField f = search(wishFilter, s ->
		{
			wishFilter = s;
			fillWishResults();
		});
		wishBox.add(f);
		wishResults.setAlignmentX(Component.LEFT_ALIGNMENT);
		wishBox.add(wishResults);
		fillWishResults();
	}

	private final JPanel wishResults = column();

	private void fillWishResults()
	{
		wishResults.removeAll();
		Set<String> wish = prefs.wishlist();
		String q = wishFilter.trim().toLowerCase(Locale.ROOT);
		int shown = 0;
		for (Model.Action a : lists().actions())
		{
			String id = a.linkId != null ? a.linkId : a.id;
			if (wish.contains(id) || wish.contains(a.id))
			{
				continue;
			}
			String label = a.bossName != null ? a.name + " (" + a.bossName + ")" : a.name;
			if (!q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q))
			{
				continue;
			}
			if (q.isEmpty() && a.trophy)
			{
				continue; // boss uniques only when searched for
			}
			if (++shown > 60)
			{
				wishResults.add(text("Type to narrow the list…", MUTED));
				break;
			}
			wishResults.add(check(label, false, true, on ->
			{
				toggleWish(id, on);
				buildWish();
				wishBox.revalidate();
			}));
		}
		if (q.isEmpty())
		{
			wishResults.add(text("Search to find boss drops (e.g. \"whip\", \"Zulrah\").", MUTED));
		}
		wishResults.revalidate();
		wishResults.repaint();
	}

	private JCheckBox check(String label, boolean on, boolean enabled, Consumer<Boolean> onToggle)
	{
		JCheckBox b = new JCheckBox("<html><div style='width:" + (TEXT_W - 20) + "px'>" + esc(label) + "</div></html>", on);
		b.setEnabled(enabled);
		b.setForeground(enabled ? Color.WHITE : GOOD);
		b.setBackground(ColorScheme.DARK_GRAY_COLOR);
		b.setAlignmentX(Component.LEFT_ALIGNMENT);
		b.addActionListener(e -> onToggle.accept(b.isSelected()));
		return b;
	}

	// ------------------------------------------------------------ Done tab

	private void buildDone()
	{
		doneBox.removeAll();
		doneBox.add(text("Ticked and greyed out = found on your account (quests, diaries, items in your bank, inventory or worn). "
			+ "Tick anything else you have done; it is saved for this account.", MUTED));
		gap(doneBox);
		JTextField f = search(doneFilter, s ->
		{
			doneFilter = s;
			fillDone();
		});
		doneBox.add(f);
		doneResults.setAlignmentX(Component.LEFT_ALIGNMENT);
		doneBox.add(doneResults);
		fillDone();
	}

	private final JPanel doneResults = column();

	private void fillDone()
	{
		doneResults.removeAll();
		Set<String> auto = snapshot != null ? snapshot.autoDone : new LinkedHashSet<>();
		Set<String> manual = prefs.manualDone();
		String q = doneFilter.trim().toLowerCase(Locale.ROOT);
		Map<String, List<Model.Action>> groups = new LinkedHashMap<>();
		groups.put("Quests", new ArrayList<>());
		groups.put("Diaries and unlocks", new ArrayList<>());
		groups.put("Gear", new ArrayList<>());
		groups.put("Boss drops (search to show)", new ArrayList<>());
		for (Model.Action a : lists().actions())
		{
			String label = a.bossName != null ? a.name + " (" + a.bossName + ")" : a.name;
			if (!q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q))
			{
				continue;
			}
			String g = "quest".equals(a.kind) ? "Quests" : "unlock".equals(a.kind) ? "Diaries and unlocks"
				: a.trophy ? "Boss drops (search to show)" : "Gear";
			if (a.trophy && q.isEmpty() && !auto.contains(a.id) && !manual.contains(a.id))
			{
				continue;
			}
			groups.get(g).add(a);
		}
		for (Map.Entry<String, List<Model.Action>> e : groups.entrySet())
		{
			if (e.getValue().isEmpty())
			{
				continue;
			}
			doneResults.add(heading(e.getKey()));
			int shown = 0;
			for (Model.Action a : e.getValue())
			{
				if (++shown > 120)
				{
					doneResults.add(text("Type to narrow the list…", MUTED));
					break;
				}
				boolean isAuto = auto.contains(a.id);
				String label = a.bossName != null ? a.name + " (" + a.bossName + ")" : a.name;
				doneResults.add(check(isAuto ? label + " (found)" : label, isAuto || manual.contains(a.id), !isAuto, on ->
				{
					Set<String> m = prefs.manualDone();
					if (on)
					{
						m.add(a.id);
					}
					else
					{
						m.remove(a.id);
					}
					prefs.manualDone(m);
					plugin.replan();
				}));
			}
		}
		doneResults.revalidate();
		doneResults.repaint();
	}

	// ------------------------------------------------------------ Options tab

	private void buildOptions()
	{
		optionsBox.removeAll();
		optionsBox.add(heading("Mode"));
		JComboBox<String> mode = new JComboBox<>(new String[]{"From my account", "Normal", "Ironman"});
		String m = prefs.mode();
		mode.setSelectedIndex("normal".equals(m) ? 1 : "iron".equals(m) ? 2 : 0);
		mode.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		mode.setAlignmentX(Component.LEFT_ALIGNMENT);
		mode.addActionListener(e ->
		{
			prefs.mode(new String[]{"auto", "normal", "iron"}[mode.getSelectedIndex()]);
			lists = null;
			plugin.replan();
		});
		optionsBox.add(mode);
		optionsBox.add(text("Group Ironman counts as Ironman for now.", MUTED));

		optionsBox.add(heading("Your goal"));
		for (Model.Goal g : data.goals.values())
		{
			optionsBox.add(check(g.name, prefs.goals().contains(g.id), true, on ->
			{
				List<String> goals = new ArrayList<>(prefs.goals());
				goals.remove(g.id);
				if (on)
				{
					goals.add(g.id);
				}
				if (goals.isEmpty())
				{
					goals.add("max");
				}
				prefs.goals(goals);
				plugin.replan();
			}));
		}

		optionsBox.add(heading("Settings"));
		Model.Settings s = prefs.settings();
		optionsBox.add(check("Allow tick manipulation (click intensive)", s.allowTick, true, on -> saveSetting(x -> x.allowTick = on)));
		optionsBox.add(check("Allow Wilderness methods (PK risk)", s.allowWildy, true, on -> saveSetting(x -> x.allowWildy = on)));
		optionsBox.add(check("Let the planner pick quests and unlocks", s.autoQuests, true, on -> saveSetting(x -> x.autoQuests = on)));
		optionsBox.add(check("Re-plan when I level up", prefs.replanOnLevelUp(), true, prefs::replanOnLevelUp));
		optionsBox.add(numberField("Normal: gp/hr you can earn", s.gpRate, v -> saveSetting(x -> x.gpRate = v)));
		optionsBox.add(numberField("Ironman: supplies gathered per hour (gp value)", s.ironGpRate, v -> saveSetting(x -> x.ironGpRate = v)));

		optionsBox.add(heading("Methods"));
		optionsBox.add(text("Untick a method to keep it out of your plan.", MUTED));
		List<String> skills = new ArrayList<>();
		skills.add("All skills");
		skills.addAll(List.of(Xp.SKILLS));
		JComboBox<String> skill = new JComboBox<>(skills.toArray(new String[0]));
		skill.setSelectedItem(methodSkill);
		skill.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		skill.setAlignmentX(Component.LEFT_ALIGNMENT);
		skill.addActionListener(e ->
		{
			methodSkill = (String) skill.getSelectedItem();
			fillMethods();
		});
		optionsBox.add(skill);
		methodsList.setAlignmentX(Component.LEFT_ALIGNMENT);
		optionsBox.add(methodsList);
		fillMethods();

		optionsBox.add(heading("Add a method"));
		optionsBox.add(addMethodForm());
		List<JsonObject> mine = prefs.customMethods();
		if (!mine.isEmpty())
		{
			optionsBox.add(heading("Your methods"));
			for (int i = 0; i < mine.size(); i++)
			{
				JsonObject c = mine.get(i);
				int idx = i;
				JPanel row = card();
				row.add(text("<b>" + esc(PlannerData.str(c, "name")) + "</b> · " + esc(PlannerData.str(c, "skill")) + " "
					+ c.get("lo").getAsInt() + "–" + c.get("hi").getAsInt() + ", " + n(c.get("xph").getAsDouble()) + " xp/hr", Color.WHITE));
				JButton del = new JButton("Remove");
				del.addActionListener(e ->
				{
					List<JsonObject> list = prefs.customMethods();
					list.remove(idx);
					prefs.customMethods(list);
					buildOptions();
					plugin.replan();
				});
				row.add(del);
				optionsBox.add(row);
				gap(optionsBox);
			}
		}
		optionsBox.revalidate();
		optionsBox.repaint();
	}

	private final JPanel methodsList = column();

	private void fillMethods()
	{
		methodsList.removeAll();
		Set<String> off = prefs.disabled();
		for (JsonObject m : data.methods)
		{
			String sk = PlannerData.str(m, "skill");
			if (!"All skills".equals(methodSkill) && !methodSkill.equals(sk))
			{
				continue;
			}
			String id = PlannerData.str(m, "id");
			String label = ("All skills".equals(methodSkill) ? sk + ": " : "") + PlannerData.str(m, "name");
			methodsList.add(check(label, !off.contains(id), true, on ->
			{
				Set<String> d = prefs.disabled();
				if (on)
				{
					d.remove(id);
				}
				else
				{
					d.add(id);
				}
				prefs.disabled(d);
				plugin.replan();
			}));
		}
		methodsList.revalidate();
		methodsList.repaint();
	}

	private JPanel numberField(String label, double value, Consumer<Double> onSave)
	{
		JPanel p = column();
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(text(esc(label), MUTED));
		JTextField f = new JTextField(String.valueOf((long) value));
		f.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		f.setAlignmentX(Component.LEFT_ALIGNMENT);
		f.setToolTipText("Press Enter to save");
		f.addActionListener(e ->
		{
			try
			{
				double v = Double.parseDouble(f.getText().replace(",", "").trim());
				if (v > 0)
				{
					onSave.accept(v);
				}
			}
			catch (NumberFormatException ex)
			{
				f.setText(String.valueOf((long) value));
			}
		});
		p.add(f);
		return p;
	}

	private void saveSetting(Consumer<Model.Settings> change)
	{
		Model.Settings s = prefs.settings();
		change.accept(s);
		prefs.settings(s);
		lists = null;
		plugin.replan();
	}

	private JPanel addMethodForm()
	{
		JPanel p = card();
		JTextField name = new JTextField();
		JComboBox<String> skill = new JComboBox<>(Xp.SKILLS);
		JTextField lo = new JTextField("1"), hi = new JTextField("99"), xph = new JTextField(), gph = new JTextField("0");
		p.add(text("Name", MUTED));
		p.add(name);
		p.add(text("Skill", MUTED));
		p.add(skill);
		JPanel lv = new JPanel(new GridLayout(1, 4, 3, 0));
		lv.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		JLabel l1 = new JLabel("From");
		JLabel l2 = new JLabel("To");
		l1.setForeground(MUTED);
		l2.setForeground(MUTED);
		lv.add(l1);
		lv.add(lo);
		lv.add(l2);
		lv.add(hi);
		lv.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(lv);
		p.add(text("XP per hour", MUTED));
		p.add(xph);
		p.add(text("gp per hour (negative = costs gold)", MUTED));
		p.add(gph);
		JLabel err = new JLabel();
		err.setForeground(BAD);
		JButton add = new JButton("Add method");
		add.addActionListener(e ->
		{
			JsonObject c = new JsonObject();
			c.addProperty("id", "custom_" + System.currentTimeMillis());
			c.addProperty("name", name.getText().trim().isEmpty() ? "My method" : name.getText().trim());
			c.addProperty("skill", (String) skill.getSelectedItem());
			try
			{
				c.addProperty("lo", Integer.parseInt(lo.getText().trim()));
				c.addProperty("hi", Integer.parseInt(hi.getText().trim()));
				c.addProperty("xph", Double.parseDouble(xph.getText().replace(",", "").trim()));
				c.addProperty("gph", Double.parseDouble(gph.getText().replace(",", "").trim()));
			}
			catch (NumberFormatException ex)
			{
				err.setText("Levels and numbers only, please.");
				return;
			}
			JsonObject clean = Planner.sanitizeCustom(c, 0);
			if (clean == null)
			{
				err.setText("XP per hour must be above 0.");
				return;
			}
			List<JsonObject> list = prefs.customMethods();
			list.add(clean);
			prefs.customMethods(list);
			buildOptions();
			plugin.replan();
		});
		for (Component comp : p.getComponents())
		{
			if (comp instanceof JTextField || comp instanceof JComboBox)
			{
				((javax.swing.JComponent) comp).setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
				((javax.swing.JComponent) comp).setAlignmentX(Component.LEFT_ALIGNMENT);
			}
		}
		p.add(Box.createVerticalStrut(4));
		p.add(add);
		p.add(err);
		return p;
	}
}
