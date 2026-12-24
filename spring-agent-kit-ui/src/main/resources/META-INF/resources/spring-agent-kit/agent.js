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
  const pageBase = api.replace(/\/api$/, '');
  const sessionIdPattern = /^[a-f0-9-]{36}$/i;
  function updateUrl(item) {
    const id = item?.id ? String(item.id) : '';
    const path = pageBase + (id ? '/c/' + encodeURIComponent(id) : '');
    try {
      history.replaceState(null, '', path + location.search);
    } catch {
      try {
        history.replaceState(null, '', '#' + (id ? encodeURIComponent(id) : ''));
      } catch { /* Restricted document URL such as file://; keep current URL. */ }
    }
  }
  function currentRouteSessionId() {
    const match = location.pathname.match(/\/c\/([0-9a-fA-F-]{36})\/?$/);
    if (match && sessionIdPattern.test(match[1])) return {id:match[1], fromPath:true};
    const hash = location.hash.replace(/^#/, '');
    if (sessionIdPattern.test(hash)) return {id:hash, fromPath:false};
    return null;
  }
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
    if (el('sessions') && slashKeydown(event)) return;
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
      event.preventDefault();
      if (input.value.trim()) el('sak-form').requestSubmit();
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
  function safeHttpUrl(value) {
    const url = String(value ?? '').trim();
    return /^https?:\/\/[^\s<>"']+$/i.test(url) ? url : '';
  }

  function findClosingParen(text, start) {
    let depth = 1;
    let quote = '';
    for (let i = start; i < text.length; i++) {
      const ch = text[i];
      if (ch === '\n') return -1;
      if (quote) {
        if (ch === '\\' && i + 1 < text.length) { i++; continue; }
        if (ch === quote) quote = '';
        continue;
      }
      if ((ch === '"' || ch === "'") && i > start && /\s/.test(text[i - 1])) {
        quote = ch;
        continue;
      }
      if (ch === '(') depth++;
      else if (ch === ')') {
        depth--;
        if (depth === 0) return i;
      }
    }
    return -1;
  }

  function parseDestination(inner) {
    const match = /^(\S+)(?:\s+(?:"([^"]*)"|'([^']*)'))?$/.exec(String(inner).trim());
    if (!match) return null;
    let raw = match[1];
    if (raw.startsWith('<') && raw.endsWith('>')) raw = raw.slice(1, -1);
    const url = safeHttpUrl(raw);
    if (!url) return null;
    const title = match[2] !== undefined ? match[2] : match[3];
    return {url, title};
  }

  function parseLinkAt(text, index, image) {
    const labelStart = index + (image ? 2 : 1);
    const closeBracket = text.indexOf(']', labelStart);
    if (closeBracket < 0) return null;
    const newline = text.indexOf('\n', index);
    if (newline >= 0 && newline < closeBracket) return null;
    if (text[closeBracket + 1] !== '(') return null;
    const closeParen = findClosingParen(text, closeBracket + 2);
    if (closeParen < 0) return null;
    const destination = parseDestination(text.slice(closeBracket + 2, closeParen));
    if (!destination) return null;
    return {
      label:text.slice(labelStart, closeBracket),
      url:destination.url,
      title:destination.title,
      end:closeParen + 1
    };
  }

  function findInlineClose(text, tag, from) {
    const pattern = new RegExp('<(\\/?)' + tag + '>', 'ig');
    pattern.lastIndex = from;
    let depth = 1;
    let match;
    while ((match = pattern.exec(text))) {
      if (match[1] === '/') {
        depth--;
        if (depth === 0) return {start:match.index, end:match.index + match[0].length};
      } else depth++;
    }
    return null;
  }

  function renderInline(node, text, depth = 0, options = {}) {
    const source = String(text ?? '');
    if (depth > 12) {
      node.append(source);
      return;
    }
    let index = 0;
    let buffer = '';
    const flush = () => {
      if (buffer) {
        node.append(buffer);
        buffer = '';
      }
    };
    while (index < source.length) {
      const ch = source[index];
      if (ch === '\\' && index + 1 < source.length) {
        buffer += source[index + 1];
        index += 2;
        continue;
      }
      if (ch === '`') {
        const end = source.indexOf('`', index + 1);
        if (end > index + 1 && !source.slice(index + 1, end).includes('\n')) {
          flush();
          node.append(create('code', source.slice(index + 1, end)));
          index = end + 1;
          continue;
        }
      }
      if (ch === '!' && source[index + 1] === '[') {
        const image = parseLinkAt(source, index, true);
        if (image) {
          flush();
          const element = create('img');
          element.alt = image.label;
          if (image.title !== undefined) element.title = image.title;
          element.setAttribute('src', image.url);
          element.setAttribute('loading', 'lazy');
          node.append(element);
          index = image.end;
          continue;
        }
      }
      if (ch === '[' && options.links !== false) {
        const link = parseLinkAt(source, index, false);
        if (link) {
          flush();
          const element = create('a');
          element.setAttribute('href', link.url);
          if (link.title !== undefined) element.title = link.title;
          element.target = '_blank';
          element.rel = 'noopener noreferrer';
          renderInline(element, link.label, depth + 1, {...options, links:false});
          node.append(element);
          index = link.end;
          continue;
        }
      }
      if (ch === '*' && source[index + 1] === '*') {
        const end = source.indexOf('**', index + 2);
        if (end > index + 2) {
          flush();
          const element = create('strong');
          renderInline(element, source.slice(index + 2, end), depth + 1, options);
          node.append(element);
          index = end + 2;
          continue;
        }
      }
      if (ch === '*') {
        const end = source.indexOf('*', index + 1);
        if (end > index + 1 && source[end + 1] !== '*') {
          flush();
          const element = create('em');
          renderInline(element, source.slice(index + 1, end), depth + 1, options);
          node.append(element);
          index = end + 1;
          continue;
        }
      }
      if (ch === '~' && source[index + 1] === '~') {
        const end = source.indexOf('~~', index + 2);
        if (end > index + 2) {
          flush();
          const element = create('del');
          renderInline(element, source.slice(index + 2, end), depth + 1, options);
          node.append(element);
          index = end + 2;
          continue;
        }
      }
      if (ch === '<') {
        const auto = /^<(https?:\/\/[^\s<>]+)>/i.exec(source.slice(index));
        if (auto) {
          const url = safeHttpUrl(auto[1]);
          if (url) {
            flush();
            const element = create('a', auto[1]);
            element.setAttribute('href', url);
            element.target = '_blank';
            element.rel = 'noopener noreferrer';
            node.append(element);
            index += auto[0].length;
            continue;
          }
        }
        const br = /^<br\s*\/?>/i.exec(source.slice(index));
        if (br) {
          flush();
          node.append(create('br'));
          index += br[0].length;
          continue;
        }
        const open = /^<(u|sub|sup)>/i.exec(source.slice(index));
        if (open && options.tags !== false) {
          const tag = open[1].toLowerCase();
          const close = findInlineClose(source, tag, index + open[0].length);
          if (close) {
            flush();
            const element = create(tag);
            renderInline(element, source.slice(index + open[0].length, close.start), depth + 1, options);
            node.append(element);
            index = close.end;
            continue;
          }
        }
      }
      buffer += ch;
      index++;
    }
    flush();
  }

  function inline(node, line) {
    renderInline(node, line);
  }

  function parseDetails(lines, start, parent, depth) {
    const firstLine = lines[start];
    if (!/^[ \t]*<details>/i.test(firstLine)) return 0;
    const openMatch = /<details>/i.exec(firstLine);
    if (!openMatch) return 0;
    const remainder = lines.slice(start).join('\n').slice(openMatch.index + openMatch[0].length);
    const tagPattern = /<(\/?)details>/ig;
    let nesting = 1;
    let closeIndex = -1;
    let closeLength = 0;
    let match;
    while ((match = tagPattern.exec(remainder))) {
      if (match[1] === '/') {
        nesting--;
        if (nesting === 0) {
          closeIndex = match.index;
          closeLength = match[0].length;
          break;
        }
      } else nesting++;
    }
    if (closeIndex < 0) return 0;
    const afterClose = remainder.slice(closeIndex + closeLength);
    const lineEnd = afterClose.indexOf('\n');
    const trailing = lineEnd >= 0 ? afterClose.slice(0, lineEnd) : afterClose;
    if (trailing.trim()) return 0;
    const inner = remainder.slice(0, closeIndex);
    const consumed = remainder.slice(0, closeIndex + closeLength);
    const consumedLines = (consumed.match(/\n/g) || []).length + 1;
    const details = create('details');
    const summaryMatch = /^\s*<summary>([\s\S]*?)<\/summary>/i.exec(inner);
    let body = inner;
    if (summaryMatch) {
      const summary = create('summary');
      renderInline(summary, summaryMatch[1].trim());
      details.append(summary);
      body = inner.slice(summaryMatch[0].length);
    }
    if (body.trim()) renderBlocks(details, body, depth + 1);
    parent.append(details);
    return start + consumedLines;
  }

  function renderBlocks(parent, text, depth = 0) {
    if (depth > 12) {
      parent.append(create('p', String(text ?? '')));
      return;
    }
    const lines = String(text ?? '').split(/\r?\n/);
    let block = null;
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (/^\x60{3}/.test(line)) {
        const start = ++i;
        while (i < lines.length && !/^\x60{3}/.test(lines[i])) i++;
        const code = lines.slice(start, i).join('\n');
        const wrapper = create('div', null, 'code-block');
        wrapper.append(create('pre', code), copyButton(code));
        parent.append(wrapper);
        block = null;
        continue;
      }
      if (line.includes('|') && /^\|?\s*:?-+:?\s*\|[-: |]+$/.test(lines[i + 1] || '')) {
        const wrapper = create('div', null, 'table');
        const table = create('table');
        wrapper.append(table);
        parent.append(wrapper);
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
        while (lines[i + 1]?.includes('|')) row(lines[++i], 'td');
        block = null;
        continue;
      }
      if (/^[ \t]*(?:(?:-[ \t]*){3,}|(?:\*[ \t]*){3,}|(?:_[ \t]*){3,})$/.test(line)) {
        parent.append(create('hr'));
        block = null;
        continue;
      }
      if (/^[ \t]*<details>/i.test(line)) {
        const next = parseDetails(lines, i, parent, depth);
        if (next) {
          i = next - 1;
          block = null;
          continue;
        }
      }
      if (/^[ \t]*>/.test(line)) {
        const quoteLines = [];
        while (i < lines.length && /^[ \t]*>/.test(lines[i])) {
          quoteLines.push(lines[i].replace(/^[ \t]*>[ \t]?/, ''));
          i++;
        }
        i--;
        const quote = create('blockquote');
        renderBlocks(quote, quoteLines.join('\n'), depth + 1);
        parent.append(quote);
        block = null;
        continue;
      }
      const heading = line.match(/^(#{1,6})\s+(.+)/);
      if (heading) {
        const title = create('h' + Math.min(heading[1].length + 1, 6));
        inline(title, heading[2]);
        parent.append(title);
        block = null;
        continue;
      }
      const bullet = line.match(/^\s*([-*+]|\d+\.)\s+(.+)/);
      if (line.trim()) {
        const tag = bullet ? (bullet[1].endsWith('.') ? 'ol' : 'ul') : 'p';
        if (!block || block.localName !== tag) {
          block = create(tag);
          parent.append(block);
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
  }

  function markdown(node, text) {
    const fragment = document.createDocumentFragment();
    renderBlocks(fragment, text);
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
    clearSearch:['清除搜索','Clear search'],
    filter:['筛选对话','Filter chats'], recent:['最近对话','Recent chats'], pinned:['已置顶','Pinned'],
    archived:['已归档','Archived'], more:['加载更多','Load more'], settings:['设置','Settings'],
    importChat:['导入对话','Import chat'], resize:['调整侧栏宽度','Resize sidebar'], agent:['助手','Agent'],
    rename:['重命名','Rename'], manage:['管理对话','Manage chat'], sessionMenu:['对话操作','Chat actions'],
    bottom:['回到底部','Scroll to bottom'],
    input:['有什么想聊的？','Message your assistant'], attach:['添加附件','Attach files'], model:['模型','Model'],
    reasoning:['推理等级','Reasoning'], r_none:['不思考','Off'], r_minimal:['极低','Minimal'],
    r_low:['低','Low'], r_medium:['中','Medium'], r_high:['高','High'], r_xhigh:['极高','Extra high'],
    mode:['发送方式','Delivery'], queue:['排队','Queue'], steer:['插话','Steer'], slashMenu:['选择技能','Choose a skill'],
    cancel:['停止','Stop'], send:['发送','Send'], close:['关闭','Close'],
    renameTitle:['对话标题','Chat title'], dialogCancel:['取消','Cancel'], dialogSave:['保存','Save'],
    theme:['外观','Appearance'], auto:['跟随系统','System'], light:['浅色','Light'], dark:['深色','Dark'],
    language:['语言','Language'], expand:['回答结束后保持步骤展开','Keep steps open after replies'],
    confirm:['批准操作前再次确认','Double-check approvals'], pin:['置顶','Pin'], unpin:['取消置顶','Unpin'],
    archive:['归档','Archive'], restore:['取消归档','Unarchive'], exportChat:['导出对话','Export chat'],
    copy:['复制','Copy'], copied:['已复制','Copied'], retry:['重试','Retry'], fork:['从此处分支','Branch here'],
    editMessage:['编辑消息','Edit message'], editing:['正在编辑消息','Editing message'],
    cancelEdit:['取消编辑','Cancel edit'],
    queueTitle:['待处理队列','Pending queue'], editQueued:['重新编辑','Edit again'],
    removeQueued:['移除','Remove'], queueUnavailable:['队列项已执行或不存在','Queued item was already processed or is unavailable'],
    collapsePanel:['折叠','Collapse'], expandPanel:['展开','Expand'],
    welcome:['今天想做点什么？','How can I help today?'], loading:['加载中…','Loading…'],
    failed:['操作失败，请重试','Request failed. Try again'], reconnect:['正在重新连接…','Reconnecting…'],
    running:['运行中','Running'], waiting_user:['等待确认','Waiting'], paused:['已暂停','Paused'], error:['出错','Error'],
    cancelled:['已停止','Stopped'], done:['执行过程','Steps'], empty:['暂无对话','No chats yet'],
    queued:['排队中','Queued'], allow:['允许','Allow'], deny:['拒绝','Deny'], approve:['确认执行？','Allow this action?'],
    question:['回答问题','Answer'], permission:['需要授权','Approval required'], answer:['输入回答','Your answer'],
    questionLabel:['问题','Question'], customAnswer:['自定义回答','Custom answer'],
    previousQuestion:['上一题','Previous question'], nextQuestion:['下一题','Next question'],
    submitAnswers:['提交回答','Submit answers'], questionPage:['问题页码','Question page'],
    multipleHint:['可多选','Select all that apply'],
    otherAnswer:['或输入自定义回答…','Or type your own answer…'],
    usage:['输入 / 输出 / 缓存读取 / 缓存写入','Input / output / cache read / cache write'],
    context:['上下文','Context'], thinking:['思考','Thinking'],
    compaction:['已压缩上下文','Context compressed'], plan:['计划','Plan'],
    arguments:['参数','Arguments'], result:['结果','Result'], toolError:['错误','Error'],
    noArguments:['无参数','No arguments'], noResult:['无结果','No result'],
    succeeded:['已完成','Completed'],
    denied:['已拒绝','Denied'], timeout:['已超时','Timed out'], failure:['执行失败','Failed'],
    files:['最多 4 个文件，合计 5 MiB，仅限文本、Markdown、CSV、JSON、PNG、JPEG、WebP',
      'Up to 4 files, 5 MiB total. Text, Markdown, CSV, JSON, PNG, JPEG or WebP only'],
    visionUnsupported:['当前模型不支持图片附件','The current model does not support image attachments'],
    drop:['松开以添加文件','Drop files to attach'],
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
    stop:'M6 6h12v12H6z',
    chevron:'M6 9l6 6 6-6', check:'M5 12l5 5L20 7',
    copy:'M9 9h11v11H9zM5 15H4V4h11v1', fork:'M6 3v12M18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 9a9 9 0 0 1-9 9',
    ban:'M4.9 4.9l14.2 14.2M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z',
    clock:'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7v5l3 2',
    spinner:'M12 3a9 9 0 0 1 9 9',
    brainstorm:'M10 3q1 8 8 9-7 1-8 9-1-8-8-9 7-1 8-9M19 2v6m-3-3h6',
    write:'M4 20l1-5L17 3l4 4L9 19zM14 6l4 4', organize:'M3 6l2 2 3-4m3 3h10M3 15l2 2 3-4m3 3h10',
    edit:'M4 20h4L19 9l-4-4L4 16v4zM13 7l4 4',
    trash:'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5',
    queue:'M9 6h11M9 12h11M9 18h11M4 6h.01M4 12h.01M4 18h.01',
    help:'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM9.5 9.5a2.5 2.5 0 1 1 3.6 2.2c-.7.4-1.1.9-1.1 1.8M12 17h.01',
    shield:'M12 3l7 3v5c0 4.6-3 8-7 10-4-2-7-5.4-7-10V6z',
    pin:'M9 4h6l-1 6 3 4H7l3-4zM12 14v6',
    unpin:'M9 4h6l-1 6 3 4H7l3-4zM12 14v6M4 4l16 16',
    archive:'M4 5h16v4H4zM6 9v10h12V9M10 13h4',
    restore:'M4 5h16v4H4zM6 9v10h12V9M12 16v-5M9.5 13.5L12 11l2.5 2.5',
    download:'M12 3v12M7 10l5 5 5-5M5 20h14'
  };
  function setActionLabel(node, iconName, key) {
    node.replaceChildren(icon(iconName), create('span', t(key)));
  }
  function syncActionLabels() {
    const pinned = !!session?.pinned;
    const archived = !!session?.archived;
    setActionLabel(el('rename'), 'edit', 'rename');
    setActionLabel(el('pin'), pinned ? 'unpin' : 'pin', pinned ? 'unpin' : 'pin');
    setActionLabel(el('archive'), archived ? 'restore' : 'archive', archived ? 'restore' : 'archive');
    setActionLabel(el('export'), 'download', 'exportChat');
  }
  function icon(name, className) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const path = document.createElementNS(svg.namespaceURI, 'path');
    svg.setAttribute('viewBox','0 0 24 24');
    svg.setAttribute('aria-hidden','true');
    path.setAttribute('fill','none');
    path.setAttribute('stroke','currentColor');
    path.setAttribute('stroke-width','1.8');
    path.setAttribute('stroke-linecap','round');
    path.setAttribute('stroke-linejoin','round');
    path.setAttribute('d', icons[name] || icons.clock);
    svg.append(path);
    if (className) for (const value of className.split(/\s+/)) if (value) svg.classList.add(value);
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

  // Custom non-native select controls. The original <select> stays in the DOM as the
  // hidden source of truth so programmatic value changes and 'change' events keep working.
  const selectControllers = new WeakMap();
  let openSelect = null;
  let selectCounter = 0;
  function closeSelects(except) {
    if (openSelect && openSelect !== except) openSelect.close();
  }
  function enhanceSelect(select) {
    if (selectControllers.has(select)) return selectControllers.get(select);
    const id = 'sak-list-' + (++selectCounter);
    const field = create('div', null, 'sak-select');
    const trigger = create('button', null, 'sak-select-trigger');
    trigger.type = 'button';
    trigger.setAttribute('role','combobox');
    trigger.setAttribute('aria-haspopup','listbox');
    trigger.setAttribute('aria-expanded','false');
    trigger.setAttribute('aria-controls', id);
    const value = create('span', null, 'sak-select-value');
    trigger.append(value, icon('chevron'));
    const list = create('div', null, 'sak-select-list');
    list.id = id;
    list.setAttribute('role','listbox');
    list.hidden = true;
    const labelText = select.dataset.label ? t(select.dataset.label) : (select.getAttribute('aria-label') || '');
    if (labelText) {
      trigger.title = labelText;
      trigger.setAttribute('aria-label', labelText);
    }
    select.classList.add('sak-native-select');
    select.setAttribute('tabindex', '-1');
    select.setAttribute('aria-hidden', 'true');
    field.append(trigger, list);
    select.before(field);
    let options = [];
    let active = 0;
    let typeahead = '';
    let typeTimer;
    const controller = {sync, close, reposition: () => { if (!list.hidden) positionList(); }};
    selectControllers.set(select, controller);

    function selectedOption() {
      return Array.from(select.options).find(option => option.value === select.value)
        || select.options[Math.max(0, Math.min(select.options.length - 1, select.selectedIndex))];
    }
    function sync() {
      field.hidden = select.hidden;
      trigger.disabled = select.disabled;
      trigger.setAttribute('aria-disabled', String(!!select.disabled));
      if (select.hidden || select.disabled) close();
      const selected = selectedOption();
      const text = selected ? selected.textContent : '';
      value.textContent = text;
      const title = (labelText ? labelText + ': ' : '') + text;
      trigger.title = title;
      trigger.setAttribute('aria-label', labelText || text);
      if (!list.hidden) {
        const current = Array.from(select.options).findIndex(option => option.value === select.value);
        if (active < 0 || active >= select.options.length) active = Math.max(0, current);
        buildList();
        positionList();
      }
    }
    function buildList() {
      options = Array.from(select.options);
      const current = options.findIndex(option => option.value === select.value);
      if (active < 0 || active >= options.length) active = Math.max(0, current);
      list.replaceChildren(...options.map((option, index) => {
        const item = create('div', null, 'sak-select-option');
        item.id = id + '-' + index;
        item.setAttribute('role','option');
        item.setAttribute('aria-selected', String(option.value === select.value));
        item.dataset.value = option.value;
        item.append(create('span', option.textContent));
        if (option.value === select.value) item.append(icon('check'));
        item.classList.toggle('active', index === active);
        item.onpointerdown = event => { event.preventDefault(); event.stopPropagation(); };
        item.onmouseenter = () => setActive(index, false);
        item.onclick = event => {
          event.preventDefault();
          event.stopPropagation();
          choose(index);
        };
        return item;
      }));
      trigger.setAttribute('aria-activedescendant', active >= 0 ? id + '-' + active : '');
    }
    function setActive(index, scroll) {
      if (!options.length) return;
      active = Math.max(0, Math.min(options.length - 1, index));
      Array.from(list.children).forEach((node, i) => node.classList.toggle('active', i === active));
      trigger.setAttribute('aria-activedescendant', id + '-' + active);
      if (scroll) list.children[active]?.scrollIntoView({block:'nearest'});
    }
    function positionList() {
      const rect = trigger.getBoundingClientRect();
      const listRect = list.getBoundingClientRect();
      const width = Math.min(Math.max(rect.width, listRect.width), Math.max(120, innerWidth - 16));
      const left = Math.min(Math.max(8, rect.left), Math.max(8, innerWidth - width - 8));
      let top = rect.bottom + 6;
      if (top + listRect.height > innerHeight - 8 && rect.top - listRect.height - 6 > 8) {
        top = rect.top - listRect.height - 6;
      }
      list.style.width = width + 'px';
      list.style.left = left + 'px';
      list.style.top = Math.max(8, top) + 'px';
    }
    function open() {
      if (trigger.disabled || select.hidden) return;
      closeSelects(controller);
      options = Array.from(select.options);
      active = Math.max(0, options.findIndex(option => option.value === select.value));
      buildList();
      list.hidden = false;
      trigger.setAttribute('aria-expanded','true');
      openSelect = controller;
      positionList();
      list.children[active]?.scrollIntoView({block:'nearest'});
    }
    function close() {
      if (list.hidden) return;
      list.hidden = true;
      trigger.setAttribute('aria-expanded','false');
      trigger.removeAttribute('aria-activedescendant');
      if (openSelect === controller) openSelect = null;
    }
    function choose(index) {
      const option = options[index] || select.options[index];
      if (!option) return;
      const changed = select.value !== option.value;
      select.value = option.value;
      close();
      trigger.focus();
      if (changed) select.dispatchEvent(new Event('change', {bubbles:true}));
      sync();
    }
    trigger.onclick = () => { if (list.hidden) open(); else close(); };
    trigger.onkeydown = event => {
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        if (list.hidden) { open(); return; }
        setActive(active + (event.key === 'ArrowDown' ? 1 : -1), true);
      } else if (event.key === 'Home' || event.key === 'End') {
        if (!list.hidden) { event.preventDefault(); setActive(event.key === 'Home' ? 0 : options.length - 1, true); }
      } else if (event.key === 'Enter' || event.key === ' ') {
        if (!list.hidden) { event.preventDefault(); choose(active); }
      } else if (event.key === 'Escape') {
        if (!list.hidden) { event.preventDefault(); event.stopPropagation(); close(); }
      } else if (event.key === 'Tab') {
        close();
      } else if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
        typeahead += event.key.toLowerCase();
        clearTimeout(typeTimer);
        typeTimer = setTimeout(() => { typeahead = ''; }, 600);
        if (list.hidden) open();
        const match = options.findIndex(option => option.textContent.toLowerCase().startsWith(typeahead));
        if (match >= 0) setActive(match, true);
      }
    };
    const observer = new MutationObserver(sync);
    observer.observe(select, {attributes:true, attributeFilter:['hidden','disabled'], childList:true, subtree:true, characterData:true});
    select.addEventListener('change', sync);
    sync();
    return controller;
  }
  function syncSelect(select) {
    if (!select) return;
    selectControllers.get(select)?.sync();
  }
  app.querySelectorAll('select').forEach(enhanceSelect);
  document.addEventListener('pointerdown', event => {
    if (openSelect && !event.target.closest?.('.sak-select')) closeSelects(null);
  }, true);
  document.addEventListener('scroll', event => {
    if (!openSelect) return;
    const target = event.target;
    if (target instanceof Element && target.closest?.('#sak-messages')) {
      openSelect.reposition();
      return;
    }
    if (target instanceof Element && target.closest?.('.sak-select-list')) return;
    closeSelects(null);
  }, true);
  window.addEventListener('resize', () => {
    if (openSelect) openSelect.reposition();
  });

  const dialogStack = [];
  const dialogRoots = Array.from(app.querySelectorAll('.sak-dialog-backdrop'));
  let dialogInertState = null;
  function dialogFocusable(panel) {
    return Array.from(panel.querySelectorAll(
      'a[href],button:not([disabled]),input:not([disabled]):not([type=hidden]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])'
    )).filter(node => !node.classList.contains('sak-native-select') && !node.closest('[hidden]') && node.getClientRects().length > 0);
  }
  function openDialog(root, {focus, returnFocus} = {}) {
    if (!root || dialogStack.some(entry => entry.root === root)) return;
    const panel = root.querySelector('.sak-dialog');
    if (!panel) return;
    closeSessionMenu();
    closeSelects(null);
    const active = document.activeElement;
    const previousFocus = returnFocus && returnFocus.isConnected ? returnFocus
      : (active instanceof HTMLElement && active !== document.body && !dialogRoots.some(item => item.contains(active)) ? active : null);
    if (!dialogStack.length) {
      dialogInertState = new Map();
      for (const child of Array.from(app.children)) {
        if (child.matches('.sak-dialog-backdrop')) continue;
        dialogInertState.set(child, child.inert);
        child.inert = true;
      }
    }
    root.hidden = false;
    dialogStack.push({root, panel, previousFocus});
    const target = focus && panel.contains(focus) ? focus : (dialogFocusable(panel)[0] || panel);
    target.focus({preventScroll:true});
    if (target instanceof HTMLInputElement && target.type === 'text') target.select();
  }
  function closeDialog(root) {
    if (!root) return;
    const index = dialogStack.findIndex(entry => entry.root === root);
    if (index < 0) {
      root.hidden = true;
      return;
    }
    const [entry] = dialogStack.splice(index, 1);
    closeSelects(null);
    root.hidden = true;
    if (!dialogStack.length && dialogInertState) {
      for (const [node, inert] of dialogInertState) node.inert = inert;
      dialogInertState = null;
    }
    const target = entry.previousFocus;
    if (target && target.isConnected && typeof target.focus === 'function') {
      target.focus({preventScroll:true});
    }
    return target;
  }
  function closeAllDialogs() {
    while (dialogStack.length) closeDialog(dialogStack[dialogStack.length - 1].root);
  }
  dialogRoots.forEach(root => {
    root.addEventListener('click', event => {
      if (event.target === root) closeDialog(root);
    });
    root.querySelectorAll('header button').forEach(button => button.onclick = () => closeDialog(root));
  });
  document.addEventListener('keydown', event => {
    if (!dialogStack.length) return;
    const {root, panel} = dialogStack[dialogStack.length - 1];
    if (event.key === 'Escape') {
      if (event.defaultPrevented) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      closeDialog(root);
      return;
    }
    if (event.key !== 'Tab') return;
    const items = dialogFocusable(panel);
    if (!items.length) {
      event.preventDefault();
      panel.focus({preventScroll:true});
      return;
    }
    const first = items[0];
    const last = items[items.length - 1];
    const active = document.activeElement;
    const outside = !panel.contains(active) || active === panel;
    if (event.shiftKey ? (outside || active === first) : (outside || active === last)) {
      event.preventDefault();
      (event.shiftKey ? last : first).focus({preventScroll:true});
    }
  });

  el('settings').onclick = () => openDialog(el('preferences'), {returnFocus: el('settings')});
  const mobile = matchMedia('(max-width:760px)');
  function sidebar(open) {
    app.classList.toggle('closed', !open);
    el('sidebar').inert = !open;
    el('shade').hidden = !open || !mobile.matches;
    main.inert = open && mobile.matches;
  }
  mobile.onchange = () => sidebar(!mobile.matches);
  mobile.onchange();
  el('hide-nav').onclick = el('shade').onclick = () => sidebar(false);
  el('show-nav').onclick = () => { sidebar(true); el('hide-nav').focus(); };
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && !event.defaultPrevented && main.inert && !dialogStack.length) sidebar(false);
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

  const defaultMetadata = () => ({id:'', reasoningLevels:['none'], contextLength:256000, outputLength:32000, vision:false});
  function normalizeMetadata(meta, id) {
    const levels = Array.isArray(meta?.reasoningLevels)
      ? meta.reasoningLevels.filter(level => typeof level === 'string' && level) : [];
    const contextLength = Number(meta?.contextLength);
    const outputLength = Number(meta?.outputLength);
    return {
      id: typeof meta?.id === 'string' && meta.id ? meta.id : (id || ''),
      reasoningLevels: levels.length ? levels : ['none'],
      contextLength: Number.isFinite(contextLength) && contextLength > 0 ? contextLength : 256000,
      outputLength: Number.isFinite(outputLength) && outputLength > 0 ? outputLength : 32000,
      vision: meta?.vision === true
    };
  }
  function normalizeAgent(agent) {
    const modelList = Array.isArray(agent?.models)
      ? agent.models.filter(model => typeof model === 'string' && model) : [];
    const defaultModel = typeof agent?.defaultModel === 'string' && agent.defaultModel
      ? agent.defaultModel : (modelList[0] || '');
    const modelMetadata = {};
    const source = agent?.modelMetadata && typeof agent.modelMetadata === 'object' ? agent.modelMetadata : {};
    for (const [id, meta] of Object.entries(source)) modelMetadata[id] = normalizeMetadata(meta, id);
    const skills = Array.isArray(agent?.skills)
      ? agent.skills.filter(item => item && typeof item.name === 'string' && item.name)
        .map(item => ({name:item.name, description:typeof item.description === 'string' ? item.description : ''}))
      : [];
    return {
      id: agent?.id,
      name: typeof agent?.name === 'string' && agent.name ? agent.name : String(agent?.id ?? ''),
      models: modelList,
      defaultModel,
      modelMetadata,
      skills
    };
  }
  function normalizeSession(item) {
    if (!item || typeof item !== 'object') return item;
    return {
      ...item,
      model: typeof item.model === 'string' ? item.model : '',
      reasoningLevel: typeof item.reasoningLevel === 'string' && item.reasoningLevel ? item.reasoningLevel : 'none'
    };
  }

  let agents = [];
  let session = null;
  let stream;
  let status = '';
  let busy = false;
  let slashOpen = false;
  let slashOptions = [];
  let slashIndex = 0;
  let slashActiveName = '';
  let files = [];
  let offset = 0;
  let listVersion = 0;
  const turns = new Map();
  const queued = new Map();
  let usage = [0,0,0,0];
  let lastUsage = null;
  let preferredReasoning = 'none';
  let reasoning = 'none';
  let reasoningQueue = Promise.resolve();
  let sessionMenu = null;
  let renameTarget = null;
  let editState = null;
  let filePreviews = [];
  let queueCollapsed = false;
  let interactionCollapsed = false;
  const sessionItems = new WeakMap();
  const sessionPath = () => '/sessions/' + encodeURIComponent(session.id);
  const sessionPathFor = id => '/sessions/' + encodeURIComponent(id);

  async function request(path, body, method = body ? 'POST' : 'GET') {
    const headers = body != null ? jsonHeaders('application/json') : {Accept:'application/json'};
    if (method !== 'GET' && body == null) {
      const csrf = document.querySelector('meta[name=csrf]');
      if (csrf) headers[csrf.dataset.header] = csrf.content;
    }
    const response = await fetch(api + path, {
      method, headers, body:body == null ? undefined : JSON.stringify(body),
      signal:AbortSignal.timeout(30000), mode:'same-origin'
    });
    if (!response.ok) throw new Error(t('failed') + ' (HTTP ' + response.status + ')');
    const result = await response.text();
    return result ? JSON.parse(result) : null;
  }

  function notice(text = '', error = false) {
    el('status').textContent = text;
    el('status').classList.toggle('error', error);
  }
  function restoreFocusAfterAction(target) {
    if (!(target instanceof HTMLElement)) return;
    if (!target.isConnected && target.dataset.sessionId) {
      const id = target.dataset.sessionId;
      target = Array.from(el('sessions').querySelectorAll('button[data-session-id]'))
        .find(row => row.dataset.sessionId === id) || target;
    }
    if (!target.isConnected || target.disabled || target.hidden || target.closest('[hidden],[inert]')) return;
    const active = document.activeElement;
    if (active && active !== document.body && active !== document.documentElement && active !== target) return;
    target.focus({preventScroll:true});
  }
  async function perform(action, {returnFocus} = {}) {
    if (busy) return;
    busy = true;
    controls();
    notice();
    try { await action(); }
    catch (error) { notice(error.message || t('failed'), true); }
    finally {
      busy = false;
      controls();
      if (returnFocus) restoreFocusAfterAction(returnFocus);
    }
  }
  function closeSessionMenu({restoreFocus = false} = {}) {
    const menu = el('session-menu');
    if (!menu) return;
    const state = sessionMenu;
    sessionMenu = null;
    menu.hidden = true;
    menu.replaceChildren();
    if (restoreFocus && state?.row instanceof HTMLElement && state.row.isConnected) {
      state.row.focus({preventScroll:true});
    }
  }
  function positionSessionMenu(menu, x, y) {
    const margin = 8;
    const viewportWidth = document.documentElement.clientWidth || window.innerWidth;
    const viewportHeight = document.documentElement.clientHeight || window.innerHeight;
    const width = menu.offsetWidth;
    const height = menu.offsetHeight;
    let left = x;
    let top = y;
    if (left + width > viewportWidth - margin) left = viewportWidth - width - margin;
    if (top + height > viewportHeight - margin) top = viewportHeight - height - margin;
    menu.style.left = Math.max(margin, left) + 'px';
    menu.style.top = Math.max(margin, top) + 'px';
  }
  function openSessionMenu(item, row, {x, y}) {
    const target = item?.id ? (session?.id === item.id ? session : item) : null;
    if (!target || !row?.isConnected) return;
    const menu = el('session-menu');
    if (!menu) return;
    closeSessionMenu();
    closeSelects(null);
    menu.replaceChildren();
    const addItem = (action, iconName, key, run) => {
      const node = create('button', null);
      node.type = 'button';
      node.setAttribute('role','menuitem');
      node.dataset.action = action;
      node.append(icon(iconName), create('span', t(key)));
      node.onclick = event => {
        event.preventDefault();
        event.stopPropagation();
        closeSessionMenu();
        if (busy) return;
        run();
      };
      menu.append(node);
    };
    addItem('rename', 'edit', 'rename', () => openRenameDialog(row, target));
    addItem('pin', target.pinned ? 'unpin' : 'pin', target.pinned ? 'unpin' : 'pin',
      () => perform(() => change({pinned: !target.pinned}, target), {returnFocus: row}));
    addItem('archive', target.archived ? 'restore' : 'archive', target.archived ? 'restore' : 'archive',
      () => perform(() => change({archived: !target.archived}, target), {returnFocus: row}));
    addItem('export', 'download', 'exportChat',
      () => perform(() => exportSession(target), {returnFocus: row}));
    sessionMenu = {item: target, row};
    menu.hidden = false;
    menu.style.left = '0px';
    menu.style.top = '0px';
    positionSessionMenu(menu, x, y);
    menu.querySelector('[role="menuitem"]')?.focus({preventScroll:true});
  }
  const sessionMenuNode = el('session-menu');
  sessionMenuNode?.addEventListener('keydown', event => {
    if (!sessionMenu) return;
    const items = Array.from(sessionMenuNode.querySelectorAll('[role="menuitem"]:not(:disabled)'));
    if (!items.length) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Home' || event.key === 'End') {
      event.preventDefault();
      event.stopPropagation();
      const index = items.indexOf(document.activeElement);
      const current = index < 0 ? 0 : index;
      const next = event.key === 'Home' ? 0
        : event.key === 'End' ? items.length - 1
        : event.key === 'ArrowDown' ? (current + 1) % items.length
        : (current - 1 + items.length) % items.length;
      items[next].focus({preventScroll:true});
      return;
    }
    if (event.key === 'Tab') closeSessionMenu();
  });
  document.addEventListener('keydown', event => {
    if (!sessionMenu || event.key !== 'Escape') return;
    event.preventDefault();
    event.stopImmediatePropagation();
    closeSessionMenu({restoreFocus:true});
  }, true);
  document.addEventListener('pointerdown', event => {
    if (sessionMenu && event.target instanceof Node && !sessionMenuNode.contains(event.target)) {
      closeSessionMenu();
    }
  }, true);
  const closeMenuOnScroll = event => {
    if (sessionMenu && (!(event.target instanceof Node) || !sessionMenuNode.contains(event.target))) {
      closeSessionMenu();
    }
  };
  document.addEventListener('scroll', closeMenuOnScroll, true);
  window.addEventListener('scroll', closeMenuOnScroll, true);
  window.addEventListener('resize', () => closeSessionMenu());
  window.addEventListener('blur', () => closeSessionMenu());
  function button(text, action) {
    const node = create('button', text);
    node.onclick = () => perform(action);
    return node;
  }
  function iconButton(name, key, action, className) {
    const node = create('button', null, 'icon-btn' + (className ? ' ' + className : ''));
    node.type = 'button';
    const paint = (iconName, labelKey) => {
      node.replaceChildren(icon(iconName));
      node.title = t(labelKey);
      node.setAttribute('aria-label', t(labelKey));
    };
    paint(name, key);
    node.onclick = () => action(node);
    return node;
  }
  function copyButton(text, extraClass = 'code-copy') {
    const node = create('button', null, 'icon-btn' + (extraClass ? ' ' + extraClass : ''));
    node.type = 'button';
    let timer;
    function paint(copied) {
      const key = copied ? 'copied' : 'copy';
      node.replaceChildren(icon(copied ? 'check' : 'copy'));
      node.title = t(key);
      node.setAttribute('aria-label', t(key));
      node.classList.toggle('copied', copied);
    }
    paint(false);
    node.onclick = async event => {
      event?.preventDefault?.();
      try { await navigator.clipboard.writeText(text); }
      catch { notice(t('failed'), true); return; }
      paint(true);
      clearTimeout(timer);
      timer = setTimeout(() => paint(false), 1800);
    };
    return node;
  }

  // Current rows stay visible until the response arrives, so refreshes do not flash.
  async function list(reset = true) {
    const version = ++listVersion;
    const sessions = el('sessions');
    if (reset) offset = 0;
    sessions.setAttribute('aria-busy', 'true');
    const params = new URLSearchParams({offset, limit:100, q:el('query').value.trim()});
    el('more').hidden = true;
    try {
      const items = await request('/sessions?' + params);
      if (version !== listVersion) return;
      offset += items.length;
      const filter = el('filter').value;
      const rows = document.createDocumentFragment();
      for (const item of items) {
        if (filter === 'archived' ? !item.archived : item.archived || (filter === 'pinned' && !item.pinned)) continue;
        const row = button((item.pinned ? '☆ ' : '') + item.title, () => select(item));
        row.title = item.title + ' · ' + new Date(item.updatedAt).toLocaleString();
        row.dataset.sessionId = String(item.id);
        sessionItems.set(row, item);
        if (item.status !== 'idle') row.append(create('small', t(item.status)));
        row.classList.toggle('active', item.id === session?.id);
        if (item.id === session?.id) row.setAttribute('aria-current', 'true');
        rows.append(row);
      }
      if (reset) {
        closeSessionMenu();
        sessions.replaceChildren(rows);
      } else sessions.append(rows);
      el('more').hidden = items.length < 100;
      if (!sessions.children.length) sessions.append(create('div', t('empty'), 'empty-state'));
      sessions.removeAttribute('aria-busy');
    } catch (error) {
      if (version !== listVersion) return;
      if (reset) closeSessionMenu();
      const retry = button(t('retry'), () => list());
      if (reset) sessions.replaceChildren(retry);
      else sessions.append(retry);
      sessions.removeAttribute('aria-busy');
    }
  }
  let searchTimer;
  const queryInput = el('query');
  const clearQuery = el('clear-query');
  function syncQueryClear() {
    if (clearQuery) clearQuery.hidden = !queryInput.value;
  }
  queryInput.oninput = () => {
    syncQueryClear();
    clearTimeout(searchTimer);
    searchTimer = setTimeout(list, 250);
  };
  if (clearQuery) {
    clearQuery.onclick = () => {
      queryInput.value = '';
      syncQueryClear();
      list();
      queryInput.focus();
    };
  }
  syncQueryClear();
  el('more').onclick = () => list(false);
  el('filter').onchange = () => list();
  const sessionsNode = el('sessions');
  sessionsNode.addEventListener('contextmenu', event => {
    const row = event.target.closest?.('button[data-session-id]');
    const item = row && sessionsNode.contains(row) ? sessionItems.get(row) : null;
    if (!row || !item) {
      if (sessionMenu) closeSessionMenu();
      return;
    }
    event.preventDefault();
    openSessionMenu(item, row, {x:event.clientX, y:event.clientY});
  });
  sessionsNode.addEventListener('keydown', event => {
    if (event.key !== 'ContextMenu' && event.key !== 'Apps' && !(event.shiftKey && event.key === 'F10')) return;
    const row = event.target.closest?.('button[data-session-id]');
    const item = row && sessionsNode.contains(row) ? sessionItems.get(row) : null;
    if (!row || !item) return;
    event.preventDefault();
    const rect = row.getBoundingClientRect();
    openSessionMenu(item, row, {x:rect.left + 12, y:rect.bottom});
  });

  function currentAgent() {
    const id = el('agents').value;
    return agents.find(agent => agent.id === id) || null;
  }
  function closeSlashMenu() {
    slashOpen = false;
    slashOptions = [];
    slashIndex = 0;
    slashActiveName = '';
    const menu = el('slash-menu');
    if (menu) {
      menu.hidden = true;
      menu.replaceChildren();
    }
    input.setAttribute('aria-expanded', 'false');
    input.removeAttribute('aria-activedescendant');
  }
  function updateSlashActive(index) {
    if (!slashOptions.length) return;
    slashIndex = (index + slashOptions.length) % slashOptions.length;
    slashActiveName = slashOptions[slashIndex].name;
    const menu = el('slash-menu');
    Array.from(menu.children).forEach((item, i) => {
      const active = i === slashIndex;
      item.classList.toggle('active', active);
      item.setAttribute('aria-selected', String(active));
    });
    input.setAttribute('aria-activedescendant', 'slash-option-' + slashIndex);
    menu.children[slashIndex]?.scrollIntoView({block:'nearest'});
  }
  function renderSlashMenu() {
    const menu = el('slash-menu');
    menu.replaceChildren(...slashOptions.map((skill, index) => {
      const item = create('div', null, 'slash-option' + (index === slashIndex ? ' active' : ''));
      item.id = 'slash-option-' + index;
      item.setAttribute('role', 'option');
      item.setAttribute('aria-selected', String(index === slashIndex));
      item.dataset.name = skill.name;
      item.append(create('strong', '/' + skill.name));
      if (skill.description) item.append(create('span', skill.description, 'slash-option-desc'));
      item.onmousedown = event => event.preventDefault();
      item.onclick = event => {
        event.preventDefault();
        selectSlashSkill(index);
      };
      return item;
    }));
    input.setAttribute('aria-activedescendant', 'slash-option-' + slashIndex);
  }
  function updateSlashMenu() {
    if (busy) {
      closeSlashMenu();
      return;
    }
    const match = /^\/([a-zA-Z0-9_-]*)$/.exec(input.value);
    if (!match) {
      closeSlashMenu();
      return;
    }
    const skills = currentAgent()?.skills || [];
    if (!skills.length) {
      closeSlashMenu();
      return;
    }
    const query = match[1].toLowerCase();
    slashOptions = skills.filter(skill =>
      skill.name.toLowerCase().includes(query) || skill.description.toLowerCase().includes(query));
    if (!slashOptions.length) {
      closeSlashMenu();
      return;
    }
    const exact = query ? slashOptions.findIndex(skill => skill.name.toLowerCase() === query) : -1;
    const previous = slashOptions.findIndex(skill => skill.name === slashActiveName);
    slashIndex = exact >= 0 ? exact : (previous >= 0 ? previous : 0);
    slashActiveName = slashOptions[slashIndex].name;
    slashOpen = true;
    renderSlashMenu();
    input.setAttribute('aria-expanded', 'true');
    el('slash-menu').hidden = false;
  }
  function selectSlashSkill(index = slashIndex) {
    const skill = slashOptions[index];
    if (!skill) return;
    closeSlashMenu();
    input.value = '/' + skill.name + ' ';
    input.focus();
    try { input.setSelectionRange(input.value.length, input.value.length); } catch { /* ignore */ }
    input.oninput();
  }
  function slashKeydown(event) {
    if (!slashOpen || event.isComposing || event.keyCode === 229) return false;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      updateSlashActive(slashIndex + (event.key === 'ArrowDown' ? 1 : -1));
      return true;
    }
    if (event.key === 'Enter' || event.key === 'Tab') {
      event.preventDefault();
      selectSlashSkill(slashIndex);
      return true;
    }
    if (event.key === 'Escape') {
      event.preventDefault();
      closeSlashMenu();
      return true;
    }
    return false;
  }
  function currentModel() {
    const agent = currentAgent();
    if (!agent) return '';
    if (agent.models.length) {
      const value = el('models').value;
      if (value && agent.models.includes(value)) return value;
      return agent.defaultModel || agent.models[0] || '';
    }
    if (session && typeof session.model === 'string' && session.model) return session.model;
    return agent.defaultModel || '';
  }
  function currentMetadata() {
    const agent = currentAgent();
    const model = currentModel();
    if (!agent) return normalizeMetadata(null, model);
    return agent.modelMetadata[model] || agent.modelMetadata[agent.defaultModel] || normalizeMetadata(null, model);
  }
  function models(selected) {
    const agent = currentAgent();
    const options = agent?.models || [];
    const select = el('models');
    const requested = selected !== undefined ? selected : select.value;
    const next = options.includes(requested) ? requested
      : (agent && options.includes(agent.defaultModel)) ? agent.defaultModel : (options[0] || '');
    select.replaceChildren(...options.map(model => new Option(model, model)));
    select.value = next;
    select.hidden = !options.length;
    syncSelect(select);
    renderModelName();
  }
  function renderModelName() {
    const node = el('model-name');
    if (!node) return;
    const model = currentModel();
    const title = model ? t('model') + ': ' + model : '';
    node.textContent = model;
    node.hidden = !model || !el('models').hidden;
    node.title = title;
    if (title) node.setAttribute('aria-label', title);
    else node.removeAttribute('aria-label');
  }
  function reasoningLabel(level) {
    const key = 'r_' + level;
    return labels[key] ? t(key) : String(level);
  }
  function clampReasoning(level, levels = currentMetadata().reasoningLevels) {
    if (typeof level === 'string' && levels.includes(level)) return level;
    return levels.includes('none') ? 'none' : (levels[0] || 'none');
  }
  function newSessionReasoning(levels) {
    if (levels.includes(preferredReasoning)) return preferredReasoning;
    return levels.includes('none') ? 'none' : (levels[0] || 'none');
  }
  function renderReasoning() {
    const select = el('reasoning');
    const levels = currentMetadata().reasoningLevels;
    reasoning = levels.includes(reasoning) ? reasoning : clampReasoning(reasoning, levels);
    select.replaceChildren(...levels.map(level => new Option(reasoningLabel(level), level)));
    select.value = reasoning;
    select.hidden = levels.length <= 1;
    select.title = t('reasoning');
    syncSelect(select);
    renderModelName();
  }
  function reconcileReasoning({patchSession = false} = {}) {
    const levels = currentMetadata().reasoningLevels;
    const before = reasoning;
    if (!levels.includes(reasoning)) {
      reasoning = session ? clampReasoning('none', levels) : newSessionReasoning(levels);
    }
    renderReasoning();
    if (patchSession && session && before !== reasoning) {
      session.reasoningLevel = reasoning;
      saveReasoning(reasoning);
    }
    updateVision();
    updateUsage();
  }
  function saveReasoning(level) {
    if (!session) return;
    const id = session.id;
    reasoningQueue = reasoningQueue.then(async () => {
      try {
        const updated = await request('/sessions/' + encodeURIComponent(id), {reasoningLevel: level}, 'PATCH');
        preferredReasoning = level;
        if (session && session.id === id) {
          const merged = updated && typeof updated === 'object' ? {...session, ...updated} : {...session, reasoningLevel: level};
          session = normalizeSession({
            ...merged,
            model: session.model || merged.model || '',
            reasoningLevel: typeof merged.reasoningLevel === 'string' ? merged.reasoningLevel : level
          });
        }
      } catch (error) {
        if (session && session.id === id) notice(error.message || t('failed'), true);
      }
    });
  }
  const baseFormats = {md:'text/markdown',txt:'text/plain',csv:'text/csv',json:'application/json'};
  const imageFormats = {jpg:'image/jpeg',jpeg:'image/jpeg',webp:'image/webp',png:'image/png'};
  const clipboardImageTypes = Object.fromEntries(
    ['png','jpg','webp'].map(ext => [imageFormats[ext], ext]));
  const pdfEnabled = app.dataset.pdf === 'true';
  if (pdfEnabled) labels.files = labels.files.map(value => value + ' / PDF');
  const extension = name => {
    const value = String(name);
    const index = value.lastIndexOf('.');
    return index >= 0 ? value.slice(index + 1).toLowerCase() : '';
  };
  function formats() {
    return Object.assign({}, baseFormats, pdfEnabled ? {pdf:'application/pdf'} : {},
      currentMetadata().vision ? imageFormats : {});
  }
  const mime = file => formats()[extension(file.name)];
  function updateVision() {
    const extensions = ['txt','csv','md','json'];
    if (currentMetadata().vision) extensions.push('png','jpeg','jpg','webp');
    if (pdfEnabled) extensions.push('pdf');
    el('upload').accept = extensions.map(value => '.' + value).join(',');
  }
  function formatCompact(value) {
    if (!Number.isFinite(value) || value <= 0) return '0';
    if (value >= 1e6) {
      const scaled = value / 1e6;
      const digits = scaled >= 100 ? 0 : scaled >= 10 ? 1 : 2;
      return scaled.toFixed(digits).replace(/\.?0+$/, '') + 'M';
    }
    if (value >= 1e3) {
      const scaled = value / 1e3;
      const digits = scaled >= 100 ? 0 : scaled >= 10 ? 1 : 2;
      return scaled.toFixed(digits).replace(/\.?0+$/, '') + 'K';
    }
    return String(Math.round(value));
  }
  function updateUsage() {
    const node = el('usage');
    if (!node) return;
    if (!lastUsage) {
      node.textContent = '';
      node.title = '';
      node.classList.remove('warn');
      node.style.removeProperty('--usage');
      return;
    }
    const limit = currentMetadata().contextLength;
    const used = Number(lastUsage.input || 0) + Number(lastUsage.output || 0);
    const percent = limit > 0 ? Math.max(0, Math.round(used / limit * 100)) : 0;
    node.textContent = formatCompact(used) + ' / ' + formatCompact(limit) + ' (' + percent + '%)';
    node.title = t('context') + ' ' + node.textContent + ' · ' + t('usage') + ' ' + usage.join(' / ');
    node.classList.toggle('warn', percent >= 80);
    node.style.setProperty('--usage', Math.min(100, percent));
  }
  el('agents').onchange = () => {
    closeSlashMenu();
    models();
    reconcileReasoning({patchSession: !!session});
  };
  el('models').onchange = () => {
    reconcileReasoning({patchSession: !!session});
  };
  el('reasoning').onchange = () => {
    const select = el('reasoning');
    const levels = currentMetadata().reasoningLevels;
    const value = select.value;
    if (!levels.includes(value)) { renderReasoning(); return; }
    if (reasoning === value) return;
    reasoning = value;
    preferredReasoning = value;
    if (session) {
      session.reasoningLevel = value;
      saveReasoning(value);
    }
    updateUsage();
  };

  function updateMode() {
    const running = ['running','waiting_user'].includes(status);
    const show = running && !!input.value.trim();
    el('mode').hidden = !show;
    if (!show || files.length) el('mode').value = 'queue';
    el('mode').disabled = files.length > 0;
    syncSelect(el('mode'));
  }
  function updateSend() {
    const send = el('sak-send');
    const running = ['running','waiting_user'].includes(status);
    const hasText = !!input.value.trim();
    const stopping = running && !hasText;
    send.type = stopping ? 'button' : 'submit';
    send.dataset.action = stopping ? 'stop' : 'send';
    send.classList.toggle('stop', stopping);
    send.disabled = busy || (stopping ? false : (!hasText || !agents.length));
    const key = stopping ? 'cancel' : 'send';
    send.replaceChildren(icon(stopping ? 'stop' : 'up'));
    send.title = t(key);
    send.setAttribute('aria-label', t(key));
  }
  function controls() {
    if (busy) closeSlashMenu();
    if (busy) setDrop(false);
    const running = ['running','waiting_user'].includes(status);
    updateMode();
    el('agents').disabled = busy || !!session;
    updateSend();
    for (const id of ['attach','models','reasoning','new','quick','manage','title','import']) el(id).disabled = busy;
    for (const id of ['agents','models','reasoning','mode']) syncSelect(el(id));
    for (const item of turns.values()) {
      if (item.editButton) item.editButton.disabled = busy || running;
    }
    for (const node of el('queue-list')?.querySelectorAll('.queue-action') || []) node.disabled = busy;
    if (el('edit-cancel')) el('edit-cancel').disabled = busy;
    syncEditBanner();
    input.readOnly = busy;
    el('interaction').inert = busy;
  }
  function select(item, preserve = false) {
    stream?.close();
    stream = null;
    cancelBottom();
    closeSlashMenu();
    editState = null;
    syncEditBanner();
    followBottom = true;
    userScrollIntent = false;
    session = normalizeSession(item);
    turns.clear();
    queued.clear();
    renderQueued();
    interactionCollapsed = false;
    usage = [0,0,0,0];
    lastUsage = null;
    updateUsage();
    messages.querySelectorAll('.content-block, .reasoning-block').forEach(cancelFrame);
    messages.replaceChildren();
    messages.scrollTop = 0;
    el('bottom').hidden = true;
    el('interaction').hidden = true;
    status = session?.status || '';
    if (!preserve) {
      files = [];
      input.value = '';
      input.oninput();
      renderFiles();
    }
    main.classList.toggle('empty', !session);
    updateUrl(session);
    if (mobile.matches) sidebar(false);
    el('title').textContent = session?.title || '';
    el('title').title = session?.title || '';
    if (session) {
      if (session.agentId && agents.some(agent => agent.id === session.agentId)) {
        el('agents').value = session.agentId;
        syncSelect(el('agents'));
      }
      models(session.model);
      const restored = session.reasoningLevel || 'none';
      reasoning = restored;
      renderReasoning();
      session.reasoningLevel = reasoning;
      if (reasoning === restored) preferredReasoning = reasoning;
      updateVision();
      updateUsage();
      subscribe();
    } else {
      models();
      reasoning = newSessionReasoning(currentMetadata().reasoningLevels);
      renderReasoning();
      updateVision();
      updateUsage();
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
      } else if (['running','waiting_user'].includes(status)) notice(t('reconnect'));
    };
    source.onopen = () => {
      if (source === stream && el('status').textContent === t('reconnect')) notice();
    };
  }

  const BOTTOM_THRESHOLD = 72;
  let followBottom = true;
  let userScrollIntent = false;
  let pendingRenderFrames = 0;
  let bottomFrame = 0;
  let bottomTimer = 0;
  function bottom() {
    followBottom = true;
    userScrollIntent = false;
    el('bottom').hidden = true;
    messages.scrollTop = messages.scrollHeight;
    if (pendingRenderFrames > 0) scheduleBottom();
  }
  function cancelBottom() {
    if (bottomFrame) {
      cancelAnimationFrame(bottomFrame);
      bottomFrame = 0;
    }
    if (bottomTimer) {
      clearTimeout(bottomTimer);
      bottomTimer = 0;
    }
  }
  function scheduleBottom() {
    if (!followBottom) return;
    cancelBottom();
    const run = () => {
      cancelBottom();
      if (!followBottom) return;
      if (pendingRenderFrames > 0) {
        scheduleBottom();
        return;
      }
      bottom();
    };
    bottomFrame = requestAnimationFrame(run);
    bottomTimer = setTimeout(run, 40);
  }
  el('bottom').onclick = () => bottom();
  messages.onscroll = () => {
    const distance = messages.scrollHeight - messages.scrollTop - messages.clientHeight;
    if (distance < BOTTOM_THRESHOLD) {
      followBottom = true;
      userScrollIntent = false;
      el('bottom').hidden = true;
      return;
    }
    if ((bottomFrame || bottomTimer || pendingRenderFrames > 0) && !userScrollIntent) return;
    followBottom = false;
    el('bottom').hidden = false;
  };
  messages.addEventListener('wheel', event => {
    if (event.deltaY < 0) userScrollIntent = true;
    else if (event.deltaY > 0) userScrollIntent = false;
  }, {passive:true});
  let touchY = null;
  messages.addEventListener('touchstart', event => {
    touchY = event.touches?.[0]?.clientY ?? null;
  }, {passive:true});
  messages.addEventListener('touchmove', event => {
    const y = event.touches?.[0]?.clientY;
    if (touchY == null || y == null) return;
    if (y > touchY) userScrollIntent = true;
    else if (y < touchY) userScrollIntent = false;
    touchY = y;
  }, {passive:true});
  messages.addEventListener('touchend', () => { touchY = null; }, {passive:true});
  messages.addEventListener('touchcancel', () => { touchY = null; }, {passive:true});
  messages.addEventListener('keydown', event => {
    if (['ArrowUp','PageUp','Home'].includes(event.key)) userScrollIntent = true;
    else if (['ArrowDown','PageDown','End'].includes(event.key)) userScrollIntent = false;
  });
  messages.addEventListener('pointerdown', event => {
    if (event.target === messages) userScrollIntent = true;
  });
  const IMAGE_MIMES = new Set(['image/png', 'image/jpeg', 'image/webp']);
  function userAttachments(attachments) {
    const items = Array.isArray(attachments) ? attachments : [];
    const valid = [];
    for (const item of items) {
      if (valid.length >= 4) break;
      if (!item || typeof item !== 'object') continue;
      const name = typeof item.name === 'string' ? item.name : '';
      const mimeType = typeof item.mimeType === 'string' ? item.mimeType.toLowerCase() : '';
      const data = typeof item.data === 'string' ? item.data : '';
      if (IMAGE_MIMES.has(mimeType)) {
        if (!name || !/^[A-Za-z0-9+/=]+$/.test(data)) continue;
        valid.push({type:'image', name, mimeType, data});
      } else if (name) {
        valid.push({type:'file', name, mimeType, data});
      }
    }
    return valid;
  }
  function userMessage(text, attachments = [], skill = '') {
    const bubble = create('div', null, 'user');
    const skillName = typeof skill === 'string' ? skill.trim() : '';
    if (skillName) {
      const tag = create('span', '/' + skillName, 'user-skill');
      tag.title = '/' + skillName;
      bubble.append(tag);
    }
    const valid = userAttachments(attachments);
    if (valid.length) {
      const box = create('div', null, 'user-attachments');
      for (const item of valid) {
        if (item.type === 'image') {
          const image = create('img', null, 'user-attachment-image');
          image.alt = item.name;
          image.loading = 'lazy';
          image.setAttribute('src', 'data:' + item.mimeType + ';base64,' + item.data);
          box.append(image);
        } else {
          const chip = create('div', null, 'user-attachment');
          chip.title = item.name;
          chip.append(icon('attach'), create('span', item.name, 'user-attachment-name'));
          box.append(chip);
        }
      }
      bubble.append(box);
    }
    const message = typeof text === 'string' ? text : '';
    if (message) bubble.append(create('div', message, 'user-text'));
    if (!bubble.childNodes.length) bubble.append(create('div', '', 'user-text'));
    return bubble;
  }
  function newTurn(id, text, attachments = [], skill = '') {
    messages.querySelectorAll('.retry').forEach(item => item.hidden = true);
    const article = create('article');
    article.dataset.state = 'running';
    const details = create('details', null, 'process');
    details.open = true;
    const summary = create('summary', t('running') + '…');
    const steps = create('div', null, 'timeline');
    const prose = create('div', '', 'prose');
    const actions = create('div', '', 'controls message-actions');
    const userActions = create('div', '', 'controls user-actions');
    const userBlock = create('div', null, 'user-block');
    const userData = {
      turnId:id,
      text:typeof text === 'string' ? text : '',
      skill:typeof skill === 'string' ? skill.trim() : '',
      attachments:userAttachments(attachments).filter(item => item.data)
        .map(item => ({name:item.name, mimeType:item.mimeType, data:item.data}))
    };
    const turn = {
      article, details, summary, steps, prose, actions, userActions, userData, editButton:null,
      text:'', tools:new Map(), manual:false, current:null
    };
    const copyText = userData.text || (userData.skill ? '/' + userData.skill : '');
    const edit = iconButton('edit', 'editMessage', () => startEdit(turn), 'msg-action');
    edit.disabled = busy || ['running','waiting_user'].includes(status);
    turn.editButton = edit;
    userActions.append(copyButton(copyText, 'msg-action'), edit);
    userBlock.append(userMessage(text, attachments, skill), userActions);
    summary.onclick = () => { turn.manual = true; };
    details.append(summary, steps);
    article.append(userBlock, details, prose, actions);
    messages.append(article);
    turns.set(id, turn);
    return turn;
  }
  function contentBlock(turn) {
    const block = create('div', null, 'content-block');
    block._text = '';
    block._frame = 0;
    block._timer = 0;
    turn.steps.append(block);
    turn.current = {type:'content', node:block};
    return block;
  }
  function cancelFrame(node) {
    if (!node) return;
    if (node._frame) {
      cancelAnimationFrame(node._frame);
      node._frame = 0;
    }
    if (node._timer) {
      clearTimeout(node._timer);
      node._timer = 0;
    }
    if (node._renderPending) {
      node._renderPending = false;
      pendingRenderFrames = Math.max(0, pendingRenderFrames - 1);
    }
  }
  function scheduleNodeFrame(node, render) {
    if (node._frame || node._timer) return;
    node._renderPending = true;
    pendingRenderFrames++;
    let active = true;
    const run = () => {
      if (!active) return;
      active = false;
      cancelFrame(node);
      if (!node.isConnected) return;
      render();
    };
    node._frame = requestAnimationFrame(run);
    node._timer = setTimeout(run, 40);
  }
  function scheduleContent(block) {
    scheduleNodeFrame(block, () => markdown(block, block._text || ''));
  }
  function scheduleReasoning(block) {
    scheduleNodeFrame(block, () => {
      if (block._body?.isConnected) block._body.textContent = block._text || '';
    });
  }
  function reasoningBlock(turn) {
    const block = create('div', null, 'reasoning-block');
    const header = create('span', null, 'reasoning-label');
    header.append(icon('brainstorm'), create('span', t('thinking')));
    const body = create('span', null, 'reasoning-text');
    block.append(header, body);
    block._text = '';
    block._frame = 0;
    block._timer = 0;
    block._body = body;
    turn.steps.append(block);
    turn.current = {type:'reasoning', node:block};
    return block;
  }
  function flushBlock(block) {
    cancelFrame(block);
    if (!block.isConnected) return;
    if (block.classList.contains('content-block')) markdown(block, block._text || '');
    else if (block._body) block._body.textContent = block._text || '';
  }
  function flushTurn(turn) {
    for (const block of turn.steps.querySelectorAll('.content-block, .reasoning-block')) flushBlock(block);
  }
  function trimFinal(turn, finalText) {
    if (!finalText) return;
    const children = Array.from(turn.steps.children);
    const tail = [];
    for (let i = children.length - 1; i >= 0; i--) {
      if (children[i].classList.contains('content-block')) tail.unshift(children[i]);
      else break;
    }
    if (!tail.length) return;
    const combined = tail.map(node => node._text || '').join('');
    if (!combined) return;
    if (finalText.endsWith(combined)) {
      tail.forEach(node => {
        cancelFrame(node);
        node.remove();
      });
    } else if (combined.endsWith(finalText)) {
      let remove = finalText.length;
      for (let i = tail.length - 1; i >= 0 && remove > 0; i--) {
        const node = tail[i];
        const text = node._text || '';
        if (remove >= text.length) {
          remove -= text.length;
          cancelFrame(node);
          node.remove();
        } else {
          cancelFrame(node);
          node._text = text.slice(0, text.length - remove);
          remove = 0;
          markdown(node, node._text);
        }
      }
    }
  }
  function formatJson(value) {
    if (value === undefined || value === null) return '';
    if (typeof value === 'string') {
      if (!value.trim()) return '';
      try {
        return JSON.stringify(JSON.parse(value), null, 2);
      } catch {
        return value;
      }
    }
    try {
      const formatted = JSON.stringify(value, null, 2);
      return formatted === undefined ? String(value) : formatted;
    } catch {
      return String(value);
    }
  }
  function renderTool(row, data) {
    const status = typeof data?.status === 'string' && data.status ? data.status : 'running';
    const key = status === 'failed' ? 'failure' : status;
    const labelText = labels[key] ? t(key) : status;
    const iconName = {running:'spinner', succeeded:'check', failed:'close', denied:'ban', cancelled:'stop', timeout:'clock'}[status] || 'clock';
    const name = typeof data?.name === 'string' ? data.name : '';
    const description = typeof data?.description === 'string' ? data.description.trim() : '';
    const state = row._tool;
    const statusIcon = icon(iconName, 'tool-status status-' + status + (status === 'running' ? ' spin' : ''));
    state.summary.replaceChildren(statusIcon,
      create('span', description || name, description ? 'tool-name tool-description' : 'tool-name'),
      icon('chevron', 'tool-chevron'));
    const accessible = description ? description + ' · ' + name + ' · ' + labelText : name + ' · ' + labelText;
    state.summary.title = accessible;
    state.summary.setAttribute('aria-label', accessible);
    row.dataset.status = status;
    const detail = state.body;
    detail.replaceChildren();
    if (description && name) detail.append(create('div', name, 'tool-detail-name'));
    const argsSection = create('section', null, 'tool-section');
    argsSection.append(create('div', t('arguments'), 'tool-label'));
    const argsText = formatJson(data?.arguments);
    if (argsText.trim()) argsSection.append(create('pre', argsText, 'tool-json'));
    else argsSection.append(create('div', t('noArguments'), 'tool-empty'));
    detail.append(argsSection);
    const terminal = ['succeeded','failed','denied','timeout','cancelled'].includes(status);
    const failed = ['failed','denied','timeout','cancelled'].includes(status);
    const resultText = formatJson(data?.result);
    if (terminal || resultText.trim()) {
      const resultSection = create('section', null, 'tool-section' + (failed ? ' error' : ''));
      resultSection.append(create('div', t(failed ? 'toolError' : 'result'), 'tool-label'));
      if (resultText.trim()) resultSection.append(create('pre', resultText, 'tool-json'));
      else resultSection.append(create('div', t('noResult'), 'tool-empty'));
      detail.append(resultSection);
    }
  }
  function syncInteractionToggle() {
    const panel = el('interaction');
    if (!panel) return;
    const toggle = panel.querySelector('.panel-toggle');
    const body = el('interaction-body');
    if (!toggle || !body) return;
    toggle.setAttribute('aria-expanded', String(!interactionCollapsed));
    body.hidden = interactionCollapsed;
    const title = t(panel.dataset.type || 'question');
    const label = title + ' · ' + t(interactionCollapsed ? 'expandPanel' : 'collapsePanel');
    toggle.title = label;
    toggle.setAttribute('aria-label', label);
  }
  function interaction(type, data) {
    const panel = el('interaction');
    panel.hidden = false;
    panel.dataset.type = type;
    interactionCollapsed = false;
    const header = create('button', null, 'panel-toggle');
    header.type = 'button';
    header.setAttribute('aria-expanded', 'true');
    header.setAttribute('aria-controls', 'interaction-body');
    const badge = create('span', null, 'panel-icon');
    badge.setAttribute('aria-hidden', 'true');
    badge.append(icon(type === 'permission' ? 'shield' : 'help'));
    const title = create('span', t(type), 'panel-title');
    const chevron = create('span', null, 'panel-chevron');
    chevron.append(icon('chevron'));
    header.append(badge, title, chevron);
    header.onclick = () => {
      interactionCollapsed = !interactionCollapsed;
      syncInteractionToggle();
    };
    const body = create('div', null, 'panel-body');
    body.id = 'interaction-body';
    panel.replaceChildren(header, body);
    const answer = value => request(sessionPath() + '/answers', {interactionId:data.interactionId,answer:value});
    if (type === 'permission') {
      const description = typeof data?.description === 'string' ? data.description.trim() : '';
      const name = typeof data?.name === 'string' ? data.name : '';
      if (description) body.append(create('p', description, 'permission-description'));
      const deny = button(t('deny'), () => answer('deny'));
      deny.className = 'permission-deny';
      const allow = button(t('allow'), () => {
        if (!el('confirm').checked || window.confirm(t('approve'))) return answer('allow');
      });
      allow.className = 'permission-allow';
      const actions = create('div', null, 'permission-actions');
      actions.append(deny, allow);
      body.append(create('div', name, description ? 'permission-tool' : ''), create('pre', formatJson(data.arguments)),
        actions);
    } else {
      const rawQuestions = Array.isArray(data?.questions) && data.questions.length
        ? data.questions
        : [{question:data?.question ?? data?.text ?? '', options:data?.options}];
      const questions = rawQuestions.map((item, index) => {
        const options = (Array.isArray(item?.options) ? item.options : []).map(option => {
          if (typeof option === 'string') return {label:option, description:''};
          if (!option || typeof option !== 'object') return null;
          const label = typeof option.label === 'string' ? option.label : '';
          if (!label) return null;
          return {label, description:typeof option.description === 'string' ? option.description : ''};
        }).filter(Boolean);
        const header = typeof item?.header === 'string' && item.header.trim()
          ? item.header.trim() : t('questionLabel') + ' ' + (index + 1);
        return {
          header,
          question:typeof item?.question === 'string' ? item.question
            : (typeof item?.text === 'string' ? item.text : ''),
          options,
          multiple:!!item?.multiple
        };
      });
      if (!questions.length) {
        questions.push({header:t('questionLabel') + ' 1', question:'', options:[], multiple:false});
      }
      const states = questions.map(() => ({selected:new Set(), custom:''}));
      let page = 0;
      let submitting = false;
      const flow = create('div', null, 'question-flow');
      const nav = create('div', null, 'question-nav');
      const pageButton = (key, direction) => {
        const node = create('button', null, 'question-nav-btn');
        node.type = 'button';
        node.dataset.direction = direction;
        label(node, key);
        node.append(icon('chevron'));
        return node;
      };
      const prev = pageButton('previousQuestion', 'previous');
      const next = pageButton('nextQuestion', 'next');
      const pageInfo = create('span', '', 'question-page');
      nav.append(prev, pageInfo, next);
      const progress = create('div', null, 'question-progress');
      progress.setAttribute('aria-hidden', 'true');
      progress.append(...questions.map(() => create('span')));
      nav.hidden = progress.hidden = questions.length <= 1;
      const card = create('div', null, 'question-card');
      const meta = create('div', null, 'question-meta');
      const headerEl = create('div', null, 'question-header');
      const hint = create('span', t('multipleHint'), 'question-hint');
      meta.append(headerEl, hint);
      const textEl = create('div', null, 'question-text');
      textEl.id = 'question-text';
      const optionsEl = create('div', null, 'question-options');
      optionsEl.setAttribute('role', 'group');
      optionsEl.setAttribute('aria-labelledby', textEl.id);
      const customLabel = create('label', null, 'question-custom');
      const customInput = create('input');
      customInput.type = 'text';
      customInput.maxLength = 16384;
      customInput.autocomplete = 'off';
      label(customInput, 'customAnswer');
      customLabel.append(create('span', t('customAnswer'), 'sr-only'), customInput);
      card.append(meta, textEl, optionsEl, customLabel);
      const actions = create('div', null, 'question-actions');
      const submit = create('button', t('submitAnswers'), 'question-submit');
      submit.type = 'button';
      actions.append(nav, submit);
      flow.append(progress, card, actions);
      body.append(flow);
      const answerOf = index => {
        const state = states[index];
        const custom = state.custom.trim();
        if (custom) return custom;
        return Array.from(state.selected).sort((left, right) => left - right)
          .map(optionIndex => questions[index].options[optionIndex]?.label || '')
          .filter(Boolean).join(', ');
      };
      const allAnswered = () => questions.every((_, index) => !!answerOf(index));
      let optionButtons = [];
      const paintOptions = () => {
        const state = states[page];
        optionButtons.forEach((btn, index) => {
          btn.setAttribute('aria-pressed', String(state.selected.has(index)));
        });
      };
      const updateControls = () => {
        prev.disabled = submitting || page === 0;
        next.disabled = submitting || page === questions.length - 1;
        pageInfo.textContent = (page + 1) + ' / ' + questions.length;
        pageInfo.setAttribute('aria-label',
          t('questionPage') + ' ' + (page + 1) + ' / ' + questions.length);
        submit.disabled = submitting || !allAnswered();
        Array.from(progress.children).forEach((segment, index) => {
          segment.classList.toggle('answered', !!answerOf(index));
          segment.classList.toggle('current', index === page);
        });
      };
      const renderPage = () => {
        const question = questions[page];
        const state = states[page];
        headerEl.textContent = question.header;
        textEl.textContent = question.question;
        hint.hidden = !question.multiple || !question.options.length;
        optionsEl.dataset.multiple = String(question.multiple);
        customInput.placeholder = t(question.options.length ? 'otherAnswer' : 'answer');
        optionsEl.replaceChildren();
        optionButtons = [];
        if (!question.options.length) {
          optionsEl.hidden = true;
        } else {
          optionsEl.hidden = false;
          question.options.forEach((option, index) => {
            const btn = create('button', null, 'question-option');
            btn.type = 'button';
            btn.dataset.index = String(index);
            btn.setAttribute('aria-pressed', String(state.selected.has(index)));
            btn.append(create('span', option.label, 'question-option-label'));
            if (option.description) {
              btn.append(create('span', option.description, 'question-option-desc'));
            }
            btn.onclick = () => {
              if (submitting) return;
              if (question.multiple) {
                if (state.selected.has(index)) state.selected.delete(index);
                else state.selected.add(index);
              } else {
                state.selected.clear();
                state.selected.add(index);
              }
              state.custom = '';
              customInput.value = '';
              paintOptions();
              updateControls();
            };
            optionButtons.push(btn);
            optionsEl.append(btn);
          });
        }
        customInput.value = state.custom;
        updateControls();
      };
      customInput.oninput = () => {
        const state = states[page];
        state.custom = customInput.value;
        if (customInput.value.trim() && state.selected.size) {
          state.selected.clear();
          paintOptions();
        }
        updateControls();
      };
      customInput.onkeydown = event => {
        if (event.key === 'Enter' && !event.isComposing) {
          event.preventDefault();
          if (!submit.disabled) submit.click();
          else if (!next.disabled) next.click();
        }
      };
      prev.onclick = () => {
        if (submitting || page === 0) return;
        page--;
        renderPage();
        body.scrollTop = 0;
      };
      next.onclick = () => {
        if (submitting || page === questions.length - 1) return;
        page++;
        renderPage();
        body.scrollTop = 0;
      };
      submit.onclick = () => {
        if (busy || submitting || !allAnswered()) return;
        const answers = questions.map((_, index) => answerOf(index));
        submitting = true;
        updateControls();
        perform(async () => {
          try {
            await request(sessionPath() + '/answers', {interactionId:data.interactionId, answers});
          } catch (error) {
            submitting = false;
            updateControls();
            throw error;
          }
        });
      };
      renderPage();
    }
    syncInteractionToggle();
  }
  let refresh;
  const BREAK_EVENTS = new Set(['tool','task','plan','steered','compaction','permission','question',
    'answered','final','done','error','cancelled']);
  function receive({type, data, turnId}) {
    const follow = followBottom;
    if (type === 'queued') {
      queued.set(turnId, normalizeQueuedItem(turnId, data));
      renderQueued();
      return;
    }
    if (type === 'steered' || type === 'user' || type === 'cancelled') {
      if (queued.delete(turnId)) renderQueued();
    }
    if (type === 'error' && queued.has(turnId)) {
      const item = queued.get(turnId);
      newTurn(turnId, item.text, item.attachments, item.skill);
      queued.delete(turnId);
      renderQueued();
    }
    if (type === 'user') {
      newTurn(turnId, data?.text ?? '', data?.attachments, typeof data?.skill === 'string' ? data.skill : '');
      if (data?.model && currentAgent()?.models.includes(data.model)) {
        el('models').value = data.model;
        syncSelect(el('models'));
        reasoning = clampReasoning(reasoning, currentMetadata().reasoningLevels);
        renderReasoning();
        updateVision();
        updateUsage();
      }
      status = 'running';
    }
    const turn = turns.get(type === 'steered' ? data.parentId : turnId);
    if (!turn) return;
    const {details,summary,steps,prose,actions} = turn;
    if (['final','done','error','cancelled'].includes(type)) flushTurn(turn);
    if (BREAK_EVENTS.has(type)) turn.current = null;
    switch (type) {
      case 'delta': {
        const text = typeof data?.text === 'string' ? data.text : '';
        turn.text += text;
        let block = turn.current?.type === 'content' ? turn.current.node : null;
        if (!block) block = contentBlock(turn);
        block._text += text;
        scheduleContent(block);
        if (follow) scheduleBottom();
        return;
      }
      case 'reasoning': {
        const text = typeof data?.text === 'string' ? data.text : '';
        if (!text) return;
        let block = turn.current?.type === 'reasoning' ? turn.current.node : null;
        if (!block) block = reasoningBlock(turn);
        block._text += text;
        scheduleReasoning(block);
        if (follow) scheduleBottom();
        return;
      }
      case 'final': {
        const text = typeof data?.text === 'string' ? data.text : turn.text;
        turn.text = text;
        turn.current = null;
        markdown(prose, text);
        trimFinal(turn, text);
        break;
      }
      case 'usage': {
        const next = {
          input:Number(data?.input || 0), output:Number(data?.output || 0),
          cacheRead:Number(data?.cacheRead || 0), cacheWrite:Number(data?.cacheWrite || 0)
        };
        lastUsage = next;
        usage[0] += next.input;
        usage[1] += next.output;
        usage[2] += next.cacheRead;
        usage[3] += next.cacheWrite;
        updateUsage();
        break;
      }
      case 'task': case 'tool': {
        if (!turn.tools.has(data.id)) {
          const row = create('details', null, 'tool-row');
          const summary = create('summary', null, 'tool-summary');
          const body = create('div', null, 'tool-detail');
          row.append(summary, body);
          row._tool = {summary, body};
          turn.tools.set(data.id, row);
          steps.append(row);
        }
        renderTool(turn.tools.get(data.id), data);
        break;
      }
      case 'compaction':
        steps.append(create('div', t(type) + ' · ' + data.before + ' → ' + data.after));
        break;
      case 'plan': case 'steered':
        steps.append(create('p', data.text));
        break;
      case 'permission': case 'question': {
        const description = typeof data?.description === 'string' ? data.description.trim() : '';
        const questionSummary = Array.isArray(data?.questions)
          ? (data.questions[0]?.question || data.questions[0]?.header || '') : (data?.question || '');
        status = 'waiting_user';
        turn.article.dataset.state = 'waiting';
        summary.textContent = t(status);
        steps.append(create('div', (type === 'permission' && description) || questionSummary || data.name || ''));
        interaction(type, data);
        break;
      }
      case 'answered':
        el('interaction').hidden = true;
        status = 'running';
        turn.article.dataset.state = 'running';
        summary.textContent = t(status) + '…';
        break;
      case 'done': case 'error': case 'cancelled': {
        status = 'idle';
        turn.article.dataset.state = type;
        el('interaction').hidden = true;
        summary.textContent = t(type);
        if (!turn.manual) details.open = el('expand').checked;
        if (type === 'done') {
          const text = (typeof data?.text === 'string' && data.text) ? data.text : turn.text;
          turn.text = text;
          turn.current = null;
          markdown(prose, text);
          trimFinal(turn, text);
          details.hidden = !steps.childNodes.length;
          actions.replaceChildren(copyButton(text, 'msg-action'),
            iconButton('fork', 'fork', () => perform(async () => {
              select(await request(sessionPath() + '/fork', {turnId}));
            }), 'msg-action'));
        } else {
          actions.append(create('span', type === 'cancelled' ? t(type) : data?.text || t(type), 'error'));
        }
        if (type !== 'done') {
          const retry = button(t('retry'), () => request(sessionPath() + '/retry', {}));
          retry.className = 'retry';
          actions.append(retry);
        }
        break;
      }
    }
    if (follow) scheduleBottom();
    if (['user','done','error','cancelled','question','permission','answered'].includes(type)) {
      controls();
      clearTimeout(refresh);
      refresh = setTimeout(list, 250);
    }
  }

  async function change(patch, target = session) {
    if (!target?.id) return;
    const current = !!session && session.id === target.id;
    const updated = await request(sessionPathFor(target.id), patch, 'PATCH');
    const result = updated && typeof updated === 'object' ? updated : {};
    if (current) {
      session = normalizeSession({...session, ...result});
      el('title').textContent = session.title;
      el('title').title = session.title;
    } else {
      Object.assign(target, normalizeSession({...target, ...result}));
    }
    closeAllDialogs();
    await list();
  }
  function openRenameDialog(returnFocus, target = session) {
    if (!target?.id) return;
    renameTarget = target;
    el('rename-input').value = target.title || '';
    openDialog(el('rename-dialog'), {focus: el('rename-input'), returnFocus});
  }
  function submitRename() {
    const target = renameTarget || session;
    if (!target?.id) {
      closeDialog(el('rename-dialog'));
      return;
    }
    const title = el('rename-input').value.trim();
    if (!title) {
      el('rename-input').focus();
      return;
    }
    const returnFocus = closeDialog(el('rename-dialog'));
    renameTarget = null;
    perform(() => change({title}, target), {returnFocus});
  }
  async function exportSession(target) {
    if (!target?.id) return;
    const archive = await request(sessionPathFor(target.id) + '/export');
    const blob = new Blob([JSON.stringify(archive, null, 2)], {type:'application/json'});
    const link = create('a');
    link.href = URL.createObjectURL(blob);
    link.download = target.id + '.json';
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 30000);
  }
  el('rename-form').onsubmit = event => {
    event.preventDefault();
    submitRename();
  };
  el('rename-input').onkeydown = event => {
    if (event.key === 'Enter' && !event.isComposing && event.keyCode !== 229) {
      event.preventDefault();
      submitRename();
    }
  };
  el('rename-cancel').onclick = () => {
    renameTarget = null;
    closeDialog(el('rename-dialog'));
  };
  syncActionLabels();
  el('manage').onclick = () => {
    if (!session) return;
    syncActionLabels();
    openDialog(el('actions'), {returnFocus: el('manage')});
  };
  el('rename').onclick = () => {
    closeDialog(el('actions'));
    openRenameDialog(el('manage'), session);
  };
  el('title').onclick = () => openRenameDialog(el('title'), session);
  el('pin').onclick = () => perform(() => change({pinned:!session.pinned}), {returnFocus: el('manage')});
  el('archive').onclick = () => perform(() => change({archived:!session.archived}), {returnFocus: el('manage')});
  el('export').onclick = () => perform(async () => {
    await exportSession(session);
    closeDialog(el('actions'));
  }, {returnFocus: el('manage')});
  el('import').onclick = () => el('json').click();
  el('json').onchange = event => perform(async () => {
    const file = event.target.files[0];
    event.target.value = '';
    if (!file) return;
    if (file.size > 32 * 1024 * 1024) throw new Error(t('failed'));
    select(await request('/sessions/import', JSON.parse(await file.text())));
  });
  el('sak-send').onclick = event => {
    if (el('sak-send').dataset.action === 'stop') {
      event.preventDefault();
      if (session) perform(() => request(sessionPath() + '/cancel', {}));
    }
  };

  function attachment(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(reader.error);
      reader.onload = () => resolve({
        name:file.name,
        mimeType:String(file.type || mime(file) || '').toLowerCase(),
        data:reader.result.split(',')[1]
      });
      reader.readAsDataURL(file);
    });
  }
  function fileFromAttachment(item) {
    if (!item || !item.name || typeof item.data !== 'string' || !item.data) return null;
    try {
      const binary = atob(item.data);
      const bytes = new Uint8Array(binary.length);
      for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
      return new File([bytes], item.name, {
        type:item.mimeType || 'application/octet-stream', lastModified:Date.now()
      });
    } catch {
      return null;
    }
  }
  function syncEditBanner() {
    const banner = el('edit-banner');
    if (banner) banner.hidden = !editState;
    const cancel = el('edit-cancel');
    if (cancel) cancel.disabled = busy;
  }
  function startEdit(turn) {
    if (busy || ['running','waiting_user'].includes(status) || !session) return;
    const data = turn?.userData;
    if (!data?.turnId) return;
    const draft = editState ? editState.draft : {text:input.value, files:files.slice()};
    editState = {turnId:data.turnId, draft};
    const text = data.text || '';
    input.value = data.skill ? '/' + data.skill + (text ? ' ' + text : '') : text;
    files = (data.attachments || []).map(fileFromAttachment).filter(Boolean);
    renderFiles();
    input.oninput();
    closeSlashMenu();
    syncEditBanner();
    input.focus();
    const end = input.value.length;
    try { input.setSelectionRange(end, end); } catch { /* ignore */ }
  }
  function cancelEdit() {
    if (!editState || busy) return;
    const draft = editState.draft;
    editState = null;
    input.value = draft.text;
    files = draft.files.slice();
    renderFiles();
    input.oninput();
    closeSlashMenu();
    syncEditBanner();
    input.focus();
  }
  function normalizeQueuedItem(turnId, data) {
    return {
      turnId,
      text:typeof data?.text === 'string' ? data.text : '',
      skill:typeof data?.skill === 'string' ? data.skill.trim() : '',
      mode:data?.mode === 'steer' ? 'steer' : 'queue',
      model:typeof data?.model === 'string' ? data.model : '',
      reasoningLevel:typeof data?.reasoningLevel === 'string' ? data.reasoningLevel : '',
      attachments:userAttachments(data?.attachments).filter(item => item.data)
        .map(item => ({name:item.name, mimeType:item.mimeType, data:item.data}))
    };
  }
  function syncQueueToggle() {
    const toggle = el('queue-toggle');
    const list = el('queue-list');
    if (!toggle || !list) return;
    toggle.setAttribute('aria-expanded', String(!queueCollapsed));
    const label = t('queueTitle') + ' · ' + t(queueCollapsed ? 'expandPanel' : 'collapsePanel');
    toggle.title = label;
    toggle.setAttribute('aria-label', label);
    list.hidden = queueCollapsed;
  }
  function queueActionNode(action, iconName, key, handler) {
    const node = create('button', null, 'queue-action');
    node.type = 'button';
    node.dataset.action = action;
    label(node, key);
    node.append(icon(iconName));
    node.onclick = event => {
      event.preventDefault();
      event.stopPropagation();
      handler();
    };
    return node;
  }
  function queueItemNode(item, index) {
    const row = create('div', null, 'queue-item');
    row.dataset.turnId = item.turnId;
    const main = create('div', null, 'queue-item-main');
    const head = create('div', null, 'queue-item-head');
    const mode = create('span', t(item.mode), 'queue-mode');
    mode.dataset.mode = item.mode;
    head.append(mode);
    if (item.skill) {
      const tag = create('span', '/' + item.skill, 'user-skill queue-skill');
      tag.title = '/' + item.skill;
      head.append(tag);
    }
    main.append(head);
    if (item.text) main.append(create('div', item.text, 'queue-text'));
    const valid = item.attachments || [];
    if (valid.length) {
      const box = create('div', null, 'queue-attachments');
      for (const attachment of valid) {
        const imageMime = typeof attachment.mimeType === 'string'
          && IMAGE_MIMES.has(attachment.mimeType.toLowerCase());
        if (imageMime && /^[A-Za-z0-9+/=]+$/.test(attachment.data || '')) {
          const image = create('img', null, 'queue-attachment-image');
          image.alt = image.title = attachment.name;
          image.loading = 'lazy';
          image.setAttribute('src', 'data:' + attachment.mimeType.toLowerCase() + ';base64,' + attachment.data);
          box.append(image);
        } else {
          const chip = create('span', null, 'queue-attachment');
          chip.title = attachment.name;
          chip.append(icon('attach'), create('span', attachment.name));
          box.append(chip);
        }
      }
      main.append(box);
    }
    const actions = create('div', null, 'queue-item-actions');
    actions.append(
      queueActionNode('edit', 'edit', 'editQueued', () => editQueuedItem(item)),
      queueActionNode('remove', 'trash', 'removeQueued', () => removeQueuedItem(item)));
    row.append(create('span', String(index + 1), 'queue-order'), main, actions);
    return row;
  }
  function renderQueued() {
    const panel = el('queue-panel');
    const list = el('queue-list');
    if (!panel || !list) return;
    const items = Array.from(queued.values());
    if (!items.length) {
      queueCollapsed = false;
      panel.hidden = true;
      list.replaceChildren();
      syncQueueToggle();
      return;
    }
    panel.hidden = false;
    const count = el('queue-count');
    if (count) count.textContent = String(items.length);
    list.replaceChildren(...items.map((item, index) => queueItemNode(item, index)));
    for (const node of list.querySelectorAll('.queue-action')) node.disabled = busy;
    syncQueueToggle();
  }
  function removeQueuedItem(item) {
    if (busy || !session?.id || !item?.turnId) return;
    perform(async () => {
      try {
        await request(sessionPathFor(session.id) + '/queued/' + encodeURIComponent(item.turnId), null, 'DELETE');
      } catch (error) {
        if (/\(HTTP (409|404)\)/.test(error.message || '')) {
          queued.delete(item.turnId);
          renderQueued();
          notice(t('queueUnavailable'), true);
          return;
        }
        throw error;
      }
      queued.delete(item.turnId);
      renderQueued();
    });
  }
  function editQueuedItem(item) {
    if (busy || !session?.id || !item?.turnId) return;
    perform(async () => {
      try {
        await request(sessionPathFor(session.id) + '/queued/' + encodeURIComponent(item.turnId), null, 'DELETE');
      } catch (error) {
        if (/\(HTTP (409|404)\)/.test(error.message || '')) {
          queued.delete(item.turnId);
          renderQueued();
          notice(t('queueUnavailable'), true);
          return;
        }
        throw error;
      }
      queued.delete(item.turnId);
      renderQueued();
      editState = null;
      syncEditBanner();
      const text = item.text || '';
      input.value = item.skill ? '/' + item.skill + (text ? ' ' + text : '') : text;
      files = (item.attachments || []).map(fileFromAttachment).filter(Boolean);
      renderFiles();
      input.oninput();
      closeSlashMenu();
      if (!el('mode').hidden) {
        el('mode').value = item.mode;
        syncSelect(el('mode'));
      }
      input.focus();
      const end = input.value.length;
      try { input.setSelectionRange(end, end); } catch { /* ignore */ }
    });
  }
  if (el('queue-toggle')) {
    el('queue-toggle').onclick = () => {
      if (!queued.size) return;
      queueCollapsed = !queueCollapsed;
      syncQueueToggle();
    };
  }
  function renderFiles() {
    for (const url of filePreviews) {
      try { URL.revokeObjectURL(url); } catch { /* ignore */ }
    }
    filePreviews = [];
    el('files').replaceChildren(...files.map((file, index) => {
      const remove = create('button');
      remove.type = 'button';
      remove.title = file.name;
      const preview = Object.hasOwn(imageFormats, extension(file.name))
        || (typeof file.type === 'string' && IMAGE_MIMES.has(file.type));
      if (preview) {
        try {
          const url = URL.createObjectURL(file);
          filePreviews.push(url);
          const thumb = create('img', null, 'file-thumb');
          thumb.alt = '';
          thumb.setAttribute('aria-hidden', 'true');
          thumb.src = url;
          remove.append(thumb);
        } catch { /* ignore */ }
      }
      remove.append(create('span', file.name), icon('close'));
      remove.onclick = () => {
        if (busy) return;
        files.splice(index, 1);
        renderFiles();
      };
      return remove;
    }));
    controls();
  }
  function addFiles(selected) {
    if (!selected.length) return false;
    if (!currentMetadata().vision && selected.some(file => Object.hasOwn(imageFormats, extension(file.name)))) {
      notice(t('visionUnsupported'), true);
      return false;
    }
    const next = files.concat(selected);
    const allowed = formats();
    if (next.length > 4 || next.some(file => !file.size || !Object.hasOwn(allowed, extension(file.name)))
      || next.reduce((sum,file) => sum + file.size,0) > 5 * 1024 * 1024) {
      notice(t('files'), true);
      return false;
    }
    notice();
    files = next;
    renderFiles();
    return true;
  }
  function clipboardImages(clipboard) {
    if (!clipboard) return [];
    const images = [];
    const seen = new Set();
    const add = (file, type) => {
      const mimeType = String(type || file?.type || '').toLowerCase();
      if (!file || !Object.hasOwn(clipboardImageTypes, mimeType)) return;
      const key = [file.name || '', file.size, file.lastModified || 0, mimeType].join('\0');
      if (seen.has(key)) return;
      seen.add(key);
      images.push({file, mimeType});
    };
    for (const item of Array.from(clipboard.items || [])) {
      if (item?.kind !== 'file') continue;
      add(item.getAsFile?.(), item.type);
    }
    if (!images.length) {
      for (const file of Array.from(clipboard.files || [])) add(file, file?.type);
    }
    return images;
  }
  let pastedImages = 0;
  input.addEventListener('paste', event => {
    if (busy) return;
    const clipboard = event.clipboardData;
    if (!clipboard) return;
    const images = clipboardImages(clipboard);
    if (!images.length) return;
    let text = '';
    try {
      text = clipboard.getData?.('text/plain') || clipboard.getData?.('text') || '';
    } catch {
      text = '';
    }
    if (typeof text === 'string' && text.length) return;
    event.preventDefault();
    addFiles(images.map(({file, mimeType}) => {
      pastedImages++;
      return new File([file], 'pasted-image-' + pastedImages + '.' + clipboardImageTypes[mimeType],
        {type:mimeType, lastModified:Date.now()});
    }));
  });
  function isFileDrag(event) {
    const transfer = event.dataTransfer;
    if (!transfer) return false;
    const types = Array.from(transfer.types || []);
    if (types.includes('Files')) return true;
    if (types.length) return false;
    return Array.from(transfer.items || []).some(item => item?.kind === 'file');
  }
  function droppedFiles(transfer) {
    if (!transfer) return [];
    const selected = Array.from(transfer.files || []);
    if (selected.length) return selected;
    const fallback = [];
    for (const item of Array.from(transfer.items || [])) {
      if (item?.kind !== 'file') continue;
      const file = item.getAsFile?.();
      if (file) fallback.push(file);
    }
    return fallback;
  }
  const form = el('sak-form');
  const dropHint = create('div', t('drop'), 'sak-drop-hint');
  dropHint.setAttribute('aria-hidden', 'true');
  form.append(dropHint);
  let dragDepth = 0;
  function setDrop(active) {
    form.classList.toggle('sak-drop', active);
    if (!active) dragDepth = 0;
  }
  form.addEventListener('dragenter', event => {
    if (!isFileDrag(event)) return;
    event.preventDefault();
    if (busy || input.readOnly) return;
    dragDepth++;
    setDrop(true);
  });
  form.addEventListener('dragover', event => {
    if (!isFileDrag(event)) return;
    event.preventDefault();
    if (event.dataTransfer) {
      try { event.dataTransfer.dropEffect = 'copy'; } catch { /* Synthetic events may be read-only. */ }
    }
    if (busy || input.readOnly) {
      setDrop(false);
      return;
    }
    setDrop(true);
  });
  form.addEventListener('dragleave', event => {
    if (!isFileDrag(event)) return;
    const next = event.relatedTarget;
    if (next && form.contains(next)) return;
    if (next) {
      setDrop(false);
      return;
    }
    dragDepth = Math.max(0, dragDepth - 1);
    if (!dragDepth) setDrop(false);
  });
  form.addEventListener('drop', event => {
    if (!isFileDrag(event)) return;
    event.preventDefault();
    setDrop(false);
    if (busy || input.readOnly) return;
    addFiles(droppedFiles(event.dataTransfer));
  });
  document.addEventListener('dragover', event => {
    if (isFileDrag(event)) event.preventDefault();
  });
  document.addEventListener('drop', event => {
    if (!isFileDrag(event)) return;
    event.preventDefault();
    setDrop(false);
  });
  window.addEventListener('dragend', () => setDrop(false));
  window.addEventListener('blur', () => setDrop(false));
  el('attach').onclick = () => el('upload').click();
  el('upload').onchange = event => {
    const selected = Array.from(event.target.files || []);
    event.target.value = '';
    addFiles(selected);
  };
  if (el('edit-cancel')) el('edit-cancel').onclick = () => cancelEdit();

  let pending;
  el('sak-form').onsubmit = event => {
    event.preventDefault();
    const trimmed = input.value.trim();
    if (!trimmed || busy || !agents.length) return;
    const command = /^\/([a-zA-Z0-9_-]+)(?:\s+([\s\S]*))?$/.exec(trimmed);
    const matched = command
      ? (currentAgent()?.skills || []).find(skill => skill.name === command[1]) : null;
    const skill = matched ? matched.name : '';
    const message = matched ? (command[2] || '').trim() : trimmed;
    if (!message && !skill) return;
    closeSlashMenu();
    followBottom = true;
    userScrollIntent = false;
    if (editState && session) {
      const targetTurnId = editState.turnId;
      perform(async () => {
        const model = el('models').value;
        const mode = el('mode').value;
        const level = reasoning;
        const attachments = await Promise.all(files.map(attachment));
        const payload = {
          turnId:targetTurnId, message, skill, model, mode, attachments, reasoningLevel:level,
          clientMessageId:crypto.getRandomValues(new Uint32Array(4)).join('-')
        };
        await request(sessionPathFor(session.id) + '/edit', payload);
        preferredReasoning = level;
        pending = null;
        editState = null;
        syncEditBanner();
        files = [];
        input.value = '';
        input.oninput();
        renderFiles();
        const updated = await request(sessionPathFor(session.id));
        select(updated);
        input.focus();
      });
      return;
    }
    perform(async () => {
      const model = el('models').value;
      const mode = el('mode').value;
      const level = reasoning;
      const attachments = await Promise.all(files.map(attachment));
      if (!session) {
        const title = [...(message || '/' + skill)].slice(0, 56).join('');
        const created = normalizeSession(await request('/sessions', {
          title, agentId:el('agents').value, model, reasoningLevel:level
        }));
        preferredReasoning = level;
        created.model = created.model || model;
        created.reasoningLevel = created.reasoningLevel || level;
        select(created, true);
      }
      const payload = {message, skill, model, mode, attachments, reasoningLevel:reasoning};
      const fingerprint = JSON.stringify([session.id,payload]);
      if (pending?.fingerprint !== fingerprint) {
        pending = {fingerprint,id:crypto.getRandomValues(new Uint32Array(4)).join('-')};
      }
      await request(sessionPath() + '/messages', {...payload, clientMessageId:pending.id});
      preferredReasoning = reasoning;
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
    updateMode();
    updateSend();
    updateSlashMenu();
  };
  input.setAttribute('aria-controls', 'slash-menu');
  input.setAttribute('aria-haspopup', 'listbox');
  input.setAttribute('aria-autocomplete', 'list');
  input.setAttribute('aria-expanded', 'false');
  async function initialize() {
    notice(t('loading'));
    try {
      const result = await request('/agents');
      if (!Array.isArray(result) || !result.length) throw new Error(t('failed'));
      agents = result.map(normalizeAgent);
      try {
        const prefs = await request('/preferences');
        if (prefs && typeof prefs.reasoningLevel === 'string' && prefs.reasoningLevel) {
          preferredReasoning = prefs.reasoningLevel;
        }
      } catch {
        preferredReasoning = 'none';
      }
      el('agents').replaceChildren(...agents.map(agent => new Option(agent.name, agent.id)));
      el('agents').hidden = agents.length < 2;
      syncSelect(el('agents'));
      models();
      reasoning = 'none';
      renderReasoning();
      renderModelName();
      updateVision();
      const route = currentRouteSessionId();
      if (route && !route.fromPath) updateUrl({id:route.id});
      const item = route ? await request('/sessions/' + encodeURIComponent(route.id)) : null;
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
