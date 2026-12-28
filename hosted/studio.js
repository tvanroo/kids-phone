"use strict";

const BLOCKED_APP_STORES = new Set([
  "com.android.vending",
  "com.sec.android.app.samsungapps",
  "com.amazon.venezia",
  "com.huawei.appmarket",
  "com.xiaomi.mipicks",
  "org.fdroid.fdroid"
]);

const COMMON_APPS_CATALOG = {
  "com.google.android.dialer": "Phone (Google)",
  "com.samsung.android.dialer": "Phone (Samsung)",
  "com.google.android.apps.messaging": "Google Messages",
  "com.samsung.android.messaging": "Samsung Messages",
  "com.google.android.deskclock": "Clock (Google)",
  "com.sec.android.app.clockpackage": "Clock (Samsung)",
  "com.google.android.calculator": "Calculator (Google)",
  "com.sec.android.app.popupcalculator": "Calculator (Samsung)",
  "com.google.android.contacts": "Google Contacts",
  "com.samsung.android.app.contacts": "Samsung Contacts",
  "com.google.android.calendar": "Google Calendar",
  "com.samsung.android.calendar": "Samsung Calendar",
  "com.google.android.GoogleCamera": "Camera (Google)",
  "com.sec.android.app.camera": "Camera (Samsung)",
  "com.google.android.apps.photos": "Google Photos",
  "com.sec.android.gallery3d": "Samsung Gallery",
  "com.android.chrome": "Chrome",
  "com.sec.android.app.sbrowser": "Samsung Internet",
  "com.google.android.gm": "Gmail"
};

function allInstalledApps(s) {
  const merged = {};
  for (const map of Object.values(s?.installedApps || {})) {
    if (map && typeof map === "object") Object.assign(merged, map);
  }
  return merged;
}

function fullCatalog(s) {
  return { ...COMMON_APPS_CATALOG, ...(s?.catalog || {}), ...allInstalledApps(s) };
}

function cleanAppDisplayName(raw) {
  return String(raw || "")
    .replace(/\s*\((Google|Samsung)\)$/i, "")
    .trim();
}
