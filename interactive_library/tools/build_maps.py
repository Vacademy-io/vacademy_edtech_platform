"""Makes assets/world.json and assets/india.json from the raw files.
World: Natural Earth 1:10m countries, the edition drawn from India's point of view (public domain).
India: DataMeet states, drawn to the Survey of India map (CC BY 4.0). Rivers: Natural Earth.
usage: build_maps.py rawdir outdir   (world.topo.json and states.topo.json come from mapshaper, see README)"""
import json, sys
raw, out = sys.argv[1:3]
load = lambda n: json.load(open(f'{raw}/{n}'))

world = load('world.topo.json')
caps = {}
for f in load('cities.geojson')['features']:
    p = f['properties']
    if p.get('adm0cap') == 1 or p.get('featurecla') == 'Admin-0 capital':
        caps.setdefault(p['adm0name'], (p['name'], round(p['longitude'], 2), round(p['latitude'], 2)))
fixes = {'United States of America': 'Washington, D.C.', 'Israel': 'Jerusalem', 'Kazakhstan': 'Astana', 'Ukraine': 'Kyiv',
         'India': 'New Delhi', 'Myanmar': 'Naypyidaw', 'Nigeria': 'Abuja', 'Tanzania': 'Dodoma', 'United Republic of Tanzania': 'Dodoma',
         'South Africa': 'Pretoria, Cape Town and Bloemfontein', 'Bolivia': 'Sucre and La Paz', 'Sri Lanka': 'Sri Jayawardenepura Kotte',
         'Republic of the Congo': 'Brazzaville', 'Democratic Republic of the Congo': 'Kinshasa', 'Republic of Serbia': 'Belgrade',
         'Guinea-Bissau': 'Bissau', 'Gambia': 'Banjul', 'São Tomé and Principe': 'São Tomé', 'Cabo Verde': 'Praia', 'Greenland': 'Nuuk',
         'Ivory Coast': 'Yamoussoukro', 'Burundi': 'Gitega', 'Netherlands': 'Amsterdam', 'Indonesia': 'Jakarta'}
RENAME = {'Republic of Serbia': 'Serbia', 'United Republic of Tanzania': 'Tanzania', 'Hong Kong S.A.R.': 'Hong Kong', 'Macao S.A.R': 'Macao'}
missing = []
key = next(iter(world['objects']))
for g in world['objects'][key]['geometries']:
    p = g['properties']; n = p['ADMIN']
    cap = fixes.get(n) or (caps.get(n) or ('',))[0]
    if not cap: missing.append(n)
    g['properties'] = {'n': RENAME.get(n, n), 'c': cap, 'k': p['CONTINENT'], 'p': int(p['POP_EST'] or 0), 'x': round(p['LABEL_X'], 2), 'y': round(p['LABEL_Y'], 2)}
world['objects'] = {'countries': world['objects'][key]}
json.dump(world, open(f'{out}/world.json', 'w'), ensure_ascii=False, separators=(',', ':'))
print('countries', len(world['objects']['countries']['geometries']), 'no capital:', missing)

CAPITAL = {'Andhra Pradesh': 'Amaravati', 'Arunachal Pradesh': 'Itanagar', 'Assam': 'Dispur', 'Bihar': 'Patna', 'Chhattisgarh': 'Raipur',
 'Goa': 'Panaji', 'Gujarat': 'Gandhinagar', 'Haryana': 'Chandigarh', 'Himachal Pradesh': 'Shimla (Dharamshala in winter)', 'Jharkhand': 'Ranchi',
 'Karnataka': 'Bengaluru', 'Kerala': 'Thiruvananthapuram', 'Madhya Pradesh': 'Bhopal', 'Maharashtra': 'Mumbai (Nagpur in winter)', 'Manipur': 'Imphal',
 'Meghalaya': 'Shillong', 'Mizoram': 'Aizawl', 'Nagaland': 'Kohima', 'Odisha': 'Bhubaneswar', 'Punjab': 'Chandigarh', 'Rajasthan': 'Jaipur',
 'Sikkim': 'Gangtok', 'Tamil Nadu': 'Chennai', 'Telangana': 'Hyderabad', 'Tripura': 'Agartala', 'Uttar Pradesh': 'Lucknow',
 'Uttarakhand': 'Dehradun (Gairsain in summer)', 'West Bengal': 'Kolkata'}
UT = {'Andaman and Nicobar Islands': 'Port Blair (Sri Vijaya Puram)', 'Chandigarh': 'Chandigarh', 'Dadra and Nagar Haveli and Daman and Diu': 'Daman',
 'Delhi': 'New Delhi', 'Jammu and Kashmir': 'Srinagar (Jammu in winter)', 'Ladakh': 'Leh (with Kargil)', 'Lakshadweep': 'Kavaratti', 'Puducherry': 'Puducherry'}
india = load('states.topo.json'); key = next(iter(india['objects']))
for g in india['objects'][key]['geometries']:
    n = g['properties']['ST_NM'].strip().replace('&', 'and')
    n = 'Andaman and Nicobar Islands' if n.startswith('Andaman') else n
    assert n in CAPITAL or n in UT, n
    g['properties'] = {'n': n, 'c': CAPITAL.get(n) or UT[n], 't': 'State' if n in CAPITAL else 'Union Territory'}
assert len(india['objects'][key]['geometries']) == 36 == len(CAPITAL) + len(UT)
india['objects'] = {'states': india['objects'][key]}
WANT = {'Ganges': 'Ganga', 'Ganga': 'Ganga', 'Yamuna': 'Yamuna', 'Brahmaputra': 'Brahmaputra', 'Dihang': 'Brahmaputra', 'Narmada': 'Narmada', 'Tapti': 'Tapi', 'Tapi': 'Tapi',
        'Godavari': 'Godavari', 'Krishna': 'Krishna', 'Kaveri': 'Kaveri', 'Cauvery': 'Kaveri', 'Mahanadi': 'Mahanadi', 'Indus': 'Indus', 'Sutlej': 'Sutlej',
        'Chenab': 'Chenab', 'Jhelum': 'Jhelum', 'Chambal': 'Chambal', 'Son': 'Son', 'Ghaghara': 'Ghaghara', 'Kosi': 'Kosi', 'Beas': 'Beas', 'Ravi': 'Ravi', 'Luni': 'Luni', 'Tungabhadra': 'Tungabhadra',
        'Godävari': 'Godavari', 'Mahäna Nadï': 'Mahanadi', 'Ghäghara': 'Ghaghara', 'Sapt': 'Kosi', 'Yarlung': 'Brahmaputra', 'Damqogkanbab': 'Brahmaputra', 'Maquan': 'Brahmaputra', 'Betwa': 'Betwa', 'Gandak': 'Gandak', 'Mahi': 'Mahi', 'Penner': 'Penna', 'Bhima': 'Bhima', 'Tista': 'Teesta'}
rivers = {}; seen = set()
for f in load('rivers.geojson')['features']:
    g = f['geometry']
    if not g: continue
    lines = [g['coordinates']] if g['type'] == 'LineString' else g['coordinates']
    lines = [l for l in lines if l and any(66 < x < 98 and 6 < y < 38 for x, y, *_ in l)]
    if not lines: continue
    p = f['properties']; names = {p.get('name'), p.get('name_en')}; seen |= names
    n = next((WANT[x] for x in names if x in WANT), None)
    if n: rivers.setdefault(n, []).extend([[round(x, 2), round(y, 2)] for x, y, *_ in l if 66 < x < 98 and 6 < y < 38] for l in lines)
india['rivers'] = [{'n': n, 'l': [l for l in ls if len(l) > 1]} for n, ls in sorted(rivers.items())]
json.dump(india, open(f'{out}/india.json', 'w'), ensure_ascii=False, separators=(',', ':'))
print('rivers', sorted(rivers), 'others seen', sorted(x for x in seen if x and x not in WANT))
