/**
 * "Start from a use case" gallery.
 *
 * Each card shows what the agent is for, who it talks to, and two lines of the actual call: the
 * fastest way to make "an AI agent" concrete for someone running an institute. Picking one opens
 * the short setup wizard.
 */
import { cn } from '@/lib/utils';
import { AGENT_USE_CASES, type AgentUseCase } from '../-constants/use-cases';

function UseCaseCard({ useCase, onPick }: { useCase: AgentUseCase; onPick: () => void }) {
    return (
        <article className="relative flex min-w-0 flex-col gap-3 rounded-xl border border-neutral-200 bg-card p-4 transition-colors hover:border-neutral-400 md:p-5">
            <div>
                <h3>
                    <button
                        type="button"
                        onClick={onPick}
                        className="text-start text-title text-neutral-900 outline-none after:absolute after:inset-0 after:rounded-xl focus-visible:after:ring-2 focus-visible:after:ring-ring"
                    >
                        {useCase.title}
                    </button>
                </h3>
                <p className="text-caption text-neutral-500">{useCase.audience}</p>
            </div>

            <p className="text-pretty text-body text-neutral-700">{useCase.tagline}</p>

            {/* What the call sounds like. */}
            <div className="flex flex-col items-start gap-1.5">
                {useCase.sample.map((turn, i) => (
                    <p
                        key={i}
                        className={cn(
                            'rounded-lg px-3 py-1.5 text-body text-neutral-800',
                            turn.speaker === 'agent'
                                ? 'rounded-es-sm bg-primary-50'
                                : 'self-end rounded-ee-sm bg-neutral-100'
                        )}
                    >
                        {turn.text}
                    </p>
                ))}
            </div>

            <ul className="mt-auto flex list-disc flex-col gap-1 ps-4 text-body text-neutral-600 marker:text-neutral-400">
                {useCase.bullets.map((b) => (
                    <li key={b}>{b}</li>
                ))}
            </ul>
        </article>
    );
}

export function UseCaseGallery({
    onPick,
    title = 'Start from a use case',
    subtitle = 'Answer three or four questions and the AI writes the prompt, the opening line and what each call should find out. You review it before anything goes live.',
}: {
    onPick: (useCase: AgentUseCase) => void;
    title?: string;
    subtitle?: string;
}) {
    return (
        <section className="flex flex-col gap-3">
            {(title || subtitle) && (
                <div>
                    {title && <h2 className="text-title text-neutral-900">{title}</h2>}
                    {subtitle && (
                        <p className="max-w-prose text-pretty text-body text-neutral-600">
                            {subtitle}
                        </p>
                    )}
                </div>
            )}
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
                {AGENT_USE_CASES.map((uc) => (
                    <UseCaseCard key={uc.id} useCase={uc} onPick={() => onPick(uc)} />
                ))}
            </div>
        </section>
    );
}
