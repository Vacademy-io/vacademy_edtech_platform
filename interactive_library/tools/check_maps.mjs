/** Prints the state or country each practice place falls in, so a wrong coordinate is easy to see. run: node_modules/.bin/esbuild tools/check_maps.mjs --bundle --platform=node --format=esm | node --input-type=module */
import { readFile } from 'node:fs/promises';
import { decode, shapeAt } from '../src/topo.js';
import { MAPS } from '../src/maps.js';
const read = async (f) => { const d = JSON.parse(await readFile(`assets/${f}.json`)); return decode(d, Object.keys(d.objects)[0]); };
const maps = { india: await read('india'), world: await read('world') };
for (const [id, set] of Object.entries(MAPS)) { console.log(`\n${id}`); for (const [n, x, y, t] of set.places) console.log(`  ${n} -> ${shapeAt(maps[set.map], x, y)?.n ?? 'SEA or outside'} | ${t.slice(0, 50)}`); }
