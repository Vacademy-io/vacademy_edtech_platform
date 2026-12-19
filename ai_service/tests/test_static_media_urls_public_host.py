"""Static media URLs shipped in code must not point at the main (private) media bucket.

Voice previews and the sound library are played by browsers without a signature, so they
have to be served from the public CDN / public bucket, which keeps working when the main
bucket stops serving unsigned reads.
"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PRIVATE_HOST = re.compile(
    r"https?://(vacademy-media-storage\.s3[a-z0-9.-]*\.amazonaws\.com|s3[a-z0-9.-]*\.amazonaws\.com/vacademy-media-storage)/",
    re.IGNORECASE,
)
FILES = [
    "app/routers/external_video_generation.py",
    "app/ai-video-gen-main/tts-samples/url_mapping.json",
    "_google_sample_urls.py",
    "sounds_metadata.json",
]


def test_static_media_urls_avoid_private_bucket():
    offenders = {f: len(PRIVATE_HOST.findall((ROOT / f).read_text(encoding="utf-8"))) for f in FILES}
    assert {f: n for f, n in offenders.items() if n} == {}


def test_tts_sample_maps_still_populated():
    mapping = json.loads((ROOT / "app/ai-video-gen-main/tts-samples/url_mapping.json").read_text(encoding="utf-8"))
    urls = [v for v in json.dumps(mapping).split('"') if v.startswith("https://")]
    assert urls and all(u.startswith("https://d1om4dxj9e7kkd.cloudfront.net/TTS_SAMPLES/") for u in urls)
    text = (ROOT / "app/routers/external_video_generation.py").read_text(encoding="utf-8")
    assert text.count("https://d1om4dxj9e7kkd.cloudfront.net/TTS_SAMPLES/") >= 400
