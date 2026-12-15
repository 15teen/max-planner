package com.maxplanner;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/** Run this to start RuneLite with the Max Planner plugin loaded (developer mode). */
public class MaxPlannerPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(MaxPlannerPlugin.class);
		RuneLite.main(args);
	}
}
