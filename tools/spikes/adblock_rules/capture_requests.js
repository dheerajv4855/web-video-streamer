const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright-core');

const executablePath =
  process.env.CHROME_PATH ||
  process.env.HOME +
    '/Library/Caches/ms-playwright/chromium-1200/chrome-mac-arm64/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing';

const sites = JSON.parse(fs.readFileSync(path.join(__dirname, 'sites.json'), 'utf8'));
const outputPath = process.argv[2] || 'adblock-spike-requests.json';

function mapType(resourceType) {
  switch (resourceType) {
    case 'document':
      return 'document';
    case 'stylesheet':
      return 'stylesheet';
    case 'image':
      return 'image';
    case 'media':
      return 'media';
    case 'font':
      return 'font';
    case 'script':
      return 'script';
    case 'xhr':
    case 'fetch':
      return 'xmlhttprequest';
    case 'websocket':
      return 'websocket';
    default:
      return 'other';
  }
}

(async () => {
  const browser = await chromium.launch({
    headless: true,
    executablePath,
    args: ['--disable-blink-features=AutomationControlled'],
  });
  const results = [];
  for (const site of sites) {
    const context = await browser.newContext({
      viewport: { width: 1280, height: 800 },
      locale: 'en-US',
      userAgent:
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
    });
    const page = await context.newPage();
    const seen = new Map();
    page.on('request', (request) => {
      try {
        const url = request.url();
        if (!/^https?:\/\//i.test(url)) return;
        const type = mapType(request.resourceType());
        const key = request.method() + ' ' + type + ' ' + url;
        if (!seen.has(key)) {
          seen.set(key, {
            url,
            sourceUrl: site.url,
            requestType: type,
            method: request.method(),
          });
        }
      } catch (_) {}
    });
    let status = 'ok';
    try {
      const response = await page.goto(site.url, { waitUntil: 'domcontentloaded', timeout: 30000 });
      status = response ? String(response.status()) : 'no-response';
      await page.waitForTimeout(7000);
    } catch (error) {
      status = 'error: ' + String(error.message || error).split('\n')[0].slice(0, 160);
    }
    const requests = Array.from(seen.values());
    results.push({
      name: site.name,
      category: site.category,
      url: site.url,
      status,
      requestCount: requests.length,
      requests,
    });
    await context.close();
    process.stderr.write(`${site.name}: ${status} (${requests.length} requests)\n`);
  }
  await browser.close();
  fs.writeFileSync(
    outputPath,
    JSON.stringify({ generatedAt: new Date().toISOString(), sites: results }, null, 2),
  );
})();
