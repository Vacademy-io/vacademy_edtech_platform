import { Copy } from '@phosphor-icons/react';
import { useToast } from '@/hooks/use-toast';
import { buildSetupSteps, type SetupStep } from './website-setup-snippets';

/**
 * Blog → Websites → Setup code: what the public website's developer adds once,
 * with this website's feed address already filled in. After that, publishing a
 * post here needs no change on the site.
 */

interface WebsiteSetupCodeProps {
    feedUrl: string;
    blogUrl: string;
}

export const WebsiteSetupCode = ({ feedUrl, blogUrl }: WebsiteSetupCodeProps) => {
    const { toast } = useToast();
    const steps = buildSetupSteps(feedUrl, blogUrl);
    const required = steps.filter((s) => !s.optional);
    const optional = steps.filter((s) => s.optional);

    const copy = async (text: string, what: string) => {
        try {
            await navigator.clipboard.writeText(text);
            toast({ title: `${what} copied` });
        } catch {
            toast({ title: 'Could not copy', description: 'Select the code and copy it by hand.', variant: 'destructive' });
        }
    };

    const all = required.map((s) => `// ${s.file}\n${s.code}`).join('\n\n');

    const Step = ({ step, n }: { step: SetupStep; n?: number }) => (
        <div className="flex flex-col gap-1.5">
            <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <p className="text-sm font-medium text-neutral-800">
                        {n ? `${n}. ` : ''}
                        {step.title}
                    </p>
                    <p className="break-words font-mono text-xs text-neutral-500">{step.file}</p>
                </div>
                <button
                    type="button"
                    aria-label={`Copy ${step.title}`}
                    className="flex shrink-0 items-center gap-1 rounded-md px-2 py-1 text-xs text-neutral-600 hover:bg-neutral-100"
                    onClick={() => copy(step.code, 'Code')}
                >
                    <Copy className="size-3.5" /> Copy
                </button>
            </div>
            <p className="text-xs text-neutral-600">{step.description}</p>
            <pre className="max-h-72 overflow-auto rounded-lg bg-neutral-900 p-3 text-xs leading-relaxed text-neutral-100">
                <code>{step.code}</code>
            </pre>
        </div>
    );

    return (
        <div className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-neutral-50 p-3">
            <div className="flex items-start justify-between gap-3">
                <div>
                    <p className="text-sm font-semibold text-neutral-800">Add this to the website (once)</p>
                    <p className="text-xs text-neutral-600">
                        For a Next.js site; other frameworks need the same three things: read the feed when building,
                        one page per post, and the sitemap. The site keeps its own design and its existing posts.
                    </p>
                </div>
                <button
                    type="button"
                    className="flex shrink-0 items-center gap-1 rounded-md border border-neutral-300 bg-white px-2 py-1 text-xs text-neutral-700 hover:bg-neutral-100"
                    onClick={() => copy(all, 'All code')}
                >
                    <Copy className="size-3.5" /> Copy all
                </button>
            </div>
            {required.map((s, i) => (
                <Step key={s.id} step={s} n={i + 1} />
            ))}
            <div className="rounded-md bg-white p-3 text-xs text-neutral-600">
                <p className="font-medium text-neutral-700">Then connect the rebuild</p>
                <p className="mt-1">
                    In the site&apos;s hosting, create a deploy hook (Cloudflare Pages: Settings, Builds, Deploy hooks.
                    Vercel: Settings, Git, Deploy Hooks. Netlify: Site configuration, Build hooks) and paste it into
                    this website with Edit. Then press Rebuild now once to check it.
                </p>
            </div>
            {optional.map((s) => (
                <Step key={s.id} step={s} />
            ))}
        </div>
    );
};
