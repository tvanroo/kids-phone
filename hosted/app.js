"use strict";
const el = id => document.getElementById(id);
const urlParams = new URLSearchParams(location.search);
const isChildParentEmbedded = urlParams.get("client") === "child_parent";
const isEmbeddedApp = isChildParentEmbedded || urlParams.get("client") === "android_parent";
const embeddedDeviceId = urlParams.get("device") || "";
const lockedChildParam = urlParams.get("child") || "";
const initialTabParam = urlParams.get("tab") || "";
if (isEmbeddedApp && document.body) {
  document.body.classList.add("embeddedApp");
  if (lockedChildParam || initialTabParam) document.body.classList.add("embeddedSingleView");
}
if ("serviceWorker" in navigator && location.protocol === "https:") {
  navigator.serviceWorker.register("/sw.js").catch(() => {});
}
const isIosSafari = /iPhone|iPad|iPod/.test(navigator.userAgent) && !window.navigator.standalone && !isEmbeddedApp;
function updateIosBanner() {
  const b = el("iosInstallBanner");
  if (!b) return;
  b.hidden = !(isIosSafari && !localStorage.getItem("fpIosBannerDismissed"));
}
if (el("dismissIosBanner")) el("dismissIosBanner").onclick = () => {
  localStorage.setItem("fpIosBannerDismissed", "1");
  updateIosBanner();
};

/* Screen 1: Segmented Sign In / Start 14-Day Free Trial */
let authMode = "login";
function setAuthMode(mode) {
  authMode = mode === "register" ? "register" : "login";
  const isReg = authMode === "register";
  el("tabSignIn").setAttribute("aria-selected", String(!isReg));
  el("tabTrial").setAttribute("aria-selected", String(isReg));
  el("authHeading").textContent = isReg ? "Set up your family" : "Welcome back";
  el("authLead").textContent = isReg
    ? "Start with 14 days free. No card required. Unlimited kids phones."
    : "Manage your family’s phones, schedules, and requests.";
  el("accessNameLabel").textContent = isReg ? "Email, mobile number, or username" : "Username, email, or mobile number";
  el("access").elements.name.placeholder = isReg ? "parent@example.com, phone, or username" : "alex.rivera, email, or phone";
  el("registerFields").hidden = !isReg;
  el("signInExtras").hidden = isReg;
  el("trialPriceNote").hidden = !isReg;
  el("authSubmit").value = isReg ? "register" : "login";
  el("authSubmit").textContent = isReg ? "Start 14-Day Free Trial" : "Sign In";
  if (el("welcomeError")) el("welcomeError").textContent = "";
}
el("tabSignIn").onclick = () => setAuthMode("login");
el("tabTrial").onclick = () => setAuthMode("register");

/* Phone, Country, Address & Clock Formatting */
const phone = phoneTools();
const regions = new Intl.DisplayNames(["en"], { type: "region" });
const regionLabel = code => regions.of(code) + " (+" + phone.getCountryCallingCode(code) + ")";
const priorityCountries = ["US", "CA", "GB", "AU", "NZ", "IE", "DE", "FR", "NL", "ES", "IT", "JP", "MX"];
const countries = phone.getCountries().sort((a, b) => {
  const ai = priorityCountries.indexOf(a), bi = priorityCountries.indexOf(b);
  if (ai >= 0 && bi >= 0) return ai - bi;
  if (ai >= 0) return -1;
  if (bi >= 0) return 1;
  return regionLabel(a).localeCompare(regionLabel(b));
});
const displayNumber = raw => {
  if (!raw) return "";
  const parsed = phone.parsePhoneNumberFromString(raw);
  if (!parsed) return raw;
  return homeCountry && parsed.country === homeCountry ? parsed.formatNational() : parsed.formatInternational();
};
const STREET_SUFFIXES = {
  street: "St", avenue: "Ave", road: "Rd", drive: "Dr",
  boulevard: "Blvd", lane: "Ln", court: "Ct", place: "Pl", parkway: "Pkwy"
};
const DIRECTIONALS = {
  north: "N", south: "S", east: "E", west: "W",
  northeast: "NE", northwest: "NW", southeast: "SE", southwest: "SW"
};
const US_STATES = {
  alabama: "AL", alaska: "AK", arizona: "AZ", arkansas: "AR", california: "CA", colorado: "CO",
  connecticut: "CT", delaware: "DE", "district of columbia": "DC", florida: "FL", georgia: "GA",
  hawaii: "HI", idaho: "ID", illinois: "IL", indiana: "IN", iowa: "IA", kansas: "KS", kentucky: "KY",
  louisiana: "LA", maine: "ME", maryland: "MD", massachusetts: "MA", michigan: "MI", minnesota: "MN",
  mississippi: "MS", missouri: "MO", montana: "MT", nebraska: "NE", nevada: "NV", "new hampshire": "NH",
  "new jersey": "NJ", "new mexico": "NM", "new york": "NY", "north carolina": "NC", "north dakota": "ND",
  ohio: "OH", oklahoma: "OK", oregon: "OR", pennsylvania: "PA", "rhode island": "RI", "south carolina": "SC",
  "south dakota": "SD", tennessee: "TN", texas: "TX", utah: "UT", vermont: "VT", virginia: "VA",
  washington: "WA", "west virginia": "WV", wisconsin: "WI", wyoming: "WY"
};
const SUFFIX_RE = /\b(street|avenue|road|drive|boulevard|lane|court|place|parkway)\b\.?/gi;
const UNIT_RE = /\b(apartment|suite)\b\.?/gi;
const POST_NUM_DIR_RE = /^(\s*\d+[A-Za-z]?(?:-\d+)?\s+)(north|south|east|west|northeast|northwest|southeast|southwest)\b\.?/i;
const POST_SUFFIX_DIR_RE = /(\b(?:St|Ave|Rd|Dr|Blvd|Ln|Ct|Pl|Pkwy|Way|Ter|Cir)\.?\s+)(north|south|east|west|northeast|northwest|southeast|southwest)\b\.?(?=\s|$)/i;
const STATE_NAME_ZIP_RE = new RegExp("(,\\s*|\\s+)(" + Object.keys(US_STATES).sort((a, b) => b.length - a.length).join("|") + ")(\\s+\\d{5}(?:-\\d{4})?)$", "i");
const STATE_CODE_ZIP_RE = /(,\s*|\s+)([a-z]{2})(\s+\d{5}(?:-\d{4})?)$/i;
const CA_POSTAL_RE = /\b([A-Za-z]\d[A-Za-z])[\s-]?(\d[A-Za-z]\d)\b/g;

function normalizeAddress(raw) {
  const text = (raw || "").trim().replace(/\s+/g, " ");
  if (!text) return "";
  const parts = text.split(",").map(p => p.trim());
  let street = parts[0].replace(SUFFIX_RE, (_, w) => STREET_SUFFIXES[w.toLowerCase()]);
  street = street.replace(POST_NUM_DIR_RE, (_, lead, dir) => lead + DIRECTIONALS[dir.toLowerCase()]);
  street = street.replace(POST_SUFFIX_DIR_RE, (_, lead, dir) => lead + DIRECTIONALS[dir.toLowerCase()]);
  parts[0] = street;
  let out = parts.join(", ");
  out = out.replace(UNIT_RE, (_, w) => w.toLowerCase() === "apartment" ? "Apt" : "Ste");
  out = out.replace(STATE_NAME_ZIP_RE, (_, sep, st, zip) => sep + US_STATES[st.toLowerCase()] + zip);
  out = out.replace(STATE_CODE_ZIP_RE, (_, sep, st, zip) => sep + st.toUpperCase() + zip);
  out = out.replace(CA_POSTAL_RE, (_, a, b) => (a + " " + b).toUpperCase());
  return out;
}

const REGION_COMPLETIONS_BY_TZ = {
  "America/Los_Angeles": ["Seattle, WA", "Bellevue, WA", "Portland, OR", "San Francisco, CA", "Los Angeles, CA"],
  "America/Denver": ["Denver, CO", "Salt Lake City, UT", "Boulder, CO", "Albuquerque, NM", "Boise, ID"],
  "America/Phoenix": ["Phoenix, AZ", "Tucson, AZ", "Scottsdale, AZ", "Mesa, AZ"],
  "America/Chicago": ["Chicago, IL", "Austin, TX", "Dallas, TX", "Minneapolis, MN", "Houston, TX"],
  "America/New_York": ["New York, NY", "Boston, MA", "Atlanta, GA", "Philadelphia, PA", "Washington, DC"],
  "Europe/London": ["London, SW1A 1AA", "Manchester", "Birmingham", "Bristol", "Edinburgh"]
};
const REGION_COMPLETIONS_BY_COUNTRY = {
  US: ["Seattle, WA", "Denver, CO", "Chicago, IL", "New York, NY", "Austin, TX"],
  CA: ["Toronto, ON", "Vancouver, BC", "Montreal, QC", "Calgary, AB", "Ottawa, ON"],
  GB: ["London, SW1A 1AA", "Manchester", "Birmingham", "Bristol", "Edinburgh"],
  AU: ["Sydney NSW", "Melbourne VIC", "Brisbane QLD", "Perth WA"]
};
function regionalAddressCities() {
  const tz = state?.timezone || browserZone;
  if (REGION_COMPLETIONS_BY_TZ[tz]) return REGION_COMPLETIONS_BY_TZ[tz];
  if (homeCountry && REGION_COMPLETIONS_BY_COUNTRY[homeCountry]) return REGION_COMPLETIONS_BY_COUNTRY[homeCountry];
  return REGION_COMPLETIONS_BY_COUNTRY.US;
}
function formatClock(hhmm) {
  if (!hhmm || typeof hhmm !== "string") return "";
  if (state?.timeFormat === "24h") return hhmm;
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm);
  if (!m) return hhmm;
  let h = Number(m[1]);
  const suffix = h >= 12 ? "PM" : "AM";
  h = h % 12 || 12;
  return h + ":" + m[2] + " " + suffix;
}

const tzAliases = {
  "America/Los_Angeles": "seattle san francisco portland san diego las vegas vancouver pst pdt pacific west coast",
  "America/Denver": "salt lake city boulder albuquerque mst mdt mountain",
  "America/Phoenix": "arizona tucson scottsdale mst",
  "America/Chicago": "dallas austin houston minneapolis st louis nashville new orleans cst cdt central",
  "America/New_York": "boston miami atlanta philadelphia washington dc detroit toronto est edt eastern east coast",
  "America/Anchorage": "alaska akst akdt",
  "Pacific/Honolulu": "hawaii hst",
  "Europe/London": "uk united kingdom england britain gmt bst",
  "Europe/Dublin": "ireland",
  "Europe/Paris": "france cet cest",
  "Europe/Berlin": "germany munich frankfurt cet cest",
  "Asia/Tokyo": "japan jst",
  "Australia/Sydney": "melbourne aedt aest"
};
function rawTimezones() {
  try { return Intl.supportedValuesOf("timeZone"); }
  catch { return ["America/Los_Angeles", "America/Denver", "America/Phoenix", "America/Chicago", "America/New_York", "America/Anchorage", "Pacific/Honolulu", "Europe/London", "Europe/Paris", "Europe/Berlin", "Asia/Tokyo", "Australia/Sydney", "UTC"]; }
}
const tzLabelCache = new Map();
function buildTimezoneEntry(tz) {
  if (tzLabelCache.has(tz)) return tzLabelCache.get(tz);
  const now = new Date();
  let zoneName = "", shortName = "", offset = "";
  try {
    const parts = new Intl.DateTimeFormat("en-US", { timeZone: tz, timeZoneName: "longGeneric" }).formatToParts(now);
    zoneName = parts.find(p => p.type === "timeZoneName")?.value || "";
  } catch {}
  try {
    const parts = new Intl.DateTimeFormat("en-US", { timeZone: tz, timeZoneName: "short" }).formatToParts(now);
    shortName = parts.find(p => p.type === "timeZoneName")?.value || "";
  } catch {}
  try {
    const parts = new Intl.DateTimeFormat("en-US", { timeZone: tz, timeZoneName: "shortOffset" }).formatToParts(now);
    const rawOff = parts.find(p => p.type === "timeZoneName")?.value || "";
    offset = rawOff === "GMT" ? "UTC+0" : rawOff.replace(/^GMT/, "UTC");
  } catch {}
  const city = tz.includes("/") ? tz.split("/").pop().replace(/_/g, " ") : tz;
  const label = zoneName && !zoneName.startsWith("GMT")
    ? (zoneName.includes(city) ? zoneName : zoneName + " · " + city) + (offset ? " (" + offset + ")" : "")
    : city + (offset ? " (" + offset + ")" : "");
  const entry = {
    value: tz,
    label,
    meta: offset || shortName,
    keywords: [tz, city, zoneName, shortName, offset, tzAliases[tz] || ""].join(" ").toLowerCase()
  };
  tzLabelCache.set(tz, entry);
  return entry;
}
const priorityZones = ["America/Los_Angeles", "America/Denver", "America/Phoenix", "America/Chicago", "America/New_York", "America/Anchorage", "Pacific/Honolulu", "Europe/London", "Europe/Paris", "Europe/Berlin", "Asia/Tokyo", "Australia/Sydney", "UTC"];
const timezoneOptions = rawTimezones().map(buildTimezoneEntry).sort((a, b) => {
  const ai = priorityZones.indexOf(a.value), bi = priorityZones.indexOf(b.value);
  if (ai >= 0 && bi >= 0) return ai - bi;
  if (ai >= 0) return -1;
  if (bi >= 0) return 1;
  return a.label.localeCompare(b.label);
});
function formatTimezoneLabel(tz) {
  if (!tz) return "";
  return buildTimezoneEntry(tz).label;
}
const browserZone = Intl.DateTimeFormat().resolvedOptions().timeZone || "America/Los_Angeles";

/* Searchable Combobox & Custom Select Picker */
function createCombobox({ container, hiddenInput, inputId, placeholder, options = [], freeEntry = false, showSearchIcon = true, onChange }) {
  container.classList.add("combo");
  const controlWrap = document.createElement("div");
  controlWrap.className = "comboControl";
  if (showSearchIcon) {
    controlWrap.insertAdjacentHTML("beforeend",
      '<svg class="comboSearchIcon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/></svg>');
  }
  const input = document.createElement("input");
  input.type = "text";
  if (inputId) input.id = inputId;
  input.className = "comboInput" + (showSearchIcon ? "" : " noSearchIcon");
  input.placeholder = placeholder || "";
  input.autocomplete = "off";
  input.setAttribute("role", "combobox");
  input.setAttribute("aria-autocomplete", "list");
  input.setAttribute("aria-expanded", "false");
  const menuId = (inputId || "combo_" + Math.random().toString(36).slice(2, 8)) + "_list";
  input.setAttribute("aria-controls", menuId);

  const toggle = document.createElement("button");
  toggle.type = "button";
  toggle.className = "comboToggle";
  toggle.tabIndex = -1;
  toggle.setAttribute("aria-label", "Toggle options");
  toggle.innerHTML = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>';

  const menu = document.createElement("div");
  menu.id = menuId;
  menu.className = "comboMenu";
  menu.setAttribute("role", "listbox");
  menu.hidden = true;

  controlWrap.append(input, toggle);
  container.replaceChildren(controlWrap, menu);

  let items = options;
  let filtered = items;
  let activeIndex = -1;
  let selectedValue = hiddenInput ? hiddenInput.value : "";
  let open = false;

  const findOption = val => items.find(o => o.value === val);
  function syncInputToSelection() {
    if (freeEntry) return;
    const match = findOption(selectedValue);
    input.value = match ? match.label : (selectedValue || "");
  }
  function filterItems(query) {
    const q = (query || "").trim().toLowerCase();
    if (!q) return items.slice(0, 80);
    const terms = q.split(/\s+/).filter(Boolean);
    return items.filter(o => {
      const hay = o.keywords || (o.label + " " + o.value).toLowerCase();
      return terms.every(t => hay.includes(t));
    }).slice(0, 80);
  }
  function renderMenu(query) {
    filtered = filterItems(query);
    if (freeEntry && !filtered.length) { closeMenu(); return; }
    menu.replaceChildren();
    if (!filtered.length) {
      const empty = document.createElement("div");
      empty.className = "comboEmpty";
      empty.textContent = "No matching options";
      menu.append(empty);
      activeIndex = -1;
      return;
    }
    filtered.forEach((opt, idx) => {
      const row = document.createElement("div");
      row.className = "comboOption" + (opt.value === selectedValue ? " isSelected" : "") + (idx === activeIndex ? " isActive" : "");
      row.setAttribute("role", "option");
      row.setAttribute("aria-selected", String(opt.value === selectedValue));
      const main = document.createElement("span");
      main.className = "comboOptionMain";
      main.textContent = opt.label;
      row.append(main);
      if (opt.meta) {
        const meta = document.createElement("span");
        meta.className = "comboOptionMeta";
        meta.textContent = opt.meta;
        row.append(meta);
      }
      if (opt.value === selectedValue) {
        const ck = document.createElement("span");
        ck.className = "comboCheck";
        ck.textContent = "✓";
        row.append(ck);
      }
      row.onmousedown = e => { e.preventDefault(); choose(opt); };
      menu.append(row);
    });
  }
  function openMenu(showAll = false) {
    open = true;
    activeIndex = 0;
    renderMenu(showAll ? "" : input.value);
    if (freeEntry && !filtered.length) { open = false; return; }
    menu.hidden = false;
    input.setAttribute("aria-expanded", "true");
  }
  function closeMenu() {
    open = false;
    menu.hidden = true;
    input.setAttribute("aria-expanded", "false");
    activeIndex = -1;
  }
  function choose(opt) {
    selectedValue = opt.value;
    if (hiddenInput) hiddenInput.value = opt.value;
    input.value = opt.label;
    closeMenu();
    if (onChange) onChange(opt.value, opt);
  }
  input.onfocus = () => { if (!freeEntry) input.select(); openMenu(!freeEntry); };
  input.oninput = () => {
    if (freeEntry && hiddenInput) hiddenInput.value = input.value;
    activeIndex = 0;
    open = true;
    renderMenu(input.value);
    menu.hidden = freeEntry && !filtered.length;
    input.setAttribute("aria-expanded", String(!menu.hidden));
  };
  input.onkeydown = e => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      if (!open) openMenu(!freeEntry);
      else if (filtered.length) {
        activeIndex = (activeIndex + 1) % filtered.length;
        renderMenu(input.value);
        menu.children[activeIndex]?.scrollIntoView({ block: "nearest" });
      }
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      if (open && filtered.length) {
        activeIndex = (activeIndex - 1 + filtered.length) % filtered.length;
        renderMenu(input.value);
        menu.children[activeIndex]?.scrollIntoView({ block: "nearest" });
      }
    } else if (e.key === "Enter" && open && filtered.length) {
      e.preventDefault();
      choose(filtered[Math.max(0, activeIndex)]);
    } else if (e.key === "Escape") {
      if (open) { e.preventDefault(); closeMenu(); syncInputToSelection(); }
    }
  };
  input.onblur = () => {
    setTimeout(() => {
      if (!container.contains(document.activeElement)) {
        if (!freeEntry) {
          const exact = items.find(o => o.label.toLowerCase() === input.value.trim().toLowerCase() || o.value.toLowerCase() === input.value.trim().toLowerCase());
          if (exact) choose(exact); else syncInputToSelection();
        }
        closeMenu();
      }
    }, 120);
  };
  toggle.onmousedown = e => { e.preventDefault(); if (open) closeMenu(); else { input.focus(); openMenu(true); } };
  return {
    input,
    setOptions(next) { items = next; syncInputToSelection(); },
    setValue(val) { selectedValue = val || ""; if (hiddenInput) hiddenInput.value = selectedValue; syncInputToSelection(); },
    getValue() { return selectedValue; }
  };
}

let addressOptions = [];
function enhanceAddressInput(input) {
  if (!input || input.dataset.addressEnhanced) return;
  input.dataset.addressEnhanced = "1";
  const wrap = document.createElement("div");
  wrap.className = "combo";
  const menu = document.createElement("div");
  menu.className = "comboMenu";
  menu.setAttribute("role", "listbox");
  menu.hidden = true;
  const hint = document.createElement("span");
  hint.className = "fieldHint addressHint";
  hint.setAttribute("aria-live", "polite");
  input.parentNode.insertBefore(wrap, input);
  wrap.append(input, menu);
  wrap.parentNode.insertBefore(hint, wrap.nextSibling);
  let active = -1, matches = [];
  const updateHint = () => {
    const raw = input.value.trim();
    const norm = normalizeAddress(raw);
    hint.textContent = (raw && norm && norm !== raw) ? "Will save as " + norm : "";
  };
  const buildMatches = () => {
    const raw = input.value.trim();
    const q = raw.toLowerCase();
    const norm = normalizeAddress(raw);
    const out = [];
    const seen = new Set();
    const push = (value, tag, label = value) => {
      const key = value.toLowerCase();
      if (!value || seen.has(key)) return;
      seen.add(key);
      out.push({ value, label, tag });
    };
    if (raw && norm && norm !== raw) push(norm, "Normalized");
    for (const addr of addressOptions) if (!q || addr.toLowerCase().includes(q)) push(addr, "Household");
    const cities = regionalAddressCities();
    if (!raw) {
      for (const city of cities) push(city, "Region");
    } else if (!raw.includes(",")) {
      const base = norm || raw;
      if (/\d/.test(base) || base.length >= 3) for (const city of cities) push(base + ", " + city, "Region");
    }
    return out.slice(0, 8);
  };
  const draw = () => {
    updateHint();
    matches = buildMatches();
    if (!matches.length) { menu.hidden = true; return; }
    menu.replaceChildren();
    matches.forEach((opt, i) => {
      const row = document.createElement("div");
      row.className = "comboOption" + (i === active ? " isActive" : "");
      row.setAttribute("role", "option");
      const main = document.createElement("span");
      main.className = "comboOptionMain";
      main.textContent = opt.label;
      row.append(main);
      row.onmousedown = e => { e.preventDefault(); input.value = opt.value; dirty = true; updateHint(); menu.hidden = true; };
      menu.append(row);
    });
    menu.hidden = false;
  };
  input.addEventListener("focus", () => { active = -1; draw(); });
  input.addEventListener("input", () => { active = -1; draw(); });
  input.addEventListener("blur", () => setTimeout(() => { updateHint(); menu.hidden = true; }, 120));
  input.form?.addEventListener("reset", () => queueMicrotask(() => { updateHint(); menu.hidden = true; }));
}

function bindSegmented(segEl, hiddenInput) {
  const buttons = [...segEl.querySelectorAll("button[data-val]")];
  function setValue(val) {
    const chosen = val === "24h" ? "24h" : "12h";
    hiddenInput.value = chosen;
    for (const btn of buttons) btn.setAttribute("aria-pressed", String(btn.dataset.val === chosen));
  }
  for (const btn of buttons) btn.onclick = () => { dirty = true; setValue(btn.dataset.val); };
  return { setValue };
}

const countryOptions = countries.map(code => {
  const dial = "+" + phone.getCountryCallingCode(code);
  const label = regionLabel(code);
  return { value: code, label, meta: dial, keywords: (label + " " + code + " " + dial).toLowerCase() };
});
const countryCombo = createCombobox({
  container: el("countryCombo"),
  hiddenInput: el("country"),
  inputId: "countryInput",
  placeholder: "Search country or calling code",
  options: countryOptions
});
const timezoneCombo = createCombobox({
  container: el("timezoneCombo"),
  hiddenInput: el("timezone"),
  inputId: "timezoneInput",
  placeholder: "Search city, region, or zone",
  options: timezoneOptions
});
const timeSeg = bindSegmented(el("timeFormatSeg"), el("timeFormat"));
for (const formId of ["child", "person"]) enhanceAddressInput(el(formId)?.elements?.address);

/* Accessible Custom Select Enhancer (keeps native <select> hidden so select:visible == 0) */
const openSelectClosers = new Set();
function closeAllSelects(except) {
  for (const close of [...openSelectClosers]) if (close !== except) close();
}
document.addEventListener("mousedown", e => { if (!e.target.closest?.(".selectPicker")) closeAllSelects(); });
document.addEventListener("keydown", e => {
  if (e.key === "Escape" && openSelectClosers.size) {
    const last = [...openSelectClosers].at(-1);
    e.preventDefault();
    e.stopPropagation();
    last(true);
  }
}, true);

function extractSelectLabel(select) {
  const explicit = select.getAttribute("aria-label");
  if (explicit && explicit.trim()) return explicit.trim();
  const labelEl = (select.id && document.querySelector('label[for="' + CSS.escape(select.id) + '"]')) || select.closest("label");
  if (!labelEl) return "";
  const clone = labelEl.cloneNode(true);
  clone.querySelectorAll("select,.selectPicker,input,button,textarea,.fieldHint,small").forEach(n => n.remove());
  return clone.textContent.trim().replace(/\s+/g, " ");
}

function enhanceSelect(select) {
  if (!select || select.dataset.selectEnhanced || select.closest(".selectPicker")) return;
  select.dataset.selectEnhanced = "1";
  const labelText = extractSelectLabel(select);
  const picker = document.createElement("div");
  picker.className = "combo selectPicker";
  const trigger = document.createElement("button");
  trigger.type = "button";
  trigger.className = "selectTrigger";
  trigger.setAttribute("aria-haspopup", "listbox");
  trigger.setAttribute("aria-expanded", "false");
  if (labelText) trigger.setAttribute("aria-label", labelText);
  const triggerText = document.createElement("span");
  triggerText.className = "selectTriggerText";
  const chevron = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  chevron.setAttribute("class", "selectTriggerChevron");
  chevron.setAttribute("viewBox", "0 0 24 24");
  chevron.setAttribute("fill", "none");
  chevron.setAttribute("stroke", "currentColor");
  chevron.setAttribute("stroke-width", "2");
  const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
  path.setAttribute("d", "m6 9 6 6 6-6");
  chevron.append(path);
  trigger.append(triggerText, chevron);

  const menu = document.createElement("div");
  menu.id = "selmenu_" + Math.random().toString(36).slice(2, 9);
  menu.className = "comboMenu";
  menu.setAttribute("role", "listbox");
  menu.hidden = true;
  trigger.setAttribute("aria-controls", menu.id);

  const parent = select.parentNode;
  if (!parent) return;
  parent.insertBefore(picker, select);
  select.classList.add("nativeSelectHidden");
  select.tabIndex = -1;
  select.setAttribute("aria-hidden", "true");
  picker.append(select, trigger, menu);

  const valueProto = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, "value");
  const indexProto = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, "selectedIndex");

  function syncTrigger() {
    const idx = indexProto.get.call(select);
    const chosen = idx >= 0 ? select.options[idx] : select.options[0];
    triggerText.textContent = chosen ? chosen.text : "";
    trigger.disabled = select.disabled;
  }
  function closeMenu(returnFocus = false) {
    if (menu.hidden) return;
    menu.hidden = true;
    trigger.setAttribute("aria-expanded", "false");
    openSelectClosers.delete(closeMenu);
    if (returnFocus && document.body.contains(trigger)) trigger.focus();
  }
  function chooseOption(opt) {
    if (!opt || opt.disabled) return;
    const prev = valueProto.get.call(select);
    valueProto.set.call(select, opt.value);
    syncTrigger();
    closeMenu(true);
    if (select.closest("#dashboard") && !select.closest("#unlock")) dirty = true;
    if (prev !== opt.value || select.onchange) select.dispatchEvent(new Event("change", { bubbles: true }));
  }
  function renderOptions() {
    menu.replaceChildren();
    const currentVal = valueProto.get.call(select);
    [...select.options].forEach(opt => {
      const row = document.createElement("div");
      const isSelected = opt.value === currentVal;
      row.className = "comboOption" + (isSelected ? " isSelected" : "");
      row.setAttribute("role", "option");
      row.setAttribute("aria-selected", String(isSelected));
      const main = document.createElement("span");
      main.className = "comboOptionMain";
      main.textContent = opt.text;
      row.append(main);
      if (isSelected) {
        const ck = document.createElement("span");
        ck.className = "comboCheck";
        ck.textContent = "✓";
        row.append(ck);
      }
      row.addEventListener("mousedown", e => { e.preventDefault(); e.stopPropagation(); chooseOption(opt); });
      row.addEventListener("click", e => { e.preventDefault(); e.stopPropagation(); });
      menu.append(row);
    });
  }
  function openMenu() {
    if (trigger.disabled) return;
    closeAllSelects(closeMenu);
    renderOptions();
    menu.hidden = false;
    trigger.setAttribute("aria-expanded", "true");
    openSelectClosers.add(closeMenu);
  }
  trigger.addEventListener("click", e => { e.preventDefault(); e.stopPropagation(); if (menu.hidden) openMenu(); else closeMenu(false); });
  Object.defineProperty(select, "value", {
    configurable: true,
    get() { return valueProto.get.call(this); },
    set(v) { valueProto.set.call(this, v); syncTrigger(); if (!menu.hidden) renderOptions(); }
  });
  Object.defineProperty(select, "selectedIndex", {
    configurable: true,
    get() { return indexProto.get.call(this); },
    set(v) { indexProto.set.call(this, v); syncTrigger(); if (!menu.hidden) renderOptions(); }
  });
  select.addEventListener("change", syncTrigger);
  new MutationObserver(() => { syncTrigger(); if (!menu.hidden) renderOptions(); })
    .observe(select, { childList: true, attributes: true, subtree: true });
  syncTrigger();
}
function enhanceAllSelects(root = document) { root.querySelectorAll?.("select").forEach(enhanceSelect); }
new MutationObserver(mutations => {
  for (const m of mutations) {
    for (const node of m.addedNodes) {
      if (node.nodeType !== Node.ELEMENT_NODE || node.closest?.(".selectPicker")) continue;
      if (node.tagName === "SELECT") enhanceSelect(node);
      else node.querySelectorAll?.("select").forEach(enhanceSelect);
    }
  }
}).observe(document.body, { childList: true, subtree: true });

/* State & Helpers */
let activePair = null, pairTimerId = null;
function clearPairTimer() { if (pairTimerId) { clearInterval(pairTimerId); pairTimerId = null; } }
let homeCountry;
let state, busy = false, generation = 0, polling = false, dirty = false;
let selectedChild = lockedChildParam || null;
let policyEditorActive = false;
let addChildOpen = false;
let phoneHealthChild = null;
let phoneHealthReturnToDetail = false;
let homePreviewChild = null;
let homePreviewPolicyId = null;

const PROFILE_META = {
  "Young Kids": { age: "Ages 6–9", desc: "Bedtime 7:30 PM · Safe starter apps · Web filter on" },
  "Older Kids": { age: "Ages 10–12", desc: "Bedtime 8:30 PM · Everyday, School Hours & Bedtime" },
  "Teens": { age: "Ages 13–17", desc: "Bedtime 10:00 PM · Flexible weekly schedules & requests" }
};
function syncProfileCards() {
  const current = el("profiles").value;
  for (const btn of el("profileCards").querySelectorAll(".profileCard")) {
    const active = btn.dataset.profile === current;
    btn.classList.toggle("isSelected", active);
    btn.setAttribute("aria-pressed", String(active));
  }
}
function renderProfileCards(profiles) {
  const box = el("profileCards");
  if (!box) return;
  box.replaceChildren();
  for (const name of profiles) {
    const meta = PROFILE_META[name] || { age: "Preset", desc: "Age-appropriate starting defaults" };
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "profileCard";
    btn.dataset.profile = name;
    btn.setAttribute("aria-pressed", "false");
    const head = append(btn, "span", "");
    head.className = "profileCardHead";
    append(head, "span", name).className = "profileCardTitle";
    append(head, "span", meta.age).className = "profileCardAge";
    append(btn, "span", meta.desc).className = "profileCardDesc";
    btn.onclick = () => {
      el("profiles").value = name;
      el("profiles").dispatchEvent(new Event("change", { bubbles: true }));
      syncProfileCards();
    };
    box.append(btn);
  }
  syncProfileCards();
}
el("profiles").addEventListener("change", syncProfileCards);
el("child").addEventListener("reset", () => queueMicrotask(syncProfileCards));

el("openAddChild").onclick = () => {
  addChildOpen = true;
  if (selectedChild && !lockedChildParam) selectedChild = null;
  if (state) render(state);
  el("child")?.elements?.name?.focus();
};
el("cancelAddChild").onclick = () => {
  addChildOpen = false;
  if (state) render(state);
};

function syncInviteRole() {
  const form = el("invite");
  if (!form) return;
  const isViewer = form.elements.role.value === "viewer";
  const fields = el("inviteContactFields");
  const note = el("inviteViewerNote");
  if (fields) {
    fields.hidden = isViewer;
    fields.querySelectorAll("input").forEach(inp => {
      inp.disabled = isViewer;
      if (isViewer && inp.type === "tel") inp.setCustomValidity("");
    });
  }
  if (note) note.hidden = !isViewer;
}
function inviteFields(form) {
  const role = form.elements.role.value;
  const nameInput = form.elements.name;
  const raw = nameInput.value.trim();
  if (!raw) return null;
  const base = { role };
  if (raw.includes("@")) {
    base.email = raw.toLowerCase();
  } else if (!/^[a-z0-9][a-z0-9._-]{2,39}$/i.test(raw)) {
    const parsed = phone.parsePhoneNumberFromString(raw, { defaultCountry: homeCountry, extract: false });
    if (!parsed?.isPossible()) {
      nameInput.setCustomValidity("Enter an email address, valid phone number, or 3+ character username.");
      nameInput.reportValidity();
      nameInput.setCustomValidity("");
      return null;
    }
    base.number = parsed.number;
  } else {
    nameInput.value = raw.toLowerCase();
    base.name = nameInput.value;
  }
  if (role === "viewer") return base;
  const fields = contactFields(form);
  if (!fields) return null;
  if (fields.fullName) base.fullName = fields.fullName.trim().replace(/\s+/g, " ");
  if (fields.number) {
    base.number = fields.number;
    if (fields.suggestedCountry) base.suggestedCountry = fields.suggestedCountry;
  }
  return base;
}

function countrySuggestion(contacts) {
  const votes = [...new Set((contacts || []).map(c => c.number))].map(n => phone.parsePhoneNumberFromString(n)?.country).filter(Boolean);
  const counts = new Map();
  for (const code of votes) counts.set(code, (counts.get(code) || 0) + 1);
  return [...counts].find(([, n]) => n > votes.length / 2)?.[0];
}
function numberPreview(input) {
  const raw = input.value.trim().replace(/^00[ .-]*(?=[1-9])/, "+");
  const parsed = /^\+?[\d ().-]+$/.test(raw)
    ? phone.parsePhoneNumberFromString(raw, { defaultCountry: homeCountry, extract: false }) : null;
  const valid = parsed?.isPossible() && /^\+[1-9]\d{7,14}$/.test(parsed.number);
  const suggested = !state?.contactCountry && (homeCountry || (valid && !state?.contacts?.length && parsed.country));
  const hint = el(input.form.id + "NumberHint");
  const error = raw && !valid ? (homeCountry ? "Check the area code and number." : "Include + and the country code or set Home country in Settings.") : "";
  input.setCustomValidity(error);
  const preview = valid ? ((homeCountry && parsed.country === homeCountry) ? parsed.formatNational() : parsed.formatInternational()) : "";
  if (hint) {
    hint.textContent = error || [
      preview ? "Will save as " + preview : "",
      suggested ? "Will set home country to " + regionLabel(suggested) :
        homeCountry ? "Home · " + regionLabel(homeCountry) : "Include + and the country code"
    ].filter(Boolean).join(" · ");
    hint.classList.toggle("isError", !!error);
  }
  return valid ? { number: parsed.number, ...(suggested ? { suggestedCountry: suggested } : {}) } : { number: "" };
}
function contactFields(form) {
  const input = form.elements.number;
  const fields = numberPreview(input);
  if (!input.reportValidity()) return null;
  const data = { ...Object.fromEntries(new FormData(form)), ...fields };
  if ("name" in data && typeof data.name === "string") data.name = data.name.trim().replace(/\s+/g, " ");
  if ("address" in data && typeof data.address === "string") data.address = normalizeAddress(data.address);
  return data;
}
for (const form of ["child", "person", "setupParent", "invite"].map(el).filter(Boolean)) {
  const input = form.elements.number;
  const hint = document.createElement("span");
  hint.id = form.id + "NumberHint";
  hint.className = "fieldHint";
  input.closest("label").append(hint);
  input.setAttribute("aria-describedby", hint.id);
  input.oninput = () => numberPreview(input);
  form.addEventListener("reset", () => queueMicrotask(() => {
    numberPreview(input);
    if (form.id === "invite") syncInviteRole();
  }));
}
el("invite").elements.role.addEventListener("change", syncInviteRole);
el("invite").elements.name.addEventListener("blur", () => {
  el("invite").elements.name.value = el("invite").elements.name.value.trim();
});
syncInviteRole();

el("localeForm").onsubmit = async e => {
  e.preventDefault();
  const payload = {
    timezone: el("timezone").value.trim() || browserZone,
    timeFormat: el("timeFormat").value
  };
  if (el("country").value) payload.country = el("country").value;
  if (await send("preferences", payload)) el("localeSettings").open = false;
};

function renderLocaleSettings(s) {
  const next = s.contactCountry || countrySuggestion(s.contacts);
  if (homeCountry && homeCountry !== next) {
    for (const id of ["child", "person", "setupParent", "invite"]) {
      const input = el(id)?.elements?.number;
      if (input && input.value && !input.value.trim().startsWith("+")) input.value = numberPreview(input).number;
    }
  }
  homeCountry = next;
  el("localeSettings").hidden = !s.available || s.role === "viewer";
  countryCombo.setValue(homeCountry || "US");
  const tz = s.timezone || browserZone;
  timezoneCombo.setValue(tz);
  timeSeg.setValue(s.timeFormat || "12h");
  const countryDisplay = homeCountry ? regions.of(homeCountry) : "United States";
  const tzShort = (tz.includes("/") ? tz.split("/").pop().replace(/_/g, " ") : tz) || "Local time";
  const fmtText = s.timeFormat === "24h" ? "24-hour" : "12-hour";
  el("localeSummary").textContent = [countryDisplay, tzShort, fmtText].join(" · ");
  for (const id of ["child", "setupParent", "invite"]) if (el(id)) numberPreview(el(id).elements.number);
}
function renderAddressSuggestions(s) {
  const addresses = new Set();
  for (const c of Object.values(s.familyCards || {})) if (c.address) addresses.add(c.address);
  for (const c of s.contacts || []) if (c.address) addresses.add(c.address);
  addressOptions = [...addresses].sort();
}

/* Friendly Device Names (zero raw hex IDs!) */
function buildDeviceLabels(s) {
  const out = new Map();
  const unnamedCounts = new Map();
  for (const [id, row] of Object.entries(s?.phones || {}).sort((a, b) => a[0].localeCompare(b[0]))) {
    const child = row.child || "Child";
    const model = (row.model || "").trim();
    if (model) {
      out.set(id, model.toLowerCase().startsWith(child.toLowerCase()) ? model : child + "’s " + model);
    } else {
      const n = (unnamedCounts.get(child) || 0) + 1;
      unnamedCounts.set(child, n);
      out.set(id, n === 1 ? child + "’s Android Phone" : child + "’s Android Phone #" + n);
    }
  }
  return out;
}
function friendlyPhoneName(s, deviceId, fallbackChild) {
  const labels = buildDeviceLabels(s);
  if (labels.has(deviceId)) return labels.get(deviceId);
  return fallbackChild ? fallbackChild + "’s Phone" : "Paired Phone";
}

function childProtectionState(s, child) {
  const phones = Object.entries(s.phones || {}).filter(([, d]) => d.child === child);
  if (!phones.length) return { label: "Connect Phone", cls: "mutedPill", kind: "unpaired" };
  if (phones.some(([, d]) => !d.confirmed)) return { label: "Confirm Code", cls: "warn", kind: "confirm" };
  if (phones.some(([, d]) => d.status === "Parent mode")) return { label: "Parent Mode", cls: "warn", kind: "parent" };
  const fullyLocked = phones.some(([, d]) =>
    typeof d.status === "string" &&
    (d.status.toLowerCase().includes("locked kiosk") || d.status.toLowerCase().includes("child lock") || d.status.toLowerCase().includes("screen time protected")) &&
    (!s.rules[child]?.dns || d.network === "matched")
  );
  if (fullyLocked) return { label: "Child Lock On", cls: "ok", kind: "protected" };
  return { label: "Setup Needed", cls: "warn", kind: "setup" };
}

/* Polling & Navigation */
const money = n => "$" + (n / 100).toFixed(2);
const date = n => new Date(n * 1000).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
const dateTime = n => new Date(n * 1000).toLocaleString(undefined, {
  month: "short", day: "numeric", hour: "numeric", minute: "2-digit",
  hour12: state?.timeFormat !== "24h"
});

document.addEventListener("input", e => {
  if (e.target.closest("#dashboard") && !e.target.closest("#unlock")) dirty = true;
});

async function refreshIfChanged() {
  if (!state?.user || document.hidden || busy || polling) return;
  const current = generation;
  polling = true;
  try {
    const response = await fetch("api", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ op: "read" }),
      signal: AbortSignal.timeout(6000)
    });
    if (!response.ok) throw Error();
    const next = await response.json();
    if (current !== generation) return;
    if (next.user !== state.user || next.role !== state.role) {
      el("dashboard").hidden = true;
      el("confirm").close();
      location.reload();
      return;
    }
    const pairings = s => JSON.stringify(Object.entries(s.phones).map(([id, d]) => [
      id, d.child, d.confirmed, d.status, d.network, d.model, d.last, d.pendingActions, d.pinKind, d.inParentMode, d.managedKiosk
    ]));
    const changed = pairings(next) !== pairings(state) ||
      ["familyCards", "revision", "available", "members", "suggestions", "unlocks", "unlockApprovals",
        "scheduleRequests", "pendingRequests", "weeklyPolicies", "auditLog", "plan", "linkStatus", "latestLocations", "schoolZones", "schoolAlerts", "iconPackages", "iconDigests"]
        .some(field => JSON.stringify(next[field]) !== JSON.stringify(state[field]));
    el("activity").textContent = "";
    const checkedIn = activePair && Object.entries(next.phones).some(([id, d]) =>
      !state.phones[id] && !d.confirmed && d.child === activePair.child);
    if (checkedIn) {
      activePair = null;
      clearPairTimer();
      state = next;
      render(state);
      return;
    }
    refreshLivePhoneHealth(next);
    if (!changed) return;
    const awaitingScan = !!activePair && Date.now() < activePair.expiresAt * 1000;
    const modalBlocking = el("unlock").open || el("network").open || el("deviceActionDialog").open ||
      (el("copySettingsDialog") && el("copySettingsDialog").open) ||
      policyEditorActive || !el("policyEditorPage").hidden ||
      el("editor").open || el("confirm").open || !el("notice").hidden || el("linkCode").textContent || awaitingScan ||
      (!el("phoneHealthPage").hidden && el("phoneHealthPage").querySelector("input:focus"));
    if (dirty || modalBlocking) {
      return;
    }
    state = next;
    render(state);
  } catch {
    if (current === generation) {
      refreshLivePhoneHealth(null);
      el("activity").textContent = "Connection unavailable. Phone status cannot be verified.";
    }
  } finally { polling = false; }
}
setInterval(refreshIfChanged, 5000);
document.addEventListener("visibilitychange", refreshIfChanged);
window.addEventListener("pageshow", refreshIfChanged);

let currentTab = ["settings", "requests", "map"].includes(initialTabParam) ? initialTabParam : "family";
function tab(name) {
  currentTab = name;
  for (const button of document.querySelectorAll("[data-tab]")) {
    const selected = button.dataset.tab === name;
    el(button.dataset.tab).hidden = !selected;
    button.setAttribute("aria-current", String(selected));
  }
  if (name === "map") {
    window.FamilyMap?.onTabShown();
  }
}
for (const button of document.querySelectorAll("[data-tab]")) {
  button.onclick = () => {
    if (policyEditorActive) {
      policyEditorActive = false;
      dirty = false;
      if (el("policyEditorPage")) el("policyEditorPage").hidden = true;
    }
    if (phoneHealthChild) {
      phoneHealthChild = null;
      phoneHealthReturnToDetail = false;
      if (el("phoneHealthPage")) el("phoneHealthPage").hidden = true;
    }
    if (button.dataset.tab === "family" && selectedChild && !lockedChildParam) {
      selectedChild = null;
      if (state) render(state);
    } else if (state && button.dataset.tab === "family") {
      render(state);
    }
    tab(button.dataset.tab);
  };
}

/* Weekly Policies & 1-Screen Policy Editor (Screens 2 & 3) */
const WP_COLOR_HEX = { teal: "#004541", amber: "#d97706", blue: "#2563eb", purple: "#7c3aed", slate: "#475569" };
const WP_DAY_LABELS = ["S", "M", "T", "W", "T", "F", "S"];
const WP_DAY_ORDER = [1, 2, 3, 4, 5, 6, 0]; // Mon..Sun
const WP_DAY_NAMES = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

function wpFormatDays(days) {
  if (!days || !days.length) return "No days";
  const sorted = [...days].sort((a, b) => a - b).join(",");
  if (sorted === "1,2,3,4,5") return "Mon–Fri";
  if (sorted === "0,6") return "Sat–Sun";
  if (sorted === "0,1,2,3,4") return "Sun–Thu";
  if (sorted === "5,6") return "Fri–Sat";
  if (sorted === "0,1,2,3,4,5,6") return "Every day";
  return days.map(d => WP_DAY_NAMES[d]).join(", ");
}

function wpActiveAt(policies, day, hhmm) {
  const prevDay = (day + 6) % 7;
  const fallback = policies.find(p => p.isDefault) || policies[0];
  for (const pol of policies) {
    if (pol.isDefault) continue;
    for (const win of (pol.windows || [])) {
      const s = win.start || "00:00", e = win.end || "00:00";
      const days = win.days || [];
      const hasToday = days.includes(day);
      const hasPrev = days.includes(prevDay);
      const hit = s < e ? (hasToday && hhmm >= s && hhmm < e) : ((hasToday && hhmm >= s) || (hasPrev && hhmm < e));
      if (hit) return pol;
    }
  }
  return fallback;
}

function childRoutineSummary(s, child) {
  const policies = s.weeklyPolicies?.[child] || [];
  const now = new Date();
  const hhmm = String(now.getHours()).padStart(2, "0") + ":" + String(now.getMinutes()).padStart(2, "0");
  const active = policies.length ? wpActiveAt(policies, now.getDay(), hhmm) : null;
  const bedtimePol = policies.find(p => p.id === "bedtime" || /bedtime|sleep/i.test(p.name || ""));
  const bedStart = bedtimePol?.windows?.[0]?.start || s.rules[child]?.end || "20:30";
  return {
    activeName: active?.name || "Everyday",
    bedtimeFormatted: formatClock(bedStart)
  };
}

function resolvedChildApps(s, child, pol) {
  const pkgs = pol
    ? (pol.apps || [])
    : Object.entries(s.rules[child]?.apps || {}).filter(([, m]) => m === "allow").map(([p]) => p);
  return resolveVisiblePolicyApps(s, child, pkgs);
}

function closePolicyEditor() {
  policyEditorActive = false;
  dirty = false;
  if (el("policyEditorPage")) el("policyEditorPage").hidden = true;
  if (state) render(state);
}

function openPolicyEditor(s, child, existingPol) {
  const pageView = el("policyEditorPage");
  if (!pageView) return;
  selectedChild = child;
  policyEditorActive = true;
  const list = (s.weeklyPolicies?.[child] || []).map(p => ({
    ...p,
    apps: [...(p.apps || [])],
    windows: (p.windows || []).map(w => ({ ...w, days: [...(w.days || [])] }))
  }));
  const isNew = !existingPol;
  const draft = existingPol
    ? { ...existingPol, apps: [...(existingPol.apps || [])], windows: (existingPol.windows || []).map(w => ({ ...w, days: [...(w.days || [])] })) }
    : {
      id: "pol-" + Date.now().toString(36).slice(-6),
      name: "",
      color: "amber",
      isDefault: false,
      apps: ["com.samsung.android.dialer", "com.google.android.dialer", "com.sec.android.app.clockpackage", "com.google.android.deskclock"],
      windows: [{ days: [1, 2, 3, 4, 5], start: "15:00", end: "17:00" }]
    };
  el("policyEditorTitle").textContent = isNew ? "Add Schedule" : "Edit Schedule";
  el("wpName").value = draft.name || "";
  el("wpError").textContent = "";
  el("wpAppsHint").textContent = "Tap apps " + child + " can use during " + (draft.name || "this schedule") + ".";
  el("wpName").oninput = () => {
    el("wpAppsHint").textContent = "Tap apps " + child + " can use during " + (el("wpName").value.trim() || "this schedule") + ".";
  };

  const selectedColor = { val: draft.color || "teal" };
  const colorsHost = el("wpColors");
  colorsHost.replaceChildren();
  for (const c of ["teal", "amber", "blue", "purple", "slate"]) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "wpColorDot" + (c === selectedColor.val ? " isSelected" : "");
    btn.style.background = WP_COLOR_HEX[c];
    btn.setAttribute("aria-label", c);
    btn.textContent = c === selectedColor.val ? "✓" : "";
    btn.onclick = () => {
      selectedColor.val = c;
      colorsHost.querySelectorAll(".wpColorDot").forEach(b => {
        const active = b === btn;
        b.classList.toggle("isSelected", active);
        b.textContent = active ? "✓" : "";
      });
    };
    colorsHost.append(btn);
  }

  const { items: editorApps, selected: appSet } = buildPolicyEditorApps(s, child, draft.apps || []);
  const searchInput = el("wpAppSearch");
  const grid = el("wpAppsGrid");
  grid.replaceChildren();

  let countBadge = el("wpSelectedCountBadge");
  if (!countBadge && el("wpAppsHint")?.parentElement) {
    const titleLabel = el("wpAppsHint").parentElement.querySelector("label");
    if (titleLabel) {
      titleLabel.classList.add("wpAppsTitleRow");
      countBadge = document.createElement("span");
      countBadge.id = "wpSelectedCountBadge";
      countBadge.className = "pill ok wpSelectedCountPill";
      titleLabel.append(countBadge);
    }
  }
  const updateSelectedCount = () => {
    if (!countBadge) return;
    const activeCount = editorApps.filter(item => item.pkgs.some(p => appSet.has(p))).length;
    countBadge.textContent = activeCount + " allowed";
  };

  for (const item of editorApps) {
    const isAllowed = item.pkgs.some(p => appSet.has(p));
    const tile = document.createElement("button");
    tile.type = "button";
    tile.className = "wpAppTile" + (isAllowed ? " isOn" : "");
    tile.dataset.appTitle = (item.label + " " + item.pkg).toLowerCase();
    tile.append(createAppIconNode(item.pkg, item.label, s, "wpAppTileGlyph fpAppIcon"));
    append(tile, "span", item.label).className = "wpAppTileLabel";
    tile.onclick = () => {
      const nextOn = !item.pkgs.some(p => appSet.has(p));
      for (const p of item.pkgs) {
        if (nextOn) appSet.add(p); else appSet.delete(p);
      }
      tile.classList.toggle("isOn", nextOn);
      updateSelectedCount();
    };
    grid.append(tile);
  }
  updateSelectedCount();
  if (searchInput) {
    searchInput.value = "";
    searchInput.hidden = editorApps.length <= 6;
    searchInput.oninput = () => {
      const q = searchInput.value.trim().toLowerCase();
      for (const tile of grid.querySelectorAll(".wpAppTile")) {
        tile.hidden = Boolean(q && !(tile.dataset.appTitle || "").includes(q));
      }
    };
  }

  const schedSec = el("wpScheduleSection");
  const defNote = el("wpDefaultNote");
  schedSec.hidden = !!draft.isDefault;
  defNote.hidden = !draft.isDefault;
  const daySet = new Set(draft.windows?.[0]?.days || [1, 2, 3, 4, 5]);
  const daysHost = el("wpDaysRow");
  daysHost.replaceChildren();
  for (const d of WP_DAY_ORDER) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "wpDayBtn" + (daySet.has(d) ? " isOn" : "");
    btn.textContent = WP_DAY_LABELS[d];
    btn.onclick = () => {
      if (daySet.has(d)) daySet.delete(d); else daySet.add(d);
      btn.classList.toggle("isOn", daySet.has(d));
    };
    daysHost.append(btn);
  }
  el("wpStart").value = draft.windows?.[0]?.start || "08:00";
  el("wpEnd").value = draft.windows?.[0]?.end || "15:00";
  const updateScheduleHint = () => {
    el("wpScheduleHint").textContent = "Automatically switches back to Everyday at " + formatClock(el("wpEnd").value) + ".";
  };
  el("wpEnd").oninput = updateScheduleHint;
  updateScheduleHint();

  const otherKids = Object.keys(s.children || {}).filter(k => k !== child);
  const alsoSet = new Set();
  const alsoWrap = el("wpAlsoApplyWrap");
  const alsoHost = el("wpAlsoApplyList");
  if (alsoWrap && alsoHost) {
    alsoWrap.hidden = otherKids.length === 0;
    alsoHost.replaceChildren();
    for (const sib of otherKids) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "siblingPickPill";
      btn.textContent = sib;
      btn.onclick = () => {
        if (alsoSet.has(sib)) alsoSet.delete(sib); else alsoSet.add(sib);
        btn.classList.toggle("isOn", alsoSet.has(sib));
      };
      alsoHost.append(btn);
    }
  }

  const schoolSec = el("wpSchoolZoneSection");
  const schoolEnabledEl = el("wpSchoolEnabled");
  const schoolFieldsEl = el("wpSchoolFields");
  const schoolLabelEl = el("wpSchoolLabel");
  const schoolLatEl = el("wpSchoolLat");
  const schoolLonEl = el("wpSchoolLon");
  const schoolRadiusEl = el("wpSchoolRadius");
  const schoolGraceEl = el("wpSchoolGrace");
  const schoolHintEl = el("wpSchoolLocHint");
  const existingZone = s.schoolZones?.[child] || null;
  const syncSchoolSecVisibility = () => {
    if (!schoolSec) return;
    const show = !draft.isDefault && (draft.id === "school" || /school/i.test(el("wpName").value || ""));
    schoolSec.hidden = !show;
  };
  if (schoolSec && schoolEnabledEl && schoolFieldsEl) {
    schoolEnabledEl.checked = Boolean(existingZone?.enabled);
    schoolLabelEl.value = existingZone?.label || "";
    schoolLatEl.value = (existingZone && (existingZone.lat || existingZone.lon)) ? String(existingZone.lat) : "";
    schoolLonEl.value = (existingZone && (existingZone.lat || existingZone.lon)) ? String(existingZone.lon) : "";
    schoolRadiusEl.value = String(existingZone?.radiusMeters ?? 250);
    schoolGraceEl.value = String(existingZone?.graceMinutes ?? 10);
    if (schoolHintEl) schoolHintEl.textContent = "";
    const syncFieldsVis = () => {
      schoolFieldsEl.hidden = !(schoolEnabledEl.checked || Boolean(existingZone));
    };
    schoolEnabledEl.onchange = syncFieldsVis;
    syncFieldsVis();
    syncSchoolSecVisibility();
    el("wpSchoolUseCurrentBtn").onclick = () => {
      const latest = s.latestLocations?.[child];
      if (latest && Number.isFinite(latest.lat) && Number.isFinite(latest.lon)) {
        schoolLatEl.value = latest.lat.toFixed(6);
        schoolLonEl.value = latest.lon.toFixed(6);
        if (schoolHintEl) schoolHintEl.textContent = "Set from " + child + "’s latest GPS fix (±" + (latest.acc || 0) + " m).";
      } else if (schoolHintEl) {
        schoolHintEl.textContent = "No GPS fix yet for " + child + ". Enter coordinates or tap Locate Now on the Map tab.";
      }
    };
  }
  el("wpName").oninput = () => {
    el("wpAppsHint").textContent = "Tap apps " + child + " can use during " + (el("wpName").value.trim() || "this schedule") + ".";
    syncSchoolSecVisibility();
  };

  const delBtn = el("wpDeleteBtn");
  delBtn.hidden = isNew || !!draft.isDefault;
  delBtn.onclick = async () => {
    const next = list.filter(p => p.id !== draft.id);
    const extra = alsoSet.size ? { alsoApplyTo: [...alsoSet], deletedPolicyName: draft.name } : {};
    if (await send("saveWeeklyPolicies", { child, policies: next, ...extra })) closePolicyEditor();
  };
  el("wpCancelBtn").onclick = () => closePolicyEditor();
  el("policyEditorForm").onsubmit = async e => {
    e.preventDefault();
    const name = el("wpName").value.trim();
    if (!name) { el("wpError").textContent = "Enter a schedule name."; return; }
    const nextPol = {
      id: draft.id,
      name,
      color: selectedColor.val,
      isDefault: !!draft.isDefault,
      apps: [...appSet].slice(0, 80),
      windows: draft.isDefault ? [] : [{ days: [...daySet].sort((a, b) => a - b), start: el("wpStart").value, end: el("wpEnd").value }]
    };
    if (!nextPol.isDefault) {
      if (!nextPol.windows[0].days.length) { el("wpError").textContent = "Pick at least one day."; return; }
      if (nextPol.windows[0].start === nextPol.windows[0].end) { el("wpError").textContent = "Start and end times must differ."; return; }
    }
    let schoolZonePayload = null;
    if (schoolSec && !schoolSec.hidden && (schoolEnabledEl.checked || Boolean(existingZone))) {
      const rVal = parseInt(schoolRadiusEl.value, 10);
      const gVal = parseInt(schoolGraceEl.value, 10);
      const latVal = parseFloat(schoolLatEl.value);
      const lonVal = parseFloat(schoolLonEl.value);
      if (!Number.isInteger(rVal) || rVal < 100 || rVal > 2000) {
        el("wpError").textContent = "Distance from school must be between 100 and 2000 meters.";
        return;
      }
      if (!Number.isInteger(gVal) || gVal < 0 || gVal > 60) {
        el("wpError").textContent = "Wait before alerting must be between 0 and 60 minutes.";
        return;
      }
      if (schoolEnabledEl.checked) {
        if (!Number.isFinite(latVal) || !Number.isFinite(lonVal) || latVal < -90 || latVal > 90 || lonVal < -180 || lonVal > 180 || (Math.abs(latVal) < 1e-5 && Math.abs(lonVal) < 1e-5)) {
          el("wpError").textContent = "Enter a valid school latitude and longitude (or use current GPS location).";
          return;
        }
      }
      schoolZonePayload = {
        child,
        enabled: Boolean(schoolEnabledEl.checked),
        label: (schoolLabelEl.value || "").trim().slice(0, 64) || "School",
        lat: Number.isFinite(latVal) ? latVal : (existingZone?.lat ?? 0),
        lon: Number.isFinite(lonVal) ? lonVal : (existingZone?.lon ?? 0),
        radiusMeters: rVal,
        graceMinutes: gVal
      };
    }
    const next = isNew ? [...list, nextPol] : list.map(p => p.id === draft.id ? nextPol : p);
    const extra = alsoSet.size ? { alsoApplyTo: [...alsoSet], editedPolicyId: nextPol.id } : {};
    if (await send("saveWeeklyPolicies", { child, policies: next, ...extra })) {
      if (schoolZonePayload) {
        await send("setSchoolZone", schoolZonePayload);
      }
      closePolicyEditor();
    }
  };

  el("kidsOverview").hidden = true;
  el("childDetail").hidden = true;
  pageView.hidden = false;
  window.scrollTo({ top: 0, behavior: "instant" });
}

function renderWeeklyPolicies(host, s, child, edit) {
  const policies = s.weeklyPolicies?.[child] || [];
  if (!policies.length) return;
  const wrap = append(host, "div", "");
  wrap.className = "weeklyPolicyWrap";
  const head = append(wrap, "div", "");
  head.className = "weeklyPolicyHead";
  append(head, "h2", "Schedules & Apps");

  const pills = append(wrap, "div", "");
  pills.className = "weeklyPolicyPills";
  for (const pol of policies) {
    const appCount = resolvedChildApps(s, child, pol).length;
    const pill = append(pills, "span", pol.name + (pol.isDefault ? " (Default)" : "") + " · " + appCount + " apps");
    pill.className = "wpPill wp-" + (pol.color || "teal");
  }

  const gWrap = append(wrap, "div", "");
  gWrap.className = "weeklyGridWrap";
  const grid = append(gWrap, "div", "");
  grid.className = "weeklyGrid";
  append(grid, "div", "");
  for (const d of WP_DAY_ORDER) append(grid, "div", WP_DAY_NAMES[d]).className = "wgDayHead";
  const is24 = s.timeFormat === "24h";
  for (let h = 7; h <= 22; h++) {
    const hhmm = String(h).padStart(2, "0") + ":00";
    const probe = String(h).padStart(2, "0") + ":30";
    const lbl = (h === 7 || h === 9 || h === 12 || h === 15 || h === 18 || h === 21)
      ? (is24 ? hhmm : ((h % 12 || 12) + (h < 12 ? " AM" : " PM"))) : "";
    append(grid, "div", lbl).className = "wgHourLbl";
    for (const d of WP_DAY_ORDER) {
      const activePol = wpActiveAt(policies, d, probe);
      const cell = document.createElement("div");
      cell.className = "wgCell wp-" + (activePol?.color || "teal");
      cell.title = WP_DAY_NAMES[d] + " " + formatClock(hhmm) + " · " + (activePol?.name || "Everyday");
      if (edit && activePol) cell.onclick = () => openPolicyEditor(s, child, activePol);
      grid.append(cell);
    }
  }

  const cards = append(wrap, "div", "");
  cards.className = "weeklyPolicyCards";
  for (const pol of policies) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "wpCard";
    const left = append(btn, "div", "");
    left.className = "wpCardLeft";
    const title = append(left, "span", "");
    title.className = "wpCardTitle";
    const dot = append(title, "span", "");
    dot.className = "wpCardDot";
    dot.style.background = WP_COLOR_HEX[pol.color || "teal"];
    append(title, "span", pol.name);
    const polApps = resolvedChildApps(s, child, pol);
    const appCount = polApps.length;
    const meta = pol.isDefault
      ? "(Default · " + appCount + " apps)"
      : "(" + (pol.windows || []).map(w => wpFormatDays(w.days) + " " + formatClock(w.start) + "–" + formatClock(w.end)).join(", ") + " · " + appCount + " apps)";
    append(left, "span", meta).className = "wpCardMeta";
    const right = append(btn, "span", "");
    right.className = "wpCardRight";
    if (polApps.length) {
      const strip = append(right, "span", "");
      strip.className = "wpCardIcons";
      for (const app of polApps.slice(0, 5)) {
        strip.append(createAppIconNode(app.pkg, app.label, s, "wpCardMiniIcon fpAppIcon"));
      }
      if (polApps.length > 5) {
        append(strip, "span", "+" + (polApps.length - 5)).className = "wpCardMoreCount";
      }
    }
    append(right, "span", "›").className = "rowChevron";
    if (edit) btn.onclick = () => openPolicyEditor(s, child, pol);
    cards.append(btn);
  }
}

/* Home Screen Twin Preview Modal */
function openHomePreview(s, child) {
  homePreviewChild = child;
  const policies = s.weeklyPolicies?.[child] || [];
  const now = new Date();
  const hhmm = String(now.getHours()).padStart(2, "0") + ":" + String(now.getMinutes()).padStart(2, "0");
  homePreviewPolicyId = (policies.length ? wpActiveAt(policies, now.getDay(), hhmm)?.id : null) || policies[0]?.id || null;
  drawHomePreview(s);
  el("homePreviewDialog").showModal();
}
el("closeHomePreview").onclick = () => { el("homePreviewDialog").close(); homePreviewChild = null; };

function drawHomePreview(s) {
  if (!homePreviewChild || !s.children?.[homePreviewChild]) return;
  const child = homePreviewChild;
  el("homePreviewTitle").textContent = child + "’s Home Screen";
  const body = el("homePreviewBody");
  body.replaceChildren();
  const policies = s.weeklyPolicies?.[child] || [];
  const chosenPol = policies.find(p => p.id === homePreviewPolicyId) || policies[0];
  if (policies.length > 1) {
    const switcher = append(body, "div", "");
    switcher.className = "weeklyPolicyPills";
    for (const pol of policies) {
      const btn = control(switcher, pol.name, () => {
        homePreviewPolicyId = pol.id;
        drawHomePreview(s);
      }, "smallBtn " + (pol.id === chosenPol?.id ? "pillBtn" : "quiet pillBtn"));
      btn.setAttribute("aria-pressed", String(pol.id === chosenPol?.id));
    }
  }
  const apps = resolvedChildApps(s, child, chosenPol);
  const isQ = (s.rules[child]?.playStoreMode || "quarantine") === "quarantine";
  const shownApps = [...apps];
  if (isQ && (!chosenPol || chosenPol.isDefault) && !shownApps.some(a => a.pkg === "com.android.vending")) {
    shownApps.push({ pkg: "com.android.vending", label: "Google Play" });
  }
  const twin = append(body, "div", "");
  twin.className = "phoneTwin";
  const head = append(twin, "div", "");
  head.className = "phoneTwinHead";
  append(head, "span", "FAMILY PHONE · " + child.toUpperCase()).className = "phoneTwinPill";
  append(head, "span", chosenPol ? chosenPol.name : "Everyday").className = "pill actionPill";
  const nowObj = new Date();
  const nowClock = nowObj.toLocaleTimeString([], { hour: "numeric", minute: "2-digit", hour12: s.timeFormat !== "24h" });
  const nowDay = nowObj.toLocaleDateString([], { weekday: "long", month: "short", day: "numeric" });
  append(twin, "div", nowClock).className = "phoneTwinClock";
  append(twin, "div", nowDay).className = "phoneTwinDate";
  append(twin, "div", "Approved Apps · " + shownApps.length).className = "phoneTwinLabel";
  const grid = append(twin, "div", "");
  grid.className = "phoneTwinGrid";
  for (const app of shownApps) {
    const tile = append(grid, "div", "");
    tile.className = "phoneTwinTile";
    tile.append(createAppIconNode(app.pkg, app.label, s, "phoneTwinGlyph fpAppIcon"));
    append(tile, "span", app.label).className = "phoneTwinAppLabel";
  }
  if (s.available && s.role !== "viewer" && chosenPol) {
    const foot = append(body, "div", "");
    foot.className = "btnRow";
    foot.style.justifyContent = "flex-end";
    control(foot, "Edit Schedule", () => {
      el("homePreviewDialog").close();
      homePreviewChild = null;
      openPolicyEditor(s, child, chosenPol);
    }, "pillBtn smallBtn");
  }
}

/* Unified Full-Page Phone Health & Remote Device Controls */
function openDeviceActionModal({ title, desc, submitLabel, pinMode = false, initialPinKind = "pin", onSubmit }) {
  const dlg = el("deviceActionDialog");
  const form = el("deviceActionForm");
  const pinBox = el("devicePinFields");
  el("deviceActionTitle").textContent = title;
  el("deviceActionDesc").textContent = desc;
  el("submitDeviceAction").textContent = submitLabel || "Confirm";
  el("deviceActionError").textContent = "";
  el("deviceActionPhrase").value = "";
  pinBox.hidden = !pinMode;
  let usePw = initialPinKind === "password";

  function syncPinLabels() {
    for (const b of el("devicePinKindSeg").querySelectorAll("button")) {
      b.setAttribute("aria-pressed", String((b.dataset.pinKind === "password") === usePw));
    }
    el("deviceNewSecretLabel").textContent = usePw ? "New password (4–64 chars, include a letter)" : "New PIN (4–16 digits)";
    el("deviceConfirmSecretLabel").textContent = usePw ? "Confirm password" : "Confirm PIN";
    el("deviceNewSecret").inputMode = usePw ? "text" : "numeric";
    el("deviceConfirmSecret").inputMode = usePw ? "text" : "numeric";
  }
  el("deviceNewSecret").value = "";
  el("deviceConfirmSecret").value = "";
  el("deviceNewSecret").required = pinMode;
  el("deviceConfirmSecret").required = pinMode;
  if (pinMode) {
    syncPinLabels();
    for (const b of el("devicePinKindSeg").querySelectorAll("button")) {
      b.onclick = () => {
        usePw = b.dataset.pinKind === "password";
        el("deviceNewSecret").value = "";
        el("deviceConfirmSecret").value = "";
        syncPinLabels();
      };
    }
  }
  el("cancelDeviceAction").onclick = () => dlg.close();
  form.onsubmit = async e => {
    e.preventDefault();
    el("deviceActionError").textContent = "";
    const phrase = el("deviceActionPhrase").value;
    if (!phrase || phrase.length < 8) {
      el("deviceActionError").textContent = "Enter your account password.";
      return;
    }
    if (pinMode) {
      const v1 = el("deviceNewSecret").value;
      const v2 = el("deviceConfirmSecret").value;
      const valid = usePw
        ? (v1.length >= 4 && v1.length <= 64 && /[A-Za-z]/.test(v1))
        : /^\d{4,16}$/.test(v1);
      if (!valid) {
        el("deviceActionError").textContent = usePw
          ? "Use 4–64 characters with at least one letter."
          : "Use 4–16 digits (0–9 only).";
        return;
      }
      if (v1 !== v2) {
        el("deviceActionError").textContent = "The entries must match.";
        return;
      }
      if (await onSubmit({ phrase, isPassword: usePw, value: v1 })) {
        el("deviceActionPhrase").value = "";
        dlg.close();
      } else {
        el("deviceActionError").textContent = el("error").textContent || "Check your password and try again.";
      }
    } else {
      if (await onSubmit({ phrase })) {
        el("deviceActionPhrase").value = "";
        dlg.close();
      } else {
        el("deviceActionError").textContent = el("error").textContent || "Check your password and try again.";
      }
    }
  };
  dlg.showModal();
}

function openPhoneHealth(s, child) {
  phoneHealthReturnToDetail = Boolean(selectedChild === child);
  phoneHealthChild = child;
  if (state) render(state);
  else drawPhoneHealth(s);
  window.scrollTo({ top: 0, behavior: "instant" });
}
el("closePhoneHealth").onclick = () => {
  const backToChild = phoneHealthReturnToDetail ? phoneHealthChild : null;
  phoneHealthChild = null;
  phoneHealthReturnToDetail = false;
  el("phoneHealthPage").hidden = true;
  selectedChild = lockedChildParam || backToChild;
  if (state) render(state);
};

function renderSingleDeviceHealth(host, s, child, device, d, owner, edit) {
  const phoneName = friendlyPhoneName(s, device, child);
  const r = s.rules[child] || {};
  const dnsDesc = !r.dns || r.dns === "family.cloudflare-dns.com"
    ? "Block adult & unsafe sites (Default)"
    : r.dns === "security.cloudflare-dns.com"
      ? "Block unsafe sites only"
      : r.dns === "one.one.one.one"
        ? "No web filtering"
        : "Custom filter · " + r.dns;

  // Card 1: Hero Device & Primary Protection Card
  const card = append(host, "div", "");
  card.className = "phoneHealthCard";
  const head = append(card, "div", "");
  head.className = "phoneDeviceHead";
  const icon = append(head, "div", "");
  icon.className = "phoneDeviceIcon";
  icon.innerHTML = '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="5" y="2" width="14" height="20" rx="2" ry="2"/><line x1="12" y1="18" x2="12.01" y2="18"/></svg>';
  const titleBox = append(head, "div", "");
  append(titleBox, "strong", phoneName);
  const activePol = d.activePolicy ? " · " + d.activePolicy : "";
  const friendlyStatus = typeof d.status === "string"
    ? d.status
        .replace(/Phone reported a locked kiosk/gi, "Child Lock On")
        .replace(/Kiosk safeguards unconfirmed/gi, "Child Lock not confirmed")
        .replace(/Screen Time protected/gi, "Child Lock On")
        .replace(/Kiosk pause queued/gi, "Unlock queued")
        .replace(/Protection removal queued/gi, "Turn off Child Lock queued")
    : d.status;
  const subText = !d.confirmed
    ? "Awaiting 8-digit confirmation code"
    : d.last > 0
      ? "Last synced " + dateTime(d.last) + activePol
      : "Connected · " + friendlyStatus;
  append(titleBox, "div", subText).className = "mutedSmall";

  if (!d.confirmed) {
    if (owner) {
      const row = append(card, "div", "");
      row.className = "pairCodeRow";
      const code = append(append(row, "label", "8-digit code shown on phone"), "input", "");
      code.inputMode = "numeric";
      code.maxLength = 12;
      code.placeholder = "1234 5678";
      code.autocomplete = "off";
      control(row, "Confirm Phone", async () => {
        await send("confirm", { device, confirmation: code.value.replace(/[\s-]+/g, "") });
        if (state && phoneHealthChild) drawPhoneHealth(state);
      });
      control(card, "Cancel Pairing", () => send("revoke", { device }), "danger quiet smallBtn");
    }
    return;
  }

  const pendingActions = d.pendingActions || [];
  if (pendingActions.length) {
    const pBox = append(card, "div", "");
    pBox.className = "pendingActionsBox";
    for (const msg of pendingActions) append(pBox, "div", "• " + msg);
  }

  const isOrdinary = d.network === "ordinary" || d.isOwner === false;
  const kioskGood = typeof d.status === "string" && (d.status.toLowerCase().includes("locked kiosk") || d.status.toLowerCase().includes("child lock") || d.status.toLowerCase().includes("screen time protected"));
  const inParentMode = d.inParentMode === true || d.status === "Parent mode";
  const callsOk = d.settingsReceipt === "current" && d.dialerReady === true && d.phoneStateAccess !== false;
  const alarmsOk = d.settingsReceipt === "current" && d.timerAccess !== false;
  const netOk = d.network === "matched";

  if (isOrdinary) {
    const warnBox = append(card, "div", "");
    warnBox.className = "warning";
    append(warnBox, "strong", "Turn on Child Lock");
    append(warnBox, "p", "Connect " + phoneName + " to a computer and open the 2-minute setup guide in Chrome or Edge so apps, settings, and uninstalls stay locked.").className = "mtSm";
    const setupLink = append(card, "a", "Open Setup Guide");
    setupLink.href = "/setup";
    setupLink.className = "pill actionPill navPill";
    setupLink.style.alignSelf = "flex-start";
  } else if (edit) {
    if (inParentMode) {
      control(card, "Return to Kid Mode", () => send("deviceCommand", {
        child, device, command: "lock_kids_mode"
      }), "fullBtn");
    } else if (!kioskGood || !netOk || d.lockInterrupted) {
      control(card, "Turn on Child Lock", () => send("deviceCommand", {
        child, device, command: "lock_kids_mode"
      }), "fullBtn");
    } else {
      control(card, "Unlock for 15 minutes", () => openDeviceActionModal({
        title: "Unlock for 15 minutes?",
        desc: "Grants 15 minutes of Parent Mode on " + phoneName + " on its next check-in.",
        submitLabel: "Unlock 15 min",
        onSubmit: ({ phrase }) => send("deviceCommand", {
          child, device, command: "unlock_parent_mode", minutes: 15, phrase
        })
      }), "quiet fullBtn");
    }
  }

  // Card 2: Phone Status Checklist
  const checkCard = append(host, "div", "");
  checkCard.className = "phoneHealthCard";
  append(checkCard, "strong", "Phone Status");
  const rows = append(checkCard, "div", "");
  rows.className = "healthRowList";

  const r1 = append(rows, "div", "");
  r1.className = "healthCheckRow";
  append(r1, "span", "Child Lock");
  const p1 = append(r1, "span", kioskGood ? "✓ Child Lock On" : inParentMode ? "Parent Mode" : isOrdinary ? "Setup Needed" : friendlyStatus);
  p1.className = "pill " + (kioskGood ? "ok" : inParentMode ? "actionPill" : "warn");

  const r2 = append(rows, "div", "");
  r2.className = "healthCheckRow";
  append(r2, "span", "Schedules & Alarms");
  const p2 = append(r2, "span", alarmsOk ? "✓ Ready" : d.timerAccess === false ? "Allow on Phone" : "Waiting for Sync");
  p2.className = "pill " + (alarmsOk ? "ok" : d.timerAccess === false ? "warn" : "mutedPill");

  const r3 = append(rows, "div", "");
  r3.className = "healthCheckRow";
  append(r3, "span", "Calls & Voicemail");
  const p3 = append(r3, "span", callsOk ? "✓ Ready" : d.settingsReceipt === "current" ? "Action Needed" : "Waiting for Sync");
  p3.className = "pill " + (callsOk ? "ok" : d.settingsReceipt === "current" ? "warn" : "mutedPill");

  const rLoc = append(rows, "div", "");
  rLoc.className = "healthCheckRow";
  append(rLoc, "span", "Family Map Location");
  const locState = d.locationAccess || (!isOrdinary && d.settingsReceipt === "current" ? "background" : "");
  const pLoc = append(
    rLoc,
    "span",
    locState === "background" ? "✓ All the Time" : locState === "foreground" ? "While Using" : locState === "denied" ? "Allow on Phone" : "Waiting for Sync"
  );
  pLoc.className = "pill " + (locState === "background" ? "ok" : (locState === "foreground" || locState === "denied") ? "warn" : "mutedPill");

  const r4 = append(rows, "div", "");
  r4.className = "healthCheckRow";
  const dnsLeft = append(r4, "div", "");
  dnsLeft.className = "healthControlCopy";
  append(dnsLeft, "strong", "Web Filter");
  append(dnsLeft, "span", dnsDesc);
  const dnsRight = append(r4, "div", "");
  dnsRight.className = "btnRow";
  const dnsLabel = netOk ? "✓ Web filter on" : isOrdinary ? "Needs Child Lock" : (d.network === "setup" || d.network === "review") ? "Setup Needed" : "Waiting for Sync";
  append(dnsRight, "span", dnsLabel).className = "pill " + (netOk ? "ok" : (d.network === "setup" || d.network === "review" || isOrdinary) ? "warn" : "mutedPill");
  if (edit) control(dnsRight, "Change ›", () => editNetwork(child), "quiet smallBtn");

  // Card 3: Universal Phone Controls
  const ctrlCard = append(host, "div", "");
  ctrlCard.className = "phoneHealthCard";
  append(ctrlCard, "strong", "Phone Controls");

  if (edit) {
    const pinRow = append(ctrlCard, "div", "");
    pinRow.className = "healthControlRow";
    const pinCopy = append(pinRow, "div", "");
    pinCopy.className = "healthControlCopy";
    append(pinCopy, "strong", "Backup PIN");
    append(pinCopy, "span", d.hasPin === false
      ? "Not set yet — works even without internet"
      : "Saved · works even without internet");
    control(pinRow, d.hasPin === false ? "Set PIN ›" : "Change ›", () => openDeviceActionModal({
      title: "Set Backup PIN",
      desc: "Works even without internet to unlock Parent Mode on " + phoneName + ".",
      submitLabel: "Save PIN",
      pinMode: true,
      initialPinKind: d.pinKind || "pin",
      onSubmit: ({ phrase, isPassword, value }) => send("deviceCommand", {
        child, device, command: "set_recovery_pin", isPassword, value, phrase
      })
    }), "quiet smallBtn");
  }

  const syncRow = append(ctrlCard, "div", "");
  syncRow.className = "healthControlRow";
  const syncCopy = append(syncRow, "div", "");
  syncCopy.className = "healthControlCopy";
  append(syncCopy, "strong", "Rules Updated");
  append(syncCopy, "span", d.last > 0 ? "Last synced " + dateTime(d.last) : "Waiting for first sync");
  control(syncRow, "Refresh", () => send("read"), "quiet smallBtn");

  const prevRow = append(ctrlCard, "div", "");
  prevRow.className = "healthControlRow";
  const prevCopy = append(prevRow, "div", "");
  prevCopy.className = "healthControlCopy";
  append(prevCopy, "strong", "Home Screen Preview");
  append(prevCopy, "span", "Check visible apps for " + child);
  control(prevRow, "Preview ›", () => openHomePreview(s, child), "quiet smallBtn");

  // Tucked Disconnect Phone
  if (edit) {
    const manageDet = append(host, "details", "");
    manageDet.className = "deviceManageDetails phoneHealthCard";
    append(manageDet, "summary", "Disconnect Phone ⌄");
    const actions = append(manageDet, "div", "");
    actions.className = "sheetStack mtSm";
    if (!isOrdinary) {
      control(actions, "Unlock for 15 minutes", () => openDeviceActionModal({
        title: "Unlock for 15 minutes?",
        desc: "Temporarily unlocks " + phoneName + " on its next check-in until you turn Child Lock back on.",
        submitLabel: "Unlock",
        onSubmit: ({ phrase }) => send("deviceCommand", {
          child, device, command: "release_kiosk", phrase
        })
      }), "quiet smallBtn fullBtn");
    }
    if (owner && !isOrdinary) {
      control(actions, "Turn off Child Lock (allow uninstall)", () => openDeviceActionModal({
        title: "Turn off Child Lock on " + phoneName + "?",
        desc: "Turns off Child Lock and web filtering on " + phoneName + " so Family Phone can be uninstalled.",
        submitLabel: "Turn off Child Lock",
        onSubmit: ({ phrase }) => send("deviceCommand", {
          child, device, command: "remove_device_owner", phrase
        })
      }), "danger quiet smallBtn fullBtn");
    }
    if (owner) {
      control(actions, "Disconnect Phone from " + child, () => confirmAction(
        "Disconnect " + phoneName + "?",
        !isOrdinary
          ? "Removes " + phoneName + " from " + child + "’s profile immediately while keeping local Kid Mode active on the phone (unlockable with your Backup PIN). To turn off Child Lock first, use the button above and wait for the phone to check in."
          : "Removes this phone from " + child + "’s profile.",
        "Disconnect",
        async () => {
          await send("revoke", { device });
          if (state && phoneHealthChild) drawPhoneHealth(state);
        }
      ), "danger smallBtn fullBtn");
    }
  }
}

function drawPhoneHealth(s) {
  const child = phoneHealthChild;
  if (!child || !el("phoneHealthBody")) return;
  const body = el("phoneHealthBody");
  body.replaceChildren();
  if (!s) {
    el("phoneHealthPill").textContent = "Offline";
    el("phoneHealthPill").className = "pill warn";
    append(body, "div", "Phone status unavailable while offline.").className = "warning";
    return;
  }
  const pState = childProtectionState(s, child);
  el("phoneHealthTitle").textContent = child + " · Phone Status";
  el("phoneHealthPill").textContent = pState.label;
  el("phoneHealthPill").className = "pill " + pState.cls;
  const edit = s.available && s.role !== "viewer";
  const owner = s.role === "owner" && s.available;
  const phones = Object.entries(s.phones || {}).filter(([, d]) => d.child === child);

  if (s.action?.ok === false) {
    append(body, "div", "Incorrect 8-digit code. Attempts remaining: " + s.action.remaining).className = "warning";
  }

  for (const [device, d] of phones) {
    renderSingleDeviceHealth(body, s, child, device, d, owner, edit);
  }

  if (owner && s.enrollment) {
    const pairCard = append(body, "div", "");
    pairCard.className = "phoneHealthCard";
    append(pairCard, "strong", phones.length ? "Connect Another Phone" : "Connect " + child + "’s Phone");
    append(pairCard, "p", "Install Family Phone on the child’s phone and sign in to connect in one tap — or scan the QR code below.").className = "mutedSmall";
    if (activePair && activePair.child === child) {
      const qrWrap = append(pairCard, "div", "");
      qrWrap.className = "pairQrWrap";
      const timer = append(qrWrap, "div", "");
      timer.className = "pairTimer";
      const img = append(qrWrap, "img", "");
      img.src = activePair.qr;
      img.alt = "Pairing QR for " + child;
      const regen = control(qrWrap, "Generate New QR", async () => {
        activePair = null;
        clearPairTimer();
        await send("pair", { child });
        if (state && phoneHealthChild) drawPhoneHealth(state);
      }, "smallBtn");
      regen.hidden = true;
      const updateTimer = () => {
        if (!activePair) return clearPairTimer();
        const left = Math.max(0, Math.ceil(activePair.expiresAt - Date.now() / 1000));
        if (left > 0) {
          const m = Math.floor(left / 60), sec = String(left % 60).padStart(2, "0");
          timer.textContent = "QR expires in " + m + ":" + sec;
          timer.className = "pairTimer";
          img.hidden = false;
          regen.hidden = true;
        } else {
          timer.textContent = "QR code expired.";
          timer.className = "pairTimer expired";
          img.hidden = true;
          regen.hidden = false;
          clearPairTimer();
        }
      };
      clearPairTimer();
      updateTimer();
      pairTimerId = setInterval(updateTimer, 1000);
    } else {
      control(pairCard, phones.length ? "Pair Another Phone (QR)" : "Show Pairing QR Code", async () => {
        await send("pair", { child });
        if (state && phoneHealthChild) drawPhoneHealth(state);
      }, "quiet fullBtn");
    }
  } else if (!phones.length) {
    append(body, "div", "No phone is connected to " + child + " yet.").className = "emptyStateCard";
  }
}

function refreshLivePhoneHealth(snapshot) {
  if (!el("phoneHealthPage").hidden && phoneHealthChild) {
    if (!el("phoneHealthPage").querySelector("input:focus")) {
      drawPhoneHealth(snapshot);
    }
  }
}

/* Network DNS Modal */
function editNetwork(child) {
  const dialog = el("network"), provider = el("resolver"), host = el("dnsHost"), vpn = el("vpnPackage");
  const { dns, vpn: pkg } = state.rules[child];
  const custom = Object.hasOwn(state.children[child].overrides, "dns");
  el("networkTitle").textContent = child + " · Web Filter";
  el("networkError").textContent = "";
  provider.value = !custom ? "" : [...provider.options].some(o => o.value === dns) ? dns : "custom";
  host.value = provider.value === "custom" ? dns : "";
  vpn.value = pkg;
  if (el("advancedWebFilterDetails")) el("advancedWebFilterDetails").open = Boolean(custom || pkg);
  el("vpnOptions").open = !!pkg;
  function update() {
    const inherit = !provider.value;
    el("customResolver").hidden = provider.value !== "custom";
    host.required = provider.value === "custom";
    el("vpnOptions").hidden = inherit;
    el("dnsHint").textContent = inherit
      ? "Blocks adult and unsafe websites automatically."
      : provider.value === "custom"
        ? "Enter your DNS-over-TLS hostname (no https:// or paths)."
        : provider.value;
  }
  provider.onchange = update;
  update();
  el("networkForm").onsubmit = async event => {
    event.preventDefault();
    const chosenDns = provider.value === "custom" ? host.value.trim().toLowerCase() : provider.value;
    const fields = provider.value ? { child, dns: chosenDns, vpn: vpn.value.trim() } : { child, inherit: true };
    if (await send("network", fields)) dialog.close();
    else el("networkError").textContent = "Check the custom DNS hostname and optional VPN package name.";
  };
  dialog.onclose = () => { dirty = false; host.value = ""; vpn.value = ""; };
  el("cancelNetwork").onclick = () => dialog.close();
  dialog.showModal();
}

/* Edit Child / Contact Modal (with tucked Delete Child) */
function editPerson(key) {
  const dialog = el("editor"), form = el("person"), card = state.familyCards[key];
  if (!card) return;
  const isChild = key.startsWith("child:"), original = key.slice(key.indexOf(":") + 1);
  const saved = key.startsWith("saved:");
  el("editError").textContent = "";
  el("editorTitle").textContent = isChild ? "Edit Child" : saved ? "Edit Contact" : "Edit Parent Contact";
  for (const field of ["name", "number", "email", "address"]) form.elements[field].value = card[field] || "";
  form.elements.number.value = displayNumber(card.number);
  numberPreview(form.elements.number);
  el("profileLabel").hidden = el("keepOverrides").hidden = !isChild;
  const profile = form.elements.profile;
  profile.disabled = !isChild;
  profile.replaceChildren(...state.profiles.map(name => new Option(name, name)));
  if (isChild) profile.value = state.children[original].profile;

  const delWrap = el("deleteChildWrap");
  delWrap.hidden = !(isChild && state.role === "owner" && state.available);
  el("deleteChildBtn").onclick = () => {
    const phonesCount = Object.values(state.phones || {}).filter(d => d.child === original).length;
    dialog.close();
    confirmAction(
      "Delete " + original + "?",
      "Permanently removes " + original + "’s profile and schedules. Paired phones (" + phonesCount + ") will disconnect without wiping the device.",
      "Delete permanently",
      async () => {
        if (await send("deleteChild", { child: original })) {
          if (selectedChild === original) selectedChild = null;
          if (state) render(state);
        }
      }
    );
  };

  form.onsubmit = async e => {
    e.preventDefault();
    const data = contactFields(form);
    if (!data) return;
    const op = isChild ? "editChild" : saved ? "editSaved" : "parentContact";
    const wasSelected = isChild && selectedChild === original;
    if (wasSelected && data.name) selectedChild = data.name;
    if (await send(op, { ...data, [isChild ? "child" : saved ? "saved" : "parent"]: original })) {
      dialog.close();
    } else {
      if (wasSelected) selectedChild = original;
      el("editError").textContent = el("error").textContent;
    }
  };
  el("cancelEdit").onclick = () => dialog.close();
  dialog.showModal();
}

/* Requests & Security Audit Log (Screen 4) */
function countPendingRequests(s) {
  if (!s.available || s.role === "viewer") return 0;
  let total = 0;
  total += Object.keys(s.scheduleRequests || {}).filter(k => s.scheduleRequests[k]?.state !== "approved").length;
  total += Object.values(s.pendingRequests || {}).filter(r => r.kind !== "schedule" && r.state === "pending").length;
  total += Object.keys(s.unlocks || {}).length;
  total += Object.keys(s.suggestions || {}).length;
  return total;
}

function renderRequestsAndAudit(s) {
  const edit = s.available && s.role !== "viewer";
  const pendingHost = el("pending");
  pendingHost.replaceChildren();
  const cat = fullCatalog(s);

  if (edit) {
    // 1. Quarantined downloads & app/time/install requests
    for (const [request, item] of Object.entries(s.pendingRequests || {})) {
      if (item.kind === "schedule" || item.state !== "pending") continue;
      const card = append(pendingHost, "article", "");
      card.className = "requestCard";
      const info = append(card, "div", "");
      info.className = "requestInfo";
      const appTitle = cleanAppDisplayName(item.label || cat[item.package] || item.package || "App");
      if (item.package && (item.kind === "quarantine" || item.kind === "app" || item.kind === "install")) {
        info.append(createAppIconNode(item.package, appTitle, s, "requestAppIcon fpAppIcon"));
      } else {
        const glyph = append(info, "span", "");
        glyph.className = "requestGlyph isTime";
        glyph.innerHTML = '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><polyline points="12 7 12 12 15.5 14"/></svg>';
      }
      const copy = append(info, "div", "");
      const titleRow = append(copy, "div", "");
      titleRow.className = "requestTitleRow";
      const heading = item.kind === "quarantine"
        ? item.child + " downloaded " + appTitle
        : item.kind === "time"
          ? item.child + " asked for extra time"
          : item.kind === "app"
            ? item.child + " asked to open " + appTitle
            : item.kind === "install"
              ? item.child + " asked to install " + appTitle
              : item.child + " sent a request";
      append(titleRow, "strong", heading);
      if (item.kind === "quarantine") append(titleRow, "span", "Blocked").className = "pill warn";
      const phoneLabel = friendlyPhoneName(s, item.device, item.child);
      const sub = item.kind === "quarantine"
        ? "Blocked on " + phoneLabel + " until you approve it."
        : [
          phoneLabel,
          item.minutes ? "Up to " + item.minutes + " min" : "",
          "Expires " + formatClock(new Date(item.until * 1000).toTimeString().slice(0, 5))
        ].filter(Boolean).join(" · ");
      append(copy, "div", sub).className = "requestSub";

      const btns = append(card, "div", "");
      btns.className = "btnRow";
      if (item.kind === "quarantine") {
        control(btns, "Approve App", () => send("quarantineDecision", { child: item.child, device: item.device, package: item.package, decision: "approve" }), "smallBtn");
        control(btns, "Uninstall", () => send("quarantineDecision", { child: item.child, device: item.device, package: item.package, decision: "uninstall" }), "danger smallBtn");
      } else {
        const payload = { request, child: item.child, device: item.device, kind: item.kind, until: item.until, revision: item.revision };
        control(btns, item.minutes ? "Allow " + item.minutes + " min" : "Approve", () => send("requestDecision", { ...payload, approve: true, ...(item.minutes ? { minutes: item.minutes } : {}) }), "smallBtn");
        control(btns, "Decline", () => send("requestDecision", { ...payload, approve: false }), "quiet smallBtn");
      }
    }

    // 2. Schedule exception requests
    for (const [request, item] of Object.entries(s.scheduleRequests || {})) {
      const rules = s.rules[item.child];
      const phoneLabel = friendlyPhoneName(s, item.device, item.child);
      const card = append(pendingHost, "article", "");
      card.className = "requestCard";
      const info = append(card, "div", "");
      info.className = "requestInfo";
      append(info, "span", "⏱").className = "requestGlyph";
      const copy = append(info, "div", "");
      const mins = Math.min(15, item.minutes || 15);
      append(copy, "strong", item.state === "approved"
        ? item.child + " · Extra time active (" + item.minutes + " min)"
        : item.child + " asked for " + mins + " extra minutes");
      const interval = item.scope === "early"
        ? "Morning quiet hours"
        : item.scope === "late"
          ? "Bedtime policy starts at " + formatClock(rules?.end || "20:30")
          : "Scheduled pause";
      append(copy, "div", phoneLabel + " · " + interval).className = "requestSub";
      if (item.state !== "approved") {
        const btns = append(card, "div", "");
        btns.className = "btnRow";
        const decide = (approve, duration) => send("scheduleDecision", {
          request, child: item.child, device: item.device,
          revision: item.revision, scope: item.scope, until: item.until, approve, minutes: duration
        });
        control(btns, "Allow " + mins + " min", () => decide(true, mins), "smallBtn");
        control(btns, "Decline", () => decide(false, item.minutes), "quiet smallBtn");
      }
    }

    // 3. Remote Parent Mode unlock requests & active approvals
    for (const [request, item] of Object.entries(s.unlocks || {})) {
      const phoneLabel = friendlyPhoneName(s, item.device, item.child);
      const card = append(pendingHost, "article", "");
      card.className = "requestCard";
      const info = append(card, "div", "");
      info.className = "requestInfo";
      append(info, "span", "🔑").className = "requestGlyph isWarn";
      const copy = append(info, "div", "");
      append(copy, "strong", phoneLabel + " requested Parent Mode");
      append(copy, "div", "Only approve while a parent is holding this phone.").className = "requestSub";
      const btns = append(card, "div", "");
      btns.className = "btnRow";
      const fields = { request, ...item };
      control(btns, "Review Parent Access", () => {
        el("unlockDetail").textContent = phoneLabel + " — after approving, tap Check approval on the phone.";
        el("unlockMinutes").max = item.minutes;
        el("unlockMinutes").value = Math.min(item.minutes, 15);
        el("unlockForm").onsubmit = async event => {
          event.preventDefault();
          const phrase = el("unlockPhrase").value;
          const minutes = el("unlockMinutes").valueAsNumber;
          el("unlockPhrase").value = "";
          el("unlock").close();
          if (await send("parentAccess", { ...fields, approve: true, minutes, phrase })) {
            el("activity").textContent = "Parent Mode approved for " + phoneLabel + ".";
          }
        };
        el("unlock").showModal();
      }, "smallBtn");
      control(btns, "Decline", () => send("parentAccess", { ...fields, approve: false }), "quiet smallBtn");
    }

    for (const [request, item] of Object.entries(s.unlockApprovals || {})) {
      const phoneLabel = friendlyPhoneName(s, item.device, item.child);
      const card = append(pendingHost, "article", "");
      card.className = "requestCard";
      const info = append(card, "div", "");
      info.className = "requestInfo";
      append(info, "span", "✓").className = "requestGlyph";
      const copy = append(info, "div", "");
      append(copy, "strong", phoneLabel + " · Parent Mode approved (" + item.minutes + " min)");
      append(copy, "div", "Tap Check approval on the phone before it expires.").className = "requestSub";
      control(card, "Withdraw Approval", () => confirmAction(
        "Withdraw Parent Mode approval?",
        "Cancels any unclaimed approval check for " + phoneLabel + ".",
        "Withdraw",
        () => send("withdrawAccess", { request, ...item })
      ), "quiet smallBtn");
    }

    // 4. Contact suggestions
    for (const [request, c] of Object.entries(s.suggestions || {})) {
      const card = append(pendingHost, "article", "");
      card.className = "requestCard";
      const info = append(card, "div", "");
      info.className = "requestInfo";
      append(info, "span", "+").className = "requestGlyph";
      const copy = append(info, "div", "");
      append(copy, "strong", c.child + " wants to add contact " + c.name);
      append(copy, "div", [displayNumber(c.number), c.address].filter(Boolean).join(" · ")).className = "requestSub";
      const btns = append(card, "div", "");
      btns.className = "btnRow";
      control(btns, "Approve for " + c.child, () => send("review", { request, choice: "child", groups: [] }), "smallBtn");
      control(btns, "Approve for Family", () => send("review", { request, choice: "family", groups: [] }), "quiet smallBtn");
      control(btns, "Decline", () => send("review", { request, choice: "decline", groups: [] }), "quiet smallBtn");
    }
  }

  const badgeCount = countPendingRequests(s);
  const badge = el("requestsBadge");
  badge.hidden = badgeCount === 0;
  badge.textContent = String(badgeCount);
  el("pendingHeading").textContent = badgeCount > 0 ? "Needs Your Approval (" + badgeCount + ")" : "Needs Your Approval";

  if (!pendingHost.children.length) {
    const empty = append(pendingHost, "div", "");
    empty.className = "emptyStateCard";
    append(empty, "strong", "All caught up");
    append(empty, "span", "New Play Store downloads, extra-time requests, and Parent Mode requests appear here.");
  }

  // Activity History
  const auditHost = el("auditLogList");
  auditHost.replaceChildren();
  const auditEntries = (s.auditLog || []).slice().reverse();
  const labels = {
    offline_unlock_success: "Parent Mode unlocked (Backup PIN)",
    offline_unlock_failed: "Failed Backup PIN attempt",
    online_unlock_approved: "Parent Mode approved remotely",
    recovery_pin_updated: "Backup PIN updated",
    kiosk_released: "Child Lock turned off",
    kiosk_interrupted: "Child Lock stopped",
    device_owner_removed: "Child Lock turned off (uninstall allowed)",
    network_restored: "Web filter turned back on",
    subscription_released: "Phone unlocked (plan ended)",
    parent_mode_ended: "Returned to Kid Mode",
    app_quarantined: "New app needs approval",
    quarantine_approved: "App approved",
    quarantine_uninstall: "App removed",
    school_alert_dismissed: "School alert dismissed"
  };
  const warnEvents = new Set(["offline_unlock_failed", "kiosk_released", "kiosk_interrupted", "device_owner_removed"]);
  const okEvents = new Set(["parent_mode_ended", "quarantine_approved"]);
  if (!auditEntries.length) {
    const row = append(auditHost, "div", "");
    row.className = "auditLogRow";
    append(row, "span", "No unlocks or alerts yet.").className = "muted";
  } else {
    for (const ev of auditEntries.slice(0, 30)) {
      const row = append(auditHost, "div", "");
      row.className = "auditLogRow";
      const left = append(row, "div", "");
      left.className = "auditLeft";
      const dot = append(left, "span", "");
      dot.className = "auditDot" + (warnEvents.has(ev.event) ? " isWarn" : okEvents.has(ev.event) ? " isOk" : "");
      append(left, "strong", labels[ev.event] || ev.event);
      const phoneLabel = friendlyPhoneName(s, ev.device, ev.child);
      const loc = (ev.lat !== undefined && ev.lon !== undefined) ? " · " + ev.lat + ", " + ev.lon : "";
      append(row, "div", [phoneLabel, dateTime(ev.at) + loc].filter(Boolean).join(" · ")).className = "auditRight";
    }
  }
}

/* Kids Overview & Child Detail (Screen 2) */
function renderKidsSection(s, kids) {
  const edit = s.available && s.role !== "viewer";
  const owner = edit && s.role === "owner";
  if (s.action?.qr) {
    activePair = { child: s.action.child, qr: s.action.qr, expiresAt: s.action.expiresAt || Math.floor(Date.now() / 1000) + 180 };
  }
  if (activePair && Object.entries(s.phones || {}).some(([, d]) => !d.confirmed && d.child === activePair.child)) {
    activePair = null;
    clearPairTimer();
  }
  if (selectedChild && !s.children?.[selectedChild]) {
    selectedChild = lockedChildParam && s.children?.[lockedChildParam] ? lockedChildParam : null;
    policyEditorActive = false;
  }

  if (phoneHealthChild && !s.children?.[phoneHealthChild]) {
    phoneHealthChild = null;
    phoneHealthReturnToDetail = false;
  }

  if (policyEditorActive && selectedChild && s.children?.[selectedChild]) {
    el("kidsOverview").hidden = true;
    el("childDetail").hidden = true;
    el("phoneHealthPage").hidden = true;
    el("policyEditorPage").hidden = false;
    return;
  }
  el("policyEditorPage").hidden = true;

  if (phoneHealthChild && s.children?.[phoneHealthChild]) {
    el("kidsOverview").hidden = true;
    el("childDetail").hidden = true;
    el("phoneHealthPage").hidden = false;
    if (!el("phoneHealthPage").querySelector("input:focus")) {
      drawPhoneHealth(s);
    }
    return;
  }
  el("phoneHealthPage").hidden = true;

  const showDetail = Boolean(selectedChild && s.children?.[selectedChild]);
  el("kidsOverview").hidden = showDetail;
  el("childDetail").hidden = !showDetail;

  // Add Child form visibility & sibling settings copy option
  el("openAddChild").hidden = !edit;
  const showChildForm = edit && (kids.length === 0 || addChildOpen);
  el("child").hidden = !showChildForm;
  el("cancelAddChild").hidden = kids.length === 0;
  el("childHeading").textContent = kids.length === 0 ? "Add your first child" : "Add a child";
  const copyWrap = el("copyFromWrap");
  const copySel = el("copyFromChild");
  if (copyWrap && copySel) {
    copyWrap.hidden = kids.length === 0;
    const prevVal = copySel.value;
    copySel.replaceChildren(
      ...kids.map((k, idx) => new Option("Copy schedules, apps & web filter from " + k + (idx === 0 ? " (Recommended)" : ""), k)),
      new Option("Start fresh from selected age profile preset", "")
    );
    if (prevVal && [...copySel.options].some(o => o.value === prevVal)) {
      copySel.value = prevVal;
    } else if (kids.length > 0) {
      copySel.value = kids[0];
    }
  }

  if (showDetail) {
    renderChildDetail(s, selectedChild, edit, owner);
    return;
  }

  const avatarPalette = [
    "linear-gradient(135deg,#006a64,#004541)",
    "linear-gradient(135deg,#ea580c,#c2410c)",
    "linear-gradient(135deg,#2563eb,#1d4ed8)",
    "linear-gradient(135deg,#7c3aed,#6d28d9)"
  ];
  const peopleHost = el("people");
  peopleHost.replaceChildren();
  kids.forEach((child, kidIdx) => {
    const card = append(peopleHost, "article", "");
    card.className = "kidSummaryCard";
    const profile = s.children[child].profile;
    const pState = childProtectionState(s, child);
    const policies = s.weeklyPolicies?.[child] || [];
    const defaultPol = policies.find(p => p.isDefault) || policies[0];
    const approvedApps = resolvedChildApps(s, child, defaultPol);
    const routine = childRoutineSummary(s, child);
    const dns = s.rules[child]?.dns || "";
    const dnsShort = dns === "family.cloudflare-dns.com" ? "Blocked: Adult & unsafe"
      : dns === "security.cloudflare-dns.com" ? "Blocked: Unsafe only"
        : dns === "one.one.one.one" ? "Filter off"
          : dns ? "Custom filter" : "On";

    // Card top row
    const top = append(card, "div", "");
    top.className = "kidCardTop";
    const idWrap = append(top, "div", "");
    idWrap.className = "childIdentity";
    const av = append(idWrap, "span", child.slice(0, 1).toUpperCase());
    av.className = "childAvatar";
    av.style.background = avatarPalette[kidIdx % avatarPalette.length];
    av.style.color = "#ffffff";
    append(idWrap, "div", child + " · " + profile).className = "kidTitle";
    append(top, "span", pState.label).className = "pill " + pState.cls;

    // Approved Apps Preview Box with colorful app logos
    const previewBox = append(card, "div", "");
    previewBox.className = "approvedPreviewBox";
    const iconsRow = append(previewBox, "div", "");
    iconsRow.className = "miniAppsRow";
    for (const app of approvedApps.slice(0, 4)) {
      const item = append(iconsRow, "div", "");
      item.className = "miniAppItem";
      item.append(createAppIconNode(app.pkg, app.label, s, "miniAppIcon fpAppIcon"));
      append(item, "span", app.label).className = "miniAppLabel";
    }
    control(previewBox, approvedApps.length + " Approved Apps · Preview ›", () => openHomePreview(s, child), "previewLinkBtn");

    // Conditional Amber Alert Banner (Quarantined downloads or pending child requests)
    const childQuarantine = Object.values(s.pendingRequests || {}).filter(r => r.child === child && r.kind === "quarantine" && r.state === "pending").length;
    const childOtherReqs = Object.values(s.pendingRequests || {}).filter(r => r.child === child && r.kind !== "quarantine" && r.kind !== "schedule" && r.state === "pending").length
      + Object.values(s.scheduleRequests || {}).filter(r => r.child === child && r.state !== "approved").length
      + Object.values(s.unlocks || {}).filter(r => r.child === child).length;
    if (edit && (childQuarantine > 0 || childOtherReqs > 0)) {
      const banner = append(card, "div", "");
      banner.className = "kidAlertBanner";
      const alertText = childQuarantine > 0
        ? childQuarantine + " new Play Store download" + (childQuarantine > 1 ? "s" : "") + " waiting"
        : childOtherReqs + " request" + (childOtherReqs > 1 ? "s" : "") + " waiting for approval";
      append(banner, "span", alertText);
      control(banner, "Review", () => tab("requests"), "pillBtn smallBtn");
    }

    // 2 Quick Meta Tiles
    const metaGrid = append(card, "div", "");
    metaGrid.className = "kidMetaGrid";
    const t1 = append(metaGrid, "div", "");
    t1.className = "kidMetaTile";
    append(t1, "span", "Now · " + routine.activeName).className = "kidMetaLabel";
    append(t1, "span", "Bedtime " + routine.bedtimeFormatted).className = "kidMetaValue";
    const t2 = append(metaGrid, "div", "");
    t2.className = "kidMetaTile";
    append(t2, "span", "Web Filter").className = "kidMetaLabel";
    append(t2, "span", dnsShort).className = "kidMetaValue";

    // 2 Clean Action Buttons
    const actionsGrid = append(card, "div", "");
    actionsGrid.className = "kidActionsGrid";
    control(actionsGrid, "Schedules & Apps", () => {
      selectedChild = child;
      render(s);
      window.scrollTo({ top: 0, behavior: "smooth" });
    }, "quiet");
    control(actionsGrid, pState.kind === "unpaired" ? "Connect Phone" : "Phone Status", () => openPhoneHealth(s, child), pState.kind === "unpaired" ? "" : "quiet");
  });
}

function childPolicySignature(s, child) {
  const pols = (s.weeklyPolicies?.[child] || []).map(p => ({
    name: (p.name || "").toLowerCase(),
    isDefault: !!p.isDefault,
    apps: [...(p.apps || [])].sort(),
    windows: (p.windows || []).map(w => ({ days: [...(w.days || [])].sort(), start: w.start, end: w.end }))
  })).sort((a, b) => Number(b.isDefault) - Number(a.isDefault) || a.name.localeCompare(b.name));
  const r = s.rules?.[child] || {};
  return JSON.stringify({ pols, dns: r.dns || "", vpn: r.vpn || "", ps: r.playStoreMode || "quarantine" });
}

function summarizeChildDiff(s, child, otherKids) {
  const sig = childPolicySignature(s, child);
  const matching = otherKids.filter(k => childPolicySignature(s, k) === sig);
  if (matching.length === otherKids.length) {
    return { matchesAll: true, text: "Matches " + matching.join(", ") + " · identical schedule, apps & safety" };
  }
  if (matching.length > 0) {
    const custom = otherKids.filter(k => !matching.includes(k));
    return { matchesAll: false, text: "Matches " + matching.join(", ") + " · differs from " + custom.join(", ") };
  }
  const ref = otherKids[0];
  const diffs = [];
  const aDef = (s.weeklyPolicies?.[child] || []).find(p => p.isDefault);
  const bDef = (s.weeklyPolicies?.[ref] || []).find(p => p.isDefault);
  if (aDef && bDef) {
    const aSet = new Set(aDef.apps || []), bSet = new Set(bDef.apps || []);
    const delta = [...aSet].filter(x => !bSet.has(x)).length + [...bSet].filter(x => !aSet.has(x)).length;
    if (delta > 0) diffs.push(delta + " app" + (delta === 1 ? "" : "s"));
  }
  if (childRoutineSummary(s, child).bedtimeFormatted !== childRoutineSummary(s, ref).bedtimeFormatted) {
    diffs.push("Bedtime");
  }
  if ((s.rules?.[child]?.dns || "") !== (s.rules?.[ref]?.dns || "")) {
    diffs.push("Web Filter");
  }
  const suffix = diffs.length ? " (" + diffs.join(", ") + " vs " + ref + ")" : "";
  return { matchesAll: false, text: "Individual settings for " + child + suffix };
}

function openCopySettingsModal(s, sourceChild) {
  const dlg = el("copySettingsDialog");
  if (!dlg) return;
  const others = Object.keys(s.children || {}).filter(k => k !== sourceChild);
  if (!others.length) return;
  el("copySettingsTitle").textContent = "Copy " + sourceChild + "’s Settings";
  el("copySettingsDesc").textContent = "Apply " + sourceChild + "’s setup to siblings in one step. You can still customize any child individually afterward.";
  el("copySettingsError").textContent = "";
  const selected = new Set(others);
  const listHost = el("copyTargetKidsList");
  listHost.replaceChildren();
  for (const sib of others) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "siblingPickPill isOn";
    btn.textContent = sib;
    btn.onclick = () => {
      if (selected.has(sib)) selected.delete(sib); else selected.add(sib);
      btn.classList.toggle("isOn", selected.has(sib));
    };
    listHost.append(btn);
  }
  el("copyIncPolicies").checked = true;
  el("copyIncNetwork").checked = true;
  el("copyIncPlayStore").checked = true;
  el("cancelCopySettings").onclick = () => dlg.close();
  el("copySettingsForm").onsubmit = async e => {
    e.preventDefault();
    el("copySettingsError").textContent = "";
    if (!selected.size) {
      el("copySettingsError").textContent = "Select at least one child.";
      return;
    }
    const includePolicies = el("copyIncPolicies").checked;
    const includeNetwork = el("copyIncNetwork").checked;
    const includePlayStore = el("copyIncPlayStore").checked;
    if (!includePolicies && !includeNetwork && !includePlayStore) {
      el("copySettingsError").textContent = "Choose at least one setting group to copy.";
      return;
    }
    if (await send("copyChildSettings", {
      sourceChild,
      targetChildren: [...selected],
      includePolicies,
      includeNetwork,
      includePlayStore
    })) {
      dlg.close();
    } else {
      el("copySettingsError").textContent = el("error").textContent || "Could not copy settings.";
    }
  };
  dlg.showModal();
}

function renderChildDetail(s, child, edit, owner) {
  const host = el("childDetail");
  host.replaceChildren();
  if (!lockedChildParam) {
    control(host, "← All Kids", () => {
      selectedChild = null;
      render(s);
    }, "backLink");
  }
  const pState = childProtectionState(s, child);
  const head = append(host, "div", "");
  head.className = "detailHeader";
  const titleGrp = append(head, "div", "");
  titleGrp.className = "detailTitleGroup";
  append(titleGrp, "h1", child + " · " + s.children[child].profile);
  append(titleGrp, "span", pState.label).className = "pill " + pState.cls;

  const actions = append(head, "div", "");
  actions.className = "headerActions";
  control(actions, pState.kind === "unpaired" ? "Connect Phone" : "Phone Status", () => openPhoneHealth(s, child), "quiet smallBtn");
  if (edit) control(actions, "Edit Child", () => editPerson("child:" + child), "quiet smallBtn");
  if (edit) control(actions, "+ Add Schedule", () => openPolicyEditor(s, child, null), "pillBtn smallBtn");

  const otherKids = Object.keys(s.children || {}).filter(k => k !== child);
  if (otherKids.length > 0) {
    const diff = summarizeChildDiff(s, child, otherKids);
    const sharedBar = append(host, "div", "");
    sharedBar.className = "sharedSettingsBar";
    const copyCol = append(sharedBar, "div", "");
    copyCol.className = "sharedSettingsCopy";
    append(copyCol, "strong", diff.matchesAll ? "Shared Family Settings" : "Individual Child Settings");
    append(copyCol, "span", diff.text).className = "mutedSmall";
    if (edit) {
      control(sharedBar, "Copy to Siblings…", () => openCopySettingsModal(s, child), "quiet smallBtn");
    }
  }

  // Card 1: Policies & 7-Day Visual Weekly Schedule
  renderWeeklyPolicies(host, s, child, edit);

  // Card 2: Compact 3-Row Controls Card
  const r = s.rules[child] || {};
  const isQ = (r.playStoreMode || "quarantine") === "quarantine";
  const controlsCard = append(host, "div", "");
  controlsCard.className = "settingsGroupCard";

  // Row 1: Google Play Store
  const psRow = append(controlsCard, "div", "");
  psRow.className = "settingsRow staticRow";
  const psCopy = append(psRow, "div", "");
  append(psCopy, "strong", "Google Play Store");
  append(psCopy, "span", isQ ? "Allowed · Block new apps until approved" : "Blocked in Kid Mode").className = "rowSub";
  if (edit) {
    const toggle = document.createElement("button");
    toggle.type = "button";
    toggle.className = "toggleSwitch";
    toggle.setAttribute("role", "switch");
    toggle.setAttribute("aria-label", "Google Play Store");
    toggle.setAttribute("aria-checked", String(isQ));
    toggle.onclick = () => send("rules", { child, changes: { playStoreMode: isQ ? "blocked" : "quarantine" } });
    psRow.append(toggle);
  }

  // Row 2: Web & DNS Safety
  const dnsRow = append(controlsCard, "div", "");
  dnsRow.className = "settingsRow staticRow";
  const dnsCopy = append(dnsRow, "div", "");
  append(dnsCopy, "strong", "Web Filter");
  const dnsDesc = !r.dns || r.dns === "family.cloudflare-dns.com"
    ? "Block adult & unsafe sites (Default)"
    : r.dns === "security.cloudflare-dns.com"
      ? "Block unsafe sites only"
      : r.dns === "one.one.one.one"
        ? "No web filtering"
        : "Custom filter · " + r.dns;
  append(dnsCopy, "span", dnsDesc + (r.vpn ? " · VPN " + r.vpn : "")).className = "rowSub";
  if (edit) control(dnsRow, "Change ›", () => editNetwork(child), "quiet smallBtn");

  // Row 3: School Location & Alert
  const schoolPol = (s.weeklyPolicies?.[child] || []).find(p => p.id === "school")
    || (s.weeklyPolicies?.[child] || []).find(p => !p.isDefault && /school/i.test(p.name || ""));
  if (schoolPol) {
    const z = s.schoolZones?.[child];
    const szRow = append(controlsCard, "div", "");
    szRow.className = "settingsRow staticRow";
    const szCopy = append(szRow, "div", "");
    append(szCopy, "strong", "School Location & Alert");
    append(
      szCopy,
      "span",
      z?.enabled
        ? (z.label || "School") + " · " + (z.radiusMeters || 250) + " m · " + (z.graceMinutes ?? 10) + "m wait"
        : "Off · Alert parents if away during School Hours"
    ).className = "rowSub";
    if (edit) control(szRow, z?.enabled ? "Edit ›" : "Set ›", () => openPolicyEditor(s, child, schoolPol), "quiet smallBtn");
  }

  // Row 4: Preview Home Screen
  const defaultPol = (s.weeklyPolicies?.[child] || []).find(p => p.isDefault) || (s.weeklyPolicies?.[child] || [])[0];
  const visibleCount = resolvedChildApps(s, child, defaultPol).length;
  const prevRow = append(controlsCard, "div", "");
  prevRow.className = "settingsRow staticRow";
  const prevCopy = append(prevRow, "div", "");
  append(prevCopy, "strong", "Preview " + child + "’s Home Screen");
  append(prevCopy, "span", visibleCount + " approved apps visible").className = "rowSub";
  control(prevRow, "Preview ›", () => openHomePreview(s, child), "quiet smallBtn");
}

function formatDistanceAway(meters) {
  const m = Number(meters) || 0;
  if (m < 200) return Math.max(0, Math.round(m)) + " m away";
  return (m / 1609.344).toFixed(1) + " mi away";
}

function renderSchoolAlerts(s) {
  const active = (s.schoolAlerts || []).filter(a => a && a.state === "active");
  const edit = s.available && s.role !== "viewer";
  for (const hostId of ["kidsSchoolAlerts", "mapSchoolAlerts"]) {
    const host = el(hostId);
    if (!host) continue;
    host.replaceChildren();
    host.hidden = active.length === 0;
    for (const alert of active) {
      const card = append(host, "div", "");
      card.className = "schoolAlertBanner";
      const body = append(card, "div", "");
      body.className = "schoolAlertBody";
      append(body, "strong", alert.child + " is away from " + (alert.schoolLabel || "School"));
      append(body, "span", "Outside School Hours zone · " + formatDistanceAway(alert.distanceMeters));
      const actions = append(card, "div", "");
      actions.className = "schoolAlertActions";
      const viewBtn = control(actions, "View on Live Map", () => {
        tab("map");
        window.FamilyMap?.focusChild(alert.child);
        if (edit) send("locateNow", { child: alert.child });
      }, "pillBtn smallBtn schoolAlertPrimaryBtn");
      viewBtn.dataset.alertChild = alert.child;
      if (edit) {
        control(actions, "Dismiss", () => send("dismissSchoolAlert", { id: alert.id }), "smallBtn schoolAlertDismissBtn");
      }
    }
  }
}

/* Main Render */
function render(s) {
  const p = s.plan;
  el("welcome").hidden = !!p;
  el("welcomeHeader").hidden = !!p;
  el("dashboard").hidden = !p;
  if (!p) {
    if (el("account").dataset.signedIn === "1") location.reload();
    return;
  }
  el("account").dataset.signedIn = "1";
  localStorage.setItem("fpHasSignedIn", "1");

  const owner = s.role === "owner";
  const edit = s.available && s.role !== "viewer";

  // Account & Sign-In group
  el("account").textContent = "Signed in as " + s.user + " (" + s.role + ")";
  const savedEmail = s.accountEmail || "";
  const savedPhone = s.accountPhone || "";
  el("signInMethodsSub").textContent = [s.user, savedEmail, savedPhone ? displayNumber(savedPhone) : ""].filter(Boolean).join(" · ");
  el("recoveryEmailSummary").textContent = savedEmail && savedPhone
    ? "Email & mobile sign-in ready ✓ (" + savedEmail + " · " + displayNumber(savedPhone) + ")"
    : savedEmail
      ? "Reset email ready ✓ (" + savedEmail + ") · add your mobile number above to sign in by phone too"
      : savedPhone
        ? "Mobile sign-in ready ✓ (" + displayNumber(savedPhone) + ") · add a recovery email above for password resets"
        : "Add your email address and mobile number above to sign in or reset your password anytime";
  if (el("recoveryEmailForm") && !el("recoveryEmailForm").contains(document.activeElement) && !dirty) {
    if (el("recoveryEmailInput")) el("recoveryEmailInput").value = savedEmail;
    if (el("recoveryPhoneInput")) el("recoveryPhoneInput").value = savedPhone ? displayNumber(savedPhone) : "";
  }
  el("textPortalLink").href = "sms:" + savedPhone + "?body=" + encodeURIComponent("Family Phone web console: " + location.origin + "/");

  // Notices (1-use invitation or legacy recovery code)
  const hasInviteCode = Boolean(s.invitation);
  const invCode = s.invitation || "";
  const invMeta = s.inviteMeta || {};
  el("notice").hidden = !(s.recovery || hasInviteCode);
  el("once").textContent = s.recovery || invCode;
  el("instructions").textContent = hasInviteCode
    ? (invMeta.email
      ? "Invitation ready for " + invMeta.email + " (expires in 24 hours). Share this direct join link or one-use code:"
      : invMeta.phone
        ? "Invitation ready for " + displayNumber(invMeta.phone) + " (expires in 24 hours). Tap Text Invite Link or share this code:"
        : "Share this one-use invitation link or code privately with the invited parent (expires in 24 hours):")
    : "Save your one-use recovery code now:";
  const copyLinkBtn = el("copyInviteLink");
  const textLinkAnchor = el("textInviteLink");
  if (copyLinkBtn) {
    copyLinkBtn.hidden = !hasInviteCode;
    if (hasInviteCode) {
      const joinLink = location.origin + "/?invite=" + encodeURIComponent(invCode);
      copyLinkBtn.textContent = "Copy Invite Link";
      copyLinkBtn.onclick = async () => {
        try {
          await navigator.clipboard.writeText(joinLink);
          copyLinkBtn.textContent = "Copied Link ✓";
        } catch {
          copyLinkBtn.textContent = joinLink;
        }
      };
    }
  }
  if (textLinkAnchor) {
    textLinkAnchor.hidden = !hasInviteCode;
    if (hasInviteCode) {
      const joinLink = location.origin + "/?invite=" + encodeURIComponent(invCode);
      const smsTarget = invMeta.phone || "";
      textLinkAnchor.href = "sms:" + smsTarget + "?body=" + encodeURIComponent(
        "Join our Family Phone account (sign in with your email or phone — no username needed): " + joinLink
      );
    }
  }
  delete s.recovery;
  delete s.invitation;
  delete s.inviteMeta;

  // Family group
  const membersList = s.members || [];
  const memberDetails = s.memberDetails || {};
  el("guardiansSub").textContent = membersList.length + " parent" + (membersList.length === 1 ? "" : "s");
  el("invitePillBadge").hidden = !owner;
  el("invite").hidden = !owner;
  el("members").replaceChildren();
  for (const [name, role, expires] of membersList) {
    const row = document.createElement("article");
    const card = s.familyCards?.["parent:" + name];
    const mInfo = memberDetails[name] || {};
    const details = [
      name + " · " + role,
      (card && card.name && card.name !== name) ? card.name : (mInfo.fullName || ""),
      mInfo.email || card?.email || "",
      (card?.number ? displayNumber(card.number) : (mInfo.phone ? displayNumber(mInfo.phone) : "")),
      expires ? "invitation pending" : ""
    ].filter(Boolean).join(" · ");
    append(row, "div", details);
    const btns = append(row, "div", "");
    btns.className = "btnRow";
    if (!expires && role !== "viewer" && s.available && (owner || name === s.user)) {
      control(btns, "Edit Contact", () => editPerson("parent:" + name), "quiet smallBtn");
    }
    if (owner && role !== "owner") {
      control(btns, expires ? "Revoke invitation" : "Remove access", () => confirmAction(
        "Remove " + name + "?",
        "Ends console access immediately and removes their linked parent contact.",
        "Remove",
        () => send("remove", { name })
      ), "danger smallBtn");
    }
    el("members").append(row);
  }

  // Own parent contact (Name + Phone + Email)
  const ownCard = s.familyCards?.["parent:" + s.user];
  el("myContactDetails").hidden = !edit;
  const ownSummaryParts = [
    ownCard?.name || "",
    ownCard?.number ? displayNumber(ownCard.number) : "",
    ownCard?.email || savedEmail
  ].filter(Boolean);
  el("myContactSub").textContent = ownSummaryParts.length >= 2
    ? ownSummaryParts.join(" · ")
    : "Add your name, phone number & email for your child’s contacts";
  if (!el("setupParent").contains(document.activeElement) && !dirty) {
    el("setupParent").elements.name.value = ownCard?.name || "";
    el("setupParent").elements.number.value = displayNumber(ownCard?.number || savedPhone);
    if (el("setupParent").elements.email) {
      el("setupParent").elements.email.value = ownCard?.email || savedEmail;
    }
  }

  // Plan & Subscription group
  const trial = p.kind === "trial";
  const end = date(p.end);
  const planOwner = s.planOwner || s.user;
  const renewPrice = p.amount || (p.interval === "monthly" ? (s.monthlyPrice || 299) : (s.annualPrice || s.price));
  const summary = !owner
    ? (s.available
      ? (s.planLicensed ? "Licensed · Managed by " + planOwner : "Free Trial · Managed by " + planOwner)
      : "Plan ended · Managed by " + planOwner)
    : !s.available
      ? "Plan ended · subscribe or restore purchase to resume"
      : trial
        ? "14-day free trial · ends " + end
        : (p.renew ? "Renews for " + money(renewPrice) + (p.interval === "monthly" ? "/mo" : "/yr") + " on " : "Renewal off · access ends ") + end;
  el("status").textContent = summary;
  el("term").textContent = summary;
  el("billingGroup").hidden = !owner || isEmbeddedApp;
  if (el("licensedPlanGroup")) {
    el("licensedPlanGroup").hidden = owner;
    if (!owner) {
      el("licensedPlanBadge").textContent = !s.available ? "Ended" : s.planLicensed ? "Licensed" : "Free Trial";
      el("licensedPlanBadge").className = "pill " + (!s.available ? "mutedPill" : "ok");
      el("licensedPlanTerm").textContent = s.available
        ? ("Licensed account: " + planOwner)
        : ("Plan inactive · Licensed account: " + planOwner);
      el("licensedPlanOwnerNote").textContent =
        "Your family plan is managed by " + planOwner + ". Sign in as " + planOwner + " to manage billing or payment details.";
    }
  }
  el("advancedSettings").hidden = !owner;

  if (owner) {
    const isPlay = p.source === "google_play";
    el("planBadge").textContent = !s.available ? "Ended" : trial ? "Free Trial" : "Licensed";
    el("planBadge").className = "pill " + (!s.available ? "mutedPill" : "ok");
    el("deleteFamily").hidden = s.available && !trial;
    el("subscribeMonthly").hidden = !(trial || !s.available);
    el("subscribe").hidden = !(trial || !s.available);
    if (el("restorePlayWeb")) el("restorePlayWeb").hidden = !(trial || !s.available);
    el("stop").hidden = isPlay || !s.available || !p.renew;
    el("cancel").hidden = isPlay || !s.available || trial;
    el("value").textContent = isPlay
      ? "Licensed via Google Play (" + planOwner + ") · access continues through " + end + ". Refunds follow Google Play’s refund policy."
      : p.cancelled !== null
        ? "Refund issued · " + money(p.returned)
        : trial
          ? "No card on file · Unlimited kids phones · Subscribe below or tap Restore Purchase if you subscribed in Google Play."
          : s.available
            ? "Licensed account: " + planOwner + " · Access continues through " + end + " when renewal is turned off. Immediate cancel quote · " + money(s.quote)
            : "";

    el("integrations").hidden = !owner;
    el("linkStatus").textContent = "Home Assistant · " + s.linkStatus;
    el("link").hidden = !s.available || s.linkStatus !== "off";
    el("unlink").hidden = s.linkStatus === "off";
    el("linkCode").textContent = s.linkCode || "";
    delete s.linkCode;

    el("restore").hidden = !s.available || !s.canRestore;
    el("restoreHelp").hidden = !s.available || s.canRestore;

    const historyRows = (s.events || []).slice().reverse().map(([event, cents, when]) =>
      date(when) + " · " + event + (cents ? " · " + money(cents) : ""));
    el("historyWrap").hidden = historyRows.length === 0;
    el("history").replaceChildren(...historyRows.map(text => {
      const card = document.createElement("article");
      card.textContent = text;
      return card;
    }));
  }

  renderLocaleSettings(s);
  renderAddressSuggestions(s);
  updateIosBanner();

  const previousProfile = el("profiles").value;
  el("profiles").replaceChildren(...s.profiles.map(name => new Option(name, name)));
  if (s.profiles.includes(previousProfile)) el("profiles").value = previousProfile;
  renderProfileCards(s.profiles);

  const kids = Object.keys(s.children || {});
  renderRequestsAndAudit(s);
  renderKidsSection(s, kids);
  renderSchoolAlerts(s);
  window.FamilyMap?.update(s, { sendFn: send, formatDateTime: dateTime });
  if (el("homePreviewDialog").open && homePreviewChild) drawHomePreview(s);
}

/* Transport & Event Wiring */
async function send(op, fields = {}) {
  if (busy) return false;
  busy = true;
  const pending = [...document.querySelectorAll("button:enabled")];
  for (const button of pending) button.disabled = true;
  document.body.setAttribute("aria-busy", "true");
  generation++;
  el("error").textContent = "";
  if (el("welcomeError")) el("welcomeError").textContent = "";
  try {
    const response = await fetch("api", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ op, period: state?.plan?.id, revision: state?.revision, ...fields })
    });
    if (!response.ok) throw Error();
    state = await response.json();
    dirty = false;
    el("activity").textContent = "";
    render(state);
    return true;
  } catch {
    const msg = op === "scheduleDecision" || op === "requestDecision" || op === "quarantineDecision"
      ? "Decision could not be confirmed. Refresh to check the latest request status."
      : op === "parentAccess"
        ? "Approval wasn’t confirmed. Verify your password and check that the request hasn’t expired."
        : ["register", "join", "login", "recover", "completeRecovery"].includes(op)
          ? (op === "completeRecovery" ? "This reset link is invalid or expired. Request a new reset link." : "Check your username, email, phone, or password and try again.")
          : ["child", "editChild", "parentContact", "contact"].includes(op)
            ? "Check for a duplicate name or number, and include a valid phone or email."
            : "Couldn’t confirm this change. Refresh and try again.";
    el("error").textContent = msg;
    if (!state?.plan && el("welcomeError")) el("welcomeError").textContent = msg;
    return false;
  } finally {
    for (const button of pending) button.disabled = false;
    document.body.removeAttribute("aria-busy");
    busy = false;
  }
}

function confirmAction(title, detail, label, action) {
  el("title").textContent = title;
  el("detail").textContent = detail;
  el("yes").textContent = label;
  el("yes").onclick = () => { el("confirm").close(); action(); };
  el("confirm").showModal();
}
el("no").onclick = () => el("confirm").close();

let inviteParam = urlParams.get("invite") || "";
if (inviteParam) {
  history.replaceState(null, "", location.pathname);
  setAuthMode("login");
  if (el("joinBox")) el("joinBox").open = true;
  if (el("access")?.elements?.code) el("access").elements.code.value = inviteParam;
}
let resetToken = urlParams.get("reset") || "";
if (resetToken) {
  history.replaceState(null, "", location.pathname);
  el("welcomeCard").hidden = true;
  el("resetCard").hidden = false;
}
el("resetCancel").onclick = () => {
  resetToken = "";
  el("resetCard").hidden = true;
  el("welcomeCard").hidden = false;
};
el("resetForm").onsubmit = async e => {
  e.preventDefault();
  const phrase = el("resetPhrase").value;
  const confirmVal = el("resetConfirm").value;
  el("resetError").textContent = "";
  if (phrase.length < 8) { el("resetError").textContent = "Use at least 8 characters."; return; }
  if (phrase !== confirmVal) { el("resetError").textContent = "Passwords do not match."; return; }
  if (await send("completeRecovery", { token: resetToken, phrase })) {
    resetToken = "";
    el("resetForm").reset();
    el("resetCard").hidden = true;
    el("welcomeCard").hidden = false;
  } else {
    el("resetError").textContent = el("welcomeError")?.textContent || "Reset link invalid or expired.";
  }
};

el("forgotSend").onclick = async () => {
  const identifier = el("forgotInput").value.trim();
  const status = el("forgotStatus");
  if (!identifier) { status.textContent = "Enter your username, email, or mobile number."; return; }
  el("forgotSend").disabled = true;
  status.textContent = "Sending…";
  try {
    const res = await fetch("api", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ op: "requestRecovery", identifier })
    });
    status.textContent = res.ok
      ? "If an account matches, a 15-minute reset link has been emailed."
      : res.status === 429
        ? "Too many requests. Please wait five minutes."
        : "Could not send reset email right now. Please try again.";
  } catch {
    status.textContent = "Could not send reset email right now. Please try again.";
  } finally {
    el("forgotSend").disabled = false;
  }
};

el("recoveryEmailForm").onsubmit = async e => {
  e.preventDefault();
  const email = el("recoveryEmailInput").value.trim();
  const rawPhone = el("recoveryPhoneInput") ? el("recoveryPhoneInput").value.trim() : "";
  const status = el("recoveryEmailStatus");
  status.textContent = "";
  let cleanPh = rawPhone;
  if (rawPhone) {
    const parsed = phone.parsePhoneNumberFromString(rawPhone, { defaultCountry: homeCountry, extract: false });
    if (!parsed?.isPossible()) {
      status.textContent = "Check the mobile number and area code.";
      return;
    }
    cleanPh = parsed.number;
  }
  if (!email && !cleanPh) {
    status.textContent = "Enter an email address or mobile number.";
    return;
  }
  if (await send("setAccountContact", { email, phone: cleanPh })) {
    status.textContent = "Saved sign-in & recovery contact.";
  }
};

el("access").onsubmit = async e => {
  e.preventDefault();
  const action = e.submitter?.value || authMode;
  const nameInput = el("access").elements.name;
  nameInput.value = nameInput.value.trim();
  const fields = Object.fromEntries(new FormData(el("access")));
  if (action === "login") {
    fields.identifier = fields.name;
  }
  if (await send(action, fields)) el("access").reset();
};

el("invite").onsubmit = async e => {
  e.preventDefault();
  const payload = inviteFields(el("invite"));
  if (payload && await send("invite", payload)) el("invite").reset();
};

el("setupParent").onsubmit = async e => {
  e.preventDefault();
  const data = contactFields(e.target);
  if (data && await send("parentContact", { ...data, parent: state.user })) {
    el("myContactDetails").open = false;
  }
};

el("child").onsubmit = async e => {
  e.preventDefault();
  const fields = contactFields(e.target);
  if (fields) {
    const copyFrom = el("copyFromChild")?.value || "";
    if (copyFrom) fields.copyFrom = copyFrom;
    addChildOpen = false;
    if (await send("child", fields)) el("child").reset();
  }
};

el("hide").onclick = () => { el("notice").hidden = true; el("once").textContent = ""; };
el("logout").onclick = () => send("logout");
el("refresh").onclick = () => send("read");
el("cancelUnlock").onclick = () => el("unlock").close();
el("unlock").onclose = () => { el("unlockForm").reset(); el("unlockForm").onsubmit = null; };
el("link").onclick = () => send("link");
el("unlink").onclick = () => send("unlink");
el("erase").onclick = () => confirmAction(
  "Delete this family account?",
  "Permanently removes family settings and signs out every parent.",
  "Delete permanently",
  () => {
    send("erase", { phrase: el("verifyOwner").value });
    el("verifyOwner").value = "";
  }
);

el("subscribeMonthly").onclick = () => confirmAction(
  "Start monthly subscription?",
  "Unlimited kids phones (fair use) · $2.99/month. Cancel anytime to stop renewal; access continues through the end of your billing period.",
  "Start $2.99/month",
  () => send("subscribe", { interval: "monthly", accept: true })
);
el("subscribe").onclick = () => confirmAction(
  "Start annual subscription?",
  "Unlimited kids phones (fair use) · $19.99/year. Cancel anytime to stop renewal; access continues through the end of your billing period.",
  "Start $19.99/year",
  () => send("subscribe", { interval: "annual", accept: true })
);
if (el("restorePlayWeb")) {
  el("restorePlayWeb").onclick = async () => {
    await send("read");
    if (state?.planLicensed) {
      el("activity").textContent = "Active subscription verified (" + (state.planOwner || state.user) + ").";
    } else {
      confirmAction(
        "Restore Google Play Purchase",
        "If you subscribed through Google Play, open the Family Phone app on your Android phone (signed in as " + (state?.user || "your parent account") + ") and tap Settings → Restore Purchase to link your Play Store receipt immediately.",
        "Got it",
        () => {}
      );
    }
  };
}
el("stop").onclick = () => send("stop_renewal");
el("cancel").onclick = async () => {
  if (!await send("read") || !state.available) return;
  const quote = state.quote;
  confirmAction(
    "Cancel your subscription?",
    "Access ends immediately and connected child phones turn off Child Lock and return to normal on their next sync. Prorated refund: " + money(quote) + ".",
    "Cancel and refund " + money(quote),
    async () => {
      if (!await send("cancel", { quote })) {
        await send("read");
        el("error").textContent = "Check your subscription status and current refund before retrying.";
      }
    }
  );
};

el("export").onclick = async () => {
  if (!await send("export", { archivePhrase: el("archivePhrase").value }) || !state.action?.archive) return;
  el("archivePhrase").value = "";
  const archive = state.action.archive;
  delete state.action.archive;
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([archive], { type: "application/octet-stream" }));
  link.download = "family.kpf";
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
};
el("import").onclick = async () => {
  const file = el("archive").files[0];
  if (!file || file.size > 1450000) { el("error").textContent = "Choose a Family Phone backup under 1.45 MB."; return; }
  if (await send("import", { archive: await file.text(), archivePhrase: el("archivePhrase").value })) {
    el("archivePhrase").value = "";
    el("archive").value = "";
    tab("family");
  }
};

function append(parent, kind, text) {
  const node = document.createElement(kind);
  node.textContent = text;
  parent.append(node);
  return node;
}
function control(parent, text, action, className = "") {
  const button = append(parent, "button", text);
  button.type = "button";
  if (className) button.className = className;
  button.onclick = action;
  return button;
}

enhanceAllSelects();
setAuthMode(localStorage.getItem("fpHasSignedIn") ? "login" : "login");
tab(currentTab);
send("read");
