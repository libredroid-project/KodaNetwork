/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
/*
 * KodaDash dashboard logic.
 *
 * no framework and no build step, just one classic script on the api() helper.
 * the console talks to the server over SSE and reconnects on its own without losing
 * lines (the server sends "id:" per line, the browser resumes via Last-Event-ID).
 */
'use strict';

var state = {
    token: null,
    password: null,
    baseUrl: '',
    connected: false,
    currentTab: 'overview',
    currentPath: '',
    statsTimer: null,
    console: {
        source: null,
        lines: {},
        lastIndex: -1,
        maxDom: 1000,
        level: 'ALL',
        search: '',
        matchIndex: -1,
        matches: [],
        follow: true
    },
    history: [],
    historyPos: -1,
    players: [],
    settings: null,
    settingsDirty: {},
    modSources: { modrinth: true, curseforge: false },
    suggestions: { commands: [], players: [], arguments: {} },
    completion: { base: '', list: [], index: -1 },
    editor: { instance: null, ready: false, loading: false, pending: null, file: null },
    stats: { tps: [], ram: [] },
    serverAction: { pending: false },
    needsPassword: false
};

/* ------------------------------------------------------------------ helpers */

function $(id) { return document.getElementById(id); }

function escapeHtml(value) {
    return String(value == null ? '' : value)
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

/** "SURVIVAL" / "survival" -> "Survival"; the interface does not shout. */
function titleCase(value) {
    var s = String(value == null ? '' : value).toLowerCase();
    return s ? s.charAt(0).toUpperCase() + s.slice(1) : s;
}

function formatBytes(bytes) {
    if (bytes == null || isNaN(bytes)) return '--';
    var units = ['B', 'KB', 'MB', 'GB'];
    var i = 0, v = Number(bytes);
    while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
    return (i === 0 ? v : v.toFixed(1)) + ' ' + units[i];
}

/** the stats API reports memory in megabytes, not bytes, so this is no formatBytes */
function formatMegabytes(mb) {
    if (mb == null || isNaN(mb)) return '--';
    var v = Number(mb);
    if (v >= 1024) return (v / 1024).toFixed(1) + ' GB';
    return Math.round(v) + ' MB';
}

function formatUptime(ms) {
    if (ms == null || isNaN(ms) || ms < 0) return '--';
    var s = Math.floor(ms / 1000);
    var d = Math.floor(s / 86400), h = Math.floor((s % 86400) / 3600),
        m = Math.floor((s % 3600) / 60), sec = s % 60;
    if (d > 0) return d + 'd ' + h + 'h ' + m + 'm';
    if (h > 0) return h + 'h ' + m + 'm';
    if (m > 0) return m + 'm ' + sec + 's';
    return sec + 's';
}

function formatTime(ms) {
    var d = new Date(ms);
    function pad(n) { return String(n).length < 2 ? '0' + n : String(n); }
    return pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
}

function showToast(message, kind) {
    var el = document.createElement('div');
    el.className = 'toast' + (kind ? ' ' + kind : '');
    el.textContent = message;
    $('toast-container').appendChild(el);
    setTimeout(function () {
        el.classList.add('out');
        setTimeout(function () { el.remove(); }, 220);
    }, 3200);
}

/** spins the refresh icon while a tab reload is in flight */
function withSpinner(button, task) {
    var icon = button ? button.querySelector('.icon') : null;
    if (button) button.disabled = true;
    if (icon) icon.classList.add('spin');
    function done() {
        if (icon) icon.classList.remove('spin');
        if (button) button.disabled = false;
    }
    try {
        var result = task();
        if (result && typeof result.then === 'function') return result.then(done, done);
    } catch (e) {
        done();
        throw e;
    }
    done();
    return result;
}

/** turns minecraft legacy color codes into coloured spans */
function parseMinecraftColors(text) {
    if (text == null) return '';
    var parts = String(text).split(/(\u00a7[0-9a-fk-or])/i);
    var html = '';
    var cls = '';
    for (var i = 0; i < parts.length; i++) {
        var part = parts[i];
        if (/^\u00a7[0-9a-f]$/i.test(part)) { cls = 'mc-' + part[1].toLowerCase(); continue; }
        if (/^\u00a7[kl-or]$/i.test(part)) {
            var code = part[1].toLowerCase();
            if (code === 'r') { cls = ''; continue; }
            var extra = { l: 'mc-l', o: 'mc-o', n: 'mc-n', m: 'mc-m', k: '' }[code];
            if (extra) html += '<span class="' + extra + '">';
            continue;
        }
        html += cls ? '<span class="' + cls + '">' + escapeHtml(part) + '</span>' : escapeHtml(part);
    }
    return html;
}

/**
 * the server console speaks ANSI SGR (Paper renders its section-sign colors that way),
 * so map the codes we know onto the minecraft codes above and throw the rest away -
 * a control sequence must never reach the visible output.
 */
function parseConsoleText(text) {
    if (text == null) return '';
    var ansiToSection = {
        0: '\u00a7r', 39: '\u00a7r', 49: '\u00a7r',
        1: '\u00a7l', 4: '\u00a7n',
        30: '\u00a70', 31: '\u00a7c', 32: '\u00a7a', 33: '\u00a7e',
        34: '\u00a79', 35: '\u00a7d', 36: '\u00a7b', 37: '\u00a7f',
        90: '\u00a78', 91: '\u00a7c', 92: '\u00a7a', 93: '\u00a7e',
        94: '\u00a79', 95: '\u00a7d', 96: '\u00a7b', 97: '\u00a7f'
    };
    var converted = String(text).replace(/\u001b\[([0-9;]*)m/g, function (match, codes) {
        var out = '';
        codes.split(';').forEach(function (code) {
            var mapped = ansiToSection[code === '' ? 0 : parseInt(code, 10)];
            if (mapped) out += mapped;
        });
        return out;
    });
    converted = converted.replace(/\u001b\[[0-9;?]*[A-Za-z]/g, '').replace(/\u001b./g, '');
    return parseMinecraftColors(converted);
}

/* --------------------------------------------------------------------- api */

/** token as a query parameter - <img> and window.open cannot send headers */
function authQuery() {
    var query = 'token=' + encodeURIComponent(state.token);
    if (state.password) query += '&password=' + encodeURIComponent(state.password);
    return query;
}

function api(path, options) {
    var opts = Object.assign({ method: 'GET' }, options || {});
    opts.headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
    if (state.token) opts.headers['Authorization'] = 'Bearer ' + state.token;
    if (state.password) opts.headers['X-Dashboard-Password'] = state.password;
    if (opts.body && typeof opts.body !== 'string') opts.body = JSON.stringify(opts.body);

    return fetch(state.baseUrl + path, opts).then(function (res) {
        return res.text().then(function (text) {
            var data = null;
            if (text) { try { data = JSON.parse(text); } catch (e) { data = { raw: text }; } }
            if (!res.ok) {
                var message = (data && (data.error || data.message)) || ('HTTP ' + res.status);
                var error = new Error(message);
                error.status = res.status;
                throw error;
            }
            return data;
        });
    });
}

/* ------------------------------------------------------------------- login */

function doLogin() {
    var token = $('token-input').value.trim();
    var password = $('password-input').value;
    var errorEl = $('login-error');
    var btn = $('login-btn');
    errorEl.textContent = '';

    if (!token) { errorEl.textContent = 'Please paste your access token.'; return; }

    btn.disabled = true;
    btn.textContent = 'Connecting...';
    var previousToken = state.token, previousPassword = state.password;
    state.token = token;
    state.password = password || null;

    api('/api/auth', { method: 'POST', body: { token: token, password: password || undefined } })
        .then(function (data) {
            sessionStorage.setItem('kodaDashToken', token);
            if (password) sessionStorage.setItem('kodaDashPassword', password);
            else sessionStorage.removeItem('kodaDashPassword');
            $('server-name').textContent = (data && data.serverName) || 'Server';
            $('mobile-title').textContent = (data && data.serverName) || 'KodaDash';
            enterDashboard();
        })
        .catch(function (e) {
            state.token = previousToken;
            state.password = previousPassword;
            if (/password/i.test(e.message)) {
                state.needsPassword = true;
                $('password-group').classList.remove('hidden');
                errorEl.textContent = 'This dashboard needs its secondary password.';
            } else {
                errorEl.textContent = e.message;
            }
        })
        .then(function () {
            btn.disabled = false;
            btn.textContent = 'Connect';
        });
}

function enterDashboard() {
    $('login-screen').style.display = 'none';
    $('app').classList.add('ready');
    state.connected = true;
    loadCapabilities().then(function () {
        switchTab(state.currentTab || 'overview');
    });
    startStatsPolling();
    connectConsole();
    loadServerActionState();
    loadServerIdentity();
    loadSuggestions();
}

/**
 * older dashboards (the mod until this round) only serve a subset of the tabs.
 * /api/capabilities says what exists; anything reported as false is hidden instead of
 * opening an empty panel.
 */
function loadCapabilities() {
    return api('/api/capabilities').then(function (caps) {
        state.capabilities = caps || {};
        applyCapabilities(state.capabilities);
    }).catch(function () {
        // no route: the full plugin dashboard, keep everything visible
        state.capabilities = null;
    });
}

function applyCapabilities(caps) {
    if (!caps) return;
    var map = { overview: 'server', console: 'console', players: 'players', files: 'files', mods: 'mods', plugins: 'plugins', settings: 'settings' };
    var items = document.querySelectorAll('[data-tab]');
    for (var i = 0; i < items.length; i++) {
        var tab = items[i].getAttribute('data-tab');
        var key = map[tab];
        if (!key) continue;
        // mods is opt-in: only servers that actually have a mods folder show it
        var supported = key === 'mods' ? caps.mods === true : caps[key] !== false;
        items[i].style.display = supported ? '' : 'none';
        if (!supported && state.currentTab === tab) state.currentTab = 'overview';
    }
    var footer = document.querySelectorAll('[data-footer-tab]');
    for (var j = 0; j < footer.length; j++) {
        var footerTab = footer[j].getAttribute('data-footer-tab');
        var footerKey = map[footerTab];
        if (footerKey && caps[footerKey] === false) footer[j].style.display = 'none';
    }
    // the mod cannot restart or stop the server, those actions stay in the app
    if (caps.serverActions === false) {
        var heroRestart = $('hero-restart');
        var heroStop = $('hero-stop');
        if (heroRestart) heroRestart.style.display = 'none';
        if (heroStop) heroStop.style.display = 'none';
        var btnRestart = $('btn-restart');
        var btnStop = $('btn-stop');
        if (btnRestart) btnRestart.style.display = 'none';
        if (btnStop) btnStop.style.display = 'none';
    }
}

function signOut() {
    if (state.console.source) { try { state.console.source.close(); } catch (e) {} }
    state.console.source = null;
    state.token = null;
    state.password = null;
    state.connected = false;
    sessionStorage.removeItem('kodaDashToken');
    sessionStorage.removeItem('kodaDashPassword');
    if (state.statsTimer) clearInterval(state.statsTimer);
    $('app').classList.remove('ready');
    $('login-screen').style.display = '';
    $('token-input').value = '';
    setConnectionStatus('Not connected', '');
}

function setConnectionStatus(text, cls) {
    var label = $('status-text');
    label.textContent = text;
    label.className = 'sidebar-status-title' + (cls ? ' ' + cls : '');
    $('status-dot').className = 'status-dot' + (cls ? ' ' + cls : '');
}

/** the vanilla server-icon.png, delivered as base64 by /api/server */
function applyServerIcon(icon) {
    var img = $('server-icon');
    var dot = $('status-dot');
    if (!img || !dot) return;
    if (icon) {
        img.src = 'data:image/png;base64,' + icon;
        img.classList.remove('hidden');
        dot.classList.add('hidden');
    } else {
        img.removeAttribute('src');
        img.classList.add('hidden');
        dot.classList.remove('hidden');
    }
}

function loadServerIdentity() {
    api('/api/server').then(function (d) {
        applyServerIcon(d && d.icon);
        if (d && d.name) $('server-name').textContent = d.name;
    }).catch(function () {});
}

/* -------------------------------------------------------------------- tabs */

/** spring the website-style glass highlight to the active sidebar item */
function positionNavHighlight() {
    var highlight = $('nav-highlight');
    if (!highlight) return;
    var active = document.querySelector('.nav-item.active[data-tab]');
    if (!active || !$('app').classList.contains('ready')) {
        highlight.style.opacity = '0';
        return;
    }
    highlight.style.transform = 'translate3d(0,' + active.offsetTop + 'px,0)';
    highlight.style.height = active.offsetHeight + 'px';
    highlight.style.opacity = '1';
}

function switchTab(tab) {
    state.currentTab = tab;
    var items = document.querySelectorAll('.nav-item[data-tab]');
    for (var i = 0; i < items.length; i++) {
        items[i].classList.toggle('active', items[i].getAttribute('data-tab') === tab);
    }
    var sections = document.querySelectorAll('.tab-content');
    for (var j = 0; j < sections.length; j++) sections[j].classList.remove('active');
    var section = $('tab-' + tab);
    if (section) section.classList.add('active');
    closeSidebar();
    window.requestAnimationFrame(positionNavHighlight);

    if (tab === 'overview') loadOverview();
    else if (tab === 'players') loadPlayers();
    else if (tab === 'files') { loadFiles(state.currentPath); preloadEditor(); }
    else if (tab === 'mods') loadMods();
    else if (tab === 'plugins') loadPlugins();
    else if (tab === 'settings') { loadSettings(); loadMcp(); }
}

function openSidebar() { $('sidebar').classList.add('open'); $('scrim').classList.add('open'); }
function closeSidebar() { $('sidebar').classList.remove('open'); $('scrim').classList.remove('open'); }
function toggleSidebar() {
    if (window.matchMedia('(max-width: 900px)').matches) {
        openSidebar();
        return;
    }
    $('app').classList.toggle('sidebar-collapsed');
    window.setTimeout(positionNavHighlight, 260);
}

/* ---------------------------------------------------------------- overview */

function startStatsPolling() {
    if (state.statsTimer) clearInterval(state.statsTimer);
    state.statsTimer = setInterval(function () {
        if (state.currentTab === 'overview') loadOverview();
    }, 3000);
}

function loadOverview() {
    api('/api/server').then(function (d) {
        var tps = Array.isArray(d.tps) ? d.tps : [];
        var tpsNow = tps.length ? tps[0] : null;
        $('stat-tps').textContent = tpsNow != null ? Number(tpsNow).toFixed(2) : '--';
        $('stat-tps-foot').textContent = tps.length > 1
            ? '1m ' + Number(tps[0]).toFixed(2) + ' / 5m ' + Number(tps[1]).toFixed(2) + (tps[2] != null ? ' / 15m ' + Number(tps[2]).toFixed(2) : '')
            : 'ticks per second';

        var maxRam = (d.ram && d.ram.max) || d.maxRam || 0;
        var usedRam = d.usedRam != null ? d.usedRam : 0;
        var pct = maxRam > 0 ? Math.min(100, Math.round(usedRam / maxRam * 100)) : 0;
        $('stat-ram').textContent = maxRam > 0 ? pct + '%' : '--';
        $('stat-ram-foot').textContent = maxRam > 0 ? formatMegabytes(usedRam) + ' of ' + formatMegabytes(maxRam) : 'of allocated';
        $('stat-ram-bar').style.width = pct + '%';

        var online = (d.players && d.players.online) || 0;
        var maxPlayers = (d.players && d.players.max) || d.maxPlayers || 0;
        $('stat-players').textContent = online + (maxPlayers ? ' / ' + maxPlayers : '');
        $('stat-players-foot').textContent = online === 1 ? 'player online' : 'players online';
        var badge = $('player-count-badge');
        badge.textContent = online;
        badge.classList.toggle('hidden', online === 0);
        var statBadge = $('stat-players-badge');
        statBadge.textContent = online;
        statBadge.classList.toggle('hidden', online === 0);

        // overview shows who is online too - names and heads, not just a number
        var peek = $('player-peek');
        peek.innerHTML = (state.players || []).slice(0, 8).map(function (p) {
            return '<img class="peek-avatar" src="https://mc-heads.net/avatar/'
                + encodeURIComponent(p.name) + '/32" alt="' + escapeHtml(p.name) + '" title="' + escapeHtml(p.name) + '">';
        }).join('');
        renderOverviewPlayers();

        $('stat-uptime').textContent = formatUptime(d.uptime);
        loadMetrics(false);

        $('info-version').textContent = d.version || '--';
        $('info-motd').innerHTML = parseMinecraftColors(d.motd || '--');
        $('info-world').textContent = d.worldName || '--';
        $('info-gamemode').textContent = titleCase(d.gamemode || '--');
        $('info-difficulty').textContent = titleCase(d.difficulty || '--');
        $('info-onlinemode').textContent = d.onlineMode ? 'yes' : 'no';
        $('info-port').textContent = d.port || '--';
        var footerVersion = $('footer-version');
        if (footerVersion) footerVersion.textContent = 'KodaDash on ' + (d.name || 'server') + ' ' + (d.version || '');

        // the hero card: quick answer to "is everything fine?"
        var pill = $('hero-status');
        var pending = state.serverAction && state.serverAction.pending;
        var heroState = pending ? 'pending' : (state.connected ? 'online' : 'offline');
        pill.className = 'status-pill ' + heroState;
        $('hero-status-text').textContent = pending ? 'Action pending'
            : (state.connected ? 'Online' : 'Offline');
        $('hero-motd').textContent = String(d.motd || d.name || 'Server').replace(/\u00a7./g, '');
        $('hero-version').textContent = d.version || '';
        $('hero-players').textContent = online + (maxPlayers ? ' / ' + maxPlayers : ' players');
        $('hero-uptime').textContent = 'up ' + formatUptime(d.uptime);
        var address = state.baseUrl ? state.baseUrl.replace(/^https?:\/\//, '') : (window.location.host || '');
        $('hero-address-text').textContent = address || 'local';
        applyServerIcon(d.icon);

        pushHistory('tps', tpsNow);
        pushHistory('ram', maxRam > 0 ? pct : null);
        if (!state.deviceLoaded || Date.now() - state.deviceLoaded > 30000) {
            state.deviceLoaded = Date.now();
            loadDeviceInfo();
        }
        refreshPlayersIfStale(6000);
    }).catch(function (e) {
        if (e.status === 401) handleUnauthorized();
    });
}

/** host details: the android device (filled in by the app) plus the system the JVM runs on */
/** android thermal status (0 = none, higher = more throttling) */
function thermalLabel(status) {
    if (status == null) return null;
    var labels = ['normal', 'light', 'moderate', 'severe', 'critical', 'emergency', 'shutdown'];
    return labels[status] || ('level ' + status);
}

function loadDeviceInfo() {
    api('/api/device').then(function (d) {
        var device = d.device || {};
        var system = d.system || {};
        var memory = d.memory || {};
        var disk = d.disk || {};
        var runtime = d.runtime || {};

        function mb(value) { return value == null ? null : formatMegabytes(value); }
        function gb(value) {
            if (value == null) return null;
            // small folders read better in MB than as "0 GB"
            return value < 1 ? Math.max(1, Math.round(value * 1024)) + ' MB' : value + ' GB';
        }

        var deviceRows = [
            ['Model', device.model], ['Manufacturer', device.manufacturer || device.brand],
            ['Android', device.android], ['API level', device.sdk],
            ['Device RAM', mb(device.totalRamMb)],
            ['Battery', device.batteryPct != null ? device.batteryPct + ' %' + (device.charging ? ' (charging)' : '') : null],
            ['Storage', device.storageFreeGb != null ? gb(device.storageFreeGb) + ' free of ' + gb(device.storageTotalGb) : null],
            ['Thermal', thermalLabel(device.thermalStatus)]
        ].filter(function (row) { return row[1] != null && row[1] !== ''; });

        $('device-device').innerHTML = deviceRows.length
            ? deviceRows.map(function (row) { return infoRow(row[0], row[1]); }).join('')
            : '<div class="muted small">No device details reported by the app yet.</div>';

        // android hides /proc/cpuinfo and /proc/loadavg from apps, so the CPU falls back
        // to whatever SoC the app reports, and rows without data are dropped entirely
        var cpu = system.cpuModel || (device.soc && device.soc.trim()) || device.hardware || null;
        var systemRows = [
            infoRow('Platform', system.os + ' / ' + system.arch),
            cpu ? infoRow('CPU', cpu) : '',
            system.cores ? infoRow('Cores', system.cores) : '',
            system.loadAvg && system.loadAvg.length ? infoRow('Load (1m)', Number(system.loadAvg[0]).toFixed(2)) : ''
        ].filter(Boolean);
        $('device-system').innerHTML = systemRows.join('');

        $('device-memory').innerHTML = [
            infoRow('System RAM', memory.totalMb ? mb(memory.totalMb) + ' total' : '--'),
            infoRow('Available', mb(memory.availableMb)),
            infoRow('Server heap', mb(memory.jvmUsedMb) + ' of ' + mb(memory.jvmMaxMb))
        ].join('');

        $('device-disk').innerHTML = [
            infoRow('Storage', disk.totalGb != null ? gb(disk.totalGb) + ' total' : '--'),
            infoRow('Free', gb(disk.freeGb)),
            infoRow('Server folder', disk.serverDirGb != null ? gb(disk.serverDirGb) : '--')
        ].join('');

        var kernel = String(system.kernel || '');
        $('device-runtime').innerHTML = [
            infoRow('Java', runtime.java), infoRow('VM', runtime.jvm),
            infoRow('Uptime', formatUptime(runtime.uptimeMs)), infoRow('Threads', runtime.threads),
            kernel ? infoRow('Kernel', kernel.split(' ').slice(0, 3).join(' ')) : ''
        ].filter(Boolean).join('');

        $('device-kernel').textContent = system.kernel || '';
    }).catch(function () { /* older builds have no such route, so the panel stays empty */ });
}

/** the player list on the overview (name, world, gamemode, health) */
function renderOverviewPlayers() {
    var container = $('overview-players');
    if (!container) return;
    var players = state.players || [];
    if (!players.length) {
        container.innerHTML = '<div class="empty-state">'
            + '<div class="empty-icon"><svg class="icon"><use href="icons.svg#i-group"></use></svg></div>'
            + '<div>Nobody is playing right now</div>'
            + '<div class="empty-hint">Players show up here as soon as they join</div></div>';
        return;
    }
    container.innerHTML = players.slice(0, 8).map(function (p, index) {
        var health = Math.max(0, Math.min(20, Number(p.health != null ? p.health : 20)));
        var pct = Math.round(health / 20 * 100);
        return '<div class="player-row" data-overview-player="' + index + '" style="cursor:pointer">'
            + '<img src="https://mc-heads.net/avatar/' + encodeURIComponent(p.name) + '/32" alt="">'
            + '<div><div class="name">' + escapeHtml(p.name) + (p.isOp ? ' <span class="badge badge-warn">Op</span>' : '') + '</div>'
            + '<div class="meta">' + escapeHtml(p.gamemode || '') + ' - ' + escapeHtml(p.world || '') + '</div></div>'
            + '<span class="spacer"></span>'
            + '<span class="badge ' + (pct > 50 ? 'badge-ok' : pct > 25 ? 'badge-warn' : 'badge-error') + '">'
            + (p.health != null ? Math.round(health) + ' HP' : '') + '</span>'
            + '</div>';
    }).join('');
    var rows = container.querySelectorAll('[data-overview-player]');
    for (var i = 0; i < rows.length; i++) {
        rows[i].addEventListener('click', function () {
            var idx = parseInt(this.getAttribute('data-overview-player'), 10);
            switchTab('players');
            setTimeout(function () { openPlayerModal(idx); }, 400);
        });
    }
}

/** last few console lines on the overview - gives the page some life and saves a tab switch */
function renderConsolePeek() {
    var container = $('overview-console');
    if (!container) return;
    var lines = Object.keys(state.console.lines)
        .map(function (key) { return state.console.lines[key]; })
        .filter(function (el) { return el && el.parentElement; })
        .slice(-4);
    if (!lines.length) {
        container.innerHTML = '<div class="line">Waiting for output...</div>';
        return;
    }
    container.innerHTML = lines.map(function (el) {
        var ts = el.querySelector('.ts');
        var level = el.querySelector('.lvl');
        var msg = el.querySelector('.msg');
        return '<div class="line">'
            + (ts ? '<span class="ts">' + escapeHtml(ts.textContent) + '</span> ' : '')
            + (level ? '<span class="lvl ' + (level.className.split(' ')[1] || 'log-info') + '">' + escapeHtml(level.textContent) + '</span> ' : '')
            + (msg ? msg.innerHTML : '') + '</div>';
    }).join('');
}

function pushHistory(kind, value) {
    var arr = state.stats[kind];
    if (value == null || isNaN(value)) return;
    arr.push(Number(value));
    while (arr.length > 60) arr.shift();
}

function drawSparkline(canvasId, values, max, color) {
    var canvas = $(canvasId);
    if (!canvas || !canvas.getContext) return;
    var ctx = canvas.getContext('2d');
    var w = canvas.width, h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    if (values.length < 2) return;

    // keep the curve off the edges so a constant value reads as a line, not a filled block
    var pad = 4;
    var usable = h - pad * 2;
    var step = w / (values.length - 1);
    var stroke = color === 'var(--brand)' ? '#FF6A00' : '#FF8C38';
    var flat = values.every(function (v) { return v === values[0]; });

    ctx.beginPath();
    for (var i = 0; i < values.length; i++) {
        var x = i * step;
        var ratio = Math.max(0, Math.min(1, values[i] / max));
        var y = pad + usable - ratio * usable;
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = stroke;
    ctx.lineWidth = 2;
    ctx.lineJoin = 'round';
    ctx.stroke();

    if (!flat) {
        ctx.lineTo(w, h);
        ctx.lineTo(0, h);
        ctx.closePath();
        ctx.globalAlpha = 0.12;
        ctx.fillStyle = stroke;
        ctx.fill();
        ctx.globalAlpha = 1;
    }
}

/* --------------------------------------------------------- server actions */

function loadServerActionState() {
    api('/api/server-action').then(function (d) {
        var enabled = d.enabled !== false;
        state.serverAction = { pending: !!d.pending, action: d.action, seconds: d.seconds };
        $('btn-restart').disabled = !enabled;
        $('btn-stop').disabled = !enabled || d.allowStop === false;
        $('btn-cancel-action').classList.toggle('hidden', !d.pending);
        if (d.pending) {
            $('action-status').textContent = 'A ' + d.action + ' is scheduled in ' + d.seconds + ' seconds.';
        } else if (!enabled) {
            $('action-status').textContent = 'Server actions are disabled in the KodaDash config.';
        } else {
            $('action-status').textContent = 'Restart or shut down the server with a countdown for all players.';
        }
    }).catch(function () { /* older builds do not have this route */ });
}

function triggerServerAction(action) {
    var labels = { restart: 'restart the server', stop: 'shut down the server' };
    confirmDialog('Confirm ' + action, 'Do you really want to ' + labels[action] + '? All players are notified with a countdown.', false)
        .then(function (ok) {
            if (!ok) return;
            return api('/api/server-action', { method: 'POST', body: { action: action } })
                .then(function (d) {
                    showToast(action + ' scheduled in ' + d.seconds + 's', 'ok');
                    loadServerActionState();
                })
                .catch(function (e) { showToast(e.message, 'err'); });
        });
}

/* ---------------------------------------------------------------- console */

/** command and player names for the TAB completion of the console input */
function loadSuggestions() {
    api('/api/console/commands').then(function (d) {
        state.suggestions.commands = d.commands || [];
        state.suggestions.players = d.players || [];
        state.suggestions.arguments = d.arguments || {};
    }).catch(function () { /* older builds do not have this route */ });
}

/**
 * shell-like completion: TAB asks the server for the same suggestions a local Minecraft
 * console would give (brigadier arguments, subcommands, item/entity ids, plugin TabCompleters),
 * then cycles them. Shift+TAB walks back. Repeated TABs reuse the current list.
 */
function completeConsoleInput(input, backwards) {
    var text = input.value;
    var cursor = input.selectionStart == null ? text.length : input.selectionStart;
    var before = text.slice(0, cursor);
    var slash = before.charAt(0) === '/';
    var token = (before.match(/[^\s]*$/) || [''])[0];
    var isCommand = before.trim().indexOf(' ') < 0;
    var prefix = token.toLowerCase();
    var cycleKey = prefix + '|' + (isCommand ? 'cmd' : 'arg');

    if (state.completion.base === cycleKey && state.completion.list.length) {
        cycleCompletion(input, backwards, text, cursor, token);
        return;
    }

    var url = '/api/console/complete?input=' + encodeURIComponent(before)
        + '&cursor=' + cursor + '&limit=60';
    api(url).then(function (d) {
        var list = (d.suggestions || []).map(function (entry) {
            return typeof entry === 'string' ? entry : entry.text;
        }).filter(function (value) { return value && value.length; });
        if (!list.length) return;
        // the endpoint strips the leading slash, the input keeps it
        var offset = slash ? 1 : 0;
        state.completion = {
            base: cycleKey, list: list, index: -1,
            from: typeof d.from === 'number' ? d.from + offset : null,
            to: typeof d.to === 'number' ? d.to + offset : null
        };
        appendLocalLine('  ' + list.join('   '), 'cmd-hint');
        cycleCompletion(input, backwards, text, cursor, token);
    }).catch(function () {
        localCompleteConsoleInput(input, backwards);
    });
}

/** applies the next candidate to the token range returned by the server. */
function cycleCompletion(input, backwards, text, cursor, token) {
    var total = state.completion.list.length;
    state.completion.index = (state.completion.index + (backwards ? -1 : 1) + total) % total;
    var choice = state.completion.list[state.completion.index];
    var from = state.completion.from == null ? cursor - token.length : state.completion.from;
    var to = state.completion.to == null ? cursor : state.completion.to;
    if (from < 0) from = 0;
    if (to < from) to = from;
    var head = text.slice(0, from);
    var tail = text.slice(to);
    if (choice.indexOf(' ') >= 0) choice = '"' + choice + '"';
    input.value = head + choice + tail;
    var caret = (head + choice).length;
    input.setSelectionRange(caret, caret);
}

/** offline/old-plugin fallback: the previously loaded command and player list. */
function localCompleteConsoleInput(input, backwards) {
    var text = input.value;
    var cursor = input.selectionStart == null ? text.length : input.selectionStart;
    var before = text.slice(0, cursor);
    var slash = before.charAt(0) === '/';
    var match = slash ? before.substring(1) : before;
    var token = (match.match(/[^\s]*$/) || [''])[0];
    var isCommand = match.trim().indexOf(' ') < 0;
    var prefix = token.toLowerCase();

    var candidates;
    if (isCommand) {
        candidates = state.suggestions.commands.filter(function (name) {
            return name.toLowerCase().indexOf(prefix) === 0;
        });
    } else {
        var command = match.trim().split(/\s+/)[0].toLowerCase();
        var hint = state.suggestions.arguments[command] || [];
        var names = state.suggestions.players.slice();
        candidates = names.concat(hint).filter(function (value) {
            return value.toLowerCase().indexOf(prefix) === 0;
        });
    }
    candidates = candidates.filter(function (value, index, all) { return all.indexOf(value) === index; }).sort();

    if (!candidates.length) return;

    var cycleKey = prefix + '|' + (isCommand ? 'cmd' : 'arg');
    if (state.completion.base !== cycleKey) {
        state.completion = { base: cycleKey, list: candidates, index: -1, from: null, to: null };
        appendLocalLine('  ' + candidates.join('   '), 'cmd-hint');
    }
    cycleCompletion(input, backwards, text, cursor, token);
}

/** jump back to the newest output and re-enable following */
function scrollConsoleToBottom() {
    var out = $('console-output');
    out.scrollTop = out.scrollHeight;
    state.console.follow = true;
    $('follow-toggle').classList.add('selected');
}

/** following pauses while the user reads older lines - like every good log viewer */
function bindConsoleFollowPause() {
    var out = $('console-output');
    out.addEventListener('scroll', function () {
        var atBottom = out.scrollHeight - out.scrollTop - out.clientHeight < 24;
        if (atBottom && !state.console.follow) {
            state.console.follow = true;
            $('follow-toggle').classList.add('selected');
        } else if (!atBottom && state.console.follow) {
            state.console.follow = false;
            $('follow-toggle').classList.remove('selected');
        }
    });
}


function connectConsole() {
    var cfg = state.console;
    if (cfg.source) { try { cfg.source.close(); } catch (e) {} cfg.source = null; }

    var url = state.baseUrl + '/api/console/stream?' + authQuery();

    var source = new EventSource(url);
    cfg.source = source;

    source.onopen = function () { setConnectionStatus('Online', 'connected'); };
    source.onerror = function () {
        // EventSource reconnects on its own, the server resumes from Last-Event-ID
        setConnectionStatus('Reconnecting...', 'reconnecting');
    };
    source.onmessage = function (event) {
        setConnectionStatus('Online', 'connected');
        var data;
        try { data = JSON.parse(event.data); } catch (e) { return; }
        appendConsoleLine(data);
    };
}

function appendConsoleLine(line) {
    var cfg = state.console;
    var index = typeof line.index === 'number' ? line.index : (cfg.lastIndex + 1);
    if (cfg.lines[index]) return;                    // already rendered (backfill overlap)

    var el = document.createElement('div');
    el.className = 'console-line';
    el.setAttribute('data-index', index);
    var level = String(line.level || 'INFO').toUpperCase();
    el.setAttribute('data-level', level);
    var ts = line.timestamp ? formatTime(line.timestamp) : '';
    var levelClass = level.indexOf('ERROR') >= 0 ? 'log-error'
        : level.indexOf('WARN') >= 0 ? 'log-warn' : 'log-info';

    el.innerHTML = '<span class="ts">[' + escapeHtml(ts) + ']</span>'
        + '<span class="lvl ' + levelClass + '">[' + escapeHtml(level) + ']</span>'
        + '<span class="msg">' + parseConsoleText(line.message) + '</span>';

    var out = $('console-output');
    out.appendChild(el);
    while (out.childElementCount > cfg.maxDom) {
        var first = out.firstElementChild;
        if (!first) break;
        delete cfg.lines[first.getAttribute('data-index')];
        first.remove();
    }
    cfg.lines[index] = el;
    cfg.lastIndex = Math.max(cfg.lastIndex, index);
    if (state.currentTab === 'overview' && !cfg.peekTimer) {
        cfg.peekTimer = setTimeout(function () { cfg.peekTimer = null; renderConsolePeek(); }, 700);
    }
    applyFilterTo(el);
    if (cfg.follow) out.scrollTop = out.scrollHeight;
}

function appendLocalLine(text, cls) {
    var out = $('console-output');
    var el = document.createElement('div');
    el.className = 'console-line ' + (cls || 'cmd-echo');
    el.setAttribute('data-level', 'SYSTEM');
    el.innerHTML = parseConsoleText(text);
    out.appendChild(el);
    while (out.childElementCount > state.console.maxDom) {
        var first = out.firstElementChild;
        if (!first) break;
        delete state.console.lines[first.getAttribute('data-index')];
        first.remove();
    }
    if (state.console.follow) out.scrollTop = out.scrollHeight;
}

/** apply the current level filter to one line */
function applyFilterTo(el) {
    var level = state.console.level;
    var visible = true;
    if (level !== 'ALL') {
        var l = el.getAttribute('data-level') || '';
        if (level === 'INFO') visible = l.indexOf('ERROR') < 0 && l.indexOf('WARN') < 0;
        else if (level === 'WARN') visible = l.indexOf('WARN') >= 0;
        else if (level === 'ERROR') visible = l.indexOf('ERROR') >= 0;
    }
    el.classList.toggle('filtered', !visible);
}

function queryConsoleLines() {
    var out = $('console-output');
    var result = [];
    for (var i = 0; i < out.children.length; i++) {
        var el = out.children[i];
        if (el.classList.contains('console-line')) result.push(el);
    }
    return result;
}

function applyFilterToAll() {
    var lines = queryConsoleLines();
    for (var i = 0; i < lines.length; i++) applyFilterTo(lines[i]);
    if (state.console.search) runSearch();
}

function setConsoleLevel(level) {
    state.console.level = level;
    var chips = document.querySelectorAll('.chip[data-level]');
    for (var i = 0; i < chips.length; i++) {
        chips[i].classList.toggle('selected', chips[i].getAttribute('data-level') === level);
    }
    applyFilterToAll();
}

/* console search + navigation */
function runSearch() {
    var cfg = state.console;
    var term = cfg.search.trim().toLowerCase();
    cfg.matches = [];
    cfg.matchIndex = -1;
    var lines = queryConsoleLines();
    for (var i = 0; i < lines.length; i++) {
        var el = lines[i];
        var msg = el.querySelector('.msg');
        if (!msg) continue;
        if (msg.getAttribute('data-original') == null) msg.setAttribute('data-original', msg.innerHTML);
        var original = msg.getAttribute('data-original');
        if (!term) { msg.innerHTML = original; continue; }
        if (msg.textContent.toLowerCase().indexOf(term) >= 0) {
            msg.innerHTML = highlight(original, term);
            cfg.matches.push(el);
        } else {
            msg.innerHTML = original;
        }
    }
    $('search-count').textContent = '0/' + cfg.matches.length;
}

/** case-insensitive highlight that keeps the existing HTML tags intact */
function highlight(html, term) {
    return html.replace(/(<[^>]+>)|([^<]+)/g, function (match, tag, text) {
        if (tag) return tag;
        if (!text) return match;
        var lower = text.toLowerCase();
        var out = '', pos = 0, idx;
        while ((idx = lower.indexOf(term, pos)) >= 0) {
            out += text.slice(pos, idx) + '<mark>' + text.slice(idx, idx + term.length) + '</mark>';
            pos = idx + term.length;
        }
        return out + text.slice(pos);
    });
}

function jumpToMatch(delta) {
    var cfg = state.console;
    if (!cfg.matches.length) return;
    cfg.matchIndex = (cfg.matchIndex + delta + cfg.matches.length) % cfg.matches.length;
    var el = cfg.matches[cfg.matchIndex];
    if (el.classList.contains('filtered')) el.classList.remove('filtered');
    if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'smooth' });
    $('search-count').textContent = (cfg.matchIndex + 1) + '/' + cfg.matches.length;
}

function sendCommand(command) {
    if (!command || !command.trim()) return;
    var cmd = command.trim();
    appendLocalLine('> ' + cmd);
    state.history.push(cmd);
    if (state.history.length > 100) state.history.shift();
    try { localStorage.setItem('kodaDashHistory', JSON.stringify(state.history)); } catch (e) {}
    state.historyPos = state.history.length;
    api('/api/console/command', { method: 'POST', body: { command: cmd } })
        .then(function (d) { if (d && d.output) appendLocalLine(d.output); })
        .catch(function (e) {
            appendLocalLine('! ' + e.message, 'log-error');
            showToast(e.message, 'err');
        });
}

function downloadLog() {
    window.open(state.baseUrl + '/api/logs/download?' + authQuery(), '_blank');
}

function copyConsole() {
    var text = queryConsoleLines()
        .filter(function (el) { return !el.classList.contains('filtered'); })
        .map(function (el) { return el.textContent; }).join('\n');
    if (navigator.clipboard) {
        navigator.clipboard.writeText(text).then(function () {
            showToast('Output copied', 'ok');
        }).catch(function () { showToast('Clipboard blocked by the browser', 'err'); });
    } else {
        showToast('Clipboard not available', 'err');
    }
}

/* ---------------------------------------------------------------- players */

var lastPlayersFetch = 0;

/** the overview shows players as well, so both views share one fetch - at most every few seconds */
function refreshPlayersIfStale(maxAgeMs) {
    if (Date.now() - lastPlayersFetch < (maxAgeMs || 6000)) return;
    loadPlayers();
}

/** 3725 -> "1h 2m"; the leaderboard is a quick scan, not a stopwatch. */
function formatPlaytime(seconds) {
    var total = Math.max(0, Number(seconds) || 0);
    var hours = Math.floor(total / 3600);
    var minutes = Math.floor((total % 3600) / 60);
    return hours + 'h ' + minutes + 'm';
}

function loadPlaytime() {
    var list = $('playtime-list');
    if (!list) return;
    api('/api/players/playtime').then(function (d) {
        var items = (d.items || []).slice(0, 10);
        if (!items.length) {
            list.innerHTML = '<div class="empty-state">No playtime recorded yet</div>';
            return;
        }
        list.innerHTML = items.map(function (p, index) {
            return '<div class="player-row">'
                + '<div class="name">' + (index + 1) + '. ' + escapeHtml(p.name || '?') + '</div>'
                + '<div class="spacer"></div>'
                + '<div class="meta">' + formatPlaytime(p.seconds) + (p.sessions == null ? '' : ' - ' + p.sessions + ' sessions') + '</div>'
                + '</div>';
        }).join('');
    }).catch(function (e) {
        list.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function renderJoinRequests(items, nativePlugin) {
    var panel = $('join-requests');
    panel.replaceChildren();
    panel.classList.toggle('hidden', !items.length);
    items.forEach(function (request) {
        if (!/^[A-Za-z0-9_]{1,16}$/.test(request.name)) return;
        var row = document.createElement('div');
        row.className = 'card-title-row';
        row.textContent = request.name + ' wants to join';
        ['allow','reject'].forEach(function (action) {
            var button = document.createElement('button');
            button.className = 'btn btn-text btn-sm';
            button.textContent = action === 'allow' ? 'Add to whitelist' : 'Dismiss';
            button.onclick = function () {
                button.disabled = true;
                var path = nativePlugin ? '/api/console/command' : '/api/players/joinrequest';
                var body = nativePlugin ? {command: 'kodadash joinrequests ' + action + ' ' + request.name}
                    : {player: request.name, decision: action, at: request.at};
                api(path,{method:'POST',body:body}).then(function () {
                    row.remove(); panel.classList.toggle('hidden', !panel.childElementCount);
                    setTimeout(loadPlayers, 900);
                }).catch(function (e) { button.disabled = false; showToast(e.message,'err'); });
            };
            row.appendChild(button);
        });
        panel.appendChild(row);
    });
}

function loadPlayers() {
    var list = $('players-list');
    lastPlayersFetch = Date.now();
    loadPlaytime();
    // returns the promise so callers can re-render once the list is fresh
    return api('/api/players').then(function (d) {
        renderJoinRequests(d.joinRequests || [], !d.moddedRequests);
        state.players = d.players || [];
        var badge = $('player-count-badge');
        badge.textContent = state.players.length;
        badge.classList.toggle('hidden', state.players.length === 0);
        if (!state.players.length) {
            list.innerHTML = '<div class="empty-state">'
                + '<svg class="icon"><use href="icons.svg#i-group"></use></svg>'
                + '<div>No players online right now</div></div>';
            return;
        }
        list.innerHTML = state.players.map(function (p, i) { return playerCard(p, i); }).join('');
        bindPlayerCards(list);
        renderOverviewPlayers();
    }).catch(function (e) {
        list.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

/** coloured action button; "tone" picks one of the state colours used across the dashboard */
function actionButton(spec) {
    return '<button class="btn btn-tone-' + spec.tone + ' btn-sm"'
        + ' data-player-action="' + spec.action + '"'
        + (spec.altAction ? ' data-player-alt-action="' + spec.altAction + '"' : '')
        + (spec.state ? ' data-player-state="' + spec.state + '"' : '')
        + ' data-player-name="' + escapeHtml(spec.player) + '">'
        + '<svg class="icon icon-sm"><use href="icons.svg#' + spec.icon + '"></use></svg>'
        + escapeHtml(spec.label) + '</button>';
}

/**
 * the action set for one player. stateful things (OP, whitelist) are one button that flips
 * its label, colour and target action with the state - never two buttons next to each other.
 */
function playerActions(p) {
    return [
        { action: 'heal', label: 'Heal', tone: 'ok', icon: 'i-favorite', player: p.name },
        { action: 'feed', label: 'Feed', tone: 'ok', icon: 'i-restaurant', player: p.name },
        { action: 'gamemode', label: 'Gamemode', tone: 'neutral', icon: 'i-tune', player: p.name },
        { action: 'teleport', label: 'Teleport', tone: 'neutral', icon: 'i-open_in_new', player: p.name },
        { action: 'xp', label: 'Experience', tone: 'neutral', icon: 'i-star', player: p.name },
        { action: 'enderchest', label: 'Ender chest', tone: 'neutral', icon: 'i-label', player: p.name },
        { action: 'advancements', label: 'Reset progress', tone: 'warn', icon: 'i-wipe', player: p.name },
        // one button per stateful action: while it is on, the same button turns it off again
        p.isOp
            ? { action: 'op', altAction: 'deop', state: 'on', label: 'Remove Op', tone: 'warn', icon: 'i-star', player: p.name }
            : { action: 'op', state: 'off', label: 'Make Op', tone: 'primary', icon: 'i-star', player: p.name },
        p.isWhitelisted
            ? { action: 'whitelist', altAction: 'unwhitelist', state: 'on', label: 'Whitelisted', tone: 'ok', icon: 'i-shield', player: p.name }
            : { action: 'whitelist', state: 'off', label: 'Whitelist', tone: 'neutral', icon: 'i-shield', player: p.name },
        { action: 'message', label: 'Message', tone: 'neutral', icon: 'i-chat', player: p.name },
        { action: 'kick', label: 'Kick', tone: 'warn', icon: 'i-person_off', player: p.name },
        { action: 'ban', label: 'Ban', tone: 'error', icon: 'i-person_off', player: p.name },
        { action: 'kill', label: 'Kill', tone: 'error', icon: 'i-dangerous', player: p.name },
        { action: 'starve', label: 'Starve', tone: 'warn', icon: 'i-nofood', player: p.name },
        { action: 'wipe', label: 'Wipe data', tone: 'error', icon: 'i-wipe', player: p.name }
    ];
}

function playerCard(p, index) {
    var health = Math.max(0, Math.min(20, Number(p.health != null ? p.health : 20)));
    var pct = Math.round(health / 20 * 100);
    var gm = titleCase(p.gamemode || '');
    var colour = pct > 50 ? 'var(--md-success)' : pct > 25 ? 'var(--md-warning)' : 'var(--md-error)';
    var playtime = p.stats && p.stats.playTimeHours != null ? p.stats.playTimeHours + 'h played' : '';
    var quick = [
        { action: 'heal', label: 'Heal', tone: 'ok', icon: 'i-favorite', player: p.name },
        { action: 'feed', label: 'Feed', tone: 'ok', icon: 'i-restaurant', player: p.name },
        { action: 'kick', label: 'Kick', tone: 'warn', icon: 'i-person_off', player: p.name }
    ];
    return '<div class="list-item" data-player-open="' + index + '" style="cursor:pointer">'
        + '<div class="avatar"><img src="https://mc-heads.net/avatar/' + encodeURIComponent(p.name) + '/44" alt=""></div>'
        + '<div class="body">'
        + '<div class="title">' + escapeHtml(p.name)
        + (p.isOp ? ' <span class="badge badge-warn">Op</span>' : '')
        + (p.isWhitelisted ? ' <span class="badge badge-ok">Whitelisted</span>' : '')
        + '<span class="badge badge-muted">' + escapeHtml(gm || 'Unknown') + '</span></div>'
        + '<div class="meta">' + escapeHtml(p.world || '') + (playtime ? ' - ' + escapeHtml(playtime) : '') + '</div>'
        + '<div class="healthbar"><span style="width:' + pct + '%;background:' + colour + '"></span></div>'
        + '<div class="actions">' + quick.map(actionButton).join('') + '</div>'
        + '</div></div>';
}

function bindPlayerCards(scope) {
    var cards = scope.querySelectorAll('[data-player-open]');
    for (var i = 0; i < cards.length; i++) {
        cards[i].addEventListener('click', function (ev) {
            if (ev.target.closest('[data-player-action]')) return;
            openPlayerModal(parseInt(this.getAttribute('data-player-open'), 10));
        });
    }
    bindPlayerActions(scope);
}

function bindPlayerActions(scope) {
    var buttons = scope.querySelectorAll('[data-player-action]');
    for (var i = 0; i < buttons.length; i++) {
        buttons[i].addEventListener('click', function (ev) {
            ev.stopPropagation();
            // stateful buttons fire their opposite action while the state is on
            var state = this.getAttribute('data-player-state');
            var action = this.getAttribute('data-player-action');
            var alt = this.getAttribute('data-player-alt-action');
            if (state === 'on' && alt) action = alt;
            runPlayerAction(action, this.getAttribute('data-player-name'));
        });
    }
}

/** vanilla textures straight from a CDN, block/ is tried when there is no item/ texture */
var ITEM_TEXTURE_BASE = 'https://cdn.jsdelivr.net/gh/InventivetalentDev/minecraft-assets@1.21.4/assets/minecraft/textures/';

/** the same brown broken-image tile the KodaHosting app draws when an icon is missing */
function pluginErrorIcon(label) {
    return '<span class="plugin-error" aria-label="' + escapeHtml(label) + '">'
        + '<svg viewBox="0 0 64 64" aria-hidden="true">'
        + '<rect x="12" y="12" width="40" height="28" rx="3"></rect>'
        + '<path d="M12 40 25 27 34 34 43 23 52 36"></path>'
        + '<path d="M38 12 30 40"></path>'
        + '</svg>'
        + '<span>' + escapeHtml(label) + '</span></span>';
}

window.pluginIconFallback = function (img) {
    if (img.parentElement) {
        img.parentElement.innerHTML = pluginErrorIcon('No icon');
    }
};

/** same broken-image tile for the Modrinth search results */
window.modrinthFallback = function () {
    return pluginErrorIcon('No icon');
};

window.itemIconFallback = function (img) {
    var blockSrc = img.getAttribute('data-block-src');
    if (blockSrc) {
        img.removeAttribute('data-block-src');
        img.src = blockSrc;
        return;
    }
    var slot = img.parentElement;
    if (slot) {
        slot.classList.add('no-texture');
        slot.setAttribute('data-fallback-label', img.getAttribute('data-label') || '?');
        img.remove();
    }
};

function itemIcon(type, amount) {
    var name = String(type || '').replace(/^minecraft:/, '').toLowerCase();
    var label = prettyItemName(type);
    return '<img class="inv-icon" alt="' + escapeHtml(label) + '" loading="lazy"'
        + ' data-label="' + escapeHtml(label) + '"'
        + ' data-block-src="' + ITEM_TEXTURE_BASE + 'block/' + name + '.png"'
        + ' src="' + ITEM_TEXTURE_BASE + 'item/' + name + '.png"'
        + ' onerror="itemIconFallback(this)">'
        + (amount > 1 ? '<span class="inv-count">' + amount + '</span>' : '');
}

function prettyItemName(type) {
    if (!type) return '';
    return String(type).replace(/^minecraft:/, '').split('_')
        .map(function (part) { return part.charAt(0).toUpperCase() + part.slice(1); }).join(' ');
}

/**
 * the inventory as the server sees it: 0-8 hotbar, 9-35 main, 36-39 armour, 40 offhand.
 * slots can be rearranged - drag on a desktop, or tap two slots on a phone.
 */
function inventoryHtml(inventory) {
    var slots = inventory.slots || [];
    var byIndex = {};
    slots.forEach(function (slot) { byIndex[slot.slot] = slot; });

    function slotHtml(index, extraClass) {
        var slot = byIndex[index] || {};
        var item = slot.item || null;
        return '<div class="inv-slot' + (item ? ' filled' : '') + (extraClass ? ' ' + extraClass : '') + '"'
            + ' data-slot="' + index + '"'
            + ' title="' + (item ? escapeHtml(prettyItemName(item.type) + ' x' + item.amount) : 'Slot ' + index) + '">'
            + (item ? itemIcon(item.type, item.amount) : '')
            + '</div>';
    }

    var hotbar = '', main = '';
    for (var i = 0; i <= 8; i++) hotbar += slotHtml(i);
    for (var j = 9; j <= 35; j++) main += slotHtml(j);

    return '<div class="inv-section"><div class="inv-label">Hotbar</div><div class="inv-row">' + hotbar + '</div></div>'
        + '<div class="inv-section"><div class="inv-label">Inventory</div><div class="inv-grid">' + main + '</div></div>'
        + '<div class="inv-section"><div class="inv-label">Armour &amp; offhand</div><div class="inv-row">'
        + slotHtml(36) + slotHtml(37) + slotHtml(38) + slotHtml(39) + '<span class="inv-gap"></span>' + slotHtml(40)
        + '</div></div>';
}

function openPlayerModal(index) {
    var p = state.players[index];
    if (!p) return;
    $('player-modal-title').textContent = p.name;
    var stats = p.stats || {};
    var inventory = p.inventory || {};

    var html = '<div class="row" style="gap:16px;align-items:center;margin-bottom:16px">'
        + '<div class="avatar" style="width:64px;height:64px"><img src="https://mc-heads.net/avatar/' + encodeURIComponent(p.name) + '/64" alt=""></div>'
        + '<div><div style="font-size:1.125rem;font-weight:500">' + escapeHtml(p.name)
        + (p.isOp ? ' <span class="badge badge-warn">Op</span>' : '')
        + (p.isWhitelisted ? ' <span class="badge badge-ok">Whitelisted</span>' : '')
        + '</div>'
        + '<div class="muted small mono">' + escapeHtml(p.uuid || '') + '</div></div></div>';

    html += '<div class="info-grid" style="margin-bottom:16px">'
        + infoRow('Gamemode', titleCase(p.gamemode)) + infoRow('World', p.world)
        + infoRow('Health', p.health != null ? Number(p.health).toFixed(1) + ' / 20' : '--')
        + infoRow('Whitelisted', p.isWhitelisted ? 'yes' : 'no')
        + infoRow('Deaths', stats.deaths) + infoRow('Mobs killed', stats.mobsKilled)
        + infoRow('Damage taken', stats.damageTaken)
        + infoRow('Play time', stats.playTimeHours != null ? stats.playTimeHours + ' h' : '--')
        + '</div>';

    if (!state.capabilities || state.capabilities.inventory !== false)
        html += '<div class="row" style="justify-content:space-between;align-items:baseline;margin-bottom:8px">'
        + '<h3 class="card-title" style="margin:0">Inventory</h3>'
        + '<span class="muted small" id="inv-hint">Drag an item onto another slot, or tap two slots to swap them</span>'
        + '</div><div class="inv-wrap" id="player-inventory">' + inventoryHtml(inventory) + '</div>';

    $('player-modal-body').innerHTML = html;
    bindInventory(p.name);

    var actions = playerActions(p);
    if (state.capabilities && state.capabilities.inventory === false) {
        actions = actions.filter(function (item) {
            return item.action !== 'enderchest' && item.action !== 'wipe'
                && !(item.action === 'advancements' && state.capabilities.legacyCommands);
        });
    }
    $('player-modal-actions').innerHTML = actions.map(actionButton).join('');
    bindPlayerActions($('player-modal-actions'));

    openModal('player-overlay');
}

/** selection and drag & drop for the inventory grid */
function bindInventory(playerName) {
    var wrap = $('player-inventory');
    if (!wrap) return;
    var selected = null;

    function clearSelection() {
        if (selected) selected.classList.remove('selected');
        selected = null;
    }

    function swap(from, to) {
        if (from === to) return;
        api('/api/players/move-item', { method: 'POST', body: { player: playerName, from: from, to: to } })
            .then(function () { return reloadPlayerInventory(playerName); })
            .catch(function (e) { showToast(e.message, 'err'); });
    }

    wrap.querySelectorAll('.inv-slot').forEach(function (slot) {
        slot.setAttribute('draggable', 'true');

        slot.addEventListener('dragstart', function (ev) {
            ev.dataTransfer.setData('text/plain', slot.getAttribute('data-slot'));
            slot.classList.add('dragging');
        });
        slot.addEventListener('dragend', function () { slot.classList.remove('dragging'); });
        slot.addEventListener('dragover', function (ev) { ev.preventDefault(); slot.classList.add('drop-target'); });
        slot.addEventListener('dragleave', function () { slot.classList.remove('drop-target'); });
        slot.addEventListener('drop', function (ev) {
            ev.preventDefault();
            slot.classList.remove('drop-target');
            var from = parseInt(ev.dataTransfer.getData('text/plain'), 10);
            var to = parseInt(slot.getAttribute('data-slot'), 10);
            if (!isNaN(from) && !isNaN(to)) swap(from, to);
        });

        slot.addEventListener('click', function () {
            if (selected === slot) { clearSelection(); return; }
            if (!selected) { selected = slot; slot.classList.add('selected'); return; }
            var from = parseInt(selected.getAttribute('data-slot'), 10);
            var to = parseInt(slot.getAttribute('data-slot'), 10);
            clearSelection();
            swap(from, to);
        });
    });
}

/** refresh the open inventory after a change, without closing the modal */
function reloadPlayerInventory(playerName) {
    return api('/api/players').then(function (d) {
        state.players = d.players || [];
        var fresh = state.players.find(function (p) { return p.name === playerName; });
        if (fresh && $('player-overlay').classList.contains('open')) {
            var wrap = $('player-inventory');
            if (wrap) wrap.innerHTML = inventoryHtml(fresh.inventory || {});
            bindInventory(playerName);
        }
        return loadPlayers();
    });
}

function infoRow(key, value) {
    return '<div class="info-row"><span class="k">' + escapeHtml(key) + '</span><span class="v">'
        + escapeHtml(value == null || value === '' ? '--' : String(value)) + '</span></div>';
}

function shorten(type) {
    if (!type) return '';
    return type.replace(/^minecraft:/, '').replace(/_/g, ' ').slice(0, 12);
}

var DANGEROUS_PLAYER_ACTIONS = { kick: 1, ban: 1, wipe: 1, kill: 1, starve: 1 };

function runPlayerAction(action, playerName) {
    var chain;
    if (action === 'gamemode') {
        chain = choiceDialog('Gamemode for ' + playerName, 'Pick the mode this player should play in.', [
            { value: 'survival', label: 'Survival' },
            { value: 'creative', label: 'Creative' },
            { value: 'adventure', label: 'Adventure' },
            { value: 'spectator', label: 'Spectator' }
        ]).then(function (mode) {
            return mode ? { player: playerName, mode: mode } : null;
        });
    } else if (action === 'enderchest') {
        openEnderChest(playerName);
        return;
    } else if (action === 'xp') {
        chain = confirmDialog('Experience for ' + playerName,
                'Positive numbers give experience, negative numbers take it away. Add "levels" for whole levels.',
                true, 'e.g. 30 levels or 500 points', '10 levels')
            .then(function (value) {
                if (!value) return null;
                var match = String(value).trim().match(/^(-?\d+)\s*(levels?|points?)?$/i);
                if (!match) { showToast('Use a number, optionally followed by levels or points', 'err'); return null; }
                var type = match[2] ? (/^l/i.test(match[2]) ? 'levels' : 'points') : 'points';
                return { player: playerName, amount: parseInt(match[1], 10), type: type };
            });
    } else if (action === 'teleport') {
        chain = confirmDialog('Teleport ' + playerName, 'Enter a player name or coordinates like 100 64 -240.', true, 'Target', '')
            .then(function (value) {
                if (!value) return null;
                var coords = String(value).trim().match(/^(-?\d+(?:\.\d+)?)\s+(-?\d+(?:\.\d+)?)\s+(-?\d+(?:\.\d+)?)$/);
                if (coords) {
                    return { player: playerName, x: coords[1], y: coords[2], z: coords[3] };
                }
                return { player: playerName, target: String(value).trim() };
            });
    } else if (action === 'advancements') {
        chain = confirmDialog('Reset progress', 'Revoke every advancement of ' + playerName + '?', false)
            .then(function (ok) { return ok ? { player: playerName } : null; });
    } else if (DANGEROUS_PLAYER_ACTIONS[action]) {
        chain = confirmDialog('Confirm ' + action, 'Really ' + action + ' ' + playerName + '?', true, 'Reason (optional)', '')
            .then(function (result) {
                if (result === false) return null;
                var body = { player: playerName };
                if (typeof result === 'string' && result.trim()) body.reason = result.trim();
                return body;
            });
    } else if (action === 'message') {
        chain = confirmDialog('Message to ' + playerName, 'The player receives this message in chat.', true, 'Message', '')
            .then(function (msg) {
                if (!msg) return null;
                return { player: playerName, message: msg };
            });
    } else {
        chain = Promise.resolve({ player: playerName });
    }

    chain.then(function (body) {
        if (!body) return;
        return api('/api/players/' + action, { method: 'POST', body: body })
            .then(function () {
                showToast(playerName + ': ' + action + ' done', 'ok');
                var idx = state.players.findIndex(function (x) { return x.name === playerName; });
                if (idx >= 0 && $('player-overlay').classList.contains('open')) {
                    // keep the panel open so the button state visibly flips
                    loadPlayers().then(function () { openPlayerModal(idx); });
                } else {
                    loadPlayers();
                }
            })
            .catch(function (e) { showToast(e.message, 'err'); });
    });
}

/* ------------------------------------------------------------------ files */

function loadFiles(path) {
    state.currentPath = path || '';
    var list = $('files-list');
    var breadcrumb = $('files-breadcrumb');
    // the tunnel makes even a small listing take a second or two; show a spinner
    // right away so the empty panel never reads as broken
    list.innerHTML = '<div class="empty-state">'
        + '<svg class="icon spin"><use href="icons.svg#i-refresh"></use></svg>'
        + '<div>Loading files…</div></div>';
    return api('/api/files/' + encodePath(state.currentPath)).then(function (d) {
        if (!d || d.type !== 'directory') { list.innerHTML = '<div class="empty-state">Not a directory</div>'; return; }
        var entries = d.entries || [];
        breadcrumb.innerHTML = renderBreadcrumb(state.currentPath);
        bindBreadcrumb(breadcrumb);

        if (!entries.length) {
            list.innerHTML = '<div class="empty-state">'
                + '<svg class="icon"><use href="icons.svg#i-folder"></use></svg>'
                + '<div>This folder is empty</div></div>';
            return;
        }

        list.innerHTML = entries.map(function (entry) {
            var full = state.currentPath ? state.currentPath + '/' + entry.name : entry.name;
            var iconName = entry.isDirectory ? 'i-folder' : iconForFile(entry.name);
            return '<div class="file-row" data-dir="' + (entry.isDirectory ? '1' : '0') + '" data-path="' + escapeHtml(full) + '">'
                + '<svg class="icon icon-sm"><use href="icons.svg#' + iconName + '"></use></svg>'
                + '<span class="fname">' + escapeHtml(entry.name) + '</span>'
                + '<span class="fmeta">' + (entry.isDirectory ? 'folder' : formatBytes(entry.size)) + '</span>'
                + '<button class="icon-btn" data-file-action="rename" title="Rename"><svg class="icon icon-sm"><use href="icons.svg#i-edit"></use></svg></button>'
                + '<button class="icon-btn" data-file-action="download" title="Download"><svg class="icon icon-sm"><use href="icons.svg#i-download"></use></svg></button>'
                + '<button class="icon-btn" data-file-action="delete" title="Delete"><svg class="icon icon-sm"><use href="icons.svg#i-delete"></use></svg></button>'
                + '</div>';
        }).join('');
        bindFileRows(list);
    }).catch(function (e) {
        list.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function bindBreadcrumb(breadcrumb) {
    var crumbs = breadcrumb.querySelectorAll('[data-crumb]');
    for (var i = 0; i < crumbs.length; i++) {
        crumbs[i].addEventListener('click', function () { loadFiles(this.getAttribute('data-crumb')); });
    }
}

function bindFileRows(list) {
    var rows = list.querySelectorAll('.file-row');
    for (var i = 0; i < rows.length; i++) {
        rows[i].addEventListener('click', function (ev) {
            var fullPath = this.getAttribute('data-path');
            var actionBtn = ev.target.closest('[data-file-action]');
            if (actionBtn) {
                ev.stopPropagation();
                var action = actionBtn.getAttribute('data-file-action');
                if (action === 'rename') renameEntry(fullPath);
                else if (action === 'delete') deleteEntry(fullPath);
                else if (action === 'download') downloadFile(fullPath);
                return;
            }
            if (this.getAttribute('data-dir') === '1') loadFiles(fullPath);
            else openFile(fullPath);
        });
    }
}

function encodePath(path) {
    return String(path || '').split('/').map(encodeURIComponent).join('/');
}

function renderBreadcrumb(path) {
    var parts = String(path || '').split('/').filter(Boolean);
    var html = '<span class="crumb" data-crumb="">root</span>';
    var acc = '';
    parts.forEach(function (part) {
        acc = acc ? acc + '/' + part : part;
        html += '<span class="sep">/</span><span class="crumb" data-crumb="' + escapeHtml(acc) + '">' + escapeHtml(part) + '</span>';
    });
    return html;
}

function iconForFile(name) {
    var ext = (name.split('.').pop() || '').toLowerCase();
    if (['yml', 'yaml', 'json', 'properties', 'conf', 'config', 'toml', 'ini'].indexOf(ext) >= 0) return 'i-tune';
    if (ext === 'jar') return 'i-extension';
    if (['log', 'txt', 'md'].indexOf(ext) >= 0) return 'i-description';
    return 'i-description';
}

function renameEntry(path) {
    var current = path.split('/').pop();
    confirmDialog('Rename', 'New name for ' + current, true, 'Name', current).then(function (name) {
        if (!name || name === current) return;
        return api('/api/files/rename', { method: 'POST', body: { path: path, newName: name } })
            .then(function () { showToast('Renamed', 'ok'); loadFiles(state.currentPath); })
            .catch(function (e) { showToast(e.message, 'err'); });
    });
}

function deleteEntry(path) {
    var name = path.split('/').pop();
    confirmDialog('Delete', 'Delete "' + name + '"? This cannot be undone.', false).then(function (ok) {
        if (!ok) return;
        return api('/api/files/' + encodePath(path), { method: 'DELETE' })
            .then(function () { showToast('Deleted', 'ok'); loadFiles(state.currentPath); })
            .catch(function (e) { showToast(e.message, 'err'); });
    });
}

function downloadFile(path) {
    window.open(state.baseUrl + '/api/files/download?path=' + encodeURIComponent(path) + '&' + authQuery(), '_blank');
}

function createEntry(isFolder) {
    confirmDialog(isFolder ? 'New folder' : 'New file', 'Create in ' + (state.currentPath || 'root'),
        true, 'Name', '').then(function (name) {
        if (!name) return;
        var full = state.currentPath ? state.currentPath + '/' + name : name;
        var request = isFolder
            ? api('/api/files/' + encodePath(full), { method: 'PUT' })
            : api('/api/files/' + encodePath(full), { method: 'POST', body: { content: '' } });
        return request.then(function () {
            showToast((isFolder ? 'Folder' : 'File') + ' created', 'ok');
            loadFiles(state.currentPath);
        }).catch(function (e) { showToast(e.message, 'err'); });
    });
}

function uploadBatch(files) {
    var root = state.currentPath, status = $('upload-status');
    if (!files.length || status.dataset.busy) return;
    var paths = files.map(function (f) { return f.webkitRelativePath || f.name; });
    if (paths.some(function (path, i) {
        return files[i].size > 10 * 1024 * 1024 || path.split('/').some(function (p) {
            return !p || p === '.' || p === '..' || /[\\\x00]/.test(p);
        });
    })) { showToast('Check file names and the 10 MB limit per file.', 'err'); return; }
    var prompt = 'Upload ' + files.length + ' files to /' + root + '? Existing files with the same paths will be replaced.';
    status.dataset.busy = '1';
    confirmDialog('Upload files', prompt, false).then(async function (ok) {
        if (!ok) return;
        var failed = [];
        for (var i = 0; i < files.length; i++) {
            status.textContent = (i + 1) + ' / ' + files.length;
            try {
                var body = await new Promise(function (resolve, reject) {
                    var reader = new FileReader();
                    reader.onerror = reader.onabort = reject;
                    reader.onload = function () { resolve(String(reader.result).split(',')[1] || ''); };
                    reader.readAsDataURL(files[i]);
                });
                var full = root ? root + '/' + paths[i] : paths[i];
                await api('/api/files/' + encodePath(full), { method: 'POST', body: { base64: body } });
            } catch (e) { failed.push(paths[i]); }
        }
        status.textContent = (files.length - failed.length) + ' / ' + files.length;
        showToast(failed.length ? 'Failed: ' + failed.slice(0, 3).join(', ') : 'Upload complete', failed.length ? 'err' : 'ok');
        loadFiles(state.currentPath);
    }).finally(function () { delete status.dataset.busy; });
}

/* ------------------------------------------------------------- file editor */

function showEditorLoading() {
    var loading = $('editor-loading');
    if (loading) loading.classList.remove('hidden');
    var save = $('editor-save-btn');
    var download = $('editor-download');
    if (save) save.disabled = true;
    if (download) download.disabled = true;
}

function hideEditorLoading() {
    var loading = $('editor-loading');
    if (loading) loading.classList.add('hidden');
    var save = $('editor-save-btn');
    var download = $('editor-download');
    if (save) save.disabled = false;
    if (download) download.disabled = false;
}

/** warm Monaco when the Files tab opens, not on the first file click */
function preloadEditor() {
    if (state.editor.ready || state.editor.loading) return;
    ensureMonaco(function () {});
}

function ensureMonaco(callback) {
    if (state.editor.ready) { callback(); return; }
    state.editor.pending = callback;
    if (state.editor.loading) return;
    state.editor.loading = true;

    window.MonacoEnvironment = {
        getWorkerUrl: function () { return 'monaco/vs/base/worker/workerMain.js'; }
    };
    require.config({ paths: { vs: 'monaco/vs' } });
    require(['vs/editor/editor.main'], function () {
        state.editor.ready = true;
        state.editor.loading = false;
        if (state.editor.pending) { var cb = state.editor.pending; state.editor.pending = null; cb(); }
    }, function (err) {
        state.editor.loading = false;
        hideEditorLoading();
        showToast('Editor failed to load: ' + err, 'err');
    });
}

function monacoLanguage(name) {
    var ext = (name.split('.').pop() || '').toLowerCase();
    var map = {
        yml: 'yaml', yaml: 'yaml', json: 'json', properties: 'ini', ini: 'ini', toml: 'ini',
        js: 'javascript', java: 'java', sh: 'shell', md: 'markdown', html: 'html', xml: 'xml',
        txt: 'plaintext', log: 'plaintext', conf: 'ini', cfg: 'ini'
    };
    return map[ext] || 'plaintext';
}

function openFile(path) {
    state.editor.file = path;
    $('editor-filename').textContent = path;
    showEditorLoading();
    openModal('editor-overlay');

    api('/api/files/' + encodePath(path)).then(function (data) {
        if (!data || data.type !== 'file') {
            hideEditorLoading();
            closeModal('editor-overlay');
            showToast('Not a file', 'err');
            return;
        }
        if (data.tooLarge) {
            hideEditorLoading();
            closeModal('editor-overlay');
            showToast('File is too large or binary — use the download button instead.', 'err');
            return;
        }
        ensureMonaco(function () {
            var container = $('monaco-container');
            if (state.editor.instance) state.editor.instance.dispose();
            state.editor.instance = monaco.editor.create(container, {
                value: data.content || '',
                language: monacoLanguage(path),
                theme: 'vs-dark',
                automaticLayout: true,
                fontSize: 13,
                minimap: { enabled: false },
                scrollBeyondLastLine: false,
                renderWhitespace: 'selection'
            });
            state.editor.instance.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, saveFile);
            hideEditorLoading();
        });
    }).catch(function (e) {
        hideEditorLoading();
        closeModal('editor-overlay');
        showToast(e.message, 'err');
    });
}

function saveFile() {
    if (!state.editor.instance || !state.editor.file) return;
    var content = state.editor.instance.getValue();
    api('/api/files/' + encodePath(state.editor.file), { method: 'POST', body: { content: content } })
        .then(function () {
            showToast('Saved ' + state.editor.file, 'ok');
            loadFiles(state.currentPath);
        })
        .catch(function (e) { showToast(e.message, 'err'); });
}

/* ---------------------------------------------------------------- plugins */

function loadPlugins() {
    var list = $('plugins-list');
    return api('/api/plugins').then(function (d) {
        var plugins = d.plugins || [];
        if (!plugins.length) { list.innerHTML = '<div class="empty-state">No plugins installed</div>'; return; }
        list.innerHTML = plugins.map(function (p) {
            var enabled = p.enabled !== false;
            // always ask the icon route: it first reads the jar and then looks the
            // plugin up live on Modrinth, which is where most plugin icons live.
            var icon = '<img class="plugin-icon" alt="" data-plugin-name="' + escapeHtml(p.name)
                + '" src="api/plugins/icon?plugin=' + encodeURIComponent(p.name) + '&' + authQuery()
                + '" onerror="pluginIconFallback(this)">';
            return '<div class="list-item">'
                + '<div class="avatar plugin-avatar">' + icon + '</div>'
                + '<div class="body"><div class="title">' + escapeHtml(p.name)
                + '<span class="badge ' + (enabled ? 'badge-ok' : 'badge-muted') + '">' + (enabled ? 'Enabled' : 'Disabled') + '</span></div>'
                + '<div class="meta">' + escapeHtml(p.version || '') + (p.authors ? ' - ' + escapeHtml(p.authors) : '') + '</div>'
                + (p.description ? '<div class="meta">' + escapeHtml(p.description) + '</div>' : '')
                + '<div class="actions"><button class="btn btn-tonal btn-sm" data-plugin-toggle="' + (enabled ? 'disable' : 'enable') + '" data-plugin-name="' + escapeHtml(p.name) + '">'
                + (enabled ? 'Disable' : 'Enable') + '</button></div></div></div>';
        }).join('');
        var buttons = list.querySelectorAll('[data-plugin-toggle]');
        for (var i = 0; i < buttons.length; i++) {
            buttons[i].addEventListener('click', function () {
                togglePlugin(this.getAttribute('data-plugin-toggle'), this.getAttribute('data-plugin-name'));
            });
        }
    }).catch(function (e) {
        list.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function togglePlugin(action, name) {
    confirmDialog(action === 'disable' ? 'Disable plugin' : 'Enable plugin',
        action + ' "' + name + '"? A restart may be required.', false).then(function (ok) {
        if (!ok) return;
        return api('/api/plugins/' + action, { method: 'POST', body: { plugin: name } })
            .then(function () { showToast(name + ' ' + action + 'd', 'ok'); loadPlugins(); })
            .catch(function (e) { showToast(e.message, 'err'); });
    });
}

function searchModrinth() {
    var query = $('modrinth-query').value.trim();
    var results = $('modrinth-results');
    if (!query) return;
    results.innerHTML = '<div class="empty-state"><svg class="icon spin"><use href="icons.svg#i-refresh"></use></svg><div>Searching...</div></div>';
    api('/api/plugins/search?query=' + encodeURIComponent(query)).then(function (d) {
        var hits = d.results || [];
        if (!hits.length) { results.innerHTML = '<div class="empty-state">No plugins found</div>'; return; }
        results.innerHTML = hits.map(function (hit) {
            var icon = hit.iconUrl
                ? '<img src="' + escapeHtml(hit.iconUrl) + '" alt="' + escapeHtml(hit.title) + '" onerror="this.outerHTML=window.modrinthFallback(this)">'
                : window.modrinthFallback(null);
            return '<div class="list-item"><div class="avatar plugin-avatar">' + icon + '</div>'
                + '<div class="body"><div class="title">' + escapeHtml(hit.title) + '</div>'
                + '<div class="meta">' + escapeHtml(hit.author || '') + ' - ' + Number(hit.downloads || 0).toLocaleString() + ' downloads</div>'
                + '<div class="meta">' + escapeHtml((hit.description || '').slice(0, 160)) + '</div>'
                + '<div class="actions"><a class="btn btn-outlined btn-sm" target="_blank" rel="noopener" href="https://modrinth.com/plugin/' + encodeURIComponent(hit.slug || hit.projectId) + '">Open page</a>'
                + '<button class="btn btn-filled btn-sm" data-install="' + escapeHtml(hit.projectId) + '" data-name="' + escapeHtml(hit.title) + '">Install</button>'
                + '</div></div></div>';
        }).join('');
        var buttons = results.querySelectorAll('[data-install]');
        for (var i = 0; i < buttons.length; i++) {
            buttons[i].addEventListener('click', function () {
                installPlugin(this.getAttribute('data-name'));
            });
        }
    }).catch(function (e) {
        results.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function installPlugin(name) {
    confirmDialog('Install plugin', 'Install "' + name + '" from Modrinth? The server downloads the jar into the plugins folder.', true,
        'Direct .jar download URL', '').then(function (url) {
        if (!url) return;
        return api('/api/plugins/install', {
            method: 'POST',
            body: { url: url, filename: name.replace(/[^A-Za-z0-9_.-]/g, '_') + '.jar' }
        }).then(function () {
            showToast('Download started', 'ok');
            setTimeout(loadPlugins, 3000);
        }).catch(function (e) { showToast(e.message, 'err'); });
    });
}

/* ------------------------------------------------------------------- mods */

function activeModSources() {
    var sources = [];
    if (state.modSources.modrinth) sources.push('modrinth');
    if (state.modSources.curseforge) sources.push('curseforge');
    return sources;
}

function renderModSources() {
    var chips = document.querySelectorAll('.provider-chip[data-mod-source]');
    for (var i = 0; i < chips.length; i++) {
        var source = chips[i].getAttribute('data-mod-source');
        var on = !!state.modSources[source];
        chips[i].classList.toggle('on', on);
        chips[i].setAttribute('aria-pressed', on ? 'true' : 'false');
    }
}

/** both providers can be on at once, the last one cannot be turned off. */
function toggleModSource(source) {
    if (state.modSources[source] && activeModSources().length === 1) {
        showToast('Keep at least one provider on', 'err');
        return;
    }
    state.modSources[source] = !state.modSources[source];
    renderModSources();
    if ($('mods-query').value.trim()) searchMods();
    else loadModRecommendations();
}

function loadMods() {
    var list = $('mods-list');
    list.innerHTML = '<div class="empty-state"><svg class="icon spin"><use href="icons.svg#i-refresh"></use></svg><div>Loading mods…</div></div>';
    return api('/api/mods').then(function (d) {
        var mods = d.mods || [];
        if (!mods.length) {
            list.innerHTML = '<div class="empty-state">No mods in the mods folder</div>';
        } else {
            list.innerHTML = mods.map(function (m) {
                return '<div class="list-item">'
                    + '<div class="avatar plugin-avatar">' + window.modrinthFallback(null) + '</div>'
                    + '<div class="body"><div class="title">' + escapeHtml(m.name)
                    + '<span class="badge ' + (m.enabled ? 'badge-ok' : 'badge-muted') + '">' + (m.enabled ? 'Enabled' : 'Disabled') + '</span></div>'
                    + '<div class="meta">' + escapeHtml(m.fileName || '') + (m.version ? ' - ' + escapeHtml(m.version) : '') + ' - ' + formatBytes(m.size || 0) + '</div>'
                    + (m.description ? '<div class="meta">' + escapeHtml(m.description.slice(0, 180)) + '</div>' : '')
                    + '</div></div>';
            }).join('');
        }
        // first visit: show what is popular for this loader and version
        if (!$('mods-results').childElementCount) loadModRecommendations();
    }).catch(function (e) {
        list.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function searchMods() {
    var query = $('mods-query').value.trim();
    if (!query) {
        loadModRecommendations();
        return;
    }
    runModQuery(query, false);
}

function loadModRecommendations() {
    runModQuery('', true);
}

/** queries every enabled provider and merges the rows, most downloaded first. */
function runModQuery(query, recommendations) {
    var sources = activeModSources();
    var results = $('mods-results');
    var title = $('mods-results-title');
    title.textContent = recommendations ? 'Recommended mods' : 'Results for “' + query + '”';
    results.innerHTML = '<div class="empty-state"><svg class="icon spin"><use href="icons.svg#i-refresh"></use></svg><div>'
        + (recommendations ? 'Loading recommendations…' : 'Searching…') + '</div></div>';

    var requests = sources.map(function (source) {
        return api('/api/mods/search?source=' + encodeURIComponent(source)
            + '&query=' + encodeURIComponent(query) + '&limit=12')
            .then(function (d) { return { source: source, data: d }; })
            .catch(function (e) { return { source: source, error: e }; });
    });

    Promise.all(requests).then(function (parts) {
        var needsKey = false;
        var errors = [];
        var hits = [];
        parts.forEach(function (part) {
            if (part.data && part.data.needsKey) needsKey = true;
            if (part.error) errors.push(part.error.message);
            if (part.data && part.data.results) {
                part.data.results.forEach(function (hit) {
                    hit.source = hit.source || part.source;
                    hits.push(hit);
                });
            }
        });
        $('mods-key-notice').classList.toggle('hidden', !needsKey);
        hits.sort(function (a, b) { return Number(b.downloads || 0) - Number(a.downloads || 0); });

        if (!hits.length) {
            results.innerHTML = '<div class="empty-state">'
                + (errors.length ? escapeHtml(errors.join(' · ')) : 'No mods found') + '</div>';
            return;
        }
        results.innerHTML = hits.map(function (hit) {
            var icon = hit.iconUrl
                ? '<img src="' + escapeHtml(hit.iconUrl) + '" alt="" onerror="this.outerHTML=window.modrinthFallback(this)">'
                : window.modrinthFallback(null);
            var isCurseForge = hit.source === 'curseforge';
            var badge = '<span class="mods-source-badge"><svg class="icon"><use href="icons.svg#i-'
                + (isCurseForge ? 'curseforge' : 'modrinth') + '"></use></svg>'
                + (isCurseForge ? 'CurseForge' : 'Modrinth') + '</span>';
            var page = hit.pageUrl ? '<a class="btn btn-outlined btn-sm" target="_blank" rel="noopener" href="'
                + escapeHtml(hit.pageUrl) + '">Open page</a>' : '';
            return '<div class="list-item"><div class="avatar plugin-avatar">' + icon + '</div>'
                + '<div class="body"><div class="title">' + escapeHtml(hit.title) + badge + '</div>'
                + '<div class="meta">' + escapeHtml(hit.author || '') + ' - ' + Number(hit.downloads || 0).toLocaleString() + ' downloads</div>'
                + '<div class="meta">' + escapeHtml((hit.description || '').slice(0, 160)) + '</div>'
                + '<div class="actions">' + page
                + '<button class="btn btn-filled btn-sm" data-mod-install="' + escapeHtml(hit.projectId)
                + '" data-mod-title="' + escapeHtml(hit.title) + '" data-mod-source="' + escapeHtml(hit.source) + '">Install</button>'
                + '</div></div></div>';
        }).join('');
        var buttons = results.querySelectorAll('[data-mod-install]');
        for (var i = 0; i < buttons.length; i++) {
            buttons[i].addEventListener('click', function () {
                installMod(this.getAttribute('data-mod-install'), this.getAttribute('data-mod-title'),
                    this.getAttribute('data-mod-source'));
            });
        }
    });
}

function installMod(projectId, title, source) {
    confirmDialog('Install mod', 'Install "' + title + '" into the mods folder? Restart the server to load it.', false)
        .then(function (ok) {
            if (!ok) return;
            showToast('Downloading ' + title + '…', 'ok');
            return api('/api/mods/install', {
                method: 'POST',
                body: { source: source || 'modrinth', projectId: projectId }
            }).then(function (d) {
                showToast('Installed ' + (d.file || title) + ' - restart to load it', 'ok');
                loadMods();
            }).catch(function (e) { showToast(e.message, 'err'); });
        });
}

/* --------------------------------------------------------------- settings */

var SETTING_GROUPS = {
    'Gameplay': ['gamemode', 'difficulty', 'pvp', 'force-gamemode', 'hardcore', 'allow-flight', 'player-idle-timeout', 'spawn-protection', 'max-players'],
    'World': ['level-name', 'level-seed', 'level-type', 'generate-structures', 'spawn-monsters', 'spawn-animals', 'spawn-npcs', 'allow-nether', 'max-world-size', 'view-distance', 'simulation-distance'],
    'Network': ['server-port', 'server-ip', 'online-mode', 'white-list', 'enforce-whitelist', 'enable-query', 'query.port', 'enable-rcon', 'rcon.port', 'network-compression-threshold'],
    'Performance': ['max-tick-time', 'entity-broadcast-range-percentage', 'sync-chunk-writes', 'use-native-transport'],
    'Other': []
};

function loadSettings() {
    var container = $('settings-sections');
    container.innerHTML = '<div class="empty-state"><svg class="icon spin"><use href="icons.svg#i-refresh"></use></svg><div>Loading...</div></div>';
    api('/api/settings').then(function (d) {
        state.settings = d.properties || {};
        state.settingsDirty = {};
        renderSettings();
        renderTools();
    }).catch(function (e) {
        container.innerHTML = '<div class="empty-state">' + escapeHtml(e.message) + '</div>';
    });
}

function renderSettings() {
    var container = $('settings-sections');
    var filter = ($('settings-search').value || '').trim().toLowerCase();
    var props = state.settings || {};
    var assigned = {};
    Object.keys(SETTING_GROUPS).forEach(function (g) {
        SETTING_GROUPS[g].forEach(function (k) { assigned[k] = 1; });
    });

    var html = '';
    Object.keys(SETTING_GROUPS).forEach(function (group) {
        var keys = group === 'Other'
            ? Object.keys(props).filter(function (k) { return !assigned[k]; }).sort()
            : SETTING_GROUPS[group].filter(function (k) { return props[k] != null; });
        var visible = keys.filter(function (k) { return !filter || k.toLowerCase().indexOf(filter) >= 0; });
        if (!visible.length) return;
        html += '<div class="card" style="margin-bottom:16px"><h2 class="card-title">' + group + '</h2>';
        html += visible.map(function (key) { return settingRow(key, props[key]); }).join('');
        html += '</div>';
    });

    container.innerHTML = html || '<div class="empty-state">No settings match</div>';

    var inputs = container.querySelectorAll('[data-setting]');
    for (var i = 0; i < inputs.length; i++) {
        inputs[i].addEventListener('change', function () {
            var key = this.getAttribute('data-setting');
            state.settingsDirty[key] = this.type === 'checkbox' ? (this.checked ? 'true' : 'false') : this.value;
            $('settings-restart-notice').classList.remove('hidden');
        });
    }
}

function settingRow(key, value) {
    var str = String(value);
    var isBool = str === 'true' || str === 'false';
    var isNumber = /^-?\d+$/.test(str) && str.length < 10;
    var control;
    if (isBool) {
        control = '<input type="checkbox" data-setting="' + escapeHtml(key) + '"' + (str === 'true' ? ' checked' : '') + '>';
    } else if (isNumber) {
        control = '<input type="number" class="input setting-input" data-setting="' + escapeHtml(key) + '" value="' + escapeHtml(str) + '">';
    } else {
        control = '<input type="text" class="input setting-input" data-setting="' + escapeHtml(key) + '" value="' + escapeHtml(str) + '">';
    }
    return '<div class="info-row"><span class="k mono">' + escapeHtml(key) + '</span><span class="v">' + control + '</span></div>';
}

function saveSettings() {
    var dirty = state.settingsDirty || {};
    var keys = Object.keys(dirty);
    if (!keys.length) { showToast('Nothing changed', 'ok'); return; }
    api('/api/settings', { method: 'POST', body: { properties: dirty } }).then(function () {
        keys.forEach(function (k) { state.settings[k] = dirty[k]; });
        state.settingsDirty = {};
        $('settings-restart-notice').classList.add('hidden');
        showToast('Saved ' + keys.length + ' setting(s) - restart required', 'ok');
    }).catch(function (e) { showToast(e.message, 'err'); });
}

/* ----------------------------------------------------------------- dialogs */

function openModal(id) { $(id).classList.add('open'); }
function closeModal(id) { $(id).classList.remove('open'); }

/**
 * confirm/prompt dialog.
 * resolves to false when cancelled, true when confirmed without input,
 * or the typed string when an input field is shown.
 */
function confirmDialog(title, message, needsInput, inputLabel, defaultValue) {
    return new Promise(function (resolve) {
        $('dialog-title').textContent = title;
        $('dialog-message').textContent = message;
        var group = $('dialog-input-group');
        var input = $('dialog-input');
        group.classList.toggle('hidden', !needsInput);
        $('dialog-input-label').textContent = inputLabel || 'Value';
        input.value = defaultValue || '';

        var dialogIcon = $('dialog-icon');
        if (dialogIcon) {
            var iconName = 'i-warning';
            var iconColor = '';
            if (/^new /i.test(title)) iconName = 'i-add';
            else if (/^rename/i.test(title)) iconName = 'i-edit';
            else if (/delete|trash|wipe|remove/i.test(title)) {
                iconName = 'i-delete';
                iconColor = '#f87171';
            }
            var use = dialogIcon.querySelector('use');
            if (use) use.setAttribute('href', 'icons.svg#' + iconName);
            dialogIcon.style.color = iconColor;
        }

        function cleanup() {
            $('dialog-confirm').onclick = null;
            $('dialog-cancel').onclick = null;
            closeModal('dialog-overlay');
        }

        $('dialog-confirm').onclick = function () {
            var value = needsInput ? input.value : true;
            cleanup();
            resolve(value);
        };
        $('dialog-cancel').onclick = function () { cleanup(); resolve(false); };
        openModal('dialog-overlay');
        if (needsInput) setTimeout(function () { input.focus(); }, 120);
    });
}

function handleUnauthorized() {
    if (!state.connected) return;
    showToast('Session expired - please sign in again', 'err');
    signOut();
}

/* --------------------------------------------------------------- bootstrap */

function init() {
    state.baseUrl = '';
    var params = new URLSearchParams(window.location.search);
    if (params.get('server')) {
        state.baseUrl = params.get('server').replace(/\/$/, '');
    }
    var startTab = params.get('tab');
    if (startTab && document.getElementById('tab-' + startTab)) state.currentTab = startTab;

    try {
        var saved = localStorage.getItem('kodaDashHistory');
        if (saved) state.history = JSON.parse(saved) || [];
    } catch (e) {}
    state.historyPos = state.history.length;

    /* navigation */
    var navItems = document.querySelectorAll('.nav-item[data-tab]');
    for (var n = 0; n < navItems.length; n++) {
        navItems[n].addEventListener('click', function () { switchTab(this.getAttribute('data-tab')); });
    }
    window.addEventListener('resize', positionNavHighlight);
    if (document.fonts && document.fonts.ready) {
        document.fonts.ready.then(positionNavHighlight);
    }
    $('logout-btn').addEventListener('click', signOut);
    $('mobile-menu-btn').addEventListener('click', toggleSidebar);
    $('mobile-menu-close').addEventListener('click', closeSidebar);
    $('scrim').addEventListener('click', closeSidebar);

    /* login */
    $('login-form').addEventListener('submit', function (e) { e.preventDefault(); doLogin(); });

    /* overview */
    var heroRestart = $('hero-restart');
    if (heroRestart) heroRestart.addEventListener('click', function () { triggerServerAction('restart'); });
    var heroStop = $('hero-stop');
    if (heroStop) heroStop.addEventListener('click', function () { triggerServerAction('stop'); });
    $('hero-address').classList.add('clickable');
    $('hero-address').addEventListener('click', function () {
        var text = $('hero-address-text').textContent;
        if (navigator.clipboard) {
            navigator.clipboard.writeText(text).then(function () { showToast('Address copied', 'ok'); })
                .catch(function () { showToast('Clipboard blocked by the browser', 'err'); });
        }
    });
    $('peek-all-players').addEventListener('click', function () { switchTab('players'); });
    $('peek-console').addEventListener('click', function () { switchTab('console'); });
    $('btn-restart').addEventListener('click', function () { triggerServerAction('restart'); });
    $('btn-stop').addEventListener('click', function () { triggerServerAction('stop'); });
    $('btn-cancel-action').addEventListener('click', function () {
        api('/api/server-action', { method: 'POST', body: { action: 'cancel' } })
            .catch(function () {})
            .then(function () { loadServerActionState(); });
    });

    /* console */
    $('console-form').addEventListener('submit', function (e) {
        e.preventDefault();
        var input = $('console-input');
        var value = input.value;
        input.value = '';
        sendCommand(value);
    });
    var chips = document.querySelectorAll('.chip[data-level]');
    for (var c = 0; c < chips.length; c++) {
        chips[c].addEventListener('click', function () { setConsoleLevel(this.getAttribute('data-level')); });
    }
    $('follow-toggle').addEventListener('click', function () {
        state.console.follow = !state.console.follow;
        this.classList.toggle('selected', state.console.follow);
    });
    $('console-clear').addEventListener('click', function () {
        $('console-output').innerHTML = '';
        state.console.lines = {};
        state.console.matches = [];
        $('search-count').textContent = '0/0';
    });
    $('console-copy').addEventListener('click', copyConsole);
    $('console-download').addEventListener('click', downloadLog);
    $('console-search').addEventListener('input', function () {
        state.console.search = this.value;
        runSearch();
    });
    $('search-next').addEventListener('click', function () { jumpToMatch(1); });
    $('search-prev').addEventListener('click', function () { jumpToMatch(-1); });

    var consoleInput = $('console-input');
    consoleInput.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
            // explicit submit, implicit form submission is not reliable across browsers
            e.preventDefault();
            var pending = consoleInput.value;
            consoleInput.value = '';
            state.historyPos = state.history.length;
            state.completion = { base: '', list: [], index: -1 };
            sendCommand(pending);
        } else if (e.key === 'Tab') {
            e.preventDefault();
            completeConsoleInput(consoleInput, e.shiftKey);
        } else if (e.key === 'ArrowUp') {
            e.preventDefault();
            if (state.historyPos > 0) {
                state.historyPos--;
                consoleInput.value = state.history[state.historyPos] || '';
            }
        } else if (e.key === 'ArrowDown') {
            e.preventDefault();
            if (state.historyPos < state.history.length - 1) {
                state.historyPos++;
                consoleInput.value = state.history[state.historyPos] || '';
            } else {
                state.historyPos = state.history.length;
                consoleInput.value = '';
            }
        } else if (e.ctrlKey && (e.key === 'l' || e.key === 'L')) {
            // Ctrl+L clears the view and Ctrl+U the line, like a terminal does
            e.preventDefault();
            $('console-output').innerHTML = '';
            state.console.lines = {};
            state.console.matches = [];
            $('search-count').textContent = '0/0';
        } else if (e.ctrlKey && (e.key === 'u' || e.key === 'U')) {
            e.preventDefault();
            consoleInput.value = '';
        } else if (e.key === 'Escape') {
            consoleInput.value = '';
        }
    });

    // any other key starts a fresh completion cycle
    consoleInput.addEventListener('input', function () {
        state.completion = { base: '', list: [], index: -1 };
    });

    bindConsoleFollowPause();

    /* players */
    $('players-refresh').addEventListener('click', function () {
        withSpinner(this, loadPlayers);
    });
    $('player-modal-close').addEventListener('click', function () { closeModal('player-overlay'); });

    /* files */
    $('new-file-btn').addEventListener('click', function () { createEntry(false); });
    $('new-folder-btn').addEventListener('click', function () { createEntry(true); });
    $('refresh-files-btn').addEventListener('click', function () {
        withSpinner(this, function () { return loadFiles(state.currentPath); });
    });
    $('upload-btn').addEventListener('click', function () { $('upload-input').click(); });
    $('folder-button').classList.toggle('hidden', !('webkitdirectory' in $('folder-input')));
    $('folder-button').onclick = function () { $('folder-input').click(); };
    ['upload-input', 'folder-input'].forEach(function (id) {
        $(id).onchange = function () {
            var files = Array.from(this.files || []);
            this.value = '';
            uploadBatch(files);
        };
    });
    $('metrics-range').onclick = function () {
        state.metricRange = state.metricRange === 120 ? 30 : 120;
        this.textContent = state.metricRange === 120 ? '2 h' : '30 min';
        loadMetrics(true);
    };

    /* editor */
    $('editor-save-btn').addEventListener('click', saveFile);
    $('editor-close-btn').addEventListener('click', function () { closeModal('editor-overlay'); });
    $('editor-download').addEventListener('click', function () { if (state.editor.file) downloadFile(state.editor.file); });

    /* mods */
    $('mods-refresh').addEventListener('click', function () {
        withSpinner(this, loadMods);
    });
    $('mods-search-btn').addEventListener('click', searchMods);
    var modChips = document.querySelectorAll('.provider-chip[data-mod-source]');
    for (var c = 0; c < modChips.length; c++) {
        modChips[c].addEventListener('click', function () {
            toggleModSource(this.getAttribute('data-mod-source'));
        });
    }
    var modsQuery = $('mods-query');
    var modsRecTimer = null;
    modsQuery.addEventListener('focus', function () {
        if (!this.value.trim()) loadModRecommendations();
    });
    modsQuery.addEventListener('input', function () {
        if (this.value.trim()) return;
        if (modsRecTimer) clearTimeout(modsRecTimer);
        modsRecTimer = setTimeout(loadModRecommendations, 300);
    });
    modsQuery.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') { e.preventDefault(); searchMods(); }
    });
    renderModSources();

    /* plugins */
    $('plugins-refresh').addEventListener('click', function () {
        withSpinner(this, loadPlugins);
    });
    $('open-modrinth').addEventListener('click', function () {
        openModal('modrinth-overlay');
        setTimeout(function () { $('modrinth-query').focus(); }, 120);
    });
    $('modrinth-close').addEventListener('click', function () { closeModal('modrinth-overlay'); });
    $('modrinth-search-btn').addEventListener('click', searchModrinth);
    $('modrinth-query').addEventListener('keydown', function (e) {
        if (e.key === 'Enter') { e.preventDefault(); searchModrinth(); }
    });

    /* settings */
    $('settings-save').addEventListener('click', saveSettings);
    $('settings-search').addEventListener('input', renderSettings);

    initMcp();

    /* a click on the overlay closes the modal, the editor only closes with its own button */
    var overlays = document.querySelectorAll('.modal-overlay');
    for (var o = 0; o < overlays.length; o++) {
        overlays[o].addEventListener('click', function (e) {
            if (e.target === this && this.id !== 'editor-overlay') this.classList.remove('open');
        });
    }

    /* footer: switches tabs and shows the plugin version */
    var footerLinks = document.querySelectorAll('[data-footer-tab]');
    for (var f = 0; f < footerLinks.length; f++) {
        footerLinks[f].addEventListener('click', function () {
            switchTab(this.getAttribute('data-footer-tab'));
            window.scrollTo({ top: 0, behavior: 'smooth' });
        });
    }

    /* auto login from ?token= or a stored session */
    var urlToken = params.get('token');
    var savedToken = sessionStorage.getItem('kodaDashToken');
    var savedPassword = sessionStorage.getItem('kodaDashPassword');
    if (urlToken) {
        $('token-input').value = urlToken;
        if (savedPassword) $('password-input').value = savedPassword;
        doLogin();
    } else if (savedToken) {
        $('token-input').value = savedToken;
        if (savedPassword) $('password-input').value = savedPassword;
        doLogin();
    }
}

/* ------------------------------------------------------------------- mcp */
var mcpState = null;

function initMcp() {
    var enabled = $('mcp-enabled');
    if (!enabled) return;
    enabled.addEventListener('change', function () { saveMcp({ enabled: this.checked }); });
    $('mcp-readonly').addEventListener('change', function () { saveMcp({ readOnly: this.checked }); });
    $('mcp-cap-console').addEventListener('change', function () { saveMcp({ allowConsole: this.checked }); });
    $('mcp-cap-files').addEventListener('change', function () { saveMcp({ allowFileWrite: this.checked }); });
    $('mcp-cap-settings').addEventListener('change', function () { saveMcp({ allowSettings: this.checked }); });
    $('mcp-cap-plugins').addEventListener('change', function () { saveMcp({ allowPlugins: this.checked }); });
    $('mcp-cap-modrinth').addEventListener('change', function () { saveMcp({ allowModrinth: this.checked }); });
    $('mcp-regenerate').addEventListener('click', function () {
        if (!window.confirm('Regenerate the MCP token? The old token stops working immediately.')) return;
        saveMcp({ regenerate: true });
    });
    $('mcp-show-token').addEventListener('click', function () {
        var input = $('mcp-token');
        var show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        this.textContent = show ? 'Hide' : 'Show';
    });
    $('mcp-copy-token').addEventListener('click', function () {
        copyMcp($('mcp-token').value, 'Token copied');
    });
    $('mcp-copy-endpoint').addEventListener('click', function () {
        copyMcp($('mcp-endpoint').value, 'Endpoint copied');
    });
    var endpoint = $('mcp-endpoint');
    if (endpoint) endpoint.value = window.location.origin + '/mcp';
}

function loadMcp() {
    if (!$('mcp-card')) return;
    api('/api/mcp').then(function (d) {
        mcpState = d;
        renderMcp(d);
    }).catch(function (e) {
        var chip = $('mcp-state-chip');
        if (chip) chip.textContent = 'ERROR';
        showToast('MCP settings: ' + e.message, 'err');
    });
}

function renderMcp(d) {
    if (!d) return;
    $('mcp-enabled').checked = !!d.enabled;
    $('mcp-readonly').checked = !!d.readOnly;
    $('mcp-cap-console').checked = !!d.allowConsole;
    $('mcp-cap-files').checked = !!d.allowFileWrite;
    $('mcp-cap-settings').checked = !!d.allowSettings;
    $('mcp-cap-plugins').checked = !!d.allowPlugins;
    $('mcp-cap-modrinth').checked = !!d.allowModrinth;

    var readOnly = !!d.readOnly;
    ['mcp-cap-console', 'mcp-cap-files', 'mcp-cap-settings', 'mcp-cap-plugins', 'mcp-cap-modrinth'].forEach(function (id) {
        var el = $(id);
        if (el) el.disabled = readOnly;
    });

    var token = $('mcp-token');
    token.value = d.token || '';
    token.type = 'password';
    $('mcp-show-token').textContent = 'Show';
    $('mcp-show-token').disabled = !d.token;
    $('mcp-copy-token').disabled = !d.token;
    $('mcp-instructions').textContent = d.instructions || '';

    var chip = $('mcp-state-chip');
    chip.textContent = d.enabled ? 'On' : 'Off';
    chip.classList.toggle('selected', !!d.enabled);
}

function saveMcp(patch) {
    api('/api/mcp', { method: 'POST', body: patch }).then(function (d) {
        mcpState = d;
        renderMcp(d);
        showToast('MCP settings saved', 'ok');
    }).catch(function (e) {
        showToast('MCP settings: ' + e.message, 'err');
        loadMcp();
    });
}

function copyMcp(value, message) {
    if (!value) return;
    if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(value).then(function () { showToast(message, 'ok'); })
            .catch(function () { showToast('Clipboard blocked by the browser', 'err'); });
    } else {
        var ta = document.createElement('textarea');
        ta.value = value;
        document.body.appendChild(ta);
        ta.select();
        try { document.execCommand('copy'); showToast(message, 'ok'); } catch (e) {}
        ta.remove();
    }
}

/* ==========================================================================
   Automation, power saving, MOTD builder, resource packs and metrics history
   ========================================================================== */

var SCHEDULE_TYPES = [
    { value: 'restart', label: 'Restart' },
    { value: 'stop', label: 'Shutdown' },
    { value: 'announce', label: 'Announcement' },
    { value: 'command', label: 'Command' },
    { value: 'save', label: 'Save world' }
];

var MOTD_COLOURS = {
    '0': '#000000', '1': '#0000AA', '2': '#00AA00', '3': '#00AAAA', '4': '#AA0000',
    '5': '#AA00AA', '6': '#FFAA00', '7': '#AAAAAA', '8': '#555555', '9': '#5555FF',
    'a': '#55FF55', 'b': '#55FFFF', 'c': '#FF5555', 'd': '#FF55FF', 'e': '#FFFF55', 'f': '#FFFFFF'
};

var scheduleDraft = { id: '', type: 'restart', mode: 'interval' };

/** copies to the clipboard, with a hidden textarea as fallback on plain HTTP */
function copyText(text) {
    if (navigator.clipboard && window.isSecureContext) {
        return navigator.clipboard.writeText(text);
    }
    return new Promise(function (resolve) {
        var area = document.createElement('textarea');
        area.value = text;
        area.style.position = 'fixed';
        area.style.opacity = '0';
        document.body.appendChild(area);
        area.select();
        try { document.execCommand('copy'); } catch (e) {}
        document.body.removeChild(area);
        resolve();
    });
}

/** choice dialog, resolves with the picked value or false */
function choiceDialog(title, message, options) {
    return new Promise(function (resolve) {
        $('choice-title').textContent = title;
        $('choice-message').textContent = message || '';
        var box = $('choice-options');
        box.innerHTML = '';
        function cleanup() {
            $('choice-cancel').onclick = null;
            closeModal('choice-overlay');
        }
        options.forEach(function (opt) {
            var btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'chip';
            btn.textContent = opt.label;
            btn.addEventListener('click', function () { cleanup(); resolve(opt.value); });
            box.appendChild(btn);
        });
        $('choice-cancel').onclick = function () { cleanup(); resolve(false); };
        openModal('choice-overlay');
    });
}

/** renders everything on the settings tab that is not plain server.properties */
function renderTools() {
    var container = $('settings-tools');
    if (!container) return;
    container.innerHTML = ''
        + '<div class="card" style="margin-bottom:16px">'
        +   '<div class="card-title-row"><h2 class="card-title">Automation</h2>'
        +   '<button class="btn btn-tonal btn-sm" id="schedule-add">'
        +   '<svg class="icon icon-sm"><use href="icons.svg#i-add"></use></svg> Add job</button></div>'
        +   '<p class="card-sub">Scheduled restarts, commands and announcements, in the server time zone. '+'Restarts warn players in advance.</p>'
        +   '<div id="schedule-list" class="tools-list"><div class="muted small">Loading…</div></div>'
        + '</div>'
        + '<div class="card" style="margin-bottom:16px">'
        +   '<h2 class="card-title">Backups</h2>'
        +   '<p class="card-sub">Created by the app: world, configs and plugins in one ZIP. '
        +   'Restoring happens in the app, the list here shows what exists.</p>'
        +   '<div id="backup-list" class="tools-list"><div class="muted small">Loading…</div></div>'
        + '</div>'
        + '<div class="card" style="margin-bottom:16px">'
        +   '<div class="card-title-row"><h2 class="card-title">Power saving</h2>'
        +   '<label class="switch-row"><input type="checkbox" id="eff-enabled"><span>Active</span></label></div>'
        +   '<p class="card-sub">While nobody is online the view and simulation distance are lowered, which saves '
        +   'battery and heat on the phone. They are restored as soon as a player joins.</p>'
        +   '<div class="row" style="gap:12px;flex-wrap:wrap">'
        +     '<div class="field" style="margin:0"><label for="eff-minutes">Idle minutes</label>'
        +     '<input type="number" id="eff-minutes" class="input" min="1" max="240" style="max-width:120px"></div>'
        +     '<div class="field" style="margin:0"><label for="eff-view">View distance</label>'
        +     '<input type="number" id="eff-view" class="input" min="2" max="32" style="max-width:120px"></div>'
        +     '<div class="field" style="margin:0"><label for="eff-sim">Simulation distance</label>'
        +     '<input type="number" id="eff-sim" class="input" min="2" max="32" style="max-width:120px"></div>'
        +   '</div>'
        +   '<div class="row" style="margin-top:12px"><button class="btn btn-filled btn-sm" id="eff-save">Save</button>'
        +   '<span class="muted small" id="eff-state"></span></div>'
        + '</div>'
        + '<div class="card" style="margin-bottom:16px">'
        +   '<h2 class="card-title">Message of the day</h2>'
        +   '<p class="card-sub">Colour codes: &amp;a-&amp;f colours, &amp;l bold, &amp;o italic, &amp;n underline, &amp;r reset.</p>'
        +   '<input type="text" id="motd-input" class="input" maxlength="200" placeholder="Welcome to the server">'
        +   '<div class="motd-preview" id="motd-preview"></div>'
        +   '<div class="row" style="margin-top:10px"><button class="btn btn-filled btn-sm" id="motd-save">Save MOTD</button>'
        +   '<button class="btn btn-text btn-sm" id="motd-clear">Reset codes</button></div>'
        + '</div>'
        + '<div class="card" style="margin-bottom:16px">'
        +   '<h2 class="card-title">Resource pack</h2>'
        +   '<p class="card-sub">Packs in <span class="mono">resourcepacks/</span> can be served to every player. '
        +   'Use the file name for local packs or a full URL for external ones.</p>'
        +   '<div class="field"><label for="rp-url">Pack URL or file name</label>'
        +   '<input type="text" id="rp-url" class="input" placeholder="pack.zip"></div>'
        +   '<div class="field"><label for="rp-prompt">Prompt shown to players (optional)</label>'
        +   '<input type="text" id="rp-prompt" class="input" placeholder="This server uses a resource pack"></div>'
        +   '<div class="field"><label for="rp-sha1">SHA-1 of the pack (optional, recommended for URLs)</label>'
        +   '<input type="text" id="rp-sha1" class="input"></div>'
        +   '<label class="switch-row"><input type="checkbox" id="rp-require">'
        +   '<span>Require the pack to join (players are kicked while it loads)</span></label>'
        +   '<div id="rp-files" class="tools-list"></div>'
        +   '<div class="row" style="margin-top:12px"><button class="btn btn-filled btn-sm" id="rp-save">Save</button>'
        +   '<button class="btn btn-outlined btn-sm" id="rp-copy">Copy URL</button>'
        +   '<button class="btn btn-text btn-sm" id="rp-clear">Clear pack</button></div>'
        + '</div>';

    $('schedule-add').addEventListener('click', function () { openScheduleEditor(null); });
    $('eff-save').addEventListener('click', saveEfficiency);
    $('motd-input').addEventListener('input', updateMotdPreview);
    $('motd-save').addEventListener('click', saveMotd);
    $('motd-clear').addEventListener('click', function () {
        $('motd-input').value = $('motd-input').value.replace(/&[0-9a-fklmnor]/gi, '');
        updateMotdPreview();
    });
    $('rp-save').addEventListener('click', saveResourcePack);
    $('rp-copy').addEventListener('click', function () {
        var value = ($('rp-url').value || '').trim();
        if (!value) { showToast('No pack configured', 'err'); return; }
        copyText(value).then(function () { showToast('Pack URL copied', 'ok'); });
    });
    $('rp-clear').addEventListener('click', function () {
        $('rp-url').value = '';
        $('rp-sha1').value = '';
        $('rp-prompt').value = '';
        $('rp-require').checked = false;
        saveResourcePack();
    });

    initScheduleEditor();
    loadSchedule();
    loadBackupList();
    if (state.capabilities && state.capabilities.efficiency === false) {
        $('eff-enabled').closest('.card').hidden = true;
    } else loadEfficiency();
    loadMotd();
    if (state.capabilities && state.capabilities.mods) {
        $('rp-url').closest('.card').hidden = true;
    } else loadResourcePack();
}

/* ------------------------------------------------------------- automation */

function loadSchedule() {
    var list = $('schedule-list');
    if (!list) return;
    api('/api/schedule').then(function (d) {
        var jobs = d.jobs || [];
        state.scheduleEditable = d.editable !== false;
        var addButton = $('schedule-add');
        if (addButton) addButton.classList.toggle('hidden', !state.scheduleEditable);
        if (!jobs.length) {
            list.innerHTML = '<div class="muted small">No jobs yet. A nightly restart and a world save at '
                + 'midday are the usual starting point.</div>';
            return;
        }
        list.innerHTML = (state.scheduleEditable ? '' :
                '<div class="muted small" style="margin-bottom:8px">These jobs are created in the KodaHosting app '
                + 'and executed on the phone. Edit them there - the list here is read-only.</div>')
            + jobs.map(scheduleRow).join('');
        var rows = list.querySelectorAll('[data-schedule-action]');
        for (var i = 0; i < rows.length; i++) {
            rows[i].addEventListener('click', function (ev) {
                ev.stopPropagation();
                var action = this.getAttribute('data-schedule-action');
                var id = this.getAttribute('data-schedule-id');
                if (action === 'edit') openScheduleEditor(id);
                else if (action === 'remove') {
                    confirmDialog('Delete job', 'Remove this scheduled job?', false).then(function (ok) {
                        if (!ok) return;
                        api('/api/schedule', { method: 'POST', body: { action: 'remove', id: id } })
                            .then(function () { showToast('Job removed', 'ok'); loadSchedule(); })
                            .catch(function (e) { showToast(e.message, 'err'); });
                    });
                } else if (action === 'run') {
                    api('/api/schedule', { method: 'POST', body: { action: 'run', id: id } })
                        .then(function (r) { showToast(r.result || 'Job started', 'ok'); loadSchedule(); })
                        .catch(function (e) { showToast(e.message, 'err'); });
                } else if (action === 'toggle') {
                    var job = jobs.filter(function (j) { return j.id === id; })[0];
                    if (!job) return;
                    job.enabled = !job.enabled;
                    api('/api/schedule', { method: 'POST', body: { action: 'save', entry: job } })
                        .then(function () { loadSchedule(); })
                        .catch(function (e) { showToast(e.message, 'err'); });
                }
            });
        }
    }).catch(function (e) {
        list.innerHTML = '<div class="muted small">' + escapeHtml(e.message) + '</div>';
    });
}

function scheduleRow(job) {
    var editable = state.scheduleEditable !== false;
    var typeLabel = (SCHEDULE_TYPES.filter(function (t) { return t.value === job.type; })[0] || {}).label || job.type;
    var detail = job.type === 'announce' || job.type === 'command' ? (job.value || '') : '';
    return '<div class="tools-row' + (job.enabled ? '' : ' muted') + '">'
        + '<div class="tools-main">'
        +   '<div class="tools-title">' + escapeHtml(typeLabel)
        +   (job.onlyWhenEmpty ? ' <span class="badge badge-muted">only when empty</span>' : '')
        +   (!job.enabled ? ' <span class="badge badge-muted">paused</span>' : '') + '</div>'
        +   '<div class="tools-meta">' + escapeHtml(job.description || '')
        +   (job.nextRunText ? ' · next ' + escapeHtml(job.nextRunText) : '') + '</div>'
        +   (detail ? '<div class="tools-meta mono">' + escapeHtml(detail) + '</div>' : '')
        + '</div>'
        + '<div class="tools-actions">'
        +   (editable ? '' : '')
        +   '<button class="btn btn-text btn-sm' + (editable ? '' : ' hidden') + '" data-schedule-action="run" data-schedule-id="' + job.id + '">Run now</button>'
        +   '<button class="btn btn-text btn-sm" data-schedule-action="toggle" data-schedule-id="' + job.id + '">'
        +   (job.enabled ? 'Pause' : 'Resume') + '</button>'
        +   '<button class="btn btn-text btn-sm" data-schedule-action="edit" data-schedule-id="' + job.id + '">Edit</button>'
        +   '<button class="btn btn-text btn-sm danger" data-schedule-action="remove" data-schedule-id="' + job.id + '">Delete</button>'
        + '</div></div>';
}

function initScheduleEditor() {
    var typeBox = $('schedule-type');
    var modeBox = $('schedule-mode');
    typeBox.innerHTML = SCHEDULE_TYPES.map(function (t) {
        return '<button type="button" class="chip" data-schedule-type="' + t.value + '">' + t.label + '</button>';
    }).join('');
    modeBox.innerHTML = ''
        + '<button type="button" class="chip" data-schedule-mode="interval">Every N minutes</button>'
        + '<button type="button" class="chip" data-schedule-mode="daily">Daily at a time</button>';

    typeBox.addEventListener('click', function (ev) {
        var btn = ev.target.closest('[data-schedule-type]');
        if (!btn) return;
        scheduleDraft.type = btn.getAttribute('data-schedule-type');
        syncScheduleEditor();
    });
    modeBox.addEventListener('click', function (ev) {
        var btn = ev.target.closest('[data-schedule-mode]');
        if (!btn) return;
        scheduleDraft.mode = btn.getAttribute('data-schedule-mode');
        syncScheduleEditor();
    });
    $('schedule-close').addEventListener('click', function () { closeModal('schedule-overlay'); });
    $('schedule-cancel').addEventListener('click', function () { closeModal('schedule-overlay'); });
    $('schedule-submit').addEventListener('click', saveScheduleJob);
}

function openScheduleEditor(id) {
    if (!id) { fillScheduleEditor(null); return; }
    api('/api/schedule').then(function (d) {
        var job = (d.jobs || []).filter(function (j) { return j.id === id; })[0] || null;
        fillScheduleEditor(job);
    }).catch(function (e) { showToast(e.message, 'err'); });
}

function fillScheduleEditor(job) {
    scheduleDraft.id = job ? job.id : '';
    scheduleDraft.type = job ? job.type : 'restart';
    scheduleDraft.mode = job ? job.mode : 'interval';
    $('schedule-title').textContent = job ? 'Edit job' : 'New job';
    $('schedule-value').value = job ? (job.value || '') : '';
    $('schedule-time').value = job ? (job.time || '04:00') : '04:00';
    $('schedule-interval').value = job ? (job.intervalMinutes || 180) : 180;
    $('schedule-empty').checked = job ? !!job.onlyWhenEmpty : false;
    syncScheduleEditor();
    openModal('schedule-overlay');
}

function syncScheduleEditor() {
    var chips = document.querySelectorAll('[data-schedule-type]');
    for (var i = 0; i < chips.length; i++) {
        chips[i].classList.toggle('selected', chips[i].getAttribute('data-schedule-type') === scheduleDraft.type);
    }
    var modes = document.querySelectorAll('[data-schedule-mode]');
    for (var m = 0; m < modes.length; m++) {
        modes[m].classList.toggle('selected', modes[m].getAttribute('data-schedule-mode') === scheduleDraft.mode);
    }
    var needsValue = scheduleDraft.type === 'announce' || scheduleDraft.type === 'command';
    $('schedule-value-field').classList.toggle('hidden', !needsValue);
    $('schedule-value').placeholder = scheduleDraft.type === 'command'
        ? 'e.g. weather clear' : 'e.g. Restart in 5 minutes (&e for colour)';
    $('schedule-time-field').classList.toggle('hidden', scheduleDraft.mode !== 'daily');
    $('schedule-interval-field').classList.toggle('hidden', scheduleDraft.mode !== 'interval');
}

function saveScheduleJob() {
    var entry = {
        id: scheduleDraft.id,
        type: scheduleDraft.type,
        value: $('schedule-value').value,
        mode: scheduleDraft.mode,
        time: $('schedule-time').value || '04:00',
        intervalMinutes: parseInt($('schedule-interval').value, 10) || 180,
        onlyWhenEmpty: $('schedule-empty').checked,
        enabled: true
    };
    api('/api/schedule', { method: 'POST', body: { action: 'save', entry: entry } })
        .then(function () {
            closeModal('schedule-overlay');
            showToast('Job saved', 'ok');
            loadSchedule();
        })
        .catch(function (e) { showToast(e.message, 'err'); });
}

/* ---------------------------------------------------------------- backups */

/**
 * backups are created, restored and deleted in the app. the dashboard shows what exists so
 * the owner can see at a glance whether the nightly job actually ran.
 */
function loadBackupList() {
    var box = $('backup-list');
    if (!box) return;
    api('/api/backups').then(function (d) {
        if (!d || !d.available) {
            box.innerHTML = '<div class="muted small">No backup index yet - turn on backups in the app '
                + '(server → settings → backups).</div>';
            return;
        }
        var items = d.backups || [];
        var mode = d.mode === 'daily' ? 'daily' : (d.mode === 'on_stop' ? 'when the server stops' : 'off');
        var head = '<div class="tools-meta">' + items.length + ' backup(s), keeps ' + (d.keep || 3)
            + ', schedule: ' + escapeHtml(mode) + '</div>';
        if (!items.length) {
            box.innerHTML = head + '<div class="muted small">No backups stored yet.</div>';
            return;
        }
        box.innerHTML = head + items.map(function (item) {
            var when = new Date(Number(item.time) || 0);
            return '<div class="tools-row"><div class="tools-main">'
                + '<div class="tools-title mono">' + escapeHtml(item.name) + '</div>'
                + '<div class="tools-meta">' + escapeHtml(when.toLocaleString()) + ' · '
                + (item.sizeMb || 0) + ' MB</div></div></div>';
        }).join('');
    }).catch(function () {
        box.innerHTML = '<div class="muted small">Backup list unavailable.</div>';
    });
}

/* ------------------------------------------------------------ power saving */

function loadEfficiency() {
    api('/api/efficiency').then(function (d) {
        $('eff-enabled').checked = !!d.enabled;
        $('eff-minutes').value = d.idleMinutes;
        $('eff-view').value = d.viewDistance;
        $('eff-sim').value = d.simulationDistance;
        $('eff-state').textContent = d.throttled
            ? 'Currently saving power (no players online).'
            : (d.enabled ? 'Watching for idle time.' : 'Off.');
    }).catch(function () {});
}

function saveEfficiency() {
    api('/api/efficiency', {
        method: 'POST',
        body: {
            enabled: $('eff-enabled').checked,
            idleMinutes: parseInt($('eff-minutes').value, 10) || 10,
            viewDistance: parseInt($('eff-view').value, 10) || 4,
            simulationDistance: parseInt($('eff-sim').value, 10) || 4
        }
    }).then(function () {
        showToast('Power saving saved', 'ok');
        loadEfficiency();
    }).catch(function (e) { showToast(e.message, 'err'); });
}

/* ----------------------------------------------------------- MOTD builder */

function motdToHtml(text) {
    var str = String(text || '').replace(/§/g, '&');
    var tokens = str.split(/(&[0-9a-fklmnor])/i);
    var colour = null, bold = false, italic = false, underline = false, strike = false;
    var html = '';
    tokens.forEach(function (token) {
        if (/^&[0-9a-f]$/i.test(token)) {
            colour = MOTD_COLOURS[token.charAt(1).toLowerCase()];
            bold = italic = underline = strike = false;
            return;
        }
        if (/^&l$/i.test(token)) { bold = true; return; }
        if (/^&o$/i.test(token)) { italic = true; return; }
        if (/^&n$/i.test(token)) { underline = true; return; }
        if (/^&m$/i.test(token)) { strike = true; return; }
        if (/^&r$/i.test(token)) { colour = null; bold = italic = underline = strike = false; return; }
        if (!token) return;
        var css = colour ? 'color:' + colour + ';' : '';
        if (bold) css += 'font-weight:700;';
        if (italic) css += 'font-style:italic;';
        if (underline) css += 'text-decoration:underline;';
        if (strike) css += 'text-decoration:line-through;';
        html += '<span style="' + css + '">' + escapeHtml(token) + '</span>';
    });
    return html || '<span class="muted">(empty)</span>';
}

function updateMotdPreview() {
    $('motd-preview').innerHTML = motdToHtml($('motd-input').value);
}

function loadMotd() {
    var props = state.settings || {};
    var raw = props.motd != null ? String(props.motd) : '';
    // server.properties stores colours as \u00A7 escapes, show them as section signs again
    $('motd-input').value = raw.replace(/\\u00a7/gi, '§');
    updateMotdPreview();
}

function saveMotd() {
    // roh senden: der Server escaped fuer die Datei (ISO-8859-1, Unicode-Escapes)
    var value = $('motd-input').value;
    api('/api/settings', { method: 'POST', body: { properties: { motd: value } } })
        .then(function () {
            state.settings.motd = value;
            showToast('MOTD saved', 'ok');
        })
        .catch(function (e) { showToast(e.message, 'err'); });
}

/* -------------------------------------------------------- resource packs */

function loadResourcePack() {
    var props = state.settings || {};
    $('rp-url').value = props['resource-pack'] != null ? String(props['resource-pack']) : '';
    $('rp-prompt').value = props['resource-pack-prompt'] != null ? String(props['resource-pack-prompt']) : '';
    $('rp-sha1').value = props['resource-pack-sha1'] != null ? String(props['resource-pack-sha1']) : '';
    $('rp-require').checked = String(props['require-resource-pack']) === 'true';

    var list = $('rp-files');
    api('/api/files/resourcepacks').then(function (d) {
        var entries = (d.entries || []).filter(function (e) { return e.type === 'file'; });
        if (!entries.length) {
            list.innerHTML = '<div class="muted small">No packs uploaded yet - add them in the Files tab.</div>';
            return;
        }
        list.innerHTML = entries.map(function (e) {
            return '<div class="tools-row"><div class="tools-main">'
                + '<div class="tools-title mono">' + escapeHtml(e.name) + '</div>'
                + '<div class="tools-meta">' + formatMegabytes(e.size || 0) + '</div></div>'
                + '<div class="tools-actions"><button class="btn btn-text btn-sm" data-rp-use="' + escapeHtml(e.name) + '">Use</button></div>'
                + '</div>';
        }).join('');
        var buttons = list.querySelectorAll('[data-rp-use]');
        for (var i = 0; i < buttons.length; i++) {
            buttons[i].addEventListener('click', function () {
                $('rp-url').value = this.getAttribute('data-rp-use');
                saveResourcePack();
            });
        }
    }).catch(function () {
        list.innerHTML = '<div class="muted small">No resourcepacks folder yet.</div>';
    });
}

function saveResourcePack() {
    var props = {
        'resource-pack': $('rp-url').value.trim(),
        'resource-pack-prompt': $('rp-prompt').value.trim(),
        'resource-pack-sha1': $('rp-sha1').value.trim(),
        'require-resource-pack': $('rp-require').checked ? 'true' : 'false'
    };
    api('/api/settings', { method: 'POST', body: { properties: props } })
        .then(function () {
            Object.keys(props).forEach(function (k) { state.settings[k] = props[k]; });
            showToast('Resource pack saved', 'ok');
        })
        .catch(function (e) { showToast(e.message, 'err'); });
}

/* ------------------------------------------------------- metrics history */

var metricsColours = { tps: '#FF6A00', ram: '#FF8C38', players: '#4ADE80' };

/**
 * draws one series into an SVG element (viewBox 0 0 300 70). continuous line with a subtle
 * fill, the y axis starts at 0 so the shape of the curve means something.
 */
function drawChart(svgId, values, options) {
    var svg = $(svgId);
    if (!svg) return;
    var width = 300, height = 70;
    if (!values || values.length < 2) {
        svg.innerHTML = '<text x="150" y="38" text-anchor="middle" class="chart-empty">collecting data…</text>';
        return;
    }
    var min = options.min != null ? options.min : Math.min.apply(null, values);
    var max = options.max != null ? options.max : Math.max.apply(null, values);
    if (max - min < 1) max = min + 1;
    var stepX = width / (values.length - 1);
    var points = values.map(function (value, index) {
        var clamped = Math.max(min, Math.min(max, value));
        var y = height - 4 - ((clamped - min) / (max - min)) * (height - 10);
        return [index * stepX, y];
    });
    var line = points.map(function (p, i) { return (i ? 'L' : 'M') + p[0].toFixed(1) + ' ' + p[1].toFixed(1); }).join(' ');
    var area = line + ' L' + width + ' ' + height + ' L0 ' + height + ' Z';
    svg.innerHTML = '<path d="' + area + '" fill="' + options.colour + '" opacity="0.08"></path>'
        + '<path d="' + line + '" fill="none" stroke="' + options.colour + '" stroke-width="1.8" '
        + 'vector-effect="non-scaling-stroke" stroke-linejoin="round" stroke-linecap="round"></path>';
}

function loadMetrics(force) {
    var now = Date.now();
    if (!force && state.metricsLoadedAt && now - state.metricsLoadedAt < 20000) return;
    state.metricsLoadedAt = now;
    api('/api/stats/history').then(function (d) {
        var history = (d.history || []).slice(-Math.ceil((state.metricRange || 30) * 60 / (d.intervalSeconds || 10)));
        var tps = history.map(function (s) { return Number(s.tps) || 0; });
        var ram = history.map(function (s) { return Number(s.ramUsedMb) || 0; });
        var players = history.map(function (s) { return Number(s.players) || 0; });
        drawChart('chart-tps', tps, { min: 0, max: 20, colour: metricsColours.tps });
        drawChart('chart-ram', ram, { min: 0, colour: metricsColours.ram });
        drawChart('chart-players', players, { min: 0, colour: metricsColours.players });

        if (tps.length) {
            $('metric-tps-now').textContent = tps[tps.length - 1].toFixed(1);
            $('metric-ram-now').textContent = (ram[ram.length - 1] || 0) + ' MB';
            $('metric-players-now').textContent = String(players[players.length - 1] || 0);
        }
        var note = $('metrics-note');
        if (note) {
            var minutes = Math.round((tps.length * (d.intervalSeconds || 10)) / 60);
            note.textContent = tps.length
                ? (tps.length + ' samples, about ' + Math.max(1, minutes) + ' min')
                : 'recording…';
        }
        var graphs = ['chart-tps', 'chart-ram', 'chart-players'].map($);
        var summary = note.textContent;
        function inspect(index, active) {
            if (!history.length) return;
            var point = history[index];
            $('metric-tps-now').textContent = tps[index].toFixed(1);
            $('metric-ram-now').textContent = ram[index] + ' MB';
            $('metric-players-now').textContent = String(players[index]);
            note.textContent = active ? new Date(point.t || point.updatedAt).toLocaleTimeString() : summary;
            graphs.forEach(function (svg) {
                var old = svg.querySelector('line');
                if (old) old.remove();
                if (!active) return;
                var line = document.createElementNS('http://www.w3.org/2000/svg', 'line');
                var x = 300 * index / Math.max(1, history.length - 1);
                line.setAttribute('x1', x); line.setAttribute('x2', x);
                line.setAttribute('y2', 70); line.setAttribute('stroke', 'currentColor');
                svg.appendChild(line);
            });
        }
        graphs.forEach(function (svg) {
            svg.style.touchAction = 'pan-y';
            svg.onpointermove = svg.onpointerdown = function (event) {
                var box = svg.getBoundingClientRect();
                var fraction = Math.max(0, Math.min(1, (event.clientX - box.left) / box.width));
                inspect(Math.round(fraction * (history.length - 1)), true);
            };
            svg.onpointerleave = svg.onpointercancel = function () { inspect(history.length - 1, false); };
        });
    }).catch(function () {});
}

/** read-only ender chest view (27 slots) in the player modal */
function openEnderChest(playerName) {
    api('/api/players/enderchest?player=' + encodeURIComponent(playerName)).then(function (d) {
        var slots = d.slots || [];
        $('player-modal-title').textContent = playerName + ' · Ender chest';
        var html = '<p class="muted small">Read-only view of the ender chest (27 slots).</p>'
            + '<div class="inv-grid" style="margin-top:12px">'
            + slots.map(function (item) {
                if (!item) return '<div class="inv-slot"></div>';
                var label = prettyItemName(item.type) + ' x' + item.amount;
                return '<div class="inv-slot filled" title="' + escapeHtml(label) + '">'
                    + itemIcon(item.type, item.amount) + '</div>';
            }).join('')
            + '</div>';
        $('player-modal-body').innerHTML = html;
        $('player-modal-actions').innerHTML = '<button class="btn btn-text" id="ender-chest-close">Close</button>';
        $('ender-chest-close').addEventListener('click', function () { closeModal('player-overlay'); });
        openModal('player-overlay');
    }).catch(function (e) { showToast(e.message, 'err'); });
}

document.addEventListener('DOMContentLoaded', init);
