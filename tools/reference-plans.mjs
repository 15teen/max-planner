// Runs the website planner on fixed scenarios and writes the results, so the Java port can be
// checked against it (src/test/.../ParityTest). Usage: node tools/reference-plans.mjs <website-folder>
import { writeFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const site = resolve(process.argv[2] || '../osrs-planner');
const imp = (p) => import(pathToFileURL(resolve(site, p)).href);
const { DATA } = await imp('data/index.js');
const { planRoute, rankGear, learnPrices } = await imp('js/planner.js');
const { freshLevels, levelsToXp, SKILLS } = await imp('js/xp.js');

const mid = { ...freshLevels() };
for (const [k, v] of Object.entries({ Attack: 60, Strength: 62, Defence: 55, Hitpoints: 61, Ranged: 58, Magic: 64, Prayer: 43, Woodcutting: 60, Fishing: 62, Cooking: 65, Mining: 50, Smithing: 40, Agility: 48, Thieving: 53, Herblore: 38, Farming: 45, Crafting: 52, Fletching: 55, Firemaking: 50, Slayer: 55, Hunter: 40, Runecraft: 35, Construction: 50, Sailing: 20 })) mid[k] = v;

const scenarios = [
  { name: 'fresh-normal', mode: 'normal', levels: freshLevels() },
  { name: 'fresh-iron', mode: 'iron', levels: freshLevels() },
  { name: 'fresh-normal-quest', mode: 'normal', levels: freshLevels(), goals: ['quest'] },
  { name: 'mid-iron-diary', mode: 'iron', levels: mid, goals: ['diary'], doneIds: ['druidic_ritual', 'pandemonium', 'waterfall', 'g_abyssal_whip'] },
  { name: 'mid-normal-tick-wish', mode: 'normal', levels: mid, settings: { allowTick: true, gpRate: 3000000 }, forceIds: ['g_bowfa', 'u_obor_hill_giant_club'], disabledIds: ['fi_barb'] },
  { name: 'fresh-iron-noauto', mode: 'iron', levels: freshLevels(), settings: { autoQuests: false } },
  { name: 'fresh-iron-chain', mode: 'iron', levels: freshLevels(), chainSearch: true },
  { name: 'mid-normal-chain', mode: 'normal', levels: mid, chainSearch: true },
  { name: 'fresh-gim-2', mode: 'gim', levels: freshLevels(), settings: { groupHelpers: 2, helperShare: 0.5 } },
  { name: 'fresh-iron-afk', mode: 'iron', levels: freshLevels(), settings: { afkWeight: 0.5 } },
  { name: 'mid-normal-afk-chain', mode: 'normal', levels: mid, settings: { afkWeight: 0.3 }, chainSearch: true },
  { name: 'fresh-normal-bird', mode: 'normal', levels: freshLevels(), settings: { birdhouses: true } },
  { name: 'fresh-gim-bird', mode: 'gim', levels: freshLevels(), settings: { birdhouses: true, groupHelpers: 1, helperShare: 1 } },
  { name: 'fresh-iron-base70', mode: 'iron', levels: freshLevels(), goals: ['custom'], customTargets: Object.fromEntries(SKILLS.map((sk) => [sk, 70])) },
  { name: 'mid-normal-quest-plus80', mode: 'normal', levels: mid, goals: ['quest', 'custom'], customTargets: Object.fromEntries(SKILLS.map((sk) => [sk, sk === 'Slayer' ? 85 : 80])) },
  { name: 'fresh-normal-learn', mode: 'normal', levels: freshLevels(), learn: 2 },
  { name: 'mid-iron-pricemult', mode: 'iron', levels: mid, settings: { priceMult: { Runecraft: 1.6, Agility: 0.7, Slayer: 1.2 } } },
  { name: 'mid-gim-chain', mode: 'gim', levels: mid, settings: { groupHelpers: 1, helperShare: 1 }, chainSearch: true },
];
const out = [];
for (const s of scenarios) {
  const t = Date.now();
  const xp = levelsToXp(s.levels);
  let r = planRoute({ data: DATA, ...s });
  if (s.learn) r = learnPrices({ data: DATA, ...s }, r, s.learn);
  const gear = rankGear({ data: DATA, mode: s.mode, settings: s.settings || {}, steps: r.steps, owned: s.doneIds || [], chosen: r.gear });
  out.push({ ...s, xp, totalHours: r.totalHours, score: r.score, afk: r.afk, birdhouseRuns: r.birdhouseRuns, herbRuns: r.herbRuns || 0, birdhouseXp: r.birdhouseXp, milestones: r.milestones, gatherXp: r.gatherXp, breakdown: r.breakdown, chosen: r.chosen, stuck: r.stuck, steps: r.steps.map((x) => [x.id, x.hours, x.bankAfter, x.stockAfter, x.netGp || 0]), gear: gear.map((g) => [g.id, g.saves, g.net]), group: r.group ? { helperHours: r.group.helperHours, mainSupplyHours: r.group.mainSupplyHours, accounts: r.group.accounts.map((a) => a.hours), jobs: r.group.jobs.map((j) => [j.id, j.hours, Object.fromEntries(Object.entries(j.items).map(([k, v]) => [k, v.n])), j.xp]) } : null });
  console.log(s.name, r.totalHours, `${Date.now() - t} ms`);
}
writeFileSync(resolve('src/test/resources/com/maxplanner/reference-plans.json'), JSON.stringify(out));

// What if tab: a few method estimates, checked by EstimateParityTest.
const { estimateMethod } = await imp('js/planner.js');
const est = [
  { mode: 'normal', methodId: 'rc_gotr', from: 27, to: 99, gearIds: [] },
  { mode: 'iron', methodId: 'sl_magic', from: 50, to: 99, gearIds: ['g_black_mask_i', 'g_occult'] },
  { mode: 'normal', methodId: 'sm_giants', from: 15, to: 85, gearIds: [] },
  { mode: 'iron', methodId: 'fi_leech', from: 1, to: 99, gearIds: [] },
].filter((e) => DATA.methods.some((m) => m.id === e.methodId)).map((e) => ({ ...e, result: estimateMethod({ data: DATA, ...e }) }));
writeFileSync(resolve('src/test/resources/com/maxplanner/reference-estimates.json'), JSON.stringify(est));
console.log('estimates', est.map((e) => `${e.methodId} ${e.result.hours} h`).join(', '));
