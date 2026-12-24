(() => {
  'use strict';
  const script = document.currentScript;
  const { target, path, label } = script.dataset;
  const host = target ? document.querySelector(target) : document.body;
  if (!host) throw new Error('Spring Agent Kit container missing');
  const url = new URL(path || '../agent', script.src);
  if (url.origin !== location.origin) throw new Error('Expected a same-origin agent URL');
  const frame = document.createElement('iframe');
  frame.title = label || 'Spring Agent Kit';
  frame.style.cssText = 'display:block;width:100%;height:100%;border:0';
  if (target) {
    frame.src = url.href;
    host.append(frame);
    return;
  }
  const button = document.createElement('button');
  button.type = 'button';
  button.setAttribute('aria-label', frame.title);
  button.style.cssText = 'position:fixed;bottom:16px;right:16px;width:52px;height:52px;border-radius:50%;background:#09694f;color:white;box-shadow:0 4px 20px #1233;border:none;cursor:pointer;z-index:2147483646;font:24px system-ui';
  frame.style.cssText += ';position:fixed;bottom:80px;right:16px;width:min(440px,100vw - 32px);height:min(720px,100dvh - 96px);border-radius:20px;box-shadow:0 8px 48px #1234;z-index:2147483645';
  function toggle(open) {
    if (open && !frame.src) frame.src = url.href;
    button.textContent = open ? '×' : '✦';
    frame.style.display = open ? 'block' : 'none';
    if (open && !matchMedia('(prefers-reduced-motion:reduce)').matches) {
      frame.animate?.([{opacity:0, transform:'translateY(8px)'}, {opacity:1, transform:'none'}],
        {duration:200, easing:'ease-out'});
    }
    button.setAttribute('aria-expanded', String(open));
    if (open) frame.focus();
    else if (frame.src) button.focus();
  }
  toggle(false);
  button.onclick = () => toggle(frame.style.display === 'none');
  host.append(button, frame);
})();
