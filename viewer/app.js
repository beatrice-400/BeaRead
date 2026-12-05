"use strict";
const el = id => document.getElementById(id);
let app;
const source = new URLSearchParams(location.search).get("document");
function native(action) { location.assign(`/action/${action}`); }
document.addEventListener("webviewerloaded", () => {
  const options = window.PDFViewerApplicationOptions;
  options?.set("enableScripting", false);
  options?.set("disablePreferences", true);
  if (options) options.set("defaultUrl", "");
  options?.set("enablePermissions", true);
});
document.addEventListener("DOMContentLoaded", async () => {
  const toolbar = el("toolbarViewer");
  const bar = document.createElement("div");
  bar.id = "readerBar";
  bar.innerHTML = `<button id="openDoc" type="button" aria-label="Открыть PDF">Открыть</button>
    <span id="readerTitle" class="space">PDF Reader</span>
    <input id="readerPage" type="text" inputmode="numeric" aria-label="Номер страницы" hidden><span id="readerCount" hidden></span>
    <button id="readerFind" type="button" aria-label="Поиск по тексту" disabled><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.3"/><path d="m16 16 4.3 4.3"/></svg></button>
    <button id="readerFit" type="button" aria-label="Масштаб и вид" aria-expanded="false"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 4H4v4m12-4h4v4m0 8v4h-4M4 16v4h4"/><rect x="8" y="7" width="8" height="10" rx="1"/></svg></button>`;
  toolbar.append(bar);
  const menu = document.createElement("div");
  menu.id = "readerMenu";
  menu.hidden = true;
  menu.innerHTML = `<button id="fitWidth" type="button" disabled>По ширине</button><button id="fitHeight" type="button" disabled>По высоте</button><button id="orientation" type="button">Повернуть экран</button>`;
  document.body.append(menu);
  const hideMenu = () => { menu.hidden = true; el("readerFit").setAttribute("aria-expanded", "false"); };
  el("openDoc").onclick = () => native("open");
  el("readerFind").onclick = () => { hideMenu(); el("viewFindButton").click(); el("findInput").focus(); };
  el("readerFit").onclick = () => { menu.hidden = !menu.hidden; el("readerFit").setAttribute("aria-expanded", String(!menu.hidden)); };
  const fit = scale => { hideMenu(); app.pdfViewer.currentScaleValue = scale; };
  el("fitWidth").onclick = () => fit("page-width");
  el("fitHeight").onclick = () => fit("page-height");
  el("orientation").onclick = () => { hideMenu(); native("orientation"); };

  document.addEventListener("pointerdown", e => { if (!menu.contains(e.target) && !el("readerFit").contains(e.target)) hideMenu(); });
  document.addEventListener("keydown", e => { if (e.key === "Escape") hideMenu(); });
  const page = el("readerPage"), count = el("readerCount");
  page.onfocus = () => page.select();
  page.onchange = () => { const n = Number(page.value); if (Number.isInteger(n) && n > 0 && n <= app.pdfViewer.pagesCount) app.pdfViewer.currentPageNumber = n; page.value = app.pdfViewer.currentPageNumber; };
  page.onkeydown = e => { if (e.key === "Enter") page.blur(); };
  const welcome = document.createElement("section");
  welcome.id = "readerWelcome";
  welcome.setAttribute("role", "status");
  welcome.innerHTML = `<svg viewBox="0 0 48 48" aria-hidden="true"><path d="M13 5h15l8 8v29H13zM28 5v9h8M18 22h13M18 29h13M18 36h9"/></svg><h1>PDF Reader</h1><p></p><button type="button"></button>`;
  el("viewerContainer").append(welcome);
  const status = welcome.querySelector("p"), pick = welcome.querySelector("button");
  status.textContent = source ? "Открываю PDF…" : "Открой PDF, чтобы начать чтение.";
  pick.textContent = "Выбрать файл";
  pick.onclick = () => native("open");
  let rendered = false;
  const failed = (code, detail) => {
    if (rendered) return;
    const reason = typeof detail === "string" ? detail : detail?.message || "";
    status.textContent = `Не удалось открыть PDF (${code}).${reason ? " " + reason.slice(0, 180) : ""}`;
  };
  if (source) setTimeout(() => { if (!rendered && status.textContent === "Открываю PDF…") status.textContent = "PDF всё ещё загружается…"; }, 8000);
  try {
    await import("../build/pdf.mjs");
    ({ PDFViewerApplication: app } = await import("./viewer.mjs"));
  } catch (error) {
    const webView = navigator.userAgent.match(/Chrome\/([\d.]+)/)?.[1];
    failed("VIEWER", [error?.message, webView && `WebView ${webView}`].filter(Boolean).join(" · "));
    return;
  }
  app.initializedPromise.then(async () => {
    const loaded = () => {
      const total = app.pdfViewer.pagesCount;
      if (!total) return;
      page.hidden = count.hidden = false;
      page.value = app.pdfViewer.currentPageNumber;
      count.textContent = `/ ${total}`;
      for (const id of ["readerFind", "fitWidth", "fitHeight"]) el(id).disabled = false;
    };
    app.eventBus.on("pagesinit", loaded);

    app.eventBus.on("pagerendered", event => {
      if (event.error) { failed("RENDER", event.error); return; }
      if (!event.cssTransform) { rendered = true; welcome.remove(); }
    });
    app.eventBus.on("pagechanging", event => { page.value = event.pageNumber; });
    app.eventBus.on("scalechanging", event => {
      el("fitWidth").classList.toggle("selected", event.presetValue === "page-width");
      el("fitHeight").classList.toggle("selected", event.presetValue === "page-height");
    });
    loaded();
    if (!source) return;
    const bridge = window.ReaderDocument;
    const length = bridge ? bridge.size(source) : 0;
    if (!Number.isSafeInteger(length) || length <= 0) { failed("FILE"); return; }
    const name = bridge.title?.(source) || "Документ.pdf";
    el("readerTitle").textContent = name;
    el("readerTitle").title = name;
    const chunkSize = 256 * 1024;
    function read(begin, end) {
      const bytes = new Uint8Array(end - begin);
      for (let offset = begin; offset < end; offset += chunkSize) {
        const size = Math.min(chunkSize, end - offset);
        const decoded = atob(bridge.read(source, offset, size));
        if (decoded.length !== size) throw new Error("Не удалось прочитать файл");
        for (let i = 0; i < size; i++) bytes[offset - begin + i] = decoded.charCodeAt(i);
      }
      return bytes;
    }
    try {
      // Use the bundled worker handler directly: Android WebView need not load
      // a second module graph from the intercepted origin in a worker context.
      globalThis.pdfjsWorker = await import("../build/pdf.worker.mjs");
    } catch (error) { failed("ENGINE", error); return; }
    try {
      const { PDFDataRangeTransport } = await import("../build/pdf.mjs");
      const range = new PDFDataRangeTransport(length, read(0, Math.min(length, chunkSize)), true);
      range.requestDataRange = (begin, end) => {
        try { range.onDataRange(begin, read(begin, end)); }
        catch (error) { failed("READ", error); app.close().catch(() => {}); }
      };
      await app.open({ range, disableWorkerRendering: true, disableStream: true, disableAutoFetch: true, rangeChunkSize: chunkSize });
    } catch (error) { failed("PDF", error); }
  }).catch(error => failed("INIT", error));
});
