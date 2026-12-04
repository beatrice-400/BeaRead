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
document.addEventListener("DOMContentLoaded", () => {
  const toolbar = el("toolbarViewer");
  const bar = document.createElement("div");
  bar.id = "readerBar";
  bar.innerHTML = `<button id="openDoc" type="button" aria-label="Открыть PDF">Открыть</button>
    <input id="readerPage" type="text" inputmode="numeric" aria-label="Номер страницы" hidden><span id="readerCount" hidden></span>
    <span class="space"></span>
    <button id="readerFind" type="button" aria-label="Поиск по тексту" disabled><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.3"/><path d="m16 16 4.3 4.3"/></svg></button>
    <button id="readerFit" type="button" aria-label="Масштаб и вид" aria-expanded="false"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 4H4v4m12-4h4v4m0 8v4h-4M4 16v4h4"/><rect x="8" y="7" width="8" height="10" rx="1"/></svg></button>`;
  toolbar.append(bar);
  const menu = document.createElement("div");
  menu.id = "readerMenu";
  menu.hidden = true;
  menu.innerHTML = `<button id="fitWidth" type="button" disabled>По ширине</button><button id="fitHeight" type="button" disabled>По высоте</button><button id="orientation" type="button">Повернуть экран</button><button id="columns" type="button" disabled>Читать по колонкам</button>`;
  document.body.append(menu);
  const hideMenu = () => { menu.hidden = true; el("readerFit").setAttribute("aria-expanded", "false"); };
  el("openDoc").onclick = () => native("open");
  el("readerFind").onclick = () => { hideMenu(); el("viewFindButton").click(); el("findInput").focus(); };
  el("readerFit").onclick = () => { menu.hidden = !menu.hidden; el("readerFit").setAttribute("aria-expanded", String(!menu.hidden)); };
  const fit = scale => { hideMenu(); app.pdfViewer.currentScaleValue = scale; };
  el("fitWidth").onclick = () => fit("page-width");
  el("fitHeight").onclick = () => fit("page-height");
  el("orientation").onclick = () => { hideMenu(); native("orientation"); };
  el("columns").onclick = () => { hideMenu(); native(`columns/${app.pdfViewer.currentPageNumber}`); };
  document.addEventListener("pointerdown", e => { if (!menu.contains(e.target) && !el("readerFit").contains(e.target)) hideMenu(); });
  document.addEventListener("keydown", e => { if (e.key === "Escape") hideMenu(); });
  const page = el("readerPage"), count = el("readerCount");
  page.onfocus = () => page.select();
  page.onchange = () => { const n = Number(page.value); if (Number.isInteger(n) && n > 0 && n <= app.pdfViewer.pagesCount) app.pdfViewer.currentPageNumber = n; page.value = app.pdfViewer.currentPageNumber; };
  page.onkeydown = e => { if (e.key === "Enter") page.blur(); };
  const welcome = document.createElement("section");
  welcome.id = "readerWelcome";
  welcome.setAttribute("role", "status");
  welcome.innerHTML = `<h1>PDF Reader</h1><p></p><button type="button"></button>`;
  el("viewerContainer").append(welcome);
  const status = welcome.querySelector("p"), fallback = welcome.querySelector("button");
  status.textContent = source ? "Открываю PDF…" : "Открой PDF, чтобы начать чтение.";
  fallback.textContent = source ? "Открыть в простом режиме" : "Выбрать файл";
  fallback.onclick = () => native(source ? "basic" : "open");
  let rendered = false;
  const failed = () => { if (!rendered) status.textContent = "Не удалось показать PDF в основном режиме."; };
  if (source) setTimeout(() => { if (!rendered && status.textContent === "Открываю PDF…") status.textContent = "PDF всё ещё загружается…"; }, 8000);
  app = window.PDFViewerApplication;
  if (!app) { if (source) failed(); return; }
  app.initializedPromise.then(() => {
    const loaded = () => {
      const total = app.pdfViewer.pagesCount;
      if (!total) return;
      page.hidden = count.hidden = false;
      page.value = app.pdfViewer.currentPageNumber;
      count.textContent = `/ ${total}`;
      for (const id of ["readerFind", "fitWidth", "fitHeight", "columns"]) el(id).disabled = false;
    };
    app.eventBus.on("pagesinit", loaded);
    app.eventBus.on("documenterror", failed);
    app.eventBus.on("pagerendered", event => {
      if (event.error) { failed(); return; }
      if (!event.cssTransform) { rendered = true; welcome.remove(); }
    });
    app.eventBus.on("pagechanging", event => { page.value = event.pageNumber; });
    app.eventBus.on("scalechanging", event => {
      el("fitWidth").classList.toggle("selected", event.presetValue === "page-width");
      el("fitHeight").classList.toggle("selected", event.presetValue === "page-height");
    });
    loaded();
    if (source) {
      // WebView's intercepted local responses don't always behave like a web server
      // for streaming and Range. Pass the actual bytes to PDF.js instead.
      const xhr = new XMLHttpRequest();
      xhr.open("GET", source);
      xhr.responseType = "arraybuffer";
      xhr.onerror = failed;
      xhr.onload = () => {
        if (xhr.status !== 200 || !xhr.response || !xhr.response.byteLength) { failed(); return; }
        app.open({data: new Uint8Array(xhr.response)}).catch(failed);
      };
      xhr.send();
    }
  }).catch(failed);
});
