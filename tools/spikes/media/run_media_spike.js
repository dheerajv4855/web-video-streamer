const http = require('http');
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright-core');

const executablePath =
  process.env.CHROME_PATH ||
  process.env.HOME +
    '/Library/Caches/ms-playwright/chromium-1200/chrome-mac-arm64/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing';

const fixture = fs.readFileSync(path.join(__dirname, 'media-probe.html'), 'utf8');

const hookScript = `
(() => {
  const hooks = {
    fetch: [],
    xhr: [],
    mediaSource: [],
    objectUrls: [],
    video: [],
    audio: []
  };
  window.__wvcMediaHooks = hooks;

  const originalFetch = window.fetch.bind(window);
  window.fetch = function(input, init) {
    try {
      const url = typeof input === 'string' ? input : (input && input.url) || String(input);
      hooks.fetch.push({
        url,
        method: (init && init.method) || 'GET',
        headers: (init && init.headers) || null
      });
    } catch (e) {}
    return originalFetch(input, init);
  };

  const originalOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    try {
      hooks.xhr.push({ url: String(url), method });
    } catch (e) {}
    return originalOpen.apply(this, arguments);
  };

  if (window.MediaSource && MediaSource.prototype.addSourceBuffer) {
    const originalAdd = MediaSource.prototype.addSourceBuffer;
    MediaSource.prototype.addSourceBuffer = function(mime) {
      try {
        hooks.mediaSource.push({ mime: String(mime) });
      } catch (e) {}
      return originalAdd.apply(this, arguments);
    };
  }

  if (window.URL && URL.createObjectURL) {
    const originalCreate = URL.createObjectURL.bind(URL);
    URL.createObjectURL = function(object) {
      const url = originalCreate(object);
      try {
        hooks.objectUrls.push({
          url,
          isMediaSource: typeof MediaSource !== 'undefined' && object instanceof MediaSource
        });
      } catch (e) {}
      return url;
    };
  }

  window.addEventListener('load', () => {
    try {
      hooks.video = Array.from(document.querySelectorAll('video')).map((el) => ({
        id: el.id,
        src: el.getAttribute('src') || '',
        currentSrc: el.currentSrc || '',
        poster: el.getAttribute('poster') || '',
        sources: Array.from(el.querySelectorAll('source')).map((s) => s.getAttribute('src') || '')
      }));
      hooks.audio = Array.from(document.querySelectorAll('audio')).map((el) => ({
        id: el.id,
        src: el.getAttribute('src') || '',
        currentSrc: el.currentSrc || ''
      }));
    } catch (e) {}
  });
})();
`;

function startServer() {
  const server = http.createServer((req, res) => {
    const url = req.url.split('?')[0];
    if (url === '/' || url === '/fixture.html') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(fixture);
      return;
    }
    if (url.endsWith('.m3u8')) {
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end('#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n/segment-1.m4s\n#EXT-X-ENDLIST\n');
      return;
    }
    if (url.endsWith('.mpd')) {
      res.writeHead(200, { 'Content-Type': 'application/dash+xml' });
      res.end('<MPD type="static"><Period><AdaptationSet mimeType="video/mp4"/></Period></MPD>');
      return;
    }
    if (url.endsWith('.m4s')) {
      res.writeHead(200, { 'Content-Type': 'video/iso.segment' });
      res.end(Buffer.from([0, 0, 0, 24, 0x66, 0x74, 0x79, 0x70]));
      return;
    }
    if (url.endsWith('.mp4') || url.endsWith('.webm') || url.endsWith('.mp3')) {
      res.writeHead(200, { 'Content-Type': url.endsWith('.mp3') ? 'audio/mpeg' : 'video/mp4' });
      res.end(Buffer.alloc(64));
      return;
    }
    if (url.endsWith('.jpg')) {
      res.writeHead(200, { 'Content-Type': 'image/jpeg' });
      res.end(Buffer.alloc(32));
      return;
    }
    if (url.endsWith('.css')) {
      res.writeHead(200, { 'Content-Type': 'text/css' });
      res.end('body { font-family: sans-serif; }');
      return;
    }
    res.writeHead(404);
    res.end('not found');
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}

(async () => {
  const server = await startServer();
  const port = server.address().port;
  const browser = await chromium.launch({ headless: true, executablePath });
  const context = await browser.newContext();
  const page = await context.newPage();
  await page.addInitScript(hookScript);
  const networkRequests = [];
  page.on('request', (request) => {
    const url = request.url();
    if (/^https?:\/\//i.test(url)) {
      networkRequests.push({ url, resourceType: request.resourceType(), method: request.method() });
    }
  });
  await page.goto(`http://127.0.0.1:${port}/fixture.html`, { waitUntil: 'load' });
  await page.waitForTimeout(1000);
  const hooks = await page.evaluate(() => window.__wvcMediaHooks || {});
  const title = await page.title();
  const result = {
    generatedAt: new Date().toISOString(),
    pageTitle: title,
    networkRequests,
    jsHooks: hooks,
  };
  console.log(JSON.stringify(result, null, 2));
  await browser.close();
  server.close();
})();
