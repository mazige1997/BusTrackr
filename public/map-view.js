// 地图视图模块：Leaflet + 高德栅格底图（GCJ-02）
// 线路折线 / 站点标记 / 在途车辆平滑移动；夜间模式对底图做滤镜处理。

(function (global) {
  "use strict";

  // ---------- WGS-84 → GCJ-02 ----------
  const PI = 3.1415926535897932384626;
  const A = 6378245.0;
  const EE = 0.00669342162296594323;

  function outOfChina(lat, lng) {
    return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
  }
  function transformLat(x, y) {
    let r = -100 + 2 * x + 3 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
    r += ((20 * Math.sin(6 * x * PI) + 20 * Math.sin(2 * x * PI)) * 2) / 3;
    r += ((20 * Math.sin(y * PI) + 40 * Math.sin((y / 3) * PI)) * 2) / 3;
    r += ((160 * Math.sin((y / 12) * PI) + 320 * Math.sin((y * PI) / 30)) * 2) / 3;
    return r;
  }
  function transformLng(x, y) {
    let r = 300 + x + 2 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
    r += ((20 * Math.sin(6 * x * PI) + 20 * Math.sin(2 * x * PI)) * 2) / 3;
    r += ((20 * Math.sin(x * PI) + 40 * Math.sin((x / 3) * PI)) * 2) / 3;
    r += ((150 * Math.sin((x / 12) * PI) + 300 * Math.sin((x / 30) * PI)) * 2) / 3;
    return r;
  }
  function wgs2gcj(lat, lng) {
    if (outOfChina(lat, lng)) return [lat, lng];
    let dLat = transformLat(lng - 105, lat - 35);
    let dLng = transformLng(lng - 105, lat - 35);
    const radLat = (lat / 180) * PI;
    let magic = Math.sin(radLat);
    magic = 1 - EE * magic * magic;
    const sqrtMagic = Math.sqrt(magic);
    dLat = (dLat * 180) / (((A * (1 - EE)) / (magic * sqrtMagic)) * PI);
    dLng = (dLng * 180) / ((A / sqrtMagic) * Math.cos(radLat) * PI);
    return [lat + dLat, lng + dLng];
  }

  // GCJ-02 → WGS-84（逆向近似，精度约 1–2 米）
  function gcj2wgs(lat, lng) {
    if (outOfChina(lat, lng)) return [lat, lng];
    const [mLat, mLng] = wgs2gcj(lat, lng);
    return [lat - (mLat - lat), lng - (mLng - lng)];
  }

  const TILE_URL =
    "https://wprd0{s}.is.autonavi.com/appmaptile?x={x}&y={y}&z={z}&lang=zh_cn&size=1&scale=1&style=7";

  const busIcon = (plate) =>
    L.divIcon({
      className: "map-bus-marker",
      html: `<div class="map-bus-dot"><span>🚌</span><em>${plate || ""}</em></div>`,
      iconSize: [0, 0],
      iconAnchor: [0, 0],
    });

  const stopIcon = (me) =>
    L.divIcon({
      className: "map-stop-marker",
      html: `<div class="map-stop-dot${me ? " me" : ""}"></div>`,
      iconSize: [14, 14],
      iconAnchor: [7, 7],
    });

  const MapView = {
    map: null,
    tileLayer: null,
    routeLine: null,
    stopMarkers: [],
    busMarkers: new Map(),
    metroGroup: null,
    metroOn: false,
    lastBuses: [],
    targetOrder: 1,

    ensure(container) {
      if (this.map) {
        this.map.invalidateSize();
        return;
      }
      this.map = L.map(container, {
        zoomControl: true,
        attributionControl: false,
        preferCanvas: true,
      });
      this.tileLayer = L.tileLayer(TILE_URL, {
        subdomains: ["1", "2", "3", "4"],
        maxZoom: 18,
        crossOrigin: true,
      }).addTo(this.map);
      this.map.setView([38.04, 114.5], 12);
    },

    render(detail, routePoints, buses, targetOrder) {
      if (!this.map || !detail) return;
      this.targetOrder = targetOrder || 1;
      this.lastBuses = buses || [];

      // 清理旧图层
      if (this.routeLine) {
        this.map.removeLayer(this.routeLine);
        this.routeLine = null;
      }
      for (const m of this.stopMarkers) this.map.removeLayer(m);
      this.stopMarkers = [];
      for (const [, m] of this.busMarkers) this.map.removeLayer(m);
      this.busMarkers.clear();

      const stations = detail.stations || [];
      // 线路折线：优先 route 点，否则用站序连线
      let pts = (routePoints || []).map((p) => wgs2gcj(p.lat, p.lng));
      if (pts.length < 2) {
        pts = stations.map((s) => wgs2gcj(s.wgsLat, s.wgsLng));
      }
      if (pts.length >= 2) {
        this.routeLine = L.polyline(pts, {
          color: "#4c8dff",
          weight: 5,
          opacity: 0.85,
        }).addTo(this.map);
      }

      // 站点标记
      for (const st of stations) {
        const me = st.order === this.targetOrder;
        const marker = L.marker(wgs2gcj(st.wgsLat, st.wgsLng), {
          icon: stopIcon(me),
          keyboard: false,
        }).addTo(this.map);
        const metro = (st.metros || []).map((m) => m.name).join(" / ");
        marker.bindTooltip(
          `<b>${st.order}. ${st.sn}</b>${metro ? "<br>🚇 " + metro : ""}`,
          { direction: "top", offset: [0, -8] }
        );
        marker.on("click", () => {
          if (global.App && global.App.onMapStopClick) {
            global.App.onMapStopClick(st);
          }
        });
        this.stopMarkers.push(marker);
      }

      // 车辆标记
      for (const b of this.lastBuses) this.addBusMarker(b);

      // 视野包住整条线路
      if (pts.length >= 2) {
        this.map.fitBounds(L.latLngBounds(pts), { padding: [36, 36] });
      }
    },

    addBusMarker(b) {
      const [lat, lng] = wgs2gcj(b.lat, b.lng);
      const plate = b.licence || (b.busId ? String(b.busId).slice(-4) : "");
      const marker = L.marker([lat, lng], {
        icon: busIcon(plate),
        keyboard: false,
        zIndexOffset: 500,
      }).addTo(this.map);
      marker.bindTooltip(
        `<b>${plate}</b><br>时速 ${b.speed != null ? b.speed : "—"} km/h`,
        { direction: "top", offset: [0, -10] }
      );
      this.busMarkers.set(b.busId, marker);
    },

    updateBuses(buses) {
      if (!this.map) return;
      this.lastBuses = buses || [];
      const seen = new Set();
      for (const b of this.lastBuses) {
        seen.add(b.busId);
        const existing = this.busMarkers.get(b.busId);
        const [lat, lng] = wgs2gcj(b.lat, b.lng);
        if (existing) {
          existing.setLatLng([lat, lng]);
          const plate = b.licence || (b.busId ? String(b.busId).slice(-4) : "");
          existing.setTooltipContent(
            `<b>${plate}</b><br>时速 ${b.speed != null ? b.speed : "—"} km/h`
          );
        } else {
          this.addBusMarker(b);
        }
      }
      for (const [id, m] of this.busMarkers) {
        if (!seen.has(id)) {
          this.map.removeLayer(m);
          this.busMarkers.delete(id);
        }
      }
    },

    setDark(dark) {
      if (!this.map) return;
      const container = this.map.getContainer();
      container.classList.toggle("map-dark", !!dark);
    },

    // 地铁线网叠加层：按城市绘制全部地铁线路与站点
    setMetroOverlay(cityId, on) {
      if (!this.map) return;
      if (this.metroGroup) {
        this.map.removeLayer(this.metroGroup);
        this.metroGroup = null;
      }
      this.metroOn = !!on;
      if (!on) return;
      const network = window.MetroMap && MetroMap.networkFor(cityId);
      if (!network || !network.length) return;

      this.metroGroup = L.layerGroup().addTo(this.map);
      for (const line of network) {
        const pts = line.stations
          .filter((s) => s.lat != null && s.lng != null)
          .map((s) => wgs2gcj(s.lat, s.lng));
        if (pts.length >= 2) {
          L.polyline(pts, {
            color: line.color,
            weight: 4,
            opacity: 0.85,
          }).addTo(this.metroGroup);
        }
        for (const s of line.stations) {
          if (s.lat == null || s.lng == null) continue;
          const m = L.circleMarker(wgs2gcj(s.lat, s.lng), {
            radius: 3,
            color: line.color,
            weight: 1.5,
            fillColor: "#fff",
            fillOpacity: 0.95,
          }).addTo(this.metroGroup);
          m.bindTooltip(`${line.name} · ${s.name}`, { direction: "top", offset: [0, -4] });
        }
      }
    },
  };

  global.MapView = MapView;
  global.wgs2gcj = wgs2gcj;
  global.gcj2wgs = gcj2wgs;
})(window);
