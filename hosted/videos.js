(() => {
  "use strict";

  const RATIO_ORDER = ["4:5", "9:16", "1:1", "16:9"];
  let allVideos = [];
  let activeFilter = "all";
  let globalRatio = "4:5";
  const cardRatios = new Map();

  const listEl = document.getElementById("videosList");
  const jumpEl = document.getElementById("vpJumpList");
  const filterRow = document.getElementById("vpFilterRow");
  const ratioRow = document.getElementById("vpRatioRow");

  function fmtBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes <= 0) return "";
    return (bytes / (1024 * 1024)).toFixed(1) + " MB";
  }

  function mediaUrl(ratioInfo) {
    const v = ratioInfo.bytes ? "?v=" + ratioInfo.bytes : "";
    return "/videos/" + encodeURIComponent(ratioInfo.file) + v;
  }

  function absoluteShareUrl(id) {
    return window.location.origin + "/videos#" + encodeURIComponent(id);
  }

  function absoluteMp4Url(ratioInfo) {
    return window.location.origin + "/videos/" + encodeURIComponent(ratioInfo.file);
  }

  function copyText(text, btn, defaultLabel) {
    const done = () => {
      btn.textContent = "Copied!";
      window.setTimeout(() => {
        btn.textContent = defaultLabel;
      }, 1600);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done).catch(() => fallbackCopy(text, done));
    } else {
      fallbackCopy(text, done);
    }
  }

  function fallbackCopy(text, done) {
    const ta = document.createElement("textarea");
    ta.value = text;
    ta.setAttribute("readonly", "");
    ta.className = "vpOffscreen";
    document.body.appendChild(ta);
    ta.select();
    try {
      document.execCommand("copy");
      done();
    } catch (_err) {
      /* ignore */
    }
    document.body.removeChild(ta);
  }

  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function filteredVideos() {
    if (activeFilter === "stories") return allVideos.filter((v) => v.id.startsWith("S"));
    if (activeFilter === "bumpers") return allVideos.filter((v) => v.id.startsWith("B"));
    return allVideos;
  }

  function pauseOthers(activeVideo) {
    document.querySelectorAll(".vpVideo").forEach((vid) => {
      if (vid !== activeVideo && !vid.paused) {
        vid.pause();
      }
    });
  }

  function highlightFromHash() {
    const raw = (window.location.hash || "").replace(/^#/, "").trim();
    document.querySelectorAll(".vpCard.isHighlighted").forEach((n) => n.classList.remove("isHighlighted"));
    if (!raw) return;
    const card = document.getElementById(raw);
    if (card) {
      card.classList.add("isHighlighted");
      card.scrollIntoView({ behavior: "smooth", block: "start" });
    }
  }

  function render() {
    const items = filteredVideos();
    jumpEl.textContent = "";
    listEl.textContent = "";

    items.forEach((v) => {
      const a = el("a", "vpJumpLink", v.id);
      a.href = "#" + v.id;
      jumpEl.appendChild(a);
    });

    if (!items.length) {
      listEl.appendChild(el("p", "vpStatus", "No videos match this filter."));
      return;
    }

    items.forEach((v) => {
      const ratioKey = cardRatios.get(v.id) || globalRatio;
      const ratioInfo = (v.ratios && (v.ratios[ratioKey] || v.ratios["4:5"] || v.ratios["9:16"])) || null;
      if (!ratioInfo) return;

      const card = el("article", "vpCard");
      card.id = v.id;

      // Player column
      const pCol = el("div", "vpPlayerCol");
      const vWrap = el("div", "vpVideoWrap");
      const video = document.createElement("video");
      video.className = "vpVideo";
      video.controls = true;
      video.playsInline = true;
      video.preload = "metadata";
      video.src = mediaUrl(ratioInfo);
      video.addEventListener("play", () => pauseOthers(video));
      vWrap.appendChild(video);
      pCol.appendChild(vWrap);
      card.appendChild(pCol);

      // Info column
      const iCol = el("div", "vpInfoCol");

      const meta = el("div", "vpMetaRow");
      const idBadge = el("span", "vpBadgeId" + (v.id.startsWith("B") ? " isBumper" : ""), v.id);
      meta.appendChild(idBadge);
      if (Number.isFinite(v.duration)) {
        meta.appendChild(el("span", "vpTag", Math.round(v.duration) + "s"));
      }
      if (v.format) {
        meta.appendChild(el("span", "vpTag", v.format));
      }
      if (v.style) {
        meta.appendChild(el("span", "vpTag", v.style));
      }
      iCol.appendChild(meta);

      iCol.appendChild(el("h2", "vpCardTitle", v.title));
      if (v.voice && v.voice.label) {
        iCol.appendChild(el("p", "vpVoice", "Voice: " + v.voice.label));
      }

      // Per-video ratio buttons
      const rRow = el("div", "vpRatioRow");
      RATIO_ORDER.forEach((rk) => {
        if (!v.ratios || !v.ratios[rk]) return;
        const btn = el("button", "vpRatioBtn" + (rk === ratioKey ? " isActive" : ""), rk + " · " + fmtBytes(v.ratios[rk].bytes));
        btn.type = "button";
        btn.addEventListener("click", () => {
          cardRatios.set(v.id, rk);
          const nextInfo = v.ratios[rk];
          video.src = mediaUrl(nextInfo);
          video.load();
          rRow.querySelectorAll(".vpRatioBtn").forEach((b) => b.classList.remove("isActive"));
          btn.classList.add("isActive");
          dlLink.href = "/videos/" + encodeURIComponent(nextInfo.file);
          dlLink.download = nextInfo.file;
          mp4Btn.dataset.url = absoluteMp4Url(nextInfo);
        });
        rRow.appendChild(btn);
      });
      iCol.appendChild(rRow);

      // Actions
      const actions = el("div", "vpActions");

      const shareBtn = el("button", "vpBtn vpBtnPrimary", "Copy Share Link");
      shareBtn.type = "button";
      shareBtn.addEventListener("click", () => copyText(absoluteShareUrl(v.id), shareBtn, "Copy Share Link"));
      actions.appendChild(shareBtn);

      const mp4Btn = el("button", "vpBtn", "Copy MP4 Link");
      mp4Btn.type = "button";
      mp4Btn.dataset.url = absoluteMp4Url(ratioInfo);
      mp4Btn.addEventListener("click", () => copyText(mp4Btn.dataset.url, mp4Btn, "Copy MP4 Link"));
      actions.appendChild(mp4Btn);

      const dlLink = el("a", "vpBtn", "Download MP4");
      dlLink.href = "/videos/" + encodeURIComponent(ratioInfo.file);
      dlLink.download = ratioInfo.file;
      actions.appendChild(dlLink);

      iCol.appendChild(actions);

      // Transcript accordion
      if (Array.isArray(v.clauses) && v.clauses.length) {
        const det = el("details", "vpScript");
        det.appendChild(el("summary", "", "Read script"));
        const ol = el("ol", "vpScriptList");
        v.clauses.forEach((c) => {
          ol.appendChild(el("li", "", c.written || ""));
        });
        det.appendChild(ol);
        iCol.appendChild(det);
      }

      card.appendChild(iCol);
      listEl.appendChild(card);
    });
  }

  filterRow.querySelectorAll(".vpPill").forEach((btn) => {
    btn.addEventListener("click", () => {
      activeFilter = btn.dataset.filter || "all";
      filterRow.querySelectorAll(".vpPill").forEach((b) => b.classList.remove("isActive"));
      btn.classList.add("isActive");
      render();
    });
  });

  ratioRow.querySelectorAll(".vpPill").forEach((btn) => {
    btn.addEventListener("click", () => {
      globalRatio = btn.dataset.ratio || "4:5";
      cardRatios.clear();
      ratioRow.querySelectorAll(".vpPill").forEach((b) => b.classList.remove("isActive"));
      btn.classList.add("isActive");
      render();
    });
  });

  window.addEventListener("hashchange", highlightFromHash);

  fetch("/videos/videos-manifest.json", { cache: "no-store" })
    .then((res) => {
      if (!res.ok) throw new Error("HTTP " + res.status);
      return res.json();
    })
    .then((data) => {
      allVideos = Array.isArray(data.videos) ? data.videos : [];
      const storyCount = allVideos.filter((v) => v.id.startsWith("S")).length;
      const bumperCount = allVideos.filter((v) => v.id.startsWith("B")).length;
      const allBtn = filterRow.querySelector('[data-filter="all"]');
      const storiesBtn = filterRow.querySelector('[data-filter="stories"]');
      const bumpersBtn = filterRow.querySelector('[data-filter="bumpers"]');
      if (allBtn) allBtn.textContent = "All (" + allVideos.length + ")";
      if (storiesBtn) storiesBtn.textContent = "30s Stories (" + storyCount + ")";
      if (bumpersBtn) bumpersBtn.textContent = "15s Bumpers (" + bumperCount + ")";
      render();
      window.setTimeout(highlightFromHash, 80);
    })
    .catch(() => {
      listEl.textContent = "";
      listEl.appendChild(el("p", "vpStatus", "Could not load the video list right now. Please refresh in a moment."));
    });
})();
