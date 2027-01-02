"""Makes the pictures under a folder lighter without changing their names: at most 1000 px wide, fewer colours. usage: shrink_pictures.py <folder>"""
import pathlib,sys,os,io
from concurrent.futures import ProcessPoolExecutor
from PIL import Image,ImageSequence
W=1000
def one(p):
    old=p.stat().st_size
    if old<40_000: return old,old
    try:
        im=Image.open(p); b=io.BytesIO()
        if p.suffix=='.png' and not getattr(im,'is_animated',False):
            im=im.convert('RGBA')
            if im.width>W: im=im.resize((W,round(im.height*W/im.width)),Image.LANCZOS)
            im.quantize(256,method=Image.Quantize.FASTOCTREE,dither=Image.Dither.FLOYDSTEINBERG).save(b,'PNG',optimize=True)
        elif p.suffix=='.gif' and old>700_000:
            w=min(im.width,640); size=(w,round(im.height*w/im.width)); fr=[];du=[]; step=2 if im.n_frames>60 else 1
            for i,f in enumerate(ImageSequence.Iterator(im)):
                d=f.info.get('duration',100)
                if i%step: du[-1]+=d; continue
                g=f.convert('RGB').resize(size,Image.LANCZOS).quantize(96,dither=Image.Dither.NONE); g.info={}; fr.append(g); du.append(d)
            fr[0].save(b,'GIF',save_all=True,append_images=fr[1:],duration=du,loop=0,optimize=True,disposal=1)
        else: return old,old
        if b.tell()<old*.9: p.write_bytes(b.getvalue()); return old,b.tell()
    except Exception as e: print('kept',p,e)
    return old,old
if __name__=='__main__':
    fs=[p for p in pathlib.Path(sys.argv[1]).rglob('*') if p.suffix in('.png','.gif')]
    with ProcessPoolExecutor() as x: r=list(x.map(one,fs,chunksize=8))
    print(len(fs),'pictures',sum(a for a,_ in r)>>20,'MB ->',sum(b for _,b in r)>>20,'MB')
