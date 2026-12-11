/**
 * The browser half of a WhatsApp call. The audio goes straight between this browser and WhatsApp
 * (WebRTC); our server only relays the session descriptions (SDP) in each direction.
 */

const ICE_SERVERS: RTCIceServer[] = [{ urls: 'stun:stun.l.google.com:19302' }];
/** WhatsApp wants the offer to carry our network candidates, so wait for them — but not forever. */
const ICE_GATHER_TIMEOUT_MS = 3000;

export function browserCanCall(): boolean {
    return (
        typeof window !== 'undefined' &&
        typeof RTCPeerConnection !== 'undefined' &&
        !!navigator.mediaDevices?.getUserMedia
    );
}

/** Microphone access; throws the browser's own error when the user says no. */
export function getMicrophone(): Promise<MediaStream> {
    return navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
    });
}

export function createPeer(mic: MediaStream, onRemoteStream: (s: MediaStream) => void) {
    const pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
    mic.getTracks().forEach((track) => pc.addTrack(track, mic));
    pc.ontrack = (ev) => {
        if (ev.streams[0]) onRemoteStream(ev.streams[0]);
    };
    return pc;
}

function waitForIceGathering(pc: RTCPeerConnection): Promise<void> {
    if (pc.iceGatheringState === 'complete') return Promise.resolve();
    return new Promise((resolve) => {
        const done = () => {
            pc.removeEventListener('icegatheringstatechange', onChange);
            clearTimeout(timer);
            resolve();
        };
        const onChange = () => {
            if (pc.iceGatheringState === 'complete') done();
        };
        const timer = setTimeout(done, ICE_GATHER_TIMEOUT_MS);
        pc.addEventListener('icegatheringstatechange', onChange);
    });
}

/** The offer for a call we place. */
export async function createOfferSdp(pc: RTCPeerConnection): Promise<string> {
    await pc.setLocalDescription(await pc.createOffer());
    await waitForIceGathering(pc);
    return pc.localDescription?.sdp ?? '';
}

/** The answer for a call the learner placed, given WhatsApp's offer. */
export async function createAnswerSdp(pc: RTCPeerConnection, offerSdp: string): Promise<string> {
    await pc.setRemoteDescription({ type: 'offer', sdp: offerSdp });
    await pc.setLocalDescription(await pc.createAnswer());
    await waitForIceGathering(pc);
    return pc.localDescription?.sdp ?? '';
}

export function applyAnswer(pc: RTCPeerConnection, answerSdp: string) {
    return pc.setRemoteDescription({ type: 'answer', sdp: answerSdp });
}

export function stopPeer(pc: RTCPeerConnection | null, mic: MediaStream | null) {
    mic?.getTracks().forEach((t) => t.stop());
    if (pc) {
        pc.ontrack = null;
        pc.close();
    }
}

export function formatDuration(totalSeconds: number): string {
    const s = Math.max(0, Math.floor(totalSeconds));
    const mm = String(Math.floor(s / 60)).padStart(2, '0');
    const ss = String(s % 60).padStart(2, '0');
    return `${mm}:${ss}`;
}
