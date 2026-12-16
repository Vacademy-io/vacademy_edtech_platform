"""Makes assets/elements.json from PubChem's periodic table (U.S. government data). run: python build_elements.py elements.csv ../assets/elements.json"""
import csv, json, re, sys
src, out = sys.argv[1:]; R = list(csv.DictReader(open(src))); core = {}; E = []
FULL = [2, 8, 18, 32, 50]; NOBLE = [2, 10, 18, 36, 54, 86]
def column(z):
    if z in (1, 2): return (1 if z == 1 else 18), 1
    p = next(i for i, n in enumerate([2, 10, 18, 36, 54, 86, 118]) if z <= n) + 1; n = z - [0, 2, 10, 18, 36, 54, 86][p - 1]
    if p in (2, 3): return (n if n <= 2 else n + 10), p
    if p in (4, 5): return n, p
    if n <= 2: return n, p
    if n <= 17: return (3 if n == 17 else None), p
    return n - 14, p
for r in R:
    z = int(r['AtomicNumber']); conf = re.sub(r'\s*\((calculated|predicted|.*)\)', '', r['ElectronConfiguration']).strip(); shells = [0] * 7
    m = re.match(r'\[(\w+)\]\s*', conf); rest = conf[m.end():] if m else conf
    if m: shells = list(core[m[1]])
    for n, l, k in re.findall(r'(\d)([spdf])(\d+)', rest): shells[int(n) - 1] += int(k)
    core[r['Symbol']] = shells
    assert sum(shells) == z, (z, conf, shells)
    g, p = column(z); f = 57 <= z <= 70 or 89 <= z <= 102
    if f: g, row, col = None, 9 if p == 6 else 10, z - (57 if p == 6 else 89) + 3
    else: row, col = p, g
    if z in (71, 103): row, col = (9 if z == 71 else 10), 17; g = 3
    num = lambda k: float(r[k]) if r[k] else None
    c = lambda k: None if not r[k] else f"{round(float(r[k]) - 273.15)} °C"
    kind = r['GroupBlock']; state = re.sub(r'^Expected to be .*', 'Not known', r['StandardState']) or 'Not known'
    E.append(dict(z=z, sym=r['Symbol'], name={'Aluminum': 'Aluminium', 'Cesium': 'Caesium', 'Sulfur': 'Sulphur'}.get(r['Name'], r['Name']), mass=f"{float(r['AtomicWeight']):.3f}".rstrip('0').rstrip('.'), kind=kind, state=state, group=g, period=p, row=row, col=col,
        block='s-block' if z == 2 or (g in (1, 2)) else 'f-block' if f else 'd-block' if g and g <= 12 else 'p-block', conf=re.sub(r'\](\d)', r'] \1', conf), shells=[s for s in shells if s], en=num('Electronegativity'), ion=num('IonizationEnergy'), ox=r['OxidationStates'] if z <= 103 else '', melt=c('MeltingPoint'), boil=c('BoilingPoint'), year=r['YearDiscovered'].replace('Ancient', 'Known since ancient times')))
json.dump(E, open(out, 'w'), ensure_ascii=False, separators=(',', ':')); print(len(E), sorted({e['kind'] for e in E}), sorted({e['state'] for e in E})); print(len({(e['row'], e['col']) for e in E}))
for z in (1, 11, 24, 26, 29, 35, 57, 71, 72, 79, 92, 118): print(E[z - 1])
