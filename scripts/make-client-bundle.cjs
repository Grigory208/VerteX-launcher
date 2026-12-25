#!/usr/bin/env node
/**
 * make-client-bundle.cjs — собирает ЧИСТЫЙ бандл VerteX Client из живого инстанса.
 *
 * В бандл попадает ТОЛЬКО то, что нужно игрокам:
 *   mods/ (без дублей и личных модов), config/ (без личной истории),
 *   resourcepacks/, shaderpacks/, options.txt, optionsshaders.txt.
 *
 * НЕ попадает НИКОГДА: servers.dat (история серверов), command_history.txt
 * (переписки), saves/, screenshots/, logs/, cache/, TLauncher-файлы,
 * waypoints (coordinatelist), любые файлы с history / chat-log / messages в имени.
 *
 * Использование:
 *   node scripts/make-client-bundle.cjs "D:\путь\Мой клиент" [выход.zip]
 * Результат по умолчанию: default.zip в текущей папке.
 * Публикация: gh release upload test-client default.zip --clobber
 */
const fs = require('fs');
const path = require('path');
const AdmZip = require('adm-zip');

const srcDir = process.argv[2];
const outFile = process.argv[3] || 'default.zip';
if (!srcDir || !fs.existsSync(srcDir)) {
  console.error('Укажи папку инстанса: node scripts/make-client-bundle.cjs "D:\\путь\\Мой клиент"');
  process.exit(1);
}

// Моды, которые не поставляем: дубли и чужие скин-моды
const MOD_DROP = [
  'fabric-api-0.141.6%2b1.21.11.jar', // дубль fabric-api (URL-encoded) — краш DuplicateModsFoundException
  'sodium-fabric-0.8.14-beta.2%2bmc1.21.11.jar', // дубль стабильного 0.8.13
  'tl_skin_cape_fabric_1.21.11-1.38.jar', // скины TLauncher — конфликт со скин-мостом VerteX
];
// Приватные данные игрока —Regex по относительному пути
const PRIVATE = [
  /(^|\/)servers\.dat/i,          // история серверов
  /command_history/i,             // история команд и приватов
  /coordinatelist/i,              // личные waypoints по серверам
  /(chat_?log|chatlog|history|private|messages)/i, // логи переписок
];
const isPrivate = (rel) => PRIVATE.some((re) => re.test(rel));

const ROOT = 'VerteXClient'; // корневая папка внутри архива (лаунчер срезает её при распаковке)
const zip = new AdmZip();
let added = 0, skipped = 0;

function addFile(abs, rel) {
  if (isPrivate(rel)) { skipped++; console.log('  🚫 приватное:', rel); return; }
  zip.addLocalFile(abs, `${ROOT}/${path.dirname(rel) === '.' ? '' : path.dirname(rel)}`, path.basename(rel));
  added++;
}

function walk(dir, relBase = '') {
  for (const name of fs.readdirSync(dir)) {
    const abs = path.join(dir, name);
    const rel = relBase ? `${relBase}/${name}` : name;
    if (fs.statSync(abs).isDirectory()) walk(abs, rel);
    else addFile(abs, rel);
  }
}

// mods — с фильтром дублей
const modsDir = path.join(srcDir, 'mods');
for (const name of fs.readdirSync(modsDir)) {
  const abs = path.join(modsDir, name);
  if (!fs.statSync(abs).isFile() || !name.toLowerCase().endsWith('.jar')) continue;
  if (MOD_DROP.includes(name.toLowerCase())) { skipped++; console.log('  🚫 мод из drop-листа:', name); continue; }
  if (isPrivate(name)) { skipped++; console.log('  🚫 приватный мод:', name); continue; }
  if (name.startsWith('.')) { skipped++; continue; }
  zip.addLocalFile(abs, `${ROOT}/mods`, name);
  added++;
}
// config — целиком, приватное режется в addFile
const configDir = path.join(srcDir, 'config');
if (fs.existsSync(configDir)) walk(configDir, 'config');
// ресурс- и шейдер-паки
for (const dirName of ['resourcepacks', 'shaderpacks']) {
  const dir = path.join(srcDir, dirName);
  if (fs.existsSync(dir)) walk(dir, dirName);
}
// настройки графики
for (const f of ['options.txt', 'optionsshaders.txt']) {
  const abs = path.join(srcDir, f);
  if (fs.existsSync(abs)) { zip.addLocalFile(abs, ROOT, f); added++; }
}

zip.writeZip(outFile);
const mb = (fs.statSync(outFile).size / (1024 * 1024)).toFixed(1);
console.log(`\n✅ ${outFile}: ${mb} МБ (файлов: ${added}, пропущено приватного/лишнего: ${skipped})`);
console.log('Публикация: gh release upload test-client ' + outFile + ' --clobber');
