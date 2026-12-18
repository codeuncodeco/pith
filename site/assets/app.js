// Small enhancements on plain HTML: copy buttons for the command blocks, and
// play/pause for the demo videos. Everything works, more plainly, without this script.
// Render functions, not template strings, so Vue never needs eval and the
// Content-Security-Policy can stay strict.
// The nav marks the section being read, so the phone tab bar works like an
// app's. Plain DOM: it doesn't need Vue, and the links work the same without it.
(function () {
  'use strict';
  var links = document.querySelectorAll('[data-site-nav] a[href^="/#"]');
  if (!links.length || !('IntersectionObserver' in window) || location.pathname !== '/') return;
  var byId = {};
  links.forEach(function (a) { byId[a.getAttribute('href').slice(2)] = a; });
  function mark(id) {
    links.forEach(function (a) {
      if (a === byId[id]) a.setAttribute('aria-current', 'true'); else a.removeAttribute('aria-current');
    });
  }
  var observer = new IntersectionObserver(function (entries) {
    entries.forEach(function (e) { if (e.isIntersecting) mark(e.target.id); });
  }, { rootMargin: '-40% 0px -55% 0px' });
  Object.keys(byId).forEach(function (id) { var el = document.getElementById(id); if (el) observer.observe(el); });
  // Above the first section, nothing is marked.
  var first = document.getElementById(Object.keys(byId)[0]);
  window.addEventListener('scroll', function () {
    if (first && first.getBoundingClientRect().top > window.innerHeight * 0.45) mark(null);
  }, { passive: true });
})();

(function () {
  'use strict';
  if (!window.Vue) return;
  var h = Vue.h, ref = Vue.ref;

  function copyText(text) {
    if (navigator.clipboard && window.isSecureContext) return navigator.clipboard.writeText(text);
    return new Promise(function (resolve, reject) {
      var area = document.createElement('textarea');
      area.value = text;
      area.setAttribute('readonly', '');
      area.style.position = 'fixed';
      area.style.opacity = '0';
      document.body.appendChild(area);
      area.select();
      var ok = false;
      try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
      document.body.removeChild(area);
      ok ? resolve() : reject(new Error('copy failed'));
    });
  }

  var CopyButton = {
    props: { text: String, label: String, dark: Boolean },
    setup: function (props) {
      var state = ref('idle'); // idle, copied, failed
      var timer = null;
      function copy() {
        copyText(props.text).then(function () { state.value = 'copied'; },
                                  function () { state.value = 'failed'; });
        clearTimeout(timer);
        timer = setTimeout(function () { state.value = 'idle'; }, 2500);
      }
      return function () {
        var word = state.value === 'copied' ? 'Copied' : state.value === 'failed' ? 'Press ⌘C to copy' : 'Copy';
        return [
          h('button', {
            type: 'button',
            class: 'copy-button inline-flex min-h-11 min-w-11 items-center justify-center rounded-full px-4 text-sm font-medium transition-colors ' +
              (props.dark ? 'bg-white/10 text-term-ink ring-1 ring-inset ring-white/25 hover:bg-white/20 active:bg-white/25'
                          : 'bg-surface text-ink ring-1 ring-inset ring-edge hover:bg-line active:bg-line'),
            'aria-label': state.value === 'idle' ? 'Copy ' + props.label : word,
            onClick: copy,
          }, word),
          // Announced to screen readers once, after each copy.
          h('span', { class: 'sr-only', role: 'status' },
            state.value === 'copied' ? 'Copied to the clipboard' : state.value === 'failed' ? 'Could not copy. Select the text and press Command C.' : ''),
        ];
      };
    },
  };

  document.querySelectorAll('pre[data-copy]').forEach(function (pre) {
    var host = document.createElement('div');
    host.className = 'copy-host';
    pre.parentNode.insertBefore(host, pre);
    host.appendChild(pre);
    var mount = document.createElement('div');
    host.appendChild(mount);
    var label = (pre.getAttribute('aria-label') || 'command').replace(/^./, function (c) { return c.toLowerCase(); });
    var dark = !!pre.closest('.term');
    Vue.createApp({ render: function () { return h(CopyButton, { text: pre.innerText.trim(), label: label, dark: dark }); } }).mount(mount);
  });

  // Demos. Without this script each video has the browser's own controls.
  // With it, the video for the current colour scheme plays on its own while
  // it's on screen, unless the visitor asks for less motion, and a Pause or
  // Play button beside the caption is always there (WCAG 2.2.2).
  var lessMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
  var darkScheme = window.matchMedia('(prefers-color-scheme: dark)');

  var DemoToggle = {
    props: { frame: Object },
    setup: function (props) {
      var videos = Array.prototype.slice.call(props.frame.querySelectorAll('video'));
      var playing = ref(false);
      var wanted = !lessMotion.matches;   // what the visitor wants: false once they press Pause
      var visible = false;
      videos.forEach(function (v) { v.removeAttribute('controls'); });

      function current() {
        var scheme = darkScheme.matches ? 'dark' : 'light';
        return videos.filter(function (v) { return v.dataset.scheme === scheme; })[0] || videos[0];
      }
      function sync() {
        var active = current();
        videos.forEach(function (v) { if (v !== active && !v.paused) v.pause(); });
        if (wanted && visible) {
          if (active.preload !== 'auto') active.preload = 'auto';
          var p = active.play();
          if (p && p.catch) p.catch(function () { playing.value = false; });
          playing.value = true;
        } else {
          active.pause();
          playing.value = false;
        }
      }
      new IntersectionObserver(function (entries) {
        visible = entries[0].isIntersecting;
        sync();
      }, { threshold: 0.35 }).observe(props.frame);
      darkScheme.addEventListener('change', sync);
      lessMotion.addEventListener('change', function () { if (lessMotion.matches) { wanted = false; sync(); } });

      function toggle() { wanted = !playing.value; if (wanted) visible = true; sync(); }
      var pauseIcon = function () { return h('svg', { viewBox: '0 0 16 16', width: 14, height: 14, 'aria-hidden': 'true', fill: 'currentColor' },
        [h('rect', { x: 3, y: 2, width: 3.5, height: 12, rx: 1 }), h('rect', { x: 9.5, y: 2, width: 3.5, height: 12, rx: 1 })]); };
      var playIcon = function () { return h('svg', { viewBox: '0 0 16 16', width: 14, height: 14, 'aria-hidden': 'true', fill: 'currentColor' },
        [h('path', { d: 'M4 2.5v11a1 1 0 0 0 1.5.86l9-5.5a1 1 0 0 0 0-1.72l-9-5.5A1 1 0 0 0 4 2.5z' })]); };
      return function () {
        return h('button', {
          type: 'button',
          class: 'inline-flex min-h-11 shrink-0 items-center gap-2 rounded-full px-4 text-sm font-semibold text-ink ring-1 ring-inset ring-edge transition-colors hover:bg-ink/5 active:bg-ink/10 demo-toggle',
          'aria-label': (playing.value ? 'Pause' : 'Play') + ' the demo',
          onClick: toggle,
        }, [playing.value ? pauseIcon() : playIcon(), playing.value ? 'Pause' : 'Play']);
      };
    },
  };

  document.querySelectorAll('[data-demo]').forEach(function (frame) {
    var mount = frame.parentNode.querySelector('[data-demo-control]');
    if (!mount || !('IntersectionObserver' in window)) return;
    Vue.createApp({ render: function () { return h(DemoToggle, { frame: frame }); } }).mount(mount);
  });
})();
