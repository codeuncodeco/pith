# The Pith website

The source for pith.codeuncode.com. `Scripts/build-site.py` builds it into `site/`,
which is plain static HTML that works without JavaScript.

| | |
|---|---|
| `layout.html` | The head, header and footer shared by every page |
| `pages/home.html`, `pages/404.html` | Page bodies. `<pith-picture>` and `<pith-keys>` are expanded by the build |
| `../docs/parity.md` | Becomes `/parity/`, so the parity list has one source |
| `og-card.html` | The 1200×630 share card, rendered per page with headless Chrome |
| `screenshots/` | Original app screenshots, from `swift run EditorChecks --snapshots <folder>` |
| `icon-1024.png` | The app icon, from `Resources/AppIcon.icns` |

`site/assets/` holds the hand-written CSS and JS: design tokens (`site.css`), a
no-JavaScript fallback (`fallback.css`) and the copy buttons (`app.js`).

## Build

```sh
python3 -I Scripts/build-site.py            # pages, sitemaps, robots.txt, _headers
python3 -I Scripts/build-site.py --images   # also screenshots, icons and share cards
```

`--images` needs Google Chrome, plus `cwebp` and `avifenc` (`brew install webp libavif`).
The page list at the top of the script drives the pages, `/sitemap/`, `sitemap.xml`,
the share cards and the Content-Security-Policy hashes, so add new pages there.

To preview, serve `site/` with any static server, for example
`python3 -m http.server -d site`.

## Deploy

The site is a Cloudflare Worker with static assets only, configured in `wrangler.jsonc`
at the repository root. `site/_headers` sets the security headers and caching.

```sh
npx wrangler deploy
```

The first deploy asks you to sign in to Cloudflare, and creates the
`pith.codeuncode.com` custom domain in the codeuncode.com zone.

## Styling

Tailwind runs from its CDN build, configured inline in `layout.html`; colours come
from the CSS variables in `site/assets/site.css`, which follow the system's light or
dark appearance. A compiled Tailwind stylesheet would remove the 400 KB runtime and
the need for `fallback.css`.
