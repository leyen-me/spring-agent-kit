(async () => {
  const tick = (ms = 20) => new Promise(resolve => setTimeout(resolve, ms));
  const frame = () => new Promise(resolve => {
    let done = false;
    let timer;
    const finish = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      resolve();
    };
    requestAnimationFrame(finish);
    timer = setTimeout(finish, 80);
  });
  const until = async (check, message) => {
    for (let i = 0; i < 50; i++) {
      if (check()) return;
      await tick();
    }
    throw new Error(message);
  };
  const count = path => requests.filter(([url]) => url.endsWith(path)).length;
  const iconPath = node => node.querySelector('svg path')?.getAttribute('d') || '';
  const app = byId('sak-app');
  const mobile = matchMedia('(max-width:760px)').matches;
  const field = byId('sak-input');
  const enter = isComposing => field.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter',isComposing}));
  let promptCalls = 0;
  window.prompt = () => { promptCalls++; throw new Error('Native window.prompt must not be used'); };
  if (window.__ROUTE_TEST__) {
    const sessionId = '00000000-0000-0000-0000-000000000001';
    await until(() => !document.querySelector('main').classList.contains('empty')
      && byId('title').textContent === 'Example', 'Session route did not load');
    if (window.__ROUTE_TEST__ === 'legacy') {
      assert(location.pathname === '/agent/c/' + sessionId && location.hash === '',
        'Legacy hash should migrate to the session path');
    } else {
      assert(location.pathname === '/agent/c/' + sessionId, 'Direct session route should preserve its path');
    }
    assert(byId('agents').value === 'demo', 'Routed session should restore its agent');
    if (window.__ROUTE_TEST__ === 'direct') {
      connection.emit(1, 'user', {text:'Fork me'});
      connection.emit(2, 'done', {text:'Answer'});
      const actions = document.querySelector('article:last-child .message-actions').querySelectorAll('.msg-action');
      assert(actions.length === 2, 'Fork action missing');
      actions[1].click();
      await until(() => location.pathname === '/agent/c/00000000-0000-0000-0000-000000000002',
        'Fork should update the session route');
      await tick();
      let eventId = 1;
      const markdownSample = [
        '**bold** ~~strike~~ <u>under</u> H<sub>2</sub>O x<sup>2</sup> `code`',
        '<https://www.example.com> [示例](https://example.com "示例站点") [单引号](https://example.org \'单引号标题\')',
        '![替代文本](https://via.placeholder.com/150 "占位图")',
        '',
        '---',
        '',
        '> 引用第一行 **加粗**',
        '> 引用第二行 [链接](https://example.com)',
        '>',
        '> 第二段引用',
        '> > 嵌套引用',
        '',
        '<details>',
        '<summary>折叠标题</summary>',
        '里面的 **Markdown** 内容',
        '</details>',
        '',
        '<details><summary>单行标题</summary>单行 **内容**</details>',
        '',
        'XSS <script>alert(1)<\/script> <img src=x onerror=alert(1)> <a href="javascript:alert(1)">bad</a> <u onclick="alert(1)">badu</u>',
        '![bad](javascript:alert(1)) [bad2](javascript:alert(2)) <javascript:alert(3)>',
        '',
        '<details><summary>未闭合',
        '后面仍有内容'
      ].join('\n');
      connection.emit(eventId++, 'user', {text:'Markdown test'});
      connection.emit(eventId++, 'delta', {text:markdownSample});
      await frame();
      const streaming = document.querySelector('article:last-child .content-block');
      assert(streaming && streaming.querySelector('del') && streaming.querySelector('u')
        && streaming.querySelector('sub') && streaming.querySelector('sup') && streaming.querySelector('details')
        && streaming.querySelector('hr') && streaming.querySelector('img') && streaming.querySelector('blockquote'),
        'Streaming markdown should render extended elements');
      connection.emit(eventId++, 'done', {});
      await frame();
      const prose = document.querySelector('article:last-child .prose');
      assert(prose.querySelector('del')?.textContent === 'strike', 'Strikethrough missing');
      assert(prose.querySelector('u')?.textContent === 'under', 'Underline missing');
      assert(prose.querySelector('sub')?.textContent === '2' && prose.querySelector('sup')?.textContent === '2',
        'Subscript/superscript missing');
      const autoLink = [...prose.querySelectorAll('a')].find(link => link.textContent === 'https://www.example.com');
      assert(autoLink && autoLink.getAttribute('href') === 'https://www.example.com'
        && autoLink.target === '_blank' && autoLink.rel.includes('noopener'), 'Autolink missing');
      const titledLink = [...prose.querySelectorAll('a')].find(link => link.textContent === '示例');
      assert(titledLink && titledLink.getAttribute('href') === 'https://example.com'
        && titledLink.title === '示例站点', 'Titled link missing');
      const singleTitleLink = [...prose.querySelectorAll('a')].find(link => link.textContent === '单引号');
      assert(singleTitleLink && singleTitleLink.getAttribute('href') === 'https://example.org'
        && singleTitleLink.title === '单引号标题', 'Single-quoted title link missing');
      const image = prose.querySelector('img');
      assert(image && image.getAttribute('src') === 'https://via.placeholder.com/150'
        && image.alt === '替代文本' && image.title === '占位图' && image.loading === 'lazy', 'Markdown image missing');
      const details = prose.querySelectorAll('details');
      assert(details.length === 2, 'Expected two valid details blocks');
      assert(details[0].querySelector('summary')?.textContent === '折叠标题'
        && details[0].querySelector('strong')?.textContent === 'Markdown'
        && details[0].textContent.includes('里面的'), 'Multiline details missing');
      assert(details[1].querySelector('summary')?.textContent === '单行标题'
        && details[1].querySelector('strong')?.textContent === '内容', 'Single-line details missing');
      assert(prose.querySelectorAll('hr').length === 1 && !prose.querySelector('table hr'), 'Horizontal rule missing');
      assert(prose.textContent.includes('后面仍有内容'), 'Malformed details swallowed following content');
      const outerQuote = [...prose.children].find(node => node.tagName === 'BLOCKQUOTE');
      assert(outerQuote && outerQuote.textContent.includes('引用第一行')
        && outerQuote.textContent.includes('引用第二行'), 'Blockquote lines should be grouped');
      assert(outerQuote.querySelectorAll(':scope > p').length === 2, 'Blockquote paragraphs not grouped correctly');
      assert(outerQuote.querySelector('strong')?.textContent === '加粗', 'Blockquote inline markdown missing');
      assert(outerQuote.querySelector('a')?.getAttribute('href') === 'https://example.com',
        'Blockquote link missing');
      assert(outerQuote.querySelector('blockquote')?.textContent.includes('嵌套引用'), 'Nested blockquote missing');
      assert(!prose.querySelector('script'), 'Raw script element must not be created');
      assert(!prose.querySelector('img[onerror]') && !prose.querySelector('u[onclick]')
        && prose.querySelectorAll('u').length === 1, 'Raw HTML tags and attributes must not survive');
      assert(prose.querySelectorAll('img').length === 1, 'Only markdown image syntax should create images');
      assert(![...prose.querySelectorAll('a')].some(link =>
        !/^https?:\/\//i.test(link.getAttribute('href') || '')), 'Unsafe link scheme rendered');
      assert(prose.textContent.includes('<script>alert(1)<\/script>')
        && prose.textContent.includes('<img src=x onerror=alert(1)>'), 'Raw HTML should remain literal text');
      assert(document.querySelector('main').scrollWidth <= innerWidth, 'Markdown should not overflow horizontally');
      const pixelPng = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
      connection.emit(eventId++, 'user', {
        text:'这是什么图片？',
        attachments:[
          {name:'pixel.png', mimeType:'image/png', data:pixelPng},
          {name:'notes.pdf', mimeType:'application/pdf', data:'JVBERi0xLjQK'},
          {name:'inline.svg', mimeType:'image/svg+xml', data:'PHN2Zz48L3N2Zz4='},
          null,
          {name:'bad.png', mimeType:'image/png', data:'not base64 !!!'},
          {name:123, mimeType:'image/png', data:pixelPng}
        ]
      });
      await frame();
      const attachmentBubble = document.querySelector('article:last-child .user');
      const userImage = attachmentBubble.querySelector('img');
      assert(userImage && userImage.getAttribute('src') === 'data:image/png;base64,' + pixelPng
        && userImage.alt === 'pixel.png', 'User image attachment missing');
      assert(attachmentBubble.querySelector('.user-text')?.textContent === '这是什么图片？',
        'User message text missing alongside attachments');
      const chips = attachmentBubble.querySelectorAll('.user-attachment');
      assert(chips.length === 2 && attachmentBubble.textContent.includes('notes.pdf')
        && attachmentBubble.textContent.includes('inline.svg'),
        'Non-image attachment chips missing');
      assert(attachmentBubble.querySelectorAll('img').length === 1, 'Malformed or unsafe attachments should be ignored');
      assert(!attachmentBubble.querySelector('[onerror]'), 'Attachment rendering must not create event handlers');
      assert(document.querySelector('main').scrollWidth <= innerWidth, 'Attachments should not overflow horizontally');
      field.focus();
      field.value = '/';
      field.dispatchEvent(new Event('input'));
      assert(!byId('slash-menu').hidden, 'Slash menu should open for /');
      field.value = '/de';
      field.dispatchEvent(new Event('input'));
      const filteredOption = byId('slash-menu').querySelector('[role="option"]');
      assert(filteredOption && filteredOption.dataset.name === 'demo-guide'
        && filteredOption.getAttribute('aria-selected') === 'true', 'Filtered slash option missing');
      filteredOption.click();
      assert(field.value === '/demo-guide ' && byId('slash-menu').hidden, 'Clicking skill should insert command');
      field.value = '/';
      field.dispatchEvent(new Event('input'));
      field.dispatchEvent(new KeyboardEvent('keydown', {key:'ArrowDown', bubbles:true}));
      field.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', bubbles:true}));
      assert(field.value === '/demo-guide ' && byId('slash-menu').hidden, 'Keyboard selection should insert skill');
      field.value = '/demo-guide 帮我总结';
      field.dispatchEvent(new Event('input'));
      assert(byId('slash-menu').hidden, 'Slash menu should close once command has a space');
      const skillMessageBefore = count('/messages');
      enter(false);
      await until(() => count('/messages') === skillMessageBefore + 1, 'Skill message submit failed');
      await tick();
      const skillBody = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
      assert(skillBody.skill === 'demo-guide' && skillBody.message === '帮我总结',
        'Skill command should strip command into skill field');
      connection.emit(eventId++, 'user', {text:'帮我总结', skill:'demo-guide'});
      await frame();
      const skillBubble = document.querySelector('article:last-child .user');
      assert(skillBubble.querySelector('.user-skill')?.textContent === '/demo-guide'
        && skillBubble.querySelector('.user-text')?.textContent === '帮我总结', 'User skill tag missing');
      connection.emit(eventId++, 'user', {text:'', skill:'demo-guide'});
      await frame();
      const skillOnlyBubble = document.querySelector('article:last-child .user');
      assert(skillOnlyBubble.querySelector('.user-skill')?.textContent === '/demo-guide'
        && !skillOnlyBubble.querySelector('.user-text'), 'Skill-only user bubble should render skill tag');
      field.value = '/demo-guide ';
      field.dispatchEvent(new Event('input'));
      assert(byId('slash-menu').hidden, 'Slash menu should close after selected command space');
      const skillOnlyBefore = count('/messages');
      enter(false);
      await until(() => count('/messages') === skillOnlyBefore + 1, 'Skill-only submit failed');
      await tick();
      const skillOnlyBody = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
      assert(skillOnlyBody.skill === 'demo-guide' && skillOnlyBody.message === '', 'Skill-only submission failed');
      field.value = '/unknown hi';
      field.dispatchEvent(new Event('input'));
      const unknownBefore = count('/messages');
      enter(false);
      await until(() => count('/messages') === unknownBefore + 1, 'Unknown slash submit failed');
      await tick();
      const unknownBody = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
      assert(unknownBody.skill === '' && unknownBody.message === '/unknown hi',
        'Unknown slash should submit as an ordinary message');
      for (let i = 0; i < 3; i++) {
        connection.emit(eventId++, 'user', {text:'Turn ' + i});
        connection.emit(eventId++, 'reasoning', {text:'Reasoning detail '.repeat(30)});
        connection.emit(eventId++, 'delta', {text:'Answer paragraph '.repeat(40)});
        connection.emit(eventId++, 'tool', {id:'tool' + i, name:'search', status:'succeeded'});
        connection.emit(eventId++, 'done', {});
      }
      connection.emit(eventId++, 'user', {text:'Streaming turn'});
      for (let i = 0; i < 6; i++) {
        connection.emit(eventId++, 'reasoning', {text:'Thinking block ' + i + ' ' + 'detail '.repeat(20)});
        connection.emit(eventId++, 'delta', {text:'Content block ' + i + ' ' + 'word '.repeat(40) + '\n\n'});
        connection.emit(eventId++, 'tool', {id:'live' + i, name:'stream', status:'running'});
      }
      await frame();
      await frame();
      await tick(150);
      const scroller = byId('sak-messages');
      const distance = () => scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight;
      assert(distance() <= 2, 'Long session should settle at bottom, distance=' + distance());
      assert(byId('bottom').hidden, 'Scroll-to-bottom button should stay hidden while following');
      scroller.dispatchEvent(new WheelEvent('wheel', {deltaY:-240, bubbles:true}));
      scroller.scrollTop = Math.max(0, scroller.scrollTop - 400);
      scroller.dispatchEvent(new Event('scroll'));
      await frame();
      assert(!byId('bottom').hidden, 'User scroll-up should stop auto-follow and show button');
      connection.emit(eventId++, 'delta', {text:'More streamed text '.repeat(40)});
      await frame();
      await tick(80);
      assert(!byId('bottom').hidden, 'Auto-follow should stay paused after user scroll-up');
      byId('bottom').click();
      await frame();
      await tick(120);
      assert(distance() <= 2, 'Clicking scroll-to-bottom should land at bottom, distance=' + distance());
      assert(byId('bottom').hidden, 'Clicking scroll-to-bottom should hide it');
      connection.emit(eventId++, 'delta', {text:'Follow-up '.repeat(40)});
      await frame();
      await frame();
      await tick(120);
      assert(distance() <= 2, 'Auto-follow should resume after clicking scroll-to-bottom, distance=' + distance());
      scroller.dispatchEvent(new WheelEvent('wheel', {deltaY:-240, bubbles:true}));
      scroller.scrollTop = Math.max(0, scroller.scrollTop - 400);
      scroller.dispatchEvent(new Event('scroll'));
      await frame();
      assert(!byId('bottom').hidden, 'Second scroll-up should show button');
      scroller.scrollTop = scroller.scrollHeight - scroller.clientHeight - 20;
      scroller.dispatchEvent(new Event('scroll'));
      await frame();
      assert(byId('bottom').hidden, 'Scrolling near bottom should restore follow');
      connection.emit(eventId++, 'delta', {text:'Near bottom follow '.repeat(40)});
      await frame();
      await frame();
      await tick(120);
      assert(distance() <= 2, 'Auto-follow should resume near bottom, distance=' + distance());
    }
    if (mobile) byId('show-nav').click();
    byId('new').click();
    await until(() => location.pathname === '/agent' && location.hash === '', 'New chat should return to base route');
    assert(document.querySelector('main').classList.contains('empty'), 'New chat should show empty state');
    assert(!document.body.dataset.error, 'Console errors');
    document.body.dataset.test = 'passed';
    return;
  }
  await until(() => byId('reasoning').options.length > 0 && byId('sessions').childNodes.length > 0, 'UI did not initialize');
  assert(!document.querySelector('dialog'), 'Native dialog elements should not remain in the chat UI');
  assert(promptCalls === 0, 'Native prompt must not be invoked');
  const assertEmptyCentered = (node, message) => {
    assert(node && getComputedStyle(node).textAlign === 'center', message + ' should be centered text');
    const rect = node.getBoundingClientRect();
    const container = byId('sessions').getBoundingClientRect();
    assert(Math.abs((rect.left + rect.width / 2) - (container.left + container.width / 2)) <= 2,
      message + ' should be horizontally centered');
    assert(parseFloat(getComputedStyle(node).paddingTop) >= 16, message + ' should have vertical spacing');
  };
  assertEmptyCentered(byId('sessions').querySelector('.empty-state'), 'Initial empty state');
  assert(byId('sessions').querySelectorAll('button').length === 0, 'Empty session list should not render rows');
  assert(byId('suggestions').children.length === 3, 'Missing suggestions');
  assert(byId('theme').previousElementSibling?.classList.contains('sak-select'), 'Missing custom select wrapper');
  assert(byId('theme').classList.contains('sak-native-select'), 'Native select must remain as hidden source of truth');
  assert(!byId('reasoning').hidden, 'Reasoning selector should show for multi-level model');
  assert(byId('reasoning').value === 'high', 'New session should default to preferred reasoning level');
  assert(byId('reasoning').options.length === 3, 'Reasoning options missing');
  assert(!byId('reasoning').previousElementSibling.hidden, 'Reasoning custom trigger should be visible');
  assert(!byId('models').hidden, 'Model selector should show when agent has selectable models');
  assert(byId('model-name').hidden, 'Read-only model name should hide when model selector is visible');
  assert(byId('model-name').compareDocumentPosition(byId('reasoning')) & Node.DOCUMENT_POSITION_FOLLOWING,
    'Read-only model name should precede reasoning selector');
  assert(!byId('upload').accept.includes('.png'), 'Non-vision model must not accept images');
  assert(byId('upload').accept.includes('.txt'), 'Text attachments should remain accepted');
  for (const id of ['expand','confirm']) {
    if (byId(id).checked) byId(id).click();
  }
  const query = byId('query');
  if (mobile) byId('show-nav').click();
  query.focus();
  const queryStyle = getComputedStyle(query);
  assert(queryStyle.borderTopWidth === '0px' && queryStyle.borderRightWidth === '0px'
    && queryStyle.borderBottomWidth === '0px' && queryStyle.borderLeftWidth === '0px',
    'Search input should not render a native border');
  assert(queryStyle.outlineStyle === 'none' || queryStyle.outlineWidth === '0px',
    'Search input should not render a native outline');
  assert(queryStyle.appearance === 'none' || queryStyle.webkitAppearance === 'none',
    'Search input should disable native appearance');
  assert(getComputedStyle(query.closest('.search')).boxShadow !== 'none',
    'Search wrapper should show the focus ring');
  query.blur();
  query.value = 'abc';
  query.dispatchEvent(new Event('input'));
  assert(!byId('clear-query').hidden, 'Search clear button should appear with a query');
  byId('clear-query').click();
  assert(query.value === '' && byId('clear-query').hidden, 'Search clear button should clear the query');
  query.value = 'zzzz';
  query.dispatchEvent(new Event('input'));
  byId('filter').dispatchEvent(new Event('change'));
  await until(() => byId('sessions').querySelector('.empty-state'), 'Empty search state missing');
  assertEmptyCentered(byId('sessions').querySelector('.empty-state'), 'Search empty state');
  query.value = '';
  query.dispatchEvent(new Event('input'));
  byId('filter').dispatchEvent(new Event('change'));
  await until(() => byId('sessions').querySelector('button'), 'Sessions did not render after clearing search');
  assert(!byId('sessions').querySelector('.empty-state'), 'Empty state should disappear when sessions exist');
  query.blur();
  if (mobile) byId('hide-nav').click();
  const mainHeader = document.querySelector('main>header');
  const headerBorder = getComputedStyle(mainHeader).borderBottom;
  assert(headerBorder.startsWith('1px solid'), 'Main header should have a bottom divider');
  assert(!byId('pause') && !byId('cancel'), 'Separate pause and cancel buttons should be removed');
  assert(byId('sak-send').disabled && byId('sak-send').dataset.action === 'send', 'Idle empty send should be disabled');
  field.focus();
  field.value = '/';
  field.dispatchEvent(new Event('input'));
  assert(!byId('slash-menu').hidden && byId('slash-menu').querySelectorAll('[role="option"]').length === 1
    && byId('slash-menu').textContent.includes('/demo-guide')
    && byId('slash-menu').textContent.includes('Demo 使用指南'), 'Slash skill menu missing');
  assert(field.getAttribute('aria-expanded') === 'true', 'Slash menu aria-expanded missing');
  field.value = '/de';
  field.dispatchEvent(new Event('input'));
  assert(!byId('slash-menu').hidden
    && byId('slash-menu').querySelector('[role="option"]')?.dataset.name === 'demo-guide', 'Slash menu filter failed');
  field.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', bubbles:true}));
  assert(byId('slash-menu').hidden && field.value === '/de' && field.getAttribute('aria-expanded') === 'false',
    'Escape should close slash menu');
  field.value = '';
  field.dispatchEvent(new Event('input'));
  field.blur();

  field.value = '你好';
  field.dispatchEvent(new Event('input'));
  assert(!byId('sak-send').disabled && byId('sak-send').dataset.action === 'send'
    && byId('sak-send').type === 'submit', 'Idle text input should enable send');
  enter(true);
  assert(count('/sessions') === 0, 'IME submitted a message');
  enter(false);
  enter(false);
  await tick();
  assert(count('/sessions') === 1 && count('/messages') === 1, 'Expected one submission');
  const createRequest = requests.find(([url, method]) => url.endsWith('/sessions') && method === 'POST');
  const createBody = JSON.parse(createRequest[2]);
  assert(createBody.model === 'offline' && createBody.reasoningLevel === 'high', 'Create session payload missing model/reasoning');
  const firstMessage = requests.find(([url]) => url.endsWith('/messages'));
  const firstMessageBody = JSON.parse(firstMessage[2]);
  assert(firstMessageBody.model === 'offline' && firstMessageBody.reasoningLevel === 'high', 'Message payload missing model/reasoning');

  const reasoningField = byId('reasoning').previousElementSibling;
  const reasoningTrigger = reasoningField.querySelector('.sak-select-trigger');
  reasoningTrigger.click();
  const reasoningList = reasoningField.querySelector('.sak-select-list');
  assert(!reasoningList.hidden && reasoningTrigger.getAttribute('aria-expanded') === 'true', 'Custom reasoning select did not open');
  reasoningList.querySelector('.sak-select-option[data-value="low"]').click();
  await tick();
  assert(byId('reasoning').value === 'low', 'Custom select did not update reasoning select');
  const reasoningPatch = requests.find(([url, method]) => method === 'PATCH' && url.includes('/sessions/'));
  assert(reasoningPatch && JSON.parse(reasoningPatch[2]).reasoningLevel === 'low', 'Reasoning selection should PATCH the session');

  connection.emit(1, 'user', {text:'你好'});
  const article = document.querySelector('article:last-child');
  const turn = article.querySelector('details');
  assert(turn.open, 'Streaming turn should expand');
  const send = byId('sak-send');
  assert(send.dataset.action === 'stop' && send.type === 'button' && !send.disabled, 'Running empty composer should show stop');
  assert(send.classList.contains('stop') && send.querySelector('svg') && send.title, 'Stop state should be styled and accessible');
  assert(byId('mode').hidden && byId('mode').previousElementSibling.hidden,
    'Mode selector should be hidden while running with empty input');
  const messagesBeforeCancel = count('/messages');
  send.click();
  await tick();
  assert(count('/cancel') === 1, 'Primary stop button should cancel session');
  assert(count('/messages') === messagesBeforeCancel, 'Stop must not submit a message');
  field.value = '排队中';
  field.dispatchEvent(new Event('input'));
  assert(send.dataset.action === 'send' && send.type === 'submit' && !send.disabled,
    'Typing while running should restore send mode');
  assert(!byId('mode').hidden && !byId('mode').previousElementSibling.hidden,
    'Mode selector should remain visible while running');
  field.value = '';
  field.dispatchEvent(new Event('input'));
  assert(send.dataset.action === 'stop' && send.type === 'button' && !send.disabled,
    'Clearing input while running should restore stop mode');
  assert(byId('mode').hidden && byId('mode').value === 'queue',
    'Clearing input while running should hide and reset the mode selector');
  connection.emit(2, 'question', {question:'Period?', options:['Month'], interactionId:'q'});
  const questionPanel = byId('interaction');
  const questionToggle = questionPanel.querySelector('.panel-toggle');
  const questionBody = byId('interaction-body');
  assert(questionToggle && questionToggle.getAttribute('aria-controls') === 'interaction-body'
    && questionToggle.getAttribute('aria-expanded') === 'true' && !questionBody.hidden,
    'New question panel should default expanded with collapsible header');
  assert(getComputedStyle(questionBody).overflowY === 'auto'
    && getComputedStyle(questionBody).maxHeight !== 'none',
    'Interaction body should be height-limited and scrollable');
  questionToggle.click();
  assert(questionToggle.getAttribute('aria-expanded') === 'false' && questionBody.hidden,
    'Interaction toggle should collapse the panel body');
  questionToggle.click();
  assert(questionToggle.getAttribute('aria-expanded') === 'true' && !questionBody.hidden,
    'Interaction toggle should expand the panel body');
  const legacyQuestionNav = questionBody.querySelector('.question-nav');
  const legacyQuestionOption = questionBody.querySelector('.question-option');
  const legacyQuestionSubmit = questionBody.querySelector('.question-submit');
  assert(legacyQuestionNav.hidden,
    'Single-question interaction should hide pagination controls');
  assert(legacyQuestionOption && legacyQuestionOption.textContent.includes('Month')
    && legacyQuestionSubmit.disabled,
    'Legacy question payload should render an option card and disable submit until answered');
  legacyQuestionOption.click();
  assert(legacyQuestionOption.getAttribute('aria-pressed') === 'true'
    && !legacyQuestionSubmit.disabled,
    'Selecting a question option should mark it selected and enable submit');
  legacyQuestionSubmit.click();
  await until(() => count('/answers') === 1 && !byId('new').disabled,
    'Legacy question answer submission failed');
  const legacyAnswerBody = JSON.parse(requests.filter(([url]) => url.endsWith('/answers')).pop()[2]);
  assert(legacyAnswerBody.interactionId === 'q' && Array.isArray(legacyAnswerBody.answers)
    && legacyAnswerBody.answers.length === 1 && legacyAnswerBody.answers[0] === 'Month',
    'Legacy question UI should submit the normalized answers array');
  questionToggle.click();
  connection.emit(3, 'answered', {interactionId:'q'});
  const longPermissionArgs = {range:'May'};
  for (let i = 0; i < 80; i++) longPermissionArgs['field' + i] = 'value' + i;
  connection.emit(4, 'permission', {
    name:'report', description:'生成月度报告', arguments:longPermissionArgs, interactionId:'p'
  });
  const permissionPanel = byId('interaction');
  const permissionToggle = permissionPanel.querySelector('.panel-toggle');
  const permissionBody = byId('interaction-body');
  assert(permissionToggle.getAttribute('aria-expanded') === 'true' && !permissionBody.hidden,
    'New permission interaction should reset to expanded');
  assert(permissionPanel.querySelector('.permission-description')?.textContent === '生成月度报告',
    'Permission description missing from interaction panel');
  assert(permissionPanel.querySelector('.permission-tool')?.textContent === 'report'
    && permissionPanel.querySelector('pre')?.textContent.includes('May'),
    'Permission panel should keep tool name and arguments visible');
  assert(getComputedStyle(permissionBody).overflowY === 'auto'
    && permissionBody.scrollHeight > permissionBody.clientHeight,
    'Long permission content should scroll inside the interaction body');
  permissionToggle.click();
  assert(permissionToggle.getAttribute('aria-expanded') === 'false' && permissionBody.hidden,
    'Permission panel should collapse while keeping its header');
  permissionToggle.click();
  assert(!permissionBody.hidden, 'Permission panel should expand again');
  permissionBody.querySelector('button').click();
  await until(() => count('/answers') === 2, 'Interaction answers missing');
  connection.emit(5, 'answered', {interactionId:'p'});

  connection.emit(6, 'usage', {input:10000, output:2300, cacheRead:50, cacheWrite:10});
  assert(byId('usage').textContent === '12.3K / 256K (5%)', 'Context usage display incorrect');
  assert(!byId('usage').classList.contains('warn'), 'Usage should not warn below 80%');

  connection.emit(7, 'delta', {text:'Check'});
  connection.emit(8, 'delta', {text:'ing '});
  const toolArgs = JSON.stringify({path:'/tmp/demo.txt', lines:10});
  const toolResult = JSON.stringify({ok:true, value:5.5});
  const toolDescription = '读取演示文件';
  connection.emit(9, 'tool', {
    id:'tool', name:'report', description:toolDescription, status:'running', arguments:toolArgs
  });
  const toolRow = turn.querySelector('details.tool-row');
  assert(toolRow && toolRow.tagName === 'DETAILS' && !toolRow.open && toolRow.dataset.status === 'running',
    'Running tool row should be a collapsed details element');
  assert(toolRow.querySelector('.tool-name')?.textContent === toolDescription,
    'Tool description missing from summary');
  assert(toolRow.querySelector('summary').title.includes(toolDescription)
    && toolRow.querySelector('summary').title.includes('report'),
    'Tool summary title should include description and raw tool name');
  const runningSummaryText = toolRow.querySelector('summary').textContent.trim();
  assert(runningSummaryText === toolDescription && !/已完成|Completed|运行中|Running/.test(runningSummaryText),
    'Tool summary should not show visible status text');
  assert(toolRow.querySelector('.spin') && toolRow.querySelector('.status-running'), 'Running tool should show spinner');
  toolRow.querySelector('summary').click();
  assert(toolRow.open, 'Tool row should expand on summary click');
  assert(toolRow.querySelector('.tool-detail-name')?.textContent === 'report',
    'Expanded tool detail should keep the raw tool name');
  const runningSections = toolRow.querySelectorAll('.tool-section');
  assert(runningSections.length === 1, 'Running tool should show arguments only');
  assert(['Arguments','参数'].includes(runningSections[0].querySelector('.tool-label')?.textContent),
    'Arguments label missing');
  const argsJson = toolRow.querySelector('.tool-json');
  assert(argsJson && argsJson.textContent === JSON.stringify(JSON.parse(toolArgs), null, 2)
    && argsJson.textContent.includes('\n  "path"'), 'Tool arguments should be pretty-printed JSON');
  connection.emit(10, 'tool', {
    id:'tool', name:'report', description:toolDescription, status:'succeeded', arguments:toolArgs, result:toolResult
  });
  assert(toolRow.open, 'Expanded tool row should preserve its open state across status updates');
  assert(toolRow.dataset.status === 'succeeded' && toolRow.querySelector('.status-succeeded')
    && !toolRow.querySelector('.spin'), 'Succeeded tool status icon missing');
  assert(toolRow.querySelector('summary').textContent.trim() === toolDescription,
    'Succeeded tool summary should show the description without visible status text');
  const completedSections = toolRow.querySelectorAll('.tool-section');
  assert(completedSections.length === 2, 'Succeeded tool should show arguments and result');
  assert(['Result','结果'].includes(completedSections[1].querySelector('.tool-label')?.textContent),
    'Result label missing');
  assert(!completedSections[1].classList.contains('error'), 'Succeeded result should not use error styling');
  const resultJson = completedSections[1].querySelector('.tool-json');
  assert(resultJson && resultJson.textContent === JSON.stringify(JSON.parse(toolResult), null, 2)
    && resultJson.textContent.includes('\n  "value": 5.5'), 'Tool result should be pretty-printed JSON');
  connection.emit(11, 'delta', {text:'**Final** '});
  connection.emit(12, 'delta', {text:'<img src=x>'});
  connection.emit(12, 'delta', {text:'duplicate'});
  const pendingBlocks = turn.querySelectorAll('.content-block');
  assert(pendingBlocks.length === 2 && [...pendingBlocks].every(block => !block.textContent),
    'Delta rendering should be deferred to an animation frame');
  await frame();
  const timeline = turn.querySelector('.timeline');
  const visibleBlocks = [...timeline.children].filter(node =>
    node.classList.contains('content-block') || node.classList.contains('tool-row'));
  assert(visibleBlocks.length === 3, 'Expected chronological process blocks');
  assert(visibleBlocks[0].textContent === 'Checking ', 'Rapid deltas should render complete pre-tool text');
  assert(visibleBlocks[1].classList.contains('tool-row'), 'Tool should follow pre-tool text');
  assert(visibleBlocks[2].querySelector('strong')?.textContent === 'Final', 'Post-tool text should follow tool');
  assert(visibleBlocks[2].textContent.includes('<img src=x>') && !visibleBlocks[2].textContent.includes('duplicate'),
    'Post-tool rapid deltas should render safely without duplicates');

  connection.emit(13, 'usage', {input:200000, output:5000});
  assert(byId('usage').textContent === '205K / 256K (80%)', 'Context usage should use latest occupancy');
  assert(byId('usage').classList.contains('warn'), 'Usage should warn at 80%');
  assert(byId('usage').title.includes('210000 / 7300 / 50 / 10'), 'Usage tooltip should include cumulative breakdown');

  connection.emit(14, 'done', {});
  assert(!turn.open && !turn.hidden, 'Completed steps should collapse');
  assert(send.dataset.action === 'send' && send.type === 'submit' && send.disabled && !send.classList.contains('stop'),
    'Completed idle turn should restore disabled send button');
  const prose = article.querySelector('.prose');
  assert(prose.querySelector('strong')?.textContent === 'Final', 'Missing Markdown');
  assert(!prose.querySelector('img') && !prose.textContent.includes('duplicate'), 'Unsafe or duplicated content');
  const remaining = [...timeline.children].filter(node =>
    node.classList.contains('content-block') || node.classList.contains('tool-row'));
  assert(remaining.length === 2 && remaining[0].textContent.includes('Checking')
    && remaining[1].classList.contains('tool-row'), 'Final text duplicated or process order broken');

  const actionButtons = article.querySelectorAll('.message-actions .msg-action');
  assert(actionButtons.length === 2, 'Assistant action buttons missing');
  for (const button of actionButtons) {
    assert(button.querySelector('svg') && button.title && button.getAttribute('aria-label'), 'Action icon button missing accessible label');
  }
  assert(getComputedStyle(actionButtons[0]).opacity === '0', 'Message actions should be hidden by default');
  actionButtons[0].focus();
  await tick(260);
  assert(getComputedStyle(actionButtons[0]).opacity === '1', 'Message actions should show on focus');
  actionButtons[0].blur();
  assert(document.querySelector('main').scrollWidth <= innerWidth, 'Horizontal overflow');

  connection.emit(15, 'user', {text:'Next'});
  connection.emit(16, 'reasoning', {text:'Thinking '});
  connection.emit(17, 'reasoning', {text:'through '});
  connection.emit(18, 'reasoning', {text:'it'});
  const next = document.querySelector('article:last-child details');
  assert(next.querySelector('.reasoning-text')?.textContent === '',
    'Reasoning rendering should be deferred to an animation frame');
  await frame();
  assert(next.querySelector('.reasoning-block')?.textContent.includes('Thinking through it'), 'Reasoning block missing');
  assert(next.querySelector('.reasoning-text')?.textContent === 'Thinking through it',
    'Rapid reasoning events should render concatenated text without duplicates');
  connection.emit(19, 'tool', {
    id:'fail-tool', name:'report', status:'failed',
    arguments:JSON.stringify({path:'/secret'}), result:'Permission denied: read failed'
  });
  const failedRow = next.querySelector('details.tool-row[data-status="failed"]');
  assert(failedRow && !failedRow.open, 'Failed tool row should start collapsed');
  assert(failedRow.querySelector('summary').textContent.trim() === 'report',
    'Failed tool summary should not show visible status text');
  failedRow.querySelector('summary').click();
  assert(failedRow.open, 'Failed tool row should expand');
  const errorSection = failedRow.querySelector('.tool-section.error');
  assert(errorSection && ['Error','错误'].includes(errorSection.querySelector('.tool-label')?.textContent)
    && errorSection.querySelector('.tool-json')?.textContent === 'Permission denied: read failed',
    'Failed tool error section missing');
  connection.emit(20, 'task', {id:'task-bg', name:'background', status:'running'});
  const taskRow = next.querySelector('details.tool-row[data-status="running"]');
  assert(taskRow && taskRow.querySelector('.tool-empty'), 'Task row should render missing-detail placeholders safely');
  connection.emit(21, 'plan', {text:'Execution plan'});
  next.querySelector('summary').click();
  assert(!next.open, 'Manual collapse should be preserved');
  next.querySelector('summary').click();
  connection.emit(22, 'done', {text:'Ready'});
  assert(next.open, 'Manual expansion must override automatic collapse');
  assert(document.querySelector('article:last-child .prose').textContent === 'Ready', 'Final text missing');

  if (mobile) {
    assert(app.classList.contains('closed'), 'Mobile sidebar should start closed');
  } else {
    assert(!app.classList.contains('closed'), 'Desktop sidebar should start open');
    byId('hide-nav').click();
    assert(app.classList.contains('closed'), 'Desktop sidebar should close');
    byId('show-nav').click();
    assert(!app.classList.contains('closed'), 'Desktop sidebar should reopen');
  }

  if (mobile) byId('show-nav').click();
  byId('new').click();
  await tick();
  assert(byId('reasoning').value === 'low', 'New chat should default to last selected reasoning level');
  if (mobile) byId('show-nav').click();
  byId('filter').dispatchEvent(new Event('change'));
  await tick();
  const sessionRow = byId('sessions').querySelector('button');
  assert(sessionRow, 'Missing session row');
  sessionRow.click();
  await until(() => byId('reasoning').value === 'low', 'Selected session reasoning should be restored');
  await tick();
  assert(byId('reasoning').value === 'low', 'Selected session reasoning should be restored');
  assert(byId('models').value === 'offline', 'Selected session model should be restored');
  assert(location.pathname === '/agent/c/' + sessionState.id, 'Selecting a session should update the URL path');

  if (mobile) byId('show-nav').click();
  byId('new').click();
  await tick();
  assert(byId('reasoning').value === 'low', 'New chat should keep last selected reasoning level');
  assert(location.pathname === '/agent' && location.hash === '', 'New chat should return to the base path');
  field.value = '再次';
  field.dispatchEvent(new Event('input'));
  const createCount = count('/sessions');
  const messageCount = count('/messages');
  enter(false);
  await until(() => count('/sessions') === createCount + 1 && count('/messages') === messageCount + 1, 'New session submission failed');
  const lastCreate = requests.filter(([url, method]) => url.endsWith('/sessions') && method === 'POST').pop();
  const lastMessage = requests.filter(([url]) => url.endsWith('/messages')).pop();
  assert(JSON.parse(lastCreate[2]).reasoningLevel === 'low', 'New chat payload should include selected reasoning level');
  assert(JSON.parse(lastMessage[2]).reasoningLevel === 'low', 'Message payload should include selected reasoning level');
  assert(location.pathname === '/agent/c/' + sessionState.id, 'Creating a session should update the URL path');
  await tick();

  if (mobile) {
    byId('show-nav').click();
    assert(document.querySelector('main').inert, 'Mobile drawer must disable background controls');
    byId('hide-nav').click();
    assert(!document.querySelector('main').inert, 'Mobile drawer failed to close');
  }

  if (mobile) byId('show-nav').click();
  const settingsButton = byId('settings');
  const prefsRoot = byId('preferences');
  const prefsPanel = prefsRoot.querySelector('.sak-dialog');
  const sidebarEl = byId('sidebar');
  const mainEl = document.querySelector('main');
  settingsButton.click();
  assert(!prefsRoot.hidden && prefsPanel.getAttribute('role') === 'dialog'
    && prefsPanel.getAttribute('aria-modal') === 'true'
    && prefsPanel.getAttribute('aria-labelledby') === 'pref-heading', 'Settings should open a custom modal dialog');
  assert(prefsPanel.contains(document.activeElement), 'Focus should move into the settings dialog');
  assert(sidebarEl.inert && mainEl.inert, 'Background should be inert while settings is open');
  const expandBox = byId('expand');
  const confirmBox = byId('confirm');
  const boxStyle = getComputedStyle(expandBox);
  assert(boxStyle.appearance === 'none' || boxStyle.webkitAppearance === 'none',
    'Settings checkboxes should use custom appearance');
  assert(getComputedStyle(confirmBox).appearance === 'none' || getComputedStyle(confirmBox).webkitAppearance === 'none',
    'Confirm checkbox should use custom appearance');
  const offTrack = boxStyle.backgroundImage;
  const beforeChecked = expandBox.checked;
  expandBox.click();
  assert(expandBox.checked === !beforeChecked, 'Settings checkbox should toggle on click');
  assert(getComputedStyle(expandBox).backgroundImage !== offTrack,
    'Checked settings checkbox should have a distinct style');
  expandBox.click();
  assert(expandBox.checked === beforeChecked, 'Settings checkbox should toggle back');
  const themeSelect = byId('theme');
  const themeField = themeSelect.previousElementSibling;
  const themeTrigger = themeField.querySelector('.sak-select-trigger');
  themeTrigger.click();
  const themeList = themeField.querySelector('.sak-select-list');
  assert(!themeList.hidden && themeTrigger.getAttribute('aria-expanded') === 'true', 'Custom select did not open');
  assert(themeList.querySelector('.sak-select-option[data-value="dark"]')
    && parseFloat(getComputedStyle(themeList).zIndex) > parseFloat(getComputedStyle(prefsRoot).zIndex),
    'Custom select list should layer above the dialog backdrop');
  themeList.querySelector('.sak-select-option[data-value="dark"]').click();
  assert(themeSelect.value === 'dark', 'Custom select did not update native select');
  assert(document.documentElement.dataset.theme === 'dark', 'Theme preference failed');
  assert(themeList.hidden && themeTrigger.getAttribute('aria-expanded') === 'false', 'Custom select did not close');
  prefsRoot.querySelector('header button').click();
  assert(prefsRoot.hidden, 'Settings close button should close the dialog');
  assert(document.activeElement === settingsButton, 'Settings close should restore focus to trigger');
  assert(!sidebarEl.inert && (mobile ? mainEl.inert : !mainEl.inert),
    'Background inert state should restore after settings close');
  settingsButton.click();
  prefsRoot.click();
  assert(prefsRoot.hidden && document.activeElement === settingsButton,
    'Clicking settings backdrop should close and restore focus');
  settingsButton.click();
  document.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', bubbles:true, cancelable:true}));
  assert(prefsRoot.hidden && document.activeElement === settingsButton && !app.classList.contains('closed'),
    'Escape should close settings without closing the sidebar and restore focus');
  settingsButton.click();
  const prefsFocusables = Array.from(prefsPanel.querySelectorAll('button:not([disabled]),input:not([disabled])'))
    .filter(node => node.getClientRects().length > 0);
  const prefsFirst = prefsFocusables[0];
  const prefsLast = prefsFocusables[prefsFocusables.length - 1];
  prefsLast.focus();
  prefsLast.dispatchEvent(new KeyboardEvent('keydown', {key:'Tab', bubbles:true, cancelable:true}));
  assert(document.activeElement === prefsFirst, 'Tab should wrap to the first focusable control in the dialog');
  prefsFirst.dispatchEvent(new KeyboardEvent('keydown', {key:'Tab', shiftKey:true, bubbles:true, cancelable:true}));
  assert(document.activeElement === prefsLast, 'Shift+Tab should wrap to the last focusable control in the dialog');
  prefsRoot.querySelector('header button').click();
  assert(prefsRoot.hidden, 'Settings dialog should close after focus trap check');
  themeSelect.value = 'auto';
  themeSelect.dispatchEvent(new Event('change'));
  assert(['light','dark'].includes(document.documentElement.dataset.theme), 'System theme preference failed');
  if (mobile) byId('hide-nav').click();

  await until(() => !byId('manage').disabled && !byId('title').disabled, 'Session controls should be idle');
  const titleButton = byId('title');
  const manageButton = byId('manage');
  const renameRoot = byId('rename-dialog');
  const renamePanel = renameRoot.querySelector('.sak-dialog');
  const renameInput = byId('rename-input');
  const actionsRoot = byId('actions');
  const actionsPanel = actionsRoot.querySelector('.sak-dialog');
  const titlePatches = () => requests.filter(([url, method, body]) =>
    method === 'PATCH' && url.includes('/sessions/') && body && Object.hasOwn(JSON.parse(body), 'title'));
  const originalTitle = titleButton.textContent;
  const initialTitlePatches = titlePatches().length;
  titleButton.click();
  assert(!renameRoot.hidden && renamePanel.getAttribute('role') === 'dialog'
    && renamePanel.getAttribute('aria-modal') === 'true'
    && renamePanel.getAttribute('aria-labelledby') === 'rename-heading', 'Title should open the custom rename dialog');
  assert(renameInput.value === originalTitle, 'Rename input should be prefilled with the session title');
  assert(document.activeElement === renameInput, 'Rename dialog should focus its input');
  renameInput.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', bubbles:true, cancelable:true}));
  assert(renameRoot.hidden && titlePatches().length === initialTitlePatches
    && titleButton.textContent === originalTitle, 'Escape should cancel rename without a PATCH');
  assert(document.activeElement === titleButton, 'Cancelled rename should restore focus to the title');
  titleButton.click();
  renameInput.value = '   ';
  byId('rename-save').click();
  await tick();
  assert(!renameRoot.hidden && titlePatches().length === initialTitlePatches,
    'Blank rename should not submit or close the dialog');
  renameInput.value = '  Renamed Chat  ';
  renameInput.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', bubbles:true, cancelable:true}));
  await until(() => renameRoot.hidden && titlePatches().length === initialTitlePatches + 1
    && titleButton.textContent === 'Renamed Chat', 'Enter should submit the trimmed title and close rename');
  assert(JSON.parse(titlePatches().pop()[2]).title === 'Renamed Chat',
    'Rename PATCH should contain the trimmed title');
  assert(document.activeElement === titleButton, 'Submitted rename should restore focus to the trigger');
  await until(() => !manageButton.disabled, 'Controls should re-enable after rename');

  manageButton.click();
  assert(!actionsRoot.hidden && actionsPanel.getAttribute('role') === 'dialog'
    && actionsPanel.getAttribute('aria-modal') === 'true'
    && actionsPanel.getAttribute('aria-labelledby') === 'chat-heading', 'Manage should open the custom actions dialog');
  assert(actionsPanel.contains(document.activeElement) && sidebarEl.inert && mainEl.inert,
    'Actions dialog should take focus and make background inert');
  const actionIds = ['rename','pin','archive','export'];
  const actionIcons = Object.fromEntries(actionIds.map(id => [id, iconPath(byId(id))]));
  assert(actionIds.every(id => byId(id).querySelector('svg[aria-hidden="true"]') && actionIcons[id])
    && new Set(Object.values(actionIcons)).size === 4,
    'Actions modal buttons should have distinct hidden SVG icons');
  const actionIconSize = parseFloat(getComputedStyle(byId('rename').querySelector('svg')).width);
  assert(actionIconSize >= 13 && actionIconSize <= 16, 'Actions modal icons should use compact menu size');
  actionsRoot.click();
  assert(actionsRoot.hidden && document.activeElement === manageButton,
    'Clicking actions backdrop should close and restore focus');
  const sidebarClosedBeforeActions = app.classList.contains('closed');
  manageButton.click();
  document.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', bubbles:true, cancelable:true}));
  assert(actionsRoot.hidden && document.activeElement === manageButton
    && app.classList.contains('closed') === sidebarClosedBeforeActions,
    'Escape should close actions without changing the sidebar');
  manageButton.click();
  actionsRoot.querySelector('header button').click();
  assert(actionsRoot.hidden && document.activeElement === manageButton,
    'Actions close button should close the dialog and restore focus');
  manageButton.click();
  byId('rename').click();
  assert(actionsRoot.hidden && !renameRoot.hidden && renameInput.value === 'Renamed Chat',
    'Actions rename should close actions and open rename prefilled');
  assert(document.activeElement === renameInput, 'Actions rename should focus the rename input');
  const patchesBeforeCancel = titlePatches().length;
  byId('rename-cancel').click();
  assert(renameRoot.hidden && titlePatches().length === patchesBeforeCancel,
    'Rename cancel should close without a PATCH');
  assert(document.activeElement === manageButton, 'Cancelled actions rename should restore focus to manage');
  manageButton.click();
  byId('rename').click();
  renameInput.value = 'Saved Title';
  byId('rename-save').click();
  await until(() => renameRoot.hidden && titlePatches().length === patchesBeforeCancel + 1
    && titleButton.textContent === 'Saved Title', 'Save button should submit the rename and update the header');
  assert(JSON.parse(titlePatches().pop()[2]).title === 'Saved Title',
    'Rename save button should PATCH the new title');
  await until(() => !manageButton.disabled, 'Controls should re-enable after saved rename');

  manageButton.click();
  byId('pin').click();
  await until(() => sessionState.pinned === true && actionsRoot.hidden,
    'Pin should PATCH the session and close actions');
  assert(requests.some(([url, method, body]) => method === 'PATCH' && url.includes('/sessions/')
    && body && JSON.parse(body).pinned === true), 'Pin should send pinned=true');
  await until(() => !manageButton.disabled, 'Controls should re-enable after pin');
  manageButton.click();
  assert(/取消置顶|Unpin/.test(byId('pin').textContent)
    && iconPath(byId('pin')) !== actionIcons.pin,
    'Pin action should swap its label and icon to unpin');
  byId('archive').click();
  await until(() => sessionState.archived === true && actionsRoot.hidden,
    'Archive should PATCH the session and close actions');
  assert(requests.some(([url, method, body]) => method === 'PATCH' && url.includes('/sessions/')
    && body && JSON.parse(body).archived === true), 'Archive should send archived=true');
  await until(() => !manageButton.disabled, 'Controls should re-enable after archive');
  manageButton.click();
  assert(/取消归档|Unarchive/.test(byId('archive').textContent), 'Archive action should toggle to restore label');
  assert(iconPath(byId('archive')) !== actionIcons.archive,
    'Archive action should swap its icon when showing restore');
  byId('archive').click();
  await until(() => sessionState.archived === false && actionsRoot.hidden,
    'Restore should PATCH the session and close actions');
  assert(requests.some(([url, method, body]) => method === 'PATCH' && url.includes('/sessions/')
    && body && JSON.parse(body).archived === false), 'Restore should send archived=false');
  await until(() => !manageButton.disabled, 'Controls should re-enable after restore');
  const exportsBefore = requests.filter(([url]) => url.endsWith('/export')).length;
  manageButton.click();
  assert(iconPath(byId('archive')) === actionIcons.archive
    && iconPath(byId('export')) === actionIcons.export
    && iconPath(byId('rename')) === actionIcons.rename
    && iconPath(byId('pin')) !== actionIcons.pin,
    'Actions modal icons should restore with session state');
  byId('export').click();
  await until(() => actionsRoot.hidden
    && requests.filter(([url]) => url.endsWith('/export')).length === exportsBefore + 1,
    'Export should request the archive and close actions');
  await until(() => !manageButton.disabled, 'Controls should re-enable after export');
  assert(promptCalls === 0, 'No modal flow should invoke native prompt');

  if (mobile) {
    byId('show-nav').click();
    await tick(350);
  }
  const inactiveState = {id:'00000000-0000-0000-0000-000000000003'};
  const contextMenu = byId('session-menu');
  const contextRow = id => Array.from(byId('sessions').querySelectorAll('button[data-session-id]'))
    .find(row => row.dataset.sessionId === id);
  const menuItem = action => contextMenu.querySelector(`[role="menuitem"][data-action="${action}"]`);
  const openRowMenu = (row, x, y) => {
    const rect = row.getBoundingClientRect();
    const event = new MouseEvent('contextmenu', {
      bubbles:true, cancelable:true,
      clientX:x ?? rect.left + 24, clientY:y ?? rect.top + 12
    });
    const dispatched = row.dispatchEvent(event);
    return {event, dispatched};
  };
  const menuLabels = {
    rename:/^(重命名|Rename)$/, pin:/^(置顶|Pin)$/, unpin:/^(取消置顶|Unpin)$/,
    archive:/^(归档|Archive)$/, restore:/^(取消归档|Unarchive)$/, exportChat:/^(导出对话|Export chat)$/
  };
  const patchFor = id => requests.filter(([url, method]) =>
    method === 'PATCH' && url.endsWith('/sessions/' + id)).pop();
  const patchBodyFor = id => {
    const entry = patchFor(id);
    return entry ? JSON.parse(entry[2]) : {};
  };
  await until(() => contextRow(sessionState.id) && contextRow(inactiveState.id),
    'Context menu session fixtures were not rendered');
  const activeContextBefore = {
    title:byId('title').textContent, path:location.pathname, id:sessionState.id
  };

  const menuFilterField = byId('filter').previousElementSibling;
  const menuFilterTrigger = menuFilterField.querySelector('.sak-select-trigger');
  const menuFilterList = menuFilterField.querySelector('.sak-select-list');
  menuFilterTrigger.click();
  assert(!menuFilterList.hidden, 'Filter select should open before context menu test');
  let inactiveRow = contextRow(inactiveState.id);
  const pointer = openRowMenu(inactiveRow, 80, 120);
  assert(pointer.dispatched === false && pointer.event.defaultPrevented,
    'Session contextmenu should prevent the native menu');
  assert(menuFilterList.hidden, 'Opening the session context menu should close an open select');
  assert(!contextMenu.hidden && contextMenu.getAttribute('role') === 'menu',
    'Session context menu should open as a menu');
  assert(parseFloat(getComputedStyle(contextMenu).zIndex) > parseFloat(getComputedStyle(actionsRoot).zIndex),
    'Session context menu should layer above dialogs');
  assert(Math.abs(parseFloat(contextMenu.style.left) - 80) <= 1
    && Math.abs(parseFloat(contextMenu.style.top) - 120) <= 1,
    'Pointer context menu should be positioned at the pointer');
  const initialItems = Array.from(contextMenu.querySelectorAll('[role="menuitem"]'));
  assert(initialItems.length === 4
    && initialItems.map(item => item.dataset.action).join(',') === 'rename,pin,archive,export',
    'Session context menu items are incorrect');
  const contextIcons = Object.fromEntries(initialItems.map(item =>
    [item.dataset.action, iconPath(item)]));
  assert(initialItems.every(item => item.querySelector('svg[aria-hidden="true"]') && iconPath(item))
    && new Set(Object.values(contextIcons)).size === 4,
    'Session context menu items should have distinct hidden SVG icons');
  assert(parseFloat(getComputedStyle(initialItems[0].querySelector('svg')).width) <= 16,
    'Session context menu icons should use compact menu size');
  assert(menuLabels.pin.test(menuItem('pin').textContent)
    && menuLabels.archive.test(menuItem('archive').textContent)
    && menuLabels.rename.test(menuItem('rename').textContent)
    && menuLabels.exportChat.test(menuItem('export').textContent),
    'Inactive session context menu labels are incorrect');
  assert(document.activeElement === initialItems[0], 'Context menu should focus its first item');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path
    && contextRow(sessionState.id).classList.contains('active')
    && !inactiveRow.classList.contains('active'),
    'Right-clicking an inactive row must not change the active session');
  await frame();
  assert(contextMenu.getBoundingClientRect().right <= innerWidth
    && contextMenu.getBoundingClientRect().bottom <= innerHeight,
    'Pointer context menu should stay within the viewport');

  document.body.dispatchEvent(new Event('pointerdown', {bubbles:true}));
  assert(contextMenu.hidden, 'Outside pointerdown should close the session context menu');

  openRowMenu(inactiveRow, innerWidth - 1, innerHeight - 1);
  assert(!contextMenu.hidden, 'Clamped context menu should open');
  const clampedRect = contextMenu.getBoundingClientRect();
  assert(clampedRect.left >= 0 && clampedRect.top >= 0
    && clampedRect.right <= innerWidth && clampedRect.bottom <= innerHeight
    && parseFloat(contextMenu.style.left) < innerWidth - 1
    && parseFloat(contextMenu.style.top) < innerHeight - 1,
    'Context menu should clamp to the viewport at the right and bottom edges');

  document.dispatchEvent(new Event('scroll', {bubbles:true}));
  assert(contextMenu.hidden, 'Scroll should close the session context menu');

  openRowMenu(inactiveRow);
  window.dispatchEvent(new Event('resize'));
  assert(contextMenu.hidden, 'Window resize should close the session context menu');

  openRowMenu(inactiveRow);
  window.dispatchEvent(new Event('blur'));
  assert(contextMenu.hidden, 'Window blur should close the session context menu');

  inactiveRow.focus();
  const contextKey = new KeyboardEvent('keydown', {
    key:'ContextMenu', bubbles:true, cancelable:true
  });
  inactiveRow.dispatchEvent(contextKey);
  assert(contextKey.defaultPrevented && !contextMenu.hidden, 'ContextMenu key should open the session menu');
  const keyboardRowRect = inactiveRow.getBoundingClientRect();
  const expectedKeyboardLeft = Math.max(8, Math.min(keyboardRowRect.left + 12,
    innerWidth - contextMenu.offsetWidth - 8));
  const expectedKeyboardTop = Math.max(8, Math.min(keyboardRowRect.bottom,
    innerHeight - contextMenu.offsetHeight - 8));
  assert(Math.abs(parseFloat(contextMenu.style.left) - expectedKeyboardLeft) <= 1
    && Math.abs(parseFloat(contextMenu.style.top) - expectedKeyboardTop) <= 1,
    'Keyboard context menu should open near the focused row');
  assert(document.activeElement === menuItem('rename'), 'Keyboard context menu should focus the first item');
  const key = name => document.activeElement.dispatchEvent(new KeyboardEvent('keydown', {
    key:name, bubbles:true, cancelable:true
  }));
  key('ArrowDown');
  assert(document.activeElement === menuItem('pin'), 'ArrowDown should move to the next menu item');
  key('End');
  assert(document.activeElement === menuItem('export'), 'End should move to the last menu item');
  key('ArrowDown');
  assert(document.activeElement === menuItem('rename'), 'ArrowDown should wrap to the first menu item');
  key('ArrowUp');
  assert(document.activeElement === menuItem('export'), 'ArrowUp should wrap to the last menu item');
  key('Home');
  assert(document.activeElement === menuItem('rename'), 'Home should move to the first menu item');
  const escape = new KeyboardEvent('keydown', {key:'Escape', bubbles:true, cancelable:true});
  document.activeElement.dispatchEvent(escape);
  assert(escape.defaultPrevented && contextMenu.hidden, 'Escape should close the session context menu');
  assert(document.activeElement === inactiveRow, 'Escape should restore focus to the originating row');
  assert(!app.classList.contains('closed') && renameRoot.hidden && actionsRoot.hidden,
    'Closing the context menu should not close the sidebar or a dialog');

  inactiveRow.focus();
  const shiftF10 = new KeyboardEvent('keydown', {
    key:'F10', shiftKey:true, bubbles:true, cancelable:true
  });
  inactiveRow.dispatchEvent(shiftF10);
  assert(shiftF10.defaultPrevented && !contextMenu.hidden
    && document.activeElement === menuItem('rename'),
    'Shift+F10 should open the session menu near the focused row');
  key('Tab');
  assert(contextMenu.hidden, 'Tab should close the session context menu');

  const inactiveTitlePatches = requests.filter(([url, method, body]) =>
    method === 'PATCH' && url.endsWith('/sessions/' + inactiveState.id)
    && body && Object.hasOwn(JSON.parse(body), 'title')).length;
  inactiveRow.focus();
  openRowMenu(inactiveRow);
  menuItem('rename').click();
  assert(contextMenu.hidden && !renameRoot.hidden,
    'Context menu rename should close the menu before opening the dialog');
  assert(renameInput.value === 'Inactive chat', 'Rename dialog should be prefilled with the target title');
  assert(document.activeElement === renameInput, 'Context menu rename should focus the input');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path,
    'Opening rename for an inactive session must not switch sessions');
  renameInput.dispatchEvent(new KeyboardEvent('keydown', {key:'Escape', bubbles:true, cancelable:true}));
  assert(renameRoot.hidden
    && requests.filter(([url, method, body]) => method === 'PATCH'
      && url.endsWith('/sessions/' + inactiveState.id) && body
      && Object.hasOwn(JSON.parse(body), 'title')).length === inactiveTitlePatches,
    'Cancelling inactive rename should not PATCH');
  assert(document.activeElement === inactiveRow,
    'Cancelling context menu rename should restore focus to the originating row');

  openRowMenu(inactiveRow);
  menuItem('rename').click();
  renameInput.value = '  Inactive Renamed  ';
  byId('rename-save').click();
  await until(() => renameRoot.hidden
    && requests.filter(([url, method, body]) => method === 'PATCH'
      && url.endsWith('/sessions/' + inactiveState.id) && body
      && Object.hasOwn(JSON.parse(body), 'title')).length === inactiveTitlePatches + 1,
    'Inactive rename should PATCH the target session');
  const inactiveRenameRequest = patchFor(inactiveState.id);
  assert(JSON.parse(inactiveRenameRequest[2]).title === 'Inactive Renamed',
    'Inactive rename should send the trimmed title to the inactive id');
  await until(() => contextRow(inactiveState.id)?.textContent.includes('Inactive Renamed'),
    'Inactive rename should refresh the session list');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path
    && contextRow(sessionState.id).classList.contains('active')
    && !contextRow(inactiveState.id).classList.contains('active'),
    'Renaming an inactive session must keep the active session and header unchanged');
  await until(() => !manageButton.disabled, 'Controls should re-enable after inactive rename');
  await tick();
  assert(document.activeElement === contextRow(inactiveState.id),
    'Refreshed target row should regain focus after rename');

  inactiveRow = contextRow(inactiveState.id);
  openRowMenu(inactiveRow);
  assert(menuLabels.pin.test(menuItem('pin').textContent)
    && iconPath(menuItem('pin')) === contextIcons.pin,
    'Unpinned target should show pin label and icon');
  menuItem('pin').click();
  assert(contextMenu.hidden, 'Pin action should close the context menu');
  await until(() => patchBodyFor(inactiveState.id).pinned === true
    && contextRow(inactiveState.id)?.textContent.includes('☆'),
    'Context menu pin should PATCH the inactive session and refresh the list');
  assert(JSON.parse(patchFor(inactiveState.id)[2]).pinned === true,
    'Inactive pin should send pinned=true to its own id');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path
    && contextRow(sessionState.id).classList.contains('active'),
    'Pinning an inactive session must not activate it');
  await until(() => !manageButton.disabled, 'Controls should re-enable after inactive pin');

  openRowMenu(contextRow(inactiveState.id));
  assert(menuLabels.unpin.test(menuItem('pin').textContent)
    && iconPath(menuItem('pin')) !== contextIcons.pin,
    'Pinned target should show unpin label and icon');
  menuItem('pin').click();
  await until(() => patchBodyFor(inactiveState.id).pinned === false
    && !contextRow(inactiveState.id)?.textContent.includes('☆'),
    'Context menu unpin should restore the inactive session');
  await until(() => !manageButton.disabled, 'Controls should re-enable after inactive unpin');

  openRowMenu(contextRow(inactiveState.id));
  assert(iconPath(menuItem('pin')) === contextIcons.pin
    && menuLabels.archive.test(menuItem('archive').textContent)
    && iconPath(menuItem('archive')) === contextIcons.archive,
    'Active target should show archive label and restored unpinned icon');
  menuItem('archive').click();
  await until(() => patchBodyFor(inactiveState.id).archived === true
    && !contextRow(inactiveState.id),
    'Archived inactive session should leave the recent list');
  assert(JSON.parse(patchFor(inactiveState.id)[2]).archived === true,
    'Inactive archive should send archived=true to its own id');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path,
    'Archiving an inactive session must not change the active session header');
  byId('filter').value = 'archived';
  byId('filter').dispatchEvent(new Event('change'));
  await until(() => contextRow(inactiveState.id) && !contextRow(sessionState.id),
    'Archived filter should show only the archived target');
  openRowMenu(contextRow(inactiveState.id));
  assert(menuLabels.restore.test(menuItem('archive').textContent)
    && iconPath(menuItem('archive')) !== contextIcons.archive,
    'Archived target should show restore label and icon');
  menuItem('archive').click();
  await until(() => patchBodyFor(inactiveState.id).archived === false
    && !contextRow(inactiveState.id),
    'Restored session should leave the archived filter');
  assert(JSON.parse(patchFor(inactiveState.id)[2]).archived === false,
    'Restore should send archived=false to the inactive id');
  byId('filter').value = 'recent';
  byId('filter').dispatchEvent(new Event('change'));
  await until(() => contextRow(inactiveState.id) && contextRow(sessionState.id),
    'Recent filter should show both sessions again');
  await until(() => !manageButton.disabled, 'Controls should re-enable after archive and restore');

  const inactiveExports = () => requests.filter(([url, method]) =>
    method === 'GET' && url.endsWith('/sessions/' + inactiveState.id + '/export')).length;
  const inactiveExportsBefore = inactiveExports();
  openRowMenu(contextRow(inactiveState.id));
  assert(iconPath(menuItem('pin')) === contextIcons.pin
    && iconPath(menuItem('archive')) === contextIcons.archive
    && iconPath(menuItem('export')) === contextIcons.export,
    'Context menu icons should restore with session state');
  menuItem('export').click();
  assert(contextMenu.hidden, 'Export action should close the context menu');
  await until(() => inactiveExports() === inactiveExportsBefore + 1,
    'Inactive export should request the target session archive');
  assert(byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path,
    'Exporting an inactive session must not switch sessions');
  await until(() => !manageButton.disabled, 'Controls should re-enable after inactive export');

  const activeRowForMenu = contextRow(sessionState.id);
  openRowMenu(activeRowForMenu);
  assert(menuLabels.unpin.test(menuItem('pin').textContent)
    && menuLabels.archive.test(menuItem('archive').textContent),
    'Active session context menu should reflect its own pin and archive state');
  menuItem('pin').click();
  await until(() => sessionState.pinned === false
    && JSON.parse(patchFor(sessionState.id)[2]).pinned === false,
    'Active context menu pin should PATCH the active session');
  assert(contextMenu.hidden && byId('title').textContent === activeContextBefore.title
    && location.pathname === activeContextBefore.path,
    'Active context menu pin should keep the current session selected');
  await until(() => !manageButton.disabled, 'Controls should re-enable after active pin');

  openRowMenu(contextRow(sessionState.id));
  menuItem('rename').click();
  assert(!renameRoot.hidden && renameInput.value === activeContextBefore.title,
    'Active context rename should prefill the active title');
  renameInput.value = 'Context Active Title';
  renameInput.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', bubbles:true, cancelable:true}));
  await until(() => renameRoot.hidden && byId('title').textContent === 'Context Active Title',
    'Active context rename should update the header');
  assert(sessionState.title === 'Context Active Title'
    && JSON.parse(patchFor(sessionState.id)[2]).title === 'Context Active Title',
    'Active context rename should PATCH the active session');
  await until(() => contextRow(sessionState.id)?.textContent.includes('Context Active Title'),
    'Active context rename should refresh the list');
  assert(location.pathname === activeContextBefore.path
    && contextRow(sessionState.id).classList.contains('active'),
    'Active context rename should keep the active route and row');
  await until(() => !manageButton.disabled, 'Controls should re-enable after active rename');

  const longTitle = 'A very long session title that should truncate cleanly in the chat header without pushing actions away or overflowing the viewport';
  openRowMenu(contextRow(sessionState.id));
  menuItem('rename').click();
  renameInput.value = longTitle;
  byId('rename-save').click();
  await until(() => renameRoot.hidden && byId('title').textContent === longTitle,
    'Long title rename should update the header');
  await until(() => !manageButton.disabled, 'Controls should re-enable after long title rename');
  const longTitleButton = byId('title');
  const longTitleStyle = getComputedStyle(longTitleButton);
  const longTitleRect = longTitleButton.getBoundingClientRect();
  assert(longTitleButton.title === longTitle,
    'Header title should expose the full title in its title attribute');
  assert(longTitleStyle.overflow === 'hidden' && longTitleStyle.textOverflow === 'ellipsis'
    && longTitleStyle.whiteSpace === 'nowrap',
    'Header title should use single-line ellipsis styling');
  assert(longTitleButton.scrollWidth > longTitleButton.clientWidth,
    'Long header title should truncate instead of expanding');
  assert(longTitleRect.width <= 361
    && longTitleRect.width <= innerWidth * 0.4 + 1
    && longTitleRect.right <= document.querySelector('main>header').getBoundingClientRect().right + 1,
    'Header title width should be capped within the header');
  assert(document.querySelector('main').scrollWidth <= innerWidth
    && document.querySelector('main>header').scrollWidth <= document.querySelector('main>header').clientWidth + 1,
    'Long header title should not cause horizontal overflow');

  if (mobile) byId('show-nav').click();
  byId('new').click();
  await tick();
  byId('agents').value = 'default-only';
  byId('agents').dispatchEvent(new Event('change'));
  await tick();
  assert(byId('models').hidden && byId('models').previousElementSibling.hidden, 'Empty model list should hide selector');
  const modelName = byId('model-name');
  const defaultReasoningField = byId('reasoning').previousElementSibling;
  assert(!modelName.hidden, 'Read-only model name should show when model selector is hidden');
  assert(modelName.textContent === 'fallback', 'Read-only model name should show agent default model');
  assert(modelName.title === modelName.getAttribute('aria-label')
    && modelName.title.endsWith(': fallback'), 'Read-only model name should expose accessible label');
  assert(defaultReasoningField.classList.contains('sak-select')
    && defaultReasoningField.previousElementSibling === modelName,
    'Read-only model name should sit immediately before reasoning selector');
  assert(modelName.compareDocumentPosition(defaultReasoningField) & Node.DOCUMENT_POSITION_FOLLOWING,
    'Read-only model name should precede reasoning selector');
  assert(modelName.getBoundingClientRect().right <= defaultReasoningField.getBoundingClientRect().left + 1,
    'Read-only model name should render left of reasoning selector');
  field.value = '默认模型';
  field.dispatchEvent(new Event('input'));
  const defaultCreateCount = count('/sessions');
  const defaultMessageCount = count('/messages');
  enter(false);
  await until(() => count('/sessions') === defaultCreateCount + 1 && count('/messages') === defaultMessageCount + 1, 'Default model submission failed');
  const defaultCreate = requests.filter(([url, method]) => url.endsWith('/sessions') && method === 'POST').pop();
  assert(JSON.parse(defaultCreate[2]).model === '', 'UI should submit blank model when no selectable models');
  assert(sessionState.model === 'offline', 'Server-resolved default model should be retained');
  await tick();
  assert(!modelName.hidden && modelName.textContent === 'offline',
    'Read-only model name should reflect server-resolved session model');
  connection.emit(1, 'user', {text:'默认模型'});
  assert(!modelName.hidden && modelName.textContent === 'offline',
    'Busy state should keep read-only model name visible');
  connection.emit(2, 'usage', {input:10000, output:2300});
  assert(byId('usage').textContent === '12.3K / 256K (5%)', 'Server default model metadata should drive context usage');

  const scroller = byId('sak-messages');
  const tall = document.createElement('div');
  tall.style.height = '2000px';
  scroller.append(tall);
  await frame();
  await tick(80);
  scroller.dispatchEvent(new WheelEvent('wheel', {deltaY:-240, bubbles:true}));
  scroller.scrollTop = 0;
  scroller.dispatchEvent(new Event('scroll'));
  assert(!byId('bottom').hidden, 'Scroll-to-bottom button should show when scrolled away');
  if (mobile) byId('show-nav').click();
  byId('new').click();
  await tick();
  assert(byId('bottom').hidden, 'New chat should hide scroll-to-bottom button');
  assert(scroller.scrollTop === 0, 'New chat should reset message scroll position');
  assert(document.querySelector('main').classList.contains('empty'), 'New chat should enter empty state');
  assert(location.pathname === '/agent' && location.hash === '', 'New chat should return to the base path');

  const pixelPng = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
  const pngBytes = Uint8Array.from(atob(pixelPng), char => char.charCodeAt(0));
  const pngFile = (name = 'image.png', bytes = pngBytes, type = 'image/png') => new File([bytes], name, {type});
  const paste = ({items = [], files = [], text = ''} = {}) => {
    const event = new Event('paste', {bubbles:true, cancelable:true});
    event.clipboardData = {
      items,
      files,
      getData: type => (type === 'text/plain' || type === 'text') ? text : ''
    };
    field.dispatchEvent(event);
    return event;
  };
  const imageItem = (file, type = file.type) => ({kind:'file', type, getAsFile:() => file});
  const filesNoticeShown = () => byId('status').classList.contains('error')
    && /最多 4 个文件|Up to 4 files/.test(byId('status').textContent);
  const visionNoticeShown = () => byId('status').classList.contains('error')
    && /不支持图片附件|does not support image attachments/i.test(byId('status').textContent);
  const form = byId('sak-form');
  const drag = (type, {types = ['Files'], files = [], items = [], relatedTarget = null, target = field} = {}) => {
    const event = new Event(type, {bubbles:true, cancelable:true});
    const dataTransfer = {types, files, items, dropEffect:'none', effectAllowed:'all'};
    Object.defineProperty(event, 'dataTransfer', {value:dataTransfer});
    Object.defineProperty(event, 'relatedTarget', {value:relatedTarget});
    target.dispatchEvent(event);
    return {event, dataTransfer};
  };
  const dropShown = () => form.classList.contains('sak-drop')
    && getComputedStyle(form.querySelector('.sak-drop-hint')).display !== 'none';
  const dropHint = form.querySelector('.sak-drop-hint');
  assert(dropHint && /松开以添加文件|Drop files to attach/.test(dropHint.textContent),
    'Composer should contain a translated drop hint');

  const textDragOver = drag('dragover', {types:['text/plain'], target:field});
  assert(!textDragOver.event.defaultPrevented && !dropShown(),
    'Non-file dragover must not be intercepted or show drop state');
  const textDrop = drag('drop', {types:['text/plain'], target:field});
  assert(!textDrop.event.defaultPrevented && !dropShown() && byId('files').children.length === 0,
    'Non-file drop must not be intercepted');
  const bodyTextDragOver = drag('dragover', {types:['text/plain'], target:document.body});
  assert(!bodyTextDragOver.event.defaultPrevented, 'Window guard must ignore non-file drags');

  const fileEnter = drag('dragenter', {types:['Files'], files:[pngFile()], target:field});
  assert(fileEnter.event.defaultPrevented && dropShown(), 'File dragenter should prevent default and show drop state');
  const fileOver = drag('dragover', {types:['Files'], files:[pngFile()], target:field});
  assert(fileOver.event.defaultPrevented && fileOver.dataTransfer.dropEffect === 'copy' && dropShown(),
    'File dragover should set copy effect and keep drop state');
  drag('dragleave', {types:['Files'], target:form, relatedTarget:field});
  assert(dropShown(), 'Leaving to a child element should keep drop state');
  drag('dragleave', {types:['Files'], target:form, relatedTarget:document.body});
  assert(!dropShown(), 'Leaving the composer should clear drop state');
  drag('dragenter', {types:['Files'], files:[pngFile()], target:field});
  assert(dropShown(), 'Second file dragenter should show drop state');
  drag('dragleave', {types:['Files'], target:field});
  assert(!dropShown(), 'Dragleave without relatedTarget should clear drop state');

  drag('dragenter', {types:['Files'], files:[pngFile()], target:field});
  assert(dropShown(), 'File dragenter should show drop state before outside drop');
  const bodyFileOver = drag('dragover', {types:['Files'], target:document.body});
  assert(bodyFileOver.event.defaultPrevented, 'Document dragover should prevent default for file drags');
  const bodyFileDrop = drag('drop', {types:['Files'], files:[pngFile('outside.png')], target:document.body});
  assert(bodyFileDrop.event.defaultPrevented && !dropShown() && byId('files').children.length === 0,
    'Dropping a file outside the composer should clear state without attaching');

  const nonVisionDrop = drag('drop', {types:['Files'], files:[pngFile('drop.png')], target:field});
  assert(nonVisionDrop.event.defaultPrevented && !dropShown() && byId('files').children.length === 0
    && visionNoticeShown(), 'Non-vision dropped image should show visionUnsupported and not attach');

  const nonVisionEvent = paste({items:[imageItem(pngFile())], files:[pngFile()]});
  assert(nonVisionEvent.defaultPrevented, 'Non-vision image paste should be intercepted');
  assert(byId('files').children.length === 0 && visionNoticeShown(),
    'Non-vision image paste should show visionUnsupported and not attach');
  const textEvent = paste({text:'hello'});
  assert(!textEvent.defaultPrevented && byId('files').children.length === 0,
    'Normal text paste must not be intercepted');
  const mixedEvent = paste({items:[imageItem(pngFile())], files:[pngFile()], text:'hello'});
  assert(!mixedEvent.defaultPrevented && byId('files').children.length === 0,
    'Image clipboard with plain text must not intercept text paste');

  byId('agents').value = 'vision';
  byId('agents').dispatchEvent(new Event('change'));
  await tick();
  assert(byId('upload').accept.includes('.png'), 'Vision model should accept images');
  paste({items:Array.from({length:5}, (_, i) => imageItem(pngFile('clip' + i + '.png'))) });
  assert(byId('files').children.length === 0 && filesNoticeShown(),
    'Pasting more than four images should show files notice and not attach');
  paste({items:[imageItem(pngFile('empty.png', new Uint8Array(0)))]});
  assert(byId('files').children.length === 0 && filesNoticeShown(),
    'Pasting an empty image should show files notice and not attach');
  const firstPaste = paste({items:[imageItem(pngFile())], files:[pngFile()]});
  assert(firstPaste.defaultPrevented && byId('files').children.length === 1,
    'Pasted PNG should be attached as a chip');
  const firstChip = byId('files').children[0].textContent;
  const secondPaste = paste({items:[imageItem(pngFile())]});
  assert(secondPaste.defaultPrevented && byId('files').children.length === 2,
    'Second pasted PNG should also attach');
  const chipNames = Array.from(byId('files').children, node => node.textContent);
  assert(chipNames.every(name => /^pasted-image-\d+\.png$/.test(name))
    && chipNames[0] !== chipNames[1], 'Pasted image chips should have unique safe PNG names');
  assert(firstChip === chipNames[0] && !byId('status').textContent, 'Successful paste should clear notice');
  byId('files').children[0].click();
  assert(byId('files').children.length === 1
    && byId('files').children[0].textContent === chipNames[1], 'Pasted image chip should be removable');
  field.value = '看看这张图';
  field.dispatchEvent(new Event('input'));
  const pasteCreateCount = count('/sessions');
  const pasteMessageCount = count('/messages');
  enter(false);
  await until(() => count('/sessions') === pasteCreateCount + 1
    && count('/messages') === pasteMessageCount + 1, 'Pasted image message submission failed');
  const pasteMessage = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
  assert(pasteMessage.attachments.length === 1
    && pasteMessage.attachments[0].name === chipNames[1]
    && pasteMessage.attachments[0].mimeType === 'image/png'
    && pasteMessage.attachments[0].data === pixelPng,
    'Pasted image payload should include base64 PNG attachment');
  assert(byId('files').children.length === 0, 'Sent pasted attachment should clear chips');

  const dropEnter = drag('dragenter', {types:['Files'], files:[pngFile('dropped.png')], target:field});
  assert(dropEnter.event.defaultPrevented && dropShown(), 'Vision file dragenter should show drop state');
  const dropOver = drag('dragover', {types:['Files'], files:[pngFile('dropped.png')], target:field});
  assert(dropOver.event.defaultPrevented && dropOver.dataTransfer.dropEffect === 'copy' && dropShown(),
    'Vision file dragover should allow drop');
  drag('dragleave', {types:['Files'], target:form, relatedTarget:document.body});
  assert(!dropShown(), 'Vision dragleave should clear drop state');
  drag('dragenter', {types:['Files'], files:[pngFile('dropped.png')], target:field});
  const visionDrop = drag('drop', {types:['Files'], files:[pngFile('dropped.png')], target:field});
  assert(visionDrop.event.defaultPrevented && !dropShown() && byId('files').children.length === 1
    && byId('files').children[0].textContent === 'dropped.png', 'Dropped PNG should attach as a chip');
  field.value = '拖入图片';
  field.dispatchEvent(new Event('input'));
  const dropCreateCount = count('/sessions');
  const dropMessageCount = count('/messages');
  enter(false);
  assert(field.readOnly, 'Submission should make composer read-only while busy');
  const busyOver = drag('dragover', {types:['Files'], files:[pngFile('ignored.png')], target:field});
  assert(busyOver.event.defaultPrevented && !dropShown(), 'Busy composer should hide drop state');
  const busyDrop = drag('drop', {types:['Files'], files:[pngFile('ignored.png')], target:field});
  assert(busyDrop.event.defaultPrevented && !dropShown() && byId('files').children.length === 1
    && byId('files').children[0].textContent === 'dropped.png', 'Busy composer should ignore drops');
  await until(() => count('/sessions') === dropCreateCount
    && count('/messages') === dropMessageCount + 1, 'Dropped image message submission failed');
  const dropMessage = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
  assert(dropMessage.attachments.length === 1
    && dropMessage.attachments[0].name === 'dropped.png'
    && dropMessage.attachments[0].mimeType === 'image/png'
    && dropMessage.attachments[0].data === pixelPng,
    'Dropped image payload should include base64 PNG attachment');
  assert(byId('files').children.length === 0 && !dropShown(),
    'Sent dropped attachment should clear chips and drop state');
  await until(() => !byId('new').disabled, 'Controls should be idle before resetting the session list');
  byId('new').click();
  await tick();
  byId('agents').value = 'demo';
  byId('agents').dispatchEvent(new Event('change'));
  await tick();
  assert(!byId('upload').accept.includes('.png'), 'Switching back to non-vision model should hide image support');

  if (mobile) byId('show-nav').click();
  const sidebarSection = document.querySelector('aside section');
  const sessionsList = byId('sessions');
  const filterField = byId('filter').previousElementSibling;
  const more = byId('more');
  assert(getComputedStyle(sidebarSection).overflowY === 'hidden', 'Sidebar list area should not scroll');
  assert(['auto','scroll'].includes(getComputedStyle(sessionsList).overflowY), 'Session list should be the scroll container');
  assert(filterField.parentElement === sidebarSection && more.parentElement === sidebarSection
    && !sessionsList.contains(more), 'Filter and load-more should sit outside the scrolling list');
  await tick(300);
  await until(() => !sessionsList.hasAttribute('aria-busy'), 'Session list should settle before the overflow check');
  const extraRows = [];
  for (let i = 0; i < 50; i++) {
    const row = document.createElement('button');
    row.type = 'button';
    row.textContent = 'Session ' + i;
    sessionsList.append(row);
    extraRows.push(row);
  }
  const moreWasHidden = more.hidden;
  more.hidden = false;
  await tick();
  const filterTop = filterField.getBoundingClientRect().top;
  const moreTop = more.getBoundingClientRect().top;
  assert(sessionsList.scrollHeight > sessionsList.clientHeight, 'Session list should overflow');
  sessionsList.scrollTop = 120;
  sessionsList.dispatchEvent(new Event('scroll'));
  await tick();
  assert(sessionsList.scrollTop > 0, 'Session list should scroll independently');
  assert(Math.abs(filterField.getBoundingClientRect().top - filterTop) < 1,
    'Filter selector should remain fixed while sessions scroll');
  assert(Math.abs(more.getBoundingClientRect().top - moreTop) < 1,
    'Load-more button should remain fixed below the scrollable list');
  extraRows.forEach(row => row.remove());
  more.hidden = moreWasHidden;

  if (mobile) {
    byId('hide-nav').click();
    await tick(320);
  }
  const copiedTexts = [];
  const clipboardStub = {writeText: async text => { copiedTexts.push(text); }};
  try {
    Object.defineProperty(navigator, 'clipboard', {configurable:true, value:clipboardStub});
  } catch {
    Object.defineProperty(Navigator.prototype, 'clipboard', {configurable:true, get:() => clipboardStub});
  }
  const editCreateBefore = count('/sessions');
  const editMessageBefore = count('/messages');
  field.value = '编辑测试';
  field.dispatchEvent(new Event('input'));
  enter(false);
  await until(() => count('/sessions') === editCreateBefore + 1
    && count('/messages') === editMessageBefore + 1, 'Edit test session setup failed');
  await until(() => !field.readOnly && connection, 'Edit test controls should become idle');
  const editTargetAttachments = [
    {name:'pixel.png', mimeType:'image/png', data:pixelPng},
    {name:'note.txt', mimeType:'text/plain', data:'aGVsbG8='}
  ];
  connection.emit(1, 'user', {
    text:'帮我总结', skill:'demo-guide', attachments:editTargetAttachments, model:'offline'
  }, 'edit-old-turn');
  connection.emit(2, 'delta', {text:'旧回答'}, 'edit-old-turn');
  connection.emit(3, 'final', {text:'旧回答'}, 'edit-old-turn');
  connection.emit(4, 'done', {text:'旧回答'}, 'edit-old-turn');
  connection.emit(5, 'user', {text:'第二问', skill:'', attachments:[], model:'offline'}, 'second-turn');
  connection.emit(6, 'delta', {text:'第二答'}, 'second-turn');
  connection.emit(7, 'final', {text:'第二答'}, 'second-turn');
  connection.emit(8, 'done', {text:'第二答'}, 'second-turn');
  await until(() => document.querySelectorAll('#sak-messages article').length === 2
    && document.querySelectorAll('#sak-messages article .user-actions .msg-action:not([disabled])').length === 4,
    'User message actions were not rendered');
  const firstUserActions = document.querySelector('article .user-actions');
  const firstUserButtons = firstUserActions.querySelectorAll('.msg-action');
  assert(firstUserButtons.length === 2
    && firstUserButtons[0].querySelector('svg[aria-hidden="true"]')
    && firstUserButtons[1].querySelector('svg[aria-hidden="true"]')
    && /^(复制|Copy)$/.test(firstUserButtons[0].getAttribute('aria-label'))
    && /^(编辑消息|Edit message)$/.test(firstUserButtons[1].getAttribute('aria-label')),
    'User message copy and edit actions missing or unlabeled');
  firstUserButtons[0].click();
  await until(() => copiedTexts.length === 1, 'User message copy button should copy the message');
  assert(copiedTexts[0] === '帮我总结', 'User copy should copy the message text');

  connection.emit(10, 'user', {text:'运行中', skill:'', attachments:[], model:'offline'}, 'running-turn');
  assert(document.querySelectorAll('.user-actions .msg-action:disabled').length >= 3,
    'User edit actions should be disabled while a turn is running');
  const draftBeforeRunningEdit = field.value;
  const runningArticle = document.querySelector('article:last-child');
  runningArticle.querySelectorAll('.user-actions .msg-action')[1].click();
  assert(byId('edit-banner').hidden && field.value === draftBeforeRunningEdit,
    'Edit action should be ignored while running');
  connection.emit(11, 'delta', {text:'运行完成'}, 'running-turn');
  connection.emit(12, 'final', {text:'运行完成'}, 'running-turn');
  connection.emit(13, 'done', {text:'运行完成'}, 'running-turn');
  await until(() => !document.querySelector('.user-actions .msg-action:disabled'),
    'User edit actions should re-enable after the run finishes');

  field.value = '草稿内容';
  field.dispatchEvent(new Event('input'));
  const draftDrop = drag('drop', {
    types:['Files'], files:[new File(['draft'], 'draft.txt', {type:'text/plain'})], target:field
  });
  assert(draftDrop.event.defaultPrevented && byId('files').children.length === 1,
    'Draft attachment should be added before editing');
  const secondArticleEdit = document.querySelectorAll('#sak-messages article')[1]
    .querySelectorAll('.user-actions .msg-action')[1];
  secondArticleEdit.click();
  assert(!byId('edit-banner').hidden && field.value === '第二问',
    'Editing a message should restore it into the composer and show the banner');
  assert(/正在编辑消息|Editing message/.test(byId('edit-banner').textContent)
    && /取消编辑|Cancel edit/.test(byId('edit-cancel').textContent),
    'Edit banner labels missing');
  const firstArticleEdit = document.querySelector('article .user-actions .msg-action:last-child');
  firstArticleEdit.click();
  assert(field.value === '/demo-guide 帮我总结',
    'Editing another message should overwrite the composer with its content');
  assert(byId('files').children.length === 2
    && byId('files').children[0].textContent === 'pixel.png'
    && byId('files').children[0].querySelector('img.file-thumb')
    && byId('files').children[1].textContent === 'note.txt',
    'Editing should restore image and file attachments with a thumbnail');
  assert(byId('edit-banner').hidden === false && !byId('sak-send').disabled,
    'Edit mode should keep the banner visible and send enabled');
  byId('edit-cancel').click();
  assert(byId('edit-banner').hidden && field.value === '草稿内容'
    && byId('files').children.length === 1 && byId('files').children[0].textContent === 'draft.txt',
    'Cancelling edit should restore the captured composer draft');

  firstArticleEdit.click();
  const editRequests = () => requests.filter(([url, method]) => method === 'POST' && url.endsWith('/edit'));
  const previousEditCount = editRequests().length;
  const editCreateCount = count('/sessions');
  const editMessagesCount = count('/messages');
  enter(false);
  await until(() => editRequests().length === previousEditCount + 1,
    'Edit submit should POST to the edit endpoint');
  await until(() => document.querySelectorAll('#sak-messages article').length === 1
    && document.querySelector('#sak-messages article .prose')?.textContent === 'Edited reply',
    'Edit replay should replace all turns with the edited result');
  const firstEditPayload = JSON.parse(editRequests().pop()[2]);
  assert(firstEditPayload.turnId === 'edit-old-turn'
    && firstEditPayload.message === '帮我总结' && firstEditPayload.skill === 'demo-guide'
    && firstEditPayload.model === 'offline' && firstEditPayload.mode === 'queue'
    && firstEditPayload.attachments.length === 2
    && firstEditPayload.attachments[0].name === 'pixel.png'
    && firstEditPayload.attachments[0].mimeType === 'image/png'
    && firstEditPayload.attachments[0].data === pixelPng
    && firstEditPayload.attachments[1].name === 'note.txt'
    && firstEditPayload.attachments[1].mimeType === 'text/plain'
    && firstEditPayload.attachments[1].data === 'aGVsbG8='
    && /^[A-Za-z0-9_-]{8,}$/.test(firstEditPayload.clientMessageId),
    'Edit payload should preserve target, skill, model, attachments and a fresh client id');
  assert(count('/sessions') === editCreateCount && count('/messages') === editMessagesCount,
    'Editing must not create a new session or post a new message');
  assert(byId('edit-banner').hidden && field.value === '' && byId('files').children.length === 0,
    'Successful edit should clear edit mode, input and files');
  const editedArticle = document.querySelector('#sak-messages article');
  assert(editedArticle.querySelector('.user-skill')?.textContent === '/demo-guide'
    && editedArticle.querySelector('.user-text')?.textContent === '帮我总结'
    && editedArticle.querySelectorAll('.user-attachments img').length === 1,
    'Edited replay should preserve the skill tag, text and image attachment');
  editedArticle.querySelector('.user-actions .msg-action').click();
  await until(() => copiedTexts.length === 2, 'Edited user copy button should work');
  assert(copiedTexts[1] === '帮我总结', 'Edited user copy should copy the edited text');

  editedArticle.querySelectorAll('.user-actions .msg-action')[1].click();
  assert(field.value === '/demo-guide 帮我总结', 'Edited turn should restore skill and text');
  assert(byId('files').children.length === 2,
    'Editing should restore attachments before the skill-only edit');
  while (byId('files').children.length) byId('files').children[0].click();
  field.value = '/demo-guide';
  field.dispatchEvent(new Event('input'));
  byId('sak-send').click();
  await until(() => editRequests().length === previousEditCount + 2,
    'Skill-only edit should POST to the edit endpoint');
  await until(() => document.querySelector('#sak-messages article .user-text') === null
    && document.querySelector('#sak-messages article .user-skill')?.textContent === '/demo-guide',
    'Skill-only edit replay should render only the skill tag');
  const secondEditPayload = JSON.parse(editRequests().pop()[2]);
  assert(secondEditPayload.turnId === 'edited-turn'
    && secondEditPayload.message === '' && secondEditPayload.skill === 'demo-guide'
    && secondEditPayload.attachments.length === 0
    && secondEditPayload.clientMessageId !== firstEditPayload.clientMessageId,
    'Skill-only edit payload should preserve the skill and use a fresh client id');
  document.querySelector('#sak-messages article .user-actions .msg-action').click();
  await until(() => copiedTexts.length === 3, 'Skill-only copy button should work');
  assert(copiedTexts[2] === '/demo-guide', 'Skill-only copy should copy the slash skill');

  const skillOnlyArticle = document.querySelector('#sak-messages article');
  skillOnlyArticle.querySelectorAll('.user-actions .msg-action')[1].click();
  field.value = 'reject-edit';
  field.dispatchEvent(new Event('input'));
  enter(false);
  await until(() => editRequests().length === previousEditCount + 3
    && byId('status').classList.contains('error') && !field.readOnly,
    'Failed edit should surface an error');
  assert(!byId('edit-banner').hidden && field.value === 'reject-edit'
    && byId('files').children.length === 0,
    'Failed edit should keep the composer content for retry');
  byId('edit-cancel').click();
  assert(byId('edit-banner').hidden && field.value === '',
    'Cancelling a failed edit should restore the prior draft');

  document.querySelector('#sak-messages article .user-actions .msg-action:last-child').click();
  assert(!byId('edit-banner').hidden && field.value === '/demo-guide',
    'Edit should open again before switching sessions');
  byId('new').click();
  assert(byId('edit-banner').hidden && field.value === '' && byId('files').children.length === 0,
    'Switching sessions should clear edit mode without restoring the old draft');

  const modeCreateCount = count('/sessions');
  const modeMessageCount = count('/messages');
  field.value = '模式测试';
  field.dispatchEvent(new Event('input'));
  enter(false);
  await until(() => count('/sessions') === modeCreateCount + 1
    && count('/messages') === modeMessageCount + 1, 'Mode test session setup failed');
  await until(() => !field.readOnly && connection && !byId('new').disabled,
    'Mode test controls should become idle');
  connection.emit(200, 'user', {text:'运行中', skill:'', attachments:[], model:'offline'}, 'mode-run');
  assert(byId('mode').hidden && byId('mode').previousElementSibling.hidden,
    'Mode selector should hide while running with an empty composer');
  field.value = '第一条';
  field.dispatchEvent(new Event('input'));
  assert(!byId('mode').hidden && !byId('mode').previousElementSibling.hidden,
    'Typing while running should show the mode selector');
  field.value = '';
  field.dispatchEvent(new Event('input'));
  assert(byId('mode').hidden && byId('mode').value === 'queue',
    'Clearing the composer while running should hide and reset mode');
  field.value = '插话内容';
  field.dispatchEvent(new Event('input'));
  const modeField = byId('mode').previousElementSibling;
  const modeTrigger = modeField.querySelector('.sak-select-trigger');
  const modeList = modeField.querySelector('.sak-select-list');
  modeTrigger.click();
  assert(!modeList.hidden && modeTrigger.getAttribute('aria-expanded') === 'true',
    'Mode select should open while running');
  connection.emit(201, 'delta', {text:'流式内容'}, 'mode-run');
  connection.emit(202, 'tool', {id:'stream-tool', name:'stream', status:'running'}, 'mode-run');
  const modeScroller = byId('sak-messages');
  modeScroller.scrollTop = 0;
  modeScroller.dispatchEvent(new Event('scroll'));
  assert(!modeList.hidden && modeTrigger.getAttribute('aria-expanded') === 'true',
    'Streaming message scroll should not close an open custom select');
  window.dispatchEvent(new Event('resize'));
  assert(!modeList.hidden, 'Resize should reposition rather than collapse an open custom select');
  modeList.querySelector('.sak-select-option[data-value="steer"]').click();
  assert(byId('mode').value === 'steer' && modeList.hidden
    && modeTrigger.getAttribute('aria-expanded') === 'false',
    'Selecting steer should update mode and close the list');
  const beforeSteerMessage = count('/messages');
  enter(false);
  await until(() => count('/messages') === beforeSteerMessage + 1,
    'Steer message submission failed');
  const steerMessageBody = JSON.parse(requests.filter(([url]) => url.endsWith('/messages')).pop()[2]);
  assert(steerMessageBody.message === '插话内容' && steerMessageBody.mode === 'steer'
    && count('/sessions') === modeCreateCount + 1,
    'Steer selection should be sent in the message payload');
  await until(() => field.value === '' && byId('mode').hidden && !field.readOnly,
    'Submitting should clear the composer and hide mode while running with empty input');
  connection.emit(203, 'final', {text:'完成'}, 'mode-run');
  connection.emit(204, 'done', {text:'完成'}, 'mode-run');
  await until(() => !byId('new').disabled && !byId('sak-send').classList.contains('stop'),
    'Mode test run should finish');

  const queuePanel = byId('queue-panel');
  const queueToggle = byId('queue-toggle');
  const queueList = byId('queue-list');
  const queueItems = () => Array.from(queueList.querySelectorAll('.queue-item'));
  const deleteRequests = () => requests.filter(([url, method]) =>
    method === 'DELETE' && url.includes('/queued/'));
  connection.emit(210, 'queued', {
    text:'第二条', skill:'demo-guide', mode:'queue', model:'offline', reasoningLevel:'low',
    attachments:editTargetAttachments
  }, 'q-turn-1');
  connection.emit(211, 'queued', {
    text:'插话条目', skill:'', mode:'steer', model:'offline', reasoningLevel:'low', attachments:[]
  }, 'q-turn-2');
  assert(!queuePanel.hidden && queueToggle.getAttribute('aria-expanded') === 'true'
    && !queueList.hidden && queueItems().length === 2,
    'Queue panel should show pending items expanded by default');
  assert(byId('queue-count').textContent === '(2)'
    && queueItems()[0].dataset.turnId === 'q-turn-1'
    && queueItems()[1].dataset.turnId === 'q-turn-2'
    && queueItems()[0].querySelector('.queue-order')?.textContent === '1'
    && queueItems()[1].querySelector('.queue-order')?.textContent === '2',
    'Queue panel should preserve item order and count');
  assert(/^(排队|Queue)$/.test(queueItems()[0].querySelector('.queue-mode')?.textContent || '')
    && /^(插话|Steer)$/.test(queueItems()[1].querySelector('.queue-mode')?.textContent || '')
    && queueItems()[0].querySelector('.user-skill')?.textContent === '/demo-guide'
    && queueItems()[0].querySelector('.queue-text')?.textContent === '第二条'
    && queueItems()[1].querySelector('.queue-text')?.textContent === '插话条目',
    'Queue items should display mode, skill and text metadata');
  assert(queueItems()[0].querySelector('img.queue-attachment-image')?.getAttribute('src')
      ?.startsWith('data:image/png;base64,')
    && queueItems()[0].textContent.includes('note.txt'),
    'Queue items should display image and file attachment previews');
  assert(getComputedStyle(queueList).overflowY === 'auto'
    && getComputedStyle(queueList).maxHeight !== 'none',
    'Queue body should be height-limited and internally scrollable');
  const queueChevron = queueToggle.querySelector('.panel-chevron svg');
  const queueToggleRect = queueToggle.getBoundingClientRect();
  const queuePanelRect = queuePanel.getBoundingClientRect();
  assert(queueToggle.classList.contains('panel-toggle')
    && getComputedStyle(queueToggle).display === 'flex'
    && queueToggleRect.width >= queuePanelRect.width - 4,
    'Queue toggle should use shared panel-toggle styling and full width');
  const expandedChevronTransform = getComputedStyle(queueChevron).transform;
  queueToggle.click();
  assert(queueToggle.getAttribute('aria-expanded') === 'false' && queueList.hidden
    && !queuePanel.hidden, 'Queue panel should collapse to its header');
  await tick(220);
  const collapsedChevronTransform = getComputedStyle(queueChevron).transform;
  assert(collapsedChevronTransform !== 'none'
    && collapsedChevronTransform !== expandedChevronTransform,
    'Queue chevron should rotate when collapsed');
  queueToggle.click();
  assert(queueToggle.getAttribute('aria-expanded') === 'true' && !queueList.hidden,
    'Queue panel should expand again');

  const deletesBeforeFirst = deleteRequests().length;
  queueList.querySelector('.queue-item[data-turn-id="q-turn-1"] .queue-action[data-action="remove"]').click();
  await until(() => deleteRequests().length === deletesBeforeFirst + 1
    && deleteRequests().at(-1)[0].endsWith('/sessions/' + sessionState.id + '/queued/q-turn-1')
    && queueItems().length === 1 && !byId('new').disabled,
    'Removing a queued item should call DELETE and update the panel');
  assert(queueItems()[0].dataset.turnId === 'q-turn-2'
    && queueItems()[0].querySelector('.queue-order')?.textContent === '1',
    'Queue order should renumber after removal');

  connection.emit(1100, 'queued', {
    text:'请润色', skill:'demo-guide', mode:'queue', model:'offline', reasoningLevel:'low',
    attachments:editTargetAttachments
  }, 'q-turn-3');
  assert(queueItems().length === 2, 'Newly queued items should append to the panel');
  const deletesBeforeEditQueued = deleteRequests().length;
  queueList.querySelector('.queue-item[data-turn-id="q-turn-3"] .queue-action[data-action="edit"]').click();
  await until(() => deleteRequests().length === deletesBeforeEditQueued + 1
    && field.value === '/demo-guide 请润色' && queueItems().length === 1 && !byId('new').disabled,
    'Re-editing a queued item should remove it and restore the composer');
  assert(byId('files').children.length === 2
    && byId('files').children[0].textContent === 'pixel.png'
    && byId('files').children[0].querySelector('img.file-thumb')
    && byId('files').children[1].textContent === 'note.txt'
    && byId('edit-banner').hidden,
    'Queue re-edit should restore attachments as normal draft composition');
  const deletesBeforeLastRemove = deleteRequests().length;
  queueList.querySelector('.queue-item[data-turn-id="q-turn-2"] .queue-action[data-action="remove"]').click();
  await until(() => deleteRequests().length === deletesBeforeLastRemove + 1
    && queuePanel.hidden && queueItems().length === 0 && !byId('new').disabled,
    'Removing the last queued item should hide the queue panel');
  assert(field.value === '/demo-guide 请润色', 'Removing a queued item should not alter the composer draft');
  field.value = '';
  field.dispatchEvent(new Event('input'));

  connection.emit(1101, 'queued', {text:'将被插话', skill:'', mode:'steer', attachments:[]}, 'q-turn-4');
  connection.emit(1102, 'queued', {text:'将取消', skill:'', mode:'queue', attachments:[]}, 'q-turn-5');
  assert(queueItems().length === 2, 'Queue replay should add pending items');
  connection.emit(1103, 'steered', {text:'将被插话', parentId:'mode-run'}, 'q-turn-4');
  assert(queueItems().length === 1 && queueItems()[0].dataset.turnId === 'q-turn-5',
    'Steered queued items should leave the queue panel');
  connection.emit(1104, 'cancelled', {text:''}, 'q-turn-5');
  assert(queuePanel.hidden && queueItems().length === 0,
    'Cancelled queued items should clear the queue panel');
  connection.emit(1105, 'queued', {text:'开始运行', skill:'', mode:'queue', attachments:[]}, 'q-turn-6');
  connection.emit(1106, 'user', {text:'开始运行', skill:'', attachments:[], model:'offline'}, 'q-turn-6');
  assert(queuePanel.hidden, 'User events should remove the queued item when it starts running');
  connection.emit(1107, 'done', {text:'完成'}, 'q-turn-6');
  await until(() => !byId('new').disabled && !byId('sak-send').classList.contains('stop'),
    'Queued user turn should finish cleanly');

  connection.emit(1108, 'queued', {text:'冲突项', skill:'', mode:'queue', attachments:[]}, 'reject-queued');
  assert(!queuePanel.hidden && queueItems().length === 1, 'Conflict queue item should render');
  queueList.querySelector('.queue-item[data-turn-id="reject-queued"] .queue-action[data-action="remove"]').click();
  await until(() => queuePanel.hidden && byId('status').classList.contains('error')
    && !byId('new').disabled,
    '409 queue removal should be handled gracefully');
  assert(!field.readOnly, 'Failed queue removal should release busy state');

  connection.emit(1109, 'queued', {text:'切会话', skill:'', mode:'queue', attachments:[]}, 'q-turn-7');
  assert(!queuePanel.hidden && queueItems().length === 1, 'Queue item should render before session switch');
  byId('new').click();
  assert(queuePanel.hidden && queueItems().length === 0,
    'Switching sessions should reset the queue panel');

  const multiCreateCount = count('/sessions');
  const multiMessageCount = count('/messages');
  field.value = '多问题测试';
  field.dispatchEvent(new Event('input'));
  enter(false);
  await until(() => count('/sessions') === multiCreateCount + 1
    && count('/messages') === multiMessageCount + 1, 'Multi-question session setup failed');
  await until(() => !field.readOnly && connection && !byId('new').disabled,
    'Multi-question controls should become idle');
  connection.emit(1, 'user', {text:'多问题测试', skill:'', attachments:[], model:'offline'}, 'multi-q-turn');
  connection.emit(2, 'question', {
    interactionId:'multi-q',
    questions:[
      {
        header:'Framework', question:'Choose frontend stack?', multiple:false, custom:true,
        options:[
          {label:'Vue', description:'Progressive framework'},
          {label:'React', description:'Component library'}
        ]
      },
      {
        header:'Features', question:'Which extras?', multiple:true, custom:true,
        options:[
          {label:'Auth', description:'Login support'},
          {label:'Billing', description:'Payments'},
          {label:'Search'}
        ]
      },
      {
        header:'Notes', question:'Anything else?', multiple:false, custom:true, options:[]
      }
    ]
  }, 'multi-q-turn');
  const multiPanel = byId('interaction');
  const multiBody = byId('interaction-body');
  const multiNav = multiBody.querySelector('.question-nav');
  const multiPage = multiBody.querySelector('.question-page');
  const multiNavButtons = multiNav.querySelectorAll('.question-nav-btn');
  const multiPrev = multiNavButtons[0];
  const multiNext = multiNavButtons[1];
  assert(multiPrev.getAttribute('aria-label') && multiNext.getAttribute('aria-label'),
    'Question pagination buttons should have accessible labels');
  const multiSubmit = multiBody.querySelector('.question-submit');
  const multiCustom = multiBody.querySelector('.question-custom input');
  const multiOptions = () => Array.from(multiBody.querySelectorAll('.question-option'));
  assert(!multiPanel.hidden && !multiNav.hidden && multiPage.textContent === '1 / 3'
    && multiPrev.disabled && !multiNext.disabled && multiSubmit.disabled,
    'Multi-question flow should start on page 1 with bounded paging and disabled submit');
  assert(multiBody.querySelector('.question-header')?.textContent === 'Framework'
    && multiBody.querySelector('.question-text')?.textContent === 'Choose frontend stack?'
    && multiOptions().length === 2
    && multiOptions()[0].textContent.includes('Vue')
    && multiOptions()[0].textContent.includes('Progressive framework')
    && multiOptions()[1].textContent.includes('React')
    && multiOptions()[1].textContent.includes('Component library'),
    'Question page should render header, text, and option labels with descriptions');
  multiOptions()[1].click();
  assert(multiOptions()[1].getAttribute('aria-pressed') === 'true'
    && multiOptions()[0].getAttribute('aria-pressed') === 'false',
    'Single-select question should replace the selected option');
  multiCustom.value = 'Svelte';
  multiCustom.dispatchEvent(new Event('input'));
  assert(multiOptions()[1].getAttribute('aria-pressed') === 'false'
    && multiOptions()[0].getAttribute('aria-pressed') === 'false'
    && multiSubmit.disabled,
    'Typing a custom answer should clear selected options and keep submit disabled until all pages answer');
  multiOptions()[0].click();
  assert(multiCustom.value === '' && multiOptions()[0].getAttribute('aria-pressed') === 'true',
    'Selecting an option should clear the custom answer');
  multiNext.click();
  assert(multiPage.textContent === '2 / 3' && !multiPrev.disabled && !multiNext.disabled
    && multiBody.querySelector('.question-header')?.textContent === 'Features'
    && multiOptions().length === 3,
    'Next should navigate to the second question');
  multiOptions()[0].click();
  multiOptions()[1].click();
  assert(multiOptions()[0].getAttribute('aria-pressed') === 'true'
    && multiOptions()[1].getAttribute('aria-pressed') === 'true'
    && multiOptions()[2].getAttribute('aria-pressed') === 'false',
    'Multiple-select question should allow multiple selected options');
  multiOptions()[0].click();
  assert(multiOptions()[0].getAttribute('aria-pressed') === 'false'
    && multiOptions()[1].getAttribute('aria-pressed') === 'true',
    'Clicking a selected option should toggle it off');
  multiOptions()[0].click();
  multiCustom.value = 'Custom extras';
  multiCustom.dispatchEvent(new Event('input'));
  assert(multiOptions().every(option => option.getAttribute('aria-pressed') === 'false'),
    'Typing custom text should clear all multiple selections');
  multiOptions()[0].click();
  multiOptions()[1].click();
  assert(multiCustom.value === '', 'Selecting options should clear the custom text again');
  multiPrev.click();
  assert(multiPage.textContent === '1 / 3'
    && multiOptions()[0].getAttribute('aria-pressed') === 'true',
    'Previous should preserve the first question selection');
  multiNext.click();
  multiNext.click();
  assert(multiPage.textContent === '3 / 3' && multiNext.disabled && !multiPrev.disabled
    && multiBody.querySelector('.question-header')?.textContent === 'Notes'
    && multiBody.querySelector('.question-options').hidden
    && multiSubmit.disabled,
    'Last question should disable next and keep submit disabled until answered');
  multiCustom.value = '  Please be quick  ';
  multiCustom.dispatchEvent(new Event('input'));
  assert(!multiSubmit.disabled, 'Submit should enable once every question has an answer');
  const multiAnswersBefore = count('/answers');
  multiSubmit.click();
  await until(() => count('/answers') === multiAnswersBefore + 1,
    'Multi-question submit should POST answers');
  const multiAnswerBody = JSON.parse(requests.filter(([url]) => url.endsWith('/answers')).pop()[2]);
  assert(multiAnswerBody.interactionId === 'multi-q'
    && JSON.stringify(multiAnswerBody.answers)
      === JSON.stringify(['Vue', 'Auth, Billing', 'Please be quick']),
    'Multi-question submit should send answers in question order');
  assert(multiSubmit.disabled, 'Submit should disable while submitting');
  multiSubmit.click();
  await tick();
  assert(count('/answers') === multiAnswersBefore + 1,
    'Repeated question submit clicks should be ignored');
  connection.emit(3, 'answered', {interactionId:'multi-q'}, 'multi-q-turn');
  assert(multiPanel.hidden, 'Answered event should hide the question panel');
  connection.emit(4, 'final', {text:'全部完成'}, 'multi-q-turn');
  connection.emit(5, 'done', {text:'全部完成'}, 'multi-q-turn');
  await until(() => !byId('new').disabled && !byId('sak-send').classList.contains('stop'),
    'Multi-question turn should finish cleanly');
  assert(!document.body.dataset.error, 'Console errors');
  document.body.dataset.test = 'passed';
})().catch(failure);
