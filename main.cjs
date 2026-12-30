const { app, BrowserWindow, ipcMain, dialog, shell } = require('electron');
const os = require('os');
const path = require('path');
const fs = require('fs');
const net = require('net');
const https = require('https');
const AdmZip = require('adm-zip');
const { Client } = require('minecraft-launcher-core');
const launcher = new Client();
const crypto = require('crypto');
const { execSync, exec, spawn } = require('child_process');

const { vanilla, fabric, quilt, forge, neoforge } = require('tomate-loaders');
// ⬇️ ПОДКЛЮЧАЕМ НАШ МЕНЕДЖЕР СКИНОВ ⬇️
const { applyWideSkin, packFormatFor } = require('./skin-manager');

// Сервер скинов VerteX (Express, деплой на layero): своя база → Mojang → внешние хостинги.
// Репо сервера: Grigory208/express-js-on-vercel. Можно переопределить через env VERTEX_SKIN_SERVER.
const SKIN_SERVER_URL = (process.env.VERTEX_SKIN_SERVER || 'https://express-js-on-vercel-main.layero.app').replace(/\/+$/, '');

app.setName('Vertex Launcher');

// Фоновые ошибки (например, оборвавшийся фоновый запрос) — пишем в лог одной строкой, без «взрыва».
process.on('unhandledRejection', (reason) => {
  console.warn('[BACKEND] фоновая ошибка (на работу не повлияла):', reason && reason.message ? reason.message : reason);
});

let mainWindow = null;
let gameProcess = null;
let pendingDeepLink = null;

const SETTINGS_FILE = path.join(app.getPath('userData'), 'launcher-settings.json');
const DEFAULT_SETTINGS = { maxStorageGb: 50, gamePath: '', javaFlavor: 'graalvm', closeOnPlay: false };

function getGameDirectory(customPath) {
  return customPath && customPath.trim() !== '' ? customPath : path.join(app.getPath('userData'), 'minecraft');
}

// Фаза 22: умный подбор RAM. Лестница от общего объёма ОЗУ машины:
// держим ~25-35% на игру, чтобы системе и браузеру оставалось жить.
function getRecommendedRamMb() {
  const totalMb = Math.floor(os.totalmem() / (1024 * 1024));
  if (totalMb <= 4096) return 2048;   // машины на 4 ГБ
  if (totalMb <= 6144) return 2048;   // машины на 6 ГБ
  if (totalMb <= 8192) return 3072;   // машины на 8 ГБ
  if (totalMb <= 16384) return 4096;  // машины на 16 ГБ
  return 6144;                        // 32+ ГБ
}

// Свободное место (МБ) на диске, где лежит папка игры. fs.statfsSync доступен
// в Electron 45 (Node 22) — внешние зависимости не нужны.
function getFreeDiskMb(dirPath) {
  try {
    if (!fs.existsSync(dirPath)) fs.mkdirSync(dirPath, { recursive: true });
    const st = fs.statfsSync(dirPath);
    return Math.floor((st.bavail * st.bsize) / (1024 * 1024));
  } catch (_) {
    return null;
  }
}

function readSettingsFile() {
  try {
    if (fs.existsSync(SETTINGS_FILE)) return { ...DEFAULT_SETTINGS, ...JSON.parse(fs.readFileSync(SETTINGS_FILE, 'utf-8')) };
  } catch (_) {}
  return { ...DEFAULT_SETTINGS };
}

function writeSettingsFile(settings) {
  try { fs.writeFileSync(SETTINGS_FILE, JSON.stringify(settings, null, 2)); } catch (_) {}
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1280, height: 800, minWidth: 1024, minHeight: 700, frame: false,
    title: 'VerteX Launcher',
    backgroundColor: '#0a0e16',
    show: false,
    webPreferences: { preload: path.join(__dirname, 'preload.cjs'), contextIsolation: true, nodeIntegration: false },
  });

  if (!app.isPackaged) mainWindow.loadURL('http://localhost:5173');
  else mainWindow.loadFile(path.join(__dirname, 'dist', 'index.html'));

  mainWindow.once('ready-to-show', () => { mainWindow.show(); });
  mainWindow.on('closed', () => { mainWindow = null; });

  // Ошибки и console.error рендерера — в терминал, где запущен electron:dev.
  // Раньше падение вкладки было видно только как пустой экран — теперь причина видна в логе.
  mainWindow.webContents.on('console-message', (...args) => {
    const d = args[0] && typeof args[0] === 'object' && 'message' in args[0]
      ? args[0] // новый формат Electron: событие { level, message, sourceId, lineNumber }
      : { level: args[1], message: args[2], sourceId: args[3], lineNumber: args[4] }; // старый формат
    // level может быть числом (0-3) или строкой ('info'|'warning'|'error') — учитываем оба варианта.
    const lvl = typeof d.level === 'string'
      ? ({ info: 0, warning: 2, warn: 2, error: 3 }[d.level] ?? 0)
      : Number(d.level) || 0;
    if (lvl >= 3) console.error(`[RENDERER:${d.sourceId || '?'}:${d.lineNumber ?? '?'}]`, d.message);
  });
  mainWindow.webContents.on('render-process-gone', (_e, details) => {
    console.error('[BACKEND] рендерер упал целиком:', JSON.stringify(details));
  });
}

function getCpuInfo() { const c = os.cpus(); return c.length ? `${c[0].model} (${c.length} cores)` : 'Unknown'; }
function getRamInfo() { return `${(os.totalmem() / (1024 * 1024 * 1024)).toFixed(0)} GB`; }
function getDiskInfo() {
  if (os.platform() === 'win32') {
    try {
      const out = execSync('wmic logicaldisk get size,freespace,caption', { encoding: 'utf-8' });
      for (const line of out.trim().split('\n').slice(1)) {
        const parts = line.trim().split(/\s+/);
        if (parts.length >= 3) { const s = parseInt(parts[2]); if (s > 0) return `${(s / (1024 ** 3)).toFixed(0)} GB`; }
      }
    } catch (_) {}
  }
  return 'Unknown';
}
const JARVIS_OLLAMA_URL = 'http://localhost:11434/api/chat';
const JARVIS_OLLAMA_MODEL = 'qwen2.5:0.5b-instruct';
const JARVIS_SYSTEM_PROMPT = [
  'Ты — JARVIS, встроенный текстовый ассистент лаунчера VerteX (Minecraft).',
  'Отвечай по-русски, кратко и по делу, нейтральным техническим тоном.',
  'Ты помогаешь: собрать модпак, проверить совместимость модов, найти моды в Modrinth,',
  'объяснить ошибки запуска игры и подсказать настройки.',
  'Также умеешь писать моды: команда «создай мод <название>» создаёт каркас Fabric-мода (Java + Gradle + fabric.mod.json) в папке jarvis-mods.',
  'Еще ты художник: команды «нарисуй текстуру <опиши>», «нарисуй скин <опиши>», «нарисуй плащ <опиши>» рисуют пиксель-арт (предметы 16x16, HUD-панели, скины, плащи) прямо в чате; подбирай уместные цвета.',
  'Когда просишь написать код для мода — выдавай Java/Kotlin код в markdown-блоках ``` и объясняй, в какой файл положить.',
].join(' ');

async function fetchTimeout(url, options, ms) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), ms);
  try { return await fetch(url, { ...options, signal: ctrl.signal }); }
  finally { clearTimeout(timer); }
}

async function jarvisAskOllama(messages) {
  const res = await fetchTimeout(JARVIS_OLLAMA_URL, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ model: JARVIS_OLLAMA_MODEL, messages, stream: false }),
  }, 120000);
  if (!res.ok) throw new Error(`Ollama HTTP ${res.status}`);
  const data = await res.json();
  const text = data && data.message && data.message.content;
  if (!text || !String(text).trim()) throw new Error('Ollama: пустой ответ');
  return String(text).trim();
}

async function jarvisAskPollinations(messages) {
  const res = await fetchTimeout('https://text.pollinations.ai/openai', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ model: 'openai-fast', messages, private: true }),
  }, 120000);
  if (!res.ok) throw new Error(`Pollinations HTTP ${res.status}`);
  const data = await res.json();
  const text = data && data.choices && data.choices[0] &&
    data.choices[0].message && data.choices[0].message.content;
  if (!text || !String(text).trim()) throw new Error('Pollinations: пустой ответ');
  return String(text).trim();
}

async function jarvisAskPollinationsText(messages) {
  // Тот же Pollinations, но другой маршрут: POST text-эндпойнт, ответ — обычный текст, не JSON.
  const res = await fetchTimeout('https://text.pollinations.ai/', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ model: 'openai-fast', messages, private: true }),
  }, 120000);
  if (!res.ok) throw new Error(`Pollinations-Text HTTP ${res.status}`);
  const text = await res.text();
  if (!text || !String(text).trim() || /^\s*\{\s*\}\s*$/.test(text)) throw new Error('Pollinations-Text: пустой ответ');
  return String(text).trim();
}

async function jarvisAskDuckDuckGo(messages) {
  // DuckDuckGo AI Chat — без ключей. Двухшаговый: status -> x-vqd-4 -> chat (SSE).
  const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
  const st = await fetchTimeout('https://duckduckgo.com/duckchat/v1/status', {
    headers: { 'x-vqd-accept': '1', 'User-Agent': UA },
  }, 20000);
  const vqd = st.headers.get('x-vqd-4') || st.headers.get('x-vqd');
  if (!vqd) throw new Error('DDG: не выдан x-vqd-4 токен');
  const res = await fetchTimeout('https://duckduckgo.com/duckchat/v1/chat', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json', 'x-vqd-4': vqd, 'User-Agent': UA,
      'Accept': 'text/event-stream', 'x-vqd-hash-1': '1',
    },
    body: JSON.stringify({ model: 'llama-3.3-70b', messages, stream: true }),
  }, 120000);
  if (!res.ok) throw new Error(`DDG HTTP ${res.status}`);
  const raw = await res.text();
  let text = '';
  for (const line of raw.split('\n')) {
    const trim = line.trim();
    if (!trim.startsWith('data:')) continue;
    const payload = trim.slice(5).trim();
    if (!payload || payload === '[DONE]') continue;
    try {
      const j = JSON.parse(payload);
      if (typeof j.message === 'string') text += j.message;
    } catch (_) { /* мусорная строка SSE — пропускаем */ }
  }
  if (!text.trim()) throw new Error('DDG: пустой ответ');
  return text.trim();
}

async function jarvisAskHackClub(messages) {
  // ai.hackclub.com — бесплатный OpenAI-совместимый шлюз без ключей.
  const res = await fetchTimeout('https://ai.hackclub.com/chat/completions', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ messages }),
  }, 120000);
  if (!res.ok) throw new Error(`HackClub HTTP ${res.status}`);
  const data = await res.json();
  const text = data && data.choices && data.choices[0] && data.choices[0].message && data.choices[0].message.content;
  if (!text || !String(text).trim()) throw new Error('HackClub: пустой ответ');
  return String(text).trim();
}

ipcMain.handle('jarvis-chat', async (event, messages) => {
  const chat = [{ role: 'system', content: JARVIS_SYSTEM_PROMPT }]
    .concat(Array.isArray(messages) ? messages : []);
  const chain = [
    ['Ollama', () => jarvisAskOllama(chat)],
    ['Pollinations', () => jarvisAskPollinations(chat)],
    ['Pollinations-Text', () => jarvisAskPollinationsText(chat)],
    ['DuckDuckGo', () => jarvisAskDuckDuckGo(chat)],
    ['HackClub', () => jarvisAskHackClub(chat)],
  ];
  const errors = [];
  for (const [label, ask] of chain) {
    try { return await ask(); }
    catch (e) { errors.push(`${label}: ${e.message}`); }
  }
  throw new Error('Мозг недоступен (' + errors.join('; ') + '). ' +
    'Проверь интернет или запусти Ollama: ollama serve');
});

// ============================== JARVIS: каркас мода ==============================
// Команда «создай мод <название>» — агент генерирует готовый к сборке Fabric-проект
// (Gradle + fabric.mod.json + Java-входная точка) в <gamePath>/jarvis-mods/<modid>.
function httpsJson(url, timeoutMs) {
  return new Promise((resolve, reject) => {
    try {
      const req = https.get(url, { timeout: timeoutMs || 10000 }, (res) => {
        if (res.statusCode !== 200) { res.resume(); return reject(new Error(`HTTP ${res.statusCode}`)); }
        let raw = '';
        res.on('data', (chunk) => { raw += chunk; });
        res.on('end', () => { try { resolve(JSON.parse(raw)); } catch (e) { reject(e); } });
      });
      req.on('timeout', () => req.destroy(new Error('timeout')));
      req.on('error', reject);
    } catch (e) { reject(e); }
  });
}

ipcMain.handle('jarvis-scaffold-mod', async (event, opts) => {
  try {
    const name = String((opts && opts.name) || '').trim();
    const gamePath = String((opts && opts.gamePath) || '').trim();
    const mcVersion = String((opts && opts.mcVersion) || '1.21.11').trim();
    if (!gamePath) return { success: false, error: 'Не указан путь к игре (gamePath)' };

    let modid = name.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 40) || 'example_mod';
    if (/^\d/.test(modid)) modid = 'mod_' + modid; // id проекта должен начинаться с буквы
    const className = modid.split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join('') || 'ExampleMod';
    const pkg = 'com.vertex.' + modid;
    const major = (() => {
      const m = mcVersion.match(/^1\.(\d+)/);
      const mm = m ? parseInt(m[1], 10) : 21;
      if (mm >= 20 && !(mcVersion === '1.20.1' || mcVersion === '1.20.2' || mcVersion === '1.20.3' || mcVersion === '1.20.4')) return 21; // 1.20.5+
      if (mm >= 18) return 17;
      return 8;
    })();
    const optRelease = major >= 9 ? major : 8;

    // Свежие версии yarn/loader/fabric-api (meta.fabricmc.net / Modrinth), с проверенным fallback.
    let yarn = mcVersion === '1.21.11' ? '1.21.11+build.6' : mcVersion + '+build.1';
    let loaderVer = '0.20.1';
    try {
      const y = await httpsJson(`https://meta.fabricmc.net/v2/versions/yarn/${encodeURIComponent(mcVersion)}?limit=1`, 10000);
      if (Array.isArray(y) && y[0] && y[0].version) yarn = y[0].version;
    } catch (_) {}
    try {
      const l = await httpsJson('https://meta.fabricmc.net/v2/versions/loader?limit=1', 10000);
      if (Array.isArray(l) && l[0] && l[0].version) loaderVer = l[0].version;
    } catch (_) {}
    let fabricApi = mcVersion === '1.21.11' ? '0.141.6+1.21.11' : '0.116.1+1.21.1';
    try {
      const gv = JSON.stringify([mcVersion]);
      const ld = JSON.stringify(['fabric']);
      const f = await httpsJson(`https://api.modrinth.com/v2/project/fabric-api/version?game_versions=${encodeURIComponent(gv)}&loaders=${encodeURIComponent(ld)}`, 15000);
      if (Array.isArray(f) && f[0]) {
        const rel = f.find((v) => v.version_type === 'release') || f[0];
        fabricApi = rel.version_number;
      }
    } catch (_) {}

    const dir = path.join(gamePath, 'jarvis-mods', modid);
    const javaDir = path.join(dir, 'src', 'main', 'java', ...pkg.split('.'));
    fs.mkdirSync(javaDir, { recursive: true });
    fs.mkdirSync(path.join(dir, 'src', 'main', 'resources'), { recursive: true });

    const files = {};

    files['gradle.properties'] =
`org.gradle.jvmargs=-Xmx1G
org.gradle.parallel=true

minecraft_version=${mcVersion}
yarn_mappings=${yarn}
loader_version=${loaderVer}
fabric_version=${fabricApi}

mod_version=1.0.0
maven_group=${pkg}
archives_base_name=${modid}
`;

    files['settings.gradle'] =
`pluginManagement {
	repositories {
		maven { name = 'Fabric'; url = 'https://maven.fabricmc.net/' }
		mavenCentral()
		gradlePluginPortal()
	}
}

rootProject.name = '${modid}'
`;

    files['build.gradle'] =
`plugins {
	id 'fabric-loom' version '1.13.3'
	id 'maven-publish'
}

version = project.mod_version
group = project.maven_group

base {
	archivesName = project.archives_base_name
}

dependencies {
	minecraft "com.mojang:minecraft:\${project.minecraft_version}"
	mappings "net.fabricmc:yarn:\${project.yarn_mappings}:v2"
	modImplementation "net.fabricmc:fabric-loader:\${project.loader_version}"
	modImplementation "net.fabricmc.fabric-api:fabric-api:\${project.fabric_version}"
}

processResources {
	inputs.property "version", project.version
	filesMatching("fabric.mod.json") {
		expand "version": project.version
	}
}

tasks.withType(JavaCompile).configureEach {
	it.options.release = ${optRelease}
}

java {
	withSourcesJar()
	sourceCompatibility = JavaVersion.VERSION_${major === 8 ? 1 : major}
	targetCompatibility = JavaVersion.VERSION_${major === 8 ? 1 : major}
}
`;

    files[`src/main/resources/fabric.mod.json`] = JSON.stringify({
      schemaVersion: 1,
      id: modid,
      version: '${version}',
      name: name || modid,
      description: 'Каркас мода, создан агентом JARVIS в VerteX Launcher',
      authors: ['Grigory208'],
      license: 'MIT',
      environment: '*',
      entrypoints: { main: [pkg + '.' + className] },
      depends: {
        fabricloader: '>=' + loaderVer,
        fabric: '*',
        minecraft: '~' + mcVersion,
        java: '>=' + major,
      },
    }, null, 2);

    files[`src/main/java/${pkg.replace(/\./g, '/')}/${className}.java`] =
`package ${pkg};

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ${className} implements ModInitializer {
	public static final String MOD_ID = "${modid}";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		LOGGER.info("[JARVIS] Мод {} инициализирован!", MOD_ID);
		// TODO: опиши здесь фичи мода. JARVIS в чате лаунчера подскажет код —
		// попроси «как сделать <фича> в fabric ${mcVersion}» и он выдаст готовый блок.
	}
}
`;

    for (const [rel, content] of Object.entries(files)) {
      fs.writeFileSync(path.join(dir, rel), content, 'utf8');
    }

    console.log(`[JARVIS] Каркас мода создан: ${dir}`);
    return {
      success: true,
      modid,
      dir,
      mcVersion,
      yarn,
      loaderVer,
      fabricApi,
      javaVersion: major,
      files: Object.keys(files),
    };
  } catch (e) {
    console.error('[JARVIS] Ошибка генерации каркаса мода:', e);
    return { success: false, error: e.message };
  }
});

ipcMain.handle('jarvis-save-image', async (event, opts) => {
  try {
    const dataUrl = String((opts && opts.dataUrl) || '');
    const fileName = String((opts && opts.fileName) || `tex-${Date.now()}.png`);
    const gamePath = String((opts && opts.gamePath) || '').trim();
    const m = dataUrl.match(/^data:image\/png;base64,(.+)$/);
    if (!m) return { success: false, error: 'ожидается PNG dataURL' };
    if (!gamePath) return { success: false, error: 'Не указан путь к игре (gamePath)' };
    const dir = path.join(gamePath, 'jarvis-art');
    fs.mkdirSync(dir, { recursive: true });
    const safe = fileName.replace(/[^a-zA-Z0-9\u0430-\u044f\u0451\u0410-\u042f\u0401_\-. ]/g, '_').slice(0, 80);
    const outPath = path.join(dir, safe.endsWith('.png') ? safe : `${safe}.png`);
    fs.writeFileSync(outPath, Buffer.from(m[1], 'base64'));
    return { success: true, path: outPath };
  } catch (e) {
    return { success: false, error: e.message };
  }
});

ipcMain.handle('get-hardware-info', () => ({ cpu: getCpuInfo(), ram: getRamInfo(), disk: getDiskInfo(), gpu: 'Auto-detected GPU' }));

function getOfflineUUID(username) {
  const hash = crypto.createHash('md5').update('OfflinePlayer:' + username).digest();
  hash[6] = (hash[6] & 0x0f) | 0x30;
  hash[8] = (hash[8] & 0x3f) | 0x80;
  const hex = hash.toString('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function downloadFileOnce(url, dest, onProgress) {
  return new Promise((resolve, reject) => {
    const file = fs.createWriteStream(dest);
    const follow = (u, redirects) => {
      if (redirects > 5) { file.destroy(); fs.unlink(dest, () => {}); return reject(new Error('слишком много редиректов')); }
      const req = https.get(u, (response) => {
        if (response.statusCode === 301 || response.statusCode === 302 || response.statusCode === 307 || response.statusCode === 308) {
          response.resume();
          return follow(response.headers.location, redirects + 1);
        }
        if (response.statusCode !== 200) {
          response.resume();
          file.destroy(); fs.unlink(dest, () => {});
          return reject(new Error('HTTP ' + response.statusCode));
        }
        // Прогресс скачивания (для больших файлов вроде бандла клиента)
        let received = 0;
        const total = parseInt(response.headers['content-length'], 10) || 0;
        if (onProgress) onProgress(0, total);
        response.on('data', (chunk) => {
          received += chunk.length;
          if (onProgress) onProgress(received, total);
        });
        response.pipe(file);
      });
      // Обрыв «до/во время» TLS или долгая тишина — раньше падали с "socket disconnected before secure TLS connection was established".
      req.setTimeout(30000, () => req.destroy(new Error('таймаут скачивания (30с)')));
      req.on('error', (err) => { file.destroy(); fs.unlink(dest, () => {}); reject(err); });
    };
    follow(url, 0);
    file.on('finish', () => { file.close(); resolve(); });
    file.on('error', (err) => { fs.unlink(dest, () => {}); reject(err); });
  });
}

// Три попытки с паузой: один сетевой обрыв (TLS reset и т.п.) больше не срывает установку модпака.
async function downloadFile(url, dest, attempts = 3, onProgress) {
  let lastErr;
  for (let i = 1; i <= attempts; i++) {
    try {
      await downloadFileOnce(url, dest, onProgress);
      return;
    } catch (e) {
      lastErr = e;
      if (i < attempts) {
        console.warn(`[BACKEND] ⚠️  Скачивание не удалось (${e.message}), попытка ${i + 1}/${attempts}...`);
        await new Promise(r => setTimeout(r, 1000 * i));
      }
    }
  }
  throw lastErr;
}

function copyFolderSync(from, to) {
  if (!fs.existsSync(to)) fs.mkdirSync(to, { recursive: true });
  fs.readdirSync(from).forEach(element => {
    const fromPath = path.join(from, element);
    const toPath = path.join(to, element);
    if (fs.lstatSync(fromPath).isDirectory()) {
      copyFolderSync(fromPath, toPath);
    } else {
      fs.copyFileSync(fromPath, toPath);
    }
  });
}

function findBaseVersion(versionsDir, loader, mcVersion) {
  if (!fs.existsSync(versionsDir)) return null;
  const dirs = fs.readdirSync(versionsDir);
  for (const dir of dirs) {
    if (dir.toLowerCase().includes(loader) && dir.includes(mcVersion)) {
      const jsonPath = path.join(versionsDir, dir, `${dir}.json`);
      if (fs.existsSync(jsonPath)) {
        try {
          const data = JSON.parse(fs.readFileSync(jsonPath, 'utf-8'));
          if (data.mainClass?.includes('modlauncher') || data.mainClass?.includes('bootstraplauncher') || data.mainClass?.includes('knot')) {
            return dir;
          }
        } catch (_) {}
      }
    }
  }
  return null;
}

ipcMain.handle('scan-installed-versions', async (event, { gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const versionsDir = path.join(gameDirectory, 'versions');
  if (!fs.existsSync(versionsDir)) return [];

  const result = [];
  try {
    const dirs = fs.readdirSync(versionsDir);
    for (const dir of dirs) {
      const dirPath = path.join(versionsDir, dir);
      if (!fs.statSync(dirPath).isDirectory()) continue;

      const files = fs.readdirSync(dirPath);
      const hasJar = files.some(f => f.endsWith('.jar'));
      const hasJson = files.some(f => f.endsWith('.json'));
      if (!hasJar && !hasJson) continue; 

      const jsonFile = files.find(f => f.endsWith('.json'));
      let mcVersion = dir;
      let loader = 'vanilla';

      if (jsonFile) {
        try {
          const data = JSON.parse(fs.readFileSync(path.join(dirPath, jsonFile), 'utf-8'));
          if (data.inheritsFrom) mcVersion = data.inheritsFrom;
          else if (data.id) mcVersion = data.id;

          const idLower = (data.id || '').toLowerCase() + jsonFile.toLowerCase();
          if (idLower.includes('fabric')) loader = 'fabric';
          else if (idLower.includes('neoforge')) loader = 'neoforge';
          else if (idLower.includes('forge')) loader = 'forge';
          else if (idLower.includes('quilt')) loader = 'quilt';
        } catch(e) {}
      }
      
      const exists = result.find(r => r.version === mcVersion && r.loader === loader);
      if (!exists) {
         result.push({ version: mcVersion, loader: loader, folderName: dir });
      }
    }
  } catch (e) {}
  return result;
});

// ── ☕ JAVA: авто-установка рантаймов из интернета (Lunar-style) ──
// javaFlavor: 'graalvm' — «игровая» GraalVM CE (быстрее прогрев JIT, меньше микрофризов),
//             'temurin' — обычная OpenJDK, 'system' — системный javaw.
// Ручной путь javaPath из настроек всегда в приоритете. Правила версий:
// MC 1.20.5+ → Java 21; 1.18–1.20.4 → 17; 1.17.x → 16; 1.16.5 и старше → 8.
function requiredJavaMajorFor(mcVersion) {
  const m = /^1\.(\d+)(?:\.(\d+))?/.exec(String(mcVersion || ''));
  if (!m) return 8;
  const minor = parseInt(m[1], 10);
  const patch = m[2] ? parseInt(m[2], 10) : 0;
  if (minor > 20 || (minor === 20 && patch >= 5)) return 21;
  if (minor >= 18) return 17;
  if (minor === 17) return 16;
  return 8;
}

function findJavaExe(runtimeDir) {
  const bin = path.join(runtimeDir, 'bin');
  const names = process.platform === 'win32' ? ['javaw.exe', 'java.exe'] : ['java'];
  for (const f of names) {
    const p2 = path.join(bin, f);
    if (fs.existsSync(p2)) return p2;
  }
  return null;
}

// Поиск javaw внутри распакованного рантайма (zip может содержать вложенную папку jdk-...)
function findJavaExeDeep(root, depth = 0) {
  const direct = findJavaExe(root);
  if (direct) return direct;
  if (depth > 3) return null;
  let entries = [];
  try { entries = fs.readdirSync(root, { withFileTypes: true }); } catch (_) { return null; }
  for (const e of entries) {
    if (e.isDirectory()) {
      const found = findJavaExeDeep(path.join(root, e.name), depth + 1);
      if (found) return found;
    }
  }
  return null;
}

function downloadTo(url, dest, redirects = 0, onProgress = null, resumeFrom = 0) {
  return new Promise((resolve, reject) => {
    if (redirects > 5) return reject(new Error('слишком много редиректов'));
    // Докачка: если файл уже частично скачан — просим сервер продолжить с этого места (Range).
    const headers = resumeFrom > 0 ? { Range: 'bytes=' + resumeFrom + '-' } : {};
    const req = https.get(url, { headers }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume();
        // ВАЖНО: результат рекурсии нужно НАВЕСИТЬ на внешний промис (then(resolve, reject)).
        // Раньше `return downloadTo(...)` внутри колбэка терялся: внешний промис висел вечно,
        // а внутренний при ошибке становился необработанным (HTTP 416 «в никуда»).
        downloadTo(res.headers.location, dest, redirects + 1, onProgress, resumeFrom).then(resolve, reject);
        return;
      }
      if (res.statusCode !== 200 && res.statusCode !== 206) { res.resume(); return reject(new Error('HTTP ' + res.statusCode)); }
      // 206 = сервер поддержал докачку; 200 = не поддержал — начинаем с нуля.
      let already = resumeFrom;
      if (res.statusCode === 206) {
        const m = /^bytes (\d+)-/.exec(res.headers['content-range'] || '');
        if (m) already = parseInt(m[1], 10);
      } else {
        already = 0;
        try { fs.truncateSync(dest, 0); } catch (_) {}
      }
      const total = already + parseInt(res.headers['content-length'] || '0', 10);
      let got = already;
      // Если 45 секунд не приходит ни байта — считаем загрузку зависшей и рвём её (снаружи будет докачка с этого места).
      req.setTimeout(45000, () => req.destroy(new Error('нет данных 45 секунд — соединение зависло')));
      const out = fs.createWriteStream(dest, { flags: res.statusCode === 206 ? 'a' : 'w' });
      res.on('data', (c) => { got += c.length; if (onProgress) { try { onProgress(got, total); } catch (_) {} } });
      res.pipe(out);
      out.on('finish', () => out.close(() => resolve(dest)));
      out.on('error', reject);
    });
    req.on('error', reject);
  });
}

function httpsGetText(url) {
  return new Promise((resolve, reject) => {
    const follow = (u, n) => {
      if (n > 5) return reject(new Error('слишком много редиректов'));
      https.get(u, { headers: { 'User-Agent': 'VerteX-Launcher' } }, (res) => {
        if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
          res.resume();
          return follow(res.headers.location, n + 1);
        }
        let b = '';
        res.on('data', (c) => b += c);
        res.on('end', () => res.statusCode === 200 ? resolve(b) : reject(new Error('HTTP ' + res.statusCode)));
      }).on('error', reject);
    };
    follow(url, 0);
  });
}

// Скачивание zip-рантайма, распаковка (tar из Win10, fallback adm-zip) и поиск javaw.
async function installRuntime(zipUrl, runtimeDir, label) {
  fs.mkdirSync(path.dirname(runtimeDir), { recursive: true });
  const zipPath = runtimeDir + '.zip';
  console.log(`[BACKEND] ⬇️  Скачиваю ${label}...`);
  console.log('[BACKEND] ⬇️  Прогресс будет появляться ниже — просто подожди, файл большой.');
  // Живой прогресс: раз в ~3 секунды пишем, сколько уже скачано. Это НЕ зависание — файл большой (~330 МБ у GraalVM).
  let lastLogAt = 0;
  const progressLogger = (got, total) => {
    const now = Date.now();
    if (now - lastLogAt < 3000) return;
    lastLogAt = now;
    const mb = (got / 1048576).toFixed(1);
    if (total > 0) console.log(`[BACKEND] ⬇️  Java: ${mb} / ${(total / 1048576).toFixed(0)} МБ (${Math.round((got / total) * 100)}%)...`);
    else console.log(`[BACKEND] ⬇️  Java: ${mb} МБ...`);
  };
  // До 5 попыток: обрыв/зависание — НЕ стираем скачанное, а докачиваем с места обрыва (Range).
  let ok = false, lastErr = null;
  for (let attempt = 1; attempt <= 5 && !ok; attempt++) {
    let resumeFrom = 0;
    try { resumeFrom = fs.existsSync(zipPath) ? fs.statSync(zipPath).size : 0; } catch (_) { resumeFrom = 0; }
    if (attempt > 1) {
      if (resumeFrom > 0) console.log(`[BACKEND] 🔁 Докачиваю с ${Math.floor(resumeFrom / 1048576)} МБ (попытка ${attempt}/5)...`);
      else console.log(`[BACKEND] 🔁 Повторная попытка ${attempt}/5...`);
      await new Promise((r) => setTimeout(r, 1500));
    }
    try { await downloadTo(zipUrl, zipPath, 0, progressLogger, resumeFrom); ok = true; }
    catch (e) {
      const msg = (e && e.message) || '';
      const curSize = fs.existsSync(zipPath) ? fs.statSync(zipPath).size : 0;
      if (msg.includes('416') && curSize > 1048576) {
        // 416 Range Not Satisfiable = файл уже скачан целиком ранее (например, прошлый запуск оборвался после загрузки).
        console.log(`[BACKEND] ℹ️  Java: файл уже скачан полностью ранее (${Math.floor(curSize / 1048576)} МБ) — использую его.`);
        ok = true;
        break;
      }
      lastErr = e;
      console.warn(`[BACKEND] ⚠️  Скачивание прервалось: ${msg}`);
      // Недокачанный файл оставляем — следующая попытка продолжит с него (Range).
    }
  }
  if (!ok) {
    try { fs.unlinkSync(zipPath); } catch (_) {}
    throw new Error(`скачивание не удалось: ${lastErr ? lastErr.message : 'причина неизвестна'}`);
  }
  const sizeMb = (fs.statSync(zipPath).size / (1024 * 1024)).toFixed(1);
  console.log(`[BACKEND] ✅ Скачано (${sizeMb} МБ), распаковываю...`);
  fs.mkdirSync(runtimeDir, { recursive: true });
  try {
    execSync(`tar -xf "${zipPath}" -C "${runtimeDir}"`, { stdio: 'ignore' });
  } catch (_) {
    new AdmZip(zipPath).extractAllTo(runtimeDir, true);
  }
  try { fs.unlinkSync(zipPath); } catch (_) {}
  const javaExe = findJavaExeDeep(runtimeDir);
  if (!javaExe) throw new Error('javaw не найден после распаковки');
  console.log(`[BACKEND] ✅ ${label} готова: ${javaExe}`);
  return javaExe;
}

// «Игровая» GraalVM CE: ищем релиз, у которого есть сборка под нужную мажорную версию (windows-x64).
async function graalVmDownloadUrl(major) {
  const data = JSON.parse(await httpsGetText('https://api.github.com/repos/graalvm/graalvm-ce-builds/releases?per_page=40'));
  for (const rel of Array.isArray(data) ? data : []) {
    const asset = (rel.assets || []).find(a => a.name
      && a.name.startsWith('graalvm-community-jdk-' + major + '.')
      && a.name.endsWith('_windows-x64_bin.zip')
      && a.browser_download_url);
    if (asset) return { url: asset.browser_download_url, name: asset.name };
  }
  return null;
}

/**
 * Путь к javaw/java: 1) ручной путь; 2) flavor system → системный javaw;
 * 3) GraalVM CE нужной версии (кэш <gameDir>/runtimes/graalvm-<major>);
 * 4) обычная Temurin (кэш <gameDir>/runtimes/temurin-<major>); 5) системный javaw.
 */
async function ensureJavaRuntime(mcVersion, manualPath, gameDirectory, flavor) {
  if (manualPath && manualPath.trim() !== '') {
    console.log('[BACKEND] ☕ Java: использую ручной путь из настроек.');
    return manualPath.trim();
  }
  if (flavor === 'system') {
    console.log('[BACKEND] ☕ Java: использую системный javaw.');
    return 'javaw';
  }
  const major = requiredJavaMajorFor(mcVersion);
  const runtimesRoot = path.join(gameDirectory, 'runtimes');
  // GraalVM CE существует только для Java 17+; для 8/16 сразу обычная Temurin.
  if (flavor !== 'temurin' && major >= 17) {
    const dir = path.join(runtimesRoot, 'graalvm-' + major);
    const cached = fs.existsSync(dir) ? findJavaExeDeep(dir) : null;
    if (cached) {
      console.log(`[BACKEND] 🎮 Java: для ${mcVersion} нужна Java ${major} — использую игровую GraalVM: ${cached}`);
      return cached;
    }
    try {
      const found = await graalVmDownloadUrl(major);
      if (found) return await installRuntime(found.url, dir, `игровую Java GraalVM ${major} (${found.name})`);
      console.warn(`[BACKEND] ⚠️  GraalVM ${major} не нашлась на GitHub — беру обычную Temurin.`);
    } catch (e) {
      console.warn(`[BACKEND] ⚠️  GraalVM ${major} не удалась (${e.message}) — беру обычную Temurin.`);
    }
  }
  const dir = path.join(runtimesRoot, 'temurin-' + major);
  const cached = fs.existsSync(dir) ? findJavaExeDeep(dir) : null;
  if (cached) {
    console.log(`[BACKEND] ☕ Java: для ${mcVersion} нужна Java ${major} — использую свой рантайм ${cached}`);
    return cached;
  }
  try {
    const apiUrl = `https://api.adoptium.net/v3/assets/latest/${major}/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse`;
    const assets = JSON.parse(await httpsGetText(apiUrl));
    const asset = Array.isArray(assets) ? assets.find(a => a?.binary?.package?.link) : null;
    if (!asset) throw new Error('Adoptium не отдал ссылку на JDK ' + major);
    return await installRuntime(asset.binary.package.link, dir, `Java ${major} (${asset.binary.package.name})`);
  } catch (e) {
    console.error(`[BACKEND] ⚠️  Авто-Java ${major} не удалась (${e.message}) — запускаю системным javaw.`);
    return 'javaw';
  }
}

// ============ ФАЗА 23: КРАШ-ПАРСЕР ============
// Кольцевой буфер вывода игры: на 'close' разбираем его на человеческую
// причину + виновника и шлём в UI вместе с 'game-closed'.
const GAME_LOG_FILE = path.join(app.getPath('userData'), 'logs', 'latest-game.log');
let gameOutputLines = [];

function pushGameOutput(text) {
  for (const line of text.split(/\r?\n/)) {
    if (line.trim()) gameOutputLines.push(line);
  }
  if (gameOutputLines.length > 500) gameOutputLines = gameOutputLines.slice(-500);
}

function analyzeGameCrash(lines, code) {
  const text = lines.join('\n');
  // Виновник: путь к моду в mods/ из стектрейса, иначе Mod ID из резолвера Fabric
  const jarMatch = text.match(/mods[/\\]([\w.\-+()%]+\.jar)/i);
  const modIdMatch = text.match(/Mod ID:\s*'?([\w-]+)'?/i) || text.match(/\bmodid\s*'?([\w-]+)'?/i);
  const culprit = jarMatch ? jarMatch[1] : (modIdMatch ? modIdMatch[1] : null);
  const logTail = lines.slice(-25).join('\n').slice(-3000);

  const rules = [
    { re: /UnsupportedClassVersionError|class file version (\d+\.\d+)/i,
      build: (m) => {
        const major = m && m[1] ? parseInt(m[1], 10) : null; // 65.0 → Java 21
        const need = major && major > 44 ? major - 44 : null;
        return { title: 'Неверная версия Java', detail: need
          ? `Файлы собраны под Java ${need}, а игра запущена другой версией. Смените «Тип Java» в настройках (нужная версия подберётся автоматически).`
          : 'Игра запущена не той версией Java. Смените «Тип Java» в настройках.' };
      } },
    { re: /OutOfMemoryError|ran out of memory/i,
      build: () => ({ title: 'Игра закончилась память (OutOfMemory)', detail: 'Выделенной RAM не хватило. Увеличьте память в настройках или попробуйте пресет «Максимум FPS».' }) },
    { re: /Missing or unsupported mandatory dependencies|ModResolutionException|Could not find required mod/i,
      build: () => ({ title: 'Моду не хватает зависимостей', detail: 'Один из модов требует отсутствующий или несовместимый мод/версию. Проверьте набор модов в каталоге или отключите виновный.' }) },
    { re: /Mixin apply failed|MixinTargetNotFound|Critical injection failure|MixinTransformerError/i,
      build: () => ({ title: 'Конфликт мода (Mixin)', detail: 'Мод использует mixin, несовместимый с этой версией игры/загрузчика или другим модом.' }) },
    { re: /NoClassDefFoundError|NoSuchMethodError|NoSuchFieldError/i,
      build: () => ({ title: 'Несовместимый мод', detail: 'Мод собран под другую версию игры (нет класса/метода). Отключите виновный мод или возьмите версию под вашу версию Minecraft.' }) },
    { re: /ZipException|Invalid or corrupt jarfile|corrupted|crc check failed/i,
      build: () => ({ title: 'Битый файл мода', detail: 'Один из .jar повреждён (чаще всего — недокачан). Отключите виновный мод и скачайте его заново.' }) },
    { re: /GLX_|OpenGL|Unable to create GL context|vk.?Error|Driver/i,
      build: () => ({ title: 'Проблема с графикой/драйвером', detail: 'Minecraft не смог инициализировать графику. Обновите драйвер видеокарты; на ноутбуках проверьте, что игра запускается на дискретной GPU.' }) },
    { re: /AccessDeniedException|Permission denied/i,
      build: () => ({ title: 'Нет доступа к файлам игры', detail: 'Файлы блокирует Windows/антивирус. Добавьте папку игры в исключения антивируса.' }) },
    { re: /Unrecognized (?:VM )?option|Could not create the Java Virtual Machine|Invalid maximum heap size/i,
      build: () => ({ title: 'Неверные JVM-аргументы', detail: 'В «Доп. JVM аргументах» опечатка или флаг не поддерживается этой Java. Очистите поле в настройках или примените пресет.' }) },
  ];
  for (const rule of rules) {
    const m = text.match(rule.re);
    if (m) return { ...rule.build(m), culprit, code, logTail };
  }
  return { title: 'Игра завершилась с ошибкой', detail: `Код выхода: ${code}. Точную причину можно посмотреть в логе или спросить JARVIS.`, culprit, code, logTail };
}

ipcMain.handle('disable-mod', (_e, args) => {
  try {
    const safe = path.basename(String((args && args.fileName) || ''));
    if (!safe || !safe.toLowerCase().endsWith('.jar')) return { success: false, error: 'Некорректное имя мода' };
    const modsDir = path.join(getGameDirectory(args && args.gamePath), 'mods');
    const src = path.join(modsDir, safe);
    if (!fs.existsSync(src)) return { success: false, error: `Файл ${safe} не найден в mods/` };
    const disabledDir = path.join(modsDir, '..', 'mods_disabled');
    fs.mkdirSync(disabledDir, { recursive: true });
    let dst = path.join(disabledDir, safe);
    let n = 1;
    while (fs.existsSync(dst)) dst = path.join(disabledDir, safe.replace(/\.jar$/i, `_${n++}.jar`));
    fs.renameSync(src, dst);
    return { success: true, movedTo: dst };
  } catch (e) {
    return { success: false, error: e.message || String(e) };
  }
});

ipcMain.handle('open-game-log', () => {
  try {
    if (!fs.existsSync(GAME_LOG_FILE)) return { success: false, error: 'Лог ещё не создан — запустите игру.' };
    shell.openPath(GAME_LOG_FILE);
    return { success: true };
  } catch (e) {
    return { success: false, error: e.message || String(e) };
  }
});

ipcMain.handle('launch-minecraft', async (event, args) => {
  if (gameProcess) return { success: false, error: 'Игра уже запущена!' };

  const { version, username, memory, loader = 'vanilla', javaPath, javaArgs, gamePath, importedPackName } = args;
  const gameDirectory = getGameDirectory(gamePath);
  
  let launchDir = gameDirectory;
  if (importedPackName) launchDir = path.join(gameDirectory, 'versions', importedPackName);

  const targetJavaPath = await ensureJavaRuntime(version, javaPath, gameDirectory, args.javaFlavor);
  const javaExec = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java.exe') : 'java';

  let loaderModule = vanilla;
  if (loader === 'fabric') loaderModule = fabric;
  else if (loader === 'quilt') loaderModule = quilt;
  else if (loader === 'forge') loaderModule = forge;
  else if (loader === 'neoforge') loaderModule = neoforge;

  try {
    console.log(`\n[BACKEND] Подготовка загрузчика: ${loader} для версии ${version} в ${gameDirectory}...`);

    // Фаза 22: предпроверка диска перед запуском. Меньше 1,5 ГБ на диске —
    // игре может не хватить на краш-репорты/кэш: предупреждаем (не блокируем).
    let diskWarning = null;
    const launchFreeMb = getFreeDiskMb(gameDirectory);
    if (launchFreeMb !== null && launchFreeMb < 1536) {
      diskWarning = `Мало места на диске: свободно ${launchFreeMb} МБ. Игра может не сохраниться или вылететь — освободите место.`;
      console.warn('[BACKEND]', diskWarning);
    }


    const configFromTomate = await loaderModule.getMCLCLaunchConfig({ gameVersion: version, rootPath: gameDirectory });
    let finalVersion = configFromTomate.version;
    if (typeof finalVersion === 'string') finalVersion = { number: finalVersion };

    if (importedPackName) finalVersion = { number: version, custom: importedPackName, type: 'release' };

    if (loader === 'neoforge' || loader === 'forge') {
      const versionsDir = path.join(gameDirectory, 'versions');
      const findModdedVersion = () => {
        if (!fs.existsSync(versionsDir)) return null;
        for (const dir of fs.readdirSync(versionsDir)) {
          if (dir.toLowerCase().includes(loader) && dir.includes(version)) {
            const customDir = path.join(versionsDir, dir);
            const files = fs.readdirSync(customDir);
            for (const file of files) {
              if (file.endsWith('.json')) {
                const jsonPath = path.join(customDir, file);
                try {
                  const data = JSON.parse(fs.readFileSync(jsonPath, 'utf-8'));
                  if (data.mainClass?.includes('modlauncher') || data.mainClass?.includes('bootstraplauncher')) return dir;
                } catch (_) {}
              }
            }
          }
        }
        return null;
      };

      let installedVersionId = findModdedVersion();
      if (!installedVersionId) {
        const tomateDir = fs.readdirSync(versionsDir).find(d => d.toLowerCase().includes(loader) && d.includes(version));
        if (tomateDir) {
          const customDir = path.join(versionsDir, tomateDir);
          const installer = fs.readdirSync(customDir).find(f => f.endsWith('.jar') && !f.includes(version));
          if (installer) {
            const profilesPath = path.join(gameDirectory, 'launcher_profiles.json');
            if (!fs.existsSync(profilesPath)) fs.writeFileSync(profilesPath, JSON.stringify({ profiles: {}, settings: {}, version: 3 }));
            try {
              execSync(`"${javaExec}" -jar "${path.join(customDir, installer)}" --installClient "${gameDirectory}"`, { stdio: 'inherit' });
              installedVersionId = findModdedVersion();
            } catch (e) {}
          }
        }
      }
      if (!installedVersionId) throw new Error(`Не удалось установить ${loader} ${version}`);
      if (!importedPackName) finalVersion = { number: version, custom: installedVersionId, type: 'release' };

      let customJvmArgs = [];
      const moddedDir = path.join(versionsDir, installedVersionId);
      const jsonFile = fs.readdirSync(moddedDir).find(f => f.endsWith('.json'));
      const moddedJsonPath = path.join(moddedDir, jsonFile);
      try {
        const moddedData = JSON.parse(fs.readFileSync(moddedJsonPath, 'utf-8'));
        if (moddedData.arguments && Array.isArray(moddedData.arguments.jvm)) {
          moddedData.arguments.jvm.forEach(arg => {
            if (typeof arg === 'string') {
              let resolvedArg = arg.replace(/\${library_directory}/g, path.join(gameDirectory, 'libraries')).replace(/\${classpath_separator}/g, ';').replace(/\${version_name}/g, installedVersionId);
              customJvmArgs.push(resolvedArg);
            }
          });
        }
      } catch (e) {}
      args._customJvmArgs = customJvmArgs;
    }

    const guestUUID = getOfflineUUID(username);

    // Скин: локальный (Supabase, user skins / deep-link) через args.skinUrl.
    // Vercel-skin-server удален: отдавал фейковые текстуры ("texture/...").
    const tempSkinPath = path.join(app.getPath('temp'), `${username}_skin.png`);
    const skinUrlArg = args.skinUrl;
    if (skinUrlArg) {
        try {
            console.log(`[BACKEND] Применение скина из ${skinUrlArg}...`);
            await downloadFile(skinUrlArg, tempSkinPath);
            applyWideSkin(gameDirectory, tempSkinPath, packFormatFor(version));
            console.log('[BACKEND] ✅ Ресурсупаковка со скином сгенерирована и включена.');
        } catch (skinError) {
            console.error('[BACKEND] ❌ Не удалось применить скин:', skinError.message);
        }

        // VertexSkinBridge: клиентский мод перебивает серверные текстуры профиля (SkinsRestorer и
        // т.п.) на fabric-запусках — мод возвращает стандартный скин, который ресурспак выше уже
        // перерисовал нашим PNG. Ставим jar в mods/ один раз, скин обновляем при каждом запуске.
        try {
            const modJar = path.join(__dirname, 'resources', 'mods', 'vertexskinbridge-1.0.8.jar');
            if (String(loader).toLowerCase() === 'fabric' && fs.existsSync(modJar)) {
                const modsDir = path.join(gameDirectory, 'mods');
                if (!fs.existsSync(modsDir)) fs.mkdirSync(modsDir, { recursive: true });
                const modDst = path.join(modsDir, 'vertexskinbridge-1.0.8.jar');
                // Всегда перезаписываем: обновлённый jar из репо должен попадать в игру.
                fs.copyFileSync(modJar, modDst);
                console.log('[BACKEND] ✅ VertexSkinBridge установлен в mods/');
                // Удаляем старые версии мода (иначе Fabric загрузит обе и крашнется).
                for (const f of fs.readdirSync(modsDir)) {
                    if (/^vertexskinbridge-\d/.test(f) && f !== 'vertexskinbridge-1.0.8.jar') {
                        try { fs.unlinkSync(path.join(modsDir, f)); console.log('[BACKEND] 🧹 Удалён старый мод:', f); } catch (e) {}
                    }
                }
                const vsDir = path.join(gameDirectory, 'vertex-skin');
                if (!fs.existsSync(vsDir)) fs.mkdirSync(vsDir, { recursive: true });
                fs.copyFileSync(tempSkinPath, path.join(vsDir, 'local.png'));
                console.log('[BACKEND] ✅ vertex-skin/local.png обновлён для VertexSkinBridge.');
                // Конфиг инектора: мод по нему ходит на наш сервер скинов за всеми скинами.
                fs.writeFileSync(path.join(vsDir, 'config.json'), JSON.stringify({ skinServer: SKIN_SERVER_URL }, null, 2));
            }
        } catch (bridgeErr) {
            console.error('[BACKEND] VertexSkinBridge:', bridgeErr.message);
        }

    }
    // ⬆️ КОНЕЦ НОВОГО БЛОКА ⬆️

    // VertexCore: скрытые лунар-фичи (RShift-меню, HUD-оверлеи). НЕ в mods/ —
    // кладём в скрытую папку .vertexcore и грузим через -Dfabric.addMods.
    let vcoreArg = null;
    try {
        if (String(loader).toLowerCase() === 'fabric') {
            const vcJar = path.join(__dirname, 'resources', 'vcore', 'vertexcore-1.0.15.jar');
            if (fs.existsSync(vcJar)) {
                const vcDir = path.join(gameDirectory, '.vertexcore');
                if (!fs.existsSync(vcDir)) fs.mkdirSync(vcDir, { recursive: true });
                const vcDst = path.join(vcDir, 'vertexcore-1.0.15.jar');
                fs.copyFileSync(vcJar, vcDst);
                for (const f of fs.readdirSync(vcDir)) {
                    if (/^vertexcore-\d/.test(f) && f !== 'vertexcore-1.0.15.jar') {
                        try { fs.unlinkSync(path.join(vcDir, f)); } catch (e) {}
                    }
                }
                vcoreArg = '-Dfabric.addMods=' + vcDst;
                console.log('[BACKEND] ✅ VertexCore (скрытый клиентский мод) подключён.');
            }
        }
    } catch (vcErr) {
        console.error('[BACKEND] VertexCore:', vcErr.message);
    }

    // VertexJarvis: мод-компаньон (шар-ассистент, озвучка, команды). Тоже вне mods/.
    try {
        if (String(loader).toLowerCase() === 'fabric') {
            const jvJar = path.join(__dirname, 'resources', 'jarvis', 'vertexjarvis-0.12.9.jar');
            if (fs.existsSync(jvJar)) {
                const jvDir = path.join(gameDirectory, '.vertexjarvis');
                if (!fs.existsSync(jvDir)) fs.mkdirSync(jvDir, { recursive: true });
                const jvDst = path.join(jvDir, 'vertexjarvis-0.12.9.jar');
                fs.copyFileSync(jvJar, jvDst);
                for (const f of fs.readdirSync(jvDir)) {
                    if (/^vertexjarvis-\d/.test(f) && f !== 'vertexjarvis-0.12.9.jar') {
                        try { fs.unlinkSync(path.join(jvDir, f)); } catch (e) {}
                    }
                }
                // fabric.addMods принимает список путей через разделитель платформы
                if (vcoreArg) {
                    vcoreArg = vcoreArg + path.delimiter + jvDst;
                    console.log('[BACKEND] ✅ VertexJarvis добавлен к -Dfabric.addMods.');
                } else {
                    vcoreArg = '-Dfabric.addMods=' + jvDst;
                }
            }
        }
    } catch (jvErr) {
        console.error('[BACKEND] VertexJarvis:', jvErr.message);
    }

    const launchConfig = {
      version: finalVersion,
      root: gameDirectory,
      authorization: { access_token: '', client_token: '', uuid: guestUUID, name: username, user_properties: '{}', meta: { type: 'mojang', displayName: username } },
      memory: { max: memory || 4096, min: 1024 },
      javaPath: targetJavaPath,
      customArgs: [
        '-Djava.library.path=' + path.join(gameDirectory, 'bin', 'natives'),
        '--enable-native-access=ALL-UNNAMED',
        '-Dfile.encoding=UTF-8',
        ...(javaArgs ? javaArgs.split(' ').filter(Boolean) : []),
        ...(importedPackName ? ['--gameDir', launchDir] : []),
        // Быстрый вход на сервер прямо из лаунчера (работает на 1.20+, фаза 19).
        ...(args.serverAddress ? ['--quickPlayMultiplayer', String(args.serverAddress)] : []),
        ...(args._customJvmArgs || []),
        ...(vcoreArg ? [vcoreArg] : []),
      ],
    };

    console.log(`[BACKEND] Запуск Minecraft [${loader}] ${version}...`);
    gameOutputLines = [];
    gameProcess = await launcher.launch(launchConfig);
    if (!gameProcess) throw new Error('MCLC вернул null');
    // Node после 'error' (не удалось заспавнить Java) присылает ещё и 'close' — без флага
    // второй game-closed с crash:null затирал бы карточку краша, показанную по 'error'.
    let gameClosedNotified = false;
    gameProcess.on('close', (code) => {
      // Фаза 23: код 0 = нормальный выход, остальное — разбираем как краш
      try {
        fs.mkdirSync(path.dirname(GAME_LOG_FILE), { recursive: true });
        fs.writeFileSync(GAME_LOG_FILE, gameOutputLines.join('\n'));
      } catch (_) {}
      const linesSnapshot = gameOutputLines;
      gameOutputLines = [];
      gameProcess = null;
      if (gameClosedNotified) return; // уже сообщили по 'error'
      gameClosedNotified = true;
      let crash = null;
      if (code !== null && code !== 0 && linesSnapshot.length > 0) crash = analyzeGameCrash(linesSnapshot, code);
      if (mainWindow) mainWindow.webContents.send('game-closed', { code: code ?? 0, crash });
    });
    gameProcess.on('error', (err) => {
      gameOutputLines = [];
      gameProcess = null;
      if (gameClosedNotified) return;
      gameClosedNotified = true;
      if (mainWindow) mainWindow.webContents.send('game-closed', { code: 1, crash: { title: 'Не удалось запустить игру', detail: err.message || String(err), culprit: null, code: 1, logTail: '' } });
    });
    gameProcess.stdout.on('data', (d) => { pushGameOutput(d.toString()); console.log(`[Minecraft]: ${d.toString().trim()}`); });
    gameProcess.stderr.on('data', (d) => { pushGameOutput(d.toString()); console.error(`[Minecraft ERROR]: ${d.toString().trim()}`); });

    // Фаза 22: «Закрывать лаунчер при запуске игры». MCLC уже спавнит Java в
    // detached-режиме (options.overrides.detached: true по умолчанию), поэтому игра
    // продолжает работать и после выхода лаунчера. Даём процессу 3 секунды
    // подтвердить, что он жив: если Minecraft упал сразу (неверная Java, битая
    // сборка) — остаёмся открытыми, чтобы пользователь увидел ошибку в логах.
    try {
      const { closeOnPlay } = readSettingsFile();
      if (closeOnPlay) {
        gameProcess.unref();
        setTimeout(() => {
          if (gameProcess && gameProcess.exitCode === null && !gameProcess.killed) {
            console.log('[BACKEND] closeOnPlay: Minecraft работает — лаунчер закрывается, игра живёт отдельно.');
            gameProcess = null; // чтобы close-обработчик не трогал уже мёртвое окно
            app.quit();
          } else {
            console.log('[BACKEND] closeOnPlay: игра завершилась сразу — лаунчер остаётся открытым для показа ошибки.');
            if (mainWindow && mainWindow.isMinimized()) mainWindow.restore();
          }
        }, 3000);
      }
    } catch (cpErr) {
      console.error('[BACKEND] closeOnPlay:', cpErr.message);
    }
    return { success: true, pid: gameProcess.pid, warning: diskWarning || undefined };
  } catch (err) {
    gameProcess = null;
    return { success: false, error: err.message || String(err) };
  }
});

// ... (Остальной код без изменений: install-loader, install-custom-modpack, apply-skin и т.д.) ...

ipcMain.handle('install-loader', async (event, args) => {
  const { version, loader, gamePath } = args;
  const gameDirectory = getGameDirectory(gamePath);
  let loaderModule = vanilla;
  if (loader === 'fabric') loaderModule = fabric;
  else if (loader === 'quilt') loaderModule = quilt;
  else if (loader === 'forge') loaderModule = forge;
  else if (loader === 'neoforge') loaderModule = neoforge;
  try {
    // 3 попытки: здесь MCLC сам качает загрузчик с серверов Fabric/Forge — сетевой обрыв даёт
    // «Client network socket disconnected before secure TLS connection was established». Повтор лечит.
    let lastErr;
    for (let i = 1; i <= 3; i++) {
      try {
        await loaderModule.getMCLCLaunchConfig({ gameVersion: version, rootPath: gameDirectory });
        return { success: true };
      } catch (err) {
        lastErr = err;
        console.warn(`[BACKEND] ⚠️  Установка загрузчика не удалась (попытка ${i}/3): ${err.message}`);
        if (i < 3) await new Promise((r) => setTimeout(r, 1500 * i));
      }
    }
    return { success: false, error: `не удалось скачать загрузчик после 3 попыток: ${lastErr ? lastErr.message : 'причина неизвестна'}` };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('install-custom-modpack', async (event, { mods, mcVersion, loader, gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const modsDir = path.join(gameDirectory, 'mods');
  if (!fs.existsSync(modsDir)) fs.mkdirSync(modsDir, { recursive: true });
  try {
    let loaderModule = vanilla;
    if (loader === 'fabric') loaderModule = fabric;
    else if (loader === 'quilt') loaderModule = quilt;
    else if (loader === 'forge') loaderModule = forge;
    else if (loader === 'neoforge') loaderModule = neoforge;
    let lastLoaderErr;
    for (let i = 1; i <= 3; i++) {
      try {
        await loaderModule.getMCLCLaunchConfig({ gameVersion: mcVersion, rootPath: gameDirectory });
        lastLoaderErr = null;
        break;
      } catch (err) {
        lastLoaderErr = err;
        console.warn(`[BACKEND] ⚠️  Установка загрузчика не удалась (попытка ${i}/3): ${err.message}`);
        if (i < 3) await new Promise((r) => setTimeout(r, 1500 * i));
      }
    }
    if (lastLoaderErr) throw lastLoaderErr;
    for (const mod of mods) {
      try {
        if (mod.download_url) {
          const dest = path.join(modsDir, mod.file_name || `${mod.slug}.jar`);
          await downloadFile(mod.download_url, dest);
        } else {
          const query = new URLSearchParams({ loaders: JSON.stringify([loader]), game_versions: JSON.stringify([mcVersion]) });
          const res = await fetch(`https://api.modrinth.com/v2/project/${mod.project_id}/version?${query}`, { headers: { 'User-Agent': 'VertexLauncher/1.0.0' } });
          if (res.ok) {
            const versions = await res.json();
            if (versions.length > 0 && versions[0].files.length > 0) {
              const file = versions[0].files[0];
              const dest = path.join(modsDir, file.filename);
              await downloadFile(file.url, dest);
            }
          }
        }
      } catch (modErr) { console.error(`[BACKEND] Не удалось скачать мод:`, modErr.message); }
    }
    return { success: true };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('apply-skin', async (event, { skinUrl, username, gamePath, mcVersion }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const tempPath = path.join(app.getPath('temp'), `${username}_manual_skin.png`);
  try {
      await downloadFile(skinUrl, tempPath);
      applyWideSkin(gameDirectory, tempPath, packFormatFor(mcVersion));
      return { success: true };
  } catch (e) {
      return { success: false, error: e.message };
  }
});

ipcMain.handle('download-mod', async (event, { url, filename, gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const modsDir = path.join(gameDirectory, 'mods');
  if (!fs.existsSync(modsDir)) fs.mkdirSync(modsDir, { recursive: true });
  const dest = path.join(modsDir, filename);
  try {
    await downloadFile(url, dest);
    return { success: true };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('select-and-import-modpack', async (event, { gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  try {
    const result = await dialog.showOpenDialog(mainWindow, { properties: ['openFile'], filters: [{ name: 'Modpacks', extensions: ['zip', 'mrpack'] }] });
    if (result.canceled || !result.filePaths.length) return { success: false, canceled: true };
    const filePath = result.filePaths[0];
    console.log(`[BACKEND] Импорт файла: ${filePath}`);
    const zip = new AdmZip(filePath);
    const indexFile = zip.getEntry('modrinth.index.json');
    let packName = path.basename(filePath, path.extname(filePath));
    let packVersion = '1.0.0'; let mcVersion = '1.20.1'; let loader = 'fabric';
    if (indexFile) {
      const indexData = JSON.parse(indexFile.getData().toString('utf-8'));
      packName = indexData.name || packName; packVersion = indexData.versionId || packVersion;
      mcVersion = indexData.dependencies?.minecraft || mcVersion;
      if (indexData.dependencies?.['fabric-loader']) loader = 'fabric';
      else if (indexData.dependencies?.['forge']) loader = 'forge';
      else if (indexData.dependencies?.['neoforge']) loader = 'neoforge';
      else if (indexData.dependencies?.['quilt-loader']) loader = 'quilt';
    }
    const safeName = packName.replace(/[^a-zA-Z0-9_\-\s]/g, '').trim() || 'ImportedPack';
    const versionDir = path.join(gameDirectory, 'versions', safeName);
    if (!fs.existsSync(versionDir)) fs.mkdirSync(versionDir, { recursive: true });
    if (indexFile) {
      const indexData = JSON.parse(indexFile.getData().toString('utf-8'));
      const modsDir = path.join(versionDir, 'mods');
      if (!fs.existsSync(modsDir)) fs.mkdirSync(modsDir, { recursive: true });
      if (indexData.files && Array.isArray(indexData.files)) {
        for (const file of indexData.files) {
          if (file.downloads && file.downloads.length > 0) {
            const url = file.downloads[0]; const dest = path.join(versionDir, file.path); 
            const destDir = path.dirname(dest); if (!fs.existsSync(destDir)) fs.mkdirSync(destDir, { recursive: true });
            await downloadFile(url, dest);
          }
        }
      }
    } else { zip.extractAllTo(versionDir, true, true); }
    const versionsDir = path.join(gameDirectory, 'versions');
    const baseVersionId = findBaseVersion(versionsDir, loader, mcVersion);
    if (baseVersionId) {
      const baseJarPath = path.join(versionsDir, baseVersionId, `${baseVersionId}.jar`);
      if (fs.existsSync(baseJarPath)) fs.copyFileSync(baseJarPath, path.join(versionDir, `${safeName}.jar`));
    }
    const jsonPath = path.join(versionDir, `${safeName}.json`);
    const versionJson = { id: safeName, inheritsFrom: baseVersionId || mcVersion, type: 'release', releaseTime: new Date().toISOString() };
    fs.writeFileSync(jsonPath, JSON.stringify(versionJson, null, 2));
    console.log(`[BACKEND] ✅ Импорт модпака успешно завершен: ${safeName}`);
    return { success: true, pack: { id: crypto.randomUUID(), name: safeName, version: packVersion, mc_version: mcVersion, loader: loader, importedAt: new Date().toISOString() } };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('import-folder-modpack', async (event, { sourcePath, packName, mcVersion, loader, gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  let finalPackName = packName;
  if (!finalPackName || finalPackName.trim() === '') finalPackName = path.basename(sourcePath);
  const safeName = finalPackName.replace(/[^a-zA-Z0-9_\-\s]/g, '').trim() || 'ImportedPack';
  const versionDir = path.join(gameDirectory, 'versions', safeName);
  try {
    console.log(`[BACKEND] ⏳ Начат импорт папки "${safeName}" из ${sourcePath}...`);
    copyFolderSync(sourcePath, versionDir);
    const versionsDir = path.join(gameDirectory, 'versions');
    const baseVersionId = findBaseVersion(versionsDir, loader, mcVersion);
    if (baseVersionId) {
      const baseJarPath = path.join(versionsDir, baseVersionId, `${baseVersionId}.jar`);
      if (fs.existsSync(baseJarPath)) fs.copyFileSync(baseJarPath, path.join(versionDir, `${safeName}.jar`));
    }
    const jsonPath = path.join(versionDir, `${safeName}.json`);
    const versionJson = { id: safeName, inheritsFrom: baseVersionId || mcVersion, type: 'release', releaseTime: new Date().toISOString() };
    fs.writeFileSync(jsonPath, JSON.stringify(versionJson, null, 2));
    console.log(`[BACKEND] ✅ Импорт папки успешно завершен: ${safeName}`);
    return { success: true, pack: { id: crypto.randomUUID(), name: safeName, version: '1.0.0', mc_version: mcVersion, loader: loader, importedAt: new Date().toISOString() } };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('delete-version', async (event, { versionId, gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const versionDir = path.join(gameDirectory, 'versions', versionId);
  try {
    if (fs.existsSync(versionDir)) {
      fs.rmSync(versionDir, { recursive: true, force: true });
      return { success: true };
    }
    return { success: false, error: 'Папка версии не найдена' };
  } catch (err) { return { success: false, error: err.message }; }
});

ipcMain.handle('install-modpack', async (event, { url, gamePath }) => {
  const gameDirectory = getGameDirectory(gamePath);
  const tempZip = path.join(app.getPath('temp'), 'modpack_temp.zip');
  return new Promise((resolve) => {
    const file = fs.createWriteStream(tempZip);
    https.get(url, (response) => {
      if (response.statusCode === 301 || response.statusCode === 302) {
        https.get(response.headers.location, (res) => { res.pipe(file); });
      } else { response.pipe(file); }
      file.on('finish', () => {
        file.close();
        try {
          const zip = new AdmZip(tempZip);
          zip.extractAllTo(gameDirectory, true);
          fs.unlinkSync(tempZip);
          resolve({ success: true });
        } catch (e) { resolve({ success: false, error: e.message }); }
      });
    }).on('error', (err) => {
      fs.unlink(tempZip, () => {});
      resolve({ success: false, error: err.message });
    });
  });
});

ipcMain.handle('fetch-mojang-versions', async () => {
  // 3 попытки: сеть бывает дёрганой, а список версий нужен для установки игры.
  for (let i = 1; i <= 3; i++) {
    try {
      const response = await fetch('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json');
      if (!response.ok) throw new Error(`Mojang API error: ${response.status}`);
      return (await response.json()).versions;
    } catch (error) {
      console.warn(`[BACKEND] Не удалось обновить список версий Mojang (попытка ${i}/3): ${error.message}`);
      if (i < 3) await new Promise((r) => setTimeout(r, 1000 * i));
    }
  }
  console.log('[BACKEND] Список версий Mojang недоступен — работаю с уже установленными версиями.');
  return [];
});

ipcMain.handle('fetch-modrinth', async (event, { endpoint, query }) => {
  try {
    const url = `https://api.modrinth.com/v2/${endpoint}?${new URLSearchParams(query).toString()}`;
    const response = await fetch(url, { headers: { 'User-Agent': 'VertexLauncher/1.0.0' } });
    if (!response.ok) throw new Error(`HTTP error! status: ${response.status}`);
    return await response.json();
  } catch (error) { throw error; }
});

function getVcoreConfigPath(gamePath) {
  return path.join(getGameDirectory(gamePath), 'vertex-core.json');
}

ipcMain.handle('read-vcore-config', async (event, { gamePath }) => {
  try {
    const configPath = getVcoreConfigPath(gamePath);
    if (!fs.existsSync(configPath)) return { success: true, content: null, path: configPath };
    return { success: true, content: fs.readFileSync(configPath, 'utf-8'), path: configPath };
  } catch (e) {
    return { success: false, error: String((e && e.message) || e) };
  }
});

ipcMain.handle('write-vcore-config', async (event, { gamePath, content }) => {
  try {
    JSON.parse(content); // отказываемся писать битый JSON
    const configPath = getVcoreConfigPath(gamePath);
    fs.writeFileSync(configPath, content, 'utf-8');
    return { success: true, path: configPath };
  } catch (e) {
    return { success: false, error: String((e && e.message) || e) };
  }
});

// ══════════════════ МОД-ОПТИМИЗАТОР (фаза 18) ══════════════════
// Скан папки mods/: ищем известные моды-оптимизаторы, дубли и мусор.
// apply: качает недостающие рекомендованные моды с Modrinth (или распаковывает из resources/optimizer-cache).
// restore: откатывает то, что оптимизатор добавил (манифест vertex-optimizer-backup.json).

const OPTIMIZER_RULES_PATH = path.join(__dirname, 'resources', 'optimizer-rules.json');
const optimizerRuleCache = { at: 0, rules: null };

function loadOptimizerRules() {
  const now = Date.now();
  if (optimizerRuleCache.rules && now - optimizerRuleCache.at < 10 * 60 * 1000) return optimizerRuleCache.rules;
  try {
    const raw = fs.readFileSync(OPTIMIZER_RULES_PATH, 'utf-8');
    const parsed = JSON.parse(raw);
    optimizerRuleCache.rules = parsed;
    optimizerRuleCache.at = now;
    return parsed;
  } catch (e) {
    console.error('[BACKEND] [Optimizer] Не удалось прочитать optimizer-rules.json:', e.message);
    return { performance: [], graphics: [], utility: [], hud: [] };
  }
}

function getOptimizerBackupPath(gamePath) {
  return path.join(getGameDirectory(gamePath), 'vertex-optimizer-backup.json');
}

function readOptimizerBackup(gamePath) {
  try {
    const p = getOptimizerBackupPath(gamePath);
    if (fs.existsSync(p)) return JSON.parse(fs.readFileSync(p, 'utf-8'));
  } catch (_) {}
  return { installed: [] };
}

function writeOptimizerBackup(gamePath, data) {
  try { fs.writeFileSync(getOptimizerBackupPath(gamePath), JSON.stringify(data, null, 2)); } catch (_) {}
}

ipcMain.handle('optimizer-scan', async (event, { gamePath }) => {
  try {
    const gameDirectory = getGameDirectory(gamePath);
    const modsDir = path.join(gameDirectory, 'mods');
    if (!fs.existsSync(modsDir)) return { success: true, files: [], found: [], missing: [], duplicates: [], unknownCount: 0, backup: [] };
    const rules = loadOptimizerRules();
    const allRules = [...(rules.performance || []), ...(rules.graphics || []), ...(rules.utility || []), ...(rules.hud || [])];
    const files = fs.readdirSync(modsDir).filter((f) => f.toLowerCase().endsWith('.jar'));
    const lower = files.map((f) => f.toLowerCase());
    const found = [];
    const duplicates = [];
    const knownHit = new Set();
    for (const rule of allRules) {
      const matches = [];
      files.forEach((f, i) => {
        if (rule.known_files.some((k) => lower[i].includes(k))) matches.push(f);
      });
      if (matches.length > 0) {
        knownHit.add(matches[0].toLowerCase());
        found.push({ slug: rule.slug, name: rule.name, category: rules.performance?.some((r) => r.slug === rule.slug) ? 'performance' : rules.utility?.some((r) => r.slug === rule.slug) ? 'utility' : rules.hud?.some((r) => r.slug === rule.slug) ? 'hud' : 'graphics', file: matches[0] });
        if (matches.length > 1) duplicates.push({ slug: rule.slug, name: rule.name, files: matches });
      }
    }
    // Дубли по «общему имени без версии»: fibertools-2.1.jar vs fibertools-2.2.jar
    const normalize = (f) => f.toLowerCase().replace(/\.jar$/, '').replace(/[-_+ ]?v?\d+(\.\d+)+.*$/, '').replace(/[-_+ ]+$/, '');
    const byBase = {};
    files.forEach((f) => { const b = normalize(f); (byBase[b] = byBase[b] || []).push(f); });
    for (const [base, list] of Object.entries(byBase)) {
      if (list.length > 1 && !list.some((f) => knownHit.has(f.toLowerCase()))) duplicates.push({ slug: base, name: base, files: list });
    }
    const foundSlugs = new Set(found.map((m) => m.slug));
    const missing = (rules.performance || []).filter((r) => !foundSlugs.has(r.slug)).map((r) => ({ modrinth_id: r.modrinth_id, slug: r.slug, name: r.name, why: r.why }));
    return {
      success: true,
      modsDir,
      files,
      found,
      missing,
      duplicates,
      unknownCount: files.filter((f) => !knownHit.has(f.toLowerCase())).length,
      backup: readOptimizerBackup(gamePath).installed || [],
    };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('optimizer-apply', async (event, { gamePath, mcVersion, loader, slugs }) => {
  try {
    const gameDirectory = getGameDirectory(gamePath);
    const modsDir = path.join(gameDirectory, 'mods');
    if (!fs.existsSync(modsDir)) fs.mkdirSync(modsDir, { recursive: true });
    const rules = loadOptimizerRules();
    const allRules = [...(rules.performance || []), ...(rules.graphics || []), ...(rules.utility || []), ...(rules.hud || [])];
    const want = (slugs && slugs.length ? slugs : rules.performance.map((r) => r.slug));
    const wantedRules = allRules.filter((r) => want.includes(r.slug));
    if (!mcVersion) throw new Error('Не указана версия Minecraft');
    const backup = readOptimizerBackup(gamePath);
    const installed = [];
    const failed = [];
    for (const rule of wantedRules) {
      try {
        const loaders = loader === 'any' ? ['fabric', 'forge', 'quilt', 'neoforge'] : [loader];
        const query = new URLSearchParams({ loaders: JSON.stringify(loaders), game_versions: JSON.stringify([mcVersion]) });
        const res = await fetch(`https://api.modrinth.com/v2/project/${rule.modrinth_id}/version?${query}`, { headers: { 'User-Agent': 'VertexLauncher/1.0.0' } });
        if (!res.ok) { failed.push({ slug: rule.slug, error: `Modrinth HTTP ${res.status}` }); continue; }
        const versions = await res.json();
        if (!versions.length || !versions[0].files.length) { failed.push({ slug: rule.slug, error: 'нет сборки под эту версию/загрузчик' }); continue; }
        const file = versions[0].files.find((f) => f.primary) || versions[0].files[0];
        const dest = path.join(modsDir, file.filename);
        await downloadFile(file.url, dest);
        installed.push({ slug: rule.slug, name: rule.name, file: file.filename, version_id: versions[0].id, installed_at: new Date().toISOString() });
        console.log(`[BACKEND] [Optimizer] ✅ ${rule.name} → ${file.filename}`);
      } catch (e) {
        failed.push({ slug: rule.slug, error: e.message });
      }
    }
    // Дедуп + сохранение манифеста для отката.
    const byFile = new Map((backup.installed || []).map((i) => [i.file, i]));
    installed.forEach((i) => byFile.set(i.file, i));
    backup.installed = [...byFile.values()];
    backup.lastApply = { at: new Date().toISOString(), mcVersion, loader };
    writeOptimizerBackup(gamePath, backup);
    console.log(`[BACKEND] [Optimizer] Установлено: ${installed.length}, сбоев: ${failed.length}`);
    return { success: failed.length === 0, installed, failed };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('optimizer-restore', async (event, { gamePath }) => {
  try {
    const gameDirectory = getGameDirectory(gamePath);
    const modsDir = path.join(gameDirectory, 'mods');
    const backup = readOptimizerBackup(gamePath);
    const removed = [];
    for (const item of backup.installed || []) {
      try {
        const p = path.join(modsDir, item.file);
        if (fs.existsSync(p)) { fs.unlinkSync(p); removed.push(item.file); }
      } catch (_) {}
    }
    writeOptimizerBackup(gamePath, { installed: [] });
    console.log(`[BACKEND] [Optimizer] Откат: удалено ${removed.length} мод(ов).`);
    return { success: true, removed };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

// ══════════════════ БРАУЗЕР СЕРВЕРОВ (фаза 19) ══════════════════
// Пинг серверов (Server List Ping по TCP), поиск по публичным мониторингам,
// избранное пользователя и запуск сразу на сервер (--quickPlayMultiplayer, 1.20+).

function slpEncodeVarint(num) {
  const bytes = [];
  let n = num;
  do { let b = n & 0x7f; n >>>= 7; if (n !== 0) b |= 0x80; bytes.push(b); } while (n !== 0);
  return Buffer.from(bytes);
}

function slpDecodeVarint(buf, offset) {
  let num = 0, shift = 0, idx = offset;
  for (;;) {
    if (idx >= buf.length) throw new Error('обрыв varint');
    const b = buf[idx++];
    num |= (b & 0x7f) << shift;
    if (!(b & 0x80)) break;
    shift += 7;
    if (shift > 28) throw new Error('varint слишком длинный');
  }
  return { value: num, size: idx - offset };
}

function slpPacket(id, payload) {
  const body = Buffer.concat([slpEncodeVarint(id), payload]);
  return Buffer.concat([slpEncodeVarint(body.length), body]);
}

function slpString(s) {
  const b = Buffer.from(s, 'utf8');
  return Buffer.concat([slpEncodeVarint(b.length), b]);
}

function flattenMotd(desc) {
  let out = '';
  const walk = (o) => {
    if (typeof o === 'string') out += o;
    else if (o && typeof o === 'object') {
      if (typeof o.text === 'string') out += o.text;
      if (Array.isArray(o.extra)) o.extra.forEach(walk);
      if (typeof o.translate === 'string') out += o.translate;
    }
  };
  walk(desc);
  return out.replace(/§[0-9a-fk-or]/gi, '').replace(/\s+/g, ' ').trim();
}

function parseServerAddress(address) {
  let host = String(address || '').trim();
  let port = 25565;
  if (!host) throw new Error('пустой адрес');
  const m = host.match(/^\[?([^\]\:]+)\]?(?::(\d+))?$/);
  if (!m) throw new Error(`не похоже на адрес: ${address}`);
  host = m[1];
  if (m[2]) port = parseInt(m[2], 10);
  if (host.startsWith('http://') || host.startsWith('https://')) host = host.replace(/^https?:\/\//, '').split('/')[0];
  return { host, port };
}

function slpPing(host, port = 25565, timeoutMs = 5000) {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const socket = net.createConnection({ host, port });
    let buf = Buffer.alloc(0);
    let done = false;
    const finish = (err, data) => {
      if (done) return;
      done = true;
      try { socket.destroy(); } catch (_) {}
      err ? reject(err) : resolve(data);
    };
    socket.setTimeout(timeoutMs);
    socket.on('timeout', () => finish(new Error('таймаут подключения')));
    socket.on('error', (e) => finish(new Error(e.code || e.message)));
    socket.on('connect', () => {
      // порт в big-endian (стандарт протокола)
      const p = Buffer.alloc(2); p.writeUInt16BE(port, 0);
      const hs = slpPacket(0x00, Buffer.concat([slpEncodeVarint(47), slpString(host), p, slpEncodeVarint(1)]));
      socket.write(Buffer.concat([hs, slpPacket(0x00, Buffer.alloc(0))]));
    });
    socket.on('data', (d) => {
      buf = Buffer.concat([buf, d]);
      try {
        const len = slpDecodeVarint(buf, 0);
        if (buf.length < len.size + len.value) return;
        let pkt = buf.slice(len.size, len.size + len.value);
        const id = slpDecodeVarint(pkt, 0); pkt = pkt.slice(id.size);
        const strLen = slpDecodeVarint(pkt, 0); pkt = pkt.slice(strLen.size);
        const json = JSON.parse(pkt.slice(0, strLen.value).toString('utf8'));
        finish(null, {
          online: true,
          latencyMs: Date.now() - started,
          motd: flattenMotd(json.description),
          players: { online: json.players?.online ?? 0, max: json.players?.max ?? 0 },
          version: json.version?.name || '?',
          icon: typeof json.favicon === 'string' && json.favicon.startsWith('data:image/') ? json.favicon : null,
        });
      } catch (_) { /* ждём ещё данные */ }
    });
  });
}

ipcMain.handle('server-ping', async (_e, { address }) => {
  try {
    const { host, port } = parseServerAddress(address);
    return await slpPing(host, port);
  } catch (e) {
    return { online: false, error: String((e && e.message) || e) };
  }
});

// Парсер выдачи minecraftservers.org (работает и для главной, и для /search/<query>).
function parseServerListings(html) {
  const out = [];
  const re = /<div data-id="(\d+)" class="server-listing[^>]*">([\s\S]*?)(?=<div data-id=|<\/section>)/g;
  let m;
  while ((m = re.exec(html)) && out.length < 48) {
    const chunk = m[2];
    const nameM = chunk.match(/class="col-md-48 name">\s*<a href="\/server\/\d+">([\s\S]*?)<\/a>/);
    const urlM = chunk.match(/class="url">([^<]+)</);
    const playersM = chunk.match(/class="value">([\d,]+)\s*\/\s*([\d,]+)</);
    const online = /class="value online"/.test(chunk);
    const clean = (s) => s.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&#39;/g, "'").trim();
    if (nameM && urlM) {
      const players = playersM ? parseInt(playersM[1].replace(/,/g, ''), 10) : 0;
      const max = playersM ? parseInt(playersM[2].replace(/,/g, ''), 10) : 0;
      if (out.some((s) => s.address === clean(urlM[1]))) continue;
      out.push({ id: m[1], name: clean(nameM[1]), address: clean(urlM[1]), online, players, max, iconUrl: `https://status.minecraftservers.org/icon/${m[1]}.png` });
    }
  }
  return out;
}

ipcMain.handle('server-monitor-search', async (_e, { query }) => {
  for (let i = 1; i <= 3; i++) {
    try {
      const url = query && query.trim() ? `https://minecraftservers.org/search/${encodeURIComponent(query.trim())}` : 'https://minecraftservers.org/';
      const res = await fetch(url, { headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)' } });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const html = await res.text();
      const servers = parseServerListings(html);
      if (!servers.length) throw new Error('сайт отдал страницу без списка (защита от ботов?)');
      return { success: true, servers };
    } catch (e) {
      console.warn(`[BACKEND] [Servers] Поиск серверов не удался (попытка ${i}/3): ${e.message}`);
      if (i < 3) await new Promise((r) => setTimeout(r, 1200 * i));
    }
  }
  return { success: false, servers: [], error: 'не удалось получить список серверов (проверьте интернет)' };
});

// Избранное: локальный файл в userData, работает без аккаунта.
function getServersFilePath() { return path.join(app.getPath('userData'), 'launcher-servers.json'); }

function readServersFile() {
  try {
    if (fs.existsSync(getServersFilePath())) {
      const d = JSON.parse(fs.readFileSync(getServersFilePath(), 'utf-8'));
      if (Array.isArray(d.favorites)) return d;
    }
  } catch (_) {}
  return { favorites: [] };
}

ipcMain.handle('server-favorites-get', () => readServersFile().favorites);

ipcMain.handle('server-favorites-add', (_e, { name, address }) => {
  try {
    const { host, port } = parseServerAddress(address);
    const addr = port === 25565 ? host : `${host}:${port}`;
    const data = readServersFile();
    if (data.favorites.some((f) => f.address === addr)) return { success: true, favorites: data.favorites, duplicate: true };
    data.favorites.push({ name: (name || addr).trim().slice(0, 64), address: addr, addedAt: new Date().toISOString() });
    fs.writeFileSync(getServersFilePath(), JSON.stringify(data, null, 2));
    return { success: true, favorites: data.favorites };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('server-favorites-remove', (_e, { address }) => {
  try {
    const data = readServersFile();
    data.favorites = data.favorites.filter((f) => f.address !== address);
    fs.writeFileSync(getServersFilePath(), JSON.stringify(data, null, 2));
    return { success: true, favorites: data.favorites };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

// ══════════════════ ЛОКАЛЬНЫЙ ХОСТИНГ СЕРВЕРОВ (фаза 19b) ══════════════════
// Скачиваем jar ядра (Paper/Purpur/Vanilla/Fabric), создаём eula.txt,
// server.properties и start.bat — и запускаем сервер с консолью прямо в лаунчере.

const runningServers = {}; // id -> { proc, dir }

function getLocalServersRoot(gamePath) {
  return path.join(getGameDirectory(gamePath), 'local-servers');
}

async function httpsGetJson(url) {
  const res = await fetch(url, { headers: { 'User-Agent': 'VertexLauncher/1.0.0' } });
  if (!res.ok) throw new Error(`HTTP ${res.status} ← ${url}`);
  return res.json();
}

async function resolveServerJarUrl(core, gameVersion) {
  // Fill API v3 (Paper/Folia/Velocity) — единый формат.
  if (core === 'paper' || core === 'folia' || core === 'velocity') {
    const builds = await httpsGetJson(`https://fill.papermc.io/v3/projects/${core}/versions/${encodeURIComponent(gameVersion)}/builds`);
    if (!Array.isArray(builds) || !builds.length) throw new Error(`у ${core} нет сборок для ${gameVersion}`);
    const latest = builds.reduce((a, b) => ((b.id || 0) > (a.id || 0) ? b : a), builds[0]);
    const url = latest?.downloads?.['server:default']?.url;
    if (!url) throw new Error(`${core} ${gameVersion} build ${latest.id}: нет ссылки на jar`);
    return { url, build: String(latest.id) };
  }
  if (core === 'spigot') {
    // GetBukkit API (официальные пересборки Spigot, BuildTools каждый час).
    const entry = await httpsGetJson(`https://getbukkit.org/api/jars/spigot/${encodeURIComponent(gameVersion)}`).catch(() => null);
    const dl = entry?.downloadUrl || `/spigot/spigot-${gameVersion}.jar`;
    return { url: `https://getbukkit.org${dl.startsWith('/') ? dl : '/' + dl}`, build: entry?.version || gameVersion };
  }
  if (core === 'leaf') {
    // Leaf: GitHub releases Winds-Studio/Leaf (tag ver-<mc>, jar — единственный asset).
    const rel = await httpsGetJson(`https://api.github.com/repos/Winds-Studio/Leaf/releases/tags/ver-${encodeURIComponent(gameVersion)}`);
    const asset = (rel?.assets || []).find((a) => a.name.endsWith('.jar'));
    if (!asset) throw new Error(`у Leaf нет jar для ${gameVersion}`);
    return { url: asset.browser_download_url, build: asset.name.replace(/\.jar$/, '') };
  }
  if (core === 'forge' || core === 'neoforge') {
    // Версия приходит как "<mc>|<buildver>". Скачиваем инсталлер — ставим сами (--installServer).
    const sep = String(gameVersion).indexOf('|');
    if (sep < 0) throw new Error('для Forge/NeoForge выберите версию из списка');
    const mc = gameVersion.slice(0, sep);
    const ver = gameVersion.slice(sep + 1);
    const url = core === 'forge'
      ? `https://maven.minecraftforge.net/net/minecraftforge/forge/${mc}-${ver}/forge-${mc}-${ver}-installer.jar`
      : `https://maven.neoforged.net/releases/net/neoforged/neoforge/${ver}/neoforge-${ver}-installer.jar`;
    return { url, build: ver, needsInstaller: true, mcVersion: mc };
  }
  if (core === 'purpur') {
    const data = await httpsGetJson(`https://api.purpurmc.org/v2/purpur/${encodeURIComponent(gameVersion)}`);
    const latest = data?.builds?.latest;
    if (!latest) throw new Error(`у Purpur нет сборок для ${gameVersion}`);
    return { url: `https://api.purpurmc.org/v2/purpur/${encodeURIComponent(gameVersion)}/${latest}/download`, build: String(latest) };
  }
  if (core === 'vanilla') {
    const manifest = await httpsGetJson('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json');
    const entry = (manifest.versions || []).find((v) => v.id === gameVersion);
    if (!entry) throw new Error(`версия ${gameVersion} не найдена у Mojang`);
    const vjson = await httpsGetJson(entry.url);
    const url = vjson?.downloads?.server?.url;
    if (!url) throw new Error(`у версии ${gameVersion} нет серверного jar`);
    return { url, build: vjson.id || gameVersion };
  }
  if (core === 'fabric' || core === 'quilt') {
    const meta = core === 'fabric' ? 'https://meta.fabricmc.net/v2' : 'https://meta.quiltmc.org/v3';
    const loaders = await httpsGetJson(`${meta}/versions/loader/${encodeURIComponent(gameVersion)}`);
    if (!Array.isArray(loaders) || !loaders.length) throw new Error(`${CORE_LABELS[core]} не поддерживает ${gameVersion}`);
    const loaderVersion = loaders[0]?.loader?.version;
    const installers = await httpsGetJson(`${meta}/versions/installer`);
    const installerVersion = (Array.isArray(installers) ? installers.find((i) => i.stable) || installers[0] : null)?.version;
    if (!loaderVersion || !installerVersion) throw new Error('не удалось определить версии Loader/Installer');
    return { url: `${meta}/versions/loader/${encodeURIComponent(gameVersion)}/${loaderVersion}/${installerVersion}/server/jar`, build: `loader-${loaderVersion}` };
  }
  throw new Error(`неизвестное ядро: ${core}`);
}

const CORE_LABELS = {
  paper: 'Paper', purpur: 'Purpur', leaf: 'Leaf', spigot: 'Spigot', folia: 'Folia', velocity: 'Velocity',
  vanilla: 'Vanilla', fabric: 'Fabric', quilt: 'Quilt', forge: 'Forge', neoforge: 'NeoForge',
};

ipcMain.handle('server-core-versions', async (_e, { core }) => {
  try {
    let versions = [];
    if (core === 'paper' || core === 'folia' || core === 'velocity') {
      // Fill API v3: versions — объект {семейство: [версии]}, разворачиваем в плоский список.
      const data = await httpsGetJson(`https://fill.papermc.io/v3/projects/${core}`);
      const families = data.versions || {};
      versions = Object.values(families).flat()
        .filter((v) => typeof v === 'string' && !/-rc|-pre/i.test(v));
    } else if (core === 'spigot') {
      const data = await httpsGetJson('https://getbukkit.org/api/jars/spigot');
      versions = (Array.isArray(data) ? data : []).map((j) => j.version).filter(Boolean);
    } else if (core === 'leaf') {
      const rel = await httpsGetJson('https://api.github.com/repos/Winds-Studio/Leaf/releases?per_page=100');
      versions = (Array.isArray(rel) ? rel : [])
        .filter((r) => typeof r.tag_name === 'string' && r.tag_name.startsWith('ver-'))
        .map((r) => r.tag_name.slice(4));
    } else if (core === 'forge') {
      const data = await httpsGetJson('https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json');
      const promos = data.promos || {};
      const byMc = {};
      for (const [key, ver] of Object.entries(promos)) {
        const m = key.match(/^(1\.[\d.]+)-(latest|recommended)$/);
        if (!m) continue;
        if (m[2] === 'recommended' || !byMc[m[1]]) byMc[m[1]] = ver;
      }
      versions = Object.entries(byMc)
        .sort((a, b) => b[0].localeCompare(a[0], 'en', { numeric: true }))
        .slice(0, 40)
        .map(([mc, ver]) => `${mc}|${ver}`);
    } else if (core === 'neoforge') {
      const data = await httpsGetJson('https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge');
      const byMc = {};
      for (const v of data.versions || []) {
        if (v.includes('-beta') || v.includes('SNAPSHOT')) continue;
        const m = v.match(/^(\d+)\.(\d+)\.(\d+)$/);
        if (m) {
          const mc = m[2] === '0' ? `1.${m[1]}` : `1.${m[1]}.${m[2]}`;
          if (!byMc[mc]) byMc[mc] = v; // версии отсортированы: первая — новейшая
        } else if (v.startsWith('47.1.')) {
          if (!byMc['1.20.1']) byMc['1.20.1'] = v;
        }
      }
      versions = Object.entries(byMc)
        .sort((a, b) => b[0].localeCompare(a[0], 'en', { numeric: true }))
        .slice(0, 40)
        .map(([mc, ver]) => `${mc}|${ver}`);
    } else if (core === 'purpur') {
      const data = await httpsGetJson('https://api.purpurmc.org/v2/purpur');
      versions = (data.versions || []).slice().reverse();
    } else if (core === 'vanilla') {
      const data = await httpsGetJson('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json');
      versions = (data.versions || []).filter((v) => v.type === 'release').slice(0, 60).map((v) => v.id);
    } else if (core === 'fabric') {
      const data = await httpsGetJson('https://meta.fabricmc.net/v2/versions/game');
      versions = (data || []).filter((v) => v.stable).map((v) => v.version);
    } else if (core === 'quilt') {
      const data = await httpsGetJson('https://meta.quiltmc.org/v3/versions/game');
      versions = (data || []).filter((v) => v.stable).map((v) => v.version);
    } else {
      throw new Error(`неизвестное ядро: ${core}`);
    }
    return { success: true, versions };
  } catch (e) {
    return { success: false, versions: [], error: String((e && e.message) || e) };
  }
});

function sendHostLog(id, chunk) {
  const lines = String(chunk).split(/\r?\n/).filter(Boolean);
  for (const line of lines) {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('local-server-log', { id, line });
  }
}

// Ищет сгенерированный инсталлером win_args.txt (Forge/NeoForge).
function findWinArgs(dir) {
  const libs = path.join(dir, 'libraries');
  if (!fs.existsSync(libs)) return null;
  let best = null;
  const walk = (p) => {
    for (const f of fs.readdirSync(p, { withFileTypes: true })) {
      const full = path.join(p, f.name);
      if (f.isDirectory()) walk(full);
      else if (f.name === 'win_args.txt') {
        if (!best || full.length > best.length) best = full; // глубже = новее
      }
    }
  };
  walk(libs);
  return best ? path.relative(dir, best) : null;
}

ipcMain.handle('local-server-create', async (_e, { name, core, gameVersion, ramMb, gamePath, javaFlavor, javaPath }) => {
  try {
    const safeName = String(name || '').replace(/[^a-zA-Z0-9_а-яА-Я\- ]/g, '').trim() || 'MyServer';
    const dir = path.join(getLocalServersRoot(gamePath), safeName);
    if (fs.existsSync(path.join(dir, 'vertex-server.json'))) throw new Error(`сервер «${safeName}» уже создан`);
    fs.mkdirSync(dir, { recursive: true });
    console.log(`[BACKEND] [Host] Создание сервера ${CORE_LABELS[core] || core} ${gameVersion} → ${dir}`);
    sendHostLog(safeName, `[VerteX] Создаю сервер ${CORE_LABELS[core] || core} ${gameVersion}…`);
    const resolved = await resolveServerJarUrl(core, gameVersion);
    const mcForJava = resolved.mcVersion || gameVersion;
    // Java под версию MC — та же логика, что у игры (GraalVM/Temurin, авто-установка).
    const javaExec = await ensureJavaRuntime(mcForJava, javaPath, getGameDirectory(gamePath), javaFlavor || 'graalvm');
    const ram = Math.max(512, parseInt(ramMb, 10) || 2048);
    let launchArgs;
    if (resolved.needsInstaller) {
      // Forge/NeoForge: качаем инсталлер и ставим ядро сами (--installServer, качает библиотеки — это пара минут).
      sendHostLog(safeName, '[VerteX] Скачиваю инсталлер ядра…');
      const installerPath = path.join(dir, 'installer.jar');
      await downloadFile(resolved.url, installerPath);
      sendHostLog(safeName, '[VerteX] Устанавливаю ядро (--installServer). Это качает библиотеки — займёт пару минут…');
      await new Promise((resolve, reject) => {
        const p = spawn(javaExec, ['-jar', 'installer.jar', '--installServer', '.'], { cwd: dir });
        p.stdout.on('data', (d) => sendHostLog(safeName, d));
        p.stderr.on('data', (d) => sendHostLog(safeName, d));
        p.on('close', (code) => (code === 0 ? resolve() : reject(new Error(`установка ядра не удалась (код ${code})`))));
        p.on('error', reject);
      });
      try { fs.unlinkSync(installerPath); } catch (_) {}
      const winArgs = findWinArgs(dir);
      if (!winArgs) throw new Error('инсталлер не создал win_args.txt — не знаю, как запустить ядро');
      fs.writeFileSync(path.join(dir, 'user_jvm_args.txt'), `# VRAM от лаунчера VerteX\n-Xmx${ram}M\n`);
      launchArgs = ['@user_jvm_args.txt', `@${winArgs}`];
      sendHostLog(safeName, `[VerteX] ✅ Ядро установлено (${winArgs}).`);
    } else {
      sendHostLog(safeName, '[VerteX] Скачиваю jar ядра…');
      await downloadFile(resolved.url, path.join(dir, 'server.jar'));
      launchArgs = ['-jar', 'server.jar', 'nogui'];
    }
    // eula.txt — автоматически принимаем (это пользовательский сервер)
    fs.writeFileSync(path.join(dir, 'eula.txt'), '# Принято лаунчером VerteX\neula=true\n');
    // server.properties: пиратский режим + MOTD
    fs.writeFileSync(path.join(dir, 'server.properties'), [
      `motd=${(name || safeName).trim()} — VerteX Server`,
      'server-port=25565',
      'online-mode=false',
      'max-players=20',
      'view-distance=8',
      'spawn-protection=0',
      '',
    ].join('\n'));
    const batArgs = launchArgs.map((a) => (a.includes(' ') ? `"${a}"` : a)).join(' ');
    const bat = [
      '@echo off',
      `title ${safeName} — Minecraft ${CORE_LABELS[core] || core} ${gameVersion}`,
      'cd /d "%~dp0"',
      `"${javaExec}" -Xms512M -Xmx${ram}M ${batArgs}`,
      'pause',
      '',
    ].join('\r\n');
    fs.writeFileSync(path.join(dir, 'start.bat'), bat);
    const meta = {
      name: safeName, core, coreLabel: CORE_LABELS[core] || core, gameVersion, build: resolved.build,
      ramMb: ram, java: javaExec, launchArgs, createdAt: new Date().toISOString(),
    };
    fs.writeFileSync(path.join(dir, 'vertex-server.json'), JSON.stringify(meta, null, 2));
    console.log(`[BACKEND] [Host] ✅ Сервер «${safeName}» создан: eula=true, start.bat готов (Java: ${javaExec})`);
    sendHostLog(safeName, '[VerteX] ✅ Сервер готов! Жмите «Запуск».');
    return { success: true, dir, meta };
  } catch (e) {
    return { success: false, error: String((e && e.message) || e) };
  }
});

ipcMain.handle('local-server-list', async (_e, { gamePath }) => {
  try {
    const root = getLocalServersRoot(gamePath);
    const list = [];
    if (fs.existsSync(root)) {
      for (const dir of fs.readdirSync(root)) {
        const metaPath = path.join(root, dir, 'vertex-server.json');
        if (fs.existsSync(metaPath)) {
          try {
            const meta = JSON.parse(fs.readFileSync(metaPath, 'utf-8'));
            list.push({ id: dir, ...meta, running: !!runningServers[dir] });
          } catch (_) {}
        }
      }
    }
    return { success: true, servers: list };
  } catch (e) { return { success: false, servers: [], error: String((e && e.message) || e) }; }
});

ipcMain.handle('local-server-start', async (_e, { id, gamePath, javaFlavor, javaPath }) => {
  try {
    if (runningServers[id]) return { success: false, error: 'сервер уже запущен' };
    const dir = path.join(getLocalServersRoot(gamePath), id);
    const metaPath = path.join(dir, 'vertex-server.json');
    if (!fs.existsSync(metaPath)) return { success: false, error: 'сервер не найден' };
    const meta = JSON.parse(fs.readFileSync(metaPath, 'utf-8'));
    const javaExec = await ensureJavaRuntime(meta.gameVersion, javaPath, getGameDirectory(gamePath), javaFlavor || 'graalvm');
    const launchArgs = Array.isArray(meta.launchArgs) && meta.launchArgs.length ? meta.launchArgs : ['-jar', 'server.jar', 'nogui'];
    const proc = spawn(javaExec, ['-Xms512M', `-Xmx${meta.ramMb || 2048}M`, ...launchArgs], { cwd: dir });
    runningServers[id] = { proc, dir };
    const sendLog = (chunk) => {
      const lines = chunk.toString().split(/\r?\n/).filter(Boolean);
      for (const line of lines) {
        if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('local-server-log', { id, line });
      }
    };
    proc.stdout.on('data', sendLog);
    proc.stderr.on('data', sendLog);
    proc.on('close', (code) => {
      delete runningServers[id];
      if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('local-server-status', { id, running: false, code });
    });
    console.log(`[BACKEND] [Host] Сервер «${id}» запущен (pid ${proc.pid})`);
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('local-server-status', { id, running: true });
    return { success: true, pid: proc.pid };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('local-server-stop', async (_e, { id }) => {
  try {
    const r = runningServers[id];
    if (!r) return { success: false, error: 'сервер не запущен' };
    if (process.platform === 'win32') {
      await new Promise((resolve) => exec(`taskkill /pid ${r.proc.pid} /T /F`, () => resolve()));
    } else {
      r.proc.kill('SIGTERM');
    }
    return { success: true };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('local-server-command', (_e, { id, command }) => {
  const r = runningServers[id];
  if (!r || !r.proc.stdin.writable) return { success: false, error: 'сервер не запущен' };
  r.proc.stdin.write(String(command) + '\n');
  return { success: true };
});

ipcMain.handle('local-server-open-folder', async (_e, { id, gamePath }) => {
  const dir = path.join(getLocalServersRoot(gamePath), id);
  if (fs.existsSync(dir)) await shell.openPath(dir);
  return { success: true };
});

ipcMain.handle('local-server-delete', async (_e, { id, gamePath }) => {
  try {
    const dir = path.join(getLocalServersRoot(gamePath), id);
    if (runningServers[id]) return { success: false, error: 'сначала остановите сервер' };
    if (!fs.existsSync(dir)) return { success: true };
    // страховка: удаляем только внутри local-servers
    if (path.resolve(dir).startsWith(path.resolve(getLocalServersRoot(gamePath)))) {
      fs.rmSync(dir, { recursive: true, force: true });
      return { success: true };
    }
    return { success: false, error: 'неверный путь' };
  } catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('get-launcher-settings', () => readSettingsFile());

// Фаза 22: системная сводка для UI (умный RAM, индикатор диска)
ipcMain.handle('get-system-info', (_e, args) => {
  const totalMemMb = Math.floor(os.totalmem() / (1024 * 1024));
  const freeMemMb = Math.floor(os.freemem() / (1024 * 1024));
  const diskFreeMb = getFreeDiskMb(getGameDirectory(args && args.gamePath));
  return { totalMemMb, freeMemMb, recommendedRamMb: getRecommendedRamMb(), diskFreeMb };
});
ipcMain.handle('save-launcher-settings', (_e, s) => { writeSettingsFile(s); });
ipcMain.handle('choose-game-folder', async () => {
  if (!mainWindow) return null;
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openDirectory'] });
  return r.canceled || !r.filePaths.length ? null : r.filePaths[0];
});
ipcMain.handle('window-minimize', () => mainWindow?.minimize());
ipcMain.handle('window-maximize', () => mainWindow?.isMaximized() ? mainWindow.unmaximize() : mainWindow?.maximize());
ipcMain.handle('window-close', () => mainWindow?.close());
ipcMain.handle('get-editor-styles', () => null);
ipcMain.handle('save-editor-styles', () => {});

ipcMain.handle('get-pending-deep-link', () => {
  const link = pendingDeepLink;
  pendingDeepLink = null;
  return link;
});

if (process.defaultApp) {
  if (process.argv.length >= 2) app.setAsDefaultProtocolClient('vertex-launcher', process.execPath, [path.resolve(process.argv[1])]);
} else { app.setAsDefaultProtocolClient('vertex-launcher'); }

process.argv.forEach((arg) => { if (arg.startsWith('vertex-launcher://')) pendingDeepLink = arg; });

const gotTheLock = app.requestSingleInstanceLock();
if (!gotTheLock) {
  app.quit();
} else {
  app.on('second-instance', (event, commandLine) => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.focus();
    }
    const url = commandLine.find(arg => arg.startsWith('vertex-launcher://'));
    if (url) {
      if (mainWindow && mainWindow.webContents) mainWindow.webContents.send('auth-callback', url);
      else pendingDeepLink = url;
    }
  });
}

// ═════════════════════ VERTEX CLIENT (фирменный клиент = мод-пак из GitHub Releases) ═════════════════════
// Один бандл на всё: Sodium/Lithium/феррит-ядро, HUD-моды, FancyMenu-меню, кэш ресурсов.
// Распаковываем выборочно (mods/config/ресурспаки), чистим дубли и TLauncher-хлам, добавляем VertexJarvis.
const CLIENT_BUNDLE = {
  tag: 'test-client',
  asset: 'default.zip',
  url: 'https://github.com/Grigory208/VerteX-launcher/releases/download/test-client/default.zip',
  mcVersion: '1.21.11',
  loader: 'fabric',
  loaderVersion: '0.16.5',
};
// Битые/дублирующие/чужие моды, которые НЕ кладём в клиент:
// - fabric-api дважды (обычный + URL-encoded) — краш DuplicateModsFoundException;
// - sodium 0.8.14-beta дублирует стабильный 0.8.13;
// - tl_skin_cape — скины TLauncher, конфликтуют с нашим скин-мостом.
const CLIENT_MOD_DROP = [
  'fabric-api-0.141.6%2b1.21.11.jar',
  'sodium-fabric-0.8.14-beta.2%2bmc1.21.11.jar',
  'tl_skin_cape_fabric_1.21.11-1.38.jar',
];
const CLIENT_MARKER = 'vertex-client.json';

// ============ ФАЗА 24: СБОРКА КЛИЕНТА ИЗ MODRINTH ============
// Курируемый манифест вместо ручного бандла: лаунчер сам резолвит последние
// совместимые версии (MC + loader) и качает их через открытый API Modrinth.
const MODRINTH_API = 'https://api.modrinth.com/v2';
const MODRINTH_HEADERS = { 'User-Agent': 'VerteXLauncher/1.0 (github.com/Grigory208/VerteX-launcher)' };
const CLIENT_MANIFEST = path.join(__dirname, 'resources', 'vertex-client.manifest.json');
const CLIENT_LAYOUT_SRC = path.join(__dirname, 'resources', 'vertex-client-title-layout.txt');
const CLIENT_BRAND_PNG = path.join(__dirname, 'resources', 'client-brand', 'vertex_client_logo.png');
// Без этих модов клиент в принципе не заведётся — падаем сразу, не отдавая полумёртвую сборку
const CLIENT_ESSENTIAL = ['fabric-api', 'sodium'];

async function fetchModrinthJson(url, attempts = 3) {
  for (let i = 1; i <= attempts; i++) {
    try {
      const r = await fetch(url, { headers: MODRINTH_HEADERS });
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return await r.json();
    } catch (e) {
      if (i === attempts) throw e;
      await new Promise((res) => setTimeout(res, 1500 * i));
    }
  }
}

// Брендинг меню клиента: логотип «VerteX Client» под логотипом Minecraft (FancyMenu)
function applyClientBranding(root) {
  try {
    const assetsDir = path.join(root, 'config', 'fancymenu', 'assets');
    fs.mkdirSync(assetsDir, { recursive: true });
    fs.copyFileSync(CLIENT_BRAND_PNG, path.join(assetsDir, 'vertex_client_logo.png'));
    const layoutDir = path.join(root, 'config', 'fancymenu', 'customization');
    fs.mkdirSync(layoutDir, { recursive: true });
    fs.copyFileSync(CLIENT_LAYOUT_SRC, path.join(layoutDir, 'title_screen_layout.txt'));
    return true;
  } catch (e) {
    console.error('[BACKEND] branding:', e.message);
    return false;
  }
}

function getClientRoot(gamePath) {
  return path.join(getGameDirectory(gamePath), 'clients', 'vertex-client');
}

function sendClientLog(line) {
  if (mainWindow && mainWindow.webContents) mainWindow.webContents.send('client-log', { line: String(line) });
  console.log('[BACKEND] [Client]', line);
}

ipcMain.handle('client-status', (_e, gamePath) => {
  const root = getClientRoot(gamePath);
  const marker = path.join(root, CLIENT_MARKER);
  if (!fs.existsSync(marker)) return { installed: false, root };
  try {
    const info = JSON.parse(fs.readFileSync(marker, 'utf-8'));
    return { installed: true, root, ...info };
  } catch (_) {
    return { installed: false, root };
  }
});

ipcMain.handle('client-install', async (_e, gamePath) => {
  const root = getClientRoot(gamePath);
  const bundlePath = path.join(app.getPath('userData'), 'vertex-client-bundle.zip');
  const jarvisJar = path.join(__dirname, 'resources', 'jarvis', 'vertexjarvis-0.12.9.jar');
  try {
    fs.mkdirSync(root, { recursive: true });
    // Фаза 22: предпроверка диска перед установкой клиента (бандл ~580 МБ +
    // распакованные файлы ~2 ГБ). Меньше 3 ГБ — честный отказ вместо ENOSPC.
    const installFreeMb = getFreeDiskMb(root);
    if (installFreeMb !== null && installFreeMb < 3072) {
      const msg = `Недостаточно места на диске: свободно ${installFreeMb} МБ, для VerteX Client нужно ~3 ГБ. Освободите место и попробуйте снова.`;
      sendClientLog(`❌ ${msg}`);
      return { success: false, error: msg };
    }
    // Фаза 24: сборка напрямую из Modrinth — ручной бандл больше не нужен.
    // Резолвим последние версии из манифеста под MC+loader, качаем в mods/.
    if (fs.existsSync(CLIENT_MANIFEST)) {
      try {
        const manifest = JSON.parse(fs.readFileSync(CLIENT_MANIFEST, 'utf-8'));
        const gv = encodeURIComponent(JSON.stringify([manifest.mcVersion]));
        const ld = encodeURIComponent(JSON.stringify([manifest.loader]));
        const modsDir = path.join(root, 'mods');
        fs.mkdirSync(modsDir, { recursive: true });
        // mods/ клиента полностью принадлежит лаунчеру — чистим перед сборкой
        for (const f of fs.readdirSync(modsDir)) {
          try { fs.unlinkSync(path.join(modsDir, f)); } catch (_) {}
        }
        sendClientLog(`🧩 Собираю VerteX Client из Modrinth (${manifest.mods.length} модов, ${manifest.mcVersion})...`);
        const failed = [];
        const total = manifest.mods.length;
        for (let i = 0; i < total; i++) {
          const slug = typeof manifest.mods[i] === 'string' ? manifest.mods[i] : manifest.mods[i].id;
          try {
            const versions = await fetchModrinthJson(`${MODRINTH_API}/project/${encodeURIComponent(slug)}/version?game_versions=${gv}&loaders=${ld}`);
            if (!Array.isArray(versions) || versions.length === 0) throw new Error('нет версии для ' + manifest.mcVersion);
            const v = versions[0];
            const file = v.files.find((f) => f.primary) || v.files[0];
            await downloadFile(file.url, path.join(modsDir, file.filename), 3);
            sendClientLog(`✅ ${slug} — ${file.filename} (${i + 1}/${total})`);
          } catch (e) {
            failed.push(`${slug}: ${e.message}`);
            sendClientLog(`⚠️ ${slug}: ${e.message}`);
          }
        }
        const essentialFailed = failed.filter((f) => CLIENT_ESSENTIAL.some((s) => f.startsWith(s + ':')));
        if (essentialFailed.length) throw new Error('Не скачались критичные моды: ' + essentialFailed.join('; '));
        if (failed.length) sendClientLog(`⚠️ Не скачались (${failed.length}): ${failed.join('; ')} — клиент будет работать, но лучше переустановить позже.`);
        applyClientBranding(root);
        fs.writeFileSync(path.join(root, CLIENT_MARKER), JSON.stringify({
          installedAt: Date.now(),
          source: 'modrinth',
          mods: total - failed.length,
          total,
          tag: 'modrinth',
          mcVersion: manifest.mcVersion,
          loader: manifest.loader,
          loaderVersion: manifest.loaderVersion,
        }, null, 2));
        sendClientLog(`🎉 VerteX Client готов: ${total - failed.length}/${total} модов из Modrinth + брендинг меню.`);
        return { success: true, source: 'modrinth', mods: total - failed.length };
      } catch (mErr) {
        sendClientLog(`⚠️ Сборка из Modrinth не удалась (${mErr.message}). Пробую бандл с GitHub...`);
      }
    }
    sendClientLog('⬇️ Скачиваю бандл VerteX Client (~580 МБ)...');
    await downloadFile(CLIENT_BUNDLE.url, bundlePath, 3, (received, total) => {
      if (total > 0 && received % (20 * 1024 * 1024) < 65536) {
        sendClientLog(`⬇️ ${(received / (1024 * 1024)).toFixed(0)} / ${(total / (1024 * 1024)).toFixed(0)} МБ`);
      }
    });
    sendClientLog('📦 Распаковываю (это займёт минуту-другую)...');
    const zip = new AdmZip(bundlePath);
    const entries = zip.getEntries();
    let installedMods = 0, skippedMods = 0;
    // Каталоги и файлы, которые переносим из бандла (срезаем первый компонент пути)
    const wantedDirs = ['mods', 'config', 'resourcepacks', 'shaderpacks'];
    // ВАЖНО: servers.dat НЕ поставляем — там личная история серверов игрока
    const wantedFiles = ['options.txt', 'optionsshaders.txt'];
    // Личная история игрока НЕ попадает в клиент НИ ПРИ КАКИХ УСЛОВИЯХ:
    // история серверов (servers.dat), история чатов/команд, приватные координаты/waypoints,
    // логи переписок. Бандл мог собраться из живого инстанса — режем всё личное на вылете.
    const isClientPrivateData = (rel) => {
      const p = rel.toLowerCase();
      if (p.startsWith('servers.dat')) return true;            // история серверов
      if (p.includes('command_history')) return true;          // история команд/приватов
      if (p.includes('coordinatelist')) return true;           // личные waypoints по серверам
      if (/(chat_?log|chatlog|history|private|messages)/.test(p)) return true; // логи переписок
      return false;
    };
    for (const entry of entries) {
      if (entry.isDirectory) continue;
      const rel = entry.entryName.split('/').slice(1).join('/');
      if (!rel || rel.includes('..')) continue;
      if (isClientPrivateData(rel)) continue;
      const top = rel.split('/')[0];
      const fileName = rel.split('/').pop().toLowerCase();
      let target = null;
      if (wantedDirs.includes(top)) {
        target = path.join(root, rel);
        if (top === 'mods') {
          // пропускаем служебные скрытые (.fabric и т.п.) и моды из чёрного списка
          const inner = rel.split('/')[1] || '';
          if (inner.startsWith('.')) continue;
          if (CLIENT_MOD_DROP.includes(fileName)) { skippedMods++; continue; }
          installedMods++;
        }
      } else if (wantedFiles.includes(rel)) {
        target = path.join(root, rel);
      }
      if (!target) continue;
      fs.mkdirSync(path.dirname(target), { recursive: true });
      fs.writeFileSync(target, entry.getData());
    }
    sendClientLog(`🧩 Модов установлено: ${installedMods}${skippedMods ? `, пропущено дублей/чужих: ${skippedMods}` : ''}`);
    // VertexJarvis — фирменный ИИ-мод
    if (fs.existsSync(jarvisJar)) {
      fs.mkdirSync(path.join(root, 'mods'), { recursive: true });
      fs.copyFileSync(jarvisJar, path.join(root, 'mods', path.basename(jarvisJar)));
      sendClientLog('🤖 VertexJarvis добавлен в клиент');
    }
    fs.writeFileSync(path.join(root, CLIENT_MARKER), JSON.stringify({
      tag: CLIENT_BUNDLE.tag,
      mcVersion: CLIENT_BUNDLE.mcVersion,
      loader: CLIENT_BUNDLE.loader,
      installedAt: new Date().toISOString(),
    }, null, 2));
    sendClientLog('✅ VerteX Client готов! Можно играть.');
    return { ok: true, root, mcVersion: CLIENT_BUNDLE.mcVersion, loader: CLIENT_BUNDLE.loader, loaderVersion: CLIENT_BUNDLE.loaderVersion };
  } catch (err) {
    sendClientLog(`❌ Ошибка установки: ${err.message}`);
    throw err;
  } finally {
    try { fs.unlinkSync(bundlePath); } catch (_) {}
  }
});


// ═══════════════════ АВТООБНОВЛЕНИЕ ЛАУНЧЕРА (GitHub Releases) ═══════════════════
// electron-updater: на старте проверяем последний релиз GitHub, качаем по кнопке,
// ставим при перезапуске. В dev-режиме и без пакета — тихо пропускаем.
let autoUpdater = null;
try { autoUpdater = require('electron-updater').autoUpdater; } catch (_) { /* пакет не установлен */ }

const sendUpdateStatus = (payload) => {
  console.log('[BACKEND] [Update]', JSON.stringify(payload));
  if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('update-status', payload);
};

function setupAutoUpdater() {
  if (!autoUpdater || !app.isPackaged) {
    sendUpdateStatus({ state: app.isPackaged ? 'unavailable' : 'dev' });
    return;
  }
  try {
    autoUpdater.setFeedURL({ provider: 'github', owner: 'Grigory208', repo: 'VerteX-launcher' });
  } catch (_) { /* конфиг уже есть из app-update.yml */ }
  autoUpdater.autoDownload = false;          // качаем только по кнопке пользователя
  autoUpdater.autoInstallOnAppQuit = true;   // скачанное ставится при выходе, даже если юзер передумал
  autoUpdater.on('checking-for-update', () => sendUpdateStatus({ state: 'checking' }));
  autoUpdater.on('update-available', (i) => sendUpdateStatus({ state: 'available', version: (i && i.version) || '' }));
  autoUpdater.on('update-not-available', () => sendUpdateStatus({ state: 'up-to-date' }));
  autoUpdater.on('download-progress', (p) => sendUpdateStatus({ state: 'downloading', percent: Math.round((p && p.percent) || 0) }));
  autoUpdater.on('update-downloaded', (i) => sendUpdateStatus({ state: 'downloaded', version: (i && i.version) || '' }));
  autoUpdater.on('error', (e) => sendUpdateStatus({ state: 'error', message: String((e && e.message) || e) }));
  autoUpdater.checkForUpdates().catch((e) => sendUpdateStatus({ state: 'error', message: String((e && e.message) || e) }));
}

ipcMain.handle('update-check', async () => {
  if (!autoUpdater || !app.isPackaged) return { success: false, error: 'обновления работают в установленной версии лаунчера' };
  try { await autoUpdater.checkForUpdates(); return { success: true }; }
  catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('update-download', async () => {
  if (!autoUpdater) return { success: false, error: 'нет модуля обновлений' };
  try { autoUpdater.downloadUpdate(); return { success: true }; }
  catch (e) { return { success: false, error: String((e && e.message) || e) }; }
});

ipcMain.handle('update-install', () => {
  if (autoUpdater) autoUpdater.quitAndInstall(false, true);
  return { success: true };
});

app.whenReady().then(() => { createWindow(); setupAutoUpdater(); });
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });