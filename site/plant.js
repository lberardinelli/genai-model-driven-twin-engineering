// SPDX-License-Identifier: Apache-2.0
// The plant of the page: utilization by formula, and a small queueing simulation that moves the tanks.
(() => {
  "use strict";
  const data = JSON.parse(document.getElementById("plant-data").textContent);
  const $ = (id) => document.getElementById(id);
  const canvas = $("stage"), ctx = canvas.getContext("2d");
  const still = matchMedia("(prefers-reduced-motion: reduce)");
  const COLOURS = { night: "#0b1b38", belt: "#1b3868", plate: "#1a3564", steel: "#6f8fbd", mist: "#b4c7e3",
                    light: "#f1f6ff", flow: "#5fd4f5", lamp: "#ffb02e" };
  const TANKS = { MT: "#8fa3bd", PWT: "#ffffff", PBT: "#05070c" }; // metallic, white and black plastic
  const TIME_LAPSE = 30; // simulated seconds per second
  const TRAVEL = 0.65; // seconds a tank takes between two stations on screen
  const PER_ROW = 8, ROWS = 4; // waiting tanks drawn above a station
  // Station centres as fractions of the stage, on a wide and on a narrow screen.
  const WIDE = { Stack: [0.07, 0.56], Crane: [0.3, 0.56], Stamp: [0.52, 0.32], Conveyor: [0.6, 0.83],
                 "MT Ramp": [0.9, 0.32], "PWT Ramp": [0.9, 0.61], "PBT Ramp": [0.9, 0.9] };
  const NARROW = { Stack: [0, 0.16], Crane: [0, 0.43], Stamp: [1, 0.31], Conveyor: [0.55, 0.67],
                   "MT Ramp": [0, 0.92], "PWT Ramp": [0.5, 0.92], "PBT Ramp": [1, 0.92] };

  let demand = 1, crane = 1, paused = false;
  let width = 0, height = 0, wide = true, plate = [0, 0], at = {};
  let clock = 0, queues, serving, moving, nextArrival;

  // ---- formula: busy share = sum over the process steps of arrival rate x service time
  function busy(d, c) {
    const share = Object.fromEntries(data.stations.map((s) => [s, 0]));
    for (const product of data.products) {
      for (const [station, time] of product.steps) {
        share[station] += (d * product.rate * time) / (station === "Crane" ? c : 1);
      }
    }
    return share;
  }
  const busiest = (share) => Object.entries(share).reduce((a, b) => (b[1] > a[1] + 1e-9 ? b : a));
  const percent = (share) => (share >= 1 ? "over 100%" : `${Math.round(share * 100)}%`);
  const times = (x) => `${Math.round(x * 10) / 10}×`;
  const inText = (name) => (name.endsWith("Ramp") ? name : name.toLowerCase());

  function report() {
    const share = busy(demand, crane), [name, value] = busiest(share);
    const capacity = demand / value, original = 1 / busiest(busy(1, 1))[1];
    const gain = Math.round((capacity / original - 1) * 100);
    const limit = `up to ${capacity.toFixed(2)} times the planned demand`;
    const when = demand === 1 ? "At the planned demand" : `At ${Math.round(demand * 10) / 10} times the planned demand`;
    if (value >= 1) {
      $("limit").textContent = `The ${inText(name)} cannot keep up`;
      $("why").textContent = `${when}, tanks arrive faster than it can handle them, and the queue ` +
        `keeps growing. The plant can handle ${limit}.`;
    } else {
      $("limit").textContent = `The ${inText(name)} is ${name === "Crane" ? "" : "now "}the limit`;
      $("why").textContent = `${when} it is busy ${Math.round(value * 100)}% of the time. The plant ` +
        `can handle ${limit}` + (crane > 1 ? `: only ${gain}% more than with the original crane.` : ".");
    }
    $("crane-out").textContent = times(crane);
    $("demand-out").textContent = `${times(demand)} the plan`;
    $("double").textContent = crane === 1 ? "Double the crane speed" : "Back to the original crane";
    $("numbers").tBodies[0].replaceChildren(...Object.entries(share).map(([station, part]) => {
      const row = document.createElement("tr");
      const head = document.createElement("th"), cell = document.createElement("td");
      head.scope = "row";
      head.textContent = station;
      cell.textContent = percent(part);
      row.append(head, cell);
      return row;
    }));
    draw();
  }

  // ---- simulation: exponential arrivals and service times, one tank at a time, first come first served
  const exponential = (mean) => -mean * Math.log(1 - Math.random());
  const schedule = () => {
    nextArrival = data.products.map((p) => clock + exponential(1 / (p.rate * demand)));
  };
  function reset() {
    moving = [];
    queues = Object.fromEntries(data.stations.map((s) => [s, []]));
    serving = Object.fromEntries(data.stations.map((s) => [s, null]));
    schedule();
  }
  function send(tank, from) {
    const step = data.products[tank.product].steps[tank.step];
    moving.push({ tank, from, to: step ? step[0] : null, progress: 0 });
  }
  function advance(seconds) {
    const dt = seconds * TIME_LAPSE;
    clock += dt;
    data.products.forEach((product, i) => {
      while (nextArrival[i] <= clock) {
        send({ product: i, step: 0 }, null);
        nextArrival[i] += exponential(1 / (product.rate * demand));
      }
    });
    for (const m of moving) m.progress += seconds / TRAVEL;
    for (const m of moving) if (m.progress >= 1 && m.to) queues[m.to].push(m.tank);
    moving = moving.filter((m) => m.progress < 1);
    for (const station of data.stations) {
      const job = serving[station];
      if (job && (job.left -= dt) <= 0) {
        serving[station] = null;
        job.tank.step += 1;
        send(job.tank, station);
      }
      if (!serving[station] && queues[station].length) {
        const tank = queues[station].shift();
        const mean = data.products[tank.product].steps[tank.step][1];
        serving[station] = { tank, left: exponential(mean / (station === "Crane" ? crane : 1)) };
      }
    }
  }

  // ---- drawing
  function resize() {
    const ratio = Math.min(window.devicePixelRatio || 1, 2);
    width = canvas.clientWidth;
    height = canvas.clientHeight;
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    wide = width >= 700;
    plate = wide ? [width < 900 ? 132 : 150, 56] : [Math.min(118, (width - 16) / 3), 54];
    const low = plate[0] / 2 + 2, high = width - plate[0] / 2 - 2;
    at = Object.fromEntries(Object.entries(wide ? WIDE : NARROW).map(([station, [x, y]]) =>
      [station, [Math.min(Math.max(x * width, low), high), y * height]]));
    draw();
  }
  const entry = () => [at.Stack[0], -12];
  const exit = (station) => (wide ? [width + 14, at[station][1]] : [at[station][0], height + 14]);
  function path(a, b) { // a right-angled belt between two points
    if (Math.abs(a[0] - b[0]) < 2 || Math.abs(a[1] - b[1]) < 2) return [a, b];
    const mid = wide ? (a[0] + b[0]) / 2 : (a[1] + b[1]) / 2;
    return wide ? [a, [mid, a[1]], [mid, b[1]], b] : [a, [a[0], mid], [b[0], mid], b];
  }
  function along(points, t) {
    const lengths = points.slice(1).map((p, i) => Math.hypot(p[0] - points[i][0], p[1] - points[i][1]));
    let rest = t * lengths.reduce((a, b) => a + b, 0), i = 0;
    while (i < lengths.length - 1 && rest > lengths[i]) rest -= lengths[i++];
    const k = lengths[i] ? rest / lengths[i] : 0, a = points[i], b = points[i + 1];
    return [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k];
  }
  function tankAt(x, y, product) {
    const name = data.products[product].name;
    ctx.beginPath();
    ctx.arc(x, y, wide ? 7 : 5.6, 0, 2 * Math.PI);
    ctx.fillStyle = TANKS[name];
    ctx.fill();
    ctx.lineWidth = 1.4;
    ctx.strokeStyle = name === "PBT" ? COLOURS.light : COLOURS.night;
    ctx.stroke();
  }
  function box(x, y, w, h, r, fill) {
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, r);
    ctx.fillStyle = fill;
    ctx.fill();
  }
  function waitingAt(station, share) {
    if (!still.matches) return queues[station];
    // without motion: the mean queue length of the formula, rho^2 / (1 - rho)
    const length = share < 1 ? Math.round((share * share) / (1 - share)) : 99;
    return Array.from({ length: Math.min(99, length) }, (_, i) => ({ product: i % data.products.length }));
  }
  function drawStation(station, share, hot) {
    const [w, h] = plate, left = at[station][0] - w / 2, upper = at[station][1] - h / 2;
    const waiting = waitingAt(station, share), gap = (w - 4) / PER_ROW, row = wide ? 17 : 14;
    waiting.slice(0, PER_ROW * ROWS).forEach((tank, i) =>
      tankAt(left + 8 + (i % PER_ROW) * gap, upper - 12 - Math.floor(i / PER_ROW) * row, tank.product));
    ctx.textBaseline = "alphabetic";
    ctx.textAlign = "left";
    if (waiting.length > PER_ROW * ROWS) {
      ctx.font = '700 13px "B612", Verdana, sans-serif';
      ctx.fillStyle = COLOURS.lamp;
      ctx.fillText(`+${waiting.length - PER_ROW * ROWS} more`, left, upper - 9 - ROWS * row);
    }
    box(left, upper, w, h, 5, COLOURS.plate);
    ctx.lineWidth = hot ? 3 : 1.5;
    ctx.strokeStyle = hot ? COLOURS.lamp : COLOURS.steel;
    ctx.stroke();
    ctx.fillStyle = COLOURS.light;
    ctx.font = `650 ${wide ? 18 : 17}px "Saira", "Arial Narrow", sans-serif`;
    ctx.fillText(station, left + 9, upper + 23);
    ctx.textAlign = "right";
    ctx.font = `700 ${wide ? 15 : 14}px "B612", Verdana, sans-serif`;
    ctx.fillStyle = hot ? COLOURS.lamp : COLOURS.mist;
    ctx.fillText(share >= 1 ? "full" : percent(share), left + w - 9, upper + (wide ? 23 : 44));
    const bar = wide ? w - 18 : w - 24 - ctx.measureText("100%").width;
    box(left + 9, upper + h - 18, bar, 8, 2, COLOURS.night);
    box(left + 9, upper + h - 18, Math.max(3, bar * Math.min(1, share)), 8, 2, hot ? COLOURS.lamp : COLOURS.flow);
  }
  function draw() {
    if (!width || !queues) return;
    const share = busy(demand, crane), [limit] = busiest(share);
    ctx.clearRect(0, 0, width, height);
    ctx.lineJoin = "round";
    ctx.lineWidth = wide ? 20 : 15;
    ctx.strokeStyle = COLOURS.belt;
    const belts = data.flows.map(([a, b]) => path(at[a], at[b]));
    belts.push([entry(), at.Stack]);
    for (const s of data.stations) if (s.endsWith("Ramp")) belts.push([at[s], exit(s)]);
    for (const points of belts) {
      ctx.beginPath();
      points.forEach(([x, y]) => ctx.lineTo(x, y));
      ctx.stroke();
    }
    if (!still.matches) {
      for (const m of moving) {
        const from = m.from ? at[m.from] : entry(), to = m.to ? at[m.to] : exit(m.from);
        tankAt(...along(path(from, to), Math.min(m.progress, 1)), m.tank.product);
      }
    }
    for (const station of data.stations) drawStation(station, share[station], station === limit);
  }

  // ---- controls
  function set(newDemand, newCrane) {
    demand = newDemand;
    crane = newCrane;
    $("demand").value = demand;
    $("crane").value = crane;
    schedule();
    report();
  }
  $("demand").addEventListener("input", (event) => set(Number(event.target.value), crane));
  $("crane").addEventListener("input", (event) => set(demand, Number(event.target.value)));
  $("double").addEventListener("click", () => set(demand, crane === 1 ? 2 : 1));
  $("pause").addEventListener("click", () => {
    paused = !paused;
    $("pause").textContent = paused ? "Play" : "Pause";
  });
  $("copy")?.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText($("commands").textContent);
      $("copy").textContent = "Copied";
    } catch {
      $("copy").textContent = "Select the text to copy it";
    }
    setTimeout(() => { $("copy").textContent = "Copy commands"; }, 2000);
  });

  // ---- start, optionally from a shared setting such as ?crane=2&demand=2.3
  const asked = new URLSearchParams(window.location.search);
  const within = (name, low, high) => Math.min(high, Math.max(low, Number(asked.get(name)) || 1));
  reset();
  resize();
  set(within("demand", 0.5, 3), within("crane", 1, 3));
  for (let i = 0; i < 900; i++) advance(1 / 30); // warm up, so the first screen shows tanks at work
  draw();
  new ResizeObserver(resize).observe(canvas);
  document.fonts.ready.then(draw);
  still.addEventListener("change", draw);
  let last = performance.now(), visible = true;
  new IntersectionObserver(([entryNow]) => { visible = entryNow.isIntersecting; }).observe(canvas);
  const frame = (now) => {
    const seconds = Math.min(0.05, Math.max(0, (now - last) / 1000));
    last = now;
    if (!paused && visible && !still.matches) {
      advance(seconds);
      draw();
    }
    requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
})();
