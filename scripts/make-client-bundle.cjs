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

// Брендинг: подпись «VerteX Client» майнкрафт-шрифтом прямо под логотипом Minecraft
// в кастомном меню FancyMenu (титульный экран). Вшиваем в лейаут при сборке бандла.
const BRAND_LAYOUT_FILE = 'config/fancymenu/customization/title_screen_layout.txt';
const BRAND_MARKER = 'vertex_client_brand_text';
const BRAND_ELEMENT = `\nelement {\n  interactable = false\n  source = VerteX Client\n  source_mode = direct\n  shadow = true\n  enable_scrolling = false\n  auto_line_wrapping = false\n  remove_html_breaks = true\n  parse_markdown = false\n  element_type = text_v2\n  instance_identifier = vertex_client_brand_text-1788000000000\n  appearance_delay = no_delay\n  disappearance_delay = no_delay\n  fade_in_v2 = no_fading\n  fade_out = no_fading\n  auto_sizing = false\n  auto_sizing_base_screen_width = 1820\n  auto_sizing_base_screen_height = 1052\n  auto_sizing_base_gui_scale = 4\n  sticky_anchor = false\n  anchor_point = top-centered\n  x = -100\n  y = 82\n  width = 200\n  height = 14\n  stay_on_screen = true\n  element_loading_requirement_container_identifier = 6dba3c39-4bbe-4135-a1c4-c4b47bbbb439-1788000000000\n  [loading_requirement_container_meta:6dba3c39-4bbe-4135-a1c4-c4b47bbbb439-1788000000000] = [groups:][instances:]\n  enable_parallax = false\n  invert_parallax = false\n  animated_offset_x = 0\n  animated_offset_y = 0\n  load_once_per_session = false\n  layer_hidden_in_editor = false\n  advanced_rotation_mode = false\n  advanced_vertical_tilt_mode = false\n  advanced_horizontal_tilt_mode = false\n  should_be_affected_by_decoration_overlays = false\n  in_editor_color = #FFFFFFFF\n  advanced_posx = -2147483648\n  advanced_posy = -2147483648\n  advanced_width = -2147483648\n  advanced_height = -2147483648\n  stretch_x = false\n  stretch_y = false\n  appearance_delay_seconds = 1.0\n  disappearance_delay_seconds = 1.0\n  fade_in_speed = 1.0\n  fade_out_speed = 1.0\n  base_opacity = 1.0\n  parallax_intensity_x = 0.5\n  parallax_intensity_y = 0.5\n  rotation_degrees = 0.0\n  advanced_rotation_degrees = 0.0\n  vertical_tilt_degrees = 0.0\n  advanced_vertical_tilt_degrees = 0.0\n  horizontal_tilt_degrees = 0.0\n  advanced_horizontal_tilt_degrees = 0.0\n  base_color = #FFFFFFFF\n  scale = 1.0\n  text_border = 0\n  line_spacing = 2\n  quote_indent = 8\n  bullet_list_indent = 8\n  bullet_list_spacing = 3\n  table_line_thickness = 1.0\n  table_cell_padding = 8.0\n  table_margin = 4.0\n}\n`;

// Вшивает брендинг в лейаут титульного экрана (идемпотентно)
function applyBrandToLayout(layoutText) {
  if (layoutText.includes(BRAND_MARKER)) return { text: layoutText, changed: false };
  // элемент добавляется в конец файла — FancyMenu читает все блоки element { ... }
  return { text: layoutText.replace(/\s*$/, '\n') + BRAND_ELEMENT, changed: true };
}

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

// Брендинг меню: патчим лейаут титульного экрана внутри архива
let brandPatched = false;
for (const entry of zip.getEntries()) {
  if (entry.entryName === `${ROOT}/${BRAND_LAYOUT_FILE}`) {
    const patched = applyBrandToLayout(entry.getData().toString('utf-8'));
    if (patched.changed) {
      zip.updateFile(entry, Buffer.from(patched.text, 'utf-8'));
      brandPatched = true;
    }
    break;
  }
}
if (brandPatched) console.log('🎨 Брендинг «VerteX Client» вшит в титульный экран (FancyMenu)');

zip.writeZip(outFile);
const mb = (fs.statSync(outFile).size / (1024 * 1024)).toFixed(1);
console.log(`\n✅ ${outFile}: ${mb} МБ (файлов: ${added}, пропущено приватного/лишнего: ${skipped})`);
console.log('Публикация: gh release upload test-client ' + outFile + ' --clobber');
