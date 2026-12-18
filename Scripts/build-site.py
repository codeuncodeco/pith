#!/usr/bin/env python3
"""Builds the Pith website into site/ from site-src/ and docs/parity.md.

    python3 -I Scripts/build-site.py            pages, sitemaps, headers (fast)
    python3 -I Scripts/build-site.py --images   also screenshots, icons and share cards

One list of pages (PAGES below) drives the HTML pages, the sitemap page,
sitemap.xml, the share images and the CSP hashes, so none of them can drift.
Needs only macOS tools (sips, a Chrome install for share cards) plus cwebp and
avifenc from Homebrew for --images. No Python packages.
"""
import base64, hashlib, html, json, os, re, struct, subprocess, sys, urllib.parse
from datetime import date, datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'site-src')
OUT = os.path.join(ROOT, 'site')
ORIGIN = 'https://pith.codeuncode.com'   # TODO(needs-you): confirm the production domain
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
VUE_VERSION = '3.5.47'
VUE_SRI = 'sha384-W2ojk88ZUPvbiuvpgICaVwPJaPCQ75znd7mMIK7bXKpHI77z7qd+ExTAvIcuXJug'
VERSION = open(os.path.join(ROOT, 'VERSION')).read().strip()

# The single list of public pages. 404 is built but kept out of the sitemaps.
PAGES = [
    dict(slug='home', path='/', source='site-src/pages/home.html',
         title='Pith · A small, fast text editor for the Mac',
         og_title='A small, fast text editor for the Mac',
         description='Pith is a free, open-source native Mac text editor. It opens a 10 MB file in 0.2 seconds, colours 33 languages and does everything Notepad2 did.',
         section='Pith'),
    dict(slug='parity', path='/parity/', source='docs/parity.md',
         title='Every Notepad2 command, mapped to Pith',
         og_title='Every Notepad2 command, mapped to Pith',
         description='Each Notepad2 4.2.25 menu command and command-line switch, where to find it in Pith for Mac, or why it was left out.',
         section='Notepad2 parity'),
    dict(slug='sitemap', path='/sitemap/', source=None,
         title='Sitemap · Pith',
         og_title='Sitemap',
         description='Every page on the Pith website, with a line about each.',
         section='Sitemap'),
]
NOT_FOUND = dict(slug='404', path='/404.html', source='site-src/pages/404.html',
                 title='Page not found · Pith', description='This page does not exist on the Pith website.')

# (label, short label for the phone tab bar, href, icon)
NAV = [('Features', 'Features', '/#features', 'features'), ('Terminal', 'Terminal', '/#command', 'terminal'),
       ('How it works', 'How', '/#how', 'how'), ('Notepad2', 'Notepad2', '/parity/', 'notepad2'),
       ('Install', 'Install', '/#install', 'install')]

# 24×24 outline icons for the tab bar, drawn in currentColor.
NAV_ICONS = {
    'features': '<rect x="3.5" y="3.5" width="7" height="7" rx="2"/><rect x="13.5" y="3.5" width="7" height="7" rx="2"/>'
                '<rect x="3.5" y="13.5" width="7" height="7" rx="2"/><rect x="13.5" y="13.5" width="7" height="7" rx="3.5"/>',
    'terminal': '<rect x="2.5" y="4" width="19" height="16" rx="3"/><path d="m7 9.5 3 2.5-3 2.5M12.5 15h4.5"/>',
    'how': '<path d="m12 3.5 8.5 4.5-8.5 4.5L3.5 8z"/><path d="m3.5 12 8.5 4.5 8.5-4.5"/><path d="m3.5 16 8.5 4.5 8.5-4.5"/>',
    'notepad2': '<path d="M6.5 2.5h7l5 5v12a2 2 0 0 1-2 2h-10a2 2 0 0 1-2-2v-15a2 2 0 0 1 2-2z"/><path d="M13.5 2.5v5h5M8 12.5h8M8 16.5h5"/>',
    'install': '<path d="M12 3.5v11M7.5 10l4.5 4.5 4.5-4.5"/><path d="M4 16.5v1.5a2.5 2.5 0 0 0 2.5 2.5h11a2.5 2.5 0 0 0 2.5-2.5v-1.5"/>',
}

KEY_NAMES = {'⌘': 'Command', '⌥': 'Option', '⇧': 'Shift', '⌃': 'Control', '[': 'left bracket',
             ']': 'right bracket', '/': 'slash', '=': 'equals', '-': 'minus', '+': 'plus', ',': 'comma',
             ';': 'semicolon', '.': 'full stop', '↑': 'up arrow', '↓': 'down arrow', '←': 'left arrow',
             '→': 'right arrow', '⇥': 'Tab', '↩': 'Return', '⎋': 'Escape', '⌫': 'Delete'}

# Screenshots: name -> 1x display width. Each gets 1x and 2x in AVIF, WebP and JPEG.
SHOTS = {'html': 840}
SHOT_SIZES = {
    'html': '(min-width: 60rem) 56rem, calc(100vw - 2.5rem)',
}


def read(rel):
    with open(os.path.join(ROOT, rel), encoding='utf-8') as f:
        return f.read()


def write(rel, text):
    path = os.path.join(OUT, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(text)


def last_changed(rel):
    """The date the source last changed: its last commit, or its modification time if uncommitted."""
    if not rel:
        return None
    path = os.path.join(ROOT, rel)
    dirty = subprocess.run(['git', 'status', '--porcelain', '--', rel], cwd=ROOT, capture_output=True, text=True).stdout.strip()
    if not dirty:
        out = subprocess.run(['git', 'log', '-1', '--format=%cs', '--', rel], cwd=ROOT, capture_output=True, text=True).stdout.strip()
        if out:
            return out
    return date.fromtimestamp(os.path.getmtime(path)).isoformat()


def human_date(iso):
    d = datetime.strptime(iso, '%Y-%m-%d')
    return f'{d.day} {d.strftime("%B %Y")}'


# ---------------------------------------------------------------------------
# Small HTML helpers

def keys(text):
    """⇧⌘K → one visible <kbd> per key, and a spoken equivalent."""
    mods = re.match(r'[⌃⌥⇧⌘]*', text).group(0)
    rest = text[len(mods):]
    caps = list(mods) + ([rest] if rest else [])
    spoken = ' '.join(KEY_NAMES.get(c, c) for c in caps)
    visible = ''.join(f'<kbd>{html.escape(c)}</kbd>' for c in caps)
    return (f'<span class="inline-flex gap-1 align-middle" aria-hidden="true">{visible}</span>'
            f'<span class="sr-only">{html.escape(spoken)}</span>')


# Demo videos, made by Scripts/make-demos.sh. Each has a light and a dark
# recording; CSS shows the one for the current scheme and app.js plays it.
DEMO_LABELS = {'code': 'Typing HTML in Pith', 'lines': 'Sorting and moving lines in Pith',
               'columns': 'Typing on several lines at once in Pith', 'find': 'Find and replace with a regular expression in Pith'}


def demo(name, caption, cls, eager):
    cap_id = f'demo-{name}-caption'
    videos = ''.join(
        f'<video data-scheme="{scheme}" width="1520" height="952" muted loop playsinline controls preload="none" '
        f'poster="/media/{name}-{scheme}.webp" aria-label="{html.escape(DEMO_LABELS[name])}, a silent demo" aria-describedby="{cap_id}">'
        f'<source src="/media/{name}-{scheme}.mp4" type="video/mp4"></video>'
        for scheme in ('light', 'dark'))
    return (f'<figure class="{cls}"{" data-eager" if eager else ""}>'
            f'<div class="demo-frame shadow-window dark:shadow-window-dark" data-demo>{videos}</div>'
            f'<figcaption class="mt-4 flex items-start gap-4"><span data-demo-control class="empty:hidden"></span>'
            f'<span id="{cap_id}" class="max-w-prose pt-0.5 text-[0.95rem] text-muted">{caption}</span></figcaption></figure>')


def picture(name, w, h, alt, cls, eager):
    def srcset(scheme, ext):
        return f'/img/{name}-{scheme}-{w}.{ext} {w}w, /img/{name}-{scheme}-{w * 2}.{ext} {w * 2}w'
    sizes = SHOT_SIZES[name]
    dark = '(prefers-color-scheme: dark)'
    parts = ['<picture>']
    for ext, mime in (('avif', 'image/avif'), ('webp', 'image/webp'), ('jpg', 'image/jpeg')):
        parts.append(f'<source media="{dark}" type="{mime}" srcset="{srcset("dark", ext)}" sizes="{sizes}">')
    for ext, mime in (('avif', 'image/avif'), ('webp', 'image/webp')):
        parts.append(f'<source type="{mime}" srcset="{srcset("light", ext)}" sizes="{sizes}">')
    loading = 'fetchpriority="high" decoding="async"' if eager else 'loading="lazy" decoding="async"'
    parts.append(f'<img src="/img/{name}-light-{w}.jpg" srcset="{srcset("light", "jpg")}" sizes="{sizes}" '
                 f'width="{w}" height="{h}" alt="{html.escape(alt)}" class="{cls} h-auto" {loading}>')
    parts.append('</picture>')
    return ''.join(parts)


def expand_components(body):
    def pic(m):
        attrs = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
        eager = re.search(r'\beager\b', m.group(1)) is not None
        return picture(attrs['name'], int(attrs['w']), int(attrs['h']), html.unescape(attrs['alt']), attrs.get('class', ''), eager)
    body = re.sub(r'<pith-picture\s(.*?)></pith-picture>', pic, body, flags=re.S)
    def dem(m):
        attrs = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
        return demo(re.search(r'name="(\w+)"', m.group(1)).group(1), m.group(2), attrs.get('class', ''), re.search(r'\beager\b', m.group(1)) is not None)
    body = re.sub(r'<pith-demo\s(.*?)>(.*?)</pith-demo>', dem, body, flags=re.S)
    body = re.sub(r'<pith-keys>(.*?)</pith-keys>', lambda m: keys(m.group(1)), body)
    return body


def nav_html(current_path):
    """The main nav. On phones it is a tab bar fixed to the bottom of the screen,
    with icons and short labels; from md up it sits in the header as plain links.
    One list either way, so assistive tech meets it once."""
    items = []
    for label, short, href, icon in NAV:
        current = ' aria-current="page"' if href == current_path else ''
        svg = (f'<svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" stroke-width="1.75" '
               f'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">{NAV_ICONS[icon]}</svg>')
        text = (f'<span class="tab-label">{label}</span>' if short == label else
                f'<span class="tab-label md:hidden">{short}</span><span class="tab-label hidden md:inline">{label}</span>')
        items.append(
            f'          <li class="min-w-0"><a class="group flex min-h-14 flex-col items-center justify-center gap-0.5 rounded-xl px-1 '
            f'text-[0.6875rem] font-medium text-muted transition-colors hover:text-ink md:min-h-11 md:flex-row md:px-3 md:text-[0.95rem] '
            f'md:font-normal [&[aria-current]]:text-ink md:[&[aria-current]]:font-semibold" href="{href}"{current}>'
            f'<span class="tab-icon flex h-8 w-14 items-center justify-center rounded-full transition-colors '
            f'group-[[aria-current]]:bg-accent/15 group-[[aria-current]]:text-link md:hidden">{svg}</span>{text}</a></li>')
    return '\n'.join(items)


def meta_html(page):
    if page['slug'] == '404':
        return '  <meta name="robots" content="noindex">'
    url = ORIGIN + page['path']
    image = f"{ORIGIN}/og/{page['slug']}.png"
    alt = f"Pith share card: {page['og_title']}. Beside it, a Pith window editing an HTML file."
    e = html.escape
    return '\n'.join([
        f'  <link rel="canonical" href="{url}">',
        '  <meta property="og:type" content="website">',
        '  <meta property="og:site_name" content="Pith">',
        f'  <meta property="og:title" content="{e(page["og_title"])}">',
        f'  <meta property="og:description" content="{e(page["description"])}">',
        f'  <meta property="og:url" content="{url}">',
        '  <meta property="og:locale" content="en_GB">',
        f'  <meta property="og:image" content="{image}">',
        '  <meta property="og:image:width" content="1200">',
        '  <meta property="og:image:height" content="630">',
        '  <meta property="og:image:type" content="image/png">',
        f'  <meta property="og:image:alt" content="{e(alt)}">',
        '  <meta name="twitter:card" content="summary_large_image">',
        f'  <meta name="twitter:image:alt" content="{e(alt)}">',
        '  <!-- TODO(needs-you): add <meta name="twitter:site" content="@handle"> if there is an X account. -->',
    ])


def jsonld_html(page, body):
    if page['slug'] == '404':
        return ''
    url = ORIGIN + page['path']
    org = {'@type': 'Organization', '@id': 'https://codeuncode.com/#organization',
           'name': 'codeuncode', 'url': 'https://codeuncode.com/'}   # TODO(needs-you): confirm the organisation's name
    graph = []
    if page['slug'] == 'home':
        graph += [
            {'@type': 'WebSite', '@id': ORIGIN + '/#website', 'url': ORIGIN + '/', 'name': 'Pith',
             'inLanguage': 'en-GB', 'publisher': {'@id': org['@id']}},
            org,
            {'@type': 'SoftwareApplication', '@id': ORIGIN + '/#app', 'name': 'Pith', 'url': ORIGIN + '/',
             'description': page['description'], 'applicationCategory': 'DeveloperApplication',
             'operatingSystem': 'macOS 14 or later', 'processorRequirements': 'Apple silicon or Intel',
             'softwareVersion': VERSION, 'fileSize': '3.3 MB',
             'offers': {'@type': 'Offer', 'price': '0', 'priceCurrency': 'USD'},
             'license': 'https://opensource.org/license/bsd-3-clause',
             'screenshot': ORIGIN + '/img/html-light-1680.jpg',
             'sameAs': ['https://github.com/codeuncodeco/pith'],
             'publisher': {'@id': org['@id']}},
        ]
        faqs = []
        for block in re.findall(r'<div data-faq>(.*?)</div>\s*</div>', body, flags=re.S):
            q = re.search(r'<h3[^>]*>(.*?)</h3>', block, flags=re.S)
            a = block[q.end():] if q else ''
            text = lambda s: re.sub(r'\s+', ' ', html.unescape(re.sub(r'<[^>]+>', '', s))).strip()
            if q:
                faqs.append({'@type': 'Question', 'name': text(q.group(1)),
                             'acceptedAnswer': {'@type': 'Answer', 'text': text(a)}})
        if faqs:
            graph.append({'@type': 'FAQPage', '@id': url + '#how', 'mainEntity': faqs})
    else:
        graph.append({'@type': 'WebPage', '@id': url, 'url': url, 'name': page['og_title'],
                      'description': page['description'], 'inLanguage': 'en-GB',
                      'dateModified': page['updated'], 'isPartOf': {'@id': ORIGIN + '/#website'}})
        graph.append({'@type': 'BreadcrumbList', 'itemListElement': [
            {'@type': 'ListItem', 'position': 1, 'name': 'Pith', 'item': ORIGIN + '/'},
            {'@type': 'ListItem', 'position': 2, 'name': page['section'], 'item': url}]})
    data = json.dumps({'@context': 'https://schema.org', '@graph': graph}, ensure_ascii=False, indent=2)
    return '  <script type="application/ld+json">\n' + data.replace('</', '<\\/') + '\n  </script>'


def preload_html(body):
    """The first demo's poster is the biggest thing in view on arrival, so fetch it early."""
    m = re.search(r'<figure[^>]*data-eager.*?poster="(/media/[\w-]+)-light\.webp"', body, flags=re.S)
    if not m:
        return ''
    return '\n'.join(f'  <link rel="preload" as="image" href="{m.group(1)}-{s}.webp" type="image/webp" media="(prefers-color-scheme: {s})" fetchpriority="high">'
                     for s in ('light', 'dark'))


def render(page, body):
    layout = read('site-src/layout.html')
    body = expand_components(body)
    values = {
        'title': html.escape(page['title']), 'description': html.escape(page['description']),
        'meta': meta_html(page), 'jsonld': jsonld_html(page, body), 'nav': nav_html(page['path']),
        'main': body, 'updated_iso': page['updated'], 'updated_text': human_date(page['updated']),
        'vue_version': VUE_VERSION, 'vue_sri': VUE_SRI, 'preload': preload_html(body),
    }
    return re.sub(r'\{\{(\w+)\}\}', lambda m: values[m.group(1)], layout)


# ---------------------------------------------------------------------------
# docs/parity.md → HTML. Handles exactly what that file uses: headings,
# paragraphs, pipe tables, bullet lists, one code fence, and inline code,
# bold and links.

LINK = 'text-link underline underline-offset-2 hover:no-underline'
KEYS_RE = re.compile(r'[⌃⌥⇧⌘]+(?:F[0-9]{1,2}\b|[A-Z0-9]|[\[\]/=\-+,;.]|↑|↓|←|→|⇥|↩|⎋|⌫)')


def slugify(text):
    return re.sub(r'[^a-z0-9]+', '-', re.sub(r'<[^>]+>', '', text).lower()).strip('-')


def inline(text):
    out = []
    for i, part in enumerate(re.split(r'(`[^`]*`)', text)):
        if i % 2:
            out.append(f'<code class="font-mono text-[0.9em] text-ink">{html.escape(part[1:-1])}</code>')
            continue
        s = html.escape(part, quote=False)
        s = re.sub(r'\*\*(.+?)\*\*', r'<strong class="font-semibold text-ink">\1</strong>', s)
        s = re.sub(r'\[([^\]]+)\]\(([^)]+)\)', lambda m: f'<a class="{LINK}" href="{m.group(2)}">{m.group(1)}</a>', s)
        s = KEYS_RE.sub(lambda m: keys(m.group(0)), s)
        s = s.replace('✓', '<span aria-hidden="true">✓</span><span class="sr-only">In Pith:</span>')
        s = re.sub(r'(^|>)\s*–', r'\1<span aria-hidden="true">–</span><span class="sr-only">Left out:</span>', s)
        out.append(s)
    return ''.join(out)


def markdown(md):
    lines = md.split('\n')
    out, toc, i = [], [], 0
    heading = ''
    para = []

    def flush():
        if para:
            out.append(f'<p class="mt-4 max-w-prose text-muted">{inline(" ".join(para))}</p>')
            para.clear()

    while i < len(lines):
        line = lines[i]
        if line.startswith('```'):
            flush()
            code = []
            i += 1
            while not lines[i].startswith('```'):
                code.append(lines[i]); i += 1
            out.append('<pre data-copy class="mt-4 overflow-x-auto rounded-xl border border-line bg-surface p-4 font-mono text-sm" '
                       f'tabindex="0" aria-label="Command"><code>{html.escape(chr(10).join(code))}</code></pre>')
        elif m := re.match(r'(#{1,3}) (.*)', line):
            flush()
            level, text = len(m.group(1)), m.group(2)
            heading = text
            hid = slugify(text)
            cls = {1: 'text-4xl font-bold leading-tight tracking-tight sm:text-5xl',
                   2: 'mt-16 scroll-mt-6 border-t border-line pt-10 text-3xl font-bold tracking-tight',
                   3: 'mt-10 scroll-mt-6 text-xl font-semibold'}[level]
            out.append(f'<h{level} id="{hid}" class="{cls}">{inline(text)}</h{level}>')
            if level == 2:
                toc.append((hid, text))
        elif line.startswith('|'):
            flush()
            rows = []
            while i < len(lines) and lines[i].startswith('|'):
                cells = [c.strip() for c in lines[i].strip().strip('|').split('|')]
                if not all(re.fullmatch(r':?-+:?', c) for c in cells):
                    rows.append(cells)
                i += 1
            i -= 1
            cid = f'table-{slugify(heading)}-{len(out)}'
            head = ''.join(f'<th scope="col" class="px-4 py-3 font-semibold">{inline(c)}</th>' for c in rows[0])
            body = ''.join('<tr>' + f'<th scope="row" class="px-4 py-3 align-top font-normal text-ink">{inline(r[0])}</th>'
                           + ''.join(f'<td class="px-4 py-3 align-top text-muted">{inline(c)}</td>' for c in r[1:]) + '</tr>'
                           for r in rows[1:])
            out.append(f'<div class="relative mt-6 overflow-x-auto rounded-2xl border border-line" role="region" aria-labelledby="{cid}" tabindex="0">'
                       f'<table class="w-full min-w-[34rem] text-left text-[0.95rem]">'
                       f'<caption id="{cid}" class="sr-only">{html.escape(heading)}: Notepad2 commands and their place in Pith</caption>'
                       f'<thead class="bg-surface text-sm text-muted"><tr>{head}</tr></thead>'
                       f'<tbody class="divide-y divide-line">{body}</tbody></table></div>')
        elif line.startswith('- '):
            flush()
            items = []
            while i < len(lines) and lines[i].startswith(('- ', '  ')):
                if lines[i].startswith('- '):
                    items.append(lines[i][2:])
                else:
                    items[-1] += ' ' + lines[i].strip()
                i += 1
            i -= 1
            out.append('<ul class="mt-4 max-w-prose list-disc space-y-1 pl-6 text-muted">'
                       + ''.join(f'<li>{inline(t)}</li>' for t in items) + '</ul>')
        elif not line.strip():
            flush()
        else:
            para.append(line.strip())
        i += 1
    flush()
    return out, toc


def parity_body():
    blocks, toc = markdown(read('docs/parity.md'))
    h1, rest = blocks[0], blocks[1:]
    # Put the intro paragraphs right under the title, then the jump links.
    intro = []
    while rest and rest[0].startswith('<p'):
        intro.append(rest.pop(0))
    jump = ('<nav aria-labelledby="toc-title" class="mt-8 rounded-2xl border border-line bg-surface p-5">'
            '<h2 id="toc-title" class="text-sm font-semibold uppercase tracking-wider text-muted">On this page</h2>'
            '<ul class="mt-2 flex flex-wrap gap-x-1 gap-y-1">'
            + ''.join(f'<li><a class="inline-flex min-h-11 items-center rounded-lg px-3 {LINK}" href="#{hid}">{inline(t)}</a></li>' for hid, t in toc)
            + '</ul></nav>')
    crumbs = ('<nav aria-label="Breadcrumb" class="mb-6 text-sm text-muted"><ol class="flex flex-wrap gap-2">'
              f'<li><a class="{LINK}" href="/">Pith</a><span aria-hidden="true" class="ml-2">/</span></li>'
              '<li aria-current="page">Notepad2 parity</li></ol></nav>')
    return ('    <article class="mx-auto max-w-4xl px-5 py-14 sm:px-8 sm:py-20">\n'
            + crumbs + h1 + ''.join(intro) + jump + '\n' + '\n'.join(rest) + '\n    </article>')


def sitemap_body():
    entries = ''.join(
        f'<li class="py-4"><a class="text-lg font-semibold {LINK}" href="{p["path"]}">{html.escape(p["og_title"] if p["slug"] != "home" else "Pith, a small, fast text editor for the Mac")}</a>'
        f'<p class="mt-1 max-w-prose text-muted">{html.escape(p["description"])}</p>'
        f'<p class="mt-1 text-sm text-muted">Updated <time datetime="{p["updated"]}">{human_date(p["updated"])}</time></p></li>'
        for p in PAGES)
    home_sections = ''.join(
        f'<li><a class="inline-flex min-h-11 items-center {LINK}" href="/#{hid}">{label}</a></li>'
        for hid, label in [('features', 'What it does'), ('how', 'How it works'), ('shortcuts', 'Shortcuts worth learning'),
                           ('command', 'Open files from Terminal'), ('notepad2', 'Made for Notepad2 fans'), ('install', 'Install')])
    return ('    <section aria-labelledby="sm-title" class="mx-auto max-w-4xl px-5 py-14 sm:px-8 sm:py-20">\n'
            '<h1 id="sm-title" class="text-4xl font-bold tracking-tight sm:text-5xl">Sitemap</h1>'
            '<p class="mt-4 max-w-prose text-lg text-muted">Every page on this site, with a line about each.</p>'
            '<nav aria-label="Sitemap" class="mt-10">'
            '<h2 id="sm-pages" class="text-2xl font-bold tracking-tight">Pages</h2>'
            f'<ul aria-labelledby="sm-pages" class="mt-2 divide-y divide-line">{entries}</ul>'
            '<h2 id="sm-home" class="mt-12 text-2xl font-bold tracking-tight">Sections of the home page</h2>'
            f'<ul aria-labelledby="sm-home" class="mt-2">{home_sections}</ul>'
            '</nav>\n    </section>')


def sitemap_xml():
    urls = ''.join(f'  <url>\n    <loc>{ORIGIN}{p["path"]}</loc>\n    <lastmod>{p["updated"]}</lastmod>\n  </url>\n' for p in PAGES)
    return ('<?xml version="1.0" encoding="UTF-8"?>\n<?xml-stylesheet type="text/css" href="/sitemap.css"?>\n'
            f'<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n{urls}</urlset>\n')


def csp_hashes():
    hashes = set()
    for name in ['index.html', 'parity/index.html', 'sitemap/index.html', '404.html']:
        text = open(os.path.join(OUT, name), encoding='utf-8').read()
        for script in re.findall(r'<script>(.*?)</script>', text, flags=re.S):
            hashes.add("'sha256-" + base64.b64encode(hashlib.sha256(script.encode()).digest()).decode() + "'")
    return ' '.join(sorted(hashes))


def headers():
    csp = '; '.join([
        "default-src 'self'",
        f"script-src 'self' https://cdn.tailwindcss.com https://cdn.jsdelivr.net {csp_hashes()}",
        "style-src 'self' 'unsafe-inline'",   # Tailwind's CDN build injects a <style> element
        "img-src 'self' data:",
        "font-src 'self'",
        "connect-src 'self'",
        "manifest-src 'self'",
        "object-src 'none'",
        "base-uri 'self'",
        "form-action 'self'",
        "frame-ancestors 'none'",
        'upgrade-insecure-requests',
    ])
    return f"""# Cloudflare static asset headers. Generated by Scripts/build-site.py; edit that instead.
# TODO(needs-you): once HTTPS on pith.codeuncode.com is confirmed stable, add
# Strict-Transport-Security: max-age=31536000 below, or turn on HSTS for the zone in Cloudflare.
/*
  Content-Security-Policy: {csp}
  X-Content-Type-Options: nosniff
  Referrer-Policy: strict-origin-when-cross-origin
  Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=(), usb=(), browsing-topics=()
  X-Frame-Options: DENY
  Cross-Origin-Opener-Policy: same-origin

/img/*
  Cache-Control: public, max-age=604800

/og/*
  Cache-Control: public, max-age=604800

/media/*
  Cache-Control: public, max-age=604800

/assets/*
  Cache-Control: public, max-age=3600

/sitemap.xml
  Content-Type: application/xml; charset=utf-8
"""


ROBOTS = f"""# TODO(needs-you): decide which AI crawlers may read this site (search, user
# fetches, training). Nothing AI-specific is set, so every crawler is allowed.
User-agent: *
Allow: /

Sitemap: {ORIGIN}/sitemap.xml
"""

MANIFEST = {
    'name': 'Pith', 'short_name': 'Pith',
    'description': 'A small, fast text editor for the Mac.',
    'start_url': '/', 'scope': '/', 'display': 'browser', 'lang': 'en-GB',
    'background_color': '#ffffff', 'theme_color': '#ffffff',
    'icons': [
        {'src': '/icon-192.png', 'sizes': '192x192', 'type': 'image/png', 'purpose': 'any'},
        {'src': '/icon-512.png', 'sizes': '512x512', 'type': 'image/png', 'purpose': 'any'},
        {'src': '/icon-maskable-512.png', 'sizes': '512x512', 'type': 'image/png', 'purpose': 'maskable'},
    ],
}

SITEMAP_CSS = """/* Theme for sitemap.xml when a person opens it. Crawlers ignore this file.
   Same tokens as assets/site.css. CSS can't make these addresses clickable;
   the page for people is /sitemap/. */
:root {
  color-scheme: light dark;
  --bg: #ffffff; --fg: #24262b; --muted: #5a606a; --line: #e4e6ea; --accent: #2459b3;
  display: block;
  max-width: 60rem;
  margin: 0 auto;
  padding: 2rem 1.25rem 4rem;
  background: var(--bg);
  color: var(--fg);
  font: 1rem/1.5 system-ui, -apple-system, "Segoe UI", sans-serif;
}
@media (prefers-color-scheme: dark) {
  :root { --bg: #161719; --fg: #e6e7ea; --muted: #a0a6af; --line: #2c2e33; --accent: #86aef0; }
}
:root::before { content: "Pith sitemap"; display: block; font-size: 2rem; font-weight: 700; line-height: 1.2; }
:root::after {
  content: "This file lists the pages for search engines. The version for people, with links, is at /sitemap/";
  display: block; margin-top: 2rem; color: var(--muted);
}
url, sitemap {
  display: flex; flex-wrap: wrap; justify-content: space-between; gap: 0.25rem 1.5rem;
  padding: 0.75rem 0; border-bottom: 1px solid var(--line);
}
url:first-of-type, sitemap:first-of-type { margin-top: 1.5rem; border-top: 1px solid var(--line); }
url > *, sitemap > * { display: none; }
url > loc, sitemap > loc { display: block; overflow-wrap: anywhere; color: var(--accent); }
url > lastmod, sitemap > lastmod { display: block; color: var(--muted); font-variant-numeric: tabular-nums; white-space: nowrap; }
url > lastmod::before, sitemap > lastmod::before { content: "Updated "; }
"""


# ---------------------------------------------------------------------------
# Images

def run(*args):
    subprocess.run(args, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def chrome_shot(url, out, width, height):
    run(CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
        '--no-first-run', '--no-default-browser-check', '--user-data-dir=/tmp/pith-site-chrome',
        '--allow-file-access-from-files', f'--window-size={width},{height}', f'--screenshot={out}', url)


def build_images():
    img = os.path.join(OUT, 'img')
    os.makedirs(img, exist_ok=True)
    for name, w in SHOTS.items():
        for scheme in ('light', 'dark'):
            src = os.path.join(SRC, 'screenshots', f'{name}-{scheme}.png')
            for width in (w, w * 2):
                base = os.path.join(img, f'{name}-{scheme}-{width}')
                png = base + '.tmp.png'
                run('sips', '--resampleWidth', str(width), src, '--out', png)
                run('sips', '-s', 'format', 'jpeg', '-s', 'formatOptions', '82', png, '--out', base + '.jpg')
                run('cwebp', '-quiet', '-q', '84', '-m', '6', png, '-o', base + '.webp')
                run('avifenc', '-q', '72', '-s', '4', png, base + '.avif')
                os.remove(png)

    icon = os.path.join(SRC, 'icon-1024.png')
    for size, name in ((192, 'icon-192.png'), (512, 'icon-512.png')):
        run('sips', '-z', str(size), str(size), icon, '--out', os.path.join(OUT, name))
    # Opaque icons with room around them, for iOS and for maskable launchers.
    for size, scale, name in ((180, '96%', 'apple-touch-icon.png'), (512, '74%', 'icon-maskable-512.png')):
        page = os.path.join(SRC, f'.icon-{size}.html')
        with open(page, 'w') as f:
            f.write('<!doctype html><style>html,body{margin:0;width:100vw;height:100vh;background:#f5f6f8;display:grid;place-items:center}'
                    f'img{{width:{scale}}}</style><body><img src="icon-1024.png" alt=""></body>')
        chrome_shot('file://' + page, os.path.join(OUT, name), size, size)
        os.remove(page)

    # favicon.ico holding PNGs at 16, 32 and 48 pixels.
    entries = []
    for size in (16, 32, 48):
        tmp = os.path.join(OUT, f'.fav-{size}.png')
        run('sips', '-z', str(size), str(size), icon, '--out', tmp)
        entries.append((size, open(tmp, 'rb').read()))
        os.remove(tmp)
    header = struct.pack('<HHH', 0, 1, len(entries))
    offset = 6 + 16 * len(entries)
    directory, blobs = b'', b''
    for size, data in entries:
        directory += struct.pack('<BBBBHHII', size % 256, size % 256, 0, 0, 1, 32, len(data), offset + len(blobs))
        blobs += data
    with open(os.path.join(OUT, 'favicon.ico'), 'wb') as f:
        f.write(header + directory + blobs)

    os.makedirs(os.path.join(OUT, 'og'), exist_ok=True)
    for page in PAGES:
        query = urllib.parse.urlencode({'title': page['og_title']})
        chrome_shot('file://' + os.path.join(SRC, 'og-card.html') + '?' + query,
                    os.path.join(OUT, 'og', page['slug'] + '.png'), 1200, 630)


# ---------------------------------------------------------------------------

def main():
    for page in PAGES + [NOT_FOUND]:
        page['updated'] = last_changed(page['source']) or ''
    newest = max(p['updated'] for p in PAGES if p['updated'])
    for page in PAGES + [NOT_FOUND]:
        page['updated'] = page['updated'] or newest

    write('index.html', render(PAGES[0], read('site-src/pages/home.html')))
    write('parity/index.html', render(PAGES[1], parity_body()))
    write('sitemap/index.html', render(PAGES[2], sitemap_body()))
    write('404.html', render(NOT_FOUND, read('site-src/pages/404.html')))
    write('sitemap.xml', sitemap_xml())
    write('sitemap.css', SITEMAP_CSS)
    write('robots.txt', ROBOTS)
    write('site.webmanifest', json.dumps(MANIFEST, indent=2) + '\n')
    write('_headers', headers())
    if '--images' in sys.argv:
        build_images()
    print('Built', OUT)


if __name__ == '__main__':
    main()
