import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../library/src/main/res/raw/wvs_synthesis.js', import.meta.url), 'utf8');
const tick = () => new Promise(resolve => setImmediate(resolve));
const voice = { voiceURI: 'urn:android-tts:hi', name: 'Hindi', lang: 'hi-IN', localService: true, default: false };

function harness({ existing = {}, frame = false, auto = true } = {}) {
  const messages = [];
  const port = new EventTarget();
  port.postMessage = raw => messages.push(JSON.parse(raw));
  const w = Object.assign(new EventTarget(), {
    __webviewSpeechV1: port, EventTarget, Event, crypto, performance, queueMicrotask,
    setTimeout: (fn, delay) => setTimeout(fn, delay).unref(), clearTimeout
  }, existing);
  w.window = w;
  w.top = frame ? {} : w;
  vm.runInNewContext(source, w);
  let doc = messages[0]?.doc;
  const send = (type, fields = {}) => port.dispatchEvent(Object.assign(new Event('message'), {
    data: JSON.stringify({ v: 1, doc, type, token: 'key', ...fields })
  }));
  if (auto) send('hello', { active: true });
  const trace = [];
  function utter(text = 'A') {
    const u = new w.SpeechSynthesisUtterance(text);
    for (const name of ['start', 'error', 'end']) {
      u.addEventListener(name, e => {
        assert.equal(e.utterance, u);
        assert.ok(e.elapsedTime >= 0);
        trace.push([text, e.error || e.type, w.speechSynthesis.speaking, w.speechSynthesis.pending]);
      });
    }
    return u;
  }
  return { w, s: w.speechSynthesis, messages, send, trace, utter };
}

test('no injection in child frames or over either existing global, including undefined', () => {
  for (const existing of [{ speechSynthesis: {} }, { SpeechSynthesisUtterance: undefined },
                          { speechSynthesis: null, SpeechSynthesisUtterance: class {} }]) {
    const { w, messages } = harness({ existing });
    for (const key in existing) assert.equal(w[key], existing[key]);
    assert.equal(messages.length, 0);
  }
  assert.equal(harness({ frame: true }).s, undefined);
});

test('synchronous API, real targets, defaults and readonly state', () => {
  const { s, utter, messages } = harness();
  const a = utter();
  assert.ok(s instanceof EventTarget && a instanceof EventTarget);
  assert.deepEqual([a.text, a.lang, a.voice, a.rate, a.volume, a.pitch], ['A', '', null, 1, 1, 1]);
  assert.throws(() => { s.paused = true; });
  assert.equal(s.paused, false);
  assert.equal(s.pause, undefined);
  assert.throws(() => s.speak({}));
  assert.equal(s.speak(a), undefined);
  assert.equal(messages.at(-1).op, 'speak');
  assert.equal(s.pending, true);
  assert.equal(s.cancel(), undefined);
  assert.equal(s.pending, false);
});

test('FIFO with delayed handshake, repeated object and callback states', () => {
  const { s, utter, send, messages, trace } = harness({ auto: false });
  const a = utter('नमस्ते');
  s.speak(a); s.speak(a);
  assert.equal(messages.length, 1);
  send('hello', { active: true });
  assert.equal(messages.length, 2);
  send('start', { id: '1' }); send('start', { id: '1' });
  send('end', { id: '1' }); send('end', { id: '1' });
  assert.equal(messages.at(-1).id, '2');
  send('start', { id: '2' }); send('end', { id: '2' });
  assert.deepEqual(trace, [
    ['नमस्ते','start',true,true], ['नमस्ते','end',false,true],
    ['नमस्ते','start',true,false], ['नमस्ते','end',false,false]
  ]);
});

test('property replacement, removal and EventTarget order', () => {
  const { s, utter, send } = harness();
  const a = utter(), order = [];
  a.onstart = () => order.push('old');
  a.addEventListener('start', () => order.push('listener'));
  a.onstart = function () { assert.equal(this, a); order.push('new'); };
  const removed = () => order.push('removed');
  a.addEventListener('end', removed);
  a.removeEventListener('end', removed);
  a.onend = removed; a.onend = null;
  s.speak(a); send('start', { id:'1' }); send('end', { id:'1' });
  assert.deepEqual(order, ['new','listener']);
});

test('cancel before start, immediate replacement and stale replies', async () => {
  const { s, utter, send, trace, messages } = harness();
  s.speak(utter()); s.cancel(); s.speak(utter('B'));
  send('start', { id:'1' }); send('end', { id:'2', token:'old' });
  send('error', { id:'2', doc:'old' });
  await tick();
  assert.deepEqual(messages.map(m => m.op), ['hello','speak','cancel','speak']);
  assert.deepEqual(trace, [['A','canceled',false,true]]);
  send('end', { id:'2' });
  assert.equal(s.pending, false);
});

test('cancel after start clears batch before reentrant error handler', async () => {
  const { s, utter, send, trace, messages } = harness();
  const a = utter();
  a.onerror = () => s.speak(utter('C'));
  s.speak(a); s.speak(utter('B'));
  send('start', { id:'1' });
  s.cancel();
  assert.equal(s.speaking || s.pending, false);
  await tick();
  assert.equal(messages.at(-1).text, 'C');
  assert.deepEqual(trace.map(t => t[1]), ['start','interrupted','canceled']);
  send('end', { id:'3' });
  assert.equal(s.pending, false);
});

test('error advances FIFO exactly once when handler also enqueues', () => {
  const { s, utter, send, messages } = harness();
  const a = utter();
  a.onerror = () => s.speak(utter('C'));
  s.speak(a); s.speak(utter('B'));
  send('error', { id:'1', error:'language-unavailable' });
  send('end', { id:'2' });
  assert.deepEqual(messages.slice(1).map(m => m.text), ['A','B','C']);
});

test('voice snapshot, event deduplication, explicit voice and settings snapshot', () => {
  const { s, utter, send, messages } = harness();
  let changes = 0;
  s.onvoiceschanged = () => changes++;
  assert.equal(s.getVoices().length, 0);
  send('voices', { voices:[voice], limit:4000 }); send('voices', { voices:[voice], limit:4000 });
  const list = s.getVoices();
  const a = Object.assign(utter(), { voice:list.pop(), rate:1.5, volume:0.4, pitch:1.2 });
  s.speak(utter()); s.speak(a); a.rate = 3;
  send('end', { id:'1' });
  assert.equal(changes, 1);
  assert.equal(s.getVoices().length, 1);
  assert.equal(messages.at(-1).voice, voice.voiceURI);
  assert.equal(messages.at(-1).rate, 1.5);
});

test('queue depth, finite numbers, fake voices and text limit', async () => {
  const { s, utter, trace, messages } = harness();
  for (const fields of [{ rate:Infinity }, { pitch:NaN }, { volume:-1 }, { voice:{} }, { text:'x'.repeat(4001) }])
    s.speak(Object.assign(utter(), fields));
  for (let i = 0; i < 33; i++) s.speak(utter());
  await tick();
  assert.deepEqual(trace.map(t => t[1]), ['invalid-argument','invalid-argument','invalid-argument',
    'voice-unavailable','text-too-long','not-allowed']);
  assert.equal(messages.length, 2);
  s.cancel();
});

test('revocation and permanent close stop queued and future requests', async () => {
  const { s, utter, send, messages, trace } = harness();
  s.speak(utter());
  send('reset', { active:false, token:'stale', previous:'old' });
  assert.equal(s.pending, true);
  send('reset', { active:false, token:'new', previous:'key' });
  s.speak(utter('B'));
  await tick();
  send('close', { token:'new' });
  s.speak(utter('C'));
  await tick();
  assert.equal(messages.length, 2);
  assert.deepEqual(trace.map(t => t[1]), ['canceled','not-allowed','not-allowed']);
});

test('page restoration starts a fresh identity', () => {
  const { w, s, utter, send, messages } = harness();
  w.dispatchEvent(new Event('pagehide'));
  w.dispatchEvent(Object.assign(new Event('pageshow'), { persisted:true }));
  const doc = messages.at(-1).doc;
  assert.notEqual(doc, messages[0].doc);
  s.speak(utter());
  send('hello', { active:true });
  assert.equal(messages.at(-1).op, 'hello');
  send('hello', { active:true, doc });
  assert.equal(messages.at(-1).op, 'speak');
});

test('native pre-hello stop clears the unacknowledged batch before a reentrant replacement', async () => {
  const { s, utter, send, messages, trace } = harness({ auto: false });
  const first = utter('old');
  first.onerror = () => s.speak(utter('new'));
  s.speak(first);
  s.speak(utter('ambiguous'));
  send('hello', { active:true, discardPending:true });
  assert.equal(s.pending, false);
  assert.equal(messages.length, 1);
  await tick();
  assert.deepEqual(trace.map(t => t[1]), ['canceled', 'canceled']);
  assert.equal(messages.at(-1).text, 'new');
  send('hello', { active:true, discardPending:true });
  send('end', { id:'1' });
  send('start', { id:'3' }); send('end', { id:'3' });
  assert.deepEqual(trace.map(t => t[1]), ['canceled','canceled','start','end']);
  assert.equal(s.pending || s.speaking, false);
});

test('page cancel before hello leaves later calls alone', async () => {
  const { s, utter, send, messages, trace } = harness({ auto:false });
  s.speak(utter('old')); s.cancel(); s.speak(utter('fresh'));
  send('hello', { active:true });
  await tick();
  assert.deepEqual(messages.map(m => m.op), ['hello','speak']);
  assert.equal(messages.at(-1).text, 'fresh');
  assert.deepEqual(trace.map(t => t[1]), ['canceled']);
});
