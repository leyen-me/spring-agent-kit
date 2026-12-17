(function () {
  'use strict';

  var app = document.getElementById('sak-app');
  if (!app) return;

  var api = app.getAttribute('data-api');
  var form = document.getElementById('sak-form');
  var input = document.getElementById('sak-input');
  var sendButton = document.getElementById('sak-send');
  var messages = document.getElementById('sak-messages');
  var welcome = document.getElementById('sak-welcome');
  var status = document.getElementById('sak-status');
  var busy = false;

  function scrollToBottom() {
    messages.scrollTop = messages.scrollHeight;
  }

  function setBusy(value) {
    busy = value;
    sendButton.disabled = value;
    status.textContent = value ? '思考中…' : '就绪';
    status.classList.toggle('sak-busy', value);
  }

  function addMessage(role, text) {
    if (welcome) {
      welcome.remove();
      welcome = null;
    }
    var bubble = document.createElement('div');
    bubble.className = 'sak-msg sak-msg-' + role;
    bubble.textContent = text || '';
    messages.appendChild(bubble);
    scrollToBottom();
    return bubble;
  }

  function parseEvent(raw) {
    var event = 'message';
    var dataLines = [];
    raw.split('\n').forEach(function (line) {
      if (!line || line.charAt(0) === ':') return;
      var idx = line.indexOf(':');
      var field = idx === -1 ? line : line.slice(0, idx);
      var value = idx === -1 ? '' : line.slice(idx + 1);
      if (value.charAt(0) === ' ') value = value.slice(1);
      if (field === 'event') event = value;
      else if (field === 'data') dataLines.push(value);
    });
    if (event === 'message' && dataLines.length === 0) return null;
    return { event: event, data: dataLines.join('\n') };
  }

  async function handleSubmit(text) {
    addMessage('user', text);
    var bubble = addMessage('assistant', '');
    bubble.classList.add('sak-streaming');
    setBusy(true);
    var acc = '';

    try {
      var res = await fetch(api, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Accept': 'text/event-stream' },
        body: JSON.stringify({ message: text })
      });
      if (!res.ok || !res.body) {
        var detail = await res.text();
        throw new Error(detail || ('HTTP ' + res.status));
      }

      var reader = res.body.getReader();
      var decoder = new TextDecoder('utf-8');
      var buffer = '';

      while (true) {
        var chunk = await reader.read();
        if (chunk.done) break;
        buffer += decoder.decode(chunk.value, { stream: true });
        buffer = buffer.replace(/\r\n/g, '\n');

        var sep;
        while ((sep = buffer.indexOf('\n\n')) !== -1) {
          var raw = buffer.slice(0, sep);
          buffer = buffer.slice(sep + 2);
          var ev = parseEvent(raw);
          if (!ev) continue;

          if (ev.event === 'delta') {
            acc += ev.data;
            bubble.textContent = acc;
            scrollToBottom();
          } else if (ev.event === 'error') {
            bubble.classList.add('sak-error');
            bubble.textContent = (acc ? acc + '\n\n' : '') + '出错了：' + ev.data;
            scrollToBottom();
          }
        }
      }
    } catch (err) {
      bubble.classList.add('sak-error');
      bubble.textContent = (acc ? acc + '\n\n' : '') + '请求失败：' + (err && err.message ? err.message : err);
    } finally {
      bubble.classList.remove('sak-streaming');
      setBusy(false);
      scrollToBottom();
      input.focus();
    }
  }

  form.addEventListener('submit', function (e) {
    e.preventDefault();
    if (busy) return;
    var text = input.value.trim();
    if (!text) return;
    input.value = '';
    input.style.height = 'auto';
    handleSubmit(text);
  });

  input.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
      e.preventDefault();
      form.requestSubmit();
    }
  });

  input.addEventListener('input', function () {
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 180) + 'px';
  });

  input.focus();
})();
