// Exports the website's data files to the plugin's planner-data.json.
// Usage (from the plugin folder):  node tools/export-data.mjs <path-to-website-folder>
import { writeFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const site = resolve(process.argv[2] || '../osrs-planner');
const { DATA } = await import(pathToFileURL(resolve(site, 'data/index.js')).href);
const { AFK } = await import(pathToFileURL(resolve(site, 'data/afk.js')).href);
const out = { ...DATA, afk: AFK, exportedAt: new Date().toISOString() };
const file = resolve('src/main/resources/com/maxplanner/planner-data.json');
writeFileSync(file, JSON.stringify(out, null, 1));
console.log(`Wrote ${file} (${DATA.methods.length} methods, ${DATA.quests.length} quests, ${DATA.gear.length} gear, ${DATA.uniques.length} boss uniques)`);
