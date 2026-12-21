(() => {
  'use strict';
  if (window !== window.top || 'speechSynthesis' in window ||
      'SpeechSynthesisUtterance' in window) return;
  const port = window.__webviewSpeechV1;
  if (!port || !window.crypto || !window.EventTarget) return;

  // Event attributes occupy a listener slot, retaining their order on reassignment.
  function handlers(proto, names) {
    for (const name of names) {
      const slots = new WeakMap();
      Object.defineProperty(proto, 'on' + name, {
        enumerable: true, configurable: true,
        get() { return slots.get(this) || null; },
        set(value) {
          if (typeof value !== 'function') {
            if (slots.delete(this)) this.removeEventListener(name, invoke);
          } else {
            if (!slots.has(this)) this.addEventListener(name, invoke);
            slots.set(this, value);
          }
        }
      });
      function invoke(event) { slots.get(this).call(this, event); }
    }
  }

  class SpeechSynthesisUtterance extends EventTarget {
    constructor(text = '') {
      super();
      this.text = String(text);
      this.lang = '';
      this.voice = null;
      this.rate = this.pitch = this.volume = 1;
    }
  }
  handlers(SpeechSynthesisUtterance.prototype, ['start', 'end', 'error']);

  const queue = [];
  let doc, token, retry, watchdog, active, closed, sent;
  let serial = 0, voices = [], limit = 4000;
  const knownVoices = new WeakSet();

  function post(op, fields) {
    try {
      port.postMessage(JSON.stringify(Object.assign({ v: 1, doc, token, op }, fields)));
      return true;
    } catch (_) { return false; }
  }

  function emit(item, type, error) {
    const event = new Event(type);
    const elapsed = item.started ? (performance.now() - item.time) / 1000 : 0;
    Object.assign(event, { utterance: item.u, elapsedTime: elapsed, charIndex: 0, charLength: 0, name: '' });
    if (error) event.error = error;
    item.u.dispatchEvent(event);
  }

  function finish(item, error) {
    if (queue[0] !== item) return;
    clearTimeout(watchdog);
    queue.shift();
    sent = false;
    emit(item, error ? 'error' : 'end', error);
    pump();
  }

  function clear(notify) {
    clearTimeout(watchdog);
    const old = queue.splice(0);
    if (notify && sent && token) post('cancel');
    sent = false;
    // Retire the entire batch before any callback can enqueue more work.
    if (old.length) queueMicrotask(() => {
      for (const item of old) emit(item, 'error', item.started ? 'interrupted' : 'canceled');
    });
  }

  function pump() {
    const item = queue[0];
    if (!item || sent || (!token && !closed)) return;
    sent = true;
    const m = item.message;
    const error = closed || !active ? 'not-allowed' :
      m.text.length > limit ? 'text-too-long' : item.invalid;
    if (error || !post('speak', m)) {
      queueMicrotask(() => finish(item, error || 'synthesis-unavailable'));
      return;
    }
    watchdog = setTimeout(() => {
      if (queue[0] !== item) return;
      post('cancel');
      finish(item, 'synthesis-failed');
    }, 210000);
  }

  class SpeechSynthesis extends EventTarget {
    get pending() { return queue.some(item => !item.started); }
    get speaking() { return !!(queue[0] && queue[0].started); }
    get paused() { return false; }
    getVoices() { return voices.slice(); }
    cancel() { clear(true); }
    speak(u) {
      if (!(u instanceof SpeechSynthesisUtterance)) throw new TypeError('Expected SpeechSynthesisUtterance');
      const text = String(u.text), lang = String(u.lang), voice = u.voice;
      const rate = Number(u.rate), pitch = Number(u.pitch), volume = Number(u.volume);
      const invalid = voice != null && !knownVoices.has(voice) ? 'voice-unavailable' :
        !(rate >= 0.1 && rate <= 10 && pitch >= 0.01 && pitch <= 2 && volume >= 0 && volume <= 1) ||
        lang.length > 64 ? 'invalid-argument' : null;
      if (queue.length >= 32 || text.length > limit || invalid) {
        const error = queue.length >= 32 ? 'not-allowed' : text.length > limit ? 'text-too-long' : invalid;
        queueMicrotask(() => emit({ u }, 'error', error));
        return;
      }
      queue.push({ u, message: {
        id: String(++serial), text, lang, voice: voice ? voice.voiceURI : '', rate, pitch, volume
      } });
      pump();
    }
  }
  handlers(SpeechSynthesis.prototype, ['voiceschanged']);
  const synth = new SpeechSynthesis();

  function update(list) {
    if (JSON.stringify(list) === JSON.stringify(voices)) return;
    voices = list.map(v => { knownVoices.add(v); return Object.freeze(v); });
    synth.dispatchEvent(new Event('voiceschanged'));
  }

  function disconnect() {
    closed = true;
    clearTimeout(retry);
    token = undefined;
    active = false;
    clear(false);
    update([]);
  }

  function connect() {
    doc = Array.from(crypto.getRandomValues(new Uint8Array(16)), b => b.toString(16).padStart(2, '0')).join('');
    closed = false;
    limit = 4000;
    let attempts = 0;
    function hello() {
      if (closed || token) return;
      if (++attempts > 150) { disconnect(); return; }
      post('hello');
      retry = setTimeout(hello, 100);
    }
    hello();
  }

  port.addEventListener('message', event => {
    let msg;
    try { msg = JSON.parse(event.data); } catch (_) { return; }
    if (closed || !msg || msg.v !== 1 || msg.doc !== doc || !msg.token) return;
    if ((msg.type === 'hello' && !token) ||
        (msg.type === 'reset' && token && msg.previous === token)) {
      clearTimeout(retry);
      // Before the first handshake there is no shared sequence boundary.
      // Drop the whole unacknowledged batch before any callback or pump.
      if (token || msg.discardPending === true) clear(false);
      token = msg.token;
      active = msg.active;
      if (!active) update([]);
      pump();
      return;
    }
    if (msg.token !== token) return;
    if (msg.type === 'close') return disconnect();
    if (msg.type === 'voices') {
      limit = msg.limit;
      update(msg.voices);
      return;
    }
    const item = queue[0];
    if (!item || item.message.id !== msg.id) return;
    if (msg.type === 'start' && !item.started) {
      item.started = true;
      item.time = performance.now();
      emit(item, 'start');
    } else if (msg.type === 'end' || msg.type === 'error') {
      finish(item, msg.type === 'error' ? msg.error || 'synthesis-failed' : null);
    }
  });

  window.addEventListener('pagehide', () => {
    if (token) post('leave');
    disconnect();
  });
  window.addEventListener('pageshow', e => { if (e.persisted && closed) connect(); });
  Object.defineProperties(window, {
    SpeechSynthesisUtterance: { value: SpeechSynthesisUtterance, configurable: true, writable: true },
    speechSynthesis: { value: synth, configurable: true }
  });
  connect();
})();
