export {};

declare global {
  interface HardwareInfo {
    cpu: string;
    ram: string;
    disk: string;
    gpu: string;
  }

  interface LaunchMinecraftArgs {
    version: string;
    username: string;
    memory: number;
  }

  interface LaunchMinecraftResult {
    success: boolean;
    error?: string;
    pid?: number;
  }

  interface ElectronAPI {
    getHardwareInfo: () => Promise<HardwareInfo>;
    launchMinecraft: (args: LaunchMinecraftArgs) => Promise<LaunchMinecraftResult>;
    onMinecraftStdout: (callback: (data: string) => void) => void;
    onMinecraftStderr: (callback: (data: string) => void) => void;
    onMinecraftClosed: (callback: (data: { code: number; crash?: { title: string; detail: string; culprit: string | null; code: number; logTail: string } | null }) => void) => void;
    disableMod: (args: { gamePath: string; fileName: string }) => Promise<{ success: boolean; movedTo?: string; error?: string }>;
    openGameLog: () => Promise<{ success: boolean; error?: string }>;
    windowMinimize: () => Promise<void>;
    windowMaximize: () => Promise<void>;
    windowClose: () => Promise<void>;
    getLauncherSettings: () => Promise<{ maxStorageGb: number; gamePath: string; javaFlavor: string; javaPath: string; memoryMb: number; javaArgs: string; closeOnPlay: boolean }>;
    saveLauncherSettings: (settings: { maxStorageGb: number; gamePath: string; javaFlavor: string; javaPath: string; memoryMb: number; javaArgs: string; closeOnPlay: boolean }) => Promise<void>;
    getSystemInfo: (args: { gamePath?: string }) => Promise<{ totalMemMb: number; freeMemMb: number; recommendedRamMb: number; diskFreeMb: number | null }>;
    chooseGameFolder: () => Promise<string | null>;
    readVcoreConfig: (args: { gamePath: string }) => Promise<{ success: boolean; content: string | null; path?: string; error?: string }>;
    writeVcoreConfig: (args: { gamePath: string; content: string }) => Promise<{ success: boolean; path?: string; error?: string }>;
    getEditorStyles: () => Promise<Record<string, unknown> | null>;
    saveEditorStyles: (styles: Record<string, unknown>) => Promise<void>;
  }

  interface Window {
    electronAPI?: ElectronAPI;
  }
}
