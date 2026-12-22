/**
 * The code a public website adds once so it shows this institute's blog posts:
 * read the feed when it builds, render the posts in its own layout, list them
 * in the sitemap. Written for Next.js (App Router), which is what our own
 * sites (telleo.ai, evalezy.com, vacademy.io) run; another framework needs the
 * same three things (fetch the feed at build, one page per post, sitemap).
 *
 * Plain strings on purpose: the snippets contain JavaScript template literals
 * of their own, so they are built with concatenation, never a template literal.
 */

export interface SetupStep {
    id: string;
    title: string;
    /** Where the snippet goes in the website's code. */
    file: string;
    description: string;
    code: string;
    /** Only needed in one hosting setup; shown after the required steps. */
    optional?: boolean;
}

const lines = (...l: string[]) => l.join('\n');

export const buildSetupSteps = (feedUrl: string, blogUrl: string): SetupStep[] => {
    const blogPath = (() => {
        try {
            return new URL(blogUrl).pathname.replace(/\/+$/, '') || '/blog';
        } catch {
            return '/blog';
        }
    })();

    return [
        {
            id: 'env',
            title: 'Add the feed address',
            file: '.env (and the hosting settings: Cloudflare Pages / Vercel / Netlify environment variables)',
            description:
                'The website reads every published post from this address when it builds. It is public: only published posts are in it.',
            code: lines('VACADEMY_BLOG_FEED_URL=' + feedUrl),
        },
        {
            id: 'lib',
            title: 'Read the feed',
            file: 'lib/vacademy-blog.ts (new file)',
            description:
                'One helper for the pages below. If the feed cannot be read the build stops, so a short outage never publishes the site with posts missing.',
            code: lines(
                'export type VacademyPost = {',
                '  id: string;',
                '  slug: string;',
                '  url: string; // canonical address of the post on this site',
                '  title: string;',
                '  excerpt: string | null;',
                '  content_html: string | null;',
                '  cover_image_url: string | null;',
                '  author_name: string | null;',
                '  category: string | null;',
                '  tags: string[];',
                '  published_at: string;',
                '  updated_at: string | null;',
                '  seo_title: string | null;',
                '  seo_description: string | null;',
                '  reading_minutes: number | null;',
                '};',
                '',
                'let cache: Promise<VacademyPost[]> | null = null;',
                '',
                '/** Every published post, newest first. Read once per build. */',
                'export function getVacademyPosts(): Promise<VacademyPost[]> {',
                '  const url = process.env.VACADEMY_BLOG_FEED_URL;',
                '  if (!url) return Promise.resolve([]);',
                '  cache ??= fetch(url, { cache: "no-store" }).then(async (res) => {',
                '    if (!res.ok) throw new Error("Vacademy blog feed answered " + res.status);',
                '    const feed = await res.json();',
                '    return feed.posts as VacademyPost[];',
                '  });',
                '  return cache;',
                '}',
                '',
                'export async function getVacademyPost(slug: string) {',
                '  return (await getVacademyPosts()).find((p) => p.slug === slug) ?? null;',
                '}'
            ),
        },
        {
            id: 'index',
            title: 'List the posts on the blog page',
            file: 'app' + blogPath + '/page.tsx',
            description:
                'Add the feed posts to the posts the page already shows. Keep your own card design: map a feed post to the fields your cards use.',
            code: lines(
                'import { getVacademyPosts } from "@/lib/vacademy-blog";',
                '',
                'export default async function BlogPage() {',
                '  const existing = getExistingPosts(); // whatever the page uses today',
                '  const fromVacademy = (await getVacademyPosts()).map((p) => ({',
                '    slug: p.slug,',
                '    title: p.title,',
                '    excerpt: p.excerpt ?? "",',
                '    image: p.cover_image_url,',
                '    date: p.published_at,',
                '    category: p.category,',
                '  }));',
                '  const taken = new Set(existing.map((p) => p.slug));',
                '  const posts = [...existing, ...fromVacademy.filter((p) => !taken.has(p.slug))]',
                '    .sort((a, b) => +new Date(b.date) - +new Date(a.date));',
                '',
                '  return <BlogList posts={posts} />; // your existing list component',
                '}'
            ),
        },
        {
            id: 'post',
            title: 'One page per post',
            file: 'app' + blogPath + '/[slug]/page.tsx',
            description:
                'Build a page for every feed post next to your own posts, with the canonical address from the feed. content_html is the article body; wrap it in the class your articles already use. Keep the placeholder: a static export fails to build when this page has nothing to generate, which would leave the last unpublished post live.',
            code: lines(
                'import type { Metadata } from "next";',
                'import { notFound } from "next/navigation";',
                'import { getVacademyPost, getVacademyPosts } from "@/lib/vacademy-blog";',
                '',
                '// Only the pages listed below exist (needed for a static export).',
                'export const dynamicParams = false;',
                '',
                '// With no post at all a static export refuses to build, so an empty list gets one',
                '// placeholder page that renders your 404 (notFound) and is never in the sitemap.',
                'const EMPTY = "_no-posts";',
                '',
                'export async function generateStaticParams() {',
                '  const own = getExistingSlugs().map((slug) => ({ slug })); // keep what you have',
                '  const feed = (await getVacademyPosts()).map((p) => ({ slug: p.slug }));',
                '  const all = [...own, ...feed];',
                '  return all.length ? all : [{ slug: EMPTY }];',
                '}',
                '',
                'type Props = { params: Promise<{ slug: string }> };',
                '',
                'export async function generateMetadata({ params }: Props): Promise<Metadata> {',
                '  const { slug } = await params;',
                '  const post = await getVacademyPost(slug);',
                '  if (!post) return existingMetadata(slug); // your own posts as today',
                '  return {',
                '    title: post.seo_title ?? post.title,',
                '    description: post.seo_description ?? post.excerpt ?? undefined,',
                '    alternates: { canonical: post.url },',
                '    openGraph: {',
                '      type: "article",',
                '      url: post.url,',
                '      title: post.seo_title ?? post.title,',
                '      description: post.seo_description ?? post.excerpt ?? undefined,',
                '      images: post.cover_image_url ? [post.cover_image_url] : undefined,',
                '      publishedTime: post.published_at,',
                '    },',
                '  };',
                '}',
                '',
                'export default async function PostPage({ params }: Props) {',
                '  const { slug } = await params;',
                '  const post = await getVacademyPost(slug);',
                '  if (!post) return <ExistingPostPage slug={slug} />; // or notFound(), also for EMPTY',
                '  return (',
                '    <article>',
                '      <h1>{post.title}</h1>',
                '      {post.cover_image_url && <img src={post.cover_image_url} alt="" />}',
                '      <div',
                '        className="prose"',
                '        dangerouslySetInnerHTML={{ __html: post.content_html ?? "" }}',
                '      />',
                '    </article>',
                '  );',
                '}'
            ),
        },
        {
            id: 'sitemap',
            title: 'Add the posts to the sitemap',
            file: 'app/sitemap.ts',
            description: 'So search engines find new posts on their next visit.',
            code: lines(
                'import type { MetadataRoute } from "next";',
                'import { getVacademyPosts } from "@/lib/vacademy-blog";',
                '',
                'export default async function sitemap(): Promise<MetadataRoute.Sitemap> {',
                '  const existing = existingSitemapEntries(); // what the sitemap has today',
                '  const posts = (await getVacademyPosts()).map((p) => ({',
                '    url: p.url,',
                '    lastModified: p.updated_at ?? p.published_at,',
                '  }));',
                '  return [...existing, ...posts];',
                '}'
            ),
        },
        {
            id: 'refresh',
            title: 'Only if your hosting has no deploy hook: a refresh address',
            file: 'app/api/vacademy-blog/route.ts (new file)',
            description:
                'For a site that renders on a server (no rebuild needed): paste https://<your site>/api/vacademy-blog as the deploy hook and set the same signing secret here and in VACADEMY_BLOG_SECRET.',
            optional: true,
            code: lines(
                'import crypto from "node:crypto";',
                'import { revalidatePath } from "next/cache";',
                '',
                'export async function POST(req: Request) {',
                '  const body = await req.text();',
                '  const secret = process.env.VACADEMY_BLOG_SECRET;',
                '  if (!secret) return new Response("not configured", { status: 500 });',
                '  const expected = "sha256=" + crypto.createHmac("sha256", secret).update(body).digest("hex");',
                '  const got = req.headers.get("x-vacademy-signature") ?? "";',
                '  const ok =',
                '    got.length === expected.length &&',
                '    crypto.timingSafeEqual(Buffer.from(got), Buffer.from(expected));',
                '  if (!ok) return new Response("bad signature", { status: 401 });',
                '',
                '  revalidatePath("' + blogPath + '", "layout");',
                '  revalidatePath("/sitemap.xml");',
                '  return Response.json({ ok: true });',
                '}'
            ),
        },
    ];
};
