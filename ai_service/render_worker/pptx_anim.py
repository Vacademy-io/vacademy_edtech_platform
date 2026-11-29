#!/usr/bin/env python3
"""
pptx-animated-html — convert a .pptx into "build-step" images + a manifest the
DeckPlayer consumes. Each entrance/fade animation becomes a snapshot; the player
cross-fades between snapshots to replay the animation.

Pipeline:
  1. Unzip the .pptx (it's a ZIP of XML).
  2. Read each slide's <p:timing> tree for ENTRANCE animations grouped by click
     (presetClass="entr" only — emphasis/exit are ignored so always-visible
     shapes don't wrongly disappear; shapes revealed together on a single click
     stay in one group, so one click isn't split into several cross-fades).
  3. For a slide with G click-groups, emit G+1 "step" slides, each a copy of the
     slide XML with the not-yet-revealed shapes (and the <p:timing> tree) removed.
  4. Stitch every step slide into one flattened .pptx.
  5. Render that ONCE via LibreOffice -> PDF, then rasterize per page with
     PyMuPDF (fitz) at the requested DPI.
  6. Write manifest.json grouping the images back into original slides.

This is the render_worker-adapted version of the standalone convert.py:
  - rasterizes with PyMuPDF instead of poppler's pdftoppm (already a worker dep),
  - isolates each LibreOffice run with a per-call UserInstallation profile so
    concurrent jobs don't collide,
  - captures soffice stderr and verifies the PDF was produced,
  - adds convert_deck_to_s3() which downloads the source + uploads the artifacts
    via the worker's shared S3Helper.

System requirements (image): libreoffice (headless) — provides `soffice`.
Python requirements: lxml, pymupdf.

Fidelity / limitations:
  - ENTRANCE animations (appear / fade in) are reproduced as cross-fades.
  - MOTION PATHS collapse to a fade (a moving element can't be two stills).
  - EXIT animations are not modelled (the pipeline only reveals, never hides).
  - Per-paragraph text builds collapse into one fade of the whole text box.
  - Group shapes (<p:grpSp>) are not individually revealed.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import tempfile
import uuid
import zipfile
from pathlib import Path

import fitz  # PyMuPDF — already a render_worker dependency
from lxml import etree

NS = {
    "a": "http://schemas.openxmlformats.org/drawingml/2006/main",
    "p": "http://schemas.openxmlformats.org/presentationml/2006/main",
    "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
}
P = NS["p"]
R = NS["r"]
CT = "http://schemas.openxmlformats.org/package/2006/content-types"
REL = "http://schemas.openxmlformats.org/package/2006/relationships"
SLIDE_CT = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"

# LibreOffice convert can hang on a malformed deck; cap it.
_SOFFICE_TIMEOUT_S = int(os.environ.get("PPTX_ANIM_SOFFICE_TIMEOUT_S", "600"))


def _read(path: str) -> bytes:
    with open(path, "rb") as f:
        return f.read()


def _write(path: str, data: bytes) -> None:
    with open(path, "wb") as f:
        f.write(data)


def _slide_paths(unzipped):
    """Slides a learner should see, in slideshow order.

    Follows presentation.xml's sldIdLst (the real deck order — slide file numbers
    need not match it, and orphan slide parts may exist) and drops hidden slides
    (<p:sld show="0">). LibreOffice leaves hidden slides out of the PDF, so keeping
    them in the plan made page and plan counts disagree and the whole conversion
    fail (e.g. 66 planned steps vs 56 pages for a deck with 10 hidden slides).
    Every caller uses this one list, so plan/steps/GIF indices stay aligned.
    """
    root = Path(unzipped) / "ppt"
    try:
        rels = {
            r.get("Id"): r.get("Target")
            for r in etree.parse(str(root / "_rels" / "presentation.xml.rels")).getroot()
        }
        lst = etree.parse(str(root / "presentation.xml")).getroot().find("p:sldIdLst", NS)
        ordered = []
        for s in (lst if lst is not None else []):
            target = rels.get(s.get(f"{{{R}}}id"), "")
            path = os.path.normpath(str(root / target.lstrip("/")))
            if target.startswith("/"):
                path = os.path.normpath(str(Path(unzipped) / target.lstrip("/")))
            if os.path.exists(path):
                ordered.append(path)
    except (OSError, etree.XMLSyntaxError):
        ordered = []
    if not ordered:
        # Fallback: numeric filename sort (slide2 before slide10).
        slides_dir = root / "slides"
        ordered = sorted(
            (str(p) for p in slides_dir.glob("slide*.xml")),
            key=lambda p: int("".join(c for c in Path(p).stem[5:] if c.isdigit()) or "0"),
        )

    visible = [p for p in ordered if etree.parse(p).getroot().get("show") not in ("0", "false")]
    return visible or ordered  # an all-hidden deck still renders something


def _shape_id(shape):
    nv = shape.find(".//p:cNvPr", NS)
    return nv.get("id") if nv is not None else None


# ---------------------------------------------------------------------------
# Animation model
#
# A "target" is either a whole shape (spid, None) or one paragraph of a shape's
# text (spid, n). A slide "state" is the frozenset of targets that are HIDDEN.
# Every effect that changes the state becomes its own rendered page, so the
# pixel difference between two consecutive pages is exactly that effect's
# element — which is cut out (transparent PNG + rect) for the player to animate.
# ---------------------------------------------------------------------------

# presetSubtype direction bits: 1 top, 2 right, 4 bottom, 8 left
_DIR_BITS = ((8, "left"), (2, "right"), (1, "top"), (4, "bottom"))
_FILTER_DIR = {"left": "left", "right": "right", "up": "top", "down": "bottom"}
_SPEED_MS = {"slow": 1000, "med": 750, "fast": 500}


def _num(v, default=0):
    try:
        return int(float(v))
    except (TypeError, ValueError):
        return default


def _dir_from_subtype(sub, default="bottom"):
    s = _num(sub, 0)
    for bit, name in _DIR_BITS:
        if s & bit:
            return name
    return default


def _local(el):
    return etree.QName(el).localname


def _classify(effect_ctn):
    """Map one effect's <p:cTn presetClass=...> to {kind, dir} for the player."""
    preset = _num(effect_ctn.get("presetID"), 0)
    sub = effect_ctn.get("presetSubtype")
    attrs, filters, has_scale = set(), [], False
    for el in effect_ctn.iter():
        name = _local(el) if isinstance(el.tag, str) else ""
        if name == "attrName" and el.text:
            attrs.add(el.text.strip())
        elif name == "animEffect" and el.get("filter"):
            filters.append(el.get("filter").strip())
        elif name == "animScale":
            has_scale = True

    if preset == 2 or ({"ppt_x", "ppt_y"} & attrs and not filters):
        return {"kind": "fly", "dir": _dir_from_subtype(sub)}
    if "ppt_y" in attrs and filters:  # Float In / Rise Up / Ascend: small slide + fade
        return {"kind": "float", "dir": "bottom" if preset != 47 else "top"}
    if has_scale or {"ppt_w", "ppt_h"} & attrs:
        return {"kind": "zoom", "dir": None}
    for f in filters:
        base, _, arg = f.partition("(")
        arg = arg.rstrip(")")
        if base == "wipe":
            d = _dir_from_subtype(sub, "") or _FILTER_DIR.get(arg, "left")
            return {"kind": "wipe", "dir": d}
        if base == "barn":  # Split
            return {"kind": "split", "dir": arg or "outVertical"}
        if base in ("circle", "box", "diamond", "plus"):
            return {"kind": base, "dir": arg or "out"}
        if base in ("fade", "dissolve"):
            return {"kind": "fade", "dir": None}
        return {"kind": "fade", "dir": None}  # blinds, checkerboard, wheel, … → fade
    return {"kind": "appear", "dir": None}


def _effect_duration(effect_ctn):
    """Longest behaviour (delay + dur) inside one effect, in ms."""
    best = 0
    for c in effect_ctn.iter(f"{{{P}}}cTn"):
        if c is effect_ctn:
            continue
        dur = _num(c.get("dur"), 0) if c.get("dur") not in (None, "indefinite") else 0
        delay = 0
        cl = c.find("./p:stCondLst", NS)
        if cl is not None:
            delay = max([_num(x.get("delay"), 0) for x in cl.findall("./p:cond", NS)] or [0])
        if dur > 1:
            best = max(best, delay + dur)
    return best  # 0 → instant (Appear)


def _targets(effect_ctn):
    """Targets an effect acts on: [(spid, (st, end) | None)]."""
    out = []
    for tgt in effect_ctn.iter(f"{{{P}}}spTgt"):
        sid = tgt.get("spid")
        if not sid:
            continue
        prg = tgt.find("./p:txEl/p:pRg", NS)
        rng = (_num(prg.get("st")), _num(prg.get("end"))) if prg is not None else None
        if (sid, rng) not in out:
            out.append((sid, rng))
    return out


def _keys(target):
    sid, rng = target
    if rng is None:
        return [(sid, None)]
    return [(sid, n) for n in range(rng[0], rng[1] + 1)]


def _parse_timeline(slide_root):
    """Main-sequence click groups: [{"auto": bool, "effects": [effect, ...]}].

    effect = {cls: entr|exit|emph, targets, kind, dir, dur, delay}; delay is
    relative to the start of its click group (with/after-previous offsets summed).
    Interactive (triggered) sequences are ignored — they don't fit a linear show.
    """
    timing = slide_root.find(".//p:timing", NS)
    if timing is None:
        return []
    main = None
    for ctn in timing.iter(f"{{{P}}}cTn"):
        if ctn.get("nodeType") == "mainSeq":
            main = ctn
            break
    if main is None:
        return []
    lst = main.find("./p:childTnLst", NS)
    if lst is None:
        return []

    def cond_delay(ctn):
        cl = ctn.find("./p:stCondLst", NS)
        if cl is None:
            return 0, False
        click = any(c.get("delay") == "indefinite" for c in cl.findall("./p:cond", NS))
        d = max([_num(c.get("delay"), 0) for c in cl.findall("./p:cond", NS)
                 if c.get("delay") not in (None, "indefinite")] or [0])
        return d, click

    groups = []
    for par in lst.findall("./p:par", NS):
        gctn = par.find("./p:cTn", NS)
        if gctn is None:
            continue
        _, click = cond_delay(gctn)
        effects = []

        def walk(ctn, offset):
            for child in ctn.findall("./p:childTnLst/*", NS):
                c = child.find("./p:cTn", NS)
                if c is None:
                    continue
                d, _ = cond_delay(c)
                if c.get("presetClass"):
                    cls = c.get("presetClass")
                    if cls not in ("entr", "exit", "emph"):
                        continue
                    eff = {"cls": cls, "targets": _targets(c), "delay": offset + d,
                           "dur": _effect_duration(c)}
                    eff.update(_classify(c))
                    if eff["targets"]:
                        effects.append(eff)
                else:
                    walk(c, offset + d)

        walk(gctn, 0)
        if effects:
            groups.append({"auto": not click, "effects": effects})
    return groups


def _slide_steps(slide_root):
    """Build the per-slide plan.

    Returns (states, steps):
      states: [frozenset hidden-targets] — one rendered page each; states[0] is
              the slide before any animation.
      steps:  click steps; steps[0] is the resting state on arrival. Each step =
              {"state": page index the step rests on, "from": page index it
              animates from, "effects": [{..., "before": i, "after": j}]}.
    Effects that don't change what's visible (emphasis, a re-entrance) are dropped.
    """
    groups = _parse_timeline(slide_root)
    hidden = set()
    seen = set()
    for g in groups:
        for e in g["effects"]:
            for t in e["targets"]:
                for k in _keys(t):
                    if k in seen:
                        continue
                    seen.add(k)
                    if e["cls"] == "entr":
                        hidden.add(k)
    states = [frozenset(hidden)]
    steps = [{"state": 0, "from": 0, "effects": []}]

    for gi, g in enumerate(groups):
        if g["auto"] and gi > 0:
            step = steps[-1]  # "after previous" chained onto the last click
            offset = max([x["delay"] + x["dur"] for x in step["effects"]] or [0])
        elif g["auto"]:
            step = steps[0]
            offset = 0
        else:
            step = {"state": len(states) - 1, "from": len(states) - 1, "effects": []}
            steps.append(step)
            offset = 0
        for e in sorted(g["effects"], key=lambda x: x["delay"]):
            if e["cls"] == "emph":
                continue
            cur = set(states[-1])
            for t in e["targets"]:
                for k in _keys(t):
                    (cur.discard if e["cls"] == "entr" else cur.add)(k)
            if frozenset(cur) == states[-1]:
                continue
            states.append(frozenset(cur))
            step["effects"].append({
                "kind": e["kind"], "dir": e["dir"], "exit": e["cls"] == "exit",
                "dur": e["dur"], "delay": e["delay"] + offset,
                "before": len(states) - 2, "after": len(states) - 1,
            })
        step["state"] = len(states) - 1

    # A click that changed nothing visible is not a step the learner must click through.
    steps = [steps[0]] + [s for s in steps[1:] if s["effects"]]
    return states, steps


def _hide_text(p_el):
    """Make one <a:p> invisible without changing layout (transparent glyphs+bullet)."""
    A = NS["a"]
    fill_tags = {f"{{{A}}}{t}" for t in ("noFill", "solidFill", "gradFill", "blipFill",
                                          "pattFill", "grpFill")}

    def transparent_fill():
        sf = etree.Element(f"{{{A}}}solidFill")
        clr = etree.SubElement(sf, f"{{{A}}}srgbClr", val="FFFFFF")
        etree.SubElement(clr, f"{{{A}}}alpha", val="0")
        return sf

    for run in p_el.findall("./a:r", NS) + p_el.findall("./a:fld", NS):
        if run.find("./a:rPr", NS) is None:
            run.insert(0, etree.Element(f"{{{A}}}rPr"))
    # Every run property in the paragraph — including the ones nested inside inline
    # equations (a14:m → m:r → a:rPr), which aren't plain <a:r> runs.
    for rpr in p_el.iter(f"{{{A}}}rPr"):
        for c in list(rpr):
            if c.tag in fill_tags or c.tag in (f"{{{A}}}effectLst", f"{{{A}}}highlight",
                                               f"{{{A}}}effectDag"):
                rpr.remove(c)
        ln = rpr.find("./a:ln", NS)
        if ln is not None:
            for c in list(ln):
                if c.tag in fill_tags:
                    ln.remove(c)
            ln.insert(0, etree.Element(f"{{{A}}}noFill"))
        # fill goes right after <a:ln> (or first) per the CT_TextCharacterProperties order
        rpr.insert(1 if ln is not None else 0, transparent_fill())
        u = rpr.find("./a:uFill", NS)
        if u is not None:
            rpr.remove(u)
    # Bullets / auto-numbers ignore colour transparency in LibreOffice, so drop the
    # bullet instead. With no bullet and indent 0 every line starts at marL — the
    # same place the text of a hanging-bullet paragraph starts — so wrapping, and
    # therefore the position of every following paragraph, is unchanged.
    ppr = p_el.find("./a:pPr", NS)
    if ppr is None:
        ppr = etree.Element(f"{{{A}}}pPr")
        p_el.insert(0, ppr)
    if ppr.find("./a:buNone", NS) is not None:
        return  # no bullet to hide
    for c in list(ppr):
        if _local(c) in ("buAutoNum", "buChar", "buBlip"):
            ppr.remove(c)
    pos = 0
    for i, c in enumerate(ppr):
        if _local(c) in ("lnSpc", "spcBef", "spcAft", "buClrTx", "buClr", "buSzTx",
                         "buSzPct", "buSzPts", "buFontTx", "buFont"):
            pos = i + 1
    ppr.insert(pos, etree.Element(f"{{{A}}}buNone"))
    ppr.set("indent", "0")


MC_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006"
_band_cache = {}


def _paragraph_rows(img_path, n):
    """Row ranges [(top, bottom)] of the n text paragraphs in a picture of a text box.

    PowerPoint stores text boxes that contain equations twice: real text + Office
    Math (mc:Choice, which LibreOffice can't draw — the equations vanish) and a
    picture of the whole box (mc:Fallback, what LibreOffice renders). To build such
    a box paragraph by paragraph we split the picture into paragraphs: a text line
    whose ink starts at the left edge (the bullet / first-line column) opens a new
    paragraph; wrapped lines and centred display equations don't. When that finds
    too many starts (an un-bulleted paragraph that wraps), the n-1 with the biggest
    gap above them win — paragraph spacing is larger than line spacing.
    Returns None when the picture can't be split into exactly n paragraphs.
    """
    key = (img_path, n)
    if key in _band_cache:
        return _band_cache[key]
    import numpy as np
    from PIL import Image

    rows_out = None
    try:
        a = np.asarray(Image.open(img_path).convert("RGBA")).astype(np.int16)
        alpha = a[..., 3]
        if (alpha < 250).mean() > 0.3:
            ink = alpha > 40
        else:
            ink = np.abs(a[..., :3] - a[0, 0, :3]).max(axis=2) > 40
        H, W = ink.shape
        has = ink.any(axis=1)
        bands, y = [], 0
        while y < H:
            if has[y]:
                y0 = y
                while y < H and has[y]:
                    y += 1
                bands.append((y0, y))
            y += 1
        if bands and n > 0:
            lefts = [int(np.nonzero(ink[y0:y1].any(axis=0))[0].min()) for y0, y1 in bands]
            lo, tol = min(lefts), max(4, int(0.02 * W))
            cands = [i for i, l in enumerate(lefts) if l - lo <= tol]
            if cands and cands[0] != 0:
                cands = [0] + cands
            if len(cands) > n:
                gap = {i: bands[i][0] - bands[i - 1][1] for i in cands if i > 0}
                keep = sorted(sorted(gap, key=lambda i: -gap[i])[: n - 1])
                cands = [0] + keep
            if len(cands) == n:
                tops = [bands[i][0] for i in cands]
                rows_out = []
                for k, t in enumerate(tops):
                    start = 0 if k == 0 else max(0, t - 3)
                    end = H if k == n - 1 else max(start, tops[k + 1] - 3)
                    rows_out.append((start, end))
    except Exception:  # noqa: BLE001
        rows_out = None
    _band_cache[key] = rows_out
    return rows_out


def _picture_text(root, slide_path, hidden, flat_dir, num):
    """Hide paragraphs of picture-fallback text boxes (see _paragraph_rows).

    Writes a per-state copy of the picture with the hidden paragraphs' rows made
    transparent and points the Fallback shape at it. Returns relationship XML
    snippets to add to this flattened slide's rels.
    """
    paras = {}
    for sid, n in hidden:
        if n is not None:
            paras.setdefault(sid, set()).add(n)
    if not paras:
        return []
    rels = _slide_rels(slide_path)
    extra = []
    for fb in root.iter(f"{{{MC_NS}}}Fallback"):
        for sp in fb.iter(f"{{{P}}}sp"):
            sid = _shape_id(sp)
            blip = sp.find("./p:spPr/a:blipFill/a:blip", NS)
            if sid not in paras or blip is None:
                continue
            target = rels.get(blip.get(f"{{{R}}}embed") or "")
            if not target:
                continue
            img = os.path.normpath(os.path.join(os.path.dirname(slide_path), target))
            # paragraph list comes from the real-text twin (same id, in mc:Choice)
            twin = None
            alt = fb.getparent()
            for c in alt.iter(f"{{{P}}}sp"):
                if c is not sp and _shape_id(c) == sid and c.find("./p:txBody", NS) is not None:
                    twin = c
                    break
            if twin is None or not os.path.exists(img):
                continue
            all_p = twin.findall("./p:txBody/a:p", NS)
            # empty paragraphs draw nothing, so they have no rows in the picture
            nonempty = [i for i, p_el in enumerate(all_p)
                        if "".join(t.text or "" for t in p_el.iter()
                                   if _local(t) == "t" and isinstance(t.tag, str)).strip()]
            rows = _paragraph_rows(img, len(nonempty))
            from PIL import Image

            im = Image.open(img).convert("RGBA")
            px = im.load()
            if rows is None:
                # Can't split it: show the whole box from its first paragraph's click.
                if all(i in paras[sid] for i in nonempty):
                    im = Image.new("RGBA", im.size, (0, 0, 0, 0))
            else:
                import numpy as np

                arr = np.array(im)
                for k, i in enumerate(nonempty):
                    if i in paras[sid]:
                        t0, t1 = rows[k]
                        arr[t0:t1, :, 3] = 0
                im = Image.fromarray(arr, "RGBA")
            name = f"anim_s{num}_{sid}.png"
            im.save(os.path.join(flat_dir, "ppt", "media", name))
            rid = f"rIdAnim{sid}"
            blip.set(f"{{{R}}}embed", rid)
            extra.append(
                f'<Relationship Id="{rid}" '
                f'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" '
                f'Target="../media/{name}"/>'
            )
    return extra


def _use_math_fallback(root):
    """Swap every Office Math block (mc:AlternateContent whose Choice requires a14)
    for PowerPoint's own Fallback — plain Unicode text or a picture of the box.

    LibreOffice can't draw Office Math, and which branch it picks depends on its
    version: 7.4 (prod, Debian bookworm) takes the Choice and silently DROPS every
    equation ("…with . The pressure…", empty answer options); newer builds take
    the Fallback. Resolving it here makes the render independent of the version.
    """
    for alt in list(root.iter(f"{{{MC_NS}}}AlternateContent")):
        choice = alt.find(f"{{{MC_NS}}}Choice")
        fallback = alt.find(f"{{{MC_NS}}}Fallback")
        if choice is None or fallback is None:
            continue
        if "a14" not in (choice.get("Requires") or "").split():
            continue
        parent = alt.getparent()
        if parent is None:
            continue
        i = parent.index(alt)
        for k, c in enumerate(list(fallback)):
            parent.insert(i + k, c)
        parent.remove(alt)


def _strip(slide_xml_bytes, hidden):
    """Slide XML in a given animation state: hidden shapes removed, hidden
    paragraphs made transparent, and <p:timing> dropped so LibreOffice renders
    the remaining content as plain visible content."""
    root = etree.fromstring(slide_xml_bytes)
    if hidden:
        whole = {sid for sid, n in hidden if n is None}
        paras = {}
        for sid, n in hidden:
            if n is not None:
                paras.setdefault(sid, set()).add(n)
        shapes = []
        for tag in ("sp", "pic", "graphicFrame", "grpSp", "cxnSp"):
            shapes += root.findall(f".//p:{tag}", NS)
        for shp in shapes:
            sid = _shape_id(shp)
            if sid in whole:
                if shp.getparent() is not None:
                    shp.getparent().remove(shp)
            elif sid in paras:
                body = shp.find("./p:txBody", NS)
                if body is None:
                    continue
                for n, p_el in enumerate(body.findall("./a:p", NS)):
                    if n in paras[sid]:
                        _hide_text(p_el)
    for timing in root.findall(".//p:timing", NS):
        timing.getparent().remove(timing)
    for tr in root.findall("./p:transition", NS):
        root.remove(tr)
    return etree.tostring(root, xml_declaration=True, encoding="UTF-8", standalone=True)


def _transition(slide_root):
    """The slide's entry transition → {type, dir, dur} for the player (or None)."""
    MC = "http://schemas.openxmlformats.org/markup-compatibility/2006"
    tr = slide_root.find("./p:transition", NS)
    if tr is None:
        # newer transitions sit in mc:AlternateContent; the Fallback is plain p:transition
        for alt in slide_root.findall(f"./{{{MC}}}AlternateContent"):
            tr = alt.find(f"./{{{MC}}}Fallback/p:transition", NS)
            if tr is None:
                tr = alt.find(f".//p:transition", NS)
            if tr is not None:
                break
    if tr is None:
        return None
    dur = None
    for k, v in tr.attrib.items():
        if k.endswith("}dur") or k == "dur":
            dur = _num(v, 0) or None
    dur = dur or _SPEED_MS.get(tr.get("spd", "fast"), 500)
    kids = [c for c in tr if isinstance(c.tag, str) and _local(c) not in ("sndAc", "extLst")]
    if not kids:
        return None
    k = kids[0]
    kind = _local(k)
    dmap = {"l": "left", "r": "right", "u": "top", "d": "bottom"}
    d = dmap.get(k.get("dir", ""), None)
    if kind in ("fade", "dissolve"):
        return {"type": "fade", "dur": dur}
    if kind in ("push", "pull", "cover", "wipe"):
        # ECMA dir = direction the motion travels (push "l" → new slide enters from the right)
        return {"type": "cover" if kind == "pull" else kind, "dir": d or "left", "dur": dur}
    if kind in ("split", "circle", "zoom", "randomBar", "blinds", "checker", "strips",
                "wedge", "wheel", "diamond", "plus", "newsflash", "random"):
        return {"type": "fade", "dur": dur}
    return None  # cut


def _cutout(before_png, after_png, out_path, exit_=False, thresh=10, grow=2):
    """Diff two consecutive pages; save the changed pixels as a transparent PNG.

    Entrance → the element's pixels from the AFTER page; exit → from the BEFORE page.
    Returns the rect as slide fractions {x,y,w,h}, or None when nothing changed.
    For an exit the AFTER-page pixels (what is revealed underneath) are saved
    alongside as <out>_under.png so the player can uncover them as it animates out.
    """
    import numpy as np
    from PIL import Image

    a = np.asarray(Image.open(before_png).convert("RGB"), dtype=np.int16)
    b = np.asarray(Image.open(after_png).convert("RGB"), dtype=np.int16)
    if a.shape != b.shape:
        return None
    mask = np.abs(a - b).max(axis=2) > thresh
    if not mask.any():
        return None
    # grow the mask a little so anti-aliased glyph edges come along with the glyphs
    for _ in range(grow):
        m = mask.copy()
        m[1:, :] |= mask[:-1, :]
        m[:-1, :] |= mask[1:, :]
        m[:, 1:] |= mask[:, :-1]
        m[:, :-1] |= mask[:, 1:]
        mask = m
    ys, xs = np.nonzero(mask)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    H, W = mask.shape
    alpha = (mask[y0:y1, x0:x1] * 255).astype(np.uint8)

    def save(src, path):
        rgba = np.dstack([src[y0:y1, x0:x1].astype(np.uint8), alpha])
        Image.fromarray(rgba, "RGBA").save(path, optimize=True)

    save(a if exit_ else b, out_path)
    if exit_:
        save(b, out_path.replace(".png", "_under.png"))
    return {"x": x0 / W, "y": y0 / H, "w": (x1 - x0) / W, "h": (y1 - y0) / H}


def _slide_size(unzipped):
    """(cx, cy) of a slide in EMU, from ppt/presentation.xml. Defaults to 16:9."""
    try:
        pres = etree.parse(os.path.join(unzipped, "ppt", "presentation.xml")).getroot()
        sz = pres.find("p:sldSz", NS)
        if sz is not None:
            return int(sz.get("cx")), int(sz.get("cy"))
    except Exception:  # noqa: BLE001
        pass
    return 12192000, 6858000


def _slide_rels(slide_path):
    """rId -> Target map for one slide part."""
    rels_path = os.path.join(
        os.path.dirname(slide_path), "_rels", os.path.basename(slide_path) + ".rels"
    )
    if not os.path.exists(rels_path):
        return {}
    root = etree.parse(rels_path).getroot()
    return {r.get("Id"): r.get("Target") for r in root.findall(f"{{{REL}}}Relationship")}


def _is_animated_gif(path):
    try:
        from PIL import Image

        with Image.open(path) as im:
            return bool(getattr(im, "is_animated", False)) and getattr(im, "n_frames", 1) > 1
    except Exception:  # noqa: BLE001
        return False


def _gif_overlays(slide_path, sld_cx, sld_cy):
    """Animated-GIF pictures on a slide, as fractional-rect overlays.

    LibreOffice bakes a GIF's FIRST FRAME into the PDF (neither PDF nor PNG can
    animate), so the player re-overlays the real .gif on top of the snapshot at
    the same rect — the baked frame underneath doubles as the fallback.

    Only TOP-LEVEL <p:pic> with an explicit xfrm is handled; a picture nested in a
    group (or inheriting a placeholder's geometry) would need full transform
    composition, so those are left as the baked still rather than mis-positioned.
    """
    root = etree.parse(slide_path).getroot()
    tree = root.find(".//p:cSld/p:spTree", NS)
    if tree is None:
        return []
    rels = _slide_rels(slide_path)
    out = []
    for pic in tree.findall("p:pic", NS):  # direct children only
        blip = pic.find(".//a:blip", NS)
        if blip is None:
            continue
        target = rels.get(blip.get(f"{{{R}}}embed") or "")
        if not target or not target.lower().endswith(".gif"):
            continue
        media_path = os.path.normpath(
            os.path.join(os.path.dirname(slide_path), target.replace("\\", "/"))
        )
        if not os.path.exists(media_path) or not _is_animated_gif(media_path):
            continue
        xfrm = pic.find("p:spPr/a:xfrm", NS)
        if xfrm is None:
            continue
        off, ext = xfrm.find("a:off", NS), xfrm.find("a:ext", NS)
        if off is None or ext is None:
            continue
        sid = _shape_id(pic)
        if not sid:
            continue
        out.append({
            "id": sid,
            "media": media_path,
            "x": int(off.get("x")) / sld_cx,
            "y": int(off.get("y")) / sld_cy,
            "w": int(ext.get("cx")) / sld_cx,
            "h": int(ext.get("cy")) / sld_cy,
        })
    return out


def _build_plan(unzipped):
    """Return (plan, slides).

    plan:   [(orig_slide_index, hidden_state)] — one rendered page per entry.
    slides: per original slide {"first": first page index, "states": n,
            "steps": [...], "transition": ...} (see _slide_steps).
    """
    plan, slides = [], []
    for i, sp in enumerate(_slide_paths(unzipped)):
        root = etree.parse(sp).getroot()
        states, steps = _slide_steps(root)
        slides.append({"first": len(plan), "steps": steps, "transition": _transition(root)})
        for st in states:
            plan.append((i, st))
    return plan, slides


def _flatten(unzipped, plan, flat_dir, flat_pptx):
    """Write a flattened .pptx where every plan entry is its own slide."""
    if os.path.exists(flat_dir):
        shutil.rmtree(flat_dir)
    shutil.copytree(unzipped, flat_dir)

    slide_paths = _slide_paths(unzipped)
    orig_xml = [_read(p) for p in slide_paths]
    orig_rels = []
    for p in slide_paths:
        rp = f"{unzipped}/ppt/slides/_rels/{os.path.basename(p)}.rels"
        orig_rels.append(_read(rp) if os.path.exists(rp) else None)

    # clear existing slide parts in the copy
    for f in Path(f"{flat_dir}/ppt/slides").glob("slide*.xml"):
        f.unlink()
    rels_dir = Path(f"{flat_dir}/ppt/slides/_rels")
    if rels_dir.exists():
        for f in rels_dir.glob("*.rels"):
            f.unlink()

    ct_over, pres_rels, sld_ids = [], [], []
    for idx, (oi, remove) in enumerate(plan):
        num = idx + 1
        name = f"slide{num}.xml"
        slide_xml = _strip(orig_xml[oi], remove)
        sroot = etree.fromstring(slide_xml)
        extra_rels = []
        if any(n is not None for _, n in remove):
            # needs the Choice twin for the paragraph list, so before the swap below
            extra_rels = _picture_text(sroot, slide_paths[oi], remove, flat_dir, num)
        _use_math_fallback(sroot)
        slide_xml = etree.tostring(sroot, xml_declaration=True, encoding="UTF-8",
                                   standalone=True)
        _write(f"{flat_dir}/ppt/slides/{name}", slide_xml)
        rels_xml = orig_rels[oi]
        if extra_rels:
            if rels_xml is None:
                rels_xml = f'<Relationships xmlns="{REL}"></Relationships>'.encode()
            rr = etree.fromstring(rels_xml)
            for x in etree.fromstring(f'<r xmlns="{REL}">' + "".join(extra_rels) + "</r>"):
                rr.append(x)
            rels_xml = etree.tostring(rr, xml_declaration=True, encoding="UTF-8",
                                      standalone=True)
        if rels_xml is not None:
            rels_dir.mkdir(parents=True, exist_ok=True)
            _write(f"{flat_dir}/ppt/slides/_rels/{name}.rels", rels_xml)
        ct_over.append(
            f'<Override PartName="/ppt/slides/{name}" ContentType="{SLIDE_CT}"/>'
        )
        rid = f"rIdFlat{num}"
        pres_rels.append(
            f'<Relationship Id="{rid}" '
            f'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" '
            f'Target="slides/{name}"/>'
        )
        sld_ids.append((num, rid))

    # [Content_Types].xml — swap slide overrides
    ctp = f"{flat_dir}/[Content_Types].xml"
    ct = etree.parse(ctp)
    ctr = ct.getroot()
    for ov in ctr.findall(f"{{{CT}}}Override"):
        if ov.get("ContentType", "").endswith("presentationml.slide+xml"):
            ctr.remove(ov)
    frag = etree.fromstring(f'<r xmlns="{CT}">' + "".join(ct_over) + "</r>")
    for c in frag:
        ctr.append(c)
    # per-state pictures written by _picture_text are PNGs
    if not any(d.get("Extension", "").lower() == "png" for d in ctr.findall(f"{{{CT}}}Default")):
        png = etree.Element(f"{{{CT}}}Default", Extension="png", ContentType="image/png")
        ctr.insert(0, png)
    ct.write(ctp, xml_declaration=True, encoding="UTF-8", standalone=True)

    # presentation.xml.rels — swap slide relationships (keep master/theme/etc.)
    prp = f"{flat_dir}/ppt/_rels/presentation.xml.rels"
    pr = etree.parse(prp)
    prr = pr.getroot()
    for rel in prr.findall(f"{{{REL}}}Relationship"):
        if rel.get("Type", "").endswith("/slide"):
            prr.remove(rel)
    frag = etree.fromstring(f'<r xmlns="{REL}">' + "".join(pres_rels) + "</r>")
    for c in frag:
        prr.append(c)
    pr.write(prp, xml_declaration=True, encoding="UTF-8", standalone=True)

    # presentation.xml — rebuild sldIdLst (must sit right before sldSz)
    pp = f"{flat_dir}/ppt/presentation.xml"
    pres = etree.parse(pp)
    proot = pres.getroot()
    lst = proot.find("p:sldIdLst", NS)
    if lst is None:
        lst = etree.SubElement(proot, f"{{{P}}}sldIdLst")
    for c in list(lst):
        lst.remove(c)
    sid = 256
    for num, rid in sld_ids:
        e = etree.SubElement(lst, f"{{{P}}}sldId")
        e.set("id", str(sid))
        e.set(f"{{{R}}}id", rid)
        sid += 1
    proot.remove(lst)
    proot.find("p:sldSz", NS).addprevious(lst)
    pres.write(pp, xml_declaration=True, encoding="UTF-8", standalone=True)

    # zip up
    if os.path.exists(flat_pptx):
        os.remove(flat_pptx)
    with zipfile.ZipFile(flat_pptx, "w", zipfile.ZIP_DEFLATED) as zf:
        for rootdir, _, files in os.walk(flat_dir):
            for fn in files:
                full = os.path.join(rootdir, fn)
                zf.write(full, os.path.relpath(full, flat_dir))


def _render(flat_pptx, work, out_images, dpi):
    """LibreOffice -> PDF, then PyMuPDF -> per-page PNG. Returns ordered pages.

    Each soffice run gets its own UserInstallation profile so concurrent jobs
    in the same worker don't attach to one another's instance (the classic
    "second conversion silently produces nothing" headless bug).
    """
    profile = Path(work) / f"lo_{uuid.uuid4().hex}"
    proc = subprocess.run(
        [
            "soffice",
            "--headless",
            f"-env:UserInstallation=file://{profile}",
            "--convert-to",
            "pdf",
            "--outdir",
            work,
            flat_pptx,
        ],
        capture_output=True,
        text=True,
        timeout=_SOFFICE_TIMEOUT_S,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"soffice failed ({proc.returncode}): {proc.stderr[-2000:]}")

    pdf = os.path.join(work, os.path.splitext(os.path.basename(flat_pptx))[0] + ".pdf")
    if not os.path.exists(pdf):
        raise RuntimeError(f"soffice produced no PDF. stderr: {proc.stderr[-2000:]}")

    os.makedirs(out_images, exist_ok=True)
    zoom = dpi / 72.0
    matrix = fitz.Matrix(zoom, zoom)
    pages = []
    doc = fitz.open(pdf)
    try:
        width = max(2, len(str(doc.page_count)))  # zero-pad so names sort lexically
        for i in range(doc.page_count):
            pix = doc.load_page(i).get_pixmap(matrix=matrix, alpha=False)
            name = f"page-{str(i + 1).zfill(width)}.png"
            path = os.path.join(out_images, name)
            pix.save(path)
            pages.append(path)
    finally:
        doc.close()
    return pages


def convert(pptx_path, out_dir, dpi=110, image_subdir="images"):
    """Convert a .pptx into step images, effect cut-outs and manifest.json.

    manifest (version 2, back-compatible with the v1 player):
      slides[s][k]      image the slide rests on after click k (k=0: on arrival)
      steps_per_slide   len(slides[s])
      aspect            real slide size (EMU)
      overlays[s][k][]  animated GIFs re-played on top (optional)
      builds[s][k]      {"from"?: image, "effects": [{img, under?, x,y,w,h, kind,
                        dir, exit, dur, delay}]} — how to animate INTO step k
                        (from slides[s][k-1], or from "from" for k=0)
      transitions[s]    {"type","dir"?,"dur"} | null — how slide s enters
    """
    out_dir = os.path.abspath(out_dir)
    work = os.path.join(out_dir, "_work")
    unzipped = os.path.join(work, "src")
    flat_dir = os.path.join(work, "flat")
    flat_pptx = os.path.join(work, "flat.pptx")
    img_dir = os.path.join(out_dir, image_subdir)
    fx_subdir = "fx"
    fx_dir = os.path.join(out_dir, fx_subdir)

    if os.path.exists(out_dir):
        shutil.rmtree(out_dir)
    os.makedirs(unzipped)

    with zipfile.ZipFile(pptx_path) as z:
        z.extractall(unzipped)

    plan, slide_plans = _build_plan(unzipped)
    _flatten(unzipped, plan, flat_dir, flat_pptx)
    pages = _render(flat_pptx, work, img_dir, dpi)

    if len(pages) != len(plan):
        raise RuntimeError(
            f"page/plan mismatch: {len(pages)} images vs {len(plan)} planned steps"
        )

    # Animated GIFs: collect per slide + copy the media next to the snapshots.
    sld_cx, sld_cy = _slide_size(unzipped)
    media_subdir = "media"
    gifs_by_slide = {}
    for i, sp in enumerate(_slide_paths(unzipped)):
        found = _gif_overlays(sp, sld_cx, sld_cy)
        if not found:
            continue
        for g in found:
            name = os.path.basename(g["media"])
            dest_dir = os.path.join(out_dir, media_subdir)
            os.makedirs(dest_dir, exist_ok=True)
            shutil.copyfile(g["media"], os.path.join(dest_dir, name))
            g["url"] = f"{media_subdir}/{name}"
        gifs_by_slide[i] = found

    def rel(page_idx):
        return f"{image_subdir}/{os.path.basename(pages[page_idx])}"

    slides, overlays, builds, transitions = [], [], [], []
    used_pages = set()
    for si, sp_plan in enumerate(slide_plans):
        base = sp_plan["first"]
        group, step_overlays, step_builds = [], [], []
        for k, step in enumerate(sp_plan["steps"]):
            rest = base + step["state"]
            used_pages.add(rest)
            group.append(rel(rest))
            hidden = plan[rest][1]
            step_overlays.append([
                {"url": g["url"], "x": g["x"], "y": g["y"], "w": g["w"], "h": g["h"]}
                for g in gifs_by_slide.get(si, [])
                if (g["id"], None) not in hidden
            ])
            effects = []
            for n, e in enumerate(step["effects"]):  # noqa: B007
                os.makedirs(fx_dir, exist_ok=True)
                name = f"s{si + 1}_k{k}_e{n + 1}.png"
                rect = _cutout(pages[base + e["before"]], pages[base + e["after"]],
                               os.path.join(fx_dir, name), exit_=e["exit"])
                if rect is None:
                    continue  # nothing visible changed (e.g. off-slide shape)
                fx = {"img": f"{fx_subdir}/{name}", **rect, "kind": e["kind"],
                      "dir": e["dir"], "exit": e["exit"], "dur": e["dur"],
                      "delay": e["delay"]}
                if e["exit"]:
                    fx["under"] = f"{fx_subdir}/{name.replace('.png', '_under.png')}"
                effects.append(fx)
            if k > 0 and not effects:
                # Nothing visible changed on this click (e.g. a box we couldn't split):
                # don't make the learner click through a dead step.
                group.pop()
                step_overlays.pop()
                continue
            build = {"effects": effects}
            if k == 0 and effects:
                start = base + step["from"]
                used_pages.add(start)
                build["from"] = rel(start)
            step_builds.append(build)
        slides.append(group)
        overlays.append(step_overlays)
        builds.append(step_builds)
        transitions.append(sp_plan["transition"])

    # Intermediate per-effect pages only existed to cut the effects out.
    for i, p in enumerate(pages):
        if i not in used_pages:
            os.remove(p)

    manifest = {
        "version": 2,
        "slides": slides,
        "steps_per_slide": [len(g) for g in slides],
        # Real slide ratio so the player can size the stage exactly (4:3 decks too)
        # — overlay rects are fractions of the slide, so the box must match.
        "aspect": {"w": sld_cx, "h": sld_cy},
        "builds": builds,
        "transitions": transitions,
    }
    if any(any(s) for s in overlays):
        manifest["overlays"] = overlays
    with open(os.path.join(out_dir, "manifest.json"), "w") as f:
        json.dump(manifest, f, indent=2)

    shutil.rmtree(work)  # drop intermediates
    return manifest


def convert_deck_to_s3(pptx_url, deck_id, dpi=110, progress_cb=None):
    """Worker entry point: download the .pptx, convert, upload artifacts to S3.

    Uploads images to  decks/<deck_id>/images/page-NN.png
    and the manifest to decks/<deck_id>/manifest.json (under AWS_S3_PUBLIC_BUCKET).
    Returns {deck_base, manifest_url, slide_count, step_count, manifest}.
    The manifest keeps RELATIVE image paths so the player just needs deck_base.
    """
    from extractor._s3 import S3Helper  # worker's shared S3 helper

    def _p(pct):
        if progress_cb:
            progress_cb(pct)

    s3 = S3Helper()
    tmp = Path(tempfile.mkdtemp(prefix="pptxanim_"))
    try:
        pptx_local = tmp / "deck.pptx"
        s3.download(pptx_url, pptx_local)
        _p(10)

        out = tmp / "out"
        manifest = convert(str(pptx_local), str(out), dpi=dpi)
        _p(70)

        prefix = f"decks/{deck_id}"
        img_dir = out / "images"
        pngs = sorted(img_dir.glob("*.png"))
        total = len(pngs) or 1
        for done, png in enumerate(pngs, start=1):
            s3.upload(png, f"{prefix}/images/{png.name}", content_type="image/png")
            _p(70 + int(25 * done / total))

        # Per-effect cut-outs the player animates (wipe/fade/fly… of one element).
        fx_dir = out / "fx"
        if fx_dir.is_dir():
            for fx in sorted(fx_dir.glob("*.png")):
                s3.upload(fx, f"{prefix}/fx/{fx.name}", content_type="image/png")

        # Animated GIFs the player re-overlays on top of the snapshots.
        media_dir = out / "media"
        if media_dir.is_dir():
            for gif in sorted(media_dir.glob("*")):
                s3.upload(gif, f"{prefix}/media/{gif.name}", content_type="image/gif")

        manifest_url = s3.upload(
            out / "manifest.json",
            f"{prefix}/manifest.json",
            content_type="application/json",
        )
        _p(100)

        return {
            "deck_base": f"https://{s3.bucket}.s3.amazonaws.com/{prefix}/",
            "manifest_url": manifest_url,
            "slide_count": len(manifest["slides"]),
            "step_count": sum(len(s) for s in manifest["slides"]),
            "manifest": manifest,
        }
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Convert a .pptx to animated-HTML assets.")
    ap.add_argument("pptx", help="input .pptx")
    ap.add_argument("out", help="output directory")
    ap.add_argument("--dpi", type=int, default=110, help="raster DPI (default 110)")
    args = ap.parse_args()
    m = convert(args.pptx, args.out, dpi=args.dpi)
    print(
        f"OK: {len(m['slides'])} slides, "
        f"{sum(len(s) for s in m['slides'])} build-step images -> {args.out}"
    )
