"use strict";

(() => {
  const OWNER_COMPONENT = "app.familyphone/org.kidsphone.agent.Admin";
  const ADB_CLASS = 0xff;
  const ADB_SUBCLASS = 0x42;
  const ADB_PROTOCOL = 0x01;
  const ADB_VERSION = 0x01000001;
  const ADB_MAXDATA = 256 * 1024;
  const CMD_CNXN = 0x4e584e43;
  const CMD_AUTH = 0x48545541;
  const CMD_OPEN = 0x4e45504f;
  const CMD_OKAY = 0x59414b4f;
  const CMD_WRTE = 0x45545257;
  const CMD_CLSE = 0x45534c43;
  const AUTH_TOKEN = 1;
  const AUTH_SIGNATURE = 2;
  const AUTH_RSAPUBLICKEY = 3;

  const el = id => document.getElementById(id);
  const encoder = new TextEncoder();
  const decoder = new TextDecoder();

  // Load 6-tap Welcome-screen Device Owner QR independently of WebUSB (works on iPhone Safari, tablets, and desktops)
  const freshQrBox = el("freshResetQrBox");
  const freshQrImg = el("freshResetQrImg");
  if (freshQrBox && freshQrImg) {
    fetch("/api/provisioning-status", { credentials: "same-origin" })
      .then(r => (r.ok ? r.json() : null))
      .then(info => {
        if (info && info.available) {
          freshQrImg.src = "/api/provisioning-qr.svg";
          freshQrBox.hidden = false;
        }
      })
      .catch(() => {});
  }

  function b64UrlToBigInt(b64u) {
    const b64 = b64u.replace(/-/g, "+").replace(/_/g, "/");
    const padded = b64 + "=".repeat((4 - (b64.length % 4)) % 4);
    const bin = atob(padded);
    let hex = "";
    for (let i = 0; i < bin.length; i++) hex += bin.charCodeAt(i).toString(16).padStart(2, "0");
    return BigInt("0x" + (hex || "0"));
  }

  function modPow(base, exp, mod) {
    let result = 1n;
    let b = ((base % mod) + mod) % mod;
    let e = exp;
    while (e > 0n) {
      if (e & 1n) result = (result * b) % mod;
      e >>= 1n;
      b = (b * b) % mod;
    }
    return result;
  }

  function modInv(a, m) {
    let t = 0n, newT = 1n;
    let r = m, newR = ((a % m) + m) % m;
    while (newR !== 0n) {
      const q = r / newR;
      [t, newT] = [newT, t - q * newT];
      [r, newR] = [newR, r - q * newR];
    }
    if (r > 1n) throw new Error("Key modulus is not invertible.");
    return t < 0n ? t + m : t;
  }

  function bigIntToLeU32(value, words, view, byteOffset) {
    let v = value;
    for (let i = 0; i < words; i++) {
      view.setUint32(byteOffset + i * 4, Number(v & 0xffffffffn), true);
      v >>= 32n;
    }
  }

  function bytesToBase64(bytes) {
    let s = "";
    for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
    return btoa(s);
  }

  async function createAdbKey() {
    const pair = await crypto.subtle.generateKey(
      { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-1" },
      true,
      ["sign"],
    );
    const jwk = await crypto.subtle.exportKey("jwk", pair.publicKey);
    const n = b64UrlToBigInt(jwk.n);
    const base32 = 1n << 32n;
    const n0 = n & 0xffffffffn;
    const n0Inv = (base32 - modInv(n0, base32)) & 0xffffffffn;
    const rr = modPow(1n << 2048n, 2n, n);

    const buf = new ArrayBuffer(524);
    const view = new DataView(buf);
    view.setUint32(0, 64, true); // RSANUMWORDS for 2048-bit key
    view.setUint32(4, Number(n0Inv), true);
    bigIntToLeU32(n, 64, view, 8);
    bigIntToLeU32(rr, 64, view, 264);
    view.setUint32(520, 65537, true);
    const pubPayload = bytesToBase64(new Uint8Array(buf)) + " familyphone-setup\0";
    return { privateKey: pair.privateKey, pubPayload };
  }

  function adbChecksum(data) {
    let sum = 0;
    for (let i = 0; i < data.length; i++) sum = (sum + data[i]) >>> 0;
    return sum;
  }

  class AdbUsbClient {
    constructor(device) {
      this.device = device;
      this.epIn = 0;
      this.epOut = 0;
      this.nextLocalId = 1;
    }

    async open() {
      await this.device.open();
      if (!this.device.configuration) await this.device.selectConfiguration(1);
      let found = null;
      for (const iface of this.device.configuration.interfaces) {
        for (const alt of iface.alternates) {
          if (alt.interfaceClass === ADB_CLASS && alt.interfaceSubclass === ADB_SUBCLASS && alt.interfaceProtocol === ADB_PROTOCOL) {
            found = { iface, alt };
            break;
          }
        }
        if (found) break;
      }
      if (!found) throw new Error("USB debugging interface was not found on this phone.");
      await this.device.claimInterface(found.iface.interfaceNumber);
      for (const ep of found.alt.endpoints) {
        if (ep.type === "bulk" && ep.direction === "in") this.epIn = ep.endpointNumber;
        if (ep.type === "bulk" && ep.direction === "out") this.epOut = ep.endpointNumber;
      }
      if (!this.epIn || !this.epOut) throw new Error("Could not find USB bulk endpoints.");
    }

    async send(cmd, arg0, arg1, dataBytes) {
      const payload = dataBytes || new Uint8Array(0);
      const header = new ArrayBuffer(24);
      const hv = new DataView(header);
      hv.setUint32(0, cmd, true);
      hv.setUint32(4, arg0, true);
      hv.setUint32(8, arg1, true);
      hv.setUint32(12, payload.length, true);
      hv.setUint32(16, adbChecksum(payload), true);
      hv.setUint32(20, (cmd ^ 0xffffffff) >>> 0, true);
      await this.device.transferOut(this.epOut, header);
      if (payload.length > 0) await this.device.transferOut(this.epOut, payload);
    }

    async readExact(len) {
      const out = new Uint8Array(len);
      let offset = 0;
      while (offset < len) {
        const res = await this.device.transferIn(this.epIn, len - offset);
        if (res.status !== "ok" || !res.data) throw new Error("USB connection interrupted.");
        out.set(new Uint8Array(res.data.buffer, res.data.byteOffset, res.data.byteLength), offset);
        offset += res.data.byteLength;
      }
      return out;
    }

    async recv() {
      const hBytes = await this.readExact(24);
      const hv = new DataView(hBytes.buffer, hBytes.byteOffset, 24);
      const cmd = hv.getUint32(0, true);
      const arg0 = hv.getUint32(4, true);
      const arg1 = hv.getUint32(8, true);
      const len = hv.getUint32(12, true);
      const data = len > 0 ? await this.readExact(len) : new Uint8Array(0);
      return { cmd, arg0, arg1, data };
    }

    async connect(onPrompt) {
      const key = await createAdbKey();
      await this.send(CMD_CNXN, ADB_VERSION, ADB_MAXDATA, encoder.encode("host::features=stat_v2\0"));
      let sentPub = false;
      for (let i = 0; i < 8; i++) {
        const msg = await this.recv();
        if (msg.cmd === CMD_CNXN) return;
        if (msg.cmd === CMD_AUTH && msg.arg0 === AUTH_TOKEN) {
          if (!sentPub) {
            const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key.privateKey, msg.data));
            await this.send(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
            sentPub = true;
            if (onPrompt) onPrompt();
            await this.send(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, encoder.encode(key.pubPayload));
          }
        }
      }
      throw new Error("Connection was not approved on the phone. Tap Allow when prompted and try again.");
    }

    async shell(command) {
      const localId = this.nextLocalId++;
      await this.send(CMD_OPEN, localId, 0, encoder.encode("shell:" + command + "\0"));
      let remoteId = 0;
      const chunks = [];
      while (true) {
        const msg = await this.recv();
        if (msg.arg1 !== localId && msg.cmd !== CMD_CLSE) continue;
        if (msg.cmd === CMD_OKAY) {
          remoteId = msg.arg0;
        } else if (msg.cmd === CMD_WRTE) {
          if (!remoteId) remoteId = msg.arg0;
          chunks.push(msg.data);
          await this.send(CMD_OKAY, localId, remoteId);
        } else if (msg.cmd === CMD_CLSE) {
          if (msg.arg0 && msg.arg1 === localId) {
            await this.send(CMD_CLSE, localId, msg.arg0);
            break;
          }
        }
      }
      let total = 0;
      for (const c of chunks) total += c.length;
      const merged = new Uint8Array(total);
      let pos = 0;
      for (const c of chunks) {
        merged.set(c, pos);
        pos += c.length;
      }
      return decoder.decode(merged);
    }

    async close() {
      try { await this.device.close(); } catch (_) {}
    }
  }

  function parseAccountTypes(dumpsysOutput) {
    const counts = new Map();
    const re = /Account\s*\{[^}]*\btype=([^,}\s]+)/g;
    let m;
    while ((m = re.exec(dumpsysOutput)) !== null) {
      const type = m[1];
      counts.set(type, (counts.get(type) || 0) + 1);
    }
    return counts;
  }

  function friendlyAccountType(type) {
    if (type === "com.google") return "Google account";
    if (type.includes("samsung") || type === "com.osp.app.signin") return "Samsung account";
    if (type.includes("microsoft") || type.includes("outlook")) return "Microsoft account";
    return type;
  }

  function countExtraUsers(usersOutput) {
    const lines = usersOutput.split("\n").filter(l => /UserInfo\{/.test(l));
    return Math.max(0, lines.length - 1);
  }

  const connectBtn = el("usbConnectBtn");
  if (!connectBtn) return;

  const statusBox = el("usbStatus");
  const detailsBox = el("usbDetails");
  const accountsPanel = el("usbAccountsPanel");
  const accountsList = el("usbAccountsList");
  const openAccountsBtn = el("usbOpenAccountsBtn");
  const donePanel = el("usbDonePanel");
  const addAccountBtn = el("usbAddAccountBtn");
  const launchAppBtn = el("usbLaunchAppBtn");
  const checkAgainBtn = el("usbCheckAgainBtn");
  const unsupportedBox = el("usbUnsupported");
  const mobileNotice = el("usbMobileNotice");
  const copyLinkBtn = el("usbCopyLinkBtn");
  const isMobileBrowser = /Android|iPhone|iPad|iPod/i.test(navigator.userAgent || "");

  let client = null;
  let pollTimer = null;

  function stopPolling() {
    if (pollTimer) {
      clearInterval(pollTimer);
      pollTimer = null;
    }
  }

  function setStatus(text, tone = "info") {
    statusBox.hidden = !text;
    statusBox.textContent = text;
    statusBox.className = tone === "ok" ? "nextStepsReady" : tone === "warn" ? "warning" : "appStoreNote";
  }

  function showDetails(text) {
    detailsBox.hidden = !text;
    detailsBox.textContent = text;
  }

  function renderDone(message) {
    stopPolling();
    accountsPanel.hidden = true;
    checkAgainBtn.hidden = true;
    donePanel.hidden = false;
    setStatus(message, "ok");
    showDetails("");
  }

  async function bootstrapPhoneGrants(adb) {
    const commands = [
      "appops set app.familyphone SCHEDULE_EXACT_ALARM allow",
      "appops set app.familyphone WRITE_SETTINGS allow",
      "pm grant app.familyphone android.permission.READ_PHONE_STATE",
      "pm grant app.familyphone android.permission.POST_NOTIFICATIONS",
      "pm grant app.familyphone android.permission.ACCESS_COARSE_LOCATION",
      "pm grant app.familyphone android.permission.ACCESS_FINE_LOCATION",
      "pm grant app.familyphone android.permission.ACCESS_BACKGROUND_LOCATION",
      "pm grant app.familyphone android.permission.CAMERA",
      "pm grant app.familyphone android.permission.BLUETOOTH_CONNECT",
      "pm enable app.familyphone/org.kidsphone.launcher.Home",
      "dumpsys deviceidle whitelist +app.familyphone",
    ];
    let ok = 0;
    for (const cmd of commands) {
      try {
        await adb.shell(cmd);
        ok++;
      } catch (_) {}
    }
    return { ok, total: commands.length };
  }

  async function evaluateAndEnroll() {
    if (!client) return;
    const owners = await client.shell("dpm list-owners");
    if (owners.includes("app.familyphone")) {
      setStatus("Bootstrapping permissions, alarms, and kiosk protection…", "info");
      const boot = await bootstrapPhoneGrants(client);
      renderDone("✓ Durable Kiosk Mode is enabled! Permissions, alarms, and kiosk protection bootstrapped (" + boot.ok + "/" + boot.total + ").");
      return;
    }

    const installed = await client.shell("pm path app.familyphone");
    if (!installed.includes("package:")) {
      accountsPanel.hidden = true;
      donePanel.hidden = true;
      checkAgainBtn.hidden = false;
      setStatus("Install Family Phone on this child's phone first, then click Check again.", "warn");
      return;
    }

    const usersOut = await client.shell("pm list users");
    const extraUsers = countExtraUsers(usersOut);
    if (extraUsers > 0) {
      accountsPanel.hidden = false;
      donePanel.hidden = true;
      checkAgainBtn.hidden = false;
      accountsList.replaceChildren();
      const li = document.createElement("li");
      li.textContent = extraUsers + " additional Android user/profile(s) must be removed in Settings → System → Multiple users.";
      accountsList.appendChild(li);
      setStatus("Remove the extra Android user/profile on the phone to continue. Zero main apps or photos are deleted.", "warn");
      return;
    }

    const accountsOut = await client.shell("dumpsys account");
    const accountTypes = parseAccountTypes(accountsOut);
    let totalAccounts = 0;
    for (const c of accountTypes.values()) totalAccounts += c;

    if (totalAccounts > 0) {
      donePanel.hidden = true;
      checkAgainBtn.hidden = false;
      accountsPanel.hidden = false;
      accountsList.replaceChildren();
      for (const [type, count] of accountTypes.entries()) {
        const li = document.createElement("li");
        li.textContent = count + " × " + friendlyAccountType(type);
        accountsList.appendChild(li);
      }
      setStatus("Temporarily remove " + totalAccounts + " signed-in account(s) on the phone. No apps or photos are deleted — this page enrolls automatically the second they are removed.", "warn");
      if (!pollTimer) {
        pollTimer = setInterval(async () => {
          try {
            const nextOut = await client.shell("dumpsys account");
            const nextTypes = parseAccountTypes(nextOut);
            let left = 0;
            for (const c of nextTypes.values()) left += c;
            if (left === 0) {
              stopPolling();
              await evaluateAndEnroll();
            } else {
              accountsList.replaceChildren();
              for (const [type, count] of nextTypes.entries()) {
                const li = document.createElement("li");
                li.textContent = count + " × " + friendlyAccountType(type);
                accountsList.appendChild(li);
              }
              setStatus("Watching phone… " + left + " account(s) left to remove before automatic enrollment starts.", "warn");
            }
          } catch (_) {
            stopPolling();
          }
        }, 2500);
      }
      return;
    }

    stopPolling();
    accountsPanel.hidden = true;
    setStatus("Enabling Durable Kiosk Mode…", "info");
    const result = await client.shell("dpm set-device-owner " + OWNER_COMPONENT);
    const verify = await client.shell("dpm list-owners");
    if (verify.includes("app.familyphone")) {
      setStatus("Bootstrapping permissions, alarms, and kiosk protection…", "info");
      const boot = await bootstrapPhoneGrants(client);
      renderDone("✓ Durable Kiosk Mode enabled and permissions, alarms, and kiosk protection bootstrapped (" + boot.ok + "/" + boot.total + ")! You can now sign the child's Google account right back in.");
    } else {
      checkAgainBtn.hidden = false;
      setStatus("Android blocked enrollment. Check the details below and click Check again.", "warn");
      showDetails(result.trim() || "No error details returned by Android.");
    }
  }

  if (isMobileBrowser) {
    connectBtn.hidden = true;
    if (mobileNotice) mobileNotice.hidden = false;
    if (copyLinkBtn) {
      copyLinkBtn.onclick = async () => {
        try {
          await navigator.clipboard.writeText("https://familyphone.app/setup");
          copyLinkBtn.textContent = "Copied https://familyphone.app/setup";
        } catch (_) {
          copyLinkBtn.textContent = "https://familyphone.app/setup";
        }
      };
    }
    return;
  }

  if (!navigator.usb) {
    connectBtn.disabled = true;
    unsupportedBox.hidden = false;
    return;
  }

  connectBtn.onclick = async () => {
    stopPolling();
    if (client) {
      await client.close();
      client = null;
    }
    try {
      const device = await navigator.usb.requestDevice({
        filters: [{ classCode: ADB_CLASS, subclassCode: ADB_SUBCLASS, protocolCode: ADB_PROTOCOL }],
      });
      setStatus("Connecting… If the phone asks \"Allow USB debugging?\", tap Allow.", "info");
      showDetails("");
      client = new AdbUsbClient(device);
      await client.open();
      await client.connect(() => {
        setStatus("Tap Allow on the child's phone screen (\"Allow USB debugging?\") to finish connecting.", "info");
      });
      await evaluateAndEnroll();
    } catch (err) {
      const msg = err && err.message ? err.message : "Could not connect to the phone.";
      const lower = msg.toLowerCase();
      if (lower.includes("no device selected")) {
        return;
      }
      if (lower.includes("claiminterface") || lower.includes("unable to claim")) {
        setStatus("Another app on this computer (such as Samsung Smart Switch, Android Studio, another browser tab, or a background USB tool) is already connected to this phone. Close it — or unplug and replug the USB cable — then click Connect child's phone again.", "warn");
      } else {
        setStatus(msg, "warn");
      }
    }
  };

  checkAgainBtn.onclick = async () => {
    try {
      await evaluateAndEnroll();
    } catch (err) {
      setStatus(err && err.message ? err.message : "Connection lost. Click Connect child's phone to reconnect.", "warn");
    }
  };

  openAccountsBtn.onclick = async () => {
    if (!client) return;
    try {
      await client.shell("am start -a android.settings.SYNC_SETTINGS");
    } catch (_) {}
  };

  addAccountBtn.onclick = async () => {
    if (!client) return;
    try {
      await client.shell("am start -a android.settings.ADD_ACCOUNT_SETTINGS");
    } catch (_) {}
  };

  launchAppBtn.onclick = async () => {
    if (!client) return;
    try {
      await client.shell("am start -n app.familyphone/.EntryActivity");
    } catch (_) {}
  };
})();
