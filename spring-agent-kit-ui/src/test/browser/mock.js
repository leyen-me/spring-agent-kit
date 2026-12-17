const byId = id => document.getElementById(id);
const failure = error => document.body.dataset.error = String(error);
window.onerror = failure;
window.onunhandledrejection = event => failure(event.reason);
console.error = failure;
const requests = [];
const fixtureSession = {id:'00000000-0000-0000-0000-000000000001', title:'Example', agentId:'demo', status:'idle'};
const assert = (value, message) => { if (!value) throw new Error(message); };
window.fetch = async (url, {method, headers, body}) => {
  requests.push([url, method, body]);
  if (method === 'POST') assert(headers['X-CSRF'] === 'fixture', 'Missing CSRF');
  if (url.endsWith('/agents')) return Response.json([{id:'demo',name:'Demo',models:['offline']}]);
  if (url.includes('/sessions?')) return Response.json([]);
  if (url.endsWith('/sessions')) return Response.json(fixtureSession);
  if (url.endsWith('/messages')) return Response.json({turnId:'turn'});
  if (url.endsWith('/answers')) return Response.json({accepted:true});
  throw new Error('Unexpected endpoint ' + url);
};
let connection;
window.EventSource = class {
  constructor(url) {
    assert(url.endsWith('/events'), 'Expected session stream');
    assert(!connection, 'Duplicate subscription');
    connection = this;
  }
  close() { connection = null; }
  emit(id, type, data) {
    this.onmessage({data:JSON.stringify({id, type, turnId:'turn', data})});
  }
};
