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
const BRAND_MARKER = 'vertex_client_brand_image';
const BRAND_ASSET_ZIP_PATH = 'config/fancymenu/assets/vertex_client_logo.png';
// Логотип-текстура «VerteX Client» в стиле логотипа Minecraft (блочный шрифт, зелёный градиент, обводка, 3D)
const BRAND_PNG = path.join(__dirname, '..', 'resources', 'client-brand', 'vertex_client_logo.png');
// Логотип: anchor top-centered у minecraft_logo_widget (y=29, h=51) -> ставим текстуру под ним, чуть под наклоном
const BRAND_ELEMENT = `\nelement {
  source = [local]${BRAND_ASSET_ZIP_PATH}
  repeat_texture = false
  element_type = image
  instance_identifier = ${BRAND_MARKER}-1788000000000
  appearance_delay = no_delay
  disappearance_delay = no_delay
  fade_in_v2 = no_fading
  fade_out = no_fading
  auto_sizing = false
  auto_sizing_base_screen_width = 1820
  auto_sizing_base_screen_height = 1052
  auto_sizing_base_gui_scale = 4
  sticky_anchor = false
  anchor_point = top-centered
  x = -100
  y = 84
  width = 200
  height = 22
  stay_on_screen = true
  element_loading_requirement_container_identifier = 6dba3c39-4bbe-4135-a1c4-c4b47bbbb439-1788000000000
  [loading_requirement_container_meta:6dba3c39-4bbe-4135-a1c4-c4b47bbbb439-1788000000000] = [groups:][instances:]
  enable_parallax = false
  invert_parallax = false
  animated_offset_x = 0
  animated_offset_y = 0
  load_once_per_session = false
  layer_hidden_in_editor = false
  advanced_rotation_mode = false
  advanced_vertical_tilt_mode = false
  advanced_horizontal_tilt_mode = false
  should_be_affected_by_decoration_overlays = false
  in_editor_color = #FFFFFFFF
  advanced_posx = -2147483648
  advanced_posy = -2147483648
  advanced_width = -2147483648
  advanced_height = -2147483648
  stretch_x = false
  stretch_y = false
  appearance_delay_seconds = 1.0
  disappearance_delay_seconds = 1.0
  fade_in_speed = 1.0
  fade_out_speed = 1.0
  base_opacity = 1.0
  parallax_intensity_x = 0.5
  parallax_intensity_y = 0.5
  rotation_degrees = -4.0
  advanced_rotation_degrees = 0.0
  vertical_tilt_degrees = 0.0
  advanced_vertical_tilt_degrees = 0.0
  horizontal_tilt_degrees = 0.0
  advanced_horizontal_tilt_degrees = 0.0
}

`;
// Вшивает брендинг в лейаут титульного экрана (идемпотентно)
function applyBrandToLayout(layoutText) {
  if (layoutText.includes(BRAND_MARKER)) return { text: layoutText, changed: false };
  return { text: layoutText.replace(/\s*$/, '\n') + BRAND_ELEMENT, changed: true };
}

// mods — с фильтром дублей
const ROOT = 'VerteXClient'; // корневая папка внутри архива (лаунчер срезает её при распаковке)
const zip = new AdmZip();
let added = 0, skipped = 0;

function addFile(abs, rel) {
  if (isPrivate(rel)) { skipped++; console.log('  🚫 приватное:', rel); return; }
  const dir = path.dirname(rel);
  zip.addLocalFile(abs, `${ROOT}/${dir === '.' ? '' : dir}`, path.basename(rel));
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
// Кладём логотип-текстуру в assets FancyMenu
if (fs.existsSync(BRAND_PNG)) {
  zip.addFile(`${ROOT}/${BRAND_ASSET_ZIP_PATH}`, fs.readFileSync(BRAND_PNG));
}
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
