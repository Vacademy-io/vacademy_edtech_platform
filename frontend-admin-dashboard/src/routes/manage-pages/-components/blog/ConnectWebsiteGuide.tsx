import { useState } from 'react';
import { CaretDown, CaretUp, CheckCircle, Copy, Code } from '@phosphor-icons/react';
import { useToast } from '@/hooks/use-toast';
import { cn } from '@/lib/utils';
import { buildWebsiteSetup } from './website-setup-snippets';

/**
 * Blog engine → a website → "Connect your website": what the business owner
 * reads (what happens, who does what, how to check) and, folded below, the
 * exact files for their developer. The files come from
 * website-setup-snippets.ts, which holds code built and checked on a blank
 * Next.js site against a real feed.
 */

interface ConnectWebsiteGuideProps {
    websiteName: string;
    blogUrl: string;
    feedUrl: string;
    /** Whether the deploy hook is already saved (step 4 done). */
    hasHook: boolean;
    /** Opens the connection form at the deploy hook. */
    onAddHook?: () => void;
}

const copyText = async (text: string) => {
    await navigator.clipboard.writeText(text);
};

export const ConnectWebsiteGuide = ({ websiteName, blogUrl, feedUrl, hasHook, onAddHook }: ConnectWebsiteGuideProps) => {
    const { toast } = useToast();
    const [showCode, setShowCode] = useState(false);
    const setup = buildWebsiteSetup(feedUrl, blogUrl, websiteName);

    const copy = async (text: string, what: string) => {
        try {
            await copyText(text);
            toast({ title: `${what} copied` });
        } catch {
            toast({ title: 'Could not copy', description: 'Select the text and copy it by hand.', variant: 'destructive' });
        }
    };

    const Step = ({ n, title, who, done, children }: { n: number; title: string; who: string; done?: boolean; children: React.ReactNode }) => (
        <li className="flex gap-3">
            <span
                className={cn(
                    'mt-0.5 flex size-7 shrink-0 items-center justify-center rounded-full text-sm font-semibold',
                    done ? 'bg-emerald-100 text-emerald-700' : 'bg-primary-50 text-primary-600'
                )}
            >
                {done ? <CheckCircle className="size-4" weight="fill" /> : n}
            </span>
            <div className="min-w-0 flex-1">
                <p className="text-sm font-semibold text-neutral-800">
                    {title} <span className="ml-1 text-xs font-normal text-neutral-500">· {who}</span>
                </p>
                <div className="mt-1 space-y-2 text-sm text-neutral-600">{children}</div>
            </div>
        </li>
    );

    return (
        <div className="flex flex-col gap-6">
            <section className="rounded-xl border border-neutral-200 bg-neutral-50 p-4">
                <p className="text-sm font-semibold text-neutral-800">What this does</p>
                <ul className="mt-2 list-disc space-y-1 pl-5 text-sm text-neutral-600">
                    <li>
                        Posts you publish for {websiteName} appear on <span className="font-medium">{blogUrl}</span>, in your
                        website&apos;s own design, next to the posts it already has.
                    </li>
                    <li>Each post gets its own page with its title and description for Google, and joins your sitemap.</li>
                    <li>Publishing, editing or taking a post down updates the website on its own, in about 3 to 5 minutes.</li>
                    <li>Your developer does a one-time setup of about an hour. After that, nobody touches the website again.</li>
                </ul>
            </section>

            <ol className="flex flex-col gap-5">
                <Step n={1} title="Send the setup to your developer" who="You">
                    <p>One message with everything they need: what to add, where, and how to check it.</p>
                    <button
                        type="button"
                        className="inline-flex items-center gap-1.5 rounded-lg border border-primary-300 bg-white px-3 py-1.5 text-sm font-medium text-primary-600 hover:bg-primary-50"
                        onClick={() => copy(setup.developerBrief, 'Instructions for your developer')}
                    >
                        <Copy className="size-4" /> Copy instructions for your developer
                    </button>
                </Step>
                <Step n={2} title="Add the setup to the website" who="Your developer">
                    <p>They add a few files, check it on their computer and publish the website once. Nothing changes on the website yet.</p>
                </Step>
                <Step n={3} title="Two settings in the website's hosting" who="Whoever has the hosting login">
                    <p>
                        Add a setting named <code className="rounded bg-neutral-100 px-1">{setup.envName}</code> with this value:
                    </p>
                    <div className="flex items-center gap-2 rounded-lg border border-neutral-200 bg-white px-3 py-2">
                        <code className="min-w-0 flex-1 truncate text-xs text-neutral-700">{feedUrl}</code>
                        <button
                            type="button"
                            aria-label="Copy the feed address"
                            className="rounded p-1 text-neutral-500 hover:bg-neutral-100"
                            onClick={() => copy(feedUrl, 'Feed address')}
                        >
                            <Copy className="size-4" />
                        </button>
                    </div>
                    <p>
                        Then create a <span className="font-medium">deploy hook</span> for the main branch: a private link
                        that tells the website to update itself. Where to find it:
                    </p>
                    <ul className="list-disc pl-5 text-xs text-neutral-500">
                        <li>Cloudflare Pages: Settings, Builds, Deploy hooks</li>
                        <li>Vercel: Settings, Git, Deploy Hooks</li>
                        <li>Netlify: Site configuration, Build &amp; deploy, Build hooks</li>
                    </ul>
                </Step>
                <Step n={4} title="Paste the deploy hook here" who="You" done={hasHook}>
                    {hasHook ? (
                        <p>Saved. The website is told to update whenever a post changes.</p>
                    ) : (
                        <button
                            type="button"
                            className="inline-flex items-center gap-1.5 rounded-lg border border-neutral-300 bg-white px-3 py-1.5 text-sm text-neutral-700 hover:bg-neutral-50"
                            onClick={onAddHook}
                        >
                            Add the deploy hook
                        </button>
                    )}
                </Step>
                <Step n={5} title="Check it" who="You">
                    <p>
                        Press <span className="font-medium">Update website now</span> on this page, wait 3 to 5 minutes and open{' '}
                        <a href={blogUrl} target="_blank" rel="noreferrer" className="text-primary-500 underline">
                            {blogUrl}
                        </a>
                        . Your published posts are there, and the posts it already had are still there too.
                    </p>
                </Step>
            </ol>

            <section className="rounded-xl border border-neutral-200">
                <button
                    type="button"
                    className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left"
                    onClick={() => setShowCode((v) => !v)}
                    aria-expanded={showCode}
                >
                    <span className="flex items-center gap-2 text-sm font-semibold text-neutral-800">
                        <Code className="size-4" /> For your developer: the files
                    </span>
                    {showCode ? <CaretUp className="size-4" /> : <CaretDown className="size-4" />}
                </button>
                {showCode && (
                    <div className="flex flex-col gap-5 border-t border-neutral-200 p-4">
                        <p className="text-xs text-neutral-600">
                            For websites built with Next.js 15 or newer (App Router), on Cloudflare Pages, Vercel, Netlify or your own
                            server. Paths are inside the app folder (app/ or src/app/). Built and checked on a blank Next.js site
                            against a real feed. Another kind of website (WordPress, Webflow, a custom build)? Talk to us.
                        </p>
                        {setup.files.map((f, i) => (
                            <div key={f.id} className="flex flex-col gap-1.5">
                                <div className="flex items-start justify-between gap-3">
                                    <div className="min-w-0">
                                        <p className="text-sm font-medium text-neutral-800">
                                            {i + 1}. <span className="font-mono text-xs">{f.path}</span>
                                        </p>
                                        {f.when && (
                                            <p className="mt-0.5 inline-block rounded bg-amber-50 px-1.5 py-0.5 text-[11px] font-medium text-amber-700">
                                                {f.when}
                                            </p>
                                        )}
                                        <p className="text-xs text-neutral-500">{f.note}</p>
                                    </div>
                                    <button
                                        type="button"
                                        aria-label={`Copy ${f.path}`}
                                        className="flex shrink-0 items-center gap-1 rounded-md px-2 py-1 text-xs text-neutral-600 hover:bg-neutral-100"
                                        onClick={() => copy(f.code, f.path)}
                                    >
                                        <Copy className="size-3.5" /> Copy
                                    </button>
                                </div>
                                <pre className="max-h-72 overflow-auto rounded-lg bg-neutral-900 p-3 text-xs leading-relaxed text-neutral-100">
                                    <code>{f.code}</code>
                                </pre>
                            </div>
                        ))}
                    </div>
                )}
            </section>
        </div>
    );
};
