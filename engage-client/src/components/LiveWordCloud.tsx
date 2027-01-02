// src/components/LiveWordCloud.tsx
import React, { useEffect, useMemo, useState } from 'react';
import { Cloud } from 'lucide-react';
import { BASE_URL } from '@/config/baseUrl';
import { type WordCloudSnapshot } from '@/types';

interface LiveWordCloudProps {
  sessionId: string;
  slideId: string;
  // Latest snapshot pushed over SSE (word_cloud_update) for this slide, if any
  pushedSnapshot: WordCloudSnapshot | null;
}

const WORD_COLORS = ['#5eead4', '#7dd3fc', '#fcd34d', '#f9a8d4', '#a5b4fc', '#86efac', '#fdba74'];
const MIN_FONT_PX = 14;
const MAX_FONT_PX = 40;

// Colour from the word itself so a word keeps its colour as the cloud reshuffles
const colorFor = (text: string) => {
  let hash = 0;
  for (let i = 0; i < text.length; i++) hash = (hash * 31 + text.charCodeAt(i)) | 0;
  return WORD_COLORS[Math.abs(hash) % WORD_COLORS.length];
};

/**
 * Anonymous live word cloud shown to participants on LONG_ANSWER / ONE_WORD slides.
 * Loads the current cloud once (for late joiners), then follows SSE pushes.
 */
export const LiveWordCloud: React.FC<LiveWordCloudProps> = ({ sessionId, slideId, pushedSnapshot }) => {
  const [initialSnapshot, setInitialSnapshot] = useState<WordCloudSnapshot | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    fetch(`${BASE_URL}/community-service/engage/learner/${sessionId}/slide/${slideId}/word-cloud`, {
      signal: controller.signal,
    })
      .then((res) => (res.ok ? res.json() : null))
      .then((data: WordCloudSnapshot | null) => {
        if (data) setInitialSnapshot(data);
      })
      .catch(() => {
        // Not critical — SSE pushes will fill the cloud as responses arrive.
      });
    return () => controller.abort();
  }, [sessionId, slideId]);

  const snapshot = pushedSnapshot ?? initialSnapshot;
  const words = snapshot?.words ?? [];
  const totalResponses = snapshot?.total_responses ?? 0;

  // Alternate sides so the biggest words sit in the middle
  const arranged = useMemo(() => {
    const sorted = [...words].sort((a, b) => b.value - a.value);
    const result: typeof sorted = [];
    sorted.forEach((w, i) => (i % 2 === 0 ? result.push(w) : result.unshift(w)));
    return result;
  }, [words]);

  const maxValue = words.reduce((m, w) => Math.max(m, w.value), 1);
  const minValue = words.reduce((m, w) => Math.min(m, w.value), maxValue);

  const fontSizeFor = (value: number) => {
    if (maxValue === minValue) return (MIN_FONT_PX + MAX_FONT_PX) / 2;
    const ratio = (value - minValue) / (maxValue - minValue);
    return MIN_FONT_PX + ratio * (MAX_FONT_PX - MIN_FONT_PX);
  };

  return (
    <div className="mx-4 mb-4 rounded-xl border border-white/15 bg-black/30 p-4 backdrop-blur-sm relative z-10">
      <div className="mb-3 flex items-center justify-between">
        <div className="flex items-center gap-2 text-sm font-semibold text-white/90">
          <Cloud className="size-4 text-teal-300" />
          Live word cloud
          <span className="relative flex size-2">
            <span className="absolute inline-flex size-full animate-ping rounded-full bg-emerald-400 opacity-75" />
            <span className="relative inline-flex size-2 rounded-full bg-emerald-400" />
          </span>
        </div>
        <span className="text-xs text-white/60">
          {totalResponses} {totalResponses === 1 ? 'response' : 'responses'}
        </span>
      </div>

      {arranged.length === 0 ? (
        <p className="py-6 text-center text-sm text-white/50">Words will appear here as people answer.</p>
      ) : (
        <div className="flex min-h-[120px] max-h-[35vh] flex-wrap items-center justify-center gap-x-3 gap-y-1 overflow-y-auto">
          {arranged.map((word) => (
            <span
              key={word.text}
              title={`${word.text}: ${word.value}`}
              className="font-bold leading-tight transition-all duration-500 ease-out"
              style={{ fontSize: `${fontSizeFor(word.value)}px`, color: colorFor(word.text) }}
            >
              {word.text}
            </span>
          ))}
        </div>
      )}
    </div>
  );
};
