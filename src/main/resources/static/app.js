(() => {
  const $ = (s) => document.querySelector(s);
  const state = { id: null, detail: null, es: null, running: false, live: null, cards: [], config: null };

  const esc = (s) => String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  const fmt = (n) => (n == null ? '—' : Number(n).toLocaleString());
  const money = (n, known = true) => (known && n != null ? '$' + Number(n).toFixed(2) : 'cost —');

  function md(text) {
    const blocks = [];
    const without = String(text || '').replace(/```([^\n]*)\n([\s\S]*?)```/g, (_, lang, code) => {
      blocks.push(code.replace(/\n$/, ''));
      return `\u0000${blocks.length - 1}\u0000`;
    });
    let html = esc(without)
      .replace(/`([^`\n]+)`/g, '<code>$1</code>')
      .replace(/\*\*([^*\n]+)\*\*/g, '<b>$1</b>')
      .replace(/\[([^\]]+)\]\((https?:[^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noreferrer">$1</a>');
    html = html.split(/\n{2,}/).map((p) => `<p>${p.replace(/\n/g, '<br>')}</p>`).join('');
    return html.replace(/\u0000(\d+)\u0000/g, (_, i) => `<pre><code>${esc(blocks[Number(i)])}</code></pre>`);
  }

  async function api(path, opts = {}) {
    const res = await fetch('/api' + path, opts);
    const text = await res.text();
    if (!res.ok) throw new Error(text || res.statusText);
    try { return JSON.parse(text); } catch { return text; }
  }

  function toast(message, ms = 3200) {
    const el = $('#toast');
    el.textContent = message;
    el.classList.add('show');
    clearTimeout(el._timer);
    el._timer = setTimeout(() => el.classList.remove('show'), ms);
  }

  function nearBottom() {
    const chat = $('#chat');
    return chat.scrollHeight - chat.scrollTop - chat.clientHeight < 160;
  }
  function scroll(force = false) {
    const chat = $('#chat');
    if (force || nearBottom()) chat.scrollTop = chat.scrollHeight;
  }

  function updateMeter(m) {
    if (!m) return;
    const window = m.window || state.detail?.context_limit || null;
    const pct = window ? Math.min(100, (m.contextTokens / window) * 100) : 0;
    const fill = $('#meter-fill');
    fill.style.width = Math.max(window ? 2 : 0, pct) + '%';
    fill.style.background = pct > 90 ? 'var(--red)' : pct > 70 ? '#fbbf24' : 'var(--accent)';
    $('#meter-text').textContent = `${fmt(m.contextTokens)}${window ? ' / ' + fmt(window) : ''} tokens`;
    $('#cost').textContent = money(m.costUsd, m.costKnown) + (m.turn ? ` · turn ${m.turn}` : '');
    $('#cost').title = m.cachedTokens ? `${fmt(m.cachedTokens)} cached input tokens` : '';
  }

  function setRunning(running) {
    state.running = running;
    $('#status').textContent = running ? 'running' : (state.detail?.status || 'idle');
    $('#cancel').classList.toggle('hidden', !running);
    $('#send').disabled = running;
    if (running) addWorking(); else removeWorking();
  }

  function addWorking() {
    if ($('#working')) return;
    const el = document.createElement('div');
    el.className = 'working';
    el.id = 'working';
    el.innerHTML = '<span class="pulse"></span><span>模型正在工作 — 它可以自己决定下一步</span>';
    $('#chat').appendChild(el);
    scroll();
  }
  function removeWorking() { $('#working')?.remove(); }

  function renderSessions(sessions) {
    const box = $('#sessions');
    box.innerHTML = sessions.length ? '' : '<div class="note">还没有会话</div>';
    for (const s of sessions) {
      const el = document.createElement('div');
      el.className = 'session' + (s.id === state.id ? ' active' : '');
      el.innerHTML = `<div class="n">${esc(s.name || s.id)}</div>
        <div class="s">${esc(s.status)} · ${fmt(s.context_tokens)} tok · ${money(s.cost_usd)}</div>`;
      el.onclick = () => openSession(s.id);
      box.appendChild(el);
    }
  }

  async function loadSessions() {
    const sessions = await api('/sessions');
    renderSessions(sessions);
    return sessions;
  }

  async function openSession(id) {
    if (state.es) { state.es.close(); state.es = null; }
    state.id = id;
    state.detail = await api(`/sessions/${id}`);
    render();
    connect();
    await loadSessions();
    setRunning(state.detail.running);
  }

  function toolCard(command, description, output, running) {
    const card = document.createElement('div');
    card.className = 'tool';
    let exitOk = true;
    let exitText = '';
    if (!running && output != null) {
      const m = String(output).match(/\[exit (\d+),/);
      if (m) { exitOk = m[1] === '0'; exitText = 'exit ' + m[1]; }
      else if (String(output).includes('[killed after')) { exitOk = false; exitText = 'timeout'; }
    }
    card.innerHTML = `<div class="tool-head">
        <span class="badge ${running ? 'run' : exitOk ? 'ok' : 'err'}">${running ? 'running' : esc(exitText || 'done')}</span>
        <span class="cmd">$ ${esc(command || '')}</span>
        <span class="desc">${esc(description || '')}</span>
      </div>
      ${output != null ? `<pre>${esc(output)}</pre>` : ''}`;
    return card;
  }

  function render() {
    const d = state.detail;
    if (!d) return;
    $('#session-name').textContent = d.name || d.id;
    $('#workdir').textContent = d.workdir || '';
    $('#status').textContent = d.running ? 'running' : (d.status || 'idle');
    updateMeter(d.meter);
    const chat = $('#chat');
    chat.innerHTML = '';
    const items = d.items || [];
    if (items.length <= 1) {
      chat.innerHTML = `<div class="empty" id="empty">
        <div class="empty-mark">◆</div><h1>给模型一条 bash，剩下的交给它。</h1>
        <p>没有 workflow、没有 20 个工具、没有固定阈值压缩。模型只看到一个约 200 词的运行时描述、一个 bash 工具、一份可以自己编辑的 transcript，以及每轮的计量表。</p>
        <p class="dim">描述任务，然后按 Enter。</p></div>`;
      return;
    }
    const outputs = new Map();
    for (const item of items) {
      if (item.type === 'function_call_output') outputs.set(item.call_id, item.output);
    }
    for (const item of items) {
      if (item.type === 'message') {
        const text = (item.content || []).map((p) => p.text || '').join('');
        if (!text) continue;
        if (item.role === 'user') {
          const el = document.createElement('div');
          el.className = 'msg user';
          el.innerHTML = `<div class="who">you</div><div class="bubble">${esc(text)}</div>`;
          chat.appendChild(el);
        } else if (item.role === 'assistant') {
          const el = document.createElement('div');
          el.className = 'msg assistant';
          el.innerHTML = `<div class="who">assistant</div><div class="bubble md">${md(text)}</div>`;
          chat.appendChild(el);
        } else if (item.role === 'developer') {
          const meterNote = text.startsWith('[harness] turn ');
          const el = document.createElement('details');
          el.className = 'note' + (meterNote ? ' meter' : '');
          if (meterNote) {
            el.innerHTML = `<summary>${esc(text)}</summary>`;
          } else if (text.startsWith('<environment>') || text.startsWith('<agents_md')) {
            el.innerHTML = `<summary>runtime context · ${text.length.toLocaleString()} chars</summary><pre>${esc(text)}</pre>`;
          } else {
            el.open = true;
            el.textContent = text;
          }
          chat.appendChild(el);
        }
      } else if (item.type === 'function_call') {
        let args = {};
        try { args = JSON.parse(item.arguments || '{}'); } catch {}
        const output = outputs.has(item.call_id) ? outputs.get(item.call_id) : null;
        chat.appendChild(toolCard(args.command, args.description, output, false));
      }
    }
    if (d.running) addWorking();
    scroll(true);
  }

  async function refresh() {
    if (!state.id) return;
    state.detail = await api(`/sessions/${state.id}`);
    render();
    setRunning(state.detail.running);
    await loadSessions();
  }

  function addUser(text) {
    $('#empty')?.remove();
    const el = document.createElement('div');
    el.className = 'msg user';
    el.innerHTML = `<div class="who">you</div><div class="bubble">${esc(text)}</div>`;
    $('#chat').appendChild(el);
    scroll(true);
  }

  function onEvent(type, data) {
    switch (type) {
      case 'turn_start':
        updateMeter({ ...(state.detail?.meter || {}), turn: data.turn });
        break;
      case 'assistant_delta': {
        removeWorking();
        if (!state.live) {
          const el = document.createElement('div');
          el.className = 'msg assistant';
          el.innerHTML = '<div class="who">assistant</div><div class="bubble md"></div>';
          $('#chat').appendChild(el);
          state.live = { el, text: '' };
        }
        state.live.text += data.text || '';
        state.live.el.querySelector('.bubble').textContent = state.live.text;
        scroll();
        break;
      }
      case 'assistant': {
        if (!state.live) {
          const el = document.createElement('div');
          el.className = 'msg assistant';
          el.innerHTML = '<div class="who">assistant</div><div class="bubble md"></div>';
          $('#chat').appendChild(el);
          state.live = { el, text: '' };
        }
        state.live.text = data.text || state.live.text;
        state.live.el.querySelector('.bubble').innerHTML = md(state.live.text);
        state.live = null;
        addWorking();
        scroll();
        break;
      }
      case 'tool_start': {
        removeWorking();
        const card = toolCard(data.command, data.description, null, true);
        $('#chat').appendChild(card);
        state.cards.push(card);
        scroll();
        break;
      }
      case 'tool_end': {
        const card = state.cards.pop();
        if (card) {
          const fresh = toolCard(data.command, card.querySelector('.desc')?.textContent, data.result, false);
          card.replaceWith(fresh);
        } else {
          $('#chat').appendChild(toolCard(data.command, '', data.result, false));
        }
        addWorking();
        scroll();
        break;
      }
      case 'meter': updateMeter(data); break;
      case 'transcript_edit':
        toast(`模型编辑了自己的上下文：${data.items_before} → ${data.items_after} 项（估算 ${fmt(data.tokens_after_est)} tokens）`, 5000);
        break;
      case 'compaction':
        toast(`上下文已压缩：${fmt(data.tokens_before)} → 约 ${fmt(data.estimated_tokens_after)} tokens`, 5000);
        break;
      case 'compaction_failed': toast('压缩失败：' + data.error, 5000); break;
      case 'retry': toast(`重试（${data.reason}）…`); break;
      case 'state':
        setRunning(!!data.running);
        break;
      case 'cancelled':
        toast('已停止');
        setRunning(false);
        refresh();
        break;
      case 'done':
        setRunning(false);
        if (data.meter) updateMeter(data.meter);
        setTimeout(refresh, 120);
        break;
      case 'error':
        setRunning(false);
        toast('出错：' + (data.message || ''), 6000);
        break;
      default: break;
    }
  }

  function connect() {
    if (!state.id) return;
    const es = new EventSource(`/api/sessions/${state.id}/events`);
    state.es = es;
    const types = ['assistant_delta', 'assistant', 'tool_start', 'tool_end', 'meter', 'transcript_edit',
      'compaction', 'compaction_start', 'compaction_failed', 'retry', 'state', 'cancelled', 'done', 'error',
      'turn_start', 'user'];
    for (const t of types) {
      es.addEventListener(t, (e) => {
        try { onEvent(t, JSON.parse(e.data).data); } catch (err) { console.error(err); }
      });
    }
    es.onerror = () => { $('#status').textContent = 'reconnecting…'; };
    es.onopen = () => { $('#status').textContent = state.running ? 'running' : (state.detail?.status || 'idle'); };
  }

  async function send() {
    const input = $('#input');
    const text = input.value.trim();
    if (!text || state.running) return;
    if (!state.id) await newSession(false);
    if (!state.id) return;
    input.value = '';
    input.style.height = 'auto';
    state.live = null;
    state.cards = [];
    setRunning(true);
    addUser(text);
    try {
      await api(`/sessions/${state.id}/messages`, {
        method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ text })
      });
    } catch (e) {
      setRunning(false);
      toast('发送失败：' + e.message, 6000);
    }
  }

  async function newSession(promptWorkdir = true) {
    let workdir = state.config?.workdir || '';
    if (promptWorkdir) {
      const answer = window.prompt('工作目录（模型执行 bash 的 cwd）', workdir);
      if (answer === null) return;
      workdir = answer.trim() || workdir;
    }
    try {
      const session = await api('/sessions', {
        method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ workdir })
      });
      await loadSessions();
      await openSession(session.id);
      $('#input').focus();
    } catch (e) {
      toast('创建会话失败：' + e.message, 6000);
    }
  }

  async function boot() {
    try {
      state.config = await api('/config');
      $('#model-line').textContent = `${state.config.model} · ${state.config.provider}`;
      $('#home-line').textContent = state.config.has_api_key
        ? `${state.config.home} · ${state.config.api_base || ''}`
        : `${state.config.home} · 未检测到 ${state.config.api_key_env || 'API key'}`;
      const sessions = await loadSessions();
      const wanted = new URLSearchParams(location.search).get('session');
      if (wanted && sessions.some((s) => s.id === wanted)) await openSession(wanted);
      else if (sessions.length) await openSession(sessions[0].id);
      else setTimeout(() => newSession(false), 50);
    } catch (e) {
      toast('初始化失败：' + e.message, 8000);
    }
  }

  $('#new-session').onclick = () => newSession(true);
  $('#send').onclick = send;
  $('#cancel').onclick = async () => {
    if (!state.id) return;
    try { await api(`/sessions/${state.id}/cancel`, { method: 'POST' }); } catch (e) { toast(e.message); }
  };
  $('#input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); }
  });
  $('#input').addEventListener('input', (e) => {
    e.target.style.height = 'auto';
    e.target.style.height = Math.min(180, e.target.scrollHeight) + 'px';
  });
  boot();
})();
