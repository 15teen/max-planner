# Max Planner (RuneLite plugin)

The OSRS Max Planner website, running inside RuneLite. It reads your account and plans the fastest route to your goal (Max cape, Quest cape, Diary cape, or any mix) in Normal or Ironman mode.

What it reads by itself:
- XP in all 24 skills, and whether you are an Ironman (Group Ironman counts as Ironman)
- Finished quests (including the Sailing quests) and diaries (Varrock medium, Karamja medium, all elites)
- Gear and unlocks you own (dragon harpoon, whip, graceful, Bowfa, boss drops and so on), from your bank, inventory and worn items. **Open your bank once** after installing so it can see your gear. The bank is remembered per account.

At the top of the panel, **Now** shows the step you are on with a progress bar and the XP left. After 10 minutes of training it shows your own pace (XP per hour, breaks of 90 seconds or more not counted). **Use my pace** makes the planner use your pace for that method from then on. When a level-up finishes a step, RuneLite notifies you of the next one.

The side panel has five tabs:
- **Plan**: total hours, a breakdown, then the route step by step (hover a step for notes, AFK rating, gp/hr and the wiki source). Each step has **Skip method** or **I've done this**. **Copy plan as text** puts the route on your clipboard. It re-plans by itself when you level up.
- **Gear**: every gear piece ranked by hours saved minus hours to get. **Check** re-plans with and without it for an exact answer.
- **Wish**: things the plan must include (any quest, gear piece or boss unique).
- **Done**: what was found on your account, plus anything you tick by hand (saved per account).
- **Options**: mode, goal (including **My own levels**, a target per skill), tick manipulation, Wilderness, gp/hr, counting the supplies and coins you already have, your saved paces, turning methods off, and adding your own methods.

After each plan, **Search harder** (on by default) spends about 10 more seconds re-optimising around quests and unlocks that the quick search skips, and switches to the faster route if it finds one. For a fresh Ironman it finds a route about 60 hours shorter (Monkey Madness II and the maniacal monkeys).

Supplies you already have (logs, raw fish, gems, dragon bones, runes, feathers, blessed bone shards) are used before the plan gathers or buys more, and in Normal mode your coins pay for costs first.

## Run it on Windows (easiest way, no IntelliJ needed)

1. **Install Java 11.** Go to https://adoptium.net/temurin/releases/?version=11 and pick Operating System *Windows*, Architecture *x64*, Package Type *JDK*. Download the **.msi** and run it. On the "Custom Setup" screen, click **Set JAVA_HOME variable** and choose "Will be installed on local hard drive". Then click Next and Install.
2. **Unzip** `max-planner-plugin.zip` somewhere easy, for example `C:\max-planner`.
3. Open that folder in File Explorer. Click the address bar, type `cmd` and press Enter. A black Command Prompt window opens in that folder.
4. Type this and press Enter:

   ```
   gradlew.bat run
   ```

   The first time takes a few minutes, because it downloads Gradle and RuneLite. Later starts are quick.
5. RuneLite opens in developer mode. **Jagex account:** click the Jagex account button in the sidebar, then **Add Jagex Account**, log in in the window that opens, pick your character and press **Play Now**. Next time you only pick the character and press Play Now.
6. Click the **orange bar-chart icon** in the sidebar to open Max Planner. Open your bank once.

To stop it, close RuneLite (or press Ctrl+C in the Command Prompt window).

This is a separate developer copy of RuneLite. Once Max Planner is on the Plugin Hub, install it in your normal RuneLite instead: wrench icon > Plugin Hub > search "Max Planner" > Install.

## Run it from IntelliJ (if you want to edit the code)

1. Install **IntelliJ IDEA** (the free version) from https://www.jetbrains.com/idea/download/.
2. In IntelliJ, choose **Open** and pick the unzipped folder. Click **Trust Project** if asked. Wait for the Gradle import to finish (bottom-right progress bar).
3. **File > Project Structure… > Project**. In **SDK**, choose **Download JDK…**, Version **11**, Vendor **Eclipse Temurin**, then **Download**. Set **Language level** to 11 and press OK.
4. Open the **Gradle** panel (elephant icon on the right), then **max-planner > Tasks > other > run**, and double-click **run**. RuneLite starts with the plugin. Step 5 above applies too.

## Keeping it in step with the website

The planner engine (`src/main/java/com/maxplanner/engine/`) is a Java copy of the website's `js/planner.js`, and `planner-data.json` is an export of the website's `data/` folder. After changing the website:

```
node tools/export-data.mjs  <path to the website folder>
node tools/reference-plans.mjs <path to the website folder>
gradlew.bat test
```

The first command refreshes the data. The second records the website's plans for six test accounts. The test then checks that the Java planner gives the same plans, step by step. If you change `planner.js` itself, make the same change in `Planner.java` until the test passes.

Other commands:
- `gradlew.bat previewPanel` draws the side panel with a sample account to `build/preview/*.png`.
- `gradlew.bat shadowJar` builds one jar with RuneLite and the plugin in it.

## Data and privacy

- Everything runs on your computer. The plugin makes no network requests and sends nothing anywhere.
- Training rates, quest rewards, drop rates and prices come from the [Old School RuneScape Wiki](https://oldschool.runescape.wiki/) (CC BY-NC-SA 3.0); rows marked as estimates are rough. Each step's tooltip names its wiki page.
- Saved per account in RuneLite's settings: items you have ticked as done, and the names of the items last seen in your bank (so gear still counts after a restart).

## Limits (same as the website)

- Rates marked "estimate" need checking against the wiki. Hover a step to see where its numbers come from.
- Five skill bundles (Thieving, Farming, Magic, Woodcutting and Hunter quests) have no fixed quest list, so tick them by hand on the Done tab.
- Not yet: Group Ironman sharing, "What if" estimates per method, hiscores lookup for other players.
