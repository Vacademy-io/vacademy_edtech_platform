"""Renders chosen raw diagrams to pictures 1700 px on the long side (words included)."""
import base64,sys
from playwright.sync_api import sync_playwright
D='raw/diagrams'
F=dict(flower='Mature_flower_diagram',neuron='Complete_neuron_cell_diagram_en',digestion='Digestive_system_diagram_en',breathing='Respiratory_system_complete_en',plant_cell='Plant_cell_structure_en',animal_cell='Animal_cell_structure_en',bacteria='Prokaryote_cell_diagram',seed='Dycotyledon_seed_diagram_en',chloroplast='Chloroplast_diagram',mitochondrion='Animal_mitochondrion_diagram_en',nephron='Nephron',eye='Schematic_diagram_of_the_human_eye_en',leaf='Leaf_anatomy',ear='Anatomy_of_the_Human_Ear_en',heart='Heart_diagram_en',amoeba='Amoeba_PSF_',tooth='Tooth_Section',synapse='Synapse_diag1',stomata='Opening_and_Closing_of_Stoma',skin='Skin',water_cycle='Water_Cycle_blank',atmosphere='Atmosphere_layers_en',volcano='Stratovolcano_cross_section',earth='Earth_cutaway_schematic_english')
with sync_playwright() as p:
    b=p.chromium.launch(channel='chromium')
    for n,f in F.items():
        u='data:image/svg+xml;base64,'+base64.b64encode(open(f'{D}/{f}.svg','rb').read()).decode()
        g=b.new_page(viewport={'width':1700,'height':1700}); g.set_content(f'<body style="margin:0;background:#fff"><img src="{u}">'); g.wait_for_timeout(300)
        w,h=g.evaluate('()=>{const i=document.images[0];return [i.naturalWidth||i.width,i.naturalHeight||i.height]}'); k=1700/max(w,h)
        g.evaluate(f'()=>{{const i=document.images[0];i.style.width="{w*k}px";i.style.height="{h*k}px";i.style.display="block"}}'); g.wait_for_timeout(300)
        g.screenshot(path=f'work/label/{n}.png',clip=dict(x=0,y=0,width=int(w*k),height=int(h*k))); g.close()
    b.close()
