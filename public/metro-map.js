// 地铁线网示意图：每条线一条横向线路条，换乘站自动识别并连线。
(function () {
  "use strict";

  const $ = (id) => document.getElementById(id);

  // 站点兼容字符串 / {name,lat,lng} 两种形态
  const stName = (s) => (typeof s === "string" ? s : s.name);
  const stLat = (s) => (typeof s === "string" ? null : s.lat);
  const stLng = (s) => (typeof s === "string" ? null : s.lng);

  const MetroMap = {
    cityId: null,

    cities() {
      return Object.keys(window.METRO_DATA || {});
    },

    open(cityId) {
      const data = window.METRO_DATA;
      if (!data || !Object.keys(data).length) {
        alert("暂无地铁线网数据");
        return;
      }
      this.cityId = data[cityId] ? cityId : Object.keys(data)[0];
      $("metroModal").hidden = false;
      this.renderCitySelect();
      this.render();
    },

    renderCitySelect() {
      const sel = $("metroCitySelect");
      sel.innerHTML = "";
      for (const cid of this.cities()) {
        const o = document.createElement("option");
        o.value = cid;
        o.textContent = METRO_DATA[cid].cityName;
        if (cid === this.cityId) o.selected = true;
        sel.appendChild(o);
      }
    },

    // 收集换乘站：同名站出现在 ≥2 条线
    interchanges(lines) {
      const map = new Map();
      for (const line of lines) {
        for (const s of line.stations) {
          const n = stName(s);
          if (!map.has(n)) map.set(n, []);
          map.get(n).push(line.name);
        }
      }
      const out = new Map();
      for (const [name, ls] of map) {
        if (ls.length > 1) out.set(name, ls);
      }
      return out;
    },

    // 供地图叠加：取指定城市的线网（含坐标）
    networkFor(cityId) {
      const city = (window.METRO_DATA || {})[cityId];
      if (!city) return null;
      return city.lines.map((l) => ({
        name: l.name,
        color: l.color,
        stations: l.stations.map((s) => ({
          name: stName(s),
          lat: stLat(s),
          lng: stLng(s),
        })),
      }));
    },

    render() {
      const city = METRO_DATA[this.cityId];
      if (!city) return;
      $("metroSubtitle").textContent =
        `${city.cityName}线网示意图 · 共 ${city.lines.length} 条线 · 换乘站自动标注`;

      const lines = city.lines;
      const inter = this.interchanges(lines);
      const maxLen = Math.max(...lines.map((l) => l.stations.length));
      const SP = 46;
      const LEFT = 96;
      const ROW_H = 118;
      const TOP = 34;
      const W = LEFT + maxLen * SP + 100;
      const H = TOP + lines.length * ROW_H + 30;

      const esc = (s) =>
        String(s).replace(/[&<>"']/g, (c) => ({
          "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
        }[c]));

      const pos = new Map();
      lines.forEach((line, li) => {
        const y = TOP + li * ROW_H + ROW_H / 2 - 12;
        line.stations.forEach((s, si) => {
          const x = LEFT + si * SP;
          const n = stName(s);
          if (!pos.has(n)) pos.set(n, []);
          pos.get(n).push({ x, y, line: line.name });
        });
      });

      let svg = `<svg class="metro-svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">`;

      lines.forEach((line, li) => {
        const y = TOP + li * ROW_H + ROW_H / 2 - 12;
        const x1 = LEFT - 24;
        const x2 = LEFT + (line.stations.length - 1) * SP + 24;
        svg += `<line x1="${x1}" y1="${y}" x2="${x2}" y2="${y}" stroke="${line.color}" stroke-width="7" stroke-linecap="round" opacity="0.9"/>`;
        svg += `<g><rect x="8" y="${y - 15}" width="80" height="30" rx="8" fill="${line.color}" opacity="0.15"/>`;
        svg += `<rect x="8" y="${y - 15}" width="5" height="30" rx="2.5" fill="${line.color}"/>`;
        svg += `<text x="20" y="${y + 1}" fill="var(--ink)" font-size="13" font-weight="700">${esc(line.name)}</text></g>`;
      });

      for (const [name] of inter) {
        const pts = pos.get(name) || [];
        for (let i = 1; i < pts.length; i++) {
          const a = pts[i - 1];
          const b = pts[i];
          svg += `<path d="M ${a.x} ${a.y} L ${a.x} ${(a.y + b.y) / 2} L ${b.x} ${(a.y + b.y) / 2} L ${b.x} ${b.y}" fill="none" stroke="var(--ink-3)" stroke-width="1.6" stroke-dasharray="4 3" opacity="0.75"/>`;
        }
      }

      lines.forEach((line, li) => {
        const y = TOP + li * ROW_H + ROW_H / 2 - 12;
        line.stations.forEach((s, si) => {
          const x = LEFT + si * SP;
          const n = stName(s);
          const isInter = inter.has(n);
          if (isInter) {
            svg += `<circle cx="${x}" cy="${y}" r="9" fill="var(--bg-2)" stroke="${line.color}" stroke-width="3.2"/>`;
            svg += `<circle cx="${x}" cy="${y}" r="3.4" fill="${line.color}"/>`;
          } else {
            svg += `<circle cx="${x}" cy="${y}" r="5" fill="var(--bg-2)" stroke="${line.color}" stroke-width="2.6"/>`;
          }
          svg += `<rect class="metro-hit" data-name="${esc(n)}" data-line="${esc(line.name)}" x="${x - 16}" y="${y - 16}" width="32" height="32" fill="transparent" style="cursor:pointer"/>`;
          svg += `<text x="${x + 4}" y="${y + 18}" transform="rotate(45 ${x + 4} ${y + 18})" fill="var(--ink-2)" font-size="11">${esc(n)}</text>`;
        });
      });

      svg += `</svg>`;
      const wrap = $("metroCanvas");
      wrap.innerHTML = svg;

      wrap.querySelectorAll(".metro-hit").forEach((el) => {
        el.addEventListener("click", () => this.selectStation(el.dataset.name, inter.get(el.dataset.name) || [el.dataset.line]));
      });

      this.selectStation(null);
    },

    selectStation(name, lines) {
      const bar = $("metroStationBar");
      if (!name) {
        bar.innerHTML = '<span class="metro-hint">点击线网中的站点，查看途经线路并查询附近公交</span>';
        return;
      }
      const chips = (lines || [])
        .map((ln) => `<span class="metro-line-chip">${ln}</span>`)
        .join("");
      bar.innerHTML = `
        <div class="metro-station-name">${name}站</div>
        <div class="metro-station-lines">${chips}</div>
        <button class="mini-btn" id="metroSearchBtn">查该站附近公交</button>
      `;
      const btn = $("metroSearchBtn");
      if (btn) {
        btn.onclick = () => {
          $("metroModal").hidden = true;
          $("searchInput").value = name;
          doSearchRef(name);
        };
      }
    },
  };

  let doSearchRef = () => {};
  MetroMap.bindSearch = (fn) => {
    doSearchRef = fn;
  };

  window.MetroMap = MetroMap;
})();
