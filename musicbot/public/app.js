const $ = (id) => document.getElementById(id);
const LOOPS = { off: '반복 안 함', all: '전체 반복', one: '한 곡 반복' };

// 링크의 # 뒤 토큰은 서버 기록에 남지 않는다. 받은 뒤 주소창에서도 지운다.
if (location.hash.length > 1) {
  localStorage.token = location.hash.slice(1);
  history.replaceState(null, '', location.pathname);
}
addEventListener('hashchange', () => location.reload());

let state = null;
let stateAt = 0;
let version = 0; // 늦게 도착한 옛 응답이 새 상태를 덮지 않게 한다
let seeking = false;
let listKey = '';

const auth = () => ({ Authorization: `Bearer ${localStorage.token}` });

function gate(message) {
  $('app').hidden = $('player').hidden = true;
  $('gate').hidden = false;
  $('gateText').textContent = message;
}

function toast(message) {
  $('toast').textContent = message;
  $('toast').classList.add('show');
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => $('toast').classList.remove('show'), 4000);
}

async function api(path, options = {}) {
  const mine = ++version;
  let res;
  try {
    res = await fetch(`api/${path}`, { ...options, headers: { ...auth(), ...options.headers } });
  } catch {
    throw new Error('서버에 연결할 수 없습니다.');
  }
  const body = await res.json().catch(() => ({ error: '서버가 응답하지 않습니다.' }));
  if (res.status === 401) gate(body.error);
  if (!res.ok) throw new Error(body.error);
  if (mine !== version) return;
  apply(body);
  // 다음에 열 때 바로 보여 줄 수 있게 남겨 둔다
  localStorage.last = JSON.stringify({ token: localStorage.token, state: body });
}

async function control(action, args = {}) {
  try {
    await api('control', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ action, ...args }),
    });
  } catch (err) {
    toast(err.message);
  }
}

const clock = (s) => {
  s = Math.max(0, Math.floor(s));
  const h = Math.floor(s / 3600);
  const m = Math.floor(s / 60) % 60;
  const sec = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
};
const mb = (bytes) => `${Math.round(bytes / 1024 / 1024).toLocaleString()}MB`;

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', `#i-${name}`);
  svg.append(use);
  return svg;
}

function el(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
}

function iconButton(name, label, onclick) {
  const button = el('button', { className: 'icon', title: label, onclick }, icon(name));
  button.setAttribute('aria-label', label);
  return button;
}

function trackRow(track) {
  const info = el('div', {}, el('b', { textContent: track.title }));
  if (track.artist) info.append(el('small', { textContent: track.artist }));
  const current = track.id === state.currentId;
  const row = el('li', { className: `item${current ? ' current' : ''}` },
    el('button', { className: 'track', onclick: () => control('play', { id: track.id }) },
      info, el('time', { textContent: clock(track.duration) })));
  if (!current) row.append(iconButton('up', '다음에 재생', () => control('playNext', { id: track.id })));
  row.append(iconButton('trash', '삭제', async () => {
    if (!confirm(`'${track.title}'을(를) 목록에서 지울까요?`)) return;
    try { await api(`tracks/${track.id}`, { method: 'DELETE' }); } catch (err) { toast(err.message); }
  }));
  return row;
}

function apply(next) {
  state = next;
  stateAt = performance.now();
  $('gate').hidden = true;
  $('app').hidden = false;
  $('guild').textContent = state.guild ?? '';
  $('channel').textContent = state.channel ? `${state.channel} 채널에 있음` : '음성 채널에 없음';
  $('leave').hidden = !state.channel;
  $('limit').textContent = `파일당 최대 ${mb(state.maxFileBytes)}`;
  $('count').textContent = state.tracks.length ? `${state.tracks.length}곡, ${mb(state.usedBytes)} / ${mb(state.maxBytes)}` : '';
  $('loop').textContent = LOOPS[state.loop];
  $('shuffle').hidden = state.tracks.length < 2;
  $('empty').hidden = state.tracks.length > 0;
  $('clear').hidden = !state.tracks.length;

  $('jobs').replaceChildren(...state.jobs.map((job) => {
    const text = job.error ?? (job.progress === null ? '기다리는 중' : `받는 중 ${job.progress}%`);
    const row = el('li', { className: job.error ? 'bad' : '' }, el('span', { textContent: job.title }), el('span', { textContent: text }));
    row.style.setProperty('--p', `${job.error ? 0 : job.progress ?? 0}%`);
    return row;
  }));

  // 목록이 바뀔 때만 다시 그린다 (누르는 도중 버튼이 사라지지 않게)
  const key = JSON.stringify([state.currentId, state.tracks.map((t) => t.id)]);
  if (key !== listKey) {
    listKey = key;
    $('tracks').replaceChildren(...state.tracks.map(trackRow));
  }

  $('player').hidden = !state.tracks.length;
  const track = state.tracks.find((t) => t.id === state.currentId);
  const playing = track && !state.paused;
  $('title').textContent = track?.title ?? '재생 중인 노래 없음';
  $('toggle').querySelector('use').setAttribute('href', playing ? '#i-pause' : '#i-play');
  $('toggle').setAttribute('aria-label', playing ? '일시정지' : '재생');
  $('seek').disabled = !track;
  $('volumeText').textContent = `${state.volume}%`;
  tick();
}

function tick() {
  const track = state?.tracks.find((t) => t.id === state.currentId);
  if (!track) {
    $('time').textContent = '';
    $('seek').value = 0;
    return;
  }
  if (!seeking) {
    const passed = state.paused ? 0 : (performance.now() - stateAt) / 1000;
    $('seek').max = Math.max(1, Math.floor(track.duration));
    $('seek').value = Math.min(state.position + passed, track.duration);
  }
  $('time').textContent = `${clock($('seek').value)} / ${clock(track.duration)}`;
}

// ── 업로드 (하나씩 차례로) ──

function send(file, onProgress) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', `api/tracks?name=${encodeURIComponent(file.name)}`);
    xhr.setRequestHeader('Authorization', auth().Authorization);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = (e) => onProgress(e.loaded / e.total);
    xhr.onerror = () => reject(new Error('연결이 끊겼습니다.'));
    xhr.onload = () => {
      let body = {};
      try { body = JSON.parse(xhr.responseText); } catch { /* 프록시 오류 페이지 등 */ }
      if (xhr.status === 201) resolve();
      else reject(new Error(body.error ?? `올리지 못했습니다. (${xhr.status})`));
    };
    xhr.send(file);
  });
}

let queue = Promise.resolve();
function upload(files) {
  for (const file of files) {
    const status = el('span', { textContent: '기다리는 중' });
    const row = el('li', {}, el('span', { textContent: file.name }), status);
    $('uploads').append(row);
    queue = queue.then(async () => {
      try {
        if (file.size > state.maxFileBytes) throw new Error(`${mb(state.maxFileBytes)}보다 큽니다.`);
        await send(file, (p) => {
          row.style.setProperty('--p', `${p * 100}%`);
          status.textContent = p < 1 ? `${Math.floor(p * 100)}%` : '확인하는 중';
        });
        row.remove();
        await api('state').catch(() => {});
      } catch (err) {
        row.className = 'bad';
        row.style.setProperty('--p', '0%');
        status.textContent = err.message;
        setTimeout(() => row.remove(), 15_000);
      }
    });
  }
}

$('file').onchange = (e) => { upload([...e.target.files]); e.target.value = ''; };
addEventListener('dragover', (e) => { e.preventDefault(); $('drop').classList.add('over'); });
addEventListener('dragleave', (e) => { if (!e.relatedTarget) $('drop').classList.remove('over'); });
addEventListener('drop', (e) => {
  e.preventDefault();
  $('drop').classList.remove('over');
  if (state) upload([...e.dataTransfer.files]);
});

const postJson = (body) => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

async function addLink(url) {
  await api('youtube', postJson({ url }));
}

function resultRow(video) {
  const info = el('div', {}, el('b', { textContent: video.title }));
  if (video.channel) info.append(el('small', { textContent: video.channel }));
  const add = el('button', { className: 'add', type: 'button', textContent: '담기' });
  add.onclick = async () => {
    add.disabled = true;
    try {
      await addLink(`https://youtu.be/${video.id}`);
      add.textContent = '담음';
    } catch (err) {
      add.disabled = false;
      toast(err.message);
    }
  };
  const row = el('li', { className: 'item' }, el('div', { className: 'track' }, info));
  if (video.duration) row.firstChild.append(el('time', { textContent: clock(video.duration) }));
  row.append(add);
  return row;
}

async function find(query) {
  const button = $('youtube').querySelector('button');
  button.disabled = true;
  button.textContent = '찾는 중';
  try {
    const res = await fetch('api/search', { ...postJson({ query }), headers: { ...auth(), 'Content-Type': 'application/json' } });
    const body = await res.json();
    if (res.status === 401) gate(body.error);
    if (!res.ok) throw new Error(body.error);
    $('results').replaceChildren(...body.results.map(resultRow));
    if (!body.results.length) $('results').append(el('li', { className: 'item track', textContent: '검색 결과가 없습니다.' }));
    $('found').hidden = false;
  } finally {
    button.disabled = false;
    button.textContent = '찾기';
  }
}

$('youtube').onsubmit = async (e) => {
  e.preventDefault();
  const text = $('link').value.trim();
  if (!text) return;
  // 유튜브 앱의 공유는 제목과 링크를 같이 복사하기도 해서 주소만 골라낸다
  const url = text.match(/https?:\/\/\S+/)?.[0] ?? (/^(www\.|m\.|music\.)?(youtube\.com|youtu\.be)\//.test(text) ? `https://${text}` : null);
  $('link').blur();
  try {
    if (!url) return await find(text);
    await addLink(url);
    $('link').value = '';
  } catch (err) {
    toast(err.message);
  }
};
$('closeFound').onclick = () => { $('found').hidden = true; $('link').value = ''; };

// ── 조작 ──

for (const button of document.querySelectorAll('[data-action]')) button.onclick = () => control(button.dataset.action);
$('leave').onclick = () => control('leave');
$('shuffle').onclick = () => control('shuffle');
$('clear').onclick = () => {
  if (confirm(`목록의 노래 ${state.tracks.length}곡을 모두 지울까요? 되돌릴 수 없습니다.`)) control('clear');
};
$('loop').onclick = () => {
  const names = Object.keys(LOOPS);
  control('loop', { value: names[(names.indexOf(state.loop) + 1) % names.length] });
};
$('seek').oninput = () => { seeking = true; tick(); };
$('seek').onchange = async () => { await control('seek', { value: Number($('seek').value) }); seeking = false; };
// 음량은 버튼을 눌렀을 때만 바뀐다. 연달아 눌러도 누른 만큼 바뀌게 직접 계산해 둔다.
const changeVolume = (step) => {
  state.volume = Math.min(150, Math.max(0, state.volume + step));
  $('volumeText').textContent = `${state.volume}%`;
  control('volume', { value: state.volume });
};
$('quieter').onclick = () => changeVolume(-10);
$('louder').onclick = () => changeVolume(10);

if (localStorage.token) {
  // 서버 답을 기다리는 동안 지난 화면을 먼저 보여 준다 (시간은 흐르지 않게 일시정지로)
  try {
    const last = JSON.parse(localStorage.last);
    if (last.token === localStorage.token) apply({ ...last.state, jobs: [], paused: true });
  } catch { /* 처음 여는 경우 */ }

  let timer;
  let polling = false;
  const poll = async () => {
    if (polling) return;
    polling = true;
    clearTimeout(timer);
    if (!document.hidden && $('gate').hidden) await api('state').catch((err) => { if ($('gate').hidden) toast(err.message); });
    polling = false;
    timer = setTimeout(poll, 1000);
  };
  poll();
  // 다른 앱에 갔다가 돌아오면 바로 새로 읽는다
  document.addEventListener('visibilitychange', () => { if (!document.hidden) poll(); });
  setInterval(tick, 500);
} else {
  gate('디스코드에서 /노래 를 입력하면 나오는 링크로 들어와 주세요.');
}
