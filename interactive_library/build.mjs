/** Builds dist/<activity>/index.html with everything it needs beside it. See README.md. */
import { build } from 'esbuild';
import { cp, mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';

const FULL = '<button id="full" class="btn" type="button" aria-label="Full screen"><svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M2 6V2h4M10 2h4v4M14 10v4h-4M6 14H2v-4"/></svg><span class="hide-small">Full screen</span></button>';
const btn = (id, text) => `<button id="${id}" class="btn" type="button">${text}</button>`;
const PAGES = {
  globe: { title: 'Explore the globe', files: ['world.json', 'earth.jpg'],
    tools: `<input id="find" class="grow" list="names" placeholder="Find a country" aria-label="Find a country"><datalist id="names"></datalist>${btn('lines', '<span class="hide-small">Latitude and longitude</span><span class="only-small">Lines</span>')}${btn('quiz', 'Quiz')}`,
    credit: 'Earth picture: NASA Blue Marble. Borders: <a href="https://www.naturalearthdata.com" target="_blank" rel="noopener">Natural Earth</a>, India view (public domain).' },
  india: { title: 'Map of India', files: ['india.json'],
    tools: `${btn('labels', 'Names')}${btn('rivers', 'Rivers')}${btn('blank', 'Blank map')}${btn('quiz', 'Quiz')}`,
    stage: '<div id="zoom"><button id="in" class="btn" type="button" aria-label="Zoom in">+</button><button id="out" class="btn" type="button" aria-label="Zoom out">−</button></div>',
    credit: 'States: <a href="https://github.com/datameet/maps" target="_blank" rel="noopener">DataMeet India community</a>, <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noopener">CC BY 4.0</a>, simplified. Rivers: Natural Earth.' },
  heart: { title: 'The human heart', files: ['heart.glb'],
    tools: `${btn('inside', 'See inside')}${btn('flow', 'Follow the blood')}${btn('quiz', 'Quiz')}<span class="grow"></span>`,
    credit: '3D heart: <a href="https://www.z-anatomy.com" target="_blank" rel="noopener">Z-Anatomy</a> and BodyParts3D, <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noopener">CC BY-SA 4.0</a>, simplified and coloured.' },
  body: { title: 'The human body in 3D', files: ['skeleton', 'teeth', 'brain', 'eye', 'breathing', 'digestion', 'excretion', 'muscles', 'glands'].map((m) => `${m}.glb`),
    tools: `${btn('inside', 'See inside')}${btn('apart', 'Take apart')}${btn('path', 'Follow')}${btn('quiz', 'Quiz')}<span class="grow"></span>`,
    credit: '3D model: <a href="https://www.z-anatomy.com" target="_blank" rel="noopener">Z-Anatomy</a> and BodyParts3D (Database Center for Life Science), <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noopener">CC BY-SA 4.0</a>, simplified and coloured.' },
  label: { title: 'Label the diagram', files: ['india.json', 'world.json', ...(await readdir('assets/label')).map((f) => `label/${f}`)],
    tools: `${btn('name', 'Name the parts')}${btn('mark', 'Mark the place')}<span class="grow"></span><button id="out" class="btn" type="button" aria-label="Zoom out">−</button><button id="in" class="btn" type="button" aria-label="Zoom in">+</button>`,
    credit: 'Map: <a href="https://www.naturalearthdata.com" target="_blank" rel="noopener">Natural Earth</a> (public domain) and <a href="https://github.com/datameet/maps" target="_blank" rel="noopener">DataMeet India community</a>, <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noopener">CC BY 4.0</a>, simplified.' },
  table: { title: 'The periodic table', files: ['elements.json'],
    tools: `<select id="view" class="grow" aria-label="Colour by"></select>${btn('quiz', 'Quiz')}`,
    credit: 'Data: <a href="https://pubchem.ncbi.nlm.nih.gov/periodic-table/" target="_blank" rel="noopener">PubChem</a>, U.S. National Library of Medicine.' },
  molecules: { title: 'Molecules in 3D', entry: 'molecule', files: ['molecules.json'],
    tools: `<select id="pick" class="grow" aria-label="Choose a molecule"></select>${btn('full3d', 'Filled-in atoms')}`,
    credit: 'Shapes: <a href="https://pubchem.ncbi.nlm.nih.gov" target="_blank" rel="noopener">PubChem</a>, U.S. National Library of Medicine.' },
};
const css = await readFile('src/style.css', 'utf8');
await rm('dist', { recursive: true, force: true });
for (const [slug, page] of Object.entries(PAGES)) {
  const dir = `dist/${slug}`;
  await mkdir(dir, { recursive: true });
  const { outputFiles: [js] } = await build({ entryPoints: [`src/${page.entry ?? slug}.js`], bundle: true, minify: true, write: false, format: 'iife', target: 'es2020', legalComments: 'none', nodePaths: (process.env.NODE_PATH ?? '').split(':').filter(Boolean) });
  await writeFile(`${dir}/index.html`, `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<title>${page.title}</title><style>${css}</style></head>
<body><header>${page.tools}${FULL}</header>
<main><div id="stage">${page.stage ?? ''}</div><aside id="panel" aria-label="Details"><p class="hint">Loading…</p></aside></main>
<footer><span>${page.credit}</span></footer>
<script>${js.text.replace(/<\/script/gi, '<\\/script')}</script></body></html>`);
  for (const file of page.files) {
    const name = file.split('/').pop();
    if (file.startsWith('label/') && name.endsWith('.jpg')) { await cp(`assets/${file}`, `${dir}/${name}`); continue; } // a plain picture needs no packing
    const value = name.endsWith('.json') ? await readFile(`assets/${file}`, 'utf8') : `"${await readFile(`assets/${file}`, 'base64')}"`;
    await writeFile(`${dir}/${name}.js`, `(window.PACKED??={})["${name}"]=${value}`);
  }
  console.log(slug, Math.round(js.text.length / 1024), 'KB script');
}
// PhET simulations are kept as published: this page only adds a language choice and the credit they ask for.
await mkdir('dist/phet', { recursive: true });
await writeFile('dist/phet/index.html', (await readFile('src/phet.html', 'utf8')).replace('/*css*/', css));
// The coding games are kept as published too: tools/prepare_blockly.py puts them beside this page.
await mkdir('dist/blocks', { recursive: true });
await writeFile('dist/blocks/index.html', (await readFile('src/blocks.html', 'utf8')).replace('/*css*/', css));
