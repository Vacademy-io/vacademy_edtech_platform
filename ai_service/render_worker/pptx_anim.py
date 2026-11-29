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


def _animated_groups(slide_root):
    """Ordered build-step groups of ENTRANCE-animated shape ids.

    Each inner list is the set of shapes revealed by ONE click. Shapes that play
    together on a single click ("with/after previous") stay in the same group, so
    the player reveals them together instead of splitting one click into several
    cross-fades. Only entrance effects (<p:cTn presetClass="entr">) count, so
    always-visible shapes (and emphasis/exit effects) are never hidden.

    Click boundaries are the on-click start conditions (<p:cond delay="indefinite">)
    inside the main sequence; entrance effects before the first click form the
    first group. Returns [] when there are no entrance animations (one step).
    """
    timing = slide_root.find(".//p:timing", NS)
    if timing is None:
        return []

    # Scope to the main (click-driven) sequence. Interactive/triggered sequences
    # don't fit a linear slideshow, so we ignore them (their shapes stay visible).
    scope = timing
    for ctn in timing.iter(f"{{{P}}}cTn"):
        if ctn.get("nodeType") == "mainSeq":
            scope = ctn
            break

    groups, current, seen = [], [], set()
    for ctn in scope.iter(f"{{{P}}}cTn"):
        cond_lst = ctn.find("./p:stCondLst", NS)
        if cond_lst is not None and any(
            c.get("delay") == "indefinite" for c in cond_lst.findall("./p:cond", NS)
        ):
            if current:  # an on-click trigger starts a new build step
                groups.append(current)
                current = []
        if ctn.get("presetClass") == "entr":
            for tgt in ctn.iter(f"{{{P}}}spTgt"):
                sid = tgt.get("spid")
                if sid and sid not in seen:
                    seen.add(sid)
                    current.append(sid)
    if current:
        groups.append(current)
    return groups


def _shape_id(shape):
    nv = shape.find(".//p:cNvPr", NS)
    return nv.get("id") if nv is not None else None


def _strip(slide_xml_bytes, remove_ids):
    """Return slide XML with the given shape ids removed, and <p:timing> dropped.

    Removing timing guarantees the kept (revealed) shapes render visible
    regardless of how a given LibreOffice build treats animation start-states.
    """
    root = etree.fromstring(slide_xml_bytes)
    if remove_ids:
        shapes = (
            root.findall(".//p:sp", NS)
            + root.findall(".//p:pic", NS)
            + root.findall(".//p:graphicFrame", NS)
        )
        for shp in shapes:
            if _shape_id(shp) in remove_ids:
                shp.getparent().remove(shp)
    for timing in root.findall(".//p:timing", NS):
        timing.getparent().remove(timing)
    return etree.tostring(root, xml_declaration=True, encoding="UTF-8", standalone=True)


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
    """Return (plan, steps_per_slide).

    plan: list of (orig_index, remove_ids_set), one entry per output page.
    steps_per_slide: list[int], number of pages for each original slide.
    """
    plan, steps_per_slide = [], []
    for i, sp in enumerate(_slide_paths(unzipped)):
        root = etree.parse(sp).getroot()
        groups = _animated_groups(root)
        if not groups:
            plan.append((i, set()))
            steps_per_slide.append(1)
            continue
        # Step k reveals groups[0..k-1]; hide everything in groups[k:].
        for step in range(len(groups) + 1):
            hidden = set()
            for g in groups[step:]:
                hidden.update(g)
            plan.append((i, hidden))
        steps_per_slide.append(len(groups) + 1)
    return plan, steps_per_slide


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
        _write(f"{flat_dir}/ppt/slides/{name}", _strip(orig_xml[oi], remove))
        if orig_rels[oi] is not None:
            rels_dir.mkdir(parents=True, exist_ok=True)
            _write(f"{flat_dir}/ppt/slides/_rels/{name}.rels", orig_rels[oi])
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
    """Convert a .pptx into step images + manifest.json under out_dir.

    Returns the manifest dict: {"slides": [[img, ...], ...], "steps_per_slide": [...]}
    where each inner list is one original slide's ordered build-step images.
    """
    out_dir = os.path.abspath(out_dir)
    work = os.path.join(out_dir, "_work")
    unzipped = os.path.join(work, "src")
    flat_dir = os.path.join(work, "flat")
    flat_pptx = os.path.join(work, "flat.pptx")
    img_dir = os.path.join(out_dir, image_subdir)

    if os.path.exists(out_dir):
        shutil.rmtree(out_dir)
    os.makedirs(unzipped)

    with zipfile.ZipFile(pptx_path) as z:
        z.extractall(unzipped)

    plan, steps_per_slide = _build_plan(unzipped)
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

    # group images (and each step's visible GIF overlays) back into original slides
    slides, overlays, idx = [], [], 0
    for si, count in enumerate(steps_per_slide):
        group = [
            f"{image_subdir}/{os.path.basename(pages[idx + k])}" for k in range(count)
        ]
        slides.append(group)
        # A GIF is visible at step k when its shape isn't in that step's hidden set,
        # so an animated GIF revealed by a build step only appears from that step on.
        step_overlays = []
        for k in range(count):
            hidden = plan[idx + k][1]
            step_overlays.append([
                {"url": g["url"], "x": g["x"], "y": g["y"], "w": g["w"], "h": g["h"]}
                for g in gifs_by_slide.get(si, [])
                if g["id"] not in hidden
            ])
        overlays.append(step_overlays)
        idx += count

    manifest = {
        "slides": slides,
        "steps_per_slide": steps_per_slide,
        # Real slide ratio so the player can size the stage exactly (4:3 decks too)
        # — overlay rects are fractions of the slide, so the box must match.
        "aspect": {"w": sld_cx, "h": sld_cy},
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
