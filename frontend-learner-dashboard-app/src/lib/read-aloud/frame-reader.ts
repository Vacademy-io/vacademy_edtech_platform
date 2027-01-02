import { createPageReader, type ReadSegment, type ViewportSpan } from "./page-reader";

/**
 * Reading a creative HTML slide, which lives in a sandboxed frame: the page
 * reader runs inside it and the app talks to it by message.
 */
const ASK = "vacademy:read";
const REPLY = "vacademy:read-reply";
const REPLY_TIMEOUT_MS = 4000;
const MAX_SEGMENTS = 5000;

/** Injected into the document. Does nothing until the app asks. */
export const FRAME_READER_SCRIPT = `<script>(function(){
  var make=${createPageReader.toString().replace(/<\/(script)/gi, "<\\/$1")};
  var reader=null;
  window.addEventListener('message',function(e){
    var d=e.data;if(e.source!==parent||!d||d.type!=='${ASK}')return;
    var out={type:'${REPLY}',id:d.id};
    try{
      if(!reader)reader=make(document,window);
      if(d.cmd==='collect')out.segments=reader.collect(document.body);
      else if(d.cmd==='show')out.span=reader.show(d.index);
      else reader.clear();
    }catch(x){}
    parent.postMessage(out,'*');
  });
})();</script>`;

interface FrameReply {
  segments?: unknown;
  span?: unknown;
}

let lastId = 0;

function ask(frame: HTMLIFrameElement, message: Record<string, unknown>): Promise<FrameReply> {
  return new Promise((resolve) => {
    const id = ++lastId;
    const done = (reply: FrameReply) => {
      window.clearTimeout(timer);
      window.removeEventListener("message", onMessage);
      resolve(reply);
    };
    const onMessage = (e: MessageEvent) => {
      if (e.source !== frame.contentWindow) return;
      const data = e.data as (FrameReply & { type?: string; id?: number }) | null;
      if (data?.type === REPLY && data.id === id) done(data);
    };
    const timer = window.setTimeout(() => done({}), REPLY_TIMEOUT_MS);
    window.addEventListener("message", onMessage);
    frame.contentWindow?.postMessage({ type: ASK, id, ...message }, "*");
  });
}

export async function collectFrame(frame: HTMLIFrameElement): Promise<ReadSegment[]> {
  const { segments } = await ask(frame, { cmd: "collect" });
  if (!Array.isArray(segments)) return [];
  return segments.slice(0, MAX_SEGMENTS).flatMap((s: unknown) => {
    const text = (s as ReadSegment | null)?.text;
    return typeof text === "string" && text ? [{ text: text.slice(0, 400) }] : [];
  });
}

/** Marks a sentence in the frame; its place comes back in the app's viewport. */
export async function showInFrame(frame: HTMLIFrameElement, index: number): Promise<ViewportSpan | null> {
  const { span } = await ask(frame, { cmd: "show", index });
  const s = span as ViewportSpan | null | undefined;
  if (typeof s?.top !== "number" || typeof s.bottom !== "number") return null;
  const top = frame.getBoundingClientRect().top;
  return { top: top + s.top, bottom: top + s.bottom };
}

export const clearFrame = (frame: HTMLIFrameElement) =>
  frame.contentWindow?.postMessage({ type: ASK, id: ++lastId, cmd: "clear" }, "*");
