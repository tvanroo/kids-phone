"use strict";

(() => {
  const root = document.getElementById("heroInteractiveMap");
  if (!root) return;

  const SVG_NS = "http://www.w3.org/2000/svg";

  const KIDS = {
    sam: {
      name: "Sam",
      device: "Galaxy S22+",
      battery: 94,
      color: "#004541",
      initial: "S",
      route: [
        [0, 148, 86, "Lincoln Middle"],
        [22, 148, 174, "NW 56th St"],
        [45, 290, 174, "Harbor Ave"],
        [68, 290, 266, "Maple Ave"],
        [88, 240, 266, "Near Home"],
        [100, 240, 266, "Home · Everyday"],
      ],
    },
    mia: {
      name: "Mia",
      device: "Pixel 8a",
      battery: 88,
      color: "#c2410c",
      initial: "M",
      route: [
        [0, 520, 266, "Soccer Fields"],
        [30, 520, 174, "Westfield Rd"],
        [56, 398, 174, "NW 56th St"],
        [80, 398, 266, "Oakwood Way"],
        [100, 258, 266, "Home · Everyday"],
      ],
    },
    noah: {
      name: "Noah",
      device: "Pixel 7a",
      battery: 71,
      color: "#1d4ed8",
      initial: "N",
      route: [
        [0, 444, 86, "Lincoln High"],
        [38, 444, 86, "Lincoln High"],
        [54, 444, 174, "Left Campus"],
        [72, 540, 174, "Heading East"],
        [88, 540, 212, "Oakwood Plaza"],
        [100, 540, 212, "Oakwood Plaza"],
      ],
    },
  };

  const SCHOOL_ZONE = { x: 444, y: 86, r: 44 };

  const RANGES = {
    "6h": { start: "10:00 AM", mid: "1:00 PM", end: "4:00 PM · Now", spanMin: 360 },
    "24h": { start: "Yesterday", mid: "Today 8 AM", end: "Now", spanMin: 1440 },
    "7d": { start: "7 days ago", mid: "Midweek", end: "Now", spanMin: 10080 },
    "30d": { start: "30 days ago", mid: "2 weeks ago", end: "Now", spanMin: 43200 },
  };

  const SPEEDS = [1, 4, 16];

  let progress = 68;
  let playing = true;
  let speedIdx = 0;
  let activeRange = "24h";
  let focusedKid = null;
  let alertDismissed = false;
  let lastFrameTs = null;
  let rafId = null;

  const slider = document.getElementById("demoMapSlider");
  const playBtn = document.getElementById("demoMapPlay");
  const speedBtn = document.getElementById("demoMapSpeed");
  const liveBtn = document.getElementById("demoMapLive");
  const modePill = document.getElementById("demoMapModePill");
  const statusEl = document.getElementById("demoMapStatus");
  const startLabel = document.getElementById("demoMapStart");
  const midLabel = document.getElementById("demoMapMid");
  const endLabel = document.getElementById("demoMapEnd");
  const alertBar = document.getElementById("demoMapAlert");
  const alertFocusBtn = document.getElementById("demoMapAlertFocus");
  const alertDismissBtn = document.getElementById("demoMapAlertDismiss");
  const trailsLayer = document.getElementById("demoMapTrails");
  const pinsLayer = document.getElementById("demoMapPins");
  const rangeBtns = Array.from(root.querySelectorAll("[data-demo-range]"));
  const kidChips = Array.from(root.querySelectorAll("[data-demo-kid]"));

  function el(tag, attrs = {}) {
    const node = document.createElementNS(SVG_NS, tag);
    for (const [k, v] of Object.entries(attrs)) {
      node.setAttribute(k, String(v));
    }
    return node;
  }

  function interpolateRoute(route, pct) {
    if (pct <= route[0][0]) return { x: route[0][1], y: route[0][2], note: route[0][3], pts: [[route[0][1], route[0][2]]] };
    const pts = [[route[0][1], route[0][2]]];
    for (let i = 0; i < route.length - 1; i++) {
      const a = route[i];
      const b = route[i + 1];
      if (pct >= b[0]) {
        pts.push([b[1], b[2]]);
        if (pct === b[0]) {
          return { x: b[1], y: b[2], note: b[3], pts };
        }
      } else {
        const t = (pct - a[0]) / Math.max(0.0001, b[0] - a[0]);
        const x = a[1] + (b[1] - a[1]) * t;
        const y = a[2] + (b[2] - a[2]) * t;
        pts.push([x, y]);
        return { x, y, note: t > 0.5 ? b[3] : a[3], pts };
      }
    }
    const last = route[route.length - 1];
    return { x: last[1], y: last[2], note: last[3], pts };
  }

  function formatTimeAt(pct) {
    if (pct >= 99.5) return "Now · Live";
    const info = RANGES[activeRange] || RANGES["24h"];
    if (activeRange === "6h") {
      const totalMins = Math.round(10 * 60 + (pct / 100) * 360);
      const h24 = Math.floor(totalMins / 60);
      const m = totalMins % 60;
      const suffix = h24 >= 12 ? "PM" : "AM";
      const h12 = h24 % 12 === 0 ? 12 : h24 % 12;
      return `${h12}:${String(m).padStart(2, "0")} ${suffix}`;
    }
    if (activeRange === "24h") {
      const totalMins = Math.round((pct / 100) * 600 + 8 * 60);
      const h24 = Math.min(18, Math.floor(totalMins / 60));
      const m = totalMins % 60;
      const suffix = h24 >= 12 ? "PM" : "AM";
      const h12 = h24 % 12 === 0 ? 12 : h24 % 12;
      return `Today ${h12}:${String(m).padStart(2, "0")} ${suffix}`;
    }
    return `${Math.round(pct)}% through ${info.start.replace(" ago", "")}`;
  }

  function dist(ax, ay, bx, by) {
    return Math.hypot(ax - bx, ay - by);
  }

  function render() {
    if (slider) slider.value = String(Math.round(progress));
    const isLive = progress >= 99.5;
    if (modePill) {
      modePill.textContent = isLive ? "● Live" : "● Replay";
      modePill.classList.toggle("is-live", isLive);
    }
    if (playBtn) {
      playBtn.textContent = playing ? "❚❚ Pause" : "▶ Play";
      playBtn.setAttribute("aria-pressed", String(playing));
    }
    if (speedBtn) {
      speedBtn.textContent = `${SPEEDS[speedIdx]}×`;
    }
    if (liveBtn) {
      liveBtn.classList.toggle("is-active", isLive);
    }

    const rInfo = RANGES[activeRange] || RANGES["24h"];
    if (startLabel) startLabel.textContent = rInfo.start;
    if (midLabel) midLabel.textContent = rInfo.mid;
    if (endLabel) endLabel.textContent = rInfo.end;

    rangeBtns.forEach(btn => {
      const selected = btn.getAttribute("data-demo-range") === activeRange;
      btn.classList.toggle("is-active", selected);
      btn.setAttribute("aria-pressed", String(selected));
    });
    kidChips.forEach(chip => {
      const k = chip.getAttribute("data-demo-kid");
      const selected = focusedKid === k;
      chip.classList.toggle("is-selected", selected);
      chip.setAttribute("aria-pressed", String(selected));
    });

    while (trailsLayer.firstChild) trailsLayer.removeChild(trailsLayer.firstChild);
    while (pinsLayer.firstChild) pinsLayer.removeChild(pinsLayer.firstChild);

    let noahOutside = false;
    let statusNote = "";

    for (const [id, kid] of Object.entries(KIDS)) {
      const dimmed = focusedKid !== null && focusedKid !== id;
      const fullPts = kid.route.map(p => `${p[1]},${p[2]}`).join(" ");
      trailsLayer.appendChild(el("polyline", {
        points: fullPts,
        fill: "none",
        stroke: kid.color,
        "stroke-width": dimmed ? 2 : 3,
        "stroke-dasharray": "6 6",
        "stroke-linecap": "round",
        "stroke-linejoin": "round",
        opacity: dimmed ? 0.14 : 0.34,
      }));

      const cur = interpolateRoute(kid.route, progress);
      if (id === "noah") {
        noahOutside = dist(cur.x, cur.y, SCHOOL_ZONE.x, SCHOOL_ZONE.y) > SCHOOL_ZONE.r + 4;
      }
      if (focusedKid === id || (focusedKid === null && id === "noah" && noahOutside) || (focusedKid === null && id === "sam" && !statusNote)) {
        statusNote = `${kid.name}: ${cur.note}`;
      }

      if (cur.pts.length >= 2) {
        trailsLayer.appendChild(el("polyline", {
          points: cur.pts.map(p => `${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(" "),
          fill: "none",
          stroke: kid.color,
          "stroke-width": dimmed ? 2.5 : 4,
          "stroke-linecap": "round",
          "stroke-linejoin": "round",
          opacity: dimmed ? 0.25 : 0.95,
        }));
      }

      const pinGroup = el("g", {
        transform: `translate(${cur.x.toFixed(1)}, ${cur.y.toFixed(1)})`,
        opacity: dimmed ? 0.32 : 1,
        class: "demoPin",
      });
      pinGroup.setAttribute("data-pin-kid", id);

      if (id === "noah" && noahOutside && !dimmed) {
        pinGroup.appendChild(el("circle", {
          r: 20,
          fill: "#d97706",
          opacity: 0.22,
        }));
      }

      pinGroup.appendChild(el("circle", {
        r: focusedKid === id ? 16 : 13.5,
        fill: kid.color,
        stroke: "#ffffff",
        "stroke-width": 2.5,
      }));

      const letter = el("text", {
        x: 0,
        y: 4.5,
        "text-anchor": "middle",
        fill: "#ffffff",
        "font-size": 12,
        "font-weight": 700,
        "font-family": "-apple-system, BlinkMacSystemFont, sans-serif",
      });
      letter.textContent = kid.initial;
      pinGroup.appendChild(letter);

      const labelText = `${kid.name} · ${kid.battery}%`;
      const pillW = Math.max(66, labelText.length * 6.4 + 14);
      const pillY = id === "mia" ? 20 : -34;
      pinGroup.appendChild(el("rect", {
        x: -pillW / 2,
        y: pillY,
        width: pillW,
        height: 19,
        rx: 9.5,
        fill: "#141d1c",
        opacity: 0.92,
      }));
      const caption = el("text", {
        x: 0,
        y: pillY + 13,
        "text-anchor": "middle",
        fill: "#ffffff",
        "font-size": 10.5,
        "font-weight": 600,
        "font-family": "-apple-system, BlinkMacSystemFont, sans-serif",
      });
      caption.textContent = labelText;
      pinGroup.appendChild(caption);

      pinGroup.addEventListener("click", () => {
        focusedKid = focusedKid === id ? null : id;
        render();
      });

      pinsLayer.appendChild(pinGroup);
    }

    if (alertBar) {
      alertBar.hidden = !noahOutside || alertDismissed;
    }
    if (statusEl) {
      statusEl.textContent = `${formatTimeAt(progress)} · ${statusNote || "All kids tracked"}`;
    }
  }

  function tick(ts) {
    if (!playing) {
      rafId = null;
      lastFrameTs = null;
      return;
    }
    if (lastFrameTs === null) lastFrameTs = ts;
    const dtSec = Math.min(0.1, (ts - lastFrameTs) / 1000);
    lastFrameTs = ts;
    const basePctPerSec = 6.5;
    progress += dtSec * basePctPerSec * SPEEDS[speedIdx];
    if (progress > 100) {
      progress = 0;
      alertDismissed = false;
    }
    render();
    rafId = requestAnimationFrame(tick);
  }

  function startLoop() {
    if (rafId !== null) cancelAnimationFrame(rafId);
    lastFrameTs = null;
    if (playing) rafId = requestAnimationFrame(tick);
  }

  if (slider) {
    slider.addEventListener("input", () => {
      playing = false;
      progress = Number(slider.value);
      if (progress < 42) alertDismissed = false;
      render();
    });
  }
  if (playBtn) {
    playBtn.addEventListener("click", () => {
      playing = !playing;
      if (playing && progress >= 99.5) {
        progress = 0;
        alertDismissed = false;
      }
      render();
      startLoop();
    });
  }
  if (speedBtn) {
    speedBtn.addEventListener("click", () => {
      speedIdx = (speedIdx + 1) % SPEEDS.length;
      render();
    });
  }
  if (liveBtn) {
    liveBtn.addEventListener("click", () => {
      playing = false;
      progress = 100;
      render();
    });
  }
  if (alertFocusBtn) {
    alertFocusBtn.addEventListener("click", () => {
      focusedKid = "noah";
      render();
    });
  }
  if (alertDismissBtn) {
    alertDismissBtn.addEventListener("click", () => {
      alertDismissed = true;
      render();
    });
  }
  rangeBtns.forEach(btn => {
    btn.addEventListener("click", () => {
      activeRange = btn.getAttribute("data-demo-range") || "24h";
      render();
    });
  });
  kidChips.forEach(chip => {
    chip.addEventListener("click", () => {
      const k = chip.getAttribute("data-demo-kid");
      focusedKid = focusedKid === k ? null : k;
      render();
    });
  });

  if (window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
    playing = false;
  }
  render();
  startLoop();
})();
