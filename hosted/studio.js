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

/* Canonical cross-OEM system app groups so pre-pairing never shows duplicate Camera/Clock/Calculator tiles */
const OEM_APP_GROUPS = [
  { id: "phone", title: "Phone", pkgs: ["com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"] },
  { id: "messages", title: "Messages", pkgs: ["com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging"] },
  { id: "clock", title: "Clock", pkgs: ["com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock"] },
  { id: "calculator", title: "Calculator", pkgs: ["com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2"] },
  { id: "contacts", title: "Contacts", pkgs: ["com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts"] },
  { id: "calendar", title: "Calendar", pkgs: ["com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar"] },
  { id: "camera", title: "Camera", pkgs: ["com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.android.camera2"] },
  { id: "photos", title: "Photos & Gallery", pkgs: ["com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d"] },
  { id: "chrome", title: "Chrome", pkgs: ["com.android.chrome"] },
  { id: "sbrowser", title: "Browser", pkgs: ["com.sec.android.app.sbrowser"] },
  { id: "gmail", title: "Gmail", pkgs: ["com.google.android.gm"] }
];

const PKG_TO_OEM_GROUP = new Map();
for (const grp of OEM_APP_GROUPS) {
  for (const p of grp.pkgs) PKG_TO_OEM_GROUP.set(p, grp);
}

function pickRepresentativeIconPkg(pkgs, s) {
  const digests = s?.iconDigests;
  if (digests && typeof digests === "object") {
    const hit = pkgs.find(p => Object.hasOwn(digests, p));
    if (hit) return hit;
  }
  if (Array.isArray(s?.iconPackages)) {
    const hit = pkgs.find(p => s.iconPackages.includes(p));
    if (hit) return hit;
  }
  return pkgs[0];
}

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

function appVendorQualifier(pkg) {
  const p = String(pkg || "").toLowerCase();
  if (p.startsWith("com.google.") || p === "com.android.chrome" || p === "com.android.vending") return "Google";
  if (p.startsWith("com.samsung.") || p.startsWith("com.sec.")) return "Samsung";
  if (p.startsWith("com.microsoft.")) return "Microsoft";
  if (p.startsWith("com.apple.")) return "Apple";
  if (p.startsWith("org.mozilla.")) return "Mozilla";
  if (p.startsWith("com.amazon.")) return "Amazon";
  if (p.startsWith("com.facebook.") || p.startsWith("com.instagram.") || p.startsWith("com.whatsapp.")) return "Meta";
  if (p.startsWith("com.opera.")) return "Opera";
  if (p.startsWith("com.brave.")) return "Brave";
  if (p.startsWith("com.duckduckgo.")) return "DuckDuckGo";
  if (p.startsWith("com.android.")) return "System";
  const parts = p.split(".").filter(Boolean);
  const seg = parts[1] && !["app", "apps", "android", "mobile"].includes(parts[1]) ? parts[1] : (parts.at(-1) || "App");
  return seg.charAt(0).toUpperCase() + seg.slice(1);
}

/*
 * Disambiguates genuinely installed apps that share the exact same display name
 * (e.g. Google Messages + Samsung Messages both named "Messages" on Galaxy phones)
 * while keeping non-colliding titles clean ("Camera", "Calculator", "Clock").
 */
function disambiguateAppLabels(entries, collisionReferenceMap = null) {
  const baseCounts = new Map();
  const countSource = collisionReferenceMap
    ? Object.entries(collisionReferenceMap).filter(([p]) => !BLOCKED_APP_STORES.has(p)).map(([pkg, title]) => ({ pkg, base: cleanAppDisplayName(title || pkg) }))
    : entries.map(e => ({ pkg: e.pkg, base: cleanAppDisplayName(e.rawTitle || e.label || e.pkg) }));

  for (const item of countSource) {
    const key = (item.base || item.pkg).toLowerCase();
    baseCounts.set(key, (baseCounts.get(key) || 0) + 1);
  }

  const prelim = entries.map(e => {
    const base = cleanAppDisplayName(e.rawTitle || e.label || e.pkg) || e.pkg;
    const key = base.toLowerCase();
    if ((baseCounts.get(key) || 0) > 1) {
      return { ...e, label: base + " (" + appVendorQualifier(e.pkg) + ")", base };
    }
    return { ...e, label: base, base };
  });

  const secondCounts = new Map();
  for (const item of prelim) {
    const k = item.label.toLowerCase();
    secondCounts.set(k, (secondCounts.get(k) || 0) + 1);
  }
  return prelim.map(item => {
    if ((secondCounts.get(item.label.toLowerCase()) || 0) > 1) {
      const tail = String(item.pkg || "").split(".").pop() || item.pkg;
      return { ...item, label: item.base + " (" + tail + ")" };
    }
    return item;
  });
}

/* Build unified, deduplicated, disambiguated app tiles for Policy Editor */
function buildPolicyEditorApps(s, child, draftApps) {
  const installed = s?.installedApps?.[child] || {};
  const installedPkgs = Object.keys(installed).filter(p => !BLOCKED_APP_STORES.has(p));
  const hasInstalled = installedPkgs.length > 0;
  const rawDraft = (draftApps || []).filter(p => !BLOCKED_APP_STORES.has(p));

  if (hasInstalled) {
    const entries = installedPkgs.map(pkg => ({
      pkg,
      pkgs: [pkg],
      rawTitle: installed[pkg] || pkg.split(".").pop() || pkg
    }));
    const items = disambiguateAppLabels(entries, installed)
      .sort((a, b) => a.label.localeCompare(b.label) || a.pkg.localeCompare(b.pkg));

    const selected = new Set(rawDraft.filter(p => Object.hasOwn(installed, p)));
    // Only if a policy was copied purely from another OEM before pairing (0 overlap with installed)
    if (selected.size === 0 && rawDraft.length > 0) {
      for (const p of rawDraft) {
        const grp = PKG_TO_OEM_GROUP.get(p);
        if (grp) {
          for (const alt of grp.pkgs) {
            if (Object.hasOwn(installed, alt)) selected.add(alt);
          }
        }
      }
    }
    return { items, selected, hasInstalled: true };
  }

  // Pre-pairing: collapse cross-OEM starter aliases into 1 unified tile per app
  const cat = fullCatalog(s);
  const items = [];
  const covered = new Set();
  for (const grp of OEM_APP_GROUPS) {
    const activePkgs = grp.pkgs.filter(p => !BLOCKED_APP_STORES.has(p));
    activePkgs.forEach(p => covered.add(p));
    items.push({
      pkg: pickRepresentativeIconPkg(activePkgs, s),
      pkgs: activePkgs,
      label: grp.title
    });
  }
  const extraRaw = [];
  for (const p of rawDraft) {
    if (!covered.has(p)) {
      covered.add(p);
      extraRaw.push({
        pkg: p,
        pkgs: [p],
        rawTitle: cat[p] || p.split(".").pop() || p
      });
    }
  }
  items.push(...disambiguateAppLabels(extraRaw));
  items.sort((a, b) => a.label.localeCompare(b.label) || a.pkg.localeCompare(b.pkg));

  const selected = new Set(rawDraft);
  for (const item of items) {
    if (item.pkgs.length > 1 && item.pkgs.some(p => selected.has(p))) {
      item.pkgs.forEach(p => selected.add(p));
    }
  }
  return { items, selected, hasInstalled: false };
}

/* Resolve visible approved apps for Kids summary card, Weekly Policy pills, and Home Screen Preview */
function resolveVisiblePolicyApps(s, child, rawPkgs) {
  const installed = s?.installedApps?.[child] || null;
  const hasInstalled = Boolean(installed && Object.keys(installed).length > 0);
  const cat = fullCatalog(s);
  const uniquePkgs = [...new Set((rawPkgs || []).filter(p => !BLOCKED_APP_STORES.has(p)))];

  if (hasInstalled) {
    const entries = uniquePkgs
      .filter(pkg => Object.hasOwn(installed, pkg))
      .map(pkg => ({
        pkg,
        rawTitle: installed[pkg] || cat[pkg] || pkg.split(".").pop() || pkg
      }));
    return disambiguateAppLabels(entries, installed)
      .map(({ pkg, label }) => ({ pkg, label }))
      .sort((a, b) => a.label.localeCompare(b.label) || a.pkg.localeCompare(b.pkg));
  }

  // Unpaired child: collapse cross-OEM starter packages into 1 logical app
  const seenGroups = new Set();
  const entries = [];
  for (const pkg of uniquePkgs) {
    const grp = PKG_TO_OEM_GROUP.get(pkg);
    if (grp) {
      if (seenGroups.has(grp.id)) continue;
      seenGroups.add(grp.id);
      entries.push({ pkg: pickRepresentativeIconPkg(grp.pkgs, s), rawTitle: grp.title });
    } else {
      entries.push({ pkg, rawTitle: cat[pkg] || pkg.split(".").pop() || pkg });
    }
  }
  return disambiguateAppLabels(entries)
    .map(({ pkg, label }) => ({ pkg, label }))
    .sort((a, b) => a.label.localeCompare(b.label) || a.pkg.localeCompare(b.pkg));
}

/*
 * High-Craft Full-Color Vector Brand & App Logos + Device-Synced Real APK Bitmap Overlay.
 * Zero bland grey single-letter boxes anywhere in the Web UI.
 */
const FALLBACK_GRADIENTS = [
  ["#2563EB", "#1D4ED8"],
  ["#0D9488", "#0F766E"],
  ["#7C3AED", "#6D28D9"],
  ["#EA580C", "#C2410C"],
  ["#E11D48", "#BE123C"],
  ["#0284C7", "#0369A1"],
  ["#16A34A", "#15803D"],
  ["#4F46E5", "#3730A3"],
  ["#D97706", "#B45309"],
  ["#DB2777", "#9D174D"]
];

function hashString(str) {
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h >>> 0;
}

function escapeXml(str) {
  return String(str || "").replace(/[&<>"']/g, ch => (
    ch === "&" ? "&amp;" : ch === "<" ? "&lt;" : ch === ">" ? "&gt;" : ch === '"' ? "&quot;" : "&apos;"
  ));
}

function appBrandIconSvg(pkg, label) {
  const p = String(pkg || "").toLowerCase();
  const l = String(label || "").toLowerCase();
  const key = p + " " + l;
  const wrap = inner => `<svg viewBox="0 0 64 64" width="100%" height="100%" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">${inner}</svg>`;

  // CardBox (royal blue squircle + 4 white rotated diamonds in 2x2 diamond cluster)
  if (p.includes("cardbox") || l.includes("cardbox")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1546C8"/>` +
      `<g fill="#FFFFFF">` +
      `<rect x="26.5" y="11.5" width="11" height="11" rx="2.6" transform="rotate(45 32 17)"/>` +
      `<rect x="39.5" y="24.5" width="11" height="11" rx="2.6" transform="rotate(45 45 30)"/>` +
      `<rect x="13.5" y="24.5" width="11" height="11" rx="2.6" transform="rotate(45 19 30)"/>` +
      `<rect x="26.5" y="37.5" width="11" height="11" rx="2.6" transform="rotate(45 32 43)"/>` +
      `</g>`
    );
  }

  // Apple Music (zero url(#id) gradient so hidden DOM tabs never blank out Safari/WebKit fills!)
  if (p.includes("apple.android.music") || l.startsWith("apple music")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FA233B"/>` +
      `<path d="M0 16A16 16 0 0 1 16 0h32a16 16 0 0 1 16 16v14H0V16z" fill="#FF4D67" fill-opacity=".45"/>` +
      `<path d="M43 16v23.5a6.5 6.5 0 1 1-4-6V23.2l-13 3.1v16.2a6.5 6.5 0 1 1-4-6V19.8L43 15v1z" fill="#FFF"/>`
    );
  }

  // Spotify
  if (p.includes("spotify") || l.includes("spotify")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1DB954"/>` +
      `<path d="M16 25c10-3 22-2.2 31 3" stroke="#0B140E" stroke-width="5.2" stroke-linecap="round" fill="none"/>` +
      `<path d="M18.5 34.5c8.5-2.4 18-1.8 25.5 2.5" stroke="#0B140E" stroke-width="4.4" stroke-linecap="round" fill="none"/>` +
      `<path d="M21 43.5c6.8-1.8 14-1.3 20 2" stroke="#0B140E" stroke-width="3.7" stroke-linecap="round" fill="none"/>`
    );
  }

  // YT Music
  if (p.includes("youtube.music") || l.startsWith("yt music") || l.includes("youtube music")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<circle cx="32" cy="32" r="21" fill="#FF0000"/>` +
      `<circle cx="32" cy="32" r="12.5" fill="none" stroke="#FFF" stroke-width="2.2"/>` +
      `<polygon points="29,26.5 39,32 29,37.5" fill="#FFF"/>`
    );
  }

  // YouTube
  if (p.includes("youtube") || l === "youtube") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<rect x="10" y="17" width="44" height="30" rx="9" fill="#FF0000"/>` +
      `<polygon points="28,25 40,32 28,39" fill="#FFF"/>`
    );
  }

  // Bixby
  if (p.includes("bixby") || l.includes("bixby")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#3B82F6"/>` +
      `<path d="M64 24v24a16 16 0 0 1-16 16H20L64 24z" fill="#6D28D9" fill-opacity=".55"/>` +
      `<path d="M23 15h6v12.5a10.5 10.5 0 1 1-6 9.5V15zm6 18.5a4.8 4.8 0 1 0 9.6 0 4.8 4.8 0 0 0-9.6 0z" fill="#FFF"/>`
    );
  }

  // Samsung Internet / Browser
  if (p.includes("sbrowser") || l === "browser" || l.includes("samsung internet")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#4F46E5"/>` +
      `<circle cx="32" cy="32" r="13.5" fill="#FFF"/>` +
      `<ellipse cx="32" cy="32" rx="23" ry="7.5" transform="rotate(-26 32 32)" fill="none" stroke="#93C5FD" stroke-width="3.6"/>`
    );
  }

  // Chrome
  if (p.includes("chrome") || l.startsWith("chrome")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<circle cx="32" cy="32" r="20" fill="#34A853"/>` +
      `<path d="M14.8 21.8A20 20 0 0 1 49.4 22H32z" fill="#EA4335"/>` +
      `<path d="M32 22h17.4A20 20 0 0 1 30.2 51.9L39 36.5z" fill="#FBBC04"/>` +
      `<circle cx="32" cy="32" r="9.6" fill="#FFF"/>` +
      `<circle cx="32" cy="32" r="7.4" fill="#4285F4"/>`
    );
  }

  // Calculator (Samsung / Google crisp split keypad + green equals pill)
  if (p.includes("calculator") || l.startsWith("calculator")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#DCE5E2" stroke-width="1.5"/>` +
      `<circle cx="22" cy="22" r="8" fill="#1E293B"/>` +
      `<path d="M19 22h6M22 19v6" stroke="#FFF" stroke-width="2.2" stroke-linecap="round"/>` +
      `<circle cx="22" cy="42" r="8" fill="#1E293B"/>` +
      `<path d="M19 42h6" stroke="#FFF" stroke-width="2.2" stroke-linecap="round"/>` +
      `<rect x="35" y="14" width="15" height="36" rx="7.5" fill="#16A34A"/>` +
      `<path d="M39.5 29.5h6M39.5 34.5h6" stroke="#FFF" stroke-width="2.3" stroke-linecap="round"/>`
    );
  }

  // Calendar (crisp white card + teal/blue top bar + bold date 29)
  if (p.includes("calendar") || l.startsWith("calendar")) {
    const hdr = p.includes("google") ? "#1A73E8" : "#0D9488";
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#DCE5E2" stroke-width="1.5"/>` +
      `<path d="M8 19a9 9 0 0 1 9-9h30a9 9 0 0 1 9 9v4H8z" fill="${hdr}"/>` +
      `<text x="32" y="46" text-anchor="middle" font-family="-apple-system,BlinkMacSystemFont,'Inter',sans-serif" font-size="22" font-weight="800" fill="#1E293B">29</text>`
    );
  }

  // Camera
  if (p.includes("camera") || l.startsWith("camera")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#CBD5E1"/>` +
      `<rect x="11" y="19" width="42" height="30" rx="8" fill="#FFFFFF"/>` +
      `<rect x="23" y="14" width="18" height="7" rx="3.5" fill="#FFFFFF"/>` +
      `<circle cx="32" cy="34" r="10.5" fill="#1E293B"/>` +
      `<circle cx="32" cy="34" r="6" fill="#0284C7"/>` +
      `<circle cx="34" cy="32" r="2.2" fill="#7DD3FC"/>` +
      `<circle cx="46" cy="25" r="2.3" fill="#EF4444"/>`
    );
  }

  // Clock
  if (p.includes("clock") || l.startsWith("clock")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#CBD5E1"/>` +
      `<circle cx="32" cy="32" r="21" fill="#FFFFFF"/>` +
      `<path d="M32 32V18M32 32l9 7" stroke="#1E293B" stroke-width="3.4" stroke-linecap="round"/>` +
      `<circle cx="32" cy="32" r="2.6" fill="#2563EB"/>`
    );
  }

  // Contacts
  if (p.includes("contacts") || l.startsWith("contacts")) {
    const bg = p.includes("google") ? "#2563EB" : "#E11D48";
    return wrap(
      `<rect width="64" height="64" rx="16" fill="${bg}"/>` +
      `<circle cx="32" cy="24.5" r="8.5" fill="#FFF"/>` +
      `<path d="M16 49c0-7.8 7.2-13 16-13s16 5.2 16 13z" fill="#FFF"/>`
    );
  }

  // Copilot
  if (p.includes("copilot") || p.includes("officehub") || l.includes("copilot")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<rect x="15" y="18" width="18" height="26" rx="8" transform="rotate(-12 24 31)" fill="#06B6D4"/>` +
      `<rect x="31" y="20" width="18" height="26" rx="8" transform="rotate(-12 40 33)" fill="#EC4899"/>` +
      `<rect x="23" y="23" width="18" height="18" rx="6" fill="#FBBF24" fill-opacity=".88"/>`
    );
  }

  // Google Drive
  if (p === "com.google.android.apps.docs" || l === "drive" || l.includes("google drive")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<polygon points="26,14 38,14 52,38 40,38" fill="#FBBC04"/>` +
      `<polygon points="26,14 32,24.5 20,46 13,35" fill="#0F9D58"/>` +
      `<polygon points="20,46 45,46 52,38 25,38" fill="#4285F4"/>`
    );
  }

  // Facebook
  if (p.includes("facebook") || l === "facebook") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1877F2"/>` +
      `<path d="M36.5 54V35.5h6.2l.9-7.2h-7.1v-4.6c0-2.1.6-3.5 3.6-3.5h3.8v-6.4c-.7-.1-3-.3-5.6-.3-5.5 0-9.3 3.4-9.3 9.6v5.2h-6.2v7.2H29V54h7.5z" fill="#FFF"/>`
    );
  }

  // Samsung Gallery (rose-red squircle + 6-petal white blossom)
  if (p.includes("gallery") || l === "gallery" || l.includes("samsung gallery")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#E11D48"/>` +
      `<circle cx="18" cy="16" r="24" fill="#FB7185" fill-opacity=".45"/>` +
      `<g fill="#FFF">` +
      `<ellipse cx="32" cy="19" rx="4.6" ry="8.5"/>` +
      `<ellipse cx="32" cy="45" rx="4.6" ry="8.5"/>` +
      `<ellipse cx="32" cy="19" rx="4.6" ry="8.5" transform="rotate(60 32 32)"/>` +
      `<ellipse cx="32" cy="45" rx="4.6" ry="8.5" transform="rotate(60 32 32)"/>` +
      `<ellipse cx="32" cy="19" rx="4.6" ry="8.5" transform="rotate(120 32 32)"/>` +
      `<ellipse cx="32" cy="45" rx="4.6" ry="8.5" transform="rotate(120 32 32)"/>` +
      `</g>` +
      `<circle cx="32" cy="32" r="4.2" fill="#FDE047"/>`
    );
  }

  // Google Photos (4-color pinwheel)
  if (p.includes("photos") || l.includes("photos")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<path d="M32 32V13a9.5 9.5 0 0 1 9.5 9.5A9.5 9.5 0 0 1 32 32z" fill="#EA4335"/>` +
      `<path d="M32 32h19a9.5 9.5 0 0 1-9.5 9.5A9.5 9.5 0 0 1 32 32z" fill="#FBBC04"/>` +
      `<path d="M32 32v19a9.5 9.5 0 0 1-9.5-9.5A9.5 9.5 0 0 1 32 32z" fill="#34A853"/>` +
      `<path d="M32 32H13a9.5 9.5 0 0 1 9.5-9.5A9.5 9.5 0 0 1 32 32z" fill="#4285F4"/>`
    );
  }

  // Gaming Hub
  if (p.includes("gamehome") || l.includes("gaming hub")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#7C3AED"/>` +
      `<circle cx="22.5" cy="22.5" r="6" fill="none" stroke="#38BDF8" stroke-width="3.4"/>` +
      `<path d="M37 18l9 9M46 18l-9 9" stroke="#FACC15" stroke-width="3.4" stroke-linecap="round"/>` +
      `<circle cx="22.5" cy="41.5" r="6" fill="none" stroke="#F472B6" stroke-width="3.4"/>` +
      `<circle cx="41.5" cy="41.5" r="6" fill="none" stroke="#4ADE80" stroke-width="3.4"/>`
    );
  }

  // Gemini
  if (p.includes("apps.bard") || p.includes("gemini") || l === "gemini") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<path d="M32 10c2.2 12.4 9.6 19.8 22 22-12.4 2.2-19.8 9.6-22 22-2.2-12.4-9.6-19.8-22-22 12.4-2.2 19.8-9.6 22-22z" fill="#4F46E5"/>` +
      `<path d="M32 10c2.2 12.4 9.6 19.8 22 22H32V10z" fill="#2563EB"/>` +
      `<path d="M32 32h22c-12.4 2.2-19.8 9.6-22 22V32z" fill="#0D9488"/>` +
      `<path d="M10 32c12.4-2.2 19.8-9.6 22-22v22H10z" fill="#9333EA"/>`
    );
  }

  // Global Goals
  if (p === "com.samsung.sree" || l.includes("global goals")) {
    const cols = ["#E5243B", "#DDA63A", "#4C9F38", "#C5192D", "#FF3A21", "#26BDE2", "#FCC30B", "#A21942", "#FD6925", "#DD1367", "#FD9D24", "#3F7E44"];
    const dots = cols.map((c, idx) => {
      const ang = (idx * 30 - 90) * Math.PI / 180;
      const cx = (32 + 16.5 * Math.cos(ang)).toFixed(1);
      const cy = (32 + 16.5 * Math.sin(ang)).toFixed(1);
      return `<circle cx="${cx}" cy="${cy}" r="4.1" fill="${c}"/>`;
    }).join("");
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      dots
    );
  }

  // Gmail
  if (p === "com.google.android.gm" || l === "gmail") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<path d="M12 21v24a3 3 0 0 0 3 3h5V27l-8-6z" fill="#4285F4"/>` +
      `<path d="M52 21v24a3 3 0 0 1-3 3h-5V27l8-6z" fill="#34A853"/>` +
      `<path d="M44 18v9l8-6v-1.5A3.5 3.5 0 0 0 46.3 16.8L44 18z" fill="#FBBC04"/>` +
      `<path d="M20 27v-9l12 9 12-9v9l-12 9-12-9z" fill="#EA4335"/>` +
      `<path d="M12 19.5V21l8 6v-9l-2.3-1.7A3.5 3.5 0 0 0 12 19.5z" fill="#C5221F"/>`
    );
  }

  // Google Search ("Google")
  if (p.includes("googlequicksearchbox") || l === "google") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<circle cx="32" cy="32" r="16" fill="none" stroke="#4285F4" stroke-width="6.5" stroke-dasharray="28 80" stroke-dashoffset="-8"/>` +
      `<circle cx="32" cy="32" r="16" fill="none" stroke="#34A853" stroke-width="6.5" stroke-dasharray="26 80" stroke-dashoffset="-34"/>` +
      `<circle cx="32" cy="32" r="16" fill="none" stroke="#FBBC04" stroke-width="6.5" stroke-dasharray="20 80" stroke-dashoffset="-58"/>` +
      `<circle cx="32" cy="32" r="16" fill="none" stroke="#EA4335" stroke-width="6.5" stroke-dasharray="28 80" stroke-dashoffset="-76"/>` +
      `<rect x="32" y="29" width="18" height="6.2" rx="1.5" fill="#4285F4"/>`
    );
  }

  // Google Maps
  if (p.includes("apps.maps") || l === "maps" || l.includes("google maps")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#E8F5E9"/>` +
      `<path d="M0 44L64 20" stroke="#FACC15" stroke-width="9"/>` +
      `<path d="M32 12c-8.3 0-15 6.5-15 14.6 0 10.6 15 25.4 15 25.4s15-14.8 15-25.4C47 18.5 40.3 12 32 12z" fill="#EA4335"/>` +
      `<circle cx="32" cy="26.5" r="5.8" fill="#FFFFFF"/>`
    );
  }

  // Google Meet
  if (p.includes("tachyon") || l === "meet" || l.includes("google meet")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<rect x="12" y="20" width="27" height="24" rx="5" fill="#00AC47"/>` +
      `<rect x="12" y="20" width="13" height="12" rx="4" fill="#4285F4"/>` +
      `<polygon points="39,27 52,19 52,45 39,37" fill="#FFBA00"/>`
    );
  }

  // Google TV
  if (p === "com.google.android.videos" || l.includes("google tv")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<rect x="12" y="17" width="40" height="28" rx="6" fill="none" stroke="#4285F4" stroke-width="5"/>` +
      `<path d="M12 24v-1a6 6 0 0 1 6-6h12" fill="none" stroke="#EA4335" stroke-width="5" stroke-linecap="round"/>` +
      `<path d="M24 49h16" stroke="#34A853" stroke-width="4" stroke-linecap="round"/>`
    );
  }

  // Google Play Store
  if (p === "com.android.vending" || l.includes("google play") || l === "play store") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<polygon points="17,13 49,32 17,51" fill="#34A853"/>` +
      `<polygon points="17,13 37,25 29,32" fill="#4285F4"/>` +
      `<polygon points="17,51 37,39 29,32" fill="#EA4335"/>` +
      `<polygon points="37,25 49,32 37,39 29,32" fill="#FBBC04"/>`
    );
  }

  // Phone
  if (p.includes("dialer") || l === "phone" || l.startsWith("phone ")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#16A34A"/>` +
      `<path d="M20.5 16h6.8l3.2 8.6-4.3 3.9c2.5 5.2 5.8 8.5 11 11l3.9-4.3 8.6 3.2v6.8c0 2.6-2.4 4.4-5.2 3.7-13.5-3.4-24.3-14.2-27.7-27.7-.7-2.8 1.1-5.2 3.7-5.2z" fill="#FFF"/>`
    );
  }

  // Samsung Messages vs Google Messages (distinct color & bubble silhouette so parents tell them apart instantly)
  if (p.includes("samsung.android.messaging") || l.includes("messages (samsung)")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0284C7"/>` +
      `<path d="M14 27c0-7.7 8-13.5 18-13.5S50 19.3 50 27s-8 13.5-18 13.5c-2.6 0-5-.4-7.2-1.1L16 44l2.2-7.6C15.5 33.9 14 30.6 14 27z" fill="#FFF"/>` +
      `<circle cx="25" cy="27" r="2.3" fill="#0284C7"/><circle cx="32" cy="27" r="2.3" fill="#0284C7"/><circle cx="39" cy="27" r="2.3" fill="#0284C7"/>`
    );
  }
  if (p.includes("messaging") || l.startsWith("messages")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1A73E8"/>` +
      `<rect x="13" y="16" width="32" height="23" rx="9" fill="#93C5FD"/>` +
      `<path d="M21 24h28a7 7 0 0 1 7 7v8a7 7 0 0 1-7 7H29l-8 6v-6a7 7 0 0 1-7-7v-8a7 7 0 0 1 7-7z" transform="translate(-4 -2)" fill="#FFF"/>` +
      `<rect x="22" y="28" width="19" height="3" rx="1.5" fill="#1A73E8"/>` +
      `<rect x="22" y="34.5" width="13" height="3" rx="1.5" fill="#1A73E8"/>`
    );
  }

  // Duolingo
  if (p.includes("duolingo") || l.includes("duolingo")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#58CC02"/>` +
      `<circle cx="22.5" cy="28.5" r="8.8" fill="#FFF"/><circle cx="41.5" cy="28.5" r="8.8" fill="#FFF"/>` +
      `<circle cx="23.5" cy="28.5" r="4.2" fill="#1E293B"/><circle cx="40.5" cy="28.5" r="4.2" fill="#1E293B"/>` +
      `<polygon points="27,37 37,37 32,45" fill="#FF9600"/>`
    );
  }

  // Khan Academy
  if (p.includes("khan") || l.includes("khan")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#14BF96"/>` +
      `<circle cx="32" cy="18" r="5" fill="#FFF"/>` +
      `<path d="M32 49C15 44 14 24 30 22c1 10 1.2 17 2 27zm0 0c17-5 18-25 2-27-1 10-1.2 17-2 27z" fill="#FFF"/>`
    );
  }

  // Instagram
  if (p.includes("instagram") || l.includes("instagram")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#E1306C"/>` +
      `<circle cx="18" cy="50" r="22" fill="#F59E0B" fill-opacity=".65"/>` +
      `<circle cx="48" cy="14" r="22" fill="#7C3AED" fill-opacity=".55"/>` +
      `<rect x="15" y="15" width="34" height="34" rx="9.5" fill="none" stroke="#FFF" stroke-width="3.6"/>` +
      `<circle cx="32" cy="32" r="8" fill="none" stroke="#FFF" stroke-width="3.6"/>` +
      `<circle cx="42" cy="22" r="2.3" fill="#FFF"/>`
    );
  }

  // TikTok
  if (p.includes("musically") || p.includes("tiktok") || l.includes("tiktok")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0F172A"/>` +
      `<path d="M38 15v23a8.5 8.5 0 1 1-6.5-8.2" fill="none" stroke="#25F4EE" stroke-width="4.5" stroke-linecap="round"/>` +
      `<path d="M39.5 16.5c2.2 4.5 6 7 10.5 7.5" fill="none" stroke="#FE2C55" stroke-width="4.5" stroke-linecap="round"/>` +
      `<path d="M38.8 15.8v23a8.5 8.5 0 1 1-6.5-8.2" fill="none" stroke="#FFF" stroke-width="3.2" stroke-linecap="round"/>`
    );
  }

  // LinkedIn
  if (p.includes("linkedin") || l.includes("linkedin")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0A66C2"/>` +
      `<text x="32" y="43" text-anchor="middle" font-family="-apple-system,BlinkMacSystemFont,'Inter',sans-serif" font-size="30" font-weight="800" fill="#FFF">in</text>`
    );
  }

  // WhatsApp
  if (p.includes("whatsapp") || l.includes("whatsapp")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#25D366"/>` +
      `<circle cx="32" cy="31" r="16" fill="none" stroke="#FFF" stroke-width="3.8"/>` +
      `<path d="M18 47l3-8" stroke="#FFF" stroke-width="3.8" stroke-linecap="round"/>` +
      `<path d="M26 24c2 6 7 11 13 13" stroke="#FFF" stroke-width="3.8" stroke-linecap="round" fill="none"/>`
    );
  }

  // OneDrive
  if (p.includes("skydrive") || p.includes("onedrive") || l.includes("onedrive")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#E2E8F0" stroke-width="1.5"/>` +
      `<path d="M22 43h23a8.5 8.5 0 0 0 1-16.9A12.5 12.5 0 0 0 22.3 23 10 10 0 0 0 22 43z" fill="#0078D4"/>` +
      `<path d="M26 43h19a8.5 8.5 0 0 0 0-17 11 11 0 0 0-19 17z" fill="#38BDF8" fill-opacity=".55"/>`
    );
  }

  // Outlook
  if (p.includes("outlook") || l.includes("outlook")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0078D4"/>` +
      `<rect x="22" y="16" width="28" height="32" rx="4" fill="#38BDF8"/>` +
      `<rect x="12" y="21" width="22" height="22" rx="4" fill="#FFFFFF"/>` +
      `<circle cx="23" cy="32" r="5.5" fill="none" stroke="#0078D4" stroke-width="3.2"/>`
    );
  }

  // Wallet / Samsung Pay / Google Wallet
  if (p.includes("spay") || p.includes("wallet") || l === "wallet") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1D4ED8"/>` +
      `<rect x="13" y="17" width="38" height="16" rx="4.5" fill="#34D399"/>` +
      `<rect x="13" y="22" width="38" height="16" rx="4.5" fill="#FBBF24"/>` +
      `<rect x="13" y="27" width="38" height="20" rx="5" fill="#FFFFFF"/>` +
      `<rect x="35" y="33" width="11" height="8" rx="2.5" fill="#3B82F6"/>`
    );
  }

  // SmartThings
  if (p.includes("oneconnect") || l.includes("smartthings")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0284C7"/>` +
      `<g stroke="#FFF" stroke-width="2.4">` +
      `<line x1="32" y1="32" x2="32" y2="16"/><line x1="32" y1="32" x2="46" y2="25"/>` +
      `<line x1="32" y1="32" x2="44" y2="43"/><line x1="32" y1="32" x2="20" y2="43"/><line x1="32" y1="32" x2="18" y2="25"/>` +
      `</g>` +
      `<circle cx="32" cy="32" r="5.5" fill="#FFF"/>` +
      `<circle cx="32" cy="16" r="3.6" fill="#FFF"/><circle cx="46" cy="25" r="3.6" fill="#FFF"/>` +
      `<circle cx="44" cy="43" r="3.6" fill="#FFF"/><circle cx="20" cy="43" r="3.6" fill="#FFF"/><circle cx="18" cy="25" r="3.6" fill="#FFF"/>`
    );
  }

  // Samsung Health
  if (p.includes("shealth") || l === "health" || l.includes("samsung health")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#10B981"/>` +
      `<path d="M32 47s-14-8.8-14-19a8.2 8.2 0 0 1 14-5.7A8.2 8.2 0 0 1 46 28c0 10.2-14 19-14 19z" fill="#FFF"/>`
    );
  }

  // My Files
  if (p.includes("myfiles") || l.includes("files")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#F59E0B"/>` +
      `<path d="M14 21a4 4 0 0 1 4-4h10l4 4h14a4 4 0 0 1 4 4v18a4 4 0 0 1-4 4H18a4 4 0 0 1-4-4V21z" fill="#FFF"/>`
    );
  }

  // Notes / Keep
  if (p.includes("notes") || p.includes("keep") || l === "notes") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#EA580C"/>` +
      `<rect x="16" y="14" width="32" height="36" rx="5" fill="#FFF"/>` +
      `<path d="M22 24h20M22 32h20M22 40h12" stroke="#EA580C" stroke-width="3" stroke-linecap="round"/>`
    );
  }

  // Galaxy Wearable
  if (p.includes("watchmanager") || l.includes("wearable")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#2563EB"/>` +
      `<rect x="25" y="11" width="14" height="42" rx="4" fill="#93C5FD"/>` +
      `<circle cx="32" cy="32" r="12" fill="#FFF"/>` +
      `<path d="M32 32v-6M32 32l5 3" stroke="#2563EB" stroke-width="2.6" stroke-linecap="round"/>`
    );
  }

  // Tips
  if (p.includes(".tips") || l === "tips") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#F59E0B"/>` +
      `<path d="M32 15a12 12 0 0 0-7 21.7V41a3 3 0 0 0 3 3h8a3 3 0 0 0 3-3v-4.3A12 12 0 0 0 32 15z" fill="#FFF"/>` +
      `<rect x="27" y="46" width="10" height="3.2" rx="1.6" fill="#FEF3C7"/>`
    );
  }

  // Smart Switch
  if (p.includes("easymover") || l.includes("smart switch")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#0284C7"/>` +
      `<path d="M20 25h22l-5-5M44 39H22l5 5" fill="none" stroke="#FFF" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/>`
    );
  }

  // Self Service (MDM portal badge)
  if (p.includes("manageengine") || l.includes("self service")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#FFFFFF"/><rect x=".75" y=".75" width="62.5" height="62.5" rx="15.25" fill="none" stroke="#CBD5E1" stroke-width="1.5"/>` +
      `<rect x="13" y="18" width="18" height="28" rx="4" fill="none" stroke="#2563EB" stroke-width="3.2"/>` +
      `<circle cx="22" cy="27" r="3.4" fill="#2563EB"/>` +
      `<path d="M17 39c1.2-3 8.8-3 10 0" stroke="#2563EB" stroke-width="2.8" stroke-linecap="round" fill="none"/>` +
      `<rect x="35" y="18" width="16" height="28" rx="4" fill="none" stroke="#16A34A" stroke-width="3.2"/>` +
      `<circle cx="43" cy="34" r="3.2" fill="#16A34A"/>`
    );
  }

  // Samsung Members
  if (p.includes("samsung.android.voc") || l === "members") {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#1D4ED8"/>` +
      `<text x="32" y="43" text-anchor="middle" font-family="-apple-system,BlinkMacSystemFont,'Inter',sans-serif" font-size="30" font-weight="800" fill="#FFF">M</text>`
    );
  }

  // Samsung TV Plus / Samsung Free
  if (p.includes("tvplus") || l === "tv" || p.includes("spage") || l.includes("samsung free")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#4F46E5"/>` +
      `<circle cx="48" cy="48" r="26" fill="#E11D48" fill-opacity=".55"/>` +
      `<rect x="14" y="18" width="36" height="26" rx="6" fill="none" stroke="#FFF" stroke-width="3.4"/>` +
      `<polygon points="29,25.5 39,31 29,36.5" fill="#FFF"/>`
    );
  }

  // Roblox
  if (p.includes("roblox") || l.includes("roblox")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#18181B"/>` +
      `<g transform="rotate(15 32 32)">` +
      `<rect x="16" y="16" width="32" height="32" rx="3" fill="#FFF"/>` +
      `<rect x="27" y="27" width="10" height="10" fill="#18181B"/>` +
      `</g>`
    );
  }

  // Minecraft
  if (p.includes("minecraft") || l.includes("minecraft")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#78350F"/>` +
      `<path d="M0 16A16 16 0 0 1 16 0h32a16 16 0 0 1 16 16v10H52v6h-8v-6H28v8h-8v-8H0V16z" fill="#65A30D"/>` +
      `<rect x="14" y="38" width="10" height="10" fill="#92400E"/><rect x="38" y="36" width="12" height="12" fill="#92400E"/>`
    );
  }

  // Netflix
  if (p.includes("netflix") || l.includes("netflix")) {
    return wrap(
      `<rect width="64" height="64" rx="16" fill="#141414"/>` +
      `<path d="M21 14h7v36h-7zM36 14h7v36h-7z" fill="#B91C1C"/>` +
      `<polygon points="21,14 28,14 43,50 36,50" fill="#EF4444"/>`
    );
  }

  // Vivid hue-hashed app squircle fallback (never dull grey, zero url(#id) DOM collisions!)
  const idx = hashString(p || l || "app") % FALLBACK_GRADIENTS.length;
  const [c1, c2] = FALLBACK_GRADIENTS[idx];
  const cleanLbl = cleanAppDisplayName(label || "App");
  const words = cleanLbl.split(/\s+/).filter(Boolean);
  const monogram = words.length >= 2
    ? (words[0][0] + words[1][0]).toUpperCase()
    : cleanLbl.slice(0, 2).toUpperCase();
  return wrap(
    `<rect width="64" height="64" rx="16" fill="${c1}"/>` +
    `<path d="M64 20v28a16 16 0 0 1-16 16H18L64 20z" fill="${c2}" fill-opacity=".65"/>` +
    `<rect x="9" y="9" width="46" height="46" rx="11" fill="#FFF" fill-opacity=".14"/>` +
    `<text x="32" y="39" text-anchor="middle" font-family="-apple-system,BlinkMacSystemFont,'Inter',sans-serif" font-size="21" font-weight="800" letter-spacing="-.5" fill="#FFF">${escapeXml(monogram)}</text>`
  );
}

/* Creates a crisp app icon DOM element (global environment-observed APK WebP when available + instant SVG logo) */
function createAppIconNode(pkg, label, s, className = "fpAppIcon") {
  const host = document.createElement("span");
  host.className = className;
  host.innerHTML = appBrandIconSvg(pkg, label);
  const digest = s?.iconDigests && typeof s.iconDigests === "object" ? s.iconDigests[pkg] : "";
  const hasRealIcon = Boolean(digest) || (Array.isArray(s?.iconPackages) && s.iconPackages.includes(pkg));
  if (hasRealIcon) {
    const img = document.createElement("img");
    img.className = "fpAppIconImg";
    img.alt = "";
    img.loading = "lazy";
    img.decoding = "async";
    img.src = "api/app-icon?pkg=" + encodeURIComponent(pkg) + (digest ? "&v=" + encodeURIComponent(digest) : "");
    img.onload = () => host.classList.add("hasRealImg");
    img.onerror = () => img.remove();
    host.append(img);
  }
  return host;
}
