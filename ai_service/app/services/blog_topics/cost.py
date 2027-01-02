"""What one Find topics run spent: searches, AI calls, tokens and USD, so the run can be charged to the
institute's AI credits as one line (finder.py). Counters and LLM calls add to it from worker threads."""
from __future__ import annotations

import threading
from typing import Dict, Optional


class RunCost:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.usd = 0.0
        self.searches = 0
        self.paid_calls = 0
        self.llm_calls = 0
        self.prompt_tokens = 0
        self.completion_tokens = 0
        self.model: Optional[str] = None
        self.extra_credits = 0.0  # priced in credits, not USD: generated images (the course form's price)
        self.images = 0

    def add_call(self, usd: float, *, search: bool) -> None:
        with self._lock:
            self.usd += max(0.0, float(usd or 0))
            if search:
                self.searches += 1
            else:
                self.paid_calls += 1

    def add_llm(self, usd: float, model: str, usage: Dict) -> None:
        with self._lock:
            self.usd += max(0.0, float(usd or 0))
            self.llm_calls += 1
            self.prompt_tokens += int((usage or {}).get("prompt_tokens") or 0)
            self.completion_tokens += int((usage or {}).get("completion_tokens") or 0)
            self.model = model or self.model

    def add_images(self, n: int, credits_each: float) -> None:
        with self._lock:
            self.images += int(n)
            self.extra_credits += float(n) * float(credits_each)

    def summary(self) -> Dict:
        with self._lock:
            return {"usd": round(self.usd, 6), "searches": self.searches, "paid_calls": self.paid_calls,
                    "llm_calls": self.llm_calls, "prompt_tokens": self.prompt_tokens,
                    "completion_tokens": self.completion_tokens, "model": self.model,
                    "images": self.images, "extra_credits": round(self.extra_credits, 4)}
