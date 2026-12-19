"""Puts the published Blockly Games packages into dist/blocks/<language>/, ready to run inside a lesson's locked-down frame.
usage: prepare_blockly.py <folder with en/ hi/ ... unpacked>   Packages: github.com/blockly-games/blockly-games, branch "offline"."""
import pathlib,shutil,sys
SRC=pathlib.Path(sys.argv[1]); OUT=pathlib.Path(__file__).resolve().parent.parent/'dist/blocks'
GAMES='puzzle maze bird turtle movie music pond-tutor pond-duck'.split()
HOST='https://d1om4dxj9e7kkd.cloudfront.net http://localhost:*'
# The frame has no storage, so solved levels live in window.name, which stays while the frame moves from level to level.
KEEP='''<script>(function(){var box={};try{box=JSON.parse(window.name)||{}}catch(e){}
function store(k){return new Proxy({},{get:function(t,p){return (box[k]||{})[p]},set:function(t,p,v){(box[k]=box[k]||{})[p]=String(v);window.name=JSON.stringify(box);
var m=k==='l'&&/^(.*?)(\\d+)$/.exec(p);if(m)parent.postMessage({type:'solved',level:+m[2]},'*');return true},deleteProperty:function(t,p){delete (box[k]||{})[p];window.name=JSON.stringify(box);return true}})}
Object.defineProperty(window,'localStorage',{value:store('l')});Object.defineProperty(window,'sessionStorage',{value:store('s')});
var l=/[?&]level=(\\d+)/.exec(location.search);parent.postMessage({type:'level',level:l?+l[1]:1},'*')})()</script>'''
CSP=f'''<meta http-equiv="Content-Security-Policy" content="default-src 'self' {HOST} data: blob: 'unsafe-inline' 'unsafe-eval'">'''
# Music would fetch its notes, which the frame blocks; without AudioContext it plays them as ordinary sound files.
PLAIN_SOUND='<script>window.AudioContext=window.webkitAudioContext=undefined</script>'
for lang in sorted(p.name for p in SRC.iterdir() if p.is_dir()):
    top=SRC/lang/'blockly-games'/lang; to=OUT/lang
    shutil.rmtree(to,ignore_errors=True); shutil.copytree(top,to)
    for page in to.glob('*.html'):
        if page.stem not in GAMES: page.unlink(); continue
        html=page.read_text().replace('<script src="/common/storage.js"></script>','')
        assert html.count('<head>')==1,page
        html=html.replace('<head>','<head>'+CSP+KEEP+(PLAIN_SOUND if page.stem=='music' else ''))
        page.write_text(html)
    # "Finish" and the title both lead to the list of games, which a lesson does not have.
    (to/'index.html').write_text("<!doctype html><script>parent.postMessage({type:'end'},'*')</script>")
    shutil.rmtree(to/'index',ignore_errors=True)
    print(lang,len(list(to.glob('*.html')))-1,'games')
