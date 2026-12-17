// Copy buttons for the command blocks. The commands themselves are plain HTML,
// so they can be read and selected without this script; it only adds the button.
// Render functions, not template strings, so Vue never needs eval and the
// Content-Security-Policy can stay strict.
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
    props: { text: String, label: String },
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
            class: 'copy-button inline-flex min-h-11 min-w-11 items-center justify-center rounded-lg border border-edge bg-surface px-3 text-sm font-medium text-ink transition-colors hover:bg-line active:bg-line',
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
    pre.style.paddingRight = '6.5rem';
    var mount = document.createElement('div');
    host.appendChild(mount);
    var label = (pre.getAttribute('aria-label') || 'command').replace(/^./, function (c) { return c.toLowerCase(); });
    Vue.createApp({ render: function () { return h(CopyButton, { text: pre.innerText.trim(), label: label }); } }).mount(mount);
  });
})();
