package com.maxplanner;

import com.google.gson.JsonObject;
import com.maxplanner.engine.PlannerData;
import com.maxplanner.engine.Xp;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/**
 * Reads the logged-in account: XP in every skill, account type, finished quests and diaries,
 * and which planner unlocks/gear the player owns (by item name in bank, inventory and worn).
 * Must be called on the client thread.
 */
final class AccountReader
{
	/** Planner quest id -> RuneLite quests that must all be finished. Bundles list their quests. */
	static final Map<String, Quest[]> QUESTS = new LinkedHashMap<>();
	/** Planner unlock id -> varbits that must all be 1 (diaries). */
	static final Map<String, int[]> VARBITS = new LinkedHashMap<>();
	/** Planner unlock/gear id -> item names; owning any item whose name contains one counts. */
	static final Map<String, String[]> ITEMS = new LinkedHashMap<>();

	/** Miniquests: not needed for the Quest point cape. */
	static final Set<Quest> MINIQUESTS = EnumSet.of(Quest.ALFRED_GRIMHANDS_BARCRAWL, Quest.BEAR_YOUR_SOUL,
		Quest.CURSE_OF_THE_EMPTY_LORD, Quest.THE_ENCHANTED_KEY, Quest.ENTER_THE_ABYSS, Quest.THE_FROZEN_DOOR,
		Quest.THE_GENERALS_SHADOW, Quest.HOPESPEARS_WILL, Quest.IN_SEARCH_OF_KNOWLEDGE, Quest.LAIR_OF_TARN_RAZORLOR,
		Quest.MAGE_ARENA_I, Quest.MAGE_ARENA_II, Quest.SKIPPY_AND_THE_MOGRES, Quest.INTO_THE_TOMBS,
		Quest.BARBARIAN_TRAINING, Quest.HIS_FAITHFUL_SERVANTS, Quest.VALE_TOTEMS, Quest.DADDYS_HOME,
		Quest.MUDFOOTS_BIG_ADVENTURE);

	static final int[] ELITE_DIARIES = {
		VarbitID.ARDOUGNE_DIARY_ELITE_COMPLETE, VarbitID.FALADOR_DIARY_ELITE_COMPLETE,
		VarbitID.WILDERNESS_DIARY_ELITE_COMPLETE, VarbitID.WESTERN_DIARY_ELITE_COMPLETE,
		VarbitID.KANDARIN_DIARY_ELITE_COMPLETE, VarbitID.VARROCK_DIARY_ELITE_COMPLETE,
		VarbitID.DESERT_DIARY_ELITE_COMPLETE, VarbitID.MORYTANIA_DIARY_ELITE_COMPLETE,
		VarbitID.FREMENNIK_DIARY_ELITE_COMPLETE, VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE,
		VarbitID.KARAMJA_DIARY_ELITE_COMPLETE, VarbitID.KOUREND_DIARY_ELITE_COMPLETE,
	};

	/** Planner resource item id -> exact item names (lower case) that count as it. */
	static final Map<String, String[]> RESOURCES = new LinkedHashMap<>();

	static
	{
		RESOURCES.put("raw_trout_salmon", new String[]{"raw trout", "raw salmon"});
		RESOURCES.put("raw_karambwan", new String[]{"raw karambwan"});
		RESOURCES.put("teak_logs", new String[]{"teak logs"});
		RESOURCES.put("uncut_gems", new String[]{"uncut sapphire", "uncut emerald", "uncut ruby", "uncut diamond"});
		RESOURCES.put("dragon_bones", new String[]{"dragon bones"});
		RESOURCES.put("lava_runes", new String[]{"lava rune"});
		RESOURCES.put("elemental_runes", new String[]{"air rune", "water rune", "earth rune", "fire rune"});
		RESOURCES.put("cosmic_runes", new String[]{"cosmic rune"});
		RESOURCES.put("nature_runes", new String[]{"nature rune"});
		RESOURCES.put("chaos_runes", new String[]{"chaos rune"});
		RESOURCES.put("death_runes", new String[]{"death rune"});
		RESOURCES.put("blood_runes", new String[]{"blood rune"});
		RESOURCES.put("vale_logs", new String[]{"oak logs", "willow logs", "maple logs", "yew logs", "magic logs", "redwood logs"});
		RESOURCES.put("feathers", new String[]{"feather"});
		RESOURCES.put("blessed_bone_shards", new String[]{"blessed bone shards"});
		RESOURCES.put("bale_of_flax", new String[]{"bale of flax"});
	}

	/** Planner resources owned, from lower-case item name -> quantity. */
	static Map<String, Double> resources(Map<String, Long> qty)
	{
		Map<String, Double> out = new LinkedHashMap<>();
		for (Map.Entry<String, String[]> e : RESOURCES.entrySet())
		{
			long n = 0;
			for (String name : e.getValue())
			{
				n += qty.getOrDefault(name, 0L);
			}
			if (n > 0)
			{
				out.put(e.getKey(), (double) n);
			}
		}
		return out;
	}

	/** Coins owned (platinum tokens are 1,000 coins each). */
	static long coins(Map<String, Long> qty)
	{
		return qty.getOrDefault("coins", 0L) + 1000L * qty.getOrDefault("platinum token", 0L);
	}

	static
	{
		q("restless_ghost", Quest.THE_RESTLESS_GHOST);
		q("priest_in_peril", Quest.PRIEST_IN_PERIL);
		q("merlins_crystal", Quest.MERLINS_CRYSTAL);
		q("holy_grail", Quest.HOLY_GRAIL);
		q("recruitment_drive", Quest.RECRUITMENT_DRIVE);
		q("waterfall", Quest.WATERFALL_QUEST);
		q("tree_gnome_village", Quest.TREE_GNOME_VILLAGE);
		q("fight_arena", Quest.FIGHT_ARENA);
		q("witchs_house", Quest.WITCHS_HOUSE);
		q("grand_tree", Quest.THE_GRAND_TREE);
		q("dragon_slayer_1", Quest.DRAGON_SLAYER_I);
		q("monkey_madness_1", Quest.MONKEY_MADNESS_I);
		q("sea_slug", Quest.SEA_SLUG);
		q("fishing_contest", Quest.FISHING_CONTEST);
		q("tai_bwo_wannai_trio", Quest.TAI_BWO_WANNAI_TRIO);
		q("barbarian_training", Quest.BARBARIAN_TRAINING);
		q("tourist_trap", Quest.THE_TOURIST_TRAP);
		q("druidic_ritual", Quest.DRUIDIC_RITUAL);
		q("jungle_potion", Quest.JUNGLE_POTION);
		q("eadgars_ruse", Quest.EADGARS_RUSE);
		q("my_arms_big_adventure", Quest.MY_ARMS_BIG_ADVENTURE);
		q("land_of_the_goblins", Quest.LAND_OF_THE_GOBLINS);
		q("grim_tales", Quest.GRIM_TALES);
		q("mining_quests", Quest.DORICS_QUEST, Quest.THE_DIG_SITE, Quest.PLAGUE_CITY, Quest.THE_GIANT_DWARF,
			Quest.THE_LOST_TRIBE, Quest.ANOTHER_SLICE_OF_HAM);
		q("smithing_quests", Quest.THE_KNIGHTS_SWORD, Quest.ELEMENTAL_WORKSHOP_I, Quest.ELEMENTAL_WORKSHOP_II,
			Quest.THE_GIANT_DWARF, Quest.HEROES_QUEST, Quest.RECIPE_FOR_DISASTER__PIRATE_PETE);
		q("fletching_quests", Quest.ZOGRE_FLESH_EATERS, Quest.TEMPLE_OF_IKOV, Quest.THE_FREMENNIK_TRIALS);
		q("runecraft_quests", Quest.RUNE_MYSTERIES, Quest.THE_SLUG_MENACE);
		q("ranged_quests", Quest.SHADOW_OF_THE_STORM, Quest.HORROR_FROM_THE_DEEP);
		q("death_to_the_dorgeshuun", Quest.DEATH_TO_THE_DORGESHUUN);
		q("dwarf_cannon", Quest.DWARF_CANNON);
		q("sleeping_giants", Quest.SLEEPING_GIANTS);
		q("family_crest", Quest.FAMILY_CREST);
		q("the_feud", Quest.THE_FEUD);
		q("creature_of_fenkenstrain", Quest.CREATURE_OF_FENKENSTRAIN);
		q("desert_treasure_1", Quest.DESERT_TREASURE_I);
		q("monkey_madness_2", Quest.MONKEY_MADNESS_II);
		q("lunar_diplomacy", Quest.LUNAR_DIPLOMACY);
		q("dream_mentor", Quest.DREAM_MENTOR);
		q("dragon_slayer_2", Quest.DRAGON_SLAYER_II);
		q("children_of_the_sun", Quest.CHILDREN_OF_THE_SUN);
		q("perilous_moons", Quest.PERILOUS_MOONS);
		q("blood_moon_rises", Quest.THE_BLOOD_MOON_RISES);
		q("sins_of_the_father", Quest.SINS_OF_THE_FATHER);
		q("twilights_promise", Quest.TWILIGHTS_PROMISE);
		q("vampyre_slayer", Quest.VAMPYRE_SLAYER);
		q("nature_spirit", Quest.NATURE_SPIRIT);
		q("in_search_of_the_myreque", Quest.IN_SEARCH_OF_THE_MYREQUE);
		q("in_aid_of_the_myreque", Quest.IN_AID_OF_THE_MYREQUE);
		q("darkness_of_hallowvale", Quest.DARKNESS_OF_HALLOWVALE);
		q("a_taste_of_hope", Quest.A_TASTE_OF_HOPE);
		q("a_night_at_the_theatre", Quest.A_NIGHT_AT_THE_THEATRE);
		q("death_plateau", Quest.DEATH_PLATEAU);
		q("troll_stronghold", Quest.TROLL_STRONGHOLD);
		q("plague_city", Quest.PLAGUE_CITY);
		q("biohazard", Quest.BIOHAZARD);
		q("underground_pass", Quest.UNDERGROUND_PASS);
		q("fremennik_trials", Quest.THE_FREMENNIK_TRIALS);
		q("lost_city", Quest.LOST_CITY);
		q("rune_mysteries", Quest.RUNE_MYSTERIES);
		q("shilo_village", Quest.SHILO_VILLAGE);
		q("temple_of_ikov", Quest.TEMPLE_OF_IKOV);
		q("mm2_prereqs", Quest.ENLIGHTENED_JOURNEY, Quest.THE_EYES_OF_GLOUPHRIE, Quest.RECIPE_FOR_DISASTER__KING_AWOWOGEI, Quest.WATCHTOWER);
		q("sote_prereqs", Quest.BIG_CHOMPY_BIRD_HUNTING, Quest.SHEEP_HERDER, Quest.ROVING_ELVES, Quest.REGICIDE,
			Quest.MOURNINGS_END_PART_I, Quest.MOURNINGS_END_PART_II, Quest.MAKING_HISTORY);
		q("song_of_the_elves", Quest.SONG_OF_THE_ELVES);
		q("while_guthix_sleeps", Quest.WHILE_GUTHIX_SLEEPS);
		q("vale_totems_mq", Quest.VALE_TOTEMS);
		q("pandemonium", Quest.PANDEMONIUM);
		q("prying_times", Quest.PRYING_TIMES);
		q("current_affairs", Quest.CURRENT_AFFAIRS);
		q("crab_quest", Quest.CRAB_QUEST);
		q("troubled_tortugans", Quest.TROUBLED_TORTUGANS);
		q("the_red_reef", Quest.THE_RED_REEF);
		q("fallen_from_grace", Quest.FALLEN_FROM_GRACE);
		q("the_graveyard", Quest.THE_GRAVEYARD);
		q("bone_voyage", Quest.BONE_VOYAGE);
		q("the_dig_site", Quest.THE_DIG_SITE);
		// thieving/farming/magic/woodcutting/hunter bundles have no fixed quest list: tick them by hand.

		VARBITS.put("varrock_armour_2", new int[]{VarbitID.VARROCK_DIARY_MEDIUM_COMPLETE});
		VARBITS.put("karamja_diary_med", new int[]{VarbitID.ATJUN_MED_DONE});
		VARBITS.put("all_diaries", ELITE_DIARIES);

		i("dragon_harpoon", "dragon harpoon", "infernal harpoon", "crystal harpoon");
		i("crystal_harpoon", "crystal harpoon");
		i("varrock_armour_2", "varrock armour 2", "varrock armour 3", "varrock armour 4");
		i("all_remaining_quests", "quest point cape", "max cape");
		i("all_diaries", "achievement diary cape");
		i("g_dragon_scimitar", "dragon scimitar");
		i("g_abyssal_whip", "abyssal whip", "abyssal tentacle");
		i("g_abyssal_tentacle", "abyssal tentacle");
		i("g_dragon_defender", "dragon defender", "avernic defender");
		i("g_fighter_torso", "fighter torso");
		i("g_amulet_glory", "amulet of glory", "amulet of eternal glory");
		i("g_amulet_fury", "amulet of fury");
		i("g_amulet_torture", "amulet of torture");
		i("g_anguish", "necklace of anguish");
		i("g_tormented", "tormented bracelet");
		i("g_suffering", "ring of suffering");
		i("g_black_mask", "black mask", "slayer helmet");
		i("g_black_mask_i", "black mask (i)", "slayer helmet (i)");
		i("g_rune_crossbow", "rune crossbow");
		i("g_toxic_blowpipe", "toxic blowpipe");
		i("g_bowfa", "bow of faerdhinen");
		i("g_crystal_armour", "crystal body");
		i("g_black_dhide", "black d'hide body");
		i("g_trident_seas", "trident of the seas", "trident of the swamp");
		i("g_occult", "occult necklace");
		i("g_fire_cape", "fire cape", "fire max cape", "infernal cape");
		i("g_infernal_cape", "infernal cape", "infernal max cape");
		i("g_avas_accumulator", "ava's accumulator", "ava's assembler");
		i("g_barrows_gloves", "barrows gloves");
		i("g_blood_moon", "blood moon chestplate");
		i("g_eclipse_moon", "eclipse moon chestplate");
		i("g_blue_moon", "blue moon chestplate");
		i("g_bandos", "bandos chestplate");
		i("g_berserker_ring", "berserker ring (i)");
		i("g_twisted_bow", "twisted bow");
		i("g_graceful", "graceful top");
		i("g_angler", "angler top");
		i("g_prospector", "prospector jacket");
		i("g_lumberjack", "lumberjack top");
		i("g_pyromancer", "pyromancer garb");
		i("g_farmer", "farmer's jacket", "farmer's shirt");
		i("g_carpenter", "carpenter's shirt");
		i("g_smiths_uniform", "smiths tunic");
		i("g_raiments", "robe top of the eye");
		i("g_rogue", "rogue top");
		i("g_zealot", "zealot's robe top");
		i("g_dragon_pickaxe", "dragon pickaxe", "infernal pickaxe", "crystal pickaxe", "3rd age pickaxe");
		i("g_dragon_axe", "dragon axe", "infernal axe", "crystal axe", "3rd age axe");
		i("g_log_basket", "log basket", "forestry basket");
	}

	private static void q(String id, Quest... quests)
	{
		QUESTS.put(id, quests);
	}

	private static void i(String id, String... names)
	{
		ITEMS.put(id, names);
	}

	/** What we know about the account. */
	static final class Snapshot
	{
		double[] xp = new double[Xp.N];
		int totalLevel;
		int questPoints;
		/** 0 normal, 1 ironman, 2 ultimate, 3 hardcore, 4+ group ironman variants */
		int accountType;
		final Set<String> autoDone = new LinkedHashSet<>();

		boolean iron()
		{
			return accountType > 0;
		}

		/** Group Ironman (any variant): planned as a main supported by helper accounts. */
		boolean group()
		{
			return accountType >= 4;
		}

		String typeName()
		{
			switch (accountType)
			{
				case 0: return "Normal account";
				case 1: return "Ironman";
				case 2: return "Ultimate Ironman";
				case 3: return "Hardcore Ironman";
				case 4: return "Group Ironman";
				case 5: return "Hardcore Group Ironman";
				default: return "Group Ironman";
			}
		}
	}

	static Snapshot read(Client client, Collection<String> ownedNames, PlannerData data)
	{
		Snapshot s = new Snapshot();
		for (int i = 0; i < Xp.N; i++)
		{
			Skill sk = Skill.valueOf(Xp.SKILLS[i].toUpperCase(Locale.ROOT));
			s.xp[i] = client.getSkillExperience(sk);
			s.totalLevel += client.getRealSkillLevel(sk);
		}
		s.accountType = client.getVarbitValue(VarbitID.IRONMAN);
		s.questPoints = client.getVarpValue(VarPlayerID.QP);

		for (Map.Entry<String, Quest[]> e : QUESTS.entrySet())
		{
			boolean all = true;
			for (Quest q : e.getValue())
			{
				all &= q.getState(client) == QuestState.FINISHED;
			}
			if (all)
			{
				s.autoDone.add(e.getKey());
			}
		}
		boolean allQuests = true;
		for (Quest q : Quest.values())
		{
			if (!MINIQUESTS.contains(q) && q.getState(client) != QuestState.FINISHED)
			{
				allQuests = false;
				break;
			}
		}
		if (allQuests)
		{
			s.autoDone.add("all_remaining_quests");
		}
		// quest point bundles
		if (s.questPoints >= 180)
		{
			s.autoDone.add("qp_bulk");
		}
		if (s.questPoints >= 200 && Quest.LEGENDS_QUEST.getState(client) == QuestState.FINISHED
			&& Quest.HEROES_QUEST.getState(client) == QuestState.FINISHED)
		{
			s.autoDone.add("ds2_prereqs");
		}
		// Bone Voyage needs 100 Kudos; once it is started the Kudos are spent on it anyway
		if (client.getVarbitValue(VarbitID.VM_KUDOS) >= 100 || s.autoDone.contains("bone_voyage"))
		{
			s.autoDone.add("museum_kudos");
		}
		for (Map.Entry<String, int[]> e : VARBITS.entrySet())
		{
			if (Arrays.stream(e.getValue()).allMatch(v -> client.getVarbitValue(v) == 1))
			{
				s.autoDone.add(e.getKey());
			}
		}
		s.autoDone.addAll(ownedIds(ownedNames, data));
		return s;
	}

	/** Planner ids (unlocks, gear, boss uniques) owned, from lower-case item names. */
	static Set<String> ownedIds(Collection<String> ownedNames, PlannerData data)
	{
		Set<String> out = new LinkedHashSet<>();
		for (Map.Entry<String, String[]> e : ITEMS.entrySet())
		{
			for (String pattern : e.getValue())
			{
				if (anyContains(ownedNames, pattern))
				{
					out.add(e.getKey());
					break;
				}
			}
		}
		List<JsonObject> uniques = data.uniques;
		for (JsonObject u : uniques)
		{
			String name = PlannerData.str(u, "name");
			if (name == null)
			{
				continue;
			}
			String n = name.toLowerCase(Locale.ROOT);
			for (String owned : ownedNames)
			{
				if (owned.equals(n) || owned.startsWith(n + " ("))
				{
					out.add(PlannerData.str(u, "id"));
					break;
				}
			}
		}
		return out;
	}

	private static boolean anyContains(Collection<String> names, String pattern)
	{
		for (String n : names)
		{
			if (n.contains(pattern))
			{
				return true;
			}
		}
		return false;
	}
}
