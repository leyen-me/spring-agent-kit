(async () => {
  let count = 0;
  window.fetch = async (url, request) => {
    count++;
    if (url !== '/agent/api/chat' || JSON.parse(request.body).message !== 'Hello') throw new Error('Payload');
    return new Response(new ReadableStream({
      start(controller) {
        for (const chunk of ['event:del', 'ta\r\ndata:你好\r', '\n\r\nevent:delta\ndata:!\n\nevent:done\ndata:[DONE]\n\n']) {
          controller.enqueue(new TextEncoder().encode(chunk));
        }
        controller.close();
      }
    }));
  };
  const input = document.getElementById('sak-input');
  input.value = 'Hello';
  input.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter'}));
  await new Promise(resolve => setTimeout(resolve, 100));
  if (count !== 1 || document.querySelector('.sak-msg-assistant')?.textContent !== '你好!'
      || document.getElementById('sak-send').disabled) throw new Error('Legacy streaming failed');
  document.body.dataset.test = 'passed';
})().catch(error => document.body.dataset.error = String(error));
