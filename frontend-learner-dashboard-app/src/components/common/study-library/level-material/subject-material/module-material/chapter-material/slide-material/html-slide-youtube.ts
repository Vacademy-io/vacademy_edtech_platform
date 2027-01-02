import { appendYouTubeEmbedOrigin } from "@/utils/youtube-embed";

/**
 * YouTube inside creative HTML slides.
 *
 * The slide runs in a sandbox WITHOUT allow-same-origin (it must not reach the learner's
 * session), and a sandbox is inherited by every frame inside it. A YouTube player in
 * there gets an opaque origin, no storage and no cookies, and stays black. Loosening the
 * sandbox is not an option, so the player is moved out of it instead:
 *
 *   1. In the slide, each YouTube `<iframe>` keeps its element (so the page's own CSS
 *      still sizes it) but shows a thumbnail with a play button instead of the player.
 *   2. A click sends the video id up through the slide to the app.
 *   3. The app plays it in its own, unsandboxed player.
 */

/** Message the slide sends to the app when the learner presses play. */
export const YOUTUBE_PLAY_MSG = "vacademy:youtube";

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;

/** Script injected into the slide document. Plain ES5: it runs in whatever the lesson ships. */
export const YOUTUBE_FRAME_SCRIPT = `<script>(function(){
  var RE=/^(?:https?:)?\\/\\/(?:www\\.|m\\.)?(?:youtube\\.com|youtube-nocookie\\.com)\\/embed\\/([A-Za-z0-9_-]{11})/i;
  function startOf(src){var m=/[?&](?:start|t)=(\\d+)/.exec(src);return m?parseInt(m[1],10):0;}
  function card(id,start){
    return '<!DOCTYPE html><html><head><style>'
      +'html,body{margin:0;height:100%;background:#000;overflow:hidden}'
      +'button{display:block;width:100%;height:100%;border:0;padding:0;cursor:pointer;position:relative;'
      +'background:#000 url(https://i.ytimg.com/vi/'+id+'/hqdefault.jpg) center/cover no-repeat}'
      +'i{position:absolute;left:50%;top:50%;width:68px;height:48px;margin:-24px 0 0 -34px;background:#f00;border-radius:12px}'
      +'i:after{content:"";position:absolute;left:27px;top:14px;border-style:solid;border-width:10px 0 10px 18px;'
      +'border-color:transparent transparent transparent #fff}'
      +'</style></head><body><button type="button" aria-label="Play video"><i></i></button><script>'
      +'document.querySelector("button").onclick=function(){parent.postMessage({type:"vac-yt-play",id:"'+id+'",start:'+start+'},"*")};'
      +'<\\/script></body></html>';
  }
  function swap(f){
    if(!f||f.tagName!=='IFRAME'||f.getAttribute('data-vac-yt'))return;
    var src=f.getAttribute('src')||'';var m=RE.exec(src);if(!m)return;
    f.setAttribute('data-vac-yt',m[1]);
    f.removeAttribute('src');
    f.srcdoc=card(m[1],startOf(src));
  }
  function scan(root){
    if(!root||!root.querySelectorAll)return;
    if(root.tagName==='IFRAME')swap(root);
    var l=root.querySelectorAll('iframe');for(var i=0;i<l.length;i++)swap(l[i]);
  }
  scan(document);
  try{new MutationObserver(function(ms){
    for(var i=0;i<ms.length;i++){var m=ms[i];
      if(m.type==='attributes')swap(m.target);
      else for(var j=0;j<m.addedNodes.length;j++)scan(m.addedNodes[j]);
    }
  }).observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['src']});}catch(e){}
  window.addEventListener('message',function(e){
    var d=e.data;if(!d||d.type!=='vac-yt-play')return;
    var l=document.querySelectorAll('iframe[data-vac-yt]');
    for(var i=0;i<l.length;i++){
      if(l[i].contentWindow===e.source&&l[i].getAttribute('data-vac-yt')===d.id){
        parent.postMessage({type:'${YOUTUBE_PLAY_MSG}',id:d.id,start:d.start|0},'*');return;
      }
    }
  });
})();</script>`;

export interface YouTubePlay {
  id: string;
  start: number;
}

/** The video to play from a slide message, or null when the message is not a valid play request. */
export function parseYouTubePlay(data: unknown): YouTubePlay | null {
  if (!data || typeof data !== "object") return null;
  const { type, id, start } = data as { type?: unknown; id?: unknown; start?: unknown };
  if (type !== YOUTUBE_PLAY_MSG || typeof id !== "string" || !VIDEO_ID.test(id)) return null;
  const seconds = typeof start === "number" && Number.isFinite(start) && start > 0 ? Math.floor(start) : 0;
  return { id, start: seconds };
}

/** Player URL for the app's own (unsandboxed) frame, with the origin fixes the native apps need. */
export function youtubePlayerSrc({ id, start }: YouTubePlay): string {
  const startParam = start > 0 ? `&start=${start}` : "";
  return appendYouTubeEmbedOrigin(
    `https://www.youtube.com/embed/${id}?autoplay=1&rel=0&playsinline=1${startParam}`,
  );
}
