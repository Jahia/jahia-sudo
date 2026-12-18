// The entry of a standalone app shell. Jahia does not load it: it loads remoteEntry.js, which
// exposes ./init (see package.json, jahia.remotes).
const appShell = await import('@jahia/app-shell/bootstrap');
globalThis.jahia = appShell;
appShell.startAppShell(globalThis.appShell.remotes, globalThis.appShell.targetId);
