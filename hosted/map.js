"use strict";

/* Interactive All-Kids Slippy-Tile Map + Synchronized Video-Scrub History Replay */
window.FamilyMap = (() => {
  const CHILD_PALETTE = [
    "#004541", // Deep Teal
    "#c2410c", // Terracotta
    "#1d4ed8", // Cobalt
    "#7e22ce", // Plum
    "#be123c", // Crimson
    "#15803d"  // Forest
  ];

  const TILE_SIZE = 256;
  const MIN_ZOOM = 3;
  const MAX_ZOOM = 18;
  const tileCache = new Map();

  let canvas = null;
  let ctx = null;
  let initialized = false;
  let latestSnapshot = null;

  // Viewport state (center lat/lon + integer/fractional zoom)
  let centerLat = 39.8283;
  let centerLon = -98.5795;
  let zoom = 4;
  let hasAutoFramed = false;

  // History & Scrubber state
  let rangeHours = 24;
  let historyStartAt = 0;
  let historyEndAt = 0;
  let tracks = {}; // { child: [[at, lat, lon, acc, speed, battery], ...] }
  let isLiveMode = true;
  let scrubAt = 0;
  let isPlaying = false;
  let playSpeed = 1; // 1 => 60x real-time, 5 => 300x, 20 => 1200x
  let playRafId = null;
  let lastFrameMs = 0;
  let focusedChild = null;
  let loadingHistory = false;
  let sendApiFn = null;
  let formatTimeFn = null;

  function childColor(kids, child) {
    const idx = Math.max(0, kids.indexOf(child));
    return CHILD_PALETTE[idx % CHILD_PALETTE.length];
  }

  function lonToWorldX(lon, z) {
    return ((lon + 180) / 360) * TILE_SIZE * Math.pow(2, z);
  }

  function latToWorldY(lat, z) {
    const clamped = Math.max(-85.0511, Math.min(85.0511, lat));
    const rad = (clamped * Math.PI) / 180;
    return ((1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2) * TILE_SIZE * Math.pow(2, z);
  }

  function worldXToLon(wx, z) {
    return (wx / (TILE_SIZE * Math.pow(2, z))) * 360 - 180;
  }

  function worldYToLat(wy, z) {
    const n = Math.PI - (2 * Math.PI * wy) / (TILE_SIZE * Math.pow(2, z));
    return (180 / Math.PI) * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)));
  }

  function getTileImage(z, x, y) {
    const maxTile = Math.pow(2, z);
    const wrappedX = ((x % maxTile) + maxTile) % maxTile;
    if (y < 0 || y >= maxTile) return null;
    const key = z + "/" + wrappedX + "/" + y;
    if (tileCache.has(key)) return tileCache.get(key);
    const img = new Image();
    const entry = { img, loaded: false, failed: false };
    tileCache.set(key, entry);
    if (tileCache.size > 360) {
      const oldest = tileCache.keys().next().value;
      tileCache.delete(oldest);
    }
    img.onload = () => {
      entry.loaded = true;
      requestDraw();
    };
    img.onerror = () => {
      entry.failed = true;
    };
    img.src = "/api/tiles/" + z + "/" + wrappedX + "/" + y + ".png?v=2";
    return entry;
  }

  function interpolatePosition(points, targetAt) {
    if (!points || !points.length) return null;
    if (targetAt <= points[0][0]) {
      const p = points[0];
      return { lat: p[1], lon: p[2], at: p[0], acc: p[3] || 0, speed: p[4] || 0, battery: p[5] ?? -1 };
    }
    const last = points[points.length - 1];
    if (targetAt >= last[0]) {
      return { lat: last[1], lon: last[2], at: last[0], acc: last[3] || 0, speed: last[4] || 0, battery: last[5] ?? -1 };
    }
    let lo = 0;
    let hi = points.length - 1;
    while (lo + 1 < hi) {
      const mid = (lo + hi) >> 1;
      if (points[mid][0] <= targetAt) lo = mid;
      else hi = mid;
    }
    const a = points[lo];
    const b = points[hi];
    const span = b[0] - a[0];
    if (span <= 0 || span > 2700) {
      // Gap > 45 min: hold at last known point rather than drawing an artificial straight line across hours
      return { lat: a[1], lon: a[2], at: a[0], acc: a[3] || 0, speed: a[4] || 0, battery: a[5] ?? -1 };
    }
    const t = Math.max(0, Math.min(1, (targetAt - a[0]) / span));
    return {
      lat: a[1] + (b[1] - a[1]) * t,
      lon: a[2] + (b[2] - a[2]) * t,
      at: Math.round(targetAt),
      acc: Math.round((a[3] || 0) * (1 - t) + (b[3] || 0) * t),
      speed: (a[4] || 0) * (1 - t) + (b[4] || 0) * t,
      battery: t < 0.5 ? (a[5] ?? -1) : (b[5] ?? -1)
    };
  }

  function currentPositions(kids) {
    const out = new Map();
    const latest = latestSnapshot?.latestLocations || {};
    for (const child of kids) {
      const pts = tracks[child] || [];
      if (isLiveMode) {
        if (latest[child]) {
          out.set(child, latest[child]);
        } else if (pts.length) {
          const p = pts[pts.length - 1];
          out.set(child, { lat: p[1], lon: p[2], at: p[0], acc: p[3] || 0, speed: p[4] || 0, battery: p[5] ?? -1 });
        }
      } else {
        const interp = interpolatePosition(pts, scrubAt);
        if (interp) out.set(child, interp);
        else if (latest[child] && latest[child].at <= scrubAt) out.set(child, latest[child]);
      }
    }
    return out;
  }

  function fitAllBounds() {
    if (!canvas) return;
    const kids = Object.keys(latestSnapshot?.children || {});
    const coords = [];
    for (const child of kids) {
      if (focusedChild && child !== focusedChild) continue;
      const pts = tracks[child] || [];
      for (const p of pts) coords.push([p[1], p[2]]);
      const latInfo = latestSnapshot?.latestLocations?.[child];
      if (latInfo) coords.push([latInfo.lat, latInfo.lon]);
    }
    if (!coords.length) return;
    let minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
    for (const [la, lo] of coords) {
      if (la < minLat) minLat = la;
      if (la > maxLat) maxLat = la;
      if (lo < minLon) minLon = lo;
      if (lo > maxLon) maxLon = lo;
    }
    centerLat = (minLat + maxLat) / 2;
    centerLon = (minLon + maxLon) / 2;
    const rect = canvas.getBoundingClientRect();
    const w = Math.max(260, rect.width - 90);
    const h = Math.max(220, rect.height - 90);
    if (Math.abs(maxLat - minLat) < 0.0008 && Math.abs(maxLon - minLon) < 0.0008) {
      zoom = 15;
    } else {
      let bestZ = 15;
      for (let z = 16; z >= MIN_ZOOM; z--) {
        const dx = Math.abs(lonToWorldX(maxLon, z) - lonToWorldX(minLon, z));
        const dy = Math.abs(latToWorldY(minLat, z) - latToWorldY(maxLat, z));
        if (dx <= w && dy <= h) {
          bestZ = z;
          break;
        }
      }
      zoom = bestZ;
    }
    hasAutoFramed = true;
    requestDraw();
  }

  let drawQueued = false;
  function requestDraw() {
    if (drawQueued) return;
    drawQueued = true;
    requestAnimationFrame(() => {
      drawQueued = false;
      draw();
    });
  }

  function formatStamp(sec) {
    if (!sec) return "—";
    if (formatTimeFn) return formatTimeFn(sec);
    return new Date(sec * 1000).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });
  }

  function draw() {
    if (!canvas || !ctx || document.getElementById("map")?.hidden) return;
    const rect = canvas.getBoundingClientRect();
    const width = Math.max(280, Math.floor(rect.width));
    const height = Math.max(300, Math.floor(rect.height));
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    if (canvas.width !== Math.floor(width * dpr) || canvas.height !== Math.floor(height * dpr)) {
      canvas.width = Math.floor(width * dpr);
      canvas.height = Math.floor(height * dpr);
    }
    ctx.save();
    ctx.scale(dpr, dpr);

    // Subtle map ground
    ctx.fillStyle = "#e8efed";
    ctx.fillRect(0, 0, width, height);

    const z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, Math.round(zoom)));
    const centerWx = lonToWorldX(centerLon, z);
    const centerWy = latToWorldY(centerLat, z);
    const leftWx = centerWx - width / 2;
    const topWy = centerWy - height / 2;

    const minTx = Math.floor(leftWx / TILE_SIZE);
    const maxTx = Math.floor((leftWx + width) / TILE_SIZE);
    const minTy = Math.floor(topWy / TILE_SIZE);
    const maxTy = Math.floor((topWy + height) / TILE_SIZE);

    let anyTileLoaded = false;
    for (let tx = minTx; tx <= maxTx; tx++) {
      for (let ty = minTy; ty <= maxTy; ty++) {
        const entry = getTileImage(z, tx, ty);
        const dx = Math.round(tx * TILE_SIZE - leftWx);
        const dy = Math.round(ty * TILE_SIZE - topWy);
        if (entry && entry.loaded) {
          ctx.drawImage(entry.img, dx, dy, TILE_SIZE, TILE_SIZE);
          anyTileLoaded = true;
        }
      }
    }

    if (!anyTileLoaded) {
      // Clean cartographic grid while tiles load or offline
      ctx.strokeStyle = "rgba(0, 69, 65, 0.08)";
      ctx.lineWidth = 1;
      for (let gx = 0; gx < width; gx += 40) {
        ctx.beginPath(); ctx.moveTo(gx, 0); ctx.lineTo(gx, height); ctx.stroke();
      }
      for (let gy = 0; gy < height; gy += 40) {
        ctx.beginPath(); ctx.moveTo(0, gy); ctx.lineTo(width, gy); ctx.stroke();
      }
    }

    const kids = Object.keys(latestSnapshot?.children || {});
    const toScreen = (la, lo) => [lonToWorldX(lo, z) - leftWx, latToWorldY(la, z) - topWy];
    const cutoffAt = isLiveMode ? Infinity : scrubAt;

    // 0. Draw enabled school geofence boundaries
    const schoolZones = latestSnapshot?.schoolZones || {};
    for (const [zChild, zone] of Object.entries(schoolZones)) {
      if (!zone || !zone.enabled) continue;
      if (focusedChild && focusedChild !== zChild) continue;
      if (!Number.isFinite(zone.lat) || !Number.isFinite(zone.lon) || (zone.lat === 0 && zone.lon === 0)) continue;
      const [zx, zy] = toScreen(zone.lat, zone.lon);
      if (zx < -260 || zx > width + 260 || zy < -260 || zy > height + 260) continue;
      const metersPerPx = (156543.03392 * Math.cos((zone.lat * Math.PI) / 180)) / Math.pow(2, z);
      const radiusPx = Math.min(240, Math.max(14, (zone.radiusMeters || 250) / Math.max(0.1, metersPerPx)));
      ctx.save();
      ctx.fillStyle = "rgba(217, 119, 6, 0.12)";
      ctx.beginPath();
      ctx.arc(zx, zy, radiusPx, 0, Math.PI * 2);
      ctx.fill();
      ctx.strokeStyle = "#d97706";
      ctx.lineWidth = 2;
      ctx.setLineDash([7, 6]);
      ctx.stroke();
      ctx.setLineDash([]);
      ctx.fillStyle = "#92400e";
      ctx.font = "600 10.5px system-ui, -apple-system, sans-serif";
      ctx.textAlign = "center";
      ctx.textBaseline = "top";
      ctx.fillText(zone.label || "School", zx, zy + radiusPx + 4);
      ctx.restore();
    }

    // 1. Draw historical movement polylines for each child
    for (const child of kids) {
      const pts = tracks[child] || [];
      if (pts.length < 2) continue;
      const color = childColor(kids, child);

      // Full route (soft dashed preview when scrubbing)
      if (!isLiveMode) {
        ctx.save();
        ctx.strokeStyle = color;
        ctx.globalAlpha = 0.26;
        ctx.lineWidth = 2.5;
        ctx.setLineDash([5, 5]);
        ctx.beginPath();
        pts.forEach((p, i) => {
          const [sx, sy] = toScreen(p[1], p[2]);
          if (i === 0) ctx.moveTo(sx, sy);
          else ctx.lineTo(sx, sy);
        });
        ctx.stroke();
        ctx.restore();
      }

      // Traveled route up to scrub playhead (or full route in Live mode)
      ctx.save();
      ctx.strokeStyle = color;
      ctx.globalAlpha = focusedChild && focusedChild !== child ? 0.35 : 0.88;
      ctx.lineWidth = 4;
      ctx.lineJoin = "round";
      ctx.lineCap = "round";
      ctx.beginPath();
      let started = false;
      for (let i = 0; i < pts.length; i++) {
        const p = pts[i];
        if (p[0] > cutoffAt) break;
        const [sx, sy] = toScreen(p[1], p[2]);
        if (!started) {
          ctx.moveTo(sx, sy);
          started = true;
        } else {
          ctx.lineTo(sx, sy);
        }
      }
      if (!isLiveMode && started) {
        const cur = interpolatePosition(pts, scrubAt);
        if (cur) {
          const [cx, cy] = toScreen(cur.lat, cur.lon);
          ctx.lineTo(cx, cy);
        }
      }
      if (started) ctx.stroke();

      // Waypoint breadcrumbs
      ctx.fillStyle = "#ffffff";
      ctx.lineWidth = 2;
      for (let i = 0; i < pts.length; i++) {
        if (pts[i][0] > cutoffAt) break;
        if (pts.length > 40 && i % Math.ceil(pts.length / 40) !== 0 && i !== pts.length - 1) continue;
        const [sx, sy] = toScreen(pts[i][1], pts[i][2]);
        ctx.beginPath();
        ctx.arc(sx, sy, 3.2, 0, Math.PI * 2);
        ctx.fill();
        ctx.stroke();
      }
      ctx.restore();
    }

    // 2. Draw child markers & callout pills
    const positions = currentPositions(kids);
    for (const child of kids) {
      const pos = positions.get(child);
      if (!pos) continue;
      const color = childColor(kids, child);
      const [sx, sy] = toScreen(pos.lat, pos.lon);
      if (sx < -120 || sx > width + 120 || sy < -120 || sy > height + 120) continue;

      // Accuracy halo
      if (pos.acc > 0) {
        const metersPerPx = (156543.03392 * Math.cos((pos.lat * Math.PI) / 180)) / Math.pow(2, z);
        const radiusPx = Math.min(90, Math.max(18, pos.acc / Math.max(0.1, metersPerPx)));
        ctx.save();
        ctx.fillStyle = color;
        ctx.globalAlpha = 0.13;
        ctx.beginPath();
        ctx.arc(sx, sy, radiusPx, 0, Math.PI * 2);
        ctx.fill();
        ctx.restore();
      }

      // Pin shadow & circle
      ctx.save();
      ctx.shadowColor = "rgba(15, 29, 28, 0.28)";
      ctx.shadowBlur = 10;
      ctx.shadowOffsetY = 3;
      ctx.fillStyle = color;
      ctx.beginPath();
      ctx.arc(sx, sy, 17, 0, Math.PI * 2);
      ctx.fill();
      ctx.shadowColor = "transparent";
      ctx.lineWidth = 3;
      ctx.strokeStyle = "#ffffff";
      ctx.stroke();

      // Child initial
      ctx.fillStyle = "#ffffff";
      ctx.font = "700 14px system-ui, -apple-system, sans-serif";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText((child[0] || "?").toUpperCase(), sx, sy + 0.5);

      // Callout label pill above marker
      const batTxt = pos.battery >= 0 ? " · " + pos.battery + "%" : "";
      const label = child + " · " + formatStamp(pos.at) + batTxt;
      ctx.font = "600 11.5px system-ui, -apple-system, sans-serif";
      const tw = ctx.measureText(label).width;
      const pw = tw + 18;
      const ph = 24;
      const px = sx - pw / 2;
      const py = sy - 46;
      ctx.fillStyle = "rgba(20, 29, 28, 0.88)";
      ctx.beginPath();
      ctx.roundRect(px, py, pw, ph, 12);
      ctx.fill();
      ctx.fillStyle = "#ffffff";
      ctx.fillText(label, sx, py + ph / 2 + 0.5);
      ctx.restore();
    }

    // Attribution watermark
    ctx.fillStyle = "rgba(255,255,255,0.82)";
    ctx.fillRect(width - 172, height - 20, 172, 20);
    ctx.fillStyle = "#475553";
    ctx.font = "500 10px system-ui, sans-serif";
    ctx.textAlign = "right";
    ctx.textBaseline = "middle";
    ctx.fillText("© OpenStreetMap · CARTO", width - 8, height - 10);

    ctx.restore();

    const emptyOverlay = document.getElementById("mapEmptyOverlay");
    if (emptyOverlay) {
      emptyOverlay.hidden = positions.size > 0;
    }
    syncScrubberUi(kids, positions);
  }

  function effectiveTimelineBounds() {
    let minT = Infinity;
    let maxT = -Infinity;
    for (const pts of Object.values(tracks)) {
      if (pts && pts.length) {
        if (pts[0][0] < minT) minT = pts[0][0];
        if (pts[pts.length - 1][0] > maxT) maxT = pts[pts.length - 1][0];
      }
    }
    const nowSec = Math.floor(Date.now() / 1000);
    if (!Number.isFinite(minT) || !Number.isFinite(maxT)) {
      return [nowSec - rangeHours * 3600, nowSec];
    }
    const start = Math.min(minT, maxT - 300);
    const end = Math.max(maxT, nowSec);
    return [start, end];
  }

  function syncScrubberUi(kids, positions) {
    const modePill = document.getElementById("mapModePill");
    const timeLabel = document.getElementById("mapScrubTimestamp");
    const slider = document.getElementById("mapScrubSlider");
    const liveBtn = document.getElementById("mapGoLiveBtn");
    const playBtn = document.getElementById("mapPlayPauseBtn");
    if (modePill) {
      modePill.textContent = isLiveMode ? "Live GPS" : "Timeline Replay";
      modePill.className = "pill " + (isLiveMode ? "ok" : "actionPill");
    }
    const [minT, maxT] = effectiveTimelineBounds();
    if (timeLabel) {
      timeLabel.textContent = isLiveMode ? "Now · Live locations" : formatStamp(scrubAt);
    }
    if (slider && document.activeElement !== slider) {
      const span = Math.max(1, maxT - minT);
      const val = isLiveMode ? 1000 : Math.round(((scrubAt - minT) / span) * 1000);
      slider.value = String(Math.max(0, Math.min(1000, val)));
    }
    if (liveBtn) {
      liveBtn.disabled = isLiveMode;
    }
    if (playBtn) {
      playBtn.setAttribute("aria-label", isPlaying ? "Pause replay" : "Play movement replay");
      playBtn.innerHTML = isPlaying
        ? '<svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="4" width="4" height="16" rx="1"/><rect x="14" y="4" width="4" height="16" rx="1"/></svg><span>Pause</span>'
        : '<svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor"><path d="M8 5v14l11-7z"/></svg><span>Replay</span>';
    }

    const legend = document.getElementById("mapKidsLegend");
    if (legend) {
      const sig = JSON.stringify([kids, focusedChild, [...positions.entries()].map(([k, v]) => [k, v.at, v.battery])]);
      if (legend.dataset.sig !== sig) {
        legend.dataset.sig = sig;
        legend.replaceChildren();
        if (kids.length > 1) {
          const allBtn = document.createElement("button");
          allBtn.type = "button";
          allBtn.className = "mapKidChip" + (!focusedChild ? " isActive" : "");
          allBtn.textContent = "All Kids (" + kids.length + ")";
          allBtn.onclick = () => {
            focusedChild = null;
            fitAllBounds();
          };
          legend.append(allBtn);
        }
        for (const child of kids) {
          const btn = document.createElement("button");
          btn.type = "button";
          btn.className = "mapKidChip" + (focusedChild === child ? " isActive" : "");
          const dot = document.createElement("span");
          dot.className = "mapKidDot";
          dot.style.background = childColor(kids, child);
          btn.append(dot);
          const pos = positions.get(child);
          const txt = document.createElement("span");
          txt.textContent = pos
            ? child + " · " + formatStamp(pos.at) + (pos.battery >= 0 ? " · " + pos.battery + "%" : "")
            : child + " · Waiting for GPS";
          btn.append(txt);
          btn.onclick = () => {
            focusedChild = focusedChild === child ? null : child;
            if (pos) {
              centerLat = pos.lat;
              centerLon = pos.lon;
              zoom = Math.max(zoom, 15);
            }
            requestDraw();
          };
          legend.append(btn);
        }
      }
    }
  }

  function stopPlayback() {
    isPlaying = false;
    if (playRafId) {
      cancelAnimationFrame(playRafId);
      playRafId = null;
    }
    requestDraw();
  }

  function startPlayback() {
    const [minT, maxT] = effectiveTimelineBounds();
    if (isLiveMode || scrubAt >= maxT - 5 || scrubAt < minT) {
      isLiveMode = false;
      scrubAt = minT;
    }
    isPlaying = true;
    lastFrameMs = performance.now();
    const tick = nowMs => {
      if (!isPlaying) return;
      const dtSec = Math.min(0.1, (nowMs - lastFrameMs) / 1000);
      lastFrameMs = nowMs;
      const [lo, hi] = effectiveTimelineBounds();
      // Full timeline plays in ~20 seconds at 1x, faster at 4x / 16x
      const totalSpan = Math.max(300, hi - lo);
      const advance = (totalSpan / 22) * playSpeed * dtSec;
      scrubAt += advance;
      if (scrubAt >= hi) {
        scrubAt = hi;
        stopPlayback();
        return;
      }
      requestDraw();
      playRafId = requestAnimationFrame(tick);
    };
    playRafId = requestAnimationFrame(tick);
    requestDraw();
  }

  async function loadHistory(hours = rangeHours) {
    if (!sendApiFn || loadingHistory) return;
    rangeHours = hours;
    loadingHistory = true;
    for (const b of document.querySelectorAll("[data-map-hours]")) {
      b.setAttribute("aria-pressed", String(Number(b.dataset.mapHours) === rangeHours));
    }
    try {
      const res = await fetch("api", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ op: "locationHistory", hours: rangeHours })
      });
      if (res.ok) {
        const payload = await res.json();
        const hist = payload?.action?.locationHistory;
        if (hist) {
          historyStartAt = hist.startAt || 0;
          historyEndAt = hist.endAt || 0;
          tracks = hist.tracks || {};
        }
        if (payload?.latestLocations && latestSnapshot) {
          latestSnapshot.latestLocations = payload.latestLocations;
        }
        if (!hasAutoFramed) fitAllBounds();
        requestDraw();
      }
    } catch (_) {
    } finally {
      loadingHistory = false;
    }
  }

  function bindInteractions() {
    if (!canvas || initialized) return;
    initialized = true;
    let dragging = false;
    let lastX = 0;
    let lastY = 0;
    const activePointers = new Map();
    let lastPinchDist = 0;

    canvas.addEventListener("pointerdown", e => {
      canvas.setPointerCapture(e.pointerId);
      activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (activePointers.size === 1) {
        dragging = true;
        lastX = e.clientX;
        lastY = e.clientY;
      } else if (activePointers.size === 2) {
        const pts = [...activePointers.values()];
        lastPinchDist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
      }
    });

    canvas.addEventListener("pointermove", e => {
      if (!activePointers.has(e.pointerId)) return;
      activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (activePointers.size === 2) {
        const pts = [...activePointers.values()];
        const dist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
        if (lastPinchDist > 20 && dist > 20) {
          const ratio = dist / lastPinchDist;
          if (Math.abs(ratio - 1) > 0.08) {
            zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + (ratio > 1 ? 1 : -1)));
            lastPinchDist = dist;
            requestDraw();
          }
        }
        return;
      }
      if (!dragging) return;
      const dx = e.clientX - lastX;
      const dy = e.clientY - lastY;
      lastX = e.clientX;
      lastY = e.clientY;
      const z = Math.round(zoom);
      centerLon = worldXToLon(lonToWorldX(centerLon, z) - dx, z);
      centerLat = Math.max(-84, Math.min(84, worldYToLat(latToWorldY(centerLat, z) - dy, z)));
      requestDraw();
    });

    const endPointer = e => {
      activePointers.delete(e.pointerId);
      if (activePointers.size === 0) dragging = false;
    };
    canvas.addEventListener("pointerup", endPointer);
    canvas.addEventListener("pointercancel", endPointer);

    canvas.addEventListener("wheel", e => {
      e.preventDefault();
      zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + (e.deltaY < 0 ? 1 : -1)));
      requestDraw();
    }, { passive: false });

    document.getElementById("mapZoomIn")?.addEventListener("click", () => {
      zoom = Math.min(MAX_ZOOM, zoom + 1);
      requestDraw();
    });
    document.getElementById("mapZoomOut")?.addEventListener("click", () => {
      zoom = Math.max(MIN_ZOOM, zoom - 1);
      requestDraw();
    });
    document.getElementById("mapFitBtn")?.addEventListener("click", () => {
      focusedChild = null;
      fitAllBounds();
    });
    document.getElementById("mapLocateNowBtn")?.addEventListener("click", async () => {
      if (sendApiFn) {
        await sendApiFn("locateNow", focusedChild ? { child: focusedChild } : {});
        setTimeout(() => loadHistory(rangeHours), 3500);
      }
    });
    document.getElementById("mapEmptyLocateBtn")?.addEventListener("click", async () => {
      if (sendApiFn) {
        await sendApiFn("locateNow", {});
        setTimeout(() => loadHistory(rangeHours), 3500);
      }
    });
    for (const btn of document.querySelectorAll("[data-map-hours]")) {
      btn.addEventListener("click", () => {
        stopPlayback();
        loadHistory(Number(btn.dataset.mapHours));
      });
    }
    const slider = document.getElementById("mapScrubSlider");
    if (slider) {
      slider.addEventListener("input", () => {
        stopPlayback();
        const [minT, maxT] = effectiveTimelineBounds();
        const ratio = Number(slider.value) / 1000;
        if (ratio >= 0.998) {
          isLiveMode = true;
        } else {
          isLiveMode = false;
          scrubAt = Math.round(minT + ratio * Math.max(1, maxT - minT));
        }
        requestDraw();
      });
    }
    document.getElementById("mapPlayPauseBtn")?.addEventListener("click", () => {
      if (isPlaying) stopPlayback();
      else startPlayback();
    });
    const speedBtn = document.getElementById("mapSpeedBtn");
    if (speedBtn) {
      speedBtn.addEventListener("click", () => {
        playSpeed = playSpeed === 1 ? 4 : playSpeed === 4 ? 16 : 1;
        speedBtn.textContent = playSpeed + "×";
      });
    }
    document.getElementById("mapGoLiveBtn")?.addEventListener("click", () => {
      stopPlayback();
      isLiveMode = true;
      requestDraw();
    });
    window.addEventListener("resize", requestDraw);
  }

  function update(snapshot, { sendFn, formatDateTime }) {
    latestSnapshot = snapshot;
    sendApiFn = sendFn;
    formatTimeFn = formatDateTime;
    canvas = document.getElementById("familyMapCanvas");
    if (!canvas) return;
    ctx = canvas.getContext("2d");
    bindInteractions();
    const locateBtn = document.getElementById("mapLocateNowBtn");
    if (locateBtn) locateBtn.hidden = !(snapshot.available && snapshot.role !== "viewer");
    if (!document.getElementById("map")?.hidden) {
      if (!Object.keys(tracks).length && !loadingHistory) {
        loadHistory(rangeHours);
      }
      if (!hasAutoFramed && Object.keys(snapshot?.latestLocations || {}).length) {
        fitAllBounds();
      }
      requestDraw();
    }
  }

  function onTabShown() {
    if (latestSnapshot) {
      loadHistory(rangeHours);
      setTimeout(() => {
        if (!hasAutoFramed) fitAllBounds();
        requestDraw();
      }, 40);
    }
  }

  function focusChild(child) {
    stopPlayback();
    isLiveMode = true;
    focusedChild = child || null;
    const pos = child ? (latestSnapshot?.latestLocations?.[child] || null) : null;
    if (pos && Number.isFinite(pos.lat) && Number.isFinite(pos.lon)) {
      centerLat = pos.lat;
      centerLon = pos.lon;
      zoom = Math.max(zoom, 15);
      hasAutoFramed = true;
      requestDraw();
    } else {
      fitAllBounds();
    }
    loadHistory(rangeHours);
  }

  return { update, onTabShown, loadHistory, focusChild };
})();
