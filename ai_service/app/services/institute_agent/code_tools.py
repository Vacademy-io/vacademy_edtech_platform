"""Read-only tools over the source code and the capability map: grep, read, list_files."""
from __future__ import annotations

import fnmatch
import os
import subprocess
from pathlib import Path
from typing import Callable, Dict, List

_file_cache: Dict[str, List[str]] = {}


def _all_files(code: Path) -> List[str]:
    key = str(code)
    if key not in _file_cache:
        out: List[str] = []
        for base, dirs, files in os.walk(code):
            dirs[:] = [d for d in dirs if d not in (".git", "node_modules")]
            rel = os.path.relpath(base, code)
            for f in files:
                out.append(f if rel == "." else f"{rel}/{f}")
        out.sort()
        _file_cache.clear()  # keep only the current copy of the code
        _file_cache[key] = out
    return _file_cache[key]


def build(code: Path, map_dir: Path) -> Dict[str, Callable[..., str]]:
    code_root, map_root = code.resolve(), map_dir.resolve()

    def resolve(p: str) -> Path:
        p = (p or ".").strip()
        if p == "map" or p.startswith("map/"):
            cand = map_root / p[4:]
        elif os.path.isabs(p):
            cand = Path(p)
        else:
            cand = code_root / p
        r = cand.resolve()
        if not any(r == root or str(r).startswith(str(root) + os.sep) for root in (code_root, map_root)):
            raise ValueError("path is outside the code and the map")
        return r

    def shown(line: str) -> str:
        return line.replace(str(map_root), "map").replace(str(code_root) + os.sep, "")

    def grep(pattern: str, path: str = ".", glob: str = "", max_results: int = 60, ignore_case: bool = True) -> str:
        r = resolve(path)
        cmd = ["grep", "-rnIE"] + (["-i"] if ignore_case else []) + ["--exclude-dir=.git", "--exclude-dir=node_modules"]
        if glob:
            cmd.append(f"--include={glob}")
        cmd += ["-e", pattern, str(r)]
        try:
            out = subprocess.run(cmd, capture_output=True, text=True, timeout=45, errors="replace").stdout
        except subprocess.TimeoutExpired:
            return "grep timed out; narrow the path"
        lines = out.splitlines()
        n = max(1, min(int(max_results), 200))
        res = [shown(line)[:600] for line in lines[:n]]
        more = f"\n... {len(lines) - len(res)} more matches; narrow the pattern or path" if len(lines) > len(res) else ""
        return ("\n".join(res) + more) or "no matches"

    def read(path: str, offset: int = 1, limit: int = 300) -> str:
        r = resolve(path)
        if not r.is_file():
            return "not a file; use list_files"
        lines = r.read_text(errors="replace").splitlines()
        offset, limit = max(1, int(offset)), max(1, min(int(limit), 600))
        part = lines[offset - 1: offset - 1 + limit]
        body = "\n".join(f"{offset + i}\t{line[:400]}" for i, line in enumerate(part))
        tail = f"\n... file has {len(lines)} lines" if offset - 1 + limit < len(lines) else ""
        return body[:60000] + tail

    def list_files(pattern: str, max_results: int = 150) -> str:
        if pattern.strip().startswith("map"):
            return "\n".join(f"map/{p.name}" for p in sorted(map_root.glob("*")) if p.is_file())
        files = _all_files(code_root)
        p = pattern.strip().rstrip("/")
        if any(c in p for c in "*?["):
            hit = [f for f in files if fnmatch.fnmatch(f, p) or fnmatch.fnmatch(f, "*/" + p.lstrip("*/"))]
        else:
            hit = [f for f in files if f.startswith(p + "/")]
        n = max(1, min(int(max_results), 400))
        more = f"\n... {len(hit) - n} more" if len(hit) > n else ""
        return ("\n".join(hit[:n]) + more) or "no files"

    return {"grep": grep, "read": read, "list_files": list_files}


TOOL_DEFS = [
    {"type": "function", "function": {
        "name": "grep",
        "description": "Search file contents with an extended regex (case-insensitive by default). path is relative to the repo root, or 'map' for the capability map.",
        "parameters": {"type": "object", "required": ["pattern"], "properties": {
            "pattern": {"type": "string"}, "path": {"type": "string"},
            "glob": {"type": "string", "description": "file name filter, e.g. *.tsx"},
            "max_results": {"type": "integer"}, "ignore_case": {"type": "boolean"}}}}},
    {"type": "function", "function": {
        "name": "read",
        "description": "Read a file with line numbers. Up to 600 lines per call; use offset for more.",
        "parameters": {"type": "object", "required": ["path"], "properties": {
            "path": {"type": "string"}, "offset": {"type": "integer"}, "limit": {"type": "integer"}}}}},
    {"type": "function", "function": {
        "name": "list_files",
        "description": "List files under a folder, or matching a glob such as **/JourneyStatus*.",
        "parameters": {"type": "object", "required": ["pattern"], "properties": {
            "pattern": {"type": "string"}, "max_results": {"type": "integer"}}}}},
]
