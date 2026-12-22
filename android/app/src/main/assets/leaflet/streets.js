// OpenFreeMap 备用底图。使用 Leaflet 原有的视口和坐标，不改变选点或围栏。
(function () {
  function paint(canvas, layers) {
    const ctx = canvas.getContext("2d");
    const size = canvas.width;
    ctx.fillStyle = "#f5f3ed";
    ctx.fillRect(0, 0, size, size);
    ctx.lineJoin = ctx.lineCap = "round";
    function draw(name, style) {
      const layer = layers[name];
      if (!layer) return;
      const scale = size / layer.extent;
      for (let i = 0; i < layer.length; i++) {
        const f = layer.feature(i);
        const color = style(f.properties.class);
        if (!color || f.type === 1) continue;
        ctx.beginPath();
        for (const path of f.loadGeometry()) {
          for (let j = 0; j < path.length; j++) {
            const p = path[j];
            if (j === 0) ctx.moveTo(p.x * scale, p.y * scale);
            else ctx.lineTo(p.x * scale, p.y * scale);
          }
        }
        if (f.type === 3) {
          ctx.fillStyle = color;
          ctx.fill("evenodd");
        } else {
          ctx.strokeStyle = color;
          ctx.lineWidth = color === "#ffce78" ? 8 : name === "transportation" ? 4 : 2;
          ctx.stroke();
        }
      }
    }
    draw("landuse", c => ["park", "grass", "forest", "cemetery", "recreation_ground"].includes(c) ? "#cbe5c1" : "#ebe9e2");
    draw("landcover", () => "#cbe5c1");
    draw("park", () => "#cbe5c1");
    draw("water", () => "#a4d6f4");
    draw("waterway", () => "#a4d6f4");
    draw("building", () => "#d9d4cb");
    draw("transportation", c => ["motorway", "trunk", "primary", "secondary"].includes(c) ? "#ffce78" :
      ["rail", "transit", "path"].includes(c) ? "#c1bdb3" : "#ffffff");

    const boxes = [];
    ctx.font = "14px sans-serif";
    ctx.textAlign = "center";
    ctx.lineWidth = 3;
    ctx.strokeStyle = "#ffffff";
    ctx.fillStyle = "#394b50";
    for (const name of ["place", "transportation_name", "poi"]) {
      const layer = layers[name];
      if (!layer) continue;
      const scale = size / layer.extent;
      for (let i = 0; i < layer.length && boxes.length < 70; i++) {
        const f = layer.feature(i);
        const text = f.properties["name:zh"] || f.properties.name;
        if (!text || text.length > 18) continue;
        const path = f.loadGeometry()[0];
        if (!path || !path.length) continue;
        const mid = (path.length - 1) / 2;
        const p = path[Math.floor(mid)], q = path[Math.ceil(mid)];
        const x = (p.x + q.x) * scale / 2, y = (p.y + q.y) * scale / 2;
        const half = ctx.measureText(text).width / 2 + 4;
        if (x < half || x > size - half || y < 16 || y > size - 5 ||
            boxes.some(b => Math.abs(b.y - y) < 24 && Math.abs(b.x - x) < b.half + half)) continue;
        ctx.strokeText(text, x, y);
        ctx.fillText(text, x, y);
        boxes.push({x, y, half});
      }
    }
  }

  window.createStreetLayer = async function () {
    const response = await fetch("https://tiles.openfreemap.org/planet", {credentials: "omit"});
    if (!response.ok) throw new Error("Tile index unavailable");
    const index = await response.json();
    const template = index.tiles[0];
    if (!template.startsWith("https://tiles.openfreemap.org/planet/")) throw new Error("Unexpected tile server");
    const Streets = L.GridLayer.extend({
      createTile: function (coords, done) {
        const canvas = document.createElement("canvas");
        const controller = new AbortController();
        canvas.cancel = () => controller.abort();
        const url = L.Util.template(template, coords);
        fetch(url, {signal: controller.signal, credentials: "omit"}).then(async result => {
          if (!result.ok) throw new Error("Tile unavailable");
          const bytes = await result.arrayBuffer();
          if (controller.signal.aborted) return;
          // 在 16 级视图中，14 级矢量瓦片被放大四倍。缩小时限制画布占用。
          const zoom = this._map.getZoom();
          canvas.width = canvas.height = 256 * Math.pow(2, Math.min(2, Math.max(0, zoom - coords.z)));
          paint(canvas, window.decodeMapTile(bytes));
          done(null, canvas);
        }).catch(error => { if (!controller.signal.aborted) done(error, canvas); });
        return canvas;
      }
    });
    return new Streets({
      maxNativeZoom: 14, maxZoom: 19, keepBuffer: 1, updateWhenIdle: true,
      attribution: "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
    }).on("tileunload", e => e.tile.cancel());
  };
})();
