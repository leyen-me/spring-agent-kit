const byId = id => document.getElementById(id);
const failure = error => document.body.dataset.error = String(error);
window.onerror = failure;
window.onunhandledrejection = event => failure(event.reason);
console.error = failure;
const requests = [];
let sessionListCalls = 0;
const sessionState = {
  id:'00000000-0000-0000-0000-000000000001', title:'Example', agentId:'demo', status:'idle',
  model:'offline', reasoningLevel:'high', updatedAt:'2026-01-01T00:00:00Z'
};
const inactiveState = {
  id:'00000000-0000-0000-0000-000000000003', title:'Inactive chat', agentId:'demo', status:'idle',
  model:'offline', reasoningLevel:'low', updatedAt:'2025-12-31T00:00:00Z', pinned:false, archived:false
};
const sessionStates = [sessionState, inactiveState];
const replayBySession = new Map();
const sessionFor = url => {
  const match = url.match(/\/sessions\/([^/?#]+)/);
  return match ? sessionStates.find(item => item.id === decodeURIComponent(match[1])) : null;
};
const assert = (value, message) => { if (!value) throw new Error(message); };
const bodyOf = body => body ? JSON.parse(body) : {};
window.fetch = async (url, {method = 'GET', headers, body}) => {
  requests.push([url, method, body]);
  if (method !== 'GET') assert(headers['X-CSRF'] === 'fixture', 'Missing CSRF');
  const input = bodyOf(body);
  if (url.endsWith('/agents')) return Response.json([
    {
      id:'demo', name:'Demo', models:['offline'], defaultModel:'offline',
      modelMetadata:{
        offline:{id:'offline', reasoningLevels:['none','low','high'], contextLength:256000, outputLength:32000, vision:false}
      },
      skills:[{name:'demo-guide', description:'Demo 使用指南'}]
    },
    {
      id:'default-only', name:'Default only', models:[], defaultModel:'fallback',
      modelMetadata:{
        fallback:{id:'fallback', reasoningLevels:['none','low'], contextLength:128000, outputLength:32000, vision:false},
        offline:{id:'offline', reasoningLevels:['none','low','high'], contextLength:256000, outputLength:32000, vision:false}
      }
    },
    {
      id:'vision', name:'Vision', models:['vision'], defaultModel:'vision',
      modelMetadata:{
        vision:{id:'vision', reasoningLevels:['none'], contextLength:128000, outputLength:32000, vision:true}
      },
      skills:[]
    }
  ]);
  if (url.endsWith('/preferences')) return Response.json({reasoningLevel:'high'});
  if (url.includes('/sessions?')) {
    const query = new URL(url, location.href).searchParams.get('q') || '';
    if (query) return Response.json([]);
    sessionListCalls++;
    return Response.json(sessionListCalls === 1 ? [] : sessionStates.map(item => ({...item})));
  }
  if (url.endsWith('/sessions') && method === 'POST') {
    replayBySession.clear();
    Object.assign(sessionState, {
      title:input.title || sessionState.title,
      agentId:input.agentId || sessionState.agentId,
      model:input.model || 'offline',
      reasoningLevel:input.reasoningLevel || 'none'
    });
    return Response.json({...sessionState});
  }
  if (url.includes('/sessions/') && method === 'PATCH') {
    const target = sessionFor(url) || sessionState;
    Object.assign(target, input);
    return Response.json({...target});
  }
  if (url.includes('/sessions/') && url.includes('/queued/') && method === 'DELETE') {
    const match = url.match(/\/sessions\/([^/?#]+)\/queued\/([^/?#]+)/);
    const target = sessionFor(url);
    assert(match && target, 'Unknown queued session');
    const turnId = decodeURIComponent(match[2]);
    if (turnId === 'reject-queued') return Response.json({error:'conflict'}, {status:409});
    const event = {id:++serverEventId, type:'cancelled', turnId, data:{text:''}};
    const replay = replayBySession.get(target.id) || [];
    replay.push(event);
    replayBySession.set(target.id, replay);
    if (connection) connection.emit(event.id, event.type, event.data, event.turnId);
    return Response.json({accepted:true});
  }
  if (url.includes('/sessions/') && url.endsWith('/edit') && method === 'POST') {
    const target = sessionFor(url);
    assert(target, 'Unknown edit session');
    assert(input.turnId && input.message !== undefined, 'Edit payload missing target or message');
    if (input.message === 'reject-edit') return Response.json({error:'conflict'}, {status:409});
    if (input.model) target.model = input.model;
    if (input.reasoningLevel) target.reasoningLevel = input.reasoningLevel;
    const turnId = 'edited-turn';
    const reply = 'Edited reply';
    replayBySession.set(target.id, [
      {id:1, type:'user', turnId, data:{
        text:input.message || '', attachments:input.attachments || [],
        skill:input.skill || '', model:input.model || target.model
      }},
      {id:2, type:'delta', turnId, data:{text:reply}},
      {id:3, type:'final', turnId, data:{text:reply}},
      {id:4, type:'done', turnId, data:{text:reply}}
    ]);
    return Response.json({turnId});
  }
  if (url.includes('/sessions/') && url.endsWith('/export') && method === 'GET') {
    const target = sessionFor(url);
    assert(target, 'Unknown export session');
    return Response.json({session:{...target}, exportedAt:'2026-01-01T00:00:00Z'});
  }
  if (url.includes('/sessions/') && !url.endsWith('/events') && !url.includes('/messages')
      && !url.includes('/answers') && !url.includes('/fork') && method === 'GET') {
    return Response.json({...(sessionFor(url) || sessionState)});
  }
  if (url.endsWith('/messages')) return Response.json({turnId:'turn'});
  if (url.endsWith('/answers')) return Response.json({accepted:true});
  if (url.endsWith('/cancel')) return Response.json({accepted:true});
  if (url.endsWith('/fork')) return Response.json({...sessionState, id:'00000000-0000-0000-0000-000000000002'});
  throw new Error('Unexpected endpoint ' + url);
};
let connection;
let serverEventId = 1000;
window.EventSource = class {
  constructor(url) {
    assert(url.endsWith('/events'), 'Expected session stream');
    assert(!connection, 'Duplicate subscription');
    connection = this;
    const match = url.match(/\/sessions\/([^/?#]+)\/events/);
    const id = match ? decodeURIComponent(match[1]) : '';
    const replay = replayBySession.get(id);
    if (replay) {
      replayBySession.delete(id);
      setTimeout(() => {
        if (connection !== this) return;
        for (const event of replay) this.emit(event.id, event.type, event.data, event.turnId);
      }, 0);
    }
  }
  close() { if (connection === this) connection = null; }
  emit(id, type, data, turnId = 'turn') {
    this.onmessage({data:JSON.stringify({id, type, turnId, data})});
  }
};
