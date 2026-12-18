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
import java.util.Arrays;
import java.util.HashMap;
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
	private final JPanel whatIfBox = column();
	private final JLabel whatIfResult = new JLabel();
	private String whatIfSkill = "Runecraft";
	private String whatIfMethod;
	private final JLabel compareLabel = new JLabel();
	private final JPanel trackerBox = column();
	private Planner.Options lastOptions;

	private AccountReader.Snapshot snapshot;
	private Model.Plan plan;
	/** What the account holds right now (bank, inventory, group storage), for "you have / you need". */
	private volatile Map<String, Double> owned = new LinkedHashMap<>();
	private volatile long ownedCoins;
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
		trackerBox.setAlignmentX(Component.LEFT_ALIGNMENT);
		head.add(Box.createVerticalStrut(4));
		head.add(trackerBox);
		add(head, BorderLayout.NORTH);

		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("Plan", scroll(planBox));
		tabs.addTab("Gear", scroll(gearBox));
		tabs.addTab("Wish", scroll(wishBox));
		tabs.addTab("Done", scroll(doneBox));
		tabs.addTab("What if", scroll(whatIfBox));
		tabs.addTab("Options", scroll(optionsBox));
		tabs.setToolTipTextAt(2, "Wishlist: things the plan must include");
		tabs.setToolTipTextAt(4, "What does training one method from level A to B take and give?");
		tabs.setToolTipTextAt(3, "Quests, diaries and items you already have");
		add(tabs, BorderLayout.CENTER);

		showLoggedOut();
		buildOptions();
		buildWhatIf();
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
		account.setText(s.typeName() + " · total " + s.totalLevel + " · " + s.questPoints + " QP");
		if (noItemsSeen)
		{
			status.setText("Open your bank once so gear counts.");
		}
	}

	void setStatus(String s)
	{
		status.setText(s);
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

	void setOwned(Map<String, Double> items, long coins)
	{
		owned = items == null ? new LinkedHashMap<>() : new LinkedHashMap<>(items);
		ownedCoins = coins;
	}

	/**
	 * "You have / you need" for one of the next steps: walks the route from the start with what
	 * you hold now, taking each step's supplies and adding what it makes. Null past the first few
	 * steps (the bank will have changed by then) or when a step needs nothing.
	 */
	String haveNeed(Model.Step target)
	{
		if (plan == null || !"train".equals(target.kind))
		{
			return null;
		}
		Map<String, Double> left = new LinkedHashMap<>(owned);
		double coins = ownedCoins;
		int seen = 0;
		for (Model.Step s : plan.steps)
		{
			if (!"train".equals(s.kind))
			{
				continue;
			}
			if (++seen > 6)
			{
				return null;
			}
			Map<String, Double> need = new LinkedHashMap<>(s.used);
			s.shortfall.forEach((k, v) -> need.merge(k, v, Double::sum));
			if (s == target || (s.id.equals(target.id) && s.from.equals(target.from)))
			{
				List<String> parts = new ArrayList<>();
				boolean normal = "normal".equals(plan.mode);
				for (Map.Entry<String, Double> e : need.entrySet())
				{
					if (e.getValue() < 1)
					{
						continue;
					}
					double have = Math.min(left.getOrDefault(e.getKey(), 0.0), e.getValue());
					boolean ok = have >= e.getValue() - 0.5;
					parts.add("<font color='" + (ok ? "#3fa66b" : "#d08a3a") + "'>" + esc(itemName(e.getKey())) + ": " + n(have) + " / " + n(e.getValue())
						+ (ok ? "" : " (" + (normal && !untradeable(e.getKey()) ? "buy " : "get ") + n(e.getValue() - have) + ")") + "</font>");
				}
				if (normal && s.netGp < -1000)
				{
					boolean ok = coins >= -s.netGp;
					parts.add("<font color='" + (ok ? "#3fa66b" : "#d08a3a") + "'>Coins: " + gp(Math.max(0, coins)) + " / " + gp(-s.netGp) + "</font>");
				}
				return parts.isEmpty() ? null : String.join("<br>", parts);
			}
			for (Map.Entry<String, Double> e : need.entrySet())
			{
				left.computeIfPresent(e.getKey(), (k, v) -> Math.max(0, v - e.getValue()));
			}
			s.made.forEach((k, v) -> left.merge(k, v, Double::sum));
			coins += s.netGp;
		}
		return null;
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
		buildWhatIf();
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

	/** Short title of a step, e.g. "Fishing 45 → 50" or "Quest: Waterfall Quest". */
	static String stepTitle(Model.Step s)
	{
		if ("train".equals(s.kind))
		{
			Integer from = s.from.get(s.skill), to = s.to.get(s.skill);
			return s.skill + (from != null && to != null ? " " + from + " → " + to : "");
		}
		String kind = "quest".equals(s.kind) ? "Quest" : "gear".equals(s.kind) ? "Get" : "Unlock";
		return kind + ": " + s.name;
	}

	// ------------------------------------------------------------ current step tracker

	void showTracker(MaxPlannerPlugin.Tracker t)
	{
		trackerBox.removeAll();
		if (t == null || t.step == null || snapshot == null)
		{
			trackerBox.revalidate();
			return;
		}
		JPanel c = card();
		c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, ColorScheme.BRAND_ORANGE),
			BorderFactory.createEmptyBorder(5, 5, 5, 6)));
		c.add(text("<font color='#ff981f'>Now</font> <b>" + esc(stepTitle(t.step)) + "</b>"
			+ ("train".equals(t.step.kind) ? "<br>" + esc(t.step.name) : ""), Color.WHITE));
		if ("train".equals(t.step.kind) && t.xpTo > t.xpFrom)
		{
			double frac = Math.max(0, Math.min(1, (t.xpNow - t.xpFrom) / (t.xpTo - t.xpFrom)));
			javax.swing.JProgressBar bar = new javax.swing.JProgressBar(0, 1000);
			bar.setValue((int) (frac * 1000));
			bar.setStringPainted(true);
			bar.setString(Math.round(frac * 100) + "%");
			bar.setForeground(ColorScheme.BRAND_ORANGE);
			bar.setBackground(ColorScheme.DARK_GRAY_COLOR);
			bar.setAlignmentX(Component.LEFT_ALIGNMENT);
			bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 14));
			c.add(Box.createVerticalStrut(3));
			c.add(bar);
			double left = Math.max(0, t.xpTo - t.xpNow);
			StringBuilder b = new StringBuilder(n(left) + " XP left");
			if (t.expectedXph > 0)
			{
				b.append(" · about ").append(h(left / t.expectedXph)).append(" at the planned ").append(k(t.expectedXph)).append("/hr");
			}
			if (t.paceMs >= MaxPlannerPlugin.MIN_PACE_MS && t.paceXph > 0)
			{
				b.append("<br>Your pace: <b>").append(k(t.paceXph)).append(" XP/hr</b> over ").append(t.paceMs / 60000).append(" min");
				if (t.expectedXph > 0)
				{
					int pct = (int) Math.round(100 * t.paceXph / t.expectedXph);
					b.append(" (").append(pct).append("% of plan)");
				}
			}
			else
			{
				b.append("<br>Measuring your pace: ").append(t.paceMs / 60000).append(" of ").append(MaxPlannerPlugin.MIN_PACE_MS / 60000).append(" min trained");
			}
			String hn = haveNeed(t.step);
			if (hn != null)
			{
				b.append("<br><b>You have / you need:</b><br>").append(hn);
			}
			String have = haveAfter(t.step);
			if (have != null)
			{
				b.append("<br>When done you'll have: ").append(esc(have));
			}
			c.add(text(b.toString(), MUTED));
			if (t.paceMs >= MaxPlannerPlugin.MIN_PACE_MS && t.expectedXph > 0 && t.paceXph > 0)
			{
				JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
				btns.setBackground(ColorScheme.DARKER_GRAY_COLOR);
				btns.setAlignmentX(Component.LEFT_ALIGNMENT);
				JButton use = new JButton("Use my pace");
				use.setToolTipText("<html><div style='width:240px'>Plan " + esc(t.step.name) + " at your measured pace from now on. "
					+ "Only press this if that is the method you have been doing. Reset it under Options.</div></html>");
				use.addActionListener(e -> plugin.usePace(t));
				JButton reset = new JButton("Reset");
				reset.setToolTipText("Start measuring your pace again");
				reset.addActionListener(e -> plugin.resetPace());
				btns.add(use);
				btns.add(Box.createHorizontalStrut(4));
				btns.add(reset);
				c.add(btns);
			}
		}
		else if (!"train".equals(t.step.kind))
		{
			JButton done = new JButton("I've done this");
			done.addActionListener(e -> markDone(t.step.id));
			c.add(done);
		}
		trackerBox.add(c);
		trackerBox.revalidate();
		trackerBox.repaint();
	}

	private static String k(double v)
	{
		return v >= 10_000 ? Math.round(v / 1000) + "k" : n(v);
	}

	private void markDone(String id)
	{
		Set<String> m = prefs.manualDone();
		m.add(id);
		prefs.manualDone(m);
		plugin.replan();
	}

	private void skipMethod(String id)
	{
		Set<String> d = prefs.disabled();
		d.add(id);
		prefs.disabled(d);
		fillMethods();
		plugin.replan();
	}

	/** The route as tab-separated rows for Excel or Google Sheets. Same columns as the website. */
	private String planSheet()
	{
		StringBuilder b = new StringBuilder("Step\tTask\tMethod\tHours\tGold or gathering hours\tHours so far\tYou'll have\tDone\n");
		double clock = 0;
		int i = 0;
		for (Model.Step s : plan.steps)
		{
			clock += s.hours + s.goldHours;
			b.append(++i).append('\t').append(stepTitle(s).replaceAll("[\t\r\n]+", " ")).append('\t')
				.append("train".equals(s.kind) ? s.name.replaceAll("[\t\r\n]+", " ") : "").append('\t')
				.append(s.hours).append('\t').append(s.goldHours).append('\t')
				.append(Math.round(clock * 100) / 100.0).append('\t').append(heldText(s)).append("\t\n");
		}
		return b.toString();
	}

	/** The whole route as plain text, for notes or sharing. */
	private String planText()
	{
		StringBuilder b = new StringBuilder();
		b.append("Max Planner: ").append(String.join(" + ", goalNames())).append(", ")
			.append(modeName(plan.mode)).append(" mode, ").append(h(plan.totalHours)).append(" to go\n\n");
		int i = 0;
		for (Model.Step s : plan.steps)
		{
			b.append(++i).append(". ").append(stepTitle(s));
			if ("train".equals(s.kind))
			{
				b.append(" - ").append(s.name);
			}
			b.append(" (").append(h(s.hours)).append(")\n");
		}
		return b.toString();
	}

	// ------------------------------------------------------------ Plan tab

	/** The next few days at the hours a day from Options (a step can run over several days). */
	private void buildDays()
	{
		double perDay = prefs.hoursPerDay();
		List<StringBuilder> days = new ArrayList<>();
		StringBuilder day = new StringBuilder();
		double left = perDay;
		Map<String, Double> need = new LinkedHashMap<>();
		double spent = 0, made = 0;
		for (Model.Step st : plan.steps)
		{
			double whole = st.hours + st.goldHours, h = whole;
			while (h > 1e-6 && days.size() < 3)
			{
				double take = Math.min(h, left);
				if ("train".equals(st.kind) && whole > 0)
				{
					double f = Math.min(1, take / whole);
					st.shortfall.forEach((k, v) -> need.merge(k, v * f, Double::sum));
					if (st.netGp < 0)
					{
						spent -= st.netGp * f;
					}
					else
					{
						made += st.netGp * f;
					}
				}
				day.append(day.length() > 0 ? " · " : "").append(esc(stepTitle(st))).append(" (").append(h(take))
					.append(whole > take + 1e-6 ? " of " + h(whole) : "").append(")");
				h -= take;
				left -= take;
				if (left <= 1e-6)
				{
					days.add(day);
					day = new StringBuilder();
					left = perDay;
				}
			}
			if (days.size() >= 3)
			{
				break;
			}
		}
		if (day.length() > 0 && days.size() < 3)
		{
			days.add(day);
		}
		if (days.isEmpty())
		{
			return;
		}
		planBox.add(heading("Next " + days.size() + (days.size() == 1 ? " day" : " days") + " (" + n(perDay) + " h a day)"));
		for (int i = 0; i < days.size(); i++)
		{
			planBox.add(text("<b>Day " + (i + 1) + "</b>: " + days.get(i), MUTED));
		}
		// supplies for these days: what to buy (Normal) or gather (Ironman), and gp in and out
		boolean normal = "normal".equals(plan.mode);
		List<String> items = new ArrayList<>();
		need.entrySet().stream().filter(e -> e.getValue() >= 1).sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
			.forEach(e -> items.add(n(e.getValue()) + " " + itemName(e.getKey())));
		StringBuilder sup = new StringBuilder();
		if (!items.isEmpty())
		{
			sup.append(normal ? "Buy " : "Gather ").append(esc(String.join(", ", items))).append(". ");
		}
		if (normal && spent >= 1000)
		{
			sup.append("Costs about ").append(gp(spent)).append(" gp. ");
		}
		if (normal && made >= 1000)
		{
			sup.append("Makes about ").append(gp(made)).append(" gp.");
		}
		if (sup.length() > 0)
		{
			planBox.add(text("<b>Supplies</b>: " + sup.toString().trim(), MUTED));
		}
	}

	private static String pct(Double v, double total)
	{
		return Math.round(100 * (v == null ? 0 : v) / Math.max(1e-9, total)) + "%";
	}

	private void buildPlan(Planner.Options o)
	{
		lastOptions = o;
		planBox.removeAll();
		JPanel sum = card();
		String goal = String.join(" + ", goalNames());
		boolean group = plan.group != null;
		sum.add(text("<b>" + esc(goal) + "</b> · " + modeName(o.mode) + " mode", Color.WHITE));
		sum.add(text("<font size='5'>" + h(plan.totalHours) + "</font> to go" + (group ? " on the main" : ""), Color.WHITE));
		double days = plan.totalHours / prefs.hoursPerDay();
		sum.add(text("At " + n(prefs.hoursPerDay()) + " h a day: about " + (days >= 365 ? String.format(Locale.US, "%.1f years", days / 365) : Math.round(days) + " days")
			+ ", around " + java.time.LocalDate.now().plusDays(Math.round(days)).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)), MUTED));
		sum.add(text("Training " + h(plan.training) + " · Quests " + h(plan.quests) + " · Unlocks " + h(plan.unlocks)
			+ " · Gear " + h(plan.gear) + " · " + ("normal".equals(o.mode) ? "Gold " : "Gathering supplies ") + h(plan.gold), MUTED));
		if (plan.training > 0)
		{
			double t = plan.training;
			String line = "Training time: " + pct(plan.afk.get("High"), t) + " very AFK, " + pct(plan.afk.get("Medium"), t) + " somewhat AFK, "
				+ pct(plan.afk.get("Low"), t) + " click-intensive";
			if (prefs.settings().afkWeight > 0)
			{
				line += ". Effort, counting AFK time as lighter: " + h(plan.score);
			}
			sum.add(text(line, MUTED));
		}
		if (!plan.gatherXp.isEmpty())
		{
			StringBuilder g = new StringBuilder();
			plan.gatherXp.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).forEach(e ->
				g.append(g.length() > 0 ? ", " : "").append(e.getKey()).append(" ").append(String.format(Locale.US, "%.1fM", e.getValue() / 1e6)));
			sum.add(text("Gathering your own supplies also trains " + g + " XP (estimates)", MUTED));
		}
		if (plan.birdhouseRuns > 0)
		{
			Double hx = plan.birdhouseXp.get("Hunter");
			sum.add(text("Bird house runs between steps: about " + n(plan.birdhouseRuns) + " runs, " + h(plan.birdhouseHours)
				+ (hx != null ? ", " + n(hx) + " Hunter XP" : ""), MUTED));
		}
		if (o.startGp > 0 || !o.startStock.isEmpty())
		{
			List<String> have = new ArrayList<>();
			if (o.startGp > 0)
			{
				have.add(gp(o.startGp) + " coins");
			}
			o.startStock.forEach((id, q) -> have.add(n(q) + " " + itemName(id)));
			sum.add(text("Counting what you have: " + esc(String.join(", ", have)), MUTED));
		}
		JButton copy = new JButton("Copy plan as text");
		copy.addActionListener(e -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
			.setContents(new java.awt.datatransfer.StringSelection(planText()), null));
		JButton sheet = new JButton("Copy for a spreadsheet");
		sheet.setToolTipText("Tab-separated rows: paste into cell A1 of Excel or Google Sheets");
		sheet.addActionListener(e -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
			.setContents(new java.awt.datatransfer.StringSelection(planSheet()), null));
		sum.add(Box.createVerticalStrut(3));
		sum.add(copy);
		sum.add(Box.createVerticalStrut(3));
		sum.add(sheet);
		planBox.add(sum);
		if (group)
		{
			buildGroup();
		}
		String role = prefs.groupRole();
		if (!"main".equals(role) && ((snapshot != null && snapshot.group()) || "gim".equals(prefs.mode())))
		{
			buildHelperJobs(role);
		}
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
		buildDays();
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
		if (!plan.milestones.isEmpty())
		{
			planBox.add(heading("Milestones"));
			DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US);
			for (Model.Milestone m : plan.milestones)
			{
				String when = java.time.LocalDate.now().plusDays(Math.round(m.hours / prefs.hoursPerDay())).format(fmt);
				planBox.add(text(esc(m.label) + ": after " + h(m.hours) + ", around " + when, MUTED));
			}
		}
		if (!plan.items.isEmpty())
		{
			planBox.add(heading("Resources"));
			for (Model.ItemTotal t : plan.items.values())
			{
				planBox.add(text(esc(t.name) + ": made " + n(t.made) + ", used " + n(t.used)
					+ (t.sold > 0 ? ", sold " + n(t.sold) : "") + (t.left > 0 ? ", left " + n(t.left) : ""), MUTED));
			}
		}
		// what the route uses beyond its own stockpile: bought (Normal) or gathered separately (Ironman)
		Map<String, Double> extra = new LinkedHashMap<>();
		for (Model.Step st : plan.steps)
		{
			st.shortfall.forEach((k, v) -> extra.merge(k, v, Double::sum));
		}
		extra.values().removeIf(v -> v < 1);
		if (!extra.isEmpty())
		{
			boolean iron = !"normal".equals(plan.mode);
			planBox.add(heading(iron ? "Gathered separately" : "Bought"));
			List<String> parts = new ArrayList<>();
			extra.forEach((k, v) -> parts.add(n(Math.round(v)) + " " + itemName(k)));
			planBox.add(text(esc(String.join(", ", parts)), MUTED));
		}
	}

	static String modeName(String mode)
	{
		return "gim".equals(mode) ? "Group Ironman" : "iron".equals(mode) ? "Ironman" : "Normal";
	}

	/** Group Ironman: how much the helpers save, and each helper's jobs in the order the main needs them. */
	private void buildGroup()
	{
		Model.Group g = plan.group;
		planBox.add(heading("Group plan (" + g.helpers + " helper" + (g.helpers > 1 ? "s" : "") + ")"));
		JPanel top = card();
		if (plan.soloHours >= 0)
		{
			double saved = plan.soloHours - plan.totalHours;
			top.add(text("Played solo this account needs " + h(plan.soloHours) + (saved > 0
				? ". With the helpers: <font color='#6ec86e'>" + h(saved) + " less</font>." : ". The helpers don't make it faster."), Color.WHITE));
		}
		top.add(text("Helpers do " + h(g.helperHours) + " of supplies and gear for the main."
			+ (g.mainSupplyHours > 0.05 ? " The main still gathers " + h(g.mainSupplyHours) + " when they can't keep up." : ""), MUTED));
		JButton copy = new JButton("Copy the helpers' jobs as text");
		copy.addActionListener(e -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
			.setContents(new java.awt.datatransfer.StringSelection(groupText()), null));
		top.add(Box.createVerticalStrut(3));
		top.add(copy);
		planBox.add(top);
		Map<String, Model.Job> jobs = new HashMap<>();
		for (Model.Job j : g.jobs)
		{
			jobs.put(j.id, j);
		}
		for (Model.HelperAccount a : g.accounts)
		{
			gap(planBox);
			JPanel c = card();
			c.add(text("<b>Helper " + a.n + "</b> · " + h(a.hours) + " of work", Color.WHITE));
			if (a.jobs.isEmpty())
			{
				c.add(text("Nothing needed: the other helpers cover it. This account can train its own skills.", MUTED));
			}
			for (Model.JobShare x : a.jobs)
			{
				Model.Job j = jobs.get(x.id);
				StringBuilder b = new StringBuilder("<font color='#b9a3ff'>" + esc(x.name) + "</font>: " + h(x.hours));
				if (j != null)
				{
					b.append(" (from main hour ").append(Math.round(j.neededAt)).append(")");
					String items = handOver(j, x);
					if (!items.isEmpty())
					{
						b.append("<br><font color='#8fb8e0'>Hand over about ").append(esc(items)).append("</font>");
					}
					String xp = helperXp(j, x);
					if (!xp.isEmpty())
					{
						b.append("<br>This helper gets about ").append(esc(xp)).append(" from it (estimate).");
					}
					b.append("<br>").append(esc(j.detail));
					if (!j.helperSkills.isEmpty())
					{
						b.append(" Useful skills: ").append(esc(String.join(", ", j.helperSkills))).append('.');
					}
				}
				c.add(text(b.toString(), MUTED));
			}
			planBox.add(c);
		}
	}

	/** A helper account: its jobs from the main's last group plan on this computer. */
	private void buildHelperJobs(String role)
	{
		int n = role.length() > 1 ? role.charAt(1) - '0' : 1;
		Prefs.SavedGroup sg = prefs.lastGroup();
		planBox.add(heading("Your jobs as Helper " + n));
		JPanel c = card();
		if (sg == null || sg.group == null)
		{
			c.add(text("No group plan yet. Log in on the main account once with Group Ironman mode, then come back.", MUTED));
			planBox.add(c);
			return;
		}
		Model.HelperAccount mine = null;
		for (Model.HelperAccount a : sg.group.accounts)
		{
			if (a.n == n)
			{
				mine = a;
			}
		}
		String when = java.time.Instant.ofEpochMilli(sg.savedAt).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US));
		c.add(text("From the main's plan (" + h(sg.totalHours) + " to " + esc(sg.goal == null ? "max" : sg.goal) + ", planned " + when + ").", MUTED));
		if (mine == null)
		{
			c.add(text("The main's plan has " + sg.group.accounts.size() + " helper(s), so there is nothing for Helper " + n + ". Train your own skills.", MUTED));
			planBox.add(c);
			return;
		}
		Map<String, Model.Job> jobs = new HashMap<>();
		for (Model.Job j : sg.group.jobs)
		{
			jobs.put(j.id, j);
		}
		c.add(text("<b>" + h(mine.hours) + " of work</b>, in the order the main needs it:", Color.WHITE));
		for (Model.JobShare x : mine.jobs)
		{
			Model.Job j = jobs.get(x.id);
			StringBuilder b = new StringBuilder("<font color='#b9a3ff'>" + esc(x.name) + "</font>: " + h(x.hours));
			if (j != null)
			{
				b.append(" (from main hour ").append(Math.round(j.neededAt)).append(")");
				String items = handOver(j, x);
				if (!items.isEmpty())
				{
					b.append("<br><font color='#8fb8e0'>Hand over about ").append(esc(items)).append("</font>");
				}
				String xp = helperXp(j, x);
				if (!xp.isEmpty())
				{
					b.append("<br>You get about ").append(esc(xp)).append(" from it (estimate).");
				}
				b.append("<br>").append(esc(j.detail));
			}
			c.add(text(b.toString(), MUTED));
		}
		planBox.add(c);
	}

	/** This helper's share of the items a job hands over, e.g. "9,200 Dragon bones". */
	private String helperXp(Model.Job j, Model.JobShare x)
	{
		double share = j.hours > 0 ? x.hours / j.hours : 0;
		List<String> out = new ArrayList<>();
		if (j.xp != null)
		{
			for (Map.Entry<String, Double> e : j.xp.entrySet())
			{
				long n = Math.round(e.getValue() * share);
				if (n >= 1)
				{
					out.add(e.getKey() + " " + n(n) + " XP");
				}
			}
		}
		return String.join(", ", out);
	}

	private String handOver(Model.Job j, Model.JobShare x)
	{
		double share = j.hours > 0 ? x.hours / j.hours : 0;
		List<String> out = new ArrayList<>();
		for (Map.Entry<String, Double> it : j.items.entrySet())
		{
			long n = Math.round(it.getValue() * share);
			if (n >= 1)
			{
				out.add(n(n) + " " + itemName(it.getKey()));
			}
		}
		return String.join(", ", out);
	}

	/** The helpers' jobs as plain text, for the group chat. */
	private String groupText()
	{
		Model.Group g = plan.group;
		StringBuilder b = new StringBuilder("Group plan: main to max in " + h(plan.totalHours)
			+ (plan.soloHours >= 0 ? " (solo " + h(plan.soloHours) + ")" : "") + ", " + g.helpers + " helper" + (g.helpers > 1 ? "s" : "") + ".\n");
		Map<String, Model.Job> jobs = new HashMap<>();
		for (Model.Job j : g.jobs)
		{
			jobs.put(j.id, j);
		}
		for (Model.HelperAccount a : g.accounts)
		{
			b.append("\nHelper ").append(a.n).append(" (").append(h(a.hours)).append("):\n");
			for (Model.JobShare x : a.jobs)
			{
				Model.Job j = jobs.get(x.id);
				b.append("- ").append(x.name).append(": ").append(h(x.hours));
				if (j != null)
				{
					b.append(", from main hour ").append(Math.round(j.neededAt));
					String items = handOver(j, x);
					if (!items.isEmpty())
					{
						b.append("; hand over about ").append(items);
					}
				}
				b.append('\n');
			}
		}
		return b.toString();
	}

	private JPanel stepRow(int i, Model.Step s, boolean next)
	{
		JPanel c = card();
		if (next)
		{
			c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, ColorScheme.BRAND_ORANGE),
				BorderFactory.createEmptyBorder(5, 5, 5, 6)));
		}
		String title = esc(stepTitle(s));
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
		if ("normal".equals(plan.mode) && "train".equals(s.kind) && Math.abs(s.netGp) >= 1000)
		{
			line.append(s.netGp > 0 ? "<br><font color='#3fa66b'>Makes about " + gp(s.netGp) + " gp</font>"
				: "<br><font color='#d08a3a'>Costs about " + gp(-s.netGp) + " gp</font>");
		}
		if (s.helperHours > 0.05 && plan.group != null)
		{
			List<String> who = new ArrayList<>();
			String job = "supplies";
			for (Model.HelperAccount a : plan.group.accounts)
			{
				for (Model.JobShare x : a.jobs)
				{
					if (x.id.equals(s.helperTask))
					{
						who.add("Helper " + a.n);
						job = x.name.toLowerCase(Locale.ROOT);
					}
				}
			}
			line.append("<br><font color='#b9a3ff'>").append(esc(who.isEmpty() ? "Helpers" : String.join(" / ", who)))
				.append(": ").append(esc(job)).append(" (saves ").append(h(s.helperHours)).append(")</font>");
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
		if (!s.shortfall.isEmpty())
		{
			List<String> m = new ArrayList<>();
			boolean normal = "normal".equals(plan.mode);
			s.shortfall.forEach((k, v) -> m.add((!normal ? "gather " : untradeable(k) ? "make " : "buy ") + n(v) + " " + itemName(k)
				+ (normal && untradeable(k) ? " from bought bones" : "")));
			String all = String.join(", ", m);
			line.append("<br>").append(esc(Character.toUpperCase(all.charAt(0)) + all.substring(1)));
		}
		String hn = haveNeed(s);
		if (hn != null)
		{
			line.append("<br><b>You have / you need:</b><br>").append(hn);
		}
		String have = haveAfter(s);
		if (have != null)
		{
			line.append("<br><font color='#c8c8c8'>You'll have: ").append(esc(have)).append("</font>");
		}
		c.add(text(line.toString(), MUTED));
		JButton act = "train".equals(s.kind) ? new JButton("Skip method") : new JButton("I've done this");
		act.setFont(FontManager.getRunescapeSmallFont());
		act.setToolTipText("train".equals(s.kind) ? "Never plan " + s.name + " (turn it back on under Options > Methods)" : "Mark as done and re-plan");
		act.addActionListener(e ->
		{
			if ("train".equals(s.kind))
			{
				skipMethod(s.id);
			}
			else
			{
				markDone(s.id);
			}
		});
		c.add(act);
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
		if ("train".equals(s.kind) && s.stockAfter.size() > 3)
		{
			List<String> all = new ArrayList<>();
			s.stockAfter.forEach((k, v) -> all.add(n(v) + " " + itemName(k)));
			tip.append("You'll have: ").append(esc(String.join(", ", all))).append("<br>");
		}
		if (s.src != null)
		{
			tip.append(esc(s.src));
		}
		tip.append("</div></html>");
		c.setToolTipText(tip.toString());
		return c;
	}

	/** Everything you hold after a step, for the spreadsheet copy. */
	private String heldText(Model.Step s)
	{
		List<String> parts = new ArrayList<>();
		if ("normal".equals(plan.mode) && s.bankAfter >= 1000)
		{
			parts.add(gp(s.bankAfter) + " coins");
		}
		List<Map.Entry<String, Long>> items = new ArrayList<>(s.stockAfter.entrySet());
		items.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
		items.forEach(e -> parts.add(n(e.getValue()) + " " + itemName(e.getKey())));
		return String.join(", ", parts).replaceAll("[\t\r\n]+", " ");
	}

	/** What you hold once a training step is done: coins (Normal) and the biggest stacks in the stockpile. */
	private String haveAfter(Model.Step s)
	{
		if (!"train".equals(s.kind))
		{
			return null;
		}
		List<String> parts = new ArrayList<>();
		if ("normal".equals(plan.mode) && s.bankAfter >= 1000)
		{
			parts.add(gp(s.bankAfter) + " coins");
		}
		List<Map.Entry<String, Long>> items = new ArrayList<>(s.stockAfter.entrySet());
		items.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
		int shown = 0;
		for (Map.Entry<String, Long> e : items)
		{
			if (shown == 3)
			{
				parts.add("+" + (items.size() - 3) + " more");
				break;
			}
			parts.add(n(e.getValue()) + " " + itemName(e.getKey()));
			shown++;
		}
		return parts.isEmpty() ? null : String.join(", ", parts);
	}

	private boolean untradeable(String id)
	{
		return data.items.stream().anyMatch(it -> it.id.equals(id) && it.untradeable);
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
			if ("custom".equals(g))
			{
				out.add("My own levels");
				continue;
			}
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
		buildSetups();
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

	// ------------------------------------------------------------ Gear setups

	private String setupChoice;
	private final JPanel setupBody = column();

	/** Wish ids for a setup item ("id*3" = three of that drop), empty when the planner has no data for it. */
	private List<String> setupLinks(String name)
	{
		List<String> out = new ArrayList<>();
		if (data.setupLinks.has(name))
		{
			for (com.google.gson.JsonElement e : data.setupLinks.getAsJsonArray(name))
			{
				out.add(e.getAsString());
			}
			return out;
		}
		String n = name.toLowerCase(Locale.ROOT);
		for (Model.Action a : lists().actions())
		{
			if (a.name != null && a.name.toLowerCase(Locale.ROOT).equals(n) && ("gear".equals(a.kind) || a.bossName != null))
			{
				out.add(a.linkId != null ? a.linkId : a.id);
				return out;
			}
		}
		return out;
	}

	private List<String> setupIds(String name)
	{
		List<String> out = new ArrayList<>();
		for (String x : setupLinks(name))
		{
			out.add(x.split("\\*")[0]);
		}
		return out;
	}

	private JsonObject dataById(List<JsonObject> list, String id)
	{
		for (JsonObject o : list)
		{
			if (id.equals(PlannerData.str(o, "id")))
			{
				return o;
			}
		}
		return null;
	}

	/** Rough time (Ironman, or untradeable) and gp (Normal) to get a setup item: drop rate x kills per hour. */
	private String[] setupCost(String name)
	{
		boolean iron = plan != null && !"normal".equals(plan.mode);
		double h = 0, gpSum = 0;
		StringBuilder why = new StringBuilder();
		for (String x : setupLinks(name))
		{
			String[] p = x.split("\\*");
			int cnt = p.length > 1 ? Integer.parseInt(p[1]) : 1;
			JsonObject u = dataById(data.uniques, p[0]);
			JsonObject g = u == null ? dataById(data.gear, p[0]) : null;
			if (u != null)
			{
				double uh = PlannerData.num(u, "ironHours", 0), ugp = PlannerData.num(u, "gp", 0);
				if (iron || ugp == 0)
				{
					h += cnt * uh;
				}
				else
				{
					gpSum += cnt * ugp;
				}
				why.append(cnt > 1 ? cnt + " x " : "").append(PlannerData.str(u, "name")).append(": 1/").append(n(PlannerData.num(u, "rate", 0)))
					.append(" from ").append(PlannerData.str(u, "bossName")).append(" at ~").append(n(PlannerData.num(u, "kph", 0))).append("/hr = ~")
					.append(String.format(Locale.US, "%.1f", cnt * uh)).append(" h").append(ugp > 0 ? ", or buy ~" + gp(cnt * ugp) : " (untradeable)").append("<br>");
			}
			else if (g != null)
			{
				if (iron)
				{
					h += PlannerData.num(g, "ironHours", PlannerData.num(g, "hours", 0));
				}
				else
				{
					gpSum += PlannerData.num(g, "gp", 0);
					h += PlannerData.num(g, "hours", 0);
				}
				why.append(esc(PlannerData.str(g, "name"))).append("<br>");
			}
		}
		List<String> parts = new ArrayList<>();
		if (h > 0)
		{
			parts.add(String.format(Locale.US, "~%.1f h", h));
		}
		if (gpSum > 0)
		{
			parts.add("~" + gp(gpSum));
		}
		return new String[]{parts.isEmpty() ? "planned" : String.join(" + ", parts), why.toString()};
	}

	/** Bosses grouped like the unique drops list: early, mid and end game. */
	private static String bossLabel(JsonObject b)
	{
		String t = PlannerData.str(b, "tier");
		String tier = "early".equals(t) ? "Early game" : "end".equals(t) ? "End game" : "Mid game";
		return tier + " boss: " + PlannerData.str(b, "name");
	}

	private void buildSetups()
	{
		if (data.slayerSetups.isEmpty() && data.bossSetups.isEmpty())
		{
			return;
		}
		gearBox.add(heading("Gear setups"));
		gearBox.add(text("Slayer progression by style and gear for each boss (OSRS Wiki guides). Tick items to add them to your wishlist.", MUTED));
		List<String> choices = new ArrayList<>();
		for (JsonObject s : data.slayerSetups)
		{
			choices.add("Slayer: " + PlannerData.str(s, "style"));
		}
		for (JsonObject b : data.bossSetups)
		{
			choices.add(bossLabel(b));
		}
		JComboBox<String> pick = new JComboBox<>(choices.toArray(new String[0]));
		pick.setAlignmentX(Component.LEFT_ALIGNMENT);
		pick.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		if (setupChoice != null && choices.contains(setupChoice))
		{
			pick.setSelectedItem(setupChoice);
		}
		pick.addActionListener(e ->
		{
			setupChoice = (String) pick.getSelectedItem();
			fillSetup();
		});
		setupChoice = (String) pick.getSelectedItem();
		gearBox.add(pick);
		setupBody.setAlignmentX(Component.LEFT_ALIGNMENT);
		gearBox.add(setupBody);
		fillSetup();
		gap(gearBox);
	}

	private void fillSetup()
	{
		setupBody.removeAll();
		String c = setupChoice == null ? "" : setupChoice;
		for (JsonObject s : data.slayerSetups)
		{
			if (c.equals("Slayer: " + PlannerData.str(s, "style")))
			{
				for (com.google.gson.JsonElement st : s.getAsJsonArray("stages"))
				{
					JsonObject o = st.getAsJsonObject();
					setupBody.add(text("<b>" + esc(PlannerData.str(o, "name")) + "</b>", Color.WHITE));
					for (com.google.gson.JsonElement it : o.getAsJsonArray("items"))
					{
						setupBody.add(setupCheck(it.getAsString(), false));
					}
				}
			}
		}
		for (JsonObject b : data.bossSetups)
		{
			if (c.equals(bossLabel(b)))
			{
				if (PlannerData.str(b, "note") != null)
				{
					setupBody.add(text(esc(PlannerData.str(b, "note")), MUTED));
				}
				for (com.google.gson.JsonElement su : b.getAsJsonArray("setups"))
				{
					JsonObject o = su.getAsJsonObject();
					setupBody.add(text("<b>" + esc(PlannerData.str(o, "style")) + "</b> (best first)", Color.WHITE));
					for (Map.Entry<String, com.google.gson.JsonElement> slot : o.getAsJsonObject("slots").entrySet())
					{
						setupBody.add(text(esc(slot.getKey()), MUTED));
						boolean first = true;
						for (com.google.gson.JsonElement it : slot.getValue().getAsJsonArray())
						{
							setupBody.add(setupCheck(it.getAsString(), first));
							first = false;
						}
					}
				}
			}
		}
		setupBody.revalidate();
		setupBody.repaint();
	}

	private JCheckBox setupCheck(String name, boolean best)
	{
		List<String> ids = setupIds(name);
		Set<String> wish = prefs.wishlist();
		boolean ticked = !ids.isEmpty() ? wish.containsAll(ids) : prefs.itemWish().contains(name);
		String[] cost = ids.isEmpty() ? null : setupCost(name);
		JCheckBox cb = new JCheckBox("<html>" + (best ? "<b>" + esc(name) + "</b>" : esc(name))
			+ (cost != null ? " <font color='#6ec86e'>" + esc(cost[0]) + "</font>" : "") + "</html>", ticked);
		cb.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		cb.setForeground(Color.LIGHT_GRAY);
		cb.setFont(FontManager.getRunescapeSmallFont());
		cb.setAlignmentX(Component.LEFT_ALIGNMENT);
		cb.setToolTipText(cost != null ? "<html>The plan includes the time to get it.<br>" + cost[1] + "</html>" : "Kept as a gear goal on your wishlist (no drop or price data)");
		cb.addActionListener(e ->
		{
			if (!ids.isEmpty())
			{
				Set<String> w = prefs.wishlist();
				if (cb.isSelected())
				{
					w.addAll(ids);
				}
				else
				{
					w.removeAll(ids);
				}
				prefs.wishlist(w);
				plugin.replan();
			}
			else
			{
				Set<String> w = prefs.itemWish();
				if (cb.isSelected())
				{
					w.add(name);
				}
				else
				{
					w.remove(name);
				}
				prefs.itemWish(w);
				buildWish();
			}
		});
		return cb;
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
		Set<String> goals = prefs.itemWish();
		if (!goals.isEmpty())
		{
			wishBox.add(heading("Gear goals"));
			wishBox.add(text("From Gear setups. Not planned: no drop or price data.", MUTED));
			for (String n : goals)
			{
				wishBox.add(check(n, true, true, on ->
				{
					Set<String> w = prefs.itemWish();
					w.remove(n);
					prefs.itemWish(w);
					buildWish();
				}));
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

	// ------------------------------------------------------------ What if tab

	private void buildWhatIf()
	{
		whatIfBox.removeAll();
		whatIfBox.add(heading("What if I train…"));
		whatIfBox.add(text("Pick a method and levels to see the hours, all the XP it gives, what it makes and uses, and the coins.", MUTED));
		gap(whatIfBox);
		Planner.Options o = opts();
		List<Model.MethodInfo> all = Planner.methodChoices(o);
		JComboBox<String> skill = new JComboBox<>(Xp.SKILLS);
		skill.setSelectedItem(whatIfSkill);
		skill.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		skill.setPreferredSize(new Dimension(50, 26));
		skill.setAlignmentX(Component.LEFT_ALIGNMENT);
		JComboBox<String> method = new JComboBox<>();
		method.setPreferredSize(new Dimension(50, 26));
		method.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		method.setAlignmentX(Component.LEFT_ALIGNMENT);
		List<Model.MethodInfo> shown = new ArrayList<>();
		JTextField from = new JTextField();
		JTextField to = new JTextField("99");
		Runnable fill = () ->
		{
			shown.clear();
			method.removeAllItems();
			for (Model.MethodInfo m : all)
			{
				if (m.skill.equals(whatIfSkill))
				{
					shown.add(m);
					method.addItem(m.name + " (" + m.lo + "–" + m.hi + ")");
				}
			}
			for (int i = 0; i < shown.size(); i++)
			{
				if (shown.get(i).id.equals(whatIfMethod))
				{
					method.setSelectedIndex(i);
				}
			}
			int sk = Xp.idx(whatIfSkill);
			int now = o.xp != null && sk >= 0 ? Xp.levelForXp(o.xp[sk]) : 1;
			from.setText(String.valueOf(now));
		};
		skill.addActionListener(e ->
		{
			whatIfSkill = (String) skill.getSelectedItem();
			whatIfMethod = null;
			fill.run();
		});
		method.addActionListener(e ->
		{
			int i = method.getSelectedIndex();
			if (i >= 0 && i < shown.size())
			{
				whatIfMethod = shown.get(i).id;
			}
		});
		fill.run();
		whatIfBox.add(skill);
		gap(whatIfBox);
		whatIfBox.add(method);
		gap(whatIfBox);
		JPanel levels = new JPanel(new java.awt.GridLayout(2, 2, 4, 2));
		levels.setBackground(ColorScheme.DARK_GRAY_COLOR);
		levels.setAlignmentX(Component.LEFT_ALIGNMENT);
		levels.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
		levels.setPreferredSize(new Dimension(50, 52));
		from.setColumns(3);
		to.setColumns(3);
		JLabel fl = new JLabel("From level"), tl = new JLabel("To level");
		fl.setForeground(MUTED);
		tl.setForeground(MUTED);
		levels.add(fl);
		levels.add(tl);
		levels.add(from);
		levels.add(to);
		whatIfBox.add(levels);
		JCheckBox myGear = new JCheckBox("With the gear I have", true);
		myGear.setForeground(Color.WHITE);
		myGear.setBackground(ColorScheme.DARK_GRAY_COLOR);
		myGear.setAlignmentX(Component.LEFT_ALIGNMENT);
		whatIfBox.add(myGear);
		JButton go = new JButton("Work it out");
		go.setAlignmentX(Component.LEFT_ALIGNMENT);
		go.addActionListener(e ->
		{
			int i = method.getSelectedIndex();
			if (i < 0 || i >= shown.size())
			{
				return;
			}
			int a, b;
			try
			{
				a = Integer.parseInt(from.getText().trim());
				b = Integer.parseInt(to.getText().trim());
			}
			catch (NumberFormatException ex)
			{
				whatIfResult.setText("<html><div style='width:" + TEXT_W + "px'>Type levels as numbers, like 50 and 99.</div></html>");
				return;
			}
			Planner.Options now = opts();
			Model.Estimate est = Planner.estimateMethod(now, shown.get(i).id, a, b, myGear.isSelected() ? now.doneIds : null);
			whatIfResult.setText("<html><div style='width:" + TEXT_W + "px'>" + whatIfHtml(est) + "</div></html>");
			whatIfBox.revalidate();
		});
		whatIfBox.add(go);
		gap(whatIfBox);
		whatIfResult.setForeground(Color.WHITE);
		whatIfResult.setAlignmentX(Component.LEFT_ALIGNMENT);
		whatIfBox.add(whatIfResult);
		whatIfBox.revalidate();
		whatIfBox.repaint();
	}

	/** The plugin's current options (in the headless preview there is no plugin). */
	private Planner.Options opts()
	{
		if (plugin != null)
		{
			return plugin.options();
		}
		if (lastOptions != null)
		{
			return lastOptions;
		}
		Planner.Options o = new Planner.Options();
		o.data = data;
		o.settings = prefs.settings();
		return o;
	}

	static String whatIfHtml(Model.Estimate e)
	{
		if (e == null)
		{
			return "That method is not available for this account type.";
		}
		StringBuilder sb = new StringBuilder();
		sb.append("<b>").append(esc(e.name)).append("</b><br>").append(esc(e.skill)).append(' ').append(e.from).append(" → ").append(e.to)
			.append(": <b>").append(h(e.hours)).append("</b>");
		if (e.gearMult > 1.001)
		{
			sb.append(String.format(Locale.US, " (gear +%.0f%%)", (e.gearMult - 1) * 100));
		}
		sb.append("<br><br><font color='#a5a5a5'>XP</font>");
		for (Map.Entry<String, Long> x : e.xp.entrySet())
		{
			sb.append("<br>").append(esc(x.getKey())).append(": ").append(n(x.getValue()));
		}
		if (!e.made.isEmpty())
		{
			sb.append("<br><br><font color='#a5a5a5'>Makes</font>");
			for (Map.Entry<String, Model.ItemTotal> x : e.made.entrySet())
			{
				sb.append("<br>").append(n(x.getValue().made)).append(' ').append(esc(x.getValue().name));
				long v = e.madeValue.getOrDefault(x.getKey(), 0L);
				if (v > 0)
				{
					sb.append(" (").append(n(v)).append(" gp)");
				}
			}
		}
		if (!e.used.isEmpty())
		{
			sb.append("<br><br><font color='#a5a5a5'>Uses</font>");
			for (Map.Entry<String, Model.ItemTotal> x : e.used.entrySet())
			{
				sb.append("<br>").append(n(x.getValue().made)).append(' ').append(esc(x.getValue().name));
			}
		}
		sb.append("<br><br>Coins: ").append(e.gp >= 0 ? "<font color='#6ec86e'>+" : "<font color='#e66e64'>").append(n(e.gp)).append("</font>");
		return sb.toString();
	}

	// ------------------------------------------------------------ Options tab

	private void buildOptions()
	{
		optionsBox.removeAll();
		optionsBox.add(heading("Mode"));
		JComboBox<String> mode = new JComboBox<>(new String[]{"From my account", "Normal", "Ironman", "Group Ironman (main + helpers)"});
		String m = prefs.mode();
		mode.setSelectedIndex("normal".equals(m) ? 1 : "iron".equals(m) ? 2 : "gim".equals(m) ? 3 : 0);
		mode.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		mode.setAlignmentX(Component.LEFT_ALIGNMENT);
		mode.addActionListener(e ->
		{
			prefs.mode(new String[]{"auto", "normal", "iron", "gim"}[mode.getSelectedIndex()]);
			lists = null;
			plugin.replan();
		});
		optionsBox.add(mode);
		optionsBox.add(text("Route style", Color.WHITE));
		double[] weights = {0, 0.3, 0.5};
		JComboBox<String> style = new JComboBox<>(new String[]{"Fastest (any method)", "Prefer AFK methods a little", "Prefer AFK methods a lot"});
		Model.Settings st = prefs.settings();
		style.setSelectedIndex(st.afkWeight >= 0.4 ? 2 : st.afkWeight > 0 ? 1 : 0);
		style.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		style.setAlignmentX(Component.LEFT_ALIGNMENT);
		style.addActionListener(e -> saveSetting(x -> x.afkWeight = weights[style.getSelectedIndex()]));
		optionsBox.add(style);
		optionsBox.add(text("An AFK preference counts an hour of AFK training as lighter, so the route can take more hours but fewer of them click-intensive.", MUTED));
		optionsBox.add(text("Group Ironman plans this account as the main. Helpers gather its supplies and get tradeable gear.", MUTED));
		Model.Settings gs = prefs.settings();
		JComboBox<String> helpers = new JComboBox<>(new String[]{"1 helper", "2 helpers", "3 helpers", "4 helpers"});
		helpers.setSelectedIndex(Math.max(0, Math.min(3, gs.groupHelpers - 1)));
		helpers.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		helpers.setAlignmentX(Component.LEFT_ALIGNMENT);
		helpers.addActionListener(e -> saveSetting(x -> x.groupHelpers = helpers.getSelectedIndex() + 1));
		optionsBox.add(text("Group Ironman: helper accounts", Color.WHITE));
		optionsBox.add(helpers);
		double[] shares = {0.25, 0.5, 0.75, 1};
		JComboBox<String> share = new JComboBox<>(new String[]{"Helpers play a quarter as much", "Helpers play half as much", "Helpers play three quarters as much", "Helpers play as much as the main"});
		int si = 3;
		for (int i = 0; i < shares.length; i++)
		{
			if (Math.abs(shares[i] - gs.helperShare) < 0.01)
			{
				si = i;
			}
		}
		share.setSelectedIndex(si);
		share.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		share.setAlignmentX(Component.LEFT_ALIGNMENT);
		share.addActionListener(e -> saveSetting(x -> x.helperShare = shares[share.getSelectedIndex()]));
		optionsBox.add(share);
		optionsBox.add(text("This account in the group", Color.WHITE));
		String[] roles = {"main", "h1", "h2", "h3", "h4"};
		JComboBox<String> role = new JComboBox<>(new String[]{"The main account", "Helper 1", "Helper 2", "Helper 3", "Helper 4"});
		role.setSelectedIndex(Math.max(0, Arrays.asList(roles).indexOf(prefs.groupRole())));
		role.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		role.setAlignmentX(Component.LEFT_ALIGNMENT);
		role.addActionListener(e ->
		{
			prefs.groupRole(roles[role.getSelectedIndex()]);
			plugin.replan();
		});
		optionsBox.add(role);
		optionsBox.add(text("A helper shows its jobs from the main's last plan on this computer, and plans its own levels as an Ironman.", MUTED));

		optionsBox.add(heading("Your goal"));
		for (Model.Goal g : data.goals.values())
		{
			optionsBox.add(check(g.name, prefs.goals().contains(g.id), true, on -> setGoal(g.id, on)));
		}

		optionsBox.add(check("My own levels (set below)", prefs.goals().contains("custom"), true, on -> setGoal("custom", on)));

		optionsBox.add(heading("Settings"));
		Model.Settings s = prefs.settings();
		optionsBox.add(check("Allow tick manipulation (click intensive)", s.allowTick, true, on -> saveSetting(x -> x.allowTick = on)));
		optionsBox.add(check("Allow Wilderness methods (PK risk)", s.allowWildy, true, on -> saveSetting(x -> x.allowWildy = on)));
		optionsBox.add(check("Let the planner pick quests and unlocks", s.autoQuests, true, on -> saveSetting(x -> x.autoQuests = on)));
		optionsBox.add(check("Re-plan on every level up (the step you're on always moves on when it's done)", prefs.replanOnLevelUp(), true, prefs::replanOnLevelUp));
		optionsBox.add(check("Search harder after planning (tries other quests and methods, up to a minute more)", prefs.deepSearch(), true, on ->
		{
			prefs.deepSearch(on);
			plugin.replan();
		}));
		optionsBox.add(check("Show the current step on the game screen", prefs.overlay(), true, on ->
		{
			if (plugin != null)
			{
				plugin.showOverlay(on);
			}
		}));
		optionsBox.add(check("Do a bird house run about once an hour while training (after Bone Voyage)", prefs.birdhouses(), true, on ->
		{
			prefs.birdhouses(on);
			plugin.replan();
		}));
		optionsBox.add(check("Count logs, fish, runes, bones and coins I already have (Group Ironman: group storage too, once you open it)", prefs.countBank(), true, on ->
		{
			prefs.countBank(on);
			plugin.replan();
		}));
		optionsBox.add(numberField("Hours you play per day (for the finish date)", prefs.hoursPerDay(), v ->
		{
			prefs.hoursPerDay(v);
			plugin.replan();
		}));
		optionsBox.add(numberField("Normal: gp/hr you can earn", s.gpRate, v -> saveSetting(x -> x.gpRate = v)));
		optionsBox.add(numberField("Ironman: supplies gathered per hour (gp value)", s.ironGpRate, v -> saveSetting(x -> x.ironGpRate = v)));

		optionsBox.add(heading("My own levels"));
		optionsBox.add(text("Your target per skill, used when \"My own levels\" is ticked above. Press Enter in a box to save.", MUTED));
		JPanel presets = new JPanel(new GridLayout(1, 4, 3, 0));
		presets.setBackground(ColorScheme.DARK_GRAY_COLOR);
		presets.setAlignmentX(Component.LEFT_ALIGNMENT);
		presets.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		for (int lvl : new int[]{70, 80, 90, 99})
		{
			JButton b = new JButton(String.valueOf(lvl));
			b.setToolTipText("Set every skill to " + lvl + " and plan for it");
			b.addActionListener(e ->
			{
				int[] all = new int[Xp.N];
				Arrays.fill(all, lvl);
				prefs.customTargets(all);
				prefs.goals(new ArrayList<>(Arrays.asList("custom")));
				buildOptions();
				plugin.replan();
			});
			presets.add(b);
		}
		optionsBox.add(text("Every skill to:", MUTED));
		optionsBox.add(presets);
		optionsBox.add(customTargetsGrid());

		Map<String, Double> paces = prefs.paces();
		if (!paces.isEmpty())
		{
			optionsBox.add(heading("Your pace"));
			optionsBox.add(text("Methods planned at your own measured pace instead of the planner's rate.", MUTED));
			for (Map.Entry<String, Double> e : paces.entrySet())
			{
				String nm = e.getKey();
				for (JsonObject jm : data.methods)
				{
					if (e.getKey().equals(PlannerData.str(jm, "id")))
					{
						nm = PlannerData.str(jm, "skill") + ": " + PlannerData.str(jm, "name");
					}
				}
				JPanel row = card();
				row.add(text(esc(nm) + " · " + Math.round(e.getValue() * 100) + "% of the planner's rate", Color.WHITE));
				JButton del = new JButton("Reset");
				del.addActionListener(ev ->
				{
					Map<String, Double> pz = prefs.paces();
					pz.remove(e.getKey());
					prefs.paces(pz);
					buildOptions();
					plugin.replan();
				});
				row.add(del);
				optionsBox.add(row);
				gap(optionsBox);
			}
		}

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

	private void setGoal(String id, boolean on)
	{
		List<String> goals = new ArrayList<>(prefs.goals());
		goals.remove(id);
		if (on)
		{
			goals.add(id);
		}
		if (goals.isEmpty())
		{
			goals.add("max");
		}
		prefs.goals(goals);
		plugin.replan();
	}

	private JPanel customTargetsGrid()
	{
		JPanel grid = new JPanel(new GridLayout(0, 4, 3, 2));
		grid.setBackground(ColorScheme.DARK_GRAY_COLOR);
		grid.setAlignmentX(Component.LEFT_ALIGNMENT);
		int[] t = prefs.customTargets();
		for (int i = 0; i < Xp.N; i++)
		{
			int idx = i;
			JLabel l = new JLabel(Xp.SKILLS[i].length() > 6 ? Xp.SKILLS[i].substring(0, 5) + "." : Xp.SKILLS[i]);
			l.setToolTipText(Xp.SKILLS[i]);
			l.setForeground(MUTED);
			l.setFont(FontManager.getRunescapeSmallFont());
			JTextField f = new JTextField(String.valueOf(t[i]));
			f.setToolTipText(Xp.SKILLS[i] + " target (1-99), Enter to save");
			f.addActionListener(e ->
			{
				int[] cur = prefs.customTargets();
				try
				{
					cur[idx] = Math.max(1, Math.min(99, Integer.parseInt(f.getText().trim())));
				}
				catch (NumberFormatException ex)
				{
					f.setText(String.valueOf(cur[idx]));
					return;
				}
				f.setText(String.valueOf(cur[idx]));
				prefs.customTargets(cur);
				if (prefs.goals().contains("custom"))
				{
					plugin.replan();
				}
			});
			grid.add(l);
			grid.add(f);
		}
		return grid;
	}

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
