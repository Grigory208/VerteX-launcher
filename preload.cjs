const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('electronAPI', {
  getHardwareInfo: () => ipcRenderer.invoke('get-hardware-info'),
  jarvisChat: (messages) => ipcRenderer.invoke('jarvis-chat', messages),
  jarvisScaffoldMod: (opts) => ipcRenderer.invoke('jarvis-scaffold-mod', opts),
  jarvisSaveImage: (opts) => ipcRenderer.invoke('jarvis-save-image', opts),
  chooseGameFolder: () => ipcRenderer.invoke('choose-game-folder'),
  getLauncherSettings: () => ipcRenderer.invoke('get-launcher-settings'),
  saveLauncherSettings: (settings) => ipcRenderer.invoke('save-launcher-settings', settings),
  getSystemInfo: (args) => ipcRenderer.invoke('get-system-info', args),
  windowMinimize: () => ipcRenderer.invoke('window-minimize'),
  windowMaximize: () => ipcRenderer.invoke('window-maximize'),
  windowClose: () => ipcRenderer.invoke('window-close'),
  launchMinecraft: (args) => ipcRenderer.invoke('launch-minecraft', args),
  installLoader: (args) => ipcRenderer.invoke('install-loader', args),
  scanInstalledVersions: (args) => ipcRenderer.invoke('scan-installed-versions', args),
  deleteVersion: (args) => ipcRenderer.invoke('delete-version', args),
  fetchMojangVersions: () => ipcRenderer.invoke('fetch-mojang-versions'),
  fetchModrinth: (args) => ipcRenderer.invoke('fetch-modrinth', args),
  downloadMod: (args) => ipcRenderer.invoke('download-mod', args),
  installCustomModpack: (args) => ipcRenderer.invoke('install-custom-modpack', args),
  installModpack: (args) => ipcRenderer.invoke('install-modpack', args),
  selectAndImportModpack: (args) => ipcRenderer.invoke('select-and-import-modpack', args),
  importFolderModpack: (args) => ipcRenderer.invoke('import-folder-modpack', args),
  applySkin: (args) => ipcRenderer.invoke('apply-skin', args),
  readVcoreConfig: (args) => ipcRenderer.invoke('read-vcore-config', args),
  writeVcoreConfig: (args) => ipcRenderer.invoke('write-vcore-config', args),
  optimizerScan: (args) => ipcRenderer.invoke('optimizer-scan', args),
  optimizerApply: (args) => ipcRenderer.invoke('optimizer-apply', args),
  optimizerRestore: (args) => ipcRenderer.invoke('optimizer-restore', args),
  serverPing: (args) => ipcRenderer.invoke('server-ping', args),
  serverMonitorSearch: (args) => ipcRenderer.invoke('server-monitor-search', args),
  serverFavoritesGet: () => ipcRenderer.invoke('server-favorites-get'),
  serverFavoritesAdd: (args) => ipcRenderer.invoke('server-favorites-add', args),
  serverFavoritesRemove: (args) => ipcRenderer.invoke('server-favorites-remove', args),
  serverCoreVersions: (args) => ipcRenderer.invoke('server-core-versions', args),
  localServerCreate: (args) => ipcRenderer.invoke('local-server-create', args),
  localServerList: (args) => ipcRenderer.invoke('local-server-list', args),
  localServerStart: (args) => ipcRenderer.invoke('local-server-start', args),
  localServerStop: (args) => ipcRenderer.invoke('local-server-stop', args),
  localServerCommand: (args) => ipcRenderer.invoke('local-server-command', args),
  localServerOpenFolder: (args) => ipcRenderer.invoke('local-server-open-folder', args),
  localServerDelete: (args) => ipcRenderer.invoke('local-server-delete', args),
  // ВАЖНО: возвращаем функцию отписки (removeListener), а не ipcRenderer.on(...),
  // который возвращает сам ipcRenderer. React вызывает результат как cleanup: off?.().
  onLocalServerLog: (callback) => {
    const handler = (_e, data) => callback(data);
    ipcRenderer.on('local-server-log', handler);
    return () => ipcRenderer.removeListener('local-server-log', handler);
  },
  onLocalServerStatus: (callback) => {
    const handler = (_e, data) => callback(data);
    ipcRenderer.on('local-server-status', handler);
    return () => ipcRenderer.removeListener('local-server-status', handler);
  },
  getEditorStyles: () => ipcRenderer.invoke('get-editor-styles'),
  saveEditorStyles: (styles) => ipcRenderer.invoke('save-editor-styles', styles),
  getPendingDeepLink: () => ipcRenderer.invoke('get-pending-deep-link'),
  onAuthCallback: (callback) => {
    const handler = (_event, url) => callback(url);
    ipcRenderer.on('auth-callback', handler);
    return () => ipcRenderer.removeListener('auth-callback', handler);
  },
  updateCheck: () => ipcRenderer.invoke('update-check'),
  updateDownload: () => ipcRenderer.invoke('update-download'),
  updateInstall: () => ipcRenderer.invoke('update-install'),
  onUpdateStatus: (callback) => {
    const handler = (_e, data) => callback(data);
    ipcRenderer.on('update-status', handler);
    return () => ipcRenderer.removeListener('update-status', handler);
  },
  clientStatus: (gamePath) => ipcRenderer.invoke('client-status', gamePath),
  clientInstall: (gamePath) => ipcRenderer.invoke('client-install', gamePath),
  onClientLog: (callback) => {
    const handler = (_e, data) => callback(data);
    ipcRenderer.on('client-log', handler);
    return () => ipcRenderer.removeListener('client-log', handler);
  },
  onMinecraftClosed: (callback) => {
    const handler = (_e, data) => callback(data);
    ipcRenderer.on('game-closed', handler);
    return () => ipcRenderer.removeListener('game-closed', handler);
  },
  disableMod: (args) => ipcRenderer.invoke('disable-mod', args),
  openGameLog: () => ipcRenderer.invoke('open-game-log'),
});