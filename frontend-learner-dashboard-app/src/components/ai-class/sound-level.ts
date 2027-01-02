const STEPS = 5;

/** How loud it is, 0 to 5, so that a person sees they are heard. */
export function levelMeter(audio: AudioContext, stream: MediaStream): () => number {
  const analyser = audio.createAnalyser();
  analyser.fftSize = 256;
  audio.createMediaStreamSource(stream).connect(analyser);
  const wave = new Uint8Array(analyser.fftSize);
  return () => {
    analyser.getByteTimeDomainData(wave);
    let peak = 0;
    for (const sample of wave) peak = Math.max(peak, Math.abs(sample - 128) / 128);
    return Math.min(STEPS, Math.round(peak * 2 * STEPS));
  };
}
