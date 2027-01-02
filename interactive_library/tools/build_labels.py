"""Makes assets/label/<diagram>.jpg + .json from rendered diagrams and the text boxes found in them.
run: python build_labels.py <folder with rendered .png> <ocr.txt> ../assets/label      (needs Pillow)
Each item: (name, text, [printed words that make up its label]). 'word#2' is the second match; (x, y, w, h) is a box in 1/1000."""
import json, os, sys
from PIL import Image, ImageOps
src, ocr, out = sys.argv[1:]
PD = 'public domain'; L = 'Mariana Ruiz (LadyofHats)'
D = {}
def d(id, title, say, credit, items, cover=(), pad=0, crop=None): D[id] = dict(title=title, say=say, credit=credit, items=items, cover=cover, pad=pad, crop=crop)
W = 'https://commons.wikimedia.org/wiki/File:'
d('flower', 'Parts of a flower', 'A flower cut open to show its parts.', [L, PD, W + 'Mature_flower_diagram.svg'], [
 ('Stigma', 'The sticky tip of the pistil. Pollen lands here.', ['stigma']), ('Style', 'The stalk that joins the stigma to the ovary.', ['style']),
 ('Ovary', 'Holds the ovules. It grows into the fruit.', ['ovary']), ('Ovules', 'Become seeds after fertilisation.', ['ovules']),
 ('Petal', 'Often bright, to attract insects. All the petals together are the corolla.', ['petal/corolla']), ('Sepal', 'Protects the flower while it is a bud. All the sepals together are the calyx.', ['sepal/calyx']),
 ('Anther', 'Makes the pollen grains.', ['anther']), ('Filament', 'The stalk that holds up the anther.', ['filament']),
 ('Pedicel (stalk)', 'Joins the flower to the stem.', ['pedicel']), ('Nectary', 'Makes sweet nectar for insects.', ['nectary']),
 ('Stamen', 'The male part of the flower: anther and filament.', ['stamen']), ('Pistil', 'The female part of the flower: stigma, style and ovary. Also called the carpel.', [(170, 132, 72, 48)])])
d('neuron', 'A nerve cell (neuron)', 'Nerve cells carry electrical signals through the body.', [L, PD, W + 'Complete_neuron_cell_diagram_en.svg'], [
 ('Dendrites', 'Branches that receive signals from other cells.', ['Dendrites']), ('Nucleus', 'Controls the cell.', ['Nucleus']), ('Axon', 'The long fibre that carries the signal away from the cell body.', ['Axon']),
 ('Myelin sheath', 'A fatty cover that makes signals travel faster. Schwann cells make it.', ['Myelin Sheath']), ('Node of Ranvier', 'A gap in the myelin sheath. The signal jumps from gap to gap.', ['Node of Ranvier']),
 ('Axon terminal', 'The end of the axon, where the signal is passed on.', ['Axonal terminal']), ('Synaptic cleft', 'The tiny gap between two nerve cells.', ['Synaptic cleft']), ('Synaptic vesicles', 'Small bags filled with chemical messengers.', ['Synaptic vesicles']),
 ('Neurotransmitter', 'The chemical that carries the signal across the gap.', ['Neurotransmitter']), ('Receptor', 'Catches the chemical on the next cell.', ['Receptor']),
 ('Mitochondrion', 'Releases energy for the cell.', ['Mitochondrion']), ('Axon hillock', 'Where the axon leaves the cell body and the signal starts.', ['Axon hillock'])])
d('digestion', 'The digestive system', 'The organs that break down food.', [L + ', Jmarchn', PD, W + 'Digestive_system_diagram_en.svg'], [
 ('Tongue', 'Mixes food with saliva and helps us swallow.', ['Tongue']), ('Teeth', 'Cut and grind the food.', ['Teeth']), ('Pharynx', 'The throat, shared by food and air.', ['- Pharynx']), ('Oesophagus', 'The food pipe. Waves of muscle push food down.', ['• Esophagus']),
 ('Stomach', 'Churns food with acid and pepsin.', ['Stomach']), ('Liver', 'Makes bile, which breaks up fat.', ['Liver']), ('Gall bladder', 'Stores bile.', ['Gallbladder']), ('Pancreas', 'Makes enzymes for protein, fat and starch.', ['Pancreas']),
 ('Duodenum', 'The first part of the small intestine.', ['Duodenum']), ('Jejunum', 'The middle part of the small intestine.', ['Jejunum']), ('Ileum', 'The last part of the small intestine. Much food is absorbed here.', ['Ileum']),
 ('Appendix', 'A small closed tube at the start of the large intestine.', ['Appendix']), ('Rectum', 'Stores waste.', ['- Rectum']), ('Anus', 'The opening through which waste leaves.', ['Anus']), ('Transverse colon', 'The part of the large intestine that crosses the belly.', ['Transverse', 'colon'])])
d('breathing', 'The breathing system', 'The path of air from the nose to the lungs.', [L + ', Jmarchn', PD, W + 'Respiratory_system_complete_en.svg'], [
 ('Nasal cavity', 'Warms, moistens and cleans the air.', ['Nasal cavity']), ('Pharynx', 'The throat.', ['Pharynx']), ('Larynx', 'The voice box.', ['Larynx']), ('Epiglottis', 'A flap that keeps food out of the windpipe.', ['Epiglottis']),
 ('Vocal folds', 'Vibrate to make sound.', ['Vocal folds']), ('Trachea', 'The windpipe, kept open by rings of cartilage.', ['Trachea']), ('Main bronchi', 'The two branches of the windpipe.', ['Main bronchi']), ('Right lung', 'Has three lobes.', ['Right lung -']),
 ('Left lung', 'Has two lobes.', ['• Left lung']), ('Diaphragm', 'The muscle that drives breathing.', ['Diaphragm']), ('Alveoli', 'Tiny air sacs where gases are exchanged.', ['Alveoli']), ('Pulmonary artery', 'Brings blood that is low in oxygen.', ['Pulmonary artery']), ('Pulmonary vein', 'Takes away blood rich in oxygen.', ['Pulmonary vein'])])
d('plant_cell', 'The plant cell', 'A plant cell cut open.', [L, PD, W + 'Plant_cell_structure-en.svg'], [
 ('Cell wall', 'A stiff cellulose layer that gives the cell its shape. Animal cells do not have one.', ['Cell wall']), ('Plasma membrane', 'Controls what goes in and out.', ['Plasma membrane']), ('Chloroplast', 'Makes food by photosynthesis. It holds the green pigment chlorophyll.', ['Chloroplast']),
 ('Vacuole', 'A large bag of cell sap that keeps the cell firm.', ['Vacuole-']), ('Tonoplast', 'The membrane around the vacuole.', ['Tonoplast']), ('Mitochondrion', 'Releases energy from food.', ['Mitochondrion', '(mitochondria)']), ('Cytoplasm', 'The jelly in which the parts of the cell lie.', ['Cytoplasm']),
 ('Golgi apparatus', 'Packs and sends out what the cell makes.', ['Golgi body', '(Golgi apparatus)']), ('Rough endoplasmic reticulum', 'Carries ribosomes and makes proteins.', ['Rough', 'endoplasmic#2', 'reticulum#2']), ('Smooth endoplasmic reticulum', 'Makes fats.', ['Smooth', 'endoplasmic', 'reticulum']),
 ('Ribosomes', 'Build proteins.', ['Ribosomes']), ('Nucleolus', 'Makes the parts of ribosomes.', ['Nucleolus']), ('Nuclear envelope', 'The double membrane around the nucleus.', ['Nuclear envelope'])])
d('animal_cell', 'The animal cell', 'An animal cell cut open. It has no cell wall and no chloroplasts.', [L, PD, W + 'Animal_cell_structure_en.svg'], [
 ('Plasma membrane', 'Controls what goes in and out.', ['Plasma membrane']), ('Nuclear envelope', 'The double membrane around the nucleus.', ['Nuclear envelope']), ('Nucleolus', 'Makes the parts of ribosomes.', ['Nucleolus']), ('Chromatin', 'DNA with proteins. It carries the genes.', ['Chromatin']),
 ('Mitochondrion', 'Releases energy from food.', ['Mitochondrion']), ('Lysosome', 'Breaks down waste and worn-out parts.', ['Lysosome']), ('Cytoplasm', 'The jelly in which the parts of the cell lie.', ['Cytoplasm']), ('Centrosome', 'Holds two centrioles and helps the cell to divide.', ['Centrosome', '(with 2 centrioles)']),
 ('Golgi apparatus', 'Packs and sends out what the cell makes.', ['Golgi vesicles', '(golgi apparatus)']), ('Ribosomes', 'Build proteins.', ['Ribosomes']), ('Rough endoplasmic reticulum', 'Carries ribosomes and makes proteins.', ['Rough endoplasmic reticulum']), ('Smooth endoplasmic reticulum', 'Makes fats.', ['Smooth endoplasmic reticulum']), ('Flagellum', 'A tail that some cells, such as sperm, use to swim.', ['Flagellum'])])
d('bacteria', 'A bacterial cell', 'A simple cell with no true nucleus (prokaryote).', [L, PD, W + 'Prokaryote_cell_diagram.svg'], [
 ('Cell wall', 'Gives shape and protection.', ['Cell wall']), ('Capsule', 'A slimy outer layer that protects the cell.', ['Capsule']), ('DNA (nucleoid)', 'The genes lie free in the cell, with no membrane around them.', ['DNA (nucleoid)']), ('Plasma membrane', 'Controls what goes in and out.', ['Plasma membrane']),
 ('Ribosomes', 'Build proteins.', ['Ribosomes']), ('Cytoplasm', 'The jelly inside the cell.', ['Cytoplasm']), ('Mesosome', 'A fold of the cell membrane.', ['Mesosome']), ('Flagellum', 'A whip-like tail that moves the cell.', ['Bacterial Flagellum'])])
d('seed', 'Inside a seed', 'A seed with two cotyledons, cut open.', [L, PD, W + 'Dycotyledon_seed_diagram-en.svg'], [
 ('Seed coat', 'The outer cover that protects the seed.', ['Seed coat']), ('Cotyledons', 'Seed leaves that store food for the young plant.', ['Cotyledons']), ('Radicle', 'Grows into the root.', ['Radicle']), ('Hypocotyl', 'The young stem below the cotyledons.', ['Hypocotyl']),
 ('Hilum', 'The scar where the seed was joined to the fruit.', ['Hilum']), ('Micropyle', 'A tiny hole that lets water in.', ['Micropyle']), ('Endosperm', 'Stored food around the embryo.', ['- Endosperm'])])
d('chloroplast', 'The chloroplast', 'Where a plant makes its food.', ['Ollin, Smartse', PD, W + 'Chloroplast_diagram.svg'], [
 ('Outer membrane', 'The outer cover.', ['Outer', 'membrane#2']), ('Inner membrane', 'Controls what enters the stroma.', ['Inner', 'membrane']), ('Intermembrane space', 'The gap between the two membranes.', ['Intermembrane', 'space']), ('Stroma', 'The fluid where sugar is made (dark reactions).', ['Stroma', '(aqueous fluid)']),
 ('Granum', 'A stack of thylakoids.', ['Granum', '(stack of thylakoids)']), ('Thylakoid', 'A flat sac with chlorophyll. It catches light.', ['Thylakoid']), ('Lumen', 'The space inside a thylakoid.', ['Lumen', '(inside of thylakoid)']), ('Lamella', 'Joins one granum to another.', ['Lamella'])])
d('mitochondrion', 'The mitochondrion', 'The powerhouse of the cell.', [L, PD, W + 'Animal_mitochondrion_diagram_en.svg'], [
 ('Outer membrane', 'The smooth outer cover.', ['Outer membrane']), ('Inner membrane', 'Folded to give more room for making ATP.', ['Inner membrane']), ('Cristae', 'The folds of the inner membrane.', ['cristae']), ('Matrix', 'The fluid inside, with enzymes of the Krebs cycle.', ['Matrix']),
 ('Intermembrane space', 'The gap between the two membranes.', ['inter membrane space']), ('ATP synthase', 'Tiny particles that make ATP.', ['ATP synthase particles']), ('Ribosome', 'Builds some of its proteins.', ['Ribosome']), ('DNA', 'A mitochondrion has its own DNA.', ['DNA'])])
d('nephron', 'The nephron', 'The filter unit of the kidney. Each kidney has about a million.', ['Yosi I', 'CC BY 3.0', W + 'Nephron.svg'], [
 ('Glomerulus', 'A knot of fine blood vessels where blood is filtered.', [(806, 40, 190, 26)]), ("Bowman's capsule", 'A cup around the glomerulus that collects the filtered liquid.', [(791, 102, 205, 26)]),
 ('Proximal tubule', 'Takes back glucose, amino acids, salts and most of the water.', [(4, 58, 232, 24)]), ('Loop of Henle', 'Takes back more water and salts.', [(5, 526, 190, 28)]), ('Distal tubule', 'Adjusts salts and water.', [(325, 11, 232, 22)]),
 ('Collecting duct', 'Carries urine towards the renal pelvis.', [(822, 478, 174, 24)]), ('Afferent arteriole', 'Brings blood to the glomerulus.', [(1, 272, 205, 24)]), ('Efferent arteriole', 'Takes blood away from the glomerulus.', [(1, 240, 205, 24)])],
 cover=[((515, 37, 228, 20), 'Connecting tubule'), ((806, 70, 190, 24), 'Renal corpuscle'), ((3, 176, 222, 26), 'Macula densa'), ((846, 310, 110, 50), 'Cortex'), ((846, 376, 110, 50), 'Medulla'), ((650, 902, 110, 48), 'To the pelvis')])
d('eye', 'The human eye', 'The eye cut across, seen from above.', ['Rhcastilhos, Jmarchn', 'CC BY-SA 3.0', W + 'Schematic_diagram_of_the_human_eye_en.svg'], [
 ('Cornea', 'The clear front window. It bends light the most.', ['Cornea']), ('Pupil', 'The hole that lets light in.', ['-Pupil']), ('Iris', 'The coloured ring that changes the size of the pupil.', ['Iris']), ('Lens', 'Focuses light on the retina.', ['Lens']),
 ('Ciliary body', 'Muscles that change the shape of the lens.', ['Ciliary', 'body']), ('Choroid', 'A dark layer with blood vessels.', ['Choroid']), ('Sclera', 'The tough white coat.', ['Sclera •']), ('Retina', 'The light-sensitive layer.', ['Retina']),
 ('Fovea', 'The point of sharpest sight.', ['Fovea']), ('Optic nerve', 'Carries signals to the brain.', ['Optic nerve']), ('Optic disc (blind spot)', 'The nerve leaves here. It has no light-sensitive cells.', ['Optic disc']), ('Vitreous humour', 'Clear jelly that fills the eye.', ['Vitreous', 'humour']), ('Aqueous humour', 'Clear watery liquid behind the cornea.', ['Anterior chamber', '(aqueous humour)'])])
d('leaf', 'Inside a leaf', 'A leaf cut across, seen under a microscope.', ['H McKenna', 'CC BY-SA 2.5', W + 'Leaf_anatomy.svg'], [
 ('Cuticle', 'A waxy cover that keeps water in.', ['Cuticle -']), ('Upper epidermis', 'Clear cells that let light through.', ['Upper', 'epidermis']), ('Palisade mesophyll', 'Tall cells full of chloroplasts. Most photosynthesis happens here.', ['Palisade', 'mesophyll']), ('Spongy mesophyll', 'Loose cells with air spaces between them.', ['Spongy', 'mesophyll#2']),
 ('Lower epidermis', 'The bottom layer, with most of the stomata.', ['Lower', 'epidermis#2']), ('Stoma', 'A tiny pore for gases and water vapour.', ['Stoma']), ('Guard cells', 'Open and close the stoma.', ['Guard cells']), ('Xylem', 'Brings water and minerals from the roots.', ['-Xylem']), ('Phloem', 'Carries food to other parts.', ['•Phloem'])])
d('ear', 'The human ear', 'Outer, middle and inner ear.', ['Lars Chittka, Axel Brockmann', 'CC BY 2.5', W + 'Anatomy_of_the_Human_Ear_en.svg'], [
 ('Pinna (auricle)', 'The outer ear. It collects sound.', ['Auricle']), ('Ear canal', 'Leads sound to the eardrum.', ['External', 'auditory canal']), ('Eardrum', 'A thin skin that vibrates with sound.', ['Tympanic', 'membrane']), ('Malleus (hammer)', 'The first of three tiny bones that pass on the vibration.', [(318, 270, 112, 42)]),
 ('Incus (anvil)', 'The middle bone.', [(468, 238, 82, 42)]), ('Stapes (stirrup)', 'The smallest bone in the body.', ['Stapes', '(attached to', 'oval window)']), ('Cochlea', 'A coiled tube that turns vibrations into nerve signals.', ['Cochlea']), ('Semicircular canals', 'Help us keep our balance.', ['Semicircular', 'canals']),
 ('Cochlear nerve', 'Carries sound signals to the brain.', ['Cochlear', 'nerve#2']), ('Eustachian tube', 'Joins the ear to the throat and keeps the pressure equal.', ['Eustachian tube'])])
d('heart', 'The human heart', 'The heart cut open, seen from the front. The left side of the heart is on the right of the picture.', ['ZooFari', 'CC BY-SA 3.0', W + 'Heart_diagram-en.svg'], [
 ('Right atrium', 'Receives oxygen-poor blood from the body.', ['Right atrium']), ('Right ventricle', 'Pumps blood to the lungs.', ['Right ventricle']), ('Left atrium', 'Receives oxygen-rich blood from the lungs.', ['Left atrium']), ('Left ventricle', 'Pumps blood to the whole body.', ['Left ventricle']),
 ('Aorta', 'The largest artery.', ['Aorta']), ('Superior vena cava', 'Brings blood from the upper body.', ['Superior vena cava_']), ('Inferior vena cava', 'Brings blood from the lower body.', ['Inferior vena cava.']), ('Left pulmonary arteries', 'Carry blood to the left lung.', ['Left pulmonary', 'arteries']),
 ('Left pulmonary veins', 'Bring oxygen-rich blood back from the left lung.', ['Left pulmonary#2', 'veins']), ('Tricuspid valve', 'Between the right atrium and right ventricle.', ['Atrioventricular', '(tricuspid) valve']), ('Mitral (bicuspid) valve', 'Between the left atrium and left ventricle.', ['Atrioventricular#2', '(mitral) valve']), ('Septum', 'The wall that keeps the two kinds of blood apart.', ['Septum'])])
d('amoeba', 'Amoeba', 'A single cell that changes its shape.', ['Pearson Scott Foresman, Kupirijo', 'CC BY-SA 3.0', W + 'Amoeba_(PSF).svg'], [
 ('Pseudopod', 'A false foot. Amoeba uses it to move and to catch food.', ['PSEUDOPOD •']), ('Food vacuole', 'Digests the food.', ['FOOD VACUOLE']), ('Nucleus', 'Controls the cell.', ['NUCLEUS']), ('Cell membrane', 'The thin outer cover.', ['MEMBRANE-']), ('Contractile vacuole', 'Collects extra water and pushes it out.', ['CONTRACTILE VACUOLE']), ('Endoplasm', 'The grainy inner part of the cytoplasm.', ['- ENDOPLASM']), ('Ectoplasm', 'The clear outer part of the cytoplasm.', ['ECTOPLASM'])])
d('tooth', 'Inside a tooth', 'A molar cut from top to bottom.', ['Indolences', 'CC BY-SA 3.0', W + 'Tooth_Section.svg'], [
 ('Enamel', 'The hardest substance in the body. Acid from bacteria can wear it away.', ['Enamel']), ('Dentine', 'The hard layer under the enamel.', ['Dentine']), ('Pulp', 'The soft centre, with nerves and blood vessels.', ['Pulp']), ('Gum', 'Covers the base of the tooth.', ['Gum']), ('Jaw bone', 'Holds the root.', ['Bone']), ('Blood vessel', 'Brings food and oxygen.', ['Blood vessel']), ('Nerve', 'Lets us feel pain, heat and cold.', ['Nerve'])])
d('synapse', 'The synapse', 'Where one nerve cell (A) passes a signal to the next (B).', ['Nrets, Mouagip', 'CC BY-SA 3.0', W + 'Synapse_diag1.svg'], [
 ('Mitochondrion', 'Gives energy for the work of the synapse.', [(42, 88, 82, 68)]), ('Vesicle', 'A small bag filled with neurotransmitter.', [(42, 231, 82, 68)]), ('Synaptic cleft', 'The gap between the two cells.', [(42, 472, 82, 68)]), ('Receptor', 'Catches the neurotransmitter and starts a signal in the next cell.', [(42, 727, 82, 68)]),
 ('Calcium channel', 'Opens when the signal arrives. Calcium makes the vesicles move to the edge.', [(879, 86, 82, 68)]), ('Vesicle releasing its content', 'It joins the membrane and lets the neurotransmitter out.', [(879, 231, 82, 68)]), ('Re-uptake pump', 'Takes the neurotransmitter back to be used again.', [(879, 386, 82, 68)])],
 cover=[((42, 376, 82, 68), 'Autoreceptor')], pad=.3)
d('stomata', 'Stomata', 'The pores of a leaf, open and closed. Water moving into the guard cells opens the pore.', ['Ali Zifan', 'CC BY-SA 4.0', W + 'Opening_and_Closing_of_Stoma.svg'], [
 ('Chloroplast', 'Guard cells have them; most other epidermal cells do not.', ['Chloroplast']), ('Vacuole', 'Fills with water to open the pore.', ['Vacuole']), ('Stoma (pore)', 'Lets carbon dioxide in, and oxygen and water vapour out.', ['Stoma']), ('Nucleus', 'Controls the cell.', ['Nucleus']), ('Cell wall', 'Thicker on the inner side, so the cell bends when it swells.', ['Cell walls']), ('Epidermal cells', 'The skin cells of the leaf.', ['Epidermal cells']), ('Potassium ions', 'Move in and out, and water follows them.', ['Potassium ions', '(K*)'])])

d('water_cycle', 'The water cycle', 'Water moves between the sea, the air and the land again and again.', ['Joooo, Moyogo', 'CC BY-SA 3.0', W + 'Water_Cycle_-_blank.svg'], [
 ('Evaporation', 'The heat of the sun turns water into vapour, which rises.', [(95, 400, 150, 70)]), ('Condensation', 'High up the vapour cools and turns into tiny drops that form clouds.', [(640, 150, 170, 70)]), ('Precipitation', 'Water falls as rain, snow or hail.', [(395, 440, 160, 70)]),
 ('Surface run-off', 'Water flows over the land into rivers and back to the sea.', [(330, 640, 170, 70)]), ('Ground water', 'Some water soaks into the ground and is stored in rocks.', [(470, 845, 160, 70)]), ('Sea', 'Holds about 97% of the water on Earth.', [(150, 700, 110, 70)]), ('Sun', 'Gives the energy that drives the cycle.', [(55, 35, 80, 70)])])
d('earth', 'Inside the Earth', 'A slice of the Earth from the surface to the centre.', ['USGS, Srimadhav', PD, W + 'Earth_cutaway_schematic-en.svg'], [
 ('Continental crust', 'The thicker crust under the land, about 35 km on average.', ['continental crust']), ('Oceanic crust', 'The thinner crust under the oceans, about 5 to 10 km.', ['oceanic crust']), ('Upper mantle', 'The top part of the mantle.', ['upper mantle']), ('Asthenosphere', 'A soft, slowly flowing layer. The plates move on it.', ['asthenosphere']),
 ('Lithosphere', 'The crust and the stiff top of the mantle. It is broken into plates.', ['lithosphere']), ('Mantle', 'The thickest layer, down to 2,900 km.', ['mantle']), ('Outer core', 'Liquid iron and nickel. Its movement makes the magnetic field.', ['outer core (liquid)']), ('Inner core', 'Solid iron and nickel, the hottest part.', ["'inner core (solid)"])])

boxes = {}
for line in open(ocr):
    if line.startswith('## '): cur = boxes.setdefault(line.split()[1][:-4], [])
    elif line.strip(): t, *b = line.rstrip('\n').split('\t'); cur.append((t, [int(v) for v in b]))
for id, x in D.items():
    im = Image.open(f'{src}/{id}.png').convert('RGB'); w, h = im.size; side = int(w * x['pad'])
    if side: im = ImageOps.expand(im, (side, 0, side, 0), 'white')
    def box(words):
        B = []
        for word in words:
            if isinstance(word, tuple): B.append(word); continue
            name, _, k = word.partition('#'); hit = [b for t, b in boxes[id] if t == name]
            if len(hit) < int(k or 1): raise SystemExit(f'{id}: no label {word!r}')
            B.append(hit[int(k or 1) - 1])
        x0, y0 = min(b[0] for b in B), min(b[1] for b in B); x1, y1 = max(b[0] + b[2] for b in B), max(b[1] + b[3] for b in B)
        return [round(x0 * w / 1000 + side), round(y0 * h / 1000), round((x1 - x0) * w / 1000), round((y1 - y0) * h / 1000), len(B)]
    items = [dict(n=n, t=t, b=box(words)) for n, t, words in x['items']]
    cover = [dict(n=n, b=box([b])) for b, n in x['cover']]
    im.save(f'{out}/{id}.jpg', quality=86, optimize=True, progressive=True)
    json.dump(dict(title=x['title'], say=x['say'], credit=x['credit'], w=im.size[0], h=im.size[1], items=items, cover=cover), open(f'{out}/{id}.json', 'w'), ensure_ascii=False)
    print(id, len(items), os.path.getsize(f'{out}/{id}.jpg') // 1024, 'KB')
