const lobby = (() => {
  const NAME_KEY = 'penguinName';
  const ID_KEY = 'penguinClientId';
  let ws = null;
  let lastJoin = null;
  let waitingToSend = null;

  function connect() {
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    ws = new WebSocket(`${scheme}://${location.host}/ws/lobby`);
    ws.onopen = () => {
      if (waitingToSend) send(...waitingToSend);
      waitingToSend = null;
    };
    ws.onclose = () => {
      ws = null;
      if (!$('queue').classList.contains('hidden')) showMenu('Lost the connection to the lobby');
    };
    ws.onmessage = (event) => onMessage(JSON.parse(event.data));
  }

  function send(type, data) {
    if (ws?.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ type, v: 1, ts: Date.now(), data }));
    } else {
      waitingToSend = [type, data]; 
      if (!ws) connect();
    }
  }

  function onMessage(msg) {
    const d = msg.data;
    switch (msg.type) {
      case 'QUEUE_JOINED':
        showQueue(lastJoin.solo ? 'Starting a practice match...' : 'Looking for opponents...');
        break;
      case 'QUEUE_STATUS':
        $('q-status').textContent = `${d.waiting} waiting · ${d.waitedSec}s`;
        break;
      case 'MATCH_FOUND':
        hideScreens();
        startMatch(d);
        break;
      case 'ERROR':
        if (d.code === 'NO_SERVER') $('q-status').textContent = d.message; 
        else showMenu(d.message);
        break;
    }
  }

  function join(name, solo) {
    lastJoin = { name, solo };
    try {
      localStorage.setItem(NAME_KEY, name);
    } catch {
      // storage blocked: the name just isn't remembered
    }
    send('JOIN_QUEUE', { name, clientId, solo });
  }

  function savedName() {
    const fromUrl = new URLSearchParams(location.search).get('name');
    try {
      return fromUrl || localStorage.getItem(NAME_KEY) || '';
    } catch {
      return fromUrl || '';
    }
  }

  const clientId = (() => {
    const fromUrl = (new URLSearchParams(location.search).get('id') || '').replace(/[^A-Za-z0-9_-]/g, '');
    if (fromUrl) return fromUrl.padEnd(8, '_');
    try {
      let id = localStorage.getItem(ID_KEY);
      if (!id) {
        id = crypto.randomUUID();
        localStorage.setItem(ID_KEY, id);
      }
      return id;
    } catch {
      return crypto.randomUUID();
    }
  })();

  return {
    clientId,
    join,
    savedName,
    cancel: () => send('LEAVE_QUEUE', {}),
    again: () => lastJoin && join(lastJoin.name, lastJoin.solo),
  };
})();

function showMenu(error = '') {
  leaveMatch();
  $('menu').classList.remove('hidden');
  $('queue').classList.add('hidden');
  $('m-error').textContent = error;
  $('m-name').focus();
}

function showQueue(title) {
  $('menu').classList.add('hidden');
  $('queue').classList.remove('hidden');
  $('q-title').textContent = title;
  $('q-status').textContent = '';
}

async function showStats() {
  $('board').classList.remove('hidden');
  await Promise.all([showMyStats(), showLeaderboard()]);
}

async function getJson(url) {
  const res = await fetch(url);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(res.status);
  return res.json();
}

async function showMyStats() {
  const me = $('s-me');
  const recent = $('s-recent');
  me.textContent = 'Loading...';
  recent.replaceChildren();
  try {
    const id = encodeURIComponent(lobby.clientId);
    const [p, matches] = await Promise.all([getJson(`/api/players/${id}`), getJson(`/api/players/${id}/matches?limit=8`)]);
    if (!p) {
      me.textContent = 'No matches yet - play one!';
      return;
    }
    const rate = Math.round((100 * p.wins) / p.matches);
    me.textContent = `${p.name}: ${p.matches} matches · ${p.wins} wins (${rate}%) · ${p.pushes} pushes · `
      + `average place ${p.avgPlace} · best ${p.bestPlace} · longest ${formatTime(p.longestSurvivedMs)}`;
    recent.appendChild(row('th', ['When', 'Place', 'Pushes', 'Survived']));
    for (const m of matches || []) {
      const tr = row('td', [new Date(m.endedAt).toLocaleString(), m.won ? `${m.place} 🏆` : m.place, m.pushes, formatTime(m.survivedMs)]);
      if (m.won) tr.classList.add('me');
      recent.appendChild(tr);
    }
  } catch {
    me.textContent = 'Stats service unavailable. (The game works without it.)';
  }
}

async function showLeaderboard() {
  const table = $('b-table');
  const note = $('b-note');
  table.replaceChildren();
  note.textContent = 'Loading...';
  try {
    const rows = await getJson('/api/leaderboard?limit=20');
    note.textContent = rows.length ? '' : 'No matches played yet.';
    if (!rows.length) return;
    table.appendChild(row('th', ['#', 'Name', 'Wins', 'Win %', 'Matches', 'Pushes']));
    rows.forEach((r, i) => {
      const tr = row('td', [i + 1, r.name, r.wins, `${Math.round((100 * r.wins) / r.matches)}%`, r.matches, r.pushes]);
      if (r.playerId === lobby.clientId) tr.classList.add('me');
      table.appendChild(tr);
    });
  } catch {
    note.textContent = 'Stats service unavailable.';
  }
}

function hideScreens() {
  $('menu').classList.add('hidden');
  $('queue').classList.add('hidden');
}

function joinFromMenu(solo) {
  const name = $('m-name').value.trim();
  if (name.length < 3 || name.length > 16) {
    $('m-error').textContent = 'Name must be 3-16 characters';
    return;
  }
  $('m-error').textContent = '';
  lobby.join(name, solo);
}

$('m-name').value = lobby.savedName();
$('m-play').onclick = () => joinFromMenu(false);
$('m-solo').onclick = () => joinFromMenu(true);
$('m-name').onkeydown = (e) => {
  if (e.key === 'Enter') joinFromMenu(false);
};
$('q-cancel').onclick = () => {
  lobby.cancel();
  showMenu();
};
$('o-again').onclick = () => {
  leaveMatch();
  lobby.again();
};
$('o-menu').onclick = () => showMenu();
$('m-board').onclick = () => showStats();
$('b-close').onclick = () => $('board').classList.add('hidden');
showMenu();
