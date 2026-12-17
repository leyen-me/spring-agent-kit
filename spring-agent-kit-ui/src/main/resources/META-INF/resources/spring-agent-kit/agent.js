(() => {
  'use strict';
  const el = id => document.getElementById(id);
  const app = el('sak-app');
  if (!app || !app.dataset.api) return;
  const main = app.querySelector('main');
  const input = el('sak-input');
  const messages = el('sak-messages');
  const api = app.dataset.api.replace(/\/chat$/, '');
  const key = 'sak:' + api + ':';
  function create(tag, text, className) {
    const node = document.createElement(tag);
    if (text != null) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function jsonHeaders(accept) {
    const headers = {Accept:accept,'Content-Type':'application/json'};
    const csrf = document.querySelector('meta[name=csrf]');
    if (csrf) headers[csrf.dataset.header] = csrf.content;
    return headers;
  }

  if (!input || !messages || !el('sak-form') || !el('sak-send')) return;
  input.onkeydown = event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
      event.preventDefault();
      el('sak-form').requestSubmit();
    }
  };

  // Templates copied from the initial release post to the single-message endpoint.
  if (!el('sessions')) {
    const send = el('sak-send');
    const status = el('sak-status');
    const source = document.currentScript?.src;
    const context = source ? new URL(source).pathname.match(/^(.*)\/spring-agent-kit\/agent\.js$/)?.[1] : '';
    const endpoint = context && !app.dataset.api.startsWith(context + '/') ? context + app.dataset.api : app.dataset.api;
    el('sak-form').onsubmit = async event => {
      event.preventDefault();
      const message = input.value.trim();
      if (!message || send.disabled) return;
      send.disabled = true;
      input.value = '';
      if (status) status.textContent = '思考中…';
      if (el('sak-welcome')) el('sak-welcome').hidden = true;
      const answer = create('div', '', 'sak-msg sak-msg-assistant');
      messages.append(create('div', message, 'sak-msg sak-msg-user'), answer);
      try {
        const response = await fetch(endpoint, {method:'POST',mode:'same-origin',
          headers:jsonHeaders('text/event-stream'),body:JSON.stringify({message})});
        if (!response.ok || !response.body) throw new Error('HTTP ' + response.status);
        const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
        let pending = '';
        while (true) {
          const chunk = await reader.read();
          if (chunk.done) break;
          const frames = (pending + chunk.value).replace(/\r\n/g, '\n').split('\n\n');
          pending = frames.pop();
          for (const frame of frames) {
            const type = /^event: ?(.*)$/m.exec(frame)?.[1];
            const data = [...frame.matchAll(/^data: ?(.*)$/gm)].map(match => match[1]).join('\n');
            if (type === 'error') {
              answer.classList.add('error');
              answer.append('出错了：' + data);
            } else if (type === 'delta') answer.append(data);
          }
          messages.scrollTop = messages.scrollHeight;
        }
      } catch {
        answer.classList.add('error');
        answer.append('请求失败，请重试');
      } finally {
        send.disabled = false;
        if (status) status.textContent = '就绪';
        input.focus();
      }
    };
    return;
  }

  // All untrusted text is inserted as text nodes, including incomplete streamed Markdown.
  function inline(node, line) {
    const tokens = /(\x60[^\x60\n]+\x60|\*\*[^*\n]+\*\*|\*[^*\n]+\*|\[[^\]\n]+\]\(https?:\/\/[^)\s]+\))/g;
    let start = 0;
    for (const match of line.matchAll(tokens)) {
      const part = match[0];
      node.append(line.slice(start, match.index));
      if (part.startsWith('[')) {
        const end = part.indexOf('](');
        const link = create('a', part.slice(1, end));
        link.href = part.slice(end + 2, -1);
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        node.append(link);
      } else if (part.startsWith('**')) node.append(create('strong', part.slice(2, -2)));
      else node.append(create(part.startsWith('*') ? 'em' : 'code', part.slice(1, -1)));
      start = match.index + part.length;
    }
    node.append(line.slice(start));
  }

  function markdown(node, text) {
    const fragment = document.createDocumentFragment();
    const lines = text.split(/\r?\n/);
    let block;
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      const heading = line.match(/^(#{1,6})\s+(.+)/);
      const bullet = line.match(/^\s*([-*+]|\d+\.)\s+(.+)/);
      if (/^\x60{3}/.test(line)) {
        const start = ++i;
        while (i < lines.length && !/^\x60{3}/.test(lines[i])) i++;
        const code = lines.slice(start, i).join('\n');
        fragment.append(create('pre', code), copyButton(code));
      } else if (line.includes('|') && /^\|?\s*:?-+:?\s*\|[-: |]+$/.test(lines[i+1])) {
        const wrapper = create('div', null, 'table');
        const table = create('table');
        wrapper.append(table);
        fragment.append(wrapper);
        const row = (value, type) => {
          const tr = create('tr');
          for (const cell of value.trim().replace(/^\||\|$/g, '').split('|')) {
            const td = create(type);
            inline(td, cell.trim());
            tr.append(td);
          }
          table.append(tr);
        };
        row(line, 'th');
        i++;
        while (lines[i+1]?.includes('|')) row(lines[++i], 'td');
      } else if (heading || line.startsWith('> ')) {
        const title = create(heading ? 'h' + Math.min(heading[1].length + 1, 6) : 'blockquote');
        inline(title, heading ? heading[2] : line.slice(2));
        fragment.append(title);
      } else if (line.trim()) {
        const tag = bullet ? (bullet[1].endsWith('.') ? 'ol' : 'ul') : 'p';
        if (!block || block.localName !== tag) {
          block = create(tag);
          fragment.append(block);
        }
        if (bullet) {
          const item = create('li');
          inline(item, bullet[2]);
          block.append(item);
        } else {
          if (block.childNodes.length) block.append('\n');
          inline(block, line);
        }
        continue;
      }
      block = null;
    }
    node.replaceChildren(fragment);
  }

  function preference(name, value) {
    try {
      if (value !== undefined) localStorage.setItem(key + name, value);
      return localStorage.getItem(key + name);
    } catch { return null; }
  }
  const language = preference('lang') || 'auto';
  const zh = (language === 'auto' ? navigator.language : language).startsWith('zh');
  document.documentElement.lang = zh ? 'zh-CN' : 'en';
  const labels = {
    toggle:['切换侧栏','Toggle sidebar'], newChat:['新建对话','New chat'], search:['搜索对话','Search chats'],
    filter:['筛选对话','Filter chats'], recent:['最近对话','Recent chats'], pinned:['已置顶','Pinned'],
    archived:['已归档','Archived'], more:['加载更多','Load more'], settings:['设置','Settings'],
    importChat:['导入对话','Import chat'], resize:['调整侧栏宽度','Resize sidebar'], agent:['助手','Agent'],
    rename:['重命名','Rename'], manage:['管理对话','Manage chat'], bottom:['回到底部','Scroll to bottom'],
    input:['有什么想聊的？','Message your assistant'], attach:['添加附件','Attach files'], model:['模型','Model'],
    mode:['发送方式','Delivery'], queue:['排队','Queue'], steer:['插话','Steer'], pause:['暂停','Pause'],
    resume:['继续','Resume'], cancel:['停止','Stop'], send:['发送','Send'], close:['关闭','Close'],
    theme:['外观','Appearance'], auto:['跟随系统','System'], light:['浅色','Light'], dark:['深色','Dark'],
    language:['语言','Language'], expand:['回答结束后保持步骤展开','Keep steps open after replies'],
    confirm:['批准操作前再次确认','Double-check approvals'], pin:['置顶','Pin'], unpin:['取消置顶','Unpin'],
    archive:['归档','Archive'], restore:['取消归档','Unarchive'], exportChat:['导出对话','Export chat'],
    copy:['复制','Copy'], copied:['已复制','Copied'], retry:['重试','Retry'], fork:['从此处分支','Branch here'],
    welcome:['今天想做点什么？','How can I help today?'], loading:['加载中…','Loading…'],
    failed:['操作失败，请重试','Request failed. Try again'], reconnect:['正在重新连接…','Reconnecting…'],
    running:['进行中','Running'], waiting_user:['等待确认','Waiting'], paused:['已暂停','Paused'], error:['出错','Error'],
    cancelled:['已停止','Stopped'], done:['执行过程','Steps'], empty:['暂无对话','No chats yet'],
    queued:['排队中','Queued'], allow:['允许','Allow'], deny:['拒绝','Deny'], approve:['确认执行？','Allow this action?'],
    question:['回答问题','Answer'], permission:['需要授权','Approval required'], answer:['输入回答','Your answer'],
    usage:['输入 / 输出 / 缓存读取 / 缓存写入','Input / output / cache read / cache write'],
    compaction:['已压缩上下文','Context compressed'], plan:['计划','Plan'], succeeded:['已完成','Completed'],
    denied:['已拒绝','Denied'], timeout:['已超时','Timed out'], failure:['执行失败','Failed'],
    files:['最多 4 个文件，合计 5 MiB，仅限文本、Markdown、CSV、JSON、PNG、JPEG、WebP',
      'Up to 4 files, 5 MiB total. Text, Markdown, CSV, JSON, PNG, JPEG or WebP only'],
    disconnect:['连接中断，点击重新连接','Disconnected. Click to reconnect'],
    brainstorm:['一起头脑风暴','Brainstorm ideas'], write:['帮我润色文案','Improve my writing'], organize:['制定行动计划','Build a plan']
  };
  const t = name => labels[name]?.[zh ? 0 : 1] || name;
  const icons = {
    plus:'M12 5v14M5 12h14', panel:'M3 5h18v14H3zM9 5v14', search:'M16 16l5 5M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0',
    settings:'M4 8h4m4 0h8M4 16h9m4 0h3M12 8a2 2 0 1 1-4 0 2 2 0 1 1 4 0M17 16a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
    upload:'M12 16V3m-5 5 5-5 5 5M4 15v5h16v-5', more:'M5 12h1m6 0h1m6 0h1',
    down:'M12 4v16m-7-7 7 7 7-7', up:'M12 20V4m-7 7 7-7 7 7', close:'M6 6l12 12M6 18 18 6',
    attach:'M8 12l7-7a4 4 0 1 1 6 6L12 20a6 6 0 0 1-8-9l9-9M8 12q-3 4 1 4l8-8',
    stop:'M6 6h12v12H6z', pause:'M8 5v14M16 5v14', resume:'M7 4v16l12-8z',
    brainstorm:'M10 3q1 8 8 9-7 1-8 9-1-8-8-9 7-1 8-9M19 2v6m-3-3h6',
    write:'M4 20l1-5L17 3l4 4L9 19zM14 6l4 4', organize:'M3 6l2 2 3-4m3 3h10M3 15l2 2 3-4m3 3h10'
  };
  function icon(name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const path = document.createElementNS(svg.namespaceURI, 'path');
    svg.setAttribute('viewBox','0 0 24 24');
    svg.setAttribute('aria-hidden','true');
    path.setAttribute('fill','none');
    path.setAttribute('stroke','currentColor');
    path.setAttribute('stroke-width','1.8');
    path.setAttribute('stroke-linecap','round');
    path.setAttribute('stroke-linejoin','round');
    path.setAttribute('d',icons[name]);
    svg.append(path);
    return svg;
  }
  function label(node, key) {
    node.title = t(key);
    node.setAttribute('aria-label', node.title);
    if ('placeholder' in node) node.placeholder = node.title;
  }
  app.querySelectorAll('[data-t]').forEach(node => node.textContent = t(node.dataset.t));
  app.querySelectorAll('[data-icon]').forEach(node => node.prepend(icon(node.dataset.icon)));
  app.querySelectorAll('[data-label]').forEach(node => label(node, node.dataset.label));
  const heading = app.querySelector('h1');
  if (!heading.textContent) heading.textContent = t('welcome');
  el('welcome').prepend(app.querySelector('.brand').cloneNode(true));
  if (!el('suggestions').children.length) {
    for (const name of ['brainstorm','write','organize']) {
      const button = create('button', t(name));
      button.prepend(icon(name));
      el('suggestions').append(button);
    }
  }
  el('suggestions').onclick = event => {
    const button = event.target.closest('button');
    if (button) {
      input.value = button.textContent;
      input.oninput();
      input.focus();
    }
  };
  const dark = matchMedia('(prefers-color-scheme:dark)');
  function theme() {
    const choice = el('theme').value;
    document.documentElement.dataset.theme = choice === 'auto' ? (dark.matches ? 'dark' : 'light') : choice;
  }
  dark.onchange = theme;
  for (const name of ['theme','lang','expand','confirm']) {
    const node = el(name);
    const field = node.type === 'checkbox' ? 'checked' : 'value';
    node[field] = field === 'checked' ? preference(name) === 'true' : preference(name) || 'auto';
    node.onchange = () => {
      preference(name, node[field]);
      if (name === 'lang') location.reload();
      theme();
    };
  }
  theme();
  el('settings').onclick = () => el('preferences').showModal();
  app.querySelectorAll('dialog header button').forEach(button => button.onclick = () => button.closest('dialog').close());
  const mobile = matchMedia('(max-width:760px)');
  function sidebar(open) {
    app.classList.toggle('closed', !open);
    el('shade').hidden = !open || !mobile.matches;
    main.inert = open && mobile.matches;
  }
  mobile.onchange = () => sidebar(!mobile.matches);
  mobile.onchange();
  el('hide-nav').onclick = el('shade').onclick = () => sidebar(false);
  el('show-nav').onclick = () => { sidebar(true); el('hide-nav').focus(); };
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && main.inert && !app.querySelector('dialog[open]')) sidebar(false);
  });
  const resize = el('resize');
  function width(value) {
    const size = Math.max(220, Math.min(420, value));
    app.style.setProperty('--rail', size + 'px');
    resize.setAttribute('aria-valuenow', size);
  }
  resize.onpointerdown = event => resize.setPointerCapture(event.pointerId);
  resize.onpointermove = event => { if (resize.hasPointerCapture(event.pointerId)) width(event.clientX); };
  resize.onkeydown = event => {
    if (['ArrowLeft','ArrowRight'].includes(event.key)) width(el('sidebar').offsetWidth + (event.key === 'ArrowLeft' ? -10 : 10));
  };

  let agents = [];
  let session = null;
  let stream;
  let status = '';
  let busy = false;
  let files = [];
  let offset = 0;
  let listVersion = 0;
  const turns = new Map();
  const queued = new Map();
  let usage;
  const sessionPath = () => '/sessions/' + encodeURIComponent(session.id);

  async function request(path, body, method = body ? 'POST' : 'GET') {
    const headers = body ? jsonHeaders('application/json') : {Accept:'application/json'};
    const response = await fetch(api + path, {
      method, headers, body:JSON.stringify(body), signal:AbortSignal.timeout(30000), mode:'same-origin'
    });
    if (!response.ok) throw new Error(t('failed') + ' (HTTP ' + response.status + ')');
    const result = await response.text();
    return result ? JSON.parse(result) : null;
  }

  function notice(text = '', error = false) {
    el('status').textContent = text;
    el('status').classList.toggle('error', error);
  }
  async function perform(action) {
    if (busy) return;
    busy = true;
    controls();
    notice();
    try { await action(); }
    catch (error) { notice(error.message || t('failed'), true); }
    finally { busy = false; controls(); }
  }
  function button(text, action) {
    const node = create('button', text);
    node.onclick = () => perform(action);
    return node;
  }
  function copyButton(text) {
    const node = button(t('copy'), async () => {
      await navigator.clipboard.writeText(text);
      node.textContent = t('copied');
      setTimeout(() => node.textContent = t('copy'), 1800);
    });
    return node;
  }

  async function list(reset = true) {
    const version = ++listVersion;
    if (reset) {
      offset = 0;
      el('sessions').replaceChildren();
    }
    const params = new URLSearchParams({offset, limit:100, q:el('query').value.trim()});
    el('more').hidden = true;
    try {
      const items = await request('/sessions?' + params);
      if (version !== listVersion) return;
      offset += items.length;
      const filter = el('filter').value;
      for (const item of items) {
        if (filter === 'archived' ? !item.archived : item.archived || (filter === 'pinned' && !item.pinned)) continue;
        const row = button((item.pinned ? '☆ ' : '') + item.title, () => select(item));
        row.title = item.title + ' · ' + new Date(item.updatedAt).toLocaleString();
        if (item.status !== 'idle') row.append(create('small', t(item.status)));
        row.classList.toggle('active', item.id === session?.id);
        el('sessions').append(row);
      }
      el('more').hidden = items.length < 100;
      if (!el('sessions').children.length && el('more').hidden) el('sessions').append(create('small', t('empty')));
    } catch (error) {
      if (version === listVersion) el('sessions').append(button(t('retry'), () => list()));
    }
  }
  let searchTimer;
  el('query').oninput = () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(list, 250);
  };
  el('more').onclick = () => list(false);
  el('filter').onchange = () => list();

  function models() {
    const options = agents.find(agent => agent.id === el('agents').value)?.models || [];
    el('models').replaceChildren(...options.map(model => new Option(model, model)));
    el('models').hidden = !options.length;
  }
  el('agents').onchange = models;
  function controls() {
    const paused = status === 'paused';
    const running = ['running','waiting_user','paused'].includes(status);
    el('pause').hidden = !paused && status !== 'running';
    const action = paused ? 'resume' : 'pause';
    label(el('pause'), action);
    el('pause').replaceChildren(icon(action));
    el('cancel').hidden = !running;
    el('mode').hidden = !running;
    if (!running || files.length) el('mode').value = 'queue';
    el('mode').disabled = files.length > 0;
    el('agents').disabled = busy || !!session;
    el('sak-send').disabled = busy || !input.value.trim() || !agents.length;
    for (const id of ['cancel','pause','attach','models','new','quick','manage','title','import']) el(id).disabled = busy;
    input.readOnly = busy;
    el('interaction').inert = busy;
  }
  function select(item, preserve = false) {
    stream?.close();
    stream = null;
    session = item;
    turns.clear();
    queued.clear();
    el('queued').replaceChildren();
    usage = [0,0,0,0];
    el('usage').textContent = '';
    el('usage').title = '';
    messages.replaceChildren();
    el('interaction').hidden = true;
    status = item?.status || '';
    if (!preserve) {
      files = [];
      input.value = '';
      input.oninput();
      renderFiles();
    }
    main.classList.toggle('empty', !item);
    history.replaceState(null, '', location.pathname + location.search + (item ? '#' + encodeURIComponent(item.id) : ''));
    if (mobile.matches) sidebar(false);
    el('title').textContent = item?.title || '';
    if (item) {
      el('agents').value = item.agentId;
      models();
      subscribe();
    }
    controls();
    list();
  }
  el('new').onclick = el('quick').onclick = () => {
    select(null);
    input.focus();
  };

  function subscribe() {
    const source = new EventSource(api + sessionPath() + '/events');
    stream = source;
    let cursor = 0;
    source.onmessage = event => {
      if (source !== stream) return;
      const data = JSON.parse(event.data);
      if (Number(data.id) <= cursor) return;
      cursor = Number(data.id);
      receive(data);
    };
    source.onerror = () => {
      if (source !== stream) return;
      if (source.readyState === EventSource.CLOSED) {
        el('status').replaceChildren(button(t('disconnect'), () => select(session, true)));
      } else if (['running','waiting_user','paused'].includes(status)) notice(t('reconnect'));
    };
    source.onopen = () => {
      if (source === stream && el('status').textContent === t('reconnect')) notice();
    };
  }

  const bottom = () => messages.scrollTop = messages.scrollHeight;
  el('bottom').onclick = bottom;
  messages.onscroll = () => {
    el('bottom').hidden = messages.scrollHeight - messages.scrollTop - messages.clientHeight < 72;
  };
  function newTurn(id, text) {
    messages.querySelectorAll('.retry').forEach(item => item.hidden = true);
    const article = create('article');
    const details = create('details', null, 'process');
    details.open = true;
    const summary = create('summary', t('running') + '…');
    const steps = create('div');
    const prose = create('div', '', 'prose');
    const actions = create('div', '', 'controls');
    const turn = {article,details,summary,steps,prose,actions,text:'',tools:new Map(),manual:false};
    summary.onclick = () => turn.manual = true;
    details.append(summary, steps);
    article.append(create('div', text, 'user'), details, prose, actions);
    messages.append(article);
    turns.set(id, turn);
    return turn;
  }
  function interaction(type, data) {
    const panel = el('interaction');
    panel.hidden = false;
    panel.replaceChildren(create('strong', t(type)));
    const answer = value => request(sessionPath() + '/answers', {interactionId:data.interactionId,answer:value});
    if (type === 'permission') {
      panel.append(create('div', data.name), create('pre', JSON.stringify(data.arguments, null, 2)),
        button(t('allow'), () => {
          if (!el('confirm').checked || window.confirm(t('approve'))) return answer('allow');
        }), button(t('deny'), () => answer('deny')));
    } else {
      panel.append(create('p', data.question));
      for (const option of data.options || []) panel.append(button(option, () => answer(option)));
      const field = create('input');
      label(field, 'answer');
      const submit = button(t('question'), () => field.value.trim() && answer(field.value.trim()));
      field.onkeydown = event => { if (event.key === 'Enter' && !event.isComposing) submit.click(); };
      panel.append(create('br'), field, submit);
    }
  }
  let refresh;
  function receive({type, data, turnId}) {
    const follow = el('bottom').hidden;
    if (type === 'queued') queued.set(turnId, data.text);
    if (type === 'steered' || type === 'user' || type === 'cancelled') queued.delete(turnId);
    if (['user','queued','steered','cancelled'].includes(type)) {
      el('queued').textContent = queued.size ? t('queued') + ' (' + queued.size + ') · ' + queued.values().next().value : '';
    }
    if (type === 'queued') return;
    if (type === 'error' && queued.has(turnId)) {
      newTurn(turnId, queued.get(turnId));
      queued.delete(turnId);
      el('queued').textContent = queued.size ? t('queued') + ' (' + queued.size + ')' : '';
    }
    if (type === 'user') {
      newTurn(turnId, data.text);
      if (data.model) el('models').value = data.model;
      status = 'running';
    }
    const turn = turns.get(type === 'steered' ? data.parentId : turnId);
    if (!turn) return;
    const {details,summary,steps,prose,actions} = turn;
    switch (type) {
      case 'delta':
        turn.text += data.text;
        if (!turn.frame) turn.frame = requestAnimationFrame(() => {
          turn.frame = null;
          if (prose.isConnected) {
            markdown(prose, turn.text);
            if (el('bottom').hidden) bottom();
          }
        });
        return;
      case 'final':
        if (turn.text && turn.text !== data.text && turn.text.endsWith(data.text)) {
          steps.append(create('p', turn.text.slice(0, turn.text.length - data.text.length)));
        }
        turn.text = data.text;
        markdown(prose, turn.text);
        break;
      case 'usage':
        ['input','output','cacheRead','cacheWrite'].forEach((key, index) => usage[index] += Number(data[key] || 0));
        el('usage').textContent = (usage[0]+usage[1]).toLocaleString() + ' tokens';
        el('usage').title = t('usage') + ' · ' + usage.join(' / ');
        break;
      case 'task': case 'tool': {
        if (!turn.tools.has(data.id)) {
          const row = create('div');
          turn.tools.set(data.id, row);
          steps.append(row);
        }
        turn.tools.get(data.id).textContent = data.name + ' · ' + t(data.status === 'failed' ? 'failure' : data.status);
        break;
      }
      case 'compaction': steps.append(create('div', t(type) + ' · ' + data.before + ' → ' + data.after)); break;
      case 'plan': case 'steered': steps.append(create('p', data.text)); break;
      case 'permission': case 'question':
        status = 'waiting_user';
        summary.textContent = t(status);
        steps.append(create('div', data.question || data.name));
        interaction(type, data);
        break;
      case 'paused': status = 'paused'; summary.textContent = t(status); break;
      case 'answered': case 'resumed':
        el('interaction').hidden = true;
        status = 'running';
        summary.textContent = t(status) + '…';
        break;
      case 'done': case 'error': case 'cancelled':
        status = 'idle';
        el('interaction').hidden = true;
        summary.textContent = t(type);
        if (!turn.manual) details.open = el('expand').checked;
        if (type === 'done') {
          turn.text = data.text || turn.text;
          markdown(prose, turn.text);
          if (!steps.childNodes.length) details.hidden = true;
          actions.append(copyButton(turn.text), button(t('fork'), async () => {
            select(await request(sessionPath() + '/fork', {turnId}));
          }));
        } else {
          actions.append(create('span', type === 'cancelled' ? t(type) : data.text || t(type), 'error'));
        }
        if (type !== 'done') {
          const retry = button(t('retry'), () => request(sessionPath() + '/retry', {}));
          retry.className = 'retry';
          actions.append(retry);
        }
        break;
    }
    if (follow) bottom();
    if (['user','done','error','cancelled','paused','resumed','question','permission','answered'].includes(type)) {
      controls();
      clearTimeout(refresh);
      refresh = setTimeout(list, 250);
    }
  }

  async function change(patch) {
    session = await request(sessionPath(), patch, 'PATCH');
    el('title').textContent = session.title;
    el('actions').close();
    await list();
  }
  el('manage').onclick = () => {
    el('pin').textContent = t(session.pinned ? 'unpin' : 'pin');
    el('archive').textContent = t(session.archived ? 'restore' : 'archive');
    el('actions').showModal();
  };
  el('rename').onclick = el('title').onclick = () => {
    const title = window.prompt(t('rename'), session.title)?.trim();
    if (title) perform(() => change({title}));
  };
  el('pin').onclick = () => perform(() => change({pinned:!session.pinned}));
  el('archive').onclick = () => perform(() => change({archived:!session.archived}));
  el('export').onclick = () => perform(async () => {
    const archive = await request(sessionPath() + '/export');
    const blob = new Blob([JSON.stringify(archive, null, 2)], {type:'application/json'});
    const link = create('a');
    link.href = URL.createObjectURL(blob);
    link.download = session.id + '.json';
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 30000);
    el('actions').close();
  });
  el('import').onclick = () => el('json').click();
  el('json').onchange = event => perform(async () => {
    const file = event.target.files[0];
    event.target.value = '';
    if (!file) return;
    if (file.size > 32 * 1024 * 1024) throw new Error(t('failed'));
    select(await request('/sessions/import', JSON.parse(await file.text())));
  });
  el('pause').onclick = () => perform(() => request(sessionPath() + (status === 'paused' ? '/resume' : '/pause'), {}));
  el('cancel').onclick = () => perform(() => request(sessionPath() + '/cancel', {}));

  const formats = {md:'text/markdown',txt:'text/plain',csv:'text/csv',json:'application/json',
    jpg:'image/jpeg',jpeg:'image/jpeg',webp:'image/webp',png:'image/png'};
  if (app.dataset.pdf === 'true') {
    formats.pdf = 'application/pdf';
    el('upload').accept += ',.pdf';
    labels.files = labels.files.map(value => value + ' / PDF');
  }
  const mime = file => formats[file.name.split('.').pop().toLowerCase()];
  function attachment(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(reader.error);
      reader.onload = () => resolve({name:file.name,mimeType:mime(file),data:reader.result.split(',')[1]});
      reader.readAsDataURL(file);
    });
  }
  function renderFiles() {
    el('files').replaceChildren(...files.map((file, index) => {
      const remove = create('button', file.name);
      remove.type = 'button';
      remove.append(icon('close'));
      remove.onclick = () => {
        if (busy) return;
        files.splice(index, 1);
        renderFiles();
      };
      return remove;
    }));
    controls();
  }
  el('attach').onclick = () => el('upload').click();
  el('upload').onchange = event => {
    const next = files.concat(Array.from(event.target.files));
    event.target.value = '';
    if (next.length > 4 || next.some(file => !file.size || !Object.hasOwn(formats,file.name.split('.').pop().toLowerCase()))
      || next.reduce((sum,file) => sum + file.size,0) > 5 * 1024 * 1024) return notice(t('files'), true);
    notice();
    files = next;
    renderFiles();
  };

  let pending;
  el('sak-form').onsubmit = event => {
    event.preventDefault();
    const message = input.value.trim();
    if (!message || busy || !agents.length) return;
    perform(async () => {
      const model = el('models').value;
      const mode = el('mode').value;
      const attachments = await Promise.all(files.map(attachment));
      if (!session) {
        const title = [...message].slice(0, 56).join('');
        select(await request('/sessions', {agentId:el('agents').value,title}), true);
        el('models').value = model;
      }
      const payload = {message,model,mode,attachments};
      const fingerprint = JSON.stringify([session.id,payload]);
      if (pending?.fingerprint !== fingerprint) {
        pending = {fingerprint,id:crypto.getRandomValues(new Uint32Array(4)).join('-')};
      }
      await request(sessionPath() + '/messages', {...payload,clientMessageId:pending.id});
      pending = null;
      files = [];
      input.value = '';
      input.oninput();
      renderFiles();
      bottom();
      input.focus();
    });
  };
  input.oninput = () => {
    input.style.height = 'auto';
    input.style.height = input.scrollHeight + 'px';
    el('sak-send').disabled = busy || !input.value.trim() || !agents.length;
  };
  async function initialize() {
    notice(t('loading'));
    try {
      agents = await request('/agents');
      if (!agents.length) throw new Error(t('failed'));
      el('agents').replaceChildren(...agents.map(agent => new Option(agent.name,agent.id)));
      el('agents').hidden = agents.length < 2;
      models();
      const id = location.hash.slice(1);
      const item = /^[a-f0-9-]{36}$/i.test(id) ? await request('/sessions/' + id) : null;
      select(item);
      notice();
    } catch (error) {
      el('status').replaceChildren(create('span', t('failed'), 'error'), button(t('retry'), initialize));
      controls();
      if (agents.length) list();
    }
  }
  initialize();
})();
