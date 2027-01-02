import { useEffect, type RefObject } from "react";
import { useSlideWatermark } from "@/hooks/useSlideWatermark";
import type { WatermarkStyle } from "@/lib/slide-watermark";
import { mountWatermark } from "@/lib/slide-watermark-mount";

/** The signed-in learner's name over the open slide. Renders nothing itself. */
export function SlideWatermark({
  areaRef,
  style,
}: {
  areaRef: RefObject<HTMLElement | null>;
  style: WatermarkStyle | null;
}) {
  const text = useSlideWatermark();

  useEffect(() => {
    if (!text || !style) return;
    return mountWatermark(() => areaRef.current, text, style);
  }, [areaRef, text, style]);

  return null;
}
