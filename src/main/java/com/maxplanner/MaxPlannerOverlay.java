package com.maxplanner;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Locale;
import javax.inject.Inject;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.ProgressBarComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** Optional box on the game screen: the step you are on now and how far along it you are. */
class MaxPlannerOverlay extends OverlayPanel
{
	private volatile MaxPlannerPlugin.Tracker tracker;
	private volatile boolean enabled;

	@Inject
	MaxPlannerOverlay()
	{
		setPosition(OverlayPosition.TOP_LEFT);
	}

	void setTracker(MaxPlannerPlugin.Tracker t)
	{
		tracker = t;
	}

	void setEnabled(boolean on)
	{
		enabled = on;
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		MaxPlannerPlugin.Tracker t = tracker;
		if (!enabled || t == null || t.step == null)
		{
			return null;
		}
		panelComponent.getChildren().add(TitleComponent.builder().text("Max Planner").color(new Color(255, 152, 31)).build());
		panelComponent.getChildren().add(LineComponent.builder().left(MaxPlannerPanel.stepTitle(t.step)).build());
		if ("train".equals(t.step.kind))
		{
			panelComponent.getChildren().add(LineComponent.builder().left(t.step.name).leftColor(Color.LIGHT_GRAY).build());
			if (t.xpTo > t.xpFrom)
			{
				double left = Math.max(0, t.xpTo - t.xpNow);
				ProgressBarComponent bar = new ProgressBarComponent();
				bar.setMinimum(0);
				bar.setMaximum(100);
				bar.setValue(Math.max(0, Math.min(100, (t.xpNow - t.xpFrom) * 100 / (t.xpTo - t.xpFrom))));
				bar.setForegroundColor(new Color(255, 152, 31));
				panelComponent.getChildren().add(bar);
				double rate = t.paceXph > 0 && t.paceMs >= MaxPlannerPlugin.MIN_PACE_MS ? t.paceXph : t.expectedXph;
				panelComponent.getChildren().add(LineComponent.builder()
					.left(String.format(Locale.US, "%,.0f XP left", left))
					.right(rate > 0 ? hours(left / rate) : "")
					.build());
			}
		}
		else
		{
			panelComponent.getChildren().add(LineComponent.builder().left(t.step.name).leftColor(Color.LIGHT_GRAY).build());
		}
		return super.render(g);
	}

	private static String hours(double h)
	{
		if (h < 1)
		{
			return Math.max(1, Math.round(h * 60)) + " min";
		}
		return String.format(Locale.US, "%.1f h", h);
	}
}
