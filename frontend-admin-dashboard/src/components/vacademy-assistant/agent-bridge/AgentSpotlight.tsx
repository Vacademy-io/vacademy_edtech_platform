import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { AnimatePresence, motion, useReducedMotion } from 'framer-motion';
import { Cursor } from '@phosphor-icons/react';
import { useAgentStore } from './agent-store';

interface Box {
    top: number;
    left: number;
    width: number;
    height: number;
}

const PAD = 4;

/** Follows the spotlit element as the page scrolls or moves. */
function useBox(target: Element | null): Box | null {
    const [box, setBox] = useState<Box | null>(null);
    useEffect(() => {
        if (!target) {
            setBox(null);
            return;
        }
        let frame = 0;
        const tick = () => {
            if (!target.isConnected) {
                setBox(null);
                return;
            }
            const r = target.getBoundingClientRect();
            setBox((prev) =>
                prev &&
                prev.top === r.top &&
                prev.left === r.left &&
                prev.width === r.width &&
                prev.height === r.height
                    ? prev
                    : { top: r.top, left: r.left, width: r.width, height: r.height }
            );
            frame = requestAnimationFrame(tick);
        };
        tick();
        return () => cancelAnimationFrame(frame);
    }, [target]);
    return box;
}

/**
 * What the assistant is doing on the page: a ring around the element it works on, a short note beside
 * it and its own cursor gliding there. Never takes clicks (the page stays usable underneath).
 */
export function AgentSpotlight() {
    const target = useAgentStore((s) => s.target);
    const note = useAgentStore((s) => s.note);
    const cursor = useAgentStore((s) => s.cursor);
    const reduceMotion = useReducedMotion();
    const box = useBox(target);
    if (typeof document === 'undefined') return null;

    const noteBelow = box ? box.top + box.height + 72 < window.innerHeight : true;

    return createPortal(
        <div className="pointer-events-none fixed inset-0 z-50" data-agent-ignore aria-hidden="true">
            <AnimatePresence>
                {box && (
                    <motion.div
                        key="ring"
                        className="absolute rounded-md ring-2 ring-primary-500 ring-offset-2"
                        initial={reduceMotion ? false : { opacity: 0, scale: 1.08 }}
                        animate={{
                            opacity: 1,
                            scale: 1,
                            top: box.top - PAD,
                            left: box.left - PAD,
                            width: box.width + PAD * 2,
                            height: box.height + PAD * 2,
                        }}
                        exit={{ opacity: 0 }}
                        transition={{ duration: reduceMotion ? 0 : 0.25, ease: 'easeOut' }}
                    >
                        {!reduceMotion && (
                            <motion.span
                                className="absolute inset-0 rounded-md ring-2 ring-primary-300"
                                animate={{ scale: [1, 1.06], opacity: [0.8, 0] }}
                                transition={{ duration: 1.4, repeat: Infinity, ease: 'easeOut' }}
                            />
                        )}
                    </motion.div>
                )}
                {box && note && (
                    <motion.div
                        key={`note-${note}`}
                        className="absolute max-w-xs rounded-md bg-neutral-900 px-3 py-2 text-caption text-white shadow-lg"
                        initial={reduceMotion ? false : { opacity: 0, y: noteBelow ? -4 : 4 }}
                        animate={{
                            opacity: 1,
                            y: 0,
                            top: noteBelow ? box.top + box.height + PAD + 8 : box.top - PAD - 8,
                            left: Math.max(8, Math.min(box.left, window.innerWidth - 328)),
                            translateY: noteBelow ? 0 : '-100%',
                        }}
                        exit={{ opacity: 0 }}
                        transition={{ duration: 0.2 }}
                    >
                        {note}
                    </motion.div>
                )}
                {cursor && (
                    <motion.div
                        key="cursor"
                        className="absolute text-primary-600 drop-shadow"
                        initial={false}
                        animate={{ top: cursor.y, left: cursor.x }}
                        transition={
                            reduceMotion
                                ? { duration: 0 }
                                : { type: 'spring', stiffness: 170, damping: 22, mass: 0.8 }
                        }
                    >
                        <Cursor size={22} weight="fill" />
                    </motion.div>
                )}
            </AnimatePresence>
        </div>,
        document.body
    );
}
