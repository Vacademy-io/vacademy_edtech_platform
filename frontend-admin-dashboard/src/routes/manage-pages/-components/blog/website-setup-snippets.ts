/**
 * "Connect your website": the files a website developer adds once so the website shows the posts
 * published from this dashboard. Written for Next.js 15+ (App Router); works with a static export
 * (Cloudflare Pages) and with server hosting (Vercel, Netlify).
 *
 * The file texts below are GENERATED from files that were built and checked on a blank Next.js 15.5
 * site against a real feed (one post, an empty feed, a broken feed address, a post with the same name
 * as an existing page, with and without trailingSlash). Do not hand-edit the code strings: change the
 * tested files and regenerate, or test again on a blank site.
 *
 * Tokens filled per website: __BLOG_DIR__ (folder of the blog under app/, e.g. "blog"),
 * __BLOG_PATH__ ("/blog"), __SITE__ ("https://yourdomain.com"), __FEED_URL__ (this website's feed,
 * written into the download script: it holds only published posts, so the hosting needs no setting)
 * and __VIEW_URL__ (where the post page counts a reader, next to the feed).
 */

export interface DeveloperFile {
    id: string;
    /** Where it goes in the website's code. */
    path: string;
    /** One line, for the developer. */
    note: string;
    code: string;
    /** Only an edit to a file the website already has. */
    edit?: boolean;
    /** When this step applies (e.g. "If your website uses next-sitemap"); absent = always. */
    when?: string;
}

export interface WebsiteSetup {
    site: string;
    blogPath: string;
    blogDir: string;
    feedUrl: string;
    envName: string;
    files: DeveloperFile[];
    /** Everything above as one message the person can paste to their developer. */
    developerBrief: string;
}

export const FEED_ENV_NAME = 'BLOG_FEED_URL';

const FETCH_SCRIPT = "// Downloads the posts published from your dashboard, before every build, into blog-feed.json\n// (at the root of the project). The blog pages read that file.\n//\n// FEED_URL is this website's feed: only posts already published, nothing secret, so it lives here\n// and needs no setting in your hosting. (To use another feed, set BLOG_FEED_URL.)\n// If the feed cannot be read, the build STOPS, so your hosting keeps the last good version live\n// instead of publishing the site with posts missing.\nimport { writeFileSync } from \"node:fs\";\n\nconst FEED_URL = \"__FEED_URL__\";\n\nconst OUT = new URL(\"../blog-feed.json\", import.meta.url);\nconst url = (process.env.BLOG_FEED_URL || process.env.VACADEMY_BLOG_FEED_URL || FEED_URL).trim();\n\nlet feed;\nfor (let attempt = 1; attempt <= 3; attempt++) {\n  try {\n    const res = await fetch(url, { headers: { accept: \"application/json\" }, signal: AbortSignal.timeout(30_000) });\n    if (!res.ok) throw new Error(`answered ${res.status}`);\n    feed = await res.json();\n    break;\n  } catch (err) {\n    console.error(`blog feed: attempt ${attempt} failed: ${err.message}`);\n    if (attempt === 3) {\n      console.error(\"blog feed: could not read the feed, stopping the build so the live site stays as it is\");\n      process.exit(1);\n    }\n    await new Promise((r) => setTimeout(r, 3000 * attempt));\n  }\n}\n\nif (!feed || !Array.isArray(feed.posts)) {\n  console.error(\"blog feed: unexpected answer (no posts list), stopping the build\");\n  process.exit(1);\n}\n\nconst keep = [\n  \"id\", \"slug\", \"url\", \"title\", \"excerpt\", \"content_html\", \"cover_image_url\", \"author_name\", \"category\", \"tags\",\n  \"published_at\", \"updated_at\", \"seo_title\", \"seo_description\", \"reading_minutes\",\n];\nconst posts = feed.posts\n  .filter((p) => p && typeof p.slug === \"string\" && /^[a-z0-9][a-z0-9-]*$/.test(p.slug) && p.title)\n  .map((p) => Object.fromEntries(keep.map((k) => [k, p[k] ?? null])));\n\nwriteFileSync(OUT, JSON.stringify(posts, null, 2) + \"\\n\");\nconsole.log(`blog feed: ${posts.length} post(s) from the dashboard`);\n";

const FEED_HELPER = "// The posts published from your dashboard (downloaded before each build by\n// scripts/fetch-blog-feed.mjs), and a ready-made list of them for your blog page.\nimport fs from \"node:fs\";\nimport path from \"node:path\";\nimport Link from \"next/link\";\n\nexport type FeedPost = {\n  id: string;\n  slug: string;\n  /** The post's address on your website. */\n  url: string | null;\n  title: string;\n  excerpt: string | null;\n  /** The article body, as HTML. */\n  content_html: string | null;\n  cover_image_url: string | null;\n  author_name: string | null;\n  category: string | null;\n  tags: string[] | null;\n  published_at: string | null;\n  updated_at: string | null;\n  seo_title: string | null;\n  seo_description: string | null;\n  reading_minutes: number | null;\n};\n\n/** Where your blog lives on your website. */\nexport const BLOG_PATH = \"__BLOG_PATH__\";\n\nlet cache: FeedPost[] | null = null;\n\n/** A page your website already has at BLOG_PATH/<slug> (in app/ or src/app/): it always wins. */\nfunction hasOwnPage(slug: string): boolean {\n  const parts = BLOG_PATH.split(\"/\").filter(Boolean);\n  return [path.join(process.cwd(), \"app\", ...parts, slug), path.join(process.cwd(), \"src\", \"app\", ...parts, slug)]\n    .some((dir) => fs.existsSync(dir));\n}\n\n/** Every published post, newest first. An empty list before the first download. */\nexport function getFeedPosts(): FeedPost[] {\n  if (cache) return cache;\n  try {\n    const raw = fs.readFileSync(path.join(process.cwd(), \"blog-feed.json\"), \"utf8\");\n    cache = (JSON.parse(raw) as FeedPost[])\n      .filter((p) => p.slug !== \"[slug]\" && !hasOwnPage(p.slug))\n      .sort((a, b) => (b.published_at ?? \"\").localeCompare(a.published_at ?? \"\"));\n  } catch {\n    cache = [];\n  }\n  return cache;\n}\n\nexport function getFeedPost(slug: string): FeedPost | null {\n  return getFeedPosts().find((p) => p.slug === slug) ?? null;\n}\n\n/** The post's own address on this website (with a trailing slash when next.config.js asks for one). */\nexport function feedPostPath(slug: string): string {\n  return `${BLOG_PATH}/${slug}${process.env.__NEXT_TRAILING_SLASH ? \"/\" : \"\"}`;\n}\n\nexport function formatFeedDate(iso: string | null): string {\n  if (!iso) return \"\";\n  const d = new Date(iso);\n  return Number.isNaN(d.getTime())\n    ? \"\"\n    : d.toLocaleDateString(\"en-IN\", { day: \"numeric\", month: \"long\", year: \"numeric\", timeZone: \"UTC\" });\n}\n\n/** The posts as cards. Put <BlogFeedList /> on your blog page where they should appear. */\nexport function BlogFeedList() {\n  const posts = getFeedPosts();\n  if (posts.length === 0) return null;\n  return (\n    <section className=\"blog-feed-list\" style={{ display: \"grid\", gap: \"1.5rem\", gridTemplateColumns: \"repeat(auto-fill, minmax(280px, 1fr))\" }}>\n      {posts.map((p) => (\n        <article key={p.id} className=\"blog-feed-card\" style={{ border: \"1px solid #e5e7eb\", borderRadius: 16, overflow: \"hidden\", background: \"#fff\" }}>\n          <Link href={feedPostPath(p.slug)} style={{ color: \"inherit\", textDecoration: \"none\", display: \"block\" }}>\n            {p.cover_image_url && (\n              // eslint-disable-next-line @next/next/no-img-element\n              <img src={p.cover_image_url} alt=\"\" loading=\"lazy\" style={{ width: \"100%\", aspectRatio: \"16 / 9\", objectFit: \"cover\", display: \"block\" }} />\n            )}\n            <div style={{ padding: \"1.25rem\" }}>\n              <p style={{ margin: 0, fontSize: 13, color: \"#6b7280\" }}>{formatFeedDate(p.published_at)}</p>\n              <h2 style={{ margin: \"0.4rem 0 0\", fontSize: 20, lineHeight: 1.3 }}>{p.title}</h2>\n              {p.excerpt && <p style={{ margin: \"0.6rem 0 0\", color: \"#4b5563\", lineHeight: 1.6 }}>{p.excerpt}</p>}\n            </div>\n          </Link>\n        </article>\n      ))}\n    </section>\n  );\n}\n";

const POST_PAGE = "// One page per post published from your dashboard, at __BLOG_PATH__/<post-name>.\nimport type { Metadata } from \"next\";\nimport { notFound } from \"next/navigation\";\nimport { feedPostPath, formatFeedDate, getFeedPost, getFeedPosts } from \"../blog-feed\";\nimport { ViewCounter } from \"./view-counter\";\n\n// Only the posts in the feed have pages (needed for a static export).\nexport const dynamicParams = false;\n\n// With no post at all, a static export refuses to build this page, which would also stop the\n// update that takes your last post down. So an empty feed builds one hidden \"not found\" page.\nconst EMPTY = \"_no-posts\";\n\nexport function generateStaticParams() {\n  const posts = getFeedPosts();\n  return posts.length ? posts.map((p) => ({ slug: p.slug })) : [{ slug: EMPTY }];\n}\n\ntype Props = { params: Promise<{ slug: string }> };\n\nexport async function generateMetadata({ params }: Props): Promise<Metadata> {\n  const post = getFeedPost((await params).slug);\n  if (!post) return { robots: { index: false } };\n  const title = post.seo_title || post.title;\n  const description = post.seo_description || post.excerpt || undefined;\n  const canonical = post.url ? new URL(feedPostPath(post.slug), post.url).toString() : undefined;\n  return {\n    title,\n    description,\n    keywords: post.tags ?? undefined,\n    alternates: canonical ? { canonical } : undefined,\n    openGraph: {\n      type: \"article\",\n      title,\n      description,\n      url: canonical,\n      images: post.cover_image_url ? [post.cover_image_url] : undefined,\n      publishedTime: post.published_at ?? undefined,\n      modifiedTime: post.updated_at ?? undefined,\n    },\n  };\n}\n\nexport default async function FeedPostPage({ params }: Props) {\n  const post = getFeedPost((await params).slug);\n  if (!post) notFound();\n  return (\n    <main className=\"blog-feed-post\" style={{ maxWidth: 760, margin: \"0 auto\", padding: \"3rem 1.25rem\" }}>\n      <style>{`\n        .blog-feed-article { font-size: 1.08rem; line-height: 1.75; color: #1f2937; }\n        .blog-feed-article h2 { font-size: 1.6rem; line-height: 1.3; margin: 2.2rem 0 0.8rem; }\n        .blog-feed-article h3 { font-size: 1.25rem; margin: 1.8rem 0 0.6rem; }\n        .blog-feed-article p, .blog-feed-article ul, .blog-feed-article ol { margin: 0 0 1.1rem; }\n        .blog-feed-article ul, .blog-feed-article ol { padding-left: 1.4rem; }\n        .blog-feed-article img { max-width: 100%; height: auto; border-radius: 12px; }\n        .blog-feed-article figure { margin: 1.8rem 0; }\n        .blog-feed-article table { width: 100%; border-collapse: collapse; margin: 1.5rem 0; }\n        .blog-feed-article th, .blog-feed-article td { border: 1px solid #e5e7eb; padding: 0.6rem; text-align: left; }\n        .blog-feed-article a { color: #2563eb; text-decoration: underline; }\n        .blog-feed-article blockquote { border-left: 4px solid #e5e7eb; margin: 1.5rem 0; padding-left: 1rem; color: #4b5563; }\n      `}</style>\n      <p style={{ margin: 0, fontSize: 14, color: \"#6b7280\" }}>\n        {[post.category, formatFeedDate(post.published_at), post.reading_minutes ? `${post.reading_minutes} min read` : null]\n          .filter(Boolean)\n          .join(\" · \")}\n      </p>\n      <h1 style={{ fontSize: \"2.4rem\", lineHeight: 1.2, margin: \"0.6rem 0 1rem\" }}>{post.title}</h1>\n      {post.excerpt && <p style={{ fontSize: \"1.15rem\", color: \"#4b5563\", margin: \"0 0 2rem\" }}>{post.excerpt}</p>}\n      {post.cover_image_url && (\n        // eslint-disable-next-line @next/next/no-img-element\n        <img src={post.cover_image_url} alt=\"\" style={{ width: \"100%\", borderRadius: 16, margin: \"0 0 2rem\" }} />\n      )}\n      <article className=\"blog-feed-article\" dangerouslySetInnerHTML={{ __html: post.content_html ?? \"\" }} />\n      <ViewCounter postId={post.id} />\n    </main>\n  );\n}\n";

const VIEW_COUNTER = "\"use client\";\n// Counts a reader of a post, for the Blog engine page in your dashboard (once per browser a day).\n// No cookies and nothing personal: a random id kept in this browser, and whether the reader came\n// from a search engine. Sent as a beacon, so it never slows the page.\nimport { useEffect } from \"react\";\n\nconst VIEW_URL = \"__VIEW_URL__\";\n\nexport function ViewCounter({ postId }: { postId: string }) {\n  useEffect(() => {\n    try {\n      let visitor = localStorage.getItem(\"blog-visitor\");\n      if (!visitor) {\n        visitor = typeof crypto !== \"undefined\" && crypto.randomUUID\n          ? crypto.randomUUID()\n          : `v${Date.now().toString(36)}${Math.random().toString(36).slice(2, 12)}`;\n        localStorage.setItem(\"blog-visitor\", visitor);\n      }\n      const from = document.referrer ? new URL(document.referrer).hostname : \"\";\n      const body = JSON.stringify({\n        post_id: postId,\n        visitor_key: visitor,\n        from_search: /(^|\\.)(google|bing|duckduckgo|yahoo|yandex|baidu)\\.[a-z.]+$/i.test(from),\n      });\n      // text/plain: a JSON content type would need a CORS check that beacons cannot pass\n      navigator.sendBeacon?.(VIEW_URL, new Blob([body], { type: \"text/plain\" }));\n    } catch {\n      // counting a reader never breaks the page\n    }\n  }, [postId]);\n  return null;\n}\n";

const SITEMAP = "// Your sitemap, with the posts published from your dashboard in it.\n// If your website already has app/sitemap.ts, add only the two marked lines to it.\nimport type { MetadataRoute } from \"next\";\nimport { feedPostPath, getFeedPosts } from \"./__BLOG_DIR__/blog-feed\"; // 1. add this line\n\nexport const dynamic = \"force-static\";\n\nexport default function sitemap(): MetadataRoute.Sitemap {\n  const site = \"__SITE__\";\n  return [\n    { url: `${site}/` },\n    { url: `${site}__BLOG_PATH__` },\n    // 2. add this line inside your list:\n    ...getFeedPosts().map((p) => ({ url: `${site}${feedPostPath(p.slug)}`, lastModified: p.updated_at ?? p.published_at ?? undefined })),\n  ];\n}\n";

/** The website's own address and blog path from its blog address, e.g. https://yourdomain.com/blog. */
export const parseBlogAddress = (blogUrl: string): { site: string; blogPath: string; blogDir: string } => {
    try {
        const u = new URL(blogUrl);
        const blogPath = u.pathname.replace(/\/+$/, '') || '/blog';
        return { site: u.origin, blogPath, blogDir: blogPath.replace(/^\/+/, '') };
    } catch {
        return { site: 'https://yourdomain.com', blogPath: '/blog', blogDir: 'blog' };
    }
};

// Optional: the website's own header and footer around the dashboard posts, without editing the
// post page. Built and checked on the blank site like the files above.
const POST_LAYOUT = `// Optional: your website's own header and footer around the posts from your dashboard.
// Put the components your other blog posts use where the two comments are, with their imports.
export default function FeedPostLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      {/* <YourHeader /> */}
      {children}
      {/* <YourFooter /> */}
    </>
  );
}
`;

/** Where a page tells the dashboard a reader opened a post: next to the feed, on the same server. */
export const viewUrlOf = (feedUrl: string) => feedUrl.replace(/\/feed\/[^/]+\/?$/, '/post/view');

const fill = (text: string, v: { site: string; blogPath: string; blogDir: string; feedUrl?: string }) =>
    text
        .split('__VIEW_URL__')
        .join(v.feedUrl ? viewUrlOf(v.feedUrl) : '')
        .split('__BLOG_DIR__')
        .join(v.blogDir)
        .split('__BLOG_PATH__')
        .join(v.blogPath)
        .split('__SITE__')
        .join(v.site)
        .split('__FEED_URL__')
        .join(v.feedUrl ?? '');

const fence = (lang: string, code: string) => '```' + lang + '\n' + code.replace(/\n$/, '') + '\n```';

export const buildWebsiteSetup = (feedUrl: string, blogUrl: string, websiteName?: string | null): WebsiteSetup => {
    const v = parseBlogAddress(blogUrl);
    const dir = v.blogDir;
    const files: DeveloperFile[] = [
        {
            id: 'fetch',
            path: 'scripts/fetch-blog-feed.mjs',
            note: 'New file. Downloads the published posts before every build. This website\'s feed address is already in it.',
            code: fill(FETCH_SCRIPT, { ...v, feedUrl }),
        },
        {
            id: 'helper',
            path: `app/${dir}/blog-feed.tsx`,
            note: 'New file. Reads the downloaded posts and has a ready-made list of them.',
            code: fill(FEED_HELPER, v),
        },
        {
            id: 'post',
            path: `app/${dir}/[slug]/page.tsx`,
            note: 'New file. One page per post, with its title, description and canonical address for Google.',
            code: fill(POST_PAGE, v),
        },
        {
            id: 'views',
            path: `app/${dir}/[slug]/view-counter.tsx`,
            note: 'New file. Counts the readers of each post for your dashboard (no cookies, nothing personal), so you can see the traffic each post brings.',
            code: fill(VIEW_COUNTER, { ...v, feedUrl }),
        },
        {
            id: 'layout',
            path: `app/${dir}/[slug]/layout.tsx`,
            note: 'Optional, new file. Shows your website\'s own header and footer around these posts.',
            code: POST_LAYOUT,
            when: 'If your blog posts show a header and footer',
        },
        {
            id: 'list',
            path: `app/${dir}/page.tsx`,
            note: `The page that lists your posts: add these two lines where they should appear. If your list is at another address (e.g. app/${dir}s/page.tsx), import from "../${dir}/blog-feed" instead. The page must be a server component (the default); if it starts with "use client", put <BlogFeedList /> in a server component around it.`,
            code: 'import { BlogFeedList } from "./blog-feed";\n\n// inside the page, where the posts should appear:\n<BlogFeedList />\n',
            edit: true,
        },
        {
            id: 'sitemap',
            path: 'app/sitemap.ts',
            note: 'New file, or add the two marked lines to your sitemap if you already have one.',
            code: fill(SITEMAP, v),
            when: 'If your website does not use next-sitemap',
        },
        {
            id: 'next-sitemap',
            path: 'next-sitemap.config.js',
            note: 'next-sitemap picks up the new posts on its own. Add these two lines to its exclude list, so the hidden "no posts yet" page is never listed.',
            code: `"${v.blogPath}/_no-posts",\n"${v.blogPath}/_no-posts/",\n`,
            edit: true,
            when: 'If your website uses next-sitemap',
        },
        {
            id: 'build',
            path: 'package.json',
            note: 'Your build command: put the download in front of it. Keep anything your command already has (e.g. next build --turbopack).',
            code: '"build": "node scripts/fetch-blog-feed.mjs && next build"\n',
            edit: true,
        },
        {
            id: 'ignore',
            path: '.gitignore',
            note: 'Add this line: the downloaded posts are made at build time, not saved in your code.',
            code: 'blog-feed.json\n',
            edit: true,
        },
    ];
    const name = websiteName || 'our website';
    const developerBrief = [
        `# Show our dashboard blog posts on ${name}`,
        '',
        `Our blog posts are written and published from our dashboard. Please connect ${v.site}${v.blogPath} so it shows them, in the site's own design, next to the posts it already has. About an hour, once.`,
        '',
        '## What it does',
        `- Before every build, the site downloads the published posts from a feed.`,
        `- Each post gets its own page at ${v.blogPath}/<post-name>, with its title, description and canonical address, and is added to the blog page and the sitemap.`,
        `- A page the site already has with the same name always wins.`,
        `- If the feed cannot be read, the build stops, so the live site stays as it is.`,
        `- When a post is published, edited or taken down, the dashboard calls the site's deploy hook and the site rebuilds (3 to 5 minutes).`,
        `- Each post page counts its readers for the dashboard (a beacon, no cookies, nothing personal).`,
        '',
        '## Needs',
        '- Next.js 15 or newer with the App Router (app/ or src/app/). Static export (Cloudflare Pages) or server hosting both work.',
        `- The blog in its own folder (app/${dir}). If app/${dir}/[slug] already exists (e.g. a markdown blog), merge the post page below into it.`,
        '- The App Router (not the older pages/ folder). The blog page must be a server component (the default, no "use client" at the top).',
        '- No extra page caching that outlives a deploy (e.g. a Cloudflare Cache Rule with a long Edge TTL on blog pages): otherwise a post taken down or edited keeps showing until that cache expires.',
        '',
        '## Files (paths are inside your app folder: app/ or src/app/)',
        ...files.flatMap((f) => ['', `### ${f.path}${f.when ? ` (${f.when.toLowerCase()})` : ''}`, f.note, '', fence(f.path.endsWith('.json') ? 'json' : f.path.endsWith('.mjs') ? 'js' : f.path.startsWith('.git') ? '' : 'tsx', f.code)]),
        '',
        '## Hosting: one thing',
        'No environment variable is needed: the feed address is in scripts/fetch-blog-feed.mjs.',
        'Create a deploy hook for the main branch and send it to us:',
        '   - Cloudflare Pages: Settings, Builds, Deploy hooks, Add deploy hook',
        '   - Vercel: Settings, Git, Deploy Hooks',
        '   - Netlify: Site configuration, Build & deploy, Build hooks',
        '',
        '## Check it on your computer',
        fence('bash', 'npm run build'),
        `The build prints "blog feed: N post(s) from the dashboard" and makes a page per post under ${v.blogPath}/.`,
    ].join('\n');
    return { ...v, feedUrl, envName: FEED_ENV_NAME, files, developerBrief };
};
